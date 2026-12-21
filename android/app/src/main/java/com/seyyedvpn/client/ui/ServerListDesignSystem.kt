package com.seyyedvpn.client.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import com.seyyedvpn.client.model.ServerProfile
import com.seyyedvpn.client.model.UiDigitLocalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Centralized design tokens for the SEYYED VPN Android Server List screen.
 * Strictly follows the Master Prompt dark navy-black + restrained purple palette,
 * with a clean coherent light-mode companion palette when the user selects Light Theme.
 */
data class ServerListTokens(
    val isLight: Boolean,
    val mainBg: String,
    val secondaryBg: String,
    val primarySurface: String,
    val elevatedSurface: String,
    val expandedCountrySurface: String,
    val selectedServerSurface: String,
    val primaryAccent: String,
    val secondaryAccent: String,
    val activeBorder: String,
    val defaultBorder: String,
    val textPrimary: String,
    val textSecondary: String,
    val textMuted: String,
    val success: String,
    val warning: String,
    val error: String,
    val offline: String,
    val divider: String,
    val btnGradStart: String,
    val btnGradMid: String,
    val btnGradEnd: String,
    val bottomNavBg: String,
    val signalUnlit: String,
    val bannerBgStart: String,
    val bannerBgEnd: String
) {
    companion object {
        fun forTheme(isLight: Boolean): ServerListTokens = if (isLight) {
            ServerListTokens(
                isLight = true,
                mainBg = "#F6F7FB",
                secondaryBg = "#ECEEF6",
                primarySurface = "#FFFFFF",
                elevatedSurface = "#F2EFFD",
                expandedCountrySurface = "#F8F7FD",
                selectedServerSurface = "#EDE7FE",
                primaryAccent = "#7B3FF2",
                secondaryAccent = "#6D28D9",
                activeBorder = "#874CFF",
                defaultBorder = "#E2E4F0",
                textPrimary = "#121324",
                textSecondary = "#52556C",
                textMuted = "#7D8198",
                success = "#0E9F6E",
                warning = "#C27803",
                error = "#E02424",
                offline = "#9498AD",
                divider = "#E6E8F2",
                btnGradStart = "#9661FF",
                btnGradMid = "#7942F4",
                btnGradEnd = "#5B2BD6",
                bottomNavBg = "#FFFFFF",
                signalUnlit = "#D5D8E6",
                bannerBgStart = "#FFFFFF",
                bannerBgEnd = "#EFE9FE"
            )
        } else {
            ServerListTokens(
                isLight = false,
                mainBg = "#090B15",
                secondaryBg = "#0D101C",
                primarySurface = "#131522",
                elevatedSurface = "#191B2B",
                expandedCountrySurface = "#141626",
                selectedServerSurface = "#241B45",
                primaryAccent = "#8147F5",
                secondaryAccent = "#A47AFF",
                activeBorder = "#874CFF",
                defaultBorder = "#26283B",
                textPrimary = "#F5F4FA",
                textSecondary = "#A5A4B8",
                textMuted = "#74778C",
                success = "#36E69A",
                warning = "#F4C45E",
                error = "#F16C78",
                offline = "#686B7E",
                divider = "#252737",
                btnGradStart = "#A06AFF",
                btnGradMid = "#7942F4",
                btnGradEnd = "#5025BE",
                bottomNavBg = "#10121F",
                signalUnlit = "#2E3147",
                bannerBgStart = "#131522",
                bannerBgEnd = "#1E163A"
            )
        }
    }
}

/**
 * Partially cropped decorative vector globe for the Smart Connection Banner.
 * Lightweight static Canvas draw (zero continuous animation, zero battery drain,
 * excluded from screen readers).
 */
class SmartGlobeBannerArtworkView(
    context: Context,
    private val isLight: Boolean,
    private val isRtl: Boolean
) : View(context) {

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val landPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val d = resources.displayMetrics.density
        val r = h * 0.78f
        val cx = if (isRtl) w - r * 0.42f else r * 0.42f
        val cy = h * 0.56f

        // Soft ambient purple atmospheric halo behind globe rim
        glowPaint.shader = RadialGradient(
            cx, cy, r * 1.32f,
            intArrayOf(
                Color.parseColor(if (isLight) "#2E8147F5" else "#488147F5"),
                Color.parseColor(if (isLight) "#128147F5" else "#1A8147F5"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.55f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 1.32f, glowPaint)

        // Deep globe sphere fill
        glowPaint.shader = RadialGradient(
            cx - r * 0.28f, cy - r * 0.25f, r * 1.1f,
            intArrayOf(
                Color.parseColor(if (isLight) "#D9CCF9" else "#2B1E57"),
                Color.parseColor(if (isLight) "#EDE7FE" else "#121327"),
                Color.parseColor(if (isLight) "#F5F2FE" else "#0A0C18")
            ),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, glowPaint)

        // Clip inside sphere for subtle meridians, parallels, and stylized continent silhouettes
        canvas.save()
        val clipPath = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
        canvas.clipPath(clipPath)

        gridPaint.strokeWidth = 1f * d
        gridPaint.color = Color.parseColor(if (isLight) "#337B3FF2" else "#38A47AFF")
        // Parallels
        for (f in floatArrayOf(-0.48f, -0.15f, 0.2f, 0.52f)) {
            val ry = r * 0.24f
            val yOff = cy + r * f
            canvas.drawOval(RectF(cx - r * 0.96f, yOff - ry, cx + r * 0.96f, yOff + ry), gridPaint)
        }
        // Meridians
        for (f in floatArrayOf(0.32f, 0.66f)) {
            canvas.drawOval(RectF(cx - r * f, cy - r, cx + r * f, cy + r), gridPaint)
        }

        // Subtle continent blobs
        landPaint.color = Color.parseColor(if (isLight) "#447B3FF2" else "#449061F9")
        val p1 = Path().apply {
            moveTo(cx - r * 0.52f, cy - r * 0.28f)
            cubicTo(cx - r * 0.25f, cy - r * 0.44f, cx + r * 0.08f, cy - r * 0.30f, cx + r * 0.04f, cy - r * 0.05f)
            cubicTo(cx - r * 0.06f, cy + r * 0.14f, cx - r * 0.36f, cy + r * 0.06f, cx - r * 0.52f, cy - r * 0.28f)
            close()
        }
        canvas.drawPath(p1, landPaint)

        val p2 = Path().apply {
            moveTo(cx + r * 0.10f, cy + r * 0.08f)
            cubicTo(cx + r * 0.36f, cy - r * 0.02f, cx + r * 0.56f, cy + r * 0.20f, cx + r * 0.38f, cy + r * 0.45f)
            cubicTo(cx + r * 0.20f, cy + r * 0.50f, cx + r * 0.04f, cy + r * 0.30f, cx + r * 0.10f, cy + r * 0.08f)
            close()
        }
        canvas.drawPath(p2, landPaint)

        // Subtle glowing routing nodes
        dotPaint.color = Color.parseColor(if (isLight) "#7B3FF2" else "#C4A7FF")
        canvas.drawCircle(cx - r * 0.26f, cy - r * 0.18f, 2.3f * d, dotPaint)
        canvas.drawCircle(cx + r * 0.22f, cy + r * 0.16f, 2.0f * d, dotPaint)
        canvas.drawCircle(cx - r * 0.04f, cy + r * 0.28f, 1.8f * d, dotPaint)

        canvas.restore()

        // Illuminated purple rim
        rimPaint.strokeWidth = 1.6f * d
        rimPaint.shader = LinearGradient(
            cx - r, cy - r, cx + r, cy + r,
            Color.parseColor("#B794FF"),
            Color.parseColor("#5D2CE0"),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, rimPaint)
    }
}

/**
 * Consistent single-family outline vector icons for the Server List screen.
 */
class ServerListVectorIconView(
    context: Context,
    private val iconKey: String
) : View(context) {

    var tintColor: Int = Color.parseColor("#A5A4B8")
        set(value) {
            field = value
            invalidate()
        }

    var filled: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h) / 24f
        val ox = (w - 24f * s) * 0.5f
        val oy = (h - 24f * s) * 0.5f

        strokePaint.color = tintColor
        strokePaint.strokeWidth = 1.9f * s
        fillPaint.color = tintColor

        fun x(v: Float) = ox + v * s
        fun y(v: Float) = oy + v * s

        when (iconKey) {
            "search" -> {
                canvas.drawCircle(x(11f), y(11f), 7f * s, strokePaint)
                canvas.drawLine(x(16.2f), y(16.2f), x(20.5f), y(20.5f), strokePaint)
            }
            "more_vert" -> {
                canvas.drawCircle(x(12f), y(5.5f), 1.6f * s, fillPaint)
                canvas.drawCircle(x(12f), y(12f), 1.6f * s, fillPaint)
                canvas.drawCircle(x(12f), y(18.5f), 1.6f * s, fillPaint)
            }
            "close" -> {
                canvas.drawLine(x(6f), y(6f), x(18f), y(18f), strokePaint)
                canvas.drawLine(x(18f), y(6f), x(6f), y(18f), strokePaint)
            }
            "star" -> {
                val p = Path().apply {
                    moveTo(x(12f), y(2.8f))
                    lineTo(x(14.9f), y(8.7f))
                    lineTo(x(21.4f), y(9.6f))
                    lineTo(x(16.7f), y(14.2f))
                    lineTo(x(17.8f), y(20.7f))
                    lineTo(x(12f), y(17.6f))
                    lineTo(x(6.2f), y(20.7f))
                    lineTo(x(7.3f), y(14.2f))
                    lineTo(x(2.6f), y(9.6f))
                    lineTo(x(9.1f), y(8.7f))
                    close()
                }
                if (filled) canvas.drawPath(p, fillPaint) else canvas.drawPath(p, strokePaint)
            }
            "bolt" -> {
                val p = Path().apply {
                    moveTo(x(13.2f), y(2.5f))
                    lineTo(x(4.5f), y(13.5f))
                    lineTo(x(11.6f), y(13.5f))
                    lineTo(x(10.8f), y(21.5f))
                    lineTo(x(19.5f), y(10.5f))
                    lineTo(x(12.4f), y(10.5f))
                    close()
                }
                canvas.drawPath(p, strokePaint)
            }
            "signal" -> {
                canvas.drawLine(x(4f), y(19f), x(4f), y(15f), strokePaint)
                canvas.drawLine(x(9.3f), y(19f), x(9.3f), y(11.5f), strokePaint)
                canvas.drawLine(x(14.6f), y(19f), x(14.6f), y(8f), strokePaint)
                canvas.drawLine(x(20f), y(19f), x(20f), y(4.5f), strokePaint)
            }
            "eco" -> {
                val p = Path().apply {
                    moveTo(x(19.5f), y(4.5f))
                    cubicTo(x(12f), y(4.5f), x(5.5f), y(9f), x(5.5f), y(18.5f))
                    cubicTo(x(14.5f), y(18.5f), x(19.5f), y(13.5f), x(19.5f), y(4.5f))
                    close()
                }
                canvas.drawPath(p, strokePaint)
                canvas.drawLine(x(5.5f), y(18.5f), x(13.5f), y(10.5f), strokePaint)
            }
            "server_stack" -> {
                canvas.drawRoundRect(RectF(x(3.5f), y(4f), x(20.5f), y(10.5f)), 2.5f * s, 2.5f * s, strokePaint)
                canvas.drawRoundRect(RectF(x(3.5f), y(13.5f), x(20.5f), y(20f)), 2.5f * s, 2.5f * s, strokePaint)
                canvas.drawCircle(x(7.5f), y(7.25f), 1.0f * s, fillPaint)
                canvas.drawCircle(x(7.5f), y(16.75f), 1.0f * s, fillPaint)
            }
            "list_view" -> {
                canvas.drawLine(x(8.5f), y(6.5f), x(20f), y(6.5f), strokePaint)
                canvas.drawLine(x(8.5f), y(12f), x(20f), y(12f), strokePaint)
                canvas.drawLine(x(8.5f), y(17.5f), x(20f), y(17.5f), strokePaint)
                canvas.drawCircle(x(4.5f), y(6.5f), 1.2f * s, fillPaint)
                canvas.drawCircle(x(4.5f), y(12f), 1.2f * s, fillPaint)
                canvas.drawCircle(x(4.5f), y(17.5f), 1.2f * s, fillPaint)
            }
            "grid_view" -> {
                canvas.drawRoundRect(RectF(x(4f), y(4f), x(10.5f), y(10.5f)), 1.8f * s, 1.8f * s, strokePaint)
                canvas.drawRoundRect(RectF(x(13.5f), y(4f), x(20f), y(10.5f)), 1.8f * s, 1.8f * s, strokePaint)
                canvas.drawRoundRect(RectF(x(4f), y(13.5f), x(10.5f), y(20f)), 1.8f * s, 1.8f * s, strokePaint)
                canvas.drawRoundRect(RectF(x(13.5f), y(13.5f), x(20f), y(20f)), 1.8f * s, 1.8f * s, strokePaint)
            }
            "chevron_down" -> {
                val p = Path().apply {
                    moveTo(x(6f), y(9f))
                    lineTo(x(12f), y(15f))
                    lineTo(x(18f), y(9f))
                }
                canvas.drawPath(p, strokePaint)
            }
            "chevron_up" -> {
                val p = Path().apply {
                    moveTo(x(6f), y(15f))
                    lineTo(x(12f), y(9f))
                    lineTo(x(18f), y(15f))
                }
                canvas.drawPath(p, strokePaint)
            }
            "check" -> {
                val p = Path().apply {
                    moveTo(x(5.5f), y(12.5f))
                    lineTo(x(10f), y(17f))
                    lineTo(x(18.5f), y(7.5f))
                }
                canvas.drawPath(p, strokePaint)
            }
        }
    }
}

object ServerListBadgeHelper {

    fun formatMultiplier(mult: Double): String {
        return if (abs(mult - mult.roundToInt()) < 0.01) {
            String.format(Locale.US, "%.1f×", mult)
        } else {
            String.format(Locale.US, "%.1f×", mult)
        }
    }

    /** Returns Triple(textHex, bgHex, borderHex) per Master Prompt Section 19. */
    fun multiplierColors(mult: Double, tk: ServerListTokens): Triple<String, String, String> {
        return when {
            mult < 0.99 -> if (tk.isLight) Triple("#065F46", "#D1FAE5", "#6EE7B7") else Triple("#36E69A", "#152B27", "#2A6F54")
            mult <= 1.05 -> if (tk.isLight) Triple("#5B21B6", "#EDE9FE", "#C4B5FD") else Triple("#B99CFF", "#1D1935", "#473778")
            mult <= 1.75 -> if (tk.isLight) Triple("#92400E", "#FEF3C7", "#FCD34D") else Triple("#F4C45E", "#2C2518", "#6C5626")
            else -> if (tk.isLight) Triple("#9F1239", "#FFE4E6", "#FDA4AF") else Triple("#F16C78", "#2E1820", "#6F2D3A")
        }
    }

    /** Returns single multiplier if all servers share the same coefficient, or min–max range. */
    fun countryMultiplierSummary(nodes: List<ServerProfile>): String {
        val valid = nodes.map { it.trafficMultiplier }.filter { !it.isNaN() && it > 0.0 }
        if (valid.isEmpty()) return ""
        val minM = valid.minOrNull() ?: return ""
        val maxM = valid.maxOrNull() ?: return ""
        return if (abs(maxM - minM) < 0.05) {
            formatMultiplier(minM)
        } else {
            "${formatMultiplier(minM)}–${formatMultiplier(maxM)}"
        }
    }

    /** Semantic ping color thresholds per Master Prompt Section 21. */
    fun pingColorHex(latencyMs: Int, tk: ServerListTokens): String = when {
        latencyMs == 0 -> tk.error
        latencyMs < 0 -> tk.textMuted
        latencyMs <= 180 -> tk.success
        latencyMs <= 300 -> tk.warning
        else -> tk.error
    }

    /** Shows the interactive traffic multiplier explanation modal per Master Prompt Section 19. */
    fun showMultiplierInfoDialog(
        activity: Activity,
        mult: Double,
        isFa: Boolean,
        tk: ServerListTokens
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).roundToInt()

        val dlg = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = GradientDrawable().apply {
                setColor(Color.parseColor(tk.elevatedSurface))
                setStroke(dp(1.2f), Color.parseColor(tk.activeBorder))
                cornerRadius = 18f * d
            }
            setPadding(dp(20f), dp(18f), dp(20f), dp(18f))
        }

        val (fgHex, bgHex, bdHex) = multiplierColors(mult, tk)
        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        headerRow.addView(TextView(activity).apply {
            text = if (isFa) "ضریب مصرف ترافیک" else "Traffic Consumption Multiplier"
            setTextColor(Color.parseColor(tk.textPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        headerRow.addView(TextView(activity).apply {
            text = formatMultiplier(mult)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                setStroke(dp(1f), Color.parseColor(bdHex))
                cornerRadius = 10f * d
            }
            setPadding(dp(10f), dp(3f), dp(10f), dp(3f))
        })
        card.addView(headerRow)

        val desc = if (isFa) {
            "ضریب مصرف مشخص می‌کند چه مقدار از حجم اشتراک شما هنگام استفاده از این سرور کسر می‌شود."
        } else {
            "The traffic multiplier determines how much of your subscription quota is deducted when using this server."
        }
        card.addView(TextView(activity).apply {
            text = desc
            setTextColor(Color.parseColor(tk.textSecondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setLineSpacing(4f * d, 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        })

        // Dynamic calculation example based on the actual server multiplier
        val deductedMb = (mult * 1000.0).roundToInt()
        val multStrFa = UiDigitLocalizer.digits(String.format(Locale.US, "%.1f", mult).replace('.', '٫'))
        val exampleText = if (isFa) {
            if (deductedMb >= 1000) {
                val gbStr = UiDigitLocalizer.digits(String.format(Locale.US, "%.1f", mult).replace('.', '٫'))
                "مثال: با ضریب $multStrFa، به‌ازای مصرف ۱ گیگابایت اینترنت، $gbStr گیگابایت از حجم اشتراک شما کسر می‌شود."
            } else {
                val mbStr = UiDigitLocalizer.digits("$deductedMb")
                "مثال: با ضریب $multStrFa، به‌ازای مصرف ۱ گیگابایت اینترنت، $mbStr مگابایت از حجم اشتراک شما کسر می‌شود."
            }
        } else {
            if (deductedMb >= 1000) {
                "Example: At ${formatMultiplier(mult)}, using 1 GB of internet deducts ${String.format(Locale.US, "%.1f", mult)} GB from your quota."
            } else {
                "Example: At ${formatMultiplier(mult)}, using 1 GB of internet deducts $deductedMb MB from your quota."
            }
        }
        card.addView(TextView(activity).apply {
            text = exampleText
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            setLineSpacing(3f * d, 1f)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                setStroke(dp(1f), Color.parseColor(bdHex))
                cornerRadius = 12f * d
            }
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14f)
            }
        })

        val okBtn = TextView(activity).apply {
            text = if (isFa) "متوجه شدم" else "Got it"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.parseColor(tk.btnGradStart),
                    Color.parseColor(tk.btnGradMid),
                    Color.parseColor(tk.btnGradEnd)
                )
            ).apply { cornerRadius = 12f * d }
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
            setOnClickListener { dlg.dismiss() }
        }
        card.addView(okBtn)

        dlg.setContentView(card)
        dlg.window?.setLayout((activity.resources.displayMetrics.widthPixels * 0.88f).roundToInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }
}
