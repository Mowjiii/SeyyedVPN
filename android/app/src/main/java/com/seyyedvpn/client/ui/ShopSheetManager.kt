package com.seyyedvpn.client.ui

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.seyyedvpn.client.model.UiDigitLocalizer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.Executors

data class ShopPlanItem(
    val id: Int,
    val nameFa: String,
    val nameEn: String,
    val badge: String,
    val descFa: String,
    val dataGb: Double,
    val durationDays: Int,
    val maxDevices: Int,
    val priceToman: Int,
    val priceUsdt: Double,
    val isFeatured: Boolean
)

data class ShopLookedUpAccount(
    val renewTargetToken: String,
    val displayUsername: String,
    val loginUsername: String,
    val hasAppCredentials: Boolean,
    val status: String,
    val statusFa: String,
    val usedGb: Double,
    val limitGb: Double,
    val remainingGb: Double,
    val remainingDays: Int
)

class ShopSheetManager(
    private val activity: Activity,
    private val apiBaseUrl: String,
    private val isFa: Boolean,
    private val isLight: Boolean,
    private val sessionTokenProvider: () -> String,
    private val onPickReceiptImage: ((Uri?) -> Unit) -> Unit,
    private val onRescue: (List<String>, Int) -> Unit,
    private val onStopRescue: () -> Unit,
    private val onTemporaryAccess: () -> Unit,
    private val onRenewSuccess: () -> Unit,
    private val onNewAccountSuccess: (username: String, password: String) -> Unit,
    private val onPreLoginRenewSuccess: ((loginUsername: String, rawIdentifier: String, hasAppCredentials: Boolean) -> Unit)? = null,
    private val deviceIdProvider: () -> String = { "" }
) {
    private val io = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())
    private var dialog: Dialog? = null
    private var pollRunnable: Runnable? = null
    private var countdownRunnable: Runnable? = null
    private val activeAnimators = mutableListOf<ValueAnimator>()

    private var plans: List<ShopPlanItem> = emptyList()
    private val sales by lazy { SalesAccess(activity,deviceIdProvider()) }
    private val checkout by lazy { activity.getSharedPreferences("shop.pending",android.content.Context.MODE_PRIVATE) }
    private var verified = false
    private var cardEnabled = true
    private var bep20Enabled = true
    private var selectedPlanId = 0
    private var selectedMethod = "card"
    private var appliedCoupon = ""
    private var discountToman = 0
    private var orderType = "renew"
    private var pendingNewUsername = ""
    private var pendingNewPassword = ""
    private var preLoginLookupInput = ""
    private var lookedUpAccount: ShopLookedUpAccount? = null
    private var lookupBusy = false

    private val isLoggedIn: Boolean
        get() = sessionTokenProvider().isNotBlank()

    private var activeOrderCode = ""
    private var activeOrderObj: JSONObject? = null
    private var receiptImageB64 = ""
    private var currentManualUnlockSec = 45
    private var lastCheckoutManualUnlocked = false

    private var countdownTextView: TextView? = null
    private var countdownBarFill: View? = null
    private lateinit var contentHost: LinearLayout

    private fun dp(v: Float): Int = (v * activity.resources.displayMetrics.density).toInt()
    private fun d(s: String): String = UiDigitLocalizer.digits(s)
    private fun fmtNum(n: Int): String = d(NumberFormat.getInstance(Locale.US).format(n))
    private fun fmtNum(n: Long): String = d(NumberFormat.getInstance(Locale.US).format(n))
    private fun fmtLong(n: Long): String = d(NumberFormat.getInstance(Locale.US).format(n))

    private fun formatCardGroups(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        if (digits.length < 8) return raw
        return digits.chunked(4).joinToString("  •  ")
    }

    private fun box(bgHex: String, strokeHex: String, radiusDp: Float, strokeDp: Float = 1.2f): GradientDrawable =
        GradientDrawable().apply {
            setColor(com.seyyedvpn.client.ThemeRemap.pc(bgHex))
            setStroke(dp(strokeDp), com.seyyedvpn.client.ThemeRemap.pc(strokeHex))
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun gradBox(
        c1: String,
        c2: String,
        radiusDp: Float,
        strokeHex: String? = null,
        strokeDp: Float = 1.2f,
        ori: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR
    ): GradientDrawable =
        GradientDrawable(ori, intArrayOf(com.seyyedvpn.client.ThemeRemap.pc(c1), com.seyyedvpn.client.ThemeRemap.pc(c2))).apply {
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(strokeDp), com.seyyedvpn.client.ThemeRemap.pc(strokeHex))
        }

    private fun triGradBox(
        c1: String,
        c2: String,
        c3: String,
        radiusDp: Float,
        strokeHex: String? = null,
        strokeDp: Float = 1.2f
    ): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(com.seyyedvpn.client.ThemeRemap.pc(c1), com.seyyedvpn.client.ThemeRemap.pc(c2), com.seyyedvpn.client.ThemeRemap.pc(c3))
        ).apply {
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(strokeDp), com.seyyedvpn.client.ThemeRemap.pc(strokeHex))
        }

    private fun lbl(txt: String, sp: Float, hex: String, bold: Boolean = false): TextView =
        TextView(activity).apply {
            text = txt
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(hex))
            typeface = if (bold) AppFonts.bold(activity) else AppFonts.regular(activity)
            includeFontPadding = false
        }

    private fun styledInput(hintTxt: String, initial: String = "", isPassword: Boolean = false, textHex: String = "#F8FAFC"): EditText =
        EditText(activity).apply {
            setText(initial)
            hint = hintTxt
            setHintTextColor(com.seyyedvpn.client.ThemeRemap.pc("#64748B"))
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(textHex))
            typeface = AppFonts.regular(activity)
            includeFontPadding = false
            textSize = 13f
            if (isPassword) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
        }

    private fun animateEntrance(view: View, delayMs: Long = 0L, dyDp: Float = 20f) {
        view.alpha = 0f
        view.translationY = dp(dyDp).toFloat()
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(delayMs)
            .setDuration(360L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
    }

    private fun attachSpringPress(view: View) {
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.965f).scaleY(0.965f).setDuration(90L).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(190L)
                        .setInterpolator(OvershootInterpolator(2.0f)).start()
                }
            }
            false
        }
    }

    private fun startPulseAnim(view: View, minAlpha: Float = 0.58f, maxAlpha: Float = 1f, durMs: Long = 1300L) {
        val anim = ObjectAnimator.ofFloat(view, View.ALPHA, maxAlpha, minAlpha, maxAlpha).apply {
            duration = durMs
            repeatCount = ValueAnimator.INFINITE
            start()
        }
        activeAnimators.add(anim)
    }

    private fun startGentleScalePulse(view: View, scaleTo: Float = 1.028f, durMs: Long = 1700L) {
        val sx = ObjectAnimator.ofFloat(view, View.SCALE_X, 1f, scaleTo, 1f).apply {
            duration = durMs
            repeatCount = ValueAnimator.INFINITE
            start()
        }
        val sy = ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f, scaleTo, 1f).apply {
            duration = durMs
            repeatCount = ValueAnimator.INFINITE
            start()
        }
        activeAnimators.add(sx)
        activeAnimators.add(sy)
    }

    private fun clearAnimators() {
        activeAnimators.forEach { it.cancel() }
        activeAnimators.clear()
    }

    private fun copyText(text: String, msg: String, feedbackBtn: TextView? = null) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("seyyed_shop", text))
        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
        if (feedbackBtn != null) {
            val prev = feedbackBtn.text
            feedbackBtn.text = "کپی شد!"
            feedbackBtn.animate().scaleX(1.06f).scaleY(1.06f).setDuration(130L).withEndAction {
                feedbackBtn.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
            }.start()
            main.postDelayed({ feedbackBtn.text = prev }, 1500L)
        }
    }

    fun open(mode: String, initialIdentifier: String = "") {
        payment = PaymentState.CHECKOUT
        waitStarted = 0L
        receiptRecorded = false
        sending = false
        orderType = mode
        preLoginLookupInput = initialIdentifier.trim()
        lookedUpAccount = null
        lookupBusy = false
        appliedCoupon = ""
        discountToman = 0
        activeOrderCode = ""
        activeOrderObj = null
        receiptImageB64 = ""
        currentManualUnlockSec = 300
        lastCheckoutManualUnlocked = false

        val dlg = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.setOnDismissListener {
            sales.cancel()
            onStopRescue()
            main.removeCallbacks(clockTick)
            stopPolling()
            stopCountdown()
            clearAnimators()
        }
        dialog = dlg

        val rootFrame = FrameLayout(activity).apply {
            background = if (isLight) {
                gradBox("#F4F6FF", "#EBF3FF", 0f)
            } else {
                triGradBox("#070815", "#0E0D26", "#06151C", 0f)
            }
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            fitsSystemWindows = true
        }

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_ALWAYS
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        contentHost = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(20f), dp(16f), dp(34f))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        scroll.addView(contentHost)
        rootFrame.addView(scroll)
        dlg.setContentView(rootFrame)
        dlg.show()

        renderLoading()
        val previous = checkout.getString("code","").orEmpty()
        if (previous.isEmpty()) fetchCatalog() else io.execute {
            val current = runCatching {
                val id=java.net.URLEncoder.encode(deviceIdProvider(),"UTF-8")
                JSONObject(httpGet("$apiBaseUrl/api/v1/shop/orders/$previous?device_id=$id"))
            }.getOrNull()
            main.post {
                if (!dlg.isShowing) return@post
                if (current == null || current.optString("status")!="pending") {
                    if (current!=null) checkout.edit().clear().apply()
                    fetchCatalog()
                } else {
                    android.app.AlertDialog.Builder(activity)
                        .setMessage("سفارش $previous هنوز باز است. خرید را ادامه می‌دهید؟")
                        .setCancelable(false)
                        .setNegativeButton("خرید جدید") { _,_ -> checkout.edit().clear().apply(); fetchCatalog() }
                        .setPositiveButton("ادامه سفارش") { _,_ ->
                            orderType=current.optString("order_type",mode)
                            activeOrderCode=previous
                            activeOrderObj=current
                            if (checkout.getBoolean("submitted",false)) showReview()
                            else renderCheckoutUi(current,current.optInt("manual_unlock_in_sec"))
                            startOrderPolling()
                            startLocalCountdown()
                        }.show()
                }
            }
        }
    }

    private fun stopPolling() {
        pollRunnable?.let { main.removeCallbacks(it) }
        pollRunnable = null
    }

    private fun stopCountdown() {
        countdownRunnable?.let { main.removeCallbacks(it) }
        countdownRunnable = null
    }

    private fun buildTopBar(step: Int): LinearLayout {
        val txtPrimary = if (isLight) "#0F172A" else "#F8FAFC"
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14f)
            }
        }
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(lbl(
            if (orderType == "new_account") (if (isFa) "خرید اشتراک ویژه Seyyed" else "Buy Seyyed Premium")
            else (if (isFa) "تمدید و ارتقای اشتراک" else "Renew & Upgrade"),
            17.5f, txtPrimary, true
        ))
        titleCol.addView(lbl(
            if (isFa) "پیگیری وضعیت پرداخت" else "Track your payment",
            11f, "#4FE4BD", true
        ))
        row.addView(titleCol)

        val closeBtn = lbl("✕", 16f, if (isLight) "#334155" else "#E2E8F0", true).apply {
            gravity = Gravity.CENTER
            background = box(if (isLight) "#E2E8F0" else "#171C36", if (isLight) "#CBD5E1" else "#333D6B", 18f)
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f))
            setOnClickListener { dialog?.dismiss() }
        }
        attachSpringPress(closeBtn)
        row.addView(closeBtn)
        wrap.addView(row)

        // 3-Step Visual Progress Stepper
        val stepper = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = box(if (isLight) "#FFFFFF" else "#10152B", if (isLight) "#CBD5E1" else "#232B4D", 14f)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        }
        val steps = listOf(
            "۱. انتخاب پلن",
            "۲. پرداخت دقیق",
            "۳. نتیجه پرداخت"
        )
        steps.forEachIndexed { idx, label ->
            val active = (idx + 1) <= step
            val isCur = (idx + 1) == step
            val pill = lbl(label, 10.5f, if (active) "#FFFFFF" else (if (isLight) "#64748B" else "#64748B"), isCur || active).apply {
                gravity = Gravity.CENTER
                background = when {
                    isCur -> gradBox("#7C3AED", "#4F46E5", 10f)
                    active -> box("#1E10B981", "#34D399", 10f)
                    else -> null
                }
                setPadding(dp(8f), dp(5f), dp(8f), dp(5f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            stepper.addView(pill)
        }
        wrap.addView(stepper)
        return wrap
    }

    private fun renderLoading() {
        clearAnimators()
        contentHost.removeAllViews()
        contentHost.addView(buildTopBar(1))
        contentHost.addView(lbl("نسخه آزمایشی • هیچ وجهی واریز نکنید",13f,"#E99447",true).apply { gravity=Gravity.CENTER })
        val boxWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(64f), 0, dp(64f))
        }
        boxWrap.addView(ProgressBar(activity).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(dp(44f), dp(44f)).apply { bottomMargin = dp(14f) }
        })
        boxWrap.addView(lbl("در حال بارگذاری پلن‌های ویژه فروشگاه...", 13.5f, "#C4B5FD", true).apply {
            gravity = Gravity.CENTER
        })
        contentHost.addView(boxWrap)
    }

    private fun fetchCatalog() {
        io.execute {
            try {
                val resp = httpGet("$apiBaseUrl/api/v1/shop/catalog")
                val obj = JSONObject(resp)
                if (sales.proof.isNotEmpty()) {
                    verified = runCatching {
                        val query = JSONObject().put("device_id",deviceIdProvider()).put("proof",sales.proof)
                        JSONObject(httpPost("$apiBaseUrl/api/v1/shop/telegram/status",query.toString())).optBoolean("verified")
                    }.getOrDefault(false)
                }
                cardEnabled = obj.optBoolean("card_enabled", false)
                bep20Enabled = obj.optBoolean("bep20_enabled", false)
                val arr = obj.optJSONArray("plans") ?: JSONArray()
                val list = mutableListOf<ShopPlanItem>()
                for (i in 0 until arr.length()) {
                    val p = arr.getJSONObject(i)
                    list.add(
                        ShopPlanItem(
                            id = p.optInt("id"),
                            nameFa = p.optString("name_fa"),
                            nameEn = p.optString("name_en"),
                            badge = p.optString("badge_text"),
                            descFa = p.optString("description_fa"),
                            dataGb = p.optDouble("data_gb", 50.0),
                            durationDays = p.optInt("duration_days", 30),
                            maxDevices = p.optInt("max_devices", 3),
                            priceToman = p.optInt("price_toman", 150000),
                            priceUsdt = p.optDouble("price_usdt", 2.0),
                            isFeatured = p.optInt("is_featured", 0) == 1
                        )
                    )
                }
                plans = list
                if (selectedPlanId == 0 && plans.isNotEmpty()) {
                    selectedPlanId = (plans.firstOrNull { it.isFeatured } ?: plans.first()).id
                }
                if (!cardEnabled && bep20Enabled) selectedMethod = "bep20"
                main.post {
                    renderCatalogUi(animate = true)
                    if (!isLoggedIn && orderType == "renew" && preLoginLookupInput.isNotBlank() && lookedUpAccount == null) {
                        lookupAccount(preLoginLookupInput)
                    }
                }
            } catch (e: Exception) {
                main.post {
                    contentHost.removeAllViews()
                    contentHost.addView(buildTopBar(1))
        contentHost.addView(lbl("نسخه آزمایشی • هیچ وجهی واریز نکنید",13f,"#E99447",true).apply { gravity=Gravity.CENTER })
                    contentHost.addView(lbl("خطا در اتصال به فروشگاه: ${e.message}", 13f, "#FB7185", true))
                }
            }
        }
    }

    private fun renderCatalogUi(animate: Boolean = false) {
        stopPolling()
        stopCountdown()
        clearAnimators()
        contentHost.removeAllViews()
        contentHost.addView(buildTopBar(1))
        contentHost.addView(lbl("نسخه آزمایشی • هیچ وجهی واریز نکنید",13f,"#E99447",true).apply { gravity=Gravity.CENTER })

        val txtPrimary = if (isLight) "#0F172A" else "#F8FAFC"
        val txtMuted = if (isLight) "#475569" else "#94A3B8"
        val cardBg = if (isLight) "#FFFFFF" else "#11162C"
        val cardBorder = if (isLight) "#CBD5E1" else "#263056"

        // Luxury Animated Hero Card
        val hero = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = triGradBox("#311B6E", "#1A1744", "#0C383A", 20f, "#6D56C9", 1.3f)
            setPadding(dp(16f), dp(16f), dp(16f), dp(15f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16f)
            }
        }
        val livePill = lbl("● تحویل خودکار زیر ۱۰ ثانیه", 10.5f, "#4FE4BD", true).apply {
            background = box("#2410B981", "#664FE4BD", 99f)
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        startPulseAnim(livePill, 0.72f, 1f, 1500L)
        hero.addView(livePill)
        hero.addView(lbl("اینترنت آزاد، پرسرعت و بدون قطعی با Seyyed", 15f, "#FFFFFF", true))
        hero.addView(lbl("پس از تأیید پرداخت بانکی یا تتر (BEP20)، اشتراک شما فعال می‌شود.", 11.5f, "#CBD5E1").apply {
            setPadding(0, dp(5f), 0, dp(12f))
        })
        val trustRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("سرور اختصاصی", "سپر ضد فیلتر", "هوش مصنوعی").forEach { t ->
            trustRow.addView(lbl(t, 10f, "#E0E7FF", true).apply {
                background = box("#22FFFFFF", "#44FFFFFF", 99f)
                setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6f)
                }
            })
        }
        hero.addView(trustRow)
        contentHost.addView(hero)
        if (animate) animateEntrance(hero, 40L, 18f)

        // Pre-login 2-Mode Switcher + Smart Account Identification Card (Username or Sub URL)
        if (!isLoggedIn) {
            val modeSwitchWrap = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                background = box(cardBg, cardBorder, 15f, 1.2f)
                setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12f)
                }
            }
            fun addPreLoginTab(targetMode: String, labelTxt: String, activeC1: String, activeC2: String) {
                val active = orderType == targetMode
                val tab = lbl(labelTxt, 12.2f, if (active) "#FFFFFF" else txtPrimary, true).apply {
                    gravity = Gravity.CENTER
                    background = if (active) gradBox(activeC1, activeC2, 11f, "#55FFFFFF", 1f) else null
                    setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        if (orderType != targetMode) {
                            orderType = targetMode
                            renderCatalogUi(animate = false)
                        }
                    }
                }
                attachSpringPress(tab)
                modeSwitchWrap.addView(tab)
            }
            addPreLoginTab("renew", if (isFa) "تمدید بسته قبلی" else "Renew Package", "#7C3AED", "#0EA5E9")
            addPreLoginTab("new_account", if (isFa) "خرید اشتراک جدید" else "Buy New Plan", "#10B981", "#0D9488")
            contentHost.addView(modeSwitchWrap)

            if (orderType == "renew") {
                val info = lookedUpAccount
                if (info == null) {
                    val lookupCard = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = box(cardBg, "#38BDF8", 18f, 1.4f)
                        setPadding(dp(14f), dp(13f), dp(14f), dp(13f))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(14f)
                        }
                    }
                    lookupCard.addView(lbl(
                        if (isFa) "شناسایی اکانت یا لینک اشتراک برای تمدید:" else "Identify Account or Subscription Link:",
                        13f, if (isLight) "#0284C7" else "#38BDF8", true
                    ))
                    lookupCard.addView(lbl(
                        if (isFa) "نام کاربری یا لینک ساب خود را وارد کنید تا اپ اشتراک شما را (حتی پس از اتمام حجم یا تاریخ) شناسایی کند:"
                        else "Enter your username or subscription link to identify and renew your account:",
                        11.2f, txtMuted
                    ).apply { setPadding(0, dp(4f), 0, dp(9f)) })

                    val lookupEt = styledInput(
                        if (isFa) "نام کاربری یا لینک ساب (https://.../sub/...)" else "Username or Sub URL (https://.../sub/...)",
                        preLoginLookupInput,
                        false,
                        txtPrimary
                    ).apply {
                        layoutDirection = View.LAYOUT_DIRECTION_LTR
                        textDirection = View.TEXT_DIRECTION_LTR
                        background = box(if (isLight) "#F1F5F9" else "#090D1C", cardBorder, 12f)
                        setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(9f)
                        }
                        addTextChangedListener(object : TextWatcher {
                            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                            override fun afterTextChanged(s: Editable?) {
                                preLoginLookupInput = s?.toString()?.trim().orEmpty()
                            }
                        })
                    }
                    lookupCard.addView(lookupEt)

                    val btnRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val pasteBtn = lbl(if (isFa) "جای‌گذاری لینک" else "Paste Link", 12f, if (isLight) "#6D28D9" else "#C4B5FD", true).apply {
                        gravity = Gravity.CENTER
                        background = box(if (isLight) "#EDE9FE" else "#1F8B5CF6", "#8B5CF6", 12f)
                        setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = dp(8f)
                        }
                        setOnClickListener {
                            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString()?.trim().orEmpty()
                            if (clip.isNotBlank()) {
                                lookupEt.setText(clip)
                                preLoginLookupInput = clip
                                lookupAccount(clip)
                            } else {
                                Toast.makeText(activity, if (isFa) "متنی در کلیپ‌بورد نیست" else "Clipboard is empty", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    attachSpringPress(pasteBtn)

                    val checkBtn = lbl(
                        if (lookupBusy) (if (isFa) "در حال شناسایی..." else "Identifying...")
                        else (if (isFa) "شناسایی اکانت" else "Identify Account"),
                        12.8f, "#FFFFFF", true
                    ).apply {
                        gravity = Gravity.CENTER
                        background = gradBox("#7C3AED", "#4F46E5", 12f)
                        setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        setOnClickListener {
                            val ident = lookupEt.text.toString().trim()
                            preLoginLookupInput = ident
                            lookupAccount(ident)
                        }
                    }
                    attachSpringPress(checkBtn)

                    btnRow.addView(pasteBtn)
                    btnRow.addView(checkBtn)
                    lookupCard.addView(btnRow)
                    contentHost.addView(lookupCard)
                } else {
                    val foundCard = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = triGradBox(
                            if (isLight) "#ECFDF5" else "#0C352E",
                            if (isLight) "#E0F2FE" else "#10283E",
                            if (isLight) "#EEF2FF" else "#191B42",
                            18f, "#34D399", 1.6f
                        )
                        setPadding(dp(14f), dp(13f), dp(14f), dp(13f))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(14f)
                        }
                    }
                    val head = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    head.addView(lbl(
                        "اکانت شناسایی شد: «${info.displayUsername}»",
                        13.5f, if (isLight) "#047857" else "#4FE4BD", true
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    val changeBtn = lbl(if (isFa) "✎ تغییر" else "✎ Change", 11f, if (isLight) "#6D28D9" else "#C4B5FD", true).apply {
                        background = box(if (isLight) "#EDE9FE" else "#248B5CF6", "#8B5CF6", 99f)
                        setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
                        setOnClickListener {
                            lookedUpAccount = null
                            renderCatalogUi(animate = false)
                        }
                    }
                    attachSpringPress(changeBtn)
                    head.addView(changeBtn)
                    foundCard.addView(head)

                    val isWarn = info.status in listOf("expired", "limited", "disabled")
                    val stRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(8f), 0, dp(6f))
                    }
                    stRow.addView(lbl(
                        info.statusFa,
                        10.8f,
                        if (isWarn) (if (isLight) "#BE123C" else "#FDA4AF") else (if (isLight) "#0369A1" else "#7DD3FC"),
                        true
                    ).apply {
                        background = box(
                            if (isWarn) (if (isLight) "#FFE4E6" else "#2AF43F5E") else (if (isLight) "#E0F2FE" else "#2238BDF8"),
                            if (isWarn) "#FB7185" else "#38BDF8",
                            99f
                        )
                        setPadding(dp(9f), dp(3.5f), dp(9f), dp(3.5f))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = dp(8f)
                        }
                    })
                    val volSummary = if (info.limitGb > 0) {
                        "📦 ${d(String.format(Locale.US, "%.1f", info.usedGb))} / ${d(String.format(Locale.US, "%.0f", info.limitGb))} گیگ"
                    } else "نامحدود"
                    val daySummary = if (info.remainingDays >= 0) "⏳ ${d("${info.remainingDays}")} روز" else "نامحدود"
                    stRow.addView(lbl("$volSummary  •  $daySummary", 11.2f, txtPrimary, true))
                    foundCard.addView(stRow)

                    foundCard.addView(lbl(
                        if (isFa) "هر بسته‌ای از لیست زیر انتخاب و پرداخت کنید، بلافاصله روی همین لینک و اکانت شارژ می‌شود."
                        else "Select any package below to recharge this exact subscription immediately.",
                        11f, txtMuted
                    ))
                    contentHost.addView(foundCard)
                }
            }
        }

        if (plans.isEmpty()) {
            contentHost.addView(lbl("هنوز پلنی در فروشگاه فعال نشده است.", 13f, txtMuted, true))
            return
        }

        // Animated Plan Cards
        plans.forEachIndexed { idx, plan ->
            val isSel = plan.id == selectedPlanId
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = if (isSel) {
                    triGradBox(
                        if (isLight) "#EEF2FF" else "#23194D",
                        if (isLight) "#E0E7FF" else "#161B3A",
                        if (isLight) "#ECFDF5" else "#0F2932",
                        18f, "#8B5CF6", 2.0f
                    )
                } else {
                    box(cardBg, cardBorder, 18f, 1.1f)
                }
                setPadding(dp(15f), dp(14f), dp(15f), dp(14f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(11f)
                }
                setOnClickListener {
                    selectedPlanId = plan.id
                    appliedCoupon = ""
                    discountToman = 0
                    renderCatalogUi(animate = false)
                }
            }
            attachSpringPress(card)

            val top = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val radioDot = lbl(if (isSel) "✓" else "", 11.5f, "#FFFFFF", true).apply {
                gravity = Gravity.CENTER
                background = if (isSel) gradBox("#7C3AED", "#4F46E5", 99f) else box("#00000000", "#475569", 99f, 1.5f)
                layoutParams = LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { marginEnd = dp(9f) }
            }
            top.addView(radioDot)
            top.addView(lbl(plan.nameFa, 15f, txtPrimary, true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (plan.badge.isNotBlank()) {
                top.addView(lbl(plan.badge, 10f, "#FEF3C7", true).apply {
                    background = gradBox("#D97706", "#B45309", 99f)
                    setPadding(dp(9f), dp(3.5f), dp(9f), dp(3.5f))
                })
            }
            card.addView(top)

            if (plan.descFa.isNotBlank()) {
                card.addView(lbl(plan.descFa, 11.3f, txtMuted).apply { setPadding(0, dp(5f), 0, dp(6f)) })
            }

            // Glass Spec Chips Row
            val specsRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8f)
                    bottomMargin = dp(10f)
                }
            }
            val volTxt = if (plan.dataGb > 0) d("${plan.dataGb.toInt()} گیگ") else "نامحدود ∞"
            listOf(
                "📦 $volTxt",
                "⏳ ${d("${plan.durationDays}")} روز",
                "📱 ${d("${plan.maxDevices}")} دستگاه"
            ).forEach { chip ->
                specsRow.addView(lbl(chip, 10.5f, if (isLight) "#0369A1" else "#7DD3FC", true).apply {
                    background = box(if (isLight) "#E0F2FE" else "#1638BDF8", if (isLight) "#7DD3FC" else "#4438BDF8", 99f)
                    setPadding(dp(9f), dp(3.5f), dp(9f), dp(3.5f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(6f)
                    }
                })
            }
            card.addView(specsRow)

            // Price Footer
            val priceRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val finalToman = if (isSel && discountToman > 0) (plan.priceToman - discountToman).coerceAtLeast(1000) else plan.priceToman
            val finalRial = finalToman.toLong() * 10L
            val finalUsdt = if (isSel && discountToman > 0 && plan.priceToman > 0) {
                (plan.priceUsdt * (finalToman.toDouble() / plan.priceToman.toDouble())).coerceAtLeast(0.1)
            } else plan.priceUsdt
            val leftPrice = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            leftPrice.addView(lbl("${fmtNum(finalRial)} ریال", 15.5f, if (isLight) "#059669" else "#4FE4BD", true))
            if (isSel && discountToman > 0) {
                leftPrice.addView(lbl(" ${fmtNum(plan.priceToman.toLong() * 10L)}", 11f, "#94A3B8").apply {
                    paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    setPadding(dp(6f), 0, 0, 0)
                })
            }
            priceRow.addView(leftPrice)
            priceRow.addView(lbl("≈ ${d(String.format(Locale.US, "%.2f", finalUsdt))} USDT", 11f, "#A78BFA", true).apply {
                background = box("#1E8B5CF6", "#55A78BFA", 99f)
                setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            })
            card.addView(priceRow)

            contentHost.addView(card)
            if (animate) animateEntrance(card, 90L + idx * 60L, 20f)
        }

        // Coupon Row
        val couponBox = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = box(cardBg, if (appliedCoupon.isNotBlank()) "#34D399" else cardBorder, 15f)
            setPadding(dp(12f), dp(6f), dp(8f), dp(6f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4f)
                bottomMargin = dp(10f)
            }
        }
        val cpInput = styledInput("کد تخفیف دارید؟ وارد کنید...", appliedCoupon, false, txtPrimary).apply {
            background = null
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val cpBtn = lbl("اعمال", 12.5f, "#FFFFFF", true).apply {
            background = gradBox("#7C3AED", "#4F46E5", 11f)
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            setOnClickListener {
                val c = cpInput.text.toString().trim()
                if (c.isEmpty()) return@setOnClickListener
                validateCoupon(c)
            }
        }
        attachSpringPress(cpBtn)
        couponBox.addView(cpInput)
        couponBox.addView(cpBtn)
        contentHost.addView(couponBox)

        if (appliedCoupon.isNotBlank() && discountToman > 0) {
            contentHost.addView(lbl("کد تخفیف «$appliedCoupon» فعال شد — ${fmtNum(discountToman)} تومان ذخیره کردید!", 11.8f, "#4FE4BD", true).apply {
                background = box("#1A10B981", "#4434D399", 11f)
                setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12f)
                }
            })
        }

        // New Account Form
        var newUserEt: EditText? = null
        var newPassEt: EditText? = null
        if (orderType == "new_account") {
            val accBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = box(cardBg, "#5B4B9E", 16f, 1.3f)
                setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(14f)
                }
            }
            accBox.addView(lbl("مشخصات اکانت جدید شما:", 13f, "#C4B5FD", true).apply {
                setPadding(0, 0, 0, dp(9f))
            })
            newUserEt = styledInput("نام کاربری انگلیسی (مثلاً ali2026)", pendingNewUsername, false, txtPrimary).apply {
                background = box(if (isLight) "#F1F5F9" else "#090D1C", cardBorder, 11f)
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f) }
            }
            newPassEt = styledInput("رمز عبور دلخواه (حداقل ۴ کاراکتر)", pendingNewPassword, true, txtPrimary).apply {
                background = box(if (isLight) "#F1F5F9" else "#090D1C", cardBorder, 11f)
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            }
            accBox.addView(newUserEt)
            accBox.addView(newPassEt)
            contentHost.addView(accBox)
        }

        // Tactile Payment Method Selector
        contentHost.addView(lbl("روش پرداخت خودکار:", 13f, txtPrimary, true).apply { setPadding(0, dp(2f), 0, dp(8f)) })
        val methodRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(18f)
            }
        }
        fun addMethodTab(key: String, icon: String, title: String, sub: String, enabled: Boolean) {
            val sel = selectedMethod == key
            val tab = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                alpha = if (enabled) 1f else 0.4f
                background = if (sel) gradBox("#143B35", "#19204A", 16f, "#34D399", 1.8f) else box(cardBg, cardBorder, 16f)
                setPadding(dp(10f), dp(12f), dp(10f), dp(12f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) }
                if (enabled) {
                    setOnClickListener {
                        selectedMethod = key
                        pendingNewUsername = newUserEt?.text?.toString() ?: pendingNewUsername
                        pendingNewPassword = newPassEt?.text?.toString() ?: pendingNewPassword
                        renderCatalogUi(animate = false)
                    }
                }
            }
            if (enabled) attachSpringPress(tab)
            tab.addView(lbl(icon, 20f, "#FFFFFF").apply { gravity = Gravity.CENTER })
            tab.addView(lbl(title, 12.5f, if (sel) "#4FE4BD" else txtPrimary, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(4f), 0, 0) })
            tab.addView(lbl(sub, 9.8f, txtMuted).apply { gravity = Gravity.CENTER; setPadding(0, dp(2f), 0, 0) })
            methodRow.addView(tab)
        }
        addMethodTab("card", "💳", "کارت به کارت", if (verified) "تلگرام تأیید شد" else "نیازمند تأیید تلگرام", cardEnabled)
        addMethodTab("bep20", "🪙", "تتر (BEP20)", "تایید آنی بلاک‌چین", bep20Enabled)
        contentHost.addView(methodRow)

        // Pulsing Gradient CTA Button with Dynamic Price
        val selPlan = plans.firstOrNull { it.id == selectedPlanId } ?: plans.first()
        val payToman = (selPlan.priceToman - discountToman).coerceAtLeast(1000)
        val payRial = payToman.toLong() * 10L
        val payUsdt = if (discountToman > 0 && selPlan.priceToman > 0) {
            (selPlan.priceUsdt * (payToman.toDouble() / selPlan.priceToman.toDouble())).coerceAtLeast(0.1)
        } else selPlan.priceUsdt
        val locked = selectedMethod=="card" && !verified
        val ctaLabel = if (locked) "تأیید با تلگرام" else if (selectedMethod == "bep20") {
            "ادامه و پرداخت ${d(String.format(Locale.US, "%.2f", payUsdt))} USDT"
        } else {
            "پرداخت ${fmtNum(payRial)} ریال و فعال‌سازی آنی"
        }
        val cta = lbl(ctaLabel, 14.5f, "#FFFFFF", true).apply {
            gravity = Gravity.CENTER
            background = gradBox("#7C3AED", "#4F46E5", 16f, "#66FFFFFF", 1f, GradientDrawable.Orientation.LEFT_RIGHT)
            setPadding(dp(16f), dp(15f), dp(16f), dp(15f))
            setOnClickListener {
                pendingNewUsername = newUserEt?.text?.toString()?.trim() ?: ""
                pendingNewPassword = newPassEt?.text?.toString()?.trim() ?: ""
                if (!locked) createOrder() else {
                    val button = this
                    button.text = "منتظر تأیید در تلگرام…"
                    button.isEnabled = false
                    sales.authorize(false, { button.isEnabled = true; button.text = ctaLabel }) {
                        verified = true
                        if (dialog?.isShowing == true) {
                            renderCatalogUi()
                            contentHost.alpha = .6f
                            contentHost.animate().alpha(1f).setDuration(320).start()
                        }
                    }
                }
            }
        }
        attachSpringPress(cta)
        startGentleScalePulse(cta, 1.018f, 1900L)
        contentHost.addView(cta)
        if (locked) contentHost.addView(lbl("تلگرام باز نمی‌شود؟ دریافت ۵۰۰ مگابایت اضطراری",12f,txtPrimary,true).apply {
            gravity=Gravity.CENTER
            setPadding(0,dp(20f),0,dp(20f))
            setOnClickListener {
                val button=this
                val initial=text
                text="در حال دریافت سرور اضطراری…"
                sales.cancel()
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    button.isEnabled = false
                    var started = false
                    sales.rescue({
                        if (!started) { button.text=initial; button.isEnabled=true }
                    }) { links, seconds ->
                        started=true
                        button.text="در حال اتصال برای تلگرام…"
                        onRescue(links,seconds)
                        val until=android.os.SystemClock.elapsedRealtime()+30000
                        var observedStart = false
                        fun listen() {
                            if (dialog?.isShowing!=true || !button.isAttachedToWindow) return
                            val snapshot = com.seyyedvpn.client.service.VpnStateBus.snapshot.value
                            if (snapshot.state==com.seyyedvpn.client.service.TunnelState.CONNECTING) observedStart=true
                            val ready = com.seyyedvpn.client.service.SeyyedVpnService.rescueRunning &&
                                snapshot.state==com.seyyedvpn.client.service.TunnelState.CONNECTED
                            when {
                                ready -> {
                                    button.text="اتصال اضطراری برقرار شد"
                                    cta.performClick()
                                }
                                observedStart && snapshot.state==com.seyyedvpn.client.service.TunnelState.ERROR -> {
                                    button.text="اتصال برقرار نشد • تلاش دوباره"
                                    button.isEnabled=true
                                }
                                android.os.SystemClock.elapsedRealtime() >= until -> {
                                    button.text=initial
                                    button.isEnabled=true
                                }
                                else -> button.postDelayed({ listen() },200)
                            }
                        }
                        button.postDelayed({ listen() },250)
                    }
                }
            }
        })
        if (isLoggedIn && verified) contentHost.addView(lbl("اتصال این اشتراک به سرویس‌های من در ربات",12f,txtPrimary,true).apply {
            gravity=Gravity.CENTER
            setPadding(0,dp(18f),0,dp(18f))
            setOnClickListener {
                android.app.AlertDialog.Builder(activity).setMessage("ربات تأییدشده امکان تغییر رمز و ورود به این اشتراک را خواهد داشت. ادامه می‌دهید؟")
                    .setPositiveButton("اتصال") { _,_->sales.link(sessionTokenProvider()) }.setNegativeButton("لغو",null).show()
            }
        })
    }

    private fun validateCoupon(code: String) {
        io.execute {
            try {
                val body = JSONObject().put("plan_id", selectedPlanId).put("coupon_code", code).toString()
                val resp = httpPost("$apiBaseUrl/api/v1/shop/validate-coupon", body)
                val obj = JSONObject(resp)
                appliedCoupon = obj.optString("coupon_code", code)
                discountToman = obj.optInt("discount_toman", 0)
                main.post {
                    Toast.makeText(activity, "کد تخفیف اعمال شد ✅", Toast.LENGTH_SHORT).show()
                    renderCatalogUi(animate = false)
                }
            } catch (e: Exception) {
                main.post { Toast.makeText(activity, e.message ?: "کد تخفیف نامعتبر است", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun parseLookedUpAccount(obj: JSONObject, fallbackIdent: String): ShopLookedUpAccount =
        ShopLookedUpAccount(
            renewTargetToken = obj.optString("renew_target_token"),
            displayUsername = obj.optString("display_username").ifBlank { fallbackIdent },
            loginUsername = obj.optString("login_username"),
            hasAppCredentials = obj.optBoolean("has_app_credentials", false),
            status = obj.optString("status", "active"),
            statusFa = obj.optString("status_fa", "شناسایی شد"),
            usedGb = obj.optDouble("used_gb", 0.0),
            limitGb = obj.optDouble("limit_gb", 0.0),
            remainingGb = obj.optDouble("remaining_gb", 0.0),
            remainingDays = obj.optInt("remaining_days", -1)
        )

    private fun lookupAccount(rawInput: String) {
        val ident = rawInput.trim()
        if (ident.isBlank()) {
            Toast.makeText(activity, if (isFa) "لطفاً نام کاربری یا لینک اشتراک خود را وارد کنید" else "Enter username or subscription link", Toast.LENGTH_SHORT).show()
            return
        }
        if (lookupBusy) return
        lookupBusy = true
        renderCatalogUi(animate = false)
        io.execute {
            try {
                val body = JSONObject()
                    .put("identifier", ident)
                    .put("device_id", deviceIdProvider())
                    .toString()
                val resp = httpPost("$apiBaseUrl/api/v1/shop/lookup-account", body)
                val parsed = parseLookedUpAccount(JSONObject(resp), ident)
                main.post {
                    lookupBusy = false
                    lookedUpAccount = parsed
                    Toast.makeText(activity, "اکانت «${parsed.displayUsername}» شناسایی شد", Toast.LENGTH_SHORT).show()
                    renderCatalogUi(animate = false)
                }
            } catch (e: Exception) {
                main.post {
                    lookupBusy = false
                    lookedUpAccount = null
                    Toast.makeText(activity, e.message ?: "اکانت پیدا نشد", Toast.LENGTH_LONG).show()
                    renderCatalogUi(animate = false)
                }
            }
        }
    }

    private fun createOrder() {
        if (creating || activeOrderCode.isNotBlank()) return
        if (!isLoggedIn && orderType == "renew" && lookedUpAccount == null && preLoginLookupInput.isBlank()) {
            Toast.makeText(activity, if (isFa) "لطفاً ابتدا در کادر بالای صفحه، نام کاربری یا لینک اشتراک خود را وارد کنید" else "Please enter your username or subscription link above first", Toast.LENGTH_LONG).show()
            return
        }
        creating = true
        io.execute {
            try {
                if (!isLoggedIn && orderType == "renew" && lookedUpAccount == null) {
                    val lkBody = JSONObject().put("identifier", preLoginLookupInput.trim()).toString()
                    val lkResp = httpPost("$apiBaseUrl/api/v1/shop/lookup-account", lkBody)
                    lookedUpAccount = parseLookedUpAccount(JSONObject(lkResp), preLoginLookupInput.trim())
                }
                val payload = JSONObject()
                    .put("plan_id", selectedPlanId)
                    .put("payment_method", selectedMethod)
                    .put("telegram_proof",sales.proof)
                    .put("order_type", orderType)
                    .put("coupon_code", appliedCoupon)
                    .put("desired_username", pendingNewUsername)
                    .put("desired_password", pendingNewPassword)
                    .put("renew_target_token", if (!isLoggedIn && orderType == "renew") (lookedUpAccount?.renewTargetToken ?: "") else "")
                    .put("renew_identifier", if (!isLoggedIn && orderType == "renew") preLoginLookupInput.trim() else "")
                    .put("device_id", deviceIdProvider())
                    .put("client_platform", "android")
                    .toString()
                val resp = httpPost("$apiBaseUrl/api/v1/shop/orders", payload, sessionTokenProvider())
                val obj = JSONObject(resp).getJSONObject("order")
                main.post {
                    creating = false
                    if (dialog?.isShowing != true) return@post
                    activeOrderCode = obj.optString("order_code")
                    checkout.edit().putString("code",activeOrderCode).putBoolean("submitted",false).apply()
                    activeOrderObj = obj
                    currentManualUnlockSec = 45
                    lastCheckoutManualUnlocked = false
                    renderCheckoutUi(obj, manualUnlockSec = 45, animate = true)
                    startOrderPolling()
                    startLocalCountdown()
                }
            } catch (e: Exception) {
                main.post { creating = false; Toast.makeText(activity, e.message ?: "خطا در ثبت سفارش", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun startLocalCountdown() {
        stopCountdown()
        val r = object : Runnable {
            override fun run() {
                if (dialog?.isShowing != true) return
                val st = activeOrderObj?.optString("status", "pending") ?: "pending"
                if (st != "pending") return
                if (currentManualUnlockSec > 0) {
                    currentManualUnlockSec -= 1
                    updateCountdownWidgets()
                    if (currentManualUnlockSec == 0 && !lastCheckoutManualUnlocked) {
                        activeOrderObj?.let { renderCheckoutUi(it, 0, animate = true) }
                        return
                    }
                    main.postDelayed(this, 1000L)
                }
            }
        }
        countdownRunnable = r
        main.postDelayed(r, 1000L)
    }

    private fun updateCountdownWidgets() {
        val mins = currentManualUnlockSec / 60
        val secs = currentManualUnlockSec % 60
        countdownTextView?.text = "انتظار تایید خودکار: ${d(String.format(Locale.US, "%02d:%02d", mins, secs))} تا باز شدن ارسال رسید دستی"
        val pct = ((45 - currentManualUnlockSec).coerceIn(0, 45)) / 45f
        countdownBarFill?.let { bar ->
            val lp = bar.layoutParams as? LinearLayout.LayoutParams
            if (lp != null) {
                lp.weight = pct.coerceAtLeast(0.03f)
                bar.layoutParams = lp
            }
        }
    }

    private fun renderCheckoutUi(ord: JSONObject, manualUnlockSec: Int, animate: Boolean = false) {
        dialog?.setCancelable(true)
        (contentHost.parent as? ScrollView)?.scrollTo(0,0)
        clearAnimators()
        countdownTextView = null
        countdownBarFill = null
        currentManualUnlockSec = manualUnlockSec
        lastCheckoutManualUnlocked = (manualUnlockSec <= 0)

        contentHost.removeAllViews()
        val status = ord.optString("status", "pending")
        contentHost.addView(buildTopBar(if (status == "paid") 3 else 2))
        contentHost.addView(lbl("پرداخت شبیه‌سازی می‌شود • وجهی واریز نکنید",13f,"#E99447",true).apply { gravity=Gravity.CENTER })

        val txtPrimary = if (isLight) "#0F172A" else "#F8FAFC"
        val txtMuted = if (isLight) "#475569" else "#94A3B8"
        val cardBg = if (isLight) "#FFFFFF" else "#11162C"
        val cardBorder = if (isLight) "#CBD5E1" else "#263056"
        val method = ord.optString("payment_method", "card")
        val code = ord.optString("order_code")

        if (status == "expired") {
            contentHost.addView(lbl("مهلت سفارش به پایان رسید", 19f, txtPrimary, true))
            contentHost.addView(lbl("اگر پرداخت کرده‌اید، دوباره واریز نکنید. کد سفارش $code را برای پشتیبانی بفرستید.", 14f, txtMuted).apply {
                setPadding(0,dp(16f),0,dp(22f))
            })
            contentHost.addView(supportButton())
            return
        }

        if (status == "paid") {
            stopPolling()
            stopCountdown()
            val winBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = box("#102A29", "#23534B", 22f)
                setPadding(dp(22f), dp(30f), dp(22f), dp(28f))
            }
            onStopRescue()
            winBox.addView(PaymentMark(activity, true, Color.parseColor("#52F1C4")),dp(98f),dp(98f))
            winBox.addView(lbl("اشتراک شما با موفقیت فعال شد!", 19f, "#4FE4BD", true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10f), 0, dp(6f))
            })
            winBox.addView(lbl("کد سفارش: $code • ${ord.optString("plan_name_fa")}", 12.5f, "#E2E8F0").apply {
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(22f))
            })
            val doneBtn = lbl("ورود به برنامه و اتصال", 15f, "#FFFFFF", true).apply {
                gravity = Gravity.CENTER
                background = gradBox("#10B981", "#059669", 15f)
                setPadding(dp(30f), dp(14f), dp(30f), dp(14f))
                setOnClickListener {
                    dialog?.dismiss()
                    if (orderType == "new_account") {
                        val u = ord.optString("created_username").ifBlank { pendingNewUsername }
                        onNewAccountSuccess(u, pendingNewPassword)
                    } else if (!isLoggedIn && onPreLoginRenewSuccess != null) {
                        val loginU = ord.optString("renewed_username").ifBlank {
                            lookedUpAccount?.loginUsername ?: lookedUpAccount?.displayUsername ?: ""
                        }
                        val hasCreds = if (ord.has("has_app_credentials")) {
                            ord.optBoolean("has_app_credentials", false)
                        } else {
                            lookedUpAccount?.hasAppCredentials ?: loginU.isNotBlank()
                        }
                        onPreLoginRenewSuccess.invoke(loginU, preLoginLookupInput, hasCreds)
                    } else {
                        onRenewSuccess()
                    }
                }
            }
            attachSpringPress(doneBtn)
            winBox.addView(doneBtn)
            contentHost.addView(winBox)
            animateEntrance(winBox, 20L, 22f)
            return
        }

        if (status == "rejected") {
            stopPolling(); stopCountdown()
            val isFake = ord.optBoolean("is_fake_receipt", false)
            val isDup = ord.optString("receipt_ocr_verdict") == "duplicate"
            val rejBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = triGradBox("#30131C", "#231018", "#170C12", 22f, "#F43F5E", 1.8f)
                setPadding(dp(22f), dp(26f), dp(22f), dp(26f))
            }
            rejBox.addView(lbl("×", 42f, "#FDA4AF", true))
            rejBox.addView(lbl(
                when {
                    isFake -> "رسید جعلی — دسترسی مسدود شد"
                    isDup -> "رسید تکراری رد شد"
                    else -> "رسید پرداخت رد شد"
                },
                17.5f, "#FDA4AF", true
            ).apply { setPadding(0, dp(8f), 0, dp(8f)) })
            rejBox.addView(lbl(
                ord.optString("receipt_ocr_summary").ifBlank { ord.optString("message") }.ifBlank {
                    if (isFake) "به‌دلیل ارسال رسید جعلی، دسترسی حساب و دستگاه شما مسدود شده است."
                    else "در صورت فعال بودن سرویس موقت، قطع گردید. برای پیگیری با پشتیبانی تماس بگیرید."
                },
                12.5f, "#E2E8F0"
            ).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(18f)) })
            val closeBtn = lbl("بستن", 14f, "#FFFFFF", true).apply {
                gravity = Gravity.CENTER
                background = box("#F43F5E", "#FDA4AF", 13f)
                setPadding(dp(28f), dp(11f), dp(28f), dp(11f))
                setOnClickListener { dialog?.dismiss() }
            }
            rejBox.addView(lbl("کد سفارش  $code", 13f, "#E2E8F0").apply { setPadding(0,0,0,dp(16f)) })
            rejBox.addView(supportButton())
            rejBox.addView(closeBtn, LinearLayout.LayoutParams(-2,-2).apply { topMargin = dp(18f) })
            contentHost.addView(rejBox)
            return
        }

        // Live Temp Service / Device Lock / OCR Status Banner
        val tempStBanner = ord.optString("temp_status", "")
        val devMismatchMsg = ord.optString("device_mismatch_msg", "")
        val ocrVerdictBanner = ord.optString("receipt_ocr_verdict", "")
        if (devMismatchMsg.isNotBlank() || tempStBanner == "active" || tempStBanner == "eligible" || ocrVerdictBanner == "suspicious") {
            val (bBg, bBd, bFg, bTxt) = when {
                devMismatchMsg.isNotBlank() -> listOf("#2E1919", "#F43F5E", "#FDA4AF", "📵 $devMismatchMsg")
                tempStBanner == "active" -> listOf("#0C2C38", "#38BDF8", "#7DD3FC", "سرویس موقت ${ord.optInt("temp_service_mb", 500)} مگابایتی (${ord.optInt("temp_service_hours", 24)} ساعته) تا تایید نهایی ادمین فعال است.")
                tempStBanner == "eligible" -> listOf("#112922", "#34D399", "#6EE7B7", "رسید تایید اولیه شد. اگر تا ۵ دقیقه تایید نشود، سرویس موقت ۵۰۰ مگابایتی خودکار فعال می‌شود.")
                else -> listOf("#2B2313", "#FBBF24", "#FDE68A", "⚠️ رسید جهت بررسی دستی برای ادمین (تلگرام و پنل) ارسال شده است.")
            }
            contentHost.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = box(bBg, bBd, 14f, 1.2f)
                setPadding(dp(13f), dp(10f), dp(13f), dp(10f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12f)
                }
                addView(lbl(bTxt, 12f, bFg, true).apply { gravity = Gravity.START })
            })
        }

        // 1) Glowing Unique Amount Spotlight
        val amtCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = triGradBox("#0C352E", "#11243E", "#1C1642", 20f, "#34D399", 1.8f)
            setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14f)
            }
        }
        amtCard.addView(lbl("⚠ مبلغ دقیق و یکتا برای تایید آنی:", 12f, "#FCD34D", true))
        if (method == "bep20") {
            val usdtStr = String.format(Locale.US, "%.3f", ord.optDouble("exact_usdt", 0.0))
            val bigAmt = lbl("$usdtStr USDT", 26f, "#4FE4BD", true).apply { setPadding(0, dp(6f), 0, dp(4f)) }
            startPulseAnim(bigAmt, 0.82f, 1f, 1600L)
            amtCard.addView(bigAmt)
            amtCard.addView(lbl("شبکه: BNB Smart Chain (BEP20)", 11.5f, "#38BDF8", true))
            val cpBtn = lbl("کپی مبلغ دقیق USDT", 12.5f, "#FFFFFF", true).apply {
                background = gradBox("#059669", "#0D9488", 12f)
                setPadding(dp(18f), dp(8f), dp(18f), dp(8f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f) }
            }
            cpBtn.setOnClickListener { copyText(usdtStr, "مبلغ دقیق USDT کپی شد 📋", cpBtn) }
            attachSpringPress(cpBtn)
            amtCard.addView(cpBtn)
        } else {
            val exactToman = ord.optInt("exact_toman", 0)
            val exactRial = exactToman.toLong() * 10L
            val rialFmt = fmtLong(exactRial)
            val amtRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(0, dp(6f), 0, dp(4f))
            }
            val numTv = lbl(rialFmt, 26f, "#4FE4BD", true).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                textDirection = View.TEXT_DIRECTION_LTR
            }
            val unitTv = lbl("ریال", 16f, "#4FE4BD", true).apply {
                setPadding(0, 0, dp(6f), 0)
            }
            amtRow.addView(numTv)
            amtRow.addView(unitTv)
            startPulseAnim(amtRow, 0.82f, 1f, 1600L)
            amtCard.addView(amtRow)
            amtCard.addView(lbl("حتماً دقیقاً همین مبلغ یکتا (به ریال) را واریز کنید تا سیستم هوشمند فوراً تشخیص دهد!", 11f, "#E2E8F0").apply {
                gravity = Gravity.CENTER
            })
            val cpBtn = lbl("کپی مبلغ دقیق (\u2066$rialFmt\u2069 ریال)", 12.5f, "#FFFFFF", true).apply {
                background = gradBox("#059669", "#0D9488", 12f)
                setPadding(dp(18f), dp(8f), dp(18f), dp(8f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f) }
            }
            cpBtn.setOnClickListener { copyText(exactRial.toString(), "مبلغ دقیق (به ریال) کپی شد 📋", cpBtn) }
            attachSpringPress(cpBtn)
            amtCard.addView(cpBtn)
        }
        contentHost.addView(amtCard)
        if (animate) animateEntrance(amtCard, 30L, 18f)

        // 2) Virtual Realistic Bank Card or BEP20 Wallet Card
        if (method == "bep20") {
            val wallet = ord.optString("bep20_wallet")
            val destCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = gradBox("#171E3E", "#0F2940", 20f, "#38BDF8", 1.3f)
                setPadding(dp(16f), dp(15f), dp(16f), dp(15f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(14f)
                }
            }
            destCard.addView(lbl("آدرس ولت USDT (شبکه BEP20):", 12f, "#93C5FD", true))
            destCard.addView(lbl(wallet, 12.5f, "#FFFFFF", true).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                setPadding(0, dp(7f), 0, dp(12f))
            })
            val cpW = lbl("کپی آدرس ولت BEP20", 12.5f, "#FFFFFF", true).apply {
                gravity = Gravity.CENTER
                background = gradBox("#7C3AED", "#4F46E5", 12f)
                setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            }
            cpW.setOnClickListener { copyText(wallet, "آدرس ولت BEP20 کپی شد 📋", cpW) }
            attachSpringPress(cpW)
            destCard.addView(cpW)
            contentHost.addView(destCard)
            if (animate) animateEntrance(destCard, 90L, 18f)
        } else {
            val cardNum = ord.optString("card_number")
            val holder = ord.optString("card_holder")
            val bank = ord.optString("bank_name")
            val vcard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = triGradBox("#1E1B4B", "#312E81", "#0F766E", 22f, "#66FFFFFF", 1.2f)
                setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(14f)
                }
            }
            val topRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            // Gold EMV Chip
            val chip = View(activity).apply {
                background = gradBox("#FDE68A", "#D97706", 6f, "#88FFFFFF", 1f)
                layoutParams = LinearLayout.LayoutParams(dp(40f), dp(27f))
            }
            topRow.addView(chip)
            topRow.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            topRow.addView(lbl(bank.ifBlank { "کارت بانکی مقصد" }, 13f, "#E2E8F0", true))
            vcard.addView(topRow)

            vcard.addView(lbl(formatCardGroups(cardNum), 19f, "#FFFFFF", true).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.CENTER
                setPadding(0, dp(18f), 0, dp(10f))
            })

            val footRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12f)
                }
            }
            footRow.addView(lbl("به نام: $holder", 12.5f, "#E0E7FF", true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            footRow.addView(lbl("AUTO-SMS", 10f, "#4FE4BD", true))
            vcard.addView(footRow)

            val cpC = lbl("کپی شماره کارت", 13f, "#FFFFFF", true).apply {
                gravity = Gravity.CENTER
                background = box("#33FFFFFF", "#66FFFFFF", 12f)
                setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            }
            cpC.setOnClickListener { copyText(cardNum.replace("-", "").replace(" ", ""), "شماره کارت کپی شد 📋", cpC) }
            attachSpringPress(cpC)
            vcard.addView(cpC)

            contentHost.addView(vcard)
            if (animate) animateEntrance(vcard, 90L, 18f)
        }

        // 3) Live Auto-Scanner + Smooth 5-Minute Countdown Progress Bar
        val statusBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = box("#1A7C3AED", "#8B5CF6", 18f, 1.3f)
            setPadding(dp(15f), dp(14f), dp(15f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }
        val scanHead = lbl("در حال رصد خودکار واریز شما (سفارش $code)...", 12.8f, "#DDD6FE", true)
        startPulseAnim(scanHead, 0.55f, 1f, 1200L)
        statusBox.addView(scanHead)

        if (method == "bep20") {
            val txEt = styledInput("اختیاری: TxHash برای تایید زیر ۵ ثانیه (0x...)", "", false, txtPrimary).apply {
                textSize = 12f
                background = box(cardBg, cardBorder, 11f)
                setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(10f)
                    bottomMargin = dp(9f)
                }
            }
            statusBox.addView(txEt)
            val vBtn = lbl("بررسی فوری تراکنش BEP20", 13f, "#FFFFFF", true).apply {
                gravity = Gravity.CENTER
                background = gradBox("#0EA5E9", "#10B981", 12f)
                setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                setOnClickListener { submitManualOrTx(txEt.text.toString().trim(), "") }
            }
            attachSpringPress(vBtn)
            statusBox.addView(vBtn)
        } else {
            val checkNowBtn = lbl("واریز کردم — بررسی آنی پرداخت", 13f, "#FFFFFF", true).apply {
                gravity = Gravity.CENTER
                background = gradBox("#10B981", "#0EA5E9", 12f)
                setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(10f)
                    bottomMargin = dp(8f)
                }
                setOnClickListener { submitManualOrTx("", "") }
            }
            attachSpringPress(checkNowBtn)
            statusBox.addView(checkNowBtn)

            if (manualUnlockSec > 0) {
                val mins = manualUnlockSec / 60
                val secs = manualUnlockSec % 60
                val cdTv = lbl(
                    "انتظار تایید خودکار: ${d(String.format(Locale.US, "%02d:%02d", mins, secs))} تا باز شدن ارسال رسید دستی",
                    11.5f, "#E2E8F0", true
                ).apply { setPadding(0, dp(4f), 0, dp(8f)) }
                countdownTextView = cdTv
                statusBox.addView(cdTv)

                val barTrack = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    background = box("#33000000", "#44FFFFFF", 99f, 0.8f)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8f))
                }
                val pct = ((45 - manualUnlockSec).coerceIn(0, 45)) / 45f
                val barFill = View(activity).apply {
                    background = gradBox("#8B5CF6", "#4FE4BD", 99f)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, pct.coerceAtLeast(0.03f))
                }
                countdownBarFill = barFill
                barTrack.addView(barFill)
                barTrack.addView(View(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (1f - pct).coerceAtLeast(0.01f))
                })
                statusBox.addView(barTrack)
            } else {
                statusBox.addView(lbl("تایید خودکار انجام نشد؟ تصویر رسید واریزی را ارسال کنید:", 12.2f, "#FCD34D", true).apply {
                    setPadding(0, dp(8f), 0, dp(9f))
                })
                val noteEt = styledInput("شماره پیگیری یا ۴ رقم آخر کارت شما", "", false, txtPrimary).apply {
                    textSize = 12.5f
                    background = box(cardBg, cardBorder, 11f)
                    setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f) }
                }
                statusBox.addView(noteEt)
                val pickBtn = lbl(
                    if (receiptImageB64.isNotEmpty()) "تصویر رسید انتخاب شد (تغییر تصویر)" else "انتخاب عکس رسید از گالری",
                    12.5f, "#7DD3FC", true
                ).apply {
                    gravity = Gravity.CENTER
                    background = box("#1A38BDF8", "#38BDF8", 12f)
                    setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f) }
                    setOnClickListener {
                        onPickReceiptImage { uri ->
                            if (uri != null && payment == PaymentState.CHECKOUT && dialog?.isShowing == true) {
                                encodeReceiptUri(uri)
                                renderCheckoutUi(ord, 0, animate = false)
                            }
                        }
                    }
                }
                attachSpringPress(pickBtn)
                statusBox.addView(pickBtn)
                val sendBtn = lbl("ارسال رسید برای تایید دستی ادمین", 13.5f, "#FFFFFF", true).apply {
                    gravity = Gravity.CENTER
                    background = gradBox("#F59E0B", "#EA580C", 12f)
                    setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                    setOnClickListener { submitManualOrTx("", noteEt.text.toString().trim()) }
                }
                attachSpringPress(sendBtn)
                statusBox.addView(sendBtn)
            }
        }
        contentHost.addView(statusBox)
        if (animate) animateEntrance(statusBox, 150L, 18f)
    }

    private fun encodeReceiptUri(uri: Uri) {
        try {
            activity.contentResolver.openInputStream(uri)?.use { stream ->
                val bmp = BitmapFactory.decodeStream(stream) ?: return
                val maxSide = 1280
                val scale = minOf(1f, maxSide.toFloat() / maxOf(bmp.width, bmp.height).toFloat())
                val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 78, baos)
                receiptImageB64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            }
        } catch (_: Exception) {}
    }

    private var payment = PaymentState.CHECKOUT
    private var sending = false
    private var creating = false
    private var receiptRecorded = false
    private var waitStarted = 0L
    private var waitClock: TextView? = null
    private var waitMessage: TextView? = null
    private var editProof: TextView? = null
    private val clockTick = object : Runnable {
        override fun run() {
            if (payment != PaymentState.WAITING || dialog?.isShowing != true) return
            val sec = (android.os.SystemClock.elapsedRealtime() - waitStarted) / 1000
            val time = d(String.format(Locale.US, "%02d:%02d", sec/60, sec%60))
            waitClock?.text = if (isFa) "زمان انتظار  $time" else "Elapsed  $time"
            main.postDelayed(this, 1000L)
        }
    }

    private fun supportButton(): View {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = box(if (isLight) "#EAF6FF" else "#14283E", if (isLight) "#C3DFF4" else "#26445D", 18f)
            addView(TelegramMark(activity), dp(54f), dp(54f))
            val text = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(lbl(if (isFa) "پشتیبانی تلگرام" else "Telegram support", 16f, if (isLight) "#102238" else "#F3F7FF", true))
                addView(lbl("@Seyyed", 15f, if (isLight) "#006B99" else "#72CDFF", true).apply {
                    textDirection = View.TEXT_DIRECTION_LTR
                    gravity = Gravity.CENTER
                })
            }
            addView(text, LinearLayout.LayoutParams(-2,-2).apply { marginStart = dp(15f) })
            setOnClickListener {
                try { SalesAccess.openTelegram(activity,"Seyyed") }
                catch (_: android.content.ActivityNotFoundException) {
                    copyText("@Seyyed", if (isFa) "شناسه پشتیبانی کپی شد" else "Support username copied")
                }
            }
            pressFeedback()
        }
    }

    private fun updateReview(message: String = "") {
        val order = activeOrderObj ?: return
        val crypto = order.optString("payment_method") == "bep20"
        waitMessage?.text = when {
            sending -> if (isFa) "در حال ارسال درخواست بررسی…" else "Sending verification request…"
            message.isNotBlank() -> message
            order.optString("device_mismatch_msg").isNotBlank() -> order.optString("device_mismatch_msg")
            order.optString("temp_status") == "active" -> if (isFa) "سرویس موقت فعال است. تأیید نهایی هنوز انجام نشده." else "Temporary access is active. Final review is pending."
            receiptRecorded -> if (isFa) "رسید ثبت شد. نتیجهٔ بررسی همین‌جا نمایش داده می‌شود." else "Receipt submitted. The decision will appear here."
            crypto -> if (isFa) "منتظر تأیید شبکه هستیم. دوباره واریز نکنید." else "Awaiting network confirmation. Do not pay again."
            else -> if (isFa) "منتظر تأیید بانک هستیم. در صورت کسر وجه، دوباره واریز نکنید." else "Awaiting bank confirmation. Do not pay again."
        }
        editProof?.visibility = if (!sending && !receiptRecorded) View.VISIBLE else View.GONE
        editProof?.text = if (crypto) {
            if (isFa) "بررسی با شناسه تراکنش" else "Check transaction ID"
        } else if (currentManualUnlockSec > 0) {
            if (isFa) "مشاهده اطلاعات پرداخت" else "View payment details"
        } else if (isFa) "ارسال رسید یا شماره پیگیری" else "Submit receipt or reference"
    }

    private fun showReview() {
        payment = PaymentState.WAITING
        stopCountdown()
        clearAnimators()
        if (waitStarted == 0L) waitStarted = android.os.SystemClock.elapsedRealtime()
        val primary = if (isLight) "#102238" else "#F3F7FF"
        val muted = if (isLight) "#475569" else "#B9C9DE"
        val mint = if (isLight) "#006450" else "#52F1C4"
        contentHost.removeAllViews()
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(10f),dp(24f),dp(10f),dp(20f))
        }
        fun caption(text: String, size: Float, color: String, bold: Boolean, gap: Float): TextView =
            lbl(text,size,color,bold).apply {
                gravity = Gravity.CENTER
                panel.addView(this, LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(gap) })
            }
        panel.addView(PaymentMark(activity,false,Color.parseColor(mint)),dp(104f),dp(104f))
        caption(if (isFa) "در انتظار تأیید پرداخت" else "Payment under review",21f,primary,true,20f)
        waitClock = caption("",15f,mint,true,8f)
        waitMessage = caption("",14f,muted,false,16f)
        caption(if (isFa) "کد سفارش  $activeOrderCode" else "Order  $activeOrderCode",13f,primary,true,18f).apply {
            minimumHeight = dp(44f)
            setOnClickListener { copyText(activeOrderCode, if (isFa) "کد سفارش کپی شد" else "Order code copied") }
        }
        editProof = caption("",14f,mint,true,6f).apply {
            minimumHeight = dp(48f)
            setOnClickListener {
                if (sending || receiptRecorded || payment != PaymentState.WAITING) return@setOnClickListener
                payment = PaymentState.CHECKOUT
                main.removeCallbacks(clockTick)
                activeOrderObj?.let { renderCheckoutUi(it, currentManualUnlockSec) }
                startLocalCountdown()
            }
        }
        panel.addView(supportButton(), LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(20f) })
        caption(if (isFa) "خروج از پیگیری" else "Leave tracking",13f,muted,false,14f).apply {
            minimumHeight = dp(48f)
            setOnClickListener {
                android.app.AlertDialog.Builder(activity)
                    .setMessage(if (isFa) "با خروج، پیگیری در این صفحه متوقف می‌شود. کد سفارش را نگه دارید." else "Leaving stops tracking here. Keep your order code.")
                    .setNegativeButton(if (isFa) "ماندن" else "Stay", null)
                    .setPositiveButton(if (isFa) "خروج" else "Leave") { _, _ ->
                        if (payment == PaymentState.WAITING) dialog?.dismiss()
                    }.show()
            }
        }
        contentHost.addView(panel)
        dialog?.setCancelable(false)
        (contentHost.parent as? ScrollView)?.scrollTo(0,0)
        updateReview()
        main.removeCallbacks(clockTick)
        clockTick.run()
    }

    private fun applyOrder(order: JSONObject, submitted: Boolean = false) {
        if (payment.terminal || dialog?.isShowing != true) return
        val was = payment
        val oldTemp = activeOrderObj?.optString("temp_status")
        activeOrderObj = order
        receiptRecorded = receiptRecorded || order.optLong("receipt_submitted_at") > 0 || order.optBoolean("has_receipt")
        currentManualUnlockSec = order.optInt("manual_unlock_in_sec", currentManualUnlockSec)
        payment = payment.updated(order.optString("status"), submitted || receiptRecorded)
        if (isLoggedIn && !payment.terminal && oldTemp != "active" && order.optString("temp_status") == "active") {
            onTemporaryAccess()
        }
        if (payment.terminal) {
            checkout.edit().clear().apply()
            stopPolling()
            stopCountdown()
            main.removeCallbacks(clockTick)
            receiptImageB64 = ""
            renderCheckoutUi(order, 0, true)
        } else if (payment == PaymentState.WAITING) {
            if (was != payment) showReview() else updateReview()
        } else if (currentManualUnlockSec <= 0 && !lastCheckoutManualUnlocked || oldTemp != order.optString("temp_status")) {
            renderCheckoutUi(order,currentManualUnlockSec)
        } else updateCountdownWidgets()
    }

    private fun submitManualOrTx(txHash: String, receiptNote: String) {
        if (activeOrderCode.isBlank() || sending || payment != PaymentState.CHECKOUT) return
        sending = true
        checkout.edit().putBoolean("submitted",true).apply()
        stopPolling()
        showReview()
        val code = activeOrderCode
        val image = receiptImageB64
        io.execute {
            try {
                val body = JSONObject().put("tx_hash",txHash).put("receipt_note",receiptNote)
                    .put("receipt_image_b64",image).put("device_id",deviceIdProvider())
                    .put("client_platform","android").toString()
                val response = JSONObject(httpPost("$apiBaseUrl/api/v1/shop/orders/$code/verify-tx",body))
                main.post {
                    if (code != activeOrderCode || dialog?.isShowing != true) return@post
                    sending = false
                    val status = response.optString("status","pending")
                    receiptRecorded = response.optBoolean("has_receipt") ||
                        (response.optBoolean("ok") && (image.isNotBlank() || receiptNote.isNotBlank()))
                    val order = activeOrderObj ?: return@post
                    order.put("status", status)
                    for (field in listOf("message", "receipt_ocr_summary", "receipt_ocr_verdict", "is_fake_receipt", "created_username", "renewed_username")) {
                        if (response.has(field)) order.put(field, response.get(field))
                    }
                    applyOrder(order, true)
                    if (!payment.terminal) {
                        updateReview(response.optString("message"))
                        startOrderPolling()
                    }
                }
            } catch (_: Exception) {
                main.post {
                    if (code != activeOrderCode || dialog?.isShowing != true) return@post
                    sending = false
                    updateReview(if (isFa) "ارسال تأیید نشد. وضعیت سفارش دوباره بررسی می‌شود؛ دوباره واریز نکنید." else "Submission unconfirmed. Rechecking order. Do not pay again.")
                    startOrderPolling()
                }
            }
        }
    }

    private fun startOrderPolling() {
        stopPolling()
        val code = activeOrderCode
        val r = object : Runnable {
            override fun run() {
                if (code.isBlank() || dialog?.isShowing != true || payment.terminal || pollRunnable !== this) return
                io.execute {
                    val result = runCatching {
                        val device = java.net.URLEncoder.encode(deviceIdProvider(), "UTF-8")
                        JSONObject(httpGet("$apiBaseUrl/api/v1/shop/orders/$code?device_id=$device"))
                    }.getOrNull()
                    main.post {
                        if (pollRunnable !== this || code != activeOrderCode || dialog?.isShowing != true) return@post
                        if (result != null && result.optString("order_code") == code) {
                            applyOrder(result)
                        } else if (payment == PaymentState.WAITING) {
                            updateReview(if (isFa) "ارتباط با سرور برقرار نشد. بررسی خودکار ادامه دارد." else "Connection interrupted. Retrying automatically.")
                        }
                        if (!payment.terminal) main.postDelayed(this, if (result == null) 8000L else 6000L)
                    }
                }
            }
        }
        pollRunnable = r
        main.postDelayed(r, 6000L)
    }


    private fun httpGet(urlStr: String): String {
        val conn = com.seyyedvpn.client.core.ResilientDnsHttps.openConnection(urlStr, 12000, 12000).apply {
            requestMethod = "GET"
        }
        val code = conn.responseCode
        val txt = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) {
            val detail = runCatching { JSONObject(txt).optString("detail") }.getOrNull().orEmpty()
            throw IllegalStateException(detail.ifBlank { "HTTP $code" })
        }
        return txt
    }

    private fun httpPost(urlStr: String, jsonBody: String, bearer: String = ""): String {
        val conn = com.seyyedvpn.client.core.ResilientDnsHttps.openConnection(urlStr, 15000, 15000).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (bearer.isNotBlank()) setRequestProperty("Authorization", "Bearer $bearer")
        }
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody) }
        val code = conn.responseCode
        val txt = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) {
            val detail = runCatching { JSONObject(txt).optString("detail") }.getOrNull().orEmpty()
            throw IllegalStateException(detail.ifBlank { "HTTP $code" })
        }
        return txt
    }
}
