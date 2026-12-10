package com.seyyedvpn.client.core

import com.seyyedvpn.client.model.AppSettings
import com.seyyedvpn.client.model.ServerProfile
import com.seyyedvpn.client.model.WarpAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt

enum class AiAccessState {
    IDLE,
    CHECKING,
    OPEN,
    CHALLENGE,
    REJECTED
}

data class AiServiceItemSnapshot(
    val brandId: String,
    val state: AiAccessState,
    val latencyMs: Int,
    val detailFa: String,
    val detailEn: String
)

data class ServerAiScanSummary(
    val profile: ServerProfile,
    val exitIp: String,
    val exitCountry: String,
    val usedWarp: Boolean,
    val openCount: Int,
    val challengeCount: Int,
    val rejectedCount: Int,
    val avgLatencyMs: Int,
    val snapshots: Map<String, AiServiceItemSnapshot>
) {
    val exitMetaLine: String
        get() {
            val cc = if (exitCountry.isBlank()) "" else " ($exitCountry)"
            val w = if (usedWarp) " • ☁ WARP" else ""
            return "$exitIp$cc$w"
        }
}

/**
 * Live AI Platform Compatibility & IP-Rejection Monitoring Engine for Android,
 * matching Windows AiRadarService 1-to-1.
 */
object AiRadarTester {

    private val auditMutex = Mutex()
    private var isolatedController: CoreController? = null

    private val openAiBlocked = setOf("IR", "RU", "CN", "HK", "MO", "KP", "SY", "CU", "BY", "VE")
    private val geminiBlocked = setOf("IR", "RU", "CN", "HK", "MO", "KP", "SY", "CU", "BY")
    private val anthropicBlocked = setOf("IR", "RU", "CN", "HK", "MO", "KP", "SY", "CU", "BY")
    private val grokBlocked = setOf("IR", "KP", "SY", "CU", "RU", "BY")
    private val copilotBlocked = setOf("IR", "RU", "CN", "HK", "MO", "KP", "SY", "CU", "BY")

    private val googleMgUcDbPattern = Pattern.compile("\"MgUcDb\"\\s*:\\s*\"([A-Za-z]{2})\"")
    private val googleLocalePairPattern = Pattern.compile("\"[a-z]{2}_([A-Z]{2})\"\\s*,\\s*\"[A-Za-z0-9_]+\"\\s*:\\s*\"([A-Z]{2})\"")

    private const val CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    val BRAND_CATALOG = listOf(
        Triple("chatgpt", "ChatGPT", "OpenAI"),
        Triple("gemini", "Gemini", "Google AI"),
        Triple("claude", "Claude", "Anthropic"),
        Triple("grok", "Grok", "xAI"),
        Triple("perplexity", "Perplexity", "Perplexity AI"),
        Triple("copilot", "Copilot", "Microsoft AI")
    )

    private fun getOrCreateController(): CoreController {
        var c = isolatedController
        if (c == null) {
            c = Libv2ray.newCoreController(object : CoreCallbackHandler {
                override fun startup(): Long = 0L
                override fun shutdown(): Long = 0L
                override fun onEmitStatus(code: Long, msg: String?): Long = 0L
            })
            isolatedController = c
        }
        return c!!
    }

    suspend fun auditServer(
        profile: ServerProfile,
        settings: AppSettings,
        warpAccount: WarpAccount?,
        testWithWarp: Boolean,
        useActiveConnectedProxy: Boolean,
        onExitIpDetected: (ip: String, cc: String, usedWarp: Boolean) -> Unit,
        onItemUpdated: (AiServiceItemSnapshot) -> Unit
    ): ServerAiScanSummary = auditMutex.withLock {
        withContext(Dispatchers.IO) {
            var ctrl: CoreController? = null
            var proxyPort = 10809

            try {
                var reachable = false
                var exitIp = "---.---.---.---"
                var exitCc = ""
                var warpOn = false

                if (!useActiveConnectedProxy) {
                    val preIp = ResilientDnsHttps.resolveServerBootstrapIp(profile.address)
                    val useWarpHunter = testWithWarp && warpAccount != null && warpAccount.isValid
                    val warpCandidates = if (useWarpHunter) {
                        WarpManager.buildCandidateEndpoints(warpAccount!!, profile, preIp).take(4).ifEmpty {
                            listOf("188.114.98.224" to 500, "188.114.96.192" to 1701, "188.114.97.224" to 854, "162.159.195.1" to 2408)
                        }
                    } else {
                        listOf("" to 0)
                    }

                    var firstAliveEp: Pair<String, Int>? = null
                    var firstAliveTrace: TraceInfo? = null
                    var lastWasAlive = false

                    for ((idx, ep) in warpCandidates.withIndex()) {
                        val (candHost, candPort) = ep
                        val tempHttp = ServerSocket(0).use { it.localPort }
                        val tempSocks = ServerSocket(0).use { it.localPort }
                        proxyPort = tempHttp

                        val cfgJson = if (useWarpHunter) {
                            val tempSettings = settings.copy(warpMode = 2, bypassIran = false)
                            XrayConfigBuilder.buildConfig(
                                profile = profile,
                                settings = tempSettings,
                                includeTun = false,
                                socksPort = tempSocks,
                                httpPort = tempHttp,
                                warpAccount = warpAccount,
                                preResolvedServerIp = preIp,
                                overrideWarpHost = candHost,
                                overrideWarpPort = candPort
                            )
                        } else {
                            XrayConfigBuilder.buildMinimalTestConfig(profile, httpPort = tempHttp)
                        }

                        ctrl = getOrCreateController()
                        try {
                            if (ctrl.isRunning) ctrl.stopLoop()
                        } catch (_: Exception) {}
                        ctrl.startLoop(cfgJson, 0)
                        if (ctrl.isRunning && waitForLocalPort(tempHttp, 1600L)) {
                            if (useWarpHunter) {
                                val (trace, cleanProbe) = coroutineScope {
                                    val tDef = async { probeExitTrace(proxyPort) }
                                    val cDef = async { WarpManager.probeWarpGoogleClean(proxyPort, 4500) }
                                    tDef.await() to cDef.await()
                                }
                                if (trace.reachable && cleanProbe.googleClean) {
                                    WarpManager.rememberWorkingEndpoint(profile, candHost, candPort)
                                    reachable = true
                                    exitIp = trace.ip
                                    exitCc = trace.country
                                    warpOn = trace.warpOn
                                    break
                                }
                                if (trace.reachable) {
                                    if (firstAliveEp == null) {
                                        firstAliveEp = ep
                                        firstAliveTrace = trace
                                    }
                                    lastWasAlive = true
                                    WarpManager.clearRememberedEndpoint(profile)
                                    if (idx == warpCandidates.lastIndex) {
                                        reachable = true
                                        exitIp = trace.ip
                                        exitCc = trace.country
                                        warpOn = trace.warpOn
                                        break
                                    }
                                    continue
                                }
                                lastWasAlive = false
                            } else {
                                val trace = probeExitTrace(proxyPort)
                                if (trace.reachable) {
                                    reachable = true
                                    exitIp = trace.ip
                                    exitCc = trace.country
                                    warpOn = trace.warpOn
                                    break
                                }
                            }
                        } else {
                            lastWasAlive = false
                        }
                    }

                    if (!reachable && useWarpHunter && firstAliveEp != null && firstAliveTrace != null && !lastWasAlive) {
                        val tempHttp = ServerSocket(0).use { it.localPort }
                        val tempSocks = ServerSocket(0).use { it.localPort }
                        proxyPort = tempHttp
                        val tempSettings = settings.copy(warpMode = 2, bypassIran = false)
                        val fbJson = XrayConfigBuilder.buildConfig(
                            profile = profile,
                            settings = tempSettings,
                            includeTun = false,
                            socksPort = tempSocks,
                            httpPort = tempHttp,
                            warpAccount = warpAccount,
                            preResolvedServerIp = preIp,
                            overrideWarpHost = firstAliveEp.first,
                            overrideWarpPort = firstAliveEp.second
                        )
                        ctrl = getOrCreateController()
                        try { if (ctrl.isRunning) ctrl.stopLoop() } catch (_: Exception) {}
                        ctrl.startLoop(fbJson, 0)
                        if (ctrl.isRunning && waitForLocalPort(tempHttp, 1600L)) {
                            reachable = true
                            exitIp = firstAliveTrace.ip
                            exitCc = firstAliveTrace.country
                            warpOn = firstAliveTrace.warpOn
                        }
                    }

                    if (!reachable) {
                        return@withContext buildUnreachableSummary(profile, testWithWarp, onItemUpdated)
                    }
                } else {
                    val (tReach, tIp, tCc, tWarp) = probeExitTrace(proxyPort)
                    reachable = tReach
                    exitIp = tIp
                    exitCc = tCc
                    warpOn = tWarp
                    if (!reachable) {
                        return@withContext buildUnreachableSummary(profile, testWithWarp, onItemUpdated)
                    }
                }

                val effectiveWarp = warpOn || testWithWarp
                withContext(Dispatchers.Main) {
                    onExitIpDetected(exitIp, exitCc, effectiveWarp)
                }

                val results = ConcurrentHashMap<String, AiServiceItemSnapshot>()
                suspend fun record(snap: AiServiceItemSnapshot) {
                    results[snap.brandId] = snap
                    withContext(Dispatchers.Main) { onItemUpdated(snap) }
                }

                coroutineScope {
                    listOf(
                        async { record(probeChatGpt(proxyPort, exitCc)) },
                        async { record(probeGemini(proxyPort)) },
                        async { record(probeClaude(proxyPort)) },
                        async { record(probeGrok(proxyPort, exitCc)) },
                        async { record(probePerplexity(proxyPort)) },
                        async { record(probeCopilot(proxyPort, exitCc)) }
                    ).awaitAll()
                }

                val openCnt = results.values.count { it.state == AiAccessState.OPEN }
                val chalCnt = results.values.count { it.state == AiAccessState.CHALLENGE }
                val rejCnt = results.values.count { it.state == AiAccessState.REJECTED }
                val lats = results.values.map { it.latencyMs }.filter { it > 0 }
                val avgMs = if (lats.isNotEmpty()) lats.average().roundToInt() else 0

                ServerAiScanSummary(
                    profile = profile,
                    exitIp = exitIp,
                    exitCountry = exitCc,
                    usedWarp = effectiveWarp,
                    openCount = openCnt,
                    challengeCount = chalCnt,
                    rejectedCount = rejCnt,
                    avgLatencyMs = avgMs,
                    snapshots = HashMap(results)
                )
            } finally {
                if (ctrl != null) {
                    try {
                        if (ctrl.isRunning) ctrl.stopLoop()
                    } catch (_: Exception) {}
                }
            }
        }
    }

    private suspend fun buildUnreachableSummary(
        profile: ServerProfile,
        testWithWarp: Boolean,
        onItemUpdated: (AiServiceItemSnapshot) -> Unit
    ): ServerAiScanSummary {
        val map = HashMap<String, AiServiceItemSnapshot>()
        for ((id, _, _) in BRAND_CATALOG) {
            val snap = AiServiceItemSnapshot(id, AiAccessState.REJECTED, 0, "عدم اتصال سرور", "Server unreachable")
            map[id] = snap
            withContext(Dispatchers.Main) { onItemUpdated(snap) }
        }
        return ServerAiScanSummary(
            profile = profile,
            exitIp = "Unreachable",
            exitCountry = "",
            usedWarp = testWithWarp,
            openCount = 0,
            challengeCount = 0,
            rejectedCount = 6,
            avgLatencyMs = 0,
            snapshots = map
        )
    }

    private data class HttpProbeResp(
        val code: Int,
        val ms: Int,
        val location: String,
        val cfChallenge: Boolean,
        val body: String
    )

    private fun executeHttp(
        proxyPort: Int,
        urlStr: String,
        followRedirects: Boolean,
        timeoutMs: Int = 5500,
        maxChars: Int = 1800
    ): HttpProbeResp? {
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort))
        var conn: HttpURLConnection? = null
        return try {
            val t0 = System.nanoTime()
            conn = (URL(urlStr).openConnection(proxy) as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = followRedirects
                setRequestProperty("User-Agent", CHROME_UA)
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                setRequestProperty("Accept-Encoding", "gzip")
            }
            val code = conn.responseCode
            val ms = ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
            val loc = conn.getHeaderField("Location").orEmpty()
            val cfMit = conn.getHeaderField("cf-mitigated").orEmpty()
            val enc = conn.contentEncoding.orEmpty()
            val rawStream = try {
                if (code in 200..399) conn.inputStream else conn.errorStream
            } catch (_: Exception) {
                null
            }
            val decodedStream = if (rawStream != null && enc.contains("gzip", ignoreCase = true)) {
                try { GZIPInputStream(rawStream) } catch (_: Exception) { rawStream }
            } else {
                rawStream
            }
            val body = decodedStream?.bufferedReader()?.use { reader ->
                val sb = StringBuilder(minOf(maxChars, 16384))
                val buf = CharArray(4096)
                while (sb.length < maxChars) {
                    val toRead = minOf(buf.size, maxChars - sb.length)
                    val n = reader.read(buf, 0, toRead)
                    if (n <= 0) break
                    sb.append(buf, 0, n)
                }
                sb.toString()
            }.orEmpty()

            HttpProbeResp(
                code = code,
                ms = ms,
                location = loc,
                cfChallenge = cfMit.contains("challenge", ignoreCase = true) ||
                    body.contains("Just a moment", ignoreCase = true),
                body = body
            )
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private data class TraceInfo(
        val reachable: Boolean,
        val ip: String,
        val country: String,
        val warpOn: Boolean
    )

    private fun probeExitTrace(proxyPort: Int): TraceInfo {
        for (u in listOf("https://chatgpt.com/cdn-cgi/trace", "https://cloudflare.com/cdn-cgi/trace")) {
            val r = executeHttp(proxyPort, u, followRedirects = true, timeoutMs = 5200) ?: continue
            if (r.code in 200..399 && r.body.isNotBlank()) {
                var ip = ""
                var loc = ""
                var warp = false
                for (raw in r.body.split('\n')) {
                    val line = raw.trim()
                    when {
                        line.startsWith("ip=") -> ip = line.substring(3).trim()
                        line.startsWith("loc=") -> loc = line.substring(4).trim().uppercase()
                        line.startsWith("warp=") -> {
                            val wv = line.substring(5).trim()
                            warp = wv.equals("on", true) || wv.equals("plus", true)
                        }
                    }
                }
                if (ip.isNotBlank()) return TraceInfo(true, ip, loc, warp)
            }
        }
        val ipResp = executeHttp(proxyPort, "https://api.ipify.org", followRedirects = true, timeoutMs = 4500)
        if (ipResp != null && ipResp.code in 200..299 && ipResp.body.trim().isNotEmpty()) {
            return TraceInfo(true, ipResp.body.trim(), "", false)
        }
        return TraceInfo(false, "---.---.---.---", "", false)
    }

    private fun probeChatGpt(proxyPort: Int, exitCountry: String): AiServiceItemSnapshot {
        if (exitCountry.isNotBlank() && exitCountry in openAiBlocked) {
            return AiServiceItemSnapshot("chatgpt", AiAccessState.REJECTED, 0, "تحریم منطقه ($exitCountry)", "Geo-blocked ($exitCountry)")
        }
        val r = executeHttp(proxyPort, "https://api.openai.com/v1/models", followRedirects = false)
            ?: return AiServiceItemSnapshot("chatgpt", AiAccessState.REJECTED, 0, "عدم پاسخ / مسدود", "Timeout / Blocked")

        if (r.body.contains("unsupported_country", true) || r.code == 451) {
            return AiServiceItemSnapshot("chatgpt", AiAccessState.REJECTED, r.ms, "ریجکت کشور توسط OpenAI", "OpenAI unsupported country")
        }
        if (r.cfChallenge) {
            return AiServiceItemSnapshot("chatgpt", AiAccessState.CHALLENGE, r.ms, "کپچا دیتاسنتر (وارپ روشن شود)", "CF Challenge (Use WARP)")
        }
        if (r.code == 401 || r.code == 200) {
            val web = executeHttp(proxyPort, "https://chatgpt.com/api/auth/session", followRedirects = false)
            if (web != null && web.cfChallenge) {
                return AiServiceItemSnapshot("chatgpt", AiAccessState.CHALLENGE, r.ms, "حساسیت کلودفلر وب (وارپ پیشنهاد می‌شود)", "Web CF Challenge")
            }
            if (web != null && web.code == 403) {
                return AiServiceItemSnapshot("chatgpt", AiAccessState.REJECTED, r.ms, "آی‌پی در ChatGPT مسدود است", "IP blocked on chatgpt.com")
            }
            val reg = exitCountry.ifBlank { "OK" }
            return AiServiceItemSnapshot("chatgpt", AiAccessState.OPEN, r.ms, "آزاد • آی‌پی تایید شد ($reg)", "Open • IP Accepted ($reg)")
        }
        if (r.code == 403) {
            return AiServiceItemSnapshot("chatgpt", AiAccessState.REJECTED, r.ms, "آی‌پی ریجکت شد (403)", "IP Rejected (403)")
        }
        return AiServiceItemSnapshot("chatgpt", AiAccessState.CHALLENGE, r.ms, "پاسخ ${r.code}", "HTTP ${r.code}")
    }

    private fun extractGoogleInternalGeoCountry(html: String): String {
        if (html.isEmpty()) return ""
        val m1 = googleMgUcDbPattern.matcher(html)
        if (m1.find()) {
            return m1.group(1)?.uppercase().orEmpty()
        }
        val m2 = googleLocalePairPattern.matcher(html)
        if (m2.find()) {
            val g1 = m2.group(1).orEmpty()
            val g2 = m2.group(2).orEmpty()
            if (g1.isNotEmpty() && g1.equals(g2, ignoreCase = true)) {
                return g1.uppercase()
            }
        }
        return ""
    }

    private suspend fun probeGemini(proxyPort: Int): AiServiceItemSnapshot = coroutineScope {
        val geoDeferred = async {
            executeHttp(
                proxyPort,
                "https://www.google.com/webhp?hl=en",
                followRedirects = false,
                timeoutMs = 7500,
                maxChars = 360_000
            )
        }
        val webDeferred = async {
            executeHttp(
                proxyPort,
                "https://gemini.google.com/app?hl=en",
                followRedirects = false,
                timeoutMs = 7000,
                maxChars = 2400
            )
        }
        val geo = geoDeferred.await()
        val web = webDeferred.await()
        if (geo == null && web == null) {
            return@coroutineScope AiServiceItemSnapshot("gemini", AiAccessState.REJECTED, 0, "عدم پاسخ از گوگل", "Timeout / Blocked")
        }

        val ms = listOfNotNull(web?.ms, geo?.ms).minOrNull() ?: 0
        val googleCountry = extractGoogleInternalGeoCountry(geo?.body.orEmpty())
        val geoLoc = geo?.location.orEmpty()
        val geoCode = geo?.code ?: 0
        val webLoc = web?.location.orEmpty()
        val webCode = web?.code ?: 0
        val webBody = web?.body.orEmpty()

        if (googleCountry.equals("IR", ignoreCase = true)) {
            return@coroutineScope AiServiceItemSnapshot(
                "gemini",
                AiAccessState.REJECTED,
                ms,
                "آی‌پی در دیتابیس گوگل ایران (IR) ثبت شده!",
                "IP flagged as Iran (IR) in Google GeoDB!"
            )
        }
        if (googleCountry.isNotEmpty() && googleCountry in geminiBlocked) {
            return@coroutineScope AiServiceItemSnapshot(
                "gemini",
                AiAccessState.REJECTED,
                ms,
                "تحریم ریجن ($googleCountry) در دیتابیس گوگل",
                "Blocked region ($googleCountry) in Google GeoDB"
            )
        }
        if (webLoc.contains("unsupported_country", true) ||
            webLoc.contains("/faq", true) ||
            webBody.contains("currently supported in your country", true) ||
            webBody.contains("در کشورتان پشتیبانی نمی‌شود", true) ||
            webCode == 451
        ) {
            return@coroutineScope AiServiceItemSnapshot("gemini", AiAccessState.REJECTED, ms, "ریجکت منطقه توسط گوگل جمینای", "Gemini region unsupported")
        }
        if (webLoc.contains("google.com/sorry", true) ||
            geoLoc.contains("google.com/sorry", true) ||
            webCode == 429 ||
            geoCode == 429
        ) {
            val gTag = if (googleCountry.isEmpty()) "" else " ($googleCountry)"
            return@coroutineScope AiServiceItemSnapshot("gemini", AiAccessState.CHALLENGE, ms, "کپچای گوگل روی آی‌پی دیتاسنتر$gTag", "Google IP Captcha$gTag")
        }
        if ((webCode == 200 || webCode == 302) && googleCountry.isNotEmpty()) {
            return@coroutineScope AiServiceItemSnapshot(
                "gemini",
                AiAccessState.OPEN,
                ms,
                "آزاد • ریجن گوگل: $googleCountry",
                "Open • Google Geo: $googleCountry"
            )
        }
        if (webCode == 200 || webCode == 302) {
            return@coroutineScope AiServiceItemSnapshot("gemini", AiAccessState.CHALLENGE, ms, "عدم تایید ریجن در دیتابیس گوگل", "Google GeoDB unverified")
        }
        AiServiceItemSnapshot("gemini", AiAccessState.REJECTED, ms, "ریجکت آی‌پی ($webCode)", "Rejected ($webCode)")
    }

    private fun probeClaude(proxyPort: Int): AiServiceItemSnapshot {
        var claudeLoc = ""
        val tr = executeHttp(proxyPort, "https://claude.ai/cdn-cgi/trace", followRedirects = false, timeoutMs = 4500)
        if (tr != null && tr.body.isNotBlank()) {
            for (line in tr.body.split('\n')) {
                if (line.startsWith("loc=")) claudeLoc = line.substring(4).trim().uppercase()
            }
        }
        if (claudeLoc.isNotBlank() && claudeLoc in anthropicBlocked) {
            return AiServiceItemSnapshot("claude", AiAccessState.REJECTED, 0, "تحریم منطقه کلاد ($claudeLoc)", "Anthropic blocked ($claudeLoc)")
        }

        val r = executeHttp(proxyPort, "https://api.anthropic.com/v1/models", followRedirects = false)
            ?: return AiServiceItemSnapshot("claude", AiAccessState.REJECTED, 0, "عدم پاسخ / مسدود", "Timeout / Blocked")

        if (r.cfChallenge) {
            return AiServiceItemSnapshot("claude", AiAccessState.CHALLENGE, r.ms, "کپچا کلودفلر (با وارپ باز می‌شود)", "CF Challenge (Use WARP)")
        }
        if (r.code == 401 || r.code == 200 || r.body.contains("authentication_error", true)) {
            val reg = claudeLoc.ifBlank { "OK" }
            return AiServiceItemSnapshot("claude", AiAccessState.OPEN, r.ms, "آزاد • آی‌پی مجاز ($reg)", "Open • IP Accepted ($reg)")
        }
        if (r.code == 403 || r.code == 451) {
            return AiServiceItemSnapshot("claude", AiAccessState.REJECTED, r.ms, "آی‌پی توسط Claude ریجکت شد", "IP Rejected by Anthropic")
        }
        return AiServiceItemSnapshot("claude", AiAccessState.CHALLENGE, r.ms, "وضعیت ${r.code}", "HTTP ${r.code}")
    }

    private fun probeGrok(proxyPort: Int, exitCountry: String): AiServiceItemSnapshot {
        if (exitCountry.isNotBlank() && exitCountry in grokBlocked) {
            return AiServiceItemSnapshot("grok", AiAccessState.REJECTED, 0, "تحریم منطقه ($exitCountry)", "Geo-blocked ($exitCountry)")
        }
        val web = executeHttp(proxyPort, "https://grok.com/", followRedirects = false)
            ?: return AiServiceItemSnapshot("grok", AiAccessState.REJECTED, 0, "عدم پاسخ / مسدود", "Timeout / Blocked")

        if (web.body.contains("unavailable in your region", true) || web.code == 451) {
            return AiServiceItemSnapshot("grok", AiAccessState.REJECTED, web.ms, "تحریم منطقه در Grok", "Region blocked on Grok")
        }
        if (web.code in 200..399 && !web.cfChallenge) {
            return AiServiceItemSnapshot("grok", AiAccessState.OPEN, web.ms, "آزاد • ورود مستقیم بدون کپچا", "Open • Direct Clean IP")
        }
        if (web.cfChallenge) {
            val api = executeHttp(proxyPort, "https://api.x.ai/v1/models", followRedirects = false, timeoutMs = 4500)
            if (api != null && (api.code == 401 || api.code == 200)) {
                return AiServiceItemSnapshot("grok", AiAccessState.CHALLENGE, web.ms, "آی‌پی دیتاسنتر (با وارپ باز می‌شود)", "Datacenter Captcha (Use WARP)")
            }
            return AiServiceItemSnapshot("grok", AiAccessState.REJECTED, web.ms, "مسدود توسط فایروال Grok", "Blocked by Grok Firewall")
        }
        return AiServiceItemSnapshot("grok", AiAccessState.REJECTED, web.ms, "ریجکت آی‌پی (${web.code})", "IP Rejected (${web.code})")
    }

    private fun probePerplexity(proxyPort: Int): AiServiceItemSnapshot {
        val r = executeHttp(proxyPort, "https://www.perplexity.ai/api/auth/session", followRedirects = false)
            ?: return AiServiceItemSnapshot("perplexity", AiAccessState.REJECTED, 0, "عدم پاسخ / مسدود", "Timeout / Blocked")

        if (r.code == 200 && !r.cfChallenge) {
            return AiServiceItemSnapshot("perplexity", AiAccessState.OPEN, r.ms, "آزاد • بدون محدودیت آی‌پی", "Open • Clean IP")
        }
        if (r.cfChallenge) {
            return AiServiceItemSnapshot("perplexity", AiAccessState.CHALLENGE, r.ms, "کپچا کلودفلر (وارپ پیشنهاد می‌شود)", "CF Challenge (Use WARP)")
        }
        return AiServiceItemSnapshot("perplexity", AiAccessState.REJECTED, r.ms, "ریجکت آی‌پی (${r.code})", "IP Rejected (${r.code})")
    }

    private fun probeCopilot(proxyPort: Int, exitCountry: String): AiServiceItemSnapshot {
        val r = executeHttp(proxyPort, "https://copilot.microsoft.com/c/api/user", followRedirects = true)
            ?: return AiServiceItemSnapshot("copilot", AiAccessState.REJECTED, 0, "عدم پاسخ / مسدود", "Timeout / Blocked")

        if (r.cfChallenge || r.code == 429) {
            return AiServiceItemSnapshot("copilot", AiAccessState.CHALLENGE, r.ms, "محدودیت نرخ دیتاسنتر", "Datacenter Rate/Captcha")
        }
        if (r.code == 200) {
            var reg = exitCountry
            try {
                val rc = JSONObject(r.body).optString("regionCode")
                if (rc.isNotBlank()) reg = rc.uppercase()
            } catch (_: Exception) {}

            if (reg.isNotBlank() && reg in copilotBlocked) {
                return AiServiceItemSnapshot("copilot", AiAccessState.REJECTED, r.ms, "ریجن مسدود ($reg)", "Blocked region ($reg)")
            }
            val label = reg.ifBlank { "OK" }
            return AiServiceItemSnapshot("copilot", AiAccessState.OPEN, r.ms, "آزاد • ریجن $label", "Open • Region $label")
        }
        if (r.code == 401 || r.code == 403 || r.code == 451) {
            return AiServiceItemSnapshot("copilot", AiAccessState.REJECTED, r.ms, "ریجکت آی‌پی (${r.code})", "IP Rejected (${r.code})")
        }
        return AiServiceItemSnapshot("copilot", AiAccessState.CHALLENGE, r.ms, "وضعیت ${r.code}", "HTTP ${r.code}")
    }

    private fun waitForLocalPort(port: Int, maxWaitMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            try {
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", port), 100)
                    return true
                }
            } catch (_: Exception) {
                try { Thread.sleep(50) } catch (_: InterruptedException) { break }
            }
        }
        return false
    }
}
