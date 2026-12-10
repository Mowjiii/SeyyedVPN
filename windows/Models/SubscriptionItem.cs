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
            if (ExpireUnix <= 0) return "No Expiry";
            try
            {
                var exp = DateTimeOffset.FromUnixTimeSeconds(ExpireUnix).LocalDateTime;
                var diff = exp - DateTime.Now;
                if (diff.TotalDays < 0) return "Expired";
                if (diff.TotalDays < 1) return $"{Math.Max(1, (int)diff.TotalHours)}h left";
                return $"{(int)Math.Ceiling(diff.TotalDays)} days left";
            }
            catch
            {
                return "No Expiry";
            }
        }
    }

    [JsonIgnore]
    public string LastUpdatedText => LastUpdated.HasValue
        ? $"Updated {LastUpdated.Value:yyyy-MM-dd HH:mm}  •  {ServerCount} servers"
        : $"{ServerCount} servers • Never updated";

    private void NotifyQuota()
    {
        OnPropertyChanged(nameof(HasQuotaInfo));
        OnPropertyChanged(nameof(UsagePercent));
        OnPropertyChanged(nameof(UsageText));
        OnPropertyChanged(nameof(ExpiryText));
    }

    public static string FormatBytes(long bytes)
    {
        var inv = System.Globalization.CultureInfo.InvariantCulture;
        if (bytes < 1024) return $"{bytes} B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return $"{kb.ToString("F1", inv)} KB";
        double mb = kb / 1024.0;
        if (mb < 1024) return $"{mb.ToString("F1", inv)} MB";
        double gb = mb / 1024.0;
        if (gb < 1000) return $"{gb.ToString("F2", inv)} GB";
        double tb = gb / 1024.0;
        return $"{tb.ToString("F2", inv)} TB";
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    protected void OnPropertyChanged([CallerMemberName] string? prop = null)
        => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(prop));
}
