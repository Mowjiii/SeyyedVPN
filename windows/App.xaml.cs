using System.Threading;
using System.Windows;
using WindRay.Services;
using Application = System.Windows.Application;

namespace WindRay;

public partial class App : Application
{
    private const string MutexName = "Global\\SeyyedVPN_SingleInstance_Mutex_v2";
    private const string WakeEventName = "Global\\SeyyedVPN_WakeUp_Event_v2";

    private Mutex? _singleInstanceMutex;
    private EventWaitHandle? _wakeEvent;
    public static string[] LaunchArgs { get; private set; } = [];

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        // Global WPF UI crash shield: prevent transient async/cancellation exceptions from terminating the app
        DispatcherUnhandledException += (_, args) =>
        {
            args.Handled = true;
        };
        LaunchArgs = e.Args;

        if (e.Args.Any(a => a.Equals("--selftest", StringComparison.OrdinalIgnoreCase)))
        {
            int code = Services.SelfTestRunner.Run();
            Shutdown(code);
            return;
        }

        if (e.Args.Any(a => a.Equals("--verifydata", StringComparison.OrdinalIgnoreCase)))
        {
            int code = Services.SelfTestRunner.VerifyExistingDataProfiles();
            Shutdown(code);
            return;
        }

        if (e.Args.Length >= 2 && e.Args[0].Equals("--rendershot", StringComparison.OrdinalIgnoreCase))
        {
            string mode = e.Args.Length >= 3 ? e.Args[2] : "dashboard";
            int code = Services.SelfTestRunner.RenderUiPreview(e.Args[1], mode);
            Shutdown(code);
            return;
        }

        bool allowReplace = e.Args.Any(a => a.StartsWith("--elevated", StringComparison.OrdinalIgnoreCase));

        if (!allowReplace && !AdminHelper.IsAdministrator())
        {
            try
            {
                var quickStorage = new StorageService();
                var quickSettings = quickStorage.LoadSettings();
                if (quickSettings.AlwaysElevateForTun)
                {
                    string fwdArgs = string.Join(" ", e.Args.Select(a => a.Contains(' ') ? $"\"{a}\"" : a));
                    string elevArgs = string.IsNullOrWhiteSpace(fwdArgs) ? "--elevated" : $"--elevated {fwdArgs}";
                    if (AdminHelper.RestartAsAdmin(elevArgs))
                    {
                        Shutdown();
                        return;
                    }
                }
            }
            catch { }
        }

        _singleInstanceMutex = new Mutex(true, MutexName, out bool createdNew);
        if (!createdNew && !allowReplace)
        {
            // Signal existing instance to pop up
            try
            {
                using var evt = EventWaitHandle.OpenExisting(WakeEventName);
                evt.Set();
            }
            catch { }

            Shutdown();
            return;
        }

        AppDomain.CurrentDomain.UnhandledException += (_, _) =>
        {
            SystemProxyManager.DisableSystemProxy();
            KillSwitchManager.DisableFirewallLockSync();
        };

        var mainWin = new MainWindow();
        MainWindow = mainWin;
        mainWin.Show();
        mainWin.Topmost = true;
        mainWin.Activate();
        mainWin.Topmost = false;

        try
        {
            _wakeEvent = new EventWaitHandle(false, EventResetMode.AutoReset, WakeEventName);
            ThreadPool.RegisterWaitForSingleObject(_wakeEvent, (_, _) =>
            {
                Dispatcher.BeginInvoke(() =>
                {
                    if (MainWindow is MainWindow mw)
                    {
                        mw.RestoreFromTray();
                    }
                    else if (MainWindow != null)
                    {
                        MainWindow.Show();
                        if (MainWindow.WindowState == WindowState.Minimized)
                            MainWindow.WindowState = WindowState.Normal;
                        MainWindow.Activate();
                    }
                });
            }, null, -1, false);
        }
        catch { }
    }

    protected override void OnExit(ExitEventArgs e)
    {
        try
        {
            _wakeEvent?.Dispose();
            _singleInstanceMutex?.ReleaseMutex();
            _singleInstanceMutex?.Dispose();
        }
        catch { }
        base.OnExit(e);
    }
}
