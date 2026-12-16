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
        string isolatedTestDir = Path.Combine(Path.GetTempPath(), $"svpn_selftest_{Guid.NewGuid():N}");
        Directory.CreateDirectory(isolatedTestDir);
        StorageService.TestDataDirectoryOverride = isolatedTestDir;

        try
        {
            // Verify RFC 7748 Section 6.1 official Curve25519 X25519 test vector
            byte[] alicePriv = Convert.FromHexString("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a");
            byte[] basePt = new byte[32];
            basePt[0] = 9;
            string alicePubHex = Convert.ToHexString(WarpService.X25519ScalarMult(alicePriv, basePt)).ToLowerInvariant();
            if (alicePubHex != "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a")
            {
                sb.AppendLine($"FAILED RFC 7748 X25519 test vector: got {alicePubHex}");
                File.WriteAllText(logPath, sb.ToString());
                return 5;
            }
            sb.AppendLine("RFC 7748 Curve25519 X25519 test vector PASSED!");

            var (testWarpPriv, testWarpPub) = WarpService.GenerateWireGuardKeyPair();
            var sampleWarpAcc = new WarpAccountInfo
            {
                PrivateKey = testWarpPriv,
                PublicKey = testWarpPub,
                AddressV4 = "172.16.0.2",
                AddressV6 = "2606:4700:110:8a35:df95:b33e:4018:7e16",
                PeerPublicKey = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=",
                EndpointHost = "188.114.98.224",
                EndpointPort = 500,
                Reserved = [12, 34, 56],
                WarpActivated = true
            };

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
                "vless://550e8400-e29b-41d4-a716-446655440000@de-pq.example.com:8080?encryption=mlkem768x25519plus.native.0rtt.C5-yxedV8CbdOU9WnN9CCwHwqBE_MNpaGx1jbJWuSB8&security=none&type=tcp&headerType=http&host=cloudflare.com&path=%2F#Germany%20PQ%20Bridge",
                "aether://162.159.198.1:8443?protocol=masque&scan=balanced&ip=both&transport=h3&psiphon=chain&psiphon_mode=direct&region=ES#Spain%20Aether"
            ]);

            var (profiles, _) = V2RayLinkParser.ParseInput(sampleBatch);
            sb.AppendLine($"Parsed profiles: {profiles.Count}/8");
            if (profiles.Count != 8)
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
                    foreach (var antiDpi in new[] { "none", "oob", "fragA" })
                    {
                        string xCfg = XrayWinConfigBuilder.BuildSingleBridgeConfig(
                            p,
                            19080,
                            socksWithUdp: true,
                            outboundInterfaceName: physNic,
                            preResolvedServerIp: "1.2.3.4",
                            enableTcpOob: antiDpi != "none",
                            antiDpiProfile: antiDpi);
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
                            sb.AppendLine($"FAILED xray test for {p.Name} (antiDpi={antiDpi}): {xErr}");
                            File.WriteAllText(logPath, sb.ToString());
                            return 4;
                        }
                    }

                    string xDualWarpCfg = XrayWinConfigBuilder.BuildDualBridgeWithWarpConfig(
                        p,
                        proxySocksPort: 19080,
                        warpSocksPort: 19081,
                        sampleWarpAcc,
                        outboundInterfaceName: physNic,
                        preResolvedServerIp: "1.2.3.4",
                        enableTcpOob: true,
                        antiDpiProfile: "oob");
                    string tmpXDual = Path.Combine(Path.GetTempPath(), $"windray_xwtest_{Guid.NewGuid():N}.json");
                    File.WriteAllText(tmpXDual, xDualWarpCfg, utf8NoBom);
                    using var xDualProc = Process.Start(new ProcessStartInfo
                    {
                        FileName = xrayExe,
                        Arguments = $"run -test -c \"{tmpXDual}\"",
                        CreateNoWindow = true,
                        UseShellExecute = false,
                        RedirectStandardError = true,
                        RedirectStandardOutput = true
                    })!;
                    string xDualErr = xDualProc.StandardError.ReadToEnd() + xDualProc.StandardOutput.ReadToEnd();
                    xDualProc.WaitForExit();
                    File.Delete(tmpXDual);
                    if (xDualProc.ExitCode != 0)
                    {
                        sb.AppendLine($"FAILED xray dual-WARP test for {p.Name}: {xDualErr}");
                        File.WriteAllText(logPath, sb.ToString());
                        return 4;
                    }
                }

                foreach (var mode in new[] { ConnectionMode.SystemProxy, ConnectionMode.Tun })
                {
                    foreach (var warpMode in new[] { WarpRoutingMode.Off, WarpRoutingMode.Smart, WarpRoutingMode.Full })
                    {
                        var settings = new AppSettings
                        {
                            Mode = mode,
                            WarpMode = warpMode,
                            CustomWarpDomains = "custom.example.org",
                            TunBypassProcesses = mode == ConnectionMode.Tun ? "Spotify.exe,AnyDesk.exe" : ""
                        };
                        bool isAether = p.Protocol.Equals("aether", StringComparison.OrdinalIgnoreCase);
                        bool useXrayDual = !isAether && warpMode != WarpRoutingMode.Off && XrayWinConfigBuilder.IsXrayProtocol(p);
                        int bridgePort = (isAether || needsBridge || useXrayDual) ? 19080 : 0;
                        int warpSocksPort = useXrayDual ? 19081 : 0;
                        string cfg = SingBoxConfigBuilder.BuildConfigJson(
                            p,
                            settings,
                            bridgePort,
                            mode == ConnectionMode.Tun ? ["1.2.3.4/32", "185.143.234.10/32"] : null,
                            (mode == ConnectionMode.Tun && !isAether) ? "1.2.3.4" : null,
                            mode == ConnectionMode.Tun ? physDns : null,
                            (isAether || warpMode == WarpRoutingMode.Off) ? null : sampleWarpAcc,
                            xrayWarpSocksPort: warpSocksPort,
                            physicalInterfaceName: mode == ConnectionMode.Tun ? physNic : null);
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
                            sb.AppendLine($"FAILED sing-box check for {p.Name} ({mode}, WARP={warpMode}): {err}");
                            File.WriteAllText(logPath, sb.ToString());
                            return 3;
                        }
                    }
                }
            }

            sb.AppendLine("ALL 48 CONFIG CHECKS (8 PROTOCOLS x 2 MODES x 3 WARP MODES) PASSED WITH EXIT CODE 0!");

            // Verify v3.5.8 LAN Share (0.0.0.0) + Family Safe & AdBlock Shield sing-box config + ISO/IEC 18004 QR encoder
            {
                var shieldSettings = new AppSettings
                {
                    Mode = ConnectionMode.Tun,
                    WarpMode = WarpRoutingMode.Smart,
                    LanShareEnabled = true,
                    EnforceAdBlock = true,
                    EnforceFamilySafe = true
                };
                string shieldCfg = SingBoxConfigBuilder.BuildConfigJson(
                    profiles[0],
                    shieldSettings,
                    19080,
                    ["1.2.3.4/32"],
                    "1.2.3.4",
                    physDns,
                    sampleWarpAcc,
                    xrayWarpSocksPort: 19081);
                if (!shieldCfg.Contains("\"0.0.0.0\"", StringComparison.Ordinal) ||
                    !shieldCfg.Contains("94.140.14.15", StringComparison.Ordinal))
                {
                    sb.AppendLine("FAILED v3.5.8 LAN Share / Family+AdBlock Shield JSON assertion!");
                    File.WriteAllText(logPath, sb.ToString());
                    return 9;
                }

                string tmpShield = Path.Combine(Path.GetTempPath(), $"windray_shield_{Guid.NewGuid():N}.json");
                File.WriteAllText(tmpShield, shieldCfg, utf8NoBom);
                using var sProc = Process.Start(new ProcessStartInfo
                {
                    FileName = coreExe,
                    Arguments = $"check -c \"{tmpShield}\"",
                    CreateNoWindow = true,
                    UseShellExecute = false,
                    RedirectStandardError = true,
                    RedirectStandardOutput = true
                })!;
                string sErr = sProc.StandardError.ReadToEnd();
                sProc.WaitForExit();
                File.Delete(tmpShield);
                if (sProc.ExitCode != 0)
                {
                    sb.AppendLine($"FAILED sing-box check for v3.5.8 Shield+LanShare config: {sErr}");
                    File.WriteAllText(logPath, sb.ToString());
                    return 9;
                }

                var qr = LanShareQrService.EncodeQrMatrix("http://192.168.1.105:15808");
                if (qr.GetLength(0) != 25 || !qr[17, 8] || !qr[3, 3] || !qr[3, 21] || !qr[21, 3])
                {
                    sb.AppendLine("FAILED v3.5.8 ISO/IEC 18004 QR Code matrix verification!");
                    File.WriteAllText(logPath, sb.ToString());
                    return 10;
                }
                sb.AppendLine("v3.5.8 Family+AdBlock Shield, LAN Share (0.0.0.0) & ISO QR Matrix VERIFIED!");
            }

            var (geositeSrs, geoipSrs) = StorageService.ResolveAndEnsureIranRuleSets();
            var irIntervals = StorageService.LoadIranIpv4Intervals();
            if (string.IsNullOrWhiteSpace(geositeSrs) || !File.Exists(geositeSrs) || new FileInfo(geositeSrs).Length < 200_000 ||
                string.IsNullOrWhiteSpace(geoipSrs) || !File.Exists(geoipSrs) || new FileInfo(geoipSrs).Length < 10_000 ||
                irIntervals.Count < 1500)
            {
                sb.AppendLine($"FAILED Iran rule-set extraction check: geosite={geositeSrs}, geoip={geoipSrs}, v4Intervals={irIntervals.Count}");
                File.WriteAllText(logPath, sb.ToString());
                return 7;
            }
            sb.AppendLine($"Iran Direct Rule-Sets VERIFIED: geosite={new FileInfo(geositeSrs).Length}B, geoip={new FileInfo(geoipSrs).Length}B, v4Intervals={irIntervals.Count}");

            var uiWin = new MainWindow();
            uiWin.Show();
            uiWin.UpdateLayout();
            bool swipeOk = uiWin.VerifySwipeUpServerListRetention(out string swipeDetail);
            uiWin.LoadPreviewSampleForScreenshot(false, "airadar");
            uiWin.ClearAllAiRadarScanResults(resetToChecking: false, notifyToast: false);
            bool aiClearOk = uiWin.AiLeaderboardSection.Visibility == System.Windows.Visibility.Collapsed &&
                             uiWin.AiRecommendationCard.Visibility == System.Windows.Visibility.Collapsed &&
                             uiWin.AiHeaderScoreText.Text == "AI RADAR";
            bool subRoleOk = uiWin.VerifySubUserRoleGatingAndAnalytics(out string subRoleDetail);
            bool lanNavOk = uiWin.VerifyLanShareNavigation(out string lanNavDetail);
            uiWin.ForceCleanDisposeForTest();
            sb.AppendLine(swipeDetail);
            sb.AppendLine(subRoleDetail);
            sb.AppendLine(lanNavDetail);
            if (!swipeOk || !aiClearOk || !subRoleOk || !lanNavOk)
            {
                sb.AppendLine($"aiClearOk={aiClearOk}, subRoleOk={subRoleOk}, lanNavOk={lanNavOk}");
                File.WriteAllText(logPath, sb.ToString());
                return 6;
            }
            sb.AppendLine("AI Radar clear history & Sub-User role gating VERIFIED!");

            // Verify vault + BoundDeviceId round-trip & false-kick immunity
            {
                var st = new StorageService();
                var s0 = st.LoadSettings();
                st.SaveVault(new EncryptedVaultData
                {
                    SessionToken = "tok_persist_v341",
                    BoundDeviceId = s0.DeviceId,
                    Account = new AccountQuotaInfo { AppUsername = "testuser", Status = "active" }
                });
                var vReloaded = st.LoadVault();
                if (vReloaded.SessionToken != "tok_persist_v341" || vReloaded.BoundDeviceId != s0.DeviceId)
                {
                    sb.AppendLine("FAILED vault + BoundDeviceId persistence check!");
                    File.WriteAllText(logPath, sb.ToString());
                    return 8;
                }
                if (BackendApiClient.IsExplicitServerKickJson("<html><body>403 Forbidden</body></html>", out _, out _) ||
                    BackendApiClient.IsExplicitServerKickJson("{\"error\":\"forbidden\"}", out _, out _) ||
                    !BackendApiClient.IsExplicitServerKickJson("{\"ok\":false,\"kick\":true,\"svpn_kick\":true,\"reason_fa\":\"مسدود\"}", out _, out _))
                {
                    sb.AppendLine("FAILED BackendApiClient strict kick JSON classifier check!");
                    File.WriteAllText(logPath, sb.ToString());
                    return 9;
                }
                sb.AppendLine("Vault BoundDeviceId persistence & strict kick classifier VERIFIED!");

                string hwCode = AppSettings.HardwareDeviceCode;
                string hwModel = AppSettings.HardwareDeviceModel;
                string hwOs = AppSettings.HardwareOsSummary;
                if (!hwCode.StartsWith("SVPN-WIN-", StringComparison.Ordinal) || hwCode.Length != 19 ||
                    string.IsNullOrWhiteSpace(hwModel) || string.IsNullOrWhiteSpace(hwOs))
                {
                    sb.AppendLine($"FAILED HardwareDeviceCode/Telemetry check: code={hwCode}, model={hwModel}, os={hwOs}");
                    File.WriteAllText(logPath, sb.ToString());
                    return 10;
                }
                sb.AppendLine($"Hardware Device Telemetry VERIFIED: code={hwCode}, model={hwModel}, os={hwOs}");
            }

            File.WriteAllText(logPath, sb.ToString());
            return 0;
        }
        catch (Exception ex)
        {
            sb.AppendLine("EXCEPTION: " + ex);
            File.WriteAllText(logPath, sb.ToString());
            return 1;
        }
        finally
        {
            StorageService.TestDataDirectoryOverride = null;
            try { if (Directory.Exists(isolatedTestDir)) Directory.Delete(isolatedTestDir, recursive: true); } catch { }
        }
    }

    public static int RenderUiPreview(string outputPngPath, string viewMode = "dashboard")
    {
        string isolatedTestDir = Path.Combine(Path.GetTempPath(), $"svpn_render_{Guid.NewGuid():N}");
        Directory.CreateDirectory(isolatedTestDir);
        StorageService.TestDataDirectoryOverride = isolatedTestDir;
        try
        {
            var win = new MainWindow();
            win.Show();
            win.UpdateLayout();
            win.LoadPreviewSampleForScreenshot(false, viewMode);
            win.UpdateLayout();

            // Pump dispatcher briefly so layout and bindings settle
            win.Dispatcher.Invoke(() => { }, System.Windows.Threading.DispatcherPriority.ContextIdle);

            if (viewMode.StartsWith("miniwidget", StringComparison.OrdinalIgnoreCase))
            {
                var mini = new TrayMiniWidgetWindow(win);
                mini.SavePreviewPng(outputPngPath);
                win.ForceCleanDisposeForTest();
                return 0;
            }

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
        finally
        {
            StorageService.TestDataDirectoryOverride = null;
            try { if (Directory.Exists(isolatedTestDir)) Directory.Delete(isolatedTestDir, recursive: true); } catch { }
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
                // Prefer active installed edition vault (%LOCALAPPDATA%\SeyyedVPN\data) when available
                string instMarker = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "installed.mode");
                bool hadMarker = File.Exists(instMarker);
                List<ServerProfile> profiles = [];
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
                            }
                            catch (Exception syncEx)
                            {
                                sb.AppendLine($"(Installed sync note: {syncEx.Message})");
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

                if (profiles.Count == 0)
                {
                    var storage = new StorageService();
                    var settings = storage.LoadSettings();
                    var vault = storage.LoadVault();
                    profiles = vault.AccountProfiles;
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
                        }
                        catch (Exception syncEx)
                        {
                            sb.AppendLine($"(Portable sync note: {syncEx.Message})");
                        }
                    }
                }

                CountryDetector.ApplyCleanCountryNames(profiles, "fa");
                await PingService.PingAllAsync(profiles);

                foreach (var p in profiles)
                {
                    bool hasPq = !string.IsNullOrWhiteSpace(p.Method) && p.Method.StartsWith("mlkem", StringComparison.OrdinalIgnoreCase);
                    sb.AppendLine($"[{p.CountryCode}] {p.Name} | Proto={p.Protocol}/{p.Network}/{p.Security} | PQ={hasPq} | Ping={p.LatencyMs} ms");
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
