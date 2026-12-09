using System.Numerics;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using WindRay.Models;

namespace WindRay.Services;

public class WarpAccountInfo
{
    [JsonPropertyName("private_key")] public string PrivateKey { get; set; } = "";
    [JsonPropertyName("public_key")] public string PublicKey { get; set; } = "";
    [JsonPropertyName("device_id")] public string DeviceId { get; set; } = "";
    [JsonPropertyName("v4")] public string AddressV4 { get; set; } = "172.16.0.2";
    [JsonPropertyName("v6")] public string AddressV6 { get; set; } = "";
    [JsonPropertyName("peer_public_key")] public string PeerPublicKey { get; set; } = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=";
    [JsonPropertyName("endpoint_host")] public string EndpointHost { get; set; } = "188.114.98.224";
    [JsonPropertyName("endpoint_port")] public int EndpointPort { get; set; } = 500;
    [JsonPropertyName("reserved")] public int[] Reserved { get; set; } = [0, 0, 0];
    [JsonPropertyName("warp_enabled")] public bool WarpActivated { get; set; }

    [JsonIgnore]
    public bool IsValid =>
        WarpActivated &&
        !string.IsNullOrWhiteSpace(PrivateKey) &&
        !string.IsNullOrWhiteSpace(PeerPublicKey) &&
        !string.IsNullOrWhiteSpace(AddressV4) &&
        !EndpointHost.StartsWith("162.159.192.", StringComparison.Ordinal);
}

/// <summary>
/// Manages Cloudflare WARP WireGuard X25519 identity registration and Smart/Full WARP domain routing.
/// Private keys are generated locally on-device using RFC 7748 Curve25519 and stored exclusively inside
/// the machine-encrypted vault.
/// </summary>
public static class WarpService
{
    private static readonly BigInteger CurveP = (BigInteger.One << 255) - 19;
    private static readonly BigInteger CurveA24 = new(121665);

    public static readonly string[] DefaultSmartDomains =
    [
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
    ];

    public static List<string> BuildSmartDomainList(string? customWarpDomains)
    {
        var set = new HashSet<string>(DefaultSmartDomains, StringComparer.OrdinalIgnoreCase);
        if (!string.IsNullOrWhiteSpace(customWarpDomains))
        {
            var extras = customWarpDomains.Split([',', ';', '\n', '\r', ' '], StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
            foreach (var raw in extras)
            {
                string d = raw.Trim().TrimStart('.').ToLowerInvariant();
                if (d.StartsWith("https://", StringComparison.Ordinal)) d = d[8..];
                else if (d.StartsWith("http://", StringComparison.Ordinal)) d = d[7..];
                int slash = d.IndexOf('/');
                if (slash > 0) d = d[..slash];
                if (d.Length >= 3 && d.Contains('.'))
                    set.Add(d);
            }
        }
        return [.. set];
    }

    public static (string PrivateKeyBase64, string PublicKeyBase64) GenerateWireGuardKeyPair()
    {
        byte[] priv = RandomNumberGenerator.GetBytes(32);
        priv[0] &= 248;
        priv[31] &= 127;
        priv[31] |= 64;

        byte[] basePoint = new byte[32];
        basePoint[0] = 9;
        byte[] pub = X25519ScalarMult(priv, basePoint);

        return (Convert.ToBase64String(priv), Convert.ToBase64String(pub));
    }

    public static byte[] X25519ScalarMult(ReadOnlySpan<byte> scalar32, ReadOnlySpan<byte> uCoord32)
    {
        byte[] kBytes = scalar32[..32].ToArray();
        kBytes[0] &= 248;
        kBytes[31] &= 127;
        kBytes[31] |= 64;

        byte[] uBytes = uCoord32[..32].ToArray();
        uBytes[31] &= 127;

        BigInteger k = new(kBytes, isUnsigned: true, isBigEndian: false);
        BigInteger u = ModP(new BigInteger(uBytes, isUnsigned: true, isBigEndian: false));

        BigInteger x1 = u;
        BigInteger x2 = BigInteger.One;
        BigInteger z2 = BigInteger.Zero;
        BigInteger x3 = u;
        BigInteger z3 = BigInteger.One;
        int swap = 0;

        for (int t = 254; t >= 0; t--)
        {
            int kt = (int)((k >> t) & 1);
            swap ^= kt;
            if (swap != 0)
            {
                (x2, x3) = (x3, x2);
                (z2, z3) = (z3, z2);
            }
            swap = kt;

            BigInteger a = ModP(x2 + z2);
            BigInteger aa = ModP(a * a);
            BigInteger b = ModP(x2 - z2);
            BigInteger bb = ModP(b * b);
            BigInteger e = ModP(aa - bb);
            BigInteger c = ModP(x3 + z3);
            BigInteger d = ModP(x3 - z3);
            BigInteger da = ModP(d * a);
            BigInteger cb = ModP(c * b);

            BigInteger sum = ModP(da + cb);
            BigInteger diff = ModP(da - cb);
            x3 = ModP(sum * sum);
            z3 = ModP(x1 * ModP(diff * diff));
            x2 = ModP(aa * bb);
            z2 = ModP(e * ModP(aa + ModP(CurveA24 * e)));
        }

        if (swap != 0)
        {
            (x2, x3) = (x3, x2);
            (z2, z3) = (z3, z2);
        }

        BigInteger res = ModP(x2 * BigInteger.ModPow(z2, CurveP - 2, CurveP));
        byte[] raw = res.ToByteArray(isUnsigned: true, isBigEndian: false);
        byte[] out32 = new byte[32];
        Buffer.BlockCopy(raw, 0, out32, 0, Math.Min(32, raw.Length));
        return out32;
    }

    private static BigInteger ModP(BigInteger v)
    {
        BigInteger r = v % CurveP;
        return r.Sign < 0 ? r + CurveP : r;
    }

    public static async Task<WarpAccountInfo> EnsureWarpAccountAsync(
        StorageService storage,
        EncryptedVaultData vault,
        bool forceRefresh = false,
        int activeLocalProxyPort = 0,
        CancellationToken ct = default)
    {
        if (!forceRefresh && vault.WarpAccount is { IsValid: true })
            return vault.WarpAccount;

        var (privB64, pubB64) = GenerateWireGuardKeyPair();

        // 1) Primary: Register via SeyyedVPN backend relay (bypasses Iranian ISP SNI block on api.cloudflareclient.com; private key stays local!)
        WarpAccountInfo? created = await TryRegisterViaBackendAsync(privB64, pubB64, activeLocalProxyPort, ct);

        // 2) Standalone fallback: Register + PATCH warp_enabled=true directly against Cloudflare WARP API
        created ??= await TryRegisterDirectCloudflareAsync(privB64, pubB64, activeLocalProxyPort, ct);

        if (created == null || !created.IsValid)
            throw new InvalidOperationException("ثبت کلید کلودفلر WARP انجام نشد. اتصال اینترنت خود را بررسی کنید.");

        vault.WarpAccount = created;
        storage.SaveVault(vault);
        return created;
    }

    private static System.Net.Http.HttpClient CreateRegistrationClient(int localProxyPort, bool useSystemProxy)
    {
        if (localProxyPort > 0)
        {
            var h = new System.Net.Http.SocketsHttpHandler
            {
                Proxy = new System.Net.WebProxy($"http://127.0.0.1:{localProxyPort}"),
                UseProxy = true,
                ConnectTimeout = TimeSpan.FromSeconds(6)
            };
            return new System.Net.Http.HttpClient(h) { Timeout = TimeSpan.FromSeconds(9) };
        }
        return BackendApiClient.CreateResilientHttpClient(TimeSpan.FromSeconds(9), useSystemProxy);
    }

    private static async Task<WarpAccountInfo?> TryRegisterViaBackendAsync(string privB64, string pubB64, int activeLocalProxyPort, CancellationToken ct)
    {
        var modes = activeLocalProxyPort > 0
            ? new (int Port, bool SysProxy)[] { (activeLocalProxyPort, false), (0, false), (0, true) }
            : new (int Port, bool SysProxy)[] { (0, false), (0, true) };

        foreach (var (proxyPort, sysProxy) in modes)
        {
            try
            {
                using var client = CreateRegistrationClient(proxyPort, sysProxy);
                string bodyJson = $"{{\"public_key\":\"{pubB64}\"}}";
                using var content = new System.Net.Http.StringContent(bodyJson, Encoding.UTF8, "application/json");
                using var resp = await client.PostAsync($"{BackendApiClient.ApiBaseUrl}/api/v1/warp/register", content, ct);
                if (!resp.IsSuccessStatusCode) continue;

                using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync(ct));
                var root = doc.RootElement;
                int[] reserved = [0, 0, 0];
                if (root.TryGetProperty("reserved", out var resArr) && resArr.ValueKind == JsonValueKind.Array && resArr.GetArrayLength() >= 3)
                {
                    reserved = [resArr[0].GetInt32(), resArr[1].GetInt32(), resArr[2].GetInt32()];
                }

                string epHost = root.TryGetProperty("endpoint_host", out var eh) ? (eh.GetString() ?? "188.114.98.224") : "188.114.98.224";
                int epPort = root.TryGetProperty("endpoint_port", out var ep) ? ep.GetInt32() : 500;
                if (string.IsNullOrWhiteSpace(epHost) || epHost.StartsWith("162.159.192.", StringComparison.Ordinal))
                {
                    epHost = "188.114.98.224";
                    epPort = 500;
                }

                return new WarpAccountInfo
                {
                    PrivateKey = privB64,
                    PublicKey = pubB64,
                    DeviceId = root.TryGetProperty("device_id", out var did) ? (did.GetString() ?? "") : "",
                    AddressV4 = root.TryGetProperty("v4", out var v4) ? (v4.GetString() ?? "172.16.0.2") : "172.16.0.2",
                    AddressV6 = root.TryGetProperty("v6", out var v6) ? (v6.GetString() ?? "") : "",
                    PeerPublicKey = root.TryGetProperty("peer_public_key", out var pp) ? (pp.GetString() ?? "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=") : "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=",
                    EndpointHost = epHost,
                    EndpointPort = epPort > 0 ? epPort : 500,
                    Reserved = reserved,
                    WarpActivated = true
                };
            }
            catch { }
        }
        return null;
    }

    private static async Task<WarpAccountInfo?> TryRegisterDirectCloudflareAsync(string privB64, string pubB64, int activeLocalProxyPort, CancellationToken ct)
    {
        var modes = activeLocalProxyPort > 0
            ? new (int Port, bool SysProxy)[] { (activeLocalProxyPort, false), (0, true), (0, false) }
            : new (int Port, bool SysProxy)[] { (0, true), (0, false) };

        foreach (var (proxyPort, sysProxy) in modes)
        {
            try
            {
                using var client = CreateRegistrationClient(proxyPort, sysProxy);
                client.DefaultRequestHeaders.TryAddWithoutValidation("User-Agent", "okhttp/3.12.1");
                client.DefaultRequestHeaders.TryAddWithoutValidation("CF-Client-Version", "a-6.30-3596");
                string nowIso = DateTime.UtcNow.ToString("yyyy-MM-dd'T'HH:mm:ss.fff'Z'");
                string reqJson = $"{{\"key\":\"{pubB64}\",\"install_id\":\"\",\"fcm_token\":\"\",\"tos\":\"{nowIso}\",\"model\":\"PC\",\"type\":\"Android\",\"locale\":\"en_US\"}}";
                using var content = new System.Net.Http.StringContent(reqJson, Encoding.UTF8, "application/json");
                using var resp = await client.PostAsync("https://api.cloudflareclient.com/v0a2158/reg", content, ct);
                if (!resp.IsSuccessStatusCode) continue;

                string respBody = await resp.Content.ReadAsStringAsync(ct);
                using (var initDoc = JsonDocument.Parse(respBody))
                {
                    var initRoot = initDoc.RootElement;
                    string regId = initRoot.TryGetProperty("id", out var idNode) ? (idNode.GetString() ?? "") : "";
                    string regTok = initRoot.TryGetProperty("token", out var tokNode) ? (tokNode.GetString() ?? "") : "";
                    if (!string.IsNullOrEmpty(regId) && !string.IsNullOrEmpty(regTok))
                    {
                        using var patchReq = new System.Net.Http.HttpRequestMessage(
                            System.Net.Http.HttpMethod.Patch,
                            $"https://api.cloudflareclient.com/v0a2158/reg/{regId}")
                        {
                            Content = new System.Net.Http.StringContent("{\"warp_enabled\":true}", Encoding.UTF8, "application/json")
                        };
                        patchReq.Headers.TryAddWithoutValidation("Authorization", $"Bearer {regTok}");
                        using var patchResp = await client.SendAsync(patchReq, ct);
                        if (patchResp.IsSuccessStatusCode)
                            respBody = await patchResp.Content.ReadAsStringAsync(ct);
                    }
                }

                using var doc = JsonDocument.Parse(respBody);
                var root = doc.RootElement;
                var cfg = root.GetProperty("config");
                var addrs = cfg.GetProperty("interface").GetProperty("addresses");
                string v4 = addrs.TryGetProperty("v4", out var v4El) ? (v4El.GetString() ?? "172.16.0.2") : "172.16.0.2";
                string v6 = addrs.TryGetProperty("v6", out var v6El) ? (v6El.GetString() ?? "") : "";
                string peerPub = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=";
                if (cfg.TryGetProperty("peers", out var peers) && peers.GetArrayLength() > 0 &&
                    peers[0].TryGetProperty("public_key", out var pk))
                {
                    peerPub = pk.GetString() ?? peerPub;
                }

                int[] reserved = [0, 0, 0];
                if (cfg.TryGetProperty("client_id", out var cidEl))
                {
                    string cid = cidEl.GetString() ?? "";
                    if (!string.IsNullOrEmpty(cid))
                    {
                        byte[] raw = Convert.FromBase64String(cid);
                        if (raw.Length >= 3) reserved = [raw[0], raw[1], raw[2]];
                    }
                }

                return new WarpAccountInfo
                {
                    PrivateKey = privB64,
                    PublicKey = pubB64,
                    DeviceId = root.TryGetProperty("id", out var idEl) ? (idEl.GetString() ?? "") : "",
                    AddressV4 = v4,
                    AddressV6 = v6,
                    PeerPublicKey = peerPub,
                    EndpointHost = "188.114.98.224",
                    EndpointPort = 500,
                    Reserved = reserved,
                    WarpActivated = true
                };
            }
            catch { }
        }
        return null;
    }
}
