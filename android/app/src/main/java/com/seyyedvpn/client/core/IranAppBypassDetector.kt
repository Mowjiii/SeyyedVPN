package com.seyyedvpn.client.core

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.seyyedvpn.client.model.AppSettings

data class BypassAppEntry(
    val packageName: String,
    val label: String,
    val isAutoIranOrBank: Boolean,
    val isBypassed: Boolean
)

object IranAppBypassDetector {

    // Foreign / censored apps, AI assistants, and web browsers that MUST NEVER be auto-excluded from VPN
    private val NEVER_AUTO_BYPASS_PREFIXES = listOf(
        "com.android.",
        "android.",
        "com.google.",
        "com.miui.",
        "com.xiaomi.",
        "com.samsung.",
        "com.sec.android.",
        "com.huawei.",
        "com.hihonor.",
        "com.coloros.",
        "com.oplus.",
        "com.vivo.",
        "com.oneplus.",
        "org.telegram.",
        "org.thunderdog.",
        "tw.nekomimi.",
        "nekox.",
        "it.octogram.",
        "uz.unnarsx.cherrygram",
        "com.radolyn.ayugram",
        "org.forkgram.",
        "com.whatsapp",
        "com.instagram.",
        "com.facebook.",
        "com.twitter.",
        "com.x.",
        "com.zhiliaoapp.",
        "com.ss.android.",
        "com.snapchat.",
        "com.reddit.",
        "com.pinterest",
        "com.linkedin.",
        "com.discord",
        "com.spotify.",
        "com.soundcloud.",
        "com.netflix.",
        "tv.twitch.",
        "org.mozilla.",
        "com.microsoft.",
        "com.brave.",
        "com.opera.",
        "com.vivaldi.",
        "com.duckduckgo.",
        "com.kiwibrowser.",
        "com.openai.",
        "com.anthropic.",
        "ai.x.grok",
        "ai.perplexity.",
        "com.deepseek.",
        "org.thoughtcrime.securesms",
        "us.zoom.",
        "com.skype.",
        "com.viber.",
        "jp.naver.line.",
        "com.supercell.",
        "com.activision.",
        "com.tencent.",
        "com.pubg.",
        "com.roblox.",
        "com.ea.",
        "com.epicgames.",
        "com.riotgames.",
        "com.valvesoftware.",
        "com.github.android"
    )

    // Non-.ir Iranian banking, neobank, PSP, OTP token, carrier, store, ride-hailing, and exchange package prefixes
    private val IRAN_APP_PACKAGE_PREFIXES = listOf(
        // Bank Mellat & Dima
        "com.bmelat.",
        "com.behpardakht.",
        "com.mellat.",
        "app.dima",
        // Bank Saderat, Sepino & Sepehr
        "com.isc.bsinew",
        "com.isc.",
        "app.sepino",
        "com.saderat",
        "com.bsi.",
        "com.sepehr",
        // Bank Saman, BluBank & Mobillet
        "com.samanpr.",
        "com.blubank",
        "com.tosan.",
        "com.sb24.",
        // Bank Pasargad, Wepod, Zipod & Pod
        "com.dotin.",
        "com.bpi.",
        "com.fanap.",
        // Bank Gardeshgari & Tobank
        "com.gardeshpay.",
        "com.tobank",
        // Middle East Bank & Bankino
        "digital.neobank",
        "com.bankino",
        // Bank Melli, Bam, Iva & Sadad
        "com.sadad.",
        "com.bmi.",
        "com.iva.",
        // Bank Tejarat, Bajet & Hamraz
        "com.partsoftware.",
        "com.tejarat",
        "com.bajet",
        // Bank Sepah
        "com.ebanksepah",
        "com.banksepah",
        // Bank Ayandeh, Abank & Hamrah Card
        "com.adpdigital.",
        "com.ayandeh",
        "com.abank",
        // Bank Refah, Maskan, Keshavarzi (Baran), Resalat, Mehr Iran, Parsian, Sina, Shahr, Dey, Karafarin, PostBank
        "com.refah",
        "com.fararefah",
        "com.bankmaskan",
        "com.maskan",
        "com.bki.",
        "com.keshavarzi",
        "com.resalat",
        "com.mresalat",
        "mob.banking.",
        "com.qmb.",
        "com.mehriran",
        "com.parsian",
        "com.pec.",
        "com.sinabank",
        "com.shahr",
        "com.daybank",
        "com.karafarin",
        "com.postbank",
        "com.sarmayeh",
        "com.izbank",
        // PSPs, Wallets & Payment Super-Apps (Ap, 780, Top, Sekeh, Digipay, Ghabzino, Pishkhan24, Tara, Zarinpal)
        "com.sibche.",
        "com.asanpardakht",
        "net.asanpardakht",
        "com.mydigipay",
        "com.digipay",
        "com.ghabzino",
        "com.ayanco.",
        "com.pishkhan24",
        "com.tara360",
        "com.zarinpal",
        "com.haftashtad",
        "org.haftashtad",
        // Domestic Stores, Ride-Hailing, E-Commerce, Maps & Crypto Exchanges
        "com.farsitel.bazaar",
        "cab.snapp.",
        "com.snapp.",
        "taxi.tap30.",
        "com.tap30.",
        "com.digikala",
        "org.rajman.neshan",
        "com.neshan",
        "com.nobitex",
        "nobitex.",
        "com.wallex",
        "com.ramzinex",
        "com.bitpin",
        "com.tabdeal",
        "com.ompfinex",
        "com.abantether"
    )

    // Direct exact package probes in case an OTP/banking helper package has no Launcher activity
    internal val KNOWN_EXACT_IRAN_BANK_PACKAGES = listOf(
        "com.bmelat.mobile",
        "com.isc.bsinew",
        "app.sepino",
        "ir.stsepehr.hamrahcard",
        "com.samanpr.blu",
        "com.dotin.wepod",
        "com.gardeshpay.app",
        "ir.touristbank.tobank",
        "digital.neobank",
        "com.tosan.mobillet",
        "ir.mobillet.app",
        "com.tosan.dara.sepah",
        "com.sibche.aspardproject.app",
        "com.adpdigital.mbs.ayande",
        "com.farsitel.bazaar",
        "ir.mservices.market",
        "ir.divar",
        "ir.nasim",
        "ir.eitaa.messenger",
        "ir.resaneh1.iptv",
        "ir.medu.shad",
        "ir.mci.ecareapp",
        "ir.mtnirancell.myirancell",
        "ir.rightel.myrightel"
    )

    private val PERSIAN_BANKING_AND_DOMESTIC_LABEL_KEYWORDS = listOf(
        "بانک",
        "همراه بانک",
        "همراه‌بانک",
        "موبایل بانک",
        "دیما",
        "صادرات",
        "سپینو",
        "سپهر",
        "بلوبانک",
        "ویپاد",
        "زیپاد",
        "توبانک",
        "بانکینو",
        "آبانک",
        "موبایلت",
        "باجت",
        "همراز",
        "رمز پویا",
        "رمزپویا",
        "رمزنگار",
        "همراه کارت",
        "همراه‌کارت",
        "آسان پرداخت",
        "شاپرک",
        "قبضینو",
        "پیشخوان",
        "قرض‌الحسنه",
        "قرض الحسنه",
        "ایرانسل من",
        "همراه من",
        "رایتل من",
        "دولت من",
        "پنجره ملی",
        "پلیس من",
        "کافه‌بازار",
        "مایکت",
        "نوبیتکس",
        "والکس",
        "بیت‌پین",
        "رمزینکس"
    )

    private val ENGLISH_EXACT_BANKING_LABELS = setOf(
        "dima",
        "blubank",
        "blu",
        "wepod",
        "zipod",
        "tobank",
        "bankino",
        "sepino",
        "mobillet",
        "bajet",
        "abank",
        "hamrah card",
        "hamrahcard",
        "asan pardakht",
        "ap",
        "ghabzino",
        "pishkhan24",
        "myirancell",
        "mymci",
        "myrightel"
    )

    // Non-.ir Iranian domains (banks, PSPs, gateways, domestic CDNs, exchanges) guaranteed direct in Split-DNS & Routing
    val CRITICAL_IRAN_DIRECT_DOMAINS = listOf(
        "ir",
        "xn--mgba3a4f16a",
        "behpardakht.com",
        "shaparak.com",
        "blubank.com",
        "bankino.digital",
        "bankpasargad.com",
        "pasargadbank.com",
        "samanbank.com",
        "gardeshgari-bank.com",
        "asanpardakht.net",
        "mydigipay.com",
        "zarinpal.com",
        "nextpay.org",
        "vandar.io",
        "ramzinex.com",
        "tabdeal.org",
        "ompfinex.com",
        "abantether.com",
        "tetherland.com",
        "arvancloud.com",
        "digikala.com",
        "aparat.com",
        "filimo.com",
        "telewebion.com",
        "varzesh3.com",
        "bale.ai",
        "eitaa.com"
    )

    fun parseCsvSet(csv: String?): MutableSet<String> {
        if (csv.isNullOrBlank()) return LinkedHashSet()
        return csv.split(',', ';', '\n', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toCollection(LinkedHashSet())
    }

    fun toCsv(set: Collection<String>): String =
        set.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted().joinToString(",")

    private fun isNeverAutoBypass(pkgLower: String): Boolean {
        return NEVER_AUTO_BYPASS_PREFIXES.any { p ->
            if (p.endsWith(".")) pkgLower.startsWith(p) else (pkgLower == p || pkgLower.startsWith("$p."))
        }
    }

    fun isAutoDetectedIranOrBankingApp(pkg: String, label: String, isPureSystemApp: Boolean): Boolean {
        val lower = pkg.trim().lowercase()
        if (lower.isEmpty() || isNeverAutoBypass(lower)) return false

        // 1) Any reverse-DNS ir.* package is an Iranian domestic app
        if (lower.startsWith("ir.")) return true

        // 2) Curated non-.ir Iranian banking, fintech, PSP, carrier, store & super-app namespaces
        if (IRAN_APP_PACKAGE_PREFIXES.any { p ->
                if (p.endsWith(".")) lower.startsWith(p) else (lower == p || lower.startsWith("$p."))
            }
        ) {
            return true
        }

        // 3) User-installed apps with unmistakable Persian/English Iranian banking & government labels
        if (!isPureSystemApp && label.isNotBlank()) {
            val cleanLbl = label.trim().lowercase()
            if (ENGLISH_EXACT_BANKING_LABELS.contains(cleanLbl)) return true
            if (PERSIAN_BANKING_AND_DOMESTIC_LABEL_KEYWORDS.any { kw -> cleanLbl.contains(kw) }) return true
        }

        return false
    }

    /**
     * Resolves all installed package names that should be passed to VpnService.Builder.addDisallowedApplication()
     * so Android completely hides TRANSPORT_VPN and routes their sockets natively over physical Wi-Fi/Cellular.
     */
    fun resolvePackagesToDisallow(context: Context, settings: AppSettings): Set<String> {
        val selfPkg = context.packageName
        val customSet = parseCsvSet(settings.customBypassPackages)
        val excludedAutoSet = parseCsvSet(settings.excludedAutoBypassPackages)
        val result = LinkedHashSet<String>()
        result.add(selfPkg)

        // Always honor user's explicit custom bypass selections even if global bypassIran is toggled
        for (c in customSet) {
            if (c != selfPkg) result.add(c)
        }

        if (!settings.bypassIran) {
            return result
        }

        val pm = context.packageManager

        // Scan all installed launcher apps (visible on Android 11-16 via <queries> MAIN/LAUNCHER)
        try {
            val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val activities = pm.queryIntentActivities(mainIntent, 0)
            val seenPkgs = HashSet<String>()
            for (ri in activities) {
                val ai = ri.activityInfo?.applicationInfo ?: continue
                val pkg = ai.packageName ?: continue
                if (pkg == selfPkg || !seenPkgs.add(pkg)) continue
                if (excludedAutoSet.contains(pkg)) continue

                val isPureSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                val label = try { ai.loadLabel(pm)?.toString().orEmpty() } catch (_: Exception) { "" }

                if (isAutoDetectedIranOrBankingApp(pkg, label, isPureSystem)) {
                    result.add(pkg)
                }
            }
        } catch (_: Exception) {
        }

        // Also probe known exact banking/PSP packages directly in case any helper app lacks a launcher icon
        for (knownPkg in KNOWN_EXACT_IRAN_BANK_PACKAGES) {
            if (knownPkg == selfPkg || excludedAutoSet.contains(knownPkg) || result.contains(knownPkg)) continue
            try {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(knownPkg, 0)
                result.add(knownPkg)
            } catch (_: Exception) {
            }
        }

        return result
    }

    /**
     * Lists installed launcher apps sorted with bypassed & Iranian/banking apps first for the Settings Per-App Picker UI.
     */
    fun listInstalledAppsForPicker(context: Context, settings: AppSettings): List<BypassAppEntry> {
        val selfPkg = context.packageName
        val pm = context.packageManager
        val customSet = parseCsvSet(settings.customBypassPackages)
        val excludedAutoSet = parseCsvSet(settings.excludedAutoBypassPackages)
        val entries = ArrayList<BypassAppEntry>()
        val seen = HashSet<String>()

        try {
            val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val activities = pm.queryIntentActivities(mainIntent, 0)
            for (ri in activities) {
                val ai = ri.activityInfo?.applicationInfo ?: continue
                val pkg = ai.packageName ?: continue
                if (pkg == selfPkg || !seen.add(pkg)) continue

                val isPureSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                val label = try { ai.loadLabel(pm)?.toString().orEmpty() } catch (_: Exception) { pkg }
                val isAuto = isAutoDetectedIranOrBankingApp(pkg, label, isPureSystem)
                val isBypassed = customSet.contains(pkg) || (settings.bypassIran && isAuto && !excludedAutoSet.contains(pkg))

                // Skip pure AOSP system utilities unless auto-matched or custom-selected so the picker stays clean
                if (isPureSystem && !isAuto && !isBypassed &&
                    (pkg.startsWith("com.android.") || pkg == "android")
                ) {
                    continue
                }

                entries.add(
                    BypassAppEntry(
                        packageName = pkg,
                        label = label.ifBlank { pkg },
                        isAutoIranOrBank = isAuto,
                        isBypassed = isBypassed
                    )
                )
            }
        } catch (_: Exception) {
        }

        return entries.sortedWith(
            compareByDescending<BypassAppEntry> { it.isBypassed }
                .thenByDescending { it.isAutoIranOrBank }
                .thenBy { it.label.lowercase() }
        )
    }
}
