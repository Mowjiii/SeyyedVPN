package com.seyyedvpn.client.core

import android.content.Context
import android.os.SystemClock
import com.seyyedvpn.client.model.ServerProfile
import com.seyyedvpn.client.service.VpnStateBus
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLDecoder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.InflaterInputStream

data class ParsedAetherConfig(
    val endpointHost: String = "",
    val endpointPort: Int = 0,
    val protocol: String = "masque",
    val transport: String = "h3",
    val scan: String = "balanced",
    val ipVersion: String = "both",
    val noize: String = "auto",
    val opener: String = "auto",
    val masqueSni: String = "",
    val fingerprint: String = "chrome",
    val fragment: Boolean = false,
    val fragmentSize: String = "",
    val fragmentDelay: String = "",
    val ech: Boolean = false,
    val echDns: String = "",
    val echDomain: String = "",
    val handshakeVia: String = "",
    val outerHop: String = "",
    val innerHop: String = "",
    val nat64: String = "",
    val dns: String = "",
    val exitLoc: String = "",
    val psiphon: String = "off",
    val psiphonMode: String = "direct",
    val psiphonTactics: String = "auto",
    val cdnIps: String = "",
    val cdnSni: String = "",
    val cdnSets: String = "",
    val region: String = "",
    val psiphonBundled: Boolean = true,
    val tor: String = "off",
    val torBridges: String = "auto",
    val torRelays: String = "auto",
    val bridgeLinesRaw: String = "",
    val remark: String = "Aether"
) {
    val overMasque: Boolean get() = protocol == "masque" || protocol == "mim" || protocol == "wg-over-masque"
    val twoHops: Boolean get() = protocol == "gool" || protocol == "mim" || protocol == "wg-over-masque"
    val masqueOverH2: Boolean get() = overMasque && (transport == "h2" || psiphon == "reverse" || tor == "reverse")
    val usesPsiphon: Boolean get() = psiphon != "off" || handshakeVia.length == 2
}

internal class AetherTransportFailure : java.io.IOException("Aether tunnel timed out")

object AetherBridgeHelper {
    // Retries are scoped to one connection. The stored URI and chain parameters stay intact.
    fun transportAttempts(cfg: ParsedAetherConfig): List<ParsedAetherConfig> {
        if (!cfg.overMasque || cfg.transport != "h3" || cfg.masqueOverH2 ||
            cfg.psiphon == "only" || cfg.tor == "only") return listOf(cfg)
        // 8443 is the H3 default. Retain any explicitly configured nonstandard peer port.
        val port = if (cfg.endpointPort == 8443) 443 else cfg.endpointPort
        return listOf(cfg, cfg.copy(transport = "h2", endpointPort = port))
    }


    const val DEFAULT_MASQUE_SNI = "www.chess.com"
    private const val DEFAULT_ECH_DNS = "udp://1.1.1.1"
    private const val DEFAULT_ECH_DOMAIN = "cloudflare-ech.com"

    private const val PSIPHON_OVERLAY_JSON =
        """{"DNSResolverAlternateServers": ["1.1.1.1", "1.0.0.1", "8.8.8.8", "8.8.4.4"]}"""

    private const val CHROME_EIGHT_SIGALGS =
        "ecdsa_secp256r1_sha256:rsa_pss_rsae_sha256:rsa_pkcs1_sha256:" +
            "ecdsa_secp384r1_sha384:rsa_pss_rsae_sha384:rsa_pkcs1_sha384:rsa_pss_rsae_sha512:rsa_pkcs1_sha512"

    private const val CHROME_TRUST_ANCHORS =
        "44947.2.1:44947.2.6:44947.2.13:44947.2.14:44947.2.15:44947.2.18:44947.2.19:" +
            "44947.2.20:52580.200109.1.7:52580.200109.1.8:52580.200109.1.9:52580.200109.1.10:52580.200109.1.11:" +
            "52580.200109.1.12:52580.200109.1.13:52580.200109.1.18:52580.200109.1.19:11129.9.1:11129.9.4:11129.9.5:" +
            "11129.9.6:11129.9.7:11129.9.8:11129.9.10:11129.9.11:11129.9.12:11129.9.13:11129.9.15"

    private const val PSIPHON_SIGNING_KEY =
        "MIICIDANBgkqhkiG9w0BAQEFAAOCAg0AMIICCAKCAgEAt7Ls+/39r+T6zNW7GiVpJfzq/xvL9SBH" +
            "5rIFnk0RXYEYavax3WS6HOD35eTAqn8AniOwiH+DOkvgSKF2caqk/y1dfq47Pdymtwzp9ikpB1C5" +
            "OfAysXzBiwVJlCdajBKvBZDerV1cMvRzCKvKwRmvDmHgphQQ7WfXIGbRbmmk6opMBh3roE42Kcot" +
            "LFtqp0RRwLtcBRNtCdsrVsjiI1Lqz/lH+T61sGjSjQ3CHMuZYSQJZo/KrvzgQXpkaCTdbObxHqb6" +
            "/+i1qaVOfEsvjoiyzTxJADvSytVtcTjijhPEV6XskJVHE1Zgl+7rATr/pDQkw6DPCNBS1+Y6fy7G" +
            "stZALQXwEDN/qhQI9kWkHijT8ns+i1vGg00Mk/6J75arLhqcodWsdeG/M/moWgqQAnlZAGVtJI1O" +
            "geF5fsPpXu4kctOfuZlGjVZXQNW34aOzm8r8S0eVZitPlbhcPiR4gT/aSMz/wd8lZlzZYsje/Jr8" +
            "u/YtlwjjreZrGRmG8KMOzukV3lLmMppXFMvl4bxv6YFEmIuTsOhbLTwFgh7KYNjodLj/LsqRVfwz" +
            "31PgWQFTEPICV7GCvgVlPRxnofqKSjgTWI4mxDhBpVcATvaoBl1L/6WLbFvBsoAUBItWwctO2xal" +
            "KxF5szhGm8lccoc5MZr8kfE0uxMgsxz4er68iCID+rsCAQM="

    private val torTransports = listOf("obfs4", "snowflake", "webtunnel", "meek_lite", "obfs3", "scramblesuit")
    private val androidCertDirs = listOf("/apex/com.android.conscrypt/cacerts", "/system/etc/security/cacerts")

    fun resolveProfileUri(profile: ServerProfile): String {
        val raw = profile.rawUri.trim()
        if (raw.startsWith("aether://", ignoreCase = true)) return raw
        val stored = profile.uuidOrPassword.trim()
        if (stored.startsWith("aether://", ignoreCase = true)) return stored
        if (stored.contains("?")) return "aether://$stored"

        // Fallback reconstruction for profiles synced before vault URI persistence
        val proto = stored.lowercase(Locale.ROOT).takeIf {
            it in setOf("masque", "wg", "gool", "mim", "wg-over-masque")
        } ?: "masque"
        val tr = if (profile.network.equals("h2", ignoreCase = true)) "h2" else "h3"
        val ep = if (profile.address.isNotBlank() && profile.port > 0) "${profile.address.trim()}:${profile.port}" else ""
        val usePsi = profile.security.contains("psiphon", ignoreCase = true)
        val reg = profile.countryCode.trim().uppercase(Locale.ROOT).takeIf { it.length == 2 && it != "GL" } ?: ""
        val sb = StringBuilder("aether://$ep?protocol=$proto&scan=balanced&ip=both&transport=$tr")
        if (profile.sni.isNotBlank() && !profile.sni.equals(DEFAULT_MASQUE_SNI, ignoreCase = true)) {
            sb.append("&sni=").append(profile.sni.trim())
        }
        if (usePsi) {
            sb.append("&psiphon=chain&psiphon_mode=direct")
            if (reg.isNotEmpty()) sb.append("&region=").append(reg)
        }
        return sb.toString()
    }

    fun parseUri(rawLink: String?): ParsedAetherConfig? {
        val text = rawLink?.trim() ?: return null
        if (!text.startsWith("aether://", ignoreCase = true)) return null

        var rest = text.substring("aether://".length)
        var remark = "Aether"
        val hashIdx = rest.indexOf('#')
        if (hashIdx >= 0) {
            val frag = safeUnescape(rest.substring(hashIdx + 1)).trim()
            if (frag.isNotEmpty()) remark = frag
            rest = rest.substring(0, hashIdx)
        }

        var authority = rest
        var queryStr = ""
        val qIdx = rest.indexOf('?')
        if (qIdx >= 0) {
            authority = rest.substring(0, qIdx)
            queryStr = rest.substring(qIdx + 1)
        }
        authority = authority.trim().trimEnd('/')

        var host = ""
        var port = 0
        if (authority.isNotBlank()) {
            val atIdx = authority.lastIndexOf('@')
            val srv = if (atIdx >= 0) authority.substring(atIdx + 1) else authority
            if (srv.startsWith("[")) {
                val close = srv.indexOf(']')
                if (close > 1) {
                    host = srv.substring(1, close)
                    if (close + 2 < srv.length && srv[close + 1] == ':') {
                        port = srv.substring(close + 2).toIntOrNull() ?: 0
                    }
                }
            } else {
                val colon = srv.lastIndexOf(':')
                val maybePort = if (colon > 0) srv.substring(colon + 1).toIntOrNull() else null
                if (colon > 0 && maybePort != null) {
                    host = srv.substring(0, colon).trim()
                    port = maybePort
                } else {
                    host = srv.trim()
                }
            }
        }

        val q = mutableMapOf<String, String>()
        queryStr.split('&').forEach { part ->
            val eq = part.indexOf('=')
            if (eq > 0) {
                q[safeUnescape(part.substring(0, eq)).trim().lowercase(Locale.ROOT)] =
                    safeUnescape(part.substring(eq + 1)).trim()
            }
        }

        val proto = normIn(q, "protocol", "masque", setOf("masque", "wg", "gool", "mim", "wg-over-masque"))
        val transport = normIn(q, "transport", "h3", setOf("h3", "h2"))
        var scan = normIn(q, "scan", "balanced", setOf("turbo", "balanced", "thorough", "verified", "ironclad", "stealth"))
        if (scan == "stealth") scan = "verified"
        val ip = normIn(q, "ip", "v4", setOf("v4", "v6", "both"))
        val noize = normIn(q, "noize", "auto", setOf("auto", "off", "light", "firewall", "balanced", "gfw", "aggressive"))
        val opener = normIn(q, "opener", "auto", setOf("auto", "stun", "quic-v2", "off"))
        val psiphon = normIn(q, "psiphon", "off", setOf("off", "chain", "reverse", "only"))
        val psiphonMode = normIn(q, "psiphon_mode", "auto", setOf("auto", "cdn", "direct"))
        val psiphonTactics = normIn(q, "psiphon_tactics", "auto", setOf("auto", "on", "off"))
        val tor = normIn(q, "tor", "off", setOf("off", "chain", "reverse", "only"))
        val torBridges = normIn(q, "tor_bridges", "auto", setOf("auto", "first", "never", "own"))
        val torRelays = normIn(q, "tor_relays", "auto", setOf("auto", "only", "off"))

        val rawReg = cleanValue(q, "region").uppercase(Locale.ROOT)
        val region = if (rawReg.length == 2 && rawReg.all { it in 'A'..'Z' }) rawReg else ""

        val rawHv = cleanValue(q, "handshake_via").uppercase(Locale.ROOT)
        val hv = if (rawHv.length == 2 && rawHv.all { it in 'A'..'Z' }) rawHv else ""

        return ParsedAetherConfig(
            endpointHost = host,
            endpointPort = if (port in 1..65535) port else 0,
            protocol = proto,
            transport = transport,
            scan = scan,
            ipVersion = ip,
            noize = noize,
            opener = opener,
            masqueSni = cleanValue(q, "sni"),
            fingerprint = cleanValue(q, "fingerprint").lowercase(Locale.ROOT).ifBlank { "chrome" },
            fragment = cleanValue(q, "fragment") == "1",
            fragmentSize = cleanValue(q, "fragment_size"),
            fragmentDelay = cleanValue(q, "fragment_delay"),
            ech = cleanValue(q, "ech") == "1",
            echDns = cleanValue(q, "ech_dns"),
            echDomain = cleanValue(q, "ech_domain"),
            handshakeVia = hv,
            outerHop = cleanValue(q, "outer"),
            innerHop = cleanValue(q, "inner"),
            nat64 = cleanValue(q, "nat64"),
            dns = cleanValue(q, "dns"),
            exitLoc = cleanValue(q, "exit_loc").uppercase(Locale.ROOT),
            psiphon = psiphon,
            psiphonMode = psiphonMode,
            psiphonTactics = psiphonTactics,
            cdnIps = cleanValue(q, "cdn_ips"),
            cdnSni = cleanValue(q, "cdn_sni"),
            cdnSets = cleanValue(q, "cdn_sets"),
            region = region,
            psiphonBundled = cleanValue(q, "psiphon_bundled") != "0",
            tor = tor,
            torBridges = torBridges,
            torRelays = torRelays,
            bridgeLinesRaw = q["bridges"] ?: "",
            remark = remark
        )
    }

    fun buildCliArguments(
        cfg: ParsedAetherConfig,
        dialPort: Int,
        auxPort1: Int,
        auxPort2: Int,
        psiphonEntriesPath: String?
    ): List<String> {
        val dialsPsiphon = cfg.psiphon == "chain"
        val dialsTor = cfg.tor == "chain" && !dialsPsiphon
        val ownBindPort = if (dialsPsiphon || dialsTor) auxPort1 else dialPort
        val torBindPort: Int? = when (cfg.tor) {
            "chain" -> if (dialsTor) dialPort else auxPort2
            "reverse" -> auxPort2
            else -> null
        }
        val psiphonBindPort: Int? = when (cfg.psiphon) {
            "chain" -> dialPort
            "reverse" -> 0
            else -> null
        }

        val args = mutableListOf("--bind", "127.0.0.1:$ownBindPort")
        val warpUsed = cfg.psiphon != "only" && cfg.tor != "only"

        if (warpUsed) {
            val coreProto = if (cfg.protocol == "wg-over-masque") "gool" else cfg.protocol
            args.add("--protocol")
            args.add(coreProto)
            if (cfg.protocol == "gool") args.add("--gool-classic")

            args.add("--scan")
            args.add(cfg.scan)

            if (cfg.noize != "auto" && !cfg.masqueOverH2) {
                args.add("--noize")
                args.add(cfg.noize)
            }

            args.add("--ip")
            args.add(cfg.ipVersion)

            addOpt(args, "--dns", cfg.dns)
            addOpt(args, "--exit-loc", cfg.exitLoc)

            if (cfg.overMasque) {
                args.add("--masque-sni")
                args.add(cfg.masqueSni.ifBlank { DEFAULT_MASQUE_SNI })

                if (cfg.transport == "h2") {
                    args.add("--h2")
                    if (cfg.fragment) {
                        args.add("--fragment")
                        addOpt(args, "--fragment-size", cfg.fragmentSize)
                        addOpt(args, "--fragment-delay", cfg.fragmentDelay)
                    }
                } else {
                    args.add("--h3")
                }

                if (cfg.ech) {
                    args.add("--ech")
                    args.add("auto")
                    args.add("--ech-dns")
                    args.add(cfg.echDns.ifBlank { DEFAULT_ECH_DNS })
                    args.add("--ech-domain")
                    args.add(cfg.echDomain.ifBlank { DEFAULT_ECH_DOMAIN })
                }

                appendFingerprintArgs(args, cfg.fingerprint)

                if (!cfg.masqueOverH2 && cfg.opener != "auto") {
                    args.add("--opener")
                    args.add(cfg.opener)
                }
            }

            if (cfg.handshakeVia.length == 2 && cfg.overMasque && !cfg.masqueOverH2) {
                addOpt(args, "--handshake-via", cfg.handshakeVia)
            }

            if (cfg.protocol == "wg-over-masque") {
                addOpt(args, "--peer", cfg.outerHop)
                addOpt(args, "--gool-peer", cfg.innerHop)
                if (cfg.nat64.isNotBlank() && !cfg.nat64.equals("auto", ignoreCase = true)) {
                    addOpt(args, "--nat64", cfg.nat64)
                }
            } else if (cfg.twoHops) {
                val hopPrefix = if (cfg.protocol == "mim") "--mim" else "--wiw"
                addOpt(args, "$hopPrefix-outer", cfg.outerHop)
                addOpt(args, "$hopPrefix-inner", cfg.innerHop)
                if (cfg.outerHop.isBlank() && cfg.innerHop.isBlank()) {
                    args.add("$hopPrefix-scan")
                }
            } else if (cfg.endpointHost.isNotBlank() && cfg.endpointPort > 0) {
                val ep = if (cfg.endpointHost.contains(":") && !cfg.endpointHost.startsWith("[")) {
                    "[${cfg.endpointHost}]:${cfg.endpointPort}"
                } else {
                    "${cfg.endpointHost}:${cfg.endpointPort}"
                }
                args.add("--peer")
                args.add(ep)
            }

            args.add("--quick-reconnect")
        }

        when (cfg.tor) {
            "chain" -> args.add("--tor")
            "reverse" -> args.add("--tor-reverse")
            "only" -> args.add("--tor-only")
        }
        torBindPort?.let {
            args.add("--tor-bind")
            args.add("127.0.0.1:$it")
        }
        if (cfg.tor != "off") {
            when (cfg.torBridges) {
                "first" -> args.add("--tor-bridges")
                "never" -> args.add("--no-tor-bridges")
                "own" -> cfg.bridgeLinesRaw.split(';', '\r', '\n')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("-") }
                    .forEach { addOpt(args, "--tor-bridge", it) }
            }
            if ((cfg.torBridges == "auto" || cfg.torBridges == "first") && cfg.torRelays != "auto") {
                addOpt(args, "--tor-relays", cfg.torRelays)
            }
        }

        when (cfg.psiphon) {
            "chain" -> args.add("--psiphon")
            "reverse" -> args.add("--psiphon-reverse")
            "only" -> args.add("--psiphon-only")
        }
        psiphonBindPort?.let {
            args.add("--psiphon-bind")
            args.add("127.0.0.1:$it")
        }

        if (cfg.usesPsiphon) {
            args.add("--psiphon-mode")
            args.add(cfg.psiphonMode)
            if (cfg.psiphonMode != "direct") {
                addOpt(args, "--psiphon-cdn-ips", cfg.cdnIps)
                if (cfg.cdnIps.isNotBlank()) addOpt(args, "--psiphon-cdn-sni", cfg.cdnSni)
                addOpt(args, "--psiphon-cdn-sets", cfg.cdnSets)
            }
            if (cfg.psiphon != "off" && cfg.region.length == 2) {
                addOpt(args, "--psiphon-region", cfg.region)
            }
            when (cfg.psiphonTactics) {
                "on" -> addOpt(args, "--psiphon-tactics", "1")
                "off" -> addOpt(args, "--psiphon-tactics", "0")
            }
            if (cfg.psiphonBundled && !psiphonEntriesPath.isNullOrBlank() && File(psiphonEntriesPath).isFile) {
                args.add("--psiphon-server-entries")
                args.add(psiphonEntriesPath)
            }
        }

        args.add("--log-level")
        args.add("info")
        return args
    }

    fun startAetherSession(
        context: Context,
        cfg: ParsedAetherConfig,
        dialPort: Int = 10820,
        shouldAbort: () -> Boolean = { false }
    ): Process {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val aetherBin = File(nativeDir, "libaether.so")
        if (!aetherBin.exists()) {
            throw IllegalStateException("Aether core binary (libaether.so) not found on this device architecture")
        }
        val psiphonBin = File(nativeDir, "libpsiphon-tunnel-core.so")
        val lyrebirdBin = File(nativeDir, "liblyrebird.so")
        if (cfg.usesPsiphon && !psiphonBin.exists()) {
            throw IllegalStateException("Psiphon binary (libpsiphon-tunnel-core.so) is missing")
        }

        reapStaleHelpers(context)

        val workDir = File(context.filesDir, "aether").apply { mkdirs() }
        val psiphonDir = File(context.filesDir, "psiphon").apply { mkdirs() }
        val entriesPath = if (cfg.usesPsiphon) ensurePsiphonEntries(context, workDir) else null
        val overlayFile = File(workDir, "psiphon-overlay.json")
        try {
            if (!overlayFile.isFile || overlayFile.readText() != PSIPHON_OVERLAY_JSON) {
                overlayFile.writeText(PSIPHON_OVERLAY_JSON)
            }
        } catch (_: Exception) {
        }

        val aux1 = dialPort + 11
        val aux2 = dialPort + 12
        val cliArgs = buildCliArguments(cfg, dialPort, aux1, aux2, entriesPath)

        val cmd = ArrayList<String>(cliArgs.size + 1).apply {
            add(aetherBin.absolutePath)
            addAll(cliArgs)
        }
        val pb = ProcessBuilder(cmd)
            .directory(workDir)
            .redirectErrorStream(true)

        pb.environment().apply {
            keys.filter { it.startsWith("AETHER_", ignoreCase = true) || it.equals("RUST_LOG", ignoreCase = true) }
                .toList()
                .forEach { remove(it) }
            put("AETHER_CONFIG", File(workDir, "aether.toml").absolutePath)
            put("AETHER_MASQUE_CONFIG", File(workDir, "aether-masque.toml").absolutePath)
            put("AETHER_WG_CONFIG", File(workDir, "aether-wg.toml").absolutePath)
            put("AETHER_PSIPHON_DIR", psiphonDir.absolutePath)
            put("HOME", workDir.absolutePath)
            put("TMPDIR", context.cacheDir.absolutePath)
            put("NO_COLOR", "1")
            if (overlayFile.isFile) {
                put("AETHER_PSIPHON_CONFIG", overlayFile.absolutePath)
            }
            if (psiphonBin.exists()) {
                put("AETHER_PSIPHON_BIN", psiphonBin.absolutePath)
            }
            if (lyrebirdBin.exists()) {
                put("AETHER_TOR_PT", torTransports.joinToString(";") { "$it=${lyrebirdBin.absolutePath}" })
            }
            val certPath = androidCertDirs.filter { File(it).isDirectory }.joinToString(":")
            if (certPath.isNotEmpty()) {
                put("SSL_CERT_DIR", certPath)
            }
        }

        val proc = pb.start()
        try {
            proc.outputStream.close()
        } catch (_: Exception) {
        }

        val psiphonReadySeen = AtomicBoolean(!cfg.usesPsiphon || cfg.psiphon == "off")
        val lastErr = AtomicReference("")
        val quicTimeout = AtomicBoolean(false)
        val wakeLock = Object()

        Thread({
            try {
                proc.inputStream.bufferedReader().forEachLine { raw ->
                    val clean = raw.replace(Regex("\\x1b\\[[0-9;]*m"), "").trim()
                    if (clean.isNotEmpty()) {
                        var shouldNotify = false
                        if (clean.contains("psiphon is ready", ignoreCase = true)) {
                            psiphonReadySeen.set(true)
                            shouldNotify = true
                        } else if (psiphonReadySeen.get() && clean.contains("socks5 server listening", ignoreCase = true)) {
                            shouldNotify = true
                        }
                        if (clean.startsWith("Error:", ignoreCase = true) || clean.contains("ERROR")) {
                            lastErr.set(clean)
                        }
                        if (cfg.transport == "h3" && cfg.overMasque &&
                            (clean.contains("quic", true) || clean.contains("masque", true)) &&
                            (clean.contains("timed out", true) || clean.contains("timeout:", true))) {
                            quicTimeout.set(true)
                            shouldNotify = true
                        }
                        if (shouldNotify) {
                            synchronized(wakeLock) { wakeLock.notifyAll() }
                        }
                        VpnStateBus.appendLog("[AETHER] $clean")
                    }
                }
            } catch (_: Exception) {
            } finally {
                synchronized(wakeLock) { wakeLock.notifyAll() }
            }
        }, "aether-log-pump").apply { isDaemon = true; start() }

        try {
            val deadline = SystemClock.elapsedRealtime() + if (cfg.usesPsiphon) 34_000L else 20_000L
            var ready = false
            while (proc.isAlive && SystemClock.elapsedRealtime() < deadline) {
                if (shouldAbort()) {
                    throw kotlinx.coroutines.CancellationException("Aether connection cancelled")
                }
                if (psiphonReadySeen.get() && probesSocks5Ready(dialPort)) {
                    ready = true
                    break
                }
                if (quicTimeout.get() && !cfg.masqueOverH2) throw AetherTransportFailure()
                synchronized(wakeLock) {
                    try {
                        wakeLock.wait(95L)
                    } catch (_: InterruptedException) {
                        throw kotlinx.coroutines.CancellationException("Aether connection interrupted")
                    }
                }
            }

            if (shouldAbort()) {
                throw kotlinx.coroutines.CancellationException("Aether connection cancelled")
            }

            if (!proc.isAlive) {
                val detail = lastErr.get()
                if (quicTimeout.get() || listOf("quic", "masque", "timeout", "timed out", "handshake")
                        .any { detail.contains(it, true) }) throw AetherTransportFailure()
                throw IllegalStateException("Aether exited before startup (code " + proc.exitValue() + ")")
            }
            if (!ready) throw AetherTransportFailure()
            VpnStateBus.appendLog("[AETHER] Local bridge ready. Checking external connectivity.")
            return proc
        } catch (t: Throwable) {
            stopAetherSession(context, proc)
            throw t
        }
    }

    fun stopAetherSession(context: Context, proc: Process?) {
        if (proc != null) {
            try {
                if (proc.isAlive) {
                    proc.destroy()
                    proc.waitFor(200, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
                if (proc.isAlive) {
                    proc.destroyForcibly()
                    proc.waitFor(220, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
            } catch (_: Exception) {
                try { proc.destroyForcibly() } catch (_: Exception) {}
            }
        }
        reapStaleHelpers(context)
    }

    private fun reapStaleHelpers(context: Context) {
        try {
            val targets = setOf("libaether.so", "libpsiphon-tunnel-core.so", "liblyrebird.so")
            val procRoot = File("/proc")
            val myPid = android.os.Process.myPid()

            fun findHelperPids(): List<Int> {
                val found = mutableListOf<Int>()
                procRoot.listFiles()?.forEach { dir ->
                    val pid = dir.name.toIntOrNull() ?: return@forEach
                    if (pid == myPid) return@forEach
                    try {
                        val cmdBytes = File(dir, "cmdline").readBytes()
                        if (cmdBytes.isEmpty()) return@forEach
                        val firstArg = String(cmdBytes, Charsets.UTF_8).substringBefore('\u0000')
                        if (targets.any { firstArg.endsWith(it) } && firstArg.contains(context.packageName)) {
                            found.add(pid)
                        }
                    } catch (_: Exception) {
                    }
                }
                return found
            }

            val initialPids = findHelperPids()
            if (initialPids.isEmpty()) return
            for (pid in initialPids) {
                try { android.os.Process.killProcess(pid) } catch (_: Exception) {}
            }
            // Wait briefly for kernel to release psiphon.boltdb flock before next session starts
            val waitUntil = SystemClock.elapsedRealtime() + 260L
            while (SystemClock.elapsedRealtime() < waitUntil) {
                val rem = findHelperPids()
                if (rem.isEmpty()) break
                for (pid in rem) {
                    try { android.os.Process.killProcess(pid) } catch (_: Exception) {}
                }
                Thread.sleep(35L)
            }
        } catch (_: Exception) {
        }
    }

    private fun probesSocks5Ready(port: Int): Boolean {
        return try {
            Socket().use { sock ->
                sock.soTimeout = 550
                sock.connect(InetSocketAddress("127.0.0.1", port), 450)
                sock.getOutputStream().write(byteArrayOf(0x05, 0x01, 0x00))
                sock.getOutputStream().flush()
                val buf = ByteArray(2)
                var read = 0
                while (read < 2) {
                    val n = sock.getInputStream().read(buf, read, 2 - read)
                    if (n <= 0) return false
                    read += n
                }
                buf[0] == 0x05.toByte() && buf[1] == 0x00.toByte()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun ensurePsiphonEntries(context: Context, workDir: File): String? {
        val entriesFile = File(workDir, "psiphon-servers.txt")
        val stampFile = File(workDir, "psiphon-servers.source")
        return try {
            val packed = context.assets.open("psiphon_servers.dat").use { it.readBytes() }
            val stamp = "asset:${packed.size}"
            if (entriesFile.isFile && stampFile.isFile && stampFile.readText().trim() == stamp) {
                return entriesFile.absolutePath
            }
            val decompressed = ByteArrayOutputStream().use { out ->
                InflaterInputStream(packed.inputStream()).use { inf -> inf.copyTo(out) }
                out.toString("UTF-8")
            }
            val pkg = JSONObject(decompressed)
            val data = pkg.optString("data", "")
            val keyDigestB64 = pkg.optString("signingPublicKeyDigest", "")
            val sigB64 = pkg.optString("signature", "")
            if (data.isBlank() || keyDigestB64.isBlank() || sigB64.isBlank()) {
                return entriesFile.takeIf { it.isFile }?.absolutePath
            }

            val expectedDigest = MessageDigest.getInstance("SHA-256")
                .digest(PSIPHON_SIGNING_KEY.toByteArray(Charsets.US_ASCII))
            val actualDigest = android.util.Base64.decode(keyDigestB64, android.util.Base64.DEFAULT)
            if (!expectedDigest.contentEquals(actualDigest)) {
                return entriesFile.takeIf { it.isFile }?.absolutePath
            }

            val pubBytes = android.util.Base64.decode(PSIPHON_SIGNING_KEY, android.util.Base64.DEFAULT)
            val pubKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(pubBytes))
            val verifier = Signature.getInstance("SHA256withRSA")
            verifier.initVerify(pubKey)
            verifier.update(data.toByteArray(Charsets.UTF_8))
            if (!verifier.verify(android.util.Base64.decode(sigB64, android.util.Base64.DEFAULT))) {
                return entriesFile.takeIf { it.isFile }?.absolutePath
            }

            val tmp = File(workDir, "psiphon-servers.txt.tmp")
            tmp.writeText(data, Charsets.UTF_8)
            if (!tmp.renameTo(entriesFile)) {
                entriesFile.writeText(data, Charsets.UTF_8)
                tmp.delete()
            }
            stampFile.writeText(stamp, Charsets.UTF_8)
            entriesFile.absolutePath
        } catch (_: Exception) {
            entriesFile.takeIf { it.isFile }?.absolutePath
        }
    }

    private fun appendFingerprintArgs(args: MutableList<String>, fp: String) {
        when (fp) {
            "chrome-120" -> args.addAll(
                listOf(
                    "--tls-ciphers", "ALL:!aPSK:!ECDSA+SHA1:!3DES",
                    "--tls-groups", "X25519:P-256:P-384",
                    "--tls-sigalgs", CHROME_EIGHT_SIGALGS,
                    "--tls-cert-compression", "brotli",
                    "--tls-alps", "old",
                    "--enable-ech-grease"
                )
            )
            "go" -> args.addAll(
                listOf(
                    "--tls-ciphers", "ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305:ECDHE-ECDSA-AES128-SHA:ECDHE-RSA-AES128-SHA:ECDHE-ECDSA-AES256-SHA:ECDHE-RSA-AES256-SHA",
                    "--tls-groups", "X25519MLKEM768:X25519:P-256:P-384:P-521",
                    "--tls-sigalgs", "mldsa44:mldsa65:mldsa87:rsa_pss_rsae_sha256:ecdsa_secp256r1_sha256:ed25519:rsa_pss_rsae_sha384:rsa_pss_rsae_sha512:rsa_pkcs1_sha256:rsa_pkcs1_sha384:rsa_pkcs1_sha512:ecdsa_secp384r1_sha384:ecdsa_secp521r1_sha512",
                    "--disable-grease",
                    "--disable-session-ticket",
                    "--disable-extension-permutation"
                )
            )
            else -> args.addAll(
                listOf(
                    "--tls-ciphers", "ALL:!aPSK:!ECDSA+SHA1:!3DES",
                    "--tls-groups", "X25519MLKEM768:X25519:P-256:P-384",
                    "--tls-sigalgs", "mldsa44:mldsa65:mldsa87:$CHROME_EIGHT_SIGALGS",
                    "--enable-grease-sigalgs",
                    "--tls-cert-compression", "brotli",
                    "--tls-alps", "new",
                    "--tls-trust-anchors", CHROME_TRUST_ANCHORS,
                    "--tls-server-padding", "6000",
                    "--enable-ech-grease"
                )
            )
        }
    }

    private fun addOpt(args: MutableList<String>, flag: String, value: String?) {
        val v = value?.trim() ?: return
        if (v.isNotEmpty() && !v.startsWith("-")) {
            args.add(flag)
            args.add(v)
        }
    }

    private fun cleanValue(q: Map<String, String>, key: String): String {
        val v = q[key]?.trim() ?: return ""
        return if (v.startsWith("-")) "" else v
    }

    private fun normIn(q: Map<String, String>, key: String, def: String, allowed: Set<String>): String {
        val v = cleanValue(q, key).lowercase(Locale.ROOT)
        return if (v in allowed) v else def
    }

    private fun safeUnescape(s: String): String {
        return try {
            URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            s
        }
    }
}
