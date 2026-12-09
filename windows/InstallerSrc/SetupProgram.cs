using System;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Win32;

[assembly: AssemblyTitle("SeyyedVPN Setup")]
[assembly: AssemblyDescription("SeyyedVPN Official Windows Installer")]
[assembly: AssemblyCompany("SeyyedVPN")]
[assembly: AssemblyProduct("SeyyedVPN")]
[assembly: AssemblyVersion("2.9.2.292")]
[assembly: AssemblyFileVersion("2.9.2.292")]

namespace SeyyedVpnSetup
{
    internal static class Program
    {
        public const string AppVersion = "2.9.2";
        public const string MagicFooter = "SVPNPKG1";
        public const string UninstallRegKey = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\SeyyedVPN";
        public const string ProtocolRegKey = @"Software\Classes\seyyedvpn";

        [DllImport("user32.dll")]
        private static extern bool SetProcessDPIAware();

        [STAThread]
        private static int Main(string[] args)
        {
            try { SetProcessDPIAware(); } catch { }

            bool silent = false;
            bool autoLaunch = false;
            string customDir = null;

            foreach (string a in args)
            {
                if (a.Equals("/S", StringComparison.OrdinalIgnoreCase) ||
                    a.Equals("/SILENT", StringComparison.OrdinalIgnoreCase) ||
                    a.Equals("/VERYSILENT", StringComparison.OrdinalIgnoreCase))
                    silent = true;
                else if (a.Equals("/LAUNCH", StringComparison.OrdinalIgnoreCase))
                    autoLaunch = true;
                else if (a.StartsWith("/DIR=", StringComparison.OrdinalIgnoreCase))
                    customDir = a.Substring(5).Trim('"');
            }

            string defaultDir = GetExistingOrDefaultInstallDir();
            if (!string.IsNullOrWhiteSpace(customDir))
                defaultDir = customDir;

            if (silent)
            {
                try
                {
                    InstallerEngine.PerformInstall(defaultDir, true, true, null);
                    if (autoLaunch)
                    {
                        string exe = Path.Combine(defaultDir, "SeyyedVPN.exe");
                        if (File.Exists(exe))
                            Process.Start(new ProcessStartInfo { FileName = exe, WorkingDirectory = defaultDir, UseShellExecute = true });
                    }
                    return 0;
                }
                catch
                {
                    return 1;
                }
            }

            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new SetupForm(defaultDir));
            return 0;
        }

        public static string GetExistingOrDefaultInstallDir()
        {
            try
            {
                using (var key = Registry.CurrentUser.OpenSubKey(UninstallRegKey))
                {
                    string prev = key != null ? (key.GetValue("InstallLocation") as string) : null;
                    if (!string.IsNullOrWhiteSpace(prev))
                        return prev;
                }
            }
            catch { }

            string localAppData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
            return Path.Combine(localAppData, "Programs", "SeyyedVPN");
        }
    }

    internal static class InstallerEngine
    {
        public static void PerformInstall(
            string targetDir,
            bool createDesktopShortcut,
            bool createStartMenuShortcut,
            Action<int, string> onProgress)
        {
            if (onProgress != null) onProgress(5, "Ø¯Ø± Ø­Ø§Ù„ Ø¨Ø³ØªÙ† Ù¾Ø±Ø¯Ø§Ø²Ø´â€ŒÙ‡Ø§ÛŒ Ù‚Ø¨Ù„ÛŒ SeyyedVPN...");
            StopRunningInstances();

            Directory.CreateDirectory(targetDir);

            string selfExe = Process.GetCurrentProcess().MainModule.FileName;
            string tempZip = Path.Combine(Path.GetTempPath(), "svpn_payload_" + Guid.NewGuid().ToString("N") + ".zip");

            try
            {
                if (onProgress != null) onProgress(12, "Ø¯Ø± Ø­Ø§Ù„ Ø¢Ù…Ø§Ø¯Ù‡â€ŒØ³Ø§Ø²ÛŒ Ø¨Ø³ØªÙ‡ Ù†ØµØ¨ÛŒ...");
                ExtractOverlayZipToTemp(selfExe, tempZip);

                using (var archive = ZipFile.OpenRead(tempZip))
                {
                    int total = Math.Max(1, archive.Entries.Count);
                    int idx = 0;
                    foreach (var entry in archive.Entries)
                    {
                        idx++;
                        string rel = entry.FullName.Replace('/', Path.DirectorySeparatorChar);
                        string destPath = Path.Combine(targetDir, rel);

                        if (string.IsNullOrEmpty(entry.Name))
                        {
                            Directory.CreateDirectory(destPath);
                            continue;
                        }

                        Directory.CreateDirectory(Path.GetDirectoryName(destPath));
                        int pct = 15 + (int)((idx * 72.0) / total);
                        if (onProgress != null) onProgress(pct, "Ø¯Ø± Ø­Ø§Ù„ Ù†ØµØ¨: " + entry.Name);

                        using (var inStream = entry.Open())
                        using (var outStream = File.Create(destPath))
                        {
                            inStream.CopyTo(outStream);
                        }
                    }
                }

                // Mark as installed edition so user vault/settings live safely in %LOCALAPPDATA%\SeyyedVPN\data
                File.WriteAllText(Path.Combine(targetDir, "installed.mode"), Program.AppVersion, Encoding.UTF8);

                if (onProgress != null) onProgress(91, "Ø¯Ø± Ø­Ø§Ù„ Ø«Ø¨Øª Ø¯Ø± ÙˆÛŒÙ†Ø¯ÙˆØ² Ùˆ Ø³Ø§Ø®Øª Ù…ÛŒØ§Ù†Ø¨Ø±Ù‡Ø§...");
                string mainExe = Path.Combine(targetDir, "SeyyedVPN.exe");
                string uninstExe = Path.Combine(targetDir, "Uninstall.exe");

                RegisterUninstallerAndProtocol(targetDir, mainExe, uninstExe);

                if (createDesktopShortcut)
                {
                    string deskLnk = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "SeyyedVPN.lnk");
                    CreateShortcut(deskLnk, mainExe, targetDir, "SeyyedVPN Secure Client");
                }

                if (createStartMenuShortcut)
                {
                    string programsDir = Environment.GetFolderPath(Environment.SpecialFolder.Programs);
                    string startLnk = Path.Combine(programsDir, "SeyyedVPN.lnk");
                    CreateShortcut(startLnk, mainExe, targetDir, "SeyyedVPN Secure Client");
                }

                if (onProgress != null) onProgress(100, "Ù†ØµØ¨ SeyyedVPN Ø¨Ø§ Ù…ÙˆÙÙ‚ÛŒØª Ú©Ø§Ù…Ù„ Ø´Ø¯ âœ“");
            }
            finally
            {
                try { if (File.Exists(tempZip)) File.Delete(tempZip); } catch { }
            }
        }

        private static void ExtractOverlayZipToTemp(string selfExePath, string tempZipPath)
        {
            using (var fs = new FileStream(selfExePath, FileMode.Open, FileAccess.Read, FileShare.Read))
            {
                if (fs.Length < 32)
                    throw new InvalidOperationException("ÙØ§ÛŒÙ„ Ù†ØµØ¨ÛŒ Ù†Ø§Ù‚Øµ Ø§Ø³Øª.");

                fs.Seek(-16, SeekOrigin.End);
                byte[] footer = new byte[16];
                int r = fs.Read(footer, 0, 16);
                if (r != 16)
                    throw new InvalidOperationException("Ø§Ù…Ø¶Ø§ÛŒ Ø¨Ø³ØªÙ‡ Ù†ØµØ¨ÛŒ Ø®ÙˆØ§Ù†Ø¯Ù‡ Ù†Ø´Ø¯.");

                long zipLen = BitConverter.ToInt64(footer, 0);
                string magic = Encoding.ASCII.GetString(footer, 8, 8);
                if (magic != Program.MagicFooter || zipLen <= 0 || zipLen > fs.Length - 16)
                    throw new InvalidOperationException("Ø³Ø§Ø®ØªØ§Ø± Ø¨Ø³ØªÙ‡ Ù†ØµØ¨ÛŒ Ù…Ø¹ØªØ¨Ø± Ù†ÛŒØ³Øª.");

                long zipStart = fs.Length - 16 - zipLen;
                fs.Seek(zipStart, SeekOrigin.Begin);

                using (var outFs = File.Create(tempZipPath))
                {
                    byte[] buf = new byte[65536];
                    long remaining = zipLen;
                    while (remaining > 0)
                    {
                        int toRead = (int)Math.Min(buf.Length, remaining);
                        int got = fs.Read(buf, 0, toRead);
                        if (got <= 0) break;
                        outFs.Write(buf, 0, got);
                        remaining -= got;
                    }
                }
            }
        }

        private static void StopRunningInstances()
        {
            foreach (string name in new[] { "SeyyedVPN", "sing-box", "xray" })
            {
                try
                {
                    foreach (var p in Process.GetProcessesByName(name))
                    {
                        try
                        {
                            if (p.Id == Process.GetCurrentProcess().Id) continue;
                            p.Kill();
                            p.WaitForExit(2500);
                        }
                        catch { }
                    }
                }
                catch { }
            }
        }

        private static void RegisterUninstallerAndProtocol(string targetDir, string mainExe, string uninstExe)
        {
            try
            {
                using (var key = Registry.CurrentUser.CreateSubKey(Program.UninstallRegKey))
                {
                    if (key != null)
                    {
                        key.SetValue("DisplayName", "SeyyedVPN");
                        key.SetValue("DisplayVersion", Program.AppVersion);
                        key.SetValue("Publisher", "SeyyedVPN");
                        key.SetValue("DisplayIcon", mainExe);
                        key.SetValue("InstallLocation", targetDir);
                        key.SetValue("UninstallString", "\"" + uninstExe + "\"");
                        key.SetValue("QuietUninstallString", "\"" + uninstExe + "\" /SILENT");
                        key.SetValue("NoModify", 1, RegistryValueKind.DWord);
                        key.SetValue("NoRepair", 1, RegistryValueKind.DWord);
                        key.SetValue("EstimatedSize", 142000, RegistryValueKind.DWord);
                    }
                }

                // Register seyyedvpn:// protocol handler
                using (var pKey = Registry.CurrentUser.CreateSubKey(Program.ProtocolRegKey))
                {
                    if (pKey != null)
                    {
                        pKey.SetValue("", "URL:SeyyedVPN Protocol");
                        pKey.SetValue("URL Protocol", "");
                        using (var iconKey = pKey.CreateSubKey("DefaultIcon"))
                            if (iconKey != null) iconKey.SetValue("", "\"" + mainExe + "\",0");
                        using (var cmdKey = pKey.CreateSubKey(@"shell\open\command"))
                            if (cmdKey != null) cmdKey.SetValue("", "\"" + mainExe + "\" \"%1\"");
                    }
                }
            }
            catch { }
        }

        private static void CreateShortcut(string lnkPath, string targetExe, string workDir, string description)
        {
            try
            {
                Type shellType = Type.GetTypeFromProgID("WScript.Shell");
                if (shellType == null) return;
                object shell = Activator.CreateInstance(shellType);
                object shortcut = shellType.InvokeMember("CreateShortcut", BindingFlags.InvokeMethod, null, shell, new object[] { lnkPath });
                Type scType = shortcut.GetType();
                scType.InvokeMember("TargetPath", BindingFlags.SetProperty, null, shortcut, new object[] { targetExe });
                scType.InvokeMember("WorkingDirectory", BindingFlags.SetProperty, null, shortcut, new object[] { workDir });
                scType.InvokeMember("Description", BindingFlags.SetProperty, null, shortcut, new object[] { description });
                scType.InvokeMember("IconLocation", BindingFlags.SetProperty, null, shortcut, new object[] { targetExe + ",0" });
                scType.InvokeMember("Save", BindingFlags.InvokeMethod, null, shortcut, null);
            }
            catch { }
        }
    }

    internal sealed class SetupForm : Form
    {
        [DllImport("user32.dll")]
        private static extern bool ReleaseCapture();
        [DllImport("user32.dll")]
        private static extern IntPtr SendMessage(IntPtr hWnd, int Msg, int wParam, int lParam);

        private readonly TextBox _dirBox;
        private readonly CheckBox _chkDesktop;
        private readonly CheckBox _chkStartMenu;
        private readonly CheckBox _chkLaunch;
        private readonly Label _statusLabel;
        private readonly Panel _progressFill;
        private readonly Panel _progressTrack;
        private readonly Button _installBtn;
        private readonly Button _browseBtn;
        private readonly Button _closeBtn;
        private bool _installing;
        private bool _finished;

        public SetupForm(string defaultInstallDir)
        {
            Text = "SeyyedVPN Setup v" + Program.AppVersion;
            FormBorderStyle = FormBorderStyle.None;
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(500, 420);
            BackColor = Color.FromArgb(6, 11, 22);
            ForeColor = Color.FromArgb(248, 250, 252);
            DoubleBuffered = true;
            Font = new Font("Segoe UI", 9.5f, FontStyle.Regular);

            try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }

            // Header Panel
            var header = new Panel
            {
                Dock = DockStyle.Top,
                Height = 96,
                BackColor = Color.FromArgb(16, 26, 45)
            };
            header.MouseDown += DragWindow;

            var logoBox = new PictureBox
            {
                Size = new Size(58, 58),
                Location = new Point(24, 19),
                SizeMode = PictureBoxSizeMode.Zoom,
                BackColor = Color.Transparent
            };
            try
            {
                using (var s = Assembly.GetExecutingAssembly().GetManifestResourceStream("logo.png"))
                {
                    if (s != null) logoBox.Image = Image.FromStream(s);
                }
            }
            catch { }
            logoBox.MouseDown += DragWindow;
            header.Controls.Add(logoBox);

            var titleLbl = new Label
            {
                Text = "SEYYEDVPN",
                Font = new Font("Segoe UI", 17f, FontStyle.Bold),
                ForeColor = Color.White,
                AutoSize = true,
                Location = new Point(94, 21)
            };
            titleLbl.MouseDown += DragWindow;
            header.Controls.Add(titleLbl);

            var subLbl = new Label
            {
                Text = "Ù†ØµØ¨â€ŒÚ©Ù†Ù†Ø¯Ù‡ Ø±Ø³Ù…ÛŒ ÙˆÛŒÙ†Ø¯ÙˆØ²  â€¢  Ù†Ø³Ø®Ù‡ v" + Program.AppVersion,
                Font = new Font("Tahoma", 9.5f, FontStyle.Regular),
                ForeColor = Color.FromArgb(167, 139, 250),
                AutoSize = true,
                Location = new Point(96, 54)
            };
            subLbl.MouseDown += DragWindow;
            header.Controls.Add(subLbl);

            _closeBtn = new Button
            {
                Text = "âœ•",
                FlatStyle = FlatStyle.Flat,
                Size = new Size(34, 32),
                Location = new Point(452, 14),
                BackColor = Color.FromArgb(16, 26, 45),
                ForeColor = Color.FromArgb(203, 213, 225),
                Cursor = Cursors.Hand
            };
            _closeBtn.FlatAppearance.BorderSize = 0;
            _closeBtn.Click += (s, e) => { if (!_installing) Close(); };
            header.Controls.Add(_closeBtn);
            Controls.Add(header);

            // Install Location Label & Box
            var dirCaption = new Label
            {
                Text = "Ù…Ø³ÛŒØ± Ù†ØµØ¨ Ø¨Ø±Ù†Ø§Ù…Ù‡ (Install Location):",
                Font = new Font("Tahoma", 9.2f, FontStyle.Bold),
                ForeColor = Color.FromArgb(203, 213, 225),
                AutoSize = true,
                Location = new Point(26, 114)
            };
            Controls.Add(dirCaption);

            _dirBox = new TextBox
            {
                Text = defaultInstallDir,
                Location = new Point(26, 140),
                Size = new Size(356, 29),
                BackColor = Color.FromArgb(14, 22, 38),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle,
                Font = new Font("Consolas", 9.5f)
            };
            Controls.Add(_dirBox);

            _browseBtn = new Button
            {
                Text = "ØªØºÛŒÛŒØ±...",
                Location = new Point(390, 138),
                Size = new Size(84, 29),
                FlatStyle = FlatStyle.Flat,
                BackColor = Color.FromArgb(24, 38, 66),
                ForeColor = Color.White,
                Font = new Font("Tahoma", 8.8f, FontStyle.Bold),
                Cursor = Cursors.Hand
            };
            _browseBtn.FlatAppearance.BorderColor = Color.FromArgb(56, 78, 122);
            _browseBtn.Click += BrowseDir_Click;
            Controls.Add(_browseBtn);

            // Options Checkboxes
            _chkDesktop = MakeOption("Ø§ÛŒØ¬Ø§Ø¯ Ø¢ÛŒÚ©ÙˆÙ† Ø¨Ø±Ù†Ø§Ù…Ù‡ Ø±ÙˆÛŒ Ø¯Ø³Ú©ØªØ§Ù¾ (Desktop Shortcut)", 184, true);
            _chkStartMenu = MakeOption("Ø§ÙØ²ÙˆØ¯Ù† Ø¨Ù‡ Ù…Ù†ÙˆÛŒ Ø§Ø³ØªØ§Ø±Øª ÙˆÛŒÙ†Ø¯ÙˆØ² (Start Menu Shortcut)", 214, true);
            _chkLaunch = MakeOption("Ø§Ø¬Ø±Ø§ÛŒ Ø®ÙˆØ¯Ú©Ø§Ø± SeyyedVPN Ù¾Ø³ Ø§Ø² Ù¾Ø§ÛŒØ§Ù† Ù†ØµØ¨", 244, true);
            Controls.Add(_chkDesktop);
            Controls.Add(_chkStartMenu);
            Controls.Add(_chkLaunch);

            // Progress Track & Status
            _statusLabel = new Label
            {
                Text = "Ø¢Ù…Ø§Ø¯Ù‡ Ù†ØµØ¨ Ù†Ø³Ø®Ù‡ Ú©Ø§Ù…Ù„ SeyyedVPN Ø¨Ù‡ Ù‡Ù…Ø±Ø§Ù‡ Ù‡Ø³ØªÙ‡ sing-box",
                Font = new Font("Tahoma", 9f, FontStyle.Regular),
                ForeColor = Color.FromArgb(148, 163, 184),
                AutoSize = false,
                Size = new Size(448, 22),
                Location = new Point(26, 286)
            };
            Controls.Add(_statusLabel);

            _progressTrack = new Panel
            {
                Location = new Point(26, 312),
                Size = new Size(448, 10),
                BackColor = Color.FromArgb(18, 28, 48)
            };
            _progressFill = new Panel
            {
                Location = new Point(0, 0),
                Size = new Size(0, 10),
                BackColor = Color.FromArgb(124, 92, 252)
            };
            _progressTrack.Controls.Add(_progressFill);
            Controls.Add(_progressTrack);

            // Main CTA Install Button
            _installBtn = new Button
            {
                Text = "ðŸš€  Ù†ØµØ¨ Ø¨Ø±Ù†Ø§Ù…Ù‡  (Install SeyyedVPN)",
                Location = new Point(26, 344),
                Size = new Size(448, 48),
                FlatStyle = FlatStyle.Flat,
                BackColor = Color.FromArgb(99, 72, 235),
                ForeColor = Color.White,
                Font = new Font("Tahoma", 11f, FontStyle.Bold),
                Cursor = Cursors.Hand
            };
            _installBtn.FlatAppearance.BorderSize = 0;
            _installBtn.Click += InstallBtn_Click;
            Controls.Add(_installBtn);
        }

        private CheckBox MakeOption(string text, int y, bool isChecked)
        {
            return new CheckBox
            {
                Text = "  " + text,
                Checked = isChecked,
                AutoSize = true,
                Location = new Point(28, y),
                Font = new Font("Tahoma", 9.2f, FontStyle.Regular),
                ForeColor = Color.FromArgb(226, 232, 240),
                Cursor = Cursors.Hand
            };
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            base.OnPaint(e);
            using (var pen = new Pen(Color.FromArgb(65, 124, 92, 252), 2f))
            {
                e.Graphics.DrawRectangle(pen, 1, 1, Width - 2, Height - 2);
            }
        }

        private void DragWindow(object sender, MouseEventArgs e)
        {
            if (e.Button == MouseButtons.Left)
            {
                ReleaseCapture();
                SendMessage(Handle, 0xA1, 0x2, 0);
            }
        }

        private void BrowseDir_Click(object sender, EventArgs e)
        {
            using (var dlg = new FolderBrowserDialog())
            {
                dlg.Description = "Ù…Ø³ÛŒØ± Ù†ØµØ¨ SeyyedVPN Ø±Ø§ Ø§Ù†ØªØ®Ø§Ø¨ Ú©Ù†ÛŒØ¯";
                dlg.SelectedPath = _dirBox.Text;
                if (dlg.ShowDialog(this) == DialogResult.OK)
                {
                    string picked = dlg.SelectedPath;
                    if (!picked.EndsWith("SeyyedVPN", StringComparison.OrdinalIgnoreCase))
                        picked = Path.Combine(picked, "SeyyedVPN");
                    _dirBox.Text = picked;
                }
            }
        }

        private async void InstallBtn_Click(object sender, EventArgs e)
        {
            if (_finished)
            {
                FinishAndClose();
                return;
            }
            if (_installing) return;

            string targetDir = _dirBox.Text.Trim();
            if (string.IsNullOrWhiteSpace(targetDir)) return;

            _installing = true;
            _installBtn.Enabled = false;
            _browseBtn.Enabled = false;
            _dirBox.ReadOnly = true;
            _closeBtn.Enabled = false;

            bool mkDesk = _chkDesktop.Checked;
            bool mkStart = _chkStartMenu.Checked;

            try
            {
                await Task.Run(() =>
                {
                    InstallerEngine.PerformInstall(targetDir, mkDesk, mkStart, (pct, msg) =>
                    {
                        BeginInvoke((Action)(() =>
                        {
                            _statusLabel.Text = msg;
                            _progressFill.Width = (int)((_progressTrack.Width * Math.Max(0, Math.Min(100, pct))) / 100.0);
                        }));
                    });
                });

                _finished = true;
                _installing = false;
                _closeBtn.Enabled = true;
                _progressFill.BackColor = Color.FromArgb(34, 197, 94);
                _statusLabel.ForeColor = Color.FromArgb(34, 197, 94);
                _installBtn.BackColor = Color.FromArgb(22, 163, 74);
                _installBtn.Text = "âœ“  Ù¾Ø§ÛŒØ§Ù† Ùˆ Ø§Ø¬Ø±Ø§ÛŒ Ø¨Ø±Ù†Ø§Ù…Ù‡  (Finish)";
                _installBtn.Enabled = true;

                if (_chkLaunch.Checked)
                {
                    await Task.Delay(550);
                    FinishAndClose();
                }
            }
            catch (Exception ex)
            {
                _installing = false;
                _closeBtn.Enabled = true;
                _installBtn.Enabled = true;
                _browseBtn.Enabled = true;
                _dirBox.ReadOnly = false;
                _statusLabel.ForeColor = Color.FromArgb(248, 113, 113);
                _statusLabel.Text = "Ø®Ø·Ø§ Ø¯Ø± Ù†ØµØ¨: " + ex.Message;
                MessageBox.Show(this, ex.Message, "SeyyedVPN Setup Error", MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        }

        private void FinishAndClose()
        {
            if (_chkLaunch.Checked)
            {
                try
                {
                    string exe = Path.Combine(_dirBox.Text.Trim(), "SeyyedVPN.exe");
                    if (File.Exists(exe))
                    {
                        Process.Start(new ProcessStartInfo
                        {
                            FileName = exe,
                            WorkingDirectory = _dirBox.Text.Trim(),
                            UseShellExecute = true
                        });
                    }
                }
                catch { }
            }
            Close();
        }
    }
}










