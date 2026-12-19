using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using WindRay.Models;

namespace WindRay.Services;

public sealed class ParsedAetherUri
{
    public string EndpointHost { get; init; } = "";
    public int EndpointPort { get; init; }
    public string Protocol { get; init; } = "masque";
    public string Transport { get; init; } = "h3";
    public string Scan { get; init; } = "balanced";
    public string IpVersion { get; init; } = "both";
    public string Noize { get; init; } = "auto";
    public string Opener { get; init; } = "auto";
    public string MasqueSni { get; init; } = "";
    public string Fingerprint { get; init; } = "chrome";
    public bool Fragment { get; init; }
    public string FragmentSize { get; init; } = "";
    public string FragmentDelay { get; init; } = "";
    public bool Ech { get; init; }
    public string EchDns { get; init; } = "";
    public string EchDomain { get; init; } = "";
    public string HandshakeVia { get; init; } = "";
    public string OuterHop { get; init; } = "";
    public string InnerHop { get; init; } = "";
    public string Nat64 { get; init; } = "";
    public string Dns { get; init; } = "";
    public string ExitLoc { get; init; } = "";
    public string Psiphon { get; init; } = "off";
    public string PsiphonMode { get; init; } = "direct";
    public string PsiphonTactics { get; init; } = "auto";
    public string CdnIps { get; init; } = "";
    public string CdnSni { get; init; } = "";
    public string CdnSets { get; init; } = "";
    public string Region { get; init; } = "";
    public bool PsiphonBundled { get; init; } = true;
    public string Tor { get; init; } = "off";
    public string TorBridges { get; init; } = "auto";
    public string TorRelays { get; init; } = "auto";
    public string BridgeLinesRaw { get; init; } = "";
    public string Remark { get; init; } = "Aether";

    public bool OverMasque => Protocol is "masque" or "mim" or "wg-over-masque";
    public bool TwoHops => Protocol is "gool" or "mim" or "wg-over-masque";
    public bool MasqueOverH2 => OverMasque && (Transport == "h2" || Psiphon == "reverse" || Tor == "reverse");
    public bool UsesPsiphon => Psiphon != "off" || HandshakeVia.Length == 2;
}

public static class AetherBridgeHelper
{
    public const string DefaultMasqueSni = "www.chess.com";
    public const string DefaultEchDns = "udp://1.1.1.1";
    public const string DefaultEchDomain = "cloudflare-ech.com";

    private const string ChromeEightSigalgs =
        "ecdsa_secp256r1_sha256:rsa_pss_rsae_sha256:rsa_pkcs1_sha256:" +
        "ecdsa_secp384r1_sha384:rsa_pss_rsae_sha384:rsa_pkcs1_sha384:rsa_pss_rsae_sha512:rsa_pkcs1_sha512";

    private const string ChromeTrustAnchors =
        "44947.2.1:44947.2.6:44947.2.13:44947.2.14:44947.2.15:44947.2.18:44947.2.19:" +
        "44947.2.20:52580.200109.1.7:52580.200109.1.8:52580.200109.1.9:52580.200109.1.10:52580.200109.1.11:" +
        "52580.200109.1.12:52580.200109.1.13:52580.200109.1.18:52580.200109.1.19:11129.9.1:11129.9.4:11129.9.5:" +
        "11129.9.6:11129.9.7:11129.9.8:11129.9.10:11129.9.11:11129.9.12:11129.9.13:11129.9.15";

    public const string PsiphonSigningKey =
        "MIICIDANBgkqhkiG9w0BAQEFAAOCAg0AMIICCAKCAgEAt7Ls+/39r+T6zNW7GiVpJfzq/xvL9SBH" +
        "5rIFnk0RXYEYavax3WS6HOD35eTAqn8AniOwiH+DOkvgSKF2caqk/y1dfq47Pdymtwzp9ikpB1C5" +
        "OfAysXzBiwVJlCdajBKvBZDerV1cMvRzCKvKwRmvDmHgphQQ7WfXIGbRbmmk6opMBh3roE42Kcot" +
        "LFtqp0RRwLtcBRNtCdsrVsjiI1Lqz/lH+T61sGjSjQ3CHMuZYSQJZo/KrvzgQXpkaCTdbObxHqb6" +
        "/+i1qaVOfEsvjoiyzTxJADvSytVtcTjijhPEV6XskJVHE1Zgl+7rATr/pDQkw6DPCNBS1+Y6fy7G" +
        "stZALQXwEDN/qhQI9kWkHijT8ns+i1vGg00Mk/6J75arLhqcodWsdeG/M/moWgqQAnlZAGVtJI1O" +
        "geF5fsPpXu4kctOfuZlGjVZXQNW34aOzm8r8S0eVZitPlbhcPiR4gT/aSMz/wd8lZlzZYsje/Jr8" +
        "u/YtlwjjreZrGRmG8KMOzukV3lLmMppXFMvl4bxv6YFEmIuTsOhbLTwFgh7KYNjodLj/LsqRVfwz" +
        "31PgWQFTEPICV7GCvgVlPRxnofqKSjgTWI4mxDhBpVcATvaoBl1L/6WLbFvBsoAUBItWwctO2xal" +
        "KxF5szhGm8lccoc5MZr8kfE0uxMgsxz4er68iCID+rsCAQM=";

    private static readonly string[] TorTransports =
        ["obfs4", "snowflake", "webtunnel", "meek_lite", "obfs3", "scramblesuit"];

    public static string ResolveProfileUri(ServerProfile profile)
    {
        string raw = (profile.RawUri ?? "").Trim();
        if (raw.StartsWith("aether://", StringComparison.OrdinalIgnoreCase))
            return raw;
        string stored = (profile.UuidOrPassword ?? "").Trim();
        if (stored.StartsWith("aether://", StringComparison.OrdinalIgnoreCase))
            return stored;
        if (stored.Contains('?'))
            return "aether://" + stored;

        string proto = stored.ToLowerInvariant() is "masque" or "wg" or "gool" or "mim" or "wg-over-masque"
            ? stored.ToLowerInvariant()
            : "masque";
        string tr = string.Equals(profile.Network, "h2", StringComparison.OrdinalIgnoreCase) ? "h2" : "h3";
        string ep = !string.IsNullOrWhiteSpace(profile.Address) && profile.Port > 0
            ? $"{profile.Address.Trim()}:{profile.Port}"
            : "";
        bool usePsi = (profile.Security ?? "").Contains("psiphon", StringComparison.OrdinalIgnoreCase);
        string reg = (profile.CountryCode ?? "").Trim().ToUpperInvariant();
        var sb = new StringBuilder($"aether://{ep}?protocol={proto}&scan=balanced&ip=both&transport={tr}");
        if (!string.IsNullOrWhiteSpace(profile.Sni) && !profile.Sni.Equals(DefaultMasqueSni, StringComparison.OrdinalIgnoreCase))
            sb.Append("&sni=").Append(profile.Sni.Trim());
        if (usePsi)
        {
            sb.Append("&psiphon=chain&psiphon_mode=direct");
            if (reg.Length == 2 && reg != "GL")
                sb.Append("&region=").Append(reg);
        }
        return sb.ToString();
    }

    public static ParsedAetherUri? ParseUri(string rawLink)
    {
        if (string.IsNullOrWhiteSpace(rawLink))
            return null;
        string text = rawLink.Trim();
        if (!text.StartsWith("aether://", StringComparison.OrdinalIgnoreCase))
            return null;

        string rest = text["aether://".Length..];
        string remark = "Aether";
        int hashIdx = rest.IndexOf('#');
        if (hashIdx >= 0)
        {
            string rawFrag = SafeUnescape(rest[(hashIdx + 1)..]).Trim();
            if (!string.IsNullOrEmpty(rawFrag))
                remark = rawFrag;
            rest = rest[..hashIdx];
        }

        string authority = rest;
        string queryStr = "";
        int qIdx = rest.IndexOf('?');
        if (qIdx >= 0)
        {
            authority = rest[..qIdx];
            queryStr = rest[(qIdx + 1)..];
        }
        authority = authority.Trim().TrimEnd('/');

        string host = "";
        int port = 0;
        if (!string.IsNullOrWhiteSpace(authority))
        {
            int atIdx = authority.LastIndexOf('@');
            string srv = atIdx >= 0 ? authority[(atIdx + 1)..] : authority;
            if (srv.StartsWith('['))
            {
                int close = srv.IndexOf(']');
                if (close > 1)
                {
                    host = srv[1..close];
                    if (close + 2 < srv.Length && srv[close + 1] == ':')
                        int.TryParse(srv[(close + 2)..], NumberStyles.None, CultureInfo.InvariantCulture, out port);
                }
            }
            else
            {
                int colon = srv.LastIndexOf(':');
                if (colon > 0 && int.TryParse(srv[(colon + 1)..], NumberStyles.None, CultureInfo.InvariantCulture, out int pVal))
                {
                    host = srv[..colon].Trim();
                    port = pVal;
                }
                else
                {
                    host = srv.Trim();
                }
            }
        }

        var q = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var part in queryStr.Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            int eq = part.IndexOf('=');
            if (eq > 0)
                q[SafeUnescape(part[..eq]).Trim()] = SafeUnescape(part[(eq + 1)..]).Trim();
        }

        string proto = NormIn(q, "protocol", "masque", ["masque", "wg", "gool", "mim", "wg-over-masque"]);
        string transport = NormIn(q, "transport", "h3", ["h3", "h2"]);
        string scan = NormIn(q, "scan", "balanced", ["turbo", "balanced", "thorough", "verified", "ironclad", "stealth"]);
        if (scan == "stealth") scan = "verified";
        string ip = NormIn(q, "ip", "v4", ["v4", "v6", "both"]);
        string noize = NormIn(q, "noize", "auto", ["auto", "off", "light", "firewall", "balanced", "gfw", "aggressive"]);
        string opener = NormIn(q, "opener", "auto", ["auto", "stun", "quic-v2", "off"]);
        string psiphon = NormIn(q, "psiphon", "off", ["off", "chain", "reverse", "only"]);
        string psiphonMode = NormIn(q, "psiphon_mode", "auto", ["auto", "cdn", "direct"]);
        string psiphonTactics = NormIn(q, "psiphon_tactics", "auto", ["auto", "on", "off"]);
        string tor = NormIn(q, "tor", "off", ["off", "chain", "reverse", "only"]);
        string torBridges = NormIn(q, "tor_bridges", "auto", ["auto", "first", "never", "own"]);
        string torRelays = NormIn(q, "tor_relays", "auto", ["auto", "only", "off"]);

        string region = CleanValue(q, "region").ToUpperInvariant();
        if (region.Length != 2 || !region.All(char.IsAsciiLetter))
            region = "";

        string hv = CleanValue(q, "handshake_via").ToUpperInvariant();
        if (hv.Length != 2 || !hv.All(char.IsAsciiLetter))
            hv = "";

        return new ParsedAetherUri
        {
            EndpointHost = host,
            EndpointPort = port is > 0 and <= 65535 ? port : 0,
            Protocol = proto,
            Transport = transport,
            Scan = scan,
            IpVersion = ip,
            Noize = noize,
            Opener = opener,
            MasqueSni = CleanValue(q, "sni"),
            Fingerprint = CleanValue(q, "fingerprint").ToLowerInvariant() is { Length: > 0 } fp ? fp : "chrome",
            Fragment = CleanValue(q, "fragment") == "1",
            FragmentSize = CleanValue(q, "fragment_size"),
            FragmentDelay = CleanValue(q, "fragment_delay"),
            Ech = CleanValue(q, "ech") == "1",
            EchDns = CleanValue(q, "ech_dns"),
            EchDomain = CleanValue(q, "ech_domain"),
            HandshakeVia = hv,
            OuterHop = CleanValue(q, "outer"),
            InnerHop = CleanValue(q, "inner"),
            Nat64 = CleanValue(q, "nat64"),
            Dns = CleanValue(q, "dns"),
            ExitLoc = CleanValue(q, "exit_loc").ToUpperInvariant(),
            Psiphon = psiphon,
            PsiphonMode = psiphonMode,
            PsiphonTactics = psiphonTactics,
            CdnIps = CleanValue(q, "cdn_ips"),
            CdnSni = CleanValue(q, "cdn_sni"),
            CdnSets = CleanValue(q, "cdn_sets"),
            Region = region,
            PsiphonBundled = CleanValue(q, "psiphon_bundled") != "0",
            Tor = tor,
            TorBridges = torBridges,
            TorRelays = torRelays,
            BridgeLinesRaw = q.TryGetValue("bridges", out var br) ? br : "",
            Remark = remark
        };
    }

    public static List<string> BuildCliArguments(
        ParsedAetherUri cfg,
        int dialPort,
        int auxPort,
        int auxPort2,
        string? psiphonEntriesFilePath)
    {
        bool dialsPsiphon = cfg.Psiphon == "chain";
        bool dialsTor = cfg.Tor == "chain" && !dialsPsiphon;

        int ownBindPort = (dialsPsiphon || dialsTor) ? auxPort : dialPort;
        int? torBindPort = cfg.Tor switch
        {
            "chain" => dialsTor ? dialPort : auxPort2,
            "reverse" => auxPort2,
            _ => null
        };
        int? psiphonBindPort = cfg.Psiphon switch
        {
            "chain" => dialPort,
            "reverse" => 0,
            _ => null
        };

        var args = new List<string> { "--bind", $"127.0.0.1:{ownBindPort}" };
        bool warpUsed = cfg.Psiphon != "only" && cfg.Tor != "only";

        if (warpUsed)
        {
            string coreProto = cfg.Protocol == "wg-over-masque" ? "gool" : cfg.Protocol;
            args.Add("--protocol");
            args.Add(coreProto);
            if (cfg.Protocol == "gool")
                args.Add("--gool-classic");

            args.Add("--scan");
            args.Add(cfg.Scan);

            if (cfg.Noize != "auto" && !cfg.MasqueOverH2)
            {
                args.Add("--noize");
                args.Add(cfg.Noize);
            }

            args.Add("--ip");
            args.Add(cfg.IpVersion);

            AddOpt(args, "--dns", cfg.Dns);
            AddOpt(args, "--exit-loc", cfg.ExitLoc);

            if (cfg.OverMasque)
            {
                args.Add("--masque-sni");
                args.Add(string.IsNullOrWhiteSpace(cfg.MasqueSni) ? DefaultMasqueSni : cfg.MasqueSni);

                if (cfg.Transport == "h2")
                {
                    args.Add("--h2");
                    if (cfg.Fragment)
                    {
                        args.Add("--fragment");
                        AddOpt(args, "--fragment-size", cfg.FragmentSize);
                        AddOpt(args, "--fragment-delay", cfg.FragmentDelay);
                    }
                }
                else
                {
                    args.Add("--h3");
                }

                if (cfg.Ech)
                {
                    args.Add("--ech");
                    args.Add("auto");
                    args.Add("--ech-dns");
                    args.Add(string.IsNullOrWhiteSpace(cfg.EchDns) ? DefaultEchDns : cfg.EchDns);
                    args.Add("--ech-domain");
                    args.Add(string.IsNullOrWhiteSpace(cfg.EchDomain) ? DefaultEchDomain : cfg.EchDomain);
                }

                AppendFingerprintArgs(args, cfg.Fingerprint);

                if (!cfg.MasqueOverH2 && cfg.Opener != "auto")
                {
                    args.Add("--opener");
                    args.Add(cfg.Opener);
                }
            }

            if (cfg.HandshakeVia.Length == 2 && cfg.OverMasque && !cfg.MasqueOverH2)
                AddOpt(args, "--handshake-via", cfg.HandshakeVia);

            if (cfg.Protocol == "wg-over-masque")
            {
                AddOpt(args, "--peer", cfg.OuterHop);
                AddOpt(args, "--gool-peer", cfg.InnerHop);
                if (!string.IsNullOrWhiteSpace(cfg.Nat64) && !cfg.Nat64.Equals("auto", StringComparison.OrdinalIgnoreCase))
                    AddOpt(args, "--nat64", cfg.Nat64);
            }
            else if (cfg.TwoHops)
            {
                string hopPrefix = cfg.Protocol == "mim" ? "--mim" : "--wiw";
                AddOpt(args, $"{hopPrefix}-outer", cfg.OuterHop);
                AddOpt(args, $"{hopPrefix}-inner", cfg.InnerHop);
                if (string.IsNullOrWhiteSpace(cfg.OuterHop) && string.IsNullOrWhiteSpace(cfg.InnerHop))
                    args.Add($"{hopPrefix}-scan");
            }
            else if (!string.IsNullOrWhiteSpace(cfg.EndpointHost) && cfg.EndpointPort > 0)
            {
                string ep = cfg.EndpointHost.Contains(':') && !cfg.EndpointHost.StartsWith('[')
                    ? $"[{cfg.EndpointHost}]:{cfg.EndpointPort}"
                    : $"{cfg.EndpointHost}:{cfg.EndpointPort}";
                args.Add("--peer");
                args.Add(ep);
            }

            args.Add("--quick-reconnect");
        }

        if (cfg.Tor == "chain") args.Add("--tor");
        else if (cfg.Tor == "reverse") args.Add("--tor-reverse");
        else if (cfg.Tor == "only") args.Add("--tor-only");

        if (torBindPort.HasValue)
        {
            args.Add("--tor-bind");
            args.Add($"127.0.0.1:{torBindPort.Value}");
        }

        if (cfg.Tor != "off")
        {
            if (cfg.TorBridges == "first") args.Add("--tor-bridges");
            else if (cfg.TorBridges == "never") args.Add("--no-tor-bridges");
            else if (cfg.TorBridges == "own" && !string.IsNullOrWhiteSpace(cfg.BridgeLinesRaw))
            {
                foreach (var ln in cfg.BridgeLinesRaw.Split([';', '\r', '\n'], StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
                {
                    if (!ln.StartsWith('#') && !ln.StartsWith('-'))
                        AddOpt(args, "--tor-bridge", ln);
                }
            }
            if (cfg.TorBridges is "auto" or "first" && cfg.TorRelays != "auto")
                AddOpt(args, "--tor-relays", cfg.TorRelays);
        }

        if (cfg.Psiphon == "chain") args.Add("--psiphon");
        else if (cfg.Psiphon == "reverse") args.Add("--psiphon-reverse");
        else if (cfg.Psiphon == "only") args.Add("--psiphon-only");

        if (psiphonBindPort.HasValue)
        {
            args.Add("--psiphon-bind");
            args.Add($"127.0.0.1:{psiphonBindPort.Value}");
        }

        if (cfg.UsesPsiphon)
        {
            args.Add("--psiphon-mode");
            args.Add(cfg.PsiphonMode);
            if (cfg.PsiphonMode != "direct")
            {
                AddOpt(args, "--psiphon-cdn-ips", cfg.CdnIps);
                if (!string.IsNullOrWhiteSpace(cfg.CdnIps))
                    AddOpt(args, "--psiphon-cdn-sni", cfg.CdnSni);
                AddOpt(args, "--psiphon-cdn-sets", cfg.CdnSets);
            }
            if (cfg.Psiphon != "off" && cfg.Region.Length == 2)
                AddOpt(args, "--psiphon-region", cfg.Region);
            if (cfg.PsiphonTactics == "on") AddOpt(args, "--psiphon-tactics", "1");
            else if (cfg.PsiphonTactics == "off") AddOpt(args, "--psiphon-tactics", "0");

            if (cfg.PsiphonBundled && !string.IsNullOrWhiteSpace(psiphonEntriesFilePath) && File.Exists(psiphonEntriesFilePath))
            {
                args.Add("--psiphon-server-entries");
                args.Add(psiphonEntriesFilePath!);
            }
        }

        args.Add("--log-level");
        args.Add("info");
        return args;
    }

    private static bool CanReadWriteIfExists(string filePath)
    {
        try
        {
            if (!File.Exists(filePath))
                return true;
            using var fs = new FileStream(filePath, FileMode.Open, FileAccess.ReadWrite, FileShare.ReadWrite);
            return true;
        }
        catch
        {
            return false;
        }
    }

    private static string ResolvePrivilegeSafeSubdir(string baseDataDir, string prefix, string[] sentinelFiles)
    {
        bool isAdmin = AdminHelper.IsAdministrator();
        string primaryName = isAdmin ? $"{prefix}_elevated" : $"{prefix}_user";
        string primaryPath = Path.Combine(baseDataDir, primaryName);
        Directory.CreateDirectory(primaryPath);

        bool allAccessible = sentinelFiles.All(f => CanReadWriteIfExists(Path.Combine(primaryPath, f)));
        if (allAccessible)
            return primaryPath;

        // Self-heal if an existing directory ever got locked by a different Windows UAC token owner SID:
        // rename the locked directory aside (requires only parent directory permission) or allocate a fresh dir.
        try
        {
            string bak = $"{primaryPath}_locked_{DateTimeOffset.UtcNow.ToUnixTimeSeconds()}";
            Directory.Move(primaryPath, bak);
            Directory.CreateDirectory(primaryPath);
            return primaryPath;
        }
        catch
        {
            string fallback = Path.Combine(baseDataDir, $"{primaryName}_{Environment.UserName.GetHashCode():X8}");
            Directory.CreateDirectory(fallback);
            return fallback;
        }
    }

    public static ProcessStartInfo CreateStartInfo(
        string aetherExePath,
        string? psiphonExePath,
        string? lyrebirdExePath,
        string baseDataDir,
        IReadOnlyList<string> args)
    {
        // Isolate elevated (TUN/Admin) vs non-elevated (SystemProxy/User) state directories because
        // Rust Aether sets strict 0600-style owner-only Windows DACLs (BUILTIN\Administrators when elevated),
        // which otherwise causes "io: Access is denied. (os error 5)" after switching from TUN back to SystemProxy!
        string workDir = ResolvePrivilegeSafeSubdir(
            baseDataDir,
            "aether",
            ["aether.toml", "aether-masque.toml", "aether-wg.toml"]);
        string psiphonDir = ResolvePrivilegeSafeSubdir(
            baseDataDir,
            "psiphon",
            ["aether-psiphon.json"]);

        var psi = new ProcessStartInfo
        {
            FileName = aetherExePath,
            WorkingDirectory = workDir,
            CreateNoWindow = true,
            UseShellExecute = false,
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            StandardOutputEncoding = new UTF8Encoding(false),
            StandardErrorEncoding = new UTF8Encoding(false)
        };

        foreach (var a in args)
            psi.ArgumentList.Add(a);

        foreach (var k in psi.Environment.Keys.Where(k =>
                     k.StartsWith("AETHER_", StringComparison.OrdinalIgnoreCase) ||
                     k.Equals("RUST_LOG", StringComparison.OrdinalIgnoreCase)).ToList())
        {
            psi.Environment.Remove(k);
        }

        psi.Environment["AETHER_CONFIG"] = Path.Combine(workDir, "aether.toml");
        psi.Environment["AETHER_MASQUE_CONFIG"] = Path.Combine(workDir, "aether-masque.toml");
        psi.Environment["AETHER_WG_CONFIG"] = Path.Combine(workDir, "aether-wg.toml");
        psi.Environment["AETHER_PSIPHON_DIR"] = psiphonDir;
        psi.Environment["NO_COLOR"] = "1";

        if (!string.IsNullOrWhiteSpace(psiphonExePath) && File.Exists(psiphonExePath))
            psi.Environment["AETHER_PSIPHON_BIN"] = Path.GetFullPath(psiphonExePath);

        if (!string.IsNullOrWhiteSpace(lyrebirdExePath) && File.Exists(lyrebirdExePath))
        {
            string fullPt = Path.GetFullPath(lyrebirdExePath);
            psi.Environment["AETHER_TOR_PT"] = string.Join(";", TorTransports.Select(t => $"{t}={fullPt}"));
        }

        return psi;
    }

    public static async Task<bool> ProbesSocks5ReadyAsync(int port, CancellationToken ct)
    {
        try
        {
            using var tcp = new TcpClient();
            await tcp.ConnectAsync(IPAddress.Loopback, port, ct).AsTask().WaitAsync(TimeSpan.FromMilliseconds(450), ct);
            var stream = tcp.GetStream();
            await stream.WriteAsync(new byte[] { 0x05, 0x01, 0x00 }, ct);
            byte[] resp = new byte[2];
            int read = 0;
            while (read < 2)
            {
                int n = await stream.ReadAsync(resp.AsMemory(read, 2 - read), ct).AsTask().WaitAsync(TimeSpan.FromMilliseconds(600), ct);
                if (n <= 0) return false;
                read += n;
            }
            return resp[0] == 0x05 && resp[1] == 0x00;
        }
        catch
        {
            return false;
        }
    }

    public static string? UnpackVerifiedPsiphonEntries(byte[] packedBytes, string targetEntriesPath)
    {
        try
        {
            string jsonText;
            using (var ms = new MemoryStream(packedBytes, writable: false))
            using (var z = new ZLibStream(ms, CompressionMode.Decompress))
            using (var outMs = new MemoryStream())
            {
                z.CopyTo(outMs);
                jsonText = Encoding.UTF8.GetString(outMs.ToArray());
            }

            using var doc = JsonDocument.Parse(jsonText);
            var root = doc.RootElement;
            string data = root.GetProperty("data").GetString() ?? "";
            string keyDigest = root.GetProperty("signingPublicKeyDigest").GetString() ?? "";
            string signature = root.GetProperty("signature").GetString() ?? "";
            if (string.IsNullOrWhiteSpace(data) || string.IsNullOrWhiteSpace(keyDigest) || string.IsNullOrWhiteSpace(signature))
                return null;

            byte[] expectedDigest = SHA256.HashData(Encoding.ASCII.GetBytes(PsiphonSigningKey));
            if (!Convert.FromBase64String(keyDigest).AsSpan().SequenceEqual(expectedDigest))
                return null;

            using var rsa = RSA.Create();
            rsa.ImportSubjectPublicKeyInfo(Convert.FromBase64String(PsiphonSigningKey), out _);
            if (!rsa.VerifyData(Encoding.UTF8.GetBytes(data), Convert.FromBase64String(signature), HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1))
                return null;

            Directory.CreateDirectory(Path.GetDirectoryName(targetEntriesPath)!);
            string tmp = targetEntriesPath + "." + Environment.ProcessId + ".tmp";
            File.WriteAllText(tmp, data, new UTF8Encoding(false));
            File.Move(tmp, targetEntriesPath, overwrite: true);
            return targetEntriesPath;
        }
        catch
        {
            return File.Exists(targetEntriesPath) ? targetEntriesPath : null;
        }
    }

    private static void AppendFingerprintArgs(List<string> args, string fp)
    {
        switch (fp)
        {
            case "chrome-120":
                args.AddRange([
                    "--tls-ciphers", "ALL:!aPSK:!ECDSA+SHA1:!3DES",
                    "--tls-groups", "X25519:P-256:P-384",
                    "--tls-sigalgs", ChromeEightSigalgs,
                    "--tls-cert-compression", "brotli",
                    "--tls-alps", "old",
                    "--enable-ech-grease"
                ]);
                break;
            case "go":
                args.AddRange([
                    "--tls-ciphers", "ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305:ECDHE-ECDSA-AES128-SHA:ECDHE-RSA-AES128-SHA:ECDHE-ECDSA-AES256-SHA:ECDHE-RSA-AES256-SHA",
                    "--tls-groups", "X25519MLKEM768:X25519:P-256:P-384:P-521",
                    "--tls-sigalgs", "mldsa44:mldsa65:mldsa87:rsa_pss_rsae_sha256:ecdsa_secp256r1_sha256:ed25519:rsa_pss_rsae_sha384:rsa_pss_rsae_sha512:rsa_pkcs1_sha256:rsa_pkcs1_sha384:rsa_pkcs1_sha512:ecdsa_secp384r1_sha384:ecdsa_secp521r1_sha512",
                    "--disable-grease",
                    "--disable-session-ticket",
                    "--disable-extension-permutation"
                ]);
                break;
            default:
                // Official Chrome 2026 Post-Quantum ML-KEM + ML-DSA profile
                args.AddRange([
                    "--tls-ciphers", "ALL:!aPSK:!ECDSA+SHA1:!3DES",
                    "--tls-groups", "X25519MLKEM768:X25519:P-256:P-384",
                    "--tls-sigalgs", $"mldsa44:mldsa65:mldsa87:{ChromeEightSigalgs}",
                    "--enable-grease-sigalgs",
                    "--tls-cert-compression", "brotli",
                    "--tls-alps", "new",
                    "--tls-trust-anchors", ChromeTrustAnchors,
                    "--tls-server-padding", "6000",
                    "--enable-ech-grease"
                ]);
                break;
        }
    }

    private static void AddOpt(List<string> args, string flag, string? val)
    {
        if (!string.IsNullOrWhiteSpace(val) && !val.TrimStart().StartsWith('-'))
        {
            args.Add(flag);
            args.Add(val.Trim());
        }
    }

    private static string CleanValue(Dictionary<string, string> q, string key)
    {
        if (!q.TryGetValue(key, out var v) || string.IsNullOrWhiteSpace(v))
            return "";
        string t = v.Trim();
        return t.StartsWith('-') ? "" : t;
    }

    private static string NormIn(Dictionary<string, string> q, string key, string def, string[] allowed)
    {
        string v = CleanValue(q, key).ToLowerInvariant();
        return allowed.Contains(v) ? v : def;
    }

    private static string SafeUnescape(string s)
    {
        try { return Uri.UnescapeDataString(s.Replace("+", "%20")); }
        catch { return s; }
    }
}
