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

    private val transform = Matrix()
    private var gradient: LinearGradient? = null
    private var phase = 0f
    private var flow: ValueAnimator? = null

    private fun updateFlow() {
        val enabled = isShown && windowVisibility == VISIBLE && hasWindowFocus() &&
            target > 0f && (android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())
        if (!enabled) {
            flow?.cancel()
            flow = null
        } else if (flow == null) {
            flow = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 3600
                repeatCount = ValueAnimator.INFINITE
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        updateFlow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateFlow()
    }

    fun bind(value: Float) {
        val next = value.coerceIn(0f, 1f)
        if (target == next) return
        target = next
        val dark = tone(0xffcb2749.toInt(), 0xffe37929.toInt(), 0xff008b65.toInt())
        val bright = tone(0xffff8279.toInt(), 0xffffd477.toInt(), 0xff67ffc1.toInt())
        val gloss = colors.evaluate(.62f, bright, Color.WHITE) as Int
        gradient = LinearGradient(0f, 0f, 1f, 0f,
            intArrayOf(dark, bright, gloss, bright, dark),
            floatArrayOf(0f, .37f, .48f, .57f, 1f), Shader.TileMode.REPEAT)
        updateFlow()
        if (isShown) animateLevel()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isShown) animateLevel() else resetLevel()
        updateFlow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateFlow()
        if (isShown) animateLevel()
    }

    override fun onDetachedFromWindow() {
        resetLevel()
        super.onDetachedFromWindow()
    }

    private fun resetLevel() {
        flow?.cancel()
        flow = null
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
        val span = length.coerceAtLeast(h * 3f)
        transform.setScale(span, h)
        transform.postTranslate(phase * span, 0f)
        gradient?.setLocalMatrix(transform)
        paint.shader = gradient
        canvas.drawRoundRect(0f, 0f, length, h, radius, radius, paint)
    }
}
