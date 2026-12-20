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
    private var spaceMedTf: Typeface? = null
    private var spaceBoldTf: Typeface? = null

    fun regular(context: Context): Typeface {
        if (regularTf == null) {
            regularTf = try {
                Typeface.createFromAsset(context.assets, "fonts/Vazirmatn-400.ttf")
            } catch (_: Exception) {
                try { Typeface.createFromAsset(context.assets, "fonts/Vazirmatn-Regular.ttf") }
                catch (_: Exception) { Typeface.DEFAULT }
            }
        }
        return regularTf!!
    }

    fun bold(context: Context): Typeface {
        if (boldTf == null) {
            boldTf = try {
                Typeface.createFromAsset(context.assets, "fonts/Vazirmatn-700.ttf")
            } catch (_: Exception) {
                try { Typeface.createFromAsset(context.assets, "fonts/Vazirmatn-Bold.ttf") }
                catch (_: Exception) { Typeface.DEFAULT_BOLD }
            }
        }
        return boldTf!!
    }

    fun spaceMedium(context: Context): Typeface {
        if (spaceMedTf == null) {
            spaceMedTf = try {
                Typeface.createFromAsset(context.assets, "fonts/SpaceGrotesk-Latin-500.ttf")
            } catch (_: Exception) {
                Typeface.MONOSPACE
            }
        }
        return spaceMedTf!!
    }

    fun spaceBold(context: Context): Typeface {
        if (spaceBoldTf == null) {
            spaceBoldTf = try {
                Typeface.createFromAsset(context.assets, "fonts/SpaceGrotesk-Latin-700.ttf")
            } catch (_: Exception) {
                Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
        }
        return spaceBoldTf!!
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

    var trafficMultiplier: Double = 1.0
        set(value) {
            field = value
            invalidate()
        }

    private val multBandPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val multLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(0.75f)
        color = Color.argb(120, 255, 255, 255)
    }
    private val multTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val multRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1.45f)
    }

    private fun formatMultLabel(m: Double): String {
        val raw = if (kotlin.math.abs(m - kotlin.math.round(m)) < 0.01) {
            "${kotlin.math.round(m).toInt()}x"
        } else {
            String.format(java.util.Locale.US, "%.1fx", m)
        }
        return com.seyyedvpn.client.model.UiDigitLocalizer.digits(raw)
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
                com.seyyedvpn.client.ThemeRemap.pc("#1E243B"),
                com.seyyedvpn.client.ThemeRemap.pc("#0F1322"),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(dstRect, bgPaint)
            bgPaint.shader = null
            bgPaint.style = Paint.Style.STROKE
            bgPaint.strokeWidth = context.dpF(1.3f)
            bgPaint.color = com.seyyedvpn.client.ThemeRemap.pc("#7C93FF")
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
        trackPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLightMode) "#E2E4EC" else "#212638")
        canvas.drawArc(arcRect, 180f, 180f, false, trackPaint)

        // 2. Active Gradient Arc
        if (ratio > 0.005f) {
            val sweep = ratio * 180f
            haloPaint.color = if (ph == "up") Color.argb(55, 255, 138, 0) else Color.argb(55, 56, 189, 248)
            canvas.drawArc(arcRect, 180f, sweep, false, haloPaint)

            activePaint.shader = if (ph == "up") {
                LinearGradient(cx - radius, cy, cx + radius, cy, com.seyyedvpn.client.ThemeRemap.pc("#7C3AED"), com.seyyedvpn.client.ThemeRemap.pc("#FF8A00"), Shader.TileMode.CLAMP)
            } else {
                LinearGradient(cx - radius, cy, cx + radius, cy, com.seyyedvpn.client.ThemeRemap.pc("#3B5BFF"), com.seyyedvpn.client.ThemeRemap.pc("#4CD08A"), Shader.TileMode.CLAMP)
            }
            canvas.drawArc(arcRect, 180f, sweep, false, activePaint)
            activePaint.shader = null
        }

        // 3. Radial Ticks
        val litCol = com.seyyedvpn.client.ThemeRemap.pc(if (ph == "up") "#FF9E2C" else "#4CD08A")
        val dimCol = com.seyyedvpn.client.ThemeRemap.pc(if (isLightMode) "#CBD0DE" else "#343B52")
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
        textPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLightMode) "#64748B" else "#6E7894")
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("0", cx - radius, cy + context.dpF(13f), textPaint)
        canvas.drawText(maxScale.roundToInt().toString(), cx + radius, cy + context.dpF(13f), textPaint)

        // 4. Hollow-Center Ring Pointer Needle
        val nRad = ((180f - ratio * 180f) * PI / 180.0)
        val nCol = when (ph) {
            "up" -> com.seyyedvpn.client.ThemeRemap.pc("#FF9E2C")
            "done" -> com.seyyedvpn.client.ThemeRemap.pc("#4CD08A")
            else -> com.seyyedvpn.client.ThemeRemap.pc("#60A5FA")
        }
        val nInner = radius * 0.60f
        val nOuter = radius - context.dpF(3f)
        val nx1 = (cx + nInner * cos(nRad)).toFloat()
        val ny1 = (cy - nInner * sin(nRad)).toFloat()
        val nx2 = (cx + nOuter * cos(nRad)).toFloat()
        val ny2 = (cy - nOuter * sin(nRad)).toFloat()

        needleGlowPaint.color = Color.argb(88, Color.red(nCol), Color.green(nCol), Color.blue(nCol))
        canvas.drawLine(nx1, ny1, nx2, ny2, needleGlowPaint)
        needleCorePaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLightMode) "#1E293B" else "#F8FAFC")
        canvas.drawLine(nx1, ny1, nx2, ny2, needleCorePaint)
        tipPaint.color = nCol
        canvas.drawCircle(nx2, ny2, context.dpF(3.6f), tipPaint)

        // 5. Center Digital Readout
        labelPaint.textSize = context.dpF(10f)
        labelPaint.color = when (ph) {
            "down" -> com.seyyedvpn.client.ThemeRemap.pc("#38BDF8")
            "up" -> com.seyyedvpn.client.ThemeRemap.pc("#FF8A00")
            "done" -> com.seyyedvpn.client.ThemeRemap.pc("#4CD08A")
            "ping" -> com.seyyedvpn.client.ThemeRemap.pc("#A78BFA")
            else -> com.seyyedvpn.client.ThemeRemap.pc(if (isLightMode) "#64748B" else "#8B95B0")
        }
        canvas.drawText(phaseLabel.ifBlank { "READY" }, cx, cy - radius * 0.46f, labelPaint)

        val numStr = if (displaySpeed >= 100f) {
            String.format(Locale.US, "%.1f", displaySpeed)
        } else {
            String.format(Locale.US, "%.2f", displaySpeed)
        }
        textPaint.textSize = context.dpF(24f)
        textPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLightMode) "#0F172A" else "#F4F6FB")
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("$numStr MB/s", cx, cy - context.dpF(17f), textPaint)

        textPaint.textSize = context.dpF(10.5f)
        textPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLightMode) "#64748B" else "#7682A3")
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
        trackPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (isLightMode) "#EEF0F6" else "#101320")
        borderPaint.color = if (p > 0.1f) {
            Color.argb((90 + p * 145).toInt().coerceIn(0, 255), 255, 92, 92)
        } else {
            com.seyyedvpn.client.ThemeRemap.pc(if (isLightMode) "#D5DAE6" else "#283048")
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
            val baseCol = com.seyyedvpn.client.ThemeRemap.pc(if (isLightMode) "#334155" else "#D8DFEE")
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
            LinearGradient(thumbX, pad, thumbX + thumbSize, pad + thumbSize, com.seyyedvpn.client.ThemeRemap.pc("#FF6B6B"), com.seyyedvpn.client.ThemeRemap.pc("#E11D48"), Shader.TileMode.CLAMP)
        } else {
            LinearGradient(thumbX, pad, thumbX + thumbSize, pad + thumbSize, com.seyyedvpn.client.ThemeRemap.pc("#4F6BFF"), com.seyyedvpn.client.ThemeRemap.pc("#7C3AED"), Shader.TileMode.CLAMP)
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

    var healthyColorOverride: Int? = null
        set(value) {
            field = value
            invalidate()
        }

    var unlitColorOverride: Int? = null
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

        val healthyCol = healthyColorOverride ?: com.seyyedvpn.client.ThemeRemap.pc("#4CD08A")
        val (litCount, activeCol) = when {
            latencyMs == -2 -> 2 to (healthyColorOverride ?: com.seyyedvpn.client.ThemeRemap.pc("#818CF8"))
            latencyMs == -1 -> 0 to (unlitColorOverride ?: com.seyyedvpn.client.ThemeRemap.pc("#3364748B"))
            latencyMs == 0 -> 1 to Color.parseColor("#EF4444")
            latencyMs <= 150 -> 4 to healthyCol
            latencyMs <= 250 -> 3 to healthyCol
            latencyMs <= 380 -> 2 to Color.parseColor("#D97706")
            else -> 1 to Color.parseColor("#EF4444")
        }
        val mutedCol = unlitColorOverride ?: Color.argb(65, 100, 116, 139)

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
                TunnelState.CONNECTED -> com.seyyedvpn.client.ThemeRemap.pc("#22C55E")
                TunnelState.CONNECTING -> com.seyyedvpn.client.ThemeRemap.pc("#FBBF24")
                TunnelState.ERROR -> com.seyyedvpn.client.ThemeRemap.pc("#EF4444")
                TunnelState.DISCONNECTED -> com.seyyedvpn.client.ThemeRemap.pc("#6366F1")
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

    companion object {
        private var powerOnBmp: Bitmap? = null
        private var powerOffBmp: Bitmap? = null
    }

    var tunnelState: TunnelState = TunnelState.DISCONNECTED
        set(value) {
            if (field != value) {
                field = value
                if (value == TunnelState.CONNECTING || value == TunnelState.CONNECTED) startAnim() else stopAnim()
                invalidate()
            }
        }

    private var phase = 0f
    private var isTouchDown = false
    private var animator: ValueAnimator? = null
    private var burstProgress = -1f
    private var burstTurningOn = true
    private var burstAnimator: ValueAnimator? = null

    private val burstRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1.7f)
    }
    private val burstParticlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val greenFilter = android.graphics.ColorMatrixColorFilter(
        floatArrayOf(
            0.09f, 0.14f, 0.06f, 0f, 0f,
            0.44f, 0.78f, 0.30f, 0f, 16f,
            0.28f, 0.50f, 0.22f, 0f, 10f,
            0f, 0f, 0f, 1f, 0f
        )
    )
    private val yellowFilter = android.graphics.ColorMatrixColorFilter(
        floatArrayOf(
            0.46f, 0.78f, 0.30f, 0f, 18f,
            0.34f, 0.58f, 0.22f, 0f, 10f,
            0.06f, 0.10f, 0.05f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    )
    private val redFilter = android.graphics.ColorMatrixColorFilter(
        floatArrayOf(
            0.48f, 0.80f, 0.30f, 0f, 18f,
            0.08f, 0.14f, 0.06f, 0f, 0f,
            0.12f, 0.20f, 0.08f, 0f, 4f,
            0f, 0f, 0f, 1f, 0f
        )
    )
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val connectedRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(3.0f)
        color = com.seyyedvpn.client.ThemeRemap.pc("#4FE4BD")
    }
    private val pulseRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(2.2f)
    }
    private val spinArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(3.4f)
        strokeCap = Paint.Cap.ROUND
        color = com.seyyedvpn.client.ThemeRemap.pc("#FBBF24")
    }
    private val errorRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(3.0f)
        color = com.seyyedvpn.client.ThemeRemap.pc("#FB7185")
    }
    private val arcRect = RectF()
    private val dstRect = RectF()

    private fun ensureBitmaps() {
        if (powerOnBmp == null) {
            powerOnBmp = runCatching {
                BitmapFactory.decodeResource(context.resources, com.seyyedvpn.client.R.drawable.art_power_on)
            }.getOrNull()
        }
        if (powerOffBmp == null) {
            powerOffBmp = runCatching {
                BitmapFactory.decodeResource(context.resources, com.seyyedvpn.client.R.drawable.art_power_off)
            }.getOrNull()
        }
    }

    private fun startAnim() {
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1200L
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

    fun triggerTouchBurst(turningOn: Boolean) {
        burstTurningOn = turningOn
        burstAnimator?.cancel()
        burstProgress = 0f
        burstAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 540L
            interpolator = android.view.animation.DecelerateInterpolator(1.8f)
            addUpdateListener {
                burstProgress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    burstProgress = -1f
                    invalidate()
                }
            })
            start()
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        burstAnimator?.cancel()
        burstAnimator = null
        super.onDetachedFromWindow()
    }

    private fun isPointInsideOrb(x: Float, y: Float): Boolean {
        val cx = width / 2f
        val cy = height / 2f
        val orbR = min(width, height) * 0.24f // 40% of full halo canvas + touch forgiveness
        val dx = x - cx
        val dy = y - cy
        return (dx * dx + dy * dy) <= (orbR * orbR)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                if (!isPointInsideOrb(event.x, event.y)) return false
                isTouchDown = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val wasDown = isTouchDown
                isTouchDown = false
                invalidate()
                if (wasDown && isPointInsideOrb(event.x, event.y)) performClick()
                return wasDown
            }
            MotionEvent.ACTION_CANCEL -> {
                isTouchDown = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        ensureBitmaps()
        val cx = w / 2f
        val cy = h / 2f
        val baseSize = min(w, h)
        val bounceMul = if (burstProgress in 0f..0.48f) {
            val bt = burstProgress / 0.48f
            when {
                bt < 0.35f -> 1.0f - (bt / 0.35f) * 0.065f
                bt < 0.72f -> 0.935f + ((bt - 0.35f) / 0.37f) * 0.10f
                else -> 1.035f - ((bt - 0.72f) / 0.28f) * 0.035f
            }
        } else 1.0f
        val scale = (if (isTouchDown) 0.962f else 1.0f) * bounceMul
        val drawHalf = (baseSize * 0.5f) * scale
        val orbR = (baseSize * 0.20f) * scale
        val breath = (0.5 + 0.5 * sin(phase * 2.0 * PI)).toFloat()

        // Pure state-native radial aura: Idle=Purple, Connecting=Yellow, Connected=Green, Error=Red
        when (tunnelState) {
            TunnelState.CONNECTED -> {
                val auraR = orbR * (2.40f + 0.20f * breath)
                auraPaint.shader = RadialGradient(
                    cx, cy, auraR,
                    intArrayOf(Color.argb(175, 16, 185, 129), Color.argb(85, 79, 228, 189), Color.TRANSPARENT),
                    floatArrayOf(0.26f, 0.60f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, auraR, auraPaint)
            }
            TunnelState.CONNECTING -> {
                val auraR = orbR * (2.25f + 0.18f * breath)
                auraPaint.shader = RadialGradient(
                    cx, cy, auraR,
                    intArrayOf(Color.argb(165, 251, 191, 36), Color.argb(72, 245, 158, 11), Color.TRANSPARENT),
                    floatArrayOf(0.26f, 0.60f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, auraR, auraPaint)
            }
            TunnelState.ERROR -> {
                val auraR = orbR * 2.25f
                auraPaint.shader = RadialGradient(
                    cx, cy, auraR,
                    intArrayOf(Color.argb(170, 239, 68, 68), Color.argb(72, 251, 113, 133), Color.TRANSPARENT),
                    floatArrayOf(0.28f, 0.62f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, auraR, auraPaint)
            }
            TunnelState.DISCONNECTED -> {
                val auraR = orbR * 2.10f
                auraPaint.shader = RadialGradient(
                    cx, cy, auraR,
                    intArrayOf(Color.argb(105, 139, 92, 246), Color.TRANSPARENT),
                    floatArrayOf(0.30f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, auraR, auraPaint)
            }
        }

        val useOn = tunnelState != TunnelState.DISCONNECTED
        val bmp = if (useOn) powerOnBmp else powerOffBmp
        bmpPaint.colorFilter = when (tunnelState) {
            TunnelState.CONNECTED -> greenFilter
            TunnelState.CONNECTING -> yellowFilter
            TunnelState.ERROR -> redFilter
            TunnelState.DISCONNECTED -> null
        }
        if (bmp != null) {
            dstRect.set(cx - drawHalf, cy - drawHalf, cx + drawHalf, cy + drawHalf)
            canvas.drawBitmap(bmp, null, dstRect, bmpPaint)
        }
        bmpPaint.colorFilter = null

        when (tunnelState) {
            TunnelState.CONNECTED -> {
                // Crisp glowing emerald ring + expanding radar pulse ripple
                connectedRingPaint.alpha = (195 + (60 * breath).toInt()).coerceIn(0, 255)
                canvas.drawCircle(cx, cy, orbR * 1.07f, connectedRingPaint)
                val rippleR = orbR * (1.12f + phase * 0.58f)
                pulseRingPaint.color = Color.argb(((1f - phase) * 140f).toInt().coerceIn(0, 255), 79, 228, 189)
                canvas.drawCircle(cx, cy, rippleR, pulseRingPaint)
            }
            TunnelState.CONNECTING -> {
                val ringR = orbR * 1.12f
                arcRect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
                canvas.drawArc(arcRect, (phase * 360f) - 90f, 115f, false, spinArcPaint)
            }
            TunnelState.ERROR -> {
                canvas.drawCircle(cx, cy, orbR * 1.08f, errorRingPaint)
            }
            TunnelState.DISCONNECTED -> Unit
        }

        // Minimal tactile halo ring + 14 micro-particles radiating around the circular button on touch
        if (burstProgress in 0f..1f) {
            val t = burstProgress
            val fade = (1f - t).coerceIn(0f, 1f)
            val baseOrbR = baseSize * 0.20f
            val cPrimary = if (burstTurningOn) Color.rgb(79, 228, 189) else Color.rgb(167, 139, 250)
            val cSecondary = if (burstTurningOn) Color.rgb(251, 191, 36) else Color.rgb(251, 113, 133)

            burstRingPaint.color = cPrimary
            burstRingPaint.alpha = (fade * fade * 225f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, baseOrbR * (1.04f + t * 0.58f), burstRingPaint)

            val count = 14
            for (i in 0 until count) {
                val jitter = ((i % 3) - 1) * 0.07f
                val angle = (i * (2.0 * PI / count)).toFloat() + jitter
                val startR = baseOrbR * 1.05f
                val travel = context.dpF(if (i % 2 == 0) 34f else 24f) * t
                val r = startR + travel
                val px = cx + kotlin.math.cos(angle) * r
                val py = cy + kotlin.math.sin(angle) * r
                val pRad = context.dpF(if (i % 2 == 0) 2.25f else 1.6f) * (1.0f - t * 0.68f).coerceAtLeast(0.22f)

                burstParticlePaint.color = if (i % 3 == 0) cSecondary else cPrimary
                burstParticlePaint.alpha = (fade * 240f).toInt().coerceIn(0, 255)
                canvas.drawCircle(px, py, pRad, burstParticlePaint)
            }
        }
    }
}

/**
 * Dual-channel smooth real-time throughput sparkline (1.6dp stroke + vertical alpha gradient fade,
 * latest sample at right) matching DESIGN.fa.md 1-to-1.
 */
class LiveSpeedSparklineView(context: Context, colorHex: String) : View(context) {
    private val lineColor = com.seyyedvpn.client.ThemeRemap.pc(colorHex)
    private val samples = FloatArray(32) { 0f }
    private var hasNonZero = false

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpF(1.6f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = lineColor
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val linePath = Path()
    private val fillPath = Path()

    fun setHistory(values: List<Long>) {
        var maxV = 0f
        val n = samples.size
        val start = max(0, values.size - n)
        val pad = max(0, n - values.size)
        for (i in 0 until pad) samples[i] = 0f
        for (i in pad until n) {
            val v = values[start + (i - pad)].toFloat().coerceAtLeast(0f)
            samples[i] = v
            if (v > maxV) maxV = v
        }
        hasNonZero = maxV > 0f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val topPad = context.dpF(4f)
        val botPad = context.dpF(2f)
        val usableH = (h - topPad - botPad).coerceAtLeast(1f)
        val baseY = h - botPad

        if (!hasNonZero) {
            canvas.drawLine(0f, baseY, w, baseY, strokePaint)
            return
        }

        var maxV = 1f
        for (v in samples) if (v > maxV) maxV = v

        linePath.reset()
        fillPath.reset()
        val step = w / (samples.size - 1).toFloat()
        for (i in samples.indices) {
            val x = i * step
            val norm = (samples[i] / maxV).coerceIn(0f, 1f)
            val y = baseY - (norm * usableH)
            if (i == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, baseY)
                fillPath.lineTo(x, y)
            } else {
                val prevX = (i - 1) * step
                val prevNorm = (samples[i - 1] / maxV).coerceIn(0f, 1f)
                val prevY = baseY - (prevNorm * usableH)
                val midX = (prevX + x) * 0.5f
                linePath.cubicTo(midX, prevY, midX, y, x, y)
                fillPath.cubicTo(midX, prevY, midX, y, x, y)
            }
        }
        fillPath.lineTo(w, baseY)
        fillPath.close()

        fillPaint.shader = LinearGradient(
            0f, topPad, 0f, baseY,
            Color.argb(68, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor)),
            Color.argb(0, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor)),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, strokePaint)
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
                com.seyyedvpn.client.ThemeRemap.pc("#3B5BFF"),
                com.seyyedvpn.client.ThemeRemap.pc("#6D4AFF"),
                com.seyyedvpn.client.ThemeRemap.pc("#9333EA")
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

/**
 * Full-bleed living animated wave backdrop combining the reference wave artwork
 * with smooth organic drift, breathing scale, seamless canvas vignette, and live
 * glowing particle ribbons reactive to VPN tunnel state.
 */
class AnimatedWaveBackdropView(context: Context) : View(context) {
    var isLightMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var tunnelState: TunnelState = TunnelState.DISCONNECTED
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var waveBmp: Bitmap? = null
    private var phase: Float = 0f
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val waveGreenFilter = android.graphics.ColorMatrixColorFilter(
        floatArrayOf(
            0.08f, 0.14f, 0.06f, 0f, 0f,
            0.46f, 0.80f, 0.30f, 0f, 14f,
            0.28f, 0.48f, 0.22f, 0f, 10f,
            0f, 0f, 0f, 1f, 0f
        )
    )
    private val waveYellowFilter = android.graphics.ColorMatrixColorFilter(
        floatArrayOf(
            0.48f, 0.80f, 0.28f, 0f, 16f,
            0.34f, 0.58f, 0.20f, 0f, 8f,
            0.05f, 0.09f, 0.04f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    )
    private val waveRedFilter = android.graphics.ColorMatrixColorFilter(
        floatArrayOf(
            0.50f, 0.82f, 0.30f, 0f, 16f,
            0.08f, 0.13f, 0.05f, 0f, 0f,
            0.12f, 0.20f, 0.09f, 0f, 4f,
            0f, 0f, 0f, 1f, 0f
        )
    )
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val drawMatrix = android.graphics.Matrix()
    private val ribbonPath = Path()

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 14000L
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
    }

    private fun ensureBitmap() {
        if (waveBmp == null) {
            waveBmp = runCatching {
                BitmapFactory.decodeResource(context.resources, com.seyyedvpn.client.R.drawable.art_wave_mobile)
            }.getOrNull()
        }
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
        ensureBitmap()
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

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10f || h <= 10f) return
        ensureBitmap()

        val ang = phase * 2.0 * PI
        val speedMul = when (tunnelState) {
            TunnelState.CONNECTED -> 1.35f
            TunnelState.CONNECTING -> 2.0f
            else -> 0.85f
        }
        val t = (phase * speedMul) % 1f
        val tRad = t * 2.0 * PI

        // 0. Full-screen pure state ambient wash: Idle=Purple, Connecting=Yellow, Connected=Green, Error=Red
        val washCenterY = h * 0.43f
        val washRadius = max(w, h) * 0.78f
        val washColors = when (tunnelState) {
            TunnelState.CONNECTED -> if (isLightMode) {
                intArrayOf(Color.argb(66, 4, 120, 87), Color.argb(30, 16, 185, 129), Color.TRANSPARENT)
            } else {
                intArrayOf(Color.argb(122, 16, 185, 129), Color.argb(64, 79, 228, 189), Color.TRANSPARENT)
            }
            TunnelState.CONNECTING -> if (isLightMode) {
                intArrayOf(Color.argb(60, 180, 83, 9), Color.argb(28, 245, 158, 11), Color.TRANSPARENT)
            } else {
                intArrayOf(Color.argb(118, 245, 158, 11), Color.argb(60, 251, 191, 36), Color.TRANSPARENT)
            }
            TunnelState.ERROR -> if (isLightMode) {
                intArrayOf(Color.argb(58, 190, 18, 60), Color.argb(26, 239, 68, 68), Color.TRANSPARENT)
            } else {
                intArrayOf(Color.argb(120, 239, 68, 68), Color.argb(58, 251, 113, 133), Color.TRANSPARENT)
            }
            TunnelState.DISCONNECTED -> if (isLightMode) {
                intArrayOf(Color.argb(40, 109, 40, 217), Color.argb(18, 139, 92, 246), Color.TRANSPARENT)
            } else {
                intArrayOf(Color.argb(95, 101, 64, 231), Color.argb(46, 139, 92, 246), Color.TRANSPARENT)
            }
        }
        vignettePaint.shader = RadialGradient(
            w * 0.5f, washCenterY, washRadius,
            washColors,
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, vignettePaint)
        vignettePaint.shader = null

        // 1. Full-bleed living wave artwork recolored PURELY to state palette (Zero leftover purple!)
        waveBmp?.let { bmp ->
            val baseScale = max(w / bmp.width.toFloat(), (h * 0.72f) / bmp.height.toFloat())
            val breathScale = baseScale * (1.10f + 0.045f * sin(ang).toFloat())
            val drawW = bmp.width * breathScale
            val drawH = bmp.height * breathScale
            val driftX = (w - drawW) * 0.5f + sin(ang).toFloat() * w * 0.032f
            val driftY = (h * 0.43f - drawH * 0.5f) + cos(ang * 0.7).toFloat() * h * 0.018f

            drawMatrix.reset()
            drawMatrix.postScale(breathScale, breathScale)
            drawMatrix.postTranslate(driftX, driftY)

            bmpPaint.colorFilter = when (tunnelState) {
                TunnelState.CONNECTED -> waveGreenFilter
                TunnelState.CONNECTING -> waveYellowFilter
                TunnelState.ERROR -> waveRedFilter
                TunnelState.DISCONNECTED -> null
            }
            bmpPaint.alpha = when {
                isLightMode && tunnelState == TunnelState.CONNECTED -> 115
                isLightMode -> 72
                tunnelState == TunnelState.CONNECTED -> 252
                tunnelState == TunnelState.CONNECTING -> 235
                tunnelState == TunnelState.ERROR -> 235
                else -> 195
            }
            canvas.drawBitmap(bmp, drawMatrix, bmpPaint)
            bmpPaint.colorFilter = null
        }

        // 2. Animated flowing neon energy ribbons + drifting luminous particles in pure complementary state colors
        val (primaryCol, secondaryCol) = when (tunnelState) {
            TunnelState.CONNECTED -> if (isLightMode) Pair(com.seyyedvpn.client.ThemeRemap.pc("#047857"), com.seyyedvpn.client.ThemeRemap.pc("#10B981")) else Pair(com.seyyedvpn.client.ThemeRemap.pc("#4FE4BD"), com.seyyedvpn.client.ThemeRemap.pc("#10B981"))
            TunnelState.CONNECTING -> if (isLightMode) Pair(com.seyyedvpn.client.ThemeRemap.pc("#B45309"), com.seyyedvpn.client.ThemeRemap.pc("#F59E0B")) else Pair(com.seyyedvpn.client.ThemeRemap.pc("#FBBF24"), com.seyyedvpn.client.ThemeRemap.pc("#FDE68A"))
            TunnelState.ERROR -> if (isLightMode) Pair(com.seyyedvpn.client.ThemeRemap.pc("#BE123C"), com.seyyedvpn.client.ThemeRemap.pc("#EF4444")) else Pair(com.seyyedvpn.client.ThemeRemap.pc("#FB7185"), com.seyyedvpn.client.ThemeRemap.pc("#EF4444"))
            TunnelState.DISCONNECTED -> if (isLightMode) Pair(com.seyyedvpn.client.ThemeRemap.pc("#6D28D9"), com.seyyedvpn.client.ThemeRemap.pc("#8B5CF6")) else Pair(com.seyyedvpn.client.ThemeRemap.pc("#8B5CFF"), com.seyyedvpn.client.ThemeRemap.pc("#AE94FF"))
        }

        val centerY = h * 0.44f
        for (layer in 0..2) {
            ribbonPath.reset()
            val amp = context.dpF(22f + layer * 13f)
            val freq = 2.0 * PI / (w * (0.95f - layer * 0.14f))
            val phaseShift = tRad * (1.0 + layer * 0.45) + layer * 1.4
            val baseY = centerY + (layer - 1) * context.dpF(24f)
            val steps = 36
            for (s in 0..steps) {
                val x = (s.toFloat() / steps) * w
                val y = baseY + sin(x * freq + phaseShift).toFloat() * amp + cos(x * freq * 0.5 - phaseShift * 0.7).toFloat() * (amp * 0.35f)
                if (s == 0) ribbonPath.moveTo(x, y) else ribbonPath.lineTo(x, y)
            }
            val baseCol = if (layer % 2 == 0) primaryCol else secondaryCol
            val ribbonAlpha = if (isLightMode) (30 - layer * 6) else (if (tunnelState == TunnelState.CONNECTED) 58 - layer * 12 else 34 - layer * 7)
            ribbonPaint.color = Color.argb(ribbonAlpha.coerceIn(10, 90), Color.red(baseCol), Color.green(baseCol), Color.blue(baseCol))
            ribbonPaint.strokeWidth = context.dpF(1.4f - layer * 0.25f)
            canvas.drawPath(ribbonPath, ribbonPaint)
        }

        // Floating luminous micro-particles drifting gently on the wave band
        val particleCount = 26
        for (i in 0 until particleCount) {
            val seed = (i * 0.371f) % 1f
            val px = ((seed + t * (0.28f + (i % 4) * 0.08f)) % 1f) * w
            val waveOffset = sin((px / w) * 2.0 * PI + tRad + i * 0.8).toFloat() * context.dpF(42f)
            val py = centerY + ((i % 7) - 3) * context.dpF(22f) + waveOffset
            val pulse = 0.45f + 0.55f * sin(tRad * 2.0 + i * 1.1).toFloat()
            val pCol = if (i % 3 == 0) primaryCol else secondaryCol
            val alpha = ((if (isLightMode) 60 else 135) * pulse).roundToInt().coerceIn(18, 180)
            dotPaint.color = Color.argb(alpha, Color.red(pCol), Color.green(pCol), Color.blue(pCol))
            val radius = context.dpF(1.3f + (i % 3) * 0.65f)
            canvas.drawCircle(px, py, radius, dotPaint)
        }

        // 3. Seamless top & bottom vignette blend into canvas color (ZERO rectangular edges!)
        val bg = com.seyyedvpn.client.ThemeRemap.pc(if (isLightMode) "#F4F5FA" else "#090A12")
        val bgZero = Color.argb(0, Color.red(bg), Color.green(bg), Color.blue(bg))
        vignettePaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(bg, bgZero, bgZero, bg),
            floatArrayOf(0f, 0.20f, 0.72f, 0.96f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, vignettePaint)
        vignettePaint.shader = null
    }
}

/**
 * Crisp 24dp native Canvas vector icons for the 5 Bottom Navigation Bar tabs
 * (Home, Servers, SpeedTest, InternetStatus/Radar, Usage) with smooth active neon glow.
 */
class BottomNavIconView(context: Context, private val iconKey: String) : View(context) {
    var iconColor: Int = com.seyyedvpn.client.ThemeRemap.pc("#858AA4")
        set(value) {
            field = value
            strokePaint.color = value
            fillPaint.color = Color.argb(42, Color.red(value), Color.green(value), Color.blue(value))
            solidPaint.color = value
            invalidate()
        }

    var isActiveTab: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = context.dpF(1.85f)
        color = iconColor
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(42, 139, 92, 246)
    }
    private val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = iconColor
    }
    private val path = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return
        val s = min(w, h)
        val ox = (w - s) * 0.5f
        val oy = (h - s) * 0.5f
        fun px(u: Float) = ox + u * s
        fun py(v: Float) = oy + v * s

        strokePaint.strokeWidth = context.dpF(if (isActiveTab) 2.05f else 1.75f)
        path.reset()

        when (iconKey) {
            "Home" -> {
                // Modern rounded house with doorway accent
                path.moveTo(px(0.16f), py(0.46f))
                path.lineTo(px(0.50f), py(0.16f))
                path.lineTo(px(0.84f), py(0.46f))
                path.lineTo(px(0.84f), py(0.82f))
                path.quadTo(px(0.84f), py(0.88f), px(0.76f), py(0.88f))
                path.lineTo(px(0.24f), py(0.88f))
                path.quadTo(px(0.16f), py(0.88f), px(0.16f), py(0.82f))
                path.close()
                if (isActiveTab) canvas.drawPath(path, fillPaint)
                canvas.drawPath(path, strokePaint)
                // Door line
                canvas.drawLine(px(0.42f), py(0.88f), px(0.42f), py(0.62f), strokePaint)
                canvas.drawLine(px(0.42f), py(0.62f), px(0.58f), py(0.62f), strokePaint)
                canvas.drawLine(px(0.58f), py(0.62f), px(0.58f), py(0.88f), strokePaint)
            }
            "Servers" -> {
                // Crisp Globe with latitude & longitude meridians
                val r = s * 0.35f
                val cx = px(0.5f)
                val cy = py(0.5f)
                if (isActiveTab) canvas.drawCircle(cx, cy, r, fillPaint)
                canvas.drawCircle(cx, cy, r, strokePaint)
                rect.set(cx - r * 0.46f, cy - r, cx + r * 0.46f, cy + r)
                canvas.drawOval(rect, strokePaint)
                canvas.drawLine(cx - r, cy, cx + r, cy, strokePaint)
                canvas.drawLine(cx - r * 0.85f, cy - r * 0.44f, cx + r * 0.85f, cy - r * 0.44f, strokePaint)
                canvas.drawLine(cx - r * 0.85f, cy + r * 0.44f, cx + r * 0.85f, cy + r * 0.44f, strokePaint)
            }
            "SpeedTest" -> {
                // Sleek electric lightning bolt for Speed Test
                path.moveTo(px(0.56f), py(0.12f))
                path.lineTo(px(0.22f), py(0.54f))
                path.lineTo(px(0.48f), py(0.54f))
                path.lineTo(px(0.42f), py(0.88f))
                path.lineTo(px(0.78f), py(0.44f))
                path.lineTo(px(0.52f), py(0.44f))
                path.close()
                if (isActiveTab) canvas.drawPath(path, fillPaint)
                canvas.drawPath(path, strokePaint)
            }
            "InternetStatus" -> {
                // Live Radar concentric signal arcs + glowing center beacon
                val cx = px(0.5f)
                val cy = py(0.56f)
                canvas.drawCircle(cx, cy, s * 0.085f, solidPaint)
                rect.set(cx - s * 0.21f, cy - s * 0.21f, cx + s * 0.21f, cy + s * 0.21f)
                canvas.drawArc(rect, 210f, 120f, false, strokePaint)
                canvas.drawArc(rect, 30f, 120f, false, strokePaint)
                rect.set(cx - s * 0.36f, cy - s * 0.36f, cx + s * 0.36f, cy + s * 0.36f)
                canvas.drawArc(rect, 215f, 110f, false, strokePaint)
                canvas.drawArc(rect, 35f, 110f, false, strokePaint)
            }
            else -> {
                // Usage Analytics: 3 clean rounded bar columns + baseline
                val bw = s * 0.14f
                val base = py(0.84f)
                val bars = listOf(
                    Triple(0.22f, 0.52f, 0.84f),
                    Triple(0.43f, 0.24f, 0.84f),
                    Triple(0.64f, 0.38f, 0.84f)
                )
                for ((x0, y0, y1) in bars) {
                    rect.set(px(x0), py(y0), px(x0) + bw, py(y1))
                    if (isActiveTab) canvas.drawRoundRect(rect, context.dpF(3f), context.dpF(3f), fillPaint)
                    canvas.drawRoundRect(rect, context.dpF(3f), context.dpF(3f), strokePaint)
                }
                canvas.drawLine(px(0.14f), base, px(0.86f), base, strokePaint)
            }
        }
    }
}

/**
 * Crisp vector Forest & layered Alpine mountain illustration matching SEYYED-3 Forest.svg
 * across all 5 harmonized themes (Forest, Crimson, Obsidian, Gold, Ocean) in Light & Dark modes.
 */
class ForestIllustrationView(context: Context) : View(context) {
    var isLightMode: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var themeKey: String = "forest"
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var topCornerDp: Float = 17f
        set(value) {
            field = value
            invalidate()
        }

    private data class LandscapePalette(
        val skyTop: String,
        val skyBottom: String,
        val sunOuter: String,
        val sunInnerDark: String,
        val bird: String,
        val farPeak1: String,
        val farPeak2: String,
        val snowLit: String,
        val snowShade: String,
        val hillBack: String,
        val hillMid: String,
        val pineBack: String,
        val pineMid: String,
        val pineFront: String
    )

    private fun resolvePalette(): LandscapePalette {
        val key = com.seyyedvpn.client.ThemeRemap.normalizeKey(themeKey)
        return when (key to isLightMode) {
            "crimson" to true -> LandscapePalette(
                "#FCE6EC", "#FDF2F5", "#FDE0C4", "#5E192D", "#6E1D35",
                "#DDA0B2", "#CF899E", "#FFFBFD", "#F4D0DA",
                "#E6B3C2", "#C97A92", "#AE4D6B", "#862947", "#4D1125"
            )
            "crimson" to false -> LandscapePalette(
                "#260B14", "#33101C", "#591A2E", "#8F2D4B", "#E89BB1",
                "#4D1829", "#5C1D31", "#C47E93", "#8A475C",
                "#451525", "#3C1120", "#340E1B", "#260913", "#16040A"
            )
            "obsidian" to true -> LandscapePalette(
                "#E8E6FC", "#F3F2FE", "#FBF0C9", "#30286B", "#33296E",
                "#ACA5E8", "#9A91E0", "#FCFBFF", "#DCD8F8",
                "#BEB9EE", "#968FDB", "#6E63C6", "#4D41A6", "#281F6B"
            )
            "obsidian" to false -> LandscapePalette(
                "#11152C", "#181E3D", "#2E356B", "#525CA8", "#A7B0F5",
                "#252D59", "#2D3669", "#8E97D6", "#5E67A6",
                "#212852", "#1C2247", "#191E40", "#121630", "#0A0D1E"
            )
            "gold" to true -> LandscapePalette(
                "#FAEDD4", "#FDF6E7", "#FFF3B0", "#5C4314", "#5C4012",
                "#D8B97E", "#CCA866", "#FFFEFA", "#EFE0C2",
                "#E2C792", "#C49E59", "#9E7630", "#785519", "#452E09"
            )
            "gold" to false -> LandscapePalette(
                "#21190B", "#2E220F", "#574119", "#8C6927", "#E6C47E",
                "#423216", "#4F3B1A", "#BFA167", "#876E3E",
                "#3B2C13", "#33250F", "#2B1F0C", "#1F1608", "#120C04"
            )
            "ocean" to true -> LandscapePalette(
                "#DCEFFB", "#ECF7FE", "#FAF0C8", "#133E63", "#16466E",
                "#93C6E6", "#80B9DE", "#FAFDFF", "#CDE6F7",
                "#A8D3EE", "#7AB4DA", "#488FBE", "#246B9B", "#0E3F63"
            )
            "ocean" to false -> LandscapePalette(
                "#0A1C30", "#102844", "#1F4870", "#3874AD", "#8EC5F0",
                "#193B5E", "#1F466E", "#7EB3DC", "#4E82AB",
                "#163554", "#132E4A", "#102840", "#0B1D30", "#06111D"
            )
            "forest" to true -> LandscapePalette(
                "#DCEEE8", "#EAF4F0", "#F5F0C6", "#28483E", "#204A3F",
                "#90B8AA", "#83AE9F", "#F8FCFA", "#CFE3DC",
                "#A3C7BB", "#76A495", "#4E8574", "#2E6756", "#143D32"
            )
            else -> LandscapePalette(
                "#11241F", "#162E27", "#28483E", "#467566", "#8AB5A7",
                "#1E3D34", "#22453B", "#7FA89B", "#4E786B",
                "#1B3930", "#18362D", "#16382E", "#102C24", "#0A1D17"
            )
        }
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val birdPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = context.dpF(1.35f)
    }
    private val clipPath = Path()
    private val workPath = Path()
    private val clipRect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        val pal = resolvePalette()
        val r = context.dpF(topCornerDp)

        canvas.save()
        clipPath.reset()
        clipRect.set(0f, 0f, w, h)
        clipPath.addRoundRect(
            clipRect,
            floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f),
            Path.Direction.CW
        )
        canvas.clipPath(clipPath)

        // 1. Sky gradient
        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            Color.parseColor(pal.skyTop),
            Color.parseColor(pal.skyBottom),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, fillPaint)
        fillPaint.shader = null

        // 2. Soft sun / moon
        val sunR = h * 0.145f
        val sunX = w * 0.63f
        val sunY = h * 0.30f
        fillPaint.color = Color.parseColor(pal.sunOuter)
        canvas.drawCircle(sunX, sunY, sunR, fillPaint)
        if (!isLightMode) {
            fillPaint.color = Color.parseColor(pal.sunInnerDark)
            canvas.drawCircle(sunX, sunY, sunR * 0.66f, fillPaint)
        }

        // 3. Three small flying birds
        birdPaint.color = Color.parseColor(pal.bird)
        drawBird(canvas, w * 0.45f, h * 0.19f, context.dpF(4.4f))
        drawBird(canvas, w * 0.50f, h * 0.235f, context.dpF(5.0f))
        drawBird(canvas, w * 0.475f, h * 0.29f, context.dpF(4.0f))

        // 4. Snow-capped Alpine peaks
        drawPoly(canvas, w, h, pal.farPeak1, 0.04f to 0.70f, 0.17f to 0.25f, 0.31f to 0.70f)
        drawPoly(canvas, w, h, pal.snowLit, 0.17f to 0.25f, 0.125f to 0.40f, 0.155f to 0.38f, 0.17f to 0.42f)
        drawPoly(canvas, w, h, pal.snowShade, 0.17f to 0.25f, 0.17f to 0.42f, 0.19f to 0.39f, 0.215f to 0.41f)

        drawPoly(canvas, w, h, pal.farPeak2, 0.11f to 0.74f, 0.27f to 0.16f, 0.45f to 0.74f)
        drawPoly(canvas, w, h, pal.snowLit, 0.27f to 0.16f, 0.21f to 0.35f, 0.242f to 0.325f, 0.27f to 0.37f)
        drawPoly(canvas, w, h, pal.snowShade, 0.27f to 0.16f, 0.27f to 0.37f, 0.297f to 0.33f, 0.33f to 0.355f)

        // 5. Rolling misty hills
        drawRidge(
            canvas, w, h, pal.hillBack,
            0.0f to 0.57f, 0.14f to 0.49f, 0.32f to 0.54f, 0.48f to 0.45f,
            0.64f to 0.48f, 0.78f to 0.39f, 0.91f to 0.47f, 1.0f to 0.53f
        )
        drawRidge(
            canvas, w, h, pal.hillMid,
            0.0f to 0.60f, 0.11f to 0.53f, 0.25f to 0.60f, 0.41f to 0.55f,
            0.58f to 0.63f, 0.74f to 0.52f, 0.88f to 0.59f, 1.0f to 0.65f
        )

        // 6. Three layered evergreen pine silhouettes
        drawPineLayer(canvas, w, h, pal.pineBack, 0.68f, 0.0f, 26, 0.16f)
        drawPineLayer(canvas, w, h, pal.pineMid, 0.78f, 0.37f, 22, 0.19f)
        drawPineLayer(canvas, w, h, pal.pineFront, 0.88f, 0.71f, 20, 0.22f)

        canvas.restore()
    }

    private fun drawBird(canvas: Canvas, cx: Float, cy: Float, span: Float) {
        workPath.reset()
        workPath.moveTo(cx - span, cy - context.dpF(1.1f))
        workPath.quadTo(cx - span * 0.45f, cy - context.dpF(3.2f), cx, cy)
        workPath.quadTo(cx + span * 0.45f, cy - context.dpF(3.2f), cx + span, cy - context.dpF(1.1f))
        canvas.drawPath(workPath, birdPaint)
    }

    private fun drawPoly(canvas: Canvas, w: Float, h: Float, hex: String, vararg pts: Pair<Float, Float>) {
        if (pts.isEmpty()) return
        workPath.reset()
        workPath.moveTo(pts[0].first * w, pts[0].second * h)
        for (i in 1 until pts.size) {
            workPath.lineTo(pts[i].first * w, pts[i].second * h)
        }
        workPath.close()
        fillPaint.color = Color.parseColor(hex)
        canvas.drawPath(workPath, fillPaint)
    }

    private fun drawRidge(canvas: Canvas, w: Float, h: Float, hex: String, vararg pts: Pair<Float, Float>) {
        workPath.reset()
        workPath.moveTo(0f, h)
        for ((px, py) in pts) {
            workPath.lineTo(px * w, py * h)
        }
        workPath.lineTo(w, h)
        workPath.close()
        fillPaint.color = Color.parseColor(hex)
        canvas.drawPath(workPath, fillPaint)
    }

    private fun drawPineLayer(
        canvas: Canvas,
        w: Float,
        h: Float,
        hex: String,
        baseTopRatio: Float,
        seedOffset: Float,
        treeCount: Int,
        spireHeightRatio: Float
    ) {
        workPath.reset()
        workPath.moveTo(-6f, h)
        val step = (w + 12f) / treeCount
        for (i in 0..treeCount) {
            val xCenter = -6f + i * step
            val t = i.toDouble() / treeCount
            val slope = (0.08 * sin(t * PI * 1.35) - 0.05 * cos(t * PI * 2.1)).toFloat()
            val wave = (0.35 + 0.65 * abs(sin((i + 1.7) * 2.37 + seedOffset * 5.0))).toFloat()
            val spireH = h * spireHeightRatio * (0.58f + 0.52f * wave)
            val valleyY = h * (baseTopRatio + slope)
            val tipY = max(h * 0.35f, valleyY - spireH)
            val halfW = step * 0.68f

            workPath.lineTo(xCenter - halfW, valleyY + 4f)
            workPath.lineTo(xCenter - halfW * 0.42f, tipY + spireH * 0.48f)
            workPath.lineTo(xCenter - halfW * 0.62f, tipY + spireH * 0.52f)
            workPath.lineTo(xCenter, tipY)
            workPath.lineTo(xCenter + halfW * 0.62f, tipY + spireH * 0.52f)
            workPath.lineTo(xCenter + halfW * 0.42f, tipY + spireH * 0.48f)
            workPath.lineTo(xCenter + halfW, valleyY + 4f)
        }
        workPath.lineTo(w + 6f, h)
        workPath.close()
        fillPaint.color = Color.parseColor(hex)
        canvas.drawPath(workPath, fillPaint)
    }
}

/**
 * Clean 1.8dp Lucide-style outline vector icons for the Mobile Forest Server List UI
 * (zero emojis: shield_check, refresh, filter, search, power, zap, star, chevron_down, chevron_up, back, sparkles).
 */
class ForestVectorIconView(context: Context, initialIcon: String = "shield_check") : View(context) {
    var iconName: String = initialIcon
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var tintColor: Int = Color.parseColor("#126A53")
        set(value) {
            field = value
            strokePaint.color = value
            fillPaint.color = value
            invalidate()
        }

    var filled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = context.dpF(1.75f)
        color = tintColor
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = tintColor
    }
    private val path = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 3f || h <= 3f) return
        val s = min(w, h)
        val ox = (w - s) * 0.5f
        val oy = (h - s) * 0.5f
        fun px(u: Float) = ox + u * s
        fun py(v: Float) = oy + v * s

        path.reset()
        when (iconName) {
            "shield_check" -> {
                path.moveTo(px(0.50f), py(0.11f))
                path.lineTo(px(0.84f), py(0.24f))
                path.lineTo(px(0.84f), py(0.52f))
                path.quadTo(px(0.84f), py(0.77f), px(0.50f), py(0.90f))
                path.quadTo(px(0.16f), py(0.77f), px(0.16f), py(0.52f))
                path.lineTo(px(0.16f), py(0.24f))
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(px(0.36f), py(0.51f), px(0.47f), py(0.62f), strokePaint)
                canvas.drawLine(px(0.47f), py(0.62f), px(0.66f), py(0.41f), strokePaint)
            }
            "refresh" -> {
                rect.set(px(0.18f), py(0.18f), px(0.82f), py(0.82f))
                canvas.drawArc(rect, -35f, 290f, false, strokePaint)
                canvas.drawLine(px(0.62f), py(0.16f), px(0.82f), py(0.24f), strokePaint)
                canvas.drawLine(px(0.82f), py(0.24f), px(0.74f), py(0.44f), strokePaint)
            }
            "filter" -> {
                canvas.drawLine(px(0.16f), py(0.28f), px(0.84f), py(0.28f), strokePaint)
                canvas.drawLine(px(0.28f), py(0.50f), px(0.72f), py(0.50f), strokePaint)
                canvas.drawLine(px(0.40f), py(0.72f), px(0.60f), py(0.72f), strokePaint)
            }
            "search" -> {
                canvas.drawCircle(px(0.45f), py(0.45f), s * 0.26f, strokePaint)
                canvas.drawLine(px(0.64f), py(0.64f), px(0.85f), py(0.85f), strokePaint)
            }
            "power" -> {
                rect.set(px(0.20f), py(0.22f), px(0.80f), py(0.82f))
                canvas.drawArc(rect, -52f, 284f, false, strokePaint)
                canvas.drawLine(px(0.50f), py(0.14f), px(0.50f), py(0.50f), strokePaint)
            }
            "zap" -> {
                path.moveTo(px(0.55f), py(0.12f))
                path.lineTo(px(0.22f), py(0.54f))
                path.lineTo(px(0.48f), py(0.54f))
                path.lineTo(px(0.43f), py(0.88f))
                path.lineTo(px(0.78f), py(0.44f))
                path.lineTo(px(0.52f), py(0.44f))
                path.close()
                canvas.drawPath(path, strokePaint)
            }
            "star" -> {
                val cx = px(0.50f)
                val cy = py(0.52f)
                val outerR = s * 0.38f
                val innerR = s * 0.17f
                for (i in 0 until 10) {
                    val ang = -PI / 2.0 + i * (PI / 5.0)
                    val r = if (i % 2 == 0) outerR else innerR
                    val x = cx + (cos(ang) * r).toFloat()
                    val y = cy + (sin(ang) * r).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                if (filled) canvas.drawPath(path, fillPaint)
                canvas.drawPath(path, strokePaint)
            }
            "chevron_up" -> {
                canvas.drawLine(px(0.24f), py(0.62f), px(0.50f), py(0.36f), strokePaint)
                canvas.drawLine(px(0.50f), py(0.36f), px(0.76f), py(0.62f), strokePaint)
            }
            "back_rtl" -> {
                canvas.drawLine(px(0.22f), py(0.50f), px(0.78f), py(0.50f), strokePaint)
                canvas.drawLine(px(0.56f), py(0.26f), px(0.80f), py(0.50f), strokePaint)
                canvas.drawLine(px(0.56f), py(0.74f), px(0.80f), py(0.50f), strokePaint)
            }
            "back_ltr" -> {
                canvas.drawLine(px(0.80f), py(0.50f), px(0.22f), py(0.50f), strokePaint)
                canvas.drawLine(px(0.44f), py(0.26f), px(0.20f), py(0.50f), strokePaint)
                canvas.drawLine(px(0.44f), py(0.74f), px(0.20f), py(0.50f), strokePaint)
            }
            "sparkles" -> {
                path.moveTo(px(0.50f), py(0.14f))
                path.quadTo(px(0.52f), py(0.48f), px(0.86f), py(0.50f))
                path.quadTo(px(0.52f), py(0.52f), px(0.50f), py(0.86f))
                path.quadTo(px(0.48f), py(0.52f), px(0.14f), py(0.50f))
                path.quadTo(px(0.48f), py(0.48f), px(0.50f), py(0.14f))
                path.close()
                canvas.drawPath(path, strokePaint)
            }
            else -> { // chevron_down
                canvas.drawLine(px(0.24f), py(0.38f), px(0.50f), py(0.64f), strokePaint)
                canvas.drawLine(px(0.50f), py(0.64f), px(0.76f), py(0.38f), strokePaint)
            }
        }
    }
}
