package com.seyyedvpn.client.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

internal class BalanceTrack(context: Context, private val base: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var fraction = 0f
    private var fill = base

    fun bind(value: Float, color: Int) {
        fraction = value.coerceIn(0f, 1f)
        fill = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = h / 2f
        paint.color = base
        paint.alpha = 48
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, paint)
        if (fraction <= 0f) return
        val length = w * fraction
        val x = if (layoutDirection == LAYOUT_DIRECTION_RTL) w - length else 0f
        paint.color = fill
        canvas.drawRoundRect(x, 0f, x + length, h, radius, radius, paint)
    }
}
