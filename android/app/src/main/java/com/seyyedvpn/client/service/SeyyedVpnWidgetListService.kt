package com.seyyedvpn.client.service

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.seyyedvpn.client.R
import com.seyyedvpn.client.core.BackendApi
import com.seyyedvpn.client.core.CountryDetector
import com.seyyedvpn.client.core.StorageManager
import com.seyyedvpn.client.model.ServerProfile
import com.seyyedvpn.client.model.UiDigitLocalizer
import java.util.concurrent.ConcurrentHashMap

internal object WidgetFlagCache {
    private val cache = ConcurrentHashMap<String, Bitmap>()

    fun getRoundedFlag(context: Context, countryCode: String): Bitmap {
        val cc = countryCode.trim().lowercase().ifBlank { "gl" }
        cache[cc]?.let { return it }

        val w = 78
        val h = 52
        val corner = 8f
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val rawBmp = if (cc != "gl") {
            try {
                context.assets.open("flags/$cc.png").use { BitmapFactory.decodeStream(it) }
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }

        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        if (rawBmp != null) {
            val shader = BitmapShader(rawBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val m = Matrix()
            m.setRectToRect(
                RectF(0f, 0f, rawBmp.width.toFloat(), rawBmp.height.toFloat()),
                rect,
                Matrix.ScaleToFit.FILL
            )
            shader.setLocalMatrix(m)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                isFilterBitmap = true
                this.shader = shader
            }
            canvas.drawRoundRect(rect, corner, corner, fillPaint)
            canvas.drawRoundRect(
                rect,
                corner,
                corner,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 2f
                    color = Color.parseColor("#44FFFFFF")
                }
            )
        } else {
            canvas.drawRoundRect(
                rect,
                corner,
                corner,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2A365A") }
            )
            canvas.drawRoundRect(
                rect,
                corner,
                corner,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 2f
                    color = Color.parseColor("#66818CF8")
                }
            )
            val globePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#C7D2FE")
                textSize = 26f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("🌐", w * 0.5f, h * 0.68f, globePaint)
        }

        cache[cc] = out
        return out
    }
}

class SeyyedVpnWidgetListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return WidgetServerListFactory(applicationContext)
    }
}

private class WidgetServerListFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    @Volatile
    private var profiles: List<ServerProfile> = emptyList()
    @Volatile
    private var activeId: String = ""
    @Volatile
    private var isFa: Boolean = true
    @Volatile
    private var tunnelState: TunnelState = TunnelState.DISCONNECTED

    override fun onCreate() {}

    override fun onDataSetChanged() {
        val storage = StorageManager(context)
        val settings = storage.loadSettings()
        val vault = storage.loadVault()
        isFa = settings.language == "fa"
        UiDigitLocalizer.isPersianUi = isFa

        val list = (vault.accountProfiles + vault.externalProfiles).toMutableList()
        CountryDetector.applyCleanCountryNames(list, settings.language)

        val snap = VpnStateBus.snapshot.value
        tunnelState = snap.state
        activeId = if (snap.state == TunnelState.CONNECTED || snap.state == TunnelState.CONNECTING) {
            snap.activeServerId.ifBlank { settings.selectedServerId }
        } else {
            settings.selectedServerId
        }
        profiles = list
    }

    override fun onDestroy() {
        profiles = emptyList()
    }

    override fun getCount(): Int = profiles.size

    override fun getViewAt(position: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_seyyedvpn_server_row)
        val item = profiles.getOrNull(position) ?: return views

        UiDigitLocalizer.isPersianUi = isFa
        val isSelected = item.id == activeId
        val flagBmp = WidgetFlagCache.getRoundedFlag(context, item.countryCode)
        views.setImageViewBitmap(R.id.widget_row_flag, flagBmp)

        views.setImageViewBitmap(
            R.id.widget_row_name_img,
            WidgetTextRenderer.render(
                context = context,
                text = item.name,
                sp = 11.8f,
                colorHex = if (isSelected) "#FFFFFF" else "#E2E8F0",
                bold = true,
                maxDpWidth = 175f
            )
        )

        val ispBadge = if (item.serverKey.isNotBlank()) {
            BackendApi.cachedIspHealthMap[item.serverKey]
        } else {
            null
        }
        val subText = if (ispBadge != null) {
            if (isFa) ispBadge.labelFa else ispBadge.labelEn
        } else {
            item.protocolBadge
        }
        val subColor = when (ispBadge?.status) {
            "excellent" -> "#34D399"
            "good" -> "#6EE7B7"
            "degraded" -> "#FBBF24"
            "outage" -> "#FB7185"
            else -> "#94A3B8"
        }
        views.setImageViewBitmap(
            R.id.widget_row_sub_img,
            WidgetTextRenderer.render(
                context = context,
                text = subText,
                sp = 9.3f,
                colorHex = subColor,
                bold = false,
                maxDpWidth = 175f
            )
        )

        val pingStr = if (item.latencyMs > 0) {
            UiDigitLocalizer.digits("${item.latencyMs} ms")
        } else if (ispBadge != null && ispBadge.avgMs > 0) {
            UiDigitLocalizer.digits("~${ispBadge.avgMs} ms")
        } else {
            item.protocolBadge
        }
        val pingColor = when {
            item.latencyMs in 1..180 -> "#34D399"
            item.latencyMs in 181..400 -> "#FBBF24"
            item.latencyMs > 400 -> "#FB7185"
            ispBadge?.status == "excellent" -> "#34D399"
            ispBadge?.status == "outage" -> "#FB7185"
            else -> "#94A3B8"
        }
        views.setImageViewBitmap(
            R.id.widget_row_ping_img,
            WidgetTextRenderer.render(
                context = context,
                text = pingStr,
                sp = 10.5f,
                colorHex = pingColor,
                bold = true,
                maxDpWidth = 72f,
                forceLtr = true
            )
        )

        if (isSelected) {
            views.setInt(R.id.widget_row_root, "setBackgroundResource", R.drawable.widget_row_active_bg)
            views.setViewVisibility(R.id.widget_row_active_dot, View.VISIBLE)
            views.setImageViewResource(
                R.id.widget_row_active_dot,
                if (tunnelState == TunnelState.CONNECTING) R.drawable.ic_widget_dot_amber else R.drawable.ic_widget_dot
            )
        } else {
            views.setInt(R.id.widget_row_root, "setBackgroundResource", 0)
            views.setViewVisibility(R.id.widget_row_active_dot, View.GONE)
        }

        val fillInIntent = Intent().apply {
            putExtra(SeyyedVpnWidgetProvider.EXTRA_TARGET_SERVER_ID, item.id)
        }
        views.setOnClickFillInIntent(R.id.widget_row_root, fillInIntent)
        return views
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = false
}
