package com.seyyedvpn.client.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.LinearInterpolator
import com.seyyedvpn.client.core.ChartTimePoint

internal class WeekCurve(context: Context, private val days: List<ChartTimePoint>,
                         private val ceiling: Double, private val mint: Int, private val violet: Int,
                         private val surface: Int) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var reveal = 0f
    private var cursor = days.lastIndex.toFloat()
    private var sweep: ValueAnimator? = null
    private var move: ValueAnimator? = null
    private var fill: Shader? = null
    private var ink: Shader? = null
    private val xs = FloatArray(days.size)
    private val ys = FloatArray(days.size)
    private val uploads = FloatArray(days.size)
    private fun animate(from: Float, to: Float, ms: Long, update: (Float) -> Unit) =
        ValueAnimator.ofFloat(from, to).apply {
            duration = ms
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { update(it.animatedValue as Float); invalidate() }
            start()
        }
    fun focusDay(day: Int) {
        move?.cancel()
        move = animate(cursor, (if (day < 0) days.lastIndex else day).toFloat(), 220L) { cursor = it }
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sweep = animate(0f, 1f, 960L) { reveal = it }
    }
    override fun onDetachedFromWindow() {
        sweep?.cancel()
        move?.cancel()
        super.onDetachedFromWindow()
    }
    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        if (w == 0 || h == 0) return
        fill = LinearGradient(0f, 0f, 0f, h.toFloat(), (mint and 0xffffff) or 0x66000000,
            mint and 0xffffff, Shader.TileMode.CLAMP)
        ink = LinearGradient(0f, 0f, w.toFloat(), 0f, mint, Color.rgb(67, 170, 223), Shader.TileMode.CLAMP)
    }
    private fun trace(values: FloatArray) {
        path.rewind()
        path.moveTo(xs[0], values[0])
        for (i in 1 until xs.size) {
            val mid = (xs[i-1] + xs[i]) * .5f
            path.cubicTo(mid, values[i-1], mid, values[i], xs[i], values[i])
        }
    }
    override fun onDraw(canvas: Canvas) {
        val bottom = height.toFloat()
        for (i in days.indices) {
            val pos = (i + .5f) / days.size
            xs[i] = width * (if (layoutDirection == LAYOUT_DIRECTION_RTL) 1f - pos else pos)
            val rise = (reveal * 1.5f - .5f * i / days.lastIndex).coerceIn(0f, 1f)
            ys[i] = bottom * (1f - rise * (days[i].downloadBytes / ceiling).toFloat())
            uploads[i] = bottom * (1f - rise * (days[i].uploadBytes / ceiling).toFloat())
        }
        trace(ys)
        path.lineTo(xs.last(), bottom)
        path.lineTo(xs[0], bottom)
        path.close()
        paint.style = Paint.Style.FILL
        paint.shader = fill
        canvas.drawPath(path, paint)
        trace(ys)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.4f * d
        paint.shader = ink
        canvas.drawPath(path, paint)
        paint.shader = null
        trace(uploads)
        paint.color = violet
        paint.strokeWidth = 1.5f * d
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        for (i in xs.indices) {
            paint.color = mint
            canvas.drawCircle(xs[i], ys[i], d * 3.2f, paint)
            paint.color = surface
            canvas.drawCircle(xs[i], ys[i], d * 1.8f, paint)
        }
        val a = cursor.toInt().coerceIn(0, days.lastIndex - 1)
        val t = cursor - a
        val x = xs[a] + (xs[a+1] - xs[a]) * t * (1.5f - 1.5f*t + t*t)
        val y = ys[a] + (ys[a+1] - ys[a]) * t*t*(3f - 2f*t)
        paint.color = mint
        paint.alpha = 108
        paint.strokeWidth = d
        canvas.drawLine(x, y, x, bottom, paint)
        paint.alpha = 52
        canvas.drawCircle(x,y,d * 10,paint)
        paint.color = surface
        canvas.drawCircle(x,y,d * 6,paint)
        paint.color = mint
        canvas.drawCircle(x,y,d * 4,paint)
    }
}

internal class PingFlash(context: Context, ink: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val bolt = Path().apply {
        moveTo(14.5f, 2f); lineTo(5f, 13.5f); lineTo(11f, 13.5f)
        lineTo(9f, 22f); lineTo(19f, 10f); lineTo(13f, 10f); close()
    }
    private var flash = 0f
    private var loop: ValueAnimator? = null
    private fun sync() {
        if (!isShown || !hasWindowFocus() || windowVisibility != VISIBLE ||
            (android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled())) {
            loop?.cancel()
            loop = null
            flash = 0f
            invalidate()
        } else if (loop == null) {
            loop = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 3400L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val t = it.animatedValue as Float
                    val next = (1f - kotlin.math.abs(t - .10f) / .10f).coerceAtLeast(0f)
                    if (flash != next) { flash = next; invalidate() }
                }
                start()
            }
        }
    }
    override fun onWindowFocusChanged(focus: Boolean) { super.onWindowFocusChanged(focus); sync() }
    override fun onVisibilityChanged(v: View, visibility: Int) { super.onVisibilityChanged(v, visibility); sync() }
    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); sync() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); sync() }
    override fun onDetachedFromWindow() { loop?.cancel(); loop = null; super.onDetachedFromWindow() }
    override fun onDraw(c: Canvas) {
        c.scale(width / 24f, height / 24f)
        paint.style = Paint.Style.FILL
        paint.alpha = 255
        c.save()
        c.scale(.88f + .18f * flash, .88f + .18f * flash, 12f, 12f)
        c.drawPath(bolt, paint)
        c.restore()
        if (flash > 0) {
            paint.strokeWidth = 1.6f
            paint.alpha = (flash * 255).toInt()
            c.drawLine(3f, 5f, 6f, 7f, paint)
            c.drawLine(18f, 17f, 21f, 19f, paint)
            c.drawLine(18f, 6f, 21f, 4f, paint)
        }
    }
}
