using System.Security.Cryptography;
using System.Text;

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
    public const int CurrentVersionCode = 341;
    public const string CurrentVersionName = "3.4.1";

    public static string ComputeDefaultHardwareDeviceId()
    {
        string raw = $"SeyyedVPN_WinDeviceId_v1:{Environment.MachineName}:{Environment.UserName}";
        return Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(raw))).ToLowerInvariant()[..32];
    }

    public string Language { get; set; } = "fa"; // "fa" or "en"
    public bool IsLightTheme { get; set; } = false;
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
    public bool AutoConnectOnStartup { get; set; } = false;
    public string SelectedServerId { get; set; } = "";
    public bool SmartAutoBestEnabled { get; set; } = false;
    public WarpRoutingMode WarpMode { get; set; } = WarpRoutingMode.Off;
    public string CustomWarpDomains { get; set; } = "";

    public bool SystemProxyWasDirty { get; set; } = false;
    public bool KillSwitchWasArmed { get; set; } = false;
}










