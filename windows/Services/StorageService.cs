using System.IO;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization.Metadata;
using WindRay.Models;

namespace WindRay.Services;

public class EncryptedVaultData
{
    public string SessionToken { get; set; } = "";
    public string BoundDeviceId { get; set; } = "";
    public AccountQuotaInfo? Account { get; set; }
    public List<ServerProfile> AccountProfiles { get; set; } = [];
    public List<SubscriptionItem> ExternalSubscriptions { get; set; } = [];
    public List<ServerProfile> ExternalProfiles { get; set; } = [];
    public WarpAccountInfo? WarpAccount { get; set; }
}

public class StorageService
{
    private static readonly JsonSerializerOptions JsonOpts = new()
    {
        WriteIndented = false,
        PropertyNameCaseInsensitive = true,
        TypeInfoResolver = new DefaultJsonTypeInfoResolver()
    };

    private static readonly UTF8Encoding Utf8NoBom = new(false);
    private static readonly object MigrationLock = new();

    /// <summary>
    /// Isolated override used strictly by automated --selftest / --rendershot so tests never touch live user vault.
    /// </summary>
    public static string? TestDataDirectoryOverride { get; set; }

    public string BaseDataDir { get; }
    public static bool IsInstalledEdition => CheckIsInstalledMode();
    private string SettingsPath => Path.Combine(BaseDataDir, "settings_v2.json");
    private string VaultPath => Path.Combine(BaseDataDir, "vault.svpn");

    public StorageService()
    {
        BaseDataDir = ResolveWritableDataDirectory();
        Directory.CreateDirectory(BaseDataDir);
        _ = ResolveAndEnsureSingBoxBinary();
        _ = ResolveAndEnsureXrayBinary();
        _ = ResolveAndEnsureSudokuBinary();
        _ = ResolveAndEnsureAetherBinary();
        _ = ResolveAndEnsurePsiphonBinary();
        _ = ResolveAndEnsureLyrebirdBinary();

        // Clean up any old unencrypted v1 files so no raw links ever stay on disk
        TryDeleteLegacyPlaintext("profiles.json");
        TryDeleteLegacyPlaintext("subscriptions.json");
        TryDeleteLegacyPlaintext("active_config.json");
    }

    private static bool CheckIsInstalledMode()
    {
        string baseDir = AppDomain.CurrentDomain.BaseDirectory;
        if (File.Exists(Path.Combine(baseDir, "installed.mode")))
            return true;

        string pf1 = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
        string pf2 = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86);
        if ((!string.IsNullOrEmpty(pf1) && baseDir.StartsWith(pf1, StringComparison.OrdinalIgnoreCase)) ||
            (!string.IsNullOrEmpty(pf2) && baseDir.StartsWith(pf2, StringComparison.OrdinalIgnoreCase)))
            return true;

        return false;
    }

    public static string ResolveWritableDataDirectory()
    {
        if (!string.IsNullOrWhiteSpace(TestDataDirectoryOverride))
        {
            Directory.CreateDirectory(TestDataDirectoryOverride);
            return TestDataDirectoryOverride;
        }

        string baseDir = AppDomain.CurrentDomain.BaseDirectory;
        string appData = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "SeyyedVPN",
            "data");
        try
        {
            Directory.CreateDirectory(appData);
            TryMigrateLegacyPortableDataDirectory(baseDir, appData);
            return appData;
        }
        catch
        {
            string portableFallback = Path.Combine(baseDir, "data");
            Directory.CreateDirectory(portableFallback);
            return portableFallback;
        }
    }

    private static void TryMigrateLegacyPortableDataDirectory(string baseDir, string canonicalAppDataDir)
    {
        try
        {
            string legacyPortableDir = Path.Combine(baseDir, "data");
            if (!Directory.Exists(legacyPortableDir))
                return;

            string normLegacy = Path.GetFullPath(legacyPortableDir).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
            string normCanonical = Path.GetFullPath(canonicalAppDataDir).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
            if (string.Equals(normLegacy, normCanonical, StringComparison.OrdinalIgnoreCase))
                return;

            lock (MigrationLock)
            {
                string legacyVaultFile = Path.Combine(legacyPortableDir, "vault.svpn");
                string targetVaultFile = Path.Combine(canonicalAppDataDir, "vault.svpn");
                string legacySettingsFile = Path.Combine(legacyPortableDir, "settings_v2.json");
                string targetSettingsFile = Path.Combine(canonicalAppDataDir, "settings_v2.json");
                string legacyUsageFile = Path.Combine(legacyPortableDir, "usage_analytics_v1.json");
                string targetUsageFile = Path.Combine(canonicalAppDataDir, "usage_analytics_v1.json");

                var legacyVault = TryReadVaultFileRaw(legacyVaultFile);
                var targetVault = TryReadVaultFileRaw(targetVaultFile);

                bool legacyHasToken = !string.IsNullOrWhiteSpace(legacyVault?.SessionToken);
                bool targetHasToken = !string.IsNullOrWhiteSpace(targetVault?.SessionToken);

                bool shouldCopyVault = false;
                if (legacyHasToken)
                {
                    if (!targetHasToken)
                    {
                        shouldCopyVault = true;
                    }
                    else if (File.Exists(legacyVaultFile) && File.Exists(targetVaultFile) &&
                             File.GetLastWriteTimeUtc(legacyVaultFile) > File.GetLastWriteTimeUtc(targetVaultFile))
                    {
                        shouldCopyVault = true;
                    }
                }
                else if (legacyVault != null && targetVault == null && File.Exists(legacyVaultFile))
                {
                    shouldCopyVault = true;
                }

                if (shouldCopyVault)
                {
                    File.Copy(legacyVaultFile, targetVaultFile, overwrite: true);
                    if (File.Exists(legacySettingsFile))
                        File.Copy(legacySettingsFile, targetSettingsFile, overwrite: true);
                }
                else if (!File.Exists(targetSettingsFile) && File.Exists(legacySettingsFile))
                {
                    File.Copy(legacySettingsFile, targetSettingsFile, overwrite: false);
                }

                if (File.Exists(legacyUsageFile) &&
                    (!File.Exists(targetUsageFile) ||
                     new FileInfo(legacyUsageFile).Length > new FileInfo(targetUsageFile).Length))
                {
                    File.Copy(legacyUsageFile, targetUsageFile, overwrite: true);
                }
            }
        }
        catch { }
    }

    private static EncryptedVaultData? TryReadVaultFileRaw(string vaultFilePath)
    {
        try
        {
            if (!File.Exists(vaultFilePath)) return null;
            byte[] blob = File.ReadAllBytes(vaultFilePath);
            if (blob.Length < 28) return null;

            byte[] key = DeriveMachineKey();
            ReadOnlySpan<byte> nonce = blob.AsSpan(0, 12);
            ReadOnlySpan<byte> tag = blob.AsSpan(blob.Length - 16, 16);
            ReadOnlySpan<byte> ct = blob.AsSpan(12, blob.Length - 28);

            byte[] plain = new byte[ct.Length];
            using (var aes = new AesGcm(key, 16))
            {
                aes.Decrypt(nonce, ct, tag, plain);
            }
            return JsonSerializer.Deserialize<EncryptedVaultData>(plain, JsonOpts);
        }
        catch
        {
            return null;
        }
    }

    public static string ResolveAndEnsureSingBoxBinary() => ResolveAndEnsureCoreBinary("sing-box.exe", "sing-box.gz");

    public static string ResolveAndEnsureXrayBinary() => ResolveAndEnsureCoreBinary("xray.exe", "xray.gz");
    public static string ResolveAndEnsureSudokuBinary() => ResolveAndEnsureCoreBinary("sudoku.exe", "sudoku.gz");
    public static string ResolveAndEnsureAetherBinary() => ResolveAndEnsureCoreBinary("aether.exe", "aether.gz");
    public static string ResolveAndEnsurePsiphonBinary() => ResolveAndEnsureCoreBinary("psiphon-tunnel-core.exe", "psiphon-tunnel-core.gz");
    public static string ResolveAndEnsureLyrebirdBinary() => ResolveAndEnsureCoreBinary("lyrebird.exe", "lyrebird.gz");

    public static string? ResolveAndEnsurePsiphonEntries()
    {
        string dataDir = ResolveWritableDataDirectory();
        string subName = AdminHelper.IsAdministrator() ? "aether_elevated" : "aether_user";
        string workDir = Path.Combine(dataDir, subName);
        Directory.CreateDirectory(workDir);
        string entriesPath = Path.Combine(workDir, "psiphon-servers.txt");
        string? rawDat = ExtractEmbeddedBinaryRule("psiphon_servers.dat", "psiphon_servers_v252.dat");
        if (string.IsNullOrWhiteSpace(rawDat) || !File.Exists(rawDat))
            return File.Exists(entriesPath) ? entriesPath : null;

        string stampPath = Path.Combine(workDir, "psiphon-servers.source");
        var fi = new FileInfo(rawDat);
        string stamp = $"{fi.Length}:{fi.LastWriteTimeUtc.Ticks}";
        try
        {
            if (File.Exists(entriesPath) && File.Exists(stampPath) && File.ReadAllText(stampPath).Trim() == stamp)
                return entriesPath;
            byte[] packed = File.ReadAllBytes(rawDat);
            string? unpacked = AetherBridgeHelper.UnpackVerifiedPsiphonEntries(packed, entriesPath);
            if (!string.IsNullOrWhiteSpace(unpacked))
                File.WriteAllText(stampPath, stamp);
            return unpacked;
        }
        catch
        {
            return File.Exists(entriesPath) ? entriesPath : null;
        }
    }

    private static IReadOnlyList<(uint Start, uint End)>? _cachedIranV4Intervals;
    private static readonly object IranRuleLock = new();

    public static (string? GeositeSrsPath, string? GeoipSrsPath) ResolveAndEnsureIranRuleSets()
    {
        lock (IranRuleLock)
        {
            string? geosite = ExtractEmbeddedBinaryRule("geosite-ir.srs", "geosite_ir_v330.srs");
            string? geoip = ExtractEmbeddedBinaryRule("geoip-ir.srs", "geoip_ir_v330.srs");
            return (geosite, geoip);
        }
    }

    private static string? ExtractEmbeddedBinaryRule(string resourceSuffix, string targetFileName)
    {
        try
        {
            string baseDir = AppDomain.CurrentDomain.BaseDirectory;
            string diskAsset = Path.Combine(baseDir, "Assets", resourceSuffix);
            string dataDir = ResolveWritableDataDirectory();
            string targetFile = Path.Combine(dataDir, targetFileName);

            var asm = typeof(StorageService).Assembly;
            string? resName = asm.GetManifestResourceNames()
                .FirstOrDefault(n => n.EndsWith(resourceSuffix, StringComparison.OrdinalIgnoreCase));
            if (resName != null)
            {
                using var resStream = asm.GetManifestResourceStream(resName);
                if (resStream != null)
                {
                    if (File.Exists(targetFile) && new FileInfo(targetFile).Length == resStream.Length)
                        return targetFile;

                    string tmpOut = targetFile + ".tmp";
                    using (var fs = File.Create(tmpOut))
                    {
                        resStream.CopyTo(fs);
                    }
                    File.Move(tmpOut, targetFile, overwrite: true);
                    return targetFile;
                }
            }

            if (File.Exists(diskAsset) && new FileInfo(diskAsset).Length > 1024)
            {
                File.Copy(diskAsset, targetFile, overwrite: true);
                return targetFile;
            }

            return File.Exists(targetFile) ? targetFile : null;
        }
        catch
        {
            return null;
        }
    }

    public static IReadOnlyList<(uint Start, uint End)> LoadIranIpv4Intervals()
    {
        if (_cachedIranV4Intervals != null)
            return _cachedIranV4Intervals;

        lock (IranRuleLock)
        {
            if (_cachedIranV4Intervals != null)
                return _cachedIranV4Intervals;

            var list = new List<(uint Start, uint End)>(1700);
            try
            {
                var asm = typeof(StorageService).Assembly;
                string? resName = asm.GetManifestResourceNames()
                    .FirstOrDefault(n => n.EndsWith("geoip-ir-v4.bin", StringComparison.OrdinalIgnoreCase));
                Stream? stream = resName != null ? asm.GetManifestResourceStream(resName) : null;
                string diskFallback = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "Assets", "geoip-ir-v4.bin");
                if (stream == null && File.Exists(diskFallback))
                    stream = File.OpenRead(diskFallback);

                if (stream != null)
                {
                    using (stream)
                    using (var br = new BinaryReader(stream))
                    {
                        long pairs = stream.Length / 8;
                        for (long i = 0; i < pairs; i++)
                        {
                            uint s = br.ReadUInt32();
                            uint e = br.ReadUInt32();
                            list.Add((s, e));
                        }
                    }
                }
            }
            catch
            {
                // Fallback empty if unavailable
            }

            _cachedIranV4Intervals = list;
            return _cachedIranV4Intervals;
        }
    }

    public static string? ResolveAndEnsureIntroVideo()
    {
        try
        {
            string baseDir = AppDomain.CurrentDomain.BaseDirectory;
            string diskAsset = Path.Combine(baseDir, "Assets", "intro.mp4");
            if (File.Exists(diskAsset) && new FileInfo(diskAsset).Length > 10000)
                return diskAsset;

            string dataDir = ResolveWritableDataDirectory();
            string targetMp4 = Path.Combine(dataDir, "intro_v290.mp4");

            var asm = typeof(StorageService).Assembly;
            string? resName = asm.GetManifestResourceNames()
                .FirstOrDefault(n => n.EndsWith("intro.mp4", StringComparison.OrdinalIgnoreCase));
            if (resName != null)
            {
                using var resStream = asm.GetManifestResourceStream(resName);
                if (resStream != null)
                {
                    if (File.Exists(targetMp4) && new FileInfo(targetMp4).Length == resStream.Length)
                        return targetMp4;

                    string tmpOut = targetMp4 + ".tmp";
                    using (var fs = File.Create(tmpOut))
                    {
                        resStream.CopyTo(fs);
                    }
                    File.Move(tmpOut, targetMp4, overwrite: true);
                    return targetMp4;
                }
            }

            return File.Exists(targetMp4) ? targetMp4 : null;
        }
        catch
        {
            return null;
        }
    }

    private static string ResolveAndEnsureCoreBinary(string exeName, string gzSuffix)
    {
        if (!string.IsNullOrWhiteSpace(TestDataDirectoryOverride))
        {
            string testCoreDir = Path.Combine(TestDataDirectoryOverride, "core");
            Directory.CreateDirectory(testCoreDir);
            string testExe = Path.Combine(testCoreDir, exeName);
            if (File.Exists(testExe))
                return testExe;

            string baseCoreCandidate = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "core", exeName);
            if (File.Exists(baseCoreCandidate))
                return baseCoreCandidate;

            try
            {
                var testAsm = typeof(StorageService).Assembly;
                string? testRes = testAsm.GetManifestResourceNames()
                    .FirstOrDefault(n => n.EndsWith(gzSuffix, StringComparison.OrdinalIgnoreCase));
                if (testRes != null)
                {
                    using var rs = testAsm.GetManifestResourceStream(testRes);
                    if (rs != null)
                    {
                        using var gz = new GZipStream(rs, CompressionMode.Decompress);
                        using var fs = File.Create(testExe);
                        gz.CopyTo(fs);
                        return testExe;
                    }
                }
            }
            catch { }
        }

        string baseDir = AppDomain.CurrentDomain.BaseDirectory;
        string localCoreExe = Path.Combine(baseDir, "core", exeName);
        if (File.Exists(localCoreExe))
            return localCoreExe;

        string targetDir;
        if (!CheckIsInstalledMode())
        {
            try
            {
                string portableCore = Path.Combine(baseDir, "core");
                Directory.CreateDirectory(portableCore);
                string probe = Path.Combine(portableCore, ".probe");
                File.WriteAllText(probe, "1");
                File.Delete(probe);
                targetDir = portableCore;
            }
            catch
            {
                targetDir = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    "SeyyedVPN",
                    "core");
            }
        }
        else
        {
            targetDir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "SeyyedVPN",
                "core");
        }

        Directory.CreateDirectory(targetDir);
        string targetExe = Path.Combine(targetDir, exeName);
        if (File.Exists(targetExe))
            return targetExe;

        try
        {
            var asm = typeof(StorageService).Assembly;
            string? resName = asm.GetManifestResourceNames()
                .FirstOrDefault(n => n.EndsWith(gzSuffix, StringComparison.OrdinalIgnoreCase));
            if (resName != null)
            {
                using var resStream = asm.GetManifestResourceStream(resName);
                if (resStream != null)
                {
                    string tmpOut = targetExe + ".tmp";
                    using (var gz = new GZipStream(resStream, CompressionMode.Decompress))
                    using (var fs = File.Create(tmpOut))
                    {
                        gz.CopyTo(fs);
                    }
                    File.Move(tmpOut, targetExe, overwrite: true);
                    return targetExe;
                }
            }
        }
        catch { }

        return targetExe;
    }

    private void TryDeleteLegacyPlaintext(string fileName)
    {
        try
        {
            string p = Path.Combine(BaseDataDir, fileName);
            if (File.Exists(p)) File.Delete(p);
        }
        catch { }
    }

    public AppSettings LoadSettings()
    {
        try
        {
            if (!File.Exists(SettingsPath))
            {
                var fresh = new AppSettings();
                SaveSettings(fresh);
                return fresh;
            }
            string json = File.ReadAllText(SettingsPath, Utf8NoBom);
            var loaded = JsonSerializer.Deserialize<AppSettings>(json, JsonOpts) ?? new AppSettings();
            if (string.IsNullOrWhiteSpace(loaded.DeviceId))
            {
                loaded.DeviceId = AppSettings.ComputeDefaultHardwareDeviceId();
                SaveSettings(loaded);
            }
            return loaded;
        }
        catch
        {
            return new AppSettings();
        }
    }

    public void SaveSettings(AppSettings settings)
    {
        try
        {
            string tmp = SettingsPath + ".tmp";
            string json = JsonSerializer.Serialize(settings, JsonOpts);
            File.WriteAllText(tmp, json, Utf8NoBom);
            File.Move(tmp, SettingsPath, overwrite: true);
        }
        catch { }
    }

    public EncryptedVaultData LoadVault()
    {
        try
        {
            if (!File.Exists(VaultPath)) return new EncryptedVaultData();
            byte[] blob = File.ReadAllBytes(VaultPath);
            if (blob.Length < 28) return new EncryptedVaultData();

            byte[] key = DeriveMachineKey();
            ReadOnlySpan<byte> nonce = blob.AsSpan(0, 12);
            ReadOnlySpan<byte> tag = blob.AsSpan(blob.Length - 16, 16);
            ReadOnlySpan<byte> ct = blob.AsSpan(12, blob.Length - 28);

            byte[] plain = new byte[ct.Length];
            using (var aes = new AesGcm(key, 16))
            {
                aes.Decrypt(nonce, ct, tag, plain);
            }

            var vault = JsonSerializer.Deserialize<EncryptedVaultData>(plain, JsonOpts) ?? new EncryptedVaultData();
            vault.AccountProfiles.RemoveAll(p => CountryDetector.IsDummyInfoProfile(p.Name, p.Address, p.Port));
            vault.ExternalProfiles.RemoveAll(p => CountryDetector.IsDummyInfoProfile(p.Name, p.Address, p.Port));
            foreach (var p in vault.AccountProfiles)
            {
                if (!string.IsNullOrWhiteSpace(p.AdminCountryCode))
                {
                    p.CountryCode = p.AdminCountryCode.Trim().ToUpperInvariant();
                }
                else if (string.Equals(p.Protocol, "aether", StringComparison.OrdinalIgnoreCase))
                {
                    string reg = AetherBridgeHelper.ParseUri(AetherBridgeHelper.ResolveProfileUri(p))?.Region ?? "";
                    if (reg.Length == 2)
                        p.CountryCode = reg;
                    else if (string.IsNullOrWhiteSpace(p.CountryCode) || p.CountryCode == "GL")
                        p.CountryCode = CountryDetector.DetectAndClean(p.Name, "").CountryCode;
                }
                else
                {
                    var fromRemark = CountryDetector.DetectAndClean(p.Name, "").CountryCode;
                    if (fromRemark != "GL")
                        p.CountryCode = fromRemark;
                    else if (string.IsNullOrWhiteSpace(p.CountryCode) || p.CountryCode == "GL")
                        p.CountryCode = CountryDetector.DetectAndClean(p.Name, p.Address).CountryCode;
                }
            }
            foreach (var p in vault.ExternalProfiles)
            {
                if (!string.IsNullOrWhiteSpace(p.AdminCountryCode))
                {
                    p.CountryCode = p.AdminCountryCode.Trim().ToUpperInvariant();
                }
                else if (string.Equals(p.Protocol, "aether", StringComparison.OrdinalIgnoreCase))
                {
                    string reg = AetherBridgeHelper.ParseUri(AetherBridgeHelper.ResolveProfileUri(p))?.Region ?? "";
                    if (reg.Length == 2)
                        p.CountryCode = reg;
                    else if (string.IsNullOrWhiteSpace(p.CountryCode) || p.CountryCode == "GL")
                        p.CountryCode = CountryDetector.DetectAndClean(p.Name, "").CountryCode;
                }
                else
                {
                    var fromRemark = CountryDetector.DetectAndClean(p.Name, "").CountryCode;
                    if (fromRemark != "GL")
                        p.CountryCode = fromRemark;
                    else if (string.IsNullOrWhiteSpace(p.CountryCode) || p.CountryCode == "GL")
                        p.CountryCode = CountryDetector.DetectAndClean(p.Name, p.Address).CountryCode;
                }
            }
            ServerProfile.EnsureUniqueIds(vault.AccountProfiles, vault.ExternalProfiles);
            return vault;
        }
        catch
        {
            return new EncryptedVaultData();
        }
    }

    public void SaveVault(EncryptedVaultData vault)
    {
        try
        {
            ServerProfile.EnsureUniqueIds(vault.AccountProfiles, vault.ExternalProfiles);
            // Enforce RawUri wipe on all stored profiles before encrypting
            foreach (var p in vault.AccountProfiles) { p.RawUri = ""; p.IsLocked = true; }
            foreach (var p in vault.ExternalProfiles) { p.RawUri = ""; p.IsLocked = true; }

            byte[] plain = JsonSerializer.SerializeToUtf8Bytes(vault, JsonOpts);
            byte[] key = DeriveMachineKey();
            byte[] nonce = RandomNumberGenerator.GetBytes(12);
            byte[] ct = new byte[plain.Length];
            byte[] tag = new byte[16];

            using (var aes = new AesGcm(key, 16))
            {
                aes.Encrypt(nonce, plain, ct, tag);
            }

            byte[] outBlob = new byte[12 + ct.Length + 16];
            Buffer.BlockCopy(nonce, 0, outBlob, 0, 12);
            Buffer.BlockCopy(ct, 0, outBlob, 12, ct.Length);
            Buffer.BlockCopy(tag, 0, outBlob, 12 + ct.Length, 16);

            string tmp = VaultPath + ".tmp";
            File.WriteAllBytes(tmp, outBlob);
            File.Move(tmp, VaultPath, overwrite: true);
        }
        catch { }
    }

    private static byte[] DeriveMachineKey()
    {
        string seed = $"SeyyedVPN_WinLocalVault_2026:{Environment.MachineName}:{Environment.UserName}";
        return SHA256.HashData(Encoding.UTF8.GetBytes(seed));
    }
}
