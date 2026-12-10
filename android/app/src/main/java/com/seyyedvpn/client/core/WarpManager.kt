package com.seyyedvpn.client.core

import android.util.Base64
import com.seyyedvpn.client.model.ServerProfile
import com.seyyedvpn.client.model.WarpAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.math.BigInteger
import java.net.HttpURLConnection
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages Cloudflare WARP WireGuard X25519 key generation (pure RFC 7748 Curve25519),
 * zero-knowledge registration via SeyyedVPN backend relay (with direct Cloudflare fallback),
 * multi-endpoint IPv4/IPv6 failover, and Smart/Full WARP domain lists matching Windows 1-to-1.
 */
object WarpManager {
    private val CURVE_P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19L))
    private val CURVE_A24: BigInteger = BigInteger.valueOf(121665L)
    private val workingEndpointCache = ConcurrentHashMap<String, Pair<String, Int>>()

    private val blockedGoogleRegions = setOf("IR", "RU", "CN", "HK", "MO", "KP", "SY", "CU", "BY")
    private val googleMgUcDbPattern = java.util.regex.Pattern.compile("\"MgUcDb\"\\s*:\\s*\"([A-Za-z]{2})\"")
    private val googleLocalePairPattern = java.util.regex.Pattern.compile("\"[a-z]{2}_([A-Z]{2})\"\\s*,\\s*\"[A-Za-z0-9_]+\"\\s*:\\s*\"([A-Z]{2})\"")

    data class WarpGoogleProbeResult(
        val alive: Boolean,
        val googleClean: Boolean,
        val googleCountry: String
    )

    fun rememberWorkingEndpoint(profile: ServerProfile, host: String, port: Int) {
        val key = "${profile.address.trim()}:${profile.port}".lowercase()
        val cleanH = host.trim().trim('[', ']')
        if (key.isNotBlank() && cleanH.isNotBlank() && port > 0) {
            workingEndpointCache[key] = cleanH to port
        }
    }

    fun clearRememberedEndpoint(profile: ServerProfile) {
        val key = "${profile.address.trim()}:${profile.port}".lowercase()
        if (key.isNotBlank()) {
            workingEndpointCache.remove(key)
        }
    }

    fun isLikelyIpv6OnlyServer(profile: ServerProfile, preResolvedIp: String?): Boolean {
        if (!preResolvedIp.isNullOrBlank() && preResolvedIp.contains(':')) return true
        if (profile.address.contains(':')) return true
        if (profile.name.contains("IPV6", ignoreCase = true)) return true
        return false
    }

    fun buildCandidateEndpoints(
        warp: WarpAccount,
        profile: ServerProfile,
        preResolvedIp: String?
    ): List<Pair<String, Int>> {
        val list = ArrayList<Pair<String, Int>>(6)
        val seen = HashSet<String>()

        fun add(h: String, p: Int) {
            val cleanH = h.trim().trim('[', ']')
            if (cleanH.isEmpty() || p <= 0) return
            if (cleanH.startsWith("162.159.192.")) return
            val k = "${cleanH.lowercase()}|$p"
            if (seen.add(k)) {
                list.add(cleanH to p)
            }
        }

        val serverKey = "${profile.address.trim()}:${profile.port}".lowercase()
        workingEndpointCache[serverKey]?.let { (ch, cp) -> add(ch, cp) }

        val badV4 = warp.endpointHost.startsWith("162.159.192.")
        val accHost = if (warp.endpointHost.isBlank() || badV4) "188.114.98.224" else warp.endpointHost.trim().trim('[', ']')
        val accPort = if (badV4 || warp.endpointPort <= 0) 500 else warp.endpointPort

        if (isLikelyIpv6OnlyServer(profile, preResolvedIp)) {
            // IPv6-only VPSes (e.g. Hetzner Cloud IPv6) have NO outbound IPv4 interface; use official Cloudflare WARP IPv6 endpoints first!
            add("2606:4700:d0::a29f:c001", 2408)
            add("2606:4700:d0::a29f:c002", 500)
            add("2606:4700:d0::a29f:c101", 1701)
            add(accHost, accPort)
        } else {
            // Distinct Cloudflare Anycast ECMP worker slices so Clean-Geo Hunter locks onto a slice verified non-IR in Google MgUcDb!
            add(accHost, accPort)
            add("188.114.96.192", 1701)
            add("188.114.97.224", 854)
            add("162.159.195.1", 2408)
            // Fallback in case an IPv4 front relay exits on an IPv6-only upstream foreign VPS!
            add("2606:4700:d0::a29f:c001", 2408)
        }

        return list.take(5)
    }

    /**
     * Verifies BOTH WARP WireGuard tunnel liveness AND Google internal GeoDB (MgUcDb) cleanliness
     * so Gemini never hits an Anycast ECMP slice flagged as "IR" in Google's proprietary GeoDB!
     */
    suspend fun probeWarpGoogleClean(localHttpProxyPort: Int = 10809, timeoutMs: Int = 4600): WarpGoogleProbeResult =
        withContext(Dispatchers.IO) {
            if (localHttpProxyPort <= 0) return@withContext WarpGoogleProbeResult(false, false, "")
            val proxy = java.net.Proxy(
                java.net.Proxy.Type.HTTP,
                java.net.InetSocketAddress("127.0.0.1", localHttpProxyPort)
            )

            fun checkGoogleGeo(): Pair<Boolean, String> {
                var c: HttpURLConnection? = null
                return try {
                    c = (java.net.URL("https://www.google.com/webhp?hl=en").openConnection(proxy) as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = timeoutMs
                        readTimeout = timeoutMs
                        instanceFollowRedirects = false
                        setRequestProperty(
                            "User-Agent",
                            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                        )
                        setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                        setRequestProperty("Accept-Encoding", "gzip")
                    }
                    val code = c.responseCode
                    val loc = c.getHeaderField("Location").orEmpty()
                    if (loc.contains("/sorry", ignoreCase = true)) {
                        return true to "SORRY"
                    }
                    if (code in 200..299) {
                        val enc = c.contentEncoding.orEmpty()
                        val rawStream = c.inputStream
                        val decoded = if (enc.contains("gzip", ignoreCase = true)) {
                            try { java.util.zip.GZIPInputStream(rawStream) } catch (_: Exception) { rawStream }
                        } else rawStream
                        val maxChars = 360_000
                        val html = decoded.bufferedReader().use { reader ->
                            val sb = StringBuilder(32768)
                            val buf = CharArray(4096)
                            while (sb.length < maxChars) {
                                val toRead = minOf(buf.size, maxChars - sb.length)
                                val n = reader.read(buf, 0, toRead)
                                if (n <= 0) break
                                sb.append(buf, 0, n)
                            }
                            sb.toString()
                        }
                        val m1 = googleMgUcDbPattern.matcher(html)
                        if (m1.find()) {
                            return true to (m1.group(1)?.uppercase() ?: "")
                        }
                        val m2 = googleLocalePairPattern.matcher(html)
                        if (m2.find()) {
                            val c1 = m2.group(1)?.uppercase() ?: ""
                            val c2 = m2.group(2)?.uppercase() ?: ""
                            if (c1.isNotEmpty() && c1 == c2) return true to c1
                        }
                        return true to ""
                    }
                    false to ""
                } catch (_: Exception) {
                    false to ""
                } finally {
                    try { c?.disconnect() } catch (_: Exception) {}
                }
            }

            coroutineScope {
                val aliveJob = async { probeWarpTunnel(localHttpProxyPort, minOf(timeoutMs, 3500)) }
                val geoJob = async { checkGoogleGeo() }
                val (httpOk, cc) = geoJob.await()
                val alive = aliveJob.await() || httpOk
                if (!alive) {
                    WarpGoogleProbeResult(false, false, "")
                } else {
                    val clean = cc.isNotEmpty() &&
                        !cc.equals("SORRY", ignoreCase = true) &&
                        !blockedGoogleRegions.contains(cc.uppercase())
                    WarpGoogleProbeResult(true, clean, cc)
                }
            }
        }

    /**
     * Verifies live end-to-end WARP WireGuard-over-VLESS reachability via local HTTP proxy 127.0.0.1:10809.
     * Queries domains in DEFAULT_SMART_DOMAINS (chatgpt.com & gstatic.com) so BOTH Smart and Full WARP modes test warp-out!
     */
    suspend fun probeWarpTunnel(localHttpProxyPort: Int = 10809, timeoutMs: Int = 3100): Boolean =
        withContext(Dispatchers.IO) {
            if (localHttpProxyPort <= 0) return@withContext false
            val proxy = java.net.Proxy(
                java.net.Proxy.Type.HTTP,
                java.net.InetSocketAddress("127.0.0.1", localHttpProxyPort)
            )

            fun checkTrace(): Boolean {
                var c: HttpURLConnection? = null
                return try {
                    c = (java.net.URL("https://chatgpt.com/cdn-cgi/trace").openConnection(proxy) as HttpURLConnection).apply {
                        connectTimeout = timeoutMs
                        readTimeout = timeoutMs
                        instanceFollowRedirects = true
                    }
                    if (c.responseCode in 200..399) {
                        val body = c.inputStream.bufferedReader().use { it.readText() }
                        body.contains("warp=on", ignoreCase = true) ||
                            body.contains("warp=plus", ignoreCase = true) ||
                            body.contains("fl=", ignoreCase = true)
                    } else false
                } catch (_: Exception) {
                    false
                } finally {
                    try { c?.disconnect() } catch (_: Exception) {}
                }
            }

            fun check204(): Boolean {
                var c: HttpURLConnection? = null
                return try {
                    c = (java.net.URL("https://www.gstatic.com/generate_204").openConnection(proxy) as HttpURLConnection).apply {
                        connectTimeout = timeoutMs
                        readTimeout = timeoutMs
                        instanceFollowRedirects = false
                    }
                    c.responseCode in 200..399
                } catch (_: Exception) {
                    false
                } finally {
                    try { c?.disconnect() } catch (_: Exception) {}
                }
            }

            coroutineScope {
                val d1 = async { checkTrace() }
                val d2 = async { check204() }
                if (d1.await()) {
                    d2.cancel()
                    true
                } else {
                    d2.await()
                }
            }
        }

    val DEFAULT_SMART_DOMAINS = listOf(
        // Complete Google & Gemini / AI Studio / NotebookLM / YouTube suite (prevents HTTP/2 & QUIC *.google.com connection coalescing leaks!)
        "google.com",
        "google.co.uk",
        "googleapis.com",
        "gstatic.com",
        "googleusercontent.com",
        "1e100.net",
        "g.co",
        "goo.gl",
        "ggpht.com",
        "withgoogle.com",
        "gemini.google",
        "notebooklm.google",
        "labs.google",
        "ai.dev",
        "deepmind.com",
        "deepmind.google",
        "youtube.com",
        "youtu.be",
        "ytimg.com",
        "googlevideo.com",

        // OpenAI / ChatGPT / Sora + Auth0 & anti-bot dependencies
        "openai.com",
        "chatgpt.com",
        "chat.com",
        "sora.com",
        "oaistatic.com",
        "oaiusercontent.com",
        "auth0.com",
        "featuregates.org",
        "statsigapi.net",
        "prodregistryv2.org",
        "arkoselabs.com",
        "funcaptcha.com",
        "intercom.io",
        "intercomcdn.com",
        "workos.com",

        // Anthropic / Claude
        "anthropic.com",
        "claude.ai",
        "claude.com",
        "usefathom.com",

        // Perplexity, xAI / Grok / X, Microsoft Copilot, DeepSeek, Mistral, Poe, Cursor, ElevenLabs, Notion
        "perplexity.ai",
        "pplx.ai",
        "x.ai",
        "grok.com",
        "x.com",
        "twitter.com",
        "twimg.com",
        "copilot.microsoft.com",
        "bing.com",
        "githubcopilot.com",
        "deepseek.com",
        "mistral.ai",
        "poe.com",
        "quora.com",
        "cursor.com",
        "cursor.sh",
        "elevenlabs.io",
        "notion.so",
        "notion.com",
        "meta.ai",

        // Media, Creative & Geo-IP Checkers
        "netflix.com",
        "nflxvideo.net",
        "nflxext.com",
        "spotify.com",
        "scdn.co",
        "spotifycdn.com",
        "reddit.com",
        "redd.it",
        "redditmedia.com",
        "redditstatic.com",
        "canva.com",
        "midjourney.com",
        "civitai.com",
        "huggingface.co",
        "discord.com",
        "discordapp.com",
        "discord.gg",
        "ipinfo.io",
        "ipleak.net",
        "ifconfig.me",
        "ipapi.co"
    )

    fun buildSmartDomainList(customWarpDomains: String?): List<String> {
        val set = LinkedHashSet<String>()
        DEFAULT_SMART_DOMAINS.forEach { set.add(it.lowercase()) }
        if (!customWarpDomains.isNullOrBlank()) {
            val tokens = customWarpDomains.split(',', ';', '\n', '\r', ' ')
            for (raw in tokens) {
                var d = raw.trim().trimStart('.').lowercase()
                if (d.startsWith("https://")) d = d.substring(8)
                else if (d.startsWith("http://")) d = d.substring(7)
                val slash = d.indexOf('/')
                if (slash > 0) d = d.substring(0, slash)
                if (d.length >= 3 && d.contains('.')) {
                    set.add(d)
                }
            }
        }
        return set.toList()
    }

    fun generateWireGuardKeyPair(): Pair<String, String> {
        val priv = ByteArray(32).also { SecureRandom().nextBytes(it) }
        priv[0] = (priv[0].toInt() and 248).toByte()
        priv[31] = ((priv[31].toInt() and 127) or 64).toByte()

        val basePoint = ByteArray(32).also { it[0] = 9 }
        val pub = x25519ScalarMult(priv, basePoint)

        val privB64 = Base64.encodeToString(priv, Base64.NO_WRAP)
        val pubB64 = Base64.encodeToString(pub, Base64.NO_WRAP)
        return privB64 to pubB64
    }

    fun x25519ScalarMult(scalar32: ByteArray, uCoord32: ByteArray): ByteArray {
        val kLe = scalar32.copyOf(32)
        kLe[0] = (kLe[0].toInt() and 248).toByte()
        kLe[31] = ((kLe[31].toInt() and 127) or 64).toByte()

        val uLe = uCoord32.copyOf(32)
        uLe[31] = (uLe[31].toInt() and 127).toByte()

        val k = BigInteger(1, kLe.reversedArray())
        val u = modP(BigInteger(1, uLe.reversedArray()))

        val x1 = u
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = u
        var z3 = BigInteger.ONE
        var swap = 0

        for (t in 254 downTo 0) {
            val kt = if (k.testBit(t)) 1 else 0
            swap = swap xor kt
            if (swap != 0) {
                val tx = x2; x2 = x3; x3 = tx
                val tz = z2; z2 = z3; z3 = tz
            }
            swap = kt

            val a = modP(x2.add(z2))
            val aa = modP(a.multiply(a))
            val b = modP(x2.subtract(z2))
            val bb = modP(b.multiply(b))
            val e = modP(aa.subtract(bb))
            val c = modP(x3.add(z3))
            val d = modP(x3.subtract(z3))
            val da = modP(d.multiply(a))
            val cb = modP(c.multiply(b))

            val sum = modP(da.add(cb))
            val diff = modP(da.subtract(cb))
            x3 = modP(sum.multiply(sum))
            z3 = modP(x1.multiply(modP(diff.multiply(diff))))
            x2 = modP(aa.multiply(bb))
            z2 = modP(e.multiply(modP(aa.add(modP(CURVE_A24.multiply(e))))))
        }

        if (swap != 0) {
            val tx = x2; x2 = x3; x3 = tx
            val tz = z2; z2 = z3; z3 = tz
        }

        val res = modP(x2.multiply(z2.modPow(CURVE_P.subtract(BigInteger.valueOf(2L)), CURVE_P)))
        val be = res.toByteArray()
        val outLe = ByteArray(32)
        var outIdx = 0
        for (i in be.size - 1 downTo 0) {
            if (outIdx >= 32) break
            outLe[outIdx++] = be[i]
        }
        return outLe
    }

    private fun modP(v: BigInteger): BigInteger {
        val r = v.mod(CURVE_P)
        return if (r.signum() < 0) r.add(CURVE_P) else r
    }

    suspend fun ensureWarpAccount(
        storage: StorageManager,
        vault: VaultData,
        forceRefresh: Boolean = false,
        localHttpProxyPort: Int = 0
    ): WarpAccount = withContext(Dispatchers.IO) {
        val existing = vault.warpAccount
        if (!forceRefresh && existing != null && existing.isValid) {
            return@withContext existing
        }

        val (privB64, pubB64) = generateWireGuardKeyPair()
        val created = tryRegisterViaBackend(privB64, pubB64, localHttpProxyPort)
            ?: tryRegisterDirectCloudflare(privB64, pubB64, localHttpProxyPort)
            ?: throw IllegalStateException("ثبت کلید کلودفلر WARP انجام نشد.")

        vault.warpAccount = created
        storage.saveVault(vault)
        created
    }

    private fun openRegConnection(urlStr: String, localHttpProxyPort: Int): HttpURLConnection {
        if (localHttpProxyPort > 0) {
            val proxy = java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress("127.0.0.1", localHttpProxyPort))
            return (java.net.URL(urlStr).openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = 9000
                readTimeout = 9000
            }
        }
        return ResilientDnsHttps.openConnection(urlStr, 9000, 9000)
    }

    private fun tryRegisterViaBackend(privB64: String, pubB64: String, localHttpProxyPort: Int): WarpAccount? {
        val ports = if (localHttpProxyPort > 0) listOf(localHttpProxyPort, 0) else listOf(0)
        for (p in ports) {
            try {
                val conn = openRegConnection("${BackendApi.BASE_URL}/api/v1/warp/register", p).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                try {
                    val body = JSONObject().put("public_key", pubB64).toString().toByteArray(Charsets.UTF_8)
                    conn.outputStream.use { it.write(body) }
                    if (conn.responseCode !in 200..299) continue
                    val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val resArr = o.optJSONArray("reserved")
                    val reserved = if (resArr != null && resArr.length() >= 3) {
                        listOf(resArr.optInt(0, 0), resArr.optInt(1, 0), resArr.optInt(2, 0))
                    } else listOf(0, 0, 0)

                    var epHost = o.optString("endpoint_host", "188.114.98.224")
                    var epPort = o.optInt("endpoint_port", 500)
                    if (epHost.isBlank() || epHost.startsWith("162.159.192.")) {
                        epHost = "188.114.98.224"
                        epPort = 500
                    }

                    return WarpAccount(
                        privateKey = privB64,
                        publicKey = pubB64,
                        deviceId = o.optString("device_id"),
                        addressV4 = o.optString("v4", "172.16.0.2"),
                        addressV6 = o.optString("v6"),
                        peerPublicKey = o.optString("peer_public_key", "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="),
                        endpointHost = epHost,
                        endpointPort = if (epPort > 0) epPort else 500,
                        reserved = reserved,
                        warpActivated = true
                    )
                } finally {
                    conn.disconnect()
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun patchCloudflareWarpEnabledViaTls(regId: String, regToken: String, localHttpProxyPort: Int): String? {
        return try {
            val sslFactory = javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory
            val rawSock = if (localHttpProxyPort > 0) {
                java.net.Socket().apply {
                    soTimeout = 9000
                    connect(java.net.InetSocketAddress("127.0.0.1", localHttpProxyPort), 6000)
                    getOutputStream().write("CONNECT api.cloudflareclient.com:443 HTTP/1.1\r\nHost: api.cloudflareclient.com:443\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    getOutputStream().flush()
                    val hdrBuf = StringBuilder()
                    val ins = getInputStream()
                    while (!hdrBuf.endsWith("\r\n\r\n") && hdrBuf.length < 2048) {
                        val b = ins.read()
                        if (b < 0) break
                        hdrBuf.append(b.toChar())
                    }
                    if (!hdrBuf.startsWith("HTTP/1.1 200") && !hdrBuf.startsWith("HTTP/1.0 200")) {
                        close()
                        return null
                    }
                }
            } else {
                val ips = ResilientDnsHttps.resolveHostIps("api.cloudflareclient.com")
                val targetIp = ips.firstOrNull() ?: "104.16.80.230"
                java.net.Socket().apply {
                    soTimeout = 9000
                    connect(java.net.InetSocketAddress(targetIp, 443), 6000)
                }
            }

            (sslFactory.createSocket(rawSock, "api.cloudflareclient.com", 443, true) as javax.net.ssl.SSLSocket).use { tls ->
                tls.soTimeout = 9000
                val params = tls.sslParameters
                params.serverNames = listOf(javax.net.ssl.SNIHostName("api.cloudflareclient.com"))
                tls.sslParameters = params
                tls.startHandshake()

                val bodyBytes = "{\"warp_enabled\":true}".toByteArray(Charsets.UTF_8)
                val reqStr = buildString {
                    append("PATCH /v0a2158/reg/$regId HTTP/1.1\r\n")
                    append("Host: api.cloudflareclient.com\r\n")
                    append("User-Agent: okhttp/3.12.1\r\n")
                    append("CF-Client-Version: a-6.30-3596\r\n")
                    append("Authorization: Bearer $regToken\r\n")
                    append("Content-Type: application/json; charset=UTF-8\r\n")
                    append("Content-Length: ${bodyBytes.size}\r\n")
                    append("Connection: close\r\n\r\n")
                }
                tls.outputStream.write(reqStr.toByteArray(Charsets.US_ASCII))
                tls.outputStream.write(bodyBytes)
                tls.outputStream.flush()

                val fullResp = tls.inputStream.bufferedReader(Charsets.UTF_8).readText()
                val splitIdx = fullResp.indexOf("\r\n\r\n")
                if (splitIdx > 0 && fullResp.startsWith("HTTP/1.1 200")) {
                    val rawBody = fullResp.substring(splitIdx + 4).trim()
                    val jsonStart = rawBody.indexOf('{')
                    val jsonEnd = rawBody.lastIndexOf('}')
                    if (jsonStart >= 0 && jsonEnd > jsonStart) rawBody.substring(jsonStart, jsonEnd + 1) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun tryRegisterDirectCloudflare(privB64: String, pubB64: String, localHttpProxyPort: Int): WarpAccount? {
        val ports = if (localHttpProxyPort > 0) listOf(localHttpProxyPort, 0) else listOf(0)
        for (p in ports) {
            try {
                val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val payload = JSONObject()
                    .put("key", pubB64)
                    .put("install_id", "")
                    .put("fcm_token", "")
                    .put("tos", sdf.format(Date()))
                    .put("model", "Android")
                    .put("type", "Android")
                    .put("locale", "en_US")

                val conn = openRegConnection("https://api.cloudflareclient.com/v0a2158/reg", p).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("User-Agent", "okhttp/3.12.1")
                    setRequestProperty("CF-Client-Version", "a-6.30-3596")
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                var respText: String
                try {
                    conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    if (conn.responseCode !in 200..299) continue
                    respText = conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }

                val initRoot = JSONObject(respText)
                val regId = initRoot.optString("id")
                val regTok = initRoot.optString("token")
                if (regId.isNotBlank() && regTok.isNotBlank()) {
                    val patched = patchCloudflareWarpEnabledViaTls(regId, regTok, p)
                    if (!patched.isNullOrBlank()) {
                        respText = patched
                    }
                }

                val root = JSONObject(respText)
                val cfg = root.getJSONObject("config")
                val addrs = cfg.getJSONObject("interface").getJSONObject("addresses")
                val peers = cfg.optJSONArray("peers")
                val peerPub = peers?.optJSONObject(0)?.optString("public_key")
                    ?.ifBlank { "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=" }
                    ?: "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="

                val cid = cfg.optString("client_id")
                val reserved = if (cid.isNotBlank()) {
                    try {
                        val raw = Base64.decode(cid, Base64.DEFAULT)
                        if (raw.size >= 3) listOf(raw[0].toInt() and 0xFF, raw[1].toInt() and 0xFF, raw[2].toInt() and 0xFF)
                        else listOf(0, 0, 0)
                    } catch (_: Exception) {
                        listOf(0, 0, 0)
                    }
                } else listOf(0, 0, 0)

                return WarpAccount(
                    privateKey = privB64,
                    publicKey = pubB64,
                    deviceId = root.optString("id"),
                    addressV4 = addrs.optString("v4", "172.16.0.2"),
                    addressV6 = addrs.optString("v6"),
                    peerPublicKey = peerPub,
                    endpointHost = "188.114.98.224",
                    endpointPort = 500,
                    reserved = reserved,
                    warpActivated = true
                )
            } catch (_: Exception) {
            }
        }
        return null
    }
}
