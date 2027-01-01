package com.seyyedvpn.client.core

import com.seyyedvpn.client.model.ServerProfile
import java.text.Normalizer

object CountryDetector {

    private val dummyInfoKeywords = listOf(
        "notice", "balance", "expire", "traffic", "remaining", "data limit", "subscription",
        "حجم", "ترافیک", "انقضا", "مانده", "باقی مانده", "باقی‌مانده", "آپدیت", "اطلاعیه", "پشتیبانی", "تلگرام", "کانال"
    )

    private val keywordMap = listOf(
        "germany" to "DE", "frankfurt" to "DE", "falkenstein" to "DE", "nuremberg" to "DE", "berlin" to "DE", "munich" to "DE", "آلمان" to "DE", "المان" to "DE",
        "netherlands" to "NL", "holland" to "NL", "amsterdam" to "NL", "rotterdam" to "NL", "هلند" to "NL",
        "finland" to "FI", "helsinki" to "FI", "فنلاند" to "FI",
        "united states" to "US", "usa" to "US", "america" to "US", "new york" to "US", "los angeles" to "US", "dallas" to "US", "chicago" to "US", "miami" to "US", "آمریکا" to "US", "امریکا" to "US",
        "united kingdom" to "GB", "england" to "GB", "britain" to "GB", "london" to "GB", "manchester" to "GB", "انگلیس" to "GB", "انگلستان" to "GB", "بریتانیا" to "GB",
        "france" to "FR", "paris" to "FR", "marseille" to "FR", "فرانسه" to "FR",
        "turkey" to "TR", "turkiye" to "TR", "istanbul" to "TR", "ankara" to "TR", "izmir" to "TR", "ترکیه" to "TR",
        "spain" to "ES", "madrid" to "ES", "barcelona" to "ES", "اسپانیا" to "ES",
        "sweden" to "SE", "stockholm" to "SE", "سوئد" to "SE",
        "switzerland" to "CH", "zurich" to "CH", "geneva" to "CH", "سوئیس" to "CH",
        "uae" to "AE", "emirates" to "AE", "dubai" to "AE", "امارات" to "AE", "دبی" to "AE",
        "singapore" to "SG", "سنگاپور" to "SG",
        "japan" to "JP", "tokyo" to "JP", "osaka" to "JP", "ژاپن" to "JP",
        "canada" to "CA", "toronto" to "CA", "montreal" to "CA", "vancouver" to "CA", "کانادا" to "CA",
        "austria" to "AT", "vienna" to "AT", "اتریش" to "AT",
        "poland" to "PL", "warsaw" to "PL", "لهستان" to "PL",
        "russia" to "RU", "moscow" to "RU", "روسیه" to "RU",
        "italy" to "IT", "milan" to "IT", "rome" to "IT", "ایتالیا" to "IT",
        "hong kong" to "HK", "hongkong" to "HK", "هنگ کنگ" to "HK",
        "korea" to "KR", "seoul" to "KR", "کره" to "KR",
        "australia" to "AU", "sydney" to "AU", "melbourne" to "AU", "استرالیا" to "AU",
        "romania" to "RO", "bucharest" to "RO", "رومانی" to "RO",
        "bulgaria" to "BG", "sofia" to "BG", "بلغارستان" to "BG",
        "india" to "IN", "mumbai" to "IN", "هند" to "IN",
        "estonia" to "EE", "tallinn" to "EE", "استونی" to "EE",
        "latvia" to "LV", "riga" to "LV", "لتونی" to "LV",
        "lithuania" to "LT", "vilnius" to "LT", "لیتوانی" to "LT",
        "norway" to "NO", "oslo" to "NO", "نروژ" to "NO",
        "denmark" to "DK", "copenhagen" to "DK", "دانمارک" to "DK",
        "ireland" to "IE", "dublin" to "IE", "ایرلند" to "IE",
        "belgium" to "BE", "brussels" to "BE", "بلژیک" to "BE",
        "czech" to "CZ", "prague" to "CZ", "چک" to "CZ",
        "ukraine" to "UA", "kyiv" to "UA", "اوکراین" to "UA",
        "hungary" to "HU", "budapest" to "HU", "مجارستان" to "HU",
        "greece" to "GR", "athens" to "GR", "یونان" to "GR",
        "portugal" to "PT", "lisbon" to "PT", "پرتغال" to "PT",
        "brazil" to "BR", "برزیل" to "BR",
        "kazakhstan" to "KZ", "قزاقستان" to "KZ",
        "azerbaijan" to "AZ", "baku" to "AZ", "آذربایجان" to "AZ",
        "armenia" to "AM", "yerevan" to "AM", "ارمنستان" to "AM",
        "iraq" to "IQ", "عراق" to "IQ",
        "qatar" to "QA", "doha" to "QA", "قطر" to "QA",
        "bahrain" to "BH", "بحرین" to "BH",
        "kuwait" to "KW", "کویت" to "KW",
        "oman" to "OM", "عمان" to "OM",
        "saudi" to "SA", "riyadh" to "SA", "عربستان" to "SA",
        "cyprus" to "CY", "قبرس" to "CY",
        "iran" to "IR", "tehran" to "IR", "shiraz" to "IR", "tabriz" to "IR", "mashhad" to "IR", "isfahan" to "IR", "ایران" to "IR"
    )

    private val isoMap = mapOf(
        "IR" to "IR", "IRN" to "IR",
        "TR" to "TR", "TUR" to "TR",
        "DE" to "DE", "GER" to "DE", "DEU" to "DE",
        "NL" to "NL", "NLD" to "NL",
        "FI" to "FI", "FIN" to "FI",
        "US" to "US", "USA" to "US",
        "UK" to "GB", "GB" to "GB", "GBR" to "GB", "ENG" to "GB",
        "FR" to "FR", "FRA" to "FR",
        "ES" to "ES", "ESP" to "ES",
        "SE" to "SE", "SWE" to "SE",
        "CH" to "CH", "CHE" to "CH",
        "AE" to "AE", "ARE" to "AE",
        "SG" to "SG", "SGP" to "SG",
        "JP" to "JP", "JPN" to "JP",
        "CA" to "CA", "CAN" to "CA",
        "AT" to "AT", "AUT" to "AT",
        "PL" to "PL", "POL" to "PL",
        "RU" to "RU", "RUS" to "RU",
        "IT" to "IT", "ITA" to "IT",
        "RO" to "RO", "BG" to "BG", "EE" to "EE", "LV" to "LV", "LT" to "LT",
        "NO" to "NO", "NOR" to "NO", "DK" to "DK", "IE" to "IE", "BE" to "BE",
        "CZ" to "CZ", "HK" to "HK", "KR" to "KR", "AU" to "AU", "AUS" to "AU",
        "UA" to "UA", "HU" to "HU", "GR" to "GR", "PT" to "PT", "BR" to "BR",
        "KZ" to "KZ", "AZ" to "AZ", "AM" to "AM", "IN" to "IN", "IND" to "IN",
        "IQ" to "IQ", "QA" to "QA", "BH" to "BH", "KW" to "KW", "OM" to "OM", "SA" to "SA", "CY" to "CY"
    )

    private val countryNames = mapOf(
        "AL" to ("آلبانی" to "Albania"),
        "DE" to ("آلمان" to "Germany"),
        "NL" to ("هلند" to "Netherlands"),
        "FI" to ("فنلاند" to "Finland"),
        "US" to ("آمریکا" to "United States"),
        "GB" to ("انگلیس" to "United Kingdom"),
        "FR" to ("فرانسه" to "France"),
        "TR" to ("ترکیه" to "Turkey"),
        "ES" to ("اسپانیا" to "Spain"),
        "SE" to ("سوئد" to "Sweden"),
        "CH" to ("سوئیس" to "Switzerland"),
        "AE" to ("امارات" to "United Arab Emirates"),
        "SG" to ("سنگاپور" to "Singapore"),
        "JP" to ("ژاپن" to "Japan"),
        "CA" to ("کانادا" to "Canada"),
        "AT" to ("اتریش" to "Austria"),
        "PL" to ("لهستان" to "Poland"),
        "RU" to ("روسیه" to "Russia"),
        "IT" to ("ایتالیا" to "Italy"),
        "HK" to ("هنگ‌کنگ" to "Hong Kong"),
        "KR" to ("کره جنوبی" to "South Korea"),
        "AU" to ("استرالیا" to "Australia"),
        "RO" to ("رومانی" to "Romania"),
        "BG" to ("بلغارستان" to "Bulgaria"),
        "IN" to ("هند" to "India"),
        "EE" to ("استونی" to "Estonia"),
        "LV" to ("لتونی" to "Latvia"),
        "LT" to ("لیتوانی" to "Lithuania"),
        "NO" to ("نروژ" to "Norway"),
        "DK" to ("دانمارک" to "Denmark"),
        "IE" to ("ایرلند" to "Ireland"),
        "BE" to ("بلژیک" to "Belgium"),
        "CZ" to ("جمهوری چک" to "Czechia"),
        "UA" to ("اوکراین" to "Ukraine"),
        "HU" to ("مجارستان" to "Hungary"),
        "GR" to ("یونان" to "Greece"),
        "PT" to ("پرتغال" to "Portugal"),
        "BR" to ("برزیل" to "Brazil"),
        "KZ" to ("قزاقستان" to "Kazakhstan"),
        "AZ" to ("آذربایجان" to "Azerbaijan"),
        "AM" to ("ارمنستان" to "Armenia"),
        "IQ" to ("عراق" to "Iraq"),
        "QA" to ("قطر" to "Qatar"),
        "BH" to ("بحرین" to "Bahrain"),
        "KW" to ("کویت" to "Kuwait"),
        "OM" to ("عمان" to "Oman"),
        "SA" to ("عربستان" to "Saudi Arabia"),
        "CY" to ("قبرس" to "Cyprus"),
        "IR" to ("ایران" to "Iran"),
        "GL" to ("سرور اختصاصی" to "Global Server")
    )

    private val isoRegex = Regex("""(?:^|[\s\[\(\|\-_])([A-Za-z]{2,3})(?:[\-\s_0-9\]\)\|]|$)""")
    private val userWordRegex = Regex("""(?:^|[^a-z0-9])user(?:[^a-z0-9]|$)""")

    fun isDummyInfoProfile(rawRemark: String, host: String = "", port: Int = 443): Boolean {
        if (host.isNotBlank()) {
            val h = host.trim().lowercase()
            if (h == "127.0.0.1" || h == "0.0.0.0" || h == "localhost" || h == "::1" || port <= 1) return true
        }
        if (rawRemark.isBlank()) return false
        if (rawRemark.contains("🆘") || rawRemark.contains("⏳") || rawRemark.contains("⌛") ||
            rawRemark.contains("✅") || rawRemark.contains("📅") || rawRemark.contains("📢")
        ) return true

        val norm = Normalizer.normalize(rawRemark, Normalizer.Form.NFKD).lowercase()
        if (dummyInfoKeywords.any { norm.contains(it) }) return true
        if (userWordRegex.containsMatchIn(norm)) return true
        return false
    }

    fun detectAndClean(rawRemark: String, host: String): Pair<String, String> {
        var detected = ""
        val sb = StringBuilder()

        var i = 0
        while (i < rawRemark.length) {
            if (i + 3 < rawRemark.length &&
                rawRemark[i] == '\uD83C' && rawRemark[i + 1] in '\uDDE6'..'\uDDFF' &&
                rawRemark[i + 2] == '\uD83C' && rawRemark[i + 3] in '\uDDE6'..'\uDDFF'
            ) {
                val c1 = ('A'.code + (rawRemark[i + 1].code - '\uDDE6'.code)).toChar()
                val c2 = ('A'.code + (rawRemark[i + 3].code - '\uDDE6'.code)).toChar()
                var flagIso = "$c1$c2"
                if (flagIso == "UK") flagIso = "GB"
                if (flagIso != "UN") detected = flagIso
                i += 4
                continue
            }
            sb.append(rawRemark[i])
            i++
        }

        val cleaned = sb.toString().trim(' ', '-', '_', '|', '•')
        val normRemark = Normalizer.normalize(cleaned, Normalizer.Form.NFKD).lowercase()

        // A relay can advertise only its ingress flag alongside a named exit.
        if (detected == "IR") {
            keywordMap.firstOrNull { (word, code) -> code != "IR" && normRemark.contains(word) }
                ?.let { detected = it.second }
        }
        // 1. Check remark keywords FIRST
        if (detected.isEmpty()) {
            for ((kw, code) in keywordMap) {
                if (normRemark.contains(kw)) {
                    detected = code
                    break
                }
            }
        }

        // 2. Check explicit 2- or 3-letter ISO codes in remark
        if (detected.isEmpty()) {
            val normAscii = Normalizer.normalize(cleaned, Normalizer.Form.NFKD)
            for (m in isoRegex.findAll(normAscii)) {
                val tok = m.groupValues[1].uppercase()
                val mapped = isoMap[tok]
                if (mapped != null) {
                    detected = mapped
                    break
                }
            }
        }

        // A CDN or relay address is not evidence of the exit country.
        if (detected.isEmpty()) detected = "GL"
        val codeUpper = detected.uppercase()
        return codeUpper to getCountryName(codeUpper, "en")
    }

    fun getCountryName(code: String, lang: String = "en"): String {
        val pair = countryNames[code.trim().uppercase()] ?: return code.uppercase()
        return if (lang.equals("fa", true)) pair.first else pair.second
    }

    // Subscription info rows can duplicate a named route without carrying its flags.
    fun inheritExitCountries(profiles: List<ServerProfile>) {
        fun route(p: ServerProfile) = listOf(p.subscriptionId,p.protocol,p.address,p.port.toString(),
            p.uuidOrPassword,p.network,p.security,p.hostHeader,p.sni,p.path)
        val named = profiles.filter { it.countryCode.isNotBlank() && it.countryCode != "GL" }
            .groupBy(::route).mapValues { (_,rows) -> rows.map { it.countryCode }.distinct().singleOrNull() }
        for (p in profiles) if (p.countryCode.isBlank() || p.countryCode == "GL") {
            named[route(p)]?.let { p.countryCode = it }
        }
    }

    fun applyCleanCountryNames(profiles: List<ServerProfile>, lang: String) {
        val isFa = lang.equals("fa", true)

        for (p in profiles) {
            if (p.adminCountryCode.isNotBlank()) {
                p.countryCode = p.adminCountryCode.trim().uppercase()
            }
        }

        fun getAdminName(p: ServerProfile): String {
            val primary = if (isFa) p.customNameFa else p.customNameEn
            val secondary = if (isFa) p.customNameEn else p.customNameFa
            return primary.trim().ifBlank { secondary.trim() }
        }

        val totals = mutableMapOf<String, Int>()
        for (p in profiles) {
            if (getAdminName(p).isNotBlank()) continue
            val c = p.countryCode.ifBlank { "GL" }.uppercase()
            totals[c] = (totals[c] ?: 0) + 1
        }
        val seen = mutableMapOf<String, Int>()

        for (p in profiles) {
            val custom = getAdminName(p)
            if (custom.isNotBlank()) {
                p.name = if (isFa) com.seyyedvpn.client.model.UiDigitLocalizer.smartTitleDigits(custom) else custom
                continue
            }
            val c = p.countryCode.ifBlank { "GL" }.uppercase()
            val idx = (seen[c] ?: 0) + 1
            seen[c] = idx
            val baseName = getCountryName(c, lang)
            p.name = if ((totals[c] ?: 1) > 1) {
                val numStr = if (isFa) toPersianDigits(idx) else idx.toString()
                "$baseName $numStr"
            } else {
                baseName
            }
        }
    }

    private fun toPersianDigits(n: Int): String {
        return n.toString().map { ch ->
            if (ch in '0'..'9') ('۰'.code + (ch.code - '0'.code)).toChar() else ch
        }.joinToString("")
    }
}
