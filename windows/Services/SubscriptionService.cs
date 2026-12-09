using System.Net.Http;
using WindRay.Models;

namespace WindRay.Services;

public class SubscriptionService
{
    private static readonly HttpClient Http = CreateClient();

    private static HttpClient CreateClient()
    {
        var handler = new HttpClientHandler
        {
            AutomaticDecompression = System.Net.DecompressionMethods.All,
            UseProxy = false // Direct fetch or system default? Actually UseProxy=true allows updating over existing VPN!
        };
        handler.UseProxy = true;

        var client = new HttpClient(handler)
        {
            Timeout = TimeSpan.FromSeconds(20)
        };
        client.DefaultRequestHeaders.UserAgent.ParseAdd("v2rayN/6.60 (Windows NT 10.0; Win64; x64) Sing-Box/1.14");
        client.DefaultRequestHeaders.Accept.ParseAdd("*/*");
        return client;
    }

    public async Task<List<ServerProfile>> FetchSubscriptionAsync(SubscriptionItem sub, CancellationToken ct = default)
    {
        using var req = new HttpRequestMessage(HttpMethod.Get, sub.Url);
        using var resp = await Http.SendAsync(req, ct);
        resp.EnsureSuccessStatusCode();

        // Parse Profile-Title header if subscription has default name
        if (resp.Headers.TryGetValues("profile-title", out var titles) ||
            resp.Headers.TryGetValues("Profile-Title", out titles))
        {
            string rawTitle = titles.FirstOrDefault() ?? "";
            if (rawTitle.StartsWith("base64:", StringComparison.OrdinalIgnoreCase))
            {
                string? decoded = V2RayLinkParser.TryDecodeBase64(rawTitle["base64:".Length..]);
                if (!string.IsNullOrWhiteSpace(decoded))
                    rawTitle = decoded.Trim();
            }
            if (!string.IsNullOrWhiteSpace(rawTitle) &&
                (sub.Name.StartsWith("Subscription", StringComparison.OrdinalIgnoreCase) || string.IsNullOrWhiteSpace(sub.Name)))
            {
                sub.Name = rawTitle;
            }
        }

        // Parse Subscription-Userinfo: upload=123; download=456; total=789; expire=1799999999
        if (resp.Headers.TryGetValues("subscription-userinfo", out var userInfos) ||
            resp.Headers.TryGetValues("Subscription-Userinfo", out userInfos))
        {
            ParseUserInfoHeader(userInfos.FirstOrDefault() ?? "", sub);
        }

        string body = await resp.Content.ReadAsStringAsync(ct);
        var (profiles, _) = V2RayLinkParser.ParseInput(body, sub.Name, sub.Id);

        sub.ServerCount = profiles.Count;
        sub.LastUpdated = DateTime.Now;
        return profiles;
    }

    private static void ParseUserInfoHeader(string header, SubscriptionItem sub)
    {
        if (string.IsNullOrWhiteSpace(header)) return;
        foreach (var part in header.Split(';', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            int eq = part.IndexOf('=');
            if (eq <= 0) continue;
            string key = part[..eq].Trim().ToLowerInvariant();
            string valStr = part[(eq + 1)..].Trim();
            // Sometimes float or int
            if (!long.TryParse(valStr.Split('.')[0], out long val)) continue;

            switch (key)
            {
                case "upload": sub.UploadBytes = val; break;
                case "download": sub.DownloadBytes = val; break;
                case "total": sub.TotalBytes = val; break;
                case "expire": sub.ExpireUnix = val; break;
            }
        }
    }
}
