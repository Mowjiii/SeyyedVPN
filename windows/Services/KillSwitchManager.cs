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

    public static async Task<List<IPAddress>> ResolveServerIpsAsync(string host)
    {
        var result = new List<IPAddress>();
        if (string.IsNullOrWhiteSpace(host)) return result;

        if (IPAddress.TryParse(host, out var directIp))
        {
            result.Add(directIp);
            return result;
        }

        try
        {
            var addrs = await Dns.GetHostAddressesAsync(host);
            result.AddRange(addrs);
        }
        catch
        {
            // Fallback empty
        }

        return result;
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
