package com.seyyedvpn.client.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.seyyedvpn.client.MainActivity
import com.seyyedvpn.client.R
import com.seyyedvpn.client.core.BackendApi
import com.seyyedvpn.client.core.CountryDetector
import com.seyyedvpn.client.core.StorageManager
import com.seyyedvpn.client.model.ServerProfile
import com.seyyedvpn.client.model.SubscriptionItem
import com.seyyedvpn.client.model.UiDigitLocalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class SeyyedVpnWidgetProvider : AppWidgetProvider() {

    companion object {
        private const val WIDGET_PREFS = "seyyed_widget_ui_state"
        private const val ACTION_OPEN_PICKER = "com.seyyedvpn.client.WIDGET_OPEN_PICKER"
        private const val ACTION_CLOSE_PICKER = "com.seyyedvpn.client.WIDGET_CLOSE_PICKER"
        private const val ACTION_PICK_SERVER = "com.seyyedvpn.client.WIDGET_PICK_SERVER"
        private const val ACTION_REFRESH_QUOTA = "com.seyyedvpn.client.WIDGET_REFRESH_QUOTA"
        private const val ACTION_BEST_PING = "com.seyyedvpn.client.WIDGET_BEST_PING"
        private const val ACTION_BEST_SPEED = "com.seyyedvpn.client.WIDGET_BEST_SPEED"
        private const val ACTION_TOGGLE_VPN = "com.seyyedvpn.client.WIDGET_TOGGLE_VPN"

        fun updateAllWidgets(context: Context) = refreshAll(context)

        const val EXTRA_WIDGET_ID = "extra_widget_id"
        const val EXTRA_TARGET_SERVER_ID = "extra_target_server_id"

        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val quotaSyncBusy = AtomicBoolean(false)
        private val initializedWidgetIds = ConcurrentHashMap<Int, Boolean>()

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
                    startVpnServiceCompat(appCtx, targetServerId)
                }
            }
        }

        private fun startVpnServiceCompat(context: Context, serverId: String) {
            val intent = Intent(context, SeyyedVpnService::class.java).apply {
                action = SeyyedVpnService.ACTION_CONNECT
                putExtra(SeyyedVpnService.EXTRA_SERVER_ID, serverId)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun refreshAll(context: Context) {
            val appCtx = context.applicationContext ?: context
            SeyyedVpnTileService.requestTileSync(appCtx)
            try {
                val mgr = AppWidgetManager.getInstance(appCtx)
                val ids = mgr.getAppWidgetIds(ComponentName(appCtx, SeyyedVpnWidgetProvider::class.java))
                if (ids != null && ids.isNotEmpty()) {
                    mgr.notifyAppWidgetViewDataChanged(ids, R.id.widget_server_listview)
                    for (id in ids) {
                        val forceFull = initializedWidgetIds[id] != true
                        updateSingleWidget(appCtx, mgr, id, fullBind = forceFull, flipToChild = null)
                    }
                }
            } catch (_: Exception) {
            }
        }

        fun refreshLiveTelemetry(context: Context) {
            val appCtx = context.applicationContext ?: context
            try {
                val mgr = AppWidgetManager.getInstance(appCtx)
                val ids = mgr.getAppWidgetIds(ComponentName(appCtx, SeyyedVpnWidgetProvider::class.java))
                if (ids != null && ids.isNotEmpty()) {
                    for (id in ids) {
                        if (isPickerOpen(appCtx, id)) continue
                        val forceFull = initializedWidgetIds[id] != true
                        updateSingleWidget(appCtx, mgr, id, fullBind = forceFull, flipToChild = null)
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
            actionStr: String
        ): PendingIntent {
            val intent = Intent(context, SeyyedVpnWidgetProvider::class.java).apply {
                action = actionStr
                putExtra(EXTRA_WIDGET_ID, widgetId)
            }
            return PendingIntent.getBroadcast(
                context,
                reqCode(widgetId, offset),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun makeVpnConnectServicePi(context: Context, reqId: Int, serverId: String): PendingIntent {
            val intent = Intent(context, SeyyedVpnService::class.java).apply {
                action = SeyyedVpnService.ACTION_CONNECT
                putExtra(SeyyedVpnService.EXTRA_SERVER_ID, serverId)
            }
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    context,
                    reqId,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    context,
                    reqId,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
        }

        private fun formatElapsed(connectedSinceMs: Long): String {
            if (connectedSinceMs <= 0L) return "00:00"
            val totalSec = ((System.currentTimeMillis() - connectedSinceMs) / 1000L).coerceAtLeast(0L)
            val hrs = totalSec / 3600L
            val mins = (totalSec % 3600L) / 60L
            val secs = totalSec % 60L
            val raw = if (hrs > 0L) {
                String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
            } else {
                String.format(Locale.US, "%02d:%02d", mins, secs)
            }
            return UiDigitLocalizer.digits(raw)
        }

        private fun updateSingleWidget(
            context: Context,
            mgr: AppWidgetManager,
            widgetId: Int,
            fullBind: Boolean,
            flipToChild: Int?
        ) {
            val storage = StorageManager(context)
            val settings = storage.loadSettings()
            val isFa = settings.language == "fa"
            UiDigitLocalizer.isPersianUi = isFa

            val vault = storage.loadVault()
            val snap = VpnStateBus.snapshot.value
            val profiles = (vault.accountProfiles + vault.externalProfiles).toMutableList()
            CountryDetector.applyCleanCountryNames(profiles, settings.language)

            val activeProfile = resolveActiveProfile(profiles, settings.selectedServerId, snap)
            val canPickInWidget = vault.sessionToken.isNotBlank() && profiles.isNotEmpty()
            var pickerOpen = canPickInWidget && isPickerOpen(context, widgetId)
            if (!canPickInWidget && isPickerOpen(context, widgetId)) {
                setPickerOpen(context, widgetId, false)
                pickerOpen = false
            }

            val opts = try { mgr.getAppWidgetOptions(widgetId) } catch (_: Exception) { null }
            val minW = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 340)?.takeIf { it > 160 } ?: 340
            val wDp = minW.coerceIn(290, 520).toFloat()
            val leftW = (wDp - 126f).coerceAtLeast(175f)
            val srvTextMaxW = (leftW - 118f).coerceAtLeast(82f)
            val segMaxW = ((leftW - 16f) * 0.5f).coerceAtLeast(72f)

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

            // 1. Surface Theme + Bi-color Vazirmatn Brand
            val bgRes = when (snap.state) {
                TunnelState.CONNECTED -> R.drawable.widget_glass_bg_connected
                TunnelState.CONNECTING -> R.drawable.widget_glass_bg_connecting
                else -> R.drawable.widget_glass_bg
            }
            views.setInt(R.id.widget_root, "setBackgroundResource", bgRes)
            views.setImageViewBitmap(R.id.widget_brand_img, WidgetTextRenderer.renderBrand(context, 11.8f))

            // 2. Power Orb & Live Status Pill (100% Vazirmatn Font)
            when (snap.state) {
                TunnelState.CONNECTED -> {
                    views.setInt(R.id.widget_orb_btn, "setBackgroundResource", R.drawable.widget_orb_connected)
                    views.setViewVisibility(R.id.widget_orb_halo_connected, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_orb_halo_connecting, View.GONE)
                    views.setInt(R.id.widget_status_pill, "setBackgroundResource", R.drawable.widget_pill_connected)
                    views.setImageViewResource(R.id.widget_status_dot, R.drawable.ic_widget_dot)
                    views.setViewVisibility(R.id.widget_status_dot, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_status_spinner, View.GONE)

                    views.setImageViewBitmap(
                        R.id.widget_status_text_img,
                        WidgetTextRenderer.render(context, if (isFa) "متصل" else "LIVE", 9.6f, "#6EE7B7", true, 75f)
                    )
                    views.setImageViewBitmap(
                        R.id.widget_power_label_img,
                        WidgetTextRenderer.render(context, if (isFa) "قطع اتصال" else "Disconnect", 10.8f, "#A7F3D0", true, 84f)
                    )
                    val speedStr = if (snap.downBps > 0L) {
                        "↓ ${SubscriptionItem.formatBytes(snap.downBps)}/s"
                    } else {
                        formatElapsed(snap.connectedSinceMs)
                    }
                    views.setImageViewBitmap(
                        R.id.widget_power_sub_img,
                        WidgetTextRenderer.render(context, speedStr, 9.4f, "#6EE7B7", true, 84f, forceLtr = true)
                    )
                }
                TunnelState.CONNECTING -> {
                    views.setInt(R.id.widget_orb_btn, "setBackgroundResource", R.drawable.widget_orb_connecting)
                    views.setViewVisibility(R.id.widget_orb_halo_connected, View.GONE)
                    views.setViewVisibility(R.id.widget_orb_halo_connecting, View.VISIBLE)
                    views.setInt(R.id.widget_status_pill, "setBackgroundResource", R.drawable.widget_pill_connecting)
                    views.setViewVisibility(R.id.widget_status_dot, View.GONE)
                    views.setViewVisibility(R.id.widget_status_spinner, View.VISIBLE)

                    views.setImageViewBitmap(
                        R.id.widget_status_text_img,
                        WidgetTextRenderer.render(context, if (isFa) "در حال اتصال" else "CONNECTING", 9.5f, "#FDE68A", true, 82f)
                    )
                    views.setImageViewBitmap(
                        R.id.widget_power_label_img,
                        WidgetTextRenderer.render(context, if (isFa) "لغو اتصال" else "Cancel", 10.8f, "#FDE68A", true, 84f)
                    )
                    val hintShort = snap.connectingHint.ifBlank { if (isFa) "در حال برقراری..." else "Connecting..." }
                    views.setImageViewBitmap(
                        R.id.widget_power_sub_img,
                        WidgetTextRenderer.render(context, hintShort, 9.0f, "#FCD34D", true, 84f)
                    )
                }
                else -> {
                    views.setInt(R.id.widget_orb_btn, "setBackgroundResource", R.drawable.widget_orb_idle)
                    views.setViewVisibility(R.id.widget_orb_halo_connected, View.GONE)
                    views.setViewVisibility(R.id.widget_orb_halo_connecting, View.GONE)
                    views.setInt(R.id.widget_status_pill, "setBackgroundResource", R.drawable.widget_pill_idle)
                    views.setViewVisibility(R.id.widget_status_spinner, View.GONE)
                    views.setViewVisibility(R.id.widget_status_dot, View.VISIBLE)

                    if (snap.state == TunnelState.ERROR) {
                        views.setImageViewResource(R.id.widget_status_dot, R.drawable.ic_widget_dot_rose)
                        views.setImageViewBitmap(
                            R.id.widget_status_text_img,
                            WidgetTextRenderer.render(context, if (isFa) "خطای اتصال" else "RETRY", 9.6f, "#FDA4AF", true, 80f)
                        )
                    } else {
                        views.setImageViewResource(R.id.widget_status_dot, R.drawable.ic_widget_dot_slate)
                        views.setImageViewBitmap(
                            R.id.widget_status_text_img,
                            WidgetTextRenderer.render(context, if (isFa) "آماده" else "READY", 9.6f, "#CBD5E1", true, 75f)
                        )
                    }

                    views.setImageViewBitmap(
                        R.id.widget_power_label_img,
                        WidgetTextRenderer.render(context, if (isFa) "اتصال سریع" else "Connect", 10.8f, "#E2E8F0", true, 84f)
                    )
                    val idleSub = if (settings.smartAutoBest) {
                        if (isFa) "⚡ انتخاب هوشمند" else "⚡ Smart Auto"
                    } else if ((activeProfile?.latencyMs ?: 0) > 0) {
                        UiDigitLocalizer.digits("${activeProfile?.latencyMs} ms")
                    } else {
                        if (isFa) "آماده اتصال" else "Tap Orb"
                    }
                    views.setImageViewBitmap(
                        R.id.widget_power_sub_img,
                        WidgetTextRenderer.render(
                            context,
                            idleSub,
                            9.3f,
                            "#94A3B8",
                            true,
                            84f,
                            forceLtr = (activeProfile?.latencyMs ?: 0) > 0 && !settings.smartAutoBest
                        )
                    )
                }
            }

            // 3. Refresh Quota Spinner State
            val syncing = quotaSyncBusy.get()
            views.setViewVisibility(R.id.widget_refresh_icon, if (syncing) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.widget_refresh_spinner, if (syncing) View.VISIBLE else View.GONE)

            // 4. Selected Server Strip + Crisp Rounded Flag + ISP Health Subtitle (Vazirmatn!)
            val cc = activeProfile?.countryCode ?: "GL"
            views.setImageViewBitmap(R.id.widget_flag_img, WidgetFlagCache.getRoundedFlag(context, cc))
            val srvName = (if (snap.state == TunnelState.CONNECTED && snap.activeServerName.isNotBlank()) {
                snap.activeServerName
            } else {
                activeProfile?.name
            }) ?: (if (isFa) "انتخاب سرور" else "Select Server")

            views.setImageViewBitmap(
                R.id.widget_server_name_img,
                WidgetTextRenderer.render(context, srvName, 13.0f, "#F8FAFC", true, srvTextMaxW)
            )

            val ispBadge = activeProfile?.serverKey?.takeIf { it.isNotBlank() }?.let {
                BackendApi.cachedIspHealthMap[it]
            }
            val metaParts = ArrayList<String>(2)
            if (ispBadge != null) {
                metaParts.add(if (isFa) ispBadge.labelFa else ispBadge.labelEn)
            } else {
                metaParts.add(activeProfile?.protocolBadge ?: "VLESS")
            }
            if ((activeProfile?.latencyMs ?: 0) > 0) {
                metaParts.add("\u200E${UiDigitLocalizer.digits("${activeProfile?.latencyMs} ms")}")
            } else if (ispBadge == null) {
                metaParts.add(if (isFa) "لیست سرورها" else "Tap list")
            }
            val metaText = metaParts.joinToString(" • ")
            val metaColor = when {
                ispBadge?.status == "outage" -> "#FB7185"
                ispBadge?.status == "degraded" -> "#FBBF24"
                ispBadge?.status == "excellent" -> "#34D399"
                (activeProfile?.latencyMs ?: 0) in 1..200 -> "#34D399"
                else -> "#94A3B8"
            }
            views.setImageViewBitmap(
                R.id.widget_server_meta_img,
                WidgetTextRenderer.render(context, metaText, 9.7f, metaColor, false, srvTextMaxW)
            )
            views.setImageViewBitmap(
                R.id.widget_server_list_label_img,
                WidgetTextRenderer.render(context, if (isFa) "سرورها" else "Servers", 9.6f, "#C7D2FE", true, 64f)
            )

            // 5. Twin Smart Quick-Connect Buttons (Vazirmatn Bold)
            views.setImageViewBitmap(
                R.id.widget_txt_best_ping_img,
                WidgetTextRenderer.render(context, if (isFa) "⚡ بهترین پینگ" else "⚡ Best Ping", 10.0f, "#C7D2FE", true, segMaxW)
            )
            views.setImageViewBitmap(
                R.id.widget_txt_best_speed_img,
                WidgetTextRenderer.render(context, if (isFa) "🚀 بهترین سرعت" else "🚀 Best Speed", 10.0f, "#A5F3FC", true, segMaxW)
            )

            // 6. Live Quota Display (Vazirmatn Bold, tabular-nums)
            val account = vault.account
            if (account != null) {
                val isTunnelLive = snap.state == TunnelState.CONNECTED || snap.state == TunnelState.CONNECTING
                val liveUsed = BackendApi.computeLiveUsedBytes(account.usedBytes, isTunnelLive, snap.sessionBytes)
                val cappedUsed = if (account.totalBytes > 0L) liveUsed.coerceAtMost(account.totalBytes) else liveUsed
                val pctMilli = if (account.totalBytes > 0L) {
                    ((cappedUsed.toDouble() / account.totalBytes.toDouble()) * 1000.0).toInt().coerceIn(24, 1000)
                } else {
                    220
                }
                val quotaLine = if (account.totalBytes > 0L) {
                    "${SubscriptionItem.formatBytes(cappedUsed)} / ${SubscriptionItem.formatBytes(account.totalBytes)}"
                } else {
                    val unl = if (isFa) "نامحدود" else "Unlimited"
                    "${SubscriptionItem.formatBytes(cappedUsed)} / $unl"
                }

                var daysLine = if (isFa) "نامحدود" else "Unlimited"
                var daysColor = "#34D399"
                if (account.expireUnix > 0L) {
                    val diffMs = (account.expireUnix * 1000L) - System.currentTimeMillis()
                    if (diffMs <= 0L) {
                        daysLine = if (isFa) "منقضی" else "Expired"
                        daysColor = "#FB7185"
                    } else {
                        val days = ((diffMs / (1000L * 3600L * 24L)) + 1L).toInt()
                        daysLine = if (isFa) "${UiDigitLocalizer.digits(days.toString())} روز" else "${days}d left"
                        daysColor = if (days <= 5) "#FBBF24" else "#34D399"
                    }
                }
                val rightSummary = if (syncing) {
                    if (isFa) "همگام‌سازی..." else "Syncing..."
                } else {
                    daysLine
                }

                views.setImageViewBitmap(
                    R.id.widget_quota_text_img,
                    WidgetTextRenderer.render(context, quotaLine, 10.5f, "#E2E8F0", true, (leftW - 58f).coerceAtLeast(95f), forceLtr = true)
                )
                views.setImageViewBitmap(
                    R.id.widget_days_text_img,
                    WidgetTextRenderer.render(context, rightSummary, 10.0f, if (syncing) "#818CF8" else daysColor, true, 76f)
                )

                val isCrit = account.totalBytes > 0L && pctMilli >= 800
                if (isCrit) {
                    views.setViewVisibility(R.id.widget_quota_progress, View.GONE)
                    views.setViewVisibility(R.id.widget_quota_progress_crit, View.VISIBLE)
                    views.setProgressBar(R.id.widget_quota_progress_crit, 1000, pctMilli, false)
                } else {
                    views.setViewVisibility(R.id.widget_quota_progress, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_quota_progress_crit, View.GONE)
                    views.setProgressBar(R.id.widget_quota_progress, 1000, pctMilli, false)
                }
            } else {
                views.setImageViewBitmap(
                    R.id.widget_quota_text_img,
                    WidgetTextRenderer.render(context, if (isFa) "برای ورود کلیک کنید" else "Tap to sign in", 10.4f, "#E2E8F0", true, 150f)
                )
                views.setImageViewBitmap(
                    R.id.widget_days_text_img,
                    WidgetTextRenderer.render(context, "—", 10.0f, "#94A3B8", true, 40f)
                )
                views.setViewVisibility(R.id.widget_quota_progress, View.VISIBLE)
                views.setViewVisibility(R.id.widget_quota_progress_crit, View.GONE)
                views.setProgressBar(R.id.widget_quota_progress, 1000, 30, false)
            }

            // 7. Picker Header Labels (Vazirmatn Bold)
            views.setImageViewBitmap(
                R.id.widget_picker_back_img,
                WidgetTextRenderer.render(context, if (isFa) "بازگشت" else "Back", 10.0f, "#E2E8F0", true, 64f)
            )
            val pickerTitle = if (isFa) {
                UiDigitLocalizer.digits("انتخاب سرور (${profiles.size})")
            } else {
                "Select Server (${profiles.size})"
            }
            views.setImageViewBitmap(
                R.id.widget_picker_title_img,
                WidgetTextRenderer.render(context, pickerTitle, 11.4f, "#F8FAFC", true, (wDp - 175f).coerceAtLeast(110f))
            )
            views.setImageViewBitmap(
                R.id.widget_picker_best_img,
                WidgetTextRenderer.render(context, if (isFa) "⚡ بهترین پینگ" else "⚡ Best Ping", 9.6f, "#C7D2FE", true, 96f)
            )
            views.setTextViewText(
                R.id.widget_server_empty,
                if (isFa) "سروری برای نمایش موجود نیست" else "No servers available"
            )

            // 8. Click PendingIntents & RemoteViews Adapter
            views.setOnClickPendingIntent(R.id.widget_brand_zone, openAppPi)
            views.setOnClickPendingIntent(R.id.widget_quota_zone, openAppPi)

            if (canPickInWidget) {
                views.setOnClickPendingIntent(
                    R.id.widget_btn_refresh_quota,
                    makeSelfBroadcastPi(context, widgetId, 16, ACTION_REFRESH_QUOTA)
                )
                views.setOnClickPendingIntent(
                    R.id.widget_server_selector_row,
                    makeSelfBroadcastPi(context, widgetId, 10, ACTION_OPEN_PICKER)
                )
                views.setOnClickPendingIntent(
                    R.id.widget_picker_back,
                    makeSelfBroadcastPi(context, widgetId, 11, ACTION_CLOSE_PICKER)
                )
            } else {
                views.setOnClickPendingIntent(R.id.widget_btn_refresh_quota, openAppPi)
                views.setOnClickPendingIntent(R.id.widget_server_selector_row, openAppPi)
                views.setOnClickPendingIntent(R.id.widget_picker_back, openAppPi)
            }

            val vpnReady = try { VpnService.prepare(context) == null } catch (_: Exception) { false }
            if (vpnReady && canPickInWidget) {
                views.setOnClickPendingIntent(
                    R.id.widget_btn_best_ping,
                    makeSelfBroadcastPi(context, widgetId, 17, ACTION_BEST_PING)
                )
                views.setOnClickPendingIntent(
                    R.id.widget_btn_best_speed,
                    makeSelfBroadcastPi(context, widgetId, 18, ACTION_BEST_SPEED)
                )
                views.setOnClickPendingIntent(
                    R.id.widget_picker_best_ping,
                    makeSelfBroadcastPi(context, widgetId, 19, ACTION_BEST_PING)
                )
            } else {
                views.setOnClickPendingIntent(R.id.widget_btn_best_ping, openAppPi)
                views.setOnClickPendingIntent(R.id.widget_btn_best_speed, openAppPi)
                views.setOnClickPendingIntent(R.id.widget_picker_best_ping, openAppPi)
            }

            // Always use a live toggle broadcast so the widget NEVER has an inverted Connect/Disconnect PendingIntent!
            val toggleIntent = Intent(context, SeyyedVpnWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_VPN
                putExtra(EXTRA_WIDGET_ID, widgetId)
            }
            val togglePi = PendingIntent.getBroadcast(
                context,
                reqCode(widgetId, 2),
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_orb_btn, togglePi)

            val showPicker = if (flipToChild != null) flipToChild == 1 else pickerOpen
            views.setViewVisibility(R.id.widget_panel_main, if (showPicker) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.widget_panel_picker, if (showPicker) View.VISIBLE else View.GONE)

            if (fullBind) {
                val svcIntent = Intent(context, SeyyedVpnWidgetListService::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                    data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
                }
                views.setRemoteAdapter(R.id.widget_server_listview, svcIntent)
                views.setEmptyView(R.id.widget_server_listview, R.id.widget_server_empty)

                val pickTemplateIntent = Intent(context, SeyyedVpnWidgetProvider::class.java).apply {
                    action = ACTION_PICK_SERVER
                    putExtra(EXTRA_WIDGET_ID, widgetId)
                }
                val mutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_MUTABLE
                } else {
                    0
                }
                val pickTemplatePi = PendingIntent.getBroadcast(
                    context,
                    reqCode(widgetId, 30),
                    pickTemplateIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
                )
                views.setPendingIntentTemplate(R.id.widget_server_listview, pickTemplatePi)

                initializedWidgetIds[widgetId] = true
                mgr.updateAppWidget(widgetId, views)
            } else {
                mgr.partiallyUpdateAppWidget(widgetId, views)
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action.orEmpty()
        val appCtx = context.applicationContext ?: context
        val widgetId = intent.getIntExtra(EXTRA_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)

        when (action) {
            ACTION_OPEN_PICKER -> {
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    setPickerOpen(appCtx, widgetId, true)
                    val mgr = AppWidgetManager.getInstance(appCtx)
                    mgr.notifyAppWidgetViewDataChanged(intArrayOf(widgetId), R.id.widget_server_listview)
                    val forceFull = initializedWidgetIds[widgetId] != true
                    updateSingleWidget(appCtx, mgr, widgetId, fullBind = forceFull, flipToChild = 1)
                }
                return
            }
            ACTION_CLOSE_PICKER -> {
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    setPickerOpen(appCtx, widgetId, false)
                    val mgr = AppWidgetManager.getInstance(appCtx)
                    val forceFull = initializedWidgetIds[widgetId] != true
                    updateSingleWidget(appCtx, mgr, widgetId, fullBind = forceFull, flipToChild = 0)
                }
                return
            }
            ACTION_PICK_SERVER -> {
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    setPickerOpen(appCtx, widgetId, false)
                    val mgr = AppWidgetManager.getInstance(appCtx)
                    val forceFull = initializedWidgetIds[widgetId] != true
                    updateSingleWidget(appCtx, mgr, widgetId, fullBind = forceFull, flipToChild = 0)
                }
                val targetId = intent.getStringExtra(EXTRA_TARGET_SERVER_ID).orEmpty()
                if (targetId.isNotBlank()) {
                    applyWidgetServerSelection(appCtx, targetId)
                }
                refreshAll(appCtx)
                return
            }
            ACTION_TOGGLE_VPN -> {
                val snap = VpnStateBus.snapshot.value
                val storage = StorageManager(appCtx)
                val settings = storage.loadSettings()
                val vault = storage.loadVault()
                val profiles = vault.accountProfiles + vault.externalProfiles
                if (snap.state == TunnelState.CONNECTED || snap.state == TunnelState.CONNECTING) {
                    VpnStateBus.update {
                        it.copy(
                            state = TunnelState.DISCONNECTED,
                            downBps = 0L,
                            upBps = 0L,
                            lastError = ""
                        )
                    }
                    refreshLiveTelemetry(appCtx)
                    val stopIntent = Intent(appCtx, SeyyedVpnService::class.java).apply {
                        this.action = SeyyedVpnService.ACTION_DISCONNECT
                    }
                    try { appCtx.startService(stopIntent) } catch (_: Exception) {}
                } else {
                    val vpnReady = try { VpnService.prepare(appCtx) == null } catch (_: Exception) { false }
                    if (vpnReady && vault.sessionToken.isNotBlank() && profiles.isNotEmpty()) {
                        val targetId = if (settings.smartAutoBest) {
                            SeyyedVpnService.SERVER_ID_SMART_AUTO
                        } else {
                            settings.selectedServerId.ifBlank { profiles.first().id }
                        }
                        VpnStateBus.update {
                            it.copy(
                                state = TunnelState.CONNECTING,
                                lastError = ""
                            )
                        }
                        refreshLiveTelemetry(appCtx)
                        startVpnServiceCompat(appCtx, targetId)
                    } else {
                        val i = Intent(appCtx, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        appCtx.startActivity(i)
                    }
                }
                return
            }
            ACTION_BEST_PING -> {
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    setPickerOpen(appCtx, widgetId, false)
                    val mgr = AppWidgetManager.getInstance(appCtx)
                    val forceFull = initializedWidgetIds[widgetId] != true
                    updateSingleWidget(appCtx, mgr, widgetId, fullBind = forceFull, flipToChild = 0)
                }
                val storage = StorageManager(appCtx)
                val vault = storage.loadVault()
                val vpnReady = try { VpnService.prepare(appCtx) == null } catch (_: Exception) { false }
                if (vpnReady && vault.sessionToken.isNotBlank() && (vault.accountProfiles.isNotEmpty() || vault.externalProfiles.isNotEmpty())) {
                    VpnStateBus.update {
                        it.copy(
                            state = TunnelState.CONNECTING,
                            connectingHint = if (storage.loadSettings().language == "fa") "⚡ اسکن بهترین پینگ..." else "⚡ Scanning best ping...",
                            lastError = ""
                        )
                    }
                    refreshLiveTelemetry(appCtx)
                    startVpnServiceCompat(appCtx, SeyyedVpnService.SERVER_ID_BEST_PING)
                } else {
                    val i = Intent(appCtx, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    appCtx.startActivity(i)
                }
                return
            }
            ACTION_BEST_SPEED -> {
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    setPickerOpen(appCtx, widgetId, false)
                    val mgr = AppWidgetManager.getInstance(appCtx)
                    val forceFull = initializedWidgetIds[widgetId] != true
                    updateSingleWidget(appCtx, mgr, widgetId, fullBind = forceFull, flipToChild = 0)
                }
                val storage = StorageManager(appCtx)
                val vault = storage.loadVault()
                val vpnReady = try { VpnService.prepare(appCtx) == null } catch (_: Exception) { false }
                if (vpnReady && vault.sessionToken.isNotBlank() && (vault.accountProfiles.isNotEmpty() || vault.externalProfiles.isNotEmpty())) {
                    VpnStateBus.update {
                        it.copy(
                            state = TunnelState.CONNECTING,
                            connectingHint = if (storage.loadSettings().language == "fa") "🚀 اسکن بهترین سرعت..." else "🚀 Scanning best speed...",
                            lastError = ""
                        )
                    }
                    refreshLiveTelemetry(appCtx)
                    startVpnServiceCompat(appCtx, SeyyedVpnService.SERVER_ID_BEST_SPEED)
                } else {
                    val i = Intent(appCtx, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    appCtx.startActivity(i)
                }
                return
            }
            ACTION_REFRESH_QUOTA -> {
                if (!quotaSyncBusy.compareAndSet(false, true)) return
                refreshLiveTelemetry(appCtx)
                val pendingResult = goAsync()
                widgetScope.launch {
                    try {
                        val storage = StorageManager(appCtx)
                        val settings = storage.loadSettings()
                        val vault = storage.loadVault()
                        if (vault.sessionToken.isNotBlank()) {
                            val devId = vault.boundDeviceId.ifBlank { settings.deviceId }
                            val res = BackendApi.syncSession(vault.sessionToken, devId, forceFresh = true)
                            val prevById = vault.accountProfiles.associateBy { it.id }
                            for (p in res.lockedProfiles) {
                                prevById[p.id]?.let { old ->
                                    if (p.latencyMs <= 0 && old.latencyMs > 0) p.latencyMs = old.latencyMs
                                    if (p.downMBps <= 0.0 && old.downMBps > 0.0) p.downMBps = old.downMBps
                                }
                            }
                            vault.sessionToken = res.sessionToken.ifBlank { vault.sessionToken }
                            vault.account = res.account
                            vault.accountProfiles.clear()
                            vault.accountProfiles.addAll(res.lockedProfiles)
                            storage.saveVault(vault)
                        }
                    } catch (_: Exception) {
                    } finally {
                        quotaSyncBusy.set(false)
                        refreshAll(appCtx)
                        try { pendingResult.finish() } catch (_: Exception) {}
                    }
                }
                return
            }
        }

        super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val appCtx = context.applicationContext ?: context
        appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_server_listview)
        for (id in appWidgetIds) {
            updateSingleWidget(appCtx, appWidgetManager, id, fullBind = true, flipToChild = null)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val prefs = context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE).edit()
        for (id in appWidgetIds) {
            prefs.remove("picker_open_$id")
            initializedWidgetIds.remove(id)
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
        val appCtx = context.applicationContext ?: context
        updateSingleWidget(appCtx, appWidgetManager, appWidgetId, fullBind = true, flipToChild = null)
    }
}
