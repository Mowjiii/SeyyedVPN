using System.ComponentModel;
using System.Runtime.CompilerServices;
using System.Text.Json.Serialization;

namespace WindRay.Models;

public class ServerProfile : INotifyPropertyChanged
{
    public string Id { get; set; } = Guid.NewGuid().ToString("N");

    public ServerProfile CloneForSilentProbe()
    {
        var copy = (ServerProfile)MemberwiseClone();
        copy.PropertyChanged = null;
        return copy;
    }

    public string GetStableSyncKey()
    {
        string sk = (ServerKey ?? "").Trim();
        if (!string.IsNullOrEmpty(sk))
            return $"sk:{sk.ToLowerInvariant()}";
        string cc = !string.IsNullOrWhiteSpace(AdminCountryCode) ? AdminCountryCode.Trim() : (CountryCode ?? "").Trim();
        return $"ep:{(Protocol ?? "").Trim()}|{(Address ?? "").Trim()}|{Port}|{(UuidOrPassword ?? "").Trim()}|{(Path ?? "").Trim()}|{(Sni ?? "").Trim()}|{cc}|{(CustomNameFa ?? "").Trim()}|{(CustomNameEn ?? "").Trim()}|{(Name ?? "").Trim()}".ToLowerInvariant();
    }

    public static ServerProfile? FindMatching(IEnumerable<ServerProfile> candidates, ServerProfile? target)
    {
        if (target == null) return null;
        string tid = (target.Id ?? "").Trim();
        if (!string.IsNullOrEmpty(tid))
        {
            var byId = candidates.FirstOrDefault(p => string.Equals(p.Id, tid, StringComparison.OrdinalIgnoreCase));
            if (byId != null) return byId;
        }
        string key = target.GetStableSyncKey();
        return candidates.FirstOrDefault(p => string.Equals(p.GetStableSyncKey(), key, StringComparison.OrdinalIgnoreCase));
    }

    public static void EnsureUniqueIds(params IEnumerable<ServerProfile>[] lists)
    {
        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var list in lists)
        {
            foreach (var p in list)
            {
                string cur = (p.Id ?? "").Trim();
                if (string.IsNullOrEmpty(cur) || !seen.Add(cur))
                {
                    string fresh;
                    do { fresh = Guid.NewGuid().ToString("N"); } while (!seen.Add(fresh));
                    p.Id = fresh;
                }
            }
        }
    }

    public static void MergePreservingLocalState(
        IEnumerable<ServerProfile> previous,
        IEnumerable<ServerProfile> incoming,
        HashSet<string>? reservedIds = null)
    {
        var used = reservedIds ?? new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var prevQueues = new Dictionary<string, Queue<ServerProfile>>(StringComparer.OrdinalIgnoreCase);
        foreach (var oldP in previous)
        {
            string k = oldP.GetStableSyncKey();
            if (!prevQueues.TryGetValue(k, out var q))
            {
                q = new Queue<ServerProfile>();
                prevQueues[k] = q;
            }
            q.Enqueue(oldP);
        }

        foreach (var p in incoming)
        {
            string k = p.GetStableSyncKey();
            if (prevQueues.TryGetValue(k, out var q) && q.Count > 0)
            {
                var match = q.Dequeue();
                string candId = (match.Id ?? "").Trim();
                if (!string.IsNullOrEmpty(candId) && used.Add(candId))
                {
                    p.Id = candId;
                }
                else
                {
                    string fresh;
                    do { fresh = Guid.NewGuid().ToString("N"); } while (!used.Add(fresh));
                    p.Id = fresh;
                }
                p.IsFavorite = match.IsFavorite;
                p.LatencyMs = match.LatencyMs;
                p.JitterMs = match.JitterMs;
                p.DownMBps = match.DownMBps;
                p.UpMBps = match.UpMBps;
                if (string.IsNullOrWhiteSpace(p.CityFa) && !string.IsNullOrWhiteSpace(match.CityFa))
                    p.CityFa = match.CityFa;
                if (string.IsNullOrWhiteSpace(p.CityEn) && !string.IsNullOrWhiteSpace(match.CityEn))
                    p.CityEn = match.CityEn;
                if (string.IsNullOrWhiteSpace(p.ResolvedIp) && !string.IsNullOrWhiteSpace(match.ResolvedIp))
                    p.ResolvedIp = match.ResolvedIp;
            }
            else
            {
                string cur = (p.Id ?? "").Trim();
                if (string.IsNullOrEmpty(cur) || !used.Add(cur))
                {
                    string fresh;
                    do { fresh = Guid.NewGuid().ToString("N"); } while (!used.Add(fresh));
                    p.Id = fresh;
                }
            }
        }
    }

    private string _name = "Server";
    public string Name
    {
        get => _name;
        set { _name = value; OnPropertyChanged(); }
    }

    private string _countryCode = "GL";
    public string CountryCode
    {
        get => _countryCode;
        set { _countryCode = value; OnPropertyChanged(); OnPropertyChanged(nameof(CountryDisplay)); }
    }

    public string Protocol { get; set; } = "vless";
    public string Address { get; set; } = "";
    public int Port { get; set; } = 443;

    public string UuidOrPassword { get; set; } = "";
    public string SecondaryPassword { get; set; } = "";
    public string Method { get; set; } = "auto";
    public int AlterId { get; set; } = 0;
    public string Flow { get; set; } = "";

    public string Network { get; set; } = "tcp";
    public string HeaderType { get; set; } = "none";
    public string HostHeader { get; set; } = "";
    public string Path { get; set; } = "";
    public string ServiceName { get; set; } = "";

    public string Security { get; set; } = "none";
    public string Sni { get; set; } = "";
    public string Fingerprint { get; set; } = "chrome";
    public string Alpn { get; set; } = "";
    public bool AllowInsecure { get; set; } = false;
    public string PinnedPeerCertSha256 { get; set; } = "";
    public string VerifyPeerCertByName { get; set; } = "";
    public string RealityPublicKey { get; set; } = "";
    public string RealityShortId { get; set; } = "";
    public string RealityPqv { get; set; } = "";
    public string SpiderX { get; set; } = "";
    public string XhttpMode { get; set; } = "";

    public string ObfsType { get; set; } = "";
    public string ObfsPassword { get; set; } = "";
    public string CongestionControl { get; set; } = "bbr";

    // Locked mode: RawUri is wiped, address/UUID never displayed in UI
    public string RawUri { get; set; } = "";
    public string ServerKey { get; set; } = "";
    public string SubscriptionId { get; set; } = "";
    public string GroupName { get; set; } = "SeyyedVPN";
    public bool IsLocked { get; set; } = true;
    public string CustomNameFa { get; set; } = "";
    public string CustomNameEn { get; set; } = "";
    public string CityFa { get; set; } = "";
    public string CityEn { get; set; } = "";
    public string ResolvedIp { get; set; } = "";
    public string AdminCountryCode { get; set; } = "";

    private double _trafficMultiplier = 1.0;
    public double TrafficMultiplier
    {
        get => _trafficMultiplier;
        set
        {
            var safe = (double.IsNaN(value) || value < 0.0) ? 1.0 : Math.Round(value, 2);
            _trafficMultiplier = safe;
            OnPropertyChanged();
            OnPropertyChanged(nameof(MultiplierKind));
            OnPropertyChanged(nameof(MultiplierTagText));
        }
    }

    [JsonIgnore]
    public string MultiplierKind
    {
        get
        {
            if (TrafficMultiplier < 0.95) return "discount";
            if (TrafficMultiplier >= 2.5) return "high";
            if (TrafficMultiplier > 1.05) return "medium";
            return "none";
        }
    }

    [JsonIgnore]
    public string MultiplierTagText
    {
        get
        {
            if (TrafficMultiplier <= 0.001)
                return UiDigitLocalizer.IsPersianUi ? "رایگان • ۰x" : "Free • 0x";
            string rawNum = Math.Abs(TrafficMultiplier - Math.Round(TrafficMultiplier)) < 0.01
                ? $"{(int)Math.Round(TrafficMultiplier)}x"
                : string.Create(System.Globalization.CultureInfo.InvariantCulture, $"{TrafficMultiplier:F1}x");
            string num = UiDigitLocalizer.Digits(rawNum);
            return MultiplierKind switch
            {
                "discount" => UiDigitLocalizer.IsPersianUi ? $"ضریب کمتر {num}" : $"Lower {num}",
                "high" or "medium" => UiDigitLocalizer.IsPersianUi ? $"ضریب {num}" : $"{num}",
                _ => UiDigitLocalizer.IsPersianUi ? "بدون ضریب" : "1x"
            };
        }
    }

    private bool _isFavorite;
    public bool IsFavorite
    {
        get => _isFavorite;
        set { _isFavorite = value; OnPropertyChanged(); OnPropertyChanged(nameof(FavoriteStar)); }
    }

    private int _latencyMs = -1;
    [JsonIgnore]
    public int LatencyMs
    {
        get => _latencyMs;
        set
        {
            _latencyMs = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(LatencyText));
            OnPropertyChanged(nameof(PingPillText));
            OnPropertyChanged(nameof(LatencyCategory));
            OnPropertyChanged(nameof(PingDisplayLine));
        }
    }

    private int _jitterMs = -1;
    [JsonIgnore]
    public int JitterMs
    {
        get => _jitterMs;
        set
        {
            _jitterMs = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(JitterText));
        }
    }

    [JsonIgnore]
    public string JitterText => JitterMs >= 0 ? UiDigitLocalizer.Digits($"{JitterMs} ms") : "—";

    private bool _isActive;
    [JsonIgnore]
    public bool IsActive
    {
        get => _isActive;
        set
        {
            _isActive = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(ConnectPillText));
            OnPropertyChanged(nameof(SpeedRowConnectText));
        }
    }

    private bool _isFastestWinner;
    [JsonIgnore]
    public bool IsFastestWinner
    {
        get => _isFastestWinner;
        set
        {
            _isFastestWinner = value;
            OnPropertyChanged();
        }
    }

    private bool _isSpeedTesting;
    [JsonIgnore]
    public bool IsSpeedTesting
    {
        get => _isSpeedTesting;
        set
        {
            _isSpeedTesting = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(SpeedBtnText));
            OnPropertyChanged(nameof(SingleTestButtonText));
            OnPropertyChanged(nameof(DownSpeedCellText));
            OnPropertyChanged(nameof(UpSpeedCellText));
            OnPropertyChanged(nameof(PingDisplayLine));
        }
    }

    private double _downMbps;
    [JsonIgnore]
    public double DownMBps
    {
        get => _downMbps;
        set
        {
            _downMbps = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(SpeedBadgeText));
            OnPropertyChanged(nameof(HasSpeedBadge));
            OnPropertyChanged(nameof(DownSpeedCellText));
            OnPropertyChanged(nameof(PingDisplayLine));
        }
    }

    private double _upMbps;
    [JsonIgnore]
    public double UpMBps
    {
        get => _upMbps;
        set
        {
            _upMbps = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(SpeedBadgeText));
            OnPropertyChanged(nameof(HasSpeedBadge));
            OnPropertyChanged(nameof(UpSpeedCellText));
            OnPropertyChanged(nameof(PingDisplayLine));
        }
    }

    [JsonIgnore]
    public bool HasSpeedBadge => DownMBps > 0 || UpMBps > 0;

    [JsonIgnore]
    public string SpeedBadgeText => HasSpeedBadge
        ? UiDigitLocalizer.Digits(string.Create(System.Globalization.CultureInfo.InvariantCulture, $"↓{DownMBps:F1} ↑{UpMBps:F1} MB/s"))
        : "";

    [JsonIgnore]
    public string PingPillText => LatencyMs switch
    {
        -2 => "...",
        -1 => UiDigitLocalizer.IsPersianUi ? "آماده" : "Ready",
        0 => "Timeout",
        _ => UiDigitLocalizer.Digits($"{LatencyMs} ms")
    };

    [JsonIgnore]
    public string DownSpeedCellText => DownMBps > 0
        ? UiDigitLocalizer.Digits(string.Create(System.Globalization.CultureInfo.InvariantCulture, $"{DownMBps:F1} MB/s"))
        : (IsSpeedTesting ? "..." : "—");

    [JsonIgnore]
    public string UpSpeedCellText => UpMBps > 0
        ? UiDigitLocalizer.Digits(string.Create(System.Globalization.CultureInfo.InvariantCulture, $"{UpMBps:F1} MB/s"))
        : (IsSpeedTesting ? "..." : "—");

    [JsonIgnore]
    public string SingleTestButtonText => IsSpeedTesting
        ? "⏳"
        : (UiDigitLocalizer.IsPersianUi ? "▶ تست" : "▶ Test");

    [JsonIgnore]
    public string SpeedBtnText => IsSpeedTesting ? "⏳" : "⏱";

    [JsonIgnore]
    public string ConnectPillText => IsActive ? "Connected" : "Connect";

    [JsonIgnore]
    public string SpeedRowConnectText => IsActive
        ? (UiDigitLocalizer.IsPersianUi ? "✓ متصل" : "✓ Active")
        : (UiDigitLocalizer.IsPersianUi ? "اتصال" : "Connect");

    [JsonIgnore]
    public string FastestWinnerText => UiDigitLocalizer.IsPersianUi ? "🏆 سریع‌ترین" : "🏆 Fastest";

    [JsonIgnore]
    public string PingDisplayLine
    {
        get
        {
            var inv = System.Globalization.CultureInfo.InvariantCulture;
            if (IsSpeedTesting)
                return UiDigitLocalizer.Digits(string.Create(inv, $"Testing... ↓{DownMBps:F1} ↑{UpMBps:F1}"));

            if (HasSpeedBadge && LatencyMs > 0)
                return UiDigitLocalizer.Digits(string.Create(inv, $"{LatencyMs} ms • ↓{DownMBps:F1} ↑{UpMBps:F1} MB/s"));

            string pingPart = LatencyMs switch
            {
                -2 => "Ping: ...",
                -1 => $"{ProtocolBadge} • {(UiDigitLocalizer.IsPersianUi ? "آماده" : "Ready")}",
                0 => "Ping: Timeout",
                _ => UiDigitLocalizer.Digits($"Ping: {LatencyMs} ms")
            };
            return HasSpeedBadge
                ? UiDigitLocalizer.Digits(string.Create(inv, $"↓{DownMBps:F1} ↑{UpMBps:F1} MB/s"))
                : pingPart;
        }
    }

    [JsonIgnore]
    public string ProtocolBadge => Protocol.ToUpperInvariant() switch
    {
        "SHADOWSOCKS" => "SS",
        "HYSTERIA2" => "HY2",
        _ => Protocol.ToUpperInvariant()
    };

    [JsonIgnore]
    public string TransportSummary
    {
        get
        {
            var net = Network.Equals("tcp-http", StringComparison.OrdinalIgnoreCase)
                ? "TCP"
                : Network.ToUpperInvariant();
            var sec = Security.ToLowerInvariant() switch
            {
                "reality" => "Reality",
                "tls" => "TLS",
                _ => "Direct"
            };
            return $"🔒 {GroupName} • {net}/{sec}";
        }
    }

    [JsonIgnore]
    public string CountryDisplay => Services.CountryDetector.GetCountryName(CountryCode);

    [JsonIgnore]
    public string FavoriteStar => IsFavorite ? "★" : "☆";

    [JsonIgnore]
    public string LatencyText => LatencyMs switch
    {
        -2 => "...",
        -1 => "—",
        0 => "Timeout",
        _ => UiDigitLocalizer.Digits($"{LatencyMs} ms")
    };

    private string _ispHealthStatus = "";
    [JsonIgnore]
    public string IspHealthStatus
    {
        get => _ispHealthStatus;
        set
        {
            _ispHealthStatus = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(HasIspHealth));
        }
    }

    private string _ispHealthBadgeText = "";
    [JsonIgnore]
    public string IspHealthBadgeText
    {
        get => _ispHealthBadgeText;
        set
        {
            _ispHealthBadgeText = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(HasIspHealth));
        }
    }

    private int _ispHealthAvgMs;
    [JsonIgnore]
    public int IspHealthAvgMs
    {
        get => _ispHealthAvgMs;
        set
        {
            _ispHealthAvgMs = value;
            OnPropertyChanged();
        }
    }

    [JsonIgnore]
    public bool HasIspHealth => !string.IsNullOrWhiteSpace(IspHealthBadgeText);

    public void RefreshLocalizedBindings()
    {
        OnPropertyChanged(nameof(Name));
        OnPropertyChanged(nameof(LatencyText));
        OnPropertyChanged(nameof(PingPillText));
        OnPropertyChanged(nameof(JitterText));
        OnPropertyChanged(nameof(SpeedBadgeText));
        OnPropertyChanged(nameof(DownSpeedCellText));
        OnPropertyChanged(nameof(UpSpeedCellText));
        OnPropertyChanged(nameof(SingleTestButtonText));
        OnPropertyChanged(nameof(SpeedRowConnectText));
        OnPropertyChanged(nameof(FastestWinnerText));
        OnPropertyChanged(nameof(MultiplierTagText));
        OnPropertyChanged(nameof(PingDisplayLine));
        OnPropertyChanged(nameof(IspHealthBadgeText));
        OnPropertyChanged(nameof(HasIspHealth));
    }

    [JsonIgnore]
    public string LatencyCategory => LatencyMs switch
    {
        -2 => "Testing",
        -1 => "None",
        0 => "Bad",
        <= 160 => "Good",
        <= 350 => "Medium",
        _ => "Slow"
    };

    public event PropertyChangedEventHandler? PropertyChanged;
    protected void OnPropertyChanged([CallerMemberName] string? prop = null)
        => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(prop));
}
