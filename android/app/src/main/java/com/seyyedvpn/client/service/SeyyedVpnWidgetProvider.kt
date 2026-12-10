package com.seyyedvpn.client.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import com.seyyedvpn.client.MainActivity
import com.seyyedvpn.client.R
import com.seyyedvpn.client.core.CountryDetector
import com.seyyedvpn.client.core.StorageManager
import com.seyyedvpn.client.model.SubscriptionItem
import com.seyyedvpn.client.model.UiDigitLocalizer
import kotlin.math.min

class SeyyedVpnWidgetProvider : AppWidgetProvider() {

    companion object {
        @Volatile
        private var cachedBoldFont: Typeface? = null

        @Volatile
        private var cachedRegularFont: Typeface? = null

        private fun getBoldTypeface(context: Context): Typeface {
            cachedBoldFont?.let { return it }
            return try {
                Typeface.createFromAsset(context.assets, "fonts/Vazirmatn-Bold.ttf").also {
                    cachedBoldFont = it
                }
            } catch (_: Exception) {
                Typeface.DEFAULT_BOLD
            }
        }

        private fun getRegularTypeface(context: Context): Typeface {
            cachedRegularFont?.let { return it }
            return try {
                Typeface.createFromAsset(context.assets, "fonts/Vazirmatn-Regular.ttf").also {
                    cachedRegularFont = it
                }
            } catch (_: Exception) {
                Typeface.DEFAULT
            }
        }

        fun refreshAll(context: Context) {
            val appCtx = context.applicationContext ?: context
            SeyyedVpnTileService.requestTileSync(appCtx)
            try {
                val mgr = AppWidgetManager.getInstance(appCtx)
                val ids = mgr.getAppWidgetIds(ComponentName(appCtx, SeyyedVpnWidgetProvider::class.java))
                if (ids != null && ids.isNotEmpty()) {
                    for (id in ids) {
                        updateSingleWidget(appCtx, mgr, id)
                    }
                }
            } catch (_: Exception) {
            }
        }

        private fun updateSingleWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            val storage = StorageManager(context)
            val settings = storage.loadSettings()
            val isFa = settings.language == "fa"
            UiDigitLocalizer.isPersianUi = isFa

            val vault = storage.loadVault()
            val snap = VpnStateBus.snapshot.value
            val profiles = (vault.accountProfiles + vault.externalProfiles).toMutableList()
            CountryDetector.applyCleanCountryNames(profiles, settings.language)

            val activeProfile = if (snap.state == TunnelState.CONNECTED || snap.state == TunnelState.CONNECTING) {
                profiles.firstOrNull { it.id == snap.activeServerId }
                    ?: profiles.firstOrNull { it.id == settings.selectedServerId }
                    ?: profiles.firstOrNull()
            } else {
                profiles.firstOrNull { it.id == settings.selectedServerId }
                    ?: profiles.firstOrNull()
            }

            // Determine responsive widget size in dp from launcher options
            val opts = try { mgr.getAppWidgetOptions(widgetId) } catch (_: Exception) { null }
            val minW = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 310)?.takeIf { it > 140 } ?: 320
            val maxH = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 132)?.takeIf { it > 75 } ?: 132
            val wDp = minW.coerceIn(250, 420).toFloat()
            val hDp = maxH.coerceIn(112, 168).toFloat()

            val bmp = renderGlassBentoBitmap(
                context = context,
                wDp = wDp,
                hDp = hDp,
                isFa = isFa,
                state = snap.state,
                serverName = (if (snap.state == TunnelState.CONNECTED && snap.activeServerName.isNotBlank()) snap.activeServerName else activeProfile?.name)
                    ?: (if (isFa) "انتخاب سرور" else "Select Server"),
                countryCode = activeProfile?.countryCode ?: "GL",
                protocolBadge = activeProfile?.protocolBadge ?: "VLESS",
                latencyMs = activeProfile?.latencyMs ?: -1,
                account = vault.account
            )

            val views = RemoteViews(context.packageName, R.layout.widget_seyyedvpn)
            views.setImageViewBitmap(R.id.widget_canvas_img, bmp)

            // Hit Zone 1 (Left 69%): Open MainActivity
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                5001,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_hit_open, openAppPi)

            // Hit Zone 2 (Right 31% Power Orb): Instant 1-Tap Connect / Disconnect
            when (snap.state) {
                TunnelState.CONNECTED, TunnelState.CONNECTING -> {
                    val stopIntent = Intent(context, SeyyedVpnService::class.java).apply {
                        action = SeyyedVpnService.ACTION_DISCONNECT
                    }
                    val stopPi = PendingIntent.getService(
                        context,
                        5002,
                        stopIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_hit_toggle, stopPi)
                }
                else -> {
                    val vpnReady = try { VpnService.prepare(context) == null } catch (_: Exception) { false }
                    if (vpnReady && vault.sessionToken.isNotBlank() && profiles.isNotEmpty()) {
                        val targetId = if (settings.smartAutoBest) {
                            SeyyedVpnService.SERVER_ID_SMART_AUTO
                        } else {
                            settings.selectedServerId.ifBlank { profiles.first().id }
                        }
                        val connectIntent = Intent(context, SeyyedVpnService::class.java).apply {
                            action = SeyyedVpnService.ACTION_CONNECT
                            putExtra(SeyyedVpnService.EXTRA_SERVER_ID, targetId)
                        }
                        val connectPi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            PendingIntent.getForegroundService(
                                context,
                                5003,
                                connectIntent,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )
                        } else {
                            PendingIntent.getService(
                                context,
                                5003,
                                connectIntent,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )
                        }
                        views.setOnClickPendingIntent(R.id.widget_hit_toggle, connectPi)
                    } else {
                        views.setOnClickPendingIntent(R.id.widget_hit_toggle, openAppPi)
                    }
                }
            }

            mgr.updateAppWidget(widgetId, views)
        }

        private fun renderGlassBentoBitmap(
            context: Context,
            wDp: Float,
            hDp: Float,
            isFa: Boolean,
            state: TunnelState,
            serverName: String,
            countryCode: String,
            protocolBadge: String,
            latencyMs: Int,
            account: com.seyyedvpn.client.model.AccountQuota?
        ): Bitmap {
            val scale = 2.35f
            val w = (wDp * scale).toInt().coerceAtLeast(500)
            val h = (hDp * scale).toInt().coerceAtLeast(240)
            fun dp(v: Float) = v * scale

            val tfBold = getBoldTypeface(context)
            val tfReg = getRegularTypeface(context)

            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)

            val pad = dp(2f)
            val cardRect = RectF(pad, pad, w - pad, h - pad)
            val radius = dp(22f)

            // 1. Deep Obsidian Cyber-Glass Card Background
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, w.toFloat(), h.toFloat(),
                    intArrayOf(
                        Color.parseColor("#F50B101E"),
                        Color.parseColor("#F511192E"),
                        Color.parseColor("#F5161432")
                    ),
                    floatArrayOf(0f, 0.58f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(cardRect, radius, radius, bgPaint)

            // 2. Ambient Radial Neon Glow behind Right Power Orb
            val splitX = w * 0.695f
            val orbCx = splitX + (w - splitX) * 0.5f
            val orbCy = (h * 0.5f) - dp(8.5f)
            val glowColor = when (state) {
                TunnelState.CONNECTED -> Color.parseColor("#3D10B981")
                TunnelState.CONNECTING -> Color.parseColor("#3DF59E0B")
                else -> Color.parseColor("#3A7C5CFC")
            }
            val clipPath = Path().apply { addRoundRect(cardRect, radius, radius, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clipPath)
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    orbCx, orbCy, dp(78f),
                    intArrayOf(glowColor, Color.TRANSPARENT),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(orbCx, orbCy, dp(78f), glowPaint)
            canvas.restore()

            // Outer Glass Specular Stroke
            val borderHex = when (state) {
                TunnelState.CONNECTED -> "#6610B981"
                TunnelState.CONNECTING -> "#66F59E0B"
                else -> "#4D818CF8"
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(1.25f)
                color = Color.parseColor(borderHex)
            }
            canvas.drawRoundRect(cardRect, radius, radius, borderPaint)

            // Subtle Vertical Glass Divider between Info Bento & Power Orb
            val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#2494A3B8")
                strokeWidth = dp(1f)
            }
            canvas.drawLine(splitX, dp(14f), splitX, h - dp(14f), divPaint)

            // =====================================================================
            // RIGHT ZONE: Signature Glowing Power Orb + Clean Vazirmatn Label
            // =====================================================================
            val orbRadius = min((w - splitX) * 0.31f, h * 0.245f).coerceIn(dp(23f), dp(33f))

            // Outer soft halo ring
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(1.2f)
                color = when (state) {
                    TunnelState.CONNECTED -> Color.parseColor("#4534D399")
                    TunnelState.CONNECTING -> Color.parseColor("#45FBBF24")
                    else -> Color.parseColor("#40818CF8")
                }
            }
            canvas.drawCircle(orbCx, orbCy, orbRadius + dp(5.5f), haloPaint)

            // Main Power Orb Gradient Fill
            val (orbStart, orbEnd, orbStroke) = when (state) {
                TunnelState.CONNECTED -> Triple("#10B981", "#059669", "#A7F3D0")
                TunnelState.CONNECTING -> Triple("#F59E0B", "#D97706", "#FDE68A")
                else -> Triple("#7C5CFC", "#4F86F7", "#C4B5FD")
            }
            val orbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    orbCx - orbRadius, orbCy - orbRadius,
                    orbCx + orbRadius, orbCy + orbRadius,
                    Color.parseColor(orbStart),
                    Color.parseColor(orbEnd),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(orbCx, orbCy, orbRadius, orbFillPaint)

            val orbStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(1.5f)
                color = Color.parseColor(orbStroke)
            }
            canvas.drawCircle(orbCx, orbCy, orbRadius, orbStrokePaint)

            // Crisp Vector Power Symbol on Orb
            val iconR = orbRadius * 0.39f
            val pwrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(2.3f)
                strokeCap = Paint.Cap.ROUND
                color = Color.WHITE
            }
            val arcRect = RectF(orbCx - iconR, orbCy - iconR + dp(1f), orbCx + iconR, orbCy + iconR + dp(1f))
            canvas.drawArc(arcRect, -52f, 284f, false, pwrPaint)
            canvas.drawLine(orbCx, orbCy - iconR - dp(1.5f), orbCx, orbCy + dp(0.5f), pwrPaint)

            // Action caption under Power Orb
            val actionText = when (state) {
                TunnelState.CONNECTED -> if (isFa) "قطع اتصال" else "Disconnect"
                TunnelState.CONNECTING -> if (isFa) "لغو اتصال" else "Cancel"
                else -> if (isFa) "اتصال سریع" else "Connect"
            }
            val actionTxtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(10.4f)
                textAlign = Paint.Align.CENTER
                color = when (state) {
                    TunnelState.CONNECTED -> Color.parseColor("#A7F3D0")
                    TunnelState.CONNECTING -> Color.parseColor("#FDE68A")
                    else -> Color.parseColor("#E2E8F0")
                }
            }
            canvas.drawText(actionText, orbCx, orbCy + orbRadius + dp(18f), actionTxtPaint)

            // =====================================================================
            // LEFT ZONE: 3-Row Balanced Bento Deck (Brand+Status | Flag+Server | Quota)
            // =====================================================================
            val leftPad = dp(14f)
            val rightLimit = splitX - dp(12f)
            val availW = rightLimit - leftPad

            // --- ROW 1: Brand + Status Pill ---
            val row1Cy = (h * 0.148f).coerceIn(dp(19f), dp(25f))
            var curX = leftPad

            // App Logo Circle
            val logoBmp = try { BitmapFactory.decodeResource(context.resources, R.drawable.seyyed_logo) } catch (_: Exception) { null }
            if (logoBmp != null) {
                val logoSize = dp(19.5f)
                drawRoundedBitmap(canvas, logoBmp, RectF(curX, row1Cy - logoSize * 0.5f, curX + logoSize, row1Cy + logoSize * 0.5f), logoSize * 0.5f)
                curX += logoSize + dp(6.5f)
            }

            val brandPaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(11.4f)
                color = Color.parseColor("#F8FAFC")
            }
            val brandPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(11.4f)
                color = Color.parseColor("#818CF8")
            }
            val bY = row1Cy + dp(4f)
            canvas.drawText("SEYYED", curX, bY, brandPaint1)
            curX += brandPaint1.measureText("SEYYED")
            canvas.drawText("VPN", curX, bY, brandPaint2)

            // Right side of Row 1: Status Pill
            val (stLabel, stBg, stBd, stFg, stDot) = when (state) {
                TunnelState.CONNECTED -> Quint(if (isFa) "متصل" else "LIVE", "#2210B981", "#5510B981", "#6EE7B7", "#10B981")
                TunnelState.CONNECTING -> Quint(if (isFa) "اتصال..." else "WAIT", "#22F59E0B", "#55F59E0B", "#FDE68A", "#FBBF24")
                else -> Quint(if (isFa) "آماده" else "IDLE", "#2464748B", "#4464748B", "#CBD5E1", "#64748B")
            }
            val pillTxtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(9.4f)
                color = Color.parseColor(stFg)
            }
            val stTextW = pillTxtPaint.measureText(stLabel)
            val stPillW = stTextW + dp(21f)
            val stPillH = dp(18.5f)
            val stPillRect = RectF(rightLimit - stPillW, row1Cy - stPillH * 0.5f, rightLimit, row1Cy + stPillH * 0.5f)
            drawPillBox(canvas, stPillRect, dp(7f), stBg, stBd, dp(1f))
            canvas.drawCircle(stPillRect.left + dp(7.5f), row1Cy, dp(2.8f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(stDot) })
            canvas.drawText(stLabel, stPillRect.left + dp(13.5f), row1Cy + dp(3.3f), pillTxtPaint)

            // --- ROW 3 Metrics Computed Early so Row 2 Centers Perfectly ---
            val botPad = (h * 0.105f).coerceIn(dp(11.5f), dp(17.5f))
            val barH = (h * 0.044f).coerceIn(dp(5.5f), dp(7.2f))
            val barTop = h - botPad - barH
            val qTextY = barTop - dp(8.5f)
            val barRect = RectF(leftPad, barTop, rightLimit, barTop + barH)

            // --- ROW 2: Inset Glass Server Card with Real Country Flag PNG ---
            val midZoneTop = row1Cy + dp(13.5f)
            val midZoneBot = qTextY - dp(12.5f)
            val availMidH = (midZoneBot - midZoneTop).coerceAtLeast(dp(35f))
            val srvH = (availMidH * 0.84f).coerceIn(dp(36f), dp(54f))
            val srvTop = midZoneTop + (availMidH - srvH) * 0.5f
            val srvRect = RectF(leftPad, srvTop, rightLimit, srvTop + srvH)
            drawPillBox(canvas, srvRect, dp(12f), "#BD151F38", "#2F4166", dp(1f))

            val srvCy = srvRect.centerY()
            val isTallServerCard = srvH >= dp(44.5f)
            val flagW = if (isTallServerCard) dp(30f) else dp(27f)
            val flagH = if (isTallServerCard) dp(20f) else dp(18f)
            val flagRect = RectF(srvRect.left + dp(10f), srvCy - flagH * 0.5f, srvRect.left + dp(10f) + flagW, srvCy + flagH * 0.5f)
            val flagBmp = loadCountryFlagBitmap(context, countryCode)
            if (flagBmp != null) {
                drawRoundedBitmap(canvas, flagBmp, flagRect, dp(4.5f))
                canvas.drawRoundRect(
                    flagRect, dp(4.5f), dp(4.5f),
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = dp(0.8f)
                        color = Color.parseColor("#44FFFFFF")
                    }
                )
            } else {
                drawPillBox(canvas, flagRect, dp(4.5f), "#28818CF8", "#55818CF8", dp(1f))
            }

            // Protocol / Ping mini badge on right edge of Server Card
            val metaTxt = if (latencyMs > 0) UiDigitLocalizer.digits("$latencyMs ms") else protocolBadge
            val metaFg = if (latencyMs > 0) "#34D399" else "#A5B4FC"
            val metaBg = if (latencyMs > 0) "#1F10B981" else "#1F818CF8"
            val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(9.3f)
                color = Color.parseColor(metaFg)
            }
            val metaW = metaPaint.measureText(metaTxt) + dp(13.5f)
            val metaH = dp(19.5f)
            val metaRect = RectF(srvRect.right - dp(9f) - metaW, srvCy - metaH * 0.5f, srvRect.right - dp(9f), srvCy + metaH * 0.5f)
            drawPillBox(canvas, metaRect, dp(6.5f), metaBg, "#00000000", 0f)
            canvas.drawText(metaTxt, metaRect.left + dp(6.8f), srvCy + dp(3.3f), metaPaint)

            // Server Country Name (+ clean subtitle line on 4x2 taller widgets)
            val nameStartX = flagRect.right + dp(10f)
            val maxNameW = (metaRect.left - nameStartX - dp(8f)).coerceAtLeast(dp(40f))
            val srvNamePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = if (isTallServerCard) dp(12.6f) else dp(12.0f)
                color = Color.parseColor("#F8FAFC")
            }
            val cleanSrvName = ellipsizeText(serverName, srvNamePaint, maxNameW)
            if (isTallServerCard) {
                canvas.drawText(cleanSrvName, nameStartX, srvCy - dp(1.5f), srvNamePaint)
                val subLine = when (state) {
                    TunnelState.CONNECTED -> "$protocolBadge • " + (if (isFa) "تونل امن فعال" else "Encrypted Tunnel")
                    TunnelState.CONNECTING -> "$protocolBadge • " + (if (isFa) "در حال برقراری..." else "Handshaking...")
                    else -> "$protocolBadge • " + (if (isFa) "آماده اتصال" else "Ready to connect")
                }
                val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = tfReg
                    textSize = dp(9.1f)
                    color = Color.parseColor("#94A3B8")
                }
                canvas.drawText(ellipsizeText(subLine, subPaint, maxNameW), nameStartX, srvCy + dp(11.5f), subPaint)
            } else {
                canvas.drawText(cleanSrvName, nameStartX, srvCy + dp(4.3f), srvNamePaint)
            }

            // --- ROW 3: Account Quota & Days Remaining + Gradient Progress Bar ---

            var quotaStr = "0.00 GB / ∞"
            var daysStr = if (isFa) "نامحدود" else "Unlimited"
            var daysHex = "#34D399"
            var barRatio = 0.12f
            var barStartHex = "#34D399"
            var barEndHex = "#10B981"

            if (account != null) {
                if (account.totalBytes > 0L) {
                    val pct = ((account.usedBytes.toDouble() / account.totalBytes.toDouble()) * 100.0).coerceIn(0.0, 100.0)
                    barRatio = (pct / 100.0).toFloat().coerceIn(0.03f, 1f)
                    quotaStr = "${SubscriptionItem.formatBytes(account.usedBytes)} / ${SubscriptionItem.formatBytes(account.totalBytes)}"
                    if (pct >= 90.0) {
                        barStartHex = "#FB7185"; barEndHex = "#E11D48"
                    } else if (pct >= 75.0) {
                        barStartHex = "#FBBF24"; barEndHex = "#D97706"
                    }
                } else {
                    val unl = if (isFa) "نامحدود" else "Unlimited"
                    quotaStr = "${SubscriptionItem.formatBytes(account.usedBytes)} / $unl"
                    barRatio = 0.22f
                }

                if (account.expireUnix > 0L) {
                    val diffMs = (account.expireUnix * 1000L) - System.currentTimeMillis()
                    if (diffMs <= 0L) {
                        daysStr = if (isFa) "منقضی شده" else "Expired"
                        daysHex = "#FB7185"
                    } else {
                        val days = ((diffMs / (1000L * 3600L * 24L)) + 1L).toInt()
                        daysStr = if (isFa) "${UiDigitLocalizer.digits(days.toString())} روز" else "${days}d left"
                        daysHex = if (days <= 5) "#FBBF24" else "#34D399"
                    }
                }
            } else {
                quotaStr = if (isFa) "ورود به حساب کاربری" else "Tap to sign in"
                daysStr = "—"
                daysHex = "#94A3B8"
                barRatio = 0.04f
            }

            val qLeftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(10.0f)
                color = Color.parseColor("#CBD5E1")
            }
            val qRightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(9.8f)
                textAlign = Paint.Align.RIGHT
                color = Color.parseColor(daysHex)
            }
            val daysW = qRightPaint.measureText(daysStr)
            val cleanQuotaStr = ellipsizeText(quotaStr, qLeftPaint, (availW - daysW - dp(8f)).coerceAtLeast(dp(50f)))
            canvas.drawText(cleanQuotaStr, leftPad, qTextY, qLeftPaint)
            canvas.drawText(daysStr, rightLimit, qTextY, qRightPaint)

            // Progress Track & Gradient Fill
            canvas.drawRoundRect(
                barRect, barH * 0.5f, barH * 0.5f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2E64748B") }
            )
            val fillW = (barRect.width() * barRatio).coerceAtLeast(barH)
            val fillRect = RectF(barRect.left, barRect.top, barRect.left + fillW, barRect.bottom)
            canvas.drawRoundRect(
                fillRect, barH * 0.5f, barH * 0.5f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        fillRect.left, fillRect.top, fillRect.right, fillRect.bottom,
                        Color.parseColor(barStartHex),
                        Color.parseColor(barEndHex),
                        Shader.TileMode.CLAMP
                    )
                }
            )

            return bmp
        }

        private data class Quint(val a: String, val b: String, val c: String, val d: String, val e: String)

        private fun drawPillBox(canvas: Canvas, rect: RectF, rad: Float, fillHex: String, strokeHex: String, strokeW: Float) {
            canvas.drawRoundRect(rect, rad, rad, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.parseColor(fillHex)
            })
            if (strokeW > 0f && strokeHex != "#00000000") {
                canvas.drawRoundRect(rect, rad, rad, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = strokeW
                    color = Color.parseColor(strokeHex)
                })
            }
        }

        private fun loadCountryFlagBitmap(context: Context, countryCode: String): Bitmap? {
            val cc = countryCode.trim().lowercase()
            if (cc.isBlank() || cc == "gl") return null
            return try {
                context.assets.open("flags/$cc.png").use { BitmapFactory.decodeStream(it) }
            } catch (_: Exception) {
                null
            }
        }

        private fun drawRoundedBitmap(canvas: Canvas, bmp: Bitmap, dst: RectF, cornerRad: Float) {
            val shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val m = Matrix()
            m.setRectToRect(RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()), dst, Matrix.ScaleToFit.FILL)
            shader.setLocalMatrix(m)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                isFilterBitmap = true
                this.shader = shader
            }
            canvas.drawRoundRect(dst, cornerRad, cornerRad, p)
        }

        private fun ellipsizeText(text: String, paint: Paint, maxWidth: Float): String {
            if (paint.measureText(text) <= maxWidth) return text
            var end = text.length
            while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
                end--
            }
            return text.substring(0, end) + "…"
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, id)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        updateSingleWidget(context, appWidgetManager, appWidgetId)
    }
}
