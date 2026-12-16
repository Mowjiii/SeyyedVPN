using System.Runtime.InteropServices;
using Microsoft.Win32;

namespace WindRay.Services;

public static class SystemProxyManager
{
    private const string InternetSettingsKey = @"Software\Microsoft\Windows\CurrentVersion\Internet Settings";
    private const int INTERNET_OPTION_SETTINGS_CHANGED = 39;
    private const int INTERNET_OPTION_REFRESH = 37;

    private const string LocalBypassList =
        "localhost;127.*;10.*;172.16.*;172.17.*;172.18.*;172.19.*;172.20.*;172.21.*;172.22.*;172.23.*;172.24.*;172.25.*;172.26.*;172.27.*;172.28.*;172.29.*;172.30.*;172.31.*;192.168.*;<local>";

    private const string IranWinInetQuickBypass =
        ";*.ir;*.xn--mgba3a4f16a;behpardakht.com;*.behpardakht.com;shaparak.com;*.shaparak.com;blubank.com;*.blubank.com;bankino.digital;*.bankino.digital;bankpasargad.com;*.bankpasargad.com;pasargadbank.com;*.pasargadbank.com;samanbank.com;*.samanbank.com;gardeshgari-bank.com;*.gardeshgari-bank.com;asanpardakht.net;*.asanpardakht.net;mydigipay.com;*.mydigipay.com;zarinpal.com;*.zarinpal.com;nextpay.org;*.nextpay.org;vandar.io;*.vandar.io;ramzinex.com;*.ramzinex.com;tabdeal.org;*.tabdeal.org;ompfinex.com;*.ompfinex.com;abantether.com;*.abantether.com;tetherland.com;*.tetherland.com;arvancloud.com;*.arvancloud.com;digikala.com;*.digikala.com;aparat.com;*.aparat.com;filimo.com;*.filimo.com;telewebion.com;*.telewebion.com;varzesh3.com;*.varzesh3.com;bale.ai;*.bale.ai;eitaa.com;*.eitaa.com";

    private static readonly object RefreshGate = new();
    private static Task _refreshChain = Task.CompletedTask;

    [DllImport("wininet.dll", SetLastError = true)]
    private static extern bool InternetSetOption(IntPtr hInternet, int dwOption, IntPtr lpBuffer, int dwBufferLength);

    public static void EnableSystemProxy(int port, bool bypassIran = false)
    {
        using var key = Registry.CurrentUser.OpenSubKey(InternetSettingsKey, writable: true);
        if (key == null) return;

        string overrideList = bypassIran ? LocalBypassList + IranWinInetQuickBypass : LocalBypassList;
        key.SetValue("ProxyServer", $"127.0.0.1:{port}", RegistryValueKind.String);
        key.SetValue("ProxyOverride", overrideList, RegistryValueKind.String);
        key.SetValue("ProxyEnable", 1, RegistryValueKind.DWord);

        QueueRefreshWinInetAsync();
    }

    public static void DisableSystemProxy(bool synchronous = false)
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(InternetSettingsKey, writable: true);
            if (key == null) return;

            var cur = key.GetValue("ProxyEnable");
            bool wasEnabled = cur is int i && i != 0;
            key.SetValue("ProxyEnable", 0, RegistryValueKind.DWord);
            if (synchronous)
                RefreshWinInetCore();
            else if (wasEnabled)
                QueueRefreshWinInetAsync();
        }
        catch
        {
            // Ignore cleanup failure
        }
    }

    private static void QueueRefreshWinInetAsync()
    {
        lock (RefreshGate)
        {
            _refreshChain = _refreshChain.ContinueWith(
                _ => RefreshWinInetCore(),
                CancellationToken.None,
                TaskContinuationOptions.None,
                TaskScheduler.Default);
        }
    }

    private static void RefreshWinInetCore()
    {
        try
        {
            InternetSetOption(IntPtr.Zero, INTERNET_OPTION_SETTINGS_CHANGED, IntPtr.Zero, 0);
            InternetSetOption(IntPtr.Zero, INTERNET_OPTION_REFRESH, IntPtr.Zero, 0);
        }
        catch
        {
            // Ignore P/Invoke failure
        }
    }
}
