using System.Collections.Concurrent;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.Sockets;
using System.Text;
using WindRay.Models;

namespace WindRay.Services;

public static class PingService
{
    private static readonly PingReferenceSelector PingReferences = new();
    private const string CfDownUrl = "https://speed.cloudflare.com/__down?bytes=16000000";
    private const string CfUpUrl = "https://speed.cloudflare.com/__up";

    private static readonly UTF8Encoding Utf8NoBom = new(false);

    /// <summary>
    /// Measures TRUE end-to-end V2Ray protocol latency (Real Delay HTTP 204) for all servers concurrently
    /// using official Xray 26 (supporting VLESS Post-Quantum mlkem768x25519plus, TCP HTTP obfuscation,
    /// Reality pqv/mldsa65Verify, XHTTP, WS, gRPC) + sing-box for Hysteria2/TUIC.
    /// </summary>
    public static async Task PingAllAsync(
        IEnumerable<ServerProfile> profilesEnum,
        int maxConcurrency = 8,
        CancellationToken ct = default)
    {
        var profiles = profilesEnum.ToList();
        if (profiles.Count == 0) return;

        foreach (var p in profiles)
            p.LatencyMs = -2; // "..." testing state

        var aetherList = profiles.Where(p => p.Protocol.Equals("aether", StringComparison.OrdinalIgnoreCase)).ToList();
        var sudokuList = profiles.Where(p => p.Protocol.Equals("sudoku", StringComparison.OrdinalIgnoreCase)).ToList();
        var xrayList = profiles.Where(p =>
            !p.Protocol.Equals("sudoku", StringComparison.OrdinalIgnoreCase) &&
            !p.Protocol.Equals("aether", StringComparison.OrdinalIgnoreCase) &&
            XrayWinConfigBuilder.IsXrayProtocol(p)).ToList();
        var sbList = profiles.Where(p =>
            !p.Protocol.Equals("sudoku", StringComparison.OrdinalIgnoreCase) &&
            !p.Protocol.Equals("aether", StringComparison.OrdinalIgnoreCase) &&
            !XrayWinConfigBuilder.IsXrayProtocol(p)).ToList();

        var jobs = new List<Task>(4);
        if (aetherList.Count > 0)
            jobs.Add(PingAetherBatchAsync(aetherList, maxConcurrency, ct));
        if (sudokuList.Count > 0)
            jobs.Add(PingSudokuBatchAsync(sudokuList, maxConcurrency, ct));
        if (xrayList.Count > 0)
            jobs.Add(PingXrayBatchAsync(xrayList, maxConcurrency, ct));
        if (sbList.Count > 0)
            jobs.Add(PingSingBoxBatchAsync(sbList, maxConcurrency, ct));

        await Task.WhenAll(jobs);
    }

    private static async Task PingAetherBatchAsync(
        List<ServerProfile> profiles,
        int maxConcurrency,
        CancellationToken ct)
    {
        using var sem = new SemaphoreSlim(Math.Max(1, Math.Min(6, maxConcurrency)));
        var tasks = profiles.Select(async p =>
        {
            await sem.WaitAsync(ct);
            try
            {
                string host = string.IsNullOrWhiteSpace(p.Address) ? "162.159.198.1" : p.Address.Trim().Trim('[', ']');
                int tcpProbePort = p.Port is 80 or 443 or 2053 or 2083 or 2087 or 2096 or 8443 ? p.Port : 443;
                var sw = Stopwatch.StartNew();
                using var tcp = new TcpClient();
                await tcp.ConnectAsync(host, tcpProbePort, ct).AsTask().WaitAsync(TimeSpan.FromMilliseconds(2600), ct);
                sw.Stop();
                p.LatencyMs = Math.Max(1, (int)sw.ElapsedMilliseconds);
            }
            catch
            {
                try
                {
                    var sw2 = Stopwatch.StartNew();
                    using var tcp2 = new TcpClient();
                    await tcp2.ConnectAsync("162.159.198.2", 443, ct).AsTask().WaitAsync(TimeSpan.FromMilliseconds(2200), ct);
                    sw2.Stop();
                    p.LatencyMs = Math.Max(1, (int)sw2.ElapsedMilliseconds);
                }
                catch
                {
                    p.LatencyMs = 0;
                }
            }
            finally
            {
                sem.Release();
            }
        });
        await Task.WhenAll(tasks);
    }

    private static async Task PingSudokuBatchAsync(
        List<ServerProfile> profiles,
        int maxConcurrency,
        CancellationToken ct)
    {
        string sudokuExe = StorageService.ResolveAndEnsureSudokuBinary();
        if (string.IsNullOrWhiteSpace(sudokuExe) || !File.Exists(sudokuExe))
        {
            foreach (var p in profiles) p.LatencyMs = 0;
            return;
        }

        string network = InternetProviderService.PhysicalNetworkKey();
        using var sem = new SemaphoreSlim(Math.Max(1, Math.Min(4, maxConcurrency)));
        var tasks = profiles.Select(async p =>
        {
            await sem.WaitAsync(ct);
            int port = AllocateFreeLoopbackPort();
            Process? proc = null;
            try
            {
                string uri = V2RayLinkParser.BuildSudokuLinkWithPort(p.UuidOrPassword, port);
                proc = Process.Start(new ProcessStartInfo
                {
                    FileName = sudokuExe,
                    Arguments = $"-link \"{uri}\"",
                    WorkingDirectory = Path.GetDirectoryName(sudokuExe) ?? "",
                    CreateNoWindow = true,
                    UseShellExecute = false,
                    RedirectStandardError = false,
                    RedirectStandardOutput = false
                });
                if (proc == null)
                {
                    p.LatencyMs = 0;
                    return;
                }
                await WaitPortReadyAsync(port, proc, ct);
                if (proc.HasExited)
                {
                    p.LatencyMs = 0;
                    return;
                }
                p.LatencyMs = await MeasureHttp204ViaLocalProxyAsync(port, 5600, ct, network);
            }
            catch
            {
                p.LatencyMs = 0;
            }
            finally
            {
                if (proc != null)
                {
                    try { if (!proc.HasExited) proc.Kill(entireProcessTree: true); } catch { }
                    proc.Dispose();
                }
                sem.Release();
            }
        });
        await Task.WhenAll(tasks);
    }

    public static async Task<int> PingServerAsync(ServerProfile profile, int timeoutMs = 5200, CancellationToken ct = default)
    {
        await PingAllAsync([profile], 1, ct);
        return profile.LatencyMs;
    }

    private static async Task PingXrayBatchAsync(
        List<ServerProfile> profiles,
        int maxConcurrency,
        CancellationToken ct)
    {
        string? xrayExe = LocateXrayBinary();
        if (string.IsNullOrWhiteSpace(xrayExe) || !File.Exists(xrayExe))
        {
            // Fallback to sing-box if xray binary is somehow unavailable
            await PingSingBoxBatchAsync(profiles, maxConcurrency, ct);
            return;
        }

        var items = profiles
            .Select(p => (Profile: p, Port: AllocateFreeLoopbackPort()))
            .ToList();

        string tmpCfg = Path.Combine(Path.GetTempPath(), $"~svpn_xrd_{Guid.NewGuid():N}.json");
        Process? proc = null;

        try
        {
            string? physNic = CoreProcessService.IsTunAdapterActive()
                ? CoreProcessService.DetectPhysicalNetworkContext().InterfaceName
                : null;
            string cfgJson = XrayWinConfigBuilder.BuildBatchPingConfig(items, physNic);
            await File.WriteAllTextAsync(tmpCfg, cfgJson, Utf8NoBom, ct);

            proc = Process.Start(new ProcessStartInfo
            {
                FileName = xrayExe,
                Arguments = $"run -c \"{tmpCfg}\"",
                WorkingDirectory = Path.GetDirectoryName(xrayExe) ?? "",
                CreateNoWindow = true,
                UseShellExecute = false,
                RedirectStandardError = false,
                RedirectStandardOutput = false
            });

            if (proc == null)
            {
                foreach (var p in profiles) p.LatencyMs = 0;
                return;
            }

            await WaitPortReadyAsync(items[0].Port, proc, ct);
            SecureWipeTempFile(tmpCfg);

            if (proc.HasExited)
            {
                await PingXrayIndividualFallbackAsync(profiles, xrayExe, maxConcurrency, ct);
                return;
            }

            // Stream each server's ping immediately as soon as it completes (never block working servers behind dead IPv6 timeouts!)
            string network = InternetProviderService.PhysicalNetworkKey();
            using var sem = new SemaphoreSlim(Math.Max(1, Math.Min(6, maxConcurrency)));
            await Task.WhenAll(items.Select(async item =>
            {
                await sem.WaitAsync(ct);
                try
                {
                    using var session = await OpenWarmHttp204SessionAsync(item.Profile, item.Port, 3800, ct, network);
                    if (session != null)
                    {
                        item.Profile.LatencyMs = await MeasureRttOnWarmSessionAsync(session, ct);
                    }
                    else
                    {
                        item.Profile.LatencyMs = 0;
                    }
                }
                catch
                {
                    item.Profile.LatencyMs = 0;
                }
                finally
                {
                    sem.Release();
                }
            }));
            foreach (var item in items.Where(i => i.Profile.LatencyMs == -2))
                item.Profile.LatencyMs = 0;
        }
        catch
        {
            foreach (var p in profiles.Where(x => x.LatencyMs == -2))
                p.LatencyMs = 0;
        }
        finally
        {
            SecureWipeTempFile(tmpCfg);
            if (proc != null)
            {
                try { if (!proc.HasExited) proc.Kill(entireProcessTree: true); } catch { }
                proc.Dispose();
            }
        }
    }

    private static async Task PingXrayIndividualFallbackAsync(
        List<ServerProfile> profiles,
        string xrayExe,
        int maxConcurrency,
        CancellationToken ct)
    {
        using var sem = new SemaphoreSlim(Math.Min(4, Math.Max(1, maxConcurrency)));
        string? physNic = CoreProcessService.IsTunAdapterActive()
            ? CoreProcessService.DetectPhysicalNetworkContext().InterfaceName
            : null;

        var tasks = profiles.Select(async p =>
        {
            await sem.WaitAsync(ct);
            int port = AllocateFreeLoopbackPort();
            string tmp = Path.Combine(Path.GetTempPath(), $"~svpn_xs_{Guid.NewGuid():N}.json");
            Process? singleProc = null;
            try
            {
                string cfg = XrayWinConfigBuilder.BuildBatchPingConfig([(p, port)], physNic);
                await File.WriteAllTextAsync(tmp, cfg, Utf8NoBom, ct);
                singleProc = Process.Start(new ProcessStartInfo
                {
                    FileName = xrayExe,
                    Arguments = $"run -c \"{tmp}\"",
                    WorkingDirectory = Path.GetDirectoryName(xrayExe) ?? "",
                    CreateNoWindow = true,
                    UseShellExecute = false
                });
                if (singleProc == null) { p.LatencyMs = 0; return; }
                await WaitPortReadyAsync(port, singleProc, ct);
                SecureWipeTempFile(tmp);
                if (singleProc.HasExited) { p.LatencyMs = 0; return; }

                int ms = await MeasureHttp204ViaLocalProxyAsync(port, 5600, ct);
                p.LatencyMs = ms > 0 ? ms : 0;
            }
            catch
            {
                p.LatencyMs = 0;
            }
            finally
            {
                SecureWipeTempFile(tmp);
                if (singleProc != null)
                {
                    try { if (!singleProc.HasExited) singleProc.Kill(entireProcessTree: true); } catch { }
                    singleProc.Dispose();
                }
                sem.Release();
            }
        });

        await Task.WhenAll(tasks);
    }

    private sealed class WarmHttp204Session(ServerProfile profile, HttpClient client, string reference, int warmMs) : IDisposable
    {
        public ServerProfile Profile { get; } = profile;
        public HttpClient Client { get; } = client;
        public string Reference { get; } = reference;
        public int WarmMs { get; } = warmMs;
        private int _disposed;

        public void Dispose()
        {
            if (Interlocked.Exchange(ref _disposed, 1) == 0)
            {
                Client.Dispose();
            }
        }
    }

    private static Task<WarmHttp204Session?> OpenWarmHttp204SessionAsync(
        ServerProfile profile, int proxyPort, int timeoutMs, CancellationToken ct, string? network = null) =>
        PingReferences.FindAsync(network ?? InternetProviderService.PhysicalNetworkKey(), timeoutMs,
            (url, budget, token) => TryWarmReferenceAsync(profile, proxyPort, url, budget, token), ct);

    private static async Task<WarmHttp204Session?> TryWarmReferenceAsync(
        ServerProfile profile, int proxyPort, string reference, int budget, CancellationToken ct)
    {
        var client = new HttpClient(new SocketsHttpHandler
        {
            Proxy = new WebProxy($"http://127.0.0.1:{proxyPort}"),
            UseProxy = true,
            AllowAutoRedirect = false,
            PooledConnectionLifetime = TimeSpan.FromSeconds(30),
            AutomaticDecompression = DecompressionMethods.None
        });
        bool keepClient = false;
        try
        {
            var sw = Stopwatch.StartNew();
            using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            cts.CancelAfter(budget);
            using var response = await client.GetAsync(reference, HttpCompletionOption.ResponseHeadersRead, cts.Token);
            if (response.StatusCode != HttpStatusCode.NoContent)
                return null;

            keepClient = true;
            return new WarmHttp204Session(profile, client, reference, Math.Max(1, (int)sw.ElapsedMilliseconds));
        }
        catch (HttpRequestException) { return null; }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested) { return null; }
        finally
        {
            if (!keepClient)
                client.Dispose();
        }
    }

    private static async Task<List<int>> SampleWarmReferenceAsync(
        WarmHttp204Session session, int sampleCount, CancellationToken ct)
    {
        var samples = new List<int>(sampleCount);
        for (int sample = 0; sample < sampleCount; sample++)
        {
            ct.ThrowIfCancellationRequested();
            try
            {
                using var sampleCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                sampleCts.CancelAfter(2600);
                var sw = Stopwatch.StartNew();
                using var response = await session.Client.GetAsync(
                    session.Reference, HttpCompletionOption.ResponseHeadersRead, sampleCts.Token);
                if (response.StatusCode != HttpStatusCode.NoContent)
                    break;
                samples.Add(Math.Max(1, (int)sw.ElapsedMilliseconds));
            }
            catch (HttpRequestException) { break; }
            catch (OperationCanceledException) when (!ct.IsCancellationRequested) { break; }
        }
        return samples;
    }

    private static async Task<int> MeasureRttOnWarmSessionAsync(WarmHttp204Session session, CancellationToken ct)
    {
        var samples = await SampleWarmReferenceAsync(session, 3, ct);
        return samples.Count == 0 ? session.WarmMs : samples.Min();
    }

    private static async Task<int> MeasureHttp204ViaLocalProxyAsync(
        int proxyPort, int timeoutMs, CancellationToken ct, string? network = null)
    {
        using var session = await OpenWarmHttp204SessionAsync(new ServerProfile(), proxyPort, timeoutMs, ct, network);
        return session is null ? 0 : await MeasureRttOnWarmSessionAsync(session, ct);
    }

    private static async Task PingSingBoxBatchAsync(
        List<ServerProfile> profiles,
        int maxConcurrency,
        CancellationToken ct)
    {
        if (profiles.Count == 0) return;

        string? singBoxExe = LocateSingBoxBinary();
        if (string.IsNullOrWhiteSpace(singBoxExe) || !File.Exists(singBoxExe))
        {
            foreach (var p in profiles) p.LatencyMs = 0;
            return;
        }

        var wsBridges = new List<SshWsBridge>();
        var items = new List<(ServerProfile Profile, int Port)>(profiles.Count);
        var cfgItems = new List<(ServerProfile Profile, int Port)>(profiles.Count);
        foreach (var profile in profiles)
        {
            int port = AllocateFreeLoopbackPort();
            items.Add((profile, port));
            if (profile.Protocol.Equals("ssh", StringComparison.OrdinalIgnoreCase) &&
                (profile.Network.Equals("ws", StringComparison.OrdinalIgnoreCase) ||
                 profile.Network.Equals("wss", StringComparison.OrdinalIgnoreCase)))
            {
                var br = new SshWsBridge(
                    profile.Address,
                    profile.Port,
                    profile.Network.Equals("wss", StringComparison.OrdinalIgnoreCase),
                    profile.Path,
                    profile.Sni,
                    profile.AllowInsecure);
                wsBridges.Add(br);
                var clone = profile.CloneForSilentProbe();
                clone.Address = "127.0.0.1";
                clone.Port = br.LocalPort;
                cfgItems.Add((clone, port));
            }
            else
            {
                cfgItems.Add((profile, port));
            }
        }
        string tmpCfg = Path.Combine(Path.GetTempPath(), $"~svpn_rd_{Guid.NewGuid():N}.tmp");
        Process? proc = null;

        try
        {
            string cfgJson = SingBoxConfigBuilder.BuildBatchDelayTestConfig(cfgItems);
            await File.WriteAllTextAsync(tmpCfg, cfgJson, Utf8NoBom, ct);

            proc = Process.Start(new ProcessStartInfo
            {
                FileName = singBoxExe,
                Arguments = $"run -c \"{tmpCfg}\"",
                WorkingDirectory = Path.GetDirectoryName(singBoxExe) ?? "",
                CreateNoWindow = true,
                UseShellExecute = false,
                RedirectStandardError = false,
                RedirectStandardOutput = false
            });

            if (proc == null)
            {
                foreach (var p in profiles) p.LatencyMs = 0;
                return;
            }

            await WaitPortReadyAsync(items[0].Port, proc, ct);
            SecureWipeTempFile(tmpCfg);

            if (proc.HasExited)
            {
                await FallbackIndividualSingBoxDelayAsync(profiles, singBoxExe, maxConcurrency, ct);
                return;
            }

            string network = InternetProviderService.PhysicalNetworkKey();
            using var sem = new SemaphoreSlim(Math.Max(1, Math.Min(6, maxConcurrency)));

            var tasks = items.Select(async item =>
            {
                await sem.WaitAsync(ct);
                try
                {
                    item.Profile.LatencyMs = await MeasureHttp204ViaLocalProxyAsync(item.Port, 5600, ct, network);
                }
                finally
                {
                    sem.Release();
                }
            });

            await Task.WhenAll(tasks);
        }
        catch
        {
            foreach (var p in profiles.Where(x => x.LatencyMs == -2))
                p.LatencyMs = 0;
        }
        finally
        {
            SecureWipeTempFile(tmpCfg);
            if (proc != null)
            {
                try { if (!proc.HasExited) proc.Kill(entireProcessTree: true); } catch { }
                proc.Dispose();
            }
            foreach (var br in wsBridges)
            {
                try { br.Dispose(); } catch { }
            }
        }
    }

    private static async Task FallbackIndividualSingBoxDelayAsync(
        List<ServerProfile> profiles,
        string singBoxExe,
        int maxConcurrency,
        CancellationToken ct)
    {
        using var sem = new SemaphoreSlim(Math.Min(4, Math.Max(1, maxConcurrency)));
        string network = InternetProviderService.PhysicalNetworkKey();

        var tasks = profiles.Select(async p =>
        {
            await sem.WaitAsync(ct);
            int port = AllocateFreeLoopbackPort();
            string tmp = Path.Combine(Path.GetTempPath(), $"~svpn_s_{Guid.NewGuid():N}.tmp");
            Process? singleProc = null;
            try
            {
                string cfg = SingBoxConfigBuilder.BuildBatchDelayTestConfig([(p, port)]);
                await File.WriteAllTextAsync(tmp, cfg, Utf8NoBom, ct);
                singleProc = Process.Start(new ProcessStartInfo
                {
                    FileName = singBoxExe,
                    Arguments = $"run -c \"{tmp}\"",
                    CreateNoWindow = true,
                    UseShellExecute = false
                });
                if (singleProc == null) { p.LatencyMs = 0; return; }
                await WaitPortReadyAsync(port, singleProc, ct);
                SecureWipeTempFile(tmp);
                if (singleProc.HasExited) { p.LatencyMs = 0; return; }

                p.LatencyMs = await MeasureHttp204ViaLocalProxyAsync(port, 5600, ct, network);
            }
            catch
            {
                p.LatencyMs = 0;
            }
            finally
            {
                SecureWipeTempFile(tmp);
                if (singleProc != null)
                {
                    try { if (!singleProc.HasExited) singleProc.Kill(entireProcessTree: true); } catch { }
                    singleProc.Dispose();
                }
                sem.Release();
            }
        });

        await Task.WhenAll(tasks);
    }

    private static async Task WaitPortReadyAsync(int port, Process proc, CancellationToken ct)
    {
        for (int attempt = 0; attempt < 20; attempt++)
        {
            if (proc.HasExited) return;
            try
            {
                using var tcp = new TcpClient();
                await tcp.ConnectAsync(IPAddress.Loopback, port, ct);
                return;
            }
            catch
            {
                await Task.Delay(60, ct);
            }
        }
    }

    private static string? LocateXrayBinary()
    {
        string resolved = StorageService.ResolveAndEnsureXrayBinary();
        if (File.Exists(resolved))
            return resolved;

        string baseDir = AppDomain.CurrentDomain.BaseDirectory;
        string[] candidates =
        [
            Path.Combine(baseDir, "core", "xray.exe"),
            Path.GetFullPath(Path.Combine(baseDir, "..", "core", "xray.exe")),
            Path.GetFullPath(Path.Combine(baseDir, "..", "..", "..", "core", "xray.exe"))
        ];
        return candidates.FirstOrDefault(File.Exists);
    }

    private static string? LocateSingBoxBinary()
    {
        string resolved = StorageService.ResolveAndEnsureSingBoxBinary();
        if (File.Exists(resolved))
            return resolved;

        string baseDir = AppDomain.CurrentDomain.BaseDirectory;
        string[] candidates =
        [
            Path.Combine(baseDir, "core", "sing-box.exe"),
            Path.GetFullPath(Path.Combine(baseDir, "..", "core", "sing-box.exe")),
            Path.GetFullPath(Path.Combine(baseDir, "..", "..", "..", "core", "sing-box.exe"))
        ];
        return candidates.FirstOrDefault(File.Exists);
    }

    private static int AllocateFreeLoopbackPort()
    {
        var listener = new TcpListener(IPAddress.Loopback, 0);
        listener.Start();
        int port = ((IPEndPoint)listener.LocalEndpoint).Port;
        listener.Stop();
        return port;
    }

    private static void SecureWipeTempFile(string path)
    {
        try
        {
            if (File.Exists(path))
            {
                long len = new FileInfo(path).Length;
                if (len > 0 && len < 2 * 1024 * 1024)
                    File.WriteAllBytes(path, new byte[len]);
                File.Delete(path);
            }
        }
        catch { }
    }

    /// <summary>
    /// Ultra-lightweight (<400 bytes) active tunnel HTTP 204 health & 1-RTT latency probe.
    /// </summary>
    public static async Task<int> MeasureTunnelDelayViaProxyAsync(int mixedPort, CancellationToken ct = default)
    {
        using var session = await OpenWarmHttp204SessionAsync(new ServerProfile(), mixedPort, 5500, ct);
        if (session is null)
            return 0;
        var samples = await SampleWarmReferenceAsync(session, 2, ct);
        return samples.Count == 0 ? session.WarmMs : samples.Min();
    }

    /// <summary>
    /// Verifies end-to-end tunnel latency via active local mixed proxy port and fetches the public exit IP.
    /// </summary>
    public static async Task<(bool Alive, int DelayMs, string PublicIp)> VerifyTunnelAndGetIpAsync(int mixedPort, CancellationToken ct = default)
    {
        try
        {
            using var session = await OpenWarmHttp204SessionAsync(new ServerProfile(), mixedPort, 6000, ct);
            if (session is null)
                return (false, 0, "");
            var samples = await SampleWarmReferenceAsync(session, 2, ct);
            int delay = samples.Count == 0 ? session.WarmMs : samples.Min();
            using var ipCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            ipCts.CancelAfter(5000);

            string ip = "";
            try
            {
                string trace = await session.Client.GetStringAsync("https://1.1.1.1/cdn-cgi/trace", ipCts.Token);
                foreach (var line in trace.Split('\n'))
                {
                    if (line.StartsWith("ip=", StringComparison.OrdinalIgnoreCase))
                    {
                        ip = line[3..].Trim();
                        break;
                    }
                }
            }
            catch
            {
                try { ip = (await session.Client.GetStringAsync("https://api.ipify.org", ipCts.Token)).Trim(); } catch { }
            }

            return (true, delay, ip);
        }
        catch
        {
            return (false, 0, "");
        }
    }

    public sealed record DirectIpIspResult(string Ip, string IspId = "", string IspNameFa = "", string IspNameEn = "");

    private static readonly HttpClient DirectMyIpHttp = BackendApiClient.CreateResilientHttpClient(TimeSpan.FromSeconds(4.5), useProxy: false);

    public static async Task<DirectIpIspResult> FetchDirectIpAndIspAsync(CancellationToken cancellationToken = default)
    {
        // 1) Try SeyyedVPN direct edge (api.itcenter.blog) first — bypasses system proxy & carrier DNS poisoning,
        //    and works reliably in Iran even when 1.1.1.1 is filtered!
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, $"{BackendApiClient.ApiBaseUrl}/api/v1/client/my-ip");
            using var resp = await DirectMyIpHttp.SendAsync(req, cancellationToken);
            if (resp.IsSuccessStatusCode)
            {
                string raw = await resp.Content.ReadAsStringAsync(cancellationToken);
                using var doc = System.Text.Json.JsonDocument.Parse(raw);
                var root = doc.RootElement;
                string ipStr = root.TryGetProperty("ip", out var ipEl) ? (ipEl.GetString() ?? "").Trim() : "";
                if (IPAddress.TryParse(ipStr, out var addr))
                {
                    string ispId = root.TryGetProperty("isp_id", out var ispEl) ? (ispEl.GetString() ?? "").Trim() : "";
                    string fa = root.TryGetProperty("isp_name_fa", out var faEl) ? (faEl.GetString() ?? "").Trim() : "";
                    string en = root.TryGetProperty("isp_name_en", out var enEl) ? (enEl.GetString() ?? "").Trim() : "";
                    return new DirectIpIspResult(addr.ToString(), ispId, fa, en);
                }
            }
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested) { throw; }
        catch { }

        // 2) Fallback public trace endpoints
        using var handler = new HttpClientHandler { UseProxy = false, AllowAutoRedirect = false };
        using var client = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(4.5) };
        string[] traceUrls = ["https://1.1.1.1/cdn-cgi/trace", "https://one.one.one.one/cdn-cgi/trace", "https://api.ipify.org"];
        foreach (string traceUrl in traceUrls)
        {
            cancellationToken.ThrowIfCancellationRequested();
            try
            {
                string body = await client.GetStringAsync(traceUrl, cancellationToken);
                if (traceUrl.Contains("cdn-cgi/trace", StringComparison.OrdinalIgnoreCase))
                {
                    foreach (var line in body.Split('\n'))
                    {
                        if (line.StartsWith("ip=", StringComparison.OrdinalIgnoreCase) &&
                            IPAddress.TryParse(line[3..].Trim(), out var address))
                            return new DirectIpIspResult(address.ToString());
                    }
                }
                else if (IPAddress.TryParse(body.Trim(), out var ipAddr))
                {
                    return new DirectIpIspResult(ipAddr.ToString());
                }
            }
            catch (HttpRequestException) { }
            catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested) { }
        }

        return new DirectIpIspResult("Unknown IP");
    }

    public static async Task<string> FetchDirectPublicIpAsync(CancellationToken cancellationToken = default) =>
        (await FetchDirectIpAndIspAsync(cancellationToken)).Ip;

    /// <summary>
    /// Ookla-style 3-phase real-world tunnel Speed Test:
    /// 1) Ping & Jitter (keep-alive HTTP 204 RTT sampling)
    /// 2) Download (Cloudflare Anycast Edge with warm-up byte discard + backend fallback)
    /// 3) Upload (Server-acknowledged micro-batches so local proxy RAM buffering NEVER inflates speed!)
    /// </summary>
    public static async Task<(double DownMBps, double UpMBps)> RunSpeedTestAsync(
        ServerProfile profile,
        int activeMixedPort,
        Action<string, double, double>? onProgress = null,
        CancellationToken ct = default,
        bool fastBatchMode = false)
    {
        int proxyPort = activeMixedPort;
        Process? tempProc = null;
        string tmpCfg = "";

        try
        {
            if (proxyPort <= 0)
            {
                proxyPort = AllocateFreeLoopbackPort();
                tmpCfg = Path.Combine(Path.GetTempPath(), $"~svpn_spd_{Guid.NewGuid():N}.json");

                if (XrayWinConfigBuilder.IsXrayProtocol(profile))
                {
                    string? xrayExe = LocateXrayBinary();
                    if (string.IsNullOrWhiteSpace(xrayExe) || !File.Exists(xrayExe))
                        return (0, 0);

                    string? physNic = CoreProcessService.IsTunAdapterActive()
                        ? CoreProcessService.DetectPhysicalNetworkContext().InterfaceName
                        : null;
                    string cfgJson = XrayWinConfigBuilder.BuildSingleBridgeConfig(
                        profile,
                        proxyPort,
                        socksWithUdp: false,
                        outboundInterfaceName: physNic);
                    await File.WriteAllTextAsync(tmpCfg, cfgJson, Utf8NoBom, ct);

                    tempProc = Process.Start(new ProcessStartInfo
                    {
                        FileName = xrayExe,
                        Arguments = $"run -c \"{tmpCfg}\"",
                        WorkingDirectory = Path.GetDirectoryName(xrayExe) ?? "",
                        CreateNoWindow = true,
                        UseShellExecute = false
                    });
                }
                else
                {
                    string? sbExe = LocateSingBoxBinary();
                    if (string.IsNullOrWhiteSpace(sbExe) || !File.Exists(sbExe))
                        return (0, 0);

                    int clashPort = AllocateFreeLoopbackPort();
                    var tempSettings = new AppSettings
                    {
                        Mode = ConnectionMode.SystemProxy,
                        MixedPort = proxyPort,
                        ClashApiPort = clashPort
                    };
                    string cfgJson = SingBoxConfigBuilder.BuildConfigJson(profile, tempSettings);
                    await File.WriteAllTextAsync(tmpCfg, cfgJson, Utf8NoBom, ct);

                    tempProc = Process.Start(new ProcessStartInfo
                    {
                        FileName = sbExe,
                        Arguments = $"run -c \"{tmpCfg}\"",
                        WorkingDirectory = Path.GetDirectoryName(sbExe) ?? "",
                        CreateNoWindow = true,
                        UseShellExecute = false
                    });
                }

                if (tempProc == null) return (0, 0);
                await WaitPortReadyAsync(proxyPort, tempProc, ct);
                SecureWipeTempFile(tmpCfg);
                if (tempProc.HasExited) return (0, 0);
            }

            var handler = new SocketsHttpHandler
            {
                Proxy = new WebProxy($"http://127.0.0.1:{proxyPort}"),
                UseProxy = true,
                AutomaticDecompression = DecompressionMethods.None,
                PooledConnectionLifetime = TimeSpan.FromMinutes(2),
                ConnectTimeout = TimeSpan.FromSeconds(6)
            };
            using var client = new HttpClient(handler)
            {
                Timeout = TimeSpan.FromSeconds(20)
            };
            client.DefaultRequestHeaders.AcceptEncoding.Add(new StringWithQualityHeaderValue("identity"));
            client.DefaultRequestHeaders.UserAgent.ParseAdd("Mozilla/5.0 (Windows NT 10.0; Win64; x64) SeyyedVPN/2.5");

            // =========================================================================
            // PHASE 1: REAL PING & JITTER (Warm-up + keep-alive HTTP 204 RTT samples)
            // =========================================================================
            onProgress?.Invoke("ping", 0, 0);
            if (!(fastBatchMode && profile.LatencyMs > 0))
            {
                using var pingSession = await OpenWarmHttp204SessionAsync(profile, proxyPort, fastBatchMode ? 3600 : 6000, ct);
                if (pingSession is null)
                {
                    profile.LatencyMs = 0;
                    return (0, 0);
                }
                int warmMs = pingSession.WarmMs;
                var rttSamples = await SampleWarmReferenceAsync(pingSession, fastBatchMode ? 2 : 3, ct);
                pingSession.Dispose();

                if (rttSamples.Count >= 2)
                {
                    var sorted = rttSamples.OrderBy(x => x).ToList();
                    profile.LatencyMs = sorted[sorted.Count / 2];
                    double sumDiff = 0;
                    for (int i = 1; i < rttSamples.Count; i++)
                        sumDiff += Math.Abs(rttSamples[i] - rttSamples[i - 1]);
                    profile.JitterMs = Math.Max(1, (int)Math.Round(sumDiff / (rttSamples.Count - 1)));
                }
                else if (rttSamples.Count == 1)
                {
                    profile.LatencyMs = rttSamples[0];
                    profile.JitterMs = Math.Max(1, Math.Abs(warmMs - rttSamples[0]) / 3);
                }
                else
                {
                    profile.LatencyMs = warmMs;
                    profile.JitterMs = 1;
                }
            }

            onProgress?.Invoke("ping", 0, 0);
            ct.ThrowIfCancellationRequested();

            // =========================================================================
            // PHASE 2: REAL DOWNLOAD SPEED (Cloudflare Anycast Edge -> Backend Fallback)
            // =========================================================================
            double downMBps = 0;
            onProgress?.Invoke("down", 0, 0);

            int dlTargetBytes = fastBatchMode ? 3145728 : 8000000;
            int dlWindowMs = fastBatchMode ? 1800 : 2800;
            double dlHdrSec = fastBatchMode ? 3.2 : 4.2;
            double dlBodySec = fastBatchMode ? 2.6 : 3.6;

            string[] downEndpoints =
            [
                fastBatchMode ? $"https://speed.cloudflare.com/__down?bytes={dlTargetBytes}" : CfDownUrl,
                $"{BackendApiClient.ApiBaseUrl}/api/v1/speedtest/down?bytes_count={dlTargetBytes}"
            ];

            foreach (string dlUrl in downEndpoints)
            {
                ct.ThrowIfCancellationRequested();
                try
                {
                    using var hdrCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                    hdrCts.CancelAfter(TimeSpan.FromSeconds(dlHdrSec));

                    var swTotal = Stopwatch.StartNew();
                    using var resp = await client.GetAsync(dlUrl, HttpCompletionOption.ResponseHeadersRead, hdrCts.Token);
                    if (!resp.IsSuccessStatusCode) continue;

                    using var bodyCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                    bodyCts.CancelAfter(TimeSpan.FromSeconds(dlBodySec));

                    await using var stream = await resp.Content.ReadAsStreamAsync(bodyCts.Token);
                    byte[] buf = new byte[32768];
                    long warmDiscardBytes = fastBatchMode ? 16384 : 49152;
                    long warmRead = 0;
                    long measuredBytes = 0;
                    Stopwatch? swDl = null;
                    long lastUiMs = 0;

                    try
                    {
                        while (true)
                        {
                            int r = await stream.ReadAsync(buf, bodyCts.Token);
                            if (r <= 0) break;

                            if (warmRead < warmDiscardBytes)
                            {
                                warmRead += r;
                                if (warmRead >= warmDiscardBytes)
                                {
                                    measuredBytes = warmRead - warmDiscardBytes;
                                    swDl = Stopwatch.StartNew();
                                }
                                continue;
                            }

                            measuredBytes += r;
                            if (swDl != null && swDl.ElapsedMilliseconds >= 160)
                            {
                                downMBps = (measuredBytes / (1024.0 * 1024.0)) / swDl.Elapsed.TotalSeconds;
                                if (swDl.ElapsedMilliseconds - lastUiMs >= 130)
                                {
                                    lastUiMs = swDl.ElapsedMilliseconds;
                                    onProgress?.Invoke("down", downMBps, 0);
                                }
                                if (swDl.ElapsedMilliseconds >= dlWindowMs)
                                    break;
                            }
                        }
                    }
                    catch (OperationCanceledException) when (!ct.IsCancellationRequested)
                    {
                        // Window cap reached cleanly
                    }

                    if (swDl != null && swDl.ElapsedMilliseconds >= 120 && measuredBytes > 0)
                    {
                        downMBps = (measuredBytes / (1024.0 * 1024.0)) / swDl.Elapsed.TotalSeconds;
                    }
                    else if (warmRead > 0 && swTotal.Elapsed.TotalSeconds > 0.1)
                    {
                        downMBps = (warmRead / (1024.0 * 1024.0)) / swTotal.Elapsed.TotalSeconds;
                    }

                    if (downMBps > 0.01)
                    {
                        onProgress?.Invoke("down", downMBps, 0);
                        break;
                    }
                }
                catch (OperationCanceledException) when (ct.IsCancellationRequested)
                {
                    throw;
                }
                catch
                {
                    // Try fallback endpoint
                }
            }

            ct.ThrowIfCancellationRequested();

            // =========================================================================
            // PHASE 3: REAL SERVER-ACKNOWLEDGED UPLOAD SPEED (Zero local buffer inflation!)
            // =========================================================================
            double upMBps = 0;
            onProgress?.Invoke("up", downMBps, 0);

            byte[] randomPool = new byte[262144]; // 256 KB reusable random buffer
            Random.Shared.NextBytes(randomPool);

            string? workingUpUrl = null;
            string[] upEndpoints =
            [
                CfUpUrl,
                $"{BackendApiClient.ApiBaseUrl}/api/v1/speedtest/up"
            ];

            // Warm-up 16 KB POST to establish connection and pick working endpoint
            double upProbeSec = fastBatchMode ? 2.4 : 4.0;
            int upWindowMs = fastBatchMode ? 1450 : 2400;
            foreach (string candidateUrl in upEndpoints)
            {
                ct.ThrowIfCancellationRequested();
                try
                {
                    using var probeCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                    probeCts.CancelAfter(TimeSpan.FromSeconds(upProbeSec));
                    using var warmContent = new ByteArrayContent(randomPool, 0, 16384);
                    warmContent.Headers.ContentType = new MediaTypeHeaderValue("application/octet-stream");
                    using var warmUpResp = await client.PostAsync(candidateUrl, warmContent, probeCts.Token);
                    if (warmUpResp.IsSuccessStatusCode)
                    {
                        workingUpUrl = candidateUrl;
                        break;
                    }
                }
                catch (OperationCanceledException) when (ct.IsCancellationRequested)
                {
                    throw;
                }
                catch { }
            }

            if (workingUpUrl != null)
            {
                long ackedBytes = 0;
                var swUp = Stopwatch.StartNew();

                while (swUp.ElapsedMilliseconds < upWindowMs)
                {
                    ct.ThrowIfCancellationRequested();

                    int chunkSize = upMBps >= 3.0 ? 262144 : (upMBps >= 1.0 ? 131072 : 65536);
                    double remainSec = Math.Max(1.2, (upWindowMs / 1000.0 + 1.0) - swUp.Elapsed.TotalSeconds);

                    try
                    {
                        using var reqCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                        reqCts.CancelAfter(TimeSpan.FromSeconds(remainSec));

                        using var body = new ByteArrayContent(randomPool, 0, chunkSize);
                        body.Headers.ContentType = new MediaTypeHeaderValue("application/octet-stream");

                        using var upResp = await client.PostAsync(workingUpUrl, body, reqCts.Token);
                        if (!upResp.IsSuccessStatusCode)
                            break;

                        // Drain tiny response body so connection stays pooled cleanly
                        _ = await upResp.Content.ReadAsByteArrayAsync(reqCts.Token);

                        ackedBytes += chunkSize;
                        double elapsedSec = Math.Max(0.15, swUp.Elapsed.TotalSeconds);
                        upMBps = (ackedBytes / (1024.0 * 1024.0)) / elapsedSec;
                        onProgress?.Invoke("up", downMBps, upMBps);
                    }
                    catch (OperationCanceledException) when (!ct.IsCancellationRequested)
                    {
                        break;
                    }
                    catch (OperationCanceledException)
                    {
                        throw;
                    }
                    catch
                    {
                        break;
                    }
                }
            }

            profile.DownMBps = Math.Round(downMBps, 2);
            profile.UpMBps = Math.Round(upMBps, 2);
            onProgress?.Invoke("done", profile.DownMBps, profile.UpMBps);
            return (profile.DownMBps, profile.UpMBps);
        }
        catch (OperationCanceledException)
        {
            throw;
        }
        catch
        {
            return (0, 0);
        }
        finally
        {
            if (!string.IsNullOrEmpty(tmpCfg)) SecureWipeTempFile(tmpCfg);
            if (tempProc != null)
            {
                try { if (!tempProc.HasExited) tempProc.Kill(entireProcessTree: true); } catch { }
                tempProc.Dispose();
            }
        }
    }

    // =========================================================================
    // SMART AUTO-BEST (PING + SPEED) SCORING & NON-INTRUSIVE BACKGROUND PROBES
    // =========================================================================

    public static double CalculateSmartScore(int latencyMs, int jitterMs, double downMBps, double upMBps)
    {
        if (latencyMs <= 0) return 0.0;
        double pingScore = 100.0 * (180.0 / (180.0 + latencyMs));
        if (jitterMs > 0)
            pingScore -= Math.Min(10.0, jitterMs * 0.08);
        double effSpeed = Math.Max(0.0, downMBps) + 0.35 * Math.Max(0.0, upMBps);
        double speedScore = Math.Min(160.0, effSpeed * 22.0);
        return Math.Max(1.0, pingScore + speedScore);
    }

    public static async Task<Dictionary<string, int>> ProbeBatchPingSilentAsync(
        IReadOnlyList<ServerProfile> profiles,
        CancellationToken ct = default)
    {
        var result = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);
        if (profiles.Count == 0) return result;

        var clones = profiles.Select(p => p.CloneForSilentProbe()).ToList();
        await PingAllAsync(clones, 8, ct);
        foreach (var c in clones)
            result[c.Id] = c.LatencyMs;
        return result;
    }

    public static async Task<(int LatencyMs, double DownMBps)> ProbeQuickBurstSpeedAndPingAsync(
        ServerProfile profile,
        int reusableActiveProxyPort = 0,
        int maxBurstMs = 1450,
        int maxBytes = 819200,
        CancellationToken ct = default)
    {
        int proxyPort = reusableActiveProxyPort;
        Process? tempProc = null;
        string tmpCfg = "";

        try
        {
            if (proxyPort <= 0)
            {
                proxyPort = AllocateFreeLoopbackPort();
                tmpCfg = Path.Combine(Path.GetTempPath(), $"~svpn_qsp_{Guid.NewGuid():N}.json");

                string? physNic = CoreProcessService.IsTunAdapterActive()
                    ? CoreProcessService.DetectPhysicalNetworkContext().InterfaceName
                    : null;

                if (XrayWinConfigBuilder.IsXrayProtocol(profile))
                {
                    string? xrayExe = LocateXrayBinary();
                    if (string.IsNullOrWhiteSpace(xrayExe) || !File.Exists(xrayExe))
                        return (0, 0);

                    string cfgJson = XrayWinConfigBuilder.BuildSingleBridgeConfig(
                        profile,
                        proxyPort,
                        socksWithUdp: false,
                        outboundInterfaceName: physNic);
                    await File.WriteAllTextAsync(tmpCfg, cfgJson, Utf8NoBom, ct);

                    tempProc = Process.Start(new ProcessStartInfo
                    {
                        FileName = xrayExe,
                        Arguments = $"run -c \"{tmpCfg}\"",
                        WorkingDirectory = Path.GetDirectoryName(xrayExe) ?? "",
                        CreateNoWindow = true,
                        UseShellExecute = false
                    });
                }
                else
                {
                    string? sbExe = LocateSingBoxBinary();
                    if (string.IsNullOrWhiteSpace(sbExe) || !File.Exists(sbExe))
                        return (0, 0);

                    var tempSettings = new AppSettings
                    {
                        Mode = ConnectionMode.SystemProxy,
                        MixedPort = proxyPort,
                        ClashApiPort = AllocateFreeLoopbackPort()
                    };
                    string cfgJson = SingBoxConfigBuilder.BuildConfigJson(profile, tempSettings);
                    await File.WriteAllTextAsync(tmpCfg, cfgJson, Utf8NoBom, ct);

                    tempProc = Process.Start(new ProcessStartInfo
                    {
                        FileName = sbExe,
                        Arguments = $"run -c \"{tmpCfg}\"",
                        WorkingDirectory = Path.GetDirectoryName(sbExe) ?? "",
                        CreateNoWindow = true,
                        UseShellExecute = false
                    });
                }

                if (tempProc == null) return (0, 0);
                await WaitPortReadyAsync(proxyPort, tempProc, ct);
                SecureWipeTempFile(tmpCfg);
                if (tempProc.HasExited) return (0, 0);
            }

            var handler = new SocketsHttpHandler
            {
                Proxy = new WebProxy($"http://127.0.0.1:{proxyPort}"),
                UseProxy = true,
                AutomaticDecompression = DecompressionMethods.None,
                PooledConnectionLifetime = TimeSpan.FromSeconds(25),
                ConnectTimeout = TimeSpan.FromSeconds(4.2)
            };
            using var client = new HttpClient(handler)
            {
                Timeout = TimeSpan.FromSeconds(8)
            };
            client.DefaultRequestHeaders.AcceptEncoding.Add(new StringWithQualityHeaderValue("identity"));
            client.DefaultRequestHeaders.UserAgent.ParseAdd("Mozilla/5.0 (Windows NT 10.0; Win64; x64) SeyyedVPN/3.2");

            // 1) Warm-up + 2 quick 1-RTT HTTP 204 latency samples
            using var pingSession = await OpenWarmHttp204SessionAsync(profile, proxyPort, 4600, ct);
            if (pingSession is null)
                return (0, 0);
            var samples = await SampleWarmReferenceAsync(pingSession, 2, ct);
            int bestRtt = samples.Count == 0 ? pingSession.WarmMs : samples.Min();
            pingSession.Dispose();

            // 2) Compact micro-burst download throughput check (low quota usage, ~1.2s max)
            double downMBps = 0;
            string[] burstUrls =
            [
                $"https://speed.cloudflare.com/__down?bytes={maxBytes}",
                $"{BackendApiClient.ApiBaseUrl}/api/v1/speedtest/down?bytes_count={maxBytes}"
            ];

            foreach (string u in burstUrls)
            {
                ct.ThrowIfCancellationRequested();
                try
                {
                    using var hdrCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                    hdrCts.CancelAfter(TimeSpan.FromSeconds(3.5));
                    var swTotal = Stopwatch.StartNew();
                    using var resp = await client.GetAsync(u, HttpCompletionOption.ResponseHeadersRead, hdrCts.Token);
                    if (!resp.IsSuccessStatusCode) continue;

                    using var bodyCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                    bodyCts.CancelAfter(TimeSpan.FromMilliseconds(maxBurstMs + 350));
                    await using var stream = await resp.Content.ReadAsStreamAsync(bodyCts.Token);

                    byte[] buf = new byte[16384];
                    const long warmDiscard = 32768; // 32 KB warm-up discard
                    long totalRead = 0;
                    long measured = 0;
                    Stopwatch? swBurst = null;

                    try
                    {
                        while (totalRead < maxBytes)
                        {
                            int r = await stream.ReadAsync(buf, bodyCts.Token);
                            if (r <= 0) break;
                            totalRead += r;

                            if (totalRead > warmDiscard)
                            {
                                if (swBurst == null)
                                {
                                    measured = totalRead - warmDiscard;
                                    swBurst = Stopwatch.StartNew();
                                }
                                else
                                {
                                    measured += r;
                                    if (swBurst.ElapsedMilliseconds >= maxBurstMs)
                                        break;
                                }
                            }
                        }
                    }
                    catch (OperationCanceledException) when (!ct.IsCancellationRequested) { }

                    if (swBurst != null && swBurst.ElapsedMilliseconds >= 80 && measured > 0)
                        downMBps = (measured / (1024.0 * 1024.0)) / swBurst.Elapsed.TotalSeconds;
                    else if (totalRead > 0 && swTotal.Elapsed.TotalSeconds > 0.08)
                        downMBps = (totalRead / (1024.0 * 1024.0)) / swTotal.Elapsed.TotalSeconds;

                    if (downMBps > 0.01)
                        break;
                }
                catch (OperationCanceledException) when (ct.IsCancellationRequested) { throw; }
                catch { }
            }

            return (bestRtt, Math.Round(downMBps, 2));
        }
        catch (OperationCanceledException)
        {
            throw;
        }
        catch
        {
            return (0, 0);
        }
        finally
        {
            if (!string.IsNullOrEmpty(tmpCfg)) SecureWipeTempFile(tmpCfg);
            if (tempProc != null)
            {
                try { if (!tempProc.HasExited) tempProc.Kill(entireProcessTree: true); } catch { }
                tempProc.Dispose();
            }
        }
    }

    public static async Task<ServerProfile?> FindBestSmartServerAsync(
        IReadOnlyList<ServerProfile> allProfiles,
        string? excludeServerId,
        bool silentBackground,
        Action<string>? onProgressText,
        bool isFa,
        CancellationToken ct = default)
    {
        if (allProfiles.Count == 0) return null;

        var candidates = allProfiles
            .Where(p => string.IsNullOrEmpty(excludeServerId) || p.Id != excludeServerId)
            .ToList();
        if (candidates.Count == 0)
            candidates = allProfiles.ToList();

        onProgressText?.Invoke(isFa ? "⚡ سنجش پینگ لینک‌ها..." : "⚡ Scanning link latencies...");

        var pingMap = await ProbeBatchPingSilentAsync(candidates, ct);

        // If excluding failed server left 0 reachable candidates, retry across all profiles
        if (pingMap.Values.All(ms => ms <= 0) && !string.IsNullOrEmpty(excludeServerId) && allProfiles.Count > candidates.Count)
        {
            candidates = allProfiles.ToList();
            pingMap = await ProbeBatchPingSilentAsync(candidates, ct);
        }

        if (!silentBackground)
        {
            System.Windows.Application.Current?.Dispatcher?.Invoke(() =>
            {
                foreach (var p in candidates)
                {
                    if (pingMap.TryGetValue(p.Id, out int ms))
                        p.LatencyMs = ms;
                }
            });
        }

        var topLive = candidates
            .Where(p => pingMap.TryGetValue(p.Id, out int ms) && ms > 0)
            .OrderBy(p => pingMap[p.Id])
            .Take(3)
            .ToList();

        if (topLive.Count == 0)
            return null;

        ServerProfile? bestServer = null;
        double bestScore = -1.0;

        for (int i = 0; i < topLive.Count; i++)
        {
            ct.ThrowIfCancellationRequested();
            var srv = topLive[i];
            onProgressText?.Invoke(isFa
                ? $"🚀 تست سرعت سریع [{i + 1}/{topLive.Count}]: {srv.Name}..."
                : $"🚀 Quick speed check [{i + 1}/{topLive.Count}]: {srv.Name}...");

            var (rtt, dl) = await ProbeQuickBurstSpeedAndPingAsync(
                srv,
                reusableActiveProxyPort: 0,
                maxBurstMs: silentBackground ? 1150 : 1400,
                maxBytes: silentBackground ? 589824 : 851968,
                ct: ct);

            int effectiveMs = rtt > 0 ? rtt : pingMap[srv.Id];
            if (effectiveMs <= 0) continue;

            if (System.Windows.Application.Current?.Dispatcher is { } disp)
            {
                disp.Invoke(() =>
                {
                    srv.LatencyMs = effectiveMs;
                    if (dl > 0.01) srv.DownMBps = dl;
                });
            }
            else
            {
                srv.LatencyMs = effectiveMs;
                if (dl > 0.01) srv.DownMBps = dl;
            }

            double score = CalculateSmartScore(effectiveMs, srv.JitterMs, dl, srv.UpMBps);
            if (score > bestScore)
            {
                bestScore = score;
                bestServer = srv;
            }
        }

        return bestServer ?? topLive.FirstOrDefault();
    }
}
