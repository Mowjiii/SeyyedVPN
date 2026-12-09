using System.Diagnostics;
using System.Net;
using System.Net.Sockets;

namespace WindRay.Services;

/// <summary>
/// Windscribe-style Firewall / Kill Switch using Windows Defender Firewall (netsh advfirewall).
/// Prevents non-VPN traffic leaks in System Proxy mode and locks outbound internet if tunnel drops unexpectedly.
/// </summary>
public static class KillSwitchManager
{
    private const string RuleNameBlockv4 = "WindRay_KS_BlockPublicV4";
    private const string RuleNameBlockv6 = "WindRay_KS_BlockPublicV6";

    // Public IPv4 ranges excluding loopback, RFC1918 private LANs, link-local, and multicast
    private static readonly (uint Start, uint End)[] PublicIpv4Ranges =
    [
        (IpToUint("1.0.0.0"),   IpToUint("9.255.255.255")),
        (IpToUint("11.0.0.0"),  IpToUint("126.255.255.255")),
        (IpToUint("128.0.0.0"), IpToUint("169.253.255.255")),
        (IpToUint("169.255.0.0"), IpToUint("172.15.255.255")),
        (IpToUint("172.32.0.0"), IpToUint("192.167.255.255")),
        (IpToUint("192.169.0.0"), IpToUint("223.255.255.255"))
    ];

    public static bool IsLocked { get; private set; }

    /// <summary>
    /// Locks public internet traffic while allowing LAN/Loopback and optionally the specified VPN Server IPs.
    /// Pass empty list to lock all public internet (e.g. when VPN crashes while Kill Switch is armed).
    /// </summary>
    public static async Task<bool> EnableFirewallLockAsync(IEnumerable<IPAddress>? allowedServerIps = null)
    {
        if (!AdminHelper.IsAdministrator())
            return false;

        await DisableFirewallLockAsync();

        var excludedV4 = new HashSet<uint>();
        if (allowedServerIps != null)
        {
            foreach (var ip in allowedServerIps)
            {
                if (ip.AddressFamily == AddressFamily.InterNetwork)
                    excludedV4.Add(IpToUint(ip));
            }
        }

        string remoteIpList = BuildExcludedRangeString(excludedV4);

        bool ok1 = await RunNetshAsync(
            $"advfirewall firewall add rule name=\"{RuleNameBlockv4}\" dir=out action=block protocol=any remoteip={remoteIpList} enable=yes");

        // Block global IPv6 leaks (2000::/3) when Kill Switch lock is active
        await RunNetshAsync(
            $"advfirewall firewall add rule name=\"{RuleNameBlockv6}\" dir=out action=block protocol=any remoteip=2000::/3 enable=yes");

        IsLocked = ok1;
        return ok1;
    }

    public static async Task DisableFirewallLockAsync()
    {
        IsLocked = false;
        if (!AdminHelper.IsAdministrator())
            return;

        await RunNetshAsync($"advfirewall firewall delete rule name=\"{RuleNameBlockv4}\"");
        await RunNetshAsync($"advfirewall firewall delete rule name=\"{RuleNameBlockv6}\"");
    }

    public static void DisableFirewallLockSync()
    {
        IsLocked = false;
        if (!AdminHelper.IsAdministrator())
            return;

        RunNetshSync($"advfirewall firewall delete rule name=\"{RuleNameBlockv4}\"");
        RunNetshSync($"advfirewall firewall delete rule name=\"{RuleNameBlockv6}\"");
    }

    public static bool IsAntiSanctionProxyIp(IPAddress ip)
    {
        if (ip.AddressFamily != AddressFamily.InterNetwork)
            return false;

        byte[] b = ip.GetAddressBytes();
        // Iranian ISP sinkholes (10.x.x.x), invalid 0.x/127.x, and local Shecan/Electro/Radar/403 SNI-proxy IPs
        // which MUST NEVER be mistaken for a real VLESS/VMess server IP!
        if (b[0] is 0 or 10 or 127) return true;
        if (b[0] == 185 && b[1] == 255 && b[2] is >= 88 and <= 91) return true; // Electro / 403 SNI proxy
        if (b[0] == 85 && b[1] == 208 && b[2] is 254 or 255) return true;       // Electro DNS/proxy
        if (b[0] == 178 && b[1] == 22 && b[2] == 122) return true;              // Shecan DNS
        if (b[0] == 185 && b[1] == 51 && b[2] == 200) return true;              // Shecan DNS/proxy
        if (b[0] == 78 && b[1] == 157 && b[2] == 42) return true;               // Electro DNS/proxy
        return false;
    }

    public static bool IsAntiSanctionProxyDns(string? ipStr)
    {
        if (string.IsNullOrWhiteSpace(ipStr)) return false;
        return IPAddress.TryParse(ipStr.Trim(), out var ip) && IsAntiSanctionProxyIp(ip);
    }

    public static async Task<List<IPAddress>> ResolveServerIpsAsync(string host)
    {
        var result = new List<IPAddress>();
        if (string.IsNullOrWhiteSpace(host)) return result;

        string cleanHost = host.Trim().Trim('[', ']');
        if (IPAddress.TryParse(cleanHost, out var directIp))
        {
            result.Add(directIp);
            return result;
        }

        // 1) Query direct clean global UDP DNS (8.8.8.8 & 1.1.1.1) FIRST so local Windows Shecan/Electro/ISP DNS
        // never returns poisoned 10.x.x.x or fake SNI-proxy IPs for VLESS Reality / WS servers.
        var v4Tasks = new[]
        {
            QueryUdpDnsRecordsAsync(cleanHost, "8.8.8.8", qType: 1),
            QueryUdpDnsRecordsAsync(cleanHost, "1.1.1.1", qType: 1)
        };
        var v4Batch = await Task.WhenAll(v4Tasks);
        foreach (var list in v4Batch)
        {
            foreach (var ip in list)
            {
                if (!IsAntiSanctionProxyIp(ip) && !result.Contains(ip))
                    result.Add(ip);
            }
        }

        // 2) Also check AAAA (IPv6, qType=28) so IPv6-only servers (e.g. grman.1406.info / testy.1406.info) are accurately detected & resolved
        if (result.Count == 0)
        {
            var v6Tasks = new[]
            {
                QueryUdpDnsRecordsAsync(cleanHost, "8.8.8.8", qType: 28),
                QueryUdpDnsRecordsAsync(cleanHost, "1.1.1.1", qType: 28)
            };
            var v6Batch = await Task.WhenAll(v6Tasks);
            foreach (var list in v6Batch)
            {
                foreach (var ip in list)
                {
                    if (!IPAddress.IsLoopback(ip) && !result.Contains(ip))
                        result.Add(ip);
                }
            }
        }

        // 3) Fallback to OS DNS filtered against sinkholes & SNI proxies
        if (result.Count == 0)
        {
            try
            {
                var addrs = await Dns.GetHostAddressesAsync(cleanHost);
                foreach (var ip in addrs)
                {
                    if (!IPAddress.IsLoopback(ip) && !IsAntiSanctionProxyIp(ip) && !result.Contains(ip))
                        result.Add(ip);
                }
            }
            catch
            {
                // Fallback empty
            }
        }

        return result;
    }

    private static async Task<List<IPAddress>> QueryUdpDnsRecordsAsync(string domain, string dnsServerIp, ushort qType)
    {
        var found = new List<IPAddress>();
        try
        {
            using var ms = new System.IO.MemoryStream(96);
            ushort txId = (ushort)Random.Shared.Next(1, 65535);
            ms.WriteByte((byte)(txId >> 8));
            ms.WriteByte((byte)(txId & 0xFF));
            ms.Write([0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00]);

            foreach (string label in domain.Trim('.').Split('.', StringSplitOptions.RemoveEmptyEntries))
            {
                byte[] lb = System.Text.Encoding.ASCII.GetBytes(label);
                if (lb.Length is 0 or > 63) return found;
                ms.WriteByte((byte)lb.Length);
                ms.Write(lb);
            }
            ms.WriteByte(0);
            ms.WriteByte((byte)(qType >> 8));
            ms.WriteByte((byte)(qType & 0xFF));
            ms.Write([0x00, 0x01]); // IN

            byte[] query = ms.ToArray();
            using var udp = new UdpClient(AddressFamily.InterNetwork);
            using var cts = new CancellationTokenSource(1350);
            await udp.SendAsync(query, new IPEndPoint(IPAddress.Parse(dnsServerIp), 53), cts.Token);
            var recv = await udp.ReceiveAsync(cts.Token);
            byte[] buf = recv.Buffer;
            if (buf.Length < 12) return found;

            int qdCount = (buf[4] << 8) | buf[5];
            int anCount = (buf[6] << 8) | buf[7];
            if (anCount <= 0) return found;

            int offset = 12;
            for (int q = 0; q < qdCount; q++)
            {
                offset = SkipDnsName(buf, offset) + 4;
                if (offset > buf.Length) return found;
            }

            for (int a = 0; a < anCount; a++)
            {
                if (offset + 10 > buf.Length) break;
                offset = SkipDnsName(buf, offset);
                if (offset + 10 > buf.Length) break;

                int rType = (buf[offset] << 8) | buf[offset + 1];
                int rdLen = (buf[offset + 8] << 8) | buf[offset + 9];
                offset += 10;
                if (offset + rdLen > buf.Length) break;

                if (rType == 1 && rdLen == 4)
                {
                    var ip = new IPAddress(buf.AsSpan(offset, 4));
                    if (!IsAntiSanctionProxyIp(ip))
                        found.Add(ip);
                }
                else if (rType == 28 && rdLen == 16)
                {
                    var ip6 = new IPAddress(buf.AsSpan(offset, 16));
                    if (!IPAddress.IsLoopback(ip6))
                        found.Add(ip6);
                }
                offset += rdLen;
            }
        }
        catch
        {
            // Ignore UDP DNS timeout
        }
        return found;
    }

    private static int SkipDnsName(byte[] buf, int offset)
    {
        int jumps = 0;
        while (offset < buf.Length && jumps++ < 32)
        {
            int len = buf[offset];
            if (len == 0) return offset + 1;
            if ((len & 0xC0) == 0xC0) return offset + 2;
            offset += 1 + len;
        }
        return buf.Length;
    }

    private static string BuildExcludedRangeString(HashSet<uint> excludedIps)
    {
        var segments = new List<(uint Start, uint End)>(PublicIpv4Ranges);

        foreach (uint ex in excludedIps.OrderBy(x => x))
        {
            var next = new List<(uint Start, uint End)>();
            foreach (var (s, e) in segments)
            {
                if (ex < s || ex > e)
                {
                    next.Add((s, e));
                }
                else
                {
                    if (ex > s) next.Add((s, ex - 1));
                    if (ex < e) next.Add((ex + 1, e));
                }
            }
            segments = next;
        }

        return string.Join(",", segments.Select(seg =>
            seg.Start == seg.End
                ? UintToIp(seg.Start)
                : $"{UintToIp(seg.Start)}-{UintToIp(seg.End)}"));
    }

    private static uint IpToUint(string ip) => IpToUint(IPAddress.Parse(ip));

    private static uint IpToUint(IPAddress ip)
    {
        byte[] b = ip.GetAddressBytes();
        return ((uint)b[0] << 24) | ((uint)b[1] << 16) | ((uint)b[2] << 8) | b[3];
    }

    private static string UintToIp(uint val)
        => $"{(val >> 24) & 0xFF}.{(val >> 16) & 0xFF}.{(val >> 8) & 0xFF}.{val & 0xFF}";

    private static async Task<bool> RunNetshAsync(string args)
    {
        try
        {
            var psi = new ProcessStartInfo
            {
                FileName = "netsh",
                Arguments = args,
                CreateNoWindow = true,
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            using var proc = Process.Start(psi);
            if (proc == null) return false;
            await proc.WaitForExitAsync();
            return proc.ExitCode == 0;
        }
        catch
        {
            return false;
        }
    }

    private static void RunNetshSync(string args)
    {
        try
        {
            var psi = new ProcessStartInfo
            {
                FileName = "netsh",
                Arguments = args,
                CreateNoWindow = true,
                UseShellExecute = false
            };
            using var proc = Process.Start(psi);
            proc?.WaitForExit(3000);
        }
        catch
        {
            // Ignore
        }
    }
}
