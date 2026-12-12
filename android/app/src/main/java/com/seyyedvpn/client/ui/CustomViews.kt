package com.seyyedvpn.client.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import com.seyyedvpn.client.service.TunnelState
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

fun Context.dp(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpF(value: Float): Float = value * resources.displayMetrics.density

object AppFonts {
    private var regularTf: Typeface? = null
    private var boldTf: Typeface? = null

    fun regular(context: Context): Typeface {
        if (regularTf == null) {
            regularTf = try {
                Typeface.createFromAsset(context.assets, "fonts/Vazirmatn-Regular.ttf")
            } catch (_: Exception) {
                Typeface.DEFAULT
            }
        }
        return regularTf!!
    }

    fun bold(context: Context): Typeface {
        if (boldTf == null) {
            boldTf = try {
                Typeface.createFromAsset(context.assets, "fonts/Vazirmatn-Bold.ttf")
            } catch (_: Exception) {
                Typeface.DEFAULT_BOLD
            }
        }
        return boldTf!!
    }
}

object I18n {
    private val map = mapOf(
        "ConnectingTime" to ("مدت زمان اتصال" to "Connecting Time"),
        "SecuredConn" to ("🛡 اتصال ایمن و رمزنگاری‌شده" to "🛡 Secured Connection"),
        "ReadyConn" to ("آماده برقراری اتصال ایمن" to "Ready for Secure Tunnel"),
        "InternetProviderConnected" to ("شما با اینترنت {0} متصل شده‌اید" to "Connected via {0}"),
        "InternetProviderUnknown" to ("اپراتور اینترنت شناسایی نشد" to "Internet provider unavailable"),
        "Disconnected" to ("قطع شده" to "Disconnected"),
        "Connecting" to ("در حال اتصال..." to "Connecting..."),
        "Connected" to ("متصل شد" to "Connected"),
        "Disconnect" to ("برای قطع اتصال بکشید" to "Slide to Disconnect"),
        "BypassIr" to ("عبور مستقیم \u200E.ir\u200E" to "Iran Direct .ir"),
        "KillSwitch" to ("🔒 کیل‌سوئیچ" to "🔒 Kill Switch"),
        "NoLocation" to ("سروری انتخاب نشده است" to "No Location Selected"),
        "SelectBelow" to ("برای انتخاب کشور لمس کنید" to "Tap to choose location"),
        "AllTitle1" to ("لیست " to "Server "),
        "AllTitle2" to ("کشورها" to "Locations"),
        "BestPingBtn" to ("⚡ اتصال بهترین پینگ" to "⚡ Connect Best Ping"),
        "BestSpeedBtn" to ("🚀 اتصال بهترین سرعت" to "🚀 Connect Best Speed"),
        "SmartAutoTitle" to ("اتصال هوشمند بهترین لینک (پینگ + سرعت)" to "Smart Auto-Best (Ping + Speed)"),
        "SmartAutoSub" to ("سوییچ خودکار هنگام قطعی لینک یا بهتر شدن سرعت لینک دیگر" to "Auto-failover on drop & auto-switch when a faster link is found"),
        "SmartAutoBadge" to ("⚡ هوشمند" to "⚡ AUTO"),
        "SmartAutoActivePill" to ("فعال ✓" to "ACTIVE ✓"),
        "SmartAutoOffPill" to ("انتخاب" to "SELECT"),
        "SmartAutoScanning" to ("⚡ یافتن بهترین لینک (پینگ + سرعت)..." to "⚡ Finding best link (Ping + Speed)..."),
        "TapTestPing" to ("تست پینگ" to "Test Ping"),
        "WarpTitle" to ("🌐 وارپ" to "🌐 WARP"),
        "WarpOff" to ("خاموش" to "Off"),
        "WarpSmart" to ("هوشمند" to "Smart"),
        "WarpFull" to ("کامل" to "Full"),
        "WarpCustomLabel" to ("دامنه‌های دلخواه وارپ هوشمند (جدا با کاما)" to "Custom Smart WARP Domains (comma-separated)"),
        "WarpRefreshBtn" to ("↻ کلید جدید وارپ" to "↻ New WARP Key"),
        "PingShort" to ("📡 پینگ" to "📡 Ping"),
        "SpeedShort" to ("⏱ سرعت" to "⏱ Speed"),
        "SpeedAllBtn" to ("⚡ تست همه سرورها" to "⚡ Test All Servers"),
        "StopSpeed" to ("⏹ توقف تست" to "⏹ Stop Test"),
        "SearchHint" to ("🔍 جستجوی نام کشور یا پروتکل..." to "🔍 Search country or protocol..."),
        "AddExtSub" to ("＋ افزودن ساب دیگران" to "＋ Add External Sub"),
        "UpdateAll" to ("↻ بروزرسانی همه" to "↻ Refresh All"),
        "BackHome" to ("← بازگشت" to "← Back"),
        "MenuTitle" to ("منوی برنامه" to "Navigation Menu"),
        "MenuHome" to ("🏠 صفحه اصلی اتصال" to "🏠 Home Connection"),
        "MenuServers" to ("🌐 لیست کشورها و سرورها" to "🌐 Server Locations"),
        "MenuAiRadar" to ("✨ سیستم پایش هوش مصنوعی" to "✨ AI Compatibility Radar"),
        "AiRadarShort" to ("✨ هوش مصنوعی" to "✨ AI"),
        "AiRadarTitle" to ("سیستم پایش هوش مصنوعی" to "AI Compatibility Radar"),
        "AiRadarSub" to ("بررسی آی‌پی خروجی و تست عدم ریجکت در سرویس‌های هوش مصنوعی" to "Verify exit IP & check geo/IP acceptance across top AI services"),
        "AiPickServer" to ("▾ تغییر لینک" to "▾ Change Link"),
        "AiModeDirect" to ("🔗 تست آی‌پی مستقیم لینک" to "🔗 Raw Link IP"),
        "AiModeWarp" to ("☁ تست همراه با وارپ" to "☁ Test With WARP"),
        "AiBtnTestOne" to ("▶ تست همین لینک" to "▶ Test This Link"),
        "AiBtnScanAll" to ("⚡ اسکن همه لینک‌ها" to "⚡ Scan All Links"),
        "AiBtnClear" to ("🗑 پاک‌سازی" to "🗑 Clear"),
        "AiClearedToast" to ("✓ نتایج پایش‌های قبلی پاک‌سازی شد" to "✓ Previous AI scan results cleared"),
        "AiBtnStop" to ("⏹ توقف پایش" to "⏹ Stop Scan"),
        "AiBtnConnectDirect" to ("⚡ اتصال به همین لینک" to "⚡ Connect to This Link"),
        "AiBtnConnectWarp" to ("☁ اتصال با وارپ هوشمند" to "☁ Connect with Smart WARP"),
        "AiLeaderboardTitle" to ("📊 جدول مقایسه لینک‌های تست‌شده" to "📊 Tested Links AI Leaderboard"),
        "MenuExtSubs" to ("📡 ساب دیگران" to "📡 External Subscriptions"),
        "MenuLogs" to ("📜 وضعیت و گزارش اتصال" to "📜 Diagnostics & Status"),
        "MenuSpeed" to ("⏱ سرعت‌سنج دانلود و آپلود" to "⏱ Speedometer Lab"),
        "MenuSettings" to ("⚙ تنظیمات پیشرفته" to "⚙ Preferences"),
        "MenuTunApps" to ("🧩 برنامه‌های فعال TUN" to "🧩 TUN Live Apps"),
        "MenuLanShare" to ("📡 اشتراک‌گذاری کنسول و شبکه" to "📡 Console & Hotspot Share"),
        "TunAppsShort" to ("⊞ برنامه‌ها" to "⊞ Apps"),
        "TunAppsTitle" to ("برنامه‌های فعال TUN" to "TUN Live Apps"),
        "TunAppsSub" to ("تیک روشن = عبور از تونل TUN  •  بدون تیک = اتصال مستقیم" to "Checked = Route via TUN  •  Unchecked = Direct"),
        "TunAppsSearchHint" to ("جستجوی نام برنامه..." to "Search app name..."),
        "TunAppsTabLive" to ("● برنامه‌های فعال" to "● Live Apps"),
        "TunAppsTabAll" to ("همه برنامه‌ها" to "All Apps"),
        "TunAppsApplyBtn" to ("⚡ اعمال روی اتصال فعال" to "⚡ Apply to Active Tunnel"),
        "TunAppsUsagePermHint" to ("نمایش زنده مصرف هر برنامه" to "Show live per-app data usage"),
        "TunAppsUsagePermBtn" to ("فعال‌سازی" to "Enable"),
        "MenuTutorial" to ("📖 راهنمای برنامه" to "📖 App Tutorial"),
        "MenuCheckUpdate" to ("🔄 بررسی آپدیت برنامه" to "🔄 Check for Updates"),
        "MenuLogout" to ("⎋ خروج از حساب" to "⎋ Sign Out"),
        "SpeedTitle" to ("⏱ سرعت‌سنج تونل (پینگ، جیتر، دانلود و آپلود)" to "⏱ Tunnel Speedtest (Ping, Jitter, DL & UL)"),
        "DownLabel" to ("دانلود" to "DOWNLOAD"),
        "UpLabel" to ("آپلود" to "UPLOAD"),
        "JitterLabel" to ("جیتر" to "JITTER"),
        "SpeedIdle" to ("آماده سنجش پینگ، جیتر و سرعت واقعی دانلود و آپلود" to "Ready to measure real ping, jitter, download & upload"),
        "SpeedPingPhase" to ("در حال سنجش پینگ و جیتر..." to "Measuring ping & jitter..."),
        "SpeedDownPhase" to ("در حال سنجش سرعت دانلود..." to "Measuring download speed..."),
        "SpeedUpPhase" to ("در حال سنجش سرعت آپلود..." to "Measuring upload speed..."),
        "SpeedDonePhase" to ("تست سرعت کامل شد ✓" to "Speed test completed ✓"),
        "BtnTestOne" to ("▶ تست همین سرور" to "▶ Test This Server"),
        "BtnClose" to ("بستن" to "Close"),
        "DaysLeftLong" to ("روز باقی‌مانده" to "days left"),
        "ExpiredLong" to ("منقضی شده" to "Expired"),
        "UnlimitedLong" to ("نامحدود" to "Unlimited"),
        "LoginSub" to ("ورود به حساب کاربری" to "Sign in to your account"),
        "LoginSubSignUp" to ("ساخت حساب جدید و اتصال اشتراک" to "Create account & link subscription"),
        "TabSignIn" to ("ورود" to "Sign In"),
        "TabSignUp" to ("ثبت‌نام" to "Sign Up"),
        "SignUpStep1Badge" to ("مرحله ۱ از ۲ • ساخت نام کاربری و رمز عبور" to "Step 1 of 2 • Create Username & Password"),
        "SignUpStep2Badge" to ("مرحله ۲ از ۲ • اتصال لینک اشتراک (ساب)" to "Step 2 of 2 • Link Subscription URL"),
        "SignUpUserLabel" to ("نام کاربری دلخواه (حداقل ۳ کاراکتر)" to "Choose Username (min 3 chars)"),
        "SignUpPassLabel" to ("رمز عبور دلخواه (حداقل ۴ کاراکتر)" to "Choose Password (min 4 chars)"),
        "SignUpSubLabel" to ("لینک اشتراک (ساب) خود را وارد کنید" to "Enter Your Subscription Link (Sub URL)"),
        "SignUpSubHint" to ("لینک ساب شما به نام کاربری و رمز انتخاب‌شده متصل می‌شود تا دفعات بعد فقط با نام کاربری و رمز وارد شوید." to "Your subscription link binds to your chosen username & password for future logins."),
        "BtnNextStep" to ("ادامه به مرحله بعد ←" to "Continue to Next Step →"),
        "BtnEditStep1" to ("ویرایش" to "Edit"),
        "BtnPaste" to ("📋 جای‌گذاری" to "📋 Paste"),
        "BtnCompleteSignUp" to ("تکمیل ثبت‌نام و ورود به برنامه" to "Complete Sign Up & Enter"),
        "SwitchToSignUpPrompt" to ("حساب کاربری ندارید؟ ثبت‌نام کنید" to "Don't have an account? Sign Up"),
        "SwitchToSignInPrompt" to ("از قبل حساب دارید؟ وارد شوید" to "Already have an account? Sign In"),
        "SkipIntro" to ("رد کردن ›" to "Skip ›"),
        "ModeUser" to ("نام کاربری" to "Credentials"),
        "ModeSub" to ("لینک ساب" to "Sub Link"),
        "ModeCode" to ("کد اختصاصی" to "Access Code"),
        "Username" to ("نام کاربری" to "Username"),
        "Password" to ("رمز عبور" to "Password"),
        "SubUrlLabel" to ("لینک اشتراک (Subscription)" to "Subscription URL"),
        "CodeLabel" to ("کد یا لینک اختصاصی پنل" to "Dedicated Access Code / Link"),
        "BtnLogin" to ("ورود به برنامه" to "Sign In"),
        "BtnVerify" to ("بررسی و ادامه" to "Verify & Continue"),
        "BtnSaveBind" to ("ثبت رمز و ورود" to "Save & Sign In"),
        "Tut1T" to ("۱. اتصال امن با یک لمس" to "1. One-Tap Encrypted VPN"),
        "Tut1B" to ("با لمس دکمه بزرگ وسط صفحه، تمام ترافیک گوشی از طریق تونل رمزنگاری‌شده عبور می‌کند." to "Tap the glowing Power Button to tunnel all apps and games securely."),
        "Tut2T" to ("۲. بهترین پینگ، بهترین سرعت و سرعت‌سنج عقربه‌ای" to "2. Best Ping, Best Speed & Speedometer"),
        "Tut2B" to ("از لیست کشورها هر کشور را لمس کنید تا انتخاب شود و در صفحه اصلی وصل شوید؛ یا با دکمه‌های «بهترین پینگ» و «بهترین سرعت» سریع‌ترین سرور را خودکار متصل کنید." to "Tap any country to select it and return to Home, or use Connect Best Ping / Best Speed for instant smart connection."),
        "Tut3T" to ("۳. قفل امنیتی لینک‌ها و ساب دیگران" to "3. Locked Configs & External Subs"),
        "Tut3B" to ("سرورهای حساب شما کاملاً رمزنگاری و قفل شده‌اند. همچنین از منوی بالا می‌توانید لینک ساب متفرقه اضافه کنید." to "Your servers are encrypted in memory. You can also import external subscriptions from the top menu."),
        "Tut4T" to ("۴. تم تیره/روشن، دو زبانه و عبور مستقیم .ir" to "4. Dual Theme, Bilingual & Split Tunnel"),
        "Tut4B" to ("از نوار بالا زبان (FA/EN) و تم (تیره/روشن) را تغییر دهید. با کلید عبور مستقیم .ir نیز اپ‌های بانکی بدون قطعی کار می‌کنند." to "Switch Dark/Light theme and FA/EN anytime from the top bar, and keep domestic apps direct."),
        "UpdateTitle" to ("🚀 نسخه جدید SeyyedVPN منتشر شد!" to "🚀 New SeyyedVPN Update Available!"),
        "ForceUpdate" to ("این بروزرسانی اجباری است؛ برای ادامه استفاده لطفاً نصب کنید." to "This update is mandatory to continue using SeyyedVPN."),
        "UpdateNow" to ("دریافت و نصب بروزرسانی" to "Download & Install Update"),
        "UpdateLater" to ("فعلاً نه" to "Later"),
        "MenuUsage" to ("📊 آمار و نمودار مصرف" to "📊 Usage & Analytics"),
        "MenuSubUsers" to ("👥 کاربران زیرمجموعه و اشتراک حجم" to "👥 Sub-Users & Quota Sharing"),
        "SubUsersTitle" to ("مدیریت کاربران زیرمجموعه" to "Sub-Users & Quota Manager"),
        "SubUsersSub" to ("اختصاص حجم مجزا از اشتراک شما به دوستان و خانواده" to "Share dedicated GB slices from your plan")
    )

    fun t(key: String, lang: String): String {
        val p = map[key] ?: return key
        return if (lang.equals("en", true)) p.second else p.first
    }
}

/**
 * Uncropped 3:2 Rounded-Rectangle Official Country Flag View with glossy cc_ui_lab specular sheen.
 */
class CountryFlagView(context: Context) : View(context) {

    companion object {
        private val bmpCache = ConcurrentHashMap<String, Bitmap>()
    }

    var countryCode: String = "GL"
        set(value) {
            field = value
            invalidate()
        }

    var isCircular: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1.0f)
        color = Color.argb(82, 255, 255, 255)
    }
    private val clipPath = Path()
    private val dstRect = RectF()
    private val drawRect = RectF()
    private val srcRect = Rect()

    private fun loadFlagBitmap(codeRaw: String): Bitmap? {
        var key = codeRaw.trim().lowercase()
        if (key.isEmpty() || key == "gl") return null
        if (key == "uk") key = "gb"

        bmpCache[key]?.let { return it }
        return try {
            context.assets.open("flags/$key.png").use { stream ->
                BitmapFactory.decodeStream(stream)?.also { bmpCache[key] = it }
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val pad = context.dpF(0.6f)
        dstRect.set(pad, pad, w - pad, h - pad)
        val corner = min(context.dpF(6.5f), min(w, h) * 0.22f)

        val bmp = loadFlagBitmap(countryCode)

        canvas.save()
        clipPath.reset()
        if (isCircular) {
            clipPath.addOval(dstRect, Path.Direction.CW)
        } else {
            clipPath.addRoundRect(dstRect, corner, corner, Path.Direction.CW)
        }
        canvas.clipPath(clipPath)

        if (bmp != null && bmp.width > 0 && bmp.height > 0) {
            srcRect.set(0, 0, bmp.width, bmp.height)
            if (!isCircular) {
                // Draw 100% of 3:2 flag uncropped so stars, emblems, and crescents are crisp and intact
                canvas.drawBitmap(bmp, srcRect, dstRect, bmpPaint)
            } else {
                val scale = max(dstRect.width() / bmp.width.toFloat(), dstRect.height() / bmp.height.toFloat())
                val dw = bmp.width * scale
                val dh = bmp.height * scale
                val dx = dstRect.left + (dstRect.width() - dw) / 2f
                val dy = dstRect.top + (dstRect.height() - dh) / 2f
                drawRect.set(dx, dy, dx + dw, dy + dh)
                canvas.drawBitmap(bmp, srcRect, drawRect, bmpPaint)
            }

            sheenPaint.shader = LinearGradient(
                0f, 0f, 0f, h * 0.55f,
                Color.argb(36, 255, 255, 255),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(dstRect, sheenPaint)
            sheenPaint.shader = null
        } else {
            bgPaint.style = Paint.Style.FILL
            bgPaint.shader = LinearGradient(
                0f, 0f, w, h,
                Color.parseColor("#1E243B"),
                Color.parseColor("#0F1322"),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(dstRect, bgPaint)
            bgPaint.shader = null
            bgPaint.style = Paint.Style.STROKE
            bgPaint.strokeWidth = context.dpF(1.3f)
            bgPaint.color = Color.parseColor("#7C93FF")
            val cx = w / 2f
            val cy = h / 2f
            val gr = min(w, h) * 0.34f
            canvas.drawCircle(cx, cy, gr, bgPaint)
            canvas.drawOval(RectF(cx - gr * 0.48f, cy - gr, cx + gr * 0.48f, cy + gr), bgPaint)
            canvas.drawLine(cx - gr, cy, cx + gr, cy, bgPaint)
        }

        canvas.restore()
        if (isCircular) {
            canvas.drawOval(dstRect, borderPaint)
        } else {
            canvas.drawRoundRect(dstRect, corner, corner, borderPaint)
        }
    }
}

/**
 * cc_ui_lab (.fx-gauge) 180-degree Semicircular Speedometer Gauge with spring needle physics and live digital telemetry.
 */
class SpeedGaugeView(context: Context) : View(context) {
    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
    }

    var isLightMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var phase: String = "idle"
        set(value) {
            field = value
            invalidate()
        }

    var phaseLabel: String = "READY"
        set(value) {
            field = value
            invalidate()
        }

    private var targetSpeed: Float = 0f
    private var displaySpeed: Float = 0f
    private var velocity: Float = 0f
    private var peakSeen: Float = 25f
    private var springRunning = false

    fun resetScale() {
        peakSeen = 25f
        targetSpeed = 0f
        displaySpeed = 0f
        velocity = 0f
        invalidate()
    }

    fun setSpeedMBps(mbpsVal: Double) {
        val t = mbpsVal.toFloat().coerceAtLeast(0f)
        targetSpeed = t
        if (t > peakSeen) peakSeen = if (t <= 50f) 50f else 100f
        if (t == 0f && phase == "idle") peakSeen = 25f
        if (!springRunning) {
            springRunning = true
            postOnAnimation(springStep)
        }
    }

    private val springStep = object : Runnable {
        override fun run() {
            val force = (targetSpeed - displaySpeed) * 0.18f
            velocity = (velocity + force) * 0.74f
            displaySpeed += velocity
            if (displaySpeed < 0f) {
                displaySpeed = 0f
                velocity = 0f
            }
            invalidate()
            if (abs(targetSpeed - displaySpeed) > 0.015f || abs(velocity) > 0.015f) {
                postOnAnimation(this)
            } else {
                displaySpeed = targetSpeed
                velocity = 0f
                springRunning = false
                invalidate()
            }
        }
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = context.dpF(11f)
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = context.dpF(17f)
    }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = context.dpF(11f)
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val needleGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = context.dpF(6f)
    }
    private val needleCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = context.dpF(2.6f)
    }
    private val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        isFakeBoldText = true
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = AppFonts.bold(context)
        textAlign = Paint.Align.CENTER
    }
    private val arcRect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 20f || h <= 20f) return

        val cx = w / 2f
        val cy = h - context.dpF(18f)
        val radius = min(w * 0.42f, h - context.dpF(26f))
        if (radius < 20f) return

        val maxScale = when {
            peakSeen <= 25f -> 25f
            peakSeen <= 50f -> 50f
            else -> 100f
        }
        val ratio = (displaySpeed / maxScale).coerceIn(0f, 1f)
        val ph = phase.lowercase()

        // Radial stage glow
        val gCol = when (ph) {
            "up" -> Color.argb(if (isLightMode) 35 else 58, 255, 138, 0)
            "down" -> Color.argb(if (isLightMode) 35 else 62, 56, 189, 248)
            "done" -> Color.argb(if (isLightMode) 35 else 58, 76, 208, 138)
            else -> Color.argb(if (isLightMode) 22 else 40, 59, 91, 255)
        }
        glowPaint.shader = RadialGradient(cx, cy, radius * 1.15f, gCol, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, glowPaint)
        glowPaint.shader = null

        // 1. Background 180° Arc
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        trackPaint.color = Color.parseColor(if (isLightMode) "#E2E4EC" else "#212638")
        canvas.drawArc(arcRect, 180f, 180f, false, trackPaint)

        // 2. Active Gradient Arc
        if (ratio > 0.005f) {
            val sweep = ratio * 180f
            haloPaint.color = if (ph == "up") Color.argb(55, 255, 138, 0) else Color.argb(55, 56, 189, 248)
            canvas.drawArc(arcRect, 180f, sweep, false, haloPaint)

            activePaint.shader = if (ph == "up") {
                LinearGradient(cx - radius, cy, cx + radius, cy, Color.parseColor("#7C3AED"), Color.parseColor("#FF8A00"), Shader.TileMode.CLAMP)
            } else {
                LinearGradient(cx - radius, cy, cx + radius, cy, Color.parseColor("#3B5BFF"), Color.parseColor("#4CD08A"), Shader.TileMode.CLAMP)
            }
            canvas.drawArc(arcRect, 180f, sweep, false, activePaint)
            activePaint.shader = null
        }

        // 3. Radial Ticks
        val litCol = Color.parseColor(if (ph == "up") "#FF9E2C" else "#4CD08A")
        val dimCol = Color.parseColor(if (isLightMode) "#CBD0DE" else "#343B52")
        val totalTicks = 25
        for (i in 0..totalTicks) {
            val tRatio = i / totalTicks.toFloat()
            val rad = ((180f - tRatio * 180f) * PI / 180.0)
            val isMajor = (i % 5 == 0)
            val rOuter = radius - context.dpF(11.5f)
            val rInner = if (isMajor) radius - context.dpF(20f) else radius - context.dpF(16f)

            val x1 = (cx + rOuter * cos(rad)).toFloat()
            val y1 = (cy - rOuter * sin(rad)).toFloat()
            val x2 = (cx + rInner * cos(rad)).toFloat()
            val y2 = (cy - rInner * sin(rad)).toFloat()

            tickPaint.strokeWidth = context.dpF(if (isMajor) 1.8f else 1.1f)
            tickPaint.color = if (tRatio <= ratio + 0.002f && ratio > 0.005f) litCol else dimCol
            canvas.drawLine(x1, y1, x2, y2, tickPaint)
        }

        // Endpoints 0 & maxScale
        textPaint.textSize = context.dpF(9.5f)
        textPaint.color = Color.parseColor(if (isLightMode) "#64748B" else "#6E7894")
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("0", cx - radius, cy + context.dpF(13f), textPaint)
        canvas.drawText(maxScale.roundToInt().toString(), cx + radius, cy + context.dpF(13f), textPaint)

        // 4. Hollow-Center Ring Pointer Needle
        val nRad = ((180f - ratio * 180f) * PI / 180.0)
        val nCol = when (ph) {
            "up" -> Color.parseColor("#FF9E2C")
            "done" -> Color.parseColor("#4CD08A")
            else -> Color.parseColor("#60A5FA")
        }
        val nInner = radius * 0.60f
        val nOuter = radius - context.dpF(3f)
        val nx1 = (cx + nInner * cos(nRad)).toFloat()
        val ny1 = (cy - nInner * sin(nRad)).toFloat()
        val nx2 = (cx + nOuter * cos(nRad)).toFloat()
        val ny2 = (cy - nOuter * sin(nRad)).toFloat()

        needleGlowPaint.color = Color.argb(88, Color.red(nCol), Color.green(nCol), Color.blue(nCol))
        canvas.drawLine(nx1, ny1, nx2, ny2, needleGlowPaint)
        needleCorePaint.color = Color.parseColor(if (isLightMode) "#1E293B" else "#F8FAFC")
        canvas.drawLine(nx1, ny1, nx2, ny2, needleCorePaint)
        tipPaint.color = nCol
        canvas.drawCircle(nx2, ny2, context.dpF(3.6f), tipPaint)

        // 5. Center Digital Readout
        labelPaint.textSize = context.dpF(10f)
        labelPaint.color = when (ph) {
            "down" -> Color.parseColor("#38BDF8")
            "up" -> Color.parseColor("#FF8A00")
            "done" -> Color.parseColor("#4CD08A")
            "ping" -> Color.parseColor("#A78BFA")
            else -> Color.parseColor(if (isLightMode) "#64748B" else "#8B95B0")
        }
        canvas.drawText(phaseLabel.ifBlank { "READY" }, cx, cy - radius * 0.46f, labelPaint)

        val numStr = if (displaySpeed >= 100f) {
            String.format(Locale.US, "%.1f", displaySpeed)
        } else {
            String.format(Locale.US, "%.2f", displaySpeed)
        }
        textPaint.textSize = context.dpF(24f)
        textPaint.color = Color.parseColor(if (isLightMode) "#0F172A" else "#F4F6FB")
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("$numStr MB/s", cx, cy - context.dpF(17f), textPaint)

        textPaint.textSize = context.dpF(10.5f)
        textPaint.color = Color.parseColor(if (isLightMode) "#64748B" else "#7682A3")
        canvas.drawText(String.format(Locale.US, "%.1f Mbps", displaySpeed * 8f), cx, cy - context.dpF(2f), textPaint)
    }
}

/**
 * cc_ui_lab (.fx-slide-to-unlock) Bidirectional Animated Slide-to-Disconnect View with spring snap-back.
 * Supports dragging smoothly either left-to-right OR right-to-left.
 */
class SlideToDisconnectView(context: Context) : View(context) {
    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
    }

    var labelText: String = "برای قطع اتصال بکشید"
        set(value) {
            field = value
            invalidate()
        }

    var isLightMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var onSlideCompleted: (() -> Unit)? = null

    private var isDragging = false
    private var dragFromRight = false
    private var startX = 0f
    private var progress = 0f
    private var latched = false
    private var shimmerPhase = 0f
    private var snapAnimator: ValueAnimator? = null
    private var shimmerAnimator: ValueAnimator? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1.1f)
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1f)
        color = Color.argb(115, 255, 255, 255)
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(2f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val chevPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1.6f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = AppFonts.bold(context)
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    fun resetState() {
        snapAnimator?.cancel()
        isDragging = false
        dragFromRight = false
        latched = false
        progress = 0f
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        resetState()
        shimmerAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1600L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                shimmerPhase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        snapAnimator?.cancel()
        shimmerAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (latched) return true
        val w = width.toFloat().coerceAtLeast(100f)
        val h = height.toFloat().coerceAtLeast(36f)
        val pad = context.dpF(4f)
        val thumbSize = h - pad * 2f
        val maxTravel = (w - thumbSize - pad * 2f).coerceAtLeast(30f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                snapAnimator?.cancel()
                parent?.requestDisallowInterceptTouchEvent(true)
                isDragging = true
                startX = event.x
                dragFromRight = event.x > w * 0.65f
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isDragging) return false
                val dx = event.x - startX
                if (!dragFromRight && dx < -context.dpF(16f) && startX > w * 0.42f) {
                    dragFromRight = true
                } else if (dragFromRight && dx > context.dpF(16f) && startX < w * 0.58f) {
                    dragFromRight = false
                }
                val raw = if (dragFromRight) (-dx / maxTravel) else (dx / maxTravel)
                progress = raw.coerceIn(0f, 1f)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!isDragging) return false
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                if (progress >= 0.72f) {
                    latched = true
                    progress = 1f
                    invalidate()
                    postDelayed({
                        onSlideCompleted?.invoke()
                        resetState()
                    }, 200L)
                } else {
                    val from = progress
                    snapAnimator = ValueAnimator.ofFloat(from, 0f).apply {
                        duration = 340L
                        interpolator = OvershootInterpolator(1.25f)
                        addUpdateListener {
                            progress = (it.animatedValue as Float).coerceAtLeast(0f)
                            invalidate()
                        }
                        start()
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 30f || h <= 16f) return

        val radius = h / 2f
        val pad = context.dpF(4f)
        val thumbSize = h - pad * 2f
        val maxTravel = max(10f, w - thumbSize - pad * 2f)
        val p = progress.coerceIn(0f, 1f)

        rect.set(pad * 0.2f, pad * 0.2f, w - pad * 0.2f, h - pad * 0.2f)
        trackPaint.color = Color.parseColor(if (isLightMode) "#EEF0F6" else "#101320")
        borderPaint.color = if (p > 0.1f) {
            Color.argb((90 + p * 145).toInt().coerceIn(0, 255), 255, 92, 92)
        } else {
            Color.parseColor(if (isLightMode) "#D5DAE6" else "#283048")
        }
        canvas.drawRoundRect(rect, radius, radius, trackPaint)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        val thumbX = if (dragFromRight) {
            w - pad - thumbSize - p * maxTravel
        } else {
            pad + p * maxTravel
        }

        if (p > 0.01f) {
            val c1 = Color.argb((55 + p * 120).toInt().coerceIn(0, 230), 124, 58, 237)
            val c2 = Color.argb((95 + p * 140).toInt().coerceIn(0, 245), 255, 92, 92)
            if (dragFromRight) {
                rect.set(thumbX, pad, w - pad, pad + thumbSize)
                trailPaint.shader = LinearGradient(w - pad, 0f, thumbX, 0f, c1, c2, Shader.TileMode.CLAMP)
            } else {
                rect.set(pad, pad, thumbX + thumbSize, pad + thumbSize)
                trailPaint.shader = LinearGradient(pad, 0f, thumbX + thumbSize, 0f, c1, c2, Shader.TileMode.CLAMP)
            }
            canvas.drawRoundRect(rect, thumbSize / 2f, thumbSize / 2f, trailPaint)
            trailPaint.shader = null
        }

        val textAlpha = (1f - p * 1.45f).coerceIn(0f, 1f)
        if (textAlpha > 0.03f) {
            val baseCol = Color.parseColor(if (isLightMode) "#334155" else "#D8DFEE")
            textPaint.textSize = context.dpF(12.5f)
            textPaint.color = Color.argb((textAlpha * 235).toInt(), Color.red(baseCol), Color.green(baseCol), Color.blue(baseCol))
            val textY = h / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(labelText, w / 2f + context.dpF(8f), textY, textPaint)

            val chevBaseX = w - context.dpF(34f)
            val midY = h / 2f
            for (i in 0..2) {
                val wave = sin((shimmerPhase * PI * 2.0) - i * 0.85).toFloat()
                val a = (textAlpha * (70f + max(0f, wave) * 145f)).toInt().coerceIn(0, 255)
                chevPaint.color = Color.argb(a, 165, 180, 252)
                val cx = chevBaseX + i * context.dpF(7f)
                canvas.drawLine(cx - context.dpF(3f), midY - context.dpF(4f), cx + context.dpF(1.5f), midY, chevPaint)
                canvas.drawLine(cx + context.dpF(1.5f), midY, cx - context.dpF(3f), midY + context.dpF(4f), chevPaint)
            }
        }

        val tcx = thumbX + thumbSize / 2f
        val tcy = h / 2f
        val tr = thumbSize / 2f

        thumbGlowPaint.color = if (p > 0.45f) Color.argb(95, 255, 92, 92) else Color.argb(85, 99, 102, 241)
        canvas.drawCircle(tcx, tcy, tr + context.dpF(2.5f), thumbGlowPaint)

        thumbPaint.shader = if (p > 0.48f) {
            LinearGradient(thumbX, pad, thumbX + thumbSize, pad + thumbSize, Color.parseColor("#FF6B6B"), Color.parseColor("#E11D48"), Shader.TileMode.CLAMP)
        } else {
            LinearGradient(thumbX, pad, thumbX + thumbSize, pad + thumbSize, Color.parseColor("#4F6BFF"), Color.parseColor("#7C3AED"), Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(tcx, tcy, tr, thumbPaint)
        thumbPaint.shader = null
        canvas.drawCircle(tcx, tcy, tr, thumbRimPaint)

        val d5 = context.dpF(4.8f)
        val d4 = context.dpF(4f)
        val d1 = context.dpF(1.2f)
        when {
            latched -> {
                canvas.drawLine(tcx - d5, tcy + d1 * 0.4f, tcx - d1, tcy + d4, iconPaint)
                canvas.drawLine(tcx - d1, tcy + d4, tcx + d5, tcy - d4, iconPaint)
            }
            dragFromRight && p > 0.04f -> {
                canvas.drawLine(tcx + d5, tcy, tcx - d5, tcy, iconPaint)
                canvas.drawLine(tcx - d1, tcy - d4, tcx - d5, tcy, iconPaint)
                canvas.drawLine(tcx - d1, tcy + d4, tcx - d5, tcy, iconPaint)
            }
            else -> {
                canvas.drawLine(tcx - d5, tcy, tcx + d5, tcy, iconPaint)
                canvas.drawLine(tcx + d1, tcy - d4, tcx + d5, tcy, iconPaint)
                canvas.drawLine(tcx + d1, tcy + d4, tcx + d5, tcy, iconPaint)
            }
        }
    }
}

/**
 * 4-Bar Ascending Cellular Signal Strength Indicator colored dynamically by latency.
 */
class SignalBarsView(context: Context) : View(context) {

    var latencyMs: Int = -1
        set(value) {
            field = value
            invalidate()
        }

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val (litCount, activeCol) = when {
            latencyMs == -2 -> 2 to Color.parseColor("#818CF8")
            latencyMs == -1 -> 0 to Color.parseColor("#3364748B")
            latencyMs == 0 -> 1 to Color.parseColor("#EF4444")
            latencyMs <= 150 -> 4 to Color.parseColor("#4CD08A")
            latencyMs <= 250 -> 3 to Color.parseColor("#4CD08A")
            latencyMs <= 380 -> 2 to Color.parseColor("#F59E0B")
            else -> 1 to Color.parseColor("#EF4444")
        }
        val mutedCol = Color.argb(65, 100, 116, 139)

        val barW = context.dpF(2.8f)
        val gap = max(context.dpF(1.2f), (w - barW * 4f) / 3f)
        val ratios = floatArrayOf(0.34f, 0.56f, 0.78f, 1.0f)
        val r = context.dpF(1.3f)

        for (i in 0..3) {
            val bh = max(context.dpF(3f), h * ratios[i])
            val bx = i * (barW + gap)
            val by = h - bh
            barPaint.color = if (i < litCount) activeCol else mutedCol
            rect.set(bx, by, bx + barW, h)
            canvas.drawRoundRect(rect, r, r, barPaint)
        }
    }
}

/**
 * Procedural Cyber Network Globe + Diagonal Meteor Speed Streaks Backdrop.
 */
class CyberGlobeView(context: Context) : View(context) {
    var tunnelState: TunnelState = TunnelState.DISCONNECTED
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var isConnected: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (value && tunnelState == TunnelState.DISCONNECTED) {
                    tunnelState = TunnelState.CONNECTED
                }
                invalidate()
            }
        }

    var isLightMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val streakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = context.dpF(1.5f)
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val wirePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ovalRect = RectF()

    private val nodes = arrayOf(
        0.14f to 0.76f, 0.25f to 0.69f, 0.37f to 0.73f, 0.48f to 0.66f,
        0.61f to 0.71f, 0.74f to 0.68f, 0.86f to 0.77f, 0.21f to 0.83f,
        0.35f to 0.86f, 0.52f to 0.81f, 0.68f to 0.84f, 0.81f to 0.88f,
        0.43f to 0.76f, 0.58f to 0.77f
    )
    private val edges = arrayOf(
        0 to 1, 1 to 2, 2 to 3, 3 to 4, 4 to 5, 5 to 6,
        0 to 7, 1 to 7, 2 to 8, 7 to 8, 8 to 9, 3 to 12,
        12 to 9, 12 to 13, 4 to 13, 13 to 10, 5 to 10, 9 to 10, 10 to 11, 6 to 11
    )

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10f || h <= 10f) return

        streakPaint.color = Color.argb(if (isLightMode) 22 else 30, 109, 74, 255)
        val streaks = arrayOf(
            Triple(w * 0.08f, h * 0.14f, context.dpF(62f)),
            Triple(w * 0.19f, h * 0.09f, context.dpF(46f)),
            Triple(w * 0.72f, h * 0.12f, context.dpF(72f)),
            Triple(w * 0.84f, h * 0.18f, context.dpF(50f)),
            Triple(w * 0.05f, h * 0.34f, context.dpF(56f)),
            Triple(w * 0.77f, h * 0.36f, context.dpF(66f))
        )
        for ((sx, sy, len) in streaks) {
            canvas.drawLine(sx, sy, sx + len, sy - len * 0.58f, streakPaint)
        }

        val gx = w * 0.5f
        val gy = h * 0.88f
        val coreCol = when (tunnelState) {
            TunnelState.CONNECTED -> Color.argb(if (isLightMode) 40 else 76, 34, 197, 94)
            TunnelState.CONNECTING -> Color.argb(if (isLightMode) 42 else 80, 245, 158, 11)
            TunnelState.ERROR -> Color.argb(if (isLightMode) 46 else 86, 239, 68, 68)
            TunnelState.DISCONNECTED -> Color.argb(if (isLightMode) 36 else 78, 99, 102, 241)
        }
        glowPaint.shader = RadialGradient(gx, gy, w * 0.75f, coreCol, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, h * 0.36f, w, h, glowPaint)
        glowPaint.shader = null

        val cx = w * 0.5f
        val cy = h * 1.03f
        val gr = w * 0.74f
        val baseWire = when (tunnelState) {
            TunnelState.CONNECTED -> Color.argb(if (isLightMode) 48 else 60, 34, 197, 94)
            TunnelState.CONNECTING -> Color.argb(if (isLightMode) 48 else 60, 245, 158, 11)
            TunnelState.ERROR -> Color.argb(if (isLightMode) 52 else 66, 239, 68, 68)
            TunnelState.DISCONNECTED -> if (isLightMode) Color.argb(42, 79, 70, 229) else Color.argb(50, 129, 140, 248)
        }

        wirePaint.strokeWidth = context.dpF(1.3f)
        wirePaint.color = baseWire
        ovalRect.set(cx - gr, cy - gr * 0.64f, cx + gr, cy + gr * 0.64f)
        canvas.drawOval(ovalRect, wirePaint)

        wirePaint.strokeWidth = context.dpF(0.9f)
        wirePaint.color = Color.argb((Color.alpha(baseWire) * 0.65f).toInt(), Color.red(baseWire), Color.green(baseWire), Color.blue(baseWire))
        ovalRect.set(cx - gr * 0.82f, cy - gr * 0.49f, cx + gr * 0.82f, cy + gr * 0.49f)
        canvas.drawOval(ovalRect, wirePaint)
        ovalRect.set(cx - gr * 0.60f, cy - gr * 0.34f, cx + gr * 0.60f, cy + gr * 0.34f)
        canvas.drawOval(ovalRect, wirePaint)
        ovalRect.set(cx - gr * 0.36f, cy - gr * 0.64f, cx + gr * 0.36f, cy + gr * 0.64f)
        canvas.drawOval(ovalRect, wirePaint)

        wirePaint.color = Color.argb(if (isLightMode) 34 else 48, 129, 140, 248)
        for ((ia, ib) in edges) {
            val (ax, ay) = nodes[ia]
            val (bx, by) = nodes[ib]
            canvas.drawLine(ax * w, ay * h, bx * w, by * h, wirePaint)
        }

        for ((nx, ny) in nodes) {
            val px = nx * w
            val py = ny * h
            nodePaint.color = Color.argb(35, 99, 102, 241)
            canvas.drawCircle(px, py, context.dpF(4.5f), nodePaint)
            nodePaint.color = Color.argb(if (isLightMode) 115 else 170, 165, 180, 252)
            canvas.drawCircle(px, py, context.dpF(1.9f), nodePaint)
        }

        if (tunnelState != TunnelState.DISCONNECTED) {
            val bCol = when (tunnelState) {
                TunnelState.CONNECTED -> Color.parseColor("#22C55E")
                TunnelState.CONNECTING -> Color.parseColor("#FBBF24")
                TunnelState.ERROR -> Color.parseColor("#EF4444")
                TunnelState.DISCONNECTED -> Color.parseColor("#6366F1")
            }
            val bx = w * 0.37f
            val by = h * 0.73f
            nodePaint.color = Color.argb(58, Color.red(bCol), Color.green(bCol), Color.blue(bCol))
            canvas.drawCircle(bx, by, context.dpF(11.5f), nodePaint)
            nodePaint.color = Color.argb(128, Color.red(bCol), Color.green(bCol), Color.blue(bCol))
            canvas.drawCircle(bx, by, context.dpF(6.2f), nodePaint)
            nodePaint.color = bCol
            canvas.drawCircle(bx, by, context.dpF(3.3f), nodePaint)
        }
    }
}

/**
 * Giant Tactile Cyber Power Button with Concentric Radar Guide Rings & Glowing Pulse.
 * Green = Connected, Yellow = Connecting, Red = Error/Dropped, Slate = Idle.
 */
class PowerRingButtonView(context: Context) : View(context) {

    var tunnelState: TunnelState = TunnelState.DISCONNECTED
        set(value) {
            if (field != value) {
                field = value
                if (value != TunnelState.DISCONNECTED) startAnim() else stopAnim()
                invalidate()
            }
        }

    private var phase = 0f
    private var isTouchDown = false
    private var animator: ValueAnimator? = null

    private val guideRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1f)
    }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(2.4f)
    }
    private val ringTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(3.3f)
    }
    private val spinArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(4.2f)
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#FBBF24")
    }
    private val innerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val innerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(2.2f)
    }
    private val iconArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(3.2f)
        strokeCap = Paint.Cap.ROUND
    }

    private val arcRect = RectF()
    private val iconRect = RectF()

    private fun startAnim() {
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1450L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopAnim() {
        animator?.cancel()
        animator = null
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> { isTouchDown = true; invalidate(); return true }
            MotionEvent.ACTION_UP -> { isTouchDown = false; invalidate(); performClick(); return true }
            MotionEvent.ACTION_CANCEL -> { isTouchDown = false; invalidate(); return true }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val cy = h / 2f
        val maxR = min(w, h) / 2f - context.dpF(2f)
        if (maxR <= context.dpF(12f)) return
        val outerR = maxR * 0.72f
        val innerR = outerR - context.dpF(8f)

        val guideRgb = when (tunnelState) {
            TunnelState.CONNECTED -> Triple(34, 197, 94)
            TunnelState.CONNECTING -> Triple(245, 158, 11)
            TunnelState.ERROR -> Triple(239, 68, 68)
            TunnelState.DISCONNECTED -> Triple(139, 92, 246)
        }
        // Soft Neon Ambient Halo Bloom behind the Power Orb
        innerFillPaint.shader = RadialGradient(
            cx, cy, maxR * 1.05f,
            intArrayOf(
                Color.argb(if (tunnelState == TunnelState.CONNECTED) 92 else 70, guideRgb.first, guideRgb.second, guideRgb.third),
                Color.argb(24, guideRgb.first, guideRgb.second, guideRgb.third),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, maxR * 1.05f, innerFillPaint)
        innerFillPaint.shader = null

        guideRingPaint.color = Color.argb(46, guideRgb.first, guideRgb.second, guideRgb.third)
        canvas.drawCircle(cx, cy, maxR, guideRingPaint)
        guideRingPaint.color = Color.argb(72, guideRgb.first, guideRgb.second, guideRgb.third)
        canvas.drawCircle(cx, cy, maxR * 0.86f, guideRingPaint)

        if (tunnelState != TunnelState.DISCONNECTED) {
            val pulseR = outerR + (maxR - outerR) * phase
            val alpha = ((1f - phase) * 185f).toInt().coerceIn(0, 185)
            pulsePaint.color = when (tunnelState) {
                TunnelState.CONNECTED -> Color.argb(alpha, 34, 197, 94)
                TunnelState.CONNECTING -> Color.argb(alpha, 251, 191, 36)
                TunnelState.ERROR -> Color.argb(alpha, 239, 68, 68)
                TunnelState.DISCONNECTED -> Color.TRANSPARENT
            }
            canvas.drawCircle(cx, cy, pulseR, pulsePaint)
        }

        ringTrackPaint.color = when (tunnelState) {
            TunnelState.CONNECTED -> Color.parseColor("#22C55E")
            TunnelState.CONNECTING -> Color.parseColor("#D97706")
            TunnelState.ERROR -> Color.parseColor("#EF4444")
            TunnelState.DISCONNECTED -> Color.parseColor("#283048")
        }
        canvas.drawCircle(cx, cy, outerR, ringTrackPaint)

        if (tunnelState == TunnelState.CONNECTING) {
            arcRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
            canvas.drawArc(arcRect, (phase * 360f) - 90f, 108f, false, spinArcPaint)
        }

        val scale = if (isTouchDown) 0.96f else 1.0f
        val rScaled = innerR * scale
        val (cTop, cBot) = when (tunnelState) {
            TunnelState.CONNECTED -> Color.parseColor(if (isTouchDown) "#102C20" else "#153829") to Color.parseColor("#0B1B14")
            TunnelState.CONNECTING -> Color.parseColor(if (isTouchDown) "#2F210C" else "#3D2B10") to Color.parseColor("#171108")
            TunnelState.ERROR -> Color.parseColor(if (isTouchDown) "#311017" else "#3F141D") to Color.parseColor("#19090D")
            TunnelState.DISCONNECTED -> Color.parseColor(if (isTouchDown) "#18213A" else "#242D4C") to Color.parseColor("#0F1426")
        }
        innerFillPaint.shader = RadialGradient(cx - rScaled * 0.28f, cy - rScaled * 0.28f, rScaled * 1.35f, cTop, cBot, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, rScaled, innerFillPaint)
        innerFillPaint.shader = null

        innerStrokePaint.color = when (tunnelState) {
            TunnelState.CONNECTED -> Color.parseColor("#4CD08A")
            TunnelState.CONNECTING -> Color.parseColor("#F59E0B")
            TunnelState.ERROR -> Color.parseColor("#F87171")
            TunnelState.DISCONNECTED -> Color.argb(120, 129, 140, 248)
        }
        canvas.drawCircle(cx, cy, rScaled, innerStrokePaint)

        val glyphR = rScaled * 0.30f
        iconRect.set(cx - glyphR, cy - glyphR + context.dpF(1.5f), cx + glyphR, cy + glyphR + context.dpF(1.5f))
        iconArcPaint.color = when (tunnelState) {
            TunnelState.CONNECTED -> Color.parseColor("#86EFAC")
            TunnelState.CONNECTING -> Color.parseColor("#FDE68A")
            TunnelState.ERROR -> Color.parseColor("#FCA5A5")
            TunnelState.DISCONNECTED -> Color.WHITE
        }
        canvas.drawArc(iconRect, -55f, 290f, false, iconArcPaint)
        canvas.drawLine(cx, cy - glyphR - context.dpF(3.5f), cx, cy + context.dpF(1.5f), iconArcPaint)
    }
}

/**
 * Animated circular pull-up launch orb with pulsing neon radar halo and cascading dual upward chevrons (⌃⌃)
 * enticing the user to swipe bottom-to-top or tap to open the Server List.
 */
class AnimatedPullUpOrbView(context: Context) : View(context) {
    private var phase: Float = 0.22f
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1.4f)
    }
    private val orbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1.0f)
        color = Color.argb(88, 255, 255, 255)
    }
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val chevronPath = Path()

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1280L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        isClickable = false
        isFocusable = false
        layoutDirection = LAYOUT_DIRECTION_LTR
    }

    private fun syncAnim() {
        if (isAttachedToWindow && isShown) {
            if (!animator.isRunning) animator.start()
        } else {
            if (animator.isRunning) animator.cancel()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnim()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncAnim()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val def = context.dp(36f)
        setMeasuredDimension(
            resolveSize(def, widthMeasureSpec),
            resolveSize(def, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val cy = h / 2f
        val coreR = min(w, h) * 0.415f

        // 1) Expanding outer pulse halo ring
        val haloR = coreR + phase * context.dpF(4.3f)
        val haloAlpha = ((1f - phase) * 155f).roundToInt().coerceIn(0, 255)
        haloPaint.color = Color.argb(haloAlpha, 167, 139, 250)
        canvas.drawCircle(cx, cy, haloR, haloPaint)

        // 2) Core violet-indigo gradient orb + specular rim
        orbFillPaint.shader = LinearGradient(
            cx - coreR, cy - coreR, cx + coreR, cy + coreR,
            intArrayOf(
                Color.parseColor("#3B5BFF"),
                Color.parseColor("#6D4AFF"),
                Color.parseColor("#9333EA")
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, coreR, orbFillPaint)
        orbFillPaint.shader = null
        canvas.drawCircle(cx, cy, coreR, rimPaint)

        // 3) Cascading dual upward chevrons (⌃ above ⌃) floating upward
        val wave1 = sin(phase * 2.0 * PI).toFloat()
        val wave2 = sin((phase - 0.22f) * 2.0 * PI).toFloat()
        val lift = -sin(phase * PI).toFloat() * context.dpF(2.0f)

        val alphaTop = (155f + (wave2 * 0.5f + 0.5f) * 100f).roundToInt().coerceIn(90, 255)
        val alphaBot = (140f + (wave1 * 0.5f + 0.5f) * 115f).roundToInt().coerceIn(85, 255)

        drawUpChevron(canvas, cx, cy - context.dpF(2.7f) + lift, context.dpF(4.6f), context.dpF(2.7f), alphaTop, context.dpF(2.05f))
        drawUpChevron(canvas, cx, cy + context.dpF(3.1f) + lift * 0.75f, context.dpF(4.6f), context.dpF(2.7f), alphaBot, context.dpF(1.95f))
    }

    private fun drawUpChevron(canvas: Canvas, cx: Float, cy: Float, halfW: Float, halfH: Float, alpha: Int, stroke: Float) {
        chevronPath.reset()
        chevronPath.moveTo(cx - halfW, cy + halfH * 0.55f)
        chevronPath.lineTo(cx, cy - halfH * 0.75f)
        chevronPath.lineTo(cx + halfW, cy + halfH * 0.55f)
        chevronPaint.strokeWidth = stroke
        chevronPaint.color = Color.argb(alpha, 255, 255, 255)
        canvas.drawPath(chevronPath, chevronPaint)
    }
}

/**
 * Ambient diagonal aurora shimmer + top glowing breathing pull-up grabber pill across the Home Server Selector Dock.
 */
class ServerDockShimmerView(context: Context) : View(context) {
    private var t: Float = 0.35f
    private val clipPath = Path()
    private val cardRect = RectF()
    private val pillRect = RectF()
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2850L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            t = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        isClickable = false
        isFocusable = false
        layoutDirection = LAYOUT_DIRECTION_LTR
    }

    private fun syncAnim() {
        if (isAttachedToWindow && isShown) {
            if (!animator.isRunning) animator.start()
        } else {
            if (animator.isRunning) animator.cancel()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnim()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncAnim()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            0
        }
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10f || h <= 10f) return

        val corner = context.dpF(19.5f)
        cardRect.set(0f, 0f, w, h)
        canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(cardRect, corner, corner, Path.Direction.CW)
        canvas.clipPath(clipPath)

        // 1) Travelling diagonal aurora light sweep across the card
        if (t < 0.68f) {
            val p = t / 0.68f
            val bandW = w * 0.44f
            val x0 = -bandW + p * (w + bandW * 2f)
            sheenPaint.shader = LinearGradient(
                x0, 0f, x0 + bandW, h * 0.55f,
                intArrayOf(
                    Color.argb(0, 167, 139, 250),
                    Color.argb(28, 167, 139, 250),
                    Color.argb(44, 221, 214, 254),
                    Color.argb(0, 129, 140, 248)
                ),
                floatArrayOf(0f, 0.45f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(cardRect, sheenPaint)
            sheenPaint.shader = null
        }

        // 2) Top glowing pull-up grabber pill (breathing width & luminescence)
        val breath = (0.5 + 0.5 * sin(t * 2.0 * PI)).toFloat()
        val pillW = context.dpF(34f + breath * 12f)
        val pillH = context.dpF(3.2f)
        val pillX = (w - pillW) / 2f
        val pillY = context.dpF(4.3f - breath * 0.7f)

        val glowA = (38f + breath * 58f).roundToInt().coerceIn(0, 255)
        val coreA = (125f + breath * 115f).roundToInt().coerceIn(0, 255)

        pillPaint.color = Color.argb(glowA, 139, 92, 246)
        pillRect.set(pillX - context.dpF(3f), pillY - context.dpF(1.2f), pillX + pillW + context.dpF(3f), pillY + pillH + context.dpF(1.2f))
        canvas.drawRoundRect(pillRect, context.dpF(3f), context.dpF(3f), pillPaint)

        pillPaint.color = Color.argb(coreA, 196, 181, 253)
        pillRect.set(pillX, pillY, pillX + pillW, pillY + pillH)
        canvas.drawRoundRect(pillRect, context.dpF(1.8f), context.dpF(1.8f), pillPaint)

        canvas.restore()
    }
}
