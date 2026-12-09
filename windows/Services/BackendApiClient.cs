using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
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
    [JsonPropertyName("announcements")] public List<AnnouncementDto> Announcements { get; set; } = [];
}

public class UpdateCheckDto
{
    [JsonPropertyName("has_update")] public bool HasUpdate { get; set; }
    [JsonPropertyName("is_force")] public bool IsForce { get; set; }
    [JsonPropertyName("version_name")] public string VersionName { get; set; } = "";
    [JsonPropertyName("version_code")] public int VersionCode { get; set; }
    [JsonPropertyName("download_url")] public string DownloadUrl { get; set; } = "";
    [JsonPropertyName("changelog_fa")] public string ChangelogFa { get; set; } = "";
    [JsonPropertyName("changelog_en")] public string ChangelogEn { get; set; } = "";
    [JsonPropertyName("announcements")] public List<AnnouncementDto> Announcements { get; set; } = [];
}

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

    private static readonly HttpClient Http = new()
    {
        Timeout = TimeSpan.FromSeconds(20)
    };

    private static readonly HttpClient DirectHttp = new(new HttpClientHandler { UseProxy = false })
    {
        Timeout = TimeSpan.FromSeconds(8)
    };

    public async Task<SyncResultDto> LoginAsync(string username, string password, string deviceId)
    {
        var payload = new
        {
            username,
            password,
            device_id = deviceId,
            device_name = Environment.MachineName,
            platform = "windows"
        };
        return await PostJsonAsync<SyncResultDto>("/api/v1/auth/login", payload);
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
            device_name = Environment.MachineName,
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
            device_name = Environment.MachineName,
            platform = "windows"
        };
        string raw = await PostRawAsync("/api/v1/auth/code", payload);
        return JsonDocument.Parse(raw);
    }

    public async Task<SyncResultDto> SyncSessionAsync(string sessionToken, string deviceId)
    {
        using var req = new HttpRequestMessage(HttpMethod.Post, $"{ApiBaseUrl}/api/v1/client/sync");
        req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
        req.Headers.TryAddWithoutValidation("X-Device-Id", deviceId);

        using var resp = await Http.SendAsync(req);
        string body = await resp.Content.ReadAsStringAsync();
        if (!resp.IsSuccessStatusCode)
            throw new InvalidOperationException(ExtractErrorDetail(body, (int)resp.StatusCode));

        return JsonSerializer.Deserialize<SyncResultDto>(body, JsonOpts)
               ?? throw new InvalidOperationException("Invalid sync response");
    }

    public async Task<UpdateCheckDto?> CheckUpdateAsync()
    {
        try
        {
            string url = $"{ApiBaseUrl}/api/v1/client/update-check?platform=windows&version_code={AppSettings.CurrentVersionCode}";
            string body = await Http.GetStringAsync(url);
            return JsonSerializer.Deserialize<UpdateCheckDto>(body, JsonOpts);
        }
        catch
        {
            return null;
        }
    }

    public async Task<(bool ShouldKick, string ReasonFa, string ReasonEn)> CheckHeartbeatAsync(string sessionToken, string deviceId)
    {
        foreach (var client in new[] { DirectHttp, Http })
        {
            try
            {
                using var req = new HttpRequestMessage(HttpMethod.Get, $"{ApiBaseUrl}/api/v1/client/heartbeat");
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", sessionToken);
                req.Headers.TryAddWithoutValidation("X-Device-Id", deviceId);

                using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(4.5));
                using var resp = await client.SendAsync(req, cts.Token);
                if (resp.StatusCode is System.Net.HttpStatusCode.Unauthorized or System.Net.HttpStatusCode.Forbidden)
                {
                    string body = await resp.Content.ReadAsStringAsync(cts.Token);
                    try
                    {
                        using var doc = JsonDocument.Parse(body);
                        bool kick = !doc.RootElement.TryGetProperty("kick", out var k) || k.GetBoolean();
                        string rFa = doc.RootElement.TryGetProperty("reason_fa", out var f) ? (f.GetString() ?? "") : "حساب شما مسدود شد.";
                        string rEn = doc.RootElement.TryGetProperty("reason_en", out var e) ? (e.GetString() ?? "") : "Account suspended.";
                        return (kick, rFa, rEn);
                    }
                    catch
                    {
                        return (true, "حساب کاربری شما توسط مدیریت مسدود یا بسته شد.", "Your account was suspended by admin.");
                    }
                }
                if (resp.IsSuccessStatusCode)
                    return (false, "", "");
            }
            catch
            {
                // Try fallback client (e.g. via proxy if Kill Switch blocks direct, or direct if proxy node is dead)
            }
        }
        return (false, "", "");
    }

    public async Task<string> DownloadUpdateBinaryAsync(string downloadUrl, Action<int>? onProgress)
    {
        string updatesDir = Path.Combine(Path.GetTempPath(), "SeyyedVPN_Updates");
        Directory.CreateDirectory(updatesDir);
        string fileNameFromUrl = "";
        try { fileNameFromUrl = Path.GetFileName(new Uri(downloadUrl).LocalPath); } catch { }
        string prefix = fileNameFromUrl.Contains("setup", StringComparison.OrdinalIgnoreCase) ? "SeyyedVPN-Setup" : "SeyyedVPN-Update";
        string outExe = Path.Combine(updatesDir, $"{prefix}-{DateTime.Now:yyyyMMddHHmmss}.exe");

        using var client = new HttpClient { Timeout = TimeSpan.FromMinutes(10) };
        using var resp = await client.GetAsync(downloadUrl, HttpCompletionOption.ResponseHeadersRead);
        resp.EnsureSuccessStatusCode();

        long total = resp.Content.Headers.ContentLength ?? -1;
        await using var net = await resp.Content.ReadAsStreamAsync();
        await using var fs = File.Create(outExe);

        byte[] buf = new byte[65536];
        long readSum = 0;
        int read;
        while ((read = await net.ReadAsync(buf)) > 0)
        {
            await fs.WriteAsync(buf.AsMemory(0, read));
            readSum += read;
            if (total > 0)
                onProgress?.Invoke((int)((readSum * 100L) / total));
        }
        return outExe;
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

        var sb = new StringBuilder();
        foreach (var item in linksArr.EnumerateArray())
        {
            string? l = item.GetString();
            if (!string.IsNullOrWhiteSpace(l))
                sb.AppendLine(l);
        }

        var (profiles, _) = V2RayLinkParser.ParseInput(sb.ToString(), groupName, "MAIN_ACCOUNT");
        foreach (var p in profiles)
        {
            // Wipe raw share URI from memory so it can never be copied or extracted
            p.RawUri = "";
            p.IsLocked = true;
        }
        return profiles;
    }

    public static SyncResultDto DeserializeSync(string rawJson)
        => JsonSerializer.Deserialize<SyncResultDto>(rawJson, JsonOpts)
           ?? throw new InvalidOperationException("Invalid response");

    private static async Task<T> PostJsonAsync<T>(string path, object payload)
    {
        string body = await PostRawAsync(path, payload);
        return JsonSerializer.Deserialize<T>(body, JsonOpts)
               ?? throw new InvalidOperationException("Malformed server response");
    }

    private static async Task<string> PostRawAsync(string path, object payload)
    {
        string json = JsonSerializer.Serialize(payload, JsonOpts);
        using var content = new StringContent(json, Encoding.UTF8, "application/json");
        using var resp = await Http.PostAsync($"{ApiBaseUrl}{path}", content);
        string respBody = await resp.Content.ReadAsStringAsync();
        if (!resp.IsSuccessStatusCode)
            throw new InvalidOperationException(ExtractErrorDetail(respBody, (int)resp.StatusCode));
        return respBody;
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
