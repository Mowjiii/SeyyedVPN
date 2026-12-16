using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.Json.Serialization.Metadata;
using WindRay.Models;

namespace WindRay.Services;

public static class SingBoxConfigBuilder
{
    private static readonly JsonSerializerOptions PrettyJson = new()
    {
        WriteIndented = true,
        TypeInfoResolver = new DefaultJsonTypeInfoResolver()
    };

    private static readonly string[] CriticalIranDomainSuffixes =
    [
        ".ir",
        ".xn--mgba3a4f16a",
        "behpardakht.com",
        "shaparak.com",
        "blubank.com",
        "bankino.digital",
        "bankpasargad.com",
        "pasargadbank.com",
        "samanbank.com",
        "gardeshgari-bank.com",
        "asanpardakht.net",
        "mydigipay.com",
        "zarinpal.com",
        "nextpay.org",
        "vandar.io",
        "ramzinex.com",
        "tabdeal.org",
        "ompfinex.com",
        "abantether.com",
        "tetherland.com",
        "arvancloud.com",
        "digikala.com",
        "aparat.com",
        "filimo.com",
        "telewebion.com",
        "varzesh3.com",
        "bale.ai",
        "eitaa.com"
    ];

    private static JsonArray BuildCriticalIranSuffixJsonArray()
    {
        var arr = new JsonArray();
        foreach (var s in CriticalIranDomainSuffixes)
            arr.Add(s);
        return arr;
    }

    private static readonly string[] AdBlockDomainSuffixes =
    [
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "adnxs.com",
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "juicyads.com",
        "adcolony.com",
        "unityads.unity3d.com",
        "applovin.com",
        "vungle.com",
        "ironsrc.com",
        "chartboost.com",
        "yektanet.com",
        "tapsell.ir",
        "sabavision.com",
        "mediaad.org",
        "kaprila.com",
        "najva.com"
    ];

    private static readonly string[] FamilySafeBlockDomainSuffixes =
    [
        ".xxx",
        ".porn",
        ".adult",
        ".sex",
        "pornhub.com",
        "xvideos.com",
        "xnxx.com",
        "xhamster.com",
        "redtube.com",
        "youporn.com",
        "spankbang.com",
        "chaturbate.com",
        "stripchat.com",
        "onlyfans.com",
        "brazzers.com",
        "eporner.com",
        "hqporner.com",
        "beeg.com",
        "nhentai.net",
        "dns.google",
        "cloudflare-dns.com",
        "mozilla.cloudflare-dns.com",
        "dns.quad9.net"
    ];

    private static string ResolveShieldedTunnelDns(AppSettings settings, string defaultDns)
    {
        if (settings.EnforceFamilySafe && settings.EnforceAdBlock)
            return "94.140.14.15"; // AdGuard Family Protection + AdBlock + Anti-Phishing DNS
        if (settings.EnforceFamilySafe)
            return "1.1.1.3";      // Cloudflare Families (Malware + Phishing + Adult Block)
        if (settings.EnforceAdBlock)
            return "94.140.14.14"; // AdGuard AdBlock & Anti-Tracker DNS
        return defaultDns;
    }

    public static string BuildConfigJson(
        ServerProfile profile,
        AppSettings settings,
        int xrayBridgeSocksPort = 0,
        IReadOnlyList<string>? tunExcludeCidrs = null,
        string? preResolvedServerIp = null,
        string? physicalDnsIp = null,
        WarpAccountInfo? warpAccount = null,
        string? overrideWarpEndpointHost = null,
        int overrideWarpEndpointPort = 0,
        int xrayWarpSocksPort = 0)
    {
        string cleanProfileAddr = (profile.Address ?? "").Trim().Trim('[', ']');
        bool isDomainProfileAddr = xrayBridgeSocksPort <= 0
            && !string.IsNullOrWhiteSpace(cleanProfileAddr)
            && !System.Net.IPAddress.TryParse(cleanProfileAddr, out _);

        bool usePreResolvedHost = isDomainProfileAddr && !string.IsNullOrWhiteSpace(preResolvedServerIp);

        bool enableWarp = settings.WarpMode != WarpRoutingMode.Off && (warpAccount is { IsValid: true } || xrayWarpSocksPort > 0);
        bool useXrayWarpBridge = enableWarp && xrayWarpSocksPort > 0;

        JsonObject proxyOutbound = xrayBridgeSocksPort > 0
            ? new JsonObject
            {
                ["type"] = "socks",
                ["tag"] = "proxy",
                ["server"] = "127.0.0.1",
                ["server_port"] = xrayBridgeSocksPort,
                ["version"] = "5"
            }
            : BuildProxyOutbound(profile);

        if (usePreResolvedHost)
        {
            proxyOutbound["domain_resolver"] = new JsonObject
            {
                ["server"] = "dns-hosts",
                ["strategy"] = preResolvedServerIp!.Contains(':') ? "ipv6_only" : "prefer_ipv4"
            };
        }
        else if (isDomainProfileAddr)
        {
            proxyOutbound["domain_resolver"] = new JsonObject
            {
                ["server"] = "dns-direct",
                ["strategy"] = "prefer_ipv4"
            };
        }

        bool hasGeoipIrSrs = false;
        if (settings.BypassIran)
        {
            var (_, geoipCheckPath) = StorageService.ResolveAndEnsureIranRuleSets();
            hasGeoipIrSrs = !string.IsNullOrWhiteSpace(geoipCheckPath) && System.IO.File.Exists(geoipCheckPath);
        }

        var root = new JsonObject
        {
            ["log"] = new JsonObject
            {
                ["level"] = "info",
                ["timestamp"] = true
            },
            ["dns"] = BuildDns(
                settings,
                isDomainProfileAddr ? cleanProfileAddr : null,
                usePreResolvedHost ? preResolvedServerIp : null,
                physicalDnsIp,
                enableWarp,
                useXrayWarpBridge),
            ["inbounds"] = BuildInbounds(settings, tunExcludeCidrs, excludeIranGeoipSet: settings.BypassIran && hasGeoipIrSrs)
        };

        if (enableWarp && !useXrayWarpBridge && warpAccount != null)
        {
            root["endpoints"] = BuildWarpEndpoints(warpAccount, overrideWarpEndpointHost, overrideWarpEndpointPort);
        }

        var outboundsArr = new JsonArray
        {
            proxyOutbound
        };
        if (useXrayWarpBridge)
        {
            outboundsArr.Add(new JsonObject
            {
                ["type"] = "socks",
                ["tag"] = "warp-out",
                ["server"] = "127.0.0.1",
                ["server_port"] = xrayWarpSocksPort,
                ["version"] = "5"
            });
        }
        outboundsArr.Add(new JsonObject
        {
            ["type"] = "direct",
            ["tag"] = "direct",
            ["domain_resolver"] = settings.BypassIran ? "dns-iran" : "dns-direct"
        });
        root["outbounds"] = outboundsArr;
        root["route"] = BuildRoute(settings, enableWarp, useXrayWarpBridge);
        root["experimental"] = new JsonObject
        {
            ["clash_api"] = new JsonObject
            {
                ["external_controller"] = $"127.0.0.1:{settings.ClashApiPort}"
            }
        };

        return root.ToJsonString(PrettyJson);
    }

    private static JsonArray BuildWarpEndpoints(
        WarpAccountInfo warp,
        string? overrideEndpointHost = null,
        int overrideEndpointPort = 0)
    {
        string v4 = warp.AddressV4.Contains('/') ? warp.AddressV4.Trim() : $"{warp.AddressV4.Trim()}/32";
        var addrArr = new JsonArray(v4);
        var allowedIps = new JsonArray("0.0.0.0/0");

        if (!string.IsNullOrWhiteSpace(warp.AddressV6))
        {
            string rawV6 = warp.AddressV6.Trim();
            string v6 = rawV6.Contains('/') ? rawV6 : $"{rawV6}/128";
            addrArr.Add(v6);
            allowedIps.Add("::/0");
        }

        var resArr = new JsonArray();
        if (warp.Reserved is { Length: >= 3 })
        {
            resArr.Add(warp.Reserved[0]);
            resArr.Add(warp.Reserved[1]);
            resArr.Add(warp.Reserved[2]);
        }
        else
        {
            resArr.Add(0);
            resArr.Add(0);
            resArr.Add(0);
        }

        string epHost = !string.IsNullOrWhiteSpace(overrideEndpointHost)
            ? overrideEndpointHost.Trim().Trim('[', ']')
            : (string.IsNullOrWhiteSpace(warp.EndpointHost) ||
               warp.EndpointHost.StartsWith("162.159.192.", StringComparison.Ordinal)
                ? "188.114.98.224"
                : warp.EndpointHost.Trim().Trim('[', ']'));

        int epPort = overrideEndpointPort > 0
            ? overrideEndpointPort
            : (warp.EndpointHost.StartsWith("162.159.192.", StringComparison.Ordinal) || warp.EndpointPort <= 0
                ? 500
                : warp.EndpointPort);

        var peer = new JsonObject
        {
            ["address"] = epHost,
            ["port"] = epPort,
            ["public_key"] = warp.PeerPublicKey,
            ["allowed_ips"] = allowedIps,
            ["persistent_keepalive_interval"] = 25,
            ["reserved"] = resArr
        };

        return new JsonArray
        {
            new JsonObject
            {
                ["type"] = "wireguard",
                ["tag"] = "warp-out",
                ["system"] = false,
                ["address"] = addrArr,
                ["private_key"] = warp.PrivateKey,
                ["peers"] = new JsonArray { peer },
                ["mtu"] = 1220,
                ["detour"] = "proxy",
                ["domain_resolver"] = new JsonObject
                {
                    // Must use dns-remote (detoured via proxy), NEVER dns-warp (self-referential circular deadlock!)
                    ["server"] = "dns-remote",
                    ["strategy"] = epHost.Contains(':') ? "prefer_ipv6" : "ipv4_only"
                }
            }
        };
    }

    public static string BuildBatchDelayTestConfig(IReadOnlyList<(ServerProfile Profile, int Port)> items)
    {
        var inbounds = new JsonArray();
        var outbounds = new JsonArray();
        var rules = new JsonArray();
        for (int i = 0; i < items.Count; i++)
        {
            var (profile, port) = items[i];
            string inbound = $"ping_{i}";
            string outbound = $"node_{i}";
            inbounds.Add(new JsonObject
            {
                ["type"] = "mixed",
                ["tag"] = inbound,
                ["listen"] = "127.0.0.1",
                ["listen_port"] = port
            });
            var ob = BuildProxyOutbound(profile);
            ob["tag"] = outbound;
            outbounds.Add(ob);
            rules.Add(new JsonObject
            {
                ["inbound"] = new JsonArray(inbound),
                ["action"] = "route",
                ["outbound"] = outbound
            });
        }
        outbounds.Add(new JsonObject
        {
            ["type"] = "direct",
            ["tag"] = "direct"
        });

        var root = new JsonObject
        {
            ["log"] = new JsonObject { ["level"] = "error" },
            ["dns"] = new JsonObject
            {
                ["servers"] = new JsonArray
                {
                    new JsonObject { ["type"] = "local", ["tag"] = "dns-direct" }
                },
                ["final"] = "dns-direct"
            },
            ["inbounds"] = inbounds,
            ["outbounds"] = outbounds,
            ["route"] = new JsonObject
            {
                ["default_domain_resolver"] = "dns-direct",
                ["auto_detect_interface"] = true,
                ["rules"] = rules,
                ["final"] = "direct"
            }
        };

        return root.ToJsonString(PrettyJson);
    }

    private static JsonObject BuildDns(
        AppSettings settings,
        string? preResolvedHostDomain = null,
        string? preResolvedServerIp = null,
        string? physicalDnsIp = null,
        bool enableWarp = false,
        bool useXrayWarpBridge = false)
    {
        string remoteServer = string.IsNullOrWhiteSpace(settings.RemoteDns) ? "8.8.8.8" : settings.RemoteDns.Trim();
        string directSetting = string.IsNullOrWhiteSpace(settings.DirectDns) ? "local" : settings.DirectDns.Trim();

        // In TUN mode, NEVER use "type": "local" (Windows svchost Dnscache) because WindRayTUN intercepts
        // svchost's DNS queries and creates a deadlock before the proxy tunnel comes up.
        // Also reject anti-sanction SNI-proxy DNS (Shecan/Electro) for dns-direct so VPN server domains resolve to real IPs!
        if (KillSwitchManager.IsAntiSanctionProxyDns(directSetting))
        {
            directSetting = "8.8.8.8";
        }
        if (settings.Mode == ConnectionMode.Tun && directSetting.Equals("local", StringComparison.OrdinalIgnoreCase))
        {
            string candidatePhys = !string.IsNullOrWhiteSpace(physicalDnsIp) ? physicalDnsIp.Trim() : "8.8.8.8";
            directSetting = KillSwitchManager.IsAntiSanctionProxyDns(candidatePhys) ? "8.8.8.8" : candidatePhys;
        }

        JsonObject directDnsObj = directSetting.Equals("local", StringComparison.OrdinalIgnoreCase)
            ? new JsonObject
            {
                ["type"] = "local",
                ["tag"] = "dns-direct"
            }
            : new JsonObject
            {
                ["type"] = "udp",
                ["tag"] = "dns-direct",
                ["server"] = directSetting
            };

        var servers = new JsonArray();
        var rules = new JsonArray();

        if (!string.IsNullOrWhiteSpace(preResolvedHostDomain) && !string.IsNullOrWhiteSpace(preResolvedServerIp))
        {
            servers.Add(new JsonObject
            {
                ["type"] = "hosts",
                ["tag"] = "dns-hosts",
                ["predefined"] = new JsonObject
                {
                    [preResolvedHostDomain] = preResolvedServerIp.Trim()
                }
            });
            rules.Add(new JsonObject
            {
                ["domain"] = new JsonArray(preResolvedHostDomain),
                ["server"] = "dns-hosts"
            });
        }
        else if (!string.IsNullOrWhiteSpace(preResolvedHostDomain))
        {
            rules.Add(new JsonObject
            {
                ["domain"] = new JsonArray(preResolvedHostDomain),
                ["server"] = "dns-direct"
            });
        }

        string shieldedRemoteDns = ResolveShieldedTunnelDns(settings, remoteServer);
        string shieldedWarpDns = ResolveShieldedTunnelDns(settings, "1.1.1.1");

        if (enableWarp)
        {
            // Resolve WARP-routed domains via Cloudflare 1.1.1.1 (or Family/AdBlock Shield DNS) inside warp-out
            servers.Add(new JsonObject
            {
                ["type"] = "tcp",
                ["tag"] = "dns-warp",
                ["server"] = shieldedWarpDns,
                ["detour"] = "warp-out"
            });
        }

        servers.Add(new JsonObject
        {
            ["type"] = "tcp",
            ["tag"] = "dns-remote",
            ["server"] = shieldedRemoteDns,
            ["detour"] = "proxy"
        });
        servers.Add(directDnsObj);

        if (settings.BypassIran)
        {
            // Dedicated inside-Iran domestic recursive DNS (TIC Telecom Infrastructure 217.218.127.127)
            // so even if Windows adapter/router has 8.8.8.8, 1.1.1.1, Shecan, or Electro configured,
            // Iranian banking GeoDNS & WAFs (Dima, Saderat, Shaparak, Arvan, Sotoon) always resolve to Tehran domestic IPs.
            servers.Add(new JsonObject
            {
                ["type"] = "udp",
                ["tag"] = "dns-iran",
                ["server"] = "217.218.127.127"
            });

            rules.Add(new JsonObject
            {
                ["domain_suffix"] = BuildCriticalIranSuffixJsonArray(),
                ["server"] = "dns-iran"
            });

            var (geositePath, _) = StorageService.ResolveAndEnsureIranRuleSets();
            if (!string.IsNullOrWhiteSpace(geositePath) && System.IO.File.Exists(geositePath))
            {
                rules.Add(new JsonObject
                {
                    ["rule_set"] = new JsonArray("geosite-ir"),
                    ["server"] = "dns-iran"
                });
            }
        }

        if (settings.Mode == ConnectionMode.Tun)
        {
            rules.Add(new JsonObject
            {
                ["process_name"] = new JsonArray("xray.exe", "sudoku.exe", "aether.exe", "psiphon-tunnel-core.exe", "lyrebird.exe"),
                ["server"] = "dns-direct"
            });

            var bypassedProcs = TunProcessMonitorService.ParseBypassSet(settings.TunBypassProcesses);
            if (bypassedProcs.Count > 0)
            {
                var procDnsArr = new JsonArray();
                foreach (var exe in bypassedProcs)
                    procDnsArr.Add(exe);

                rules.Add(new JsonObject
                {
                    ["process_name"] = procDnsArr,
                    ["server"] = settings.BypassIran ? "dns-iran" : "dns-direct"
                });
            }
        }

        if (enableWarp && settings.WarpMode == WarpRoutingMode.Smart)
        {
            var warpDnsDomains = new JsonArray();
            foreach (var d in WarpService.BuildSmartDomainList(settings.CustomWarpDomains))
                warpDnsDomains.Add(d);

            var warpDnsRule = new JsonObject
            {
                ["domain_suffix"] = warpDnsDomains,
                ["server"] = "dns-warp"
            };
            if (useXrayWarpBridge)
                warpDnsRule["strategy"] = "prefer_ipv6";
            rules.Add(warpDnsRule);
        }

        string finalDnsTag = (enableWarp && settings.WarpMode == WarpRoutingMode.Full)
            ? "dns-warp"
            : "dns-remote";

        var dns = new JsonObject
        {
            ["servers"] = servers,
            ["final"] = finalDnsTag,
            ["strategy"] = (useXrayWarpBridge && settings.WarpMode == WarpRoutingMode.Full) ? "prefer_ipv6" : "ipv4_only"
        };

        if (rules.Count > 0)
            dns["rules"] = rules;

        return dns;
    }

    private static JsonArray BuildInbounds(
        AppSettings settings,
        IReadOnlyList<string>? tunExcludeCidrs = null,
        bool excludeIranGeoipSet = false)
    {
        var inbounds = new JsonArray
        {
            new JsonObject
            {
                ["type"] = "mixed",
                ["tag"] = "mixed-in",
                ["listen"] = settings.LanShareEnabled ? "0.0.0.0" : "127.0.0.1",
                ["listen_port"] = settings.MixedPort
            }
        };

        if (settings.Mode == ConnectionMode.Tun)
        {
            var tunObj = new JsonObject
            {
                ["type"] = "tun",
                ["tag"] = "tun-in",
                ["interface_name"] = "WindRayTUN",
                // Capture both IPv4 and IPv6 inside TUN so native ISP IPv6 never leaks real geolocation outside VPN
                ["address"] = new JsonArray("172.19.0.1/30", "fdfe:dcba:9876::1/126"),
                ["mtu"] = settings.TunMtu is >= 1280 and <= 9000 ? settings.TunMtu : 1400,
                ["auto_route"] = true,
                ["strict_route"] = true,
                ["stack"] = string.IsNullOrWhiteSpace(settings.TunStack) ? "mixed" : settings.TunStack
            };

            if (tunExcludeCidrs is { Count: > 0 })
            {
                var exclArr = new JsonArray();
                foreach (var cidr in tunExcludeCidrs)
                    exclArr.Add(cidr);
                tunObj["route_exclude_address"] = exclArr;
            }

            if (excludeIranGeoipSet)
            {
                // Exclude all official Iranian IP subnets from WindRayTUN at the Windows kernel routing table level
                // so browsers & desktop apps talk to Iranian banks directly over physical Wi-Fi/Ethernet (native MTU 1500, no TUN IP).
                tunObj["route_exclude_address_set"] = new JsonArray("geoip-ir");
            }

            inbounds.Add(tunObj);
        }

        return inbounds;
    }

    private static JsonObject BuildProxyOutbound(ServerProfile p)
    {
        string proto = p.Protocol.ToLowerInvariant();
        var ob = new JsonObject
        {
            ["type"] = proto,
            ["tag"] = "proxy",
            ["server"] = p.Address,
            ["server_port"] = p.Port
        };

        switch (proto)
        {
            case "vless":
                ob["uuid"] = p.UuidOrPassword;
                if (!string.IsNullOrWhiteSpace(p.Flow) && p.Network == "tcp" && p.Security is "tls" or "reality")
                    ob["flow"] = p.Flow;
                ob["packet_encoding"] = "xudp";
                ApplyTls(ob, p);
                ApplyTransport(ob, p);
                break;

            case "vmess":
                ob["uuid"] = p.UuidOrPassword;
                ob["security"] = string.IsNullOrWhiteSpace(p.Method) || p.Method == "none" ? "auto" : p.Method;
                ob["alter_id"] = p.AlterId;
                ob["packet_encoding"] = "xudp";
                ApplyTls(ob, p);
                ApplyTransport(ob, p);
                break;

            case "trojan":
                ob["password"] = p.UuidOrPassword;
                ApplyTls(ob, p);
                ApplyTransport(ob, p);
                break;

            case "shadowsocks":
                ob["method"] = string.IsNullOrWhiteSpace(p.Method) ? "aes-256-gcm" : p.Method;
                ob["password"] = p.UuidOrPassword;
                break;

            case "hysteria2":
                ob["password"] = p.UuidOrPassword;
                if (!string.IsNullOrWhiteSpace(p.ObfsType))
                {
                    ob["obfs"] = new JsonObject
                    {
                        ["type"] = p.ObfsType,
                        ["password"] = p.ObfsPassword ?? ""
                    };
                }
                ApplyTls(ob, p, forceTls: true);
                break;

            case "tuic":
                ob["uuid"] = p.UuidOrPassword;
                ob["password"] = p.SecondaryPassword ?? "";
                ob["congestion_control"] = string.IsNullOrWhiteSpace(p.CongestionControl) ? "bbr" : p.CongestionControl;
                ApplyTls(ob, p, forceTls: true);
                break;

            case "ssh":
                ob["user"] = string.IsNullOrWhiteSpace(p.Method) ? "root" : p.Method;
                ob["password"] = p.UuidOrPassword ?? "";
                ob["client_version"] = "SSH-2.0-OpenSSH_9.6";
                break;
        }

        return ob;
    }

    private static void ApplyTls(JsonObject ob, ServerProfile p, bool forceTls = false)
    {
        string sec = p.Security.ToLowerInvariant();
        if (!forceTls && sec is not ("tls" or "reality"))
            return;

        var tls = new JsonObject
        {
            ["enabled"] = true,
            ["server_name"] = string.IsNullOrWhiteSpace(p.Sni) ? p.Address : p.Sni,
            ["insecure"] = p.AllowInsecure
        };

        if (!string.IsNullOrWhiteSpace(p.Alpn))
        {
            var alpnArr = new JsonArray();
            foreach (var item in p.Alpn.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
                alpnArr.Add(item);
            if (alpnArr.Count > 0)
                tls["alpn"] = alpnArr;
        }

        // Apply uTLS fingerprint for TCP/WS/gRPC/HTTP protocols (not QUIC hysteria2/tuic)
        string proto = p.Protocol.ToLowerInvariant();
        if (proto is not ("hysteria2" or "tuic"))
        {
            string fp = NormalizeFingerprint(p.Fingerprint);
            if (sec == "reality" || !string.IsNullOrWhiteSpace(fp))
            {
                tls["utls"] = new JsonObject
                {
                    ["enabled"] = true,
                    ["fingerprint"] = string.IsNullOrWhiteSpace(fp) ? "chrome" : fp
                };
            }
        }

        if (sec == "reality")
        {
            tls["reality"] = new JsonObject
            {
                ["enabled"] = true,
                ["public_key"] = p.RealityPublicKey ?? "",
                ["short_id"] = p.RealityShortId ?? ""
            };
        }

        ob["tls"] = tls;
    }

    private static void ApplyTransport(JsonObject ob, ServerProfile p)
    {
        string net = p.Network.ToLowerInvariant();
        switch (net)
        {
            case "ws":
            {
                var (cleanPath, earlyData) = ExtractWsEarlyData(p.Path);
                var tr = new JsonObject
                {
                    ["type"] = "ws",
                    ["path"] = cleanPath
                };
                string host = !string.IsNullOrWhiteSpace(p.HostHeader) ? p.HostHeader : p.Sni;
                if (!string.IsNullOrWhiteSpace(host))
                {
                    tr["headers"] = new JsonObject
                    {
                        ["Host"] = host
                    };
                }
                if (earlyData > 0)
                {
                    tr["max_early_data"] = earlyData;
                    tr["early_data_header_name"] = "Sec-WebSocket-Protocol";
                }
                ob["transport"] = tr;
                break;
            }

            case "grpc":
            {
                var tr = new JsonObject
                {
                    ["type"] = "grpc"
                };
                if (!string.IsNullOrWhiteSpace(p.ServiceName))
                    tr["service_name"] = p.ServiceName;
                ob["transport"] = tr;
                break;
            }

            case "httpupgrade":
            {
                var tr = new JsonObject
                {
                    ["type"] = "httpupgrade",
                    ["path"] = string.IsNullOrWhiteSpace(p.Path) ? "/" : p.Path
                };
                if (!string.IsNullOrWhiteSpace(p.HostHeader))
                    tr["host"] = p.HostHeader;
                ob["transport"] = tr;
                break;
            }

            case "http":
            case "tcp-http":
            {
                var tr = new JsonObject
                {
                    ["type"] = "http",
                    ["path"] = string.IsNullOrWhiteSpace(p.Path) ? "/" : p.Path
                };
                if (!string.IsNullOrWhiteSpace(p.HostHeader))
                {
                    var hosts = new JsonArray();
                    foreach (var h in p.HostHeader.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
                        hosts.Add(h);
                    if (hosts.Count > 0)
                        tr["host"] = hosts;
                }
                ob["transport"] = tr;
                break;
            }
        }
    }

    private static (string CleanPath, int EarlyData) ExtractWsEarlyData(string? rawPath)
    {
        if (string.IsNullOrWhiteSpace(rawPath))
            return ("/", 0);

        string path = rawPath.Trim();
        if (!path.StartsWith('/'))
            path = "/" + path;

        int edIdx = path.IndexOf("ed=", StringComparison.OrdinalIgnoreCase);
        if (edIdx < 0)
            return (path, 0);

        // Extract ?ed=2048 or &ed=2048
        int qIdx = path.IndexOf('?');
        if (qIdx < 0)
            return (path, 0);

        string basePart = path[..qIdx];
        if (string.IsNullOrEmpty(basePart)) basePart = "/";
        string queryPart = path[(qIdx + 1)..];

        int earlyData = 0;
        var keptParams = new List<string>();
        foreach (var kv in queryPart.Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            if (kv.StartsWith("ed=", StringComparison.OrdinalIgnoreCase))
            {
                int.TryParse(kv[3..], out earlyData);
            }
            else
            {
                keptParams.Add(kv);
            }
        }

        string finalPath = keptParams.Count > 0
            ? $"{basePart}?{string.Join("&", keptParams)}"
            : basePart;

        return (finalPath, earlyData);
    }

    private static string NormalizeFingerprint(string? fp)
    {
        string f = (fp ?? "chrome").Trim().ToLowerInvariant();
        return f switch
        {
            "chrome" or "firefox" or "edge" or "safari" or "360" or "qq" or "ios" or "android" or "random" or "randomized" => f,
            _ => "chrome"
        };
    }

    private static JsonObject BuildRoute(AppSettings settings, bool enableWarp = false, bool useXrayWarpBridge = false)
    {
        var rules = new JsonArray
        {
            new JsonObject
            {
                ["process_name"] = new JsonArray("xray.exe", "sudoku.exe", "aether.exe", "psiphon-tunnel-core.exe", "lyrebird.exe"),
                ["outbound"] = "direct"
            },
            new JsonObject
            {
                ["action"] = "sniff"
            },
            new JsonObject
            {
                ["port"] = 53,
                ["action"] = "hijack-dns"
            },
            new JsonObject
            {
                ["protocol"] = "dns",
                ["action"] = "hijack-dns"
            }
        };

        if (settings.Mode == ConnectionMode.Tun)
        {
            rules.Add(new JsonObject
            {
                ["process_name"] = new JsonArray("xray.exe", "sudoku.exe", "aether.exe", "psiphon-tunnel-core.exe", "lyrebird.exe"),
                ["server"] = "dns-direct"
            });

            var bypassedProcs = TunProcessMonitorService.ParseBypassSet(settings.TunBypassProcesses);
            if (bypassedProcs.Count > 0)
            {
                var procRouteArr = new JsonArray();
                foreach (var exe in bypassedProcs)
                    procRouteArr.Add(exe);

                rules.Add(new JsonObject
                {
                    ["process_name"] = procRouteArr,
                    ["outbound"] = "direct"
                });
            }
        }

        List<string>? smartDomainsList = (enableWarp && settings.WarpMode == WarpRoutingMode.Smart)
            ? WarpService.BuildSmartDomainList(settings.CustomWarpDomains)
            : null;

        string finalOutbound = (enableWarp && settings.WarpMode == WarpRoutingMode.Full)
            ? "warp-out"
            : "proxy";

        string defaultResolverTag = (enableWarp && settings.WarpMode == WarpRoutingMode.Full)
            ? "dns-warp"
            : "dns-remote";

        if (settings.BypassIran || settings.EnforceFamilySafe || settings.EnforceAdBlock)
        {
            // Block Opportunistic DNS-over-TLS (port 853) so OS/browsers always use Split-DNS / Family Shield DNS on port 53
            rules.Add(new JsonObject
            {
                ["port"] = 853,
                ["action"] = "reject"
            });
        }

        if (settings.EnforceAdBlock)
        {
            var adArr = new JsonArray();
            foreach (var d in AdBlockDomainSuffixes) adArr.Add(d);
            rules.Add(new JsonObject
            {
                ["domain_suffix"] = adArr,
                ["action"] = "reject"
            });
        }

        if (settings.EnforceFamilySafe)
        {
            var famArr = new JsonArray();
            foreach (var d in FamilySafeBlockDomainSuffixes) famArr.Add(d);
            rules.Add(new JsonObject
            {
                ["domain_suffix"] = famArr,
                ["action"] = "reject"
            });
        }

        if (enableWarp)
        {
            // Block UDP:443 (HTTP/3 QUIC) unconditionally whenever WARP (Smart or Full) is active so Chrome 131+
            // 2-packet ML-KEM post-quantum QUIC ClientHello NEVER slips past Smart WARP SNI rules in TUN mode!
            rules.Add(new JsonObject
            {
                ["network"] = "udp",
                ["port"] = 443,
                ["action"] = "reject"
            });
        }

        string? geositeIrPath = null;
        string? geoipIrPath = null;
        if (settings.BypassIran)
        {
            (geositeIrPath, geoipIrPath) = StorageService.ResolveAndEnsureIranRuleSets();
        }
        bool hasGeositeSrs = settings.BypassIran && !string.IsNullOrWhiteSpace(geositeIrPath) && System.IO.File.Exists(geositeIrPath);
        bool hasGeoipSrs = settings.BypassIran && !string.IsNullOrWhiteSpace(geoipIrPath) && System.IO.File.Exists(geoipIrPath);

        if (settings.BypassIran)
        {
            rules.Add(new JsonObject
            {
                ["domain_suffix"] = BuildCriticalIranSuffixJsonArray(),
                ["outbound"] = "direct"
            });

            if (hasGeositeSrs)
            {
                rules.Add(new JsonObject
                {
                    ["rule_set"] = new JsonArray("geosite-ir"),
                    ["outbound"] = "direct"
                });
            }
        }

        if (enableWarp && settings.WarpMode == WarpRoutingMode.Smart && smartDomainsList is { Count: > 0 })
        {
            var warpDomains = new JsonArray();
            foreach (var d in smartDomainsList)
                warpDomains.Add(d);

            rules.Add(new JsonObject
            {
                ["domain_suffix"] = warpDomains,
                ["outbound"] = "warp-out"
            });
        }

        // Route Iran's 10.10.34.0/24 DNS-hijack censorship IP range into the proxy/WARP tunnel BEFORE ip_is_private->direct
        // so Xray's destOverride replaces 10.10.34.35 with the sniffed TLS SNI (e.g. youtube.com / instagram.com)!
        rules.Add(new JsonObject
        {
            ["ip_cidr"] = new JsonArray("10.10.34.0/24"),
            ["outbound"] = finalOutbound
        });

        if (settings.BypassLan)
        {
            rules.Add(new JsonObject
            {
                ["ip_is_private"] = true,
                ["outbound"] = "direct"
            });
        }

        if (hasGeoipSrs)
        {
            rules.Add(new JsonObject
            {
                ["rule_set"] = new JsonArray("geoip-ir"),
                ["outbound"] = "direct"
            });
        }

        var routeObj = new JsonObject
        {
            // CRITICAL: Never use dns-direct (local ISP / Shecan / Electro DNS) as default_domain_resolver!
            // Always resolve proxied & WARP domains via encrypted tunnel DNS (dns-warp / dns-remote).
            ["default_domain_resolver"] = new JsonObject
            {
                ["server"] = defaultResolverTag,
                ["strategy"] = (useXrayWarpBridge && settings.WarpMode == WarpRoutingMode.Full) ? "prefer_ipv6" : "ipv4_only"
            },
            ["auto_detect_interface"] = true,
            ["final"] = finalOutbound,
            ["rules"] = rules
        };

        if (hasGeositeSrs || hasGeoipSrs)
        {
            var ruleSets = new JsonArray();
            if (hasGeositeSrs)
            {
                ruleSets.Add(new JsonObject
                {
                    ["tag"] = "geosite-ir",
                    ["type"] = "local",
                    ["format"] = "binary",
                    ["path"] = geositeIrPath!.Replace('\\', '/')
                });
            }
            if (hasGeoipSrs)
            {
                ruleSets.Add(new JsonObject
                {
                    ["tag"] = "geoip-ir",
                    ["type"] = "local",
                    ["format"] = "binary",
                    ["path"] = geoipIrPath!.Replace('\\', '/')
                });
            }
            routeObj["rule_set"] = ruleSets;
        }

        return routeObj;
    }
}
