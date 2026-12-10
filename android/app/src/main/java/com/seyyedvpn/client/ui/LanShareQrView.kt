package com.seyyedvpn.client.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object LanShareNetworkHelper {
    data class LanIpCandidate(val ip: String, val label: String, val priority: Int)

    fun detectLanAddresses(isFa: Boolean): Pair<LanIpCandidate, List<LanIpCandidate>> {
        val list = mutableListOf<LanIpCandidate>()
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val ni = ifaces.nextElement() ?: continue
                if (!ni.isUp || ni.isLoopback) continue
                val n = (ni.name ?: "").lowercase()
                if (n.startsWith("tun") || n.startsWith("xray") || n.startsWith("ppp") ||
                    n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("dummy") ||
                    n.startsWith("p2p") || n.startsWith("epdg") || n.startsWith("clata")
                ) {
                    continue
                }

                val addrs = ni.inetAddresses
                while (addrs != null && addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    if (ip.startsWith("127.") || ip.startsWith("169.254.") || ip.startsWith("10.10.14.")) continue

                    val isHotspotIface = n.startsWith("ap") || n.startsWith("swlan") || n == "wlan1" ||
                        n == "wlan2" || n.contains("softap") || ip.startsWith("192.168.43.") ||
                        ip.startsWith("192.168.49.")
                    val isUsbTether = n.startsWith("rndis") || n.startsWith("usb") || n.startsWith("ncm")
                    val isWifi = n.startsWith("wlan")
                    val isEth = n.startsWith("eth")

                    val (prio, tag) = when {
                        isHotspotIface -> 100 to (if (isFa) "هات‌اسپات گوشی" else "Phone Hotspot")
                        isWifi -> 95 to (if (isFa) "وای‌فای (Wi-Fi)" else "Wi-Fi LAN")
                        isUsbTether -> 88 to (if (isFa) "اشتراک USB" else "USB Tethering")
                        isEth -> 85 to "Ethernet LAN"
                        else -> 65 to n.uppercase()
                    }
                    if (list.none { it.ip == ip }) {
                        list.add(LanIpCandidate(ip, tag, prio))
                    }
                }
            }
        } catch (_: Exception) {
        }

        val sorted = list.sortedByDescending { it.priority }
        if (sorted.isEmpty()) {
            val fb = LanIpCandidate(
                ip = "192.168.43.1",
                label = if (isFa) "وای‌فای یا هات‌اسپات را روشن کنید" else "Turn on Wi-Fi or Hotspot",
                priority = 0
            )
            return fb to listOf(fb)
        }
        return sorted.first() to sorted
    }
}

object QrCodeMatrixEncoder {
    private data class VerInfo(val totalCodewords: Int, val eccPerBlock: Int, val numBlocks: Int)

    private val VERSION_TABLE_L = arrayOf(
        VerInfo(0, 0, 0),
        VerInfo(26, 7, 1),
        VerInfo(44, 10, 1),
        VerInfo(70, 15, 1),
        VerInfo(100, 20, 1),
        VerInfo(134, 26, 1),
        VerInfo(172, 18, 2)
    )

    fun encode(text: String): Array<BooleanArray> {
        val rawBytes = (text.ifBlank { "http://192.168.43.1:10809" }).toByteArray(Charsets.UTF_8)
        val payload = if (rawBytes.size > 134) rawBytes.copyOf(134) else rawBytes

        var ver = 1
        while (ver < 6) {
            val vt = VERSION_TABLE_L[ver]
            val cap = vt.totalCodewords - vt.eccPerBlock * vt.numBlocks
            if (payload.size + 2 <= cap) break
            ver++
        }

        val info = VERSION_TABLE_L[ver]
        val totalDataBytes = info.totalCodewords - info.eccPerBlock * info.numBlocks

        val bits = ArrayList<Boolean>(totalDataBytes * 8)
        fun appendBits(v: Int, len: Int) {
            for (i in (len - 1) downTo 0) {
                bits.add(((v ushr i) and 1) != 0)
            }
        }

        appendBits(0b0100, 4)
        appendBits(payload.size, 8)
        for (b in payload) appendBits(b.toInt() and 0xFF, 8)

        val capBits = totalDataBytes * 8
        appendBits(0, min(4, capBits - bits.size))
        while (bits.size % 8 != 0) bits.add(false)

        val dataBytes = ByteArray(totalDataBytes)
        val usedBytes = bits.size / 8
        for (i in 0 until usedBytes) {
            var v = 0
            for (bit in 0 until 8) {
                v = (v shl 1) or (if (bits[i * 8 + bit]) 1 else 0)
            }
            dataBytes[i] = v.toByte()
        }
        var padIdx = 0
        for (i in usedBytes until totalDataBytes) {
            dataBytes[i] = (if (padIdx % 2 == 0) 0xEC else 0x11).toByte()
            padIdx++
        }

        val dataPerBlock = totalDataBytes / info.numBlocks
        val gen = rsComputeGenerator(info.eccPerBlock)
        val dataBlocks = Array(info.numBlocks) { b ->
            dataBytes.copyOfRange(b * dataPerBlock, (b + 1) * dataPerBlock)
        }
        val eccBlocks = Array(info.numBlocks) { b ->
            rsComputeRemainder(dataBlocks[b], gen)
        }

        val finalCodewords = ByteArray(info.totalCodewords)
        var outPos = 0
        for (i in 0 until dataPerBlock) {
            for (b in 0 until info.numBlocks) {
                finalCodewords[outPos++] = dataBlocks[b][i]
            }
        }
        for (i in 0 until info.eccPerBlock) {
            for (b in 0 until info.numBlocks) {
                finalCodewords[outPos++] = eccBlocks[b][i]
            }
        }

        val size = 17 + 4 * ver
        val baseModules = Array(size) { BooleanArray(size) }
        val isFunction = Array(size) { BooleanArray(size) }

        drawFinder(baseModules, isFunction, 0, 0)
        drawFinder(baseModules, isFunction, 0, size - 7)
        drawFinder(baseModules, isFunction, size - 7, 0)

        for (i in 8 until (size - 8)) {
            val dark = (i % 2 == 0)
            baseModules[6][i] = dark
            isFunction[6][i] = true
            baseModules[i][6] = dark
            isFunction[i][6] = true
        }
        if (ver >= 2) {
            drawAlignment(baseModules, isFunction, size - 7, size - 7)
        }

        baseModules[size - 8][8] = true
        isFunction[size - 8][8] = true
        for (i in 0..8) {
            isFunction[8][i] = true
            isFunction[i][8] = true
        }
        for (i in 0 until 8) isFunction[8][size - 1 - i] = true
        for (i in 0 until 7) isFunction[size - 1 - i][8] = true

        var bitIdx = 0
        val totalBits = finalCodewords.size * 8
        var upward = true
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                val r = if (upward) (size - 1 - vert) else vert
                for (j in 0..1) {
                    val c = right - j
                    if (isFunction[r][c]) continue
                    var dark = false
                    if (bitIdx < totalBits) {
                        val cw = finalCodewords[bitIdx ushr 3].toInt() and 0xFF
                        dark = ((cw ushr (7 - (bitIdx and 7))) and 1) != 0
                        bitIdx++
                    }
                    baseModules[r][c] = dark
                }
            }
            upward = !upward
            right -= 2
        }

        var bestGrid: Array<BooleanArray>? = null
        var bestPenalty = Int.MAX_VALUE
        for (mask in 0..7) {
            val candidate = Array(size) { r -> baseModules[r].clone() }
            applyMask(candidate, isFunction, mask)
            drawFormatBits(candidate, mask)
            val pen = computePenalty(candidate)
            if (pen < bestPenalty) {
                bestPenalty = pen
                bestGrid = candidate
            }
        }
        return bestGrid!!
    }

    private fun drawFinder(mod: Array<BooleanArray>, fn: Array<BooleanArray>, topR: Int, leftC: Int) {
        val size = mod.size
        for (dr in -1..7) {
            val r = topR + dr
            if (r !in 0 until size) continue
            for (dc in -1..7) {
                val c = leftC + dc
                if (c !in 0 until size) continue
                val dark = dr in 0..6 && dc in 0..6 &&
                    (dr == 0 || dr == 6 || dc == 0 || dc == 6 || (dr in 2..4 && dc in 2..4))
                mod[r][c] = dark
                fn[r][c] = true
            }
        }
    }

    private fun drawAlignment(mod: Array<BooleanArray>, fn: Array<BooleanArray>, cr: Int, cc: Int) {
        for (dr in -2..2) {
            for (dc in -2..2) {
                mod[cr + dr][cc + dc] = max(abs(dr), abs(dc)) != 1
                fn[cr + dr][cc + dc] = true
            }
        }
    }

    private fun applyMask(mod: Array<BooleanArray>, fn: Array<BooleanArray>, mask: Int) {
        val size = mod.size
        for (r in 0 until size) {
            for (c in 0 until size) {
                if (fn[r][c]) continue
                val inv = when (mask) {
                    0 -> (r + c) % 2 == 0
                    1 -> r % 2 == 0
                    2 -> c % 3 == 0
                    3 -> (r + c) % 3 == 0
                    4 -> ((r / 2) + (c / 3)) % 2 == 0
                    5 -> ((r * c) % 2) + ((r * c) % 3) == 0
                    6 -> (((r * c) % 2) + ((r * c) % 3)) % 2 == 0
                    else -> (((r + c) % 2) + ((r * c) % 3)) % 2 == 0
                }
                if (inv) mod[r][c] = !mod[r][c]
            }
        }
    }

    private fun drawFormatBits(mod: Array<BooleanArray>, mask: Int) {
        val size = mod.size
        val data = (0b01 shl 3) or mask
        var rem = data shl 10
        for (i in 14 downTo 10) {
            if (((rem ushr i) and 1) != 0) {
                rem = rem xor (0x537 shl (i - 10))
            }
        }
        val bits = ((data shl 10) or rem) xor 0x5412
        fun bit(idx: Int) = ((bits ushr idx) and 1) != 0

        for (i in 0..5) mod[i][8] = bit(i)
        mod[7][8] = bit(6)
        mod[8][8] = bit(7)
        mod[8][7] = bit(8)
        for (i in 9 until 15) mod[8][14 - i] = bit(i)

        for (i in 0 until 8) mod[8][size - 1 - i] = bit(i)
        for (i in 8 until 15) mod[size - 15 + i][8] = bit(i)
    }

    private fun computePenalty(mod: Array<BooleanArray>): Int {
        val size = mod.size
        var pen = 0
        for (r in 0 until size) {
            var run = 1
            for (c in 1 until size) {
                if (mod[r][c] == mod[r][c - 1]) {
                    run++
                    if (run == 5) pen += 3 else if (run > 5) pen += 1
                } else run = 1
            }
        }
        for (c in 0 until size) {
            var run = 1
            for (r in 1 until size) {
                if (mod[r][c] == mod[r - 1][c]) {
                    run++
                    if (run == 5) pen += 3 else if (run > 5) pen += 1
                } else run = 1
            }
        }
        for (r in 0 until size - 1) {
            for (c in 0 until size - 1) {
                val v = mod[r][c]
                if (mod[r][c + 1] == v && mod[r + 1][c] == v && mod[r + 1][c + 1] == v) pen += 3
            }
        }
        return pen
    }

    private fun gfMul(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr i) and 1) * x)
        }
        return z and 0xFF
    }

    private fun rsComputeGenerator(degree: Int): ByteArray {
        val res = IntArray(degree)
        res[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            for (j in 0 until degree) {
                res[j] = gfMul(res[j], root)
                if (j + 1 < degree) res[j] = res[j] xor res[j + 1]
            }
            root = gfMul(root, 0x02)
        }
        return ByteArray(degree) { res[it].toByte() }
    }

    private fun rsComputeRemainder(data: ByteArray, gen: ByteArray): ByteArray {
        val res = IntArray(gen.size)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor res[0]
            System.arraycopy(res, 1, res, 0, res.size - 1)
            res[res.size - 1] = 0
            for (i in gen.indices) {
                res[i] = res[i] xor gfMul(gen[i].toInt() and 0xFF, factor)
            }
        }
        return ByteArray(gen.size) { res[it].toByte() }
    }
}

class LanShareQrView(context: Context) : View(context) {
    private var matrix: Array<BooleanArray> = QrCodeMatrixEncoder.encode("http://192.168.43.1:10809")

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val modulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        style = Paint.Style.FILL
    }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#312E81")
        style = Paint.Style.FILL
    }
    private val cardRect = RectF()

    fun setQrContent(text: String) {
        matrix = QrCodeMatrixEncoder.encode(text)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        val side = min(w, h)
        val left0 = (w - side) * 0.5f
        val top0 = (h - side) * 0.5f
        val cornerR = side * 0.08f
        cardRect.set(left0, top0, left0 + side, top0 + side)
        canvas.drawRoundRect(cardRect, cornerR, cornerR, bgPaint)

        val n = matrix.size
        val quiet = 2.8f
        val cell = side / (n + quiet * 2f)
        val ox = left0 + quiet * cell
        val oy = top0 + quiet * cell

        for (r in 0 until n) {
            val row = matrix[r]
            for (c in 0 until n) {
                if (!row[c]) continue
                val isEye = (r in 2..4 && c in 2..4) ||
                    (r in 2..4 && c in (n - 5)..(n - 3)) ||
                    (r in (n - 5)..(n - 3) && c in 2..4)
                val x = ox + c * cell
                val y = oy + r * cell
                // Slight 0.35px overlap avoids hairline subpixel gaps on high-DPI AMOLED screens
                canvas.drawRect(x, y, x + cell + 0.35f, y + cell + 0.35f, if (isEye) eyePaint else modulePaint)
            }
        }
    }
}

class LanShareVectorIconView(
    context: Context,
    private val kind: String,
    initialColor: Int
) : View(context) {

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = initialColor
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = initialColor
    }
    private val workPath = android.graphics.Path()
    private val workRect = RectF()

    fun setTint(newColor: Int) {
        if (strokePaint.color != newColor) {
            strokePaint.color = newColor
            fillPaint.color = newColor
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 2f || h <= 2f) return
        val s = min(w, h)
        val ox = (w - s) * 0.5f
        val oy = (h - s) * 0.5f
        fun px(v: Float) = ox + (v / 24f) * s
        fun py(v: Float) = oy + (v / 24f) * s

        strokePaint.strokeWidth = max(1.6f, s * 0.105f)
        workPath.reset()

        when (kind) {
            "wifi" -> {
                workRect.set(px(2.2f), py(5.2f), px(21.8f), py(24.8f))
                canvas.drawArc(workRect, -135f, 90f, false, strokePaint)
                workRect.set(px(5.6f), py(9.2f), px(18.4f), py(22.0f))
                canvas.drawArc(workRect, -135f, 90f, false, strokePaint)
                workRect.set(px(9.0f), py(13.2f), px(15.0f), py(19.2f))
                canvas.drawArc(workRect, -135f, 90f, false, strokePaint)
                canvas.drawCircle(px(12f), py(18.5f), s * 0.068f, fillPaint)
            }
            "copy" -> {
                workRect.set(px(8.5f), py(8.5f), px(20f), py(20f))
                canvas.drawRoundRect(workRect, s * 0.10f, s * 0.10f, strokePaint)
                workPath.moveTo(px(5.5f), py(15.2f))
                workPath.lineTo(px(4.5f), py(15.2f))
                workPath.quadTo(px(3.5f), py(15.2f), px(3.5f), py(14.0f))
                workPath.lineTo(px(3.5f), py(5.0f))
                workPath.quadTo(px(3.5f), py(3.8f), px(4.7f), py(3.8f))
                workPath.lineTo(px(13.8f), py(3.8f))
                workPath.quadTo(px(15.0f), py(3.8f), px(15.0f), py(5.0f))
                workPath.lineTo(px(15.0f), py(5.8f))
                canvas.drawPath(workPath, strokePaint)
            }
            "console" -> {
                workRect.set(px(2.5f), py(6.5f), px(21.5f), py(17.5f))
                canvas.drawRoundRect(workRect, s * 0.22f, s * 0.22f, strokePaint)
                canvas.drawLine(px(6.5f), py(12f), px(10.1f), py(12f), strokePaint)
                canvas.drawLine(px(8.3f), py(10.2f), px(8.3f), py(13.8f), strokePaint)
                canvas.drawCircle(px(15.2f), py(13.2f), s * 0.055f, fillPaint)
                canvas.drawCircle(px(17.7f), py(10.8f), s * 0.055f, fillPaint)
            }
            "phone" -> {
                workRect.set(px(6.2f), py(2.8f), px(17.8f), py(21.2f))
                canvas.drawRoundRect(workRect, s * 0.11f, s * 0.11f, strokePaint)
                canvas.drawLine(px(10.4f), py(17.8f), px(13.6f), py(17.8f), strokePaint)
            }
            "telegram" -> {
                workPath.moveTo(px(21f), py(3.5f))
                workPath.lineTo(px(3f), py(10.8f))
                workPath.lineTo(px(10.2f), py(13.6f))
                workPath.lineTo(px(13.2f), py(20.6f))
                workPath.close()
                canvas.drawPath(workPath, strokePaint)
                canvas.drawLine(px(21f), py(3.5f), px(10.2f), py(13.6f), strokePaint)
            }
            else -> {
                // "tv"
                workRect.set(px(2.8f), py(4.2f), px(21.2f), py(16.6f))
                canvas.drawRoundRect(workRect, s * 0.09f, s * 0.09f, strokePaint)
                canvas.drawLine(px(8f), py(20f), px(16f), py(20f), strokePaint)
                canvas.drawLine(px(12f), py(16.6f), px(12f), py(20f), strokePaint)
            }
        }
    }
}
