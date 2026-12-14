package com.seyyedvpn.client.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.seyyedvpn.client.MainActivity
import com.seyyedvpn.client.R
import com.seyyedvpn.client.core.BackendApi
import com.seyyedvpn.client.core.ResilientDnsHttps
import com.seyyedvpn.client.model.AccountQuota
import com.seyyedvpn.client.model.UiDigitLocalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter

object SeyyedPushManager {
    private const val PREFS = "seyyed_push_prefs"
    private const val KEY_FCM_TOKEN = "fcm_token"
    private const val KEY_LAST_NOTIF_ID = "last_notif_id"
    private const val KEY_PROMPTED_ONCE = "notif_prompted_once"

    const val CHANNEL_ALERTS = "seyyed_alerts"
    const val CHANNEL_PROMOS = "seyyed_promos"

    fun hasNotificationPermission(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        }
    }

    fun wasPromptedOnce(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PROMPTED_ONCE, false)

    fun markPromptedOnce(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PROMPTED_ONCE, true).apply()
    }

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val alerts = NotificationChannel(
            CHANNEL_ALERTS,
            "هشدار اشتراک و حجم",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "یادآوری خودکار پایان زمان یا حجم اشتراک Seyyed"
        }
        val promos = NotificationChannel(
            CHANNEL_PROMOS,
            "اطلاعیه‌ها و تخفیف‌ها",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "پیام‌ها، اطلاعیه‌ها و پیشنهادهای ویژه از طرف مدیریت"
        }
        nm.createNotificationChannel(alerts)
        nm.createNotificationChannel(promos)
    }

    fun showNotification(
        ctx: Context,
        title: String,
        body: String,
        isAlert: Boolean = false,
        notifId: Int = (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
    ) {
        if (!hasNotificationPermission(ctx)) return
        ensureChannels(ctx)

        val intent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getActivity(ctx, notifId, intent, piFlags)

        val channelId = if (isAlert) CHANNEL_ALERTS else CHANNEL_PROMOS
        val builder = NotificationCompat.Builder(ctx, channelId)
            .setSmallIcon(R.drawable.ic_seyyed_notif)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(if (isAlert) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)

        try {
            NotificationManagerCompat.from(ctx).notify(notifId, builder.build())
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }
    }

    fun saveFcmTokenLocally(ctx: Context, token: String) {
        if (token.isBlank()) return
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_FCM_TOKEN, token.trim()).apply()
    }

    fun tryFetchAndUploadFcmToken(ctx: Context, sessionToken: String) {
        if (sessionToken.isBlank()) return
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val tok = task.result?.trim().orEmpty()
                    if (tok.isNotEmpty()) {
                        saveFcmTokenLocally(ctx, tok)
                        Thread { uploadFcmTokenSync(sessionToken, tok) }.start()
                    }
                }
            }
        } catch (_: Throwable) {
            // FirebaseApp not initialized yet (google-services.json not added); fallback poller still works cleanly!
        }
    }

    fun uploadFcmTokenSync(sessionToken: String, fcmToken: String) {
        if (sessionToken.isBlank() || fcmToken.isBlank()) return
        try {
            val conn = ResilientDnsHttps.openConnection("${BackendApi.BASE_URL}/api/v1/client/push-token", 8000, 8000)
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer $sessionToken")
            conn.setRequestProperty("Content-Type", "application/json")
            val payload = JSONObject().put("fcm_token", fcmToken).toString()
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
            conn.responseCode
            conn.disconnect()
        } catch (_: Exception) {
        }
    }

    suspend fun syncPendingNotifications(
        ctx: Context,
        sessionToken: String,
        account: AccountQuota?,
        isFa: Boolean
    ) = withContext(Dispatchers.IO) {
        if (sessionToken.isBlank() || !hasNotificationPermission(ctx)) return@withContext
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastId = prefs.getLong(KEY_LAST_NOTIF_ID, 0L)

        try {
            val url = "${BackendApi.BASE_URL}/api/v1/client/notifications/pending?since_id=$lastId"
            val conn = ResilientDnsHttps.openConnection(url, 8000, 8000)
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $sessionToken")
            if (conn.responseCode == 200) {
                val raw = conn.inputStream.bufferedReader().use { it.readText() }
                val root = JSONObject(raw)
                val arr = root.optJSONArray("notifications")
                var maxSeen = lastId
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val id = item.optLong("id", 0L)
                        val title = item.optString("title", "").trim()
                        val body = item.optString("body", "").trim()
                        val kind = item.optString("kind", "promo")
                        if (id > maxSeen) maxSeen = id
                        if (title.isNotEmpty() || body.isNotEmpty()) {
                            showNotification(
                                ctx = ctx,
                                title = title.ifEmpty { "Seyyed" },
                                body = body,
                                isAlert = kind == "alert",
                                notifId = (20000 + (id % 50000)).toInt()
                            )
                        }
                    }
                }
                if (maxSeen > lastId) {
                    prefs.edit().putLong(KEY_LAST_NOTIF_ID, maxSeen).apply()
                }

                // Local threshold safeguard using backend's configured warn_days_before & warn_quota_gb
                val autoEnabled = root.optBoolean("auto_alerts_enabled", true)
                val warnDays = root.optInt("warn_days_before", 3)
                val warnGb = root.optDouble("warn_quota_gb", 2.0)
                if (autoEnabled && account != null) {
                    checkLocalSubscriptionAlerts(ctx, prefs, account, warnDays, warnGb, isFa)
                }
            }
            conn.disconnect()
        } catch (_: Exception) {
        }
    }

    private fun checkLocalSubscriptionAlerts(
        ctx: Context,
        prefs: android.content.SharedPreferences,
        acc: AccountQuota,
        warnDays: Int,
        warnGb: Double,
        isFa: Boolean
    ) {
        val nowMs = System.currentTimeMillis()
        if (warnDays > 0 && acc.expireUnix > 0L) {
            val diffMs = (acc.expireUnix * 1000L) - nowMs
            val daysLeft = ((diffMs / (1000L * 3600L * 24L)) + 1L).toInt()
            if (diffMs > 0L && daysLeft <= warnDays) {
                val key = "local_exp_${acc.expireUnix}_d$warnDays"
                if (!prefs.getBoolean(key, false)) {
                    prefs.edit().putBoolean(key, true).apply()
                    val dStr = UiDigitLocalizer.digits(daysLeft.toString())
                    val title = if (isFa) "⏳ یادآوری تمدید اشتراک" else "⏳ Subscription Expiring Soon"
                    val body = if (isFa) {
                        "تنها $dStr روز تا پایان اشتراک شما باقی مانده است؛ برای جلوگیری از قطعی، اشتراک خود را تمدید کنید."
                    } else {
                        "Only $daysLeft day(s) left on your Seyyed subscription. Renew soon to stay connected."
                    }
                    showNotification(ctx, title, body, isAlert = true, notifId = 9101)
                }
            }
        }
        if (warnGb > 0.0 && acc.totalBytes > 0L) {
            val remBytes = (acc.totalBytes - acc.usedBytes).coerceAtLeast(0L)
            val remGb = remBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
            if (remGb <= warnGb) {
                val bucket = acc.totalBytes / (1024L * 1024L * 512L)
                val key = "local_quota_${bucket}_g${warnGb.toInt()}"
                if (!prefs.getBoolean(key, false)) {
                    prefs.edit().putBoolean(key, true).apply()
                    val gbStr = UiDigitLocalizer.digits(String.format(java.util.Locale.US, "%.1f", remGb))
                    val title = if (isFa) "⚠️ هشدار اتمام حجم اشتراک" else "⚠️ Low Data Remaining"
                    val body = if (isFa) {
                        "تنها $gbStr گیگابایت از حجم اشتراک شما باقی مانده است؛ برای جلوگیری از قطعی نسبت به تمدید اقدام کنید."
                    } else {
                        "Only ${String.format(java.util.Locale.US, "%.1f", remGb)} GB remaining on your subscription."
                    }
                    showNotification(ctx, title, body, isAlert = true, notifId = 9102)
                }
            }
        }
    }
}
