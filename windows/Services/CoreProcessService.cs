using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using WindRay.Models;

namespace WindRay.Services;

public partial class CoreProcessService : IDisposable
{
    private static readonly UTF8Encoding Utf8NoBom = new(false);
    private static readonly HttpClient LocalHttp = new() { Timeout = Timeout.InfiniteTimeSpan };
    private static readonly Regex AnsiRegex = MyAnsiRegex();

    private Process? _process;
    private Process? _xrayProcess;
    private SshWsBridge? _sshWsBridge;
    private CancellationTokenSource? _trafficCts;
    private IntPtr _jobHandle = IntPtr.Zero;
    private System.Runtime.CompilerServices.StrongBox<bool>? _activeStopBox;

    public bool LastStartFellBackFromWarp { get; private set; }
    public static string? OverrideAntiDpiProfile { get; set; }
    public string ActiveAntiDpiProfile { get; private set; } = "none";

    private string ResolveEffectiveAntiDpi(AppSettings settings, ServerProfile profile)
    {
        if (!profile.Protocol.Equals("vless", StringComparison.OrdinalIgnoreCase))
            return "none";
        if (!string.IsNullOrWhiteSpace(OverrideAntiDpiProfile))
            return OverrideAntiDpiProfile.Trim();
        return XrayWinConfigBuilder.ResolveAntiDpiProfile(settings);
    }
    public string ActiveWarpEndpoint { get; private set; } = "";

    public string CoreDir { get; }
    public string SingBoxExePath => Path.Combine(CoreDir, "sing-box.exe");
    public string XrayExePath => StorageService.ResolveAndEnsureXrayBinary();
    public string SudokuExePath => StorageService.ResolveAndEnsureSudokuBinary();
    public string AetherExePath => StorageService.ResolveAndEnsureAetherBinary();
    public string PsiphonExePath => StorageService.ResolveAndEnsurePsiphonBinary();
    public string LyrebirdExePath => StorageService.ResolveAndEnsureLyrebirdBinary();
    public string ActiveConfigPath { get; }

    public bool IsRunning => _process is { HasExited: false };

    public event Action<string>? LogReceived;
    public event Action<long, long>? TrafficUpdated; // (upBytesPerSec, downBytesPerSec)
    public event Action<bool, int>? ProcessExited;   // (wasUnexpected, exitCode)

    public CoreProcessService(string dataDir)
    {
        string resolvedExe = StorageService.ResolveAndEnsureSingBoxBinary();
        CoreDir = Path.GetDirectoryName(resolvedExe) ?? Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "core");
        Directory.CreateDirectory(CoreDir);
        ActiveConfigPath = Path.Combine(dataDir, "active_config.json");
        InitializeJobObject();
    }

    public bool CoreExists()
    {
        if (File.Exists(SingBoxExePath)) return true;
        string extracted = StorageService.ResolveAndEnsureSingBoxBinary();
        if (File.Exists(extracted)) return true;

        // Check nearby project / release folders before ever attempting network download
        string baseDir = AppDomain.CurrentDomain.BaseDirectory;
        string[] localCandidates =
        [
            Path.GetFullPath(Path.Combine(baseDir, "..", "core", "sing-box.exe")),
            Path.GetFullPath(Path.Combine(baseDir, "..", "..", "..", "core", "sing-box.exe")),
            Path.GetFullPath(Path.Combine(baseDir, "..", "..", "..", "Release", "core", "sing-box.exe"))
        ];

        foreach (var candidate in localCandidates)
        {
            if (File.Exists(candidate))
            {
                try
                {
                    File.Copy(candidate, SingBoxExePath, overwrite: true);
                    return true;
                }
                catch { }
            }
        }

        return false;
    }

    public async Task<(bool Ok, string Error)> EnsureCoreBinaryAsync(Action<string>? statusCallback = null, CancellationToken ct = default)
    {
        if (CoreExists()) return (true, "");

        try
        {
            statusCallback?.Invoke("DOWNLOADING CORE...");
            using var client = new HttpClient { Timeout = TimeSpan.FromMinutes(3) };
            client.DefaultRequestHeaders.UserAgent.ParseAdd("WindRay/1.0");

            string apiJson = await client.GetStringAsync("https://api.github.com/repos/SagerNet/sing-box/releases/latest", ct);
            using var doc = JsonDocument.Parse(apiJson);
            string? downloadUrl = null;

            if (doc.RootElement.TryGetProperty("assets", out var assets))
            {
                foreach (var asset in assets.EnumerateArray())
                {
                    string name = asset.GetProperty("name").GetString() ?? "";
                    if (name.Contains("windows-amd64.zip", StringComparison.OrdinalIgnoreCase) &&
                        !name.Contains("legacy", StringComparison.OrdinalIgnoreCase))
                    {
                        downloadUrl = asset.GetProperty("browser_download_url").GetString();
                        break;
                    }
                }
            }

            if (string.IsNullOrWhiteSpace(downloadUrl))
                return (false, "Could not locate windows-amd64 asset in latest sing-box release.");

            string zipPath = Path.Combine(CoreDir, "sing-box-dl.zip");
            string extractDir = Path.Combine(CoreDir, "tmp_extract");

            using (var resp = await client.GetAsync(downloadUrl, HttpCompletionOption.ResponseHeadersRead, ct))
            {
                resp.EnsureSuccessStatusCode();
                long total = resp.Content.Headers.ContentLength ?? -1;
                await using var netStream = await resp.Content.ReadAsStreamAsync(ct);
                await using var fs = File.Create(zipPath);
                byte[] buffer = new byte[65536];
                long readTotal = 0;
                int lastPct = -1;
                int read;
                while ((read = await netStream.ReadAsync(buffer, ct)) > 0)
                {
                    await fs.WriteAsync(buffer.AsMemory(0, read), ct);
                    readTotal += read;
                    if (total > 0)
                    {
                        int pct = (int)((readTotal * 100) / total);
                        if (pct >= lastPct + 5)
                        {
                            lastPct = pct;
                            statusCallback?.Invoke($"DOWNLOADING CORE {pct}%...");
                        }
                    }
                }
            }

            statusCallback?.Invoke("EXTRACTING CORE...");
            if (Directory.Exists(extractDir)) Directory.Delete(extractDir, true);
            ZipFile.ExtractToDirectory(zipPath, extractDir, overwriteFiles: true);

            var exeFile = Directory.GetFiles(extractDir, "sing-box.exe", SearchOption.AllDirectories).FirstOrDefault();
            if (exeFile == null)
                return (false, "sing-box.exe was not found inside archive.");

            File.Copy(exeFile, SingBoxExePath, overwrite: true);
            try
            {
                File.Delete(zipPath);
                Directory.Delete(extractDir, true);
            }
            catch { }

            return (true, "");
        }
        catch (OperationCanceledException)
        {
            return (false, "Connection cancelled.");
        }
        catch (Exception ex)
        {
            return (false, $"Core download failed: {ex.Message}");
        }
    }

    public async Task<(bool Ok, string Error)> StartAsync(
        ServerProfile profile,
        AppSettings settings,
        Action<string>? statusCallback = null,
        CancellationToken ct = default,
        WarpAccountInfo? warpAccount = null)
    {
        LastStartFellBackFromWarp = false;
        ActiveWarpEndpoint = "";

        await StopAsync(sweepOrphans: true);

        if (!CoreExists())
        {
            var (dlOk, dlErr) = await EnsureCoreBinaryAsync(msg =>
            {
                statusCallback?.Invoke(msg);
                EmitLog($"[CORE] {msg}");
            }, ct);
            if (!dlOk) return (false, dlErr);
        }

        statusCallback?.Invoke(settings.Language == "fa" ? "در حال راه‌اندازی تونل..." : "STARTING TUNNEL...");

        // Auto-avoid port conflict if another client (e.g. v2rayN on 10808) is already listening
        if (!IsLocalPortAvailable(settings.MixedPort))
        {
            int oldPort = settings.MixedPort;
            settings.MixedPort = FindFreeLocalPort(15808);
            EmitLog($"[PORT] Port {oldPort} was occupied by another app; switched MixedPort to {settings.MixedPort}.");
        }
        if (!IsLocalPortAvailable(settings.ClashApiPort) || settings.ClashApiPort == settings.MixedPort)
        {
            settings.ClashApiPort = FindFreeLocalPort(15909, exclude: settings.MixedPort);
        }

        // Pre-resolve server IP using clean global UDP DNS (8.8.8.8/1.1.1.1) in BOTH SystemProxy and TUN modes
        // so ISP/Shecan/Electro DNS never poisons server bootstrap, and capture physical NIC/DNS for TUN mode.
        string? physNic = null;
        string? physDns = null;
        string? preResolvedIp = null;
        List<string>? tunExcludeCidrs = null;

        // Only pre-resolve DNS when needed (TUN mode or IP literal); in SystemProxy mode xray resolves directly without 4s stall!
        if (System.Net.IPAddress.TryParse(profile.Address.Trim(), out var literalIp))
        {
            preResolvedIp = literalIp.ToString();
            if (settings.Mode == ConnectionMode.Tun)
                tunExcludeCidrs = [literalIp.AddressFamily == AddressFamily.InterNetwork ? $"{literalIp}/32" : $"{literalIp}/128"];
        }
        else if (settings.Mode == ConnectionMode.Tun)
        {
            try
            {
                var serverIps = await KillSwitchManager.ResolveServerIpsAsync(profile.Address)
                    .WaitAsync(TimeSpan.FromMilliseconds(1400), ct);
                if (serverIps.Count > 0)
                {
                    preResolvedIp = serverIps.FirstOrDefault(ip => ip.AddressFamily == AddressFamily.InterNetwork)?.ToString()
                                    ?? serverIps.FirstOrDefault()?.ToString();
                    tunExcludeCidrs = serverIps
                        .Select(ip => ip.AddressFamily == AddressFamily.InterNetwork ? $"{ip}/32" : $"{ip}/128")
                        .Distinct(StringComparer.OrdinalIgnoreCase)
                        .ToList();
                }
            }
            catch
            {
                // Proceed cleanly with direct UDP DNS fallback
            }
        }

        if (settings.Mode == ConnectionMode.Tun)
        {
            (physNic, physDns) = await Task.Run(DetectPhysicalNetworkContext, ct);
            if (KillSwitchManager.IsAntiSanctionProxyDns(physDns))
                physDns = "8.8.8.8";
            EmitLog($"[TUN] Physical adapter: '{physNic ?? "auto"}' | Direct DNS ready");
        }

        bool enableWarp = settings.WarpMode != WarpRoutingMode.Off && warpAccount is { IsValid: true };
        if (!enableWarp || warpAccount == null)
        {
            var (launched, launchErr) = await LaunchCoreOnceAsync(
                profile, settings, physNic, physDns, preResolvedIp, tunExcludeCidrs,
                warpAccount: null, overrideWarpHost: null, overrideWarpPort: 0, ct);
            if (!launched)
                return (false, launchErr);

            // Instant connect (matching v2rayN): core is running & local port is ready;
            // live background health watchdog verifies traffic & auto-reconnects if needed.
            return (true, "");
        }

        var candidates = WarpService.BuildCandidateEndpoints(warpAccount, profile, preResolvedIp);
        string lastErr = "";
        (string Host, int Port)? firstAliveFallback = null;
        bool lastAttemptWasAlive = false;

        for (int idx = 0; idx < candidates.Count; idx++)
        {
            ct.ThrowIfCancellationRequested();
            var (epHost, epPort) = candidates[idx];
            if (idx > 0)
            {
                statusCallback?.Invoke(settings.Language == "fa"
                    ? $"☁ بهینه‌سازی مسیر وارپ ({idx + 1}/{candidates.Count})..."
                    : $"WARP SLICE ({idx + 1}/{candidates.Count})...");
                EmitLog($"[WARP] Switching endpoint to {epHost}:{epPort} for '{profile.Name}'...");
            }

            var (started, err) = await LaunchCoreOnceAsync(
                profile, settings, physNic, physDns, preResolvedIp, tunExcludeCidrs,
                warpAccount, epHost, epPort, ct);

            if (!started)
            {
                lastAttemptWasAlive = false;
                lastErr = err;
                continue;
            }

            int probeMs = idx == 0 ? 4800 : 4200;
            var (warpOk, googleClean, googleCc) = await WarpService.ProbeWarpGoogleCleanAsync(settings.MixedPort, probeMs, ct);
            if (warpOk && googleClean)
            {
                WarpService.RememberWorkingEndpoint(profile, epHost, epPort);
                ActiveWarpEndpoint = $"{epHost}:{epPort}";
                EmitLog($"[WARP] Clean dual-stack WARP verified via {epHost}:{epPort} (Google Geo: {googleCc})");
                return (true, "");
            }

            if (warpOk)
            {
                firstAliveFallback ??= (epHost, epPort);
                lastAttemptWasAlive = true;
                WarpService.ClearRememberedEndpoint(profile);
                EmitLog($"[WARP] Endpoint {epHost}:{epPort} responded (Google Geo={googleCc}); rotating to clean slice for Gemini...");
                continue;
            }

            lastAttemptWasAlive = false;
            EmitLog($"[WARN] WARP handshake timed out on {epHost}:{epPort} via '{profile.Name}'.");
        }

        if (firstAliveFallback != null)
        {
            if (!lastAttemptWasAlive)
            {
                ct.ThrowIfCancellationRequested();
                var (fbStarted, _) = await LaunchCoreOnceAsync(
                    profile, settings, physNic, physDns, preResolvedIp, tunExcludeCidrs,
                    warpAccount, firstAliveFallback.Value.Host, firstAliveFallback.Value.Port, ct);
                if (fbStarted)
                {
                    ActiveWarpEndpoint = $"{firstAliveFallback.Value.Host}:{firstAliveFallback.Value.Port}";
                    return (true, "");
                }
            }
            else
            {
                ActiveWarpEndpoint = $"{firstAliveFallback.Value.Host}:{firstAliveFallback.Value.Port}";
                return (true, "");
            }
        }

        // All WireGuard UDP endpoints failed handshake. Check if the outer VLESS/VMess server itself is alive directly:
        // - If direct tunnel passes traffic, this specific server blocks UDP -> preserve direct tunnel & notify user!
        // - If direct tunnel is ALSO unreachable (server offline or IPv6-only node on IPv4-only ISP), do NOT disable user's WarpMode!
        ct.ThrowIfCancellationRequested();
        var (directOk, directErr) = await LaunchCoreOnceAsync(
            profile, settings, physNic, physDns, preResolvedIp, tunExcludeCidrs,
            warpAccount: null, overrideWarpHost: null, overrideWarpPort: 0, ct);

        if (directOk)
        {
            bool directPassesTraffic = await WarpService.ProbeWarpTunnelAsync(settings.MixedPort, 2800, ct);
            if (directPassesTraffic)
            {
                EmitLog($"[WARN] Server '{profile.Name}' blocks WireGuard UDP; preserved working direct encrypted tunnel.");
                LastStartFellBackFromWarp = true;
                return (true, "");
            }

            await StopAsync();
            return (false, $"Server '{profile.Name}' is unreachable on current network.");
        }

        return (false, string.IsNullOrWhiteSpace(directErr) ? lastErr : directErr);
    }

    private async Task<(bool Ok, string Error)> LaunchCoreOnceAsync(
        ServerProfile profile,
        AppSettings settings,
        string? physNic,
        string? physDns,
        string? preResolvedIp,
        List<string>? tunExcludeCidrs,
        WarpAccountInfo? warpAccount,
        string? overrideWarpHost,
        int overrideWarpPort,
        CancellationToken ct)
    {
        if (_process != null || _xrayProcess != null || _sshWsBridge != null)
            await StopAsync();

        int xrayBridgePort = 0;
        int xrayWarpPort = 0;
        string ephemeralXrayCfg = "";
        string sudokuBridgeLink = "";
        ParsedAetherUri? aetherParsed = null;
        List<string>? aetherCliArgs = null;
        bool useSudokuBridge = profile.Protocol.Equals("sudoku", StringComparison.OrdinalIgnoreCase);
        bool useAetherBridge = profile.Protocol.Equals("aether", StringComparison.OrdinalIgnoreCase);
        bool useSshWsBridge = profile.Protocol.Equals("ssh", StringComparison.OrdinalIgnoreCase) &&
                              (profile.Network.Equals("ws", StringComparison.OrdinalIgnoreCase) ||
                               profile.Network.Equals("wss", StringComparison.OrdinalIgnoreCase));
        ServerProfile effectiveProfile = profile;
        if (useSshWsBridge)
        {
            bool useTls = profile.Network.Equals("wss", StringComparison.OrdinalIgnoreCase);
            _sshWsBridge = new SshWsBridge(
                profile.Address,
                profile.Port,
                useTls,
                profile.Path,
                profile.Sni,
                profile.AllowInsecure);
            EmitLog($"[SSH-WS] Local WebSocket{(useTls ? "/TLS" : "")} bridge listening on 127.0.0.1:{_sshWsBridge.LocalPort}");
            effectiveProfile = profile.CloneForSilentProbe();
            effectiveProfile.Address = "127.0.0.1";
            effectiveProfile.Port = _sshWsBridge.LocalPort;
        }
        bool useXrayDualWarp = !useSudokuBridge && !useAetherBridge && !useSshWsBridge &&
                               warpAccount is { IsValid: true } &&
                               settings.WarpMode != WarpRoutingMode.Off &&
                               XrayWinConfigBuilder.IsXrayProtocol(profile) &&
                               File.Exists(XrayExePath);

        if (useAetherBridge)
        {
            if (!File.Exists(AetherExePath))
                return (false, "هسته Aether (aether.exe) در پوشه برنامه یافت نشد.");
            aetherParsed = AetherBridgeHelper.ParseUri(AetherBridgeHelper.ResolveProfileUri(profile));
            if (aetherParsed == null)
                return (false, "لینک کانفیگ aether:// معتبر نیست.");
            if (aetherParsed.UsesPsiphon && !File.Exists(PsiphonExePath))
                return (false, "هسته سایفون (psiphon-tunnel-core.exe) برای اتصال Aether یافت نشد.");

            await Task.Run(CleanupOrphanedAetherHelpers, ct);

            xrayBridgePort = FindFreeLocalPort(16220, exclude: settings.MixedPort);
            if (xrayBridgePort == settings.ClashApiPort)
                xrayBridgePort = FindFreeLocalPort(16260, exclude: settings.ClashApiPort);
            int auxPort1 = FindFreeLocalPort(xrayBridgePort + 1, exclude: settings.MixedPort);
            int auxPort2 = FindFreeLocalPort(auxPort1 + 1, exclude: settings.MixedPort);

            string? psiphonEntries = aetherParsed.UsesPsiphon ? StorageService.ResolveAndEnsurePsiphonEntries() : null;
            aetherCliArgs = AetherBridgeHelper.BuildCliArguments(aetherParsed, xrayBridgePort, auxPort1, auxPort2, psiphonEntries);

            if (settings.Mode == ConnectionMode.Tun)
            {
                tunExcludeCidrs = tunExcludeCidrs != null ? new List<string>(tunExcludeCidrs) : [];
                static void AddExcludeCidr(List<string> list, string? rawHostOrEndpoint)
                {
                    if (string.IsNullOrWhiteSpace(rawHostOrEndpoint)) return;
                    string h = rawHostOrEndpoint.Trim();
                    if (h.StartsWith('['))
                    {
                        int close = h.IndexOf(']');
                        if (close > 1) h = h[1..close];
                    }
                    else if (h.Count(c => c == ':') == 1)
                    {
                        h = h[..h.LastIndexOf(':')];
                    }
                    if (IPAddress.TryParse(h, out var ip) && !IPAddress.IsLoopback(ip))
                    {
                        string cidr = ip.AddressFamily == AddressFamily.InterNetwork ? $"{ip}/32" : $"{ip}/128";
                        if (!list.Contains(cidr, StringComparer.OrdinalIgnoreCase))
                            list.Add(cidr);
                    }
                }

                // Exclude dedicated Cloudflare consumer MASQUE edge ranges so Aether's live QUIC socket never bounces into WindRayTUN
                if (!tunExcludeCidrs.Contains("162.159.198.0/24", StringComparer.OrdinalIgnoreCase))
                    tunExcludeCidrs.Add("162.159.198.0/24");
                if (!tunExcludeCidrs.Contains("162.159.199.0/24", StringComparer.OrdinalIgnoreCase))
                    tunExcludeCidrs.Add("162.159.199.0/24");
                AddExcludeCidr(tunExcludeCidrs, aetherParsed.EndpointHost);
                AddExcludeCidr(tunExcludeCidrs, aetherParsed.OuterHop);
            }
        }
        else if (useSudokuBridge)
        {
            if (!File.Exists(SudokuExePath))
                return (false, "Sudoku core binary (sudoku.exe) is missing.");
            xrayBridgePort = FindFreeLocalPort(16100, exclude: settings.MixedPort);
            if (xrayBridgePort == settings.ClashApiPort)
                xrayBridgePort = FindFreeLocalPort(16200, exclude: settings.ClashApiPort);
            sudokuBridgeLink = V2RayLinkParser.BuildSudokuLinkWithPort(profile.UuidOrPassword, xrayBridgePort);
        }
        else if (useXrayDualWarp)
        {
            xrayBridgePort = FindFreeLocalPort(16100, exclude: settings.MixedPort);
            if (xrayBridgePort == settings.ClashApiPort)
                xrayBridgePort = FindFreeLocalPort(16200, exclude: settings.ClashApiPort);

            xrayWarpPort = FindFreeLocalPort(xrayBridgePort + 1, exclude: settings.MixedPort);
            if (xrayWarpPort == settings.ClashApiPort || xrayWarpPort == xrayBridgePort)
                xrayWarpPort = FindFreeLocalPort(16350, exclude: xrayBridgePort);

            string antiDpi = ResolveEffectiveAntiDpi(settings, profile);
            ActiveAntiDpiProfile = antiDpi;
            if (antiDpi != "none")
                EmitLog($"[ANTI-DPI] Smart Shield '{antiDpi}' enabled.");

            string xrayJson = XrayWinConfigBuilder.BuildDualBridgeWithWarpConfig(
                profile,
                xrayBridgePort,
                xrayWarpPort,
                warpAccount!,
                outboundInterfaceName: settings.Mode == ConnectionMode.Tun ? physNic : null,
                preResolvedServerIp: preResolvedIp,
                overrideWarpHost: overrideWarpHost,
                overrideWarpPort: overrideWarpPort,
                enableTcpOob: antiDpi != "none",
                antiDpiProfile: antiDpi);
            ephemeralXrayCfg = Path.Combine(Path.GetTempPath(), $"~svpn_xr_{Guid.NewGuid():N}.json");
            await File.WriteAllTextAsync(ephemeralXrayCfg, xrayJson, Utf8NoBom, ct);
        }
        else if (XrayWinConfigBuilder.IsXrayProtocol(profile) && File.Exists(XrayExePath))
        {
            xrayBridgePort = FindFreeLocalPort(16100, exclude: settings.MixedPort);
            if (xrayBridgePort == settings.ClashApiPort)
                xrayBridgePort = FindFreeLocalPort(16200, exclude: settings.ClashApiPort);

            string antiDpi = ResolveEffectiveAntiDpi(settings, profile);
            ActiveAntiDpiProfile = antiDpi;
            if (antiDpi != "none")
                EmitLog($"[ANTI-DPI] Smart Shield '{antiDpi}' enabled.");

            string xrayJson = XrayWinConfigBuilder.BuildSingleBridgeConfig(
                profile,
                xrayBridgePort,
                socksWithUdp: true,
                outboundInterfaceName: settings.Mode == ConnectionMode.Tun ? physNic : null,
                preResolvedServerIp: preResolvedIp,
                enableTcpOob: antiDpi != "none",
                antiDpiProfile: antiDpi);
            ephemeralXrayCfg = Path.Combine(Path.GetTempPath(), $"~svpn_xr_{Guid.NewGuid():N}.json");
            await File.WriteAllTextAsync(ephemeralXrayCfg, xrayJson, Utf8NoBom, ct);
        }

        string configJson = SingBoxConfigBuilder.BuildConfigJson(
            effectiveProfile,
            settings,
            xrayBridgePort,
            tunExcludeCidrs,
            (useSshWsBridge || useAetherBridge) ? null : preResolvedIp,
            physDns,
            useAetherBridge ? null : warpAccount,
            overrideWarpHost,
            overrideWarpPort,
            xrayWarpSocksPort: xrayWarpPort,
            physicalInterfaceName: settings.Mode == ConnectionMode.Tun ? physNic : null);
        string ephemeralCfg = Path.Combine(Path.GetTempPath(), $"~svpn_{Guid.NewGuid():N}.tmp");
        await File.WriteAllTextAsync(ephemeralCfg, configJson, Utf8NoBom, ct);

        // Validate config before running
        var (checkOk, checkOutput) = await ValidateConfigAsync(ephemeralCfg, ct);
        if (!checkOk)
        {
            SecureWipeFile(ephemeralCfg);
            if (!string.IsNullOrEmpty(ephemeralXrayCfg)) SecureWipeFile(ephemeralXrayCfg);
            EmitLog($"[ERROR] Config validation failed: {checkOutput}");
            return (false, checkOutput);
        }

        var stopBox = new System.Runtime.CompilerServices.StrongBox<bool>(false);
        _activeStopBox = stopBox;

        try
        {
            ct.ThrowIfCancellationRequested();

            if (xrayBridgePort > 0 && useAetherBridge && aetherParsed != null && aetherCliArgs != null)
            {
                string baseDataDir = StorageService.ResolveWritableDataDirectory();
                var aPsi = AetherBridgeHelper.CreateStartInfo(
                    AetherExePath,
                    PsiphonExePath,
                    LyrebirdExePath,
                    baseDataDir,
                    aetherCliArgs);

                bool psiphonReadyWordSeen = !aetherParsed.UsesPsiphon || aetherParsed.Psiphon == "off";
                var aetherSignalTcs = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
                string lastAetherErr = "";
                bool addedDynamicAetherExclude = false;
                object excludeLock = new();
                var aProc = new Process { StartInfo = aPsi };
                void HandleAetherLine(string? raw)
                {
                    if (string.IsNullOrWhiteSpace(raw)) return;
                    string clean = System.Text.RegularExpressions.Regex.Replace(raw, @"\x1b\[[0-9;]*m", "").Trim();
                    if (clean.Length == 0) return;

                    if (settings.Mode == ConnectionMode.Tun && tunExcludeCidrs != null &&
                        (clean.Contains("using cloudflare edge ", StringComparison.OrdinalIgnoreCase) ||
                         clean.Contains("using forced peer ", StringComparison.OrdinalIgnoreCase) ||
                         clean.Contains("selected peer ", StringComparison.OrdinalIgnoreCase)))
                    {
                        var v6Match = Regex.Match(clean, @"\[([0-9a-fA-F:]+)\]:\d+");
                        var v4Match = Regex.Match(clean, @"\b((?:25[0-5]|2[0-4]\d|[01]?\d\d?)(?:\.(?:25[0-5]|2[0-4]\d|[01]?\d\d?)){3}):\d+\b");
                        string ipStr = v6Match.Success ? v6Match.Groups[1].Value : (v4Match.Success ? v4Match.Groups[1].Value : "");
                        if (IPAddress.TryParse(ipStr, out var edgeIp) && !IPAddress.IsLoopback(edgeIp))
                        {
                            string cidr = edgeIp.AddressFamily == AddressFamily.InterNetwork ? $"{edgeIp}/32" : $"{edgeIp}/128";
                            lock (excludeLock)
                            {
                                if (!tunExcludeCidrs.Contains(cidr, StringComparer.OrdinalIgnoreCase))
                                {
                                    tunExcludeCidrs.Add(cidr);
                                    addedDynamicAetherExclude = true;
                                }
                            }
                        }
                    }

                    if (clean.Contains("psiphon is ready", StringComparison.OrdinalIgnoreCase))
                    {
                        psiphonReadyWordSeen = true;
                        aetherSignalTcs.TrySetResult(true);
                    }
                    else if (psiphonReadyWordSeen && clean.Contains("socks5 server listening", StringComparison.OrdinalIgnoreCase))
                    {
                        aetherSignalTcs.TrySetResult(true);
                    }
                    if (clean.StartsWith("Error:", StringComparison.OrdinalIgnoreCase) || clean.Contains("ERROR", StringComparison.Ordinal))
                        lastAetherErr = clean;
                    EmitLog("[AETHER] " + clean);
                }
                aProc.OutputDataReceived += (_, e) => HandleAetherLine(e.Data);
                aProc.ErrorDataReceived += (_, e) => HandleAetherLine(e.Data);

                if (!aProc.Start())
                {
                    SecureWipeFile(ephemeralCfg);
                    return (false, "اجرای هسته Aether ناموفق بود.");
                }
                try { aProc.StandardInput.Close(); } catch { }
                AssignToJob(aProc.Handle);
                aProc.BeginOutputReadLine();
                aProc.BeginErrorReadLine();
                _xrayProcess = aProc;

                EmitLog($"[AETHER] Connecting {aetherParsed.Protocol.ToUpperInvariant()} ({aetherParsed.Transport.ToUpperInvariant()})" +
                        (aetherParsed.Psiphon != "off" ? $" + Psiphon ({(aetherParsed.Region.Length == 2 ? aetherParsed.Region : "AUTO")})" : "") +
                        $" on 127.0.0.1:{xrayBridgePort}...");

                long deadlineMs = aetherParsed.UsesPsiphon ? 32000 : 20000;
                var waitStart = Environment.TickCount64;
                bool bridgeReady = false;
                while (!aProc.HasExited && Environment.TickCount64 - waitStart < deadlineMs)
                {
                    ct.ThrowIfCancellationRequested();
                    if (psiphonReadyWordSeen && await AetherBridgeHelper.ProbesSocks5ReadyAsync(xrayBridgePort, ct))
                    {
                        bridgeReady = true;
                        break;
                    }
                    await Task.WhenAny(aetherSignalTcs.Task, Task.Delay(140, ct));
                    if (aetherSignalTcs.Task.IsCompleted)
                        aetherSignalTcs = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
                }
                if (aProc.HasExited)
                {
                    SecureWipeFile(ephemeralCfg);
                    await StopAsync(sweepOrphans: true);
                    string detail = string.IsNullOrWhiteSpace(lastAetherErr) ? $"code {aProc.ExitCode}" : lastAetherErr;
                    return (false, $"هسته Aether متوقف شد ({detail}).");
                }
                if (!bridgeReady)
                {
                    EmitLog($"[AETHER] Warning: tunnel still warming up after {deadlineMs / 1000}s; continuing...");
                }
                else
                {
                    EmitLog($"[AETHER] Tunnel ready on 127.0.0.1:{xrayBridgePort}");
                }

                if (addedDynamicAetherExclude)
                {
                    List<string> updatedExcludes;
                    lock (excludeLock) { updatedExcludes = new List<string>(tunExcludeCidrs!); }
                    string updatedJson = SingBoxConfigBuilder.BuildConfigJson(
                        effectiveProfile,
                        settings,
                        xrayBridgePort,
                        updatedExcludes,
                        null,
                        physDns,
                        null,
                        overrideWarpHost,
                        overrideWarpPort,
                        xrayWarpSocksPort: xrayWarpPort,
                        physicalInterfaceName: settings.Mode == ConnectionMode.Tun ? physNic : null);
                    await File.WriteAllTextAsync(ephemeralCfg, updatedJson, Utf8NoBom, ct);
                }
            }
            else if (xrayBridgePort > 0 && !string.IsNullOrEmpty(sudokuBridgeLink))
            {
                var sPsi = new ProcessStartInfo
                {
                    FileName = SudokuExePath,
                    Arguments = $"-link \"{sudokuBridgeLink}\"",
                    WorkingDirectory = Path.GetDirectoryName(SudokuExePath) ?? CoreDir,
                    CreateNoWindow = true,
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    StandardOutputEncoding = Encoding.UTF8,
                    StandardErrorEncoding = Encoding.UTF8
                };
                var sProc = new Process { StartInfo = sPsi };
                sProc.OutputDataReceived += (_, e) => { if (!string.IsNullOrWhiteSpace(e.Data)) EmitLog("[SUDOKU] " + e.Data); };
                sProc.ErrorDataReceived += (_, e) => { if (!string.IsNullOrWhiteSpace(e.Data)) EmitLog("[SUDOKU] " + e.Data); };
                if (!sProc.Start())
                {
                    SecureWipeFile(ephemeralCfg);
                    return (false, "Failed to start Sudoku core.");
                }
                AssignToJob(sProc.Handle);
                sProc.BeginOutputReadLine();
                sProc.BeginErrorReadLine();
                _xrayProcess = sProc;
                var waitStart = Environment.TickCount64;
                bool bridgeReady = false;
                while (!sProc.HasExited && Environment.TickCount64 - waitStart < 3500)
                {
                    ct.ThrowIfCancellationRequested();
                    try
                    {
                        using var tcp = new TcpClient();
                        await tcp.ConnectAsync(IPAddress.Loopback, xrayBridgePort, ct).AsTask().WaitAsync(TimeSpan.FromMilliseconds(220), ct);
                        bridgeReady = true;
                        break;
                    }
                    catch (OperationCanceledException) { throw; }
                    catch
                    {
                        await Task.Delay(90, ct);
                    }
                }
                if (sProc.HasExited)
                {
                    SecureWipeFile(ephemeralCfg);
                    await StopAsync();
                    return (false, $"Sudoku core exited early (code {sProc.ExitCode}).");
                }
                if (!bridgeReady)
                {
                    EmitLog($"[SUDOKU] Warning: local bridge port {xrayBridgePort} not ready after 3.5s");
                }
            }
            else if (xrayBridgePort > 0 && !string.IsNullOrEmpty(ephemeralXrayCfg))
            {
                var xPsi = new ProcessStartInfo
                {
                    FileName = XrayExePath,
                    Arguments = $"run -c \"{ephemeralXrayCfg}\"",
                    WorkingDirectory = Path.GetDirectoryName(XrayExePath) ?? CoreDir,
                    CreateNoWindow = true,
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    StandardOutputEncoding = Encoding.UTF8,
                    StandardErrorEncoding = Encoding.UTF8
                };
                var xProc = new Process { StartInfo = xPsi };
                xProc.OutputDataReceived += (_, e) => { if (!string.IsNullOrWhiteSpace(e.Data)) EmitLog("[XRAY] " + e.Data); };
                xProc.ErrorDataReceived += (_, e) => { if (!string.IsNullOrWhiteSpace(e.Data)) EmitLog("[XRAY] " + e.Data); };
                if (!xProc.Start())
                {
                    SecureWipeFile(ephemeralXrayCfg);
                    SecureWipeFile(ephemeralCfg);
                    return (false, "Failed to start Xray core.");
                }
                AssignToJob(xProc.Handle);
                xProc.BeginOutputReadLine();
                xProc.BeginErrorReadLine();
                _xrayProcess = xProc;
                await Task.Delay(240, ct);
                SecureWipeFile(ephemeralXrayCfg);
                if (xProc.HasExited)
                {
                    SecureWipeFile(ephemeralCfg);
                    await StopAsync();
                    return (false, $"Xray core exited early (code {xProc.ExitCode}).");
                }
            }

            ct.ThrowIfCancellationRequested();

            var psi = new ProcessStartInfo
            {
                FileName = SingBoxExePath,
                Arguments = $"run -c \"{ephemeralCfg}\"",
                WorkingDirectory = CoreDir,
                CreateNoWindow = true,
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                StandardOutputEncoding = Encoding.UTF8,
                StandardErrorEncoding = Encoding.UTF8
            };

            var readyTcs = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
            string lastErrorMsg = "";
            object errLock = new();

            void CaptureLine(string? line)
            {
                if (string.IsNullOrWhiteSpace(line)) return;
                EmitLog(line);
                string clean = RedactAddresses(CleanAnsi(line));
                if (clean.Contains("sing-box started", StringComparison.OrdinalIgnoreCase))
                {
                    readyTcs.TrySetResult(true);
                }
                else if (clean.Contains("FATAL", StringComparison.OrdinalIgnoreCase) ||
                         clean.Contains("ERROR", StringComparison.OrdinalIgnoreCase))
                {
                    lock (errLock) { lastErrorMsg = clean; }
                }
            }

            var proc = new Process { StartInfo = psi, EnableRaisingEvents = true };
            proc.OutputDataReceived += (_, e) => CaptureLine(e.Data);
            proc.ErrorDataReceived += (_, e) => CaptureLine(e.Data);
            proc.Exited += (_, _) =>
            {
                readyTcs.TrySetResult(false);
                if (stopBox.Value || !ReferenceEquals(_process, proc))
                    return;

                int code = 0;
                try { code = proc.ExitCode; } catch { }
                ProcessExited?.Invoke(true, code);
            };

            if (!proc.Start())
            {
                SecureWipeFile(ephemeralCfg);
                await StopAsync(sweepOrphans: useAetherBridge);
                return (false, "Failed to start sing-box process.");
            }

            AssignToJob(proc.Handle);
            proc.BeginOutputReadLine();
            proc.BeginErrorReadLine();
            _process = proc;

            // Wait until sing-box reports "sing-box started" (Wintun adapter + routes ready) or exits
            int waitMs = settings.Mode == ConnectionMode.Tun ? 4500 : 1200;
            try
            {
                await readyTcs.Task.WaitAsync(TimeSpan.FromMilliseconds(waitMs), ct);
            }
            catch (TimeoutException)
            {
                // Process is still running cleanly; proceed
            }

            SecureWipeFile(ephemeralCfg);

            if (proc.HasExited)
            {
                int exitCode = 1;
                try { exitCode = proc.ExitCode; } catch { }
                await StopAsync(sweepOrphans: useAetherBridge);
                string detail;
                lock (errLock) { detail = lastErrorMsg; }
                return (false, string.IsNullOrWhiteSpace(detail)
                    ? $"Core exited immediately (code {exitCode}). Check Diagnostics tab."
                    : detail);
            }

            _ = Task.Run(FlushWindowsDnsCacheSilent);
            LanShareQrService.SyncFirewallRuleIfElevated(settings.LanShareEnabled, settings.MixedPort);
            StartTrafficMonitor(settings.ClashApiPort);
            return (true, "");
        }
        catch (OperationCanceledException)
        {
            SecureWipeFile(ephemeralCfg);
            if (!string.IsNullOrEmpty(ephemeralXrayCfg)) SecureWipeFile(ephemeralXrayCfg);
            await StopAsync(sweepOrphans: useAetherBridge);
            throw;
        }
        catch (Exception ex)
        {
            SecureWipeFile(ephemeralCfg);
            if (!string.IsNullOrEmpty(ephemeralXrayCfg)) SecureWipeFile(ephemeralXrayCfg);
            await StopAsync(sweepOrphans: useAetherBridge);
            return (false, ex.Message);
        }
    }

    private static void FlushWindowsDnsCacheSilent()
    {
        try
        {
            using var p = Process.Start(new ProcessStartInfo
            {
                FileName = "ipconfig.exe",
                Arguments = "/flushdns",
                CreateNoWindow = true,
                UseShellExecute = false
            });
        }
        catch { }
    }

    public static bool IsTunAdapterActive()
    {
        try
        {
            return NetworkInterface.GetAllNetworkInterfaces().Any(ni =>
                ni.OperationalStatus == OperationalStatus.Up &&
                string.Equals(ni.Name, "WindRayTUN", StringComparison.OrdinalIgnoreCase));
        }
        catch
        {
            return false;
        }
    }

    public static (string? InterfaceName, string PhysicalDnsIp) DetectPhysicalNetworkContext()
    {
        try
        {
            var candidates = NetworkInterface.GetAllNetworkInterfaces()
                .Where(ni =>
                    ni.OperationalStatus == OperationalStatus.Up &&
                    ni.NetworkInterfaceType != NetworkInterfaceType.Loopback &&
                    ni.NetworkInterfaceType != NetworkInterfaceType.Tunnel &&
                    !IsVirtualOrTunAdapter(ni))
                .Select(ni =>
                {
                    var props = ni.GetIPProperties();
                    var v4Gw = props.GatewayAddresses
                        .Select(g => g.Address)
                        .FirstOrDefault(a => a.AddressFamily == AddressFamily.InterNetwork && !a.Equals(IPAddress.Any));
                    int ifIndex = int.MaxValue;
                    try { ifIndex = props.GetIPv4Properties()?.Index ?? int.MaxValue; } catch { }

                    var v4Dns = props.DnsAddresses
                        .FirstOrDefault(d =>
                            d.AddressFamily == AddressFamily.InterNetwork &&
                            !IPAddress.IsLoopback(d) &&
                            !d.Equals(IPAddress.Any) &&
                            !d.ToString().StartsWith("172.19.", StringComparison.Ordinal) &&
                            !d.ToString().StartsWith("169.254.", StringComparison.Ordinal));

                    bool hasValidV4 = props.UnicastAddresses.Any(u =>
                        u.Address.AddressFamily == AddressFamily.InterNetwork &&
                        !IPAddress.IsLoopback(u.Address) &&
                        !u.Address.ToString().StartsWith("172.19.", StringComparison.Ordinal) &&
                        !u.Address.ToString().StartsWith("169.254.", StringComparison.Ordinal));

                    return (Adapter: ni, HasGateway: v4Gw != null, HasV4: hasValidV4, Index: ifIndex, DnsIp: v4Dns?.ToString());
                })
                .Where(x => x.HasGateway || x.HasV4)
                .OrderByDescending(x => x.HasGateway)
                .ThenBy(x => x.Index)
                .ToList();

            var best = candidates.FirstOrDefault();
            if (best.Adapter != null)
            {
                return (best.Adapter.Name, best.DnsIp ?? "8.8.8.8");
            }
        }
        catch { }

        return (null, "8.8.8.8");
    }

    internal static bool IsVirtualOrTunAdapter(NetworkInterface ni)
    {
        string n = ni.Name ?? "";
        string d = ni.Description ?? "";
        string[] markers =
        [
            "WindRayTUN", "SeyyedVPN", "Wintun", "sing-tun", "sing-box",
            "TAP-Windows", "OpenVPN", "WireGuard", "Tailscale", "ZeroTier",
            "vEthernet", "WSL", "Hyper-V", "VMware", "VirtualBox", "Loopback"
        ];
        foreach (var m in markers)
        {
            if (n.Contains(m, StringComparison.OrdinalIgnoreCase) ||
                d.Contains(m, StringComparison.OrdinalIgnoreCase))
                return true;
        }
        return false;
    }

    private void CleanupOrphanedAetherHelpers()
    {
        KillAppOwnedProcessesByNames(["aether", "psiphon-tunnel-core", "lyrebird"]);
    }

    private void CleanupOrphanedCoreProcesses()
    {
        KillAppOwnedProcessesByNames(["sing-box", "xray", "aether", "psiphon-tunnel-core", "lyrebird", "sudoku"]);
    }

    private void KillAppOwnedProcessesByNames(string[] names)
    {
        string sbFull = Path.GetFullPath(SingBoxExePath);
        string xrFull = Path.GetFullPath(XrayExePath);
        string appDataCore = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "SeyyedVPN",
            "core");

        foreach (string pName in names)
        {
            try
            {
                foreach (var p in Process.GetProcessesByName(pName))
                {
                    try
                    {
                        string? exe = p.MainModule?.FileName;
                        if (!string.IsNullOrEmpty(exe) &&
                            (exe.Equals(sbFull, StringComparison.OrdinalIgnoreCase) ||
                             exe.Equals(xrFull, StringComparison.OrdinalIgnoreCase) ||
                             exe.StartsWith(CoreDir, StringComparison.OrdinalIgnoreCase) ||
                             exe.StartsWith(appDataCore, StringComparison.OrdinalIgnoreCase)))
                        {
                            p.Kill(entireProcessTree: true);
                            p.WaitForExit(900);
                        }
                    }
                    catch { }
                    finally { p.Dispose(); }
                }
            }
            catch { }
        }
    }

    public async Task StopAsync(bool sweepOrphans = false)
    {
        if (_activeStopBox != null)
            _activeStopBox.Value = true;

        var tCts = _trafficCts;
        _trafficCts = null;
        if (tCts != null)
        {
            try { await tCts.CancelAsync(); } catch { }
            tCts.Dispose();
        }

        var proc = _process;
        _process = null;
        var xProc = _xrayProcess;
        _xrayProcess = null;
        var wsBridge = _sshWsBridge;
        _sshWsBridge = null;

        bool hadAny = proc != null || xProc != null || wsBridge != null || sweepOrphans;
        if (!hadAny)
            return;

        await Task.Run(async () =>
        {
            try { wsBridge?.Dispose(); } catch { }

            bool hadRunningCore = false;
            bool wasAether = false;

            if (proc != null)
            {
                try
                {
                    if (!proc.HasExited)
                    {
                        hadRunningCore = true;
                        proc.Kill(entireProcessTree: true);
                        await proc.WaitForExitAsync().WaitAsync(TimeSpan.FromMilliseconds(1500));
                    }
                }
                catch { }
                finally { proc.Dispose(); }
            }

            if (xProc != null)
            {
                try
                {
                    try
                    {
                        wasAether = xProc.StartInfo?.FileName?.EndsWith("aether.exe", StringComparison.OrdinalIgnoreCase) == true;
                    }
                    catch { }

                    if (!xProc.HasExited)
                    {
                        xProc.Kill(entireProcessTree: true);
                        await xProc.WaitForExitAsync().WaitAsync(TimeSpan.FromMilliseconds(1500));
                    }
                }
                catch { }
                finally { xProc.Dispose(); }
            }

            if (sweepOrphans)
            {
                CleanupOrphanedCoreProcesses();
            }
            else if (wasAether)
            {
                // Ensure psiphon-tunnel-core.exe releases its BoltDB file lock immediately
                CleanupOrphanedAetherHelpers();
            }

            if (hadRunningCore)
            {
                // Give Windows Wintun kernel driver a brief moment to release WindRayTUN before hot-restarting
                for (int i = 0; i < 12 && IsTunAdapterActive(); i++)
                {
                    await Task.Delay(45);
                }
            }
        });
    }

    public void StopSync()
    {
        if (_activeStopBox != null)
            _activeStopBox.Value = true;
        try { _trafficCts?.Cancel(); } catch { }

        var proc = _process;
        _process = null;
        if (proc != null)
        {
            try { if (!proc.HasExited) proc.Kill(entireProcessTree: true); }
            catch { }
            finally { proc.Dispose(); }
        }

        var xProc = _xrayProcess;
        _xrayProcess = null;
        if (xProc != null)
        {
            try { if (!xProc.HasExited) xProc.Kill(entireProcessTree: true); }
            catch { }
            finally { xProc.Dispose(); }
        }

        var wsBridge = _sshWsBridge;
        _sshWsBridge = null;
        try { wsBridge?.Dispose(); } catch { }
    }

    private async Task<(bool Ok, string Output)> ValidateConfigAsync(string cfgPath, CancellationToken ct = default)
    {
        try
        {
            var psi = new ProcessStartInfo
            {
                FileName = SingBoxExePath,
                Arguments = $"check -c \"{cfgPath}\"",
                WorkingDirectory = CoreDir,
                CreateNoWindow = true,
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                StandardErrorEncoding = Encoding.UTF8,
                StandardOutputEncoding = Encoding.UTF8
            };
            using var proc = Process.Start(psi);
            if (proc == null) return (false, "Could not run config check.");
            using var reg = ct.Register(() => { try { if (!proc.HasExited) proc.Kill(entireProcessTree: true); } catch { } });
            var stdErrTask = proc.StandardError.ReadToEndAsync(ct);
            var stdOutTask = proc.StandardOutput.ReadToEndAsync(ct);
            await proc.WaitForExitAsync(ct);
            string stdErr = await stdErrTask;
            string stdOut = await stdOutTask;

            string combined = RedactAddresses(CleanAnsi($"{stdOut} {stdErr}".Trim()));
            return (proc.ExitCode == 0, combined);
        }
        catch (OperationCanceledException)
        {
            throw;
        }
        catch (Exception ex)
        {
            return (false, ex.Message);
        }
    }

    private static void SecureWipeFile(string path)
    {
        try
        {
            if (File.Exists(path))
            {
                long len = new FileInfo(path).Length;
                if (len > 0 && len < 1024 * 1024)
                    File.WriteAllBytes(path, new byte[len]);
                File.Delete(path);
            }
        }
        catch { }
    }

    private void StartTrafficMonitor(int clashPort)
    {
        _trafficCts = new CancellationTokenSource();
        var ct = _trafficCts.Token;
        TunProcessMonitorService.OnCoreRestartedKeepSessionTotals();

        _ = Task.Run(async () =>
        {
            while (!ct.IsCancellationRequested)
            {
                await TunProcessMonitorService.PollClashConnectionsAsync(clashPort, ct);
                try { await Task.Delay(1800, ct); } catch { break; }
            }
        }, ct);

        _ = Task.Run(async () =>
        {
            string url = $"http://127.0.0.1:{clashPort}/traffic";
            while (!ct.IsCancellationRequested)
            {
                try
                {
                    using var req = new HttpRequestMessage(HttpMethod.Get, url);
                    using var resp = await LocalHttp.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct);
                    resp.EnsureSuccessStatusCode();

                    await using var stream = await resp.Content.ReadAsStreamAsync(ct);
                    using var reader = new StreamReader(stream, Encoding.UTF8);

                    while (!ct.IsCancellationRequested)
                    {
                        string? line = await reader.ReadLineAsync(ct);
                        if (line == null) break;
                        if (string.IsNullOrWhiteSpace(line)) continue;

                        using var doc = JsonDocument.Parse(line);
                        long up = doc.RootElement.TryGetProperty("up", out var u) ? u.GetInt64() : 0;
                        long down = doc.RootElement.TryGetProperty("down", out var d) ? d.GetInt64() : 0;
                        TrafficUpdated?.Invoke(up, down);
                    }
                }
                catch
                {
                    if (ct.IsCancellationRequested) break;
                    try { await Task.Delay(1000, ct); } catch { break; }
                }
            }
        }, ct);
    }

    private void EmitLog(string raw)
    {
        string cleaned = RedactAddresses(CleanAnsi(raw));
        if (!string.IsNullOrWhiteSpace(cleaned))
            LogReceived?.Invoke(cleaned);
    }

    private static string CleanAnsi(string text)
        => string.IsNullOrEmpty(text) ? "" : AnsiRegex.Replace(text, "");

    private static string RedactAddresses(string text)
    {
        if (string.IsNullOrEmpty(text)) return "";
        // Mask non-local IPv4 addresses and domain:port endpoints so server endpoints cannot be extracted from logs
        return IpPortRedactRegex().Replace(text, m =>
        {
            string v = m.Value;
            return v.StartsWith("127.0.0.1") || v.StartsWith("172.19.") ? v : "[LOCKED-NODE]";
        });
    }

    [GeneratedRegex(@"\b(?:(?:25[0-5]|2[0-4]\d|[01]?\d\d?)\.){3}(?:25[0-5]|2[0-4]\d|[01]?\d\d?)(?::\d+)?\b|[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}:\d+")]
    private static partial Regex IpPortRedactRegex();

    private static bool IsLocalPortAvailable(int port)
    {
        try
        {
            var listener = new System.Net.Sockets.TcpListener(System.Net.IPAddress.Loopback, port);
            listener.Start();
            listener.Stop();
            return true;
        }
        catch
        {
            return false;
        }
    }

    private static int FindFreeLocalPort(int preferredStart, int exclude = -1)
    {
        for (int p = preferredStart; p < preferredStart + 100; p++)
        {
            if (p != exclude && IsLocalPortAvailable(p))
                return p;
        }

        var listener = new System.Net.Sockets.TcpListener(System.Net.IPAddress.Loopback, 0);
        listener.Start();
        int freePort = ((System.Net.IPEndPoint)listener.LocalEndpoint).Port;
        listener.Stop();
        return freePort;
    }

    [GeneratedRegex(@"\x1B\[[0-9;]*[a-zA-Z]")]
    private static partial Regex MyAnsiRegex();

    #region Windows Job Object (Auto-kill child process on parent exit/crash)

    private void InitializeJobObject()
    {
        try
        {
            _jobHandle = CreateJobObject(IntPtr.Zero, null);
            if (_jobHandle == IntPtr.Zero) return;

            var info = new JOBOBJECT_EXTENDED_LIMIT_INFORMATION
            {
                BasicLimitInformation = new JOBOBJECT_BASIC_LIMIT_INFORMATION
                {
                    LimitFlags = 0x2000 // JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
                }
            };

            int length = Marshal.SizeOf(typeof(JOBOBJECT_EXTENDED_LIMIT_INFORMATION));
            IntPtr ptr = Marshal.AllocHGlobal(length);
            try
            {
                Marshal.StructureToPtr(info, ptr, false);
                SetInformationJobObject(_jobHandle, 9, ptr, (uint)length);
            }
            finally
            {
                Marshal.FreeHGlobal(ptr);
            }
        }
        catch
        {
            // Non-fatal fallback
        }
    }

    private void AssignToJob(IntPtr processHandle)
    {
        if (_jobHandle != IntPtr.Zero && processHandle != IntPtr.Zero)
        {
            try { AssignProcessToJobObject(_jobHandle, processHandle); } catch { }
        }
    }

    public void Dispose()
    {
        StopSync();
        if (_jobHandle != IntPtr.Zero)
        {
            CloseHandle(_jobHandle);
            _jobHandle = IntPtr.Zero;
        }
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
    private static extern IntPtr CreateJobObject(IntPtr lpJobAttributes, string? lpName);

    [DllImport("kernel32.dll")]
    private static extern bool SetInformationJobObject(IntPtr hJob, int JobObjectInfoClass, IntPtr lpJobObjectInfo, uint cbJobObjectInfoLength);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool AssignProcessToJobObject(IntPtr job, IntPtr process);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool CloseHandle(IntPtr hObject);

    [StructLayout(LayoutKind.Sequential)]
    private struct JOBOBJECT_BASIC_LIMIT_INFORMATION
    {
        public long PerProcessUserTimeLimit;
        public long PerJobUserTimeLimit;
        public uint LimitFlags;
        public UIntPtr MinimumWorkingSetSize;
        public UIntPtr MaximumWorkingSetSize;
        public uint ActiveProcessLimit;
        public UIntPtr Affinity;
        public uint PriorityClass;
        public uint SchedulingClass;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct IO_COUNTERS
    {
        public ulong ReadOperationCount;
        public ulong WriteOperationCount;
        public ulong OtherOperationCount;
        public ulong ReadTransferCount;
        public ulong WriteTransferCount;
        public ulong OtherTransferCount;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct JOBOBJECT_EXTENDED_LIMIT_INFORMATION
    {
        public JOBOBJECT_BASIC_LIMIT_INFORMATION BasicLimitInformation;
        public IO_COUNTERS IoInfo;
        public UIntPtr ProcessMemoryLimit;
        public UIntPtr JobMemoryLimit;
        public UIntPtr PeakProcessMemoryUsed;
        public UIntPtr PeakJobMemoryUsed;
    }

    public static string ClassifyCoreFailureMessage(string rawError, string profileName, bool isFa, ConnectionMode mode)
    {
        string err = (rawError ?? "").Trim();
        string low = err.ToLowerInvariant();

        if (low.Contains("access is denied") || low.Contains("virus") || low.Contains("win32exception") || low.Contains("رد شد") || low.Contains("یافت نشد"))
        {
            return isFa
                ? "✕ اجرای هسته اتصال مسدود شد؛ لطفاً آنتی‌ویروس / ویندوز دیفندر یا تداخل برنامه دیگر را بررسی کنید."
                : "✕ Core execution was blocked by Antivirus / Windows Defender or missing binary.";
        }
        if (low.Contains("wintun") || low.Contains("tun") || low.Contains("adapter") || low.Contains("interface") || low.Contains("route"))
        {
            return isFa
                ? "✕ اختلال در کارت شبکه مجازی TUN (احتمال فعال بودن فیلترشکن یا هسته دیگر)؛ اپ VPN دیگر را ببندید یا حالت پروکسی سیستم را انتخاب کنید."
                : "✕ TUN adapter conflict with another VPN client; close other VPNs or switch to System Proxy mode.";
        }
        if (low.Contains("bind") || low.Contains("only one usage") || low.Contains("address already in use") || low.Contains("port"))
        {
            return isFa
                ? "✕ تداخل پورت شبکه با یک هسته یا فیلترشکن دیگر؛ لطفاً فیلترشکن‌های باز دیگر را ببندید."
                : "✕ Local port conflict with another running VPN core; please close other VPN clients.";
        }
        if (low.Contains("timeout") || low.Contains("timed out") || low.Contains("مهلت") || low.Contains("پاسخ نداد"))
        {
            return isFa
                ? $"✕ سرور «{profileName}» در مهلت مقرر پاسخ نداد؛ سرور دیگری را امتحان کنید."
                : $"✕ Server '{profileName}' timed out during handshake; try another server.";
        }
        if (!string.IsNullOrWhiteSpace(err) && err.Length <= 110 && isFa && err.Any(c => c >= 0x0600 && c <= 0x06FF))
        {
            return err.StartsWith("✕") ? err : $"✕ {err}";
        }
        return isFa
            ? $"✕ خطا در راه‌اندازی هسته یا اتصال به «{profileName}»"
            : $"✕ Core startup or connection failed for '{profileName}'";
    }

    #endregion
}
