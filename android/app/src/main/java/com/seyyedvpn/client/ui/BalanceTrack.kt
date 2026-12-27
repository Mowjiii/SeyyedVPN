package com.seyyedvpn.client.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.DecelerateInterpolator

internal class BalanceTrack(context: Context, private val base: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var target = 0f
    private var shown = 0f
    private var animator: ValueAnimator? = null
    private val colors = ArgbEvaluator()

    fun bind(value: Float) {
        val next = value.coerceIn(0f, 1f)
        if (target == next) return
        target = next
        if (isShown) animateLevel()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isShown) animateLevel() else resetLevel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isShown) animateLevel()
    }

    override fun onDetachedFromWindow() {
        resetLevel()
        super.onDetachedFromWindow()
    }

    private fun resetLevel() {
        animator?.cancel()
        shown = 0f
    }

    private fun animateLevel() {
        animator?.cancel()
        if (shown == target) return
        animator = ValueAnimator.ofFloat(shown, target).apply {
            duration = if (shown == 0f) 900L else 420L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                shown = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun tone(red: Int, amber: Int, green: Int): Int =
        if (target < .35f) colors.evaluate(target / .35f, red, amber) as Int
        else colors.evaluate((target - .35f) / .65f, amber, green) as Int

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = h / 2f
        paint.shader = null
        paint.color = base
        paint.alpha = 48
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, paint)
        if (shown <= 0f || w <= 0f) return
        if (layoutDirection == LAYOUT_DIRECTION_RTL) canvas.scale(-1f, 1f, w / 2f, radius)
        val length = w * shown
        paint.alpha = 255
        paint.shader = LinearGradient(0f, 0f, length, 0f,
            tone(0xffcb2749.toInt(), 0xffe37929.toInt(), 0xff008b65.toInt()),
            tone(0xffff8279.toInt(), 0xffffd477.toInt(), 0xff67ffc1.toInt()), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(0f, 0f, length, h, radius, radius, paint)
    }
}
