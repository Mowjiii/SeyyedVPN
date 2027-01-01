package com.seyyedvpn.client.core

import android.util.Base64
import com.seyyedvpn.client.model.ServerProfile
import org.json.JSONObject
import java.net.URLDecoder
import java.util.TreeMap

object V2RayLinkParser {

    private val multiplierSuffix = Regex("""(?:^|\||•|\s)\s*\[?(\d+(?:\.\d+)?)\s*[xX×]\]?(?=\s|$|[|•])""")

    private val schemes = listOf("vless://", "vmess://", "trojan://", "ss://", "sudoku://", "ssh://", "aether://")

    data class ParseResult(
        val profiles: List<ServerProfile>,
        val subscriptionUrls: List<String>
    )

    fun parseInput(rawInput: String, groupName: String = "Manual", subscriptionId: String = ""): ParseResult {
        val profiles = mutableListOf<ServerProfile>()
        val subUrls = mutableListOf<String>()

        if (rawInput.isBlank()) return ParseResult(profiles, subUrls)
        var text = rawInput.trim()

        if (!text.contains("://")) {
            val decoded = tryDecodeBase64(text)
            if (!decoded.isNullOrBlank() && decoded.contains("://")) {
                text = decoded
            }
        }

        val lines = text.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        for (rawLine in lines) {
            val hashIdx = rawLine.indexOf('#')
            val beforeHash = if (hashIdx >= 0) rawLine.substring(0, hashIdx) else rawLine
            val tokens = if (beforeHash.contains(' ') && rawLine.contains("://")) {
                rawLine.split(' ').map { it.trim() }.filter { it.isNotEmpty() }
            } else {
                listOf(rawLine)
            }

            for (line in tokens) {
                if (line.startsWith("https://", true) || line.startsWith("http://", true)) {
                    subUrls.add(line)
                    continue
                }
                parseSingleLink(line, groupName, subscriptionId)?.let { profiles.add(it) }
            }
        }

        return ParseResult(profiles, subUrls)
    }

    fun parseSingleLink(linkRaw: String, groupName: String = "Manual", subscriptionId: String = ""): ServerProfile? {
        val link = linkRaw.trim()
        if (schemes.none { link.startsWith(it, ignoreCase = true) }) return null

        return try {
            when {
                link.startsWith("vmess://", true) -> parseVmess(link, groupName, subscriptionId)
                link.startsWith("vless://", true) -> parseVlessOrTrojan(link, "vless", groupName, subscriptionId)
                link.startsWith("trojan://", true) -> parseVlessOrTrojan(link, "trojan", groupName, subscriptionId)
                link.startsWith("ss://", true) -> parseShadowsocks(link, groupName, subscriptionId)
                link.startsWith("sudoku://", true) -> parseSudoku(link, groupName, subscriptionId)
                link.startsWith("ssh://", true) -> parseSsh(link, groupName, subscriptionId)
                link.startsWith("aether://", true) -> parseAether(link, groupName, subscriptionId)
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseAether(link: String, groupName: String, subscriptionId: String): ServerProfile? {
        val parsed = AetherBridgeHelper.parseUri(link) ?: return null
        val host = parsed.endpointHost.ifBlank { "162.159.198.1" }
        val port = if (parsed.endpointPort > 0) parsed.endpointPort else if (parsed.transport == "h2") 443 else 8443
        val (detectedCc, cleanName) = CountryDetector.detectAndClean(parsed.remark, host)
        val cc = if (parsed.region.length == 2) {
            parsed.region
        } else {
            detectedCc.ifBlank { "GL" }
        }
        val secBadge = if (parsed.psiphon != "off") "${parsed.protocol}+psiphon" else parsed.protocol
        val hashIdx = link.indexOf('#')
        val uriWithoutFrag = (if (hashIdx >= 0) link.substring(0, hashIdx) else link).trim()
        return ServerProfile(
            protocol = "aether",
            name = cleanName.ifBlank { "Aether MASQUE" },
            countryCode = cc,
            address = host,
            port = port,
            uuidOrPassword = uriWithoutFrag,
            network = parsed.transport,
            security = secBadge,
            sni = parsed.masqueSni.ifBlank { AetherBridgeHelper.DEFAULT_MASQUE_SNI },
            rawUri = link,
            groupName = groupName,
            subscriptionId = subscriptionId
        )
    }

    private fun parseSsh(link: String, groupName: String, subscriptionId: String): ServerProfile? {
        val uri = java.net.URI(link)
        val host = (uri.host ?: "").trim('[', ']')
        if (host.isBlank()) return null
        val port = if (uri.port > 0) uri.port else 22
        val rawUserInfo = uri.rawUserInfo ?: ""
        val colon = rawUserInfo.indexOf(':')
        val user = if (colon >= 0) safeUnescape(rawUserInfo.substring(0, colon)) else safeUnescape(rawUserInfo).ifBlank { "root" }
        val pass = if (colon >= 0) safeUnescape(rawUserInfo.substring(colon + 1)) else ""

        val qMap = mutableMapOf<String, String>()
        (uri.rawQuery ?: "").split('&').forEach { part ->
            val eq = part.indexOf('=')
            if (eq > 0) qMap[safeUnescape(part.substring(0, eq)).lowercase()] = safeUnescape(part.substring(eq + 1))
        }
        val transport = (qMap["transport"] ?: "direct").lowercase().let { if (it in listOf("direct", "ws", "wss")) it else "direct" }
        val wsPath = (qMap["path"] ?: "/ssh-ws").ifBlank { "/ssh-ws" }
        val sni = (qMap["sni"] ?: host).ifBlank { host }
        val insecure = qMap["insecure"] == "1" || qMap["insecure"].equals("true", true)

        val rawRemark = (uri.rawFragment?.let { safeUnescape(it) } ?: "").ifBlank { "SSH ($host)" }
        val (country, cleanName) = CountryDetector.detectAndClean(rawRemark, host)
        return ServerProfile(
            protocol = "ssh",
            name = cleanName,
            countryCode = country,
            address = host,
            port = port,
            method = user.ifBlank { "root" },
            uuidOrPassword = pass,
            network = transport,
            path = wsPath,
            sni = sni,
            security = if (transport == "wss") "tls" else "none",
            allowInsecure = insecure,
            rawUri = link,
            groupName = groupName,
            subscriptionId = subscriptionId
        )
    }

    private fun parseSudoku(link: String, groupName: String, subscriptionId: String): ServerProfile? {
        var body = link.substring("sudoku://".length).trim()
        var extRemark = ""
        val hashIdx = body.indexOf('#')
        if (hashIdx >= 0) {
            extRemark = safeUnescape(body.substring(hashIdx + 1))
            body = body.substring(0, hashIdx).trim()
        }
        if (body.isBlank()) return null
        val json = tryDecodeBase64(body) ?: return null
        val obj = JSONObject(json)
        val host = obj.optString("h", "").trim()
        val port = obj.optInt("p", 0)
        if (host.isBlank() || port <= 0) return null
        val rawRemark = extRemark.ifBlank { "Sudoku ($host)" }
        val (country, cleanName) = CountryDetector.detectAndClean(rawRemark, host)
        return ServerProfile(
            protocol = "sudoku",
            name = cleanName,
            countryCode = country,
            address = host,
            port = port,
            uuidOrPassword = body,
            network = "ascii",
            security = "sudoku",
            rawUri = link,
            groupName = groupName,
            subscriptionId = subscriptionId
        )
    }

    fun buildSshLink(p: ServerProfile): String {
        val u = java.net.URLEncoder.encode(p.method.ifBlank { "root" }, "UTF-8")
        val pw = java.net.URLEncoder.encode(p.uuidOrPassword, "UTF-8")
        val hostPart = if (p.address.contains(":") && !p.address.startsWith("[")) "[${p.address}]" else p.address
        val tr = p.network.lowercase().ifBlank { "direct" }
        val params = mutableListOf("transport=$tr")
        if (tr == "ws" || tr == "wss") {
            val pathVal = p.path.ifBlank { "/ssh-ws" }
            params.add("path=${java.net.URLEncoder.encode(pathVal, "UTF-8")}")
            if (p.sni.isNotBlank()) params.add("sni=${java.net.URLEncoder.encode(p.sni, "UTF-8")}")
            if (p.allowInsecure) params.add("insecure=1")
        }
        return "ssh://$u:$pw@$hostPart:${p.port}?${params.joinToString("&")}"
    }

    fun buildSudokuLinkWithPort(base64Payload: String, localMixedPort: Int): String {
        val json = tryDecodeBase64(base64Payload) ?: return "sudoku://$base64Payload"
        return try {
            val obj = JSONObject(json)
            obj.put("m", localMixedPort)
            val b64 = Base64.encodeToString(
                obj.toString().toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            "sudoku://$b64"
        } catch (_: Exception) {
            "sudoku://$base64Payload"
        }
    }

    private fun parseVmess(link: String, groupName: String, subscriptionId: String): ServerProfile? {
        var body = link.substring("vmess://".length).trim()
        if (!body.contains("@")) {
            var extRemark = ""
            val hashIdx = body.indexOf('#')
            if (hashIdx >= 0) {
                extRemark = safeUnescape(body.substring(hashIdx + 1))
                body = body.substring(0, hashIdx)
            }

            val jsonStr = tryDecodeBase64(body) ?: return null
            if (!jsonStr.trimStart().startsWith("{")) return null

            val obj = JSONObject(jsonStr)
            val host = obj.optString("add", "").trim()
            val port = obj.optString("port", "443").toIntOrNull() ?: 443
            val uuid = obj.optString("id", "").trim()
            if (host.isEmpty() || uuid.isEmpty()) return null

            val rawRemark = obj.optString("ps", "").ifBlank { extRemark }
            if (CountryDetector.isDummyInfoProfile(rawRemark, host, port)) return null
            val headerType = obj.optString("type", "none")
            val net = normalizeNetwork(obj.optString("net", "tcp"), headerType)
            val tlsVal = obj.optString("tls", "").lowercase()
            val security = if (tlsVal == "tls" || tlsVal == "true" || tlsVal == "1") "tls" else "none"
            val hostHeader = obj.optString("host", "")
            var sni = obj.optString("sni", "")
            if (sni.isBlank() && security == "tls") {
                sni = hostHeader.ifBlank { host }
            }

            val (country, cleanName) = CountryDetector.detectAndClean(rawRemark, host)
            return ServerProfile(
                name = cleanName,
                countryCode = country,
                protocol = "vmess",
                address = host,
                port = port,
                uuidOrPassword = uuid,
                alterId = obj.optString("aid", "0").toIntOrNull() ?: 0,
                method = obj.optString("scy", "auto").ifBlank { "auto" },
                network = net,
                headerType = headerType,
                hostHeader = hostHeader,
                path = obj.optString("path", ""),
                serviceName = obj.optString("path", ""),
                security = security,
                sni = sni,
                fingerprint = obj.optString("fp", "chrome").ifBlank { "chrome" },
                alpn = obj.optString("alpn", ""),
                allowInsecure = obj.optString("allowInsecure", "") in listOf("1", "true"),
                rawUri = link,
                groupName = groupName,
                subscriptionId = subscriptionId
            )
        }
        return parseVlessOrTrojan(link, "vmess", groupName, subscriptionId)
    }

    private fun parseVlessOrTrojan(
        link: String,
        protocol: String,
        groupName: String,
        subscriptionId: String
    ): ServerProfile? {
        val parts = splitStandardUri(link) ?: return null
        if (CountryDetector.isDummyInfoProfile(parts.remark, parts.host, parts.port)) return null
        val label = java.text.Normalizer.normalize(parts.remark, java.text.Normalizer.Form.NFKC)
            .replace(Regex("""[\u200e\u200f\u2066-\u2069]"""), "")
        if (label.contains("👤 حساب من") || label.contains("🔄 لینک اشتراک")) return null
        val multiplier = multiplierSuffix.findAll(label).lastOrNull()?.groupValues?.get(1)?.toDoubleOrNull()
        val defaultSec = if (protocol == "trojan") "tls" else "none"
        var sec = (parts.query["security"] ?: defaultSec).lowercase()
        if (sec == "xtls") sec = "tls"
        if (sec !in listOf("none", "tls", "reality")) {
            sec = if (!parts.query["pbk"].isNullOrBlank()) "reality" else defaultSec
        }

        val rawType = parts.query["type"] ?: "tcp"
        val headerType = parts.query["headerType"] ?: "none"
        val net = normalizeNetwork(rawType, headerType)

        val hostHeader = parts.query["host"] ?: ""
        var sni = parts.query["sni"] ?: parts.query["peer"] ?: ""
        if (sni.isBlank() && sec in listOf("tls", "reality")) {
            sni = hostHeader.ifBlank { parts.host }
        }

        val path = parts.query["path"] ?: ""
        val serviceName = parts.query["serviceName"] ?: path.trimStart('/')
        val insecure = (parts.query["allowInsecure"] in listOf("1", "true")) ||
                (parts.query["insecure"] in listOf("1", "true"))

        val (country, cleanName) = CountryDetector.detectAndClean(parts.remark, parts.host)

        return ServerProfile(
            name = cleanName,
            countryCode = country,
            protocol = protocol,
            trafficMultiplier = multiplier?.takeIf { it.isFinite() } ?: 1.0,
            address = parts.host,
            port = parts.port,
            uuidOrPassword = safeUnescape(parts.userInfo),
            method = (parts.query["encryption"] ?: "none").ifBlank { "none" },
            flow = parts.query["flow"] ?: "",
            network = net,
            headerType = headerType,
            hostHeader = hostHeader,
            path = path,
            serviceName = serviceName,
            security = sec,
            sni = sni,
            fingerprint = (parts.query["fp"] ?: "chrome").ifBlank { "chrome" },
            alpn = parts.query["alpn"] ?: "",
            allowInsecure = insecure,
            pinnedPeerCertSha256 = (
                parts.query["pcs"]
                    ?: parts.query["pinSHA256"]
                    ?: parts.query["pinsha256"]
                    ?: parts.query["pinnedPeerCertSha256"]
                    ?: parts.query["pinnedpeercertsha256"]
                    ?: ""
                ).trim(),
            verifyPeerCertByName = (
                parts.query["vcn"]
                    ?: parts.query["verifyPeerCertByName"]
                    ?: parts.query["verifypeercertbyname"]
                    ?: ""
                ).trim(),
            realityPublicKey = parts.query["pbk"] ?: "",
            realityShortId = parts.query["sid"] ?: "",
            realityPqv = parts.query["pqv"] ?: "",
            spiderX = parts.query["spx"] ?: "",
            xhttpMode = parts.query["mode"] ?: "",
            rawUri = link,
            groupName = groupName,
            subscriptionId = subscriptionId
        )
    }

    private fun parseShadowsocks(link: String, groupName: String, subscriptionId: String): ServerProfile? {
        var rest = link.substring("ss://".length).trim()
        var remark = ""
        val hashIdx = rest.indexOf('#')
        if (hashIdx >= 0) {
            remark = safeUnescape(rest.substring(hashIdx + 1))
            rest = rest.substring(0, hashIdx)
        }
        val qIdx = rest.indexOf('?')
        if (qIdx >= 0) rest = rest.substring(0, qIdx)

        if (!rest.contains("@")) {
            rest = tryDecodeBase64(rest)?.trim() ?: return null
        }

        val atIdx = rest.lastIndexOf('@')
        if (atIdx <= 0) return null

        var userPart = rest.substring(0, atIdx)
        val hostPortPart = rest.substring(atIdx + 1)

        if (!userPart.contains(":")) {
            val dec = tryDecodeBase64(safeUnescape(userPart))
            userPart = if (!dec.isNullOrBlank() && dec.contains(":")) dec else safeUnescape(userPart)
        } else {
            userPart = safeUnescape(userPart)
        }

        val colon = userPart.indexOf(':')
        if (colon <= 0) return null
        val method = userPart.substring(0, colon).trim()
        val password = userPart.substring(colon + 1)

        val (host, port) = parseHostPort(hostPortPart) ?: return null
        if (CountryDetector.isDummyInfoProfile(remark, host, port)) return null
        val (country, cleanName) = CountryDetector.detectAndClean(remark, host)

        return ServerProfile(
            name = cleanName,
            countryCode = country,
            protocol = "shadowsocks",
            address = host,
            port = port,
            method = method,
            uuidOrPassword = password,
            network = "tcp",
            security = "none",
            rawUri = link,
            groupName = groupName,
            subscriptionId = subscriptionId
        )
    }

    private data class UriParts(
        val userInfo: String,
        val host: String,
        val port: Int,
        val query: Map<String, String>,
        val remark: String
    )

    private fun splitStandardUri(link: String): UriParts? {
        val schemeIdx = link.indexOf("://")
        if (schemeIdx < 0) return null
        var rest = link.substring(schemeIdx + 3)

        var remark = ""
        val hashIdx = rest.indexOf('#')
        if (hashIdx >= 0) {
            remark = safeUnescape(rest.substring(hashIdx + 1))
            rest = rest.substring(0, hashIdx)
        }

        var queryStr = ""
        val qIdx = rest.indexOf('?')
        if (qIdx >= 0) {
            queryStr = rest.substring(qIdx + 1)
            rest = rest.substring(0, qIdx)
        }
        rest = rest.trimEnd('/')

        val atIdx = rest.lastIndexOf('@')
        if (atIdx <= 0) return null
        val userInfo = rest.substring(0, atIdx)
        val (host, port) = parseHostPort(rest.substring(atIdx + 1)) ?: return null

        val qMap = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
        if (queryStr.isNotBlank()) {
            for (pair in queryStr.split('&')) {
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val k = safeUnescape(pair.substring(0, eq)).trim()
                    val v = safeUnescape(pair.substring(eq + 1)).trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) qMap[k] = v
                }
            }
        }

        return UriParts(userInfo, host, port, qMap, remark)
    }

    private fun parseHostPort(raw: String): Pair<String, Int>? {
        var hp = raw.trim()
        val slash = hp.indexOf('/')
        if (slash >= 0) hp = hp.substring(0, slash)
        if (hp.isEmpty()) return null

        if (hp.startsWith("[")) {
            val close = hp.indexOf(']')
            if (close <= 1) return null
            val host = hp.substring(1, close)
            val port = if (close + 1 < hp.length && hp[close + 1] == ':') {
                hp.substring(close + 2).split(',', '-').firstOrNull()?.toIntOrNull() ?: 443
            } else 443
            return host to port
        }

        val colon = hp.lastIndexOf(':')
        return if (colon > 0) {
            val host = hp.substring(0, colon).trim()
            val port = hp.substring(colon + 1).split(',', '-').firstOrNull()?.trim()?.toIntOrNull() ?: 443
            if (host.isEmpty() || port !in 1..65535) null else (host to port)
        } else {
            hp to 443
        }
    }

    private fun normalizeNetwork(rawNet: String, headerType: String): String {
        val n = rawNet.trim().lowercase()
        if ((n == "tcp" || n == "raw") && headerType.equals("http", ignoreCase = true)) {
            return "tcp-http"
        }
        return when (n) {
            "ws", "websocket" -> "ws"
            "grpc", "gun" -> "grpc"
            "httpupgrade" -> "httpupgrade"
            "xhttp", "splithttp" -> "xhttp"
            else -> "tcp"
        }
    }

    fun safeUnescape(s: String): String {
        return try {
            URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            s
        }
    }

    fun tryDecodeBase64(raw: String): String? {
        if (raw.isBlank()) return null
        return try {
            var cleaned = raw.trim()
                .replace("\r", "")
                .replace("\n", "")
                .replace(" ", "")
                .replace('-', '+')
                .replace('_', '/')
            val mod = cleaned.length % 4
            if (mod == 2) cleaned += "=="
            else if (mod == 3) cleaned += "="
            else if (mod == 1) return null

            val bytes = Base64.decode(cleaned, Base64.DEFAULT)
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
