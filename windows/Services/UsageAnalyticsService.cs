using System.Globalization;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.Json.Serialization.Metadata;
using WindRay.Models;

namespace WindRay.Services;

public sealed class TimeTrafficBucket
{
    [JsonPropertyName("d")] public long DownloadBytes { get; set; }
    [JsonPropertyName("u")] public long UploadBytes { get; set; }
    [JsonPropertyName("s")] public long ActiveSeconds { get; set; }
    [JsonPropertyName("c")] public int SessionCount { get; set; }
    [JsonPropertyName("pd")] public long PeakDownBps { get; set; }
    [JsonPropertyName("pu")] public long PeakUpBps { get; set; }
}

public sealed class LinkUsageRecord
{
    [JsonPropertyName("k")] public string LinkKey { get; set; } = "";
    [JsonPropertyName("n")] public string DisplayName { get; set; } = "Server";
    [JsonPropertyName("fa")] public string CustomNameFa { get; set; } = "";
    [JsonPropertyName("en")] public string CustomNameEn { get; set; } = "";
    [JsonPropertyName("cc")] public string CountryCode { get; set; } = "GL";
    [JsonPropertyName("pr")] public string Protocol { get; set; } = "vless";
    [JsonPropertyName("gr")] public string GroupName { get; set; } = "SeyyedVPN";
    [JsonPropertyName("d")] public long DownloadBytes { get; set; }
    [JsonPropertyName("u")] public long UploadBytes { get; set; }
    [JsonPropertyName("w")] public long WarpBytes { get; set; }
    [JsonPropertyName("s")] public long ConnectedSeconds { get; set; }
    [JsonPropertyName("c")] public int SessionCount { get; set; }
    [JsonPropertyName("pd")] public long PeakDownBps { get; set; }
    [JsonPropertyName("pu")] public long PeakUpBps { get; set; }
    [JsonPropertyName("lu")] public long LastUsedUnix { get; set; }

    [JsonIgnore] public long TotalBytes => DownloadBytes + UploadBytes;
}

public sealed class UsageAnalyticsStore
{
    [JsonPropertyName("td")] public long TotalDownloadBytes { get; set; }
    [JsonPropertyName("tu")] public long TotalUploadBytes { get; set; }
    [JsonPropertyName("ts")] public long TotalActiveSeconds { get; set; }
    [JsonPropertyName("tc")] public int TotalSessions { get; set; }
    [JsonPropertyName("pd")] public long PeakDownloadBps { get; set; }
    [JsonPropertyName("pu")] public long PeakUploadBps { get; set; }
    [JsonPropertyName("fr")] public long FirstRecordedUnix { get; set; }
    [JsonPropertyName("hr")] public Dictionary<string, TimeTrafficBucket> HourlyBuckets { get; set; } = new();
    [JsonPropertyName("dy")] public Dictionary<string, TimeTrafficBucket> DailyBuckets { get; set; } = new();
    [JsonPropertyName("ln")] public Dictionary<string, LinkUsageRecord> LinkRecords { get; set; } = new();
}

public sealed class ChartTimePoint
{
    public string AxisLabel { get; init; } = "";
    public string TooltipTitle { get; init; } = "";
    public long DownloadBytes { get; init; }
    public long UploadBytes { get; init; }
    public long ActiveSeconds { get; init; }
    public long TotalBytes => DownloadBytes + UploadBytes;
}

public sealed class RankedLinkUsageItem
{
    public int Rank { get; init; }
    public string LinkKey { get; init; } = "";
    public string Name { get; init; } = "";
    public string CountryCode { get; init; } = "GL";
    public string ProtocolBadge { get; init; } = "VLESS";
    public long DownloadBytes { get; init; }
    public long UploadBytes { get; init; }
    public long WarpBytes { get; init; }
    public long TotalBytes => DownloadBytes + UploadBytes;
    public double SharePercent { get; init; }
    public long ConnectedSeconds { get; init; }
    public int SessionCount { get; init; }
    public long PeakDownBps { get; init; }
    public string ColorHex { get; init; } = "#FFA640";
}

/// <summary>
/// Persistent, zero-leakage traffic telemetry & per-link consumption engine for VibeFarsi interactive charts.
/// Never stores raw server IPs, hostnames, or UUIDs on disk — links are indexed by a one-way SHA-256 fingerprint.
/// </summary>
public sealed class UsageAnalyticsService
{
    // Authentic VibeFarsi chart-core.tsx series palette (--chart-1 .. --chart-7)
    public static readonly string[] VibeChartPalette =
    [
        "#FFA640", // --chart-1 (Warm Amber-Orange Brand)
        "#4895EF", // --chart-2 (Sky Blue)
        "#2ACC8A", // --chart-3 (Emerald Mint)
        "#F14D4C", // --chart-4 (Coral Red)
        "#A855F7", // --chart-5 (Violet)
        "#38BDF8", // --chart-6 (Cyan)
        "#7C828D"  // --chart-7 (Neutral Slate / "سایر")
    ];

    private static readonly JsonSerializerOptions JsonOpts = new()
    {
        WriteIndented = false,
        PropertyNameCaseInsensitive = true,
        TypeInfoResolver = new DefaultJsonTypeInfoResolver()
    };

    private static readonly UTF8Encoding Utf8NoBom = new(false);
    private static readonly PersianCalendar Jalali = new();
    private static readonly string[] JalaliMonthsFa =
    [
        "", "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
        "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند"
    ];

    private readonly object _sync = new();
    private readonly string _filePath;
    private UsageAnalyticsStore _store = new();
    private readonly Queue<long> _liveTotalBpsWindow = new(64);
    private bool _dirty;
    private DateTime _lastFlushedUtc = DateTime.UtcNow;

    public UsageAnalyticsService(string baseDataDir)
    {
        _filePath = Path.Combine(baseDataDir, "usage_analytics_v1.json");
        LoadFromDisk();
        for (int i = 0; i < 40; i++)
            _liveTotalBpsWindow.Enqueue(0);
    }

    public static string ComputeStableLinkKey(ServerProfile p)
    {
        string raw = $"{(p.Protocol ?? "").Trim().ToLowerInvariant()}|{(p.Address ?? "").Trim().ToLowerInvariant()}|{p.Port}|{(p.UuidOrPassword ?? "").Trim()}";
        if (string.IsNullOrWhiteSpace(p.Address))
            raw = p.Id;
        byte[] hash = SHA256.HashData(Encoding.UTF8.GetBytes("SeyyedVPN_Usage_v1|" + raw));
        return Convert.ToHexString(hash)[..16].ToLowerInvariant();
    }

    private void LoadFromDisk()
    {
        lock (_sync)
        {
            try
            {
                if (File.Exists(_filePath))
                {
                    string json = File.ReadAllText(_filePath, Utf8NoBom);
                    var loaded = JsonSerializer.Deserialize<UsageAnalyticsStore>(json, JsonOpts);
                    if (loaded != null)
                        _store = loaded;
                }
            }
            catch
            {
                _store = new UsageAnalyticsStore();
            }

            _store.HourlyBuckets ??= new();
            _store.DailyBuckets ??= new();
            _store.LinkRecords ??= new();
            PruneOldBucketsLocked();
        }
    }

    private void PruneOldBucketsLocked()
    {
        var now = DateTime.Now;
        string minHourKey = now.AddHours(-72).ToString("yyyy-MM-dd-HH", CultureInfo.InvariantCulture);
        foreach (var k in _store.HourlyBuckets.Keys.Where(k => string.CompareOrdinal(k, minHourKey) < 0).ToList())
            _store.HourlyBuckets.Remove(k);

        string minDayKey = now.AddDays(-92).ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
        foreach (var k in _store.DailyBuckets.Keys.Where(k => string.CompareOrdinal(k, minDayKey) < 0).ToList())
            _store.DailyBuckets.Remove(k);
    }

    public void RecordSessionConnected(ServerProfile? profile)
    {
        if (profile == null) return;
        lock (_sync)
        {
            long nowUnix = DateTimeOffset.UtcNow.ToUnixTimeSeconds();
            if (_store.FirstRecordedUnix <= 0)
                _store.FirstRecordedUnix = nowUnix;

            _store.TotalSessions++;

            string dayKey = DateTime.Now.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
            if (!_store.DailyBuckets.TryGetValue(dayKey, out var dayB))
            {
                dayB = new TimeTrafficBucket();
                _store.DailyBuckets[dayKey] = dayB;
            }
            dayB.SessionCount++;

            var rec = GetOrCreateLinkRecordLocked(profile);
            rec.SessionCount++;
            rec.LastUsedUnix = nowUnix;
            _dirty = true;
        }
        FlushNow();
    }

    public void RecordTrafficTick(ServerProfile? profile, long upBps, long downBps, bool warpActive)
    {
        if (upBps < 0) upBps = 0;
        if (downBps < 0) downBps = 0;

        bool shouldFlush = false;
        lock (_sync)
        {
            long nowUnix = DateTimeOffset.UtcNow.ToUnixTimeSeconds();
            if (_store.FirstRecordedUnix <= 0)
                _store.FirstRecordedUnix = nowUnix;

            _store.TotalDownloadBytes += downBps;
            _store.TotalUploadBytes += upBps;
            _store.TotalActiveSeconds += 1;
            if (downBps > _store.PeakDownloadBps) _store.PeakDownloadBps = downBps;
            if (upBps > _store.PeakUploadBps) _store.PeakUploadBps = upBps;

            var now = DateTime.Now;
            string hrKey = now.ToString("yyyy-MM-dd-HH", CultureInfo.InvariantCulture);
            if (!_store.HourlyBuckets.TryGetValue(hrKey, out var hrB))
            {
                hrB = new TimeTrafficBucket();
                _store.HourlyBuckets[hrKey] = hrB;
            }
            hrB.DownloadBytes += downBps;
            hrB.UploadBytes += upBps;
            hrB.ActiveSeconds += 1;
            if (downBps > hrB.PeakDownBps) hrB.PeakDownBps = downBps;
            if (upBps > hrB.PeakUpBps) hrB.PeakUpBps = upBps;

            string dyKey = now.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
            if (!_store.DailyBuckets.TryGetValue(dyKey, out var dyB))
            {
                dyB = new TimeTrafficBucket();
                _store.DailyBuckets[dyKey] = dyB;
            }
            dyB.DownloadBytes += downBps;
            dyB.UploadBytes += upBps;
            dyB.ActiveSeconds += 1;
            if (downBps > dyB.PeakDownBps) dyB.PeakDownBps = downBps;
            if (upBps > dyB.PeakUpBps) dyB.PeakUpBps = upBps;

            if (profile != null)
            {
                var rec = GetOrCreateLinkRecordLocked(profile);
                rec.DownloadBytes += downBps;
                rec.UploadBytes += upBps;
                if (warpActive)
                    rec.WarpBytes += (downBps + upBps);
                rec.ConnectedSeconds += 1;
                if (downBps > rec.PeakDownBps) rec.PeakDownBps = downBps;
                if (upBps > rec.PeakUpBps) rec.PeakUpBps = upBps;
                rec.LastUsedUnix = nowUnix;
            }

            _liveTotalBpsWindow.Enqueue(downBps + upBps);
            while (_liveTotalBpsWindow.Count > 40)
                _liveTotalBpsWindow.Dequeue();

            _dirty = true;
            if ((DateTime.UtcNow - _lastFlushedUtc).TotalSeconds >= 15)
            {
                shouldFlush = true;
                _lastFlushedUtc = DateTime.UtcNow;
            }
        }

        if (shouldFlush)
        {
            _ = Task.Run(FlushNow);
        }
    }

    private LinkUsageRecord GetOrCreateLinkRecordLocked(ServerProfile p)
    {
        string key = ComputeStableLinkKey(p);
        if (!_store.LinkRecords.TryGetValue(key, out var rec))
        {
            rec = new LinkUsageRecord { LinkKey = key };
            _store.LinkRecords[key] = rec;
        }

        if (!string.IsNullOrWhiteSpace(p.Name))
            rec.DisplayName = p.Name;
        if (!string.IsNullOrWhiteSpace(p.CustomNameFa))
            rec.CustomNameFa = p.CustomNameFa;
        if (!string.IsNullOrWhiteSpace(p.CustomNameEn))
            rec.CustomNameEn = p.CustomNameEn;
        if (!string.IsNullOrWhiteSpace(p.CountryCode) && p.CountryCode != "GL")
            rec.CountryCode = p.CountryCode;
        else if (string.IsNullOrWhiteSpace(rec.CountryCode))
            rec.CountryCode = p.CountryCode ?? "GL";

        rec.Protocol = string.IsNullOrWhiteSpace(p.Protocol) ? "vless" : p.Protocol;
        rec.GroupName = string.IsNullOrWhiteSpace(p.GroupName) ? "SeyyedVPN" : p.GroupName;
        return rec;
    }

    public void SyncProfilesMetadata(IEnumerable<ServerProfile> profiles)
    {
        lock (_sync)
        {
            foreach (var p in profiles)
            {
                string key = ComputeStableLinkKey(p);
                if (_store.LinkRecords.TryGetValue(key, out var rec))
                {
                    if (!string.IsNullOrWhiteSpace(p.Name)) rec.DisplayName = p.Name;
                    if (!string.IsNullOrWhiteSpace(p.CustomNameFa)) rec.CustomNameFa = p.CustomNameFa;
                    if (!string.IsNullOrWhiteSpace(p.CustomNameEn)) rec.CustomNameEn = p.CustomNameEn;
                    if (!string.IsNullOrWhiteSpace(p.CountryCode)) rec.CountryCode = p.CountryCode;
                }
            }
        }
    }

    public void FlushNow()
    {
        string? jsonToSave = null;
        lock (_sync)
        {
            if (!_dirty) return;
            PruneOldBucketsLocked();
            jsonToSave = JsonSerializer.Serialize(_store, JsonOpts);
            _dirty = false;
            _lastFlushedUtc = DateTime.UtcNow;
        }

        if (jsonToSave != null)
        {
            try
            {
                string tmp = _filePath + ".tmp";
                File.WriteAllText(tmp, jsonToSave, Utf8NoBom);
                File.Move(tmp, _filePath, overwrite: true);
            }
            catch { }
        }
    }

    public void ResetAll()
    {
        lock (_sync)
        {
            _store = new UsageAnalyticsStore();
            _liveTotalBpsWindow.Clear();
            for (int i = 0; i < 40; i++)
                _liveTotalBpsWindow.Enqueue(0);
            _dirty = true;
        }
        FlushNow();
    }

    public void LoadDemoSampleDataForPreview(IReadOnlyList<ServerProfile> sampleProfiles)
    {
        lock (_sync)
        {
            _store = new UsageAnalyticsStore
            {
                FirstRecordedUnix = DateTimeOffset.UtcNow.AddDays(-24).ToUnixTimeSeconds(),
                TotalSessions = 68,
                PeakDownloadBps = (long)(24.6 * 1024 * 1024),
                PeakUploadBps = (long)(8.4 * 1024 * 1024)
            };

            var now = DateTime.Now;
            double[] dayPatternGb = [1.45, 2.10, 1.80, 3.25, 2.70, 4.15, 3.62];
            for (int d = 29; d >= 0; d--)
            {
                var dt = now.AddDays(-d);
                double baseGb = dayPatternGb[(29 - d) % dayPatternGb.Length] * (0.78 + ((d * 7) % 5) * 0.11);
                long down = (long)(baseGb * 0.82 * 1024 * 1024 * 1024);
                long up = (long)(baseGb * 0.18 * 1024 * 1024 * 1024);
                long sec = (long)(baseGb * 4200);
                _store.DailyBuckets[dt.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture)] = new TimeTrafficBucket
                {
                    DownloadBytes = down,
                    UploadBytes = up,
                    ActiveSeconds = sec,
                    SessionCount = 2 + (d % 4),
                    PeakDownBps = (long)(18.5 * 1024 * 1024)
                };
                _store.TotalDownloadBytes += down;
                _store.TotalUploadBytes += up;
                _store.TotalActiveSeconds += sec;
            }

            for (int h = 23; h >= 0; h--)
            {
                var ht = now.AddHours(-h);
                double wave = 0.08 + 0.28 * Math.Sin((23 - h) * 0.34) * Math.Sin((23 - h) * 0.34);
                long down = (long)(wave * 1024 * 1024 * 1024);
                long up = (long)(wave * 0.21 * 1024 * 1024 * 1024);
                _store.HourlyBuckets[ht.ToString("yyyy-MM-dd-HH", CultureInfo.InvariantCulture)] = new TimeTrafficBucket
                {
                    DownloadBytes = down,
                    UploadBytes = up,
                    ActiveSeconds = (long)(wave * 5400)
                };
            }

            (string Name, string Cc, double DownGb, double UpGb, int Hours, int Sess, double PeakMb)[] links =
            [
                ("آلمان ۱", "DE", 19.4, 3.8, 38, 24, 24.6),
                ("ترکیه", "TR", 13.2, 2.9, 27, 19, 19.8),
                ("اسپانیا", "ES", 8.6, 1.7, 16, 12, 17.4),
                ("آمریکا ۲", "US", 5.9, 1.3, 11, 8, 15.2),
                ("فنلاند", "FI", 3.1, 0.7, 6, 5, 14.1)
            ];

            for (int i = 0; i < links.Length; i++)
            {
                var l = links[i];
                var match = sampleProfiles.FirstOrDefault(p => p.CountryCode.Equals(l.Cc, StringComparison.OrdinalIgnoreCase));
                string key = match != null ? ComputeStableLinkKey(match) : $"demo_link_{i}";
                _store.LinkRecords[key] = new LinkUsageRecord
                {
                    LinkKey = key,
                    DisplayName = match?.Name ?? l.Name,
                    CountryCode = l.Cc,
                    Protocol = match?.Protocol ?? "vless",
                    DownloadBytes = (long)(l.DownGb * 1024 * 1024 * 1024),
                    UploadBytes = (long)(l.UpGb * 1024 * 1024 * 1024),
                    WarpBytes = (long)(l.DownGb * 0.45 * 1024 * 1024 * 1024),
                    ConnectedSeconds = l.Hours * 3600L + i * 720L,
                    SessionCount = l.Sess,
                    PeakDownBps = (long)(l.PeakMb * 1024 * 1024),
                    LastUsedUnix = DateTimeOffset.UtcNow.AddHours(-i * 3).ToUnixTimeSeconds()
                };
            }

            _liveTotalBpsWindow.Clear();
            double[] spark = [1.2, 1.8, 2.4, 2.1, 3.6, 4.8, 4.2, 5.9, 7.4, 6.8, 8.2, 9.5, 8.9, 11.2, 10.6, 12.8, 14.1, 13.5, 15.6, 16.4];
            foreach (var v in spark)
                _liveTotalBpsWindow.Enqueue((long)(v * 1024 * 1024));
            _dirty = false;
        }
    }

    public (long TotalDown, long TotalUp, long TodayDown, long TodayUp, long AvgDailyBytes, long TotalSeconds, int TotalSessions, long PeakDownBps, long PeakUpBps, long[] LiveSparkline)
        GetSummarySnapshot()
    {
        lock (_sync)
        {
            string todayKey = DateTime.Now.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
            _store.DailyBuckets.TryGetValue(todayKey, out var todayB);
            long tDown = todayB?.DownloadBytes ?? 0;
            long tUp = todayB?.UploadBytes ?? 0;

            int activeDays = Math.Max(1, _store.DailyBuckets.Count(kv => (kv.Value.DownloadBytes + kv.Value.UploadBytes) > 0));
            long totalAll = _store.TotalDownloadBytes + _store.TotalUploadBytes;
            long avgDaily = totalAll / activeDays;

            return (
                _store.TotalDownloadBytes,
                _store.TotalUploadBytes,
                tDown,
                tUp,
                avgDaily,
                _store.TotalActiveSeconds,
                _store.TotalSessions,
                _store.PeakDownloadBps,
                _store.PeakUploadBps,
                _liveTotalBpsWindow.ToArray()
            );
        }
    }

    public List<ChartTimePoint> GetTimeSeriesPoints(string rangeKey, string lang)
    {
        bool fa = string.Equals(lang, "fa", StringComparison.OrdinalIgnoreCase);
        var now = DateTime.Now;
        var list = new List<ChartTimePoint>();

        lock (_sync)
        {
            if (string.Equals(rangeKey, "24h", StringComparison.OrdinalIgnoreCase))
            {
                for (int i = 23; i >= 0; i--)
                {
                    var dt = now.AddHours(-i);
                    string k = dt.ToString("yyyy-MM-dd-HH", CultureInfo.InvariantCulture);
                    _store.HourlyBuckets.TryGetValue(k, out var b);
                    string hh = $"{dt.Hour:00}:00";
                    string axis = fa ? ToFaDigits(hh) : hh;
                    string tip = fa
                        ? $"ساعت {ToFaDigits(hh)} ({FormatJalaliDayMonth(dt, true)})"
                        : $"{dt:MMM dd} • {hh}";
                    list.Add(new ChartTimePoint
                    {
                        AxisLabel = axis,
                        TooltipTitle = tip,
                        DownloadBytes = b?.DownloadBytes ?? 0,
                        UploadBytes = b?.UploadBytes ?? 0,
                        ActiveSeconds = b?.ActiveSeconds ?? 0
                    });
                }
            }
            else
            {
                int days = string.Equals(rangeKey, "30d", StringComparison.OrdinalIgnoreCase) ? 30 : 7;
                for (int i = days - 1; i >= 0; i--)
                {
                    var dt = now.Date.AddDays(-i);
                    string k = dt.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
                    _store.DailyBuckets.TryGetValue(k, out var b);

                    string axis;
                    if (days == 7 && i == 0)
                        axis = fa ? "امروز" : "Today";
                    else if (days == 7 && i == 1)
                        axis = fa ? "دیروز" : "Yest.";
                    else
                        axis = FormatJalaliDayMonth(dt, fa);

                    string tip = fa
                        ? $"{GetPersianWeekday(dt.DayOfWeek)} {FormatJalaliDayMonth(dt, true)}"
                        : dt.ToString("ddd, MMM dd", CultureInfo.InvariantCulture);

                    list.Add(new ChartTimePoint
                    {
                        AxisLabel = axis,
                        TooltipTitle = tip,
                        DownloadBytes = b?.DownloadBytes ?? 0,
                        UploadBytes = b?.UploadBytes ?? 0,
                        ActiveSeconds = b?.ActiveSeconds ?? 0
                    });
                }
            }
        }

        return list;
    }

    public List<RankedLinkUsageItem> GetRankedLinks(string lang, IReadOnlyList<ServerProfile>? currentProfiles = null)
    {
        bool fa = string.Equals(lang, "fa", StringComparison.OrdinalIgnoreCase);
        lock (_sync)
        {
            var profileLookup = new Dictionary<string, ServerProfile>(StringComparer.OrdinalIgnoreCase);
            if (currentProfiles != null)
            {
                foreach (var p in currentProfiles)
                    profileLookup[ComputeStableLinkKey(p)] = p;
            }

            var records = _store.LinkRecords.Values
                .Where(r => r.TotalBytes > 0 || r.SessionCount > 0)
                .OrderByDescending(r => r.TotalBytes)
                .ThenByDescending(r => r.ConnectedSeconds)
                .ToList();

            long grandTotal = Math.Max(1, records.Sum(r => r.TotalBytes));
            var result = new List<RankedLinkUsageItem>(records.Count);

            for (int i = 0; i < records.Count; i++)
            {
                var r = records[i];
                profileLookup.TryGetValue(r.LinkKey, out var liveProf);

                string resolvedName = liveProf?.Name ?? "";
                if (string.IsNullOrWhiteSpace(resolvedName))
                {
                    resolvedName = fa && !string.IsNullOrWhiteSpace(r.CustomNameFa) ? r.CustomNameFa
                        : (!fa && !string.IsNullOrWhiteSpace(r.CustomNameEn) ? r.CustomNameEn : r.DisplayName);
                }
                if (string.IsNullOrWhiteSpace(resolvedName))
                    resolvedName = fa ? "سرور" : "Server";

                string cc = !string.IsNullOrWhiteSpace(liveProf?.CountryCode) && liveProf.CountryCode != "GL"
                    ? liveProf.CountryCode
                    : r.CountryCode;

                double pct = r.TotalBytes > 0 ? (r.TotalBytes * 100.0 / grandTotal) : 0.0;
                string color = VibeChartPalette[i % (VibeChartPalette.Length - 1)];

                result.Add(new RankedLinkUsageItem
                {
                    Rank = i + 1,
                    LinkKey = r.LinkKey,
                    Name = resolvedName,
                    CountryCode = string.IsNullOrWhiteSpace(cc) ? "GL" : cc.ToUpperInvariant(),
                    ProtocolBadge = (r.Protocol ?? "vless").Equals("shadowsocks", StringComparison.OrdinalIgnoreCase)
                        ? "SS"
                        : (r.Protocol ?? "VLESS").ToUpperInvariant(),
                    DownloadBytes = r.DownloadBytes,
                    UploadBytes = r.UploadBytes,
                    WarpBytes = r.WarpBytes,
                    SharePercent = pct,
                    ConnectedSeconds = r.ConnectedSeconds,
                    SessionCount = r.SessionCount,
                    PeakDownBps = r.PeakDownBps,
                    ColorHex = color
                });
            }

            return result;
        }
    }

    private static string FormatJalaliDayMonth(DateTime dt, bool fa)
    {
        if (!fa)
            return dt.ToString("MMM d", CultureInfo.InvariantCulture);

        try
        {
            int m = Jalali.GetMonth(dt);
            int d = Jalali.GetDayOfMonth(dt);
            string mName = (m >= 1 && m <= 12) ? JalaliMonthsFa[m] : m.ToString(CultureInfo.InvariantCulture);
            return $"{ToFaDigits(d.ToString(CultureInfo.InvariantCulture))} {mName}";
        }
        catch
        {
            return ToFaDigits(dt.ToString("MM/dd", CultureInfo.InvariantCulture));
        }
    }

    private static string GetPersianWeekday(DayOfWeek dow) => dow switch
    {
        DayOfWeek.Saturday => "شنبه",
        DayOfWeek.Sunday => "یکشنبه",
        DayOfWeek.Monday => "دوشنبه",
        DayOfWeek.Tuesday => "سه‌شنبه",
        DayOfWeek.Wednesday => "چهارشنبه",
        DayOfWeek.Thursday => "پنجشنبه",
        DayOfWeek.Friday => "جمعه",
        _ => ""
    };

    public static string ToFaDigits(string input)
    {
        if (string.IsNullOrEmpty(input)) return "";
        var sb = new StringBuilder(input.Length);
        foreach (char ch in input)
        {
            sb.Append(ch switch
            {
                >= '0' and <= '9' => (char)('۰' + (ch - '0')),
                '.' => '٫',
                '%' => '٪',
                _ => ch
            });
        }
        return sb.ToString();
    }

    public static string FormatBytesLocalized(long bytes, string lang, bool compactAxis = false)
    {
        bool fa = string.Equals(lang, "fa", StringComparison.OrdinalIgnoreCase);
        if (bytes <= 0)
            return fa ? (compactAxis ? "۰" : "۰ مگابایت") : (compactAxis ? "0" : "0 MB");

        const double KB = 1024.0;
        const double MB = KB * 1024.0;
        const double GB = MB * 1024.0;
        const double TB = GB * 1024.0;

        string num;
        string unit;
        if (bytes >= TB)
        {
            num = (bytes / TB).ToString("0.00", CultureInfo.InvariantCulture);
            unit = fa ? (compactAxis ? "TB" : "ترابایت") : "TB";
        }
        else if (bytes >= GB)
        {
            num = (bytes / GB).ToString(bytes >= 10 * GB ? "0.1" : "0.00", CultureInfo.InvariantCulture);
            // Fix "0.1" custom format mistake: "0.0" is 1 decimal place in .NET!
            if (bytes >= 10 * GB)
                num = (bytes / GB).ToString("0.0", CultureInfo.InvariantCulture);
            unit = fa ? (compactAxis ? "GB" : "گیگابایت") : "GB";
        }
        else if (bytes >= MB)
        {
            num = (bytes / MB).ToString(bytes >= 100 * MB ? "0" : "0.0", CultureInfo.InvariantCulture);
            unit = fa ? (compactAxis ? "MB" : "مگابایت") : "MB";
        }
        else
        {
            num = Math.Max(1, bytes / KB).ToString("0", CultureInfo.InvariantCulture);
            unit = fa ? (compactAxis ? "KB" : "کیلوبایت") : "KB";
        }

        if (fa)
            num = ToFaDigits(num);

        return $"{num} {unit}";
    }

    public static string FormatDurationLocalized(long totalSeconds, string lang)
    {
        bool fa = string.Equals(lang, "fa", StringComparison.OrdinalIgnoreCase);
        if (totalSeconds <= 0)
            return fa ? "۰ دقیقه" : "0m";

        long hours = totalSeconds / 3600;
        long mins = (totalSeconds % 3600) / 60;
        if (hours > 0)
        {
            string hStr = fa ? ToFaDigits(hours.ToString(CultureInfo.InvariantCulture)) : hours.ToString(CultureInfo.InvariantCulture);
            string mStr = fa ? ToFaDigits(mins.ToString(CultureInfo.InvariantCulture)) : mins.ToString(CultureInfo.InvariantCulture);
            return fa ? $"{hStr} ساعت و {mStr} دقیقه" : $"{hStr}h {mStr}m";
        }
        if (mins > 0)
        {
            string mStr = fa ? ToFaDigits(mins.ToString(CultureInfo.InvariantCulture)) : mins.ToString(CultureInfo.InvariantCulture);
            return fa ? $"{mStr} دقیقه" : $"{mStr}m";
        }
        string sStr = fa ? ToFaDigits(totalSeconds.ToString(CultureInfo.InvariantCulture)) : totalSeconds.ToString(CultureInfo.InvariantCulture);
        return fa ? $"{sStr} ثانیه" : $"{sStr}s";
    }

    public static string FormatPercentLocalized(double pct, string lang)
    {
        bool fa = string.Equals(lang, "fa", StringComparison.OrdinalIgnoreCase);
        string raw = pct.ToString(pct >= 10 ? "0.0" : "0.0", CultureInfo.InvariantCulture) + "%";
        return fa ? ToFaDigits(raw) : raw;
    }
}
