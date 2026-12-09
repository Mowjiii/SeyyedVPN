using System;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Windows.Forms;
using Microsoft.Win32;

[assembly: AssemblyTitle("SeyyedVPN Uninstaller")]
[assembly: AssemblyProduct("SeyyedVPN")]
[assembly: AssemblyVersion("2.9.2.292")]

namespace SeyyedVpnUninstaller
{
    internal static class Program
    {
        private const string UninstallRegKey = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\SeyyedVPN";
        private const string ProtocolRegKey = @"Software\Classes\seyyedvpn";

        [STAThread]
        private static int Main(string[] args)
        {
            bool silent = args.Any(a =>
                a.Equals("/S", StringComparison.OrdinalIgnoreCase) ||
                a.Equals("/SILENT", StringComparison.OrdinalIgnoreCase));

            if (!silent)
            {
                Application.EnableVisualStyles();
                var ans = MessageBox.Show(
                    "Ø¢ÛŒØ§ Ø§Ø² Ø­Ø°Ù Ø¨Ø±Ù†Ø§Ù…Ù‡ SeyyedVPN Ø§Ø² ÙˆÛŒÙ†Ø¯ÙˆØ² Ø§Ø·Ù…ÛŒÙ†Ø§Ù† Ø¯Ø§Ø±ÛŒØ¯ØŸ\n\nAre you sure you want to uninstall SeyyedVPN?",
                    "SeyyedVPN Uninstaller",
                    MessageBoxButtons.YesNo,
                    MessageBoxIcon.Question);
                if (ans != DialogResult.Yes) return 0;
            }

            string installDir = Path.GetDirectoryName(Process.GetCurrentProcess().MainModule.FileName);

            // 1. Stop running processes
            foreach (string name in new[] { "SeyyedVPN", "sing-box", "xray" })
            {
                try
                {
                    foreach (var p in Process.GetProcessesByName(name))
                    {
                        try { p.Kill(); p.WaitForExit(2000); } catch { }
                    }
                }
                catch { }
            }

            // 2. Ensure Windows System Proxy is turned off if left pointing to local loopback
            try
            {
                using (var inet = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Internet Settings", true))
                {
                    if (inet != null)
                    {
                        string srv = (inet.GetValue("ProxyServer") as string) ?? "";
                        if (srv.StartsWith("127.0.0.1:", StringComparison.OrdinalIgnoreCase))
                            inet.SetValue("ProxyEnable", 0, RegistryValueKind.DWord);
                    }
                }
            }
            catch { }

            // 3. Remove Shortcuts & Registry entries
            try
            {
                string deskLnk = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "SeyyedVPN.lnk");
                if (File.Exists(deskLnk)) File.Delete(deskLnk);

                string startLnk = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "SeyyedVPN.lnk");
                if (File.Exists(startLnk)) File.Delete(startLnk);

                Registry.CurrentUser.DeleteSubKeyTree(UninstallRegKey, false);
                Registry.CurrentUser.DeleteSubKeyTree(ProtocolRegKey, false);
            }
            catch { }

            // 4. Schedule install directory self-cleanup after Uninstall.exe exits
            if (!string.IsNullOrWhiteSpace(installDir) && Directory.Exists(installDir))
            {
                Process.Start(new ProcessStartInfo
                {
                    FileName = "cmd.exe",
                    Arguments = "/c ping 127.0.0.1 -n 3 >nul & rmdir /s /q \"" + installDir + "\"",
                    CreateNoWindow = true,
                    UseShellExecute = false
                });
            }

            if (!silent)
            {
                MessageBox.Show(
                    "Ø¨Ø±Ù†Ø§Ù…Ù‡ SeyyedVPN Ø¨Ø§ Ù…ÙˆÙÙ‚ÛŒØª Ø§Ø² Ø³ÛŒØ³ØªÙ… Ø­Ø°Ù Ø´Ø¯.",
                    "SeyyedVPN Uninstaller",
                    MessageBoxButtons.OK,
                    MessageBoxIcon.Information);
            }
            return 0;
        }
    }
}










