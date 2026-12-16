package com.seyyedvpn.client.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import androidx.core.graphics.PathParser
import kotlin.math.max
import kotlin.math.min

/**
 * Renders crisp, authentic 24x24 official brand vector logos for ChatGPT (OpenAI),
 * Google Gemini, Anthropic Claude, xAI Grok, Perplexity AI, and Microsoft Copilot,
 * matching Windows AiBrandLogoBadge 1-to-1.
 */
class AiBrandLogoView(context: Context) : View(context) {

    var brandId: String = "chatgpt"
        set(value) {
            field = value.trim().lowercase()
            invalidate()
        }

    var showBadgeFrame: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    var isLightMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val frameRect = RectF()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1.05f)
    }
    private val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val secondPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val drawPathA = Path()
    private val drawPathB = Path()
    private val transformMatrix = Matrix()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 2f || h <= 2f) return

        val id = brandId
        if (showBadgeFrame) {
            val (bgHex, bdHex) = when (id) {
                "chatgpt" -> "#1A10A37F" to "#4D10A37F"
                "gemini" -> "#1A3186FF" to "#4D60A5FA"
                "claude" -> "#1AD97757" to "#4DD97757"
                "grok" -> (if (isLightMode) "#140F172A" else "#1A94A3B8") to "#4D94A3B8"
                "perplexity" -> "#1A22B8CD" to "#4D22B8CD"
                "copilot" -> "#1AC084FC" to "#4DC084FC"
                else -> "#1A818CF8" to "#4D818CF8"
            }
            val rad = max(context.dpF(7f), min(w, h) * 0.28f)
            val half = borderPaint.strokeWidth * 0.5f
            frameRect.set(half, half, w - half, h - half)
            bgPaint.color = com.seyyedvpn.client.ThemeRemap.pc(bgHex)
            borderPaint.color = com.seyyedvpn.client.ThemeRemap.pc(bdHex)
            canvas.drawRoundRect(frameRect, rad, rad, bgPaint)
            canvas.drawRoundRect(frameRect, rad, rad, borderPaint)
        }

        val inset = if (showBadgeFrame) min(w, h) * 0.21f else min(w, h) * 0.05f
        val availW = max(4f, w - inset * 2f)
        val availH = max(4f, h - inset * 2f)
        val scale = min(availW, availH) / 24f
        val tx = (w - 24f * scale) * 0.5f
        val ty = (h - 24f * scale) * 0.5f

        transformMatrix.reset()
        transformMatrix.postScale(scale, scale)
        transformMatrix.postTranslate(tx, ty)

        logoPaint.shader = null
        secondPaint.shader = null

        when (id) {
            "chatgpt" -> {
                drawPathA.set(openAiPath)
                drawPathA.fillType = Path.FillType.EVEN_ODD
                drawPathA.transform(transformMatrix)
                logoPaint.color = com.seyyedvpn.client.ThemeRemap.pc("#10A37F")
                canvas.drawPath(drawPathA, logoPaint)
            }
            "gemini" -> {
                drawPathA.set(geminiPath)
                drawPathA.fillType = Path.FillType.WINDING
                drawPathA.transform(transformMatrix)
                logoPaint.shader = LinearGradient(
                    tx + 2f * scale,
                    ty + 3f * scale,
                    tx + 22f * scale,
                    ty + 21f * scale,
                    intArrayOf(
                        com.seyyedvpn.client.ThemeRemap.pc("#F94543"),
                        com.seyyedvpn.client.ThemeRemap.pc("#8B5CF6"),
                        com.seyyedvpn.client.ThemeRemap.pc("#3186FF"),
                        com.seyyedvpn.client.ThemeRemap.pc("#08B962")
                    ),
                    floatArrayOf(0f, 0.36f, 0.72f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawPath(drawPathA, logoPaint)
            }
            "claude" -> {
                drawPathA.set(claudePath)
                drawPathA.fillType = Path.FillType.WINDING
                drawPathA.transform(transformMatrix)
                logoPaint.color = com.seyyedvpn.client.ThemeRemap.pc("#D97757")
                canvas.drawPath(drawPathA, logoPaint)
            }
            "grok" -> {
                drawPathA.set(grokPath)
                drawPathA.fillType = Path.FillType.EVEN_ODD
                drawPathA.transform(transformMatrix)
                logoPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLightMode) "#0F172A" else "#F8FAFC")
                canvas.drawPath(drawPathA, logoPaint)
            }
            "perplexity" -> {
                drawPathA.set(perplexityPath)
                drawPathA.fillType = Path.FillType.WINDING
                drawPathA.transform(transformMatrix)
                logoPaint.color = com.seyyedvpn.client.ThemeRemap.pc("#22B8CD")
                canvas.drawPath(drawPathA, logoPaint)
            }
            "copilot" -> {
                drawPathA.set(copilotAPath)
                drawPathA.fillType = Path.FillType.WINDING
                drawPathA.transform(transformMatrix)
                logoPaint.shader = LinearGradient(
                    tx + 1f * scale,
                    ty + 18f * scale,
                    tx + 16f * scale,
                    ty + 1f * scale,
                    intArrayOf(
                        com.seyyedvpn.client.ThemeRemap.pc("#FFD400"),
                        com.seyyedvpn.client.ThemeRemap.pc("#7CD445"),
                        com.seyyedvpn.client.ThemeRemap.pc("#109DF2"),
                        com.seyyedvpn.client.ThemeRemap.pc("#3DCBFF")
                    ),
                    floatArrayOf(0f, 0.35f, 0.78f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawPath(drawPathA, logoPaint)

                drawPathB.set(copilotBPath)
                drawPathB.fillType = Path.FillType.WINDING
                drawPathB.transform(transformMatrix)
                secondPaint.shader = LinearGradient(
                    tx + 8f * scale,
                    ty + 23f * scale,
                    tx + 23f * scale,
                    ty + 6f * scale,
                    intArrayOf(
                        com.seyyedvpn.client.ThemeRemap.pc("#FFB152"),
                        com.seyyedvpn.client.ThemeRemap.pc("#F2598A"),
                        com.seyyedvpn.client.ThemeRemap.pc("#8C48FF")
                    ),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawPath(drawPathB, secondPaint)
            }
            else -> {
                drawPathA.set(openAiPath)
                drawPathA.fillType = Path.FillType.EVEN_ODD
                drawPathA.transform(transformMatrix)
                logoPaint.color = com.seyyedvpn.client.ThemeRemap.pc("#10A37F")
                canvas.drawPath(drawPathA, logoPaint)
            }
        }
    }

    companion object {
        private fun parseSvg(d: String): Path =
            PathParser.createPathFromPathData(d) ?: Path()

        private val openAiPath: Path by lazy {
            parseSvg("M 9.205 8.658 v -2.26 c 0 -.19 .072 -.333 .238 -.428 l 4.543 -2.616 c .619 -.357 1.356 -.523 2.117 -.523 2.854 0 4.662 2.212 4.662 4.566 0 .167 0 .357 -.024 .547 l -4.71 -2.759 a .797 .797 0 0 0 -.856 0 l -5.97 3.473 z m 10.609 8.8 V 12.06 c 0 -.333 -.143 -.57 -.429 -.737 l -5.97 -3.473 1.95 -1.118 a .433 .433 0 0 1 .476 0 l 4.543 2.617 c 1.309 .76 2.189 2.378 2.189 3.948 0 1.808 -1.07 3.473 -2.76 4.163 z M 7.802 12.703 l -1.95 -1.142 c -.167 -.095 -.239 -.238 -.239 -.428 V 5.899 c 0 -2.545 1.95 -4.472 4.591 -4.472 1 0 1.927 .333 2.712 .928 L 8.23 5.067 c -.285 .166 -.428 .404 -.428 .737 v 6.898 z M 12 15.128 l -2.795 -1.57 v -3.33 L 12 8.658 l 2.795 1.57 v 3.33 L 12 15.128 z m 1.796 7.23 c -1 0 -1.927 -.332 -2.712 -.927 l 4.686 -2.712 c .285 -.166 .428 -.404 .428 -.737 v -6.898 l 1.974 1.142 c .167 .095 .238 .238 .238 .428 v 5.233 c 0 2.545 -1.974 4.472 -4.614 4.472 z m -5.637 -5.303 l -4.544 -2.617 c -1.308 -.761 -2.188 -2.378 -2.188 -3.948 A 4.482 4.482 0 0 1 4.21 6.327 v 5.423 c 0 .333 .143 .571 .428 .738 l 5.947 3.449 -1.95 1.118 a .432 .432 0 0 1 -.476 0 z m -.262 3.9 c -2.688 0 -4.662 -2.021 -4.662 -4.519 0 -.19 .024 -.38 .047 -.57 l 4.686 2.71 c .286 .167 .571 .167 .856 0 l 5.97 -3.448 v 2.26 c 0 .19 -.07 .333 -.237 .428 l -4.543 2.616 c -.619 .357 -1.356 .523 -2.117 .523 z m 5.899 2.83 a 5.947 5.947 0 0 0 5.827 -4.756 C 22.287 18.339 24 15.84 24 13.296 c 0 -1.665 -.713 -3.282 -1.998 -4.448 .119 -.5 .19 -.999 .19 -1.498 0 -3.401 -2.759 -5.947 -5.946 -5.947 -.642 0 -1.26 .095 -1.88 .31 A 5.962 5.962 0 0 0 10.205 0 a 5.947 5.947 0 0 0 -5.827 4.757 C 1.713 5.447 0 7.945 0 10.49 c 0 1.666 .713 3.283 1.998 4.448 -.119 .5 -.19 1 -.19 1.499 0 3.401 2.759 5.946 5.946 5.946 .642 0 1.26 -.095 1.88 -.309 a 5.96 5.96 0 0 0 4.162 1.713 z")
        }

        private val geminiPath: Path by lazy {
            parseSvg("M 20.616 10.835 a 14.147 14.147 0 0 1 -4.45 -3.001 14.111 14.111 0 0 1 -3.678 -6.452 .503 .503 0 0 0 -.975 0 14.134 14.134 0 0 1 -3.679 6.452 14.155 14.155 0 0 1 -4.45 3.001 c -.65 .28 -1.318 .505 -2.002 .678 a .502 .502 0 0 0 0 .975 c .684 .172 1.35 .397 2.002 .677 a 14.147 14.147 0 0 1 4.45 3.001 14.112 14.112 0 0 1 3.679 6.453 .502 .502 0 0 0 .975 0 c .172 -.685 .397 -1.351 .677 -2.003 a 14.145 14.145 0 0 1 3.001 -4.45 14.113 14.113 0 0 1 6.453 -3.678 .503 .503 0 0 0 0 -.975 13.245 13.245 0 0 1 -2.003 -.678 z")
        }

        private val claudePath: Path by lazy {
            parseSvg("M 4.709 15.955 l 4.72 -2.647 .08 -.23 -.08 -.128 H 9.2 l -.79 -.048 -2.698 -.073 -2.339 -.097 -2.266 -.122 -.571 -.121 L 0 11.784 l .055 -.352 .48 -.321 .686 .06 1.52 .103 2.278 .158 1.652 .097 2.449 .255 h .389 l .055 -.157 -.134 -.098 -.103 -.097 -2.358 -1.596 -2.552 -1.688 -1.336 -.972 -.724 -.491 -.364 -.462 -.158 -1.008 .656 -.722 .881 .06 .225 .061 .893 .686 1.908 1.476 2.491 1.833 .365 .304 .145 -.103 .019 -.073 -.164 -.274 -1.355 -2.446 -1.446 -2.49 -.644 -1.032 -.17 -.619 a 2.97 2.97 0 0 1 -.104 -.729 L 6.283 .134 6.696 0 l .996 .134 .42 .364 .62 1.414 1.002 2.229 1.555 3.03 .456 .898 .243 .832 .091 .255 h .158 V 9.01 l .128 -1.706 .237 -2.095 .23 -2.695 .08 -.76 .376 -.91 .747 -.492 .584 .28 .48 .685 -.067 .444 -.286 1.851 -.559 2.903 -.364 1.942 h .212 l .243 -.242 .985 -1.306 1.652 -2.064 .73 -.82 .85 -.904 .547 -.431 h 1.033 l .76 1.129 -.34 1.166 -1.064 1.347 -.881 1.142 -1.264 1.7 -.79 1.36 .073 .11 .188 -.02 2.856 -.606 1.543 -.28 1.841 -.315 .833 .388 .091 .395 -.328 .807 -1.969 .486 -2.309 .462 -3.439 .813 -.042 .03 .049 .061 1.549 .146 .662 .036 h 1.622 l 3.02 .225 .79 .522 .474 .638 -.079 .485 -1.215 .62 -1.64 -.389 -3.829 -.91 -1.312 -.329 h -.182 v .11 l 1.093 1.068 2.006 1.81 2.509 2.33 .127 .578 -.322 .455 -.34 -.049 -2.205 -1.657 -.851 -.747 -1.926 -1.62 h -.128 v .17 l .444 .649 2.345 3.521 .122 1.08 -.17 .353 -.608 .213 -.668 -.122 -1.374 -1.925 -1.415 -2.167 -1.143 -1.943 -.14 .08 -.674 7.254 -.316 .37 -.729 .28 -.607 -.461 -.322 -.747 .322 -1.476 .389 -1.924 .315 -1.53 .286 -1.9 .17 -.632 -.012 -.042 -.14 .018 -1.434 1.967 -2.18 2.945 -1.726 1.845 -.414 .164 -.717 -.37 .067 -.662 .401 -.589 2.388 -3.036 1.44 -1.882 .93 -1.086 -.006 -.158 h -.055 L 4.132 18.56 l -1.13 .146 -.487 -.456 .061 -.746 .231 -.243 1.908 -1.312 -.006 .006 z")
        }

        private val grokPath: Path by lazy {
            parseSvg("M 9.27 15.29 l 7.978 -5.897 c .391 -.29 .95 -.177 1.137 .272 .98 2.369 .542 5.215 -1.41 7.169 -1.951 1.954 -4.667 2.382 -7.149 1.406 l -2.711 1.257 c 3.889 2.661 8.611 2.003 11.562 -.953 2.341 -2.344 3.066 -5.539 2.388 -8.42 l .006 .007 c -.983 -4.232 .242 -5.924 2.75 -9.383 .06 -.082 .12 -.164 .179 -.248 l -3.301 3.305 v -.01 L 9.267 15.292 M 7.623 16.723 c -2.792 -2.67 -2.31 -6.801 .071 -9.184 1.761 -1.763 4.647 -2.483 7.166 -1.425 l 2.705 -1.25 a 7.808 7.808 0 0 0 -1.829 -1 A 8.975 8.975 0 0 0 5.984 5.83 c -2.533 2.536 -3.33 6.436 -1.962 9.764 1.022 2.487 -.653 4.246 -2.34 6.022 -.599 .63 -1.199 1.259 -1.682 1.925 l 7.62 -6.815")
        }

        private val perplexityPath: Path by lazy {
            parseSvg("M 19.785 0 v 7.272 H 22.5 V 17.62 h -2.935 V 24 l -7.037 -6.194 v 6.145 h -1.091 v -6.152 L 4.392 24 v -6.465 H 1.5 V 7.188 h 2.884 V 0 l 7.053 6.494 V .19 h 1.09 v 6.49 L 19.786 0 z m -7.257 9.044 v 7.319 l 5.946 5.234 V 14.44 l -5.946 -5.397 z m -1.099 -.08 l -5.946 5.398 v 7.235 l 5.946 -5.234 V 8.965 z m 8.136 7.58 h 1.844 V 8.349 H 13.46 l 6.105 5.54 v 2.655 z m -8.982 -8.28 H 2.59 v 8.195 h 1.8 v -2.576 l 6.192 -5.62 z M 5.475 2.476 v 4.71 h 5.115 l -5.115 -4.71 z m 13.219 0 l -5.115 4.71 h 5.115 v -4.71 z")
        }

        private val copilotAPath: Path by lazy {
            parseSvg("M 16.295 5.29 l -0.242 0.986 h -2.32 c -1.721 0 -3.22 1.197 -3.638 2.902 l -2.101 8.593 H 3.798 c -2.44 0 -4.229 -2.342 -3.637 -4.761 l 2.106 -8.612 c 0.557 -2.274 2.556 -3.87 4.85 -3.87 h 5.54 c 2.44 0 4.23 2.343 3.638 4.761 z")
        }

        private val copilotBPath: Path by lazy {
            parseSvg("M 7.752 18.758 l 0.242 -0.986 h 2.321 c 1.72 0 3.22 -1.197 3.637 -2.903 l 2.102 -8.593 h 4.196 c 2.439 0 4.228 2.343 3.637 4.762 l -2.107 8.611 c -0.556 2.274 -2.555 3.87 -4.85 3.87 h -5.54 c -2.44 0 -4.229 -2.342 -3.638 -4.761 z")
        }
    }
}
