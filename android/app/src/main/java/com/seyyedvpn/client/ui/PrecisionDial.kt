package com.seyyedvpn.client.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.Build
import android.view.View
import android.view.animation.LinearInterpolator
import com.seyyedvpn.client.service.TunnelState
import kotlin.math.*

/** Engraved dial with a projected particle field, occluded by the button face. */
class PowerRingButtonView(context: Context) : View(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arc = RectF()
    val rimRadius get() = min(width/286f, height/247f) * 102f
    private fun bezel(dark: Int, mid: Int, bright: Int) = SweepGradient(0f,0f,
        intArrayOf(mid,bright,dark,mid,bright,dark,bright,mid),null)
    private fun enamel(top: Int, middle: Int, base: Int) = RadialGradient(-15f,-54f,126f,
        intArrayOf(top,middle,base),floatArrayOf(0f,.52f,1f), Shader.TileMode.CLAMP)
    private val ruby = bezel(0xff632030.toInt(),0xffff6477.toInt(),0xffffe0de.toInt())
    private val jade = bezel(0xff0c5351.toInt(),0xff41f2ca.toInt(),0xffdcfffa.toInt())
    private val silver = bezel(0xff424b63.toInt(),0xff9caacf.toInt(),0xfff1f7ff.toInt())
    private val offFace = enamel(0xff6b283c.toInt(),0xff361321.toInt(),0xff130b13.toInt())
    private val onFace = enamel(0xff126b65.toInt(),0xff063d40.toInt(),0xff031719.toInt())
    private val idleFace = enamel(0xff394b6a.toInt(),0xff1a2539.toInt(),0xff0b121e.toInt())
    private val reflection = LinearGradient(-16f,-61f,12f,12f,
        intArrayOf(0x54ffffff,0x0affffff,0x00ffffff),null,Shader.TileMode.CLAMP)
    private val glass = Path().apply {
        moveTo(-59f,-7f)
        cubicTo(-56f,-73f,38f,-80f,57f,-17f)
        cubicTo(32f,-31f,-35f,22f,-59f,-7f)
        close()
    }
    private val fluting = Path().apply {
        // Guilloché, cached in dial coordinates.
        for (i in 0..1440) {
            val a = i * Math.PI / 720
            val radius = 72.5 + 6.8 * cos(a*60)
            val x = (radius*cos(a)).toFloat()
            val y = (radius*sin(a)).toFloat()
            if(i==0) moveTo(x,y) else lineTo(x,y)
        }
        close()
    }
    var light = false
    private var phase = 0f
    private var orbit = 0f
    private val stardust = SatelliteField()
    private var lastFrame = 0L
    private var sweep: ValueAnimator? = null
    var tunnelState = TunnelState.DISCONNECTED
        set(value) {
            if (value == field) return
            field = value
            phase = 0f
            syncMotion()
            invalidate()
        }

    private fun syncMotion() {
        val moving = isShown && windowVisibility == VISIBLE &&
            (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())
        if (!moving) {
            sweep?.cancel()
            sweep = null
            phase = 0f
        } else if (sweep == null) {
            lastFrame = 0L
            sweep = ValueAnimator.ofFloat(0f,1f).apply {
                duration = 25200L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val now = it.currentPlayTime
                    val delta = (now - lastFrame).coerceIn(0, 80)
                    val linking = tunnelState == TunnelState.CONNECTING
                    if (linking || delta >= 32) {
                        lastFrame = now
                        phase = if (linking) (now % 1260) * (360f / 1260f) else 0f
                        orbit = (orbit + delta * when (tunnelState) {
                            TunnelState.CONNECTING -> .0018f
                            TunnelState.CONNECTED -> .00043f
                            else -> .00016f
                        }) % 6283.185f
                        invalidate()
                    }
                }
                start()
            }
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); syncMotion() }
    override fun onVisibilityChanged(v: View, visibility: Int) {
        super.onVisibilityChanged(v, visibility)
        if (isAttachedToWindow) syncMotion()
    }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) syncMotion()
    }
    override fun onDetachedFromWindow() {
        sweep?.cancel()
        sweep = null
        animate().cancel()
        super.onDetachedFromWindow()
    }

    fun triggerTouchBurst(turningOn: Boolean) {
        animate().cancel()
        scaleX = if (turningOn) .94f else .965f
        scaleY = scaleX
        animate().scaleX(1f).scaleY(1f).setDuration(240L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            val r = min(width/286f, height/247f) * 107f
            if (hypot(event.x - width/2f, event.y - height/2f) > r) return false
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val unit = min(width/286f, height/247f)
        if (unit <= 0f) return
        canvas.translate(width/2f,height/2f)
        canvas.scale(unit,unit)
        val linked = tunnelState == TunnelState.CONNECTED
        val pending = tunnelState == TunnelState.CONNECTING
        val metal = if (linked) jade else if (pending) silver else ruby
        val face = if (linked) onFace else if (pending) idleFace else offFace
        val ink = if (linked) 0xff92ffe1.toInt() else if (pending) 0xffdfedff.toInt() else 0xffff99a3.toInt()
        val tick = when {
            linked -> if (light) 0xff007568.toInt() else 0xff44f5cc.toInt()
            pending -> if (light) 0xff415d95.toInt() else 0xffb5ccff.toInt()
            else -> if (light) 0xffb71c40.toInt() else 0xffff556b.toInt()
        }
        stardust.project(orbit, tunnelState == TunnelState.CONNECTING)
        stardust.draw(canvas, tick, front = false)
        canvas.save()
        pen.strokeCap = Paint.Cap.BUTT
        pen.style = Paint.Style.STROKE
        pen.color = tick
        pen.alpha = 62
        pen.strokeWidth = .55f
        canvas.drawCircle(0f,0f,102f,pen)
        repeat(120) {
            val major = it%10==0
            pen.alpha = if(major) 226 else if(it%5==0) 145 else 79
            pen.strokeWidth = if(major) 1.65f else .75f
            canvas.drawLine(0f,-98f,0f,if(major) -88f else if(it%5==0) -91f else -94f,pen)
            canvas.rotate(3f)
        }
        pen.style = Paint.Style.FILL
        pen.color = if (linked) 0xff072324.toInt() else if (pending) 0xff101728.toInt() else 0xff220f1a.toInt()
        canvas.drawCircle(0f,0f,82f,pen)
        pen.style = Paint.Style.STROKE
        pen.shader = metal
        pen.strokeWidth = 1.25f
        canvas.drawCircle(0f,0f,82f,pen)
        pen.strokeWidth = .42f
        pen.alpha = 134
        repeat(6) { canvas.drawPath(fluting,pen); canvas.rotate(1f) }
        canvas.rotate(-6f)
        pen.alpha = 255
        pen.strokeWidth = 2.4f
        canvas.drawCircle(0f,0f,63f,pen)
        pen.shader = face
        pen.style = Paint.Style.FILL
        canvas.drawCircle(0f,0f,61f,pen)
        pen.shader = reflection
        canvas.drawPath(glass, pen)
        pen.shader = null
        pen.style = Paint.Style.STROKE
        pen.color = 0x14ffffff
        pen.strokeWidth = .4f
        repeat(20) { canvas.drawCircle(0f,0f,36f+it*1.2f,pen) }
        pen.color = ink
        pen.strokeWidth = 4.1f
        pen.strokeCap = Paint.Cap.ROUND
        arc.set(-23f,-22f,23f,24f)
        canvas.drawArc(arc,-55f,290f,false,pen)
        canvas.drawLine(0f,-27f,0f,-3f,pen)
        pen.color = tick
        if (tunnelState == TunnelState.CONNECTED || tunnelState == TunnelState.CONNECTING) {
            arc.set(-102f,-102f,102f,102f)
            pen.strokeWidth = 1.9f
            canvas.drawArc(arc,phase-156f,if (tunnelState == TunnelState.CONNECTED) 360f else 66f,false,pen)
        }
        canvas.rotate(phase)
        pen.style = Paint.Style.FILL
        canvas.drawCircle(0f,-102f,2.7f,pen)
        canvas.restore()
        stardust.draw(canvas, tick, front = true)
    }
}

/** The voice toggle uses the same stroke weight as the navigation icons. */
class SoundKey(context: Context, ink: Int) : View(context) {
    var audible = false
        set(value) { field = value; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.65f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
        color = ink
    }
    private val speaker = Path().apply {
        moveTo(3f,9f); lineTo(7f,9f); lineTo(12f,5f); lineTo(12f,19f)
        lineTo(7f,15f); lineTo(3f,15f); close()
    }
    override fun onDraw(canvas: Canvas) {
        val u = min(width,height)/52f
        canvas.scale(u,u)
        canvas.translate(14f,14f)
        canvas.drawPath(speaker,p)
        if (audible) {
            canvas.drawArc(8f,6f,18f,18f,-40f,80f,false,p)
            canvas.drawArc(4f,2f,22f,22f,-38f,76f,false,p)
        } else {
            canvas.drawLine(16f,10f,21f,15f,p)
            canvas.drawLine(16f,15f,21f,10f,p)
        }
    }
}


/** Two inclined rings. The camera looks along -Z. Positive Z passes in front of the metal. */
private class SatelliteField {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private class Speck(random: kotlin.random.Random, val lane: Int) {
        val offset = random.nextFloat() * 6.283185f
        val radius = 108f + random.nextFloat() * 25f
        val velocity = (.72f + random.nextFloat() * .6f) * if (lane == 0) 1f else -.82f
        val size = .32f + random.nextFloat().pow(3f) * 1.14f
        var x = 0f
        var y = 0f
        var z = 0f
        var r = 0f
        var opacity = 0
    }
    private val random = kotlin.random.Random(448)
    private val points = Array(108) { Speck(random, it % 2) }

    fun project(time: Float, linking: Boolean) {
        for (pt in points) {
            val angle = pt.offset + pt.velocity * time
            val x = pt.radius * cos(angle)
            val h = pt.radius * sin(angle)
            val y = h * .55f
            pt.z = h * .835f
            val tilt = if (pt.lane == 0) -.405f else .405f
            val perspective = 460f / (460f - pt.z)
            pt.x = (x * .914f - y * tilt) * perspective
            pt.y = (x * tilt + y * .914f) * perspective
            pt.r = pt.size * perspective
            val light = .72f + .28f * sin(time * 4f + pt.offset * 8f)
            pt.opacity = ((if (linking) 225f else 170f) * light * perspective).toInt().coerceIn(20, 255)
        }
    }

    fun draw(canvas: Canvas, color: Int, front: Boolean) {
        p.color = color
        for (pt in points) {
            if ((pt.z >= 0f) != front) continue
            if (pt.r > 1f) {
                p.alpha = pt.opacity / 9
                canvas.drawCircle(pt.x, pt.y, pt.r * 2.7f, p)
            }
            p.alpha = pt.opacity
            canvas.drawCircle(pt.x, pt.y, pt.r, p)
        }
    }
}
