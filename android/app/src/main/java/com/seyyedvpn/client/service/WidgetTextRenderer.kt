package com.seyyedvpn.client.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import kotlin.math.ceil

internal object WidgetTextRenderer {
    private val cache = object : LruCache<String, Bitmap>(180) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    @Volatile
    private var boldTf: Typeface? = null

    @Volatile
    private var regTf: Typeface? = null

    fun boldTypeface(context: Context): Typeface {
        boldTf?.let { return it }
        return try {
            Typeface.createFromAsset(context.assets, "fonts/Vazirmatn-Bold.ttf").also { boldTf = it }
        } catch (_: Exception) {
            Typeface.DEFAULT_BOLD
        }
    }

    fun regularTypeface(context: Context): Typeface {
        regTf?.let { return it }
        return try {
            Typeface.createFromAsset(context.assets, "fonts/Vazirmatn-Regular.ttf").also { regTf = it }
        } catch (_: Exception) {
            Typeface.DEFAULT
        }
    }

    private fun containsRtl(s: String): Boolean {
        for (ch in s) {
            val dir = Character.getDirectionality(ch)
            if (dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC ||
                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING ||
                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE
            ) {
                return true
            }
        }
        return false
    }

    fun render(
        context: Context,
        text: String,
        sp: Float,
        colorHex: String,
        bold: Boolean = true,
        maxDpWidth: Float = 240f,
        forceLtr: Boolean = false
    ): Bitmap {
        val cleanText = text.ifEmpty { " " }
        val d = context.resources.displayMetrics.density.coerceIn(1.5f, 4.5f)
        val key = "$cleanText|$sp|$colorHex|$bold|${maxDpWidth.toInt()}|$forceLtr|${(d * 10).toInt()}"
        cache.get(key)?.let { if (!it.isRecycled) return it }

        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = if (bold) boldTypeface(context) else regularTypeface(context)
            textSize = sp * d
            color = Color.parseColor(colorHex)
            fontFeatureSettings = "tnum"
        }

        val maxPx = (maxDpWidth * d).toInt().coerceAtLeast(24)
        val dir = if (!forceLtr && containsRtl(cleanText)) {
            TextDirectionHeuristics.RTL
        } else {
            TextDirectionHeuristics.LTR
        }

        val layout = StaticLayout.Builder
            .obtain(cleanText, 0, cleanText.length, tp, maxPx)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.0f)
            .setIncludePad(false)
            .setMaxLines(1)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setTextDirection(dir)
            .build()

        val lineW = layout.getLineWidth(0).coerceAtLeast(4f)
        val lineLeft = layout.getLineLeft(0)
        val bmpW = ceil((lineW + 4f).toDouble()).toInt().coerceIn(6, maxPx + 6)
        val bmpH = (layout.height + 4).coerceAtLeast(6)

        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.save()
        canvas.translate(-lineLeft + 2f, 2f)
        layout.draw(canvas)
        canvas.restore()

        cache.put(key, bmp)
        return bmp
    }

    fun renderBrand(context: Context, sp: Float = 12f): Bitmap {
        val d = context.resources.displayMetrics.density.coerceIn(1.5f, 4.5f)
        val key = "__BRAND__|$sp|${(d * 10).toInt()}"
        cache.get(key)?.let { if (!it.isRecycled) return it }

        val p1 = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = boldTypeface(context)
            textSize = sp * d
            color = Color.parseColor("#F8FAFC")
        }
        val p2 = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = boldTypeface(context)
            textSize = sp * d
            color = Color.parseColor("#818CF8")
        }
        val w1 = p1.measureText("SEYYED")
        val w2 = p2.measureText("VPN")
        val fm = p1.fontMetrics
        val w = ceil((w1 + w2 + 4f).toDouble()).toInt().coerceAtLeast(16)
        val h = ceil((fm.descent - fm.ascent + 2f).toDouble()).toInt().coerceAtLeast(10)

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val baseY = -fm.ascent + 1f
        canvas.drawText("SEYYED", 1f, baseY, p1)
        canvas.drawText("VPN", 1f + w1, baseY, p2)
        cache.put(key, bmp)
        return bmp
    }
}
