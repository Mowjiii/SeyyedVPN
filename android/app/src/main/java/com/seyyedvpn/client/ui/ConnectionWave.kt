package com.seyyedvpn.client.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.annotation.RequiresApi
import com.seyyedvpn.client.service.TunnelState
import kotlin.math.*

/** A static pool of reflected colour underneath the dial. Rebuilt only on a state/layout change. */
internal class DialAtmosphere(context: Context, private val light: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var x = 0f
    private var y = 0f
    private var radius = 0f
    private var state: TunnelState? = null

    fun sync(dial: PowerRingButtonView) {
        if (width == 0 || dial.height == 0) return
        val center = IntArray(2)
        val origin = IntArray(2)
        getLocationInWindow(origin)
        dial.getLocationInWindow(center)
        val cx = center[0] - origin[0] + dial.width * dial.scaleX / 2f
        val cy = center[1] - origin[1] + dial.height * dial.scaleY / 2f
        val r = dial.rimRadius
        if (state == dial.tunnelState && x == cx && y == cy && radius == r) return
        state = dial.tunnelState
        x = cx
        y = cy
        radius = r
        val hue = when (state) {
            TunnelState.CONNECTED -> 0x00edc4
            TunnelState.CONNECTING -> 0x74aaff
            else -> 0xf22249
        }
        val gain = if (light) .52f else if (state == TunnelState.CONNECTED) 1f else .78f
        fun tint(alpha: Int) = hue or ((alpha * gain).toInt() shl 24)
        paint.shader = RadialGradient(x, y, max(1f, r * 2.45f),
            intArrayOf(tint(12), tint(60), tint(30), tint(12), tint(0)),
            floatArrayOf(0f,.30f,.415f,.64f,1f), Shader.TileMode.CLAMP)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (paint.shader != null) canvas.drawPaint(paint)
    }
}

/** Full-window light front. Drawn above navigation, below account screens, sheets and dialogs. */
internal class ConnectionWave(context: Context, private val shell: View) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private var animator: ValueAnimator? = null
    private var lens: Lens? = null
    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var intensity = 0f
    private var edge = 0f
    private var band = 0f
    private var recoil: ValueAnimator? = null
    private val softTick = Runnable {
        if (shell.isShown && shell.hasWindowFocus()) {
            val effect = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                else HapticFeedbackConstants.CLOCK_TICK
            shell.performHapticFeedback(effect)
        }
    }
    private val coords = IntArray(2)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = INVISIBLE
    }

    // Only on a deliberate stop. A network drop must never vibrate in the background.
    fun disconnectFeedback() {
        stop()
        if (!shell.isShown || !shell.hasWindowFocus()) return
        softTick.run()
        shell.postDelayed(softTick, 88L)
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) return
        val dp = resources.displayMetrics.density
        recoil = ValueAnimator.ofFloat(0f, -1.65f, 1.3f, -.8f, .4f, 0f).apply {
            duration = 186L
            interpolator = LinearInterpolator()
            addUpdateListener { shell.translationX = dp * (it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { shell.translationX = 0f }
            })
            start()
        }
    }

    fun play(dial: PowerRingButtonView) {
        stop()
        if (!isAttachedToWindow || !dial.isShown || windowVisibility != VISIBLE ||
            width == 0 || height == 0 || dial.rimRadius < 1f ||
            (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled())) return

        getLocationInWindow(coords)
        val left = coords[0]
        val top = coords[1]
        dial.getLocationInWindow(coords)
        cx = coords[0] - left + dial.width * dial.scaleX / 2f
        cy = coords[1] - top + dial.height * dial.scaleY / 2f
        edge = hypot(max(cx,width-cx),max(cy,height-cy))
        band = dial.rimRadius * .53f
        if (Build.VERSION.SDK_INT >= 33 && shell.isHardwareAccelerated) {
            lens = runCatching { GlassLens(shell, cx, cy, band) }.getOrNull()
        }
        visibility = VISIBLE
        val start = dial.rimRadius * .47f
        animator = ValueAnimator.ofFloat(0f,1f).apply {
            duration = 990L
            interpolator = LinearInterpolator()
            addUpdateListener {
                val travel = it.animatedValue as Float
                radius = start + (edge + band * .85f - start) * travel * (1.65f - .65f * travel)
                intensity = min(1f, min(travel * 9f, (1f - travel) * 4.5f))
                if (lens != null) lens?.frame(radius, intensity) else invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { clearFrame() }
            })
            start()
        }
    }

    private fun clearFrame() {
        lens?.clear()
        lens = null
        visibility = INVISIBLE
    }
    fun stop() {
        shell.removeCallbacks(softTick)
        recoil?.cancel()
        recoil = null
        stopWave()
    }

    fun stopWave() {
        animator?.cancel()
        animator = null
        clearFrame()
    }
    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    // Before Android 13 the same front uses gradient bands without sampling the underlying pixels.
    override fun onDraw(canvas: Canvas) {
        if (lens != null || intensity <= 0f) return
        val w = min(band, radius * .94f)
        val outer = radius + w
        val stops = floatArrayOf(-1f,-.53f,-.47f,-.34f,-.12f,-.045f,-.012f,.02f,.08f,.18f,.33f,.54f,1f)
        val colors = intArrayOf(0x00ffffff,0x04ffffff,0x49efffff,0x18000000,0x24ffffff,
            0x9a21f6c6.toInt(),0xfaffffff.toInt(),0xad65ffde.toInt(),0x20dcfff9,0x76000000,
            0x34faffff,0x08ffffff,0x00ffffff)
        for (i in stops.indices) stops[i] = (radius + w * stops[i]) / outer
        paint.shader = RadialGradient(cx, cy, outer, colors, stops, Shader.TileMode.CLAMP)
        paint.alpha = (intensity * 255).toInt()
        canvas.drawCircle(cx, cy, outer, paint)
    }

    private interface Lens {
        fun frame(radius: Float, gain: Float)
        fun clear()
    }

    @RequiresApi(33)
    private class GlassLens(private val target: View, x: Float, y: Float, band: Float) : Lens {
        private val shader = RuntimeShader(GLASS)
        init {
            shader.setFloatUniform("origin", x, y)
            shader.setFloatUniform("band", band)
        }
        override fun frame(radius: Float, gain: Float) {
            shader.setFloatUniform("front", radius, gain)
            target.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader,"screen"))
        }
        override fun clear() { target.setRenderEffect(null) }
    }

    private companion object {
        const val GLASS = """
            uniform shader screen;
            uniform float2 origin;
            uniform float2 front;
            uniform float band;

            half4 main(float2 p) {
                float2 delta = p - origin;
                float r = max(1.0, length(delta));
                float2 normal = delta / r;
                float d = (r - front.x) / band;
                if (d < -1.45 || d > 1.35) return screen.eval(p);
                float body = exp(-4.3 * d*d);
                float crest = exp(-50.0 * d*d);
                float mint = exp(-215.0 * d*d);
                float edge = exp(-2650.0 * (d+.013)*(d+.013));
                float echo = exp(-570.0 * (d+.47)*(d+.47));
                float bevel = exp(-42.0 * (d-.34)*(d-.34));
                float angle = dot(normal, float2(-.59, -.8074));
                float glint = pow(abs(angle), 6.0);
                float lens = front.y * band * (.68 * d * body + .066 * crest);
                half4 source = screen.eval(p + normal * lens);
                float specular = edge*(.57+.43*glint) + crest*(.085+.54*glint)
                    + bevel*(.065+.31*glint) + echo*(.12+.32*glint);
                float3 light = float3(.02,.98,.74) * (.59*mint + .028*body)
                    + float3(.94,.99,1.) * specular;
                float shadow = .50 * exp(-63.0 * (d-.17)*(d-.17))
                    + .24 * exp(-88.0 * (d+.34)*(d+.34));
                float3 rgb = float3(source.rgb) * (1.0 - shadow*front.y);
                rgb += (1.0 - rgb) * light * front.y;
                return half4(clamp(rgb,0.0,1.0), source.a);
            }
        """
    }
}
