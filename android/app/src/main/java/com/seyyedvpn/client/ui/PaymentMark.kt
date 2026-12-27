package com.seyyedvpn.client.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.LinearInterpolator

/** The orbit indicates activity only. A check requires a final paid response. */
internal class PaymentMark(context: Context, private val paid: Boolean, private val tint: Int) : View(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 4f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }
    private val check = PathMeasure(Path().apply {
        moveTo(31f,50f); lineTo(45f,64f); lineTo(70f,36f)
    }, false)
    private val partial = Path()
    private var phase = if (paid) 1f else 0f
    private var motion: ValueAnimator? = null
    private fun sync() {
        motion?.cancel()
        if (!isAttachedToWindow || windowVisibility != VISIBLE) return
        if (android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
            phase = 1f
            invalidate()
            return
        }
        motion = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (paid) 760L else 1800L
            repeatCount = if (paid) 0 else ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); sync() }
    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); sync() }
    override fun onDetachedFromWindow() { motion?.cancel(); motion = null; super.onDetachedFromWindow() }
    override fun onDraw(canvas: Canvas) {
        canvas.scale(width / 100f, height / 100f)
        pen.color = tint
        pen.alpha = 38
        canvas.drawCircle(50f,50f,42f,pen)
        pen.alpha = 255
        if (paid) {
            canvas.drawArc(8f,8f,92f,92f,-90f,360f * (phase*2f).coerceAtMost(1f),false,pen)
            partial.rewind()
            check.getSegment(0f,check.length * ((phase-.4f)/.6f).coerceIn(0f,1f),partial,true)
            canvas.drawPath(partial,pen)
        } else {
            canvas.drawArc(8f,8f,92f,92f,phase*360f,108f,false,pen)
            pen.alpha = 165
            canvas.drawArc(20f,20f,80f,80f,180f-phase*360f,168f,false,pen)
            pen.style = Paint.Style.FILL
            canvas.drawCircle(50f,50f,5f,pen)
            pen.style = Paint.Style.STROKE
        }
    }
}

internal class TelegramMark(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val plane = Path().apply {
        moveTo(19f,47f)
        quadTo(14f,50f,21f,52f)
        lineTo(34f,56f)
        lineTo(64f,37f)
        quadTo(68f,35f,65f,39f)
        lineTo(42f,60f)
        lineTo(62f,75f)
        quadTo(67f,78f,69f,71f)
        lineTo(78f,28f)
        quadTo(79f,22f,72f,25f)
        close()
    }
    override fun onDraw(canvas: Canvas) {
        canvas.scale(width/100f,height/100f)
        paint.color = 0xff249edc.toInt()
        canvas.drawCircle(50f,50f,50f,paint)
        paint.color = Color.WHITE
        canvas.drawPath(plane,paint)
    }
}
