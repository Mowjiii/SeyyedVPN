using System.ComponentModel;
using System.Runtime.CompilerServices;
using System.Text.Json.Serialization;

namespace WindRay.Models;

public class SubscriptionItem : INotifyPropertyChanged
{
    public string Id { get; set; } = Guid.NewGuid().ToString("N");

    private string _name = "Subscription";
    public string Name
    {
        get => _name;
        set { _name = value; OnPropertyChanged(); }
    }

    public string Url { get; set; } = "";
    public bool Enabled { get; set; } = true;

    private DateTime? _lastUpdated;
    public DateTime? LastUpdated
    {
        get => _lastUpdated;
        set { _lastUpdated = value; OnPropertyChanged(); OnPropertyChanged(nameof(LastUpdatedText)); }
    }

    private int _serverCount;
    public int ServerCount
    {
        get => _serverCount;
        set { _serverCount = value; OnPropertyChanged(); }
    }

    private long _uploadBytes;
    public long UploadBytes
    {
        get => _uploadBytes;
        set { _uploadBytes = value; OnPropertyChanged(); NotifyQuota(); }
    }

    private long _downloadBytes;
    public long DownloadBytes
    {
        get => _downloadBytes;
        set { _downloadBytes = value; OnPropertyChanged(); NotifyQuota(); }
    }

    private long _totalBytes;
    public long TotalBytes
    {
        get => _totalBytes;
        set { _totalBytes = value; OnPropertyChanged(); NotifyQuota(); }
    }

    private long _expireUnix;
    public long ExpireUnix
    {
        get => _expireUnix;
        set { _expireUnix = value; OnPropertyChanged(); NotifyQuota(); }
    }

    [JsonIgnore]
    public bool HasQuotaInfo => TotalBytes > 0 || UploadBytes > 0 || DownloadBytes > 0 || ExpireUnix > 0;

    [JsonIgnore]
    public double UsagePercent
    {
        get
        {
            if (TotalBytes <= 0) return 0;
            double pct = ((double)(UploadBytes + DownloadBytes) / TotalBytes) * 100.0;
            return Math.Clamp(pct, 0, 100);
        }
    }

    [JsonIgnore]
    public string UsageText
    {
        get
        {
            long used = UploadBytes + DownloadBytes;
            if (TotalBytes > 0)
                return $"{FormatBytes(used)} / {FormatBytes(TotalBytes)}";
            if (used > 0)
                return $"Used: {FormatBytes(used)}";
            return "Traffic info unavailable";
        }
    }

    [JsonIgnore]
    public string ExpiryText
    {
        get
        {
            bool fa = UiDigitLocalizer.IsPersianUi;
            if (ExpireUnix <= 0) return fa ? "بدون انقضا" : "No Expiry";
            try
            {
                var exp = DateTimeOffset.FromUnixTimeSeconds(ExpireUnix).LocalDateTime;
                var diff = exp - DateTime.Now;
                if (diff.TotalDays < 0) return fa ? "منقضی شده" : "Expired";
                if (diff.TotalDays < 1)
                {
                    int hrs = Math.Max(1, (int)diff.TotalHours);
                    return fa ? $"{UiDigitLocalizer.Digits(hrs.ToString())} ساعت باقی‌مانده" : $"{hrs}h left";
                }
                int days = (int)Math.Ceiling(diff.TotalDays);
                return fa ? $"{UiDigitLocalizer.Digits(days.ToString())} روز باقی‌مانده" : $"{days} days left";
            }
            catch
            {
                return fa ? "بدون انقضا" : "No Expiry";
            }
        }
    }

    [JsonIgnore]
    public string LastUpdatedText => LastUpdated.HasValue
        ? (UiDigitLocalizer.IsPersianUi
            ? UiDigitLocalizer.Digits($"بروزرسانی {LastUpdated.Value:yyyy-MM-dd HH:mm} • {ServerCount} سرور")
            : $"Updated {LastUpdated.Value:yyyy-MM-dd HH:mm}  •  {ServerCount} servers")
        : (UiDigitLocalizer.IsPersianUi
            ? UiDigitLocalizer.Digits($"{ServerCount} سرور • بروزرسانی نشده")
            : $"{ServerCount} servers • Never updated");

    private void NotifyQuota()
    {
        OnPropertyChanged(nameof(HasQuotaInfo));
        OnPropertyChanged(nameof(UsagePercent));
        OnPropertyChanged(nameof(UsageText));
        OnPropertyChanged(nameof(ExpiryText));
        OnPropertyChanged(nameof(LastUpdatedText));
    }

    public static string FormatBytes(long bytes)
    {
        var inv = System.Globalization.CultureInfo.InvariantCulture;
        string raw;
        if (bytes < 1024) raw = $"{bytes} B";
        else
        {
            double kb = bytes / 1024.0;
            if (kb < 1024) raw = $"{kb.ToString("F1", inv)} KB";
            else
            {
                double mb = kb / 1024.0;
                if (mb < 1024) raw = $"{mb.ToString("F1", inv)} MB";
                else
                {
                    double gb = mb / 1024.0;
                    if (gb < 1000) raw = $"{gb.ToString("F2", inv)} GB";
                    else
                    {
                        double tb = gb / 1024.0;
                        raw = $"{tb.ToString("F2", inv)} TB";
                    }
                }
            }
        }
        return UiDigitLocalizer.Digits(raw);
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    protected void OnPropertyChanged([CallerMemberName] string? prop = null)
        => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(prop));
}
