package com.seyyedvpn.client.core

import android.content.Context
import com.seyyedvpn.client.model.ServerProfile
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class TimeTrafficBucket(
    var downloadBytes: Long = 0L,
    var uploadBytes: Long = 0L,
    var activeSeconds: Long = 0L,
    var sessionCount: Int = 0,
    var peakDownBps: Long = 0L,
    var peakUpBps: Long = 0L
)

data class LinkUsageRecord(
    var linkKey: String = "",
    var displayName: String = "Server",
    var customNameFa: String = "",
    var customNameEn: String = "",
    var countryCode: String = "GL",
    var protocol: String = "vless",
    var groupName: String = "SeyyedVPN",
    var downloadBytes: Long = 0L,
    var uploadBytes: Long = 0L,
    var warpBytes: Long = 0L,
    var connectedSeconds: Long = 0L,
    var sessionCount: Int = 0,
    var peakDownBps: Long = 0L,
    var peakUpBps: Long = 0L,
    var lastUsedUnix: Long = 0L
) {
    val totalBytes: Long get() = downloadBytes + uploadBytes
}

data class ChartTimePoint(
    val axisLabel: String,
    val tooltipTitle: String,
    val downloadBytes: Long,
    val uploadBytes: Long,
    val activeSeconds: Long
) {
    val totalBytes: Long get() = downloadBytes + uploadBytes
}

data class RankedLinkUsageItem(
    val rank: Int,
    val linkKey: String,
    val name: String,
    val countryCode: String,
    val protocolBadge: String,
    val downloadBytes: Long,
    val uploadBytes: Long,
    val warpBytes: Long,
    val sharePercent: Double,
    val connectedSeconds: Long,
    val sessionCount: Int,
    val peakDownBps: Long,
    val colorHex: String
) {
    val totalBytes: Long get() = downloadBytes + uploadBytes
}

data class UsageSummarySnapshot(
    val totalDown: Long,
    val totalUp: Long,
    val todayDown: Long,
    val todayUp: Long,
    val avgDailyBytes: Long,
    val totalSeconds: Long,
    val totalSessions: Int,
    val peakDownBps: Long,
    val peakUpBps: Long,
    val liveSparkline: LongArray
)

/**
 * Persistent, zero-leakage traffic telemetry & per-link consumption engine for Android,
 * matching Windows UsageAnalyticsService 1-to-1.
 */
object UsageAnalyticsManager {

    val VIBE_PALETTE = arrayOf(
        "#FFA640", // --chart-1 (Warm Amber-Orange Brand)
        "#4895EF", // --chart-2 (Sky Blue)
        "#2ACC8A", // --chart-3 (Emerald Mint)
        "#F14D4C", // --chart-4 (Coral Red)
        "#A855F7", // --chart-5 (Violet)
        "#38BDF8", // --chart-6 (Cyan)
        "#7C828D"  // --chart-7 (Neutral Slate / "سایر")
    )

    private val JALALI_MONTHS_FA = arrayOf(
        "", "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
        "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند"
    )

    private val lock = Any()
    private var initialized = false
    private var storeFile: File? = null

    private var totalDownloadBytes = 0L
    private var totalUploadBytes = 0L
    private var totalActiveSeconds = 0L
    private var totalSessions = 0
    private var peakDownloadBps = 0L
    private var peakUploadBps = 0L
    private var firstRecordedUnix = 0L

    private val hourlyBuckets = HashMap<String, TimeTrafficBucket>()
    private val dailyBuckets = HashMap<String, TimeTrafficBucket>()
    private val linkRecords = HashMap<String, LinkUsageRecord>()
    private val liveWindow = ArrayDeque<Long>(44)

    private var dirty = false
    private var lastFlushedMs = 0L

    fun ensureInitialized(context: Context) {
        synchronized(lock) {
            if (initialized && storeFile != null) return
            storeFile = File(context.applicationContext.filesDir, "usage_analytics_v1.json")
            if (liveWindow.isEmpty()) {
                repeat(40) { liveWindow.addLast(0L) }
            }
            loadLocked()
            initialized = true
        }
    }

    fun computeStableLinkKey(p: ServerProfile): String {
        val raw = if (p.address.isBlank()) {
            p.id
        } else {
            "${p.protocol.trim().lowercase()}|${p.address.trim().lowercase()}|${p.port}|${p.uuidOrPassword.trim()}"
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(("SeyyedVPN_Usage_v1|$raw").toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(16)
        for (i in 0 until 8) {
            sb.append(String.format(Locale.US, "%02x", digest[i].toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun loadLocked() {
        val f = storeFile ?: return
        if (!f.exists()) return
        try {
            val root = JSONObject(f.readText(Charsets.UTF_8))
            totalDownloadBytes = root.optLong("td", 0L)
            totalUploadBytes = root.optLong("tu", 0L)
            totalActiveSeconds = root.optLong("ts", 0L)
            totalSessions = root.optInt("tc", 0)
            peakDownloadBps = root.optLong("pd", 0L)
            peakUploadBps = root.optLong("pu", 0L)
            firstRecordedUnix = root.optLong("fr", 0L)

            hourlyBuckets.clear()
            root.optJSONObject("hr")?.let { hrObj ->
                val keys = hrObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val o = hrObj.optJSONObject(k) ?: continue
                    hourlyBuckets[k] = TimeTrafficBucket(
                        downloadBytes = o.optLong("d", 0L),
                        uploadBytes = o.optLong("u", 0L),
                        activeSeconds = o.optLong("s", 0L),
                        sessionCount = o.optInt("c", 0),
                        peakDownBps = o.optLong("pd", 0L),
                        peakUpBps = o.optLong("pu", 0L)
                    )
                }
            }

            dailyBuckets.clear()
            root.optJSONObject("dy")?.let { dyObj ->
                val keys = dyObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val o = dyObj.optJSONObject(k) ?: continue
                    dailyBuckets[k] = TimeTrafficBucket(
                        downloadBytes = o.optLong("d", 0L),
                        uploadBytes = o.optLong("u", 0L),
                        activeSeconds = o.optLong("s", 0L),
                        sessionCount = o.optInt("c", 0),
                        peakDownBps = o.optLong("pd", 0L),
                        peakUpBps = o.optLong("pu", 0L)
                    )
                }
            }

            linkRecords.clear()
            root.optJSONObject("ln")?.let { lnObj ->
                val keys = lnObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val o = lnObj.optJSONObject(k) ?: continue
                    linkRecords[k] = LinkUsageRecord(
                        linkKey = k,
                        displayName = o.optString("n", "Server"),
                        customNameFa = o.optString("fa", ""),
                        customNameEn = o.optString("en", ""),
                        countryCode = o.optString("cc", "GL"),
                        protocol = o.optString("pr", "vless"),
                        groupName = o.optString("gr", "SeyyedVPN"),
                        downloadBytes = o.optLong("d", 0L),
                        uploadBytes = o.optLong("u", 0L),
                        warpBytes = o.optLong("w", 0L),
                        connectedSeconds = o.optLong("s", 0L),
                        sessionCount = o.optInt("c", 0),
                        peakDownBps = o.optLong("pd", 0L),
                        peakUpBps = o.optLong("pu", 0L),
                        lastUsedUnix = o.optLong("lu", 0L)
                    )
                }
            }
            pruneOldBucketsLocked()
        } catch (_: Exception) {
        }
    }

    private fun pruneOldBucketsLocked() {
        val hrFmt = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US)
        val dyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val nowMs = System.currentTimeMillis()
        val minHr = hrFmt.format(Date(nowMs - 72L * 3600_000L))
        val minDy = dyFmt.format(Date(nowMs - 92L * 86_400_000L))

        hourlyBuckets.keys.filter { it < minHr }.forEach { hourlyBuckets.remove(it) }
        dailyBuckets.keys.filter { it < minDy }.forEach { dailyBuckets.remove(it) }
    }

    private fun getOrCreateLinkLocked(p: ServerProfile): LinkUsageRecord {
        val key = computeStableLinkKey(p)
        val rec = linkRecords.getOrPut(key) { LinkUsageRecord(linkKey = key) }
        if (p.name.isNotBlank()) rec.displayName = p.name
        if (p.customNameFa.isNotBlank()) rec.customNameFa = p.customNameFa
        if (p.customNameEn.isNotBlank()) rec.customNameEn = p.customNameEn
        if (p.countryCode.isNotBlank() && p.countryCode != "GL") rec.countryCode = p.countryCode
        rec.protocol = p.protocol.ifBlank { "vless" }
        rec.groupName = p.groupName.ifBlank { "SeyyedVPN" }
        return rec
    }

    fun recordSessionConnected(context: Context, profile: ServerProfile?) {
        if (profile == null) return
        ensureInitialized(context)
        synchronized(lock) {
            val nowSec = System.currentTimeMillis() / 1000L
            if (firstRecordedUnix <= 0L) firstRecordedUnix = nowSec
            totalSessions++

            val dyKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val dyB = dailyBuckets.getOrPut(dyKey) { TimeTrafficBucket() }
            dyB.sessionCount++

            val rec = getOrCreateLinkLocked(profile)
            rec.sessionCount++
            rec.lastUsedUnix = nowSec
            dirty = true
        }
        flushNow(context)
    }

    fun recordTrafficTick(context: Context, profile: ServerProfile?, upDelta: Long, downDelta: Long, warpActive: Boolean) {
        ensureInitialized(context)
        val up = upDelta.coerceAtLeast(0L)
        val down = downDelta.coerceAtLeast(0L)
        var doFlush = false

        synchronized(lock) {
            val nowMs = System.currentTimeMillis()
            val nowSec = nowMs / 1000L
            if (firstRecordedUnix <= 0L) firstRecordedUnix = nowSec

            totalDownloadBytes += down
            totalUploadBytes += up
            totalActiveSeconds += 1L
            if (down > peakDownloadBps) peakDownloadBps = down
            if (up > peakUploadBps) peakUploadBps = up

            val nowDate = Date(nowMs)
            val hrKey = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US).format(nowDate)
            val hrB = hourlyBuckets.getOrPut(hrKey) { TimeTrafficBucket() }
            hrB.downloadBytes += down
            hrB.uploadBytes += up
            hrB.activeSeconds += 1L
            if (down > hrB.peakDownBps) hrB.peakDownBps = down
            if (up > hrB.peakUpBps) hrB.peakUpBps = up

            val dyKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(nowDate)
            val dyB = dailyBuckets.getOrPut(dyKey) { TimeTrafficBucket() }
            dyB.downloadBytes += down
            dyB.uploadBytes += up
            dyB.activeSeconds += 1L
            if (down > dyB.peakDownBps) dyB.peakDownBps = down
            if (up > dyB.peakUpBps) dyB.peakUpBps = up

            if (profile != null) {
                val rec = getOrCreateLinkLocked(profile)
                rec.downloadBytes += down
                rec.uploadBytes += up
                if (warpActive) rec.warpBytes += (down + up)
                rec.connectedSeconds += 1L
                if (down > rec.peakDownBps) rec.peakDownBps = down
                if (up > rec.peakUpBps) rec.peakUpBps = up
                rec.lastUsedUnix = nowSec
            }

            liveWindow.addLast(down + up)
            while (liveWindow.size > 40) liveWindow.removeFirst()

            dirty = true
            if (nowMs - lastFlushedMs >= 15_000L) {
                lastFlushedMs = nowMs
                doFlush = true
            }
        }

        if (doFlush) {
            flushNow(context)
        }
    }

    fun syncProfilesMetadata(context: Context, profiles: List<ServerProfile>) {
        ensureInitialized(context)
        synchronized(lock) {
            for (p in profiles) {
                val rec = linkRecords[computeStableLinkKey(p)] ?: continue
                if (p.name.isNotBlank()) rec.displayName = p.name
                if (p.customNameFa.isNotBlank()) rec.customNameFa = p.customNameFa
                if (p.customNameEn.isNotBlank()) rec.customNameEn = p.customNameEn
                if (p.countryCode.isNotBlank() && p.countryCode != "GL") rec.countryCode = p.countryCode
            }
        }
    }

    fun flushNow(context: Context) {
        ensureInitialized(context)
        val f = storeFile ?: return
        var payload: String? = null

        synchronized(lock) {
            if (!dirty) return
            pruneOldBucketsLocked()
            val root = JSONObject()
                .put("td", totalDownloadBytes)
                .put("tu", totalUploadBytes)
                .put("ts", totalActiveSeconds)
                .put("tc", totalSessions)
                .put("pd", peakDownloadBps)
                .put("pu", peakUploadBps)
                .put("fr", firstRecordedUnix)

            val hrObj = JSONObject()
            for ((k, b) in hourlyBuckets) {
                hrObj.put(
                    k,
                    JSONObject()
                        .put("d", b.downloadBytes)
                        .put("u", b.uploadBytes)
                        .put("s", b.activeSeconds)
                        .put("c", b.sessionCount)
                        .put("pd", b.peakDownBps)
                        .put("pu", b.peakUpBps)
                )
            }
            root.put("hr", hrObj)

            val dyObj = JSONObject()
            for ((k, b) in dailyBuckets) {
                dyObj.put(
                    k,
                    JSONObject()
                        .put("d", b.downloadBytes)
                        .put("u", b.uploadBytes)
                        .put("s", b.activeSeconds)
                        .put("c", b.sessionCount)
                        .put("pd", b.peakDownBps)
                        .put("pu", b.peakUpBps)
                )
            }
            root.put("dy", dyObj)

            val lnObj = JSONObject()
            for ((k, r) in linkRecords) {
                lnObj.put(
                    k,
                    JSONObject()
                        .put("n", r.displayName)
                        .put("fa", r.customNameFa)
                        .put("en", r.customNameEn)
                        .put("cc", r.countryCode)
                        .put("pr", r.protocol)
                        .put("gr", r.groupName)
                        .put("d", r.downloadBytes)
                        .put("u", r.uploadBytes)
                        .put("w", r.warpBytes)
                        .put("s", r.connectedSeconds)
                        .put("c", r.sessionCount)
                        .put("pd", r.peakDownBps)
                        .put("pu", r.peakUpBps)
                        .put("lu", r.lastUsedUnix)
                )
            }
            root.put("ln", lnObj)

            payload = root.toString()
            dirty = false
            lastFlushedMs = System.currentTimeMillis()
        }

        payload?.let { txt ->
            try {
                val tmp = File(f.parentFile, "${f.name}.tmp")
                tmp.writeText(txt, Charsets.UTF_8)
                if (f.exists()) f.delete()
                tmp.renameTo(f)
            } catch (_: Exception) {
            }
        }
    }

    fun resetAll(context: Context) {
        ensureInitialized(context)
        synchronized(lock) {
            totalDownloadBytes = 0L
            totalUploadBytes = 0L
            totalActiveSeconds = 0L
            totalSessions = 0
            peakDownloadBps = 0L
            peakUploadBps = 0L
            firstRecordedUnix = 0L
            hourlyBuckets.clear()
            dailyBuckets.clear()
            linkRecords.clear()
            liveWindow.clear()
            repeat(40) { liveWindow.addLast(0L) }
            dirty = true
        }
        flushNow(context)
    }

    fun getSummarySnapshot(context: Context): UsageSummarySnapshot {
        ensureInitialized(context)
        synchronized(lock) {
            val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val tb = dailyBuckets[todayKey]
            val tDown = tb?.downloadBytes ?: 0L
            val tUp = tb?.uploadBytes ?: 0L
            val activeDays = dailyBuckets.values.count { (it.downloadBytes + it.uploadBytes) > 0L }.coerceAtLeast(1)
            val totalAll = totalDownloadBytes + totalUploadBytes
            return UsageSummarySnapshot(
                totalDown = totalDownloadBytes,
                totalUp = totalUploadBytes,
                todayDown = tDown,
                todayUp = tUp,
                avgDailyBytes = totalAll / activeDays,
                totalSeconds = totalActiveSeconds,
                totalSessions = totalSessions,
                peakDownBps = peakDownloadBps,
                peakUpBps = peakUploadBps,
                liveSparkline = liveWindow.toLongArray()
            )
        }
    }

    fun getTimeSeriesPoints(context: Context, rangeKey: String, lang: String): List<ChartTimePoint> {
        ensureInitialized(context)
        val fa = lang.equals("fa", true)
        val list = ArrayList<ChartTimePoint>()
        val hrFmt = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US)
        val dyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val enShortFmt = SimpleDateFormat("MMM d", Locale.US)
        val enTipFmt = SimpleDateFormat("EEE, MMM dd", Locale.US)

        synchronized(lock) {
            if (rangeKey.equals("24h", true)) {
                val cal = Calendar.getInstance()
                cal.add(Calendar.HOUR_OF_DAY, -23)
                for (i in 0 until 24) {
                    val dt = cal.time
                    val k = hrFmt.format(dt)
                    val b = hourlyBuckets[k]
                    val hh = String.format(Locale.US, "%02d:00", cal.get(Calendar.HOUR_OF_DAY))
                    val axis = if (fa) toFaDigits(hh) else hh
                    val tip = if (fa) "ساعت ${toFaDigits(hh)} (${formatJalaliDayMonth(cal)})" else "${enShortFmt.format(dt)} • $hh"
                    list.add(
                        ChartTimePoint(
                            axisLabel = axis,
                            tooltipTitle = tip,
                            downloadBytes = b?.downloadBytes ?: 0L,
                            uploadBytes = b?.uploadBytes ?: 0L,
                            activeSeconds = b?.activeSeconds ?: 0L
                        )
                    )
                    cal.add(Calendar.HOUR_OF_DAY, 1)
                }
            } else {
                val days = if (rangeKey.equals("30d", true)) 30 else 7
                val cal = Calendar.getInstance()
                cal.add(Calendar.DAY_OF_YEAR, -(days - 1))
                for (i in 0 until days) {
                    val dt = cal.time
                    val k = dyFmt.format(dt)
                    val b = dailyBuckets[k]
                    val rem = (days - 1) - i
                    val axis = when {
                        days == 7 && rem == 0 -> if (fa) "امروز" else "Today"
                        days == 7 && rem == 1 -> if (fa) "دیروز" else "Yest."
                        else -> if (fa) formatJalaliDayMonth(cal) else enShortFmt.format(dt)
                    }
                    val tip = if (fa) {
                        "${persianWeekday(cal.get(Calendar.DAY_OF_WEEK))} ${formatJalaliDayMonth(cal)}"
                    } else {
                        enTipFmt.format(dt)
                    }
                    list.add(
                        ChartTimePoint(
                            axisLabel = axis,
                            tooltipTitle = tip,
                            downloadBytes = b?.downloadBytes ?: 0L,
                            uploadBytes = b?.uploadBytes ?: 0L,
                            activeSeconds = b?.activeSeconds ?: 0L
                        )
                    )
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                }
            }
        }
        return list
    }

    fun getRankedLinks(context: Context, lang: String, currentProfiles: List<ServerProfile>? = null): List<RankedLinkUsageItem> {
        ensureInitialized(context)
        val fa = lang.equals("fa", true)
        synchronized(lock) {
            val lookup = HashMap<String, ServerProfile>()
            currentProfiles?.forEach { p -> lookup[computeStableLinkKey(p)] = p }

            val sorted = linkRecords.values
                .filter { it.totalBytes > 0L || it.sessionCount > 0 }
                .sortedWith(compareByDescending<LinkUsageRecord> { it.totalBytes }.thenByDescending { it.connectedSeconds })

            val grandTotal = sorted.sumOf { it.totalBytes }.coerceAtLeast(1L)
            return sorted.mapIndexed { idx, r ->
                val live = lookup[r.linkKey]
                var resolvedName = live?.name.orEmpty()
                if (resolvedName.isBlank()) {
                    resolvedName = when {
                        fa && r.customNameFa.isNotBlank() -> r.customNameFa
                        !fa && r.customNameEn.isNotBlank() -> r.customNameEn
                        else -> r.displayName
                    }
                }
                if (resolvedName.isBlank()) resolvedName = if (fa) "سرور" else "Server"

                val cc = if (!live?.countryCode.isNullOrBlank() && live?.countryCode != "GL") live!!.countryCode else r.countryCode
                val pct = if (r.totalBytes > 0L) (r.totalBytes * 100.0 / grandTotal.toDouble()) else 0.0
                val protoBadge = if (r.protocol.equals("shadowsocks", true)) "SS" else r.protocol.uppercase()
                val col = VIBE_PALETTE[idx % (VIBE_PALETTE.size - 1)]

                RankedLinkUsageItem(
                    rank = idx + 1,
                    linkKey = r.linkKey,
                    name = resolvedName,
                    countryCode = cc.ifBlank { "GL" }.uppercase(),
                    protocolBadge = protoBadge,
                    downloadBytes = r.downloadBytes,
                    uploadBytes = r.uploadBytes,
                    warpBytes = r.warpBytes,
                    sharePercent = pct,
                    connectedSeconds = r.connectedSeconds,
                    sessionCount = r.sessionCount,
                    peakDownBps = r.peakDownBps,
                    colorHex = col
                )
            }
        }
    }

    private fun persianWeekday(calDow: Int): String = when (calDow) {
        Calendar.SATURDAY -> "شنبه"
        Calendar.SUNDAY -> "یکشنبه"
        Calendar.MONDAY -> "دوشنبه"
        Calendar.TUESDAY -> "سه‌شنبه"
        Calendar.WEDNESDAY -> "چهارشنبه"
        Calendar.THURSDAY -> "پنجشنبه"
        Calendar.FRIDAY -> "جمعه"
        else -> ""
    }

    /**
     * Exact Gregorian-to-Jalali (Shamsi) conversion algorithm for VibeFarsi Persian chart dates.
     */
    private fun formatJalaliDayMonth(cal: Calendar): String {
        val gy = cal.get(Calendar.YEAR)
        val gm = cal.get(Calendar.MONTH) + 1
        val gd = cal.get(Calendar.DAY_OF_MONTH)
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + (365 * gy) + ((gy2 + 3) / 4) - ((gy2 + 99) / 100) + ((gy2 + 399) / 400) + gd + gdm[gm - 1]
        var jy = -1595 + (33 * (days / 12053))
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        val jm: Int
        val jd: Int
        if (days < 186) {
            jm = 1 + (days / 31)
            jd = 1 + (days % 31)
        } else {
            jm = 7 + ((days - 186) / 30)
            jd = 1 + ((days - 186) % 30)
        }
        val mName = JALALI_MONTHS_FA.getOrElse(jm) { jm.toString() }
        return "${toFaDigits(jd.toString())} $mName"
    }

    fun toFaDigits(input: String): String {
        if (input.isEmpty()) return ""
        val sb = StringBuilder(input.length)
        for (ch in input) {
            sb.append(
                when (ch) {
                    in '0'..'9' -> ('۰'.code + (ch.code - '0'.code)).toChar()
                    '.' -> '٫'
                    '%' -> '٪'
                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    fun formatBytesLocalized(bytes: Long, lang: String, compactAxis: Boolean = false): String {
        val fa = lang.equals("fa", true)
        if (bytes <= 0L) {
            return if (fa) (if (compactAxis) "۰" else "۰ مگابایت") else (if (compactAxis) "0" else "0 MB")
        }
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        val tb = gb * 1024.0

        val numRaw: String
        val unit: String
        when {
            bytes >= tb -> {
                numRaw = String.format(Locale.US, "%.2f", bytes / tb)
                unit = if (fa && !compactAxis) "ترابایت" else "TB"
            }
            bytes >= gb -> {
                numRaw = String.format(Locale.US, if (bytes >= 10 * gb) "%.1f" else "%.2f", bytes / gb)
                unit = if (fa && !compactAxis) "گیگابایت" else "GB"
            }
            bytes >= mb -> {
                numRaw = String.format(Locale.US, if (bytes >= 100 * mb) "%.0f" else "%.1f", bytes / mb)
                unit = if (fa && !compactAxis) "مگابایت" else "MB"
            }
            else -> {
                numRaw = String.format(Locale.US, "%.0f", maxOf(1.0, bytes / kb))
                unit = if (fa && !compactAxis) "کیلوبایت" else "KB"
            }
        }
        val num = if (fa) toFaDigits(numRaw) else numRaw
        return "$num $unit"
    }

    fun formatDurationLocalized(totalSec: Long, lang: String): String {
        val fa = lang.equals("fa", true)
        if (totalSec <= 0L) return if (fa) "۰ دقیقه" else "0m"
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        if (hours > 0L) {
            val h = if (fa) toFaDigits(hours.toString()) else hours.toString()
            val m = if (fa) toFaDigits(mins.toString()) else mins.toString()
            return if (fa) "$h ساعت و $m دقیقه" else "${h}h ${m}m"
        }
        if (mins > 0L) {
            val m = if (fa) toFaDigits(mins.toString()) else mins.toString()
            return if (fa) "$m دقیقه" else "${m}m"
        }
        val s = if (fa) toFaDigits(totalSec.toString()) else totalSec.toString()
        return if (fa) "$s ثانیه" else "${s}s"
    }

    fun formatPercentLocalized(pct: Double, lang: String): String {
        val raw = String.format(Locale.US, "%.1f%%", pct)
        return if (lang.equals("fa", true)) toFaDigits(raw) else raw
    }
}
