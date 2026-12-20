package com.seyyedvpn.client

import android.graphics.Color

/**
 * Runtime palette remapper for the 4 Seyyed visual styles.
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

    fun map(hex: String): String {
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
