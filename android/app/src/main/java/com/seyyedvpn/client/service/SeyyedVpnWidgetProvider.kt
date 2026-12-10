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
import android.view.View
import android.widget.RemoteViews
import com.seyyedvpn.client.MainActivity
import com.seyyedvpn.client.R
import com.seyyedvpn.client.core.CountryDetector
import com.seyyedvpn.client.core.StorageManager
import com.seyyedvpn.client.model.ServerProfile
import com.seyyedvpn.client.model.SubscriptionItem
import com.seyyedvpn.client.model.UiDigitLocalizer
import kotlin.math.min

class SeyyedVpnWidgetProvider : AppWidgetProvider() {

    companion object {
        private const val WIDGET_PREFS = "seyyed_widget_ui_state"
        private const val ACTION_OPEN_PICKER = "com.seyyedvpn.client.WIDGET_OPEN_PICKER"
        private const val ACTION_CLOSE_PICKER = "com.seyyedvpn.client.WIDGET_CLOSE_PICKER"
        private const val ACTION_PREV_SERVER = "com.seyyedvpn.client.WIDGET_PREV_SERVER"
        private const val ACTION_NEXT_SERVER = "com.seyyedvpn.client.WIDGET_NEXT_SERVER"
        private const val ACTION_PREV_PAGE = "com.seyyedvpn.client.WIDGET_PREV_PAGE"
        private const val ACTION_NEXT_PAGE = "com.seyyedvpn.client.WIDGET_NEXT_PAGE"
        private const val ACTION_PICK_SERVER = "com.seyyedvpn.client.WIDGET_PICK_SERVER"

        private const val EXTRA_WIDGET_ID = "extra_widget_id"
        private const val EXTRA_TARGET_SERVER_ID = "extra_target_server_id"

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

        private fun isPickerOpen(context: Context, widgetId: Int): Boolean {
            return context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
                .getBoolean("picker_open_$widgetId", false)
        }

        private fun setPickerOpen(context: Context, widgetId: Int, open: Boolean) {
            context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean("picker_open_$widgetId", open)
                .apply()
        }

        private fun getPickerPage(context: Context, widgetId: Int): Int {
            return context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
                .getInt("picker_page_$widgetId", 0)
                .coerceAtLeast(0)
        }

        private fun setPickerPage(context: Context, widgetId: Int, page: Int) {
            context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt("picker_page_$widgetId", page.coerceAtLeast(0))
                .apply()
        }

        private fun loadCleanProfiles(context: Context): Pair<StorageManager, MutableList<ServerProfile>> {
            val storage = StorageManager(context)
            val settings = storage.loadSettings()
            val vault = storage.loadVault()
            val profiles = (vault.accountProfiles + vault.externalProfiles).toMutableList()
            CountryDetector.applyCleanCountryNames(profiles, settings.language)
            return storage to profiles
        }

        private fun resolveActiveProfile(
            profiles: List<ServerProfile>,
            selectedServerId: String,
            snap: VpnUiSnapshot
        ): ServerProfile? {
            return if (snap.state == TunnelState.CONNECTED || snap.state == TunnelState.CONNECTING) {
                profiles.firstOrNull { it.id == snap.activeServerId }
                    ?: profiles.firstOrNull { it.id == selectedServerId }
                    ?: profiles.firstOrNull()
            } else {
                profiles.firstOrNull { it.id == selectedServerId }
                    ?: profiles.firstOrNull()
            }
        }

        private fun applyWidgetServerSelection(context: Context, targetServerId: String) {
            if (targetServerId.isBlank()) return
            val appCtx = context.applicationContext ?: context
            val storage = StorageManager(appCtx)
            val settings = storage.loadSettings()
            val vault = storage.loadVault()
            val profiles = (vault.accountProfiles + vault.externalProfiles).toMutableList()
            CountryDetector.applyCleanCountryNames(profiles, settings.language)
            val pickedProfile = profiles.firstOrNull { it.id == targetServerId } ?: return

            settings.selectedServerId = targetServerId
            settings.smartAutoBest = false
            storage.saveSettings(settings)

            val snap = VpnStateBus.snapshot.value
            val shouldHotSwitch = (snap.state == TunnelState.CONNECTED || snap.state == TunnelState.CONNECTING) &&
                snap.activeServerId != targetServerId
            if (shouldHotSwitch) {
                val vpnReady = try { VpnService.prepare(appCtx) == null } catch (_: Exception) { false }
                if (vpnReady && vault.sessionToken.isNotBlank()) {
                    VpnStateBus.update {
                        it.copy(
                            state = TunnelState.CONNECTING,
                            activeServerId = pickedProfile.id,
                            activeServerName = pickedProfile.name,
                            lastError = ""
                        )
                    }
                    val switchIntent = Intent(appCtx, SeyyedVpnService::class.java).apply {
                        action = SeyyedVpnService.ACTION_CONNECT
                        putExtra(SeyyedVpnService.EXTRA_SERVER_ID, targetServerId)
                    }
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            appCtx.startForegroundService(switchIntent)
                        } else {
                            appCtx.startService(switchIntent)
                        }
                    } catch (_: Exception) {
                    }
                }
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

        private fun reqCode(widgetId: Int, offset: Int): Int = (widgetId * 100) + offset

        private fun makeSelfBroadcastPi(
            context: Context,
            widgetId: Int,
            offset: Int,
            actionStr: String,
            targetServerId: String? = null
        ): PendingIntent {
            val intent = Intent(context, SeyyedVpnWidgetProvider::class.java).apply {
                action = actionStr
                putExtra(EXTRA_WIDGET_ID, widgetId)
                if (!targetServerId.isNullOrBlank()) {
                    putExtra(EXTRA_TARGET_SERVER_ID, targetServerId)
                }
            }
            return PendingIntent.getBroadcast(
                context,
                reqCode(widgetId, offset),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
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

            val activeProfile = resolveActiveProfile(profiles, settings.selectedServerId, snap)

            // Responsive widget size in dp from launcher options
            val opts = try { mgr.getAppWidgetOptions(widgetId) } catch (_: Exception) { null }
            val minW = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 310)?.takeIf { it > 140 } ?: 320
            val maxH = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 136)?.takeIf { it > 75 } ?: 136
            val wDp = minW.coerceIn(250, 420).toFloat()
            val hDp = maxH.coerceIn(112, 172).toFloat()

            val canPickInWidget = vault.sessionToken.isNotBlank() && profiles.isNotEmpty()
            var pickerOpen = canPickInWidget && isPickerOpen(context, widgetId)
            if (!canPickInWidget && isPickerOpen(context, widgetId)) {
                setPickerOpen(context, widgetId, false)
                pickerOpen = false
            }

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                reqCode(widgetId, 1),
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val views = RemoteViews(context.packageName, R.layout.widget_seyyedvpn)

            if (pickerOpen) {
                val totalPages = ((profiles.size + 3) / 4).coerceAtLeast(1)
                val page = getPickerPage(context, widgetId).coerceIn(0, totalPages - 1)
                val pageStart = page * 4
                val pageItems = profiles.drop(pageStart).take(4)

                val bmp = renderServerPickerBitmap(
                    context = context,
                    wDp = wDp,
                    hDp = hDp,
                    isFa = isFa,
                    state = snap.state,
                    activeServerId = activeProfile?.id.orEmpty(),
                    pageItems = pageItems,
                    pageIndex = page,
                    totalPages = totalPages
                )
                views.setImageViewBitmap(R.id.widget_canvas_img, bmp)
                views.setViewVisibility(R.id.widget_overlay_normal, View.GONE)
                views.setViewVisibility(R.id.widget_overlay_picker, View.VISIBLE)

                val closePi = makeSelfBroadcastPi(context, widgetId, 11, ACTION_CLOSE_PICKER)
                views.setOnClickPendingIntent(R.id.widget_picker_close, closePi)
                views.setOnClickPendingIntent(R.id.widget_picker_title_close, closePi)
                views.setOnClickPendingIntent(
                    R.id.widget_picker_prev_page,
                    makeSelfBroadcastPi(context, widgetId, 14, ACTION_PREV_PAGE)
                )
                views.setOnClickPendingIntent(
                    R.id.widget_picker_next_page,
                    makeSelfBroadcastPi(context, widgetId, 15, ACTION_NEXT_PAGE)
                )

                val slotIds = intArrayOf(
                    R.id.widget_picker_slot_0,
                    R.id.widget_picker_slot_1,
                    R.id.widget_picker_slot_2,
                    R.id.widget_picker_slot_3
                )
                for (slotIdx in 0..3) {
                    val item = pageItems.getOrNull(slotIdx)
                    if (item != null) {
                        val pickPi = makeSelfBroadcastPi(context, widgetId, 20 + slotIdx, ACTION_PICK_SERVER, item.id)
                        views.setOnClickPendingIntent(slotIds[slotIdx], pickPi)
                    } else {
                        views.setOnClickPendingIntent(slotIds[slotIdx], closePi)
                    }
                }
            } else {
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
                    hasMultipleServers = profiles.size > 1,
                    account = vault.account
                )
                views.setImageViewBitmap(R.id.widget_canvas_img, bmp)
                views.setViewVisibility(R.id.widget_overlay_normal, View.VISIBLE)
                views.setViewVisibility(R.id.widget_overlay_picker, View.GONE)

                // Top Brand Row & Bottom Quota Row -> Open MainActivity
                views.setOnClickPendingIntent(R.id.widget_hit_open, openAppPi)
                views.setOnClickPendingIntent(R.id.widget_hit_quota_open, openAppPi)

                // Middle Server Card -> Open In-Widget Picker + Direct < / > Server Cycling!
                if (canPickInWidget) {
                    views.setOnClickPendingIntent(
                        R.id.widget_hit_server_pick,
                        makeSelfBroadcastPi(context, widgetId, 10, ACTION_OPEN_PICKER)
                    )
                    views.setOnClickPendingIntent(
                        R.id.widget_hit_prev_srv,
                        makeSelfBroadcastPi(context, widgetId, 12, ACTION_PREV_SERVER)
                    )
                    views.setOnClickPendingIntent(
                        R.id.widget_hit_next_srv,
                        makeSelfBroadcastPi(context, widgetId, 13, ACTION_NEXT_SERVER)
                    )
                } else {
                    views.setOnClickPendingIntent(R.id.widget_hit_server_pick, openAppPi)
                    views.setOnClickPendingIntent(R.id.widget_hit_prev_srv, openAppPi)
                    views.setOnClickPendingIntent(R.id.widget_hit_next_srv, openAppPi)
                }

                // Right Power Orb -> Instant 1-Tap Connect / Disconnect
                when (snap.state) {
                    TunnelState.CONNECTED, TunnelState.CONNECTING -> {
                        val stopIntent = Intent(context, SeyyedVpnService::class.java).apply {
                            action = SeyyedVpnService.ACTION_DISCONNECT
                        }
                        val stopPi = PendingIntent.getService(
                            context,
                            reqCode(widgetId, 2),
                            stopIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                        views.setOnClickPendingIntent(R.id.widget_hit_toggle, stopPi)
                    }
                    else -> {
                        val vpnReady = try { VpnService.prepare(context) == null } catch (_: Exception) { false }
                        if (vpnReady && canPickInWidget) {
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
                                    reqCode(widgetId, 3),
                                    connectIntent,
                                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                                )
                            } else {
                                PendingIntent.getService(
                                    context,
                                    reqCode(widgetId, 3),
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
            }

            mgr.updateAppWidget(widgetId, views)
        }

        // =========================================================================
        // MODE 1 RENDERER: Executive Cyber-Glass Bento Deck + In-Widget < / > & Picker
        // =========================================================================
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
            hasMultipleServers: Boolean,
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
                        Color.parseColor("#FA0B101E"),
                        Color.parseColor("#FA11192E"),
                        Color.parseColor("#FA161432")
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
            canvas.drawRoundRect(
                cardRect, radius, radius,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp(1.25f)
                    color = Color.parseColor(borderHex)
                }
            )

            // Subtle Vertical Divider between Left Bento Deck & Right Power Orb
            canvas.drawLine(
                splitX, dp(14f), splitX, h - dp(14f),
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#2494A3B8")
                    strokeWidth = dp(1f)
                }
            )

            // =====================================================================
            // RIGHT ZONE (30.5%): Signature Glowing Power Orb
            // =====================================================================
            val orbRadius = min((w - splitX) * 0.31f, h * 0.245f).coerceIn(dp(23f), dp(33f))

            canvas.drawCircle(
                orbCx, orbCy, orbRadius + dp(5.5f),
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp(1.2f)
                    color = when (state) {
                        TunnelState.CONNECTED -> Color.parseColor("#4534D399")
                        TunnelState.CONNECTING -> Color.parseColor("#45FBBF24")
                        else -> Color.parseColor("#40818CF8")
                    }
                }
            )

            val (orbStart, orbEnd, orbStroke) = when (state) {
                TunnelState.CONNECTED -> Triple("#10B981", "#059669", "#A7F3D0")
                TunnelState.CONNECTING -> Triple("#F59E0B", "#D97706", "#FDE68A")
                else -> Triple("#7C5CFC", "#4F86F7", "#C4B5FD")
            }
            canvas.drawCircle(
                orbCx, orbCy, orbRadius,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        orbCx - orbRadius, orbCy - orbRadius,
                        orbCx + orbRadius, orbCy + orbRadius,
                        Color.parseColor(orbStart),
                        Color.parseColor(orbEnd),
                        Shader.TileMode.CLAMP
                    )
                }
            )
            canvas.drawCircle(
                orbCx, orbCy, orbRadius,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp(1.5f)
                    color = Color.parseColor(orbStroke)
                }
            )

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

            val actionText = when (state) {
                TunnelState.CONNECTED -> if (isFa) "قطع اتصال" else "Disconnect"
                TunnelState.CONNECTING -> if (isFa) "لغو اتصال" else "Cancel"
                else -> if (isFa) "اتصال سریع" else "Connect"
            }
            val actionTxtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(10.3f)
                textAlign = Paint.Align.CENTER
                color = when (state) {
                    TunnelState.CONNECTED -> Color.parseColor("#A7F3D0")
                    TunnelState.CONNECTING -> Color.parseColor("#FDE68A")
                    else -> Color.parseColor("#E2E8F0")
                }
            }
            canvas.drawText(actionText, orbCx, orbCy + orbRadius + dp(17.5f), actionTxtPaint)

            // =====================================================================
            // LEFT ZONE (69.5%): 3-Row Balanced Bento Deck
            // =====================================================================
            val leftPad = dp(13f)
            val rightLimit = splitX - dp(10f)
            val availW = rightLimit - leftPad

            // --- ROW 1 (0..27% h): Brand + Status Pill ---
            val row1Cy = (h * 0.148f).coerceIn(dp(18.5f), dp(25f))
            var curX = leftPad

            val logoBmp = try { BitmapFactory.decodeResource(context.resources, R.drawable.seyyed_logo) } catch (_: Exception) { null }
            if (logoBmp != null) {
                val logoSize = dp(19f)
                drawRoundedBitmap(canvas, logoBmp, RectF(curX, row1Cy - logoSize * 0.5f, curX + logoSize, row1Cy + logoSize * 0.5f), logoSize * 0.5f)
                curX += logoSize + dp(6.5f)
            }

            val brandPaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(11.2f)
                color = Color.parseColor("#F8FAFC")
            }
            val brandPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(11.2f)
                color = Color.parseColor("#818CF8")
            }
            val bY = row1Cy + dp(4f)
            canvas.drawText("SEYYED", curX, bY, brandPaint1)
            curX += brandPaint1.measureText("SEYYED")
            canvas.drawText("VPN", curX, bY, brandPaint2)

            val (stLabel, stBg, stBd, stFg, stDot) = when (state) {
                TunnelState.CONNECTED -> Quint(if (isFa) "متصل" else "LIVE", "#2210B981", "#5510B981", "#6EE7B7", "#10B981")
                TunnelState.CONNECTING -> Quint(if (isFa) "اتصال..." else "WAIT", "#22F59E0B", "#55F59E0B", "#FDE68A", "#FBBF24")
                else -> Quint(if (isFa) "آماده" else "IDLE", "#2464748B", "#4464748B", "#CBD5E1", "#64748B")
            }
            val pillTxtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(9.3f)
                color = Color.parseColor(stFg)
            }
            val stTextW = pillTxtPaint.measureText(stLabel)
            val stPillW = stTextW + dp(20.5f)
            val stPillH = dp(18.5f)
            val stPillRect = RectF(rightLimit - stPillW, row1Cy - stPillH * 0.5f, rightLimit, row1Cy + stPillH * 0.5f)
            drawPillBox(canvas, stPillRect, dp(7f), stBg, stBd, dp(1f))
            canvas.drawCircle(stPillRect.left + dp(7.5f), row1Cy, dp(2.8f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(stDot) })
            canvas.drawText(stLabel, stPillRect.left + dp(13.5f), row1Cy + dp(3.3f), pillTxtPaint)

            // --- ROW 3 Metrics (72..100% h) ---
            val botPad = (h * 0.105f).coerceIn(dp(11.5f), dp(17f))
            val barH = (h * 0.044f).coerceIn(dp(5.5f), dp(7.2f))
            val barTop = h - botPad - barH
            val qTextY = barTop - dp(8.5f)
            val barRect = RectF(leftPad, barTop, rightLimit, barTop + barH)

            // --- ROW 2 (27..72% h): Interactive In-Widget Server Selector Card + < | > Stepper ---
            val srvTop = (h * 0.282f).coerceAtLeast(row1Cy + dp(13f))
            val srvBot = (h * 0.706f).coerceAtMost(qTextY - dp(12f))
            val srvH = (srvBot - srvTop).coerceAtLeast(dp(36f))
            val srvRect = RectF(leftPad, srvTop, rightLimit, srvTop + srvH)
            drawPillBox(
                canvas,
                srvRect,
                dp(12f),
                "#C4151F38",
                if (state == TunnelState.CONNECTED) "#4410B981" else "#354973",
                dp(1.05f)
            )

            val srvCy = srvRect.centerY()
            val isTallServerCard = srvH >= dp(43.5f)
            val flagW = if (isTallServerCard) dp(28.5f) else dp(26f)
            val flagH = if (isTallServerCard) dp(19f) else dp(17.5f)
            val flagRect = RectF(srvRect.left + dp(9f), srvCy - flagH * 0.5f, srvRect.left + dp(9f) + flagW, srvCy + flagH * 0.5f)
            drawCountryFlagOrFallback(canvas, context, countryCode, flagRect, dp(4.2f))

            // Right side of Server Card: Grouped < | > Stepper Pill (aligned 1:1 with XML weights 685 / 130 / 185)
            val stepLeft = splitX * 0.685f
            val stepRight = srvRect.right - dp(5f)
            val stepH = (srvH - dp(11f)).coerceIn(dp(24f), dp(32f))
            val stepRect = RectF(stepLeft, srvCy - stepH * 0.5f, stepRight, srvCy + stepH * 0.5f)
            drawPillBox(canvas, stepRect, dp(8.5f), "#202E4F", "#384E7E", dp(1f))

            val stepMidX = (stepRect.left + stepRect.right) * 0.5f
            canvas.drawLine(
                stepMidX, stepRect.top + dp(4.5f), stepMidX, stepRect.bottom - dp(4.5f),
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#3594A3B8")
                    strokeWidth = dp(1f)
                }
            )
            val chevAlpha = if (hasMultipleServers) "#E2E8F0" else "#64748B"
            drawHorizontalChevron(canvas, (stepRect.left + stepMidX) * 0.5f, srvCy, isLeft = true, dp(3.6f), dp(1.75f), chevAlpha)
            drawHorizontalChevron(canvas, (stepMidX + stepRect.right) * 0.5f, srvCy, isLeft = false, dp(3.6f), dp(1.75f), chevAlpha)

            // Left/Center of Server Card: Country Name + downward '⌄' picker indicator + Protocol/Ping
            val nameStartX = flagRect.right + dp(8.5f)
            val maxNameZoneW = (stepRect.left - nameStartX - dp(16f)).coerceAtLeast(dp(36f))
            val srvNamePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = if (isTallServerCard) dp(11.9f) else dp(11.3f)
                color = Color.parseColor("#F8FAFC")
            }
            val cleanSrvName = ellipsizeText(serverName, srvNamePaint, maxNameZoneW)
            val nameBaselineY = if (isTallServerCard) (srvCy - dp(1.8f)) else (srvCy + dp(4.0f))
            canvas.drawText(cleanSrvName, nameStartX, nameBaselineY, srvNamePaint)

            // Crisp downward dropdown chevron '⌄' next to Country Name signaling In-Widget Picker!
            val chevDownX = (nameStartX + srvNamePaint.measureText(cleanSrvName) + dp(7.5f))
                .coerceAtMost(stepRect.left - dp(7f))
            val chevDownY = if (isTallServerCard) (srvCy - dp(5.5f)) else srvCy
            drawDownChevron(canvas, chevDownX, chevDownY, dp(3.2f), dp(1.65f), "#A5B4FC")

            if (isTallServerCard) {
                val metaTxt = if (latencyMs > 0) {
                    "$protocolBadge  •  ${UiDigitLocalizer.digits("$latencyMs ms")}"
                } else {
                    "$protocolBadge  •  " + (if (isFa) "لیست سرورها" else "Tap to switch")
                }
                val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = tfBold
                    textSize = dp(8.8f)
                    color = Color.parseColor(if (latencyMs > 0) "#34D399" else "#94A3B8")
                }
                val maxSubW = (stepRect.left - nameStartX - dp(6f)).coerceAtLeast(dp(40f))
                canvas.drawText(ellipsizeText(metaTxt, subPaint, maxSubW), nameStartX, srvCy + dp(11.0f), subPaint)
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
                textSize = dp(9.9f)
                color = Color.parseColor("#CBD5E1")
            }
            val qRightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(9.7f)
                textAlign = Paint.Align.RIGHT
                color = Color.parseColor(daysHex)
            }
            val daysW = qRightPaint.measureText(daysStr)
            val cleanQuotaStr = ellipsizeText(quotaStr, qLeftPaint, (availW - daysW - dp(8f)).coerceAtLeast(dp(50f)))
            canvas.drawText(cleanQuotaStr, leftPad, qTextY, qLeftPaint)
            canvas.drawText(daysStr, rightLimit, qTextY, qRightPaint)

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

        // =========================================================================
        // MODE 2 RENDERER: In-Widget 2x2 Bento Server Picker Deck (Zero App Launch!)
        // =========================================================================
        private fun renderServerPickerBitmap(
            context: Context,
            wDp: Float,
            hDp: Float,
            isFa: Boolean,
            state: TunnelState,
            activeServerId: String,
            pageItems: List<ServerProfile>,
            pageIndex: Int,
            totalPages: Int
        ): Bitmap {
            val scale = 2.35f
            val w = (wDp * scale).toInt().coerceAtLeast(500)
            val h = (hDp * scale).toInt().coerceAtLeast(240)
            fun dp(v: Float) = v * scale

            val tfBold = getBoldTypeface(context)

            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)

            val pad = dp(2f)
            val cardRect = RectF(pad, pad, w - pad, h - pad)
            val radius = dp(22f)

            // Deep Obsidian Glass Card
            canvas.drawRoundRect(
                cardRect, radius, radius,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f, 0f, w.toFloat(), h.toFloat(),
                        intArrayOf(
                            Color.parseColor("#FC0B101E"),
                            Color.parseColor("#FC121B33"),
                            Color.parseColor("#FC171536")
                        ),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
            )
            canvas.drawRoundRect(
                cardRect, radius, radius,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp(1.3f)
                    color = Color.parseColor("#70818CF8")
                }
            )

            val sidePad = dp(11f)
            val hdrBot = h * 0.25f
            val hdrCy = hdrBot * 0.54f

            // 1. Header Close Button (0..0.24 * w)
            val closeW = (w * 0.22f).coerceIn(dp(56f), dp(76f))
            val closeH = (hdrBot * 0.64f).coerceIn(dp(19f), dp(25f))
            val closeRect = RectF(sidePad, hdrCy - closeH * 0.5f, sidePad + closeW, hdrCy + closeH * 0.5f)
            drawPillBox(canvas, closeRect, dp(8f), "#26334E", "#3E527D", dp(1f))

            val closeTxt = if (isFa) "✕ بستن" else "✕ Back"
            val closePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(9.4f)
                textAlign = Paint.Align.CENTER
                color = Color.parseColor("#E2E8F0")
            }
            canvas.drawText(closeTxt, closeRect.centerX(), hdrCy + dp(3.4f), closePaint)

            // 2. Center Title + Page Counter (0.24..0.74 * w)
            val pageBadge = if (isFa) {
                "${UiDigitLocalizer.digits((pageIndex + 1).toString())}/${UiDigitLocalizer.digits(totalPages.toString())}"
            } else {
                "${pageIndex + 1}/$totalPages"
            }
            val titleTxt = if (isFa) "انتخاب سرور  •  $pageBadge" else "Select Server  •  $pageBadge"
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tfBold
                textSize = dp(10.6f)
                textAlign = Paint.Align.CENTER
                color = Color.parseColor("#F8FAFC")
            }
            canvas.drawText(titleTxt, w * 0.49f, hdrCy + dp(3.7f), titlePaint)

            // 3. Right Page Stepper [ ‹ | › ] (0.74..1.00 * w)
            val pagerLeft = w * 0.745f
            val pagerRight = w - sidePad
            val pagerRect = RectF(pagerLeft, hdrCy - closeH * 0.5f, pagerRight, hdrCy + closeH * 0.5f)
            drawPillBox(
                canvas,
                pagerRect,
                dp(8f),
                if (totalPages > 1) "#24818CF8" else "#1A243B",
                if (totalPages > 1) "#55818CF8" else "#2B3959",
                dp(1f)
            )
            val pagerMidX = (pagerRect.left + pagerRect.right) * 0.5f
            canvas.drawLine(
                pagerMidX, pagerRect.top + dp(4f), pagerMidX, pagerRect.bottom - dp(4f),
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#3594A3B8")
                    strokeWidth = dp(1f)
                }
            )
            val pagerChevHex = if (totalPages > 1) "#E2E8F0" else "#64748B"
            drawHorizontalChevron(canvas, (pagerRect.left + pagerMidX) * 0.5f, hdrCy, isLeft = true, dp(3.5f), dp(1.75f), pagerChevHex)
            drawHorizontalChevron(canvas, (pagerMidX + pagerRect.right) * 0.5f, hdrCy, isLeft = false, dp(3.5f), dp(1.75f), pagerChevHex)

            // 4. 2x2 Bento Grid of 4 Server Tiles (0.25..1.00 * h)
            val gridTop = hdrBot + dp(3f)
            val gridBot = h - dp(9f)
            val gapX = dp(7f)
            val gapY = dp(6f)
            val cellW = ((w - sidePad * 2f - gapX) * 0.5f).coerceAtLeast(dp(80f))
            val cellH = ((gridBot - gridTop - gapY) * 0.5f).coerceAtLeast(dp(26f))
            val isTallCell = cellH >= dp(36f)

            for (slotIdx in 0..3) {
                val r = slotIdx / 2
                val c = slotIdx % 2
                val cx0 = sidePad + c * (cellW + gapX)
                val cy0 = gridTop + r * (cellH + gapY)
                val tileRect = RectF(cx0, cy0, cx0 + cellW, cy0 + cellH)
                val item = pageItems.getOrNull(slotIdx)

                if (item == null) {
                    drawPillBox(canvas, tileRect, dp(10.5f), "#4011192C", "#1E2B48", dp(0.9f))
                    continue
                }

                val isSelected = item.id == activeServerId
                val fillHex = if (isSelected) {
                    if (state == TunnelState.CONNECTED) "#2610B981" else "#2B7C5CFC"
                } else {
                    "#C2162038"
                }
                val strokeHex = if (isSelected) {
                    if (state == TunnelState.CONNECTED) "#9910B981" else "#99818CF8"
                } else {
                    "#304269"
                }
                drawPillBox(canvas, tileRect, dp(10.5f), fillHex, strokeHex, if (isSelected) dp(1.35f) else dp(1f))

                val tCy = tileRect.centerY()
                val fW = dp(23f)
                val fH = dp(15.5f)
                val fRect = RectF(tileRect.left + dp(8f), tCy - fH * 0.5f, tileRect.left + dp(8f) + fW, tCy + fH * 0.5f)
                drawCountryFlagOrFallback(canvas, context, item.countryCode, fRect, dp(3.5f))

                // Active checkmark dot on right edge
                val rightReserve = if (isSelected) dp(18f) else dp(8f)
                if (isSelected) {
                    val dotCol = if (state == TunnelState.CONNECTED) "#34D399" else "#A5B4FC"
                    val dotCx = tileRect.right - dp(10.5f)
                    canvas.drawCircle(
                        dotCx, tCy, dp(4.2f),
                        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(dotCol) }
                    )
                }

                val txtStartX = fRect.right + dp(7.5f)
                val maxTxtW = (tileRect.right - rightReserve - txtStartX).coerceAtLeast(dp(30f))
                val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = tfBold
                    textSize = if (isTallCell) dp(10.5f) else dp(10.0f)
                    color = Color.parseColor(if (isSelected) "#FFFFFF" else "#E2E8F0")
                }

                if (isTallCell) {
                    canvas.drawText(ellipsizeText(item.name, namePaint, maxTxtW), txtStartX, tCy - dp(1.2f), namePaint)
                    val metaStr = if (item.latencyMs > 0) {
                        UiDigitLocalizer.digits("${item.latencyMs} ms")
                    } else {
                        item.protocolBadge
                    }
                    val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        typeface = tfBold
                        textSize = dp(8.3f)
                        color = Color.parseColor(if (item.latencyMs > 0) "#34D399" else "#94A3B8")
                    }
                    canvas.drawText(ellipsizeText(metaStr, metaPaint, maxTxtW), txtStartX, tCy + dp(10.0f), metaPaint)
                } else {
                    canvas.drawText(ellipsizeText(item.name, namePaint, maxTxtW), txtStartX, tCy + dp(3.7f), namePaint)
                }
            }

            return bmp
        }

        private data class Quint(val a: String, val b: String, val c: String, val d: String, val e: String)

        private fun drawCountryFlagOrFallback(
            canvas: Canvas,
            context: Context,
            countryCode: String,
            rect: RectF,
            rad: Float
        ) {
            val flagBmp = loadCountryFlagBitmap(context, countryCode)
            if (flagBmp != null) {
                drawRoundedBitmap(canvas, flagBmp, rect, rad)
                canvas.drawRoundRect(
                    rect, rad, rad,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = (rect.height() * 0.045f).coerceAtLeast(1f)
                        color = Color.parseColor("#44FFFFFF")
                    }
                )
            } else {
                drawPillBox(canvas, rect, rad, "#28818CF8", "#55818CF8", 1.5f)
            }
        }

        private fun drawHorizontalChevron(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            isLeft: Boolean,
            arm: Float,
            strokeW: Float,
            colorHex: String
        ) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = Color.parseColor(colorHex)
            }
            val path = Path()
            val dir = if (isLeft) -1f else 1f
            path.moveTo(cx - dir * arm * 0.45f, cy - arm)
            path.lineTo(cx + dir * arm * 0.55f, cy)
            path.lineTo(cx - dir * arm * 0.45f, cy + arm)
            canvas.drawPath(path, p)
        }

        private fun drawDownChevron(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            arm: Float,
            strokeW: Float,
            colorHex: String
        ) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = Color.parseColor(colorHex)
            }
            val path = Path()
            path.moveTo(cx - arm, cy - arm * 0.45f)
            path.lineTo(cx, cy + arm * 0.55f)
            path.lineTo(cx + arm, cy - arm * 0.45f)
            canvas.drawPath(path, p)
        }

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

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action.orEmpty()
        val appCtx = context.applicationContext ?: context
        val widgetId = intent.getIntExtra(EXTRA_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)

        when (action) {
            ACTION_OPEN_PICKER -> {
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    val (storage, profiles) = loadCleanProfiles(appCtx)
                    if (profiles.isNotEmpty()) {
                        val settings = storage.loadSettings()
                        val active = resolveActiveProfile(profiles, settings.selectedServerId, VpnStateBus.snapshot.value)
                        val curIdx = profiles.indexOfFirst { it.id == active?.id }.coerceAtLeast(0)
                        setPickerPage(appCtx, widgetId, curIdx / 4)
                        setPickerOpen(appCtx, widgetId, true)
                        updateSingleWidget(appCtx, AppWidgetManager.getInstance(appCtx), widgetId)
                    }
                }
                return
            }
            ACTION_CLOSE_PICKER -> {
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    setPickerOpen(appCtx, widgetId, false)
                    updateSingleWidget(appCtx, AppWidgetManager.getInstance(appCtx), widgetId)
                }
                return
            }
            ACTION_PREV_PAGE, ACTION_NEXT_PAGE -> {
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    val (_, profiles) = loadCleanProfiles(appCtx)
                    val totalPages = ((profiles.size + 3) / 4).coerceAtLeast(1)
                    if (totalPages > 1) {
                        val delta = if (action == ACTION_NEXT_PAGE) 1 else -1
                        val curPage = getPickerPage(appCtx, widgetId)
                        val nextPage = ((curPage + delta) % totalPages + totalPages) % totalPages
                        setPickerPage(appCtx, widgetId, nextPage)
                    }
                    setPickerOpen(appCtx, widgetId, true)
                    updateSingleWidget(appCtx, AppWidgetManager.getInstance(appCtx), widgetId)
                }
                return
            }
            ACTION_PREV_SERVER, ACTION_NEXT_SERVER -> {
                val (storage, profiles) = loadCleanProfiles(appCtx)
                if (profiles.isNotEmpty()) {
                    val settings = storage.loadSettings()
                    val active = resolveActiveProfile(profiles, settings.selectedServerId, VpnStateBus.snapshot.value)
                    val curIdx = profiles.indexOfFirst { it.id == active?.id }.coerceAtLeast(0)
                    val delta = if (action == ACTION_NEXT_SERVER) 1 else -1
                    val nextIdx = ((curIdx + delta) % profiles.size + profiles.size) % profiles.size
                    applyWidgetServerSelection(appCtx, profiles[nextIdx].id)
                    refreshAll(appCtx)
                }
                return
            }
            ACTION_PICK_SERVER -> {
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    setPickerOpen(appCtx, widgetId, false)
                }
                val targetId = intent.getStringExtra(EXTRA_TARGET_SERVER_ID).orEmpty()
                if (targetId.isNotBlank()) {
                    applyWidgetServerSelection(appCtx, targetId)
                }
                refreshAll(appCtx)
                return
            }
        }

        super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, id)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val prefs = context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE).edit()
        for (id in appWidgetIds) {
            prefs.remove("picker_open_$id")
            prefs.remove("picker_page_$id")
        }
        prefs.apply()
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
