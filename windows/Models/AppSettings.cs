using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using Microsoft.Win32;
using WindRay.Services;

namespace WindRay.Models;

public enum ConnectionMode
{
    SystemProxy = 0,
    Tun = 1
}

public enum WarpRoutingMode
{
    Off = 0,
    Smart = 1,
    Full = 2
}

public class AppSettings
{
    public const int CurrentVersionCode = 442;
    public const string CurrentVersionName = "4.4.2";

    private const string CodeAlphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static readonly Lazy<string> CachedMachineGuid = new(ReadWindowsMachineGuid);
    private static readonly Lazy<string> CachedDeviceCode = new(ComputeHardwareDeviceCodeInternal);
    private static readonly Lazy<string> CachedDeviceModel = new(ResolveWindowsHardwareModelInternal);

    public static string HardwareDeviceCode => CachedDeviceCode.Value;
    public static string HardwareDeviceModel => CachedDeviceModel.Value;
    public static string HardwareOsSummary => ResolveWindowsOsSummaryInternal();

    private static string ReadWindowsMachineGuid()
    {
        foreach (var view in new[] { RegistryView.Registry64, RegistryView.Registry32 })
        {
            try
            {
                using var hklm = RegistryKey.OpenBaseKey(RegistryHive.LocalMachine, view);
                using var crypto = hklm.OpenSubKey(@"SOFTWARE\Microsoft\Cryptography");
                string? guid = crypto?.GetValue("MachineGuid")?.ToString()?.Trim();
                if (!string.IsNullOrWhiteSpace(guid))
                    return guid.ToLowerInvariant();
            }
            catch { }
        }
        return $"{Environment.MachineName}:{Environment.UserName}".ToLowerInvariant();
    }

    private static string ComputeHardwareDeviceCodeInternal()
    {
        string raw = $"SeyyedVPN_HwCode_v1:windows:{CachedMachineGuid.Value}:{Environment.MachineName}:{Environment.UserName}";
        byte[] hash = SHA256.HashData(Encoding.UTF8.GetBytes(raw));
        Span<char> chars = stackalloc char[10];
        for (int i = 0; i < 10; i++)
            chars[i] = CodeAlphabet[hash[i] % 32];
        return $"SVPN-WIN-{new string(chars)}";
    }

    public static string ComputeDefaultHardwareDeviceId()
    {
        string raw = $"SeyyedVPN_WinDeviceId_v1:{CachedMachineGuid.Value}:{Environment.MachineName}:{Environment.UserName}";
        return Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(raw))).ToLowerInvariant()[..32];
    }

    private static bool IsGenericOemPlaceholder(string? s)
    {
        if (string.IsNullOrWhiteSpace(s)) return true;
        string v = s.Trim();
        return v.Contains("System Product Name", StringComparison.OrdinalIgnoreCase) ||
               v.Contains("System Manufacturer", StringComparison.OrdinalIgnoreCase) ||
               v.Contains("To Be Filled", StringComparison.OrdinalIgnoreCase) ||
               v.Equals("Default string", StringComparison.OrdinalIgnoreCase) ||
               v.Equals("None", StringComparison.OrdinalIgnoreCase);
    }

    private static string ResolveWindowsHardwareModelInternal()
    {
        string host = Environment.MachineName;
        try
        {
            using var hklm = RegistryKey.OpenBaseKey(RegistryHive.LocalMachine, RegistryView.Registry64);
            using var bios = hklm.OpenSubKey(@"HARDWARE\DESCRIPTION\System\BIOS");
            string? mfr = bios?.GetValue("SystemManufacturer")?.ToString()?.Trim();
            string? prod = bios?.GetValue("SystemProductName")?.ToString()?.Trim();

            var parts = new List<string>();
            if (!IsGenericOemPlaceholder(mfr)) parts.Add(mfr!);
            if (!IsGenericOemPlaceholder(prod) &&
                (parts.Count == 0 || !prod!.StartsWith(parts[0], StringComparison.OrdinalIgnoreCase)))
            {
                parts.Add(prod!);
            }
            if (parts.Count > 0)
                return $"{string.Join(" ", parts)} ({host})";

            using var cpuKey = hklm.OpenSubKey(@"HARDWARE\DESCRIPTION\System\CentralProcessor\0");
            string? cpu = cpuKey?.GetValue("ProcessorNameString")?.ToString()?.Trim();
            if (!string.IsNullOrWhiteSpace(cpu))
            {
                cpu = System.Text.RegularExpressions.Regex.Replace(cpu, @"\s+", " ");
                cpu = cpu.Replace("(R)", "").Replace("(TM)", "").Trim();
                return $"{host} • {cpu}";
            }
        }
        catch { }
        return host;
    }

    private static string ResolveWindowsOsSummaryInternal()
    {
        var v = Environment.OSVersion.Version;
        string winName = v.Build >= 22000 ? "Windows 11" : "Windows 10";
        string edition = StorageService.IsInstalledEdition ? "Setup" : "Portable";
        return $"{winName} (Build {v.Build}) • {RuntimeInformation.OSArchitecture} • {edition}";
    }

    public string Language { get; set; } = "fa"; // "fa" or "en"
    public bool IsLightTheme { get; set; } = false;
    public string UiStyle { get; set; } = "obsidian";
    public bool TutorialCompleted { get; set; } = false;
    public bool SpotlightTourDone { get; set; } = false;
    public string DeviceId { get; set; } = ComputeDefaultHardwareDeviceId();
    public int DismissedAnnouncementId { get; set; } = 0;

    public ConnectionMode Mode { get; set; } = ConnectionMode.SystemProxy;
    public bool AlwaysElevateForTun { get; set; } = false;
    public bool KillSwitchEnabled { get; set; } = false;
    public int MixedPort { get; set; } = 15808;
    public int ClashApiPort { get; set; } = 15909;
    public string RemoteDns { get; set; } = "8.8.8.8";
    public string DirectDns { get; set; } = "local";
    public bool BypassLan { get; set; } = true;
    public bool BypassIran { get; set; } = true;
    public string TunStack { get; set; } = "mixed";
    public int TunMtu { get; set; } = 1400;
    public bool MinimizeToTrayOnClose { get; set; } = true;
    public bool SwitchSoundEnabled { get; set; } = true;
    public bool AutoConnectOnStartup { get; set; } = false;
    public string SelectedServerId { get; set; } = "";
    public bool SmartAutoBestEnabled { get; set; } = false;
    public WarpRoutingMode WarpMode { get; set; } = WarpRoutingMode.Off;
    public string OobDpiMode { get; set; } = "off"; // "off", "oob" (MCI), "fragA" (Irancell), "auto"
    public string CustomWarpDomains { get; set; } = "";
    public string TunBypassProcesses { get; set; } = "";
    public bool LanShareEnabled { get; set; } = false;
    public bool EnforceAdBlock { get; set; } = false;
    public bool EnforceFamilySafe { get; set; } = false;
    public bool RadarOptIn { get; set; } = true;
    public bool NotificationsEnabled { get; set; } = true;
    public bool HideTimeoutServers { get; set; } = false;
    public string LastNotifAlertDay { get; set; } = "";
    public int LastSeenPushId { get; set; } = 0;
    public string LastKnownPhysicalNetworkKey { get; set; } = "";
    public string LastKnownIspId { get; set; } = "";
    public string LastKnownIspNameFa { get; set; } = "";
    public string LastKnownIspNameEn { get; set; } = "";

    public bool SystemProxyWasDirty { get; set; } = false;
    public bool KillSwitchWasArmed { get; set; } = false;
    public double WindowWidth { get; set; } = 1120;
    public double WindowHeight { get; set; } = 780;
}

public static class UiDigitLocalizer
{
    public static volatile bool IsPersianUi = true;

    public static string Digits(string? input)
    {
        if (string.IsNullOrEmpty(input) || !IsPersianUi) return input ?? "";
        var chars = input.ToCharArray();
        for (int i = 0; i < chars.Length; i++)
        {
            char c = chars[i];
            if (c is >= '0' and <= '9')
                chars[i] = (char)('۰' + (c - '0'));
            else if (c == '%')
                chars[i] = '٪';
        }
        return new string(chars);
    }

    public static string SmartTitleDigits(string? input)
    {
        if (string.IsNullOrEmpty(input) || !IsPersianUi) return input ?? "";
        var sb = new StringBuilder(input.Length);
        int i = 0;
        while (i < input.Length)
        {
            if (input[i] is >= '0' and <= '9')
            {
                bool attachedStart = i > 0 && IsAsciiLetter(input[i - 1]);
                int j = i;
                while (j < input.Length && (input[j] is >= '0' and <= '9' or '.'))
                    j++;
                bool attachedEnd = j < input.Length && IsAsciiLetter(input[j]);
                for (int k = i; k < j; k++)
                {
                    char c = input[k];
                    sb.Append(!attachedStart && !attachedEnd && c is >= '0' and <= '9'
                        ? (char)('۰' + (c - '0'))
                        : c);
                }
                i = j;
            }
            else
            {
                sb.Append(input[i]);
                i++;
            }
        }
        return sb.ToString();
    }

    public static string ToAsciiDigits(string? input)
    {
        if (string.IsNullOrEmpty(input)) return "";
        var chars = input.ToCharArray();
        for (int i = 0; i < chars.Length; i++)
        {
            char c = chars[i];
            if (c is >= '۰' and <= '۹')
                chars[i] = (char)('0' + (c - '۰'));
            else if (c is >= '٠' and <= '٩')
                chars[i] = (char)('0' + (c - '٠'));
            else if (c is '٫' or '،')
                chars[i] = '.';
        }
        return new string(chars);
    }

    private static bool IsAsciiLetter(char c) => c is (>= 'A' and <= 'Z') or (>= 'a' and <= 'z');
}










