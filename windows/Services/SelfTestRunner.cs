using System.Diagnostics;
using System.IO;
using System.Text;
using WindRay.Models;

namespace WindRay.Services;

public static class SelfTestRunner
{
    public static int Run()
    {
        var logPath = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "selftest_report.txt");
        var sb = new StringBuilder();

        try
        {
            string vmessJson = """{"v":"2","ps":"🇳🇱 Netherlands WS","add":"nl1.example.com","port":"443","id":"550e8400-e29b-41d4-a716-446655440000","aid":"0","scy":"auto","net":"ws","type":"none","host":"cdn.example.com","path":"/v2?ed=2048","tls":"tls","sni":"cdn.example.com","alpn":"h2,http/1.1","fp":"chrome"}""";
            string vmessB64 = Convert.ToBase64String(Encoding.UTF8.GetBytes(vmessJson));
            string ssUserB64 = Convert.ToBase64String(Encoding.UTF8.GetBytes("aes-256-gcm:MySecretPass123"));

            string sampleBatch = string.Join("\n",
            [
                "vless://550e8400-e29b-41d4-a716-446655440000@185.220.101.10:443?encryption=none&flow=xtls-rprx-vision&security=reality&sni=www.microsoft.com&fp=chrome&pbk=m6fX2d3R1pL9kQ7wV5zX8cN4bM2vK0jH6gF3dS1aP8o&sid=0123abcd&type=tcp#%F0%9F%87%A9%F0%9F%87%AA%20Germany%20Reality%2001",
                $"vmess://{vmessB64}",
                "trojan://TrojanPass99@fi.example.com:443?security=tls&sni=fi.example.com&type=grpc&serviceName=grpc-tun#%F0%9F%87%AB%F0%9F%87%AE%20Finland%20gRPC",
                $"ss://{ssUserB64}@45.12.34.56:8388#Turkey%20Istanbul%20SS",
                "hy2://Hy2AuthToken@us.example.com:443,20000-30000?sni=us.example.com&obfs=salamander&obfs-password=obfs123&insecure=0#%F0%9F%87%BA%F0%9F%87%B8%20USA%20Hysteria2",
                "tuic://550e8400-e29b-41d4-a716-446655440000:TuicSecret@jp.example.com:443?congestion_control=bbr&alpn=h3&sni=jp.example.com#Tokyo%20TUIC",
                "vless://550e8400-e29b-41d4-a716-446655440000@de-pq.example.com:8080?encryption=mlkem768x25519plus.native.0rtt.C5-yxedV8CbdOU9WnN9CCwHwqBE_MNpaGx1jbJWuSB8&security=none&type=tcp&headerType=http&host=cloudflare.com&path=%2F#Germany%20PQ%20Bridge"
            ]);

            var (profiles, _) = V2RayLinkParser.ParseInput(sampleBatch);
            sb.AppendLine($"Parsed profiles: {profiles.Count}/7");
            if (profiles.Count != 7)
            {
                File.WriteAllText(logPath, sb.ToString());
                return 2;
            }

            string coreExe = StorageService.ResolveAndEnsureSingBoxBinary();
            if (!File.Exists(coreExe))
                coreExe = Path.GetFullPath(Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "..", "..", "..", "core", "sing-box.exe"));

            string xrayExe = StorageService.ResolveAndEnsureXrayBinary();
            if (!File.Exists(xrayExe))
                xrayExe = Path.GetFullPath(Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "..", "..", "..", "core", "xray.exe"));

            var (physNic, physDns) = CoreProcessService.DetectPhysicalNetworkContext();
            sb.AppendLine($"Detected physical NIC='{physNic ?? "auto"}', DirectDNS='{physDns}'");

            var utf8NoBom = new UTF8Encoding(false);
            foreach (var p in profiles)
            {
                bool needsBridge = XrayWinConfigBuilder.NeedsXrayBridge(p);
                sb.AppendLine($"- [{p.CountryCode}] {p.Name} | {p.Protocol} | {p.TransportSummary} | XrayBridge={needsBridge}");

                if (XrayWinConfigBuilder.IsXrayProtocol(p) && File.Exists(xrayExe))
                {
                    string xCfg = XrayWinConfigBuilder.BuildSingleBridgeConfig(
                        p,
                        19080,
                        socksWithUdp: true,
                        outboundInterfaceName: physNic,
                        preResolvedServerIp: "1.2.3.4");
                    string tmpX = Path.Combine(Path.GetTempPath(), $"windray_xtest_{Guid.NewGuid():N}.json");
                    File.WriteAllText(tmpX, xCfg, utf8NoBom);
                    using var xProc = Process.Start(new ProcessStartInfo
                    {
                        FileName = xrayExe,
                        Arguments = $"run -test -c \"{tmpX}\"",
                        CreateNoWindow = true,
                        UseShellExecute = false,
                        RedirectStandardError = true,
                        RedirectStandardOutput = true
                    })!;
                    string xErr = xProc.StandardError.ReadToEnd() + xProc.StandardOutput.ReadToEnd();
                    xProc.WaitForExit();
                    File.Delete(tmpX);
                    if (xProc.ExitCode != 0)
                    {
                        sb.AppendLine($"FAILED xray test for {p.Name}: {xErr}");
                        File.WriteAllText(logPath, sb.ToString());
                        return 4;
                    }
                }

                foreach (var mode in new[] { ConnectionMode.SystemProxy, ConnectionMode.Tun })
                {
                    var settings = new AppSettings { Mode = mode };
                    int bridgePort = needsBridge ? 19080 : 0;
                    string cfg = SingBoxConfigBuilder.BuildConfigJson(
                        p,
                        settings,
                        bridgePort,
                        mode == ConnectionMode.Tun ? ["1.2.3.4/32"] : null,
                        mode == ConnectionMode.Tun ? "1.2.3.4" : null,
                        mode == ConnectionMode.Tun ? physDns : null);
                    string tmpCfg = Path.Combine(Path.GetTempPath(), $"windray_test_{Guid.NewGuid():N}.json");
                    File.WriteAllText(tmpCfg, cfg, utf8NoBom);

                    var psi = new ProcessStartInfo
                    {
                        FileName = coreExe,
                        Arguments = $"check -c \"{tmpCfg}\"",
                        CreateNoWindow = true,
                        UseShellExecute = false,
                        RedirectStandardError = true,
                        RedirectStandardOutput = true
                    };
                    using var proc = Process.Start(psi)!;
                    string err = proc.StandardError.ReadToEnd();
                    proc.WaitForExit();
                    File.Delete(tmpCfg);

                    if (proc.ExitCode != 0)
                    {
                        sb.AppendLine($"FAILED sing-box check for {p.Name} ({mode}): {err}");
                        File.WriteAllText(logPath, sb.ToString());
                        return 3;
                    }
                }
            }

            sb.AppendLine("ALL 14 CONFIG CHECKS PASSED WITH EXIT CODE 0!");
            File.WriteAllText(logPath, sb.ToString());
            return 0;
        }
        catch (Exception ex)
        {
            sb.AppendLine("EXCEPTION: " + ex);
            File.WriteAllText(logPath, sb.ToString());
            return 1;
        }
    }

    public static int RenderUiPreview(string outputPngPath, string viewMode = "dashboard")
    {
        try
        {
            var win = new MainWindow();
            win.LoadPreviewSampleForScreenshot(false, viewMode);
            win.Show();
            win.UpdateLayout();

            // Pump dispatcher briefly so layout and bindings settle
            win.Dispatcher.Invoke(() => { }, System.Windows.Threading.DispatcherPriority.ContextIdle);

            int w = (int)Math.Ceiling(win.ActualWidth > 0 ? win.ActualWidth : win.Width);
            int h = (int)Math.Ceiling(win.ActualHeight > 0 ? win.ActualHeight : win.Height);

            var rtb = new System.Windows.Media.Imaging.RenderTargetBitmap(
                w, h, 96, 96, System.Windows.Media.PixelFormats.Pbgra32);
            rtb.Render(win);

            var encoder = new System.Windows.Media.Imaging.PngBitmapEncoder();
            encoder.Frames.Add(System.Windows.Media.Imaging.BitmapFrame.Create(rtb));

            Directory.CreateDirectory(Path.GetDirectoryName(outputPngPath)!);
            using (var fs = File.Create(outputPngPath))
            {
                encoder.Save(fs);
            }

            win.ForceCleanDisposeForTest();
            return 0;
        }
        catch (Exception ex)
        {
            File.WriteAllText(outputPngPath + ".err.txt", ex.ToString());
            return 1;
        }
    }

    public static int VerifyExistingDataProfiles()
    {
        return Task.Run(async () =>
        {
            var outPath = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "verifydata_report.txt");
            var sb = new StringBuilder();
            try
            {
                var storage = new StorageService();
                var settings = storage.LoadSettings();
                var vault = storage.LoadVault();

                List<ServerProfile> profiles = vault.AccountProfiles;
                if (!string.IsNullOrWhiteSpace(vault.SessionToken))
                {
                    try
                    {
                        var api = new BackendApiClient();
                        var sync = await api.SyncSessionAsync(vault.SessionToken, settings.DeviceId);
                        profiles = BackendApiClient.DecryptAndParseLockedServers(
                            sync.EncryptedPayload,
                            !string.IsNullOrWhiteSpace(sync.SessionToken) ? sync.SessionToken : vault.SessionToken,
                            settings.DeviceId,
                            "SeyyedVPN");
                        vault.AccountProfiles = profiles;
                        storage.SaveVault(vault);
                    }
                    catch (Exception syncEx)
                    {
                        sb.AppendLine($"(Sync skipped: {syncEx.Message}, using cached vault profiles: {profiles.Count})");
                    }
                }
                if (profiles.Count == 0)
                {
                    // Also check installed edition data dir %LOCALAPPDATA%\SeyyedVPN\data
                    string instMarker = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "installed.mode");
                    bool hadMarker = File.Exists(instMarker);
                    if (!hadMarker)
                    {
                        File.WriteAllText(instMarker, "temp");
                        try
                        {
                            var instStorage = new StorageService();
                            var instSettings = instStorage.LoadSettings();
                            var instVault = instStorage.LoadVault();
                            if (!string.IsNullOrWhiteSpace(instVault.SessionToken))
                            {
                                try
                                {
                                    var api = new BackendApiClient();
                                    var sync = await api.SyncSessionAsync(instVault.SessionToken, instSettings.DeviceId);
                                    profiles = BackendApiClient.DecryptAndParseLockedServers(
                                        sync.EncryptedPayload,
                                        !string.IsNullOrWhiteSpace(sync.SessionToken) ? sync.SessionToken : instVault.SessionToken,
                                        instSettings.DeviceId,
                                        "SeyyedVPN");
                                    instVault.AccountProfiles = profiles;
                                    instStorage.SaveVault(instVault);
                                }
                                catch
                                {
                                    profiles = instVault.AccountProfiles;
                                }
                            }
                            else
                            {
                                profiles = instVault.AccountProfiles;
                            }
                        }
                        finally
                        {
                            File.Delete(instMarker);
                        }
                    }
                }

                CountryDetector.ApplyCleanCountryNames(profiles, "fa");
                string xExe = StorageService.ResolveAndEnsureXrayBinary();
                sb.AppendLine($"XrayExe: {xExe} (exists={File.Exists(xExe)})");
                if (File.Exists(xExe) && profiles.Count > 0)
                {
                    var testItems = profiles.Select((p, idx) => (p, 32100 + idx)).ToList();
                    string batchJson = XrayWinConfigBuilder.BuildBatchPingConfig(testItems);
                    string tmpB = Path.Combine(Path.GetTempPath(), $"~diag_batch_{Guid.NewGuid():N}.json");
                    await File.WriteAllTextAsync(tmpB, batchJson, new UTF8Encoding(false));
                    using var tp = Process.Start(new ProcessStartInfo
                    {
                        FileName = xExe,
                        Arguments = $"run -test -c \"{tmpB}\"",
                        CreateNoWindow = true,
                        UseShellExecute = false,
                        RedirectStandardError = true,
                        RedirectStandardOutput = true
                    })!;
                    string tOut = await tp.StandardOutput.ReadToEndAsync() + await tp.StandardError.ReadToEndAsync();
                    await tp.WaitForExitAsync();
                    File.Delete(tmpB);
                    sb.AppendLine($"BatchTest exit={tp.ExitCode}: {tOut.Trim()}");
                }
                await PingService.PingAllAsync(profiles);

                foreach (var p in profiles)
                {
                    bool hasPq = !string.IsNullOrWhiteSpace(p.Method) && p.Method.StartsWith("mlkem", StringComparison.OrdinalIgnoreCase);
                    sb.AppendLine($"[{p.CountryCode}] {p.Name} | Proto={p.Protocol}/{p.Network}/{p.Security} | PQ={hasPq} | Ping={p.LatencyMs} ms");
                }

                var target = profiles.FirstOrDefault(p => p.CountryCode == "DE" && p.LatencyMs > 0)
                             ?? profiles.FirstOrDefault(p => p.LatencyMs > 0);
                if (target != null)
                {
                    var (dl, ul) = await PingService.RunSpeedTestAsync(target, 0);
                    sb.AppendLine($"SPEEDTEST [{target.Name}]: Ping={target.LatencyMs} ms, Jitter={target.JitterMs} ms, Down={dl:F2} MB/s, Up={ul:F2} MB/s");
                }

                await File.WriteAllTextAsync(outPath, sb.ToString());
                return 0;
            }
            catch (Exception ex)
            {
                sb.AppendLine("ERR: " + ex.Message);
                await File.WriteAllTextAsync(outPath, sb.ToString());
                return 1;
            }
        }).GetAwaiter().GetResult();
    }
}
