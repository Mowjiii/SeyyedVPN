package com.seyyedvpn.client.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.os.Build
import android.widget.RemoteViews
import com.seyyedvpn.client.MainActivity
import com.seyyedvpn.client.R
import com.seyyedvpn.client.core.CountryDetector
import com.seyyedvpn.client.core.StorageManager
import com.seyyedvpn.client.model.SubscriptionItem
import com.seyyedvpn.client.model.UiDigitLocalizer

class SeyyedVpnWidgetProvider : AppWidgetProvider() {

    companion object {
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

            val views = RemoteViews(context.packageName, R.layout.widget_seyyedvpn)

            // Root click -> open MainActivity
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                5001,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openAppPi)

            // Quota & Remaining Days
            val acc = vault.account
            if (acc != null) {
                if (acc.totalBytes > 0L) {
                    val pct = ((acc.usedBytes.toDouble() / acc.totalBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                    views.setTextViewText(
                        R.id.widget_quota_text,
                        "${SubscriptionItem.formatBytes(acc.usedBytes)} / ${SubscriptionItem.formatBytes(acc.totalBytes)}"
                    )
                    views.setProgressBar(R.id.widget_quota_bar, 100, pct.coerceAtLeast(3), false)
                } else {
                    val unl = if (isFa) "نامحدود" else "Unlimited"
                    views.setTextViewText(R.id.widget_quota_text, "${SubscriptionItem.formatBytes(acc.usedBytes)} / $unl")
                    views.setProgressBar(R.id.widget_quota_bar, 100, 18, false)
                }

                if (acc.expireUnix > 0L) {
                    val diffMs = (acc.expireUnix * 1000L) - System.currentTimeMillis()
                    if (diffMs <= 0L) {
                        views.setTextViewText(R.id.widget_days_text, if (isFa) "منقضی شده" else "Expired")
                        views.setTextColor(R.id.widget_days_text, Color.parseColor("#FB7185"))
                    } else {
                        val days = ((diffMs / (1000L * 3600L * 24L)) + 1L).toInt()
                        val dStr = if (isFa) "${UiDigitLocalizer.digits(days.toString())} روز" else "${days}d left"
                        views.setTextViewText(R.id.widget_days_text, dStr)
                        views.setTextColor(R.id.widget_days_text, Color.parseColor(if (days <= 5) "#FBBF24" else "#34D399"))
                    }
                } else {
                    views.setTextViewText(R.id.widget_days_text, if (isFa) "نامحدود" else "Unlimited")
                    views.setTextColor(R.id.widget_days_text, Color.parseColor("#34D399"))
                }
            } else {
                views.setTextViewText(
                    R.id.widget_quota_text,
                    if (isFa) "وارد حساب کاربری شوید" else "Sign in to view quota"
                )
                views.setTextViewText(R.id.widget_days_text, "—")
                views.setProgressBar(R.id.widget_quota_bar, 100, 0, false)
            }

            // Connection Status & 1-Tap Action Button
            val selectedName = profiles.firstOrNull { it.id == settings.selectedServerId }?.name
                ?: profiles.firstOrNull()?.name
                ?: (if (isFa) "بهترین سرور" else "Best Server")

            when (snap.state) {
                TunnelState.CONNECTED -> {
                    views.setTextViewText(R.id.widget_status_badge, if (isFa) "● متصل" else "● LIVE")
                    views.setTextColor(R.id.widget_status_badge, Color.parseColor("#34D399"))
                    views.setInt(R.id.widget_status_badge, "setBackgroundResource", R.drawable.widget_pill_connected)

                    val srvTitle = snap.activeServerName.ifBlank { selectedName }
                    views.setTextViewText(R.id.widget_server_text, "🌐 $srvTitle")

                    views.setTextViewText(R.id.widget_action_btn, if (isFa) "⏹ قطع اتصال" else "⏹ Disconnect")
                    views.setTextColor(R.id.widget_action_btn, Color.parseColor("#FECDD3"))
                    views.setInt(R.id.widget_action_btn, "setBackgroundResource", R.drawable.widget_btn_disconnect)

                    val stopIntent = Intent(context, SeyyedVpnService::class.java).apply {
                        action = SeyyedVpnService.ACTION_DISCONNECT
                    }
                    val stopPi = PendingIntent.getService(
                        context,
                        5002,
                        stopIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_action_btn, stopPi)
                }

                TunnelState.CONNECTING -> {
                    views.setTextViewText(R.id.widget_status_badge, if (isFa) "◌ اتصال..." else "◌ Connecting")
                    views.setTextColor(R.id.widget_status_badge, Color.parseColor("#FBBF24"))
                    views.setInt(R.id.widget_status_badge, "setBackgroundResource", R.drawable.widget_pill_idle)

                    val srvTitle = snap.activeServerName.ifBlank { selectedName }
                    views.setTextViewText(R.id.widget_server_text, "⏳ $srvTitle")

                    views.setTextViewText(R.id.widget_action_btn, if (isFa) "✕ لغو" else "✕ Cancel")
                    views.setTextColor(R.id.widget_action_btn, Color.parseColor("#FECDD3"))
                    views.setInt(R.id.widget_action_btn, "setBackgroundResource", R.drawable.widget_btn_disconnect)

                    val stopIntent = Intent(context, SeyyedVpnService::class.java).apply {
                        action = SeyyedVpnService.ACTION_DISCONNECT
                    }
                    val stopPi = PendingIntent.getService(
                        context,
                        5002,
                        stopIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_action_btn, stopPi)
                }

                else -> {
                    views.setTextViewText(R.id.widget_status_badge, if (isFa) "○ قطع" else "○ Idle")
                    views.setTextColor(R.id.widget_status_badge, Color.parseColor("#94A3B8"))
                    views.setInt(R.id.widget_status_badge, "setBackgroundResource", R.drawable.widget_pill_idle)

                    views.setTextViewText(R.id.widget_server_text, "🌐 $selectedName")

                    views.setTextViewText(R.id.widget_action_btn, if (isFa) "⚡ اتصال سریع" else "⚡ Connect")
                    views.setTextColor(R.id.widget_action_btn, Color.WHITE)
                    views.setInt(R.id.widget_action_btn, "setBackgroundResource", R.drawable.widget_btn_connect)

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
                        views.setOnClickPendingIntent(R.id.widget_action_btn, connectPi)
                    } else {
                        views.setOnClickPendingIntent(R.id.widget_action_btn, openAppPi)
                    }
                }
            }

            mgr.updateAppWidget(widgetId, views)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, id)
        }
    }
}
