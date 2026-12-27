package com.seyyedvpn.client.core

import com.seyyedvpn.client.model.AppSettings
import com.seyyedvpn.client.model.ServerProfile
import com.seyyedvpn.client.model.WarpAccount
import org.json.JSONArray
import org.json.JSONObject

object XrayConfigBuilder {

    private val ADBLOCK_DOMAINS = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "adnxs.com", "rubiconproject.com", "pubmatic.com", "openx.net", "criteo.com", "criteo.net",
        "taboola.com", "outbrain.com", "adcolony.com", "unityads.unity3d.com", "applovin.com",
        "vungle.com", "chartboost.com", "ironsrc.com", "inmobi.com", "startappservice.com",
        "mopub.com", "flurry.com", "adjust.com", "appsflyer.com", "branch.io", "scorecardresearch.com",
        "quantserve.com", "moatads.com", "popads.net", "popcash.net", "propellerads.com",
        "adsterra.com", "exoclick.com", "juicyads.com", "trafficjunky.net", "tapsell.ir",
        "yektanet.com", "mediaad.org", "sabavision.com", "kaprila.com", "najva.com"
    )

    private val FAMILY_SAFE_BLOCK_DOMAINS = listOf(
        "pornhub.com", "xvideos.com", "xnxx.com", "xhamster.com", "redtube.com",
        "youporn.com", "tube8.com", "spankbang.com", "eporner.com", "chaturbate.com",
        "stripchat.com", "bongacams.com", "livejasmin.com", "cam4.com", "onlyfans.com",
        "fansly.com", "brazzers.com", "naughtyamerica.com", "realitykings.com", "rule34.xxx",
        "nhentai.net", "hanime.tv", "motherless.com", "txxx.com", "hqporner.com",
        "beeg.com", "daftsex.com", "1xbet.com", "bet365.com", "melbet.com"
    )

    private fun resolveShieldedDnsPair(settings: AppSettings): Pair<String, String>? {
        return when {
            settings.enforceFamilySafe && settings.enforceAdBlock -> "94.140.14.15" to "94.140.15.16"
            settings.enforceFamilySafe -> "1.1.1.3" to "1.0.0.3"
            settings.enforceAdBlock -> "94.140.14.14" to "94.140.15.15"
            else -> null
        }
    }

    @Volatile
    var lastDetectedIspKey: String = ""

    @Volatile
    var overrideAntiDpiProfile: String? = null

    @Volatile
    var activeAntiDpiProfile: String = "none"

    fun resolveAntiDpiProfile(settings: AppSettings): String {
        val ov = overrideAntiDpiProfile?.trim()?.lowercase()
        if (!ov.isNullOrBlank()) return ov
        return when (settings.oobDpiMode.trim().lowercase()) {
            "oob", "mci", "on" -> "oob"
            "fraga", "irancell" -> "fragA"
            "auto" -> {
                val isp = (lastDetectedIspKey.ifBlank { BackendApi.latestDetectedIspId }).trim().lowercase()
                when {
                    isp.contains("mci") || isp.contains("hamrah") || isp.contains("pishgaman") -> "oob"
                    isp.contains("irancell") || isp.contains("mtn") || isp.contains("tci") || isp.contains("mokhaberat") -> "fragA"
                    else -> "none"
                }
            }
            else -> "none"
        }
    }

    fun shouldEnableTcpOob(settings: AppSettings): Boolean = resolveAntiDpiProfile(settings) != "none"

    private fun buildTcpFragAOutbound(): JSONObject {
        val mergeObj = JSONObject()
            .put("type", "merge")
            .put(
                "settings",
                JSONObject()
                    .put("times", 100)
                    .put("delayMs", 30)
                    .put("maxBytes", 16384)
            )
        val frag1 = JSONObject()
            .put("type", "fragment")
            .put(
                "settings",
                JSONObject()
                    .put("packets", "tlshello")
                    .put("lengths", JSONArray().put("6").put("32").put("1"))
                    .put("delays", JSONArray().put("0"))
                    .put("maxSplit", "0")
            )
        val frag2 = JSONObject()
            .put("type", "fragment")
            .put(
                "settings",
                JSONObject()
                    .put("packets", "1-1")
                    .put("lengths", JSONArray().put("48").put("1"))
                    .put("delays", JSONArray().put("1"))
                    .put("maxSplit", "11")
            )
        val happyEyeballs = JSONObject()
            .put("tryDelayMs", 300)
            .put("prioritizeIPv6", true)
            .put("interleave", 4)
            .put("assuranceFirstInterleave", true)
            .put("maxConcurrentTry", 32)
        val sockopt = JSONObject()
            .put("tcpUserTimeout", 15000)
            .put("tcpKeepAliveInterval", 25)
            .put("tcpKeepAliveIdle", 45)
            .put("domainStrategy", "ForceIP")
            .put("happyEyeballs", happyEyeballs)
        val ss = JSONObject()
            .put("finalmask", JSONObject().put("tcp", JSONArray().put(mergeObj).put(frag1).put(frag2)))
            .put("sockopt", sockopt)
        return JSONObject()
            .put("tag", "tcp-fragment-tls")
            .put("protocol", "direct")
            .put("streamSettings", ss)
    }

    private fun buildTcpOobOutbound(): JSONObject {
        val mergeObj = JSONObject()
            .put("type", "merge")
            .put(
                "settings",
                JSONObject()
                    .put("times", 100)
                    .put("delayMs", 30)
                    .put("maxBytes", 16384)
            )
        val fragObj = JSONObject()
            .put("type", "fragment")
            .put(
                "settings",
                JSONObject()
                    .put("packets", "1-1")
                    .put("lengths", JSONArray().put("43"))
                    .put("delays", JSONArray().put("30"))
                    .put("maxSplit", "2")
            )
        val happyEyeballs = JSONObject()
            .put("tryDelayMs", 300)
            .put("prioritizeIPv6", true)
            .put("interleave", 4)
            .put("assuranceFirstInterleave", true)
            .put("maxConcurrentTry", 32)
        val sockopt = JSONObject()
            .put("dialMode", "oob.0,0")
            .put("tcpUserTimeout", 15000)
            .put("tcpKeepAliveInterval", 25)
            .put("tcpKeepAliveIdle", 45)
            .put("domainStrategy", "ForceIP")
            .put("happyEyeballs", happyEyeballs)
        val ss = JSONObject()
            .put("finalmask", JSONObject().put("tcp", JSONArray().put(mergeObj).put(fragObj)))
            .put("sockopt", sockopt)
        return JSONObject()
            .put("tag", "tcp-oob")
            .put("protocol", "direct")
            .put("streamSettings", ss)
    }

    fun buildConfig(
        profile: ServerProfile,
        settings: AppSettings,
        includeTun: Boolean = true,
        socksPort: Int = 10808,
        httpPort: Int = 10809,
        warpAccount: WarpAccount? = null,
        preResolvedServerIp: String? = null,
        overrideWarpHost: String? = null,
        overrideWarpPort: Int = 0
    ): String {
        val root = JSONObject()

        root.put("stats", JSONObject())
        root.put("log", JSONObject().put("loglevel", "warning"))

        // Policy for traffic stats
        val level8 = JSONObject()
            .put("handshake", 4)
            .put("connIdle", 300)
            .put("uplinkOnly", 1)
            .put("downlinkOnly", 1)
        val policy = JSONObject()
            .put("levels", JSONObject().put("8", level8))
            .put(
                "system",
                JSONObject()
                    .put("statsOutboundUplink", true)
                    .put("statsOutboundDownlink", true)
            )
        root.put("policy", policy)

        val cleanProfileAddr = profile.address.trim().trim('[', ']')
        val isDomainProfileAddr = cleanProfileAddr.isNotEmpty() &&
            !cleanProfileAddr.contains(':') &&
            !cleanProfileAddr.all { it.isDigit() || it == '.' }
        val isIpv6Server = (!preResolvedServerIp.isNullOrBlank() && preResolvedServerIp.contains(':')) ||
            profile.address.contains(':')

        val enableWarp = settings.warpMode != 0 && warpAccount != null && warpAccount.isValid
        val smartWarpDomains = if (enableWarp && settings.warpMode == 1) {
            WarpManager.buildSmartDomainList(settings.customWarpDomains)
        } else {
            emptyList()
        }

        // Keep bootstrap resolution independent from the proxy it is about to dial.
        // Explicit family/ad filters and WARP DNS keep their original precedence.
        val shieldDns = resolveShieldedDnsPair(settings)
        val usePanel = settings.dnsMode == "panel" && shieldDns == null
        val useDesktop = settings.dnsMode == "desktop" && shieldDns == null
        val fakeDns = usePanel && !enableWarp && !isIpv6Server &&
            (!isDomainProfileAddr || !preResolvedServerIp.isNullOrBlank())
        val rawDns = when {
            useDesktop -> "185.222.222.222"
            usePanel -> "https://1.1.1.1/dns-query"
            else -> settings.remoteDns.trim().ifBlank { "8.8.8.8" }
        }
        fun resolver(value: String): String = when {
            value.contains("://") -> value
            value.contains(':') && !value.startsWith("[") -> "tcp://[$value]"
            else -> "tcp://$value"
        }
        val primaryTunnelDns = shieldDns?.first ?: rawDns
        val secondaryTunnelDns = shieldDns?.second ?: if (usePanel) "https://8.8.8.8/dns-query" else "1.1.1.1"
        val warpDnsIp = shieldDns?.first ?: "1.1.1.1"
        val warpSecondaryDnsIp = shieldDns?.second ?: "1.0.0.1"
        val nonWarpDns = if (shieldDns != null) shieldDns.second
        else if (enableWarp && (rawDns == "1.1.1.1" || rawDns == "1.0.0.1" || rawDns == "8.8.4.4")) "8.8.8.8"
        else if (rawDns == "8.8.4.4") "8.8.8.8"
        else rawDns

        val dnsServers = JSONArray()
        if (fakeDns) {
            root.put("fakedns", JSONArray().put(JSONObject().put("ipPool", "198.18.0.0/15").put("poolSize", 65535)))
            dnsServers.put("fakedns")
        }
        // CRITICAL: Put encrypted tunnel DNS servers FIRST and mark all domain-scoped DNS entries (especially direct 8.8.4.4)
        // with skipFallback=true so Xray NEVER falls back to direct 8.8.4.4 (which Iranian ISPs hijack to 10.10.34.35 for YouTube/Instagram)!
        if (enableWarp && settings.warpMode == 2) {
            dnsServers.put(JSONObject().put("address", "tcp://$warpDnsIp").put("queryStrategy", "UseIP"))
            dnsServers.put(JSONObject().put("address", "tcp://$warpSecondaryDnsIp").put("queryStrategy", "UseIP"))
        } else if (enableWarp && settings.warpMode == 1) {
            val warpDnsDomArr = JSONArray()
            smartWarpDomains.forEach { d -> warpDnsDomArr.put("domain:$d") }
            dnsServers.put(
                JSONObject()
                    .put("address", "tcp://$warpDnsIp")
                    .put("domains", warpDnsDomArr)
                    .put("queryStrategy", "UseIP")
                    .put("skipFallback", true)
            )
            dnsServers.put(JSONObject().put("address", resolver(nonWarpDns)).put("queryStrategy", if (isIpv6Server) "UseIP" else "UseIPv4"))
        } else {
            dnsServers.put(JSONObject().put("address", resolver(primaryTunnelDns)).put("queryStrategy", if (isIpv6Server) "UseIP" else "UseIPv4"))
            if (!useDesktop && secondaryTunnelDns != primaryTunnelDns) dnsServers.put(JSONObject().put("address", resolver(secondaryTunnelDns)).put("queryStrategy", if (isIpv6Server) "UseIP" else "UseIPv4"))
        }
        if (isDomainProfileAddr || useDesktop) {
            val bootstrap = JSONArray()
            if (isDomainProfileAddr) bootstrap.put("full:$cleanProfileAddr")
            if (useDesktop) bootstrap.put("full:doh.pub")
            dnsServers.put(
                JSONObject()
                    .put("address", if (useDesktop) "localhost" else "8.8.4.4")
                    .put("domains", bootstrap)
                    .put("queryStrategy", if (isIpv6Server) "UseIP" else "UseIPv4")
                    .put("skipFallback", true)
            )
        }
        if (settings.bypassIran) {
            // Resolve all Iranian & banking domains via genuine inside-Iran TIC Telecom DNS (217.218.127.127 / 217.218.155.155)
            // over direct physical network so Iranian bank GeoDNS & WAFs (Dima, Saderat, Shaparak, Arvan, Sotoon) always return Tehran domestic IPs.
            val iranDnsDomains = JSONArray().put("ext:sey_iran_domains.dat:ir")
            for (d in IranAppBypassDetector.CRITICAL_IRAN_DIRECT_DOMAINS) {
                iranDnsDomains.put("domain:$d")
            }
            if (useDesktop) {
                dnsServers.put(JSONObject().put("address", "https://doh.pub/dns-query")
                    .put("domains", iranDnsDomains).put("queryStrategy", "UseIPv4").put("skipFallback", true))
            } else {
                for (ip in listOf("217.218.127.127", "217.218.155.155")) {
                    dnsServers.put(JSONObject().put("address", ip).put("domains", iranDnsDomains)
                        .put("queryStrategy", "UseIPv4").put("skipFallback", true))
                }
            }
        }

        val dnsObj = JSONObject()
            .put("tag", "dns-internal")
            .put("queryStrategy", if ((enableWarp && settings.warpMode == 2) || isIpv6Server) "UseIP" else "UseIPv4")
            .put("servers", dnsServers)
        if (isDomainProfileAddr && !preResolvedServerIp.isNullOrBlank()) {
            dnsObj.put("hosts", JSONObject().put(cleanProfileAddr, preResolvedServerIp.trim()))
        }
        dnsObj.put("enableParallelQuery", false).put("serveStale", false)
        root.put("dns", dnsObj)

        // Inbounds (routeOnly=false guarantees poisoned cached Shecan/Electro IPs 185.255.91.x / 85.208.254.x get overwritten by sniffed TLS SNI!)
        val sniffing = JSONObject()
            .put("enabled", true)
            .put("routeOnly", false)
            .put("destOverride", JSONArray().apply {
                if (fakeDns) put("fakedns")
                put("http").put("tls").put("quic")
            })

        val listenAddr = if (settings.lanShareEnabled) "0.0.0.0" else "127.0.0.1"
        val inbounds = JSONArray()
        inbounds.put(
            JSONObject()
                .put("tag", "socks")
                .put("listen", listenAddr)
                .put("port", socksPort)
                .put("protocol", "socks")
                .put(
                    "settings",
                    JSONObject()
                        .put("auth", "noauth")
                        .put("udp", true)
                        .put("userLevel", 8)
                )
                .put("sniffing", sniffing)
        )
        inbounds.put(
            JSONObject()
                .put("tag", "http")
                .put("listen", listenAddr)
                .put("port", httpPort)
                .put("protocol", "http")
                .put("settings", JSONObject().put("userLevel", 8))
                .put("sniffing", sniffing)
        )

        if (includeTun) {
            inbounds.put(
                JSONObject()
                    .put("tag", "tun")
                    .put("protocol", "tun")
                    .put(
                        "settings",
                        JSONObject()
                            .put("name", "xray0")
                            .put("MTU", settings.mtu.coerceIn(1280, 9000))
                            .put("userLevel", 8)
                    )
                    .put("sniffing", sniffing)
            )
        }
        root.put("inbounds", inbounds)

        // Outbounds
        val outbounds = JSONArray()
        val antiDpi = if (profile.protocol.equals("vless", ignoreCase = true)) resolveAntiDpiProfile(settings) else "none"
        activeAntiDpiProfile = antiDpi
        val dialerTag = when (antiDpi) {
            "fragA" -> "tcp-fragment-tls"
            "oob" -> "tcp-oob"
            else -> null
        }
        if (enableWarp && settings.warpMode == 2) {
            // Full WARP Chain: default unmatched traffic exits via warp-out -> dialerProxy: proxy
            outbounds.put(buildWarpOutbound(warpAccount!!, dialerTag = "proxy", overrideWarpHost = overrideWarpHost, overrideWarpPort = overrideWarpPort))
            outbounds.put(buildProxyOutbound(profile, tag = "proxy", useInternalDns = isDomainProfileAddr, useTcpOob = dialerTag != null, antiDpiDialerTag = dialerTag))
        } else {
            outbounds.put(buildProxyOutbound(profile, tag = "proxy", useInternalDns = isDomainProfileAddr, useTcpOob = dialerTag != null, antiDpiDialerTag = dialerTag))
            if (enableWarp) {
                outbounds.put(buildWarpOutbound(warpAccount!!, dialerTag = "proxy", overrideWarpHost = overrideWarpHost, overrideWarpPort = overrideWarpPort))
            }
        }
        if (dialerTag == "tcp-fragment-tls") {
            outbounds.put(buildTcpFragAOutbound())
        } else if (dialerTag == "tcp-oob") {
            outbounds.put(buildTcpOobOutbound())
        }
        outbounds.put(
            JSONObject()
                .put("tag", "direct")
                .put("protocol", "freedom")
                .put("settings", JSONObject().put("domainStrategy", "UseIP"))
        )
        outbounds.put(
            JSONObject()
                .put("tag", "dns-out")
                .put("protocol", "dns")
        )
        outbounds.put(
            JSONObject()
                .put("tag", "block")
                .put("protocol", "blackhole")
        )
        root.put("outbounds", outbounds)

        // Routing
        val rules = JSONArray()

        // Top-priority bootstrap (8.8.4.4) & genuine Iran domestic DNS (217.218.127.127 / 217.218.155.155) always exit via direct
        // so proxy outbound NEVER deadlocks and Iranian bank domains always get domestic GeoDNS!
        if (useDesktop && settings.bypassIran) {
            rules.put(JSONObject().put("type", "field").put("inboundTag", JSONArray().put("dns-internal"))
                .put("domain", JSONArray().put("full:doh.pub")).put("outboundTag", "direct"))
        }
        if (!useDesktop && (isDomainProfileAddr || settings.bypassIran)) {
            val directDnsIps = JSONArray().put("8.8.4.4/32")
            if (settings.bypassIran) {
                directDnsIps.put("217.218.127.127/32").put("217.218.155.155/32")
            }
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("inboundTag", JSONArray().put("dns-internal"))
                    .put("ip", directDnsIps)
                    .put("outboundTag", "direct")
            )
        }

        // Route WARP DNS (1.1.1.1) inside warp-out so DNS geo-resolution matches Cloudflare WARP exit 100%
        if (enableWarp && settings.warpMode == 2) {
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("inboundTag", JSONArray().put("dns-internal"))
                    .put("outboundTag", "warp-out")
            )
        } else {
            if (enableWarp && settings.warpMode == 1) {
                rules.put(
                    JSONObject()
                        .put("type", "field")
                        .put("inboundTag", JSONArray().put("dns-internal"))
                        .put("ip", JSONArray().put("$warpDnsIp/32"))
                        .put("outboundTag", "warp-out")
                )
            }
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("inboundTag", JSONArray().put("dns-internal"))
                    .put("outboundTag", "proxy")
            )
        }

        // Hijack port 53 DNS requests from TUN into Xray internal DNS module
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("inboundTag", JSONArray().put("tun").put("socks").put("http"))
                .put("port", 53)
                .put("outboundTag", "dns-out")
        )

        // Block Opportunistic DNS-over-TLS (port 853) when Bypass Iran or Family/AdBlock Shields are active so Android netd / browsers
        // always use port 53 Split-DNS / Shielded DNS and never bypass policies via external DoT servers.
        if (settings.bypassIran || settings.enforceAdBlock || settings.enforceFamilySafe) {
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("inboundTag", JSONArray().put("tun").put("socks").put("http"))
                    .put("port", 853)
                    .put("outboundTag", "block")
            )
        }

        // Enforce Sub-User AdBlock & Family Safe Shield rules at domain/SNI layer across TUN, SOCKS5, and LAN-Shared HTTP!
        if (settings.enforceAdBlock) {
            val adBlockDomArr = JSONArray()
            for (d in ADBLOCK_DOMAINS) {
                adBlockDomArr.put("domain:$d")
            }
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("domain", adBlockDomArr)
                    .put("outboundTag", "block")
            )
        }
        if (settings.enforceFamilySafe) {
            val familyBlockDomArr = JSONArray()
            for (d in FAMILY_SAFE_BLOCK_DOMAINS) {
                familyBlockDomArr.put("domain:$d")
            }
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("domain", familyBlockDomArr)
                    .put("outboundTag", "block")
            )
        }

        // QUIC follows the selected route. Never turn WARP into a blanket UDP/443 block.
        // Block Iran's 10.10.34.0/24 DNS-hijack censorship IP range before LAN 10.0.0.0/8 bypass
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("ip", JSONArray().put("10.10.34.0/24"))
                .put("outboundTag", "block")
        )

        if (settings.bypassLan) {
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put(
                        "ip",
                        JSONArray()
                            .put("10.0.0.0/8")
                            .put("127.0.0.0/8")
                            .put("169.254.0.0/16")
                            .put("172.16.0.0/12")
                            .put("192.168.0.0/16")
                    )
                    .put("outboundTag", "direct")
            )
        }

        if (settings.bypassIran) {
            // 1) Complete 57,574+ Iranian domains + explicit critical banking/PSP/fintech non-.ir domains
            val iranDirectDomArr = JSONArray().put("ext:sey_iran_domains.dat:ir")
            for (d in IranAppBypassDetector.CRITICAL_IRAN_DIRECT_DOMAINS) {
                iranDirectDomArr.put("domain:$d")
            }
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("domain", iranDirectDomArr)
                    .put("outboundTag", "direct")
            )
        }

        if (enableWarp && settings.warpMode == 1) {
            val warpDomArr = JSONArray()
            smartWarpDomains.forEach { d ->
                warpDomArr.put("domain:$d")
            }
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("domain", warpDomArr)
                    .put("outboundTag", "warp-out")
            )
        }

        if (settings.bypassIran) {
            // 2) Complete 2,334 official RIPE NCC Iranian IPv4 + IPv6 CIDR ranges (minus Shecan/Electro SNI-proxy blocks)
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("ip", JSONArray().put("ext:sey_iran_ip.dat:ir"))
                    .put("outboundTag", "direct")
            )
        }

        root.put(
            "routing",
            JSONObject()
                // Do not resolve a restored FakeDNS hostname a second time for IP-only rules.
                .put("domainStrategy", if (fakeDns) "AsIs" else "IPIfNonMatch")
                .put("rules", rules)
        )

        return root.toString(2)
    }

    private fun buildWarpOutbound(
        warp: WarpAccount,
        dialerTag: String,
        overrideWarpHost: String? = null,
        overrideWarpPort: Int = 0
    ): JSONObject {
        val addrs = JSONArray()
        val v4 = if (warp.addressV4.contains('/')) warp.addressV4.trim() else "${warp.addressV4.trim()}/32"
        addrs.put(v4)
        if (warp.addressV6.isNotBlank()) {
            val rawV6 = warp.addressV6.trim()
            val v6 = if (rawV6.contains('/')) rawV6 else "$rawV6/128"
            addrs.put(v6)
        }

        val resArr = JSONArray()
        if (warp.reserved.size >= 3) {
            resArr.put(warp.reserved[0]).put(warp.reserved[1]).put(warp.reserved[2])
        } else {
            resArr.put(0).put(0).put(0)
        }

        val badV4Block = warp.endpointHost.startsWith("162.159.192.")
        val host = if (!overrideWarpHost.isNullOrBlank()) {
            overrideWarpHost.trim().trim('[', ']')
        } else if (warp.endpointHost.isBlank() || badV4Block) {
            "188.114.98.224"
        } else {
            warp.endpointHost.trim().trim('[', ']')
        }
        val port = if (overrideWarpPort > 0) {
            overrideWarpPort
        } else if (badV4Block || warp.endpointPort <= 0) {
            500
        } else {
            warp.endpointPort
        }

        val endpointStr = if (host.contains(':')) "[$host]:$port" else "$host:$port"
        val peer = JSONObject()
            .put("publicKey", warp.peerPublicKey)
            .put("endpoint", endpointStr)
            .put("keepAlive", 25)

        val settings = JSONObject()
            .put("secretKey", warp.privateKey)
            .put("address", addrs)
            .put("peers", JSONArray().put(peer))
            .put("reserved", resArr)
            .put("mtu", 1220)
            .put("noKernelTun", true)
            .put("domainStrategy", if (warp.addressV6.isNotBlank()) "UseIPv6v4" else "UseIPv4")

        return JSONObject()
            .put("tag", "warp-out")
            .put("protocol", "wireguard")
            .put("settings", settings)
            .put(
                "streamSettings",
                JSONObject().put(
                    "sockopt",
                    JSONObject().put("dialerProxy", dialerTag)
                )
            )
    }

    /**
     * Ultra-lightweight routing-free Xray config for pinging and speed testing.
     * Avoids allocating DNS/geosite/domain-matcher tables in Go native memory so batch tests NEVER OOM!
     */
    fun buildMinimalTestConfig(profile: ServerProfile, httpPort: Int = 0, hosts: Map<String, String> = emptyMap()): String {
        val root = JSONObject()
        root.put("log", JSONObject().put("loglevel", "none"))
        root.put(
            "dns",
            JSONObject()
                .put("tag", "dns-internal")
                .put("hosts", JSONObject(hosts))
                .put(
                    "servers",
                    JSONArray().put("tcp://8.8.8.8").put("tcp://1.1.1.1")
                )
        )

        if (httpPort > 0) {
            val inbounds = JSONArray()
            inbounds.put(
                JSONObject()
                    .put("tag", "http")
                    .put("listen", "127.0.0.1")
                    .put("port", httpPort)
                    .put("protocol", "http")
            )
            root.put("inbounds", inbounds)
        }

        val outbounds = JSONArray()
        outbounds.put(buildProxyOutbound(profile, "proxy", useInternalDns = true))
        outbounds.put(JSONObject().put("tag", "direct").put("protocol", "freedom"))
        root.put("outbounds", outbounds)
        root.put(
            "routing",
            JSONObject()
                .put("domainStrategy", "AsIs")
                .put(
                    "rules",
                    JSONArray().put(
                        JSONObject()
                            .put("type", "field")
                            .put("inboundTag", JSONArray().put("dns-internal"))
                            .put("outboundTag", "direct")
                    )
                )
        )
        return root.toString()
    }

    /**
     * Single-instance multi-inbound batch ping config (identical to Windows & v2rayN!).
     * Maps local HTTP port_i -> out_i so all servers can be tested concurrently with warm keep-alive HTTP 204 RTT
     * inside one single reusable CoreController without spawning multiple Go Xray instances!
     */
    fun buildBatchPingConfig(items: List<Pair<ServerProfile, Int>>, hosts: Map<String, String> = emptyMap()): String {
        val inbounds = JSONArray()
        val outbounds = JSONArray()
        val rules = JSONArray()
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("inboundTag", JSONArray().put("dns-internal"))
                .put("outboundTag", "direct")
        )

        items.forEachIndexed { idx, (profile, port) ->
            val inTag = "in_$idx"
            val outTag = "out_$idx"

            inbounds.put(
                JSONObject()
                    .put("tag", inTag)
                    .put("listen", "127.0.0.1")
                    .put("port", port)
                    .put("protocol", "http")
            )
            outbounds.put(buildProxyOutbound(profile, outTag, useInternalDns = true))
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("inboundTag", JSONArray().put(inTag))
                    .put("outboundTag", outTag)
            )
        }

        outbounds.put(JSONObject().put("tag", "direct").put("protocol", "freedom"))

        return JSONObject()
            .put("log", JSONObject().put("loglevel", "none"))
            .put(
                "dns",
                JSONObject()
                    .put("tag", "dns-internal")
                    .put("hosts", JSONObject(hosts))
                    .put(
                        "servers",
                        JSONArray().put("tcp://8.8.8.8").put("tcp://1.1.1.1")
                    )
            )
            .put("inbounds", inbounds)
            .put("outbounds", outbounds)
            .put(
                "routing",
                JSONObject()
                    .put("domainStrategy", "AsIs")
                    .put("rules", rules)
            )
            .toString()
    }

    private fun buildProxyOutbound(
        p: ServerProfile,
        tag: String = "proxy",
        useInternalDns: Boolean = false,
        useTcpOob: Boolean = false,
        antiDpiDialerTag: String? = null
    ): JSONObject {
        val ob = JSONObject()
            .put("tag", tag)
            .put("protocol", p.protocol.lowercase())

        when (p.protocol.lowercase()) {
            "sudoku" -> {
                ob.put("protocol", "socks")
                val flat = JSONObject()
                    .put("address", "127.0.0.1")
                    .put("port", 10818)
                ob.put("settings", flat)
            }

            "ssh" -> {
                ob.put("protocol", "socks")
                val flat = JSONObject()
                    .put("address", "127.0.0.1")
                    .put("port", 10819)
                ob.put("settings", flat)
            }

            "aether" -> {
                ob.put("protocol", "socks")
                val flat = JSONObject()
                    .put("address", "127.0.0.1")
                    .put("port", 10820)
                ob.put("settings", flat)
            }

            "vless" -> {
                val enc = if (p.method.isBlank() || p.method.equals("auto", ignoreCase = true)) {
                    "none"
                } else {
                    p.method.trim()
                }
                // patterniha Xray 26.12.8: Flat VLESS settings (settings.vnext removed)
                val flat = JSONObject()
                    .put("address", p.address)
                    .put("port", p.port)
                    .put("id", p.uuidOrPassword)
                    .put("encryption", enc)
                if (p.flow.isNotBlank() && p.network == "tcp" && p.security in listOf("tls", "reality")) {
                    flat.put("flow", p.flow)
                }
                ob.put("settings", flat)
                val vlessSs = buildStreamSettings(p)
                if (useTcpOob || !antiDpiDialerTag.isNullOrBlank()) {
                    val so = vlessSs.optJSONObject("sockopt") ?: JSONObject()
                    so.put("dialerProxy", antiDpiDialerTag?.takeIf { it.isNotBlank() } ?: "tcp-oob")
                    vlessSs.put("sockopt", so)
                }
                ob.put("streamSettings", vlessSs)
            }

            "vmess" -> {
                val sec = if (p.method.isBlank() || p.method.equals("none", ignoreCase = true)) "auto" else p.method
                // patterniha/Xray-core v26.12.15: Flat VMess settings (settings.vnext removed)
                val flat = JSONObject()
                    .put("address", p.address)
                    .put("port", p.port)
                    .put("id", p.uuidOrPassword)
                    .put("security", sec)
                    .put("level", 8)
                ob.put("settings", flat)
                ob.put("streamSettings", buildStreamSettings(p))
            }

            "trojan" -> {
                // patterniha/Xray-core v26.12.15: Flat Trojan settings (settings.servers removed)
                val flat = JSONObject()
                    .put("address", p.address)
                    .put("port", p.port)
                    .put("password", p.uuidOrPassword)
                    .put("level", 8)
                ob.put("settings", flat)
                ob.put("streamSettings", buildStreamSettings(p))
            }

            "shadowsocks" -> {
                // patterniha/Xray-core v26.12.15: Flat Shadowsocks settings (settings.servers removed)
                val flat = JSONObject()
                    .put("address", p.address)
                    .put("port", p.port)
                    .put("method", if (p.method.isBlank() || p.method.equals("auto", ignoreCase = true)) "aes-256-gcm" else p.method)
                    .put("password", p.uuidOrPassword)
                    .put("level", 8)
                ob.put("settings", flat)
                ob.put("streamSettings", JSONObject().put("network", "tcp"))
            }
        }

        if (useInternalDns) {
            val ss = ob.optJSONObject("streamSettings") ?: JSONObject().also { ob.put("streamSettings", it) }
            val so = ss.optJSONObject("sockopt") ?: JSONObject().also { ss.put("sockopt", it) }
            so.put("domainStrategy", "UseIP")
        }

        // The bundled fork ignores top-level mux. Keep Vision, bridges and other
        // protocols on their native transports; use one policy for tests and TUN.
        if (p.protocol.equals("vless", true) && p.flow.isBlank() && !p.network.equals("xhttp", true)) {
            ob.getJSONObject("settings").put("multiplex", JSONObject()
                .put("maxInnerConns", 4)
                .put("xudpMaxInnerConns", 4)
                .put("xudpProxyUDP443", "allow"))
        }
        return ob
    }

    private fun buildStreamSettings(p: ServerProfile): JSONObject {
        val ss = JSONObject()
        val rawNet = p.network.lowercase()
        val net = if (rawNet == "tcp" && p.headerType.equals("http", ignoreCase = true)) "tcp-http" else rawNet

        when (net) {
            "tcp-http" -> {
                ss.put("network", "tcp")
                val headers = JSONObject()
                if (p.hostHeader.isNotBlank()) {
                    val hostsArr = JSONArray()
                    p.hostHeader.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { hostsArr.put(it) }
                    if (hostsArr.length() > 0) headers.put("Host", hostsArr)
                }
                headers.put(
                    "User-Agent",
                    JSONArray()
                        .put("Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/53.0.2785.143 Safari/537.36")
                        .put("Mozilla/5.0 (iPhone; CPU iPhone OS 10_0_2 like Mac OS X) AppleWebKit/601.1 (KHTML, like Gecko) CriOS/53.0.2785.109 Mobile/14A456 Safari/601.1.46")
                )
                headers.put("Accept-Encoding", JSONArray().put("gzip, deflate"))
                headers.put("Connection", JSONArray().put("keep-alive"))
                headers.put("Pragma", JSONArray().put("no-cache"))

                val paths = JSONArray()
                val rawPath = p.path.ifBlank { "/" }
                rawPath.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                    paths.put(if (it.startsWith("/")) it else "/$it")
                }

                val req = JSONObject()
                    .put("version", "1.1")
                    .put("method", "GET")
                    .put("path", paths)
                    .put("headers", headers)

                ss.put(
                    "tcpSettings",
                    JSONObject().put("header", JSONObject().put("type", "http").put("request", req))
                )
            }

            "ws" -> {
                ss.put("network", "ws")
                val ws = JSONObject()
                    .put("path", p.path.ifBlank { "/" })
                val host = p.hostHeader.ifBlank { p.sni }
                if (host.isNotBlank()) {
                    ws.put("host", host)
                }
                ss.put("wsSettings", ws)
            }

            "grpc" -> {
                ss.put("network", "grpc")
                val grpc = JSONObject()
                    .put("serviceName", p.serviceName)
                    .put("multiMode", false)
                ss.put("grpcSettings", grpc)
            }

            "httpupgrade" -> {
                ss.put("network", "httpupgrade")
                val hu = JSONObject().put("path", p.path.ifBlank { "/" })
                if (p.hostHeader.isNotBlank()) hu.put("host", p.hostHeader)
                ss.put("httpupgradeSettings", hu)
            }

            "xhttp" -> {
                ss.put("network", "xhttp")
                val xh = JSONObject()
                    .put("path", p.path.ifBlank { "/" })
                    .put("mode", p.xhttpMode.ifBlank { "auto" })
                if (p.hostHeader.isNotBlank()) xh.put("host", p.hostHeader)
                // XHTTP already multiplexes streams. Layering VLESS mux on top broke Fastly TLS.
                if (p.protocol.equals("vless", true)) {
                    xh.put("xmux", JSONObject().put("maxConcurrency", 4)
                        .put("hMaxRequestTimes", "600-900").put("hMaxReusableSecs", "1800-3000"))
                }
                ss.put("xhttpSettings", xh)
            }

            else -> {
                ss.put("network", "tcp")
            }
        }

        when (p.security.lowercase()) {
            "tls" -> {
                ss.put("security", "tls")
                val tls = JSONObject()
                    .put("serverName", p.sni.ifBlank { p.address })
                    .put("allowInsecure", p.allowInsecure)
                    .put("fingerprint", normalizeFp(p.fingerprint))

                if (p.alpn.isNotBlank()) {
                    val alpnArr = JSONArray()
                    p.alpn.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { alpnArr.put(it) }
                    if (alpnArr.length() > 0) tls.put("alpn", alpnArr)
                }
                if (p.pinnedPeerCertSha256.isNotBlank()) {
                    tls.put("pinnedPeerCertSha256", p.pinnedPeerCertSha256.trim())
                }
                if (p.verifyPeerCertByName.isNotBlank()) {
                    tls.put("verifyPeerCertByName", p.verifyPeerCertByName.trim())
                }
                ss.put("tlsSettings", tls)
            }

            "reality" -> {
                ss.put("security", "reality")
                val reality = JSONObject()
                    .put("serverName", p.sni.ifBlank { p.address })
                    .put("fingerprint", normalizeFp(p.fingerprint))
                    .put("publicKey", p.realityPublicKey)
                    .put("shortId", p.realityShortId)
                    .put("spiderX", p.spiderX)
                if (p.realityPqv.isNotBlank()) {
                    reality.put("mldsa65Verify", p.realityPqv)
                }
                ss.put("realitySettings", reality)
            }

            else -> {
                ss.put("security", "none")
            }
        }

        return ss
    }

    private fun normalizeFp(fp: String): String {
        val f = fp.trim().lowercase()
        return if (f in listOf("chrome", "firefox", "safari", "ios", "android", "edge", "360", "qq", "random", "randomized")) {
            f
        } else "chrome"
    }
}
