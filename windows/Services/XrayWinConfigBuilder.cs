using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.Json.Serialization.Metadata;
using WindRay.Models;

namespace WindRay.Services;

/// <summary>
/// Generates v2rayN-compatible Xray 26 JSON configurations supporting VLESS Post-Quantum Encryption
/// (mlkem768x25519plus), TCP HTTP-header obfuscation (headerType=http), Post-Quantum Reality (pqv/mldsa65Verify),
/// XHTTP/SplitHTTP, WS, gRPC, HTTPUpgrade, VMess, Trojan, and Shadowsocks.
/// </summary>
public static class XrayWinConfigBuilder
{
    private static readonly JsonSerializerOptions PrettyJson = new()
    {
        WriteIndented = true,
        TypeInfoResolver = new DefaultJsonTypeInfoResolver()
    };

    public static bool IsXrayProtocol(ServerProfile p)
    {
        string proto = (p.Protocol ?? "").Trim().ToLowerInvariant();
        return proto is "vless" or "vmess" or "trojan" or "shadowsocks";
    }

    /// <summary>
    /// Returns true ONLY when the profile uses Xray-26-exclusive features not supported natively by sing-box
    /// (such as VLESS Post-Quantum mlkem768x25519plus encryption, TCP HTTP-header obfuscation, XHTTP, or Reality pqv).
    /// Standard VLESS/VMess/Trojan/SS profiles run directly in single-process sing-box for zero-overhead TUN!
    /// </summary>
    public static bool NeedsXrayBridge(ServerProfile p)
    {
        if (!IsXrayProtocol(p)) return false;

        string proto = (p.Protocol ?? "").Trim().ToLowerInvariant();
        string net = (p.Network ?? "").Trim().ToLowerInvariant();
        string hdr = (p.HeaderType ?? "").Trim().ToLowerInvariant();
        string method = (p.Method ?? "").Trim();

        if (proto == "vless" &&
            !string.IsNullOrEmpty(method) &&
            !method.Equals("none", StringComparison.OrdinalIgnoreCase) &&
            !method.Equals("auto", StringComparison.OrdinalIgnoreCase))
        {
            return true;
        }

        if (net is "tcp-http" or "xhttp" or "splithttp" || hdr == "http")
            return true;

        if (!string.IsNullOrWhiteSpace(p.RealityPqv))
            return true;

        return false;
    }

    public static string LastDetectedIspKey { get; set; } = "";

    /// <summary>
    /// Returns "oob" (MCI/Pishgaman or forced "on"), "fragA" (Irancell/TCI), or "none" ("off" or other ISPs).
    /// </summary>
    public static string ResolveAntiDpiProfile(AppSettings settings)
    {
        string mode = (settings.OobDpiMode ?? "off").Trim().ToLowerInvariant();
        if (mode is "oob" or "mci" or "on") return "oob";
        if (mode is "fraga" or "irancell") return "fragA";
        if (mode != "auto") return "none";
        string isp = (LastDetectedIspKey ?? "").Trim().ToLowerInvariant();
        if (isp.Contains("mci") || isp.Contains("hamrah") || isp.Contains("pishgaman"))
            return "oob";
        if (isp.Contains("irancell") || isp.Contains("mtn") || isp.Contains("tci") || isp.Contains("mokhaberat"))
            return "fragA";
        return "none";
    }

    public static bool ShouldEnableTcpOob(AppSettings settings) => ResolveAntiDpiProfile(settings) != "none";

    private static JsonObject BuildTcpFragAOutbound(string? outboundInterfaceName = null)
    {
        var sockopt = new JsonObject
        {
            ["tcpUserTimeout"] = 15000,
            ["tcpKeepAliveInterval"] = 25,
            ["tcpKeepAliveIdle"] = 45,
            ["domainStrategy"] = "ForceIP",
            ["happyEyeballs"] = new JsonObject
            {
                ["tryDelayMs"] = 300,
                ["prioritizeIPv6"] = true,
                ["interleave"] = 4,
                ["assuranceFirstInterleave"] = true,
                ["maxConcurrentTry"] = 32
            }
        };
        if (!string.IsNullOrWhiteSpace(outboundInterfaceName))
            sockopt["interface"] = outboundInterfaceName;

        return new JsonObject
        {
            ["tag"] = "tcp-fragment-tls",
            ["protocol"] = "direct",
            ["streamSettings"] = new JsonObject
            {
                ["finalmask"] = new JsonObject
                {
                    ["tcp"] = new JsonArray
                    {
                        new JsonObject
                        {
                            ["type"] = "merge",
                            ["settings"] = new JsonObject
                            {
                                ["times"] = 100,
                                ["delayMs"] = 30,
                                ["maxBytes"] = 16384
                            }
                        },
                        new JsonObject
                        {
                            ["type"] = "fragment",
                            ["settings"] = new JsonObject
                            {
                                ["packets"] = "tlshello",
                                ["lengths"] = new JsonArray("6", "32", "1"),
                                ["delays"] = new JsonArray("0"),
                                ["maxSplit"] = "0"
                            }
                        },
                        new JsonObject
                        {
                            ["type"] = "fragment",
                            ["settings"] = new JsonObject
                            {
                                ["packets"] = "1-1",
                                ["lengths"] = new JsonArray("48", "1"),
                                ["delays"] = new JsonArray("1"),
                                ["maxSplit"] = "11"
                            }
                        }
                    }
                },
                ["sockopt"] = sockopt
            }
        };
    }

    private static JsonObject BuildTcpOobOutbound(string? outboundInterfaceName = null)
    {
        var sockopt = new JsonObject
        {
            ["dialMode"] = "oob.0,0",
            ["tcpUserTimeout"] = 15000,
            ["tcpKeepAliveInterval"] = 25,
            ["tcpKeepAliveIdle"] = 45,
            ["domainStrategy"] = "ForceIP",
            ["happyEyeballs"] = new JsonObject
            {
                ["tryDelayMs"] = 300,
                ["prioritizeIPv6"] = true,
                ["interleave"] = 4,
                ["assuranceFirstInterleave"] = true,
                ["maxConcurrentTry"] = 32
            }
        };
        if (!string.IsNullOrWhiteSpace(outboundInterfaceName))
            sockopt["interface"] = outboundInterfaceName;

        return new JsonObject
        {
            ["tag"] = "tcp-oob",
            ["protocol"] = "direct",
            ["streamSettings"] = new JsonObject
            {
                ["finalmask"] = new JsonObject
                {
                    ["tcp"] = new JsonArray
                    {
                        new JsonObject
                        {
                            ["type"] = "merge",
                            ["settings"] = new JsonObject
                            {
                                ["times"] = 100,
                                ["delayMs"] = 30,
                                ["maxBytes"] = 16384
                            }
                        },
                        new JsonObject
                        {
                            ["type"] = "fragment",
                            ["settings"] = new JsonObject
                            {
                                ["packets"] = "1-1",
                                ["lengths"] = new JsonArray("43"),
                                ["delays"] = new JsonArray("30"),
                                ["maxSplit"] = "2"
                            }
                        }
                    }
                },
                ["sockopt"] = sockopt
            }
        };
    }

    public static string BuildSingleBridgeConfig(
        ServerProfile p,
        int localSocksOrMixedPort,
        bool socksWithUdp = true,
        string? outboundInterfaceName = null,
        string? preResolvedServerIp = null,
        bool enableTcpOob = false,
        string antiDpiProfile = "none")
    {
        var inbound = new JsonObject
        {
            ["tag"] = "local-in",
            ["port"] = localSocksOrMixedPort,
            ["listen"] = "127.0.0.1",
            ["protocol"] = socksWithUdp ? "socks" : "mixed",
            ["sniffing"] = new JsonObject
            {
                ["enabled"] = true,
                ["routeOnly"] = false,
                ["destOverride"] = new JsonArray("http", "tls")
            }
        };
        if (socksWithUdp)
        {
            inbound["settings"] = new JsonObject
            {
                ["auth"] = "noauth",
                ["udp"] = true,
                ["ip"] = "127.0.0.1"
            };
        }

        string cleanAddr = (p.Address ?? "").Trim().Trim('[', ']');
        bool isDomainAddr = !string.IsNullOrWhiteSpace(cleanAddr) && !System.Net.IPAddress.TryParse(cleanAddr, out _);

        string effectiveProfile = antiDpiProfile != "none" ? antiDpiProfile : (enableTcpOob ? "oob" : "none");
        bool isVless = (p.Protocol ?? "").Trim().Equals("vless", StringComparison.OrdinalIgnoreCase);
        string? dialerTag = isVless ? (effectiveProfile == "fragA" ? "tcp-fragment-tls" : (effectiveProfile == "oob" ? "tcp-oob" : null)) : null;
        var proxyOb = BuildOutbound(p, "proxy", outboundInterfaceName, useResolvedIpStrategy: isDomainAddr, useTcpOob: dialerTag != null, antiDpiDialerTag: dialerTag);
        var directOb = new JsonObject
        {
            ["protocol"] = "freedom",
            ["tag"] = "direct"
        };
        if (!string.IsNullOrWhiteSpace(outboundInterfaceName))
        {
            directOb["streamSettings"] = new JsonObject
            {
                ["sockopt"] = new JsonObject { ["interface"] = outboundInterfaceName }
            };
        }

        var outboundsArr = new JsonArray { proxyOb };
        if (dialerTag == "tcp-fragment-tls")
            outboundsArr.Add(BuildTcpFragAOutbound(outboundInterfaceName));
        else if (dialerTag == "tcp-oob")
            outboundsArr.Add(BuildTcpOobOutbound(outboundInterfaceName));
        outboundsArr.Add(directOb);

        var singleDnsServers = new JsonArray("tcp://8.8.8.8", "tcp://1.1.1.1");
        if (isDomainAddr && string.IsNullOrWhiteSpace(preResolvedServerIp))
        {
            singleDnsServers.Add(new JsonObject
            {
                ["address"] = "8.8.4.4",
                ["domains"] = new JsonArray($"full:{cleanAddr}"),
                ["queryStrategy"] = "UseIP",
                ["skipFallback"] = true
            });
        }

        var dnsObj = new JsonObject
        {
            ["tag"] = "dns-internal",
            ["queryStrategy"] = "UseIPv4",
            ["servers"] = singleDnsServers
        };
        if (!string.IsNullOrWhiteSpace(preResolvedServerIp) && isDomainAddr)
        {
            dnsObj["hosts"] = new JsonObject
            {
                [cleanAddr] = preResolvedServerIp.Trim()
            };
        }

        var root = new JsonObject
        {
            ["log"] = new JsonObject { ["loglevel"] = "warning" },
            ["dns"] = dnsObj,
            ["inbounds"] = new JsonArray { inbound },
            ["outbounds"] = outboundsArr,
            ["routing"] = new JsonObject
            {
                ["domainStrategy"] = "AsIs",
                ["rules"] = new JsonArray
                {
                    new JsonObject
                    {
                        ["type"] = "field",
                        ["inboundTag"] = new JsonArray("dns-internal"),
                        ["ip"] = new JsonArray("8.8.4.4/32"),
                        ["outboundTag"] = "direct"
                    },
                    new JsonObject
                    {
                        ["type"] = "field",
                        ["inboundTag"] = new JsonArray("dns-internal"),
                        ["outboundTag"] = "proxy"
                    }
                }
            }
        };

        return root.ToJsonString(PrettyJson);
    }

    /// <summary>
    /// Builds a dual-inbound Xray config (or single WARP mixed inbound when proxySocksPort &lt;= 0) providing:
    /// 1) Local SOCKS5 raw proxy bridge on proxySocksPort -> "proxy"
    /// 2) Local SOCKS5/Mixed WARP WireGuard bridge on warpSocksPort -> "warp-out" (dialerProxy: "proxy", UseIPv6v4 dual-stack)
    /// Using Xray's WireGuard engine with UseIPv6v4 routes Gemini/Google/ChatGPT/Claude over Cloudflare WARP's dedicated
    /// unshared IPv6 (/128) so Google internal GeoDB (MgUcDb) never hits tainted shared IPv4 (104.28.215.x = IR),
    /// while automatically falling back to WARP IPv4 for IPv4-only hosts (e.g. GitHub / ipify).
    /// </summary>
    public static string BuildDualBridgeWithWarpConfig(
        ServerProfile p,
        int proxySocksPort,
        int warpSocksPort,
        WarpAccountInfo warp,
        string? outboundInterfaceName = null,
        string? preResolvedServerIp = null,
        string? overrideWarpHost = null,
        int overrideWarpPort = 0,
        bool warpInboundAsMixedHttp = false,
        bool enableTcpOob = false,
        string antiDpiProfile = "none")
    {
        string cleanAddr = (p.Address ?? "").Trim().Trim('[', ']');
        bool isDomainAddr = !string.IsNullOrWhiteSpace(cleanAddr) && !System.Net.IPAddress.TryParse(cleanAddr, out _);

        string epHost = !string.IsNullOrWhiteSpace(overrideWarpHost)
            ? overrideWarpHost.Trim().Trim('[', ']')
            : (string.IsNullOrWhiteSpace(warp.EndpointHost) ||
               warp.EndpointHost.StartsWith("162.159.192.", StringComparison.Ordinal)
                ? "188.114.98.224"
                : warp.EndpointHost.Trim().Trim('[', ']'));

        int epPort = overrideWarpPort > 0
            ? overrideWarpPort
            : (warp.EndpointHost.StartsWith("162.159.192.", StringComparison.Ordinal) || warp.EndpointPort <= 0
                ? 500
                : warp.EndpointPort);

        string epFormatted = epHost.Contains(':') ? $"[{epHost}]:{epPort}" : $"{epHost}:{epPort}";

        var addrArr = new JsonArray(warp.AddressV4.Contains('/') ? warp.AddressV4.Trim() : $"{warp.AddressV4.Trim()}/32");
        if (!string.IsNullOrWhiteSpace(warp.AddressV6))
        {
            string rawV6 = warp.AddressV6.Trim();
            addrArr.Add(rawV6.Contains('/') ? rawV6 : $"{rawV6}/128");
        }

        var resArr = warp.Reserved is { Length: >= 3 }
            ? new JsonArray(warp.Reserved[0], warp.Reserved[1], warp.Reserved[2])
            : new JsonArray(0, 0, 0);

        var warpOb = new JsonObject
        {
            ["tag"] = "warp-out",
            ["protocol"] = "wireguard",
            ["settings"] = new JsonObject
            {
                ["secretKey"] = warp.PrivateKey,
                ["address"] = addrArr,
                ["peers"] = new JsonArray
                {
                    new JsonObject
                    {
                        ["publicKey"] = warp.PeerPublicKey,
                        ["endpoint"] = epFormatted,
                        ["keepAlive"] = 25
                    }
                },
                ["reserved"] = resArr,
                ["mtu"] = 1220,
                ["noKernelTun"] = true,
                ["domainStrategy"] = string.IsNullOrWhiteSpace(warp.AddressV6) ? "UseIPv4" : "UseIPv6v4"
            },
            ["streamSettings"] = new JsonObject
            {
                ["sockopt"] = new JsonObject
                {
                    ["dialerProxy"] = "proxy"
                }
            }
        };

        string effectiveProfile = antiDpiProfile != "none" ? antiDpiProfile : (enableTcpOob ? "oob" : "none");
        bool isVless = (p.Protocol ?? "").Trim().Equals("vless", StringComparison.OrdinalIgnoreCase);
        string? dialerTag = isVless ? (effectiveProfile == "fragA" ? "tcp-fragment-tls" : (effectiveProfile == "oob" ? "tcp-oob" : null)) : null;
        var proxyOb = BuildOutbound(p, "proxy", outboundInterfaceName, useResolvedIpStrategy: isDomainAddr, useTcpOob: dialerTag != null, antiDpiDialerTag: dialerTag);
        var directOb = new JsonObject
        {
            ["protocol"] = "freedom",
            ["tag"] = "direct"
        };
        if (!string.IsNullOrWhiteSpace(outboundInterfaceName))
        {
            directOb["streamSettings"] = new JsonObject
            {
                ["sockopt"] = new JsonObject { ["interface"] = outboundInterfaceName }
            };
        }

        var outboundsArr = new JsonArray { proxyOb };
        if (dialerTag == "tcp-fragment-tls")
            outboundsArr.Add(BuildTcpFragAOutbound(outboundInterfaceName));
        else if (dialerTag == "tcp-oob")
            outboundsArr.Add(BuildTcpOobOutbound(outboundInterfaceName));
        outboundsArr.Add(directOb);

        var inbounds = new JsonArray();
        var rules = new JsonArray
        {
            new JsonObject
            {
                ["type"] = "field",
                ["inboundTag"] = new JsonArray("dns-internal"),
                ["ip"] = new JsonArray("8.8.4.4/32"),
                ["outboundTag"] = "direct"
            },
            new JsonObject
            {
                ["type"] = "field",
                ["inboundTag"] = new JsonArray("dns-internal"),
                ["outboundTag"] = "warp-out"
            }
        };

        if (proxySocksPort > 0)
        {
            inbounds.Add(new JsonObject
            {
                ["tag"] = "in-proxy",
                ["port"] = proxySocksPort,
                ["listen"] = "127.0.0.1",
                ["protocol"] = "socks",
                ["sniffing"] = new JsonObject
                {
                    ["enabled"] = true,
                    ["routeOnly"] = false,
                    ["destOverride"] = new JsonArray("http", "tls")
                },
                ["settings"] = new JsonObject
                {
                    ["auth"] = "noauth",
                    ["udp"] = true,
                    ["ip"] = "127.0.0.1"
                }
            });
            rules.Add(new JsonObject
            {
                ["type"] = "field",
                ["inboundTag"] = new JsonArray("in-proxy"),
                ["outboundTag"] = "proxy"
            });
        }

        var warpIn = new JsonObject
        {
            ["tag"] = "in-warp",
            ["port"] = warpSocksPort,
            ["listen"] = "127.0.0.1",
            ["protocol"] = warpInboundAsMixedHttp ? "mixed" : "socks",
            ["sniffing"] = new JsonObject
            {
                ["enabled"] = true,
                ["routeOnly"] = false,
                ["destOverride"] = new JsonArray("http", "tls")
            }
        };
        if (!warpInboundAsMixedHttp)
        {
            warpIn["settings"] = new JsonObject
            {
                ["auth"] = "noauth",
                ["udp"] = true,
                ["ip"] = "127.0.0.1"
            };
        }
        inbounds.Add(warpIn);
        rules.Add(new JsonObject
        {
            ["type"] = "field",
            ["inboundTag"] = new JsonArray("in-warp"),
            ["outboundTag"] = "warp-out"
        });

        var dnsServers = new JsonArray
        {
            "tcp://1.1.1.1",
            "tcp://1.0.0.1"
        };
        if (isDomainAddr && string.IsNullOrWhiteSpace(preResolvedServerIp))
        {
            dnsServers.Add(new JsonObject
            {
                ["address"] = "8.8.4.4",
                ["domains"] = new JsonArray($"full:{cleanAddr}"),
                ["queryStrategy"] = "UseIP",
                ["skipFallback"] = true
            });
        }

        var dnsObj = new JsonObject
        {
            ["tag"] = "dns-internal",
            ["queryStrategy"] = "UseIP",
            ["servers"] = dnsServers
        };
        if (!string.IsNullOrWhiteSpace(preResolvedServerIp) && isDomainAddr)
        {
            dnsObj["hosts"] = new JsonObject
            {
                [cleanAddr] = preResolvedServerIp.Trim()
            };
        }

        var root = new JsonObject
        {
            ["log"] = new JsonObject { ["loglevel"] = "warning" },
            ["dns"] = dnsObj,
            ["inbounds"] = inbounds,
            ["outbounds"] = new JsonArray { warpOb, proxyOb, directOb },
            ["routing"] = new JsonObject
            {
                ["domainStrategy"] = "AsIs",
                ["rules"] = rules
            }
        };

        return root.ToJsonString(PrettyJson);
    }

    public static string BuildBatchPingConfig(
        IReadOnlyList<(ServerProfile Profile, int Port)> items,
        string? outboundInterfaceName = null)
    {
        var inbounds = new JsonArray();
        var outbounds = new JsonArray();
        var rules = new JsonArray
        {
            new JsonObject
            {
                ["type"] = "field",
                ["inboundTag"] = new JsonArray("dns-internal"),
                ["outboundTag"] = "direct"
            }
        };

        for (int i = 0; i < items.Count; i++)
        {
            var (profile, port) = items[i];
            string inTag = $"in_{i}";
            string outTag = $"out_{i}";

            inbounds.Add(new JsonObject
            {
                ["tag"] = inTag,
                ["port"] = port,
                ["listen"] = "127.0.0.1",
                ["protocol"] = "http"
            });

            outbounds.Add(BuildOutbound(profile, outTag, outboundInterfaceName, useResolvedIpStrategy: true));

            rules.Add(new JsonObject
            {
                ["type"] = "field",
                ["inboundTag"] = new JsonArray(inTag),
                ["outboundTag"] = outTag
            });
        }

        var directOb = new JsonObject { ["protocol"] = "freedom", ["tag"] = "direct" };
        if (!string.IsNullOrWhiteSpace(outboundInterfaceName))
        {
            directOb["streamSettings"] = new JsonObject
            {
                ["sockopt"] = new JsonObject { ["interface"] = outboundInterfaceName }
            };
        }
        outbounds.Add(directOb);

        var root = new JsonObject
        {
            ["log"] = new JsonObject { ["loglevel"] = "none" },
            ["dns"] = new JsonObject
            {
                ["tag"] = "dns-internal",
                ["servers"] = new JsonArray("tcp://8.8.8.8", "tcp://1.1.1.1")
            },
            ["inbounds"] = inbounds,
            ["outbounds"] = outbounds,
            ["routing"] = new JsonObject
            {
                ["domainStrategy"] = "AsIs",
                ["rules"] = rules
            }
        };

        return root.ToJsonString(PrettyJson);
    }

    public static JsonObject BuildOutbound(
        ServerProfile p,
        string tag,
        string? outboundInterfaceName = null,
        bool useResolvedIpStrategy = false,
        bool useTcpOob = false,
        string? antiDpiDialerTag = null)
    {
        string proto = (p.Protocol ?? "vless").Trim().ToLowerInvariant();
        var ob = new JsonObject
        {
            ["tag"] = tag,
            ["protocol"] = proto
        };

        switch (proto)
        {
            case "vless":
            {
                string enc = string.IsNullOrWhiteSpace(p.Method) || p.Method.Equals("auto", StringComparison.OrdinalIgnoreCase)
                    ? "none"
                    : p.Method.Trim();

                // patterniha Xray 26.12.8: Flat VLESS settings (settings.vnext removed)
                var flatSettings = new JsonObject
                {
                    ["address"] = p.Address,
                    ["port"] = p.Port,
                    ["id"] = p.UuidOrPassword,
                    ["encryption"] = enc
                };
                if (!string.IsNullOrWhiteSpace(p.Flow) && p.Network == "tcp" && p.Security is "tls" or "reality")
                    flatSettings["flow"] = p.Flow;
                ob["settings"] = flatSettings;

                var vlessSs = BuildStreamSettings(p);
                if (useTcpOob || !string.IsNullOrWhiteSpace(antiDpiDialerTag))
                {
                    var so = vlessSs["sockopt"] as JsonObject ?? new JsonObject();
                    so["dialerProxy"] = string.IsNullOrWhiteSpace(antiDpiDialerTag) ? "tcp-oob" : antiDpiDialerTag;
                    vlessSs["sockopt"] = so;
                }
                ob["streamSettings"] = vlessSs;
                break;
            }

            case "vmess":
            {
                string sec = string.IsNullOrWhiteSpace(p.Method) || p.Method == "none" ? "auto" : p.Method;
                var user = new JsonObject
                {
                    ["id"] = p.UuidOrPassword,
                    ["alterId"] = p.AlterId,
                    ["security"] = sec
                };
                ob["settings"] = new JsonObject
                {
                    ["vnext"] = new JsonArray
                    {
                        new JsonObject
                        {
                            ["address"] = p.Address,
                            ["port"] = p.Port,
                            ["users"] = new JsonArray { user }
                        }
                    }
                };
                ob["streamSettings"] = BuildStreamSettings(p);
                break;
            }

            case "trojan":
            {
                ob["settings"] = new JsonObject
                {
                    ["servers"] = new JsonArray
                    {
                        new JsonObject
                        {
                            ["address"] = p.Address,
                            ["port"] = p.Port,
                            ["password"] = p.UuidOrPassword
                        }
                    }
                };
                ob["streamSettings"] = BuildStreamSettings(p);
                break;
            }

            case "shadowsocks":
            {
                ob["settings"] = new JsonObject
                {
                    ["servers"] = new JsonArray
                    {
                        new JsonObject
                        {
                            ["address"] = p.Address,
                            ["port"] = p.Port,
                            ["method"] = string.IsNullOrWhiteSpace(p.Method) || p.Method == "auto" ? "aes-256-gcm" : p.Method,
                            ["password"] = p.UuidOrPassword
                        }
                    }
                };
                ob["streamSettings"] = new JsonObject { ["network"] = "tcp" };
                break;
            }
        }

        if (ob["streamSettings"] is JsonObject ssObj)
        {
            var sockopt = new JsonObject();
            if (!string.IsNullOrWhiteSpace(outboundInterfaceName))
                sockopt["interface"] = outboundInterfaceName;
            if (useResolvedIpStrategy)
                sockopt["domainStrategy"] = "UseIP";
            if (sockopt.Count > 0)
                ssObj["sockopt"] = sockopt;
        }

        return ob;
    }

    private static JsonObject BuildStreamSettings(ServerProfile p)
    {
        var ss = new JsonObject();
        string net = (p.Network ?? "tcp").Trim().ToLowerInvariant();

        switch (net)
        {
            case "tcp-http":
            {
                ss["network"] = "tcp";
                var headers = new JsonObject
                {
                    ["User-Agent"] = new JsonArray("Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/53.0.2785.143 Safari/537.36"),
                    ["Accept-Encoding"] = new JsonArray("gzip, deflate"),
                    ["Connection"] = new JsonArray("keep-alive"),
                    ["Pragma"] = new JsonArray("no-cache")
                };
                if (!string.IsNullOrWhiteSpace(p.HostHeader))
                {
                    var hostArr = new JsonArray();
                    foreach (var h in p.HostHeader.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
                        hostArr.Add(h);
                    if (hostArr.Count > 0)
                        headers["Host"] = hostArr;
                }

                var pathArr = new JsonArray();
                string rawPath = string.IsNullOrWhiteSpace(p.Path) ? "/" : p.Path;
                foreach (var pt in rawPath.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
                    pathArr.Add(pt.StartsWith('/') ? pt : "/" + pt);
                if (pathArr.Count == 0) pathArr.Add("/");

                ss["tcpSettings"] = new JsonObject
                {
                    ["header"] = new JsonObject
                    {
                        ["type"] = "http",
                        ["request"] = new JsonObject
                        {
                            ["version"] = "1.1",
                            ["method"] = "GET",
                            ["path"] = pathArr,
                            ["headers"] = headers
                        }
                    }
                };
                break;
            }

            case "ws":
            {
                ss["network"] = "ws";
                var ws = new JsonObject
                {
                    ["path"] = string.IsNullOrWhiteSpace(p.Path) ? "/" : p.Path
                };
                string host = !string.IsNullOrWhiteSpace(p.HostHeader) ? p.HostHeader : p.Sni;
                if (!string.IsNullOrWhiteSpace(host))
                {
                    ws["host"] = host;
                    ws["headers"] = new JsonObject { ["Host"] = host };
                }
                ss["wsSettings"] = ws;
                break;
            }

            case "grpc":
            {
                ss["network"] = "grpc";
                ss["grpcSettings"] = new JsonObject
                {
                    ["serviceName"] = p.ServiceName ?? "",
                    ["multiMode"] = false
                };
                break;
            }

            case "httpupgrade":
            {
                ss["network"] = "httpupgrade";
                var hu = new JsonObject { ["path"] = string.IsNullOrWhiteSpace(p.Path) ? "/" : p.Path };
                if (!string.IsNullOrWhiteSpace(p.HostHeader))
                    hu["host"] = p.HostHeader;
                ss["httpupgradeSettings"] = hu;
                break;
            }

            case "xhttp":
            {
                ss["network"] = "xhttp";
                var xh = new JsonObject
                {
                    ["path"] = string.IsNullOrWhiteSpace(p.Path) ? "/" : p.Path,
                    ["mode"] = string.IsNullOrWhiteSpace(p.XhttpMode) ? "auto" : p.XhttpMode
                };
                if (!string.IsNullOrWhiteSpace(p.HostHeader))
                    xh["host"] = p.HostHeader;
                ss["xhttpSettings"] = xh;
                break;
            }

            case "http":
            {
                ss["network"] = "http";
                var h2 = new JsonObject
                {
                    ["path"] = string.IsNullOrWhiteSpace(p.Path) ? "/" : p.Path
                };
                if (!string.IsNullOrWhiteSpace(p.HostHeader))
                {
                    var hostArr = new JsonArray();
                    foreach (var h in p.HostHeader.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
                        hostArr.Add(h);
                    if (hostArr.Count > 0) h2["host"] = hostArr;
                }
                ss["httpSettings"] = h2;
                break;
            }

            default:
                ss["network"] = "tcp";
                break;
        }

        string sec = (p.Security ?? "none").Trim().ToLowerInvariant();
        switch (sec)
        {
            case "tls":
            {
                ss["security"] = "tls";
                var tls = new JsonObject
                {
                    ["serverName"] = string.IsNullOrWhiteSpace(p.Sni) ? p.Address : p.Sni,
                    ["allowInsecure"] = p.AllowInsecure,
                    ["fingerprint"] = NormalizeFp(p.Fingerprint)
                };
                if (!string.IsNullOrWhiteSpace(p.Alpn))
                {
                    var alpnArr = new JsonArray();
                    foreach (var a in p.Alpn.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
                        alpnArr.Add(a);
                    if (alpnArr.Count > 0) tls["alpn"] = alpnArr;
                }
                ss["tlsSettings"] = tls;
                break;
            }

            case "reality":
            {
                ss["security"] = "reality";
                var reality = new JsonObject
                {
                    ["serverName"] = string.IsNullOrWhiteSpace(p.Sni) ? p.Address : p.Sni,
                    ["fingerprint"] = NormalizeFp(p.Fingerprint),
                    ["publicKey"] = p.RealityPublicKey ?? "",
                    ["shortId"] = p.RealityShortId ?? "",
                    ["spiderX"] = p.SpiderX ?? ""
                };
                if (!string.IsNullOrWhiteSpace(p.RealityPqv))
                    reality["mldsa65Verify"] = p.RealityPqv;
                ss["realitySettings"] = reality;
                break;
            }

            default:
                ss["security"] = "none";
                break;
        }

        return ss;
    }

    private static string NormalizeFp(string? fp)
    {
        string f = (fp ?? "chrome").Trim().ToLowerInvariant();
        return f is "chrome" or "firefox" or "safari" or "ios" or "android" or "edge" or "360" or "qq" or "random" or "randomized"
            ? f
            : "chrome";
    }
}
