package com.seyyedvpn.client

import android.graphics.Color

/**
 * Runtime palette remapper for the Seyyed visual styles.
 * Every hex literal in the UI code flows through pc()/map(), which hue-shifts the
 * brand colors (violet / emerald / sky / dark-navy surfaces) into the selected style
 * while keeping semantic colors (amber warnings, red errors) and neutrals untouched.
 */
object ThemeRemap {
    @Volatile var style: String = "obsidian"

    fun normalizeKey(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "forest", "spatial", "emerald" -> "forest"
        "gold", "royal" -> "gold"
        "ocean", "chrome", "arctic" -> "ocean"
        "crimson", "ruby", "red" -> "crimson"
        else -> "obsidian"
    }

    private class P(
        val pHue: Float, val sHue: Float, val tHue: Float,
        val pSat: Float, val sSat: Float, val tSat: Float,
        val bgHue: Float, val bgSatMul: Float, val bgSatCap: Float
    )

    private fun params(): P? = when (normalizeKey(style)) {
        "forest" -> P(160f, 161f, 168f, 0.70f, 0.85f, 0.78f, 162f, 0.48f, 0.28f)
        "gold" -> P(42f, 46f, 44f, 1.0f, 0.98f, 0.92f, 38f, 0.65f, 0.40f)
        "ocean" -> P(201f, 194f, 203f, 0.96f, 0.90f, 0.88f, 210f, 0.88f, 0.52f)
        "crimson" -> P(346f, 348f, 352f, 0.90f, 0.88f, 0.84f, 346f, 0.64f, 0.38f)
        else -> null
    }

    fun pc(hex: String): Int = Color.parseColor(map(hex))

    // Map semantic colours and their alpha variants to the same material across screens.
    private val atelier = mapOf(
        "090A12" to "090E19", "090B15" to "090E19", "0C0D18" to "0C1220",
        "0D101C" to "0F1626", "10121F" to "0C1220", "11131F" to "121B2B",
        "131522" to "121B2B", "141624" to "182338", "191B2B" to "202E45",
        "18162C" to "182338", "1D1838" to "21314E", "241B45" to "203657",
        "141626" to "10192B", "1E163A" to "17243B", "1A1E36" to "182338",
        "25283A" to "29354C", "26283B" to "29354C", "252737" to "253047",
        "312B54" to "394967", "2E3147" to "475671", "212638" to "2C394F",
        "F6F6FF" to "F3F7FF", "F5F4FA" to "F3F7FF", "AEB3CC" to "C1CDE1",
        "A5A4B8" to "C1CDE1", "858AA4" to "99AAC6", "74778C" to "99AAC6",
        "F4F5FA" to "F4F7FC", "F6F7FB" to "F4F7FC", "ECEFF6" to "E9EFF8",
        "ECEEF6" to "E9EFF8", "DCE0EC" to "D7DFEE", "E2E4F0" to "D7DFEE",
        "F2EFFD" to "EDF2FA", "EFEAFE" to "DFEBFC", "EDE7FE" to "DCEBFF",
        "EDE9FE" to "DFEBFC", "121324" to "122038", "0F172A" to "122038",
        "64748B" to "50617B", "52556C" to "455670", "7D8198" to "50617B",
        "7B3FF2" to "305391", "6D28D9" to "305391", "5B21B6" to "23467E",
        "8147F5" to "9DBFFF", "A47AFF" to "E3C598", "874CFF" to "729BE4",
        "AE94FF" to "BCD4FF", "8B5CFF" to "9DBFFF", "A78BFA" to "BCD4FF",
        "818CF8" to "9DBFFF", "A5B4FC" to "BCD4FF", "C4B5FD" to "D1E2FF",
        "4FE4BD" to "5CEBCD", "36E69A" to "5CEBCD", "4CD08A" to "5CEBCD",
        "3B5BFF" to "365D9E", "6D4AFF" to "305391", "8B5CF6" to "2E528F",
        "A06AFF" to "4268A2", "7942F4" to "305391", "5025BE" to "26487E",
        "9661FF" to "4268A2", "5B2BD6" to "26487E", "7C3AED" to "365996",
        "070815" to "090E19", "0E0D26" to "090E19", "06151C" to "090E19",
        "10152B" to "182338", "171C36" to "202E45", "11162C" to "121B2B",
        "263056" to "31405A", "232B4D" to "31405A", "333D6B" to "394967",
        "311B6E" to "21314D", "1A1744" to "1A2944", "0C383A" to "122038",
        "6D56C9" to "6787BE", "A855F7" to "698FCE", "4F46E5" to "345691",
        "19204A" to "202C40", "192052" to "142134", "2B1858" to "101C2F",
        "F4F6FF" to "F4F7FC", "EBF3FF" to "F4F7FC", "2ACC8A" to "64D8C6",
        "4895EF" to "9CAEFE", "FF9E2C" to "BCD4FF", "FFA640" to "9DBFFF", "FF8A00" to "9DBFFF"
    )

    fun map(hex: String): String {
        if (style == "obsidian" && hex.startsWith("#") && (hex.length == 7 || hex.length == 9)) {
            val value = atelier[hex.takeLast(6).uppercase()] ?: return hex
            return hex.dropLast(6) + value
        }
        val p = params() ?: return hex
        if (!hex.startsWith("#")) return hex
        val len = hex.length
        if (len != 7 && len != 9) return hex
        val body = try { hex.substring(1).toLong(16) } catch (e: Exception) { return hex }
        val alpha = if (len == 9) ((body shr 24) and 0xFF).toInt() else -1
        val r = ((body shr 16) and 0xFF).toInt() / 255f
        val g = ((body shr 8) and 0xFF).toInt() / 255f
        val b = (body and 0xFF).toInt() / 255f

        val mx = maxOf(r, maxOf(g, b))
        val mn = minOf(r, minOf(g, b))
        val l = (mx + mn) / 2f
        val d = mx - mn
        var s = 0f
        var h = 0f
        if (d > 0.0001f) {
            s = d / (1f - Math.abs(2f * l - 1f))
            h = when (mx) {
                r -> 60f * (((g - b) / d) % 6f)
                g -> 60f * (((b - r) / d) + 2f)
                else -> 60f * (((r - g) / d) + 4f)
            }
            if (h < 0f) h += 360f
        }
        if (s < 0.10f) return hex // neutral greys / white / black

        var nh = h
        var ns = s
        val isDarkSurface = l < 0.27f && h in 190f..300f
        when {
            isDarkSurface -> { nh = p.bgHue; ns = minOf(s * p.bgSatMul, p.bgSatCap) }
            h in 130f..180f -> { nh = p.sHue; ns = (s * p.sSat).coerceIn(0f, 1f) }
            h in 181f..222f -> { nh = p.tHue; ns = (s * p.tSat).coerceIn(0f, 1f) }
            h in 223f..312f -> { nh = p.pHue; ns = (s * p.pSat).coerceIn(0f, 1f) }
            else -> return hex // amber / red / orange stay semantic
        }

        val c = (1f - Math.abs(2f * l - 1f)) * ns
        val hp = nh / 60f
        val x = c * (1f - Math.abs(hp % 2f - 1f))
        var r1 = 0f; var g1 = 0f; var b1 = 0f
        when {
            hp < 1f -> { r1 = c; g1 = x }
            hp < 2f -> { r1 = x; g1 = c }
            hp < 3f -> { g1 = c; b1 = x }
            hp < 4f -> { g1 = x; b1 = c }
            hp < 5f -> { r1 = x; b1 = c }
            else -> { r1 = c; b1 = x }
        }
        val m = l - c / 2f
        val rr = ((r1 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        val gg = ((g1 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        val bb = ((b1 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return if (alpha >= 0) String.format("#%02X%02X%02X%02X", alpha, rr, gg, bb)
        else String.format("#%02X%02X%02X", rr, gg, bb)
    }
}
