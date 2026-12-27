package com.seyyedvpn.client.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import com.seyyedvpn.client.core.ChartTimePoint
import com.seyyedvpn.client.core.RankedLinkUsageItem
import com.seyyedvpn.client.core.UsageAnalyticsManager
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class VibeCartesianMode {
    AREA,
    GROUPED_BAR,
    STACKED_BAR
}

private fun parseColorAlpha(hex: String, alphaMul: Float = 1f): Int {
    val base = try { com.seyyedvpn.client.ThemeRemap.pc(hex) } catch (_: Exception) { Color.WHITE }
    if (alphaMul >= 0.999f) return base
    val a = (Color.alpha(base) * alphaMul).toInt().coerceIn(0, 255)
    return Color.argb(a, Color.red(base), Color.green(base), Color.blue(base))
}

private fun addTipRoundedRect(path: Path, r: RectF, tl: Float, tr: Float, br: Float, bl: Float) {
    path.reset()
    if (r.width() <= 0.5f || r.height() <= 0.5f) return
    val maxR = min(r.width() * 0.5f, r.height() * 0.5f)
    val ctl = min(tl, maxR)
    val ctr = min(tr, maxR)
    val cbr = min(br, maxR)
    val cbl = min(bl, maxR)
    val radii = floatArrayOf(ctl, ctl, ctr, ctr, cbr, cbr, cbl, cbl)
    path.addRoundRect(r, radii, Path.Direction.CW)
}

/**
 * VibeFarsi /components/chart Sparkline View.
 */
class VibeFarsiSparklineView(context: Context) : View(context) {
    private var values: LongArray = LongArray(0)
    private var isLight: Boolean = false
    private var accentHex: String = "#2ACC8A"

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(2.0f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePath = Path()
    private val areaPath = Path()

    fun setData(newValues: LongArray?, lightTheme: Boolean, colorHex: String = "#2ACC8A") {
        values = newValues ?: LongArray(0)
        isLight = lightTheme
        accentHex = colorHex
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 12f || h < 8f || values.size < 2) return

        val maxV = max(1024L, values.maxOrNull() ?: 1024L).toFloat()
        val padX = context.dpF(4f)
        val padY = context.dpF(4f)
        val uw = max(4f, w - padX * 2f)
        val uh = max(4f, h - padY * 2f)

        val xs = FloatArray(values.size)
        val ys = FloatArray(values.size)
        for (i in values.indices) {
            xs[i] = padX + uw * i / (values.size - 1f)
            val ratio = (values[i] / maxV).coerceIn(0f, 1f)
            ys[i] = padY + uh * (1f - ratio)
        }

        linePath.reset()
        areaPath.reset()
        linePath.moveTo(xs[0], ys[0])
        areaPath.moveTo(xs[0], h - 1f)
        areaPath.lineTo(xs[0], ys[0])

        for (i in 0 until values.size - 1) {
            val cx = (xs[i] + xs[i + 1]) * 0.5f
            linePath.cubicTo(cx, ys[i], cx, ys[i + 1], xs[i + 1], ys[i + 1])
            areaPath.cubicTo(cx, ys[i], cx, ys[i + 1], xs[i + 1], ys[i + 1])
        }
        areaPath.lineTo(xs.last(), h - 1f)
        areaPath.close()

        areaPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            parseColorAlpha(accentHex, if (isLight) 0.22f else 0.28f),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(areaPath, areaPaint)

        linePaint.color = parseColorAlpha(accentHex)
        canvas.drawPath(linePath, linePaint)

        val lx = xs.last()
        val ly = ys.last()
        dotPaint.color = parseColorAlpha(accentHex, 0.28f)
        canvas.drawCircle(lx, ly, context.dpF(5.0f), dotPaint)
        dotPaint.color = parseColorAlpha(accentHex)
        canvas.drawCircle(lx, ly, context.dpF(2.5f), dotPaint)
    }
}

/**
 * VibeFarsi /charts/area-chart & /charts/bar-chart Interactive Touch-Scrubbable Cartesian Chart.
 */
class VibeFarsiCartesianChartView(context: Context) : View(context) {
    private var points: List<ChartTimePoint> = emptyList()
    private var mode: VibeCartesianMode = VibeCartesianMode.AREA
    private var showDown: Boolean = true
    private var showUp: Boolean = true
    private var isLight: Boolean = false
    private val downloadColor get() = if (isLight) "#007D64" else "#42DFB7"
    private val uploadColor get() = if (isLight) "#6745C5" else "#B49AFF"
    private var lang: String = "fa"
    private var activeIndex: Int = -1

    private val gridDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1f)
        pathEffect = DashPathEffect(floatArrayOf(context.dpF(3f), context.dpF(3f)), 0f)
    }
    private val zeroLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1.1f)
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1.1f)
        pathEffect = DashPathEffect(floatArrayOf(context.dpF(2f), context.dpF(3f)), 0f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val workPath = Path()
    private val areaPath = Path()
    private val rectBuf = RectF()

    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
    }

    fun setState(
        newPoints: List<ChartTimePoint>,
        chartMode: VibeCartesianMode,
        showDownload: Boolean,
        showUpload: Boolean,
        lightTheme: Boolean,
        language: String
    ) {
        points = newPoints
        mode = chartMode
        showDown = showDownload
        showUp = showUpload
        if (!showDown && !showUp) showDown = true
        isLight = lightTheme
        lang = language.ifBlank { "fa" }
        if (activeIndex >= points.size) activeIndex = -1
        invalidate()
    }

    private fun computePlotBox(w: Float, h: Float): RectF {
        val fa = lang.equals("fa", true)
        val axisW = context.dpF(54f)
        val padSide = context.dpF(10f)
        val left = if (fa) padSide else axisW
        val right = if (fa) max(left + 20f, w - axisW) else max(left + 20f, w - padSide)
        val top = context.dpF(14f)
        val bottom = max(top + 20f, h - context.dpF(26f))
        return RectF(left, top, right, bottom)
    }

    private fun categoryCenterX(box: RectF, index: Int, count: Int): Float {
        if (count <= 1) return box.centerX()
        return if (mode == VibeCartesianMode.AREA) {
            val pad = context.dpF(8f)
            val span = max(10f, box.width() - pad * 2f)
            box.left + pad + span * index / (count - 1f)
        } else {
            val slot = box.width() / count
            box.left + slot * (index + 0.5f)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (points.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val box = computePlotBox(width.toFloat(), height.toFloat())
                var bestIdx = 0
                var bestDist = Float.MAX_VALUE
                for (i in points.indices) {
                    val d = abs(event.x - categoryCenterX(box, i, points.size))
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                    }
                }
                if (activeIndex != bestIdx) {
                    activeIndex = bestIdx
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                activeIndex = -1
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 60f || h < 60f) return

        val fa = lang.equals("fa", true)
        val box = computePlotBox(w, h)
        val mutedCol = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#615953" else "#89898B")
        val fgCol = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#1A1512" else "#F7F7F7")
        gridDashPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#221A1512" else "#1CFFFFFF")
        zeroLinePaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#441A1512" else "#38FFFFFF")

        var rawMax = 0L
        for (p in points) {
            val v = if (mode == VibeCartesianMode.STACKED_BAR) {
                (if (showDown) p.downloadBytes else 0L) + (if (showUp) p.uploadBytes else 0L)
            } else {
                max(if (showDown) p.downloadBytes else 0L, if (showUp) p.uploadBytes else 0L)
            }
            if (v > rawMax) rawMax = v
        }
        val niceMax = computeNiceByteCeiling(rawMax)

        // 1. Horizontal Gridlines + Value Axis
        textPaint.typeface = AppFonts.regular(context)
        textPaint.textSize = context.dpF(9.8f)
        textPaint.color = mutedCol
        val ticks = 4
        for (t in 0..ticks) {
            val frac = t / ticks.toFloat()
            val y = box.bottom - box.height() * frac
            workPath.reset()
            workPath.moveTo(box.left, y)
            workPath.lineTo(box.right, y)
            canvas.drawPath(workPath, if (t == 0) zeroLinePaint else gridDashPaint)

            val tickVal = (niceMax * frac).toLong()
            val lbl = UsageAnalyticsManager.formatBytesLocalized(tickVal, lang, compactAxis = true)
            val tw = textPaint.measureText(lbl)
            val tx = if (fa) (box.right + context.dpF(6f)) else max(2f, box.left - tw - context.dpF(6f))
            canvas.drawText(lbl, tx, y + context.dpF(3.5f), textPaint)
        }

        if (points.isEmpty()) return
        val n = points.size

        // 2. X-Axis Category Labels
        val stride = when {
            n <= 8 -> 1
            n <= 16 -> 3
            else -> 5
        }
        for (i in 0 until n) {
            val isEdgeOrTick = (i % stride == 0) || (i == n - 1)
            val isHov = (i == activeIndex)
            if (!isEdgeOrTick && !isHov) continue
            if (!isHov && i != n - 1 && (n - 1 - i) < stride / 2 + 1 && n > 8) continue

            val cx = categoryCenterX(box, i, n)
            textPaint.typeface = if (isHov) AppFonts.bold(context) else AppFonts.regular(context)
            textPaint.textSize = context.dpF(9.8f)
            textPaint.color = if (isHov) fgCol else mutedCol
            val lbl = points[i].axisLabel
            val lw = textPaint.measureText(lbl)
            val lx = (cx - lw * 0.5f).coerceIn(2f, max(2f, w - lw - 4f))
            canvas.drawText(lbl, lx, box.bottom + context.dpF(15f), textPaint)
        }

        // 3. Plot Series
        val rTip = context.dpF(4f)
        if (mode == VibeCartesianMode.AREA) {
            if (activeIndex in 0 until n) {
                val hx = categoryCenterX(box, activeIndex, n)
                crossPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#551A1512" else "#55F7F7F7")
                workPath.reset()
                workPath.moveTo(hx, box.top)
                workPath.lineTo(hx, box.bottom)
                canvas.drawPath(workPath, crossPaint)
            }
            if (showDown) drawSmoothArea(canvas, box, niceMax, downloadColor) { it.downloadBytes }
            if (showUp) drawSmoothArea(canvas, box, niceMax, uploadColor) { it.uploadBytes }
        } else if (mode == VibeCartesianMode.GROUPED_BAR) {
            val slot = box.width() / n
            val sCnt = (if (showDown) 1 else 0) + (if (showUp) 1 else 0)
            val groupW = min(context.dpF(30f), slot * 0.68f)
            val gap = if (sCnt == 2) min(context.dpF(2.5f), groupW * 0.1f) else 0f
            val barW = max(context.dpF(2.5f), (groupW - gap) / sCnt)

            for (i in 0 until n) {
                val cx = categoryCenterX(box, i, n)
                if (i == activeIndex) {
                    fillPaint.shader = null
                    fillPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#0C1A1512" else "#0CF7F7F7")
                    canvas.drawRect(cx - slot * 0.46f, box.top, cx + slot * 0.46f, box.bottom, fillPaint)
                }
                val dim = if (activeIndex >= 0 && activeIndex != i) 0.38f else 1f
                val startX = cx - groupW * 0.5f
                var subIdx = 0

                val pairs = if (fa) {
                    arrayOf(Triple(showUp, points[i].uploadBytes, uploadColor), Triple(showDown, points[i].downloadBytes, downloadColor))
                } else {
                    arrayOf(Triple(showDown, points[i].downloadBytes, downloadColor), Triple(showUp, points[i].uploadBytes, uploadColor))
                }

                for ((enabled, bVal, hex) in pairs) {
                    if (!enabled) continue
                    var hBar = if (niceMax > 0L) (bVal.toFloat() / niceMax.toFloat()).coerceIn(0f, 1f) * box.height() else 0f
                    if (bVal > 0L && hBar < context.dpF(2.5f)) hBar = context.dpF(2.5f)
                    if (hBar > 0.5f) {
                        val bx = startX + subIdx * (barW + gap)
                        rectBuf.set(bx, box.bottom - hBar, bx + barW, box.bottom)
                        addTipRoundedRect(workPath, rectBuf, rTip, rTip, 0f, 0f)
                        fillPaint.shader = null
                        fillPaint.color = parseColorAlpha(hex, dim)
                        canvas.drawPath(workPath, fillPaint)
                    }
                    subIdx++
                }
            }
        } else {
            val slot = box.width() / n
            val barW = (slot * 0.56f).coerceIn(context.dpF(3.5f), context.dpF(24f))
            for (i in 0 until n) {
                val cx = categoryCenterX(box, i, n)
                if (i == activeIndex) {
                    fillPaint.shader = null
                    fillPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#0C1A1512" else "#0CF7F7F7")
                    canvas.drawRect(cx - slot * 0.46f, box.top, cx + slot * 0.46f, box.bottom, fillPaint)
                }
                val dim = if (activeIndex >= 0 && activeIndex != i) 0.38f else 1f
                val dBytes = if (showDown) points[i].downloadBytes else 0L
                val uBytes = if (showUp) points[i].uploadBytes else 0L
                val hDown = if (niceMax > 0L) (dBytes.toFloat() / niceMax.toFloat()).coerceIn(0f, 1f) * box.height() else 0f
                val hUp = if (niceMax > 0L) (uBytes.toFloat() / niceMax.toFloat()).coerceIn(0f, 1f) * box.height() else 0f
                val bx = cx - barW * 0.5f

                fillPaint.shader = null
                if (hDown > 0.5f) {
                    val topR = if (hUp <= 0.5f) rTip else 0f
                    rectBuf.set(bx, box.bottom - hDown, bx + barW, box.bottom)
                    addTipRoundedRect(workPath, rectBuf, topR, topR, 0f, 0f)
                    fillPaint.color = parseColorAlpha(downloadColor, dim)
                    canvas.drawPath(workPath, fillPaint)
                }
                if (hUp > 0.5f) {
                    rectBuf.set(bx, box.bottom - hDown - hUp, bx + barW, box.bottom - hDown)
                    addTipRoundedRect(workPath, rectBuf, rTip, rTip, 0f, 0f)
                    fillPaint.color = parseColorAlpha(uploadColor, dim)
                    canvas.drawPath(workPath, fillPaint)
                }
            }
        }

        // 4. VibeFarsi Floating Tooltip Popover
        if (activeIndex in 0 until n) {
            drawVibeTooltip(canvas, box, points[activeIndex], categoryCenterX(box, activeIndex, n), fa, fgCol, mutedCol)
        }
    }

    private fun drawSmoothArea(
        canvas: Canvas,
        box: RectF,
        niceMax: Long,
        hex: String,
        selector: (ChartTimePoint) -> Long
    ) {
        val n = points.size
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        for (i in 0 until n) {
            xs[i] = categoryCenterX(box, i, n)
            val ratio = if (niceMax > 0L) (selector(points[i]).toFloat() / niceMax.toFloat()).coerceIn(0f, 1f) else 0f
            ys[i] = box.bottom - box.height() * ratio
        }

        if (n >= 2) {
            workPath.reset()
            areaPath.reset()
            workPath.moveTo(xs[0], ys[0])
            areaPath.moveTo(xs[0], box.bottom)
            areaPath.lineTo(xs[0], ys[0])
            for (i in 0 until n - 1) {
                val cx = (xs[i] + xs[i + 1]) * 0.5f
                workPath.cubicTo(cx, ys[i], cx, ys[i + 1], xs[i + 1], ys[i + 1])
                areaPath.cubicTo(cx, ys[i], cx, ys[i + 1], xs[i + 1], ys[i + 1])
            }
            areaPath.lineTo(xs.last(), box.bottom)
            areaPath.close()

            fillPaint.shader = LinearGradient(
                0f, box.top, 0f, box.bottom,
                parseColorAlpha(hex, if (isLight) 0.28f else 0.35f),
                parseColorAlpha(hex, 0.02f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(areaPath, fillPaint)
            fillPaint.shader = null

            strokePaint.strokeWidth = context.dpF(2.1f)
            strokePaint.color = parseColorAlpha(hex)
            canvas.drawPath(workPath, strokePaint)
        }

        val dotCenterCol = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#FBFAF7" else "#09090A")
        strokePaint.strokeWidth = context.dpF(2.0f)
        strokePaint.color = parseColorAlpha(hex)

        for (i in 0 until n) {
            val isHov = (i == activeIndex)
            if (!isHov && n > 14) continue
            val r = context.dpF(if (isHov) 4.6f else 2.5f)
            if (isHov) {
                fillPaint.color = parseColorAlpha(hex, 0.25f)
                canvas.drawCircle(xs[i], ys[i], context.dpF(8.2f), fillPaint)
            }
            fillPaint.color = dotCenterCol
            canvas.drawCircle(xs[i], ys[i], r, fillPaint)
            canvas.drawCircle(xs[i], ys[i], r, strokePaint)
        }
    }

    private fun drawVibeTooltip(
        canvas: Canvas,
        box: RectF,
        pt: ChartTimePoint,
        anchorX: Float,
        fa: Boolean,
        fgCol: Int,
        mutedCol: Int
    ) {
        val rows = ArrayList<Triple<String, String, String>>()
        if (showDown) {
            rows.add(Triple(downloadColor, if (fa) "دانلود" else "Download", UsageAnalyticsManager.formatBytesLocalized(pt.downloadBytes, lang)))
        }
        if (showUp) {
            rows.add(Triple(uploadColor, if (fa) "آپلود" else "Upload", UsageAnalyticsManager.formatBytesLocalized(pt.uploadBytes, lang)))
        }
        val sumBytes = (if (showDown) pt.downloadBytes else 0L) + (if (showUp) pt.uploadBytes else 0L)
        val sumLabel = if (fa) "جمع کل:" else "Total:"
        val sumVal = UsageAnalyticsManager.formatBytesLocalized(sumBytes, lang)

        textPaint.typeface = AppFonts.bold(context)
        textPaint.textSize = context.dpF(10.8f)
        val titleW = textPaint.measureText(pt.tooltipTitle)

        var maxRowW = context.dpF(118f)
        for ((_, lbl, v) in rows) {
            val wRow = context.dpF(16f) + textPaint.measureText(lbl) + context.dpF(16f) + textPaint.measureText(v)
            if (wRow > maxRowW) maxRowW = wRow
        }
        val sumW = textPaint.measureText(sumLabel) + context.dpF(16f) + textPaint.measureText(sumVal)
        val pad = context.dpF(11f)
        val cardW = max(context.dpF(140f), max(titleW, max(maxRowW, sumW)) + pad * 2f)
        val rowH = context.dpF(18.5f)
        val cardH = context.dpF(30f) + rows.size * rowH + (if (rows.size > 1) context.dpF(22f) else 0f)

        var tx = anchorX - cardW - context.dpF(12f)
        if (tx < box.left + context.dpF(4f)) {
            tx = min(box.right - cardW - context.dpF(4f), anchorX + context.dpF(12f))
        }
        val ty = box.top + context.dpF(4f)
        val rad = context.dpF(8f)

        fillPaint.shader = null
        fillPaint.color = com.seyyedvpn.client.ThemeRemap.pc("#38000000")
        rectBuf.set(tx + context.dpF(1f), ty + context.dpF(3f), tx + cardW + context.dpF(1f), ty + cardH + context.dpF(3f))
        canvas.drawRoundRect(rectBuf, rad, rad, fillPaint)

        fillPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#F6FFFFFF" else "#F20D0D0E")
        rectBuf.set(tx, ty, tx + cardW, ty + cardH)
        canvas.drawRoundRect(rectBuf, rad, rad, fillPaint)

        strokePaint.strokeWidth = context.dpF(1f)
        strokePaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#281A1512" else "#26FFFFFF")
        canvas.drawRoundRect(rectBuf, rad, rad, strokePaint)

        var cy = ty + context.dpF(18f)
        textPaint.typeface = AppFonts.bold(context)
        textPaint.textSize = context.dpF(10.6f)
        textPaint.color = fgCol
        val headerX = if (fa) (tx + cardW - pad - textPaint.measureText(pt.tooltipTitle)) else (tx + pad)
        canvas.drawText(pt.tooltipTitle, headerX, cy, textPaint)
        cy += context.dpF(18f)

        val swSize = context.dpF(8f)
        val swRad = context.dpF(2f)
        for ((hex, lbl, v) in rows) {
            fillPaint.color = parseColorAlpha(hex)
            if (fa) {
                val swX = tx + cardW - pad - swSize
                rectBuf.set(swX, cy - context.dpF(7.5f), swX + swSize, cy - context.dpF(7.5f) + swSize)
                canvas.drawRoundRect(rectBuf, swRad, swRad, fillPaint)

                textPaint.typeface = AppFonts.regular(context)
                textPaint.textSize = context.dpF(10.2f)
                textPaint.color = mutedCol
                canvas.drawText(lbl, swX - context.dpF(6f) - textPaint.measureText(lbl), cy, textPaint)

                textPaint.typeface = AppFonts.bold(context)
                textPaint.color = fgCol
                canvas.drawText(v, tx + pad, cy, textPaint)
            } else {
                rectBuf.set(tx + pad, cy - context.dpF(7.5f), tx + pad + swSize, cy - context.dpF(7.5f) + swSize)
                canvas.drawRoundRect(rectBuf, swRad, swRad, fillPaint)

                textPaint.typeface = AppFonts.regular(context)
                textPaint.textSize = context.dpF(10.2f)
                textPaint.color = mutedCol
                canvas.drawText(lbl, tx + pad + swSize + context.dpF(6f), cy, textPaint)

                textPaint.typeface = AppFonts.bold(context)
                textPaint.color = fgCol
                canvas.drawText(v, tx + cardW - pad - textPaint.measureText(v), cy, textPaint)
            }
            cy += rowH
        }

        if (rows.size > 1) {
            val lineY = cy - context.dpF(10f)
            strokePaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#1E1A1512" else "#1EFFFFFF")
            canvas.drawLine(tx + pad, lineY, tx + cardW - pad, lineY, strokePaint)
            cy += context.dpF(4f)

            textPaint.typeface = AppFonts.regular(context)
            textPaint.color = mutedCol
            if (fa) {
                canvas.drawText(sumLabel, tx + cardW - pad - textPaint.measureText(sumLabel), cy, textPaint)
                textPaint.typeface = AppFonts.bold(context)
                textPaint.color = fgCol
                canvas.drawText(sumVal, tx + pad, cy, textPaint)
            } else {
                canvas.drawText(sumLabel, tx + pad, cy, textPaint)
                textPaint.typeface = AppFonts.bold(context)
                textPaint.color = fgCol
                canvas.drawText(sumVal, tx + cardW - pad - textPaint.measureText(sumVal), cy, textPaint)
            }
        }
    }

    private fun computeNiceByteCeiling(rawMax: Long): Long {
        val mb = 1024L * 1024L
        val gb = 1024L * mb
        if (rawMax <= 10L * mb) return 10L * mb
        val unit = if (rawMax >= gb) gb.toDouble() else mb.toDouble()
        val scaled = rawMax / unit
        val exp = 10.0.pow(floor(log10(scaled)))
        val frac = scaled / exp
        val nice = when {
            frac <= 1.2 -> 1.2
            frac <= 2.0 -> 2.0
            frac <= 4.0 -> 4.0
            frac <= 6.0 -> 6.0
            frac <= 8.0 -> 8.0
            else -> 10.0
        }
        return ceil(nice * exp * unit).toLong()
    }
}

/**
 * VibeFarsi /charts/pie-chart Interactive Donut Chart (inner = r * 0.62, slide-out active slice, dynamic center summary).
 */
class VibeFarsiDonutChartView(context: Context) : View(context) {
    private data class Slice(
        val key: String,
        val name: String,
        val bytes: Long,
        val sharePct: Double,
        val colorHex: String,
        val startDeg: Float,
        val sweepDeg: Float
    )

    private val slices = ArrayList<Slice>()
    private var grandTotalBytes = 0L
    private var isLight = false
    private var lang = "fa"
    private var selectedKey: String? = null

    var onSliceSelected: ((String?) -> Unit)? = null

    private val slicePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val gapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1.8f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val slicePath = Path()
    private val outerOval = RectF()
    private val innerOval = RectF()

    fun setExternalHighlight(linkKey: String?) {
        if (selectedKey != linkKey) {
            selectedKey = linkKey
            invalidate()
        }
    }

    fun setData(items: List<RankedLinkUsageItem>, lightTheme: Boolean, language: String) {
        isLight = lightTheme
        lang = language.ifBlank { "fa" }
        val fa = lang.equals("fa", true)

        slices.clear()
        val nonZero = items.filter { it.totalBytes > 0L }
        grandTotalBytes = nonZero.sumOf { it.totalBytes }

        if (grandTotalBytes > 0L) {
            val top = nonZero.take(6)
            val otherBytes = nonZero.drop(6).sumOf { it.totalBytes }
            var curDeg = -90f
            for (it in top) {
                var sweep = max(2f, (it.totalBytes.toDouble() / grandTotalBytes.toDouble() * 360.0).toFloat())
                if (curDeg + sweep > 270f) sweep = max(0.5f, 270f - curDeg)
                slices.add(Slice(it.linkKey, it.name, it.totalBytes, it.sharePercent, it.colorHex, curDeg, sweep))
                curDeg += sweep
            }
            if (otherBytes > 0L && curDeg < 269.5f) {
                val sweep = 270f - curDeg
                val pct = otherBytes * 100.0 / grandTotalBytes.toDouble()
                slices.add(Slice("__other__", if (fa) "سایر لینک‌ها" else "Other Links", otherBytes, pct, "#7C828D", curDeg, sweep))
            }
        }
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (slices.isEmpty()) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val outerR = max(context.dpF(28f), min(width, height) * 0.5f - context.dpF(9f))
            val innerR = outerR * 0.62f
            val dx = event.x - cx
            val dy = event.y - cy
            val dist = sqrt(dx * dx + dy * dy)
            var hit: String? = null
            if (dist >= innerR * 0.8f && dist <= outerR + context.dpF(10f)) {
                var deg = (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat()
                if (deg < -90f) deg += 360f
                for (s in slices) {
                    if (deg >= s.startDeg && deg <= s.startDeg + s.sweepDeg) {
                        hit = s.key
                        break
                    }
                }
            }
            selectedKey = if (hit == selectedKey) null else hit
            onSliceSelected?.invoke(selectedKey)
            invalidate()
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 60f || h < 60f) return

        val fa = lang.equals("fa", true)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val outerR = max(context.dpF(28f), min(w, h) * 0.5f - context.dpF(9f))
        val innerR = outerR * 0.62f
        val fgCol = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#1A1512" else "#F7F7F7")
        val mutedCol = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#615953" else "#89898B")

        if (slices.isEmpty() || grandTotalBytes <= 0L) {
            val midR = (outerR + innerR) * 0.5f
            gapPaint.strokeWidth = outerR - innerR
            gapPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#181A1512" else "#18FFFFFF")
            canvas.drawCircle(cx, cy, midR, gapPaint)
            gapPaint.strokeWidth = context.dpF(1.8f)

            drawCenteredLine(canvas, if (fa) "۰٪" else "0%", cx, cy - context.dpF(3f), 15f, fgCol, bold = true)
            drawCenteredLine(canvas, if (fa) "بدون مصرف" else "No Data", cx, cy + context.dpF(13f), 9.6f, mutedCol, bold = false)
            return
        }

        gapPaint.strokeWidth = context.dpF(1.8f)
        gapPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#FBFAF7" else "#0E1422")

        var activeSlice: Slice? = null
        for (s in slices) {
            val isSel = (s.key == selectedKey)
            if (isSel) activeSlice = s
            val dim = if (selectedKey != null && !isSel) 0.38f else 1f
            val offset = if (isSel && slices.size > 1) context.dpF(5.0f) else 0f
            val midRad = ((s.startDeg + s.sweepDeg * 0.5f) * PI / 180.0)
            val scx = cx + (cos(midRad) * offset).toFloat()
            val scy = cy + (sin(midRad) * offset).toFloat()

            outerOval.set(scx - outerR, scy - outerR, scx + outerR, scy + outerR)
            innerOval.set(scx - innerR, scy - innerR, scx + innerR, scy + innerR)

            slicePath.reset()
            val sw = s.sweepDeg.coerceAtMost(359.8f)
            slicePath.arcTo(outerOval, s.startDeg, sw)
            slicePath.arcTo(innerOval, s.startDeg + sw, -sw)
            slicePath.close()

            slicePaint.color = parseColorAlpha(s.colorHex, dim)
            canvas.drawPath(slicePath, slicePaint)
            if (slices.size > 1) {
                canvas.drawPath(slicePath, gapPaint)
            }
        }

        if (activeSlice != null) {
            val pctStr = UsageAnalyticsManager.formatPercentLocalized(activeSlice.sharePct, lang)
            val byteStr = UsageAnalyticsManager.formatBytesLocalized(activeSlice.bytes, lang, compactAxis = true)
            drawCenteredLine(canvas, pctStr, cx, cy - context.dpF(10f), 14.5f, parseColorAlpha(activeSlice.colorHex), bold = true)
            drawCenteredLine(canvas, activeSlice.name, cx, cy + context.dpF(5f), 10.2f, fgCol, bold = true)
            drawCenteredLine(canvas, byteStr, cx, cy + context.dpF(18f), 9.2f, mutedCol, bold = false)
        } else {
            val totStr = UsageAnalyticsManager.formatBytesLocalized(grandTotalBytes, lang, compactAxis = true)
            val subStr = if (fa) "کل مصرف لینک‌ها" else "Total Traffic"
            drawCenteredLine(canvas, totStr, cx, cy - context.dpF(3f), 13.0f, fgCol, bold = true)
            drawCenteredLine(canvas, subStr, cx, cy + context.dpF(12f), 9.4f, mutedCol, bold = false)
        }
    }

    private fun drawCenteredLine(canvas: Canvas, txt: String, cx: Float, baselineY: Float, sp: Float, col: Int, bold: Boolean) {
        textPaint.typeface = if (bold) AppFonts.bold(context) else AppFonts.regular(context)
        textPaint.textSize = context.dpF(sp)
        textPaint.color = col
        val tw = textPaint.measureText(txt)
        canvas.drawText(txt, cx - tw * 0.5f, baselineY, textPaint)
    }
}

/**
 * VibeFarsi /charts/radial-chart Open 270-degree Radial Quota Gauge.
 */
class VibeFarsiRadialGaugeView(context: Context) : View(context) {
    private var percent = 0f
    private var centerTitle = ""
    private var centerSub = ""
    private var isLight = false

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()

    fun setQuota(usedPct: Double, title: String, subtitle: String, lightTheme: Boolean) {
        percent = usedPct.toFloat().coerceIn(0f, 100f)
        centerTitle = title
        centerSub = subtitle
        isLight = lightTheme
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 50f || h < 50f) return

        val thick = context.dpF(10.5f)
        val cx = w * 0.5f
        val cy = h * 0.53f
        val r = max(context.dpF(24f), min(w, h) * 0.5f - thick)
        oval.set(cx - r, cy - r, cx + r, cy + r)

        val arcHex = when {
            percent >= 88f -> "#F14D4C"
            percent >= 70f -> "#FFA640"
            else -> "#2ACC8A"
        }

        arcPaint.strokeWidth = thick
        arcPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#181A1512" else "#18FFFFFF")
        canvas.drawArc(oval, 135f, 270f, false, arcPaint)

        val sweep = 270f * (percent / 100f)
        if (sweep > 1f) {
            arcPaint.color = parseColorAlpha(arcHex)
            canvas.drawArc(oval, 135f, sweep, false, arcPaint)
        }

        textPaint.typeface = AppFonts.bold(context)
        textPaint.textSize = context.dpF(14.2f)
        textPaint.color = parseColorAlpha(arcHex)
        canvas.drawText(centerTitle, cx - textPaint.measureText(centerTitle) * 0.5f, cy - context.dpF(2f), textPaint)

        textPaint.typeface = AppFonts.regular(context)
        textPaint.textSize = context.dpF(9.4f)
        textPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#615953" else "#89898B")
        canvas.drawText(centerSub, cx - textPaint.measureText(centerSub) * 0.5f, cy + context.dpF(13f), textPaint)
    }
}

/**
 * VibeFarsi /charts/bar-chart Horizontal Ranking Bar (outer-tip rx=4dp, RTL-aware direction, hover dim).
 */
class VibeFarsiHorizontalBarView(context: Context) : View(context) {
    private var fillRatio = 0f
    private var downShare = 0.85f
    private var colorHex = "#FFA640"
    private var dimmed = false
    private var isLight = false
    private var rtl = true

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    private val path = Path()

    fun configure(ratio: Float, downloadRatio: Float, hex: String, isDimmed: Boolean, lightTheme: Boolean, isRtl: Boolean) {
        fillRatio = ratio.coerceIn(0f, 1f)
        downShare = downloadRatio.coerceIn(0.05f, 1f)
        colorHex = hex.ifBlank { "#FFA640" }
        dimmed = isDimmed
        isLight = lightTheme
        rtl = isRtl
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 10f || h < 4f) return

        val r4 = context.dpF(4f)
        val r2 = context.dpF(2f)
        paint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#141A1512" else "#16FFFFFF")
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r4, r4, paint)

        if (fillRatio <= 0.005f) return
        val fillW = max(context.dpF(6f), w * fillRatio)
        val alpha = if (dimmed) 0.35f else 1f

        if (rtl) {
            // Grow right-to-left (outer tip on left: tl=4dp, bl=4dp)
            rect.set(w - fillW, 0f, w, h)
            addTipRoundedRect(path, rect, r4, r2, r2, r4)
            paint.color = parseColorAlpha(colorHex, alpha * 0.48f)
            canvas.drawPath(path, paint)

            val downW = max(context.dpF(4f), fillW * downShare)
            val tipL = if (downShare >= 0.96f) r4 else context.dpF(1.5f)
            rect.set(w - downW, 0f, w, h)
            addTipRoundedRect(path, rect, tipL, r2, r2, tipL)
            paint.color = parseColorAlpha(colorHex, alpha)
            canvas.drawPath(path, paint)
        } else {
            // Grow left-to-right (outer tip on right: tr=4dp, br=4dp)
            rect.set(0f, 0f, fillW, h)
            addTipRoundedRect(path, rect, r2, r4, r4, r2)
            paint.color = parseColorAlpha(colorHex, alpha * 0.48f)
            canvas.drawPath(path, paint)

            val downW = max(context.dpF(4f), fillW * downShare)
            val tipR = if (downShare >= 0.96f) r4 else context.dpF(1.5f)
            rect.set(0f, 0f, downW, h)
            addTipRoundedRect(path, rect, r2, tipR, tipR, r2)
            paint.color = parseColorAlpha(colorHex, alpha)
            canvas.drawPath(path, paint)
        }
    }
}
