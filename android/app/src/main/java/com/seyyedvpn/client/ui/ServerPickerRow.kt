package com.seyyedvpn.client.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.seyyedvpn.client.model.ServerProfile
import java.util.Locale

/** ListView recycles these rows on every round of latency updates. */
internal class ServerPickerRow(
    activity: Activity,
    private val fa: Boolean,
    private val colors: ServerListTokens,
    onConnect: (ServerProfile) -> Unit,
    onPing: (ServerProfile) -> Unit,
    onStar: (ServerProfile) -> Unit
) : LinearLayout(activity) {
    companion object {
        const val MULTIPLIER_DP = 62
        const val PING_DP = 76
        const val STAR_DP = 48
        const val END_DP = 4
    }

    private lateinit var profile: ServerProfile
    private val destination = LinearLayout(activity)
    private val flag = CountryFlagView(activity)
    private val check = ServerListVectorIconView(activity, "check")
    private val star = ServerListVectorIconView(activity, "star")
    private val favorite = FrameLayout(activity)
    private val title = label(16f, colors.textPrimary)
    private val transport = label(11f, "#FF626C").apply {
        typeface = AppFonts.spaceBold(context)
        textAlignment = TEXT_ALIGNMENT_VIEW_START
    }
    private val detail = label(12f, colors.textSecondary)
    private val multiplier = metric(14f).apply {
        typeface = AppFonts.spaceBold(context)
        compoundDrawablePadding = dp(3)
    }
    private val highUsage = UsageBoostIcon(dp(14))
    private val ping = metric(14f)

    private fun dp(value: Int) = context.dp(value.toFloat())

    private fun label(size: Float, color: String) = TextView(context).apply {
        typeface = AppFonts.regular(context)
        textSize = size
        setTextColor(Color.parseColor(color))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
    }

    private fun metric(size: Float) = label(size, colors.textSecondary).apply {
        textDirection = TEXT_DIRECTION_LTR
        gravity = Gravity.CENTER
        typeface = AppFonts.spaceMedium(context)
        fontFeatureSettings = "tnum"
        minimumHeight = dp(48)
        minimumWidth = dp(52)
    }

    private fun feedback(base: Int = Color.TRANSPARENT) = RippleDrawable(
        ColorStateList.valueOf(Color.parseColor(colors.secondaryAccent) and 0xffffff or 0x26000000),
        ColorDrawable(base), ColorDrawable(Color.WHITE)
    )

    init {
        layoutDirection = if (fa) LAYOUT_DIRECTION_RTL else LAYOUT_DIRECTION_LTR
        orientation = VERTICAL
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(18), 0, dp(END_DP), 0)
        }
        destination.apply {
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { onConnect(profile) }
            background = feedback()
        }
        val mark = FrameLayout(context)
        mark.addView(flag, FrameLayout.LayoutParams(dp(32), dp(23), Gravity.CENTER))
        mark.addView(check, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.BOTTOM or Gravity.END))
        check.setPadding(dp(2), dp(2), dp(2), dp(2))
        check.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(Color.parseColor(this@ServerPickerRow.colors.primaryAccent))
        }
        check.tintColor = Color.WHITE
        destination.addView(mark, dp(38), dp(38))
        title.typeface = AppFonts.bold(context)
        title.maxLines = 2
        detail.maxLines = 2
        detail.textAlignment = TEXT_ALIGNMENT_VIEW_START
        destination.addView(LinearLayout(context).apply {
            orientation = VERTICAL
            setPaddingRelative(dp(10), dp(8), dp(4), dp(8))
            addView(title, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            addView(transport, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            addView(detail, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(destination, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        multiplier.background = feedback()
        multiplier.setOnClickListener {
            ServerListBadgeHelper.showMultiplierInfoDialog(activity, profile.trafficMultiplier, fa, colors)
        }
        ping.background = feedback()
        ping.setOnClickListener { onPing(profile) }
        favorite.addView(star, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        favorite.background = feedback()
        favorite.setOnClickListener { onStar(profile) }

        // At large type sizes, keep the full width for the name and move actions underneath.
        val config = resources.configuration
        val stacked = config.screenWidthDp / config.fontScale < 295
        val actions = if (stacked) LinearLayout(context).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPaddingRelative(0, 0, dp(END_DP), 0)
        } else row
        actions.addView(multiplier, if (stacked) LayoutParams.WRAP_CONTENT else dp(MULTIPLIER_DP), LayoutParams.WRAP_CONTENT)
        actions.addView(ping, if (stacked) LayoutParams.WRAP_CONTENT else dp(PING_DP), LayoutParams.WRAP_CONTENT)
        actions.addView(favorite, dp(STAR_DP), dp(48))
        addView(row)
        if (stacked) addView(actions)
        addView(View(context).apply { setBackgroundColor(Color.parseColor(colors.divider)) },
            LayoutParams(LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(66) })
    }

    fun bind(item: ServerProfile, compact: Boolean, selected: Boolean, connected: Boolean, connecting: Boolean) {
        profile = item
        val marked = selected || connected || connecting
        val state = when {
            connected -> if (fa) "متصل" else "Connected"
            connecting -> if (fa) "در حال اتصال" else "Connecting"
            selected -> if (fa) "انتخاب شده" else "Selected"
            else -> ""
        }
        flag.countryCode = item.exitCountry.ifBlank { "GL" }.uppercase(Locale.ROOT)
        check.visibility = if (marked) VISIBLE else GONE
        setBackgroundColor(Color.parseColor(if (marked) colors.selectedServerSurface else colors.mainBg))
        transport.text = item.routeLabel
        title.text = if (item.exitCountry.isBlank() || item.exitCountry == item.countryCode) item.name
            else com.seyyedvpn.client.core.CountryDetector.getCountryName(item.exitCountry, if (fa) "fa" else "en") + " · " + item.name
        if (item.exitCountry.ifBlank { item.countryCode } == "AL") {
            title.text = android.text.SpannableStringBuilder(title.text).apply {
                append("  🎬 ")
                val start = length
                append(if (fa) "یوتوب" else "YouTube")
                setSpan(android.text.style.RelativeSizeSpan(0.69f), start, length, 33)
                setSpan(android.text.style.ForegroundColorSpan(Color.parseColor(colors.textSecondary)), start, length, 33)
            }
        }
        detail.setTextColor(Color.parseColor(colors.secondaryAccent))
        detail.text = state
        detail.visibility = if (state.isEmpty()) GONE else VISIBLE
        destination.minimumHeight = dp(if (compact) 54 else 72)
        destination.isSelected = marked
        destination.contentDescription = (if (fa) "اتصال به " else "Connect to ") + item.name + ", " + detail.text
        val costly = item.trafficMultiplier > 1.0
        multiplier.setTextColor(Color.parseColor(if (costly) colors.textPrimary else colors.textSecondary))
        multiplier.setCompoundDrawablesWithIntrinsicBounds(if (costly) highUsage else null, null, null, null)
        multiplier.text = ServerListBadgeHelper.formatMultiplier(item.trafficMultiplier)
        multiplier.contentDescription = (if (fa) "ضریب مصرف " else "Traffic multiplier ") + multiplier.text
        ping.text = when {
            item.latencyMs > 0 -> "${item.latencyMs} ms"
            item.latencyMs == -2 -> "…"
            item.latencyMs == 0 -> if (fa) "بی‌پاسخ" else "Timeout"
            else -> if (fa) "تست" else "Test"
        }
        ping.typeface = if (fa && item.latencyMs <= 0) AppFonts.regular(context) else AppFonts.spaceMedium(context)
        ping.setTextColor(Color.parseColor(when {
            item.latencyMs == 0 -> if (colors.isLight) "#B42337" else colors.error
            item.latencyMs in 1..165 -> if (colors.isLight) "#096A53" else "#76DAB8"
            item.latencyMs > 0 -> colors.textPrimary
            else -> colors.secondaryAccent
        }))
        ping.contentDescription = (if (fa) "تست پینگ " else "Test ping for ") + item.name + ", " + ping.text
        star.filled = item.isFavorite
        star.tintColor = Color.parseColor(if (item.isFavorite) colors.secondaryAccent else colors.textSecondary)
        favorite.contentDescription = when {
            item.isFavorite -> if (fa) "حذف از منتخب‌ها" else "Remove favorite"
            else -> if (fa) "افزودن به منتخب‌ها" else "Add favorite"
        } + " " + item.name
    }
}

private class UsageBoostIcon(private val size: Int) : android.graphics.drawable.Drawable() {
    private val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
        strokeWidth = size * .15f
    }
    private val arrows = android.graphics.Path().apply {
        for (y in listOf(.15f, .54f)) {
            moveTo(.17f*size,(y+.28f)*size)
            lineTo(.5f*size,y*size)
            lineTo(.83f*size,(y+.28f)*size)
        }
    }
    private val hsv = floatArrayOf(0f,.78f,1f)
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun draw(canvas: android.graphics.Canvas) {
        val animate = android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled()
        hsv[0] = if (animate) android.os.SystemClock.uptimeMillis() % 4800L * .075f else 12f
        pen.color = Color.HSVToColor(pen.alpha,hsv)
        canvas.save()
        canvas.translate(bounds.left.toFloat(),bounds.top.toFloat())
        canvas.drawPath(arrows,pen)
        canvas.restore()
        if (animate && isVisible) scheduleSelf(tick,android.os.SystemClock.uptimeMillis()+50L)
    }
    private val tick = Runnable { invalidateSelf() }
    override fun setAlpha(alpha: Int) { pen.alpha = alpha }
    override fun setColorFilter(filter: android.graphics.ColorFilter?) { pen.colorFilter = filter }
    @Deprecated("Deprecated in Android")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
