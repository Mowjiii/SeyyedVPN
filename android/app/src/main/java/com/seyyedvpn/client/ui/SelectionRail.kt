package com.seyyedvpn.client.ui

import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout

/** Native press feedback, preserving ripple, accessibility and existing input listeners. */
internal fun View.pressFeedback() {
    fun scale(to: Float, ms: Long) = ObjectAnimator.ofPropertyValuesHolder(this,
        PropertyValuesHolder.ofFloat(View.SCALE_X, to),
        PropertyValuesHolder.ofFloat(View.SCALE_Y, to)).apply {
        duration = ms
        interpolator = DecelerateInterpolator()
    }
    stateListAnimator = StateListAnimator().apply {
        addState(intArrayOf(android.R.attr.state_pressed, android.R.attr.state_enabled), scale(.955f, 85))
        addState(intArrayOf(), scale(1f, 185))
    }
}

/** Measure the selected child after layout so the same motion works in RTL and LTR. */
internal class SelectionRail(context: Context, color: Int, private val dock: Boolean = false) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val bounds = RectF()
    private var selectedView: View? = null
    private var slide: ValueAnimator? = null

    fun select(child: View) {
        if (selectedView === child) return
        selectedView = child
        place(isShown && !bounds.isEmpty && child.width > 0)
    }

    private fun place(animated: Boolean) {
        val item = selectedView ?: return
        if (item.width == 0) return
        slide?.cancel()
        val inset = if (dock) item.width * .19f else 0f
        val left = item.left + inset
        val right = item.right - inset
        val top = if (dock) 4*d else item.top.toFloat()
        val bottom = if (dock) 33*d else item.bottom.toFloat()
        if (!animated) {
            bounds.set(left,top,right,bottom)
            invalidate()
            return
        }
        val l = bounds.left
        val r = bounds.right
        slide = ValueAnimator.ofFloat(0f,1f).apply {
            duration = 245L
            interpolator = DecelerateInterpolator(1.7f)
            addUpdateListener {
                val t = it.animatedValue as Float
                bounds.set(l+(left-l)*t,top,r+(right-r)*t,bottom)
                invalidate()
            }
            start()
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed,l,t,r,b)
        if (changed || slide?.isRunning != true) place(false)
    }

    override fun dispatchDraw(canvas: Canvas) {
        val radius = if (dock) 15*d else 10*d
        canvas.drawRoundRect(bounds,radius,radius,brush)
        super.dispatchDraw(canvas)
    }

    override fun onDetachedFromWindow() {
        slide?.cancel()
        super.onDetachedFromWindow()
    }
}
