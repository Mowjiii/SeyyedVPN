using System.Collections.Concurrent;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.Json.Serialization.Metadata;
using WindRay.Models;

namespace WindRay.Services;

public class AccountQuotaInfo
{
    [JsonPropertyName("app_username")] public string AppUsername { get; set; } = "";
    [JsonPropertyName("pg_username")] public string PgUsername { get; set; } = "";
    [JsonPropertyName("status")] public string Status { get; set; } = "active";
    [JsonPropertyName("used_bytes")] public long UsedBytes { get; set; }
    [JsonPropertyName("total_bytes")] public long TotalBytes { get; set; }
    [JsonPropertyName("expire_unix")] public long ExpireUnix { get; set; }
    [JsonPropertyName("max_devices")] public int MaxDevices { get; set; } = 3;
    [JsonPropertyName("is_sub_user")] public bool IsSubUser { get; set; }
    [JsonPropertyName("can_manage_sub_users")] public bool CanManageSubUsers { get; set; } = true;
    [JsonPropertyName("max_sub_users")] public int MaxSubUsers { get; set; } = 3;
    [JsonPropertyName("active_sub_users_count")] public int ActiveSubUsersCount { get; set; }
    [JsonPropertyName("allocated_to_subs_bytes")] public long AllocatedToSubsBytes { get; set; }
    [JsonPropertyName("deleted_subs_used_bytes")] public long DeletedSubsUsedBytes { get; set; }
    [JsonPropertyName("raw_plan_total_bytes")] public long RawPlanTotalBytes { get; set; }
    [JsonPropertyName("raw_plan_used_bytes")] public long RawPlanUsedBytes { get; set; }
    [JsonPropertyName("adblock_enabled")] public bool AdblockEnabled { get; set; }
    [JsonPropertyName("family_safe_enabled")] public bool FamilySafeEnabled { get; set; }
    [JsonPropertyName("sub_url")] public string SubUrl { get; set; } = "";
}

public class SubUserActiveDeviceDto
{
    [JsonPropertyName("device_code")] public string DeviceCode { get; set; } = "";
    [JsonPropertyName("device_model")] public string DeviceModel { get; set; } = "";
    [JsonPropertyName("platform")] public string Platform { get; set; } = "";
    [JsonPropertyName("os_version")] public string OsVersion { get; set; } = "";
    [JsonPropertyName("app_version")] public string AppVersion { get; set; } = "";
    [JsonPropertyName("is_online_now")] public bool IsOnlineNow { get; set; }
}

public class SubUserItemDto
{
    [JsonPropertyName("id")] public int Id { get; set; }
    [JsonPropertyName("username")] public string Username { get; set; } = "";
    [JsonPropertyName("note")] public string Note { get; set; } = "";
    [JsonPropertyName("quota_bytes")] public long QuotaBytes { get; set; }
    [JsonPropertyName("used_bytes")] public long UsedBytes { get; set; }
    [JsonPropertyName("android_bytes")] public long AndroidBytes { get; set; }
    [JsonPropertyName("windows_bytes")] public long WindowsBytes { get; set; }
    [JsonPropertyName("connected_seconds")] public long ConnectedSeconds { get; set; }
    [JsonPropertyName("is_blocked")] public bool IsBlocked { get; set; }
    [JsonPropertyName("adblock_enabled")] public bool AdblockEnabled { get; set; }
    [JsonPropertyName("family_safe_enabled")] public bool FamilySafeEnabled { get; set; }
    [JsonPropertyName("active_device")] public SubUserActiveDeviceDto? ActiveDevice { get; set; }
}

public class SubUsersOverviewDto
{
    [JsonPropertyName("ok")] public bool Ok { get; set; }
    [JsonPropertyName("max_sub_users")] public int MaxSubUsers { get; set; }
    [JsonPropertyName("active_sub_users_count")] public int ActiveSubUsersCount { get; set; }
    [JsonPropertyName("is_unlimited_plan")] public bool IsUnlimitedPlan { get; set; }
    [JsonPropertyName("raw_plan_total_bytes")] public long RawPlanTotalBytes { get; set; }
    [JsonPropertyName("raw_plan_used_bytes")] public long RawPlanUsedBytes { get; set; }
    [JsonPropertyName("owner_effective_total_bytes")] public long OwnerEffectiveTotalBytes { get; set; }
    [JsonPropertyName("owner_personal_used_bytes")] public long OwnerPersonalUsedBytes { get; set; }
    [JsonPropertyName("allocated_to_subs_bytes")] public long AllocatedToSubsBytes { get; set; }
    [JsonPropertyName("deleted_subs_used_bytes")] public long DeletedSubsUsedBytes { get; set; }
    [JsonPropertyName("max_allocatable_new_bytes")] public long MaxAllocatableNewBytes { get; set; }
    [JsonPropertyName("sub_users")] public List<SubUserItemDto> SubUsers { get; set; } = [];
}

public class CloudDeviceUsageDto
{
    [JsonPropertyName("device_code")] public string DeviceCode { get; set; } = "";
    [JsonPropertyName("platform")] public string Platform { get; set; } = "windows";
    [JsonPropertyName("device_model")] public string DeviceModel { get; set; } = "";
    [JsonPropertyName("os_version")] public string OsVersion { get; set; } = "";
    [JsonPropertyName("down_bytes")] public long DownBytes { get; set; }
    [JsonPropertyName("up_bytes")] public long UpBytes { get; set; }
    [JsonPropertyName("total_bytes")] public long TotalBytes { get; set; }
    [JsonPropertyName("connected_seconds")] public long ConnectedSeconds { get; set; }
    [JsonPropertyName("is_online_now")] public bool IsOnlineNow { get; set; }
    [JsonPropertyName("is_current_device")] public bool IsCurrentDevice { get; set; }
}

public class CloudPlatformSplitDto
{
    [JsonPropertyName("down_bytes")] public long DownBytes { get; set; }
    [JsonPropertyName("up_bytes")] public long UpBytes { get; set; }
    [JsonPropertyName("total_bytes")] public long TotalBytes { get; set; }
    [JsonPropertyName("connected_seconds")] public long ConnectedSeconds { get; set; }
}

public class CloudPlatformsBundleDto
{
    [JsonPropertyName("android")] public CloudPlatformSplitDto Android { get; set; } = new();
    [JsonPropertyName("windows")] public CloudPlatformSplitDto Windows { get; set; } = new();
    [JsonPropertyName("combined")] public CloudPlatformSplitDto Combined { get; set; } = new();
}

public class CloudGrandPlatformsDto
{
    [JsonPropertyName("android")] public long Android { get; set; }
    [JsonPropertyName("windows")] public long Windows { get; set; }
    [JsonPropertyName("combined")] public long Combined { get; set; }
    [JsonPropertyName("connected_seconds")] public long ConnectedSeconds { get; set; }
}

public class CloudUsageOverviewDto
{
    [JsonPropertyName("ok")] public bool Ok { get; set; }
    [JsonPropertyName("is_sub_user")] public bool IsSubUser { get; set; }
    [JsonPropertyName("username")] public string Username { get; set; } = "";
    [JsonPropertyName("quota_bytes")] public long QuotaBytes { get; set; }
    [JsonPropertyName("used_bytes")] public long UsedBytes { get; set; }
    [JsonPropertyName("raw_plan_total_bytes")] public long RawPlanTotalBytes { get; set; }
    [JsonPropertyName("raw_plan_used_bytes")] public long RawPlanUsedBytes { get; set; }
    [JsonPropertyName("allocated_to_subs_bytes")] public long AllocatedToSubsBytes { get; set; }
    [JsonPropertyName("deleted_subs_used_bytes")] public long DeletedSubsUsedBytes { get; set; }
    [JsonPropertyName("max_sub_users")] public int MaxSubUsers { get; set; }
    [JsonPropertyName("this_device")] public CloudDeviceUsageDto? ThisDevice { get; set; }
    [JsonPropertyName("platforms")] public CloudPlatformsBundleDto Platforms { get; set; } = new();
    [JsonPropertyName("grand_platforms")] public CloudGrandPlatformsDto? GrandPlatforms { get; set; }
    [JsonPropertyName("my_devices")] public List<CloudDeviceUsageDto> MyDevices { get; set; } = [];
    [JsonPropertyName("sub_users_usage")] public List<SubUserItemDto> SubUsersUsage { get; set; } = [];
}

public class AnnouncementDto
{
    [JsonPropertyName("id")] public int Id { get; set; }
    [JsonPropertyName("title_fa")] public string TitleFa { get; set; } = "";
    [JsonPropertyName("title_en")] public string TitleEn { get; set; } = "";
    [JsonPropertyName("body_fa")] public string BodyFa { get; set; } = "";
    [JsonPropertyName("body_en")] public string BodyEn { get; set; } = "";
}

public class SyncResultDto
{
    [JsonPropertyName("session_token")] public string SessionToken { get; set; } = "";
    [JsonPropertyName("account")] public AccountQuotaInfo? Account { get; set; }
    [JsonPropertyName("encrypted_payload")] public string EncryptedPayload { get; set; } = "";
    [JsonPropertyName("servers_rev")] public long ServersRev { get; set; }
    [JsonPropertyName("announcements")] public List<AnnouncementDto> Announcements { get; set; } = [];
}

public sealed class IspHealthBadgeDto
{
    [JsonPropertyName("status")] public string Status { get; set; } = "";
    [JsonPropertyName("avg_ms")] public int AvgMs { get; set; }
    [JsonPropertyName("success_rate")] public double SuccessRate { get; set; }
    [JsonPropertyName("samples")] public int Samples { get; set; }
    [JsonPropertyName("label_fa")] public string LabelFa { get; set; } = "";
    [JsonPropertyName("label_en")] public string LabelEn { get; set; } = "";
}

public sealed class IspHealthResponseDto
{
    [JsonPropertyName("ok")] public bool Ok { get; set; }
    [JsonPropertyName("isp_id")] public string IspId { get; set; } = "";
    [JsonPropertyName("servers")] public Dictionary<string, IspHealthBadgeDto> Servers { get; set; } = new();
}

public sealed class RadarRouteStatDto
{
    [JsonPropertyName("route_type")] public string RouteType { get; set; } = "";
    [JsonPropertyName("label_fa")] public string LabelFa { get; set; } = "";
    [JsonPropertyName("label_en")] public string LabelEn { get; set; } = "";
    [JsonPropertyName("ok_count")] public int OkCount { get; set; }
    [JsonPropertyName("total_count")] public int TotalCount { get; set; }
    [JsonPropertyName("unique_devices")] public int UniqueDevices { get; set; }
    [JsonPropertyName("success_rate")] public double SuccessRate { get; set; }
    [JsonPropertyName("last_ok_at")] public string LastOkAt { get; set; } = "";
    [JsonPropertyName("last_ok_ago_sec")] public long? LastOkAgoSec { get; set; }
    [JsonPropertyName("enough_data")] public bool EnoughData { get; set; }
    [JsonPropertyName("recommended")] public bool Recommended { get; set; }
}

public sealed class RadarActiveLinkDto
{
    [JsonPropertyName("server_key")] public string ServerKey { get; set; } = "";
    [JsonPropertyName("country_code")] public string CountryCode { get; set; } = "";
    [JsonPropertyName("protocol")] public string Protocol { get; set; } = "VLESS";
    [JsonPropertyName("name_fa")] public string NameFa { get; set; } = "";
    [JsonPropertyName("name_en")] public string NameEn { get; set; } = "";
    [JsonPropertyName("online_count")] public int OnlineCount { get; set; }
    [JsonPropertyName("success_rate")] public double SuccessRate { get; set; }
    [JsonPropertyName("avg_ms")] public int AvgMs { get; set; }
    [JsonPropertyName("traffic_multiplier")] public double TrafficMultiplier { get; set; } = 1.0;
    [JsonPropertyName("passed_bytes")] public long PassedBytes { get; set; }
    [JsonPropertyName("down_bytes")] public long DownBytes { get; set; }
    [JsonPropertyName("up_bytes")] public long UpBytes { get; set; }
    [JsonPropertyName("server_total_bytes")] public long ServerTotalBytes { get; set; }
}

public sealed class RadarIspCardDto
{
    [JsonPropertyName("isp_id")] public string IspId { get; set; } = "";
    [JsonPropertyName("name_fa")] public string NameFa { get; set; } = "";
    [JsonPropertyName("name_en")] public string NameEn { get; set; } = "";
    [JsonPropertyName("category")] public string Category { get; set; } = "broadband";
    [JsonPropertyName("status")] public string Status { get; set; } = "";
    [JsonPropertyName("status_fa")] public string StatusFa { get; set; } = "";
    [JsonPropertyName("status_en")] public string StatusEn { get; set; } = "";
    [JsonPropertyName("online_count")] public int OnlineCount { get; set; }
    [JsonPropertyName("share_pct")] public double SharePct { get; set; }
    [JsonPropertyName("connected_servers_count")] public int ConnectedServersCount { get; set; }
    [JsonPropertyName("total_passed_bytes")] public long TotalPassedBytes { get; set; }
    [JsonPropertyName("total_down_bytes")] public long TotalDownBytes { get; set; }
    [JsonPropertyName("total_up_bytes")] public long TotalUpBytes { get; set; }
    [JsonPropertyName("active_links")] public List<RadarActiveLinkDto> ActiveLinks { get; set; } = [];
}

public sealed class RouteRadarResponseDto
{
    [JsonPropertyName("ok")] public bool Ok { get; set; }
    [JsonPropertyName("user_isp_id")] public string UserIspId { get; set; } = "";
    [JsonPropertyName("verdict_fa")] public string VerdictFa { get; set; } = "";
    [JsonPropertyName("verdict_en")] public string VerdictEn { get; set; } = "";
    [JsonPropertyName("total_online")] public int TotalOnline { get; set; }
    [JsonPropertyName("active_isps_count")] public int ActiveIspsCount { get; set; }
    [JsonPropertyName("total_passed_bytes")] public long TotalPassedBytes { get; set; }
    [JsonPropertyName("top_isp_id")] public string TopIspId { get; set; } = "";
    [JsonPropertyName("top_isp_fa")] public string TopIspFa { get; set; } = "";
    [JsonPropertyName("top_isp_en")] public string TopIspEn { get; set; } = "";
    [JsonPropertyName("top_isp_online")] public int TopIspOnline { get; set; }
    [JsonPropertyName("top_isp_share_pct")] public double TopIspSharePct { get; set; }
    [JsonPropertyName("user_isp")] public RadarIspCardDto? UserIsp { get; set; }
    [JsonPropertyName("other_isps")] public List<RadarIspCardDto> OtherIsps { get; set; } = [];
}

public class UpdateCheckDto
{
    [JsonPropertyName("has_update")] public bool HasUpdate { get; set; }
    [JsonPropertyName("is_force")] public bool IsForce { get; set; }
    [JsonPropertyName("version_name")] public string VersionName { get; set; } = "";
    [JsonPropertyName("version_code")] public int VersionCode { get; set; }
    [JsonPropertyName("download_url")] public string DownloadUrl { get; set; } = "";
    [JsonPropertyName("portable_download_url")] public string PortableDownloadUrl { get; set; } = "";
    [JsonPropertyName("github_download_url")] public string GithubDownloadUrl { get; set; } = "";
    [JsonPropertyName("github_portable_download_url")] public string GithubPortableDownloadUrl { get; set; } = "";
    [JsonPropertyName("changelog_fa")] public string ChangelogFa { get; set; } = "";
    [JsonPropertyName("changelog_en")] public string ChangelogEn { get; set; } = "";
    [JsonPropertyName("announcements")] public List<AnnouncementDto> Announcements { get; set; } = [];

    public string ResolveSiteUrl(bool isInstalledEdition)
    {
        if (!isInstalledEdition && !string.IsNullOrWhiteSpace(PortableDownloadUrl))
            return PortableDownloadUrl.Trim();
        if (!string.IsNullOrWhiteSpace(DownloadUrl))
            return DownloadUrl.Trim();
        if (!string.IsNullOrWhiteSpace(VersionName) && VersionCode > 0)
        {
            string kind = isInstalledEdition ? "Setup" : "Portable";
            return $"{BackendApiClient.ApiBaseUrl}/downloads/SeyyedVPN-{kind}-v{VersionName}-code{VersionCode}.exe";
        }
        return "";
    }

    public string ResolveGithubUrl(bool isInstalledEdition)
    {
        if (!isInstalledEdition && !string.IsNullOrWhiteSpace(GithubPortableDownloadUrl))
            return GithubPortableDownloadUrl.Trim();
        if (isInstalledEdition && !string.IsNullOrWhiteSpace(GithubDownloadUrl))
            return GithubDownloadUrl.Trim();
        if (!string.IsNullOrWhiteSpace(VersionName) && VersionCode > 0)
        {
            string kind = isInstalledEdition ? "Setup" : "Portable";
            return $"https://github.com/Mowjiii/SeyyedVPN/releases/download/v{VersionName}/SeyyedVPN-{kind}-v{VersionName}-code{VersionCode}.exe";
        }
        return "";
    }
}

public sealed class SessionRevokedException(string message) : InvalidOperationException(message);

public class BackendApiClient
{
    public const string ApiBaseUrl = "https://api.itcenter.blog";
    private static readonly string TransportPepper = ResolveCompiledPepper();

    private static string ResolveCompiledPepper()
    {
        var attrs = typeof(BackendApiClient).Assembly.GetCustomAttributes(typeof(System.Reflection.AssemblyMetadataAttribute), false);
        foreach (System.Reflection.AssemblyMetadataAttribute attr in attrs)
        {
            if (attr.Key == "SeyyedVpnPepper" && !string.IsNullOrWhiteSpace(attr.Value))
                return attr.Value;
        }
        return "OPEN_SOURCE_DEV_PEPPER";
    }

    private static readonly JsonSerializerOptions JsonOpts = new()
    {
        PropertyNameCaseInsensitive = true,
        NumberHandling = JsonNumberHandling.AllowReadingFromString,
        TypeInfoResolver = new DefaultJsonTypeInfoResolver()
    };

    private static readonly ConcurrentDictionary<string, (IPAddress Ip, DateTime ExpiresUtc)> DnsCache = new(StringComparer.OrdinalIgnoreCase);

    private static readonly HttpClient DohHttp = new(new SocketsHttpHandler { UseProxy = false, ConnectTimeout = TimeSpan.FromSeconds(3.5) })
    {
        Timeout = TimeSpan.FromSeconds(4)
    };

    private static readonly HttpClient Http = CreateResilientHttpClient(TimeSpan.FromSeconds(26), useProxy: true);

    private static readonly HttpClient DirectHttp = CreateResilientHttpClient(TimeSpan.FromSeconds(12), useProxy: false);

    public static HttpClient CreateResilientHttpClient(TimeSpan timeout, bool useProxy = true)
    {
        var handler = new SocketsHttpHandler
        {
            UseProxy = useProxy,
            AutomaticDecompression = System.Net.DecompressionMethods.All,
            PooledConnectionLifetime = TimeSpan.FromMinutes(3),
            ConnectCallback = async (ctx, ct) =>
            {
                string host = ctx.DnsEndPoint.Host;
                int port = ctx.DnsEndPoint.Port;
                IPAddress targetIp = await ResolveHostResilientAsync(host, ct);

                var socket = new Socket(targetIp.AddressFamily, SocketType.Stream, ProtocolType.Tcp)
                {
                    NoDelay = true
                };
                try
                {
                    await socket.ConnectAsync(new IPEndPoint(targetIp, port), ct);
                    return new NetworkStream(socket, ownsSocket: true);
                }
                catch
                {
                    socket.Dispose();
                    DnsCache.TryRemove(host, out _);
                    throw;
                }
            }
        };
        return new HttpClient(handler) { Timeout = timeout };
    }

    private static bool IsValidPublicIp(IPAddress ip)
    {
        if (IPAddress.IsLoopback(ip) || ip.Equals(IPAddress.Any) || ip.Equals(IPAddress.IPv6Any))
            return false;
        if (ip.AddressFamily == AddressFamily.InterNetwork)
        {
            byte[] b = ip.GetAddressBytes();
            // Reject Iranian ISP DNS-poisoning sinkholes (10.x.x.x) and link-local/0.x
            if (b[0] is 0 or 10 or 127) return false;
            if (b[0] == 169 && b[1] == 254) return false;
        }
        return true;
    }

    public static Task PrewarmApiDnsAsync()
    {
        return Task.Run(async () =>
        {
            try
            {
                string host = new Uri(ApiBaseUrl).Host;
                using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(3.5));
                await ResolveHostResilientAsync(host, cts.Token);
            }
            catch { }
        });
    }

    private static async Task<IPAddress> ResolveHostResilientAsync(string host, CancellationToken ct)
    {
        if (IPAddress.TryParse(host, out var literal))
            return literal;

        if (DnsCache.TryGetValue(host, out var cached) && cached.ExpiresUtc > DateTime.UtcNow)
            return cached.Ip;

        // 1) Race fast OS DNS + parallel direct UDP DNS (8.8.8.8, 1.1.1.1, anti-sanction) so poisoned ISP DNS NEVER stalls login!
        using var raceCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        var osTask = Task.Run<IPAddress?>(async () =>
        {
            try
            {
                var osAddrs = await Dns.GetHostAddressesAsync(host, raceCts.Token).WaitAsync(TimeSpan.FromMilliseconds(900), raceCts.Token);
                return osAddrs.FirstOrDefault(a => a.AddressFamily == AddressFamily.InterNetwork && IsValidPublicIp(a))
                       ?? osAddrs.FirstOrDefault(IsValidPublicIp);
            }
            catch { return null; }
        }, raceCts.Token);

        var udpResolvers = new[] { "8.8.8.8", "1.1.1.1", "85.208.254.239", "178.22.122.100" };
        var raceTasks = new List<Task<IPAddress?>>(udpResolvers.Length + 1) { osTask };
        foreach (string resolver in udpResolvers)
        {
            string r = resolver;
            raceTasks.Add(Task.Run<IPAddress?>(async () =>
            {
                var ip = await QueryUdpDnsARecordAsync(host, r, raceCts.Token);
                return (ip != null && IsValidPublicIp(ip)) ? ip : null;
            }, raceCts.Token));
        }

        while (raceTasks.Count > 0)
        {
            var finished = await Task.WhenAny(raceTasks);
            raceTasks.Remove(finished);
            try
            {
                var winner = await finished;
                if (winner != null && IsValidPublicIp(winner))
                {
                    raceCts.Cancel();
                    DnsCache[host] = (winner, DateTime.UtcNow.AddMinutes(12));
                    return winner;
                }
            }
            catch { }
        }

        // 3) DNS-over-HTTPS (DoH JSON over direct IP 1.1.1.1 / 8.8.8.8)
        foreach (string dohUrl in new[]
        {
            $"https://1.1.1.1/dns-query?name={Uri.EscapeDataString(host)}&type=A",
            $"https://8.8.8.8/resolve?name={Uri.EscapeDataString(host)}&type=A"
        })
        {
            try
            {
                using var req = new HttpRequestMessage(HttpMethod.Get, dohUrl);
                req.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/dns-json"));
                using var resp = await DohHttp.SendAsync(req, ct);
                if (!resp.IsSuccessStatusCode) continue;
                using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync(ct));
                if (doc.RootElement.TryGetProperty("Answer", out var ansArr))
                {
                    foreach (var ans in ansArr.EnumerateArray())
                    {
                        if (ans.TryGetProperty("type", out var t) && t.GetInt32() == 1 &&
                            ans.TryGetProperty("data", out var d) &&
                            IPAddress.TryParse(d.GetString(), out var dohIp) &&
                            IsValidPublicIp(dohIp))
                        {
                            DnsCache[host] = (dohIp, DateTime.UtcNow.AddMinutes(10));
                            return dohIp;
                        }
                    }
                }
            }
            catch { }
        }

        // Final fallback to standard OS exception
        var fallback = await Dns.GetHostAddressesAsync(host, ct);
        return fallback[0];
    }

    private static async Task<IPAddress?> QueryUdpDnsARecordAsync(string domain, string dnsServerIp, CancellationToken ct)
    {
        try
        {
            using var udp = new UdpClient();
            var pkt = new List<byte>(64)
            {
                0xAB, 0xCD, // ID
                0x01, 0x00, // Standard recursive query
                0x00, 0x01, // QDCOUNT = 1
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00
            };
            foreach (var label in domain.Trim('.').Split('.'))
            {
                byte[] lb = Encoding.ASCII.GetBytes(label);
                pkt.Add((byte)lb.Length);
                pkt.AddRange(lb);
            }
            pkt.Add(0x00);
            pkt.AddRange([0x00, 0x01, 0x00, 0x01]); // QTYPE=A, QCLASS=IN

            byte[] queryBytes = [.. pkt];
            var ep = new IPEndPoint(IPAddress.Parse(dnsServerIp), 53);
            await udp.SendAsync(queryBytes, ep, ct);

            var recv = await udp.ReceiveAsync(ct).AsTask().WaitAsync(TimeSpan.FromMilliseconds(1400), ct);
            byte[] buf = recv.Buffer;
            if (buf.Length < 12) return null;
            int qdCount = (buf[4] << 8) | buf[5];
            int anCount = (buf[6] << 8) | buf[7];
            if (anCount <= 0) return null;

            int offset = 12;
            for (int q = 0; q < qdCount; q++)
            {
                offset = SkipDnsName(buf, offset);
                offset += 4;
            }
            for (int a = 0; a < anCount && offset + 10 <= buf.Length; a++)
            {
                offset = SkipDnsName(buf, offset);
                if (offset + 10 > buf.Length) break;
                int rType = (buf[offset] << 8) | buf[offset + 1];
                int rdLen = (buf[offset + 8] << 8) | buf[offset + 9];
                offset += 10;
                if (offset + rdLen > buf.Length) break;
                if (rType == 1 && rdLen == 4)
                {
                    return new IPAddress(buf.AsSpan(offset, 4));
                }
                offset += rdLen;
            }
        }
        catch { }
        return null;
    }

    private static int SkipDnsName(byte[] buf, int offset)
    {
        while (offset < buf.Length)
        {
            byte len = buf[offset];
            if (len == 0) return offset + 1;
            if ((len & 0xC0) == 0xC0) return offset + 2;
            offset += 1 + len;
        }
        return offset;
    }

    private static string _radarIspId = "";
    private static string _radarServerKey = "";
    private static string _radarRouteType = "";
    private static bool _radarOptIn = true;

    public static void SetActiveRadarContext(string? ispId, string? serverKey, string? routeType, bool optIn)
    {
        _radarIspId = (ispId ?? "").Trim().ToLowerInvariant();
        _radarServerKey = (serverKey ?? "").Trim();
        _radarRouteType = (routeType ?? "").Trim().ToLowerInvariant();
        _radarOptIn = optIn;
    }

    public static string ComputeRadarReporterHash(string deviceId)
    {
        if (string.IsNullOrWhiteSpace(deviceId)) return "";
        string dayKey = DateTime.UtcNow.ToString("yyyy-MM-dd", System.Globalization.CultureInfo.InvariantCulture);
        byte[] digest = System.Security.Cryptography.SHA256.HashData(
            Encoding.UTF8.GetBytes($"seyyedvpn-radar-v1|{dayKey}|{deviceId.Trim()}"));
        return Convert.ToHexString(digest).ToLowerInvariant()[..24];
    }

    private static void AttachTelemetryHeaders(HttpRequestMessage req, string deviceId)
    {
        req.Headers.TryAddWithoutValidation("X-Device-Id", deviceId);
        req.Headers.TryAddWithoutValidation("X-Device-Code", AppSettings.HardwareDeviceCode);
        req.Headers.TryAddWithoutValidation("X-Device-Model", Uri.EscapeDataString(AppSettings.HardwareDeviceModel));
        req.Headers.TryAddWithoutValidation("X-Os-Version", Uri.EscapeDataString(AppSettings.HardwareOsSummary));
        req.Headers.TryAddWithoutValidation("X-App-Version", AppSettings.CurrentVersionName);
        req.Headers.TryAddWithoutValidation("X-App-Build", AppSettings.CurrentVersionCode.ToString());
        if (!string.IsNullOrWhiteSpace(_radarServerKey))
            req.Headers.TryAddWithoutValidation("X-Active-Server-Key", _radarServerKey);
        if (_radarOptIn)
        {
            if (!string.IsNullOrWhiteSpace(_radarIspId))
                req.Headers.TryAddWithoutValidation("X-Isp-Id", _radarIspId);
            if (!string.IsNullOrWhiteSpace(_radarRouteType))
                req.Headers.TryAddWithoutValidation("X-Active-Route", _radarRouteType);
            string rHash = ComputeRadarReporterHash(deviceId);
            if (!string.IsNullOrWhiteSpace(rHash))
                req.Headers.TryAddWithoutValidation("X-Radar-Hash", rHash);
        }
    }

    public async Task<SyncResultDto> LoginAsync(string username, string password, string deviceId)
    {
        var payload = new
        {
            username,
            password,
            device_id = deviceId,
            device_code = AppSettings.HardwareDeviceCode,
            device_name = Environment.MachineName,
            device_model = AppSettings.HardwareDeviceModel,
            os_version = AppSettings.HardwareOsSummary,
            app_version = AppSettings.CurrentVersionName,
            app_version_code = AppSettings.CurrentVersionCode,
            platform = "windows"
        };
        return await PostJsonAsync<SyncResultDto>("/api/v1/auth/login", payload);
    }

    public async Task CheckUsernameAvailableAsync(string username)
    {
        await PostRawAsync("/api/v1/auth/check-username", new { username });
    }

    public async Task<JsonDocument> InspectSubAsync(string subUrl)
    {
        string raw = await PostRawAsync("/api/v1/auth/sub/inspect", new { sub_url = subUrl });
        return JsonDocument.Parse(raw);
    }

    public async Task<SyncResultDto> CompleteSubAuthAsync(string subUrl, string mode, string username, string password, string deviceId)
    {
        var payload = new
        {
            sub_url = subUrl,
            mode,
            username,
            password,
            device_id = deviceId,
            device_code = AppSettings.HardwareDeviceCode,
            device_name = Environment.MachineName,
            device_model = AppSettings.HardwareDeviceModel,
            os_version = AppSettings.HardwareOsSummary,
            app_version = AppSettings.CurrentVersionName,
            app_version_code = AppSettings.CurrentVersionCode,
            platform = "windows"
        };
        return await PostJsonAsync<SyncResultDto>("/api/v1/auth/sub/complete", payload);
    }

    public async Task<JsonDocument> AuthWithCodeRawAsync(string codeOrLink, string? username, string? password, string deviceId)
    {
        var payload = new
        {
            code_or_link = codeOrLink,
            username,
            password,
            device_id = deviceId,
            device_code = AppSettings.HardwareDeviceCode,
            device_name = Environment.MachineName,
            device_model = AppSettings.HardwareDeviceModel,
            os_version = AppSettings.HardwareOsSummary,
            app_version = AppSettings.CurrentVersionName,
            app_version_code = AppSettings.CurrentVersionCode,
            platform = "windows"
        };
        string raw = await PostRawAsync("/api/v1/auth/code", payload);
        return JsonDocument.Parse(raw);
    }

    public async Task<SyncResultDto> SyncSessionAsync(string sessionToken, string deviceId, bool forceFresh = true)
    {
        string body = await SendWithFallbackAsync(() =>
        {
            var req = new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}/api/v1/client/sync");
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
            AttachTelemetryHeaders(req, deviceId);
            req.Headers.TryAddWithoutValidation("X-Force-Refresh", forceFresh ? "1" : "0");
            return req;
        });

        return JsonSerializer.Deserialize<SyncResultDto>(body, JsonOpts)
               ?? throw new InvalidOperationException("Invalid sync response");
    }

    private static HttpClient CreateExplicitLocalProxyHttpClient(int localProxyPort, TimeSpan timeout)
    {
        var handler = new SocketsHttpHandler
        {
            UseProxy = true,
            Proxy = new WebProxy($"http://127.0.0.1:{localProxyPort}"),
            AutomaticDecompression = DecompressionMethods.All,
            AllowAutoRedirect = true,
            MaxAutomaticRedirections = 8,
            ConnectTimeout = TimeSpan.FromSeconds(10)
        };
        var c = new HttpClient(handler) { Timeout = timeout };
        c.DefaultRequestHeaders.UserAgent.ParseAdd($"SeyyedVPN-Windows/{AppSettings.CurrentVersionName}");
        return c;
    }

    public async Task<UpdateCheckDto?> CheckUpdateAsync(int activeLocalProxyPort = 0)
    {
        try
        {
            string url = $"{ApiBaseUrl}/api/v1/client/update-check?platform=windows&version_code={AppSettings.CurrentVersionCode}";
            string body = await SendWithFallbackAsync(() => new HttpRequestMessage(HttpMethod.Get, url));
            var dto = JsonSerializer.Deserialize<UpdateCheckDto>(body, JsonOpts);
            if (dto != null)
                return dto;
        }
        catch
        {
            // Fall through to GitHub Releases API backup check
        }

        return await CheckUpdateFromGithubFallbackAsync(activeLocalProxyPort);
    }

    private static async Task<UpdateCheckDto?> CheckUpdateFromGithubFallbackAsync(int activeLocalProxyPort)
    {
        const string ghApi = "https://api.github.com/repos/Mowjiii/SeyyedVPN/releases/latest";
        var clients = new List<HttpClient>();
        bool disposeFirst = false;
        try
        {
            if (activeLocalProxyPort > 0)
            {
                clients.Add(CreateExplicitLocalProxyHttpClient(activeLocalProxyPort, TimeSpan.FromSeconds(10)));
                disposeFirst = true;
            }
            clients.Add(Http);
            clients.Add(DirectHttp);

            foreach (var c in clients)
            {
                try
                {
                    using var req = new HttpRequestMessage(HttpMethod.Get, ghApi);
                    req.Headers.UserAgent.ParseAdd($"SeyyedVPN-Windows/{AppSettings.CurrentVersionName}");
                    req.Headers.Accept.ParseAdd("application/vnd.github+json");
                    using var resp = await c.SendAsync(req);
                    if (!resp.IsSuccessStatusCode) continue;

                    string json = await resp.Content.ReadAsStringAsync();
                    using var doc = JsonDocument.Parse(json);
                    var root = doc.RootElement;
                    string tag = root.TryGetProperty("tag_name", out var tEl) ? (tEl.GetString() ?? "").Trim() : "";
                    string verName = tag.TrimStart('v', 'V');
                    int verCode = 0;
                    string setupGh = "";
                    string portGh = "";

                    if (root.TryGetProperty("assets", out var assetsEl) && assetsEl.ValueKind == JsonValueKind.Array)
                    {
                        foreach (var a in assetsEl.EnumerateArray())
                        {
                            string name = a.TryGetProperty("name", out var nEl) ? (nEl.GetString() ?? "") : "";
                            string dl = a.TryGetProperty("browser_download_url", out var dEl) ? (dEl.GetString() ?? "") : "";
                            var m = System.Text.RegularExpressions.Regex.Match(name, @"-code(\d+)\.");
                            if (m.Success && int.TryParse(m.Groups[1].Value, out int parsedCode) && parsedCode > verCode)
                                verCode = parsedCode;

                            if (name.Contains("Setup", StringComparison.OrdinalIgnoreCase) && name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
                                setupGh = dl;
                            else if (name.Contains("Portable", StringComparison.OrdinalIgnoreCase) && name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
                                portGh = dl;
                        }
                    }

                    if (verCode <= 0 && System.Version.TryParse(verName, out var sv))
                        verCode = (sv.Major * 100) + (sv.Minor * 10) + Math.Max(0, sv.Build);

                    if (verCode <= AppSettings.CurrentVersionCode)
                        return new UpdateCheckDto { HasUpdate = false };

                    string notes = root.TryGetProperty("body", out var bEl) ? (bEl.GetString() ?? "") : "";
                    return new UpdateCheckDto
                    {
                        HasUpdate = true,
                        IsForce = false,
                        VersionName = verName,
                        VersionCode = verCode,
                        DownloadUrl = $"{ApiBaseUrl}/downloads/SeyyedVPN-Setup-v{verName}-code{verCode}.exe",
                        PortableDownloadUrl = $"{ApiBaseUrl}/downloads/SeyyedVPN-Portable-v{verName}-code{verCode}.exe",
                        GithubDownloadUrl = setupGh,
                        GithubPortableDownloadUrl = portGh,
                        ChangelogFa = string.IsNullOrWhiteSpace(notes) ? $"نسخه جدید v{verName} از مخزن گیت‌هاب در دسترس است." : notes,
                        ChangelogEn = string.IsNullOrWhiteSpace(notes) ? $"New release v{verName} is available on GitHub." : notes
                    };
                }
                catch
                {
                    // Try next transport
                }
            }
        }
        finally
        {
            if (disposeFirst && clients.Count > 0)
                clients[0].Dispose();
        }
        return null;
    }

    public async Task<int> ProbeUpdateSourceLatencyAsync(
        string url,
        int activeLocalProxyPort,
        bool isGithubSource,
        CancellationToken ct = default)
    {
        if (string.IsNullOrWhiteSpace(url)) return -1;

        var transports = new List<(Func<HttpClient> Factory, bool DisposeClient)>();
        if (isGithubSource && activeLocalProxyPort > 0)
        {
            transports.Add((() => CreateExplicitLocalProxyHttpClient(activeLocalProxyPort, TimeSpan.FromSeconds(4.2)), true));
            transports.Add((() => CreateResilientHttpClient(TimeSpan.FromSeconds(4.2), useProxy: false), true));
        }
        else
        {
            transports.Add((() => CreateResilientHttpClient(TimeSpan.FromSeconds(4.2), useProxy: false), true));
            if (activeLocalProxyPort > 0)
                transports.Add((() => CreateExplicitLocalProxyHttpClient(activeLocalProxyPort, TimeSpan.FromSeconds(4.2)), true));
        }

        foreach (var (factory, dispose) in transports)
        {
            HttpClient? client = null;
            try
            {
                client = factory();
                using var timeoutCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                timeoutCts.CancelAfter(TimeSpan.FromSeconds(4.0));

                var sw = System.Diagnostics.Stopwatch.StartNew();
                using var req = new HttpRequestMessage(HttpMethod.Get, url);
                req.Headers.Range = new RangeHeaderValue(0, 0);
                req.Headers.UserAgent.ParseAdd($"SeyyedVPN-Windows/{AppSettings.CurrentVersionName}");

                using var resp = await client.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, timeoutCts.Token);
                sw.Stop();
                int code = (int)resp.StatusCode;
                if (code is >= 200 and < 400)
                    return Math.Max(1, (int)sw.ElapsedMilliseconds);
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested)
            {
                throw;
            }
            catch
            {
                // Try fallback transport
            }
            finally
            {
                if (dispose) client?.Dispose();
            }
        }

        return -1;
    }

    public static bool IsQuotaExhaustedJson(string body, out string reasonFa, out string reasonEn)
    {
        reasonFa = "";
        reasonEn = "";
        if (string.IsNullOrWhiteSpace(body)) return false;
        try
        {
            using var doc = JsonDocument.Parse(body);
            var root = doc.RootElement;
            if (root.ValueKind != JsonValueKind.Object) return false;
            if (!root.TryGetProperty("quota_exhausted", out var qe) || qe.ValueKind != JsonValueKind.True)
                return false;

            if (root.TryGetProperty("reason_fa", out var f) && f.ValueKind == JsonValueKind.String)
                reasonFa = f.GetString() ?? "";
            if (root.TryGetProperty("reason_en", out var e) && e.ValueKind == JsonValueKind.String)
                reasonEn = e.GetString() ?? "";

            if (string.IsNullOrWhiteSpace(reasonFa))
                reasonFa = "سرویس شما به پایان رسیده است؛ جهت تمدید سرویس اقدام کنید.";
            if (string.IsNullOrWhiteSpace(reasonEn))
                reasonEn = "Your service has ended. Please renew your package to continue.";
            return true;
        }
        catch
        {
            return false;
        }
    }

    public static bool IsExplicitServerKickJson(string body, out string reasonFa, out string reasonEn)
    {
        reasonFa = "";
        reasonEn = "";
        if (string.IsNullOrWhiteSpace(body)) return false;
        if (IsQuotaExhaustedJson(body, out _, out _))
            return false;
        try
        {
            using var doc = JsonDocument.Parse(body);
            var root = doc.RootElement;
            if (root.ValueKind != JsonValueKind.Object) return false;

            bool hasExplicitSvpnKick = root.TryGetProperty("svpn_kick", out var sk) && sk.ValueKind == JsonValueKind.True;
            bool hasLegacyOkKick = root.TryGetProperty("ok", out var okEl) && okEl.ValueKind == JsonValueKind.False &&
                                   root.TryGetProperty("kick", out var kEl) && kEl.ValueKind == JsonValueKind.True;
            if (!hasExplicitSvpnKick && !hasLegacyOkKick)
                return false;

            if (root.TryGetProperty("reason_fa", out var f) && f.ValueKind == JsonValueKind.String)
                reasonFa = f.GetString() ?? "";
            else if (root.TryGetProperty("detail", out var d) && d.ValueKind == JsonValueKind.String)
                reasonFa = d.GetString() ?? "";

            if (root.TryGetProperty("reason_en", out var e) && e.ValueKind == JsonValueKind.String)
                reasonEn = e.GetString() ?? "";
            else if (!string.IsNullOrWhiteSpace(reasonFa))
                reasonEn = reasonFa;

            if (string.IsNullOrWhiteSpace(reasonFa))
                reasonFa = "حساب کاربری شما توسط مدیریت مسدود یا ریست شد.";
            if (string.IsNullOrWhiteSpace(reasonEn))
                reasonEn = "Your session was suspended or revoked by administrator.";

            return true;
        }
        catch
        {
            return false;
        }
    }

    private static void AttachTrafficDeltaHeaders(HttpRequestMessage req, long downDelta, long upDelta, long secDelta, string batchId)
    {
        if (downDelta <= 0 && upDelta <= 0 && secDelta <= 0) return;
        req.Headers.TryAddWithoutValidation("X-Traffic-Down", downDelta.ToString());
        req.Headers.TryAddWithoutValidation("X-Traffic-Up", upDelta.ToString());
        req.Headers.TryAddWithoutValidation("X-Traffic-Sec", secDelta.ToString());
        if (!string.IsNullOrWhiteSpace(batchId))
            req.Headers.TryAddWithoutValidation("X-Traffic-Batch", batchId);
    }

    public async Task LogoutAsync(string sessionToken, string deviceId, long downDelta = 0, long upDelta = 0, long secDelta = 0, string batchId = "")
    {
        if (string.IsNullOrWhiteSpace(sessionToken)) return;
        foreach (var client in new[] { DirectHttp, Http })
        {
            try
            {
                using var req = new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}/api/v1/auth/logout");
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
                AttachTelemetryHeaders(req, deviceId);
                AttachTrafficDeltaHeaders(req, downDelta, upDelta, secDelta, batchId);
                using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(4.0));
                using var resp = await client.SendAsync(req, cts.Token);
                if (resp.IsSuccessStatusCode || (int)resp.StatusCode < 500)
                    return;
            }
            catch { }
        }
    }

    public async Task<SubUsersOverviewDto> GetSubUsersAsync(string sessionToken, string deviceId)
    {
        string body = await SendWithFallbackAsync(() =>
        {
            var req = new HttpRequestMessage(HttpMethod.Get, $"{ApiBaseUrl}/api/v1/client/sub-users");
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
            AttachTelemetryHeaders(req, deviceId);
            return req;
        });
        return JsonSerializer.Deserialize<SubUsersOverviewDto>(body, JsonOpts)
               ?? throw new InvalidOperationException("Invalid sub-users response");
    }

    public async Task<SubUsersOverviewDto> CreateSubUserAsync(
        string sessionToken,
        string deviceId,
        string username,
        string password,
        double quotaGb,
        string note,
        bool adblockEnabled = false,
        bool familySafeEnabled = false)
    {
        string json = JsonSerializer.Serialize(new
        {
            username,
            password,
            quota_gb = quotaGb,
            note,
            adblock_enabled = adblockEnabled,
            family_safe_enabled = familySafeEnabled
        }, JsonOpts);
        string body = await SendWithFallbackAsync(() =>
        {
            var req = new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}/api/v1/client/sub-users/create")
            {
                Content = new StringContent(json, Encoding.UTF8, "application/json")
            };
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
            AttachTelemetryHeaders(req, deviceId);
            return req;
        });
        return JsonSerializer.Deserialize<SubUsersOverviewDto>(body, JsonOpts)
               ?? throw new InvalidOperationException("Invalid sub-user creation response");
    }

    public async Task<SubUsersOverviewDto> UpdateSubUserAsync(
        string sessionToken,
        string deviceId,
        int subId,
        double quotaGb,
        string password,
        string note,
        bool adblockEnabled = false,
        bool familySafeEnabled = false)
    {
        string json = JsonSerializer.Serialize(new
        {
            quota_gb = quotaGb,
            password,
            note,
            adblock_enabled = adblockEnabled,
            family_safe_enabled = familySafeEnabled
        }, JsonOpts);
        string body = await SendWithFallbackAsync(() =>
        {
            var req = new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}/api/v1/client/sub-users/{subId}/update")
            {
                Content = new StringContent(json, Encoding.UTF8, "application/json")
            };
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
            AttachTelemetryHeaders(req, deviceId);
            return req;
        });
        return JsonSerializer.Deserialize<SubUsersOverviewDto>(body, JsonOpts)
               ?? throw new InvalidOperationException("Invalid sub-user update response");
    }

    public async Task<SubUsersOverviewDto> ToggleBlockSubUserAsync(string sessionToken, string deviceId, int subId)
    {
        string body = await SendWithFallbackAsync(() =>
        {
            var req = new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}/api/v1/client/sub-users/{subId}/toggle-block");
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
            AttachTelemetryHeaders(req, deviceId);
            return req;
        });
        return JsonSerializer.Deserialize<SubUsersOverviewDto>(body, JsonOpts)
               ?? throw new InvalidOperationException("Invalid toggle-block response");
    }

    public async Task<string> UpdateAccountCredentialsAsync(
        string sessionToken,
        string deviceId,
        string currentPassword,
        string newUsername,
        string newPassword)
    {
        string payload = JsonSerializer.Serialize(new
        {
            current_password = currentPassword,
            new_username = (newUsername ?? "").Trim(),
            new_password = newPassword ?? ""
        });
        string body = await SendWithFallbackAsync(() =>
        {
            var req = new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}/api/v1/client/account/credentials")
            {
                Content = new StringContent(payload, Encoding.UTF8, "application/json")
            };
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
            AttachTelemetryHeaders(req, deviceId);
            return req;
        });
        string safeNewU = (newUsername ?? "").Trim();
        using var doc = JsonDocument.Parse(body);
        if (doc.RootElement.TryGetProperty("app_username", out var u) && u.ValueKind == JsonValueKind.String)
            return u.GetString() ?? safeNewU;
        return safeNewU;
    }

    public async Task<SubUsersOverviewDto> LogoutSubUserDeviceAsync(string sessionToken, string deviceId, int subId)
    {
        string body = await SendWithFallbackAsync(() =>
        {
            var req = new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}/api/v1/client/sub-users/{subId}/logout-device");
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
            AttachTelemetryHeaders(req, deviceId);
            return req;
        });
        return JsonSerializer.Deserialize<SubUsersOverviewDto>(body, JsonOpts)
               ?? throw new InvalidOperationException("Invalid logout-device response");
    }

    public async Task<SubUsersOverviewDto> DeleteSubUserAsync(string sessionToken, string deviceId, int subId)
    {
        string body = await SendWithFallbackAsync(() =>
        {
            var req = new HttpRequestMessage(HttpMethod.Delete, $"{ApiBaseUrl}/api/v1/client/sub-users/{subId}");
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
            AttachTelemetryHeaders(req, deviceId);
            return req;
        });
        return JsonSerializer.Deserialize<SubUsersOverviewDto>(body, JsonOpts)
               ?? throw new InvalidOperationException("Invalid delete sub-user response");
    }

    public async Task<CloudUsageOverviewDto?> GetCloudUsageOverviewAsync(string sessionToken, string deviceId)
    {
        if (string.IsNullOrWhiteSpace(sessionToken)) return null;
        try
        {
            string body = await SendWithFallbackAsync(() =>
            {
                var req = new HttpRequestMessage(HttpMethod.Get, $"{ApiBaseUrl}/api/v1/client/usage-overview");
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
                AttachTelemetryHeaders(req, deviceId);
                return req;
            });
            return JsonSerializer.Deserialize<CloudUsageOverviewDto>(body, JsonOpts);
        }
        catch
        {
            return null;
        }
    }

    public async Task<(bool ShouldKick, bool QuotaExhausted, string ReasonFa, string ReasonEn, long ServersRev, bool ReachedServer)> CheckHeartbeatAsync(
        string sessionToken,
        string deviceId,
        long downDelta = 0,
        long upDelta = 0,
        long secDelta = 0,
        string batchId = "")
    {
        foreach (var client in new[] { DirectHttp, Http })
        {
            try
            {
                using var req = new HttpRequestMessage(HttpMethod.Get, $"{ApiBaseUrl}/api/v1/client/heartbeat");
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
                AttachTelemetryHeaders(req, deviceId);
                AttachTrafficDeltaHeaders(req, downDelta, upDelta, secDelta, batchId);

                using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(4.5));
                using var resp = await client.SendAsync(req, cts.Token);
                if (resp.StatusCode is System.Net.HttpStatusCode.Unauthorized or System.Net.HttpStatusCode.Forbidden)
                {
                    string body = await resp.Content.ReadAsStringAsync(cts.Token);
                    if (IsQuotaExhaustedJson(body, out string qFa, out string qEn))
                        return (false, true, qFa, qEn, 0, true);
                    if (IsExplicitServerKickJson(body, out string rFa, out string rEn))
                        return (true, false, rFa, rEn, 0, true);
                    return (false, false, "", "", 0, false);
                }
                if (resp.IsSuccessStatusCode)
                {
                    long rev = 0;
                    try
                    {
                        string okBody = await resp.Content.ReadAsStringAsync(cts.Token);
                        using var okDoc = JsonDocument.Parse(okBody);
                        if (okDoc.RootElement.TryGetProperty("servers_rev", out var revEl) && revEl.TryGetInt64(out long parsedRev))
                            rev = parsedRev;
                    }
                    catch { }
                    return (false, false, "", "", rev, true);
                }
            }
            catch
            {
                // Try fallback client
            }
        }
        return (false, false, "", "", 0, false);
    }

    public async Task<string> DownloadUpdateBinaryAsync(
        string downloadUrl,
        Action<int>? onProgress,
        int activeLocalProxyPort = 0,
        bool isGithubSource = false,
        Action<int, long, long, double>? onDetailedProgress = null,
        CancellationToken ct = default)
    {
        string updatesDir = Path.Combine(Path.GetTempPath(), "SeyyedVPN_Updates");
        Directory.CreateDirectory(updatesDir);
        string fileNameFromUrl = "";
        try { fileNameFromUrl = Path.GetFileName(new Uri(downloadUrl).LocalPath); } catch { }
        string prefix = fileNameFromUrl.Contains("setup", StringComparison.OrdinalIgnoreCase) ? "SeyyedVPN-Setup" : "SeyyedVPN-Update";
        string srcTag = isGithubSource ? "gh" : "site";
        string outExe = Path.Combine(updatesDir, $"{prefix}-{srcTag}-{DateTime.Now:yyyyMMddHHmmss}.exe");
        string tmpPart = outExe + ".part";

        var transports = new List<Func<HttpClient>>();
        if (isGithubSource)
        {
            if (activeLocalProxyPort > 0)
                transports.Add(() => CreateExplicitLocalProxyHttpClient(activeLocalProxyPort, TimeSpan.FromMinutes(10)));
            transports.Add(() => CreateResilientHttpClient(TimeSpan.FromMinutes(10), useProxy: true));
            transports.Add(() => CreateResilientHttpClient(TimeSpan.FromMinutes(10), useProxy: false));
        }
        else
        {
            transports.Add(() => CreateResilientHttpClient(TimeSpan.FromMinutes(10), useProxy: false));
            if (activeLocalProxyPort > 0)
                transports.Add(() => CreateExplicitLocalProxyHttpClient(activeLocalProxyPort, TimeSpan.FromMinutes(10)));
            transports.Add(() => CreateResilientHttpClient(TimeSpan.FromMinutes(10), useProxy: true));
        }

        Exception? lastErr = null;
        foreach (var makeClient in transports)
        {
            ct.ThrowIfCancellationRequested();
            try
            {
                if (File.Exists(tmpPart)) File.Delete(tmpPart);
                using var client = makeClient();
                using var req = new HttpRequestMessage(HttpMethod.Get, downloadUrl);
                req.Headers.UserAgent.ParseAdd($"SeyyedVPN-Windows/{AppSettings.CurrentVersionName}");

                using var resp = await client.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct);
                resp.EnsureSuccessStatusCode();

                long total = resp.Content.Headers.ContentLength ?? -1;
                await using (var net = await resp.Content.ReadAsStreamAsync(ct))
                await using (var fs = File.Create(tmpPart))
                {
                    byte[] buf = new byte[65536];
                    long readSum = 0;
                    var sw = System.Diagnostics.Stopwatch.StartNew();
                    long lastUiTickMs = 0;
                    int read;
                    while ((read = await net.ReadAsync(buf, ct)) > 0)
                    {
                        await fs.WriteAsync(buf.AsMemory(0, read), ct);
                        readSum += read;
                        long elapsedMs = sw.ElapsedMilliseconds;
                        if (elapsedMs - lastUiTickMs >= 90 || (total > 0 && readSum >= total))
                        {
                            lastUiTickMs = elapsedMs;
                            int pct = total > 0 ? (int)Math.Clamp((readSum * 100L) / total, 0L, 100L) : -1;
                            double speedMBps = elapsedMs > 120 ? (readSum / (1024.0 * 1024.0)) / (elapsedMs / 1000.0) : 0.0;
                            if (pct >= 0) onProgress?.Invoke(pct);
                            onDetailedProgress?.Invoke(pct, readSum, total, speedMBps);
                        }
                    }
                    await fs.FlushAsync(ct);

                    if (readSum < 1_000_000L || (total > 0 && readSum < total))
                        throw new IOException("Incomplete update binary received.");
                }

                // Verify Windows PE executable MZ magic header (0x4D, 0x5A)
                byte[] mz = new byte[2];
                await using (var chk = File.OpenRead(tmpPart))
                {
                    if (await chk.ReadAsync(mz.AsMemory(0, 2), ct) != 2 || mz[0] != 0x4D || mz[1] != 0x5A)
                        throw new IOException("Invalid executable signature (non-PE response).");
                }

                if (File.Exists(outExe)) File.Delete(outExe);
                File.Move(tmpPart, outExe);
                return outExe;
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested)
            {
                try { if (File.Exists(tmpPart)) File.Delete(tmpPart); } catch { }
                throw;
            }
            catch (Exception ex)
            {
                lastErr = ex;
                try { if (File.Exists(tmpPart)) File.Delete(tmpPart); } catch { }
            }
        }

        throw lastErr ?? new IOException("Could not download update from selected source.");
    }

    public static List<ServerProfile> DecryptAndParseLockedServers(string encryptedBase64, string sessionToken, string deviceId, string groupName)
    {
        if (string.IsNullOrWhiteSpace(encryptedBase64))
            return [];

        byte[] key = SHA256.HashData(Encoding.UTF8.GetBytes($"{TransportPepper}:{sessionToken}:{deviceId}"));
        byte[] blob = Convert.FromBase64String(encryptedBase64);
        if (blob.Length < 28)
            return [];

        ReadOnlySpan<byte> nonce = blob.AsSpan(0, 12);
        ReadOnlySpan<byte> tag = blob.AsSpan(blob.Length - 16, 16);
        ReadOnlySpan<byte> cipherText = blob.AsSpan(12, blob.Length - 28);

        byte[] plainBytes = new byte[cipherText.Length];
        using (var aes = new AesGcm(key, 16))
        {
            aes.Decrypt(nonce, cipherText, tag, plainBytes);
        }

        using var doc = JsonDocument.Parse(plainBytes);
        if (!doc.RootElement.TryGetProperty("links", out var linksArr))
            return [];

        JsonElement[]? metaArr = null;
        if (doc.RootElement.TryGetProperty("servers_meta", out var mEl) && mEl.ValueKind == JsonValueKind.Array)
            metaArr = mEl.EnumerateArray().ToArray();

        var profiles = new List<ServerProfile>();
        int idx = 0;
        foreach (var item in linksArr.EnumerateArray())
        {
            string? l = item.GetString();
            JsonElement? meta = (metaArr != null && idx < metaArr.Length) ? metaArr[idx] : null;
            idx++;
            if (string.IsNullOrWhiteSpace(l))
                continue;

            var (singleList, _) = V2RayLinkParser.ParseInput(l, groupName, "MAIN_ACCOUNT");
            foreach (var p in singleList)
            {
                if (meta is { ValueKind: JsonValueKind.Object } m)
                {
                    if (m.TryGetProperty("server_key", out var skEl))
                        p.ServerKey = (skEl.GetString() ?? "").Trim();
                    if (m.TryGetProperty("country_code", out var ccEl))
                    {
                        string cc = (ccEl.GetString() ?? "").Trim().ToUpperInvariant();
                        if (!string.IsNullOrEmpty(cc))
                        {
                            p.AdminCountryCode = cc;
                            p.CountryCode = cc;
                        }
                    }
                    if (m.TryGetProperty("name_fa", out var faEl))
                        p.CustomNameFa = (faEl.GetString() ?? "").Trim();
                    if (m.TryGetProperty("name_en", out var enEl))
                        p.CustomNameEn = (enEl.GetString() ?? "").Trim();
                    if (m.TryGetProperty("city_fa", out var cfaEl))
                        p.CityFa = (cfaEl.GetString() ?? "").Trim();
                    if (m.TryGetProperty("city_en", out var cenEl))
                        p.CityEn = (cenEl.GetString() ?? "").Trim();
                    if (m.TryGetProperty("resolved_ip", out var ripEl))
                        p.ResolvedIp = (ripEl.GetString() ?? "").Trim();
                    if (m.TryGetProperty("traffic_multiplier", out var tmEl) && tmEl.ValueKind == JsonValueKind.Number && tmEl.TryGetDouble(out var tmVal) && tmVal >= 0)
                        p.TrafficMultiplier = Math.Round(tmVal, 2);
                }

                // Wipe raw share URI from memory so it can never be copied or extracted
                p.RawUri = "";
                p.IsLocked = true;
                profiles.Add(p);
            }
        }
        return profiles;
    }

    public async Task<Dictionary<string, (string CityFa, string CityEn, string Ip)>> LookupGeoIpCitiesAsync(IEnumerable<string> hosts)
    {
        var outMap = new Dictionary<string, (string, string, string)>(StringComparer.OrdinalIgnoreCase);
        var distinct = hosts
            .Select(h => (h ?? "").Trim().Trim('[', ']').ToLowerInvariant())
            .Where(h => !string.IsNullOrWhiteSpace(h) && h.Length <= 180)
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .Take(50)
            .ToArray();
        if (distinct.Length == 0) return outMap;
        try
        {
            string json = JsonSerializer.Serialize(new { hosts = distinct }, JsonOpts);
            string body = await SendWithFallbackAsync(() => new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}/api/v1/client/geoip-cities")
            {
                Content = new StringContent(json, Encoding.UTF8, "application/json")
            });
            using var doc = JsonDocument.Parse(body);
            if (doc.RootElement.TryGetProperty("cities", out var citiesEl) && citiesEl.ValueKind == JsonValueKind.Object)
            {
                foreach (var prop in citiesEl.EnumerateObject())
                {
                    if (prop.Value.ValueKind != JsonValueKind.Object) continue;
                    string cfa = prop.Value.TryGetProperty("city_fa", out var cf) ? (cf.GetString() ?? "").Trim() : "";
                    string cen = prop.Value.TryGetProperty("city_en", out var ce) ? (ce.GetString() ?? "").Trim() : "";
                    string ip = prop.Value.TryGetProperty("ip", out var ipEl) ? (ipEl.GetString() ?? "").Trim() : "";
                    if (!string.IsNullOrWhiteSpace(cfa) || !string.IsNullOrWhiteSpace(cen))
                        outMap[prop.Name] = (cfa, cen, ip);
                }
            }
        }
        catch { }
        return outMap;
    }

    public static SyncResultDto DeserializeSync(string rawJson)
        => JsonSerializer.Deserialize<SyncResultDto>(rawJson, JsonOpts)
           ?? throw new InvalidOperationException("Invalid response");

    public async Task<IspHealthResponseDto?> GetIspHealthAsync(string sessionToken, string deviceId, string ispId)
    {
        if (string.IsNullOrWhiteSpace(sessionToken) || string.IsNullOrWhiteSpace(ispId))
            return null;
        try
        {
            string body = await SendWithFallbackAsync(() =>
            {
                var req = new HttpRequestMessage(HttpMethod.Get, $"{ApiBaseUrl}/api/v1/client/isp-health?isp_id={Uri.EscapeDataString(ispId)}");
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
                AttachTelemetryHeaders(req, deviceId);
                return req;
            });
            return JsonSerializer.Deserialize<IspHealthResponseDto>(body, JsonOpts);
        }
        catch
        {
            return null;
        }
    }

    public async Task<IspHealthResponseDto?> SubmitIspProbesAsync(
        string sessionToken,
        string deviceId,
        string ispId,
        IEnumerable<(string ServerKey, int LatencyMs)> samples)
    {
        if (string.IsNullOrWhiteSpace(sessionToken) || string.IsNullOrWhiteSpace(ispId))
            return null;
        var list = samples
            .Where(s => !string.IsNullOrWhiteSpace(s.ServerKey) && s.LatencyMs >= 0)
            .Select(s => new { server_key = s.ServerKey, latency_ms = s.LatencyMs })
            .Take(60)
            .ToArray();
        if (list.Length == 0) return null;

        try
        {
            string json = JsonSerializer.Serialize(new { isp_id = ispId, samples = list }, JsonOpts);
            string body = await SendWithFallbackAsync(() =>
            {
                var req = new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}/api/v1/client/isp-probes")
                {
                    Content = new StringContent(json, Encoding.UTF8, "application/json")
                };
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
                AttachTelemetryHeaders(req, deviceId);
                return req;
            });
            return JsonSerializer.Deserialize<IspHealthResponseDto>(body, JsonOpts);
        }
        catch
        {
            return null;
        }
    }

    public async Task<RouteRadarResponseDto?> FetchRouteRadarAsync(
        string sessionToken,
        string deviceId,
        string ispId = "",
        int windowMinutes = 15)
    {
        if (string.IsNullOrWhiteSpace(sessionToken)) return null;
        int win = windowMinutes >= 60 ? 60 : 15;
        string ispQ = string.IsNullOrWhiteSpace(ispId) ? "" : Uri.EscapeDataString(ispId.Trim().ToLowerInvariant());
        try
        {
            string body = await SendWithFallbackAsync(() =>
            {
                var req = new HttpRequestMessage(
                    HttpMethod.Get,
                    $"{ApiBaseUrl}/api/v1/client/route-radar?isp_id={ispQ}&window={win}");
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
                AttachTelemetryHeaders(req, deviceId);
                return req;
            });
            return JsonSerializer.Deserialize<RouteRadarResponseDto>(body, JsonOpts);
        }
        catch
        {
            return null;
        }
    }

    public async Task<bool> ReportRouteRadarAsync(
        string sessionToken,
        string deviceId,
        string ispId,
        string routeType,
        bool success,
        string serverKey = "",
        string countryCode = "",
        string countryNameFa = "",
        string countryNameEn = "",
        int latencyMs = 0,
        bool connectedNow = false)
    {
        if (string.IsNullOrWhiteSpace(sessionToken) || string.IsNullOrWhiteSpace(ispId))
            return false;
        try
        {
            var payload = new
            {
                isp_id = ispId.Trim().ToLowerInvariant(),
                route_key = routeType.Trim().ToLowerInvariant(),
                route_type = routeType.Trim().ToLowerInvariant(),
                is_ok = success,
                success,
                server_key = serverKey.Trim(),
                country_code = countryCode.Trim().ToUpperInvariant(),
                country_name_fa = countryNameFa.Trim(),
                country_name_en = countryNameEn.Trim(),
                latency_ms = Math.Max(0, latencyMs),
                connected_now = connectedNow,
                disconnected = !connectedNow && !success,
                reporter_hash = ComputeRadarReporterHash(deviceId)
            };
            string json = JsonSerializer.Serialize(payload, JsonOpts);
            await SendWithFallbackAsync(() =>
            {
                var req = new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}/api/v1/client/route-radar/report")
                {
                    Content = new StringContent(json, Encoding.UTF8, "application/json")
                };
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
                AttachTelemetryHeaders(req, deviceId);
                return req;
            });
            return true;
        }
        catch
        {
            return false;
        }
    }

    public async Task ClearActiveRadarLinkAsync(string sessionToken, string deviceId)
    {
        if (string.IsNullOrWhiteSpace(sessionToken)) return;
        string rHash = ComputeRadarReporterHash(deviceId);
        if (string.IsNullOrWhiteSpace(rHash)) return;
        try
        {
            string json = JsonSerializer.Serialize(new
            {
                isp_id = _radarIspId,
                route_key = _radarRouteType,
                route_type = _radarRouteType,
                server_key = _radarServerKey,
                disconnected = true,
                clear_active = true,
                connected_now = false,
                reporter_hash = rHash
            }, JsonOpts);
            await SendWithFallbackAsync(() =>
            {
                var req = new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}/api/v1/client/route-radar/report")
                {
                    Content = new StringContent(json, Encoding.UTF8, "application/json")
                };
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
                AttachTelemetryHeaders(req, deviceId);
                return req;
            });
        }
        catch { }
    }

    private static async Task<T> PostJsonAsync<T>(string path, object payload)
    {
        string body = await PostRawAsync(path, payload);
        return JsonSerializer.Deserialize<T>(body, JsonOpts)
               ?? throw new InvalidOperationException("Malformed server response");
    }

    private static async Task<string> PostRawAsync(string path, object payload)
    {
        string json = JsonSerializer.Serialize(payload, JsonOpts);
        return await SendWithFallbackAsync(() =>
        {
            var req = new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}{path}")
            {
                Content = new StringContent(json, Encoding.UTF8, "application/json")
            };
            return req;
        });
    }

    private static async Task<string> SendWithFallbackAsync(Func<HttpRequestMessage> reqFactory)
    {
        Exception? lastEx = null;
        // Try DirectHttp (useProxy: false) first so a dead/stale Windows System Proxy from another app never blocks Login/Sync!
        foreach (var client in new[] { DirectHttp, Http })
        {
            using var req = reqFactory();
            try
            {
                using var resp = await client.SendAsync(req);
                string respBody = await resp.Content.ReadAsStringAsync();
                if (!resp.IsSuccessStatusCode)
                {
                    if (resp.StatusCode is HttpStatusCode.Unauthorized or HttpStatusCode.Forbidden &&
                        IsExplicitServerKickJson(respBody, out string kickFa, out _))
                    {
                        throw new SessionRevokedException(kickFa);
                    }
                    throw new InvalidOperationException(ExtractErrorDetail(respBody, (int)resp.StatusCode));
                }
                return respBody;
            }
            catch (InvalidOperationException)
            {
                throw; // Server responded with an explicit HTTP 4xx/5xx detail message; do not retry blindly
            }
            catch (Exception ex)
            {
                lastEx = ex;
            }
        }
        throw lastEx ?? new HttpRequestException("Failed to reach SeyyedVPN backend.");
    }

    private static string ExtractErrorDetail(string body, int code)
    {
        try
        {
            using var doc = JsonDocument.Parse(body);
            if (doc.RootElement.TryGetProperty("detail", out var det))
                return det.GetString() ?? $"HTTP {code}";
        }
        catch { }
        return $"خطای ارتباط با سرور (کد {code})";
    }
}
