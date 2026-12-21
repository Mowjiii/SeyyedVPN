using System.Text;
using System.Text.Json;
using WindRay.Models;

namespace WindRay.Services;

public static class V2RayLinkParser
{
    private static readonly string[] SupportedSchemes =
        ["vless://", "vmess://", "trojan://", "ss://", "hysteria2://", "hy2://", "tuic://", "sudoku://", "ssh://", "aether://"];

    public static (List<ServerProfile> Profiles, List<string> SubscriptionUrls) ParseInput(
        string rawInput,
        string groupName = "Manual",
        string subscriptionId = "")
    {
        var profiles = new List<ServerProfile>();
        var subUrls = new List<string>();

        if (string.IsNullOrWhiteSpace(rawInput))
            return (profiles, subUrls);

        string text = rawInput.Trim();

        // If input has no "://", try decoding it as Base64 subscription payload
        if (!text.Contains("://"))
        {
            string? decoded = TryDecodeBase64(text);
            if (!string.IsNullOrWhiteSpace(decoded) && decoded.Contains("://"))
                text = decoded;
        }

        var lines = text.Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
        foreach (var rawLine in lines)
        {
            // A line might also have multiple space-separated links
            var tokens = rawLine.Contains("://") && rawLine.Count(c => c == ':') > 3 && rawLine.Contains(' ')
                ? SplitEmbeddedLinks(rawLine)
                : [rawLine];

            foreach (var line in tokens)
            {
                if (line.StartsWith("https://", StringComparison.OrdinalIgnoreCase) ||
                    line.StartsWith("http://", StringComparison.OrdinalIgnoreCase))
                {
                    if (Uri.TryCreate(line, UriKind.Absolute, out _))
                        subUrls.Add(line.Trim());
                    continue;
                }

                var profile = ParseSingleLink(line, groupName, subscriptionId);
                if (profile != null)
                    profiles.Add(profile);
            }
        }

        return (profiles, subUrls);
    }

    private static List<string> SplitEmbeddedLinks(string text)
    {
        // Keep intact if space is only inside #remark
        int hashIdx = text.IndexOf('#');
        string beforeHash = hashIdx >= 0 ? text[..hashIdx] : text;
        if (!beforeHash.Contains(' '))
            return [text];

        return text.Split(' ', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).ToList();
    }

    public static ServerProfile? ParseSingleLink(string link, string groupName = "Manual", string subscriptionId = "")
    {
        if (string.IsNullOrWhiteSpace(link)) return null;
        link = link.Trim();

        bool supported = SupportedSchemes.Any(s => link.StartsWith(s, StringComparison.OrdinalIgnoreCase));
        if (!supported) return null;

        try
        {
            if (link.StartsWith("vmess://", StringComparison.OrdinalIgnoreCase))
                return ParseVmess(link, groupName, subscriptionId);
            if (link.StartsWith("vless://", StringComparison.OrdinalIgnoreCase))
                return ParseVlessOrTrojan(link, "vless", groupName, subscriptionId);
            if (link.StartsWith("trojan://", StringComparison.OrdinalIgnoreCase))
                return ParseVlessOrTrojan(link, "trojan", groupName, subscriptionId);
            if (link.StartsWith("ss://", StringComparison.OrdinalIgnoreCase))
                return ParseShadowsocks(link, groupName, subscriptionId);
            if (link.StartsWith("hysteria2://", StringComparison.OrdinalIgnoreCase) ||
                link.StartsWith("hy2://", StringComparison.OrdinalIgnoreCase))
                return ParseHysteria2(link, groupName, subscriptionId);
            if (link.StartsWith("tuic://", StringComparison.OrdinalIgnoreCase))
                return ParseTuic(link, groupName, subscriptionId);
            if (link.StartsWith("sudoku://", StringComparison.OrdinalIgnoreCase))
                return ParseSudoku(link, groupName, subscriptionId);
            if (link.StartsWith("ssh://", StringComparison.OrdinalIgnoreCase))
                return ParseSsh(link, groupName, subscriptionId);
            if (link.StartsWith("aether://", StringComparison.OrdinalIgnoreCase))
                return ParseAether(link, groupName, subscriptionId);
        }
        catch
        {
            // Ignore malformed individual link
        }

        return null;
    }

    private static ServerProfile? ParseAether(string link, string groupName, string subscriptionId)
    {
        var parsed = AetherBridgeHelper.ParseUri(link);
        if (parsed == null)
            return null;

        string host = !string.IsNullOrWhiteSpace(parsed.EndpointHost) ? parsed.EndpointHost : "162.159.198.1";
        int port = parsed.EndpointPort > 0 ? parsed.EndpointPort : (parsed.Transport == "h2" ? 443 : 8443);
        var (detectedCc, cleanName) = CountryDetector.DetectAndClean(parsed.Remark, host);
        string cc = parsed.Region.Length == 2 ? parsed.Region : detectedCc;

        string secBadge = parsed.Psiphon != "off"
            ? $"{parsed.Protocol}+psiphon"
            : parsed.Protocol;

        int hashIdx = link.IndexOf('#');
        string uriWithoutFrag = (hashIdx >= 0 ? link[..hashIdx] : link).Trim();

        return new ServerProfile
        {
            Protocol = "aether",
            Name = string.IsNullOrWhiteSpace(cleanName) ? "Aether MASQUE" : cleanName,
            CountryCode = string.IsNullOrWhiteSpace(cc) ? "GL" : cc,
            Address = host,
            Port = port,
            UuidOrPassword = uriWithoutFrag,
            Network = parsed.Transport,
            Security = secBadge,
            Sni = string.IsNullOrWhiteSpace(parsed.MasqueSni) ? AetherBridgeHelper.DefaultMasqueSni : parsed.MasqueSni,
            RawUri = link,
            GroupName = groupName,
            SubscriptionId = subscriptionId
        };
    }

    private static ServerProfile? ParseSsh(string link, string groupName, string subscriptionId)
    {
        if (!Uri.TryCreate(link, UriKind.Absolute, out var uri))
            return null;

        string host = uri.Host.Trim('[', ']');
        if (string.IsNullOrWhiteSpace(host))
            return null;
        int port = uri.Port > 0 ? uri.Port : 22;

        string user = "root";
        string pass = "";
        if (!string.IsNullOrEmpty(uri.UserInfo))
        {
            int colon = uri.UserInfo.IndexOf(':');
            if (colon >= 0)
            {
                user = SafeUnescape(uri.UserInfo[..colon]);
                pass = SafeUnescape(uri.UserInfo[(colon + 1)..]);
            }
            else
            {
                user = SafeUnescape(uri.UserInfo);
            }
        }

        var query = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var part in uri.Query.TrimStart('?').Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            int eq = part.IndexOf('=');
            if (eq > 0)
                query[SafeUnescape(part[..eq])] = SafeUnescape(part[(eq + 1)..]);
        }
        string transport = query.TryGetValue("transport", out var tr) ? tr.Trim().ToLowerInvariant() : "direct";
        if (transport is not ("direct" or "ws" or "wss"))
            transport = "direct";
        string wsPath = query.TryGetValue("path", out var wp) && !string.IsNullOrWhiteSpace(wp) ? wp.Trim() : "/ssh-ws";
        string sni = query.TryGetValue("sni", out var sniVal) && !string.IsNullOrWhiteSpace(sniVal) ? sniVal.Trim() : host;
        bool insecure = query.TryGetValue("insecure", out var insVal) && (insVal == "1" || insVal.Equals("true", StringComparison.OrdinalIgnoreCase));

        string remark = !string.IsNullOrWhiteSpace(uri.Fragment)
            ? SafeUnescape(uri.Fragment.TrimStart('#'))
            : $"SSH ({host})";
        var (cc, cleanName) = CountryDetector.DetectAndClean(remark, host);

        return new ServerProfile
        {
            Name = cleanName,
            CountryCode = cc,
            Protocol = "ssh",
            Address = host,
            Port = port,
            Method = string.IsNullOrWhiteSpace(user) ? "root" : user,
            UuidOrPassword = pass,
            Network = transport,
            Path = wsPath,
            Sni = sni,
            Security = transport == "wss" ? "tls" : "none",
            AllowInsecure = insecure,
            RawUri = link,
            GroupName = groupName,
            SubscriptionId = subscriptionId
        };
    }

    private static ServerProfile? ParseSudoku(string link, string groupName, string subscriptionId)
    {
        string body = link["sudoku://".Length..].Trim();
        string externalRemark = "";
        int hashIdx = body.IndexOf('#');
        if (hashIdx >= 0)
        {
            externalRemark = SafeUnescape(body[(hashIdx + 1)..]);
            body = body[..hashIdx].Trim();
        }
        if (string.IsNullOrWhiteSpace(body)) return null;

        string? json = TryDecodeBase64(body);
        if (string.IsNullOrWhiteSpace(json)) return null;

        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;
        string host = root.TryGetProperty("h", out var hEl) ? (hEl.GetString() ?? "").Trim() : "";
        int port = root.TryGetProperty("p", out var pEl) && pEl.TryGetInt32(out int pVal) ? pVal : 0;
        if (string.IsNullOrWhiteSpace(host) || port <= 0) return null;

        string rawRemark = !string.IsNullOrWhiteSpace(externalRemark) ? externalRemark : $"Sudoku ({host})";
        var (country, cleanName) = CountryDetector.DetectAndClean(rawRemark, host);
        return new ServerProfile
        {
            Protocol = "sudoku",
            Name = cleanName,
            CountryCode = country,
            Address = host,
            Port = port,
            UuidOrPassword = body,
            Network = "ascii",
            Security = "sudoku",
            RawUri = link,
            GroupName = groupName,
            SubscriptionId = subscriptionId
        };
    }

    public static string BuildSudokuLinkWithPort(string base64Payload, int localMixedPort)
    {
        string? json = TryDecodeBase64(base64Payload);
        if (string.IsNullOrWhiteSpace(json))
            return $"sudoku://{base64Payload}";
        var node = System.Text.Json.Nodes.JsonNode.Parse(json)?.AsObject();
        if (node == null)
            return $"sudoku://{base64Payload}";
        node["m"] = localMixedPort;
        string raw = node.ToJsonString();
        string b64 = Convert.ToBase64String(Encoding.UTF8.GetBytes(raw))
            .Replace('+', '-').Replace('/', '_').TrimEnd('=');
        return $"sudoku://{b64}";
    }

    private static ServerProfile? ParseVmess(string link, string groupName, string subscriptionId)
    {
        string body = link["vmess://".Length..].Trim();

        // Format 1: Standard Base64 JSON
        if (!body.Contains('@'))
        {
            // Sometimes #remark is appended outside base64
            string externalRemark = "";
            int hashIdx = body.IndexOf('#');
            if (hashIdx >= 0)
            {
                externalRemark = SafeUnescape(body[(hashIdx + 1)..]);
                body = body[..hashIdx];
            }

            string? json = TryDecodeBase64(body);
            if (string.IsNullOrWhiteSpace(json) || !json.TrimStart().StartsWith('{'))
                return null;

            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;

            string host = GetJsonString(root, "add");
            int port = GetJsonInt(root, "port", 443);
            string uuid = GetJsonString(root, "id");
            if (string.IsNullOrWhiteSpace(host) || string.IsNullOrWhiteSpace(uuid))
                return null;

            string rawRemark = GetJsonString(root, "ps");
            if (string.IsNullOrWhiteSpace(rawRemark)) rawRemark = externalRemark;

            if (CountryDetector.IsDummyInfoProfile(rawRemark, host, port))
                return null;

            string net = NormalizeNetwork(GetJsonString(root, "net", "tcp"), GetJsonString(root, "type", "none"));
            string tlsField = GetJsonString(root, "tls").ToLowerInvariant();
            string security = (tlsField == "tls" || tlsField == "true" || tlsField == "1") ? "tls" : "none";
            string hostHeader = GetJsonString(root, "host");
            string sni = GetJsonString(root, "sni");
            if (string.IsNullOrWhiteSpace(sni) && security == "tls")
                sni = !string.IsNullOrWhiteSpace(hostHeader) ? hostHeader : host;

            var (country, cleanName) = CountryDetector.DetectAndClean(rawRemark, host);

            return new ServerProfile
            {
                Name = cleanName,
                CountryCode = country,
                Protocol = "vmess",
                Address = host,
                Port = port,
                UuidOrPassword = uuid,
                AlterId = GetJsonInt(root, "aid", 0),
                Method = GetJsonString(root, "scy", "auto"),
                Network = net,
                HeaderType = GetJsonString(root, "type", "none"),
                HostHeader = hostHeader,
                Path = GetJsonString(root, "path"),
                ServiceName = GetJsonString(root, "path"),
                Security = security,
                Sni = sni,
                Fingerprint = GetJsonString(root, "fp", "chrome"),
                Alpn = GetJsonString(root, "alpn"),
                AllowInsecure = GetJsonString(root, "allowInsecure") is "1" or "true",
                RawUri = link,
                GroupName = groupName,
                SubscriptionId = subscriptionId
            };
        }

        // Format 2: URI style vmess://uuid@host:port?...#remark
        return ParseVlessOrTrojan(link, "vmess", groupName, subscriptionId);
    }

    private static ServerProfile? ParseVlessOrTrojan(string link, string protocol, string groupName, string subscriptionId)
    {
        if (!TrySplitStandardUri(link, out string userInfo, out string host, out int port, out var query, out string remark))
            return null;

        if (CountryDetector.IsDummyInfoProfile(remark, host, port))
            return null;

        string defaultSec = protocol == "trojan" ? "tls" : "none";
        string sec = GetQuery(query, "security", defaultSec).ToLowerInvariant();
        if (sec == "xtls") sec = "tls";
        if (sec is not ("none" or "tls" or "reality"))
        {
            if (!string.IsNullOrWhiteSpace(GetQuery(query, "pbk")))
                sec = "reality";
            else
                sec = defaultSec;
        }

        string rawType = GetQuery(query, "type", "tcp");
        string headerType = GetQuery(query, "headerType", "none");
        string net = NormalizeNetwork(rawType, headerType);

        string hostHeader = GetQuery(query, "host");
        string sni = GetQuery(query, "sni", GetQuery(query, "peer"));
        if (string.IsNullOrWhiteSpace(sni) && sec is "tls" or "reality")
            sni = !string.IsNullOrWhiteSpace(hostHeader) ? hostHeader : host;

        string path = GetQuery(query, "path");
        string serviceName = GetQuery(query, "serviceName", path.TrimStart('/'));

        bool insecure = GetQuery(query, "allowInsecure") is "1" or "true" ||
                        GetQuery(query, "insecure") is "1" or "true";

        var (country, cleanName) = CountryDetector.DetectAndClean(remark, host);

        return new ServerProfile
        {
            Name = cleanName,
            CountryCode = country,
            Protocol = protocol,
            Address = host,
            Port = port,
            UuidOrPassword = SafeUnescape(userInfo),
            Method = GetQuery(query, "encryption", protocol == "vless" ? "none" : "auto"),
            Flow = GetQuery(query, "flow"),
            Network = net,
            HeaderType = headerType,
            HostHeader = hostHeader,
            Path = path,
            ServiceName = serviceName,
            Security = sec,
            Sni = sni,
            Fingerprint = GetQuery(query, "fp", "chrome"),
            Alpn = GetQuery(query, "alpn"),
            AllowInsecure = insecure,
            PinnedPeerCertSha256 = GetQuery(query, "pcs", GetQuery(query, "pinSHA256", GetQuery(query, "pinnedPeerCertSha256"))),
            VerifyPeerCertByName = GetQuery(query, "vcn", GetQuery(query, "verifyPeerCertByName")),
            RealityPublicKey = GetQuery(query, "pbk"),
            RealityShortId = GetQuery(query, "sid"),
            RealityPqv = GetQuery(query, "pqv"),
            SpiderX = GetQuery(query, "spx"),
            XhttpMode = GetQuery(query, "mode"),
            RawUri = link,
            GroupName = groupName,
            SubscriptionId = subscriptionId
        };
    }

    private static ServerProfile? ParseShadowsocks(string link, string groupName, string subscriptionId)
    {
        string rest = link["ss://".Length..].Trim();
        string remark = "";
        int hashIdx = rest.IndexOf('#');
        if (hashIdx >= 0)
        {
            remark = SafeUnescape(rest[(hashIdx + 1)..]);
            rest = rest[..hashIdx];
        }

        int qIdx = rest.IndexOf('?');
        if (qIdx >= 0)
            rest = rest[..qIdx]; // strip SIP002 plugin query if present

        if (!rest.Contains('@'))
        {
            string? decodedAll = TryDecodeBase64(rest);
            if (string.IsNullOrWhiteSpace(decodedAll)) return null;
            rest = decodedAll.Trim();
        }

        int atIdx = rest.LastIndexOf('@');
        if (atIdx <= 0) return null;

        string userPart = rest[..atIdx];
        string hostPortPart = rest[(atIdx + 1)..];

        if (!userPart.Contains(':'))
        {
            string? decodedUser = TryDecodeBase64(SafeUnescape(userPart));
            if (!string.IsNullOrWhiteSpace(decodedUser) && decodedUser.Contains(':'))
                userPart = decodedUser;
            else
                userPart = SafeUnescape(userPart);
        }
        else
        {
            userPart = SafeUnescape(userPart);
        }

        int colonIdx = userPart.IndexOf(':');
        if (colonIdx <= 0) return null;

        string method = userPart[..colonIdx].Trim();
        string password = userPart[(colonIdx + 1)..];

        if (!TryParseHostPort(hostPortPart, out string host, out int port))
            return null;

        if (CountryDetector.IsDummyInfoProfile(remark, host, port))
            return null;

        var (country, cleanName) = CountryDetector.DetectAndClean(remark, host);

        return new ServerProfile
        {
            Name = cleanName,
            CountryCode = country,
            Protocol = "shadowsocks",
            Address = host,
            Port = port,
            Method = method,
            UuidOrPassword = password,
            Network = "tcp",
            Security = "none",
            RawUri = link,
            GroupName = groupName,
            SubscriptionId = subscriptionId
        };
    }

    private static ServerProfile? ParseHysteria2(string link, string groupName, string subscriptionId)
    {
        if (!TrySplitStandardUri(link, out string userInfo, out string host, out int port, out var query, out string remark))
            return null;

        if (CountryDetector.IsDummyInfoProfile(remark, host, port))
            return null;

        string sni = GetQuery(query, "sni", GetQuery(query, "peer", host));
        bool insecure = GetQuery(query, "insecure") is "1" or "true" ||
                        GetQuery(query, "allowInsecure") is "1" or "true";

        var (country, cleanName) = CountryDetector.DetectAndClean(remark, host);

        return new ServerProfile
        {
            Name = cleanName,
            CountryCode = country,
            Protocol = "hysteria2",
            Address = host,
            Port = port,
            UuidOrPassword = SafeUnescape(userInfo),
            Network = "udp",
            Security = "tls",
            Sni = sni,
            Alpn = GetQuery(query, "alpn", "h3"),
            AllowInsecure = insecure,
            ObfsType = GetQuery(query, "obfs"),
            ObfsPassword = GetQuery(query, "obfs-password"),
            RawUri = link,
            GroupName = groupName,
            SubscriptionId = subscriptionId
        };
    }

    private static ServerProfile? ParseTuic(string link, string groupName, string subscriptionId)
    {
        if (!TrySplitStandardUri(link, out string userInfo, out string host, out int port, out var query, out string remark))
            return null;

        if (CountryDetector.IsDummyInfoProfile(remark, host, port))
            return null;

        string uuid = userInfo;
        string pass = "";
        int colon = userInfo.IndexOf(':');
        if (colon >= 0)
        {
            uuid = SafeUnescape(userInfo[..colon]);
            pass = SafeUnescape(userInfo[(colon + 1)..]);
        }

        bool insecure = GetQuery(query, "allow_insecure") is "1" or "true" ||
                        GetQuery(query, "insecure") is "1" or "true";

        var (country, cleanName) = CountryDetector.DetectAndClean(remark, host);

        return new ServerProfile
        {
            Name = cleanName,
            CountryCode = country,
            Protocol = "tuic",
            Address = host,
            Port = port,
            UuidOrPassword = uuid,
            SecondaryPassword = pass,
            Network = "udp",
            Security = "tls",
            Sni = GetQuery(query, "sni", host),
            Alpn = GetQuery(query, "alpn", "h3"),
            AllowInsecure = insecure,
            CongestionControl = GetQuery(query, "congestion_control", "bbr"),
            RawUri = link,
            GroupName = groupName,
            SubscriptionId = subscriptionId
        };
    }

    private static bool TrySplitStandardUri(
        string link,
        out string userInfo,
        out string host,
        out int port,
        out Dictionary<string, string> query,
        out string remark)
    {
        userInfo = "";
        host = "";
        port = 443;
        query = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        remark = "";

        int schemeIdx = link.IndexOf("://", StringComparison.Ordinal);
        if (schemeIdx < 0) return false;

        string rest = link[(schemeIdx + 3)..];

        int hashIdx = rest.IndexOf('#');
        if (hashIdx >= 0)
        {
            remark = SafeUnescape(rest[(hashIdx + 1)..]);
            rest = rest[..hashIdx];
        }

        string queryStr = "";
        int qIdx = rest.IndexOf('?');
        if (qIdx >= 0)
        {
            queryStr = rest[(qIdx + 1)..];
            rest = rest[..qIdx];
        }

        rest = rest.TrimEnd('/');

        int atIdx = rest.LastIndexOf('@');
        if (atIdx <= 0) return false;

        userInfo = rest[..atIdx];
        string hostPort = rest[(atIdx + 1)..];

        if (!TryParseHostPort(hostPort, out host, out port))
            return false;

        if (!string.IsNullOrWhiteSpace(queryStr))
        {
            foreach (var pair in queryStr.Split('&', StringSplitOptions.RemoveEmptyEntries))
            {
                int eq = pair.IndexOf('=');
                if (eq > 0)
                {
                    string k = SafeUnescape(pair[..eq]).Trim();
                    string v = SafeUnescape(pair[(eq + 1)..]).Trim();
                    query[k] = v;
                }
            }
        }

        return !string.IsNullOrWhiteSpace(host);
    }

    private static bool TryParseHostPort(string hostPort, out string host, out int port)
    {
        host = "";
        port = 443;
        if (string.IsNullOrWhiteSpace(hostPort)) return false;

        // Strip trailing slash if any
        int slash = hostPort.IndexOf('/');
        if (slash >= 0) hostPort = hostPort[..slash];

        if (hostPort.StartsWith('['))
        {
            // IPv6 [2001:db8::1]:443
            int close = hostPort.IndexOf(']');
            if (close < 0) return false;
            host = hostPort[1..close];
            if (close + 1 < hostPort.Length && hostPort[close + 1] == ':')
                port = ParseFirstPort(hostPort[(close + 2)..], 443);
            return !string.IsNullOrWhiteSpace(host);
        }

        int colon = hostPort.LastIndexOf(':');
        if (colon > 0)
        {
            host = hostPort[..colon].Trim();
            port = ParseFirstPort(hostPort[(colon + 1)..], 443);
        }
        else
        {
            host = hostPort.Trim();
        }

        return !string.IsNullOrWhiteSpace(host) && port is > 0 and <= 65535;
    }

    private static int ParseFirstPort(string portRaw, int fallback)
    {
        // Supports Hysteria2 port-hopping syntax like "443,20000-30000"
        string first = portRaw.Split([',', '-'], StringSplitOptions.RemoveEmptyEntries).FirstOrDefault() ?? "";
        return int.TryParse(first.Trim(), out int p) && p is > 0 and <= 65535 ? p : fallback;
    }

    private static string NormalizeNetwork(string rawNet, string headerType)
    {
        string n = (rawNet ?? "tcp").Trim().ToLowerInvariant();
        if (n is "tcp" or "raw" && string.Equals(headerType, "http", StringComparison.OrdinalIgnoreCase))
            return "tcp-http"; // raw TCP with HTTP header obfuscation (handled cleanly)

        return n switch
        {
            "ws" or "websocket" => "ws",
            "grpc" or "gun" => "grpc",
            "httpupgrade" => "httpupgrade",
            "xhttp" or "splithttp" => "xhttp",
            "h2" or "http" => "http",
            _ => "tcp"
        };
    }

    private static string GetQuery(Dictionary<string, string> q, string key, string fallback = "")
        => q.TryGetValue(key, out var val) && !string.IsNullOrWhiteSpace(val) ? val : fallback;

    private static string GetJsonString(JsonElement el, string prop, string fallback = "")
    {
        if (!el.TryGetProperty(prop, out var v)) return fallback;
        return v.ValueKind switch
        {
            JsonValueKind.String => v.GetString() ?? fallback,
            JsonValueKind.Number => v.GetRawText(),
            JsonValueKind.True => "true",
            JsonValueKind.False => "false",
            _ => fallback
        };
    }

    private static int GetJsonInt(JsonElement el, string prop, int fallback)
    {
        if (!el.TryGetProperty(prop, out var v)) return fallback;
        if (v.ValueKind == JsonValueKind.Number && v.TryGetInt32(out int n)) return n;
        if (v.ValueKind == JsonValueKind.String && int.TryParse(v.GetString(), out int s)) return s;
        return fallback;
    }

    public static string SafeUnescape(string input)
    {
        if (string.IsNullOrEmpty(input)) return "";
        try
        {
            return Uri.UnescapeDataString(input.Replace("+", "%2B"));
        }
        catch
        {
            return input;
        }
    }

    public static string? TryDecodeBase64(string raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return null;
        try
        {
            string s = raw.Trim()
                .Replace("\r", "")
                .Replace("\n", "")
                .Replace(" ", "")
                .Replace('-', '+')
                .Replace('_', '/');

            int mod = s.Length % 4;
            if (mod == 2) s += "==";
            else if (mod == 3) s += "=";
            else if (mod == 1) return null;

            byte[] bytes = Convert.FromBase64String(s);
            return Encoding.UTF8.GetString(bytes);
        }
        catch
        {
            return null;
        }
    }
}
