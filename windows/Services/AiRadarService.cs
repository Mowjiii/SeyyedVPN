using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Sockets;
using System.Runtime.CompilerServices;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Windows.Media;
using WindRay.Models;
using Brush = System.Windows.Media.Brush;
using Color = System.Windows.Media.Color;
using ColorConverter = System.Windows.Media.ColorConverter;

namespace WindRay.Services;

public enum AiAccessState
{
    Idle = 0,
    Checking = 1,
    Open = 2,
    Challenge = 3,
    Rejected = 4
}

public sealed class AiPlatformCardItem : INotifyPropertyChanged
{
    private AiAccessState _state = AiAccessState.Idle;
    private int _latencyMs;
    private string _detailFa = "آماده بررسی آی‌پی";
    private string _detailEn = "Ready to audit IP";
    private string _language = "fa";
    private bool _isLightTheme;

    public string BrandId { get; init; } = "";
    public string Name { get; init; } = "";
    public string Provider { get; init; } = "";

    public AiAccessState State
    {
        get => _state;
        set
        {
            if (_state != value)
            {
                _state = value;
                NotifyAllVisuals();
            }
        }
    }

    public int LatencyMs
    {
        get => _latencyMs;
        set
        {
            if (_latencyMs != value)
            {
                _latencyMs = value;
                NotifyAllVisuals();
            }
        }
    }

    public string DetailFa
    {
        get => _detailFa;
        set
        {
            if (_detailFa != value)
            {
                _detailFa = value;
                OnPropertyChanged();
                OnPropertyChanged(nameof(DetailDisplay));
            }
        }
    }

    public string DetailEn
    {
        get => _detailEn;
        set
        {
            if (_detailEn != value)
            {
                _detailEn = value;
                OnPropertyChanged();
                OnPropertyChanged(nameof(DetailDisplay));
            }
        }
    }

    public bool IsLightTheme
    {
        get => _isLightTheme;
        set
        {
            if (_isLightTheme != value)
            {
                _isLightTheme = value;
                NotifyAllVisuals();
            }
        }
    }

    public void SetLanguageAndTheme(string lang, bool isLight)
    {
        _language = lang;
        _isLightTheme = isLight;
        NotifyAllVisuals();
    }

    public string DetailDisplay => _language == "fa" ? _detailFa : _detailEn;

    public string StatusBadgeText
    {
        get
        {
            bool fa = _language == "fa";
            return _state switch
            {
                AiAccessState.Checking => fa ? "⏳ بررسی..." : "⏳ Checking",
                AiAccessState.Open => _latencyMs > 0
                    ? (fa ? $"✓ آزاد • {_latencyMs}ms" : $"✓ Open • {_latencyMs}ms")
                    : (fa ? "✓ آزاد" : "✓ Open"),
                AiAccessState.Challenge => fa ? "⚠ کپچا / حساس" : "⚠ Challenge",
                AiAccessState.Rejected => fa ? "✕ ریجکت آی‌پی" : "✕ Rejected",
                _ => fa ? "تست نشده" : "Untested"
            };
        }
    }

    public Brush StatusFgBrush => _state switch
    {
        AiAccessState.Checking => BrushHex("#A78BFA"),
        AiAccessState.Open => BrushHex(_isLightTheme ? "#059669" : "#4CD08A"),
        AiAccessState.Challenge => BrushHex(_isLightTheme ? "#D97706" : "#FBBF24"),
        AiAccessState.Rejected => BrushHex(_isLightTheme ? "#E11D48" : "#FB7185"),
        _ => BrushHex(_isLightTheme ? "#64748B" : "#94A3B8")
    };

    public Brush StatusBgBrush => _state switch
    {
        AiAccessState.Checking => BrushHex("#1F8B5CF6"),
        AiAccessState.Open => BrushHex("#1F10B981"),
        AiAccessState.Challenge => BrushHex("#1FF59E0B"),
        AiAccessState.Rejected => BrushHex("#1FFB7185"),
        _ => BrushHex("#1464748B")
    };

    public Brush CardBorderBrush => _state switch
    {
        AiAccessState.Checking => BrushHex("#778B5CF6"),
        AiAccessState.Open => BrushHex("#6610B981"),
        AiAccessState.Challenge => BrushHex("#66F59E0B"),
        AiAccessState.Rejected => BrushHex("#66FB7185"),
        _ => BrushHex(_isLightTheme ? "#CBD5E1" : "#243049")
    };

    private void NotifyAllVisuals()
    {
        OnPropertyChanged(nameof(State));
        OnPropertyChanged(nameof(LatencyMs));
        OnPropertyChanged(nameof(IsLightTheme));
        OnPropertyChanged(nameof(DetailDisplay));
        OnPropertyChanged(nameof(StatusBadgeText));
        OnPropertyChanged(nameof(StatusFgBrush));
        OnPropertyChanged(nameof(StatusBgBrush));
        OnPropertyChanged(nameof(CardBorderBrush));
    }

    private static SolidColorBrush BrushHex(string hex)
    {
        var b = new SolidColorBrush((Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(hex)));
        b.Freeze();
        return b;
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    private void OnPropertyChanged([CallerMemberName] string? prop = null) =>
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(prop));
}

public sealed class ServerAiScanSummary
{
    public required ServerProfile Profile { get; init; }
    public string ServerId => Profile.Id;
    public string ServerName => Profile.Name;
    public string CountryCode => Profile.CountryCode;
    public string ExitIp { get; init; } = "---.---.---.---";
    public string ExitCountry { get; init; } = "";
    public bool UsedWarp { get; init; }
    public int OpenCount { get; init; }
    public int ChallengeCount { get; init; }
    public int RejectedCount { get; init; }
    public int AvgLatencyMs { get; init; }
    public Dictionary<string, (AiAccessState State, int LatencyMs, string DetailFa, string DetailEn)> Snapshots { get; init; } = new();

    public string ExitMetaLine
    {
        get
        {
            string cc = string.IsNullOrWhiteSpace(ExitCountry) ? "" : $" ({ExitCountry})";
            string w = UsedWarp ? " • ☁ WARP" : "";
            return $"{ExitIp}{cc}{w}";
        }
    }

    public string ScoreBadgeText => $"{OpenCount} / 6";

    public Brush ScoreFgBrush => OpenCount switch
    {
        6 => FrozenBrush("#4CD08A"),
        >= 4 => FrozenBrush("#FBBF24"),
        _ => FrozenBrush("#FB7185")
    };

    public Brush ScoreBgBrush => OpenCount switch
    {
        6 => FrozenBrush("#1F10B981"),
        >= 4 => FrozenBrush("#1FF59E0B"),
        _ => FrozenBrush("#1FFB7185")
    };

    public Brush DotChatGpt => StateDotBrush("chatgpt");
    public Brush DotGemini => StateDotBrush("gemini");
    public Brush DotClaude => StateDotBrush("claude");
    public Brush DotGrok => StateDotBrush("grok");
    public Brush DotPerplexity => StateDotBrush("perplexity");
    public Brush DotCopilot => StateDotBrush("copilot");

    private Brush StateDotBrush(string brandId)
    {
        if (!Snapshots.TryGetValue(brandId, out var s)) return FrozenBrush("#475569");
        return s.State switch
        {
            AiAccessState.Open => FrozenBrush("#4CD08A"),
            AiAccessState.Challenge => FrozenBrush("#FBBF24"),
            AiAccessState.Rejected => FrozenBrush("#FB7185"),
            _ => FrozenBrush("#475569")
        };
    }

    private static SolidColorBrush FrozenBrush(string hex)
    {
        var b = new SolidColorBrush((Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(hex)));
        b.Freeze();
        return b;
    }
}

/// <summary>
/// Live AI Platform Compatibility & IP-Rejection Monitoring Engine.
/// Spins up an isolated temporary core instance (or reuses the active connected tunnel)
/// to inspect each server's real Exit IP and test actual Geo-IP / Cloudflare / Datacenter-IP
/// acceptance across ChatGPT, Google Gemini, Anthropic Claude, xAI Grok, Perplexity, and Microsoft Copilot.
/// </summary>
public static class AiRadarService
{
    private static readonly UTF8Encoding Utf8NoBom = new(false);

    private static readonly HashSet<string> OpenAiBlockedRegions = new(StringComparer.OrdinalIgnoreCase)
        { "IR", "RU", "CN", "HK", "MO", "KP", "SY", "CU", "BY", "VE" };

    private static readonly HashSet<string> GeminiBlockedRegions = new(StringComparer.OrdinalIgnoreCase)
        { "IR", "RU", "CN", "HK", "MO", "KP", "SY", "CU", "BY" };

    private static readonly HashSet<string> AnthropicBlockedRegions = new(StringComparer.OrdinalIgnoreCase)
        { "IR", "RU", "CN", "HK", "MO", "KP", "SY", "CU", "BY" };

    private static readonly HashSet<string> GrokBlockedRegions = new(StringComparer.OrdinalIgnoreCase)
        { "IR", "KP", "SY", "CU", "RU" };

    private static readonly HashSet<string> CopilotBlockedRegions = new(StringComparer.OrdinalIgnoreCase)
        { "IR", "RU", "CN", "KP", "SY", "CU", "BY" };

    public static List<AiPlatformCardItem> CreateDefaultMatrix(string lang, bool isLightTheme)
    {
        var list = new List<AiPlatformCardItem>
        {
            new() { BrandId = "chatgpt",    Name = "ChatGPT",    Provider = "OpenAI" },
            new() { BrandId = "gemini",     Name = "Gemini",     Provider = "Google AI" },
            new() { BrandId = "claude",     Name = "Claude",     Provider = "Anthropic" },
            new() { BrandId = "grok",       Name = "Grok",       Provider = "xAI" },
            new() { BrandId = "perplexity", Name = "Perplexity", Provider = "Perplexity AI" },
            new() { BrandId = "copilot",    Name = "Copilot",    Provider = "Microsoft AI" }
        };
        foreach (var item in list)
            item.SetLanguageAndTheme(lang, isLightTheme);
        return list;
    }

    public static async Task<ServerAiScanSummary> AuditServerAsync(
        ServerProfile profile,
        AppSettings settings,
        WarpAccountInfo? warpAccount,
        bool testWithWarp,
        int reusableActiveProxyPort,
        IReadOnlyList<AiPlatformCardItem>? liveCards,
        Action<string, string, bool>? onExitIpDetected,
        CancellationToken ct)
    {
        if (liveCards != null)
        {
            foreach (var c in liveCards)
            {
                c.State = AiAccessState.Checking;
                c.LatencyMs = 0;
                c.DetailFa = "در حال تست پاسخگویی...";
                c.DetailEn = "Probing AI edge...";
            }
        }

        Process? tempMainProc = null;
        Process? tempBridgeProc = null;
        string tmpCfgMain = "";
        string tmpCfgBridge = "";
        int proxyPort = reusableActiveProxyPort;

        try
        {
            bool reachable = false;
            string exitIp = "---.---.---.---";
            string exitCc = "";
            bool isWarpActive = false;

            if (proxyPort <= 0)
            {
                bool useWarpHunter = testWithWarp && warpAccount is { IsValid: true };
                int maxAttempts = useWarpHunter ? 4 : 1;
                int? firstAliveAttempt = null;
                string firstAliveIp = "";
                string firstAliveCc = "";
                bool firstAliveWarp = false;

                for (int attempt = 0; attempt < maxAttempts; attempt++)
                {
                    KillQuiet(tempMainProc);
                    KillQuiet(tempBridgeProc);
                    SecureDelete(tmpCfgMain);
                    SecureDelete(tmpCfgBridge);

                    var started = await StartEphemeralProxyForAuditAsync(profile, warpAccount, testWithWarp, attempt, ct);
                    proxyPort = started.ProxyPort;
                    tempMainProc = started.MainProc;
                    tempBridgeProc = started.BridgeProc;
                    tmpCfgMain = started.MainCfg;
                    tmpCfgBridge = started.BridgeCfg;

                    if (proxyPort > 0)
                    {
                        if (useWarpHunter)
                        {
                            var traceTask = ProbeExitTraceAsync(proxyPort, ct);
                            var cleanTask = WarpService.ProbeWarpGoogleCleanAsync(proxyPort, 4600, ct);
                            await Task.WhenAll(traceTask, cleanTask);
                            var trace = await traceTask;
                            var clean = await cleanTask;

                            if (trace.Reachable && clean.GoogleClean)
                            {
                                var cands = WarpService.BuildCandidateEndpoints(warpAccount!, profile, null);
                                if (attempt < cands.Count)
                                    WarpService.RememberWorkingEndpoint(profile, cands[attempt].Host, cands[attempt].Port);
                                reachable = true;
                                exitIp = trace.Ip;
                                exitCc = trace.Country;
                                isWarpActive = trace.WarpOn;
                                break;
                            }

                            if (trace.Reachable)
                            {
                                if (firstAliveAttempt == null)
                                {
                                    firstAliveAttempt = attempt;
                                    firstAliveIp = trace.Ip;
                                    firstAliveCc = trace.Country;
                                    firstAliveWarp = trace.WarpOn;
                                }
                                WarpService.ClearRememberedEndpoint(profile);
                                if (attempt == maxAttempts - 1)
                                {
                                    reachable = true;
                                    exitIp = trace.Ip;
                                    exitCc = trace.Country;
                                    isWarpActive = trace.WarpOn;
                                    break;
                                }
                            }
                        }
                        else
                        {
                            var trace = await ProbeExitTraceAsync(proxyPort, ct);
                            if (trace.Reachable)
                            {
                                reachable = true;
                                exitIp = trace.Ip;
                                exitCc = trace.Country;
                                isWarpActive = trace.WarpOn;
                                break;
                            }
                        }
                    }
                }

                if (!reachable && firstAliveAttempt != null)
                {
                    KillQuiet(tempMainProc);
                    KillQuiet(tempBridgeProc);
                    SecureDelete(tmpCfgMain);
                    SecureDelete(tmpCfgBridge);
                    var started = await StartEphemeralProxyForAuditAsync(profile, warpAccount, testWithWarp, firstAliveAttempt.Value, ct);
                    if (started.ProxyPort > 0)
                    {
                        proxyPort = started.ProxyPort;
                        tempMainProc = started.MainProc;
                        tempBridgeProc = started.BridgeProc;
                        tmpCfgMain = started.MainCfg;
                        tmpCfgBridge = started.BridgeCfg;
                        reachable = true;
                        exitIp = firstAliveIp;
                        exitCc = firstAliveCc;
                        isWarpActive = firstAliveWarp;
                    }
                }

                if (!reachable)
                {
                    return BuildUnreachableSummary(profile, testWithWarp, liveCards);
                }
            }
            else
            {
                // 1) Detect actual Exit IP, Geo-Country, and Cloudflare WARP flag through active tunnel
                (reachable, exitIp, exitCc, isWarpActive) = await ProbeExitTraceAsync(proxyPort, ct);
                if (!reachable)
                {
                    return BuildUnreachableSummary(profile, testWithWarp, liveCards);
                }
            }

            onExitIpDetected?.Invoke(exitIp, exitCc, isWarpActive || testWithWarp);

            var snapshots = new System.Collections.Concurrent.ConcurrentDictionary<string, (AiAccessState State, int LatencyMs, string DetailFa, string DetailEn)>(StringComparer.OrdinalIgnoreCase);

            void RecordResult(string brandId, AiAccessState st, int ms, string fa, string en)
            {
                snapshots[brandId] = (st, ms, fa, en);
                var card = liveCards?.FirstOrDefault(x => x.BrandId.Equals(brandId, StringComparison.OrdinalIgnoreCase));
                if (card != null)
                {
                    System.Windows.Application.Current?.Dispatcher?.BeginInvoke(() =>
                    {
                        card.LatencyMs = ms;
                        card.DetailFa = fa;
                        card.DetailEn = en;
                        card.State = st;
                    });
                }
            }

            // 2) Run all 6 real AI IP-rejection & Geo-block inspections concurrently
            var tasks = new Task[]
            {
                Task.Run(async () =>
                {
                    var r = await ProbeChatGptAsync(proxyPort, exitCc, ct);
                    RecordResult("chatgpt", r.State, r.Ms, r.Fa, r.En);
                }, ct),
                Task.Run(async () =>
                {
                    var r = await ProbeGeminiAsync(proxyPort, ct);
                    RecordResult("gemini", r.State, r.Ms, r.Fa, r.En);
                }, ct),
                Task.Run(async () =>
                {
                    var r = await ProbeClaudeAsync(proxyPort, ct);
                    RecordResult("claude", r.State, r.Ms, r.Fa, r.En);
                }, ct),
                Task.Run(async () =>
                {
                    var r = await ProbeGrokAsync(proxyPort, exitCc, ct);
                    RecordResult("grok", r.State, r.Ms, r.Fa, r.En);
                }, ct),
                Task.Run(async () =>
                {
                    var r = await ProbePerplexityAsync(proxyPort, ct);
                    RecordResult("perplexity", r.State, r.Ms, r.Fa, r.En);
                }, ct),
                Task.Run(async () =>
                {
                    var r = await ProbeCopilotAsync(proxyPort, exitCc, ct);
                    RecordResult("copilot", r.State, r.Ms, r.Fa, r.En);
                }, ct)
            };

            await Task.WhenAll(tasks);

            int openCnt = snapshots.Values.Count(v => v.State == AiAccessState.Open);
            int chalCnt = snapshots.Values.Count(v => v.State == AiAccessState.Challenge);
            int rejCnt = snapshots.Values.Count(v => v.State == AiAccessState.Rejected);
            var validLat = snapshots.Values.Where(v => v.LatencyMs > 0).Select(v => v.LatencyMs).ToList();
            int avgMs = validLat.Count > 0 ? (int)Math.Round(validLat.Average()) : 0;

            return new ServerAiScanSummary
            {
                Profile = profile,
                ExitIp = exitIp,
                ExitCountry = exitCc,
                UsedWarp = isWarpActive || testWithWarp,
                OpenCount = openCnt,
                ChallengeCount = chalCnt,
                RejectedCount = rejCnt,
                AvgLatencyMs = avgMs,
                Snapshots = new Dictionary<string, (AiAccessState, int, string, string)>(snapshots, StringComparer.OrdinalIgnoreCase)
            };
        }
        finally
        {
            SecureDelete(tmpCfgMain);
            SecureDelete(tmpCfgBridge);
            KillQuiet(tempMainProc);
            KillQuiet(tempBridgeProc);
        }
    }

    private static ServerAiScanSummary BuildUnreachableSummary(
        ServerProfile profile,
        bool testWithWarp,
        IReadOnlyList<AiPlatformCardItem>? liveCards)
    {
        var map = new Dictionary<string, (AiAccessState, int, string, string)>(StringComparer.OrdinalIgnoreCase);
        foreach (string id in new[] { "chatgpt", "gemini", "claude", "grok", "perplexity", "copilot" })
        {
            map[id] = (AiAccessState.Rejected, 0, "عدم اتصال سرور", "Server unreachable");
        }
        if (liveCards != null)
        {
            System.Windows.Application.Current?.Dispatcher?.BeginInvoke(() =>
            {
                foreach (var c in liveCards)
                {
                    c.LatencyMs = 0;
                    c.DetailFa = "عدم اتصال سرور";
                    c.DetailEn = "Server unreachable";
                    c.State = AiAccessState.Rejected;
                }
            });
        }
        return new ServerAiScanSummary
        {
            Profile = profile,
            ExitIp = "Unreachable",
            ExitCountry = "",
            UsedWarp = testWithWarp,
            OpenCount = 0,
            ChallengeCount = 0,
            RejectedCount = 6,
            AvgLatencyMs = 0,
            Snapshots = map
        };
    }

    private static HttpClient CreateProxyClient(int proxyPort, bool allowRedirect, int timeoutMs = 5500)
    {
        var handler = new SocketsHttpHandler
        {
            Proxy = new WebProxy($"http://127.0.0.1:{proxyPort}"),
            UseProxy = true,
            AllowAutoRedirect = allowRedirect,
            MaxAutomaticRedirections = 3,
            AutomaticDecompression = DecompressionMethods.All,
            ConnectTimeout = TimeSpan.FromMilliseconds(timeoutMs),
            PooledConnectionLifetime = TimeSpan.FromSeconds(10)
        };
        var client = new HttpClient(handler)
        {
            Timeout = TimeSpan.FromMilliseconds(timeoutMs)
        };
        client.DefaultRequestHeaders.UserAgent.ParseAdd(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
        client.DefaultRequestHeaders.AcceptLanguage.ParseAdd("en-US,en;q=0.9");
        return client;
    }

    private static async Task<(bool Reachable, string Ip, string Country, bool WarpOn)> ProbeExitTraceAsync(int proxyPort, CancellationToken ct)
    {
        using var client = CreateProxyClient(proxyPort, allowRedirect: true, timeoutMs: 5200);
        foreach (string traceUrl in new[] { "https://chatgpt.com/cdn-cgi/trace", "https://cloudflare.com/cdn-cgi/trace" })
        {
            try
            {
                using var r = await client.GetAsync(traceUrl, ct);
                if ((int)r.StatusCode is >= 200 and < 400)
                {
                    string txt = await r.Content.ReadAsStringAsync(ct);
                    string ip = "";
                    string loc = "";
                    bool warp = false;
                    foreach (var rawLine in txt.Split('\n'))
                    {
                        string line = rawLine.Trim();
                        if (line.StartsWith("ip=", StringComparison.Ordinal)) ip = line[3..].Trim();
                        else if (line.StartsWith("loc=", StringComparison.Ordinal)) loc = line[4..].Trim().ToUpperInvariant();
                        else if (line.StartsWith("warp=", StringComparison.Ordinal))
                        {
                            string wv = line[5..].Trim();
                            warp = wv.Equals("on", StringComparison.OrdinalIgnoreCase) ||
                                   wv.Equals("plus", StringComparison.OrdinalIgnoreCase);
                        }
                    }
                    if (!string.IsNullOrWhiteSpace(ip))
                        return (true, ip, loc, warp);
                }
            }
            catch { }
        }

        try
        {
            string ipOnly = (await client.GetStringAsync("https://api.ipify.org", ct)).Trim();
            if (!string.IsNullOrWhiteSpace(ipOnly))
                return (true, ipOnly, "", false);
        }
        catch { }

        return (false, "---.---.---.---", "", false);
    }

    private static async Task<(AiAccessState State, int Ms, string Fa, string En)> ProbeChatGptAsync(
        int proxyPort,
        string exitCountry,
        CancellationToken ct)
    {
        if (!string.IsNullOrWhiteSpace(exitCountry) && OpenAiBlockedRegions.Contains(exitCountry))
        {
            return (AiAccessState.Rejected, 0, $"تحریم منطقه ({exitCountry})", $"Geo-blocked ({exitCountry})");
        }

        using var client = CreateProxyClient(proxyPort, allowRedirect: false, timeoutMs: 5500);
        try
        {
            var sw = Stopwatch.StartNew();
            using var resp = await client.GetAsync("https://api.openai.com/v1/models", ct);
            sw.Stop();
            int ms = Math.Max(1, (int)sw.ElapsedMilliseconds);
            int code = (int)resp.StatusCode;
            bool cfChallenge = HasCloudflareChallenge(resp);
            string body = await ReadSnippetAsync(resp, ct);

            if (body.Contains("unsupported_country", StringComparison.OrdinalIgnoreCase) || code == 451)
                return (AiAccessState.Rejected, ms, "ریجکت کشور توسط OpenAI", "OpenAI unsupported country");

            if (cfChallenge || body.Contains("Just a moment", StringComparison.OrdinalIgnoreCase))
                return (AiAccessState.Challenge, ms, "کپچا دیتاسنتر (وارپ روشن شود)", "CF Challenge (Use WARP)");

            if (code is 401 or 200)
            {
                // Verify web frontend session endpoint as well to catch web-only IP blocks
                using var webResp = await client.GetAsync("https://chatgpt.com/api/auth/session", ct);
                if (HasCloudflareChallenge(webResp))
                    return (AiAccessState.Challenge, ms, "حساسیت کلودفلر وب (وارپ پیشنهاد می‌شود)", "Web CF Challenge (Use WARP)");
                if ((int)webResp.StatusCode == 403)
                    return (AiAccessState.Rejected, ms, "آی‌پی در ChatGPT مسدود است", "IP blocked on chatgpt.com");

                string reg = string.IsNullOrWhiteSpace(exitCountry) ? "OK" : exitCountry;
                return (AiAccessState.Open, ms, $"آزاد • آی‌پی تایید شد ({reg})", $"Open • IP Accepted ({reg})");
            }

            if (code == 403)
                return (AiAccessState.Rejected, ms, "آی‌پی ریجکت شد (403)", "IP Rejected (403)");

            return (AiAccessState.Challenge, ms, $"پاسخ غیرعادی ({code})", $"HTTP {code}");
        }
        catch
        {
            return (AiAccessState.Rejected, 0, "عدم پاسخ / مسدود", "Timeout / Blocked");
        }
    }

    private static string ExtractGoogleInternalGeoCountry(string html)
    {
        if (string.IsNullOrEmpty(html)) return "";
        var m1 = Regex.Match(html, @"""MgUcDb""\s*:\s*""([A-Za-z]{2})""");
        if (m1.Success)
            return m1.Groups[1].Value.ToUpperInvariant();

        var m2 = Regex.Match(html, @"""[a-z]{2}_([A-Z]{2})""\s*,\s*""[A-Za-z0-9_]+""\s*:\s*""([A-Z]{2})""");
        if (m2.Success && string.Equals(m2.Groups[1].Value, m2.Groups[2].Value, StringComparison.OrdinalIgnoreCase))
            return m2.Groups[1].Value.ToUpperInvariant();

        return "";
    }

    private static async Task<(AiAccessState State, int Ms, string Fa, string En)> ProbeGeminiAsync(
        int proxyPort,
        CancellationToken ct)
    {
        using var client = CreateProxyClient(proxyPort, allowRedirect: false, timeoutMs: 7200);
        try
        {
            var sw = Stopwatch.StartNew();
            // 1) Query Google's own WIZ_global_data (MgUcDb) to detect IPs that MaxMind/Cloudflare call "US"
            //    while Google's proprietary GeoDB has flagged them as "IR" (Iran)!
            var googleGeoTask = client.GetAsync("https://www.google.com/webhp?hl=en", ct);
            var webTask = client.GetAsync("https://gemini.google.com/app?hl=en", ct);
            await Task.WhenAll(googleGeoTask, webTask);
            sw.Stop();
            int ms = Math.Max(1, (int)sw.ElapsedMilliseconds);

            using var geoResp = await googleGeoTask;
            using var webResp = await webTask;

            string geoLocHeader = geoResp.Headers.Location?.ToString() ?? "";
            int geoCode = (int)geoResp.StatusCode;
            string geoHtml = "";
            if (geoCode is >= 200 and < 300)
            {
                string fullGeo = await geoResp.Content.ReadAsStringAsync(ct);
                geoHtml = fullGeo.Length > 380_000 ? fullGeo[..380_000] : fullGeo;
            }
            string googleCountry = ExtractGoogleInternalGeoCountry(geoHtml);

            string webLoc = webResp.Headers.Location?.ToString() ?? "";
            int webCode = (int)webResp.StatusCode;
            string webSnippet = webCode is >= 200 and < 300 ? await ReadSnippetAsync(webResp, ct) : "";

            if (string.Equals(googleCountry, "IR", StringComparison.OrdinalIgnoreCase))
            {
                return (
                    AiAccessState.Rejected,
                    ms,
                    "آی‌پی در دیتابیس گوگل ایران (IR) ثبت شده!",
                    "IP flagged as Iran (IR) in Google GeoDB!");
            }

            if (!string.IsNullOrEmpty(googleCountry) && GeminiBlockedRegions.Contains(googleCountry))
            {
                return (
                    AiAccessState.Rejected,
                    ms,
                    $"تحریم ریجن ({googleCountry}) در دیتابیس گوگل",
                    $"Blocked region ({googleCountry}) in Google GeoDB");
            }

            if (webLoc.Contains("unsupported_country", StringComparison.OrdinalIgnoreCase) ||
                webLoc.Contains("/faq", StringComparison.OrdinalIgnoreCase) ||
                webSnippet.Contains("currently supported in your country", StringComparison.OrdinalIgnoreCase) ||
                webSnippet.Contains("در کشورتان پشتیبانی نمی‌شود", StringComparison.OrdinalIgnoreCase) ||
                webCode == 451)
            {
                return (AiAccessState.Rejected, ms, "ریجکت منطقه توسط گوگل جمینای", "Gemini region unsupported");
            }

            if (webLoc.Contains("google.com/sorry", StringComparison.OrdinalIgnoreCase) ||
                geoLocHeader.Contains("google.com/sorry", StringComparison.OrdinalIgnoreCase) ||
                webCode == 429 ||
                geoCode == 429)
            {
                string gTag = string.IsNullOrEmpty(googleCountry) ? "" : $" ({googleCountry})";
                return (AiAccessState.Challenge, ms, $"کپچای گوگل روی آی‌پی دیتاسنتر{gTag}", $"Google IP Captcha{gTag}");
            }

            if ((webCode is 200 or 302) && !string.IsNullOrEmpty(googleCountry))
            {
                return (
                    AiAccessState.Open,
                    ms,
                    $"آزاد • ریجن گوگل: {googleCountry}",
                    $"Open • Google Geo: {googleCountry}");
            }

            if (webCode is 200 or 302)
            {
                return (AiAccessState.Challenge, ms, "عدم تایید ریجن در دیتابیس گوگل", "Google GeoDB unverified");
            }

            return (AiAccessState.Rejected, ms, $"ریجکت آی‌پی ({webCode})", $"Rejected ({webCode})");
        }
        catch
        {
            return (AiAccessState.Rejected, 0, "عدم پاسخ از گوگل", "Timeout / Blocked");
        }
    }

    private static async Task<(AiAccessState State, int Ms, string Fa, string En)> ProbeClaudeAsync(
        int proxyPort,
        CancellationToken ct)
    {
        using var client = CreateProxyClient(proxyPort, allowRedirect: false, timeoutMs: 5500);
        try
        {
            string claudeLoc = "";
            try
            {
                string tr = await client.GetStringAsync("https://claude.ai/cdn-cgi/trace", ct);
                foreach (var line in tr.Split('\n'))
                {
                    if (line.StartsWith("loc=", StringComparison.Ordinal))
                        claudeLoc = line[4..].Trim().ToUpperInvariant();
                }
            }
            catch { }

            if (!string.IsNullOrWhiteSpace(claudeLoc) && AnthropicBlockedRegions.Contains(claudeLoc))
            {
                return (AiAccessState.Rejected, 0, $"تحریم منطقه کلاد ({claudeLoc})", $"Anthropic blocked region ({claudeLoc})");
            }

            var sw = Stopwatch.StartNew();
            using var resp = await client.GetAsync("https://api.anthropic.com/v1/models", ct);
            sw.Stop();
            int ms = Math.Max(1, (int)sw.ElapsedMilliseconds);
            int code = (int)resp.StatusCode;
            string body = await ReadSnippetAsync(resp, ct);

            if (HasCloudflareChallenge(resp) || body.Contains("Just a moment", StringComparison.OrdinalIgnoreCase))
                return (AiAccessState.Challenge, ms, "کپچا کلودفلر (با وارپ باز می‌شود)", "CF Challenge (Use WARP)");

            if (code is 401 or 200 || body.Contains("authentication_error", StringComparison.OrdinalIgnoreCase))
            {
                string reg = string.IsNullOrWhiteSpace(claudeLoc) ? "OK" : claudeLoc;
                return (AiAccessState.Open, ms, $"آزاد • آی‌پی مجاز ({reg})", $"Open • IP Accepted ({reg})");
            }

            if (code is 403 or 451)
                return (AiAccessState.Rejected, ms, "آی‌پی توسط Claude ریجکت شد", "IP Rejected by Anthropic");

            return (AiAccessState.Challenge, ms, $"محدودیت موقت ({code})", $"HTTP {code}");
        }
        catch
        {
            return (AiAccessState.Rejected, 0, "عدم پاسخ / مسدود", "Timeout / Blocked");
        }
    }

    private static async Task<(AiAccessState State, int Ms, string Fa, string En)> ProbeGrokAsync(
        int proxyPort,
        string exitCountry,
        CancellationToken ct)
    {
        if (!string.IsNullOrWhiteSpace(exitCountry) && GrokBlockedRegions.Contains(exitCountry))
        {
            return (AiAccessState.Rejected, 0, $"تحریم منطقه ({exitCountry})", $"Geo-blocked ({exitCountry})");
        }

        using var client = CreateProxyClient(proxyPort, allowRedirect: false, timeoutMs: 5600);
        try
        {
            var sw = Stopwatch.StartNew();
            using var webResp = await client.GetAsync("https://grok.com/", ct);
            sw.Stop();
            int ms = Math.Max(1, (int)sw.ElapsedMilliseconds);
            int code = (int)webResp.StatusCode;
            string body = await ReadSnippetAsync(webResp, ct);

            if (body.Contains("unavailable in your region", StringComparison.OrdinalIgnoreCase) || code == 451)
                return (AiAccessState.Rejected, ms, "تحریم منطقه در Grok", "Region blocked on Grok");

            if (code is >= 200 and < 400 && !HasCloudflareChallenge(webResp))
                return (AiAccessState.Open, ms, "آزاد • ورود مستقیم بدون کپچا", "Open • Direct Clean IP");

            if (HasCloudflareChallenge(webResp) || body.Contains("Just a moment", StringComparison.OrdinalIgnoreCase))
            {
                // Check if xAI API edge accepts the region; if yes, it's just a datacenter IP reputation challenge solvable by WARP
                try
                {
                    using var apiResp = await client.GetAsync("https://api.x.ai/v1/models", ct);
                    if ((int)apiResp.StatusCode is 401 or 200)
                        return (AiAccessState.Challenge, ms, "آی‌پی دیتاسنتر (با وارپ باز می‌شود)", "Datacenter Captcha (Use WARP)");
                }
                catch { }
                return (AiAccessState.Rejected, ms, "مسدود توسط فایروال Grok", "Blocked by Grok Firewall");
            }

            return (AiAccessState.Rejected, ms, $"ریجکت آی‌پی ({code})", $"IP Rejected ({code})");
        }
        catch
        {
            return (AiAccessState.Rejected, 0, "عدم پاسخ / مسدود", "Timeout / Blocked");
        }
    }

    private static async Task<(AiAccessState State, int Ms, string Fa, string En)> ProbePerplexityAsync(
        int proxyPort,
        CancellationToken ct)
    {
        using var client = CreateProxyClient(proxyPort, allowRedirect: false, timeoutMs: 5500);
        try
        {
            var sw = Stopwatch.StartNew();
            using var resp = await client.GetAsync("https://www.perplexity.ai/api/auth/session", ct);
            sw.Stop();
            int ms = Math.Max(1, (int)sw.ElapsedMilliseconds);
            int code = (int)resp.StatusCode;
            string body = await ReadSnippetAsync(resp, ct);

            if (code == 200 && !HasCloudflareChallenge(resp))
                return (AiAccessState.Open, ms, "آزاد • بدون محدودیت آی‌پی", "Open • Clean IP");

            if (HasCloudflareChallenge(resp) || body.Contains("Just a moment", StringComparison.OrdinalIgnoreCase))
                return (AiAccessState.Challenge, ms, "کپچا کلودفلر (وارپ پیشنهاد می‌شود)", "CF Challenge (Use WARP)");

            return (AiAccessState.Rejected, ms, $"ریجکت آی‌پی ({code})", $"IP Rejected ({code})");
        }
        catch
        {
            return (AiAccessState.Rejected, 0, "عدم پاسخ / مسدود", "Timeout / Blocked");
        }
    }

    private static async Task<(AiAccessState State, int Ms, string Fa, string En)> ProbeCopilotAsync(
        int proxyPort,
        string exitCountry,
        CancellationToken ct)
    {
        using var client = CreateProxyClient(proxyPort, allowRedirect: true, timeoutMs: 5600);
        try
        {
            var sw = Stopwatch.StartNew();
            using var resp = await client.GetAsync("https://copilot.microsoft.com/c/api/user", ct);
            sw.Stop();
            int ms = Math.Max(1, (int)sw.ElapsedMilliseconds);
            int code = (int)resp.StatusCode;
            string body = await ReadSnippetAsync(resp, ct);

            if (HasCloudflareChallenge(resp) || code == 429)
                return (AiAccessState.Challenge, ms, "محدودیت نرخ دیتاسنتر", "Datacenter Rate/Captcha");

            if (code == 200)
            {
                string reg = exitCountry;
                try
                {
                    using var doc = JsonDocument.Parse(body);
                    if (doc.RootElement.TryGetProperty("regionCode", out var rc))
                        reg = (rc.GetString() ?? reg).ToUpperInvariant();
                }
                catch { }

                if (!string.IsNullOrWhiteSpace(reg) && CopilotBlockedRegions.Contains(reg))
                    return (AiAccessState.Rejected, ms, $"ریجن مسدود ({reg})", $"Blocked region ({reg})");

                string label = string.IsNullOrWhiteSpace(reg) ? "OK" : reg;
                return (AiAccessState.Open, ms, $"آزاد • ریجن {label}", $"Open • Region {label}");
            }

            if (code is 401 or 403 or 451)
                return (AiAccessState.Rejected, ms, $"ریجکت آی‌پی ({code})", $"IP Rejected ({code})");

            return (AiAccessState.Challenge, ms, $"وضعیت {code}", $"HTTP {code}");
        }
        catch
        {
            return (AiAccessState.Rejected, 0, "عدم پاسخ / مسدود", "Timeout / Blocked");
        }
    }

    private static bool HasCloudflareChallenge(HttpResponseMessage resp)
    {
        if (resp.Headers.TryGetValues("cf-mitigated", out var vals))
        {
            foreach (var v in vals)
            {
                if (v.Contains("challenge", StringComparison.OrdinalIgnoreCase))
                    return true;
            }
        }
        return false;
    }

    private static async Task<string> ReadSnippetAsync(HttpResponseMessage resp, CancellationToken ct)
    {
        try
        {
            string s = await resp.Content.ReadAsStringAsync(ct);
            return s.Length > 1600 ? s[..1600] : s;
        }
        catch
        {
            return "";
        }
    }

    private static async Task<(int ProxyPort, Process? MainProc, Process? BridgeProc, string MainCfg, string BridgeCfg)>
        StartEphemeralProxyForAuditAsync(
            ServerProfile profile,
            WarpAccountInfo? warpAccount,
            bool testWithWarp,
            int warpCandidateIndex,
            CancellationToken ct)
    {
        int mixedPort = AllocateFreePort();
        string tmpMain = Path.Combine(Path.GetTempPath(), $"~svpn_ai_{Guid.NewGuid():N}.json");
        string tmpBridge = "";
        Process? mainProc = null;
        Process? bridgeProc = null;

        try
        {
            var serverIps = await KillSwitchManager.ResolveServerIpsAsync(profile.Address)
                .WaitAsync(TimeSpan.FromSeconds(3.2), ct);
            string? preIp = serverIps.FirstOrDefault(ip => ip.AddressFamily == AddressFamily.InterNetwork)?.ToString()
                            ?? serverIps.FirstOrDefault()?.ToString();

            string? physNic = CoreProcessService.IsTunAdapterActive()
                ? CoreProcessService.DetectPhysicalNetworkContext().InterfaceName
                : null;

            string singBoxExe = StorageService.ResolveAndEnsureSingBoxBinary();
            string xrayExe = StorageService.ResolveAndEnsureXrayBinary();

            if (!testWithWarp && XrayWinConfigBuilder.IsXrayProtocol(profile) && File.Exists(xrayExe))
            {
                string xrJson = XrayWinConfigBuilder.BuildSingleBridgeConfig(
                    profile,
                    mixedPort,
                    socksWithUdp: false,
                    outboundInterfaceName: physNic,
                    preResolvedServerIp: preIp);
                await File.WriteAllTextAsync(tmpMain, xrJson, Utf8NoBom, ct);
                mainProc = Process.Start(new ProcessStartInfo
                {
                    FileName = xrayExe,
                    Arguments = $"run -c \"{tmpMain}\"",
                    WorkingDirectory = Path.GetDirectoryName(xrayExe) ?? "",
                    CreateNoWindow = true,
                    UseShellExecute = false
                });
                if (mainProc == null || !await WaitPortReadyAsync(mixedPort, mainProc, 2200, ct))
                {
                    KillQuiet(mainProc);
                    SecureDelete(tmpMain);
                    return (0, null, null, "", "");
                }
                SecureDelete(tmpMain);
                return (mixedPort, mainProc, null, "", "");
            }

            if (testWithWarp && warpAccount is { IsValid: true } && XrayWinConfigBuilder.IsXrayProtocol(profile) && File.Exists(xrayExe))
            {
                var cands = WarpService.BuildCandidateEndpoints(warpAccount, profile, preIp);
                string? xrEpHost = null;
                int xrEpPort = 0;
                if (cands.Count > 0)
                {
                    int idx = Math.Clamp(warpCandidateIndex, 0, cands.Count - 1);
                    xrEpHost = cands[idx].Host;
                    xrEpPort = cands[idx].Port;
                }

                string xrWarpJson = XrayWinConfigBuilder.BuildDualBridgeWithWarpConfig(
                    profile,
                    proxySocksPort: 0,
                    warpSocksPort: mixedPort,
                    warpAccount,
                    outboundInterfaceName: physNic,
                    preResolvedServerIp: preIp,
                    overrideWarpHost: xrEpHost,
                    overrideWarpPort: xrEpPort,
                    warpInboundAsMixedHttp: true);
                await File.WriteAllTextAsync(tmpMain, xrWarpJson, Utf8NoBom, ct);
                mainProc = Process.Start(new ProcessStartInfo
                {
                    FileName = xrayExe,
                    Arguments = $"run -c \"{tmpMain}\"",
                    WorkingDirectory = Path.GetDirectoryName(xrayExe) ?? "",
                    CreateNoWindow = true,
                    UseShellExecute = false
                });
                if (mainProc == null || !await WaitPortReadyAsync(mixedPort, mainProc, 2400, ct))
                {
                    KillQuiet(mainProc);
                    SecureDelete(tmpMain);
                    return (0, null, null, "", "");
                }
                SecureDelete(tmpMain);
                return (mixedPort, mainProc, null, "", "");
            }

            if (!File.Exists(singBoxExe))
                return (0, null, null, "", "");

            int bridgePort = 0;
            if (XrayWinConfigBuilder.NeedsXrayBridge(profile) && File.Exists(xrayExe))
            {
                bridgePort = AllocateFreePort();
                tmpBridge = Path.Combine(Path.GetTempPath(), $"~svpn_aibr_{Guid.NewGuid():N}.json");
                string brJson = XrayWinConfigBuilder.BuildSingleBridgeConfig(
                    profile,
                    bridgePort,
                    socksWithUdp: true,
                    outboundInterfaceName: physNic,
                    preResolvedServerIp: preIp);
                await File.WriteAllTextAsync(tmpBridge, brJson, Utf8NoBom, ct);
                bridgeProc = Process.Start(new ProcessStartInfo
                {
                    FileName = xrayExe,
                    Arguments = $"run -c \"{tmpBridge}\"",
                    WorkingDirectory = Path.GetDirectoryName(xrayExe) ?? "",
                    CreateNoWindow = true,
                    UseShellExecute = false
                });
                await Task.Delay(240, ct);
                SecureDelete(tmpBridge);
            }

            string? epHost = null;
            int epPort = 0;
            WarpAccountInfo? effectiveWarp = null;
            if (testWithWarp && warpAccount is { IsValid: true })
            {
                effectiveWarp = warpAccount;
                var cands = WarpService.BuildCandidateEndpoints(warpAccount, profile, preIp);
                if (cands.Count > 0)
                {
                    int idx = Math.Clamp(warpCandidateIndex, 0, cands.Count - 1);
                    epHost = cands[idx].Host;
                    epPort = cands[idx].Port;
                }
            }

            var tempSettings = new AppSettings
            {
                Mode = ConnectionMode.SystemProxy,
                MixedPort = mixedPort,
                ClashApiPort = AllocateFreePort(),
                WarpMode = effectiveWarp != null ? WarpRoutingMode.Full : WarpRoutingMode.Off,
                BypassIran = false,
                BypassLan = true
            };

            string sbJson = SingBoxConfigBuilder.BuildConfigJson(
                profile,
                tempSettings,
                bridgePort,
                null,
                preIp,
                "8.8.8.8",
                effectiveWarp,
                epHost,
                epPort);
            await File.WriteAllTextAsync(tmpMain, sbJson, Utf8NoBom, ct);
            mainProc = Process.Start(new ProcessStartInfo
            {
                FileName = singBoxExe,
                Arguments = $"run -c \"{tmpMain}\"",
                WorkingDirectory = Path.GetDirectoryName(singBoxExe) ?? "",
                CreateNoWindow = true,
                UseShellExecute = false
            });

            if (mainProc == null || !await WaitPortReadyAsync(mixedPort, mainProc, 2400, ct))
            {
                KillQuiet(mainProc);
                KillQuiet(bridgeProc);
                SecureDelete(tmpMain);
                SecureDelete(tmpBridge);
                return (0, null, null, "", "");
            }

            SecureDelete(tmpMain);
            return (mixedPort, mainProc, bridgeProc, "", "");
        }
        catch
        {
            KillQuiet(mainProc);
            KillQuiet(bridgeProc);
            SecureDelete(tmpMain);
            SecureDelete(tmpBridge);
            return (0, null, null, "", "");
        }
    }

    private static int AllocateFreePort()
    {
        using var l = new TcpListener(IPAddress.Loopback, 0);
        l.Start();
        return ((IPEndPoint)l.LocalEndpoint).Port;
    }

    private static async Task<bool> WaitPortReadyAsync(int port, Process proc, int maxMs, CancellationToken ct)
    {
        var sw = Stopwatch.StartNew();
        while (sw.ElapsedMilliseconds < maxMs && !proc.HasExited)
        {
            try
            {
                using var tcp = new TcpClient();
                await tcp.ConnectAsync(IPAddress.Loopback, port, ct);
                return true;
            }
            catch
            {
                await Task.Delay(55, ct);
            }
        }
        return false;
    }

    private static void KillQuiet(Process? p)
    {
        if (p == null) return;
        try { if (!p.HasExited) p.Kill(entireProcessTree: true); } catch { }
        try { p.Dispose(); } catch { }
    }

    private static void SecureDelete(string path)
    {
        if (string.IsNullOrWhiteSpace(path)) return;
        try { if (File.Exists(path)) File.Delete(path); } catch { }
    }
}
