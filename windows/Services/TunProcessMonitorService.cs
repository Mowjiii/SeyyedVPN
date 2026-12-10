using System.Collections.Concurrent;
using System.ComponentModel;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Net.Http;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using System.Text.Json;
using System.Windows;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using WindRay.Models;

namespace WindRay.Services;

public sealed class TunProcessEntry : INotifyPropertyChanged
{
    private long _sessionBytes;
    private bool _hasActiveSocket;
    private bool _isRunningNow;
    private bool _isTunneled = true;

    public string ExeName { get; init; } = "";
    public string ExeKey => ExeName.ToLowerInvariant();
    public string DisplayName { get; init; } = "";
    public string ExePath { get; init; } = "";
    public ImageSource? Icon { get; init; }

    public long SessionBytes
    {
        get => _sessionBytes;
        set
        {
            if (_sessionBytes == value) return;
            _sessionBytes = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(UsageText));
            OnPropertyChanged(nameof(LiveDotVisibility));
        }
    }

    public bool HasActiveSocket
    {
        get => _hasActiveSocket;
        set
        {
            if (_hasActiveSocket == value) return;
            _hasActiveSocket = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(LiveDotVisibility));
        }
    }

    public bool IsRunningNow
    {
        get => _isRunningNow;
        set
        {
            if (_isRunningNow == value) return;
            _isRunningNow = value;
            OnPropertyChanged();
        }
    }

    public bool IsTunneled
    {
        get => _isTunneled;
        set
        {
            if (_isTunneled == value) return;
            _isTunneled = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(CheckBgBrush));
            OnPropertyChanged(nameof(CheckBorderBrush));
            OnPropertyChanged(nameof(CheckMarkVisibility));
            OnPropertyChanged(nameof(RowBorderBrush));
        }
    }

    public string UsageText => _sessionBytes > 0
        ? SubscriptionItem.FormatBytes(_sessionBytes)
        : UiDigitLocalizer.Digits("0 B");

    public Visibility LiveDotVisibility => (_hasActiveSocket && _sessionBytes > 0)
        ? Visibility.Visible
        : Visibility.Collapsed;

    public Visibility CheckMarkVisibility => _isTunneled ? Visibility.Visible : Visibility.Collapsed;

    public System.Windows.Media.Brush CheckBgBrush => _isTunneled
        ? TunProcessMonitorService.CheckedFillBrush
        : System.Windows.Media.Brushes.Transparent;

    public System.Windows.Media.Brush CheckBorderBrush => _isTunneled
        ? TunProcessMonitorService.CheckedStrokeBrush
        : TunProcessMonitorService.UncheckedStrokeBrush;

    public System.Windows.Media.Brush RowBorderBrush => _isTunneled
        ? TunProcessMonitorService.RowTunBorderBrush
        : TunProcessMonitorService.RowBypassBorderBrush;

    public void RefreshDigitFormatting()
    {
        OnPropertyChanged(nameof(UsageText));
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    private void OnPropertyChanged([CallerMemberName] string? prop = null)
        => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(prop));
}

public static class TunProcessMonitorService
{
    public static readonly System.Windows.Media.Brush CheckedFillBrush = CreateFrozenBrush(16, 185, 129, 255);
    public static readonly System.Windows.Media.Brush CheckedStrokeBrush = CreateFrozenBrush(52, 211, 153, 255);
    public static readonly System.Windows.Media.Brush UncheckedStrokeBrush = CreateFrozenBrush(100, 116, 139, 190);
    public static readonly System.Windows.Media.Brush RowTunBorderBrush = CreateFrozenBrush(129, 140, 248, 48);
    public static readonly System.Windows.Media.Brush RowBypassBorderBrush = CreateFrozenBrush(148, 163, 184, 38);

    private static SolidColorBrush CreateFrozenBrush(byte r, byte g, byte b, byte a)
    {
        var br = new SolidColorBrush(System.Windows.Media.Color.FromArgb(a, r, g, b));
        br.Freeze();
        return br;
    }

    private static readonly HttpClient ClashHttp = new() { Timeout = TimeSpan.FromSeconds(1.8) };

    private static readonly object StatsLock = new();
    private static readonly Dictionary<string, long> LastConnBytesById = new(StringComparer.Ordinal);
    private static readonly Dictionary<string, long> CumulativeBytesByExe = new(StringComparer.OrdinalIgnoreCase);
    private static readonly HashSet<string> LiveTransferringExes = new(StringComparer.OrdinalIgnoreCase);

    private static readonly ConcurrentDictionary<string, string> KnownPathsByExe = new(StringComparer.OrdinalIgnoreCase);
    private static readonly ConcurrentDictionary<string, string> FriendlyNamesByPath = new(StringComparer.OrdinalIgnoreCase);
    private static readonly ConcurrentDictionary<string, ImageSource?> IconsByPath = new(StringComparer.OrdinalIgnoreCase);
    private static ImageSource? _fallbackAppIcon;

    // Pure OS / kernel / internal VPN processes that should never clutter the user-facing TUN app list
    private static readonly HashSet<string> ExcludedSystemExes = new(StringComparer.OrdinalIgnoreCase)
    {
        "system", "idle", "registry", "secure system", "memory compression",
        "smss.exe", "csrss.exe", "wininit.exe", "services.exe", "lsass.exe", "lsm.exe",
        "svchost.exe", "fontdrvhost.exe", "winlogon.exe", "dwm.exe", "sihost.exe",
        "taskhostw.exe", "ctfmon.exe", "conhost.exe", "dllhost.exe", "rundll32.exe",
        "runtimebroker.exe", "backgroundtaskhost.exe", "applicationframehost.exe",
        "searchhost.exe", "searchindexer.exe", "searchprotocolhost.exe", "searchfilterhost.exe",
        "startmenuexperiencehost.exe", "shellexperiencehost.exe", "textinputhost.exe",
        "lockapp.exe", "widgets.exe", "widgetservice.exe", "gamebarpresencewriter.exe",
        "securityhealthservice.exe", "securityhealthsystray.exe", "msmpeng.exe", "nissrv.exe",
        "spoolsv.exe", "audiodg.exe", "wmiprvse.exe", "wmiapsrv.exe", "unsecapp.exe",
        "mousocoreworker.exe", "tiworker.exe", "trustedinstaller.exe", "wuauclt.exe",
        "dashost.exe", "SgrmBroker.exe", "smartscreen.exe", "uhssvc.exe", "vds.exe",
        "vssvc.exe", "wlanext.exe", " explorer.exe", "explorer.exe",
        "seyyedvpn.exe", "windray.exe", "sing-box.exe", "xray.exe"
    };

    public static HashSet<string> ParseBypassSet(string? csv)
    {
        var set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        if (string.IsNullOrWhiteSpace(csv)) return set;

        foreach (var raw in csv.Split([',', ';', '\n', '\r'], StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            string clean = NormalizeExeName(raw);
            if (!string.IsNullOrWhiteSpace(clean) && !ExcludedSystemExes.Contains(clean))
                set.Add(clean);
        }
        return set;
    }

    public static string SerializeBypassSet(IEnumerable<string> exeNames)
    {
        return string.Join(",",
            exeNames
                .Select(NormalizeExeName)
                .Where(n => !string.IsNullOrWhiteSpace(n) && !ExcludedSystemExes.Contains(n))
                .Distinct(StringComparer.OrdinalIgnoreCase)
                .OrderBy(n => n, StringComparer.OrdinalIgnoreCase));
    }

    public static string NormalizeExeName(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return "";
        string name = Path.GetFileName(raw.Trim());
        if (string.IsNullOrWhiteSpace(name)) return "";
        if (!name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
            name += ".exe";
        return name;
    }

    public static void ResetSessionTraffic()
    {
        lock (StatsLock)
        {
            LastConnBytesById.Clear();
            CumulativeBytesByExe.Clear();
            LiveTransferringExes.Clear();
        }
    }

    public static void OnCoreRestartedKeepSessionTotals()
    {
        lock (StatsLock)
        {
            LastConnBytesById.Clear();
            LiveTransferringExes.Clear();
        }
    }

    public static async Task PollClashConnectionsAsync(int clashApiPort, CancellationToken ct = default)
    {
        if (clashApiPort <= 0) return;

        try
        {
            using var resp = await ClashHttp.GetAsync($"http://127.0.0.1:{clashApiPort}/connections", ct);
            if (!resp.IsSuccessStatusCode) return;

            string json = await resp.Content.ReadAsStringAsync(ct);
            if (string.IsNullOrWhiteSpace(json)) return;

            using var doc = JsonDocument.Parse(json);
            if (!doc.RootElement.TryGetProperty("connections", out var connsElem) ||
                connsElem.ValueKind != JsonValueKind.Array)
            {
                lock (StatsLock)
                {
                    LiveTransferringExes.Clear();
                }
                return;
            }

            var activeIds = new HashSet<string>(StringComparer.Ordinal);
            var activeExesNow = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

            lock (StatsLock)
            {
                foreach (var c in connsElem.EnumerateArray())
                {
                    string id = c.TryGetProperty("id", out var idEl) ? (idEl.GetString() ?? "") : "";
                    if (string.IsNullOrEmpty(id)) continue;

                    long up = c.TryGetProperty("upload", out var uEl) && uEl.TryGetInt64(out var uv) ? uv : 0;
                    long down = c.TryGetProperty("download", out var dEl) && dEl.TryGetInt64(out var dv) ? dv : 0;
                    long total = Math.Max(0, up + down);

                    string procName = "";
                    string procPath = "";
                    if (c.TryGetProperty("metadata", out var meta) && meta.ValueKind == JsonValueKind.Object)
                    {
                        if (meta.TryGetProperty("process", out var pEl))
                            procName = pEl.GetString() ?? "";
                        if (meta.TryGetProperty("processPath", out var ppEl))
                            procPath = ppEl.GetString() ?? "";
                    }

                    if (string.IsNullOrWhiteSpace(procName) && !string.IsNullOrWhiteSpace(procPath))
                        procName = Path.GetFileName(procPath);

                    string exeName = NormalizeExeName(procName);
                    if (string.IsNullOrWhiteSpace(exeName) || ExcludedSystemExes.Contains(exeName))
                        continue;

                    if (!string.IsNullOrWhiteSpace(procPath) && File.Exists(procPath))
                        KnownPathsByExe[exeName] = procPath;

                    activeIds.Add(id);

                    long prev = LastConnBytesById.TryGetValue(id, out var oldBytes) ? oldBytes : 0;
                    long delta = total >= prev ? (total - prev) : total;
                    LastConnBytesById[id] = total;

                    if (delta > 0)
                    {
                        CumulativeBytesByExe[exeName] =
                            (CumulativeBytesByExe.TryGetValue(exeName, out var acc) ? acc : 0) + delta;
                        activeExesNow.Add(exeName);
                    }
                    else if (!CumulativeBytesByExe.ContainsKey(exeName))
                    {
                        CumulativeBytesByExe[exeName] = 0;
                    }
                }

                // Prune closed connection IDs while preserving CumulativeBytesByExe
                if (LastConnBytesById.Count > activeIds.Count)
                {
                    var stale = LastConnBytesById.Keys.Where(k => !activeIds.Contains(k)).ToList();
                    foreach (var k in stale)
                        LastConnBytesById.Remove(k);
                }

                LiveTransferringExes.Clear();
                foreach (var ex in activeExesNow)
                    LiveTransferringExes.Add(ex);
            }
        }
        catch
        {
            // Non-fatal when core is restarting or idle
        }
    }

    public static List<TunProcessEntry> BuildProcessSnapshot(AppSettings settings, bool liveOnly)
    {
        var bypassSet = ParseBypassSet(settings.TunBypassProcesses);
        var activeSocketPids = GetActiveNetworkOwnerPids();

        string winDir = Environment.GetFolderPath(Environment.SpecialFolder.Windows);
        var runningByExe = new Dictionary<string, (string ExeName, string ExePath, bool HasWindow, bool HasSocket)>(StringComparer.OrdinalIgnoreCase);

        Process[] procs;
        try
        {
            procs = Process.GetProcesses();
        }
        catch
        {
            procs = [];
        }

        foreach (var p in procs)
        {
            try
            {
                string rawName = p.ProcessName;
                if (string.IsNullOrWhiteSpace(rawName)) continue;

                string exeName = NormalizeExeName(rawName);
                if (ExcludedSystemExes.Contains(exeName)) continue;

                bool hasWin = false;
                try { hasWin = p.MainWindowHandle != IntPtr.Zero; } catch { }
                bool hasSock = activeSocketPids.Contains(p.Id);

                string exePath = KnownPathsByExe.TryGetValue(exeName, out var cachedPath) ? cachedPath : "";
                if (string.IsNullOrEmpty(exePath))
                {
                    exePath = TryGetProcessExecutablePath(p);
                    if (!string.IsNullOrEmpty(exePath))
                        KnownPathsByExe[exeName] = exePath;
                }

                // Filter out low-level OS binaries inside C:\Windows unless they have a visible user window
                if (!string.IsNullOrEmpty(exePath) &&
                    !string.IsNullOrEmpty(winDir) &&
                    exePath.StartsWith(winDir, StringComparison.OrdinalIgnoreCase) &&
                    !exePath.Contains("WindowsApps", StringComparison.OrdinalIgnoreCase) &&
                    !hasWin)
                {
                    continue;
                }

                // If we cannot read path (protected system service) and it has neither window nor active socket, skip noise
                if (string.IsNullOrEmpty(exePath) && !hasWin && !hasSock)
                    continue;

                if (runningByExe.TryGetValue(exeName, out var existing))
                {
                    runningByExe[exeName] = (
                        existing.ExeName,
                        !string.IsNullOrEmpty(existing.ExePath) ? existing.ExePath : exePath,
                        existing.HasWindow || hasWin,
                        existing.HasSocket || hasSock);
                }
                else
                {
                    runningByExe[exeName] = (exeName, exePath, hasWin, hasSock);
                }
            }
            catch
            {
            }
            finally
            {
                try { p.Dispose(); } catch { }
            }
        }

        Dictionary<string, long> bytesSnap;
        HashSet<string> liveSnap;
        lock (StatsLock)
        {
            bytesSnap = new Dictionary<string, long>(CumulativeBytesByExe, StringComparer.OrdinalIgnoreCase);
            liveSnap = new HashSet<string>(LiveTransferringExes, StringComparer.OrdinalIgnoreCase);
        }

        var allKeys = new HashSet<string>(runningByExe.Keys, StringComparer.OrdinalIgnoreCase);
        foreach (var k in bytesSnap.Keys)
        {
            if (!ExcludedSystemExes.Contains(k))
                allKeys.Add(k);
        }
        foreach (var k in bypassSet)
        {
            if (!ExcludedSystemExes.Contains(k))
                allKeys.Add(k);
        }

        var result = new List<TunProcessEntry>(allKeys.Count);
        foreach (var key in allKeys)
        {
            bool isRunning = runningByExe.TryGetValue(key, out var runInfo);
            long usedBytes = bytesSnap.TryGetValue(key, out var b) ? b : 0;
            bool isBypassed = bypassSet.Contains(key);
            bool hasLiveTraffic = liveSnap.Contains(key);
            bool hasSocket = (isRunning && runInfo.HasSocket) || hasLiveTraffic;

            if (liveOnly && !isRunning && usedBytes <= 0 && !isBypassed)
                continue;

            if (liveOnly && isRunning && !runInfo.HasWindow && !hasSocket && usedBytes <= 0 && !isBypassed)
                continue;

            string exeName = isRunning ? runInfo.ExeName : NormalizeExeName(key);
            string exePath = isRunning && !string.IsNullOrEmpty(runInfo.ExePath)
                ? runInfo.ExePath
                : (KnownPathsByExe.TryGetValue(exeName, out var kp) ? kp : "");

            string displayName = ResolveFriendlyDisplayName(exeName, exePath);
            ImageSource? icon = ResolveCachedIcon(exePath);

            result.Add(new TunProcessEntry
            {
                ExeName = exeName,
                DisplayName = displayName,
                ExePath = exePath,
                Icon = icon,
                SessionBytes = usedBytes,
                HasActiveSocket = hasSocket,
                IsRunningNow = isRunning,
                IsTunneled = !isBypassed
            });
        }

        return result
            .OrderByDescending(x => x.SessionBytes)
            .ThenByDescending(x => x.HasActiveSocket)
            .ThenByDescending(x => !x.IsTunneled)
            .ThenByDescending(x => x.IsRunningNow)
            .ThenBy(x => x.DisplayName, StringComparer.CurrentCultureIgnoreCase)
            .ToList();
    }

    private static string ResolveFriendlyDisplayName(string exeName, string exePath)
    {
        if (!string.IsNullOrEmpty(exePath) && FriendlyNamesByPath.TryGetValue(exePath, out var cached))
            return cached;

        string fallback = Path.GetFileNameWithoutExtension(exeName);
        if (fallback.Length > 1)
            fallback = char.ToUpperInvariant(fallback[0]) + fallback[1..];

        if (!string.IsNullOrEmpty(exePath) && File.Exists(exePath))
        {
            try
            {
                var vi = FileVersionInfo.GetVersionInfo(exePath);
                string? desc = vi.FileDescription?.Trim();
                if (string.IsNullOrWhiteSpace(desc) || desc.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
                    desc = vi.ProductName?.Trim();

                if (!string.IsNullOrWhiteSpace(desc))
                {
                    FriendlyNamesByPath[exePath] = desc;
                    return desc;
                }
            }
            catch { }

            FriendlyNamesByPath[exePath] = fallback;
        }

        return fallback;
    }

    private static ImageSource? ResolveCachedIcon(string exePath)
    {
        if (!string.IsNullOrEmpty(exePath) && IconsByPath.TryGetValue(exePath, out var cached))
            return cached ?? GetFallbackAppIcon();

        if (!string.IsNullOrEmpty(exePath) && File.Exists(exePath))
        {
            try
            {
                using Icon? ico = Icon.ExtractAssociatedIcon(exePath);
                if (ico != null)
                {
                    var bmp = Imaging.CreateBitmapSourceFromHIcon(
                        ico.Handle,
                        Int32Rect.Empty,
                        BitmapSizeOptions.FromWidthAndHeight(40, 40));
                    bmp.Freeze();
                    IconsByPath[exePath] = bmp;
                    return bmp;
                }
            }
            catch { }

            IconsByPath[exePath] = null;
        }

        return GetFallbackAppIcon();
    }

    private static ImageSource GetFallbackAppIcon()
    {
        if (_fallbackAppIcon != null)
            return _fallbackAppIcon;

        var group = new DrawingGroup();
        using (var dc = group.Open())
        {
            var bgBrush = new SolidColorBrush(System.Windows.Media.Color.FromArgb(48, 129, 140, 248));
            var strokePen = new System.Windows.Media.Pen(
                new SolidColorBrush(System.Windows.Media.Color.FromRgb(129, 140, 248)), 1.6);
            dc.DrawRoundedRectangle(bgBrush, strokePen, new Rect(2, 2, 20, 20), 5, 5);

            var dotBrush = new SolidColorBrush(System.Windows.Media.Color.FromRgb(165, 180, 252));
            dc.DrawRoundedRectangle(dotBrush, null, new Rect(6, 6, 4.5, 4.5), 1.3, 1.3);
            dc.DrawRoundedRectangle(dotBrush, null, new Rect(13.5, 6, 4.5, 4.5), 1.3, 1.3);
            dc.DrawRoundedRectangle(dotBrush, null, new Rect(6, 13.5, 4.5, 4.5), 1.3, 1.3);
            dc.DrawRoundedRectangle(dotBrush, null, new Rect(13.5, 13.5, 4.5, 4.5), 1.3, 1.3);
        }
        group.Freeze();
        var img = new DrawingImage(group);
        img.Freeze();
        _fallbackAppIcon = img;
        return img;
    }

    private static string TryGetProcessExecutablePath(Process proc)
    {
        // QueryFullProcessImageName works even without SeDebugPrivilege on normal user & 32/64-bit processes
        IntPtr hProc = IntPtr.Zero;
        try
        {
            hProc = OpenProcess(0x1000 /* PROCESS_QUERY_LIMITED_INFORMATION */, false, proc.Id);
            if (hProc != IntPtr.Zero)
            {
                var sb = new System.Text.StringBuilder(1024);
                int size = sb.Capacity;
                if (QueryFullProcessImageNameW(hProc, 0, sb, ref size) && size > 0)
                    return sb.ToString(0, size);
            }
        }
        catch { }
        finally
        {
            if (hProc != IntPtr.Zero)
                CloseHandle(hProc);
        }

        try
        {
            return proc.MainModule?.FileName ?? "";
        }
        catch
        {
            return "";
        }
    }

    private static HashSet<int> GetActiveNetworkOwnerPids()
    {
        var pids = new HashSet<int>();
        ReadTcpOwnerPids(afInet: 2, pids);  // AF_INET (IPv4)
        ReadTcpOwnerPids(afInet: 23, pids); // AF_INET6 (IPv6)
        return pids;
    }

    private static void ReadTcpOwnerPids(uint afInet, HashSet<int> target)
    {
        uint buffSize = 0;
        // TCP_TABLE_OWNER_PID_ALL = 5
        uint ret = GetExtendedTcpTable(IntPtr.Zero, ref buffSize, false, afInet, 5, 0);
        if (buffSize == 0 || (ret != 0 && ret != 122 /* ERROR_INSUFFICIENT_BUFFER */))
            return;

        IntPtr buff = Marshal.AllocHGlobal((int)buffSize);
        try
        {
            if (GetExtendedTcpTable(buff, ref buffSize, false, afInet, 5, 0) != 0)
                return;

            int numEntries = Marshal.ReadInt32(buff);
            if (numEntries <= 0 || numEntries > 30000)
                return;

            int rowSize = afInet == 2 ? 24 : 56;
            int pidOffset = afInet == 2 ? 20 : 52;
            long baseAddr = buff.ToInt64() + 4;
            long endAddr = buff.ToInt64() + buffSize;

            for (int i = 0; i < numEntries; i++)
            {
                long rowAddr = baseAddr + (long)i * rowSize;
                if (rowAddr + rowSize > endAddr) break;
                int pid = Marshal.ReadInt32(new IntPtr(rowAddr + pidOffset));
                if (pid > 4)
                    target.Add(pid);
            }
        }
        catch { }
        finally
        {
            Marshal.FreeHGlobal(buff);
        }
    }

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern IntPtr OpenProcess(uint dwDesiredAccess, bool bInheritHandle, int dwProcessId);

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool QueryFullProcessImageNameW(IntPtr hProcess, uint dwFlags, System.Text.StringBuilder lpExeName, ref int lpdwSize);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool CloseHandle(IntPtr hObject);

    [DllImport("iphlpapi.dll", SetLastError = true)]
    private static extern uint GetExtendedTcpTable(
        IntPtr pTcpTable,
        ref uint pdwSize,
        bool bOrder,
        uint ulAf,
        int TableClass,
        uint Reserved);
}
