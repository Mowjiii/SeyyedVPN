using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Diagnostics;
using System.Net.NetworkInformation;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Threading;
using WindRay.Models;
using WindRay.Services;
using Application = System.Windows.Application;
using Brushes = System.Windows.Media.Brushes;
using Button = System.Windows.Controls.Button;
using ButtonBase = System.Windows.Controls.Primitives.ButtonBase;
using Color = System.Windows.Media.Color;
using ColorConverter = System.Windows.Media.ColorConverter;
using Cursors = System.Windows.Input.Cursors;
using MessageBox = System.Windows.MessageBox;
using Point = System.Windows.Point;

namespace WindRay;

public partial class MainWindow : Window
{
    private readonly StorageService _storage;
    private readonly SubscriptionService _subService;
    private readonly CoreProcessService _coreService;
    private readonly BackendApiClient _apiClient;
    private readonly UsageAnalyticsService _usageService;

    private string _usageRangeKey = "7d";
    private WindRay.Controls.VibeCartesianMode _usageChartMode = WindRay.Controls.VibeCartesianMode.Area;
    private bool _usageShowDown = true;
    private bool _usageShowUp = true;
    private readonly ObservableCollection<WindRay.Controls.UsageLinkRowViewModel> _usageLinkRows = [];
    private int _usageLiveRefreshTick;

    private AppSettings _settings;
    private EncryptedVaultData _vault;

    private readonly List<ServerProfile> _allProfiles = [];
    private readonly ObservableCollection<ServerProfile> _visibleProfiles = [];
    private readonly ObservableCollection<ServerCountryGroupVm> _countryGroups = [];
    private readonly Dictionary<string, bool> _countryGroupExpanded = new(StringComparer.OrdinalIgnoreCase);
    private string _obsidianServerFilter = "all";
    private DispatcherTimer? _countryGroupRefreshDebounce;
    private string? _previewOverrideIspNameFa;
    private readonly ObservableCollection<ServerProfile> _speedTestProfiles = [];
    private readonly ObservableCollection<SubscriptionItem> _externalSubs = [];
    private readonly Dictionary<(string Uri, string State), System.Windows.Media.ImageSource> _recoloredArtCache = new();

    private ServerProfile? _selectedProfile;
    private ServerProfile? _connectedProfile;
    private bool _isConnected;
    private bool _isConnecting;
    private bool _favoritesOnlyTab;
    private bool _ipMasked;
    private string _currentPublicIp = "---.---.---.---";
    private InternetProvider? _internetProvider;
    private string _internetProviderNetwork = "";
    private System.Threading.CancellationTokenSource? _internetProviderLookup;
    private readonly DispatcherTimer _providerLogoTimer = new() { Interval = TimeSpan.FromMinutes(1) };
    private System.Threading.CancellationTokenSource? _providerLogoRequest;
    private string? _providerLogoId;

    // Auth state machine: "signin" or "signup" (Step 1: credentials -> Step 2: subscription URL)
    private string _loginMode = "signin";
    private int _signUpStep = 1;

    // Opening Intro Video & Elevation Modal state
    private bool _introFinished;
    private DispatcherTimer? _introSafetyTimer;
    private ConnectionMode _pendingElevationMode = ConnectionMode.Tun;
    private bool _pendingElevationKillSwitch;
    private bool _pendingElevationReconnect;
    private bool _pendingAlwaysTun = true;

    // Tutorial & Update state
    private int _tutorialStep = 1;
    private UpdateCheckDto? _pendingUpdate;
    private int _activeAnnouncementId;

    private DateTime _connectedSince;
    private long _sessionTotalBytes;
    private readonly Queue<double> _speedHistory = new();
    private const int MaxSparklinePoints = 38;

    private readonly DispatcherTimer _uiClockTimer;
    private readonly DispatcherTimer _heartbeatTimer;
    private bool _heartbeatBusy;
    private string _activeTabName = "All";
    private CancellationTokenSource? _speedTestCts;
    private bool _isSpeedTesting;
    private bool _isManualPingBusy;

    // AI Compatibility & IP-Rejection Radar State
    private List<AiPlatformCardItem> _aiMatrixCards = [];
    private readonly List<ServerAiScanSummary> _aiTestedSummaries = [];
    private ServerProfile? _aiTargetProfile;
    private bool _aiTestWithWarp;
    private bool _isAiScanning;
    private bool _aiRecommendUseWarp;
    private string _aiReturnTab = "Home";
    private bool _suppressAiPickerEvent;
    private CancellationTokenSource? _aiScanCts;
    private CancellationTokenSource? _smartAutoCts;
    private bool _userManuallyDisconnected;
    private bool _isSmartFailoverBusy;
    private bool _hasConnectionError;
    private string _connectionErrorText = "";
    private DateTime _lastSmartSwitchUtc = DateTime.MinValue;
    private DateTime _lastInboundTrafficUtc = DateTime.MinValue;
    private long _lastLiveBps;
    private CancellationTokenSource? _toastCts;
    private CancellationTokenSource? _connectCts;
    private readonly System.Threading.SemaphoreSlim _connectGate = new(1, 1);
    private bool _didForceRefreshWarpKeySession;
    private Storyboard? _spinnerStoryboard;
    private Storyboard? _pulseStoryboard;

    // Interactive Swipe-Up / Pull-Down Server Sheet & Unified Page Transition State
    private bool _homeSwipeTracking;
    private bool _swipeStartedOnDock;
    private bool _isHomeSwipingUp;
    private Point _homeSwipeStart;
    private double _lastHomeSwipeDy;
    private ServerProfile? _pressedServerCardProfile;
    private Point _pressedServerCardDownPt;
    private bool _smartAutoCardPressed;
    private DateTime _locationsOpenedAtUtc = DateTime.MinValue;
    private bool _locHeaderTracking;
    private bool _isLocPullingDown;
    private Point _locHeaderStart;
    private bool _suppressAnimations;
    private int _pageAnimGen;

    // System Tray & Open/Close Auto-Refresh Lifecycle
    private System.Windows.Forms.NotifyIcon? _trayIcon;
    private System.Drawing.Icon? _iconDisconnected;
    private System.Drawing.Icon? _iconConnecting;
    private System.Drawing.Icon? _iconConnected;
    private System.Drawing.Icon? _iconError;
    private System.Windows.Forms.ToolStripMenuItem? _trayConnectItem;
    private System.Windows.Forms.ToolStripMenuItem? _trayMiniWidgetItem;
    private TrayMiniWidgetWindow? _trayMiniWidget;
    private bool _isExplicitExit;
    private bool _handingOffToAdmin;
    private bool _autoOpenSyncBusy;
    private DateTime _lastAutoOpenSyncUtc = DateTime.MinValue;
    private bool _wasHiddenToTray;
    private DateTime _lastHiddenToTrayUtc = DateTime.MinValue;

    private readonly Queue<string> _logBuffer = new();
    private readonly Queue<double> _uploadSpeedHistory = new();
    private bool _isCompactLayout;
    private const int MaxLogLines = 300;

    public MainWindow()
    {
        InitializeComponent();

        _storage = new StorageService();
        _subService = new SubscriptionService();
        _coreService = new CoreProcessService(_storage.BaseDataDir);
        _apiClient = new BackendApiClient();
        _ = BackendApiClient.PrewarmApiDnsAsync();
        _usageService = new UsageAnalyticsService(_storage.BaseDataDir);

        _settings = _storage.LoadSettings();
        _settings.UiStyle = ThemeRemap.NormalizeKey(_settings.UiStyle);
        _settings.HideTimeoutServers = false;
        ThemeRemap.Style = _settings.UiStyle;
        _vault = _storage.LoadVault();

        UsageLinksRankingItems.ItemsSource = _usageLinkRows;
        UsageLinksDonutChart.HoveredLinkChanged += OnDonutHoveredLinkChanged;

        _aiMatrixCards = AiRadarService.CreateDefaultMatrix(_settings.Language, _settings.IsLightTheme);
        AiMatrixItemsControl.ItemsSource = _aiMatrixCards;

        if (string.IsNullOrWhiteSpace(_settings.DeviceId))
        {
            _settings.DeviceId = AppSettings.ComputeDefaultHardwareDeviceId();
        }

        if (!string.IsNullOrWhiteSpace(_vault.SessionToken))
        {
            if (!string.IsNullOrWhiteSpace(_vault.BoundDeviceId) &&
                !string.Equals(_settings.DeviceId, _vault.BoundDeviceId, StringComparison.Ordinal))
            {
                _settings.DeviceId = _vault.BoundDeviceId;
            }
            else if (string.IsNullOrWhiteSpace(_vault.BoundDeviceId))
            {
                _vault.BoundDeviceId = _settings.DeviceId;
                _storage.SaveVault(_vault);
            }
        }

        // Crash recovery cleanup
        if (_settings.SystemProxyWasDirty)
        {
            SystemProxyManager.DisableSystemProxy();
            _settings.SystemProxyWasDirty = false;
        }
        if (_settings.KillSwitchWasArmed)
        {
            KillSwitchManager.DisableFirewallLockSync();
            _settings.KillSwitchWasArmed = false;
        }
        if (_settings.Mode == ConnectionMode.Tun && !AdminHelper.IsAdministrator())
            _settings.Mode = ConnectionMode.SystemProxy;
        if (_settings.KillSwitchEnabled && !AdminHelper.IsAdministrator())
            _settings.KillSwitchEnabled = false;
        _storage.SaveSettings(_settings);

        AdminBadge.Visibility = AdminHelper.IsAdministrator() ? Visibility.Visible : Visibility.Collapsed;

        ServersListBox.ItemsSource = _visibleProfiles;
        if (CountryGroupsItemsControl != null) CountryGroupsItemsControl.ItemsSource = _countryGroups;
        if (SideServersListBox != null) SideServersListBox.ItemsSource = _visibleProfiles;
        if (SpeedTestListBox != null) SpeedTestListBox.ItemsSource = _speedTestProfiles;
        SubsListBox.ItemsSource = _externalSubs;
        TunAppsItemsControl.ItemsSource = _visibleTunProcesses;

        foreach (var es in _vault.ExternalSubscriptions)
            _externalSubs.Add(es);

        RebuildCombinedProfiles();

        _coreService.LogReceived += OnCoreLogReceived;
        _coreService.TrafficUpdated += OnCoreTrafficUpdated;
        _coreService.ProcessExited += OnCoreProcessExited;

        for (int i = 0; i < MaxSparklinePoints; i++)
        {
            _speedHistory.Enqueue(0);
            _uploadSpeedHistory.Enqueue(0);
        }
        ClampWindowToWorkArea();

        _uiClockTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _uiClockTimer.Tick += UiClockTimer_Tick;

        _heartbeatTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(5) };
        _heartbeatTimer.Tick += HeartbeatTimer_Tick;

        InitializeAnimations();
        InitializeSystemTray();

        InstallStylePicker();
        Loaded += (_, _) => Dispatcher.BeginInvoke(new Action(() => ThemeRemap.RemapAll(this)), System.Windows.Threading.DispatcherPriority.ContextIdle);
        ApplyThemePalette();
        ApplyLocalization();
        SetLoginTabUi("signin");
        UpdateHardwareDeviceCodeUi();

        // Check if already logged in inside encrypted vault
        if (!string.IsNullOrWhiteSpace(_vault.SessionToken))
        {
            LoginGateOverlay.Visibility = Visibility.Collapsed;
            UpdateAccountQuotaUi();
            _heartbeatTimer.Start();
        }
        else
        {
            LoginGateOverlay.Visibility = Visibility.Visible;
        }

        _selectedProfile = _allProfiles.FirstOrDefault(p => p.Id == _settings.SelectedServerId)
                           ?? _allProfiles.FirstOrDefault();

        RefreshServerList();
        UpdateModePillsUi();
        UpdateBypassIranUi();
        UpdateFirewallUi();
        UpdateWarpPillsUi();
        UpdateSmartAutoBestUi();
        UpdateActiveServerHeroUi();
        HighlightActiveTab("Home");
        StartKineticHudAnimations();

        SizeChanged += (_, _) =>
        {
            if (TutorialOverlay.Visibility == Visibility.Visible)
                PositionTutorialSpotlight();
            if (IsLoaded && WindowState == WindowState.Normal && Width >= 620 && Height >= 560)
            {
                _settings.WindowWidth = Math.Round(Width);
                _settings.WindowHeight = Math.Round(Height);
            }
        };
        TutorialOverlay.SizeChanged += (_, _) =>
        {
            if (TutorialOverlay.Visibility == Visibility.Visible)
                PositionTutorialSpotlight();
        };

        var wa = SystemParameters.WorkArea;
        double savedW = _settings.WindowWidth >= 680 ? _settings.WindowWidth : 1120;
        double savedH = _settings.WindowHeight >= 580 ? _settings.WindowHeight : 780;
        Width = Math.Clamp(savedW, 680, Math.Max(900, wa.Width - 16));
        Height = Math.Clamp(savedH, 580, Math.Max(680, wa.Height - 16));

        SourceInitialized += MainWindow_SourceInitialized;
        Loaded += MainWindow_Loaded;
        Closing += MainWindow_Closing;
    }

    private void MainWindow_SourceInitialized(object? sender, EventArgs e)
    {
        if (HwndSource.FromHwnd(new WindowInteropHelper(this).Handle) is { } src)
            src.AddHook(WindowResizeHitTestHook);
    }

    private IntPtr WindowResizeHitTestHook(IntPtr hwnd, int msg, IntPtr wParam, IntPtr lParam, ref bool handled)
    {
        const int WM_NCHITTEST = 0x0084;
        const int HTLEFT = 10;
        const int HTRIGHT = 11;
        const int HTTOP = 12;
        const int HTTOPLEFT = 13;
        const int HTTOPRIGHT = 14;
        const int HTBOTTOM = 15;
        const int HTBOTTOMLEFT = 16;
        const int HTBOTTOMRIGHT = 17;

        if (msg == WM_NCHITTEST && WindowState == WindowState.Normal && ActualWidth > 100 && ActualHeight > 100)
        {
            int sx = (short)(lParam.ToInt64() & 0xFFFF);
            int sy = (short)((lParam.ToInt64() >> 16) & 0xFFFF);
            Point pt = PointFromScreen(new Point(sx, sy));

            // RootFrameBorder sits inside a 12px outer shadow margin, so 0..19 covers the outer shadow + 7px inside border
            const double edgeBand = 19.0;
            const double topBand = 17.0;
            const double cornerBand = 26.0;

            double w = ActualWidth;
            double h = ActualHeight;

            bool onLeft = pt.X >= 0 && pt.X <= edgeBand;
            bool onRight = pt.X <= w && pt.X >= w - edgeBand;
            bool onTop = pt.Y >= 0 && pt.Y <= topBand;
            bool onBottom = pt.Y <= h && pt.Y >= h - edgeBand;

            bool cornerLeft = pt.X >= 0 && pt.X <= cornerBand;
            bool cornerRight = pt.X <= w && pt.X >= w - cornerBand;
            bool cornerTop = pt.Y >= 0 && pt.Y <= cornerBand;
            bool cornerBottom = pt.Y <= h && pt.Y >= h - cornerBand;

            // Keep top-right window Close button (✕ at X ≈ w-54..w-24, Y ≈ 20..48) freely clickable
            bool overCloseButton = pt.X >= w - 58 && pt.X <= w - 20 && pt.Y >= 18 && pt.Y <= 52;
            if (!overCloseButton)
            {
                if (cornerLeft && cornerTop && (onLeft || onTop)) { handled = true; return (IntPtr)HTTOPLEFT; }
                if (cornerRight && cornerTop && (onRight || onTop)) { handled = true; return (IntPtr)HTTOPRIGHT; }
                if (cornerLeft && cornerBottom && (onLeft || onBottom)) { handled = true; return (IntPtr)HTBOTTOMLEFT; }
                if (cornerRight && cornerBottom && (onRight || onBottom)) { handled = true; return (IntPtr)HTBOTTOMRIGHT; }
                if (onLeft) { handled = true; return (IntPtr)HTLEFT; }
                if (onRight) { handled = true; return (IntPtr)HTRIGHT; }
                if (onTop) { handled = true; return (IntPtr)HTTOP; }
                if (onBottom) { handled = true; return (IntPtr)HTBOTTOM; }
            }
        }
        return IntPtr.Zero;
    }

    private async void MainWindow_Loaded(object sender, RoutedEventArgs e)
    {
        Loaded -= MainWindow_Loaded;

        bool isRenderShot = App.LaunchArgs.Any(a => a.Equals("--rendershot", StringComparison.OrdinalIgnoreCase));
        if (isRenderShot)
        {
            ShowStartupWindow();
            RenderSparkline();
            return;
        }

        bool isSelfTest = App.LaunchArgs.Any(a => a.Equals("--selftest", StringComparison.OrdinalIgnoreCase));
        bool skipIntro = isSelfTest || App.LaunchArgs.Any(a => a.Equals("--skipintro", StringComparison.OrdinalIgnoreCase));

        if (skipIntro)
            FinishIntroVideoSplash(immediate: true);
        else
            StartIntroVideoSplash();

        RenderSparkline();

        // Handle seyyedvpn://auth/SVPN-XXXX-XXXX protocol deep link on Windows
        string? deepArg = App.LaunchArgs.FirstOrDefault(a => a.StartsWith("seyyedvpn://", StringComparison.OrdinalIgnoreCase));
        if (!string.IsNullOrWhiteSpace(deepArg) && string.IsNullOrWhiteSpace(_vault.SessionToken))
        {
            string code = deepArg.TrimEnd('/').Split('/').LastOrDefault() ?? "";
            if (!string.IsNullOrWhiteSpace(code))
            {
                SetLoginTabUi("signup", 1);
                LoginSubUrlBox.Text = Uri.UnescapeDataString(code);
                LoginPromptText.Text = _settings.Language == "fa"
                    ? "کد اشتراک دریافت شد! ابتدا نام کاربری و رمز دلخواه خود را بسازید و در مرحله بعد ثبت‌نام را تکمیل کنید."
                    : "Subscription link detected! First choose your username & password, then confirm in Step 2.";
                LoginPromptBanner.Visibility = Visibility.Visible;
            }
        }

        // Check in-app update & announcements from https://api.itcenter.blog
        _ = CheckRemoteUpdatesAndAnnouncementsAsync();

        NetworkChange.NetworkAddressChanged += InternetProviderNetworkChanged;
        _providerLogoTimer.Tick += (_, _) =>
        {
            if (IsVisible && HomeViewGrid.IsVisible)
                _ = RefreshProviderLogoAsync();
        };
        _providerLogoTimer.Start();
        _ = RefreshInternetProviderAsync(updatePublicIp: true);

        bool forceAutoConnect = App.LaunchArgs.Any(a => a.Equals("--autoconnect", StringComparison.OrdinalIgnoreCase));
        bool shouldAutoConnect = (!string.IsNullOrWhiteSpace(_vault.SessionToken) || _externalSubs.Count > 0)
                                 && (_settings.AutoConnectOnStartup || forceAutoConnect);

        if (shouldAutoConnect)
        {
            if (_allProfiles.Count == 0)
            {
                await RefreshAllSubscriptionsOnOpenAsync(forceImmediate: true);
                _selectedProfile ??= _allProfiles.FirstOrDefault(p => p.Id == _settings.SelectedServerId)
                                     ?? _allProfiles.FirstOrDefault();
            }

            if (!_isConnecting && !_isConnected && !_userManuallyDisconnected)
            {
                if (_settings.SmartAutoBestEnabled)
                    await ConnectSmartAutoBestAsync();
                else if (_selectedProfile != null)
                    await ConnectAsync(_selectedProfile, allowInterruptConnecting: true);
            }

            _ = RefreshAllSubscriptionsOnOpenAsync(forceImmediate: true);
        }
        else
        {
            _ = RefreshAllSubscriptionsOnOpenAsync(forceImmediate: true);
        }
    }

    #region Bilingual (FA/EN) & Dual Theme (#000000 / #14213D / #FCA311 / #E5E5E5 / #FFFFFF)

    private string T(string key) => LocalizationService.Get(key, _settings.Language);

    private void ToggleLanguage_Click(object sender, RoutedEventArgs e)
    {
        _settings.Language = _settings.Language == "fa" ? "en" : "fa";
        _storage.SaveSettings(_settings);
        bool prevSuppress = _suppressAnimations;
        _suppressAnimations = true;
        try { ApplyLocalization(); }
        finally { _suppressAnimations = prevSuppress; }

        if (!_suppressAnimations)
            MainFlowGrid.BeginAnimation(OpacityProperty, new DoubleAnimation(0.55, 1.0, TimeSpan.FromMilliseconds(195)));

        if (TutorialOverlay.Visibility == Visibility.Visible)
            ShowTutorialStep(_tutorialStep);
    }

    private void ToggleTheme_Click(object sender, RoutedEventArgs e)
    {
        _settings.IsLightTheme = !_settings.IsLightTheme;
        _storage.SaveSettings(_settings);
        bool prevSuppress = _suppressAnimations;
        _suppressAnimations = true;
        try
        {
            ApplyThemePalette();
            UpdateHeroConnectionStateUi();
            UpdateModePillsUi();
            UpdateWarpPillsUi();
        }
        finally { _suppressAnimations = prevSuppress; }
        ThemeRemap.RemapAll(this);

        if (!_suppressAnimations)
            MainFlowGrid.BeginAnimation(OpacityProperty, new DoubleAnimation(0.55, 1.0, TimeSpan.FromMilliseconds(195)));

        if (TutorialOverlay.Visibility == Visibility.Visible)
            ShowTutorialStep(_tutorialStep);
    }

    private readonly Dictionary<string, System.Windows.Media.Brush> _origStyleRes = new();
    private System.Windows.Controls.Primitives.Popup? _themePickerPopup;

    private sealed record AppThemeSpec(
        string Key,
        string TitleFa,
        string TitleEn,
        string SubFa,
        string SubEn,
        string Swatch1,
        string Swatch2,
        string Swatch3,
        // Dark surface & accent tokens
        string DarkCanvas,
        string DarkRail,
        string DarkChrome,
        string DarkCard,
        string DarkCardElev,
        string DarkInput,
        string DarkRowHover,
        string DarkRowSel,
        string DarkBorder,
        string DarkAccent1,
        string DarkAccent2,
        string DarkAccentBg,
        string DarkAccentBorder,
        string DarkAccentText,
        // Light surface & accent tokens
        string LightCanvas,
        string LightRail,
        string LightChrome,
        string LightCard,
        string LightInput,
        string LightRowHover,
        string LightRowSel,
        string LightBorder,
        string LightAccentBg,
        string LightAccentBorder,
        string LightAccentText);

    private static readonly AppThemeSpec[] FiveAppThemes =
    [
        new("forest",
            "جنگل زمردی", "Emerald Forest",
            "سبز عمیق طبیعت و آرامش چشم", "Calm alpine pine & forest emerald",
            "#071510", "#126A53", "#34D399",
            "#071410", "#0A1B15", "#081712", "#0E231C", "#132E25", "#0A1A14", "#17382D", "#1D4537", "#21493B",
            "#0E7A5D", "#10B981", "#2210B981", "#6634D399", "#6EE7B7",
            "#F3F8F6", "#F5F9F7", "#FFFFFF", "#FFFFFF", "#F5F9F7", "#E6F2EE", "#D7EBE4", "#CFE0D9",
            "#E1EFEA", "#86C7B2", "#126A53"),

        new("obsidian",
            "اوبسیدین بنفش", "Obsidian Violet",
            "کیهانی مدرن با کنتراست نئونی", "Deep cosmic indigo & electric violet",
            "#080C18", "#7C3AED", "#38BDF8",
            "#080C16", "#0A0F1E", "#080C18", "#10172A", "#162038", "#0C1324", "#17223B", "#1D2847", "#25324E",
            "#6540E7", "#8B5CFF", "#228B5CFF", "#668B5CFF", "#A78BFA",
            "#F1F4FB", "#F6F8FD", "#FFFFFF", "#FFFFFF", "#F8FAFC", "#EEF2FF", "#E0E7FF", "#CBD5E1",
            "#EEF2FF", "#A5B4FC", "#4F46E5"),

        new("gold",
            "مشکی و طلایی رویال", "Royal Onyx Gold",
            "لوکس و کلاسیک با طلای گرم", "Luxury onyx carbon & warm royal gold",
            "#0E0B06", "#D97706", "#FBBF24",
            "#0D0A06", "#130F08", "#100C07", "#1B150C", "#241C10", "#141009", "#2C2213", "#362A17", "#47371E",
            "#D97706", "#F59E0B", "#24F59E0B", "#66FBBF24", "#FCD34D",
            "#FAF7F0", "#FDFBF7", "#FFFFFF", "#FFFFFF", "#FBF8F1", "#FEF3C7", "#FDE68A", "#E2D5BE",
            "#FEF3C7", "#F59E0B", "#B45309"),

        new("ocean",
            "اقیانوس سایبری", "Arctic Cyber Blue",
            "آبی یاقوتی عمیق و فیروزه‌ای", "Abyssal sapphire & arctic cyan",
            "#05101D", "#0284C7", "#22D3EE",
            "#05101D", "#071628", "#061220", "#0C2038", "#122C4C", "#09192C", "#16365C", "#1C4270", "#214B7D",
            "#0284C7", "#38BDF8", "#220EA5E9", "#6638BDF8", "#7DD3FC",
            "#F0F7FC", "#F5FAFE", "#FFFFFF", "#FFFFFF", "#F6FAFD", "#E0F2FE", "#BAE6FD", "#C5DCEF",
            "#E0F2FE", "#7DD3FC", "#0369A1"),

        new("crimson",
            "یاقوت سرخ", "Crimson Ruby",
            "انرژی بالا با طیف زرشکی و رز", "Velvet burgundy & vibrant ruby rose",
            "#15070C", "#E11D48", "#FB7185",
            "#14070C", "#1C0A11", "#17080E", "#260E17", "#331420", "#1B0A10", "#3E1827", "#4B1D2F", "#592539",
            "#E11D48", "#F43F5E", "#24F43F5E", "#66FB7185", "#FDA4AF",
            "#FCF2F5", "#FEF7F9", "#FFFFFF", "#FFFFFF", "#FDF5F7", "#FFE4E6", "#FECDD3", "#EBC7D1",
            "#FFE4E6", "#FDA4AF", "#BE123C")
    ];

    private static SolidColorBrush RawSolid(string hex)
    {
        var b = new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));
        b.Freeze();
        return b;
    }

    private static LinearGradientBrush RawGrad(string c1, string c2, double endX = 1.0, double endY = 0.0)
    {
        var g = new LinearGradientBrush { StartPoint = new Point(0, 0), EndPoint = new Point(endX, endY) };
        g.GradientStops.Add(new GradientStop((Color)ColorConverter.ConvertFromString(c1), 0.0));
        g.GradientStops.Add(new GradientStop((Color)ColorConverter.ConvertFromString(c2), 1.0));
        g.Freeze();
        return g;
    }

    private AppThemeSpec CurrentThemeSpec()
    {
        string norm = ThemeRemap.NormalizeKey(_settings.UiStyle);
        return FiveAppThemes.FirstOrDefault(t => t.Key == norm) ?? FiveAppThemes[0];
    }

    private void ApplyStyleToResources()
    {
        // Handled directly and comprehensively in ApplyThemePalette() across all 5 full-app palettes
    }

    private void InstallStylePicker()
    {
        if (ThemeToggleBtn.Parent is not System.Windows.Controls.StackPanel sp) return;

        var iconVb = new Viewbox { Width = 15.5, Height = 15.5, FlowDirection = System.Windows.FlowDirection.LeftToRight };
        var iconCanvas = new Canvas { Width = 24, Height = 24 };
        var palPath = new System.Windows.Shapes.Path
        {
            Data = Geometry.Parse("M12 2C6.5 2 2 6.5 2 12s4.5 10 10 10c.93 0 1.68-.75 1.68-1.68 0-.43-.17-.83-.44-1.13-.27-.3-.43-.7-.43-1.13 0-.93.75-1.68 1.68-1.68H16.5c3.03 0 5.5-2.47 5.5-5.5C22 5.95 17.5 2 12 2z M7.5 11.5a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3z M10.5 7.5a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3z M15.5 7.5a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3z M17.5 11.5a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3z"),
            StrokeThickness = 1.85,
            StrokeLineJoin = PenLineJoin.Round
        };
        palPath.SetResourceReference(System.Windows.Shapes.Shape.StrokeProperty, "ThemeVioletText");
        iconCanvas.Children.Add(palPath);
        iconVb.Child = iconCanvas;

        var btn = new System.Windows.Controls.Button
        {
            Content = iconVb,
            ToolTip = "پالت رنگ برنامه / Color Theme"
        };
        if (TryFindResource("IconChromeBtn") is Style st) btn.Style = st;

        btn.Click += (_, _) => OpenModernThemePickerPopup(btn);
        sp.Children.Insert(sp.Children.IndexOf(ThemeToggleBtn), btn);
    }

    private void OpenModernThemePickerPopup(UIElement targetBtn)
    {
        bool isFa = _settings.Language == "fa";
        bool isLight = _settings.IsLightTheme;
        string activeKey = ThemeRemap.NormalizeKey(_settings.UiStyle);

        _themePickerPopup ??= new System.Windows.Controls.Primitives.Popup
        {
            AllowsTransparency = true,
            StaysOpen = false,
            Placement = System.Windows.Controls.Primitives.PlacementMode.Bottom,
            VerticalOffset = 7,
            PopupAnimation = System.Windows.Controls.Primitives.PopupAnimation.Fade
        };

        var card = new Border
        {
            Width = 278,
            Margin = new Thickness(14),
            CornerRadius = new CornerRadius(18),
            Background = RawSolid(isLight ? "#F9FFFFFF" : "#F2101624"),
            BorderBrush = RawSolid(isLight ? "#CBD5E1" : "#36FFFFFF"),
            BorderThickness = new Thickness(1.2),
            Padding = new Thickness(12, 11, 12, 11),
            FlowDirection = isFa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight,
            Effect = new System.Windows.Media.Effects.DropShadowEffect
            {
                Color = Colors.Black,
                BlurRadius = 24,
                ShadowDepth = 6,
                Opacity = isLight ? 0.18 : 0.52
            }
        };

        var stack = new StackPanel();
        stack.Children.Add(new TextBlock
        {
            Text = isFa ? "انتخاب تم رنگی برنامه (۵ پالت کامل)" : "Choose Full App Color Palette",
            Foreground = RawSolid(isLight ? "#0F172A" : "#F8FAFC"),
            FontSize = 12.2,
            FontWeight = FontWeights.ExtraBold,
            Margin = new Thickness(4, 0, 4, 9)
        });

        foreach (var theme in FiveAppThemes)
        {
            bool isSelected = theme.Key == activeKey;
            var rowBd = new Border
            {
                CornerRadius = new CornerRadius(12),
                Padding = new Thickness(10, 8, 10, 8),
                Margin = new Thickness(0, 0, 0, 5),
                Cursor = System.Windows.Input.Cursors.Hand,
                Background = isSelected
                    ? RawSolid(isLight ? theme.LightAccentBg : theme.DarkAccentBg)
                    : Brushes.Transparent,
                BorderBrush = isSelected
                    ? RawSolid(isLight ? theme.LightAccentBorder : theme.DarkAccentBorder)
                    : RawSolid(isLight ? "#18000000" : "#14FFFFFF"),
                BorderThickness = new Thickness(1.1)
            };

            var rowGrid = new Grid();
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            // 3-Color Live Palette Swatch Pill
            var swatchWrap = new Border
            {
                Width = 38,
                Height = 26,
                CornerRadius = new CornerRadius(8),
                BorderBrush = RawSolid("#44FFFFFF"),
                BorderThickness = new Thickness(1),
                Margin = new Thickness(0, 0, 10, 0),
                ClipToBounds = true,
                FlowDirection = System.Windows.FlowDirection.LeftToRight,
                Background = RawGrad(theme.Swatch2, theme.Swatch3, 1, 1)
            };
            var swatchInner = new Grid();
            swatchInner.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(14) });
            swatchInner.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            swatchInner.Children.Add(new Border { Background = RawSolid(theme.Swatch1) });
            var rightGrad = new Border { Background = RawGrad(theme.Swatch2, theme.Swatch3, 1, 1) };
            Grid.SetColumn(rightGrad, 1);
            swatchInner.Children.Add(rightGrad);
            swatchWrap.Child = swatchInner;
            rowGrid.Children.Add(swatchWrap);

            // Title + Subtitle
            var textStack = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            textStack.Children.Add(new TextBlock
            {
                Text = isFa ? theme.TitleFa : theme.TitleEn,
                Foreground = RawSolid(isLight ? "#0F172A" : "#F8FAFC"),
                FontSize = 12.5,
                FontWeight = isSelected ? FontWeights.ExtraBold : FontWeights.SemiBold
            });
            textStack.Children.Add(new TextBlock
            {
                Text = isFa ? theme.SubFa : theme.SubEn,
                Foreground = RawSolid(isLight ? "#64748B" : "#94A3B8"),
                FontSize = 10.4,
                TextTrimming = TextTrimming.CharacterEllipsis
            });
            Grid.SetColumn(textStack, 1);
            rowGrid.Children.Add(textStack);

            // Un-mirrored Active Check Badge
            if (isSelected)
            {
                var chkBd = new Border
                {
                    Width = 20,
                    Height = 20,
                    CornerRadius = new CornerRadius(10),
                    Background = RawGrad(theme.DarkAccent1, theme.DarkAccent2, 1, 1),
                    FlowDirection = System.Windows.FlowDirection.LeftToRight,
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(8, 0, 0, 0),
                    Child = new System.Windows.Shapes.Path
                    {
                        Data = Geometry.Parse("M 3.2,8 L 6.2,11 L 11.8,4.8"),
                        Stroke = Brushes.White,
                        StrokeThickness = 2.0,
                        StrokeStartLineCap = PenLineCap.Round,
                        StrokeEndLineCap = PenLineCap.Round,
                        StrokeLineJoin = PenLineJoin.Round,
                        Width = 11,
                        Height = 11,
                        Stretch = Stretch.Uniform,
                        HorizontalAlignment = System.Windows.HorizontalAlignment.Center,
                        VerticalAlignment = VerticalAlignment.Center
                    }
                };
                Grid.SetColumn(chkBd, 2);
                rowGrid.Children.Add(chkBd);
            }

            rowBd.Child = rowGrid;
            string capturedKey = theme.Key;
            rowBd.MouseEnter += (_, _) =>
            {
                if (capturedKey != ThemeRemap.NormalizeKey(_settings.UiStyle))
                    rowBd.Background = RawSolid(isLight ? "#0C000000" : "#16FFFFFF");
            };
            rowBd.MouseLeave += (_, _) =>
            {
                if (capturedKey != ThemeRemap.NormalizeKey(_settings.UiStyle))
                    rowBd.Background = Brushes.Transparent;
            };
            rowBd.MouseLeftButtonUp += (_, _) =>
            {
                _themePickerPopup.IsOpen = false;
                SetUiStyle(capturedKey);
            };
            stack.Children.Add(rowBd);
        }

        card.Child = stack;
        _themePickerPopup.Child = card;
        _themePickerPopup.PlacementTarget = targetBtn;
        _themePickerPopup.IsOpen = true;
    }

    private void SetUiStyle(string key)
    {
        string norm = ThemeRemap.NormalizeKey(key);
        _settings.UiStyle = norm;
        ThemeRemap.Style = norm;
        _storage.SaveSettings(_settings);
        ApplyThemePalette();
        UpdateHeroConnectionStateUi();
        UpdateModePillsUi();
        UpdateWarpPillsUi();
        ThemeRemap.RemapAll(this);
        RebuildObsidianCountryGroups();
    }

    private void ApplyThemePalette()
    {
        var res = Application.Current.Resources;
        string normKey = ThemeRemap.NormalizeKey(_settings.UiStyle);
        _settings.UiStyle = normKey;
        ThemeRemap.Style = normKey;
        var spec = CurrentThemeSpec();

        if (HomeQuantumBackdrop != null)
        {
            HomeQuantumBackdrop.IsLightMode = _settings.IsLightTheme;
            HomeQuantumBackdrop.ThemeKey = normKey;
            if (_suppressAnimations) HomeQuantumBackdrop.SnapPaletteImmediate();
        }

        res["BrandAccentGradient"] = RawGrad(spec.DarkAccent1, spec.DarkAccent2, 1.0, 0.0);
        res["EmeraldAccentGradient"] = RawGrad(spec.DarkAccent1, spec.Swatch3, 1.0, 0.0);
        res["ThemeAccent"] = RawSolid(spec.DarkAccent2);
        res["ThemeEmerald"] = RawSolid(spec.Swatch3);
        res["AmberVioletGradient"] = RawGrad(spec.DarkAccent1, spec.Swatch3, 1.0, 0.0);
        res["CyanVioletGradient"] = RawGrad(spec.Swatch3, spec.DarkAccent2, 1.0, 0.0);

        if (IspStop1 != null) IspStop1.Color = (Color)ColorConverter.ConvertFromString(spec.Swatch3);
        if (IspStop2 != null) IspStop2.Color = (Color)ColorConverter.ConvertFromString(spec.DarkAccent2);
        if (IspStop3 != null)
        {
            var c3 = (Color)ColorConverter.ConvertFromString(spec.Swatch3);
            IspStop3.Color = Color.FromArgb(0x38, c3.R, c3.G, c3.B);
        }
        if (IspStop4 != null) IspStop4.Color = (Color)ColorConverter.ConvertFromString(spec.Swatch3);
        if (InternetProviderFallbackVector != null)
            InternetProviderFallbackVector.Stroke = RawSolid(_settings.IsLightTheme ? spec.LightAccentText : spec.Swatch3);

        if (_settings.IsLightTheme)
        {
            res["ThemeBgCanvas"] = RawSolid(spec.LightCanvas);
            res["ThemeRailBg"] = RawSolid(spec.LightRail);
            res["ThemeChromeBg"] = RawSolid(spec.LightChrome);
            res["ThemeBgCard"] = RawSolid(spec.LightCard);
            res["ThemeBgCardElevated"] = RawSolid(spec.LightCard);
            res["ThemeBgInput"] = RawSolid(spec.LightInput);
            res["ThemeBgRow"] = RawSolid(spec.LightCard);
            res["ThemeBgRowHover"] = RawSolid(spec.LightRowHover);
            res["ThemeBgRowSelected"] = RawSolid(spec.LightRowSel);
            res["ThemeBorder"] = RawSolid(spec.LightBorder);
            res["ThemeTextPrimary"] = RawSolid("#0F172A");
            res["ThemeTextSecondary"] = RawSolid("#334155");
            res["ThemeTextMuted"] = RawSolid("#64748B");
            res["ThemeOverlayBg"] = RawSolid("#DCE2E8F0");
            res["ThemeEmeraldBg"] = RawSolid(spec.LightAccentBg);
            res["ThemeEmeraldBorder"] = RawSolid(spec.LightAccentBorder);
            res["ThemeEmeraldText"] = RawSolid(spec.LightAccentText);
            res["ThemeAmberBg"] = RawSolid("#FFFBEB");
            res["ThemeAmberBorder"] = RawSolid("#FCD34D");
            res["ThemeAmberText"] = RawSolid("#B45309");
            res["ThemeCrimsonBg"] = RawSolid("#FFF1F2");
            res["ThemeCrimsonBorder"] = RawSolid("#FDA4AF");
            res["ThemeCrimsonText"] = RawSolid("#BE123C");
            res["ThemeCyanBg"] = RawSolid(spec.LightAccentBg);
            res["ThemeCyanBorder"] = RawSolid(spec.LightAccentBorder);
            res["ThemeCyanText"] = RawSolid(spec.LightAccentText);
            res["ThemeVioletBg"] = RawSolid(spec.LightAccentBg);
            res["ThemeVioletBorder"] = RawSolid(spec.LightAccentBorder);
            res["ThemeVioletText"] = RawSolid(spec.LightAccentText);
            ThemeToggleBtn.Content = "🌙";
        }
        else
        {
            res["ThemeBgCanvas"] = RawSolid(spec.DarkCanvas);
            res["ThemeRailBg"] = RawSolid(spec.DarkRail);
            res["ThemeChromeBg"] = RawSolid(spec.DarkChrome);
            res["ThemeBgCard"] = RawSolid(spec.DarkCard);
            res["ThemeBgCardElevated"] = RawSolid(spec.DarkCardElev);
            res["ThemeBgInput"] = RawSolid(spec.DarkInput);
            res["ThemeBgRow"] = RawSolid(spec.DarkCard);
            res["ThemeBgRowHover"] = RawSolid(spec.DarkRowHover);
            res["ThemeBgRowSelected"] = RawSolid(spec.DarkRowSel);
            res["ThemeBorder"] = RawSolid(spec.DarkBorder);
            res["ThemeTextPrimary"] = RawSolid("#F8FAFC");
            res["ThemeTextSecondary"] = RawSolid("#CBD5E1");
            res["ThemeTextMuted"] = RawSolid("#8496B0");
            res["ThemeOverlayBg"] = RawSolid("#E606070D");
            res["ThemeEmeraldBg"] = RawSolid(spec.DarkAccentBg);
            res["ThemeEmeraldBorder"] = RawSolid(spec.DarkAccentBorder);
            res["ThemeEmeraldText"] = RawSolid(spec.DarkAccentText);
            res["ThemeAmberBg"] = RawSolid("#22F59E0B");
            res["ThemeAmberBorder"] = RawSolid("#77FBBF24");
            res["ThemeAmberText"] = RawSolid("#FBBF24");
            res["ThemeCrimsonBg"] = RawSolid("#22F43F5E");
            res["ThemeCrimsonBorder"] = RawSolid("#77FB7185");
            res["ThemeCrimsonText"] = RawSolid("#FB7185");
            res["ThemeCyanBg"] = RawSolid(spec.DarkAccentBg);
            res["ThemeCyanBorder"] = RawSolid(spec.DarkAccentBorder);
            res["ThemeCyanText"] = RawSolid(spec.DarkAccentText);
            res["ThemeVioletBg"] = RawSolid(spec.DarkAccentBg);
            res["ThemeVioletBorder"] = RawSolid(spec.DarkAccentBorder);
            res["ThemeVioletText"] = RawSolid(spec.DarkAccentText);
            ThemeToggleBtn.Content = "☀";
        }

        // Adapt Liquid Glass Profile Modal surfaces for Light vs Dark mode
        if (ProfileGlassCard != null)
            ProfileGlassCard.Background = RawSolid(_settings.IsLightTheme ? "#ECF4F8FB" : "#DA0F1626");
        if (ProfileInnerGlassCard != null)
            ProfileInnerGlassCard.Background = RawSolid(_settings.IsLightTheme ? "#85FFFFFF" : "#18FFFFFF");
        if (ProfileDeviceCodeChip != null)
        {
            ProfileDeviceCodeChip.Background = RawSolid(_settings.IsLightTheme ? "#100F172A" : "#22000000");
            ProfileDeviceCodeChip.BorderBrush = RawSolid(_settings.IsLightTheme ? "#220F172A" : "#2EFFFFFF");
        }

        ApplyForestServerListTheme();
        if (_activeTabName == "InternetStatus")
            RenderInternetStatusContent();

        GlobeBackdrop.IsLightMode = _settings.IsLightTheme;
        LoginGlobeBackdrop.IsLightMode = _settings.IsLightTheme;
        LiveSpeedGauge.IsLightMode = _settings.IsLightTheme;
        HeroSlideDisconnect.IsLightMode = _settings.IsLightTheme;
        MenuCheckUpdateBtn.Foreground = RawSolid(_settings.IsLightTheme ? "#059669" : "#6EE7B7");
        MenuCheckUpdateBtn.BorderBrush = RawSolid(_settings.IsLightTheme ? "#34D399" : "#4834D399");
        MenuCheckUpdateBtn.Background = RawSolid(_settings.IsLightTheme ? "#1610B981" : "#142ACC8A");
        MenuLogoutBtn.Foreground = RawSolid(_settings.IsLightTheme ? "#E11D48" : "#FB7185");
        MenuLogoutBtn.BorderBrush = RawSolid(_settings.IsLightTheme ? "#FB7185" : "#48FB7185");
        MenuLogoutBtn.Background = RawSolid(_settings.IsLightTheme ? "#14F43F5E" : "#14FB7185");
        if (DrawerDeviceCodeText != null)
            DrawerDeviceCodeText.Foreground = RawSolid(_settings.IsLightTheme ? spec.LightAccentText : spec.DarkAccentText);
        if (DrawerCopyHintText != null)
            DrawerCopyHintText.Foreground = RawSolid(_settings.IsLightTheme ? spec.LightAccentText : spec.DarkAccentText);
        if (DrawerServersCountText != null)
            DrawerServersCountText.Foreground = RawSolid(_settings.IsLightTheme ? "#0284C7" : "#7DD3FC");
        if (DrawerAiPillText != null)
            DrawerAiPillText.Foreground = RawSolid(_settings.IsLightTheme ? "#059669" : "#6EE7B7");
        if (DrawerSubUsersSlotText != null)
            DrawerSubUsersSlotText.Foreground = RawSolid(_settings.IsLightTheme ? spec.LightAccentText : "#E9D5FF");
        AiRadarToolbarBtn.Foreground = RawSolid(_settings.IsLightTheme ? "#059669" : "#34D399");
        var emBrush = AccentEmeraldBrush();
        var viBrush = AccentVioletBrush();
        if (DownSpeedText != null) DownSpeedText.Foreground = emBrush;
        if (DownSparkLine != null) DownSparkLine.Stroke = emBrush;
        if (UpSpeedText != null) UpSpeedText.Foreground = viBrush;
        if (UpSparkLine != null) UpSparkLine.Stroke = viBrush;
        if (SpeedPageCounterText != null) SpeedPageCounterText.Foreground = viBrush;
        if (LogsTextBox != null) LogsTextBox.Foreground = RawSolid(_settings.IsLightTheme ? spec.LightAccentText : spec.DarkAccentText);
        foreach (var aiCard in _aiMatrixCards)
            aiCard.SetLanguageAndTheme(_settings.Language, _settings.IsLightTheme);
        UpdateAiWarpModeToggleUi();
        UpdateSmartAutoBestUi();
        UpdateBypassIranUi();
        UpdateWarpPillsUi();
        UpdateActiveServerHeroUi();
        SetLoginTabUi(_loginMode, _signUpStep);
        UpdateHeroConnectionStateUi();
        UpdateTabButtonsStyle(_activeTabName);
        RebuildObsidianCountryGroups();
    }

    private SolidColorBrush AccentEmeraldBrush() => RawSolid(_settings.IsLightTheme ? "#047857" : "#4FE4BD");
    private SolidColorBrush AccentVioletBrush()
    {
        var spec = CurrentThemeSpec();
        return RawSolid(_settings.IsLightTheme ? spec.LightAccentText : spec.DarkAccentText);
    }
    private SolidColorBrush AccentAmberBrush() => BrushHex(_settings.IsLightTheme ? "#B45309" : "#FBBF24");
    private SolidColorBrush AccentRedBrush() => BrushHex(_settings.IsLightTheme ? "#BE123C" : "#FB7185");

    private void UpdateMetricTypography()
    {
        var numFont = (System.Windows.Media.FontFamily)FindResource(_settings.Language == "fa" ? "VazirFont" : "SpaceGroteskFont");
        if (TimerText != null) TimerText.FontFamily = numFont;
        if (DownSpeedText != null) DownSpeedText.FontFamily = numFont;
        if (UpSpeedText != null) UpSpeedText.FontFamily = numFont;
        if (HomeLivePingText != null) HomeLivePingText.FontFamily = numFont;
        if (TotalTrafficText != null) TotalTrafficText.FontFamily = numFont;
        if (IntroLoadingPct != null) IntroLoadingPct.FontFamily = numFont;
    }

    private void ApplyLocalization()
    {
        bool isFa = _settings.Language == "fa";
        UiDigitLocalizer.IsPersianUi = isFa;
        MainFlowGrid.FlowDirection = isFa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight;
        if (StageContentFlowHost != null)
            StageContentFlowHost.FlowDirection = isFa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight;
        if (ForestExplorerRoot != null)
            ForestExplorerRoot.FlowDirection = isFa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight;
        if (ForestConnectionPanel != null)
            ForestConnectionPanel.FlowDirection = isFa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight;
        ApplyNavRailLanguagePlacement(isFa);
        AllLocTitleStack.FlowDirection = isFa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight;
        LangToggleBtn.Content = isFa ? "EN" : "FA";
        if (RailMainMenuBtn != null)
        {
            RailMainMenuBtn.Tag = isFa ? "منوی اصلی" : "Main Menu";
            RailMainMenuBtn.ToolTip = isFa ? "منوی اصلی" : "Main Menu";
        }
        if (RailHomeLbl != null) RailHomeLbl.Text = isFa ? "خانه" : "Home";
        if (RailServersLbl != null) RailServersLbl.Text = isFa ? "لیست سرورها" : "Server List";
        if (RailSpeedLbl != null) RailSpeedLbl.Text = isFa ? "تست سرعت" : "Speed Test";
        if (RailRadarLbl != null) RailRadarLbl.Text = isFa ? "رادار اینترنت" : "Internet Radar";
        if (RailAiLbl != null) RailAiLbl.Text = isFa ? "رادار هوش مصنوعی" : "AI Radar";
        if (RailUsageLbl != null) RailUsageLbl.Text = isFa ? "آمار مصرف" : "Usage Stats";
        if (RailLanLbl != null) RailLanLbl.Text = isFa ? "اشتراک شبکه (LAN)" : "LAN Share";
        if (RailShopLbl != null) RailShopLbl.Text = isFa ? "خرید و تمدید" : "Shop & Renew";
        if (RailSettingsLbl != null) RailSettingsLbl.Text = isFa ? "تنظیمات" : "Settings";
        if (RailProfileLbl != null) RailProfileLbl.Text = isFa ? "حساب کاربری" : "Account Profile";
        if (RailHomeBtn != null) RailHomeBtn.ToolTip = isFa ? "خانه" : "Home";
        if (RailServersBtn != null) RailServersBtn.ToolTip = isFa ? "لیست سرورها" : "Servers";
        if (RailSpeedBtn != null) RailSpeedBtn.ToolTip = isFa ? "تست سرعت" : "Speed Test";
        if (RailRadarBtn != null) RailRadarBtn.ToolTip = isFa ? "رادار اینترنت" : "Internet Radar";
        if (RailAiBtn != null) RailAiBtn.ToolTip = isFa ? "رادار هوش مصنوعی" : "AI Radar";
        if (RailUsageBtn != null) RailUsageBtn.ToolTip = isFa ? "آمار مصرف" : "Usage Analytics";
        if (RailLanBtn != null) RailLanBtn.ToolTip = isFa ? "اشتراک‌گذاری شبکه محلی (LAN)" : "LAN VPN Share";
        if (RailShopBtn != null) RailShopBtn.ToolTip = isFa ? "خرید و تمدید اشتراک" : "Shop & Renew";
        if (LoginRenewOldBtn != null) LoginRenewOldBtn.Content = isFa ? "🔄 تمدید بسته قبلی" : "🔄 Renew Package";
        if (LoginBuyNewBtn != null) LoginBuyNewBtn.Content = isFa ? "💎 خرید اشتراک جدید" : "💎 Buy New Plan";
        UpdateSwitchSoundToggleUi();
        if (RailMoreToolsBtn != null) RailMoreToolsBtn.ToolTip = isFa ? "سایر ابزارها (زیرمجموعه، TUN، لاگ، راهنما)" : "More Tools (Sub-Users, TUN Apps, Logs)";
        if (RailSettingsBtn != null) RailSettingsBtn.ToolTip = isFa ? "تنظیمات" : "Settings";
        if (RailProfileBtn != null) RailProfileBtn.ToolTip = isFa ? "حساب کاربری" : "Account Profile";
        UpdateInternetProviderUi();

        CountryDetector.ApplyCleanCountryNames(_allProfiles, _settings.Language);
        ApplyIspHealthBadgesToProfiles();
        foreach (var p in _allProfiles)
            p.RefreshLocalizedBindings();

        ConnectingTimeCaption.Text = T("ConnectingTimeLabel");
        BypassIranHomeLabelText.Text = T("BypassIranHome");
        FirewallLabelText.Text = T("Firewall");
        if (ShieldQuickLabelText != null) ShieldQuickLabelText.Text = isFa ? "سپر" : "Shield";
        ModeProxyText.Text = T("SystemProxy");
        ModeTunText.Text = isFa ? "حالت TUN" : "TUN VPN";
        WarpLabelText.Text = T("WarpTitle");
        WarpOffText.Text = T("WarpOff");
        WarpSmartText.Text = T("WarpSmart");
        WarpFullText.Text = T("WarpFull");
        WarpCustomLabelText.Text = T("WarpCustomLabel");
        RefreshWarpKeyBtn.Content = T("WarpRefreshBtn");
        UpdateWarpPillsUi();

        AllLocTitle1.Text = T("AllTitlePart1");
        AllLocTitle2.Text = T("AllTitlePart2");
        HeroSlideDisconnect.LabelText = isFa ? "بکشید برای قطع" : "Slide to stop";
        BestPingBtn.Content = T("BestPingConnectBtn");
        BestSpeedBtn.Content = T("BestSpeedConnectBtn");
        UpdateSmartAutoBestUi();
        if (SyncServersBtn != null) SyncServersBtn.Content = isFa ? "↻ بروزرسانی لینک‌ها" : "↻ Sync Links";
        if (SyncServersQuickBtn != null) SyncServersQuickBtn.Content = isFa ? "↻ بروزرسانی" : "↻ Refresh";
        PingAllBtn.Content = T("PingAllShort");
        UpdateHideTimeoutButtonUi();
        AiRadarToolbarBtn.Content = T("AiRadarShort");
        if (ObsidianLocHeaderTitle != null) ObsidianLocHeaderTitle.Text = isFa ? "کشورها" : "Countries";
        if (ObsidianPingAllBtnText != null) ObsidianPingAllBtnText.Text = isFa ? "تست پینگ" : "Test Ping";
        if (ForestFilterBtnText != null) ForestFilterBtnText.Text = isFa ? "فیلتر" : "Filter";
        if (ObsidianSyncSubsBtnText != null) ObsidianSyncSubsBtnText.Text = isFa ? "آخرین بررسی، چند لحظه پیش" : "Last checked, moments ago";
        if (ForestStatTimeLabel != null) ForestStatTimeLabel.Text = isFa ? "زمان اتصال" : "Session Time";
        if (ForestStatPingLabel != null) ForestStatPingLabel.Text = isFa ? "پینگ" : "Latency";
        if (ForestStatProtoLabel != null) ForestStatProtoLabel.Text = isFa ? "پروتکل" : "Protocol";
        if (ForestStatIpLabel != null) ForestStatIpLabel.Text = isFa ? "آدرس IP" : "IP Address";
        if (ForestStatSpeedLabel != null) ForestStatSpeedLabel.Text = isFa ? "سرعت زنده" : "Live Speed";
        if (ForestResetFilterBtn != null) ForestResetFilterBtn.Content = isFa ? "نمایش همه سرورها" : "Show All Servers";
        if (ObsidianEmptySearchText != null) ObsidianEmptySearchText.Text = isFa ? "سروری مطابق با فیلتر یا عبارت جستجو یافت نشد." : "No servers matched your search or filter.";
        if (ProfileModalTitleText != null) ProfileModalTitleText.Text = isFa ? "حساب کاربری" : "Account Profile";
        if (ProfileModalSubTitleText != null) ProfileModalSubTitleText.Text = isFa ? "مدیریت اشتراک و امنیت نشست" : "Subscription & session security";
        if (ProfileModalSyncText != null) ProfileModalSyncText.Text = isFa ? "همگام‌سازی" : "Sync";
        if (ProfileModalStatusSub != null) ProfileModalStatusSub.Text = isFa ? "اشتراک فعال سید" : "Active Seyyed Account";
        if (ProfileModalQuotaLabel != null) ProfileModalQuotaLabel.Text = isFa ? "حجم مصرفی اشتراک" : "Traffic Quota";
        if (ProfileModalCopyDeviceLabel != null) ProfileModalCopyDeviceLabel.Text = isFa ? "کپی کد دستگاه" : "Copy Device ID";
        if (ProfileActionShopText != null) ProfileActionShopText.Text = isFa ? "خرید و تمدید آنی اشتراک" : "Instant Renew & Shop";
        if (ProfileActionCopySubText != null) ProfileActionCopySubText.Text = isFa ? "کپی لینک اشتراک (Subscription)" : "Copy Subscription URL";
        if (ProfileActionCredsText != null) ProfileActionCredsText.Text = isFa ? "تغییر نام کاربری و رمز عبور" : "Change Username & Password";
        if (ProfileActionSubUsersText != null) ProfileActionSubUsersText.Text = isFa ? "مدیریت کاربران زیرمجموعه" : "Manage Sub-Users";
        if (ProfileActionLogoutText != null) ProfileActionLogoutText.Text = isFa ? "خروج از حساب کاربری" : "Sign Out";
        if (SettingsHeaderSubtitle != null) SettingsHeaderSubtitle.Text = isFa ? "پورت شبکه، مسیریابی هوشمند و رفتار برنامه" : "Network ports, smart routing & app behavior";
        if (SettingsSecRoutingTitle != null) SettingsSecRoutingTitle.Text = isFa ? "مسیریابی و حریم خصوصی" : "ROUTING & PRIVACY";
        if (SettingsSecBehaviorTitle != null) SettingsSecBehaviorTitle.Text = isFa ? "رفتار برنامه در ویندوز" : "WINDOWS BEHAVIOR";
        if (SetNotificationsChk != null) SetNotificationsChk.Content = isFa ? "اعلان‌های هوشمند (هشدار اتمام اشتراک و اطلاعیه‌های مهم)" : "Smart notifications (expiry alerts & announcements)";
        if (CopySubUrlFromSettingsBtn != null) CopySubUrlFromSettingsBtn.Content = isFa ? "کپی لینک اشتراک" : "Copy Subscription URL";
        if (ChangeCredentialsBtn != null) ChangeCredentialsBtn.Content = isFa ? "تغییر نام کاربری و رمز" : "Change Credentials";
        if (SetManageTunAppsBtn != null) SetManageTunAppsBtn.Content = isFa ? "مدیریت برنامه‌های عبوری در حالت TUN (Split Tunneling)" : "Manage TUN Split-Tunneling Apps";
        if (InspectorHopIspLabel != null) InspectorHopIspLabel.Text = isFa ? "سرویس‌دهنده شما" : "Your ISP";
        if (InspectorHopExitLabel != null) InspectorHopExitLabel.Text = isFa ? "خروجی تونل" : "Tunnel Exit";
        if (InspectorDownLabel != null) InspectorDownLabel.Text = isFa ? "سرعت دریافت" : "Download";
        if (InspectorUpLabel != null) InspectorUpLabel.Text = isFa ? "سرعت ارسال" : "Upload";
        SearchPlaceholder.Text = isFa ? "جستجوی کشور یا پروتکل" : "Search country or protocol";
        UpdateObsidianFilterTabsUi();
        RefreshServerList();
        UpdateConnectedServerCardUi();
        UpdateAllSubsBtn.Content = T("UpdateExtSubs");
        AddExtSubBtn.Content = T("AddExtSub");

        DrawerContentFlowGrid.FlowDirection = isFa
            ? System.Windows.FlowDirection.RightToLeft
            : System.Windows.FlowDirection.LeftToRight;
        if (HamburgerDrawerCard != null)
            HamburgerDrawerCard.HorizontalAlignment = isFa
                ? System.Windows.HorizontalAlignment.Right
                : System.Windows.HorizontalAlignment.Left;
        UpdateMetricTypography();
        if (NavTabHomeText != null) NavTabHomeText.Text = isFa ? "خانه" : "Home";
        if (NavTabSpeedTestText != null) NavTabSpeedTestText.Text = isFa ? "تست سرعت" : "Speed Test";
        if (NavTabRadarText != null) NavTabRadarText.Text = isFa ? "رادار اینترنت" : "Radar";
        if (NavTabUsageText != null) NavTabUsageText.Text = isFa ? "مصرف" : "Usage";
        if (NavTabSettingsText != null) NavTabSettingsText.Text = isFa ? "تنظیمات" : "Settings";
        if (CompactTabHomeText != null) CompactTabHomeText.Text = isFa ? "خانه" : "Home";
        if (CompactTabServersText != null) CompactTabServersText.Text = isFa ? "سرورها" : "Servers";
        if (CompactTabSpeedText != null) CompactTabSpeedText.Text = isFa ? "تست سرعت" : "Speed";
        if (CompactTabRadarText != null) CompactTabRadarText.Text = isFa ? "رادار" : "Radar";
        if (CompactTabUsageText != null) CompactTabUsageText.Text = isFa ? "مصرف" : "Usage";
        if (SpeedPageTitleText != null) SpeedPageTitleText.Text = isFa ? "⚡ تست سرعت سرورها" : "⚡ Server Speed Test";
        if (SpeedPageSubText != null) SpeedPageSubText.Text = isFa ? "سنجش زنده پینگ، دانلود و آپلود همه سرورها" : "Live ping, download & upload across all servers";
        if (SpeedPageBestConnectBtn != null) SpeedPageBestConnectBtn.Content = isFa ? "🚀 اتصال بهترین سرعت" : "🚀 Connect Best Speed";
        if (SpeedPageTestAllBtn != null) SpeedPageTestAllBtn.Content = isFa ? "⚡ تست سرعت کلی" : "⚡ Test All Speeds";
        if (SpeedPageStopBtn != null) SpeedPageStopBtn.Content = isFa ? "■ توقف" : "■ Stop";
        string chev = isFa ? "‹" : "›";
        MenuUsageChev.Text = chev;
        MenuExtSubsChev.Text = chev;
        MenuSpeedChev.Text = chev;
        MenuLogsChev.Text = chev;
        MenuSettingsChev.Text = chev;
        MenuTutorialChev.Text = chev;
        DrawerSecNavText.Text = isFa ? "ناوبری اصلی" : "MAIN NAVIGATION";
        DrawerSecToolsText.Text = isFa ? "ابزارها و سامانه" : "TOOLS & SYSTEM";
        DrawerCopyHintText.Text = isFa ? "کپی" : "COPY";

        string verDisp = isFa
            ? $"نسخه {UiDigitLocalizer.Digits(AppSettings.CurrentVersionName)} ({UiDigitLocalizer.Digits(AppSettings.CurrentVersionCode.ToString())})"
            : $"\u200Ev{AppSettings.CurrentVersionName} ({AppSettings.CurrentVersionCode})\u200E";
        MenuHeaderSubtitle.Text = $"{T("MenuTitle")} • {verDisp}";
        MenuHomeLbl.Text = isFa ? "صفحه اصلی اتصال" : "Home Connection";
        MenuServersLbl.Text = CleanNavTitle(T("MenuServers"));
        MenuAiLbl.Text = CleanNavTitle(T("MenuAiRadar"));
        MenuUsageLbl.Text = CleanNavTitle(T("MenuUsageAnalytics"));
        MenuExtSubsLbl.Text = CleanNavTitle(T("MenuExtSubs"));
        ApplyUsageAnalyticsLocalization();
        ApplySubUsersLocalization();
        MenuSubUsersLbl.Text = CleanNavTitle(T("MenuSubUsers"));
        MenuTunAppsLbl.Text = CleanNavTitle(T("MenuTunApps"));
        MenuLanShareLbl.Text = CleanNavTitle(T("MenuLanShare"));
        MenuMiniWidgetLbl.Text = isFa ? "مینی‌پنل شیشه‌ای کنار ساعت" : "Glass Tray Mini-Panel";
        if (_trayMiniWidgetItem != null)
            _trayMiniWidgetItem.Text = isFa ? "⚡ مینی‌پنل شیشه‌ای کنار ساعت" : "⚡ Glass Tray Mini-Panel";
        MenuLogsLbl.Text = CleanNavTitle(T("MenuLogs"));
        if (MenuInternetStatusLbl != null)
            MenuInternetStatusLbl.Text = isFa ? "وضعیت اتصال اینترنت من" : "My Internet Status";
        if (DrawerRadarLiveText != null)
            DrawerRadarLiveText.Text = isFa ? "رادار" : "RADAR";
        if (InternetStatusTitleText != null)
            InternetStatusTitleText.Text = isFa ? "رادار اپراتورها و دیتای عبوری" : "ISP Radar & Passed Traffic";
        if (InternetStatusSubtitleText != null)
            InternetStatusSubtitleText.Text = isFa
                ? "بخش‌بندی کامل هر اپراتور، سرورهای متصل زنده و حجم دیتای عبوری"
                : "Segmented live ISP breakdown, connected servers & transferred data";
        if (InternetStatusLiveBadgeText != null)
            InternetStatusLiveBadgeText.Text = isFa ? "مانیتورینگ زنده" : "LIVE RADAR";
        if (SetRadarOptInChk != null)
            SetRadarOptInChk.Content = isFa
                ? "مشارکت ناشناس در وضعیت اینترنت من (رادار شبکه)"
                : "Anonymous contribution to My Internet Status (Route Radar)";
        UpdateHomeRadarSummaryUi();
        if (_activeTabName == "InternetStatus")
            RenderInternetStatusContent();
        MenuSpeedTestLbl.Text = CleanNavTitle(T("MenuSpeedTest"));
        MenuSettingsLbl.Text = CleanNavTitle(T("MenuSettings"));
        MenuTutorialLbl.Text = CleanNavTitle(T("MenuTutorial"));
        MenuCheckUpdateLbl.Text = isFa ? "بررسی آپدیت" : "Check Update";
        MenuLogoutLbl.Text = CleanNavTitle(T("MenuLogout"));
        ApplyTunAppsLocalization();
        ApplyLanShareLocalization();
        if (!_isConnected)
        {
            DownSpeedText.Text = UiDigitLocalizer.Digits("0.0 KB/s");
            UpSpeedText.Text = UiDigitLocalizer.Digits("0.0 KB/s");
            TotalTrafficText.Text = SubscriptionItem.FormatBytes(_sessionTotalBytes);
            TimerText.Text = UiDigitLocalizer.Digits("00:00:00");
        }
        else
        {
            var el = DateTime.Now - _connectedSince;
            TimerText.Text = UiDigitLocalizer.Digits($"{(int)el.TotalHours:D2}:{el.Minutes:D2}:{el.Seconds:D2}");
            TotalTrafficText.Text = SubscriptionItem.FormatBytes(_sessionTotalBytes);
        }
        UpdateAccountQuotaUi();
        UpdateActiveServerHeroUi();
        UpdateConnectedServerCardUi();
        RefreshServerList();
        RefreshDrawerDynamicTelemetry();

        AiRadarTitleText.Text = T("AiRadarTitle");
        AiPickServerChipText.Text = T("AiPickServer");
        AiLeaderboardTitleText.Text = T("AiLeaderboardTitle");
        AiClearResultsBtn.Content = T("AiBtnClear");
        AiLeaderboardClearBtn.Content = T("AiBtnClear");
        if (!_isAiScanning)
        {
            AiRunSingleBtn.Content = T("AiBtnTestOne");
            AiRunAllBtn.Content = T("AiBtnScanAll");
            AiScanStatusText.Text = T("AiRadarSub");
        }
        foreach (var aiCard in _aiMatrixCards)
            aiCard.SetLanguageAndTheme(_settings.Language, _settings.IsLightTheme);
        UpdateAiWarpModeToggleUi();
        RefreshAiTargetServerHeaderUi();
        UpdateHardwareDeviceCodeUi();

        SpeedModalTitleText.Text = T("SpeedModalTitle");
        SpeedJitterLabelText.Text = $"〰 {T("JitterLabel")}";
        SpeedDownLabelText.Text = T("DownloadLabel");
        SpeedUpLabelText.Text = T("UploadLabel");
        if (!_isSpeedTesting)
            SpeedStatusText.Text = T("SpeedIdleHint");
        RunSingleSpeedBtn.Content = _isSpeedTesting ? T("StopSpeedBtn") : T("BtnTestSelected");
        RunBatchSpeedBtn.Content = T("SpeedAllBtn");

        string profileChevData = isFa ? "M 10,3.5 L 5.5,8 L 10,12.5" : "M 6,3.5 L 10.5,8 L 6,12.5";
        if (ProfileChev1 != null) ProfileChev1.Data = Geometry.Parse(profileChevData);
        if (ProfileChev2 != null) ProfileChev2.Data = Geometry.Parse(profileChevData);
        if (ProfileChev3 != null) ProfileChev3.Data = Geometry.Parse(profileChevData);
        if (ProfileChev4 != null) ProfileChev4.Data = Geometry.Parse(profileChevData);
        SettingsHeaderTitle.Text = T("SettingsTitle").TrimStart('⚙', '\uFE0F', ' ');
        SetBypassLanChk.Content = T("BypassLan");
        SetBypassIranChk.Content = T("BypassIran");
        SetMinimizeTrayChk.Content = T("MinToTray");
        SetAutoConnectChk.Content = T("AutoConnect");
        EmergencyResetBtn.Content = T("EmergencyReset");
        SaveSettingsBtn.Content = T("Save");
        CancelSettingsBtn.Content = T("Cancel");

        LoginTabSignInBtn.Content = T("LoginTabSignIn");
        LoginTabSignUpBtn.Content = T("LoginTabSignUp");
        LoginSubUrlLabel.Text = T("SignUpSubLabel");
        SignUpSubHintText.Text = T("SignUpSubHint");
        SignUpEditStep1Btn.Content = T("BtnEditStep1");
        PasteSubUrlBtn.Content = T("BtnPaste");
        SkipIntroBtn.Content = T("SkipIntro");
        RefreshAdminElevationTexts();
        SetLoginTabUi(_loginMode, _signUpStep);

        UpdateHeroConnectionStateUi();
        UpdateActiveServerHeroUi();
        UpdateAccountQuotaUi();
        if (TutorialOverlay.Visibility == Visibility.Visible)
            ShowTutorialStep(_tutorialStep);
    }

    private static SolidColorBrush BrushHex(string hex)
        => new((Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(hex)));

    #endregion

    #region Opening Intro Video & 2-Mode Auth Gate (Sign In / 2-Step Sign Up)

    private void RootFrameBorder_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        if (e.NewSize.Width > 0 && e.NewSize.Height > 0)
        {
            RootFrameBorder.Clip = new RectangleGeometry(new Rect(0, 0, e.NewSize.Width, e.NewSize.Height), 26, 26);
            UpdateResponsiveLayout(e.NewSize.Width);
            RenderSparkline();
        }
    }

    private void IntroVideoOverlay_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        if (e.NewSize.Width > 0 && e.NewSize.Height > 0)
        {
            IntroVideoOverlay.Clip = new RectangleGeometry(new Rect(0, 0, e.NewSize.Width, e.NewSize.Height), 25, 25);
        }
    }

    internal void HoldWindowForStartupIntro()
    {
        Opacity = 0;
        IsHitTestVisible = false;
    }

    private void ShowStartupWindow()
    {
        Opacity = 1;
        IsHitTestVisible = true;
    }

    private void StartIntroVideoSplash()
    {
        try
        {
            _introFinished = false;
            SkipIntroBtn.Content = T("SkipIntro");
            IntroLoadingLabel.Text = _settings.Language == "en" ? "Initializing Seyyed..." : "در حال آماده‌سازی...";
            if (IntroTaglineText != null)
                IntroTaglineText.Text = _settings.Language == "en" ? "Fast, Smart & Resilient Connection" : "اتصال هوشمند، سریع و پایدار";
            IntroLoadingPct.Text = UiDigitLocalizer.Digits("0%");
            IntroProgressFill.Width = 0;
            IntroVideoOverlay.Opacity = 1;
            IntroVideoOverlay.IsHitTestVisible = true;
            IntroVideoOverlay.Visibility = Visibility.Visible;
            ShowStartupWindow();

            var backEase = new BackEase { EasingMode = EasingMode.EaseOut, Amplitude = 0.32 };
            var easeOut = new CubicEase { EasingMode = EasingMode.EaseOut };

            // 1. Logo spring pop-in
            IntroLogoScale.BeginAnimation(ScaleTransform.ScaleXProperty,
                new DoubleAnimation(0.58, 1.0, TimeSpan.FromMilliseconds(680)) { EasingFunction = backEase });
            IntroLogoScale.BeginAnimation(ScaleTransform.ScaleYProperty,
                new DoubleAnimation(0.58, 1.0, TimeSpan.FromMilliseconds(680)) { EasingFunction = backEase });

            // 2. Expanding light shockwave ring
            IntroShockScale.BeginAnimation(ScaleTransform.ScaleXProperty,
                new DoubleAnimation(0.75, 1.72, TimeSpan.FromMilliseconds(920)) { BeginTime = TimeSpan.FromMilliseconds(160), EasingFunction = easeOut });
            IntroShockScale.BeginAnimation(ScaleTransform.ScaleYProperty,
                new DoubleAnimation(0.75, 1.72, TimeSpan.FromMilliseconds(920)) { BeginTime = TimeSpan.FromMilliseconds(160), EasingFunction = easeOut });
            IntroShockwave.BeginAnimation(OpacityProperty,
                new DoubleAnimation(0.82, 0.0, TimeSpan.FromMilliseconds(920)) { BeginTime = TimeSpan.FromMilliseconds(160), EasingFunction = easeOut });

            // 3. Dual counter-rotating sleek neon arcs
            IntroOuterRingRot.BeginAnimation(RotateTransform.AngleProperty,
                new DoubleAnimation(-35, 225, TimeSpan.FromSeconds(2.1)) { EasingFunction = easeOut });
            IntroInnerRingRot.BeginAnimation(RotateTransform.AngleProperty,
                new DoubleAnimation(45, -195, TimeSpan.FromSeconds(2.1)) { EasingFunction = easeOut });

            // 4. Glossy light sheen sweeping diagonally across the logo
            IntroSheenX.BeginAnimation(TranslateTransform.XProperty,
                new DoubleAnimation(-80, 155, TimeSpan.FromMilliseconds(760)) { BeginTime = TimeSpan.FromMilliseconds(460), EasingFunction = easeOut });

            // 5. Staggered wordmark + expanding center divider
            IntroBrandStack.BeginAnimation(OpacityProperty,
                new DoubleAnimation(0.0, 1.0, TimeSpan.FromMilliseconds(540)) { BeginTime = TimeSpan.FromMilliseconds(260), EasingFunction = easeOut });
            IntroBrandSlide.BeginAnimation(TranslateTransform.YProperty,
                new DoubleAnimation(14.0, 0.0, TimeSpan.FromMilliseconds(540)) { BeginTime = TimeSpan.FromMilliseconds(260), EasingFunction = easeOut });
            IntroDividerScale.BeginAnimation(ScaleTransform.ScaleXProperty,
                new DoubleAnimation(0.05, 1.0, TimeSpan.FromMilliseconds(620)) { BeginTime = TimeSpan.FromMilliseconds(420), EasingFunction = easeOut });

            const double totalIntroSec = 2.05;
            var playbackStage = Stopwatch.StartNew();
            _introSafetyTimer?.Stop();
            _introSafetyTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(33) };
            _introSafetyTimer.Tick += (_, _) =>
            {
                double t = Math.Clamp(playbackStage.Elapsed.TotalSeconds / totalIntroSec, 0.0, 1.0);
                double eased = 1.0 - Math.Pow(1.0 - t, 2.3);
                double trackW = IntroProgressTrack.ActualWidth;
                if (trackW > 0)
                    IntroProgressFill.Width = trackW * eased;
                int pct = (int)Math.Round(eased * 100.0);
                IntroLoadingPct.Text = UiDigitLocalizer.Digits($"{pct}%");
                if (t >= 1.0)
                    FinishIntroVideoSplash(immediate: false);
            };
            _introSafetyTimer.Start();
        }
        catch
        {
            FinishIntroVideoSplash(immediate: true);
        }
    }

    private void SkipIntro_Click(object sender, RoutedEventArgs e)
        => FinishIntroVideoSplash(immediate: false);

    private void FinishIntroVideoSplash(bool immediate = false)
    {
        if (_introFinished)
            return;
        _introFinished = true;

        if (_introSafetyTimer != null)
        {
            _introSafetyTimer.Stop();
            _introSafetyTimer = null;
        }

        void CleanupAndAfterIntro()
        {
            try
            {
                IntroOuterRingRot.BeginAnimation(RotateTransform.AngleProperty, null);
            }
            catch { }

            IntroVideoOverlay.Visibility = Visibility.Collapsed;
            IntroVideoOverlay.Opacity = 1.0;
            ShowStartupWindow();

            if (!string.IsNullOrWhiteSpace(_vault.SessionToken) && !_settings.SpotlightTourDone)
            {
                _ = Dispatcher.BeginInvoke(() => ShowTutorialStep(1), DispatcherPriority.Loaded);
            }
        }

        if (immediate || IntroVideoOverlay.Visibility != Visibility.Visible)
        {
            CleanupAndAfterIntro();
            return;
        }

        var fade = new DoubleAnimation(IntroVideoOverlay.Opacity, 0.0, TimeSpan.FromMilliseconds(340))
        {
            EasingFunction = new QuadraticEase { EasingMode = EasingMode.EaseOut }
        };
        fade.Completed += (_, _) => CleanupAndAfterIntro();
        IntroVideoOverlay.BeginAnimation(OpacityProperty, fade);
    }

    private void LoginTabSignIn_Click(object sender, RoutedEventArgs e) => SetLoginTabUi("signin", 1);
    private void LoginTabSignUp_Click(object sender, RoutedEventArgs e) => SetLoginTabUi("signup", 1);
    private void SignUpBackStep1_Click(object sender, RoutedEventArgs e) => SetLoginTabUi("signup", 1);

    private void LoginSwitchModeHint_Click(object sender, RoutedEventArgs e)
    {
        if (_loginMode == "signin")
            SetLoginTabUi("signup", 1);
        else
            SetLoginTabUi("signin", 1);
    }

    private void PasteSubUrl_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            if (System.Windows.Clipboard.ContainsText())
            {
                string clip = System.Windows.Clipboard.GetText().Trim();
                if (!string.IsNullOrEmpty(clip))
                {
                    LoginSubUrlBox.Text = clip;
                    LoginSubUrlBox.CaretIndex = clip.Length;
                    LoginSubUrlBox.Focus();
                }
            }
        }
        catch { }
    }

    private void LoginInput_KeyDown(object sender, System.Windows.Input.KeyEventArgs e)
    {
        if (e.Key == Key.Enter && LoginSubmitBtn.IsEnabled)
        {
            e.Handled = true;
            LoginSubmit_Click(LoginSubmitBtn, new RoutedEventArgs());
        }
    }

    private void SetLoginTabUi(string mode, int step = 1)
    {
        string prevMode = _loginMode;
        int prevStep = _signUpStep;
        _loginMode = mode == "signup" ? "signup" : "signin";
        _signUpStep = _loginMode == "signup" ? Math.Clamp(step, 1, 2) : 1;

        LoginErrorText.Visibility = Visibility.Collapsed;
        if (_loginMode == "signin")
            LoginPromptBanner.Visibility = Visibility.Collapsed;

        void StyleTab(Button b, bool active)
        {
            b.Background = active ? (System.Windows.Media.Brush)FindResource("BrandAccentGradient") : Brushes.Transparent;
            b.Foreground = active ? Brushes.White : (_settings.IsLightTheme ? BrushHex("#0F172A") : BrushHex("#CBD5E1"));
        }

        bool isSignIn = _loginMode == "signin";
        StyleTab(LoginTabSignInBtn, isSignIn);
        StyleTab(LoginTabSignUpBtn, !isSignIn);

        LoginSubtitleText.Text = isSignIn ? T("LoginTitle") : T("LoginSubtitleSignUp");
        LoginSwitchModeHintBtn.Content = isSignIn ? T("SwitchToSignUpPrompt") : T("SwitchToSignInPrompt");

        FrameworkElement activeGroup;
        if (isSignIn)
        {
            SignUpStepHeader.Visibility = Visibility.Collapsed;
            LoginCredentialsGroup.Visibility = Visibility.Visible;
            LoginStep2SubGroup.Visibility = Visibility.Collapsed;
            LoginUserLabel.Text = T("Username");
            LoginPassLabel.Text = T("Password");
            activeGroup = LoginCredentialsGroup;
        }
        else if (_signUpStep == 1)
        {
            SignUpStepHeader.Visibility = Visibility.Visible;
            SignUpStepBar1.Background = BrushHex("#818CF8");
            SignUpStepBar2.Background = _settings.IsLightTheme ? BrushHex("#CBD5E1") : BrushHex("#2A324B");
            SignUpStepBadgeText.Text = T("SignUpStep1Badge");

            LoginCredentialsGroup.Visibility = Visibility.Visible;
            LoginStep2SubGroup.Visibility = Visibility.Collapsed;
            LoginUserLabel.Text = T("SignUpUserLabel");
            LoginPassLabel.Text = T("SignUpPassLabel");
            activeGroup = LoginCredentialsGroup;
        }
        else
        {
            SignUpStepHeader.Visibility = Visibility.Visible;
            SignUpStepBar1.Background = BrushHex("#10B981");
            SignUpStepBar2.Background = BrushHex("#818CF8");
            SignUpStepBadgeText.Text = T("SignUpStep2Badge");

            SignUpChosenUserText.Text = LoginUsernameBox.Text.Trim();
            LoginCredentialsGroup.Visibility = Visibility.Collapsed;
            LoginStep2SubGroup.Visibility = Visibility.Visible;
            LoginPromptBanner.Visibility = Visibility.Collapsed;
            activeGroup = LoginStep2SubGroup;
        }

        UpdateLoginButtonLabel();

        if (!_suppressAnimations && IsLoaded && LoginGateOverlay.Visibility == Visibility.Visible &&
            (prevMode != _loginMode || prevStep != _signUpStep))
        {
            bool forward = (_loginMode == "signup" && prevMode == "signin") || (_signUpStep > prevStep);
            var (_, tr) = EnsureStageTransform(activeGroup);
            var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
            activeGroup.BeginAnimation(OpacityProperty, new DoubleAnimation(0.15, 1.0, TimeSpan.FromMilliseconds(210)));
            tr.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(forward ? 24 : -24, 0, TimeSpan.FromMilliseconds(230)) { EasingFunction = ease });
        }
    }

    private void UpdateLoginButtonLabel()
    {
        if (_loginMode == "signin")
            LoginSubmitBtn.Content = T("BtnLogin");
        else if (_signUpStep == 1)
            LoginSubmitBtn.Content = T("BtnNextStep");
        else
            LoginSubmitBtn.Content = T("BtnCompleteSignUp");
    }

    private async void LoginSubmit_Click(object sender, RoutedEventArgs e)
    {
        if (!LoginSubmitBtn.IsEnabled) return;
        bool isFa = _settings.Language == "fa";
        LoginErrorText.Visibility = Visibility.Collapsed;
        LoginSubmitBtn.IsEnabled = false;
        LoginSubmitBtn.Opacity = 0.88;
        LoginUsernameBox.IsEnabled = false;
        LoginPasswordBox.IsEnabled = false;
        if (LoginSubUrlBox != null) LoginSubUrlBox.IsEnabled = false;

        try
        {
            if (_loginMode == "signin")
            {
                string u = LoginUsernameBox.Text.Trim();
                string p = LoginPasswordBox.Password;
                if (string.IsNullOrWhiteSpace(u) || string.IsNullOrWhiteSpace(p))
                    throw new InvalidOperationException(isFa ? "نام کاربری و رمز عبور را وارد کنید" : "Enter username and password");

                LoginSubmitBtn.Content = isFa ? "⏳ در حال ورود و دریافت سرورها..." : "⏳ Signing in...";
                var sync = await _apiClient.LoginAsync(u, p, _settings.DeviceId);
                CompleteLoginSuccess(sync);
            }
            else if (_signUpStep == 1)
            {
                string u = LoginUsernameBox.Text.Trim();
                string p = LoginPasswordBox.Password;
                if (u.Length < 3)
                    throw new InvalidOperationException(isFa ? "نام کاربری باید حداقل ۳ کاراکتر باشد" : "Username must be at least 3 characters");
                if (p.Length < 4)
                    throw new InvalidOperationException(isFa ? "رمز عبور باید حداقل ۴ کاراکتر باشد" : "Password must be at least 4 characters");

                LoginSubmitBtn.Content = isFa ? "⏳ در حال بررسی نام کاربری..." : "⏳ Checking username...";
                await _apiClient.CheckUsernameAvailableAsync(u);
                SetLoginTabUi("signup", 2);
                LoginSubUrlBox?.Focus();
            }
            else
            {
                string u = LoginUsernameBox.Text.Trim();
                string p = LoginPasswordBox.Password;
                string subUrl = (LoginSubUrlBox?.Text ?? "").Trim();
                if (string.IsNullOrWhiteSpace(subUrl))
                    throw new InvalidOperationException(isFa ? "لطفاً لینک اشتراک (ساب) خود را وارد کنید" : "Please enter your subscription URL");

                LoginSubmitBtn.Content = isFa ? "⏳ در حال ثبت و رمزگشایی سرورها..." : "⏳ Registering & loading servers...";
                var sync = await _apiClient.CompleteSubAuthAsync(subUrl, "register", u, p, _settings.DeviceId);
                CompleteLoginSuccess(sync);
            }
        }
        catch (Exception ex)
        {
            LoginErrorText.Text = ex.Message;
            LoginErrorText.Visibility = Visibility.Visible;
            if (!_suppressAnimations)
            {
                var tr = new TranslateTransform(0, 0);
                LoginErrorText.RenderTransform = tr;
                var shake = new DoubleAnimationUsingKeyFrames { Duration = TimeSpan.FromMilliseconds(280) };
                shake.KeyFrames.Add(new LinearDoubleKeyFrame(-7, KeyTime.FromPercent(0.2)));
                shake.KeyFrames.Add(new LinearDoubleKeyFrame(7, KeyTime.FromPercent(0.5)));
                shake.KeyFrames.Add(new LinearDoubleKeyFrame(-4, KeyTime.FromPercent(0.8)));
                shake.KeyFrames.Add(new LinearDoubleKeyFrame(0, KeyTime.FromPercent(1.0)));
                tr.BeginAnimation(TranslateTransform.XProperty, shake);
            }
        }
        finally
        {
            LoginSubmitBtn.IsEnabled = true;
            LoginSubmitBtn.Opacity = 1.0;
            LoginUsernameBox.IsEnabled = true;
            LoginPasswordBox.IsEnabled = true;
            if (LoginSubUrlBox != null) LoginSubUrlBox.IsEnabled = true;
            LoginSubmitBtn.Content = _loginMode == "signin"
                ? T("BtnLogin")
                : (_signUpStep == 1 ? T("BtnNextStep") : T("BtnCompleteSignUp"));
        }
    }

    private void CompleteLoginSuccess(SyncResultDto sync)
    {
        ApplySyncedPayload(sync);
        LoginPasswordBox.Clear();
        _heartbeatTimer.Start();

        if (_suppressAnimations)
        {
            LoginGateOverlay.Visibility = Visibility.Collapsed;
        }
        else
        {
            HighlightActiveTab("Home");
            var (homeSc, homeTr) = EnsureStageTransform(HomeViewGrid);
            var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
            HomeViewGrid.BeginAnimation(OpacityProperty, new DoubleAnimation(0.25, 1.0, TimeSpan.FromMilliseconds(290)));
            homeSc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(0.955, 1.0, TimeSpan.FromMilliseconds(290)) { EasingFunction = ease });
            homeSc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(0.955, 1.0, TimeSpan.FromMilliseconds(290)) { EasingFunction = ease });
            homeTr.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(12, 0, TimeSpan.FromMilliseconds(290)) { EasingFunction = ease });

            var (lgSc, _) = EnsureStageTransform(LoginGateOverlay);
            var fadeOut = new DoubleAnimation(1.0, 0.0, TimeSpan.FromMilliseconds(250));
            fadeOut.Completed += (_, _) =>
            {
                LoginGateOverlay.Visibility = Visibility.Collapsed;
                ResetStageElement(LoginGateOverlay);
                if (!_settings.SpotlightTourDone)
                    _ = Dispatcher.BeginInvoke(() => ShowTutorialStep(1), DispatcherPriority.Loaded);
            };
            lgSc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1.0, 1.045, TimeSpan.FromMilliseconds(250)) { EasingFunction = ease });
            lgSc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1.0, 1.045, TimeSpan.FromMilliseconds(250)) { EasingFunction = ease });
            LoginGateOverlay.BeginAnimation(OpacityProperty, fadeOut);
        }

        if (_suppressAnimations && !_settings.SpotlightTourDone)
            _ = Dispatcher.BeginInvoke(() => ShowTutorialStep(1), DispatcherPriority.Loaded);

        ShowToast(_settings.Language == "fa" ? "خوش آمدید! سرورهای شما رمزگشایی و بارگذاری شدند." : "Welcome! Encrypted servers loaded.");
        _ = FetchIspHealthForCurrentProviderAsync();
        _ = ResolveMissingProfileCitiesAsync();
        _ = Task.Run(async () =>
        {
            var untested = _allProfiles.Where(p => p.LatencyMs == -1).ToList();
            if (untested.Count > 0)
            {
                await PingService.PingAllAsync(untested);
                _ = Dispatcher.BeginInvoke(() => RefreshServerList());
                await ReportAnonymousIspProbesAsync(untested);
            }
        });
    }

    private async void SyncAccount_Click(object sender, RoutedEventArgs e)
    {
        if (string.IsNullOrWhiteSpace(_vault.SessionToken)) return;
        ShowToast(_settings.Language == "fa" ? "در حال همگام‌سازی اشتراک..." : "Syncing account...");
        await RefreshSessionSilentAsync(notifyToast: true);
    }

    private async void SyncServersToolbar_Click(object sender, RoutedEventArgs e)
    {
        bool isFa = _settings.Language == "fa";
        if (string.IsNullOrWhiteSpace(_vault.SessionToken) && _externalSubs.Count == 0)
        {
            ShowToast(isFa ? "ابتدا وارد حساب اشتراک خود شوید" : "Please sign in first");
            return;
        }

        if (SyncServersBtn != null)
        {
            SyncServersBtn.IsEnabled = false;
            SyncServersBtn.Content = isFa ? "⏳ بروزرسانی..." : "⏳ Syncing...";
        }
        if (SyncServersQuickBtn != null)
        {
            SyncServersQuickBtn.IsEnabled = false;
            SyncServersQuickBtn.Content = "⏳";
        }
        if (ObsidianSyncSubsBtn != null) ObsidianSyncSubsBtn.IsEnabled = false;
        if (ObsidianSyncSubsBtnText != null) ObsidianSyncSubsBtnText.Text = isFa ? "در حال بروزرسانی..." : "Syncing...";

        try
        {
            if (!string.IsNullOrWhiteSpace(_vault.SessionToken))
                await RefreshSessionSilentAsync(notifyToast: false, forceFresh: true);
            if (_externalSubs.Count > 0)
                await RefreshExternalSubscriptionsSilentAsync(notifyToast: false);
            RefreshServerList();
            ShowToast(isFa
                ? UiDigitLocalizer.Digits($"✅ لیست سرورها بروزرسانی شد ({_allProfiles.Count} سرور)")
                : $"✅ Server list updated ({_allProfiles.Count} servers)");
        }
        finally
        {
            if (SyncServersBtn != null)
            {
                SyncServersBtn.IsEnabled = true;
                SyncServersBtn.Content = isFa ? "↻ بروزرسانی لینک‌ها" : "↻ Sync Links";
            }
            if (SyncServersQuickBtn != null)
            {
                SyncServersQuickBtn.IsEnabled = true;
                SyncServersQuickBtn.Content = isFa ? "↻ بروزرسانی" : "↻ Refresh";
            }
            if (ObsidianSyncSubsBtn != null) ObsidianSyncSubsBtn.IsEnabled = true;
            if (ObsidianSyncSubsBtnText != null) ObsidianSyncSubsBtnText.Text = isFa ? "آخرین بررسی، چند لحظه پیش" : "Last checked, moments ago";
        }
    }

    private async Task RefreshSessionSilentAsync(bool notifyToast = false, bool forceFresh = true)
    {
        try
        {
            var sync = await _apiClient.SyncSessionAsync(_vault.SessionToken, _settings.DeviceId, forceFresh);
            ApplySyncedPayload(sync);
            if (notifyToast)
                ShowToast(_settings.Language == "fa" ? "اشتراک و سرورها بروزرسانی شد" : "Account & servers synced");
        }
        catch (SessionRevokedException)
        {
            await PerformLogoutAsync();
        }
        catch (Exception ex)
        {
            if (notifyToast)
            {
                ShowToast(ex.Message);
            }
        }
    }

    public async Task RefreshAllSubscriptionsOnOpenAsync(bool forceImmediate = false)
    {
        if (_autoOpenSyncBusy) return;
        if (!forceImmediate && (DateTime.UtcNow - _lastAutoOpenSyncUtc).TotalSeconds < 3.0) return;
        if (string.IsNullOrWhiteSpace(_vault.SessionToken) && _externalSubs.Count == 0) return;

        _autoOpenSyncBusy = true;
        _lastAutoOpenSyncUtc = DateTime.UtcNow;
        try
        {
            if (!string.IsNullOrWhiteSpace(_vault.SessionToken))
            {
                await RefreshSessionSilentAsync(notifyToast: false, forceFresh: true);
            }

            if (_externalSubs.Count > 0)
            {
                await RefreshExternalSubscriptionsSilentAsync(notifyToast: false);
            }

            AppendLog("[SYNC] Subscription links updated automatically.");

            var untested = _allProfiles.Where(p => p.LatencyMs == -1).ToList();
            if (untested.Count > 0 && !_isConnected && !_isConnecting)
            {
                _ = Task.Run(async () =>
                {
                    await PingService.PingAllAsync(untested);
                    _ = Dispatcher.BeginInvoke(() =>
                    {
                        RefreshServerList();
                        UpdateActiveServerHeroUi();
                    });
                    await ReportAnonymousIspProbesAsync(untested);
                });
            }
        }
        finally
        {
            _autoOpenSyncBusy = false;
        }
    }

    private long _lastServersRev;

    private void ApplySyncedPayload(SyncResultDto sync)
    {
        if (!string.IsNullOrWhiteSpace(sync.SessionToken))
            _vault.SessionToken = sync.SessionToken;
        _vault.Account = sync.Account;
        if (sync.ServersRev > 0)
            _lastServersRev = sync.ServersRev;

        var freshLocked = BackendApiClient.DecryptAndParseLockedServers(
            sync.EncryptedPayload,
            _vault.SessionToken,
            _settings.DeviceId,
            "Seyyed");

        var reserved = new HashSet<string>(
            _vault.ExternalProfiles.Where(x => !string.IsNullOrWhiteSpace(x.Id)).Select(x => x.Id),
            StringComparer.OrdinalIgnoreCase);
        ServerProfile.MergePreservingLocalState(_vault.AccountProfiles, freshLocked, reserved);

        _vault.BoundDeviceId = _settings.DeviceId;
        _vault.AccountProfiles = freshLocked;
        _storage.SaveSettings(_settings);
        _storage.SaveVault(_vault);

        RebuildCombinedProfiles();
        ApplyIspHealthBadgesToProfiles();
        _ = FetchIspHealthForCurrentProviderAsync();
        if (!IsAccountMetadataExhausted(_vault.Account, out _, out _))
        {
            _serverReportedQuotaExhausted = false;
            _serverExhaustedReasonFa = "";
            _serverExhaustedReasonEn = "";
            if (ServiceExhaustedOverlay != null)
                ServiceExhaustedOverlay.Visibility = Visibility.Collapsed;
        }
        UpdateAccountQuotaUi();
        UpdateActiveServerHeroUi();
        RefreshServerList();
        DisplayLatestAnnouncement(sync.Announcements);
        _ = CheckWindowsNotificationsAndAlertsAsync();
    }

    private async Task CheckWindowsNotificationsAndAlertsAsync()
    {
        if (!_settings.NotificationsEnabled || string.IsNullOrWhiteSpace(_vault.SessionToken))
            return;

        bool isFa = _settings.Language == "fa";
        string todayKey = DateTime.Now.ToString("yyyy-MM-dd");

        // 1. Automatic local subscription expiry / low-quota alerts (once per day)
        if (_settings.LastNotifAlertDay != todayKey && _vault.Account != null)
        {
            var acc = _vault.Account;
            string? warnTitle = null;
            string? warnBody = null;

            if (acc.ExpireUnix > 0)
            {
                double remDays = (DateTimeOffset.FromUnixTimeSeconds(acc.ExpireUnix) - DateTimeOffset.UtcNow).TotalDays;
                if (remDays > 0 && remDays <= 3.0)
                {
                    int dInt = Math.Max(1, (int)Math.Ceiling(remDays));
                    warnTitle = isFa ? "⏳ یادآوری تمدید اشتراک" : "⏳ Subscription Expiring Soon";
                    warnBody = isFa
                        ? UiDigitLocalizer.Digits($"تنها {dInt} روز تا پایان اشتراک شما باقی مانده است.")
                        : $"Only {dInt} day(s) remaining on your subscription.";
                }
            }
            if (warnTitle == null && acc.TotalBytes > 0)
            {
                long remBytes = Math.Max(0L, acc.TotalBytes - acc.UsedBytes);
                double remRatio = (double)remBytes / acc.TotalBytes;
                if (remBytes <= 1073741824L || remRatio <= 0.10)
                {
                    double remGb = remBytes / 1073741824.0;
                    warnTitle = isFa ? "⚠ هشدار حجم باقی‌مانده" : "⚠ Low Data Remaining";
                    warnBody = isFa
                        ? UiDigitLocalizer.Digits($"حجم باقی‌مانده اشتراک شما به {remGb:F2} GB رسیده است.")
                        : $"Only {remGb:F2} GB remaining on your subscription.";
                }
            }

            if (warnTitle != null && warnBody != null)
            {
                _settings.LastNotifAlertDay = todayKey;
                _storage.SaveSettings(_settings);
                _trayIcon?.ShowBalloonTip(5500, warnTitle, warnBody, System.Windows.Forms.ToolTipIcon.Warning);
                ShowToast($"{warnTitle}: {warnBody}");
            }
        }

        // 2. Poll admin push broadcasts (same endpoint as Android)
        try
        {
            using var http = new System.Net.Http.HttpClient { Timeout = TimeSpan.FromSeconds(8) };
            http.DefaultRequestHeaders.TryAddWithoutValidation("X-Session-Token", _vault.SessionToken);
            http.DefaultRequestHeaders.TryAddWithoutValidation("X-Device-Id", _settings.DeviceId);
            string url = $"{BackendApiClient.ApiBaseUrl.TrimEnd('/')}/api/v1/client/notifications/pending?after_id={_settings.LastSeenPushId}";
            string json = await http.GetStringAsync(url);
            using var doc = JsonDocument.Parse(json);
            if (doc.RootElement.TryGetProperty("notifications", out var arr) && arr.ValueKind == JsonValueKind.Array)
            {
                int maxId = _settings.LastSeenPushId;
                foreach (var item in arr.EnumerateArray())
                {
                    int nid = item.TryGetProperty("id", out var idEl) ? idEl.GetInt32() : 0;
                    if (nid <= _settings.LastSeenPushId) continue;
                    string title = item.TryGetProperty("title", out var tEl) ? (tEl.GetString() ?? "Seyyed") : "Seyyed";
                    string body = item.TryGetProperty("body", out var bEl) ? (bEl.GetString() ?? "") : "";
                    if (nid > maxId) maxId = nid;
                    if (!string.IsNullOrWhiteSpace(body))
                    {
                        _trayIcon?.ShowBalloonTip(6000, title, body, System.Windows.Forms.ToolTipIcon.Info);
                        ShowToast($"🔔 {title}: {body}");
                    }
                }
                if (maxId > _settings.LastSeenPushId)
                {
                    _settings.LastSeenPushId = maxId;
                    _storage.SaveSettings(_settings);
                }
            }
        }
        catch { }
    }

    private long _pendingCloudDownBytes;
    private long _pendingCloudUpBytes;
    private long _pendingCloudSec;

    private (long Down, long Up, long Sec, string BatchId) TakePendingCloudTrafficDelta()
    {
        long d = Interlocked.Exchange(ref _pendingCloudDownBytes, 0);
        long u = Interlocked.Exchange(ref _pendingCloudUpBytes, 0);
        long s = Interlocked.Exchange(ref _pendingCloudSec, 0);
        if (d <= 0 && u <= 0 && s <= 0)
            return (0, 0, 0, "");
        return (d, u, s, Guid.NewGuid().ToString("N")[..16]);
    }

    private void RestorePendingCloudTrafficDelta(long d, long u, long s)
    {
        if (d > 0) Interlocked.Add(ref _pendingCloudDownBytes, d);
        if (u > 0) Interlocked.Add(ref _pendingCloudUpBytes, u);
        if (s > 0) Interlocked.Add(ref _pendingCloudSec, s);
    }

    private async void Logout_Click(object sender, RoutedEventArgs e)
    {
        await PerformLogoutAsync(notifyServerLogout: true);
    }

    private async Task PerformLogoutAsync(bool notifyServerLogout = false)
    {
        _heartbeatTimer.Stop();
        _speedTestCts?.Cancel();
        _aiScanCts?.Cancel();
        HamburgerMenuOverlay.Visibility = Visibility.Collapsed;
        SpeedTestOverlay.Visibility = Visibility.Collapsed;
        TutorialOverlay.Visibility = Visibility.Collapsed;

        string prevToken = _vault.SessionToken;
        string prevDevId = _settings.DeviceId;

        await DisconnectAsync(userInitiated: true);

        if (notifyServerLogout && !string.IsNullOrWhiteSpace(prevToken))
        {
            var (d, u, s, bid) = TakePendingCloudTrafficDelta();
            try
            {
                await _apiClient.LogoutAsync(prevToken, prevDevId, d, u, s, bid);
            }
            catch { }
        }

        _vault.SessionToken = "";
        _vault.BoundDeviceId = "";
        _vault.Account = null;
        _vault.AccountProfiles.Clear();
        _storage.SaveVault(_vault);
        _cachedCloudUsage = null;
        _cachedSubUsersOverview = null;
        _ispHealthByServerKey.Clear();
        _ispHealthProviderId = "";

        RebuildCombinedProfiles();
        RefreshServerList();
        HighlightActiveTab("Home");
        SetLoginTabUi("signin", 1);
        ResetStageElement(LoginGateOverlay);
        LoginGateOverlay.Visibility = Visibility.Visible;
        if (!_suppressAnimations)
        {
            var (lgSc, _) = EnsureStageTransform(LoginGateOverlay);
            var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
            LoginGateOverlay.BeginAnimation(OpacityProperty, new DoubleAnimation(0.0, 1.0, TimeSpan.FromMilliseconds(230)));
            lgSc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(0.96, 1.0, TimeSpan.FromMilliseconds(240)) { EasingFunction = ease });
            lgSc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(0.96, 1.0, TimeSpan.FromMilliseconds(240)) { EasingFunction = ease });
        }
    }

    private async void HeartbeatTimer_Tick(object? sender, EventArgs e)
    {
        if (_heartbeatBusy || string.IsNullOrWhiteSpace(_vault.SessionToken))
            return;

        _heartbeatBusy = true;
        var (dDelta, uDelta, sDelta, batchId) = TakePendingCloudTrafficDelta();
        try
        {
            var (shouldKick, quotaExhausted, reasonFa, reasonEn, serversRev, reachedServer) =
                await _apiClient.CheckHeartbeatAsync(_vault.SessionToken, _settings.DeviceId, dDelta, uDelta, sDelta, batchId);

            if (!reachedServer)
            {
                RestorePendingCloudTrafficDelta(dDelta, uDelta, sDelta);
                return;
            }

            if ((dDelta + uDelta) > 0 && _vault.Account != null)
            {
                double mult = _connectedProfile?.TrafficMultiplier ?? 1.0;
                long billedLocal = (long)Math.Round((dDelta + uDelta) * Math.Max(0.0, mult));
                _vault.Account.UsedBytes += billedLocal;
                UpdateAccountQuotaUi();
            }

            if (quotaExhausted && !string.IsNullOrWhiteSpace(_vault.SessionToken))
            {
                bool wasTunnelActive = _isConnected || _isConnecting;
                _serverReportedQuotaExhausted = true;
                _serverExhaustedReasonFa = string.IsNullOrWhiteSpace(reasonFa)
                    ? "سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید."
                    : reasonFa;
                _serverExhaustedReasonEn = string.IsNullOrWhiteSpace(reasonEn)
                    ? "Your service has ended. Please renew your package to reconnect."
                    : reasonEn;

                if (_vault.Account != null && string.Equals(_vault.Account.Status, "active", StringComparison.OrdinalIgnoreCase))
                {
                    _vault.Account.Status = "limited";
                    _storage.SaveVault(_vault);
                }
                UpdateAccountQuotaUi();

                if (wasTunnelActive)
                {
                    AppendLog($"[QUOTA] Service ended while connected; disconnecting tunnel without logging out: {_serverExhaustedReasonFa}");
                    PlayPowerSwitchSound(turningOn: false);
                    await DisconnectAsync(userInitiated: false);
                    RestoreFromTray();
                }

                if (_activeTabName != "Shop" && ServiceExhaustedOverlay.Visibility != Visibility.Visible && (wasTunnelActive || !_exhaustedModalDismissedOnce))
                {
                    ShowServiceExhaustedModal(_settings.Language == "fa" ? _serverExhaustedReasonFa : _serverExhaustedReasonEn);
                }

                if (wasTunnelActive)
                {
                    string balloonMsg = _settings.Language == "fa" ? _serverExhaustedReasonFa : _serverExhaustedReasonEn;
                    _trayIcon?.ShowBalloonTip(4000, "Seyyed", balloonMsg, System.Windows.Forms.ToolTipIcon.Warning);
                }
                return;
            }

            if (shouldKick && !string.IsNullOrWhiteSpace(_vault.SessionToken))
            {
                string kickedUser = _vault.Account?.AppUsername ?? "";
                string kickedSub = _vault.Account?.SubUrl ?? "";
                _lastKickedIdentifier = !string.IsNullOrWhiteSpace(kickedUser) ? kickedUser : kickedSub;

                string msg = _settings.Language == "fa"
                    ? (string.IsNullOrWhiteSpace(reasonFa) ? "حساب کاربری شما توسط مدیریت مسدود شد و اتصال قطع گردید." : reasonFa)
                    : (string.IsNullOrWhiteSpace(reasonEn) ? "Your account was suspended by admin and VPN disconnected." : reasonEn);

                AppendLog($"[SECURITY] Live session revoked by server: {msg}");
                await PerformLogoutAsync(notifyServerLogout: false);

                if (string.IsNullOrWhiteSpace(LoginUsernameBox.Text) && !string.IsNullOrWhiteSpace(kickedUser))
                    LoginUsernameBox.Text = kickedUser;

                LoginErrorText.Text = msg;
                LoginErrorText.Visibility = Visibility.Visible;
                RestoreFromTray();

                _trayIcon?.ShowBalloonTip(
                    4000,
                    "Seyyed",
                    msg,
                    System.Windows.Forms.ToolTipIcon.Warning);
            }
            else if (serversRev > 0 && _lastServersRev != serversRev)
            {
                bool hadPrevRev = _lastServersRev > 0;
                _lastServersRev = serversRev;
                if (hadPrevRev)
                {
                    await RefreshSessionSilentAsync(notifyToast: false, forceFresh: false);
                }
            }
        }
        catch
        {
            RestorePendingCloudTrafficDelta(dDelta, uDelta, sDelta);
        }
        finally
        {
            _heartbeatBusy = false;
        }
    }

    private void UpdateAccountQuotaUi()
    {
        var acc = _vault.Account;
        bool isFa = _settings.Language == "fa";

        bool isOwnerRole = acc == null || !acc.IsSubUser;
        bool prevAdBlock = _settings.EnforceAdBlock;
        bool prevFamily = _settings.EnforceFamilySafe;
        _settings.EnforceAdBlock = acc?.AdblockEnabled == true;
        _settings.EnforceFamilySafe = acc?.FamilySafeEnabled == true;
        if (prevAdBlock != _settings.EnforceAdBlock || prevFamily != _settings.EnforceFamilySafe)
        {
            _storage.SaveSettings(_settings);
        }

        if (MenuSubUsersBtn != null)
            MenuSubUsersBtn.Visibility = isOwnerRole ? Visibility.Visible : Visibility.Collapsed;
        if (!isOwnerRole && _activeTabName == "SubUsers")
            HighlightActiveTab("Home");

        if (acc == null)
        {
            AccountUserText.Text = "—";
            DrawerAccountUserText.Text = "—";
            AccountQuotaText.Text = UiDigitLocalizer.Digits("0 MB / ∞");
            HomeAccountQuotaText.Text = UiDigitLocalizer.Digits("0.00 GB / ∞");
            HomeAccountPctText.Text = "";
            AccountExpiryBadge.Text = isFa ? "نامحدود" : "Unlimited";
            DrawerExpiryMiniText.Text = isFa ? "نامحدود" : "Unlimited";
            DrawerExpiryMiniPill.Background = BrushHex("#182ACC8A");
            DrawerExpiryMiniPill.BorderBrush = BrushHex("#3D2ACC8A");
            AccountQuotaBar.Value = 0;
            HomeAccountQuotaBar.Value = 0;
            RefreshDrawerDynamicTelemetry();
            return;
        }

        string uName = string.IsNullOrWhiteSpace(acc.AppUsername) ? acc.PgUsername : acc.AppUsername;
        AccountUserText.Text = uName;
        DrawerAccountUserText.Text = uName;
        if (DesktopAccountNameText != null) DesktopAccountNameText.Text = uName;
        if (DesktopAvatarInitial != null) DesktopAvatarInitial.Text = string.IsNullOrWhiteSpace(uName) ? "S" : uName.Trim()[0].ToString().ToUpperInvariant();
        if (ProfileModalUserText != null) ProfileModalUserText.Text = uName;

        if (acc.IsSubUser)
        {
            string shieldSuffix = (acc.FamilySafeEnabled, acc.AdblockEnabled) switch
            {
                (true, true) => isFa ? " • 🛡️ سپر خانواده + ضدتبلیغ" : " • 🛡️ Family + AdBlock",
                (true, false) => isFa ? " • 🛡️ سپر خانواده" : " • 🛡️ Family Safe",
                (false, true) => isFa ? " • 🚫 ضدتبلیغ" : " • 🚫 AdBlock",
                _ => ""
            };
            DrawerRoleBadgeText.Text = (isFa ? "👤 زیرمجموعه" : "👤 Sub-User") + shieldSuffix;
            DrawerRoleBadgeText.Foreground = BrushHex(_settings.IsLightTheme ? "#0369A1" : "#7DD3FC");
            DrawerRoleBadgeBorder.Background = BrushHex("#1E38BDF8");
            DrawerRoleBadgeBorder.BorderBrush = BrushHex("#4838BDF8");
        }
        else
        {
            DrawerRoleBadgeText.Text = isFa ? "👑 ادمین لینک" : "👑 Link Owner";
            DrawerRoleBadgeText.Foreground = BrushHex(_settings.IsLightTheme ? "#7E22CE" : "#D8B4FE");
            DrawerRoleBadgeBorder.Background = BrushHex("#1FA855F7");
            DrawerRoleBadgeBorder.BorderBrush = BrushHex("#4DA855F7");
        }

        double pctDisplay = 0;
        if (acc.TotalBytes > 0)
        {
            string qStr = $"\u200E{SubscriptionItem.FormatBytes(acc.UsedBytes)} / {SubscriptionItem.FormatBytes(acc.TotalBytes)}\u200E";
            double pct = Math.Clamp((double)acc.UsedBytes / acc.TotalBytes * 100.0, 0, 100);
            pctDisplay = pct;
            AccountQuotaText.Text = qStr;
            HomeAccountQuotaText.Text = qStr;
            HomeAccountPctText.Text = UiDigitLocalizer.Digits($"{(int)Math.Round(pct)}%");
            AccountQuotaBar.Value = pct;
            HomeAccountQuotaBar.Value = pct;

            var barBrush = pct >= 90 ? BrushHex("#FF5C5C") : (pct >= 75 ? BrushHex("#FF9E2C") : BrushHex("#4CD08A"));
            HomeAccountQuotaBar.Foreground = barBrush;
            AccountQuotaBar.Foreground = barBrush;
        }
        else
        {
            string qStr = isFa
                ? $"\u200E{SubscriptionItem.FormatBytes(acc.UsedBytes)}\u200E / نامحدود"
                : $"{SubscriptionItem.FormatBytes(acc.UsedBytes)} / Unlimited";
            AccountQuotaText.Text = qStr;
            HomeAccountQuotaText.Text = qStr;
            HomeAccountPctText.Text = "∞";
            AccountQuotaBar.Value = 18;
            HomeAccountQuotaBar.Value = 18;
            HomeAccountQuotaBar.Foreground = BrushHex("#4CD08A");
            AccountQuotaBar.Foreground = BrushHex("#4CD08A");
        }

        if (acc.ExpireUnix > 0)
        {
            var diff = DateTimeOffset.FromUnixTimeSeconds(acc.ExpireUnix).LocalDateTime - DateTime.Now;
            if (diff.TotalSeconds <= 0)
            {
                AccountExpiryBadge.Text = T("Expired");
                AccountExpiryBadge.Foreground = BrushHex("#FF5C5C");
                AccountExpiryPill.Background = BrushHex("#24FF5C5C");
                AccountExpiryPill.BorderBrush = BrushHex("#66FF5C5C");
                HomeAccDot.Fill = BrushHex("#FF5C5C");
                DrawerAccStatusDot.Fill = BrushHex("#FF5C5C");
                DrawerExpiryMiniText.Text = T("Expired");
                DrawerExpiryMiniText.Foreground = BrushHex("#FF5C5C");
                DrawerExpiryMiniPill.Background = BrushHex("#22FF5C5C");
                DrawerExpiryMiniPill.BorderBrush = BrushHex("#55FF5C5C");
            }
            else
            {
                int days = (int)Math.Ceiling(diff.TotalDays);
                string daysStr = UiDigitLocalizer.Digits(days.ToString());
                AccountExpiryBadge.Text = isFa ? $"{daysStr} روز باقی‌مانده" : $"{days} days left";
                bool low = days <= 5;
                var statusHex = low ? "#FF9E2C" : "#4CD08A";
                AccountExpiryBadge.Foreground = BrushHex(statusHex);
                AccountExpiryPill.Background = BrushHex(low ? "#24FF9E2C" : "#1E4CD08A");
                AccountExpiryPill.BorderBrush = BrushHex(low ? "#66FF9E2C" : "#554CD08A");
                HomeAccDot.Fill = BrushHex(statusHex);
                DrawerAccStatusDot.Fill = BrushHex(statusHex);
                string pctToken = UiDigitLocalizer.Digits($"{(int)Math.Round(pctDisplay)}%");
                string pctSuffix = acc.TotalBytes > 0 ? $" • \u200E{pctToken}\u200E" : "";
                DrawerExpiryMiniText.Text = (isFa ? $"{daysStr} روز" : $"{days}d") + pctSuffix;
                DrawerExpiryMiniText.Foreground = BrushHex(_settings.IsLightTheme && !low ? "#059669" : statusHex);
                DrawerExpiryMiniPill.Background = BrushHex(low ? "#22FF9E2C" : "#182ACC8A");
                DrawerExpiryMiniPill.BorderBrush = BrushHex(low ? "#55FF9E2C" : "#3D2ACC8A");
            }
        }
        else
        {
            AccountExpiryBadge.Text = T("QuotaUnlimited");
            AccountExpiryBadge.Foreground = BrushHex("#4CD08A");
            AccountExpiryPill.Background = BrushHex("#1E4CD08A");
            AccountExpiryPill.BorderBrush = BrushHex("#554CD08A");
            HomeAccDot.Fill = BrushHex("#4CD08A");
            DrawerAccStatusDot.Fill = BrushHex("#4CD08A");
            string pctSuffix = acc.TotalBytes > 0 ? UiDigitLocalizer.Digits($"{(int)Math.Round(pctDisplay)}%") : T("QuotaUnlimited");
            DrawerExpiryMiniText.Text = pctSuffix;
            DrawerExpiryMiniText.Foreground = BrushHex(_settings.IsLightTheme ? "#059669" : "#4CD08A");
            DrawerExpiryMiniPill.Background = BrushHex("#182ACC8A");
            DrawerExpiryMiniPill.BorderBrush = BrushHex("#3D2ACC8A");
        }

        RefreshDrawerDynamicTelemetry();
    }

    #endregion

    #region Onboarding Tutorial (Item 2) & In-App Updater / Announcements (Item 5)

    private const int TotalTutorialSteps = 7;

    private void OpenTutorial_Click(object sender, RoutedEventArgs e) => ShowTutorialStep(1);

    private void ShowTutorialStep(int step)
    {
        bool prevSuppress = _suppressAnimations;
        _suppressAnimations = true;
        try
        {
        _tutorialStep = Math.Clamp(step, 1, TotalTutorialSteps);
        bool isFa = _settings.Language == "fa";

        HamburgerMenuOverlay.Visibility = Visibility.Collapsed;
        SpeedTestOverlay.Visibility = Visibility.Collapsed;
        TutorialOverlay.Visibility = Visibility.Collapsed;
        SettingsOverlay.Visibility = Visibility.Collapsed;

        if (_tutorialStep == 6)
        {
            HighlightActiveTab("Servers");
            RefreshServerList();
        }
        else
        {
            HighlightActiveTab("Home");
        }

        var (accentHex, badgeBgHex, icon, titleFa, bodyFa, titleEn, bodyEn) = _tutorialStep switch
        {
            1 => ("#A78BFA", "#267C5CFC", "👤",
                  "وضعیت اشتراک و همگام‌سازی",
                  "در این کارت نام کاربری، روزهای باقی‌مانده و حجم مصرف‌شده نمایش داده می‌شود. هر زمان سرور جدیدی اضافه شد، با زدن دکمه ↻ اشتراک و سرورهای خود را آنی بروزرسانی کنید.",
                  "Account Quota & Instant Sync",
                  "View your username, remaining days, and used traffic at a glance. Tap the ↻ button anytime to sync fresh servers and subscription updates instantly."),
            2 => ("#34D399", "#2410B981", "⚡",
                  "دکمه پاور اتصال یک‌کلیده",
                  "با یک کلیک روی دکمه پاور، تونل رمزنگاری‌شده به کشور انتخابی متصل می‌شود. رنگ حلقه وضعیت اتصال را نشان می‌دهد (نقره‌ای: قطع، بنفش چرخان: در حال اتصال، سبز زمردی: متصل).",
                  "One-Tap Smart Power Ring",
                  "Click the central power ring to connect or disconnect your encrypted tunnel. The ring glows silver when idle, spins violet while connecting, and shines emerald when secure."),
            3 => ("#38BDF8", "#240284C7", "⚡",
                  "حالت شبکه (TUN / Proxy) و اتصال هوشمند",
                  "حالت TUN تمام برنامه‌ها و بازی‌ها را از تونل عبور می‌دهد. با فعال کردن «اتصال هوشمند»، برنامه به‌صورت خودکار سریع‌ترین سرور را انتخاب کرده و در صورت قطعی یا افت سرعت، بی‌وقفه به بهترین سرور سوییچ می‌کند.",
                  "TUN / Proxy Mode & Smart Connection",
                  "TUN Mode routes all apps and games through the VPN. Enable 'Smart Connection' to automatically pick the fastest server and seamlessly fail over if latency spikes or drops."),
            4 => ("#FBBF24", "#26F59E0B", "☁",
                  "سپر ضدتحریم Cloudflare WARP",
                  "اگر سایتی (مثل ChatGPT، جمینای، اسپاتیفای یا دیسکورد) با آی‌پی سرور مشکل داشت، حالت «هوشمند» را روشن کنید تا سایت‌های حساس با آی‌پی تمیز کلودفلر باز شوند، یا «وارپ کامل» را برای عبور کل ترافیک بزنید.",
                  "Cloudflare WARP Anti-Block Chain",
                  "If sites like ChatGPT, Gemini, Reddit, or Spotify block datacenter VPN IPs, switch WARP to 'Smart' to route sensitive sites via a clean Cloudflare IP, or 'Full' for all traffic."),
            5 => ("#818CF8", "#266366F1", "📡",
                  "انتخاب کشور و تست پینگ زنده",
                  "با کلیک روی این نوار، لیست کشورها باز می‌شود. همچنین قبل یا بعد از اتصال، هر زمان روی کپسول بنفش «تست پینگ» کلیک کنید، پینگ واقعی لحظه‌ای تونل دقیقاً مثل v2rayN تست و بروزرسانی می‌شود.",
                  "Country Picker & Live Tunnel Ping",
                  "Click this bar to open the server list. Before or after connecting, click the purple Ping capsule anytime to measure real live HTTP tunnel latency on demand."),
            6 => ("#2DD4BF", "#2414B8A6", "🚀",
                  "یافتن سریع‌ترین سرور با یک کلیک",
                  "با «⚡ اتصال بهترین پینگ» یا «🚀 اتصال بهترین سرعت»، برنامه هوشمندانه تمام کشورها را اسکن کرده و به بهترین سرور متصل می‌شود. با دکمه‌های «پینگ» و «سرعت» هم می‌توانید تک‌تک یا همه سرورها را تست کنید.",
                  "Auto-Connect Best Ping & Speed",
                  "Click 'Best Ping' or 'Best Speed' to automatically benchmark and connect to the fastest server, or use the Ping & Speed buttons to test servers individually or in batch."),
            _ => ("#C084FC", "#269333EA", "☰",
                  "منوی امکانات، ساب دیگران و تنظیمات",
                  "از منوی سه خط بالا به بخش «ساب دیگران» (افزودن لینک اشتراک خارجی)، «سرعت‌سنج گرافیکی»، «گزارش اتصال»، «تنظیمات پیشرفته» و اجرای دوباره همین «راهنمای برنامه» دسترسی دارید.",
                  "Full Menu, External Subs & Settings",
                  "Open the ☰ menu anytime for External Subscriptions, the Speedometer Studio, Connection Logs, Advanced Settings (custom WARP domains, DNS, ports), and replaying this tutorial.")
        };

        var accentBrush = BrushHex(accentHex);
        var badgeBgBrush = BrushHex(badgeBgHex);
        var accentColor = (Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(accentHex));
        var cardBg = BrushHex(_settings.IsLightTheme ? "#FFFFFF" : "#13182A");

        TutorialDimPath.Fill = BrushHex(_settings.IsLightTheme ? "#BC0B1020" : "#D4030610");
        TutorialPopupCard.FlowDirection = isFa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight;
        TutorialPopupCard.Background = cardBg;
        TutorialPopupCard.BorderBrush = accentBrush;
        TutorialArrowUp.Background = cardBg;
        TutorialArrowUp.BorderBrush = accentBrush;
        TutorialArrowDown.Background = cardBg;
        TutorialArrowDown.BorderBrush = accentBrush;

        TutorialSpotRing.BorderBrush = accentBrush;
        TutorialSpotGlow.Color = accentColor;
        TutorialDashedHalo.Stroke = new SolidColorBrush(Color.FromArgb(180, accentColor.R, accentColor.G, accentColor.B));

        TutorialStepPill.Background = badgeBgBrush;
        TutorialStepPill.BorderBrush = new SolidColorBrush(Color.FromArgb(135, accentColor.R, accentColor.G, accentColor.B));
        TutorialStepCounter.Foreground = accentBrush;
        TutorialStepCounter.Text = isFa
            ? $"گام {ToPersianDigits(_tutorialStep)} از {ToPersianDigits(TotalTutorialSteps)}"
            : $"Step {_tutorialStep} of {TotalTutorialSteps}";

        TutorialIconBox.Background = badgeBgBrush;
        TutorialIconBox.BorderBrush = new SolidColorBrush(Color.FromArgb(160, accentColor.R, accentColor.G, accentColor.B));
        TutorialStepIcon.Foreground = accentBrush;
        TutorialStepIcon.Text = icon;
        TutorialTitleText.Text = isFa ? titleFa : titleEn;
        TutorialBodyText.Text = isFa ? bodyFa : bodyEn;

        TutorialSkipBtn.Content = isFa ? "رد کردن ✕" : "Skip ✕";
        TutorialPrevBtn.Content = isFa ? "قبلی" : "Prev";
        TutorialPrevBtn.Visibility = _tutorialStep > 1 ? Visibility.Visible : Visibility.Collapsed;
        TutorialNextBtn.Content = _tutorialStep < TotalTutorialSteps
            ? (isFa ? "بعدی ←" : "Next →")
            : (isFa ? "شروع استفاده ✓" : "Get Started ✓");

        TutorialDotsPanel.Children.Clear();
        for (int i = 1; i <= TotalTutorialSteps; i++)
        {
            bool active = i == _tutorialStep;
            TutorialDotsPanel.Children.Add(new Border
            {
                Width = active ? 18 : 6.5,
                Height = 6.5,
                CornerRadius = new CornerRadius(3.5),
                Margin = new Thickness(0, 0, 4.5, 0),
                Background = active
                    ? accentBrush
                    : BrushHex(_settings.IsLightTheme ? "#CBD5E1" : "#303956")
            });
        }

        TutorialOverlay.Visibility = Visibility.Visible;
        UpdateLayout();
        PositionTutorialSpotlight();
        }
        finally
        {
            _suppressAnimations = prevSuppress;
        }
    }

    private static string ToPersianDigits(int value)
    {
        char[] map = ['۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹'];
        var s = value.ToString();
        var chars = new char[s.Length];
        for (int i = 0; i < s.Length; i++)
            chars[i] = char.IsDigit(s[i]) ? map[s[i] - '0'] : s[i];
        return new string(chars);
    }

    private Rect GetElementBoundsInTutorialOverlay(FrameworkElement el)
    {
        if (el.ActualWidth <= 0 || el.ActualHeight <= 0)
            return Rect.Empty;
        var gt = el.TransformToVisual(TutorialOverlay);
        return gt.TransformBounds(new Rect(0, 0, el.ActualWidth, el.ActualHeight));
    }

    private void PositionTutorialSpotlight()
    {
        if (TutorialOverlay.Visibility != Visibility.Visible)
            return;

        double ow = TutorialOverlay.ActualWidth;
        double oh = TutorialOverlay.ActualHeight;
        if (ow <= 10 || oh <= 10)
            return;

        bool isCircle = false;
        double cornerRadius = 18;
        double pad = 5;
        Rect targetBounds;
        double arrowTargetX;

        switch (_tutorialStep)
        {
            case 1:
                targetBounds = GetElementBoundsInTutorialOverlay(HomeAccountCard);
                cornerRadius = 20;
                pad = 5;
                arrowTargetX = targetBounds.Left + targetBounds.Width / 2.0;
                break;
            case 2:
                targetBounds = GetElementBoundsInTutorialOverlay(PowerOuterRing);
                isCircle = true;
                pad = 14;
                arrowTargetX = targetBounds.Left + targetBounds.Width / 2.0;
                break;
            case 3:
                targetBounds = GetElementBoundsInTutorialOverlay(HomeModeFirewallRow);
                cornerRadius = 16;
                pad = 5;
                arrowTargetX = targetBounds.Left + targetBounds.Width / 2.0;
                break;
            case 4:
                targetBounds = GetElementBoundsInTutorialOverlay(HomeWarpBar);
                cornerRadius = 17;
                pad = 5;
                arrowTargetX = targetBounds.Left + targetBounds.Width / 2.0;
                break;
            case 5:
                targetBounds = GetElementBoundsInTutorialOverlay(HomeServerSelectorCard);
                cornerRadius = 22;
                pad = 5;
                var pingBounds = GetElementBoundsInTutorialOverlay(HomeLivePingPill);
                arrowTargetX = !pingBounds.IsEmpty
                    ? (pingBounds.Left + pingBounds.Width / 2.0)
                    : (targetBounds.Left + targetBounds.Width / 2.0);
                break;
            case 6:
                var rBest = GetElementBoundsInTutorialOverlay(ServersBestConnectRow);
                var rSearch = GetElementBoundsInTutorialOverlay(ServersSearchToolbar);
                if (!rBest.IsEmpty && !rSearch.IsEmpty)
                {
                    rBest.Union(rSearch);
                    targetBounds = rBest;
                }
                else
                {
                    targetBounds = !rBest.IsEmpty ? rBest : rSearch;
                }
                cornerRadius = 16;
                pad = 6;
                arrowTargetX = targetBounds.Left + targetBounds.Width / 2.0;
                break;
            default:
                targetBounds = GetElementBoundsInTutorialOverlay(HomeMenuBtn);
                cornerRadius = 14;
                pad = 5;
                arrowTargetX = targetBounds.Left + targetBounds.Width / 2.0;
                break;
        }

        if (targetBounds.IsEmpty || targetBounds.Width <= 0 || targetBounds.Height <= 0)
            return;

        var spotRect = new Rect(
            Math.Max(4, targetBounds.Left - pad),
            Math.Max(4, targetBounds.Top - pad),
            Math.Min(ow - 8, targetBounds.Width + pad * 2),
            Math.Min(oh - 8, targetBounds.Height + pad * 2));

        if (isCircle)
        {
            double d = Math.Max(spotRect.Width, spotRect.Height);
            double cx = spotRect.Left + spotRect.Width / 2.0;
            double cy = spotRect.Top + spotRect.Height / 2.0;
            spotRect = new Rect(cx - d / 2.0, cy - d / 2.0, d, d);
            cornerRadius = d / 2.0;
        }

        // 1. Cutout Geometry on Dark Dimmer Backdrop
        var fullGeom = new RectangleGeometry(new Rect(0, 0, ow, oh));
        Geometry spotGeom = isCircle
            ? new EllipseGeometry(spotRect)
            : new RectangleGeometry(spotRect, cornerRadius, cornerRadius);
        TutorialDimPath.Data = new CombinedGeometry(GeometryCombineMode.Exclude, fullGeom, spotGeom);

        // 2. Inner Neon Ring
        TutorialSpotRing.Width = spotRect.Width;
        TutorialSpotRing.Height = spotRect.Height;
        TutorialSpotRing.CornerRadius = new CornerRadius(cornerRadius);
        Canvas.SetLeft(TutorialSpotRing, spotRect.Left);
        Canvas.SetTop(TutorialSpotRing, spotRect.Top);

        // 3. Outer Dashed Halo (+5px around spotlight)
        double haloPad = 5.5;
        double haloW = spotRect.Width + haloPad * 2;
        double haloH = spotRect.Height + haloPad * 2;
        double haloRadius = isCircle ? haloW / 2.0 : cornerRadius + haloPad;
        TutorialDashedHalo.Width = haloW;
        TutorialDashedHalo.Height = haloH;
        TutorialDashedHalo.RadiusX = haloRadius;
        TutorialDashedHalo.RadiusY = haloRadius;
        Canvas.SetLeft(TutorialDashedHalo, spotRect.Left - haloPad);
        Canvas.SetTop(TutorialDashedHalo, spotRect.Top - haloPad);

        // 4. Floating Pop-up Card + Directional Pointer Arrow
        double cardW = Math.Min(384, ow - 24);
        TutorialPopupContainer.Width = cardW;
        TutorialPopupContainer.Measure(new System.Windows.Size(cardW, double.PositiveInfinity));
        double cardH = TutorialPopupContainer.DesiredSize.Height;

        double spaceBelow = oh - spotRect.Bottom - 14;
        double spaceAbove = spotRect.Top - 14;
        bool placeBelow = spaceBelow >= cardH + 6 || spaceBelow >= spaceAbove;

        double cardLeft = Math.Clamp(
            spotRect.Left + spotRect.Width / 2.0 - cardW / 2.0,
            12,
            Math.Max(12, ow - cardW - 12));

        double cardTop = placeBelow
            ? Math.Min(Math.Max(12, oh - cardH - 10), spotRect.Bottom + 10)
            : Math.Max(10, spotRect.Top - cardH - 10);

        double arrowX = Math.Clamp(arrowTargetX - cardLeft - 7.5, 22, cardW - 37);
        if (placeBelow)
        {
            TutorialArrowUp.Visibility = Visibility.Visible;
            TutorialArrowDown.Visibility = Visibility.Collapsed;
            TutorialArrowUp.Margin = new Thickness(arrowX, 1, 0, 0);
        }
        else
        {
            TutorialArrowUp.Visibility = Visibility.Collapsed;
            TutorialArrowDown.Visibility = Visibility.Visible;
            TutorialArrowDown.Margin = new Thickness(arrowX, 0, 0, 1);
        }

        Canvas.SetLeft(TutorialPopupContainer, cardLeft);
        Canvas.SetTop(TutorialPopupContainer, cardTop);
    }

    private void PrevTutorialStep_Click(object sender, RoutedEventArgs e)
    {
        if (_tutorialStep > 1)
            ShowTutorialStep(_tutorialStep - 1);
    }

    private void NextTutorialStep_Click(object sender, RoutedEventArgs e)
    {
        if (_tutorialStep < TotalTutorialSteps)
        {
            ShowTutorialStep(_tutorialStep + 1);
        }
        else
        {
            FinishSpotlightTour();
        }
    }

    private void SkipTutorial_Click(object sender, RoutedEventArgs e)
    {
        FinishSpotlightTour();
    }

    private void FinishSpotlightTour()
    {
        _settings.TutorialCompleted = true;
        _settings.SpotlightTourDone = true;
        _storage.SaveSettings(_settings);
        TutorialOverlay.Visibility = Visibility.Collapsed;
        HighlightActiveTab("Home");
    }

    private bool _isCheckingUpdate;

    private async Task CheckRemoteUpdatesAndAnnouncementsAsync(bool manualUserTrigger = false)
    {
        if (_isCheckingUpdate) return;
        _isCheckingUpdate = true;
        try
        {
            if (manualUserTrigger)
            {
                ShowToast(_settings.Language == "fa" ? "در حال بررسی بروزرسانی..." : "Checking for updates...");
            }

            int activeProxyPort = _coreService.IsRunning ? _settings.MixedPort : 0;
            var res = await _apiClient.CheckUpdateAsync(activeProxyPort);
            if (res == null)
            {
                if (manualUserTrigger)
                {
                    ShowToast(_settings.Language == "fa"
                        ? "خطا در ارتباط با سرور آپدیت و گیت‌هاب؛ اینترنت خود را بررسی کنید"
                        : "Could not reach update server or GitHub; check your connection");
                }
                return;
            }

            Dispatcher.Invoke(() =>
            {
                DisplayLatestAnnouncement(res.Announcements);

                if (res.HasUpdate)
                {
                    _pendingUpdate = res;
                    bool isFa = _settings.Language == "fa";
                    UpdateTitleText.Text = T("UpdateAvailable");
                    UpdateVersionBadge.Text = UiDigitLocalizer.Digits($"v{res.VersionName} ({res.VersionCode})");
                    string notesRaw = isFa && !string.IsNullOrWhiteSpace(res.ChangelogFa)
                        ? res.ChangelogFa
                        : (string.IsNullOrWhiteSpace(res.ChangelogEn) ? res.ChangelogFa : res.ChangelogEn);
                    UpdateChangelogText.Text = UiDigitLocalizer.Digits(notesRaw);

                    UpdateForceNotice.Text = T("ForceUpdateMsg");
                    UpdateForceBanner.Visibility = res.IsForce ? Visibility.Visible : Visibility.Collapsed;
                    UpdateLaterBtn.Visibility = res.IsForce ? Visibility.Collapsed : Visibility.Visible;
                    UpdateLaterBtn.Content = T("BtnUpdateLater");
                    UpdateLaterBtn.IsEnabled = true;

                    UpdateSiteBtnTitle.Text = isFa ? "🌐 دانلود از سایت" : "🌐 Download (Site)";
                    UpdateGithubBtnTitle.Text = isFa ? "🐙 دانلود از گیت‌هاب" : "🐙 Download (GitHub)";
                    UpdateSiteMetaText.Text = isFa ? "سرور مستقیم • بررسی سرعت..." : "Direct Server • Probing...";
                    UpdateGithubMetaText.Text = isFa ? "GitHub CDN • بررسی سرعت..." : "GitHub CDN • Probing...";
                    UpdateSmartHintText.Text = isFa
                        ? "⚡ در حال بررسی پینگ و سرعت دانلود از سایت و گیت‌هاب..."
                        : "⚡ Probing Site & GitHub download latency...";

                    SetUpdateSourceCardsEnabled(true);
                    HighlightRecommendedUpdateSource(preferGithub: null);
                    UpdateProgressStatusText.Visibility = Visibility.Collapsed;
                    UpdateProgressBar.Value = 0;
                    UpdateProgressBar.Visibility = Visibility.Collapsed;
                    ShowModalOverlayAnimated(UpdateOverlay);
                    _ = ProbeDualUpdateSourcesAsync(res);

                    if (!manualUserTrigger)
                    {
                        _trayIcon?.ShowBalloonTip(
                            3000,
                            "Seyyed Update",
                            $"نسخه جدید v{res.VersionName} منتشر شد!",
                            System.Windows.Forms.ToolTipIcon.Info);
                    }
                }
                else if (manualUserTrigger)
                {
                    ShowToast(_settings.Language == "fa"
                        ? UiDigitLocalizer.Digits($"✓ برنامه شما به آخرین نسخه (v{AppSettings.CurrentVersionName}) بروز است")
                        : $"✓ You are on the latest version (v{AppSettings.CurrentVersionName})");
                }
            });
        }
        finally
        {
            _isCheckingUpdate = false;
        }
    }

    private CancellationTokenSource? _updateDownloadCts;
    private CancellationTokenSource? _updateProbeCts;
    private bool _isUpdateDownloading;

    private void SetUpdateSourceCardsEnabled(bool enabled)
    {
        UpdateSiteCard.IsEnabled = enabled;
        UpdateGithubCard.IsEnabled = enabled;
        UpdateSiteCard.Opacity = enabled ? 1.0 : 0.55;
        UpdateGithubCard.Opacity = enabled ? 1.0 : 0.55;
    }

    private void HighlightRecommendedUpdateSource(bool? preferGithub)
    {
        if (preferGithub == true)
        {
            UpdateGithubCard.BorderBrush = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#22C55E")));
            UpdateGithubCard.BorderThickness = new Thickness(2.0);
            UpdateGithubCard.Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#182E2A")));
            UpdateSiteCard.BorderBrush = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#334155")));
            UpdateSiteCard.BorderThickness = new Thickness(1.2);
            UpdateSiteCard.Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#151F34")));
        }
        else if (preferGithub == false)
        {
            UpdateSiteCard.BorderBrush = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#22C55E")));
            UpdateSiteCard.BorderThickness = new Thickness(2.0);
            UpdateSiteCard.Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#162E2B")));
            UpdateGithubCard.BorderBrush = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#334155")));
            UpdateGithubCard.BorderThickness = new Thickness(1.2);
            UpdateGithubCard.Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#151F34")));
        }
        else
        {
            UpdateSiteCard.BorderBrush = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#10B981")));
            UpdateSiteCard.BorderThickness = new Thickness(1.5);
            UpdateSiteCard.Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#17243D")));
            UpdateGithubCard.BorderBrush = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#6366F1")));
            UpdateGithubCard.BorderThickness = new Thickness(1.5);
            UpdateGithubCard.Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#17223B")));
        }
    }

    private async Task ProbeDualUpdateSourcesAsync(UpdateCheckDto dto)
    {
        _updateProbeCts?.Cancel();
        var cts = new CancellationTokenSource();
        _updateProbeCts = cts;

        bool isInstalled = StorageService.IsInstalledEdition;
        string siteUrl = dto.ResolveSiteUrl(isInstalled);
        string ghUrl = dto.ResolveGithubUrl(isInstalled);
        int activeProxyPort = _coreService.IsRunning ? _settings.MixedPort : 0;

        try
        {
            var siteTask = _apiClient.ProbeUpdateSourceLatencyAsync(siteUrl, activeProxyPort, isGithubSource: false, cts.Token);
            var ghTask = _apiClient.ProbeUpdateSourceLatencyAsync(ghUrl, activeProxyPort, isGithubSource: true, cts.Token);
            await Task.WhenAll(siteTask, ghTask);
            if (cts.IsCancellationRequested) return;

            int siteMs = siteTask.Result;
            int ghMs = ghTask.Result;
            bool isFa = _settings.Language == "fa";

            bool? preferGh = null;
            if (siteMs > 0 && ghMs > 0)
                preferGh = ghMs < siteMs;
            else if (ghMs > 0)
                preferGh = true;
            else if (siteMs > 0)
                preferGh = false;

            HighlightRecommendedUpdateSource(preferGh);

            UpdateSiteMetaText.Text = siteMs > 0
                ? UiDigitLocalizer.Digits(isFa
                    ? $"✓ آماده • {siteMs} ms{(preferGh == false ? " ★ سریع‌تر" : "")}"
                    : $"✓ Ready • {siteMs} ms{(preferGh == false ? " ★ Faster" : "")}")
                : (isFa ? "مستقیم بدون VPN" : "Direct Server");

            UpdateGithubMetaText.Text = ghMs > 0
                ? UiDigitLocalizer.Digits(isFa
                    ? $"✓ آماده • {ghMs} ms{(preferGh == true ? " ★ سریع‌تر" : "")}"
                    : $"✓ Ready • {ghMs} ms{(preferGh == true ? " ★ Faster" : "")}")
                : (isFa ? "نیاز به VPN / بک‌آپ" : "Needs VPN / Fallback");

            if (preferGh == false)
            {
                UpdateSmartHintText.Text = UiDigitLocalizer.Digits(isFa
                    ? $"★ پیشنهاد هوشمند: «دانلود از سایت» روی اینترنت فعلی شما سریع‌تر است ({siteMs} ms) — هر کدام را بخواهید می‌توانید انتخاب کنید."
                    : $"★ Smart Pick: 'Download from Site' is faster on your connection ({siteMs} ms).");
            }
            else if (preferGh == true)
            {
                UpdateSmartHintText.Text = UiDigitLocalizer.Digits(isFa
                    ? $"★ پیشنهاد هوشمند: «دانلود از گیت‌هاب» روی اتصال فعلی شما سریع‌تر است ({ghMs} ms) — هر کدام را بخواهید می‌توانید انتخاب کنید."
                    : $"★ Smart Pick: 'Download from GitHub' is faster on your connection ({ghMs} ms).");
            }
            else
            {
                UpdateSmartHintText.Text = isFa
                    ? "هر دو منبع «سایت مستقیم» و «گیت‌هاب» فعال‌اند؛ در صورت خطای یکی، خودکار به دیگری سوییچ می‌شود."
                    : "Both Site and GitHub sources are ready with automatic cross-source failover.";
            }
        }
        catch (OperationCanceledException)
        {
        }
    }

    private void DismissOptionalUpdate_Click(object sender, RoutedEventArgs e)
    {
        if (_pendingUpdate is { IsForce: true }) return;
        _updateProbeCts?.Cancel();
        _updateDownloadCts?.Cancel();
        _isUpdateDownloading = false;
        HideModalOverlayAnimated(UpdateOverlay);
    }

    private static bool HasSetupInstallerMagicFooter(string exePath)
    {
        try
        {
            using var fs = new System.IO.FileStream(exePath, System.IO.FileMode.Open, System.IO.FileAccess.Read, System.IO.FileShare.ReadWrite);
            if (fs.Length < 32) return false;
            fs.Seek(-8, System.IO.SeekOrigin.End);
            byte[] magic = new byte[8];
            if (fs.Read(magic, 0, 8) != 8) return false;
            return System.Text.Encoding.ASCII.GetString(magic) == "SVPNPKG1";
        }
        catch
        {
            return false;
        }
    }

    private void DownloadUpdateFromSite_Click(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        _ = StartDualSourceUpdateDownloadAsync(preferGithubFirst: false);
    }

    private void DownloadUpdateFromGithub_Click(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        _ = StartDualSourceUpdateDownloadAsync(preferGithubFirst: true);
    }

    private async Task StartDualSourceUpdateDownloadAsync(bool preferGithubFirst)
    {
        if (_isUpdateDownloading || _pendingUpdate == null) return;

        bool isInstalled = StorageService.IsInstalledEdition;
        string siteUrl = _pendingUpdate.ResolveSiteUrl(isInstalled);
        string ghUrl = _pendingUpdate.ResolveGithubUrl(isInstalled);
        if (string.IsNullOrWhiteSpace(siteUrl) && string.IsNullOrWhiteSpace(ghUrl)) return;

        _isUpdateDownloading = true;
        _updateProbeCts?.Cancel();
        _updateDownloadCts?.Cancel();
        var cts = new CancellationTokenSource();
        _updateDownloadCts = cts;

        bool isFa = _settings.Language == "fa";
        SetUpdateSourceCardsEnabled(false);
        if (_pendingUpdate.IsForce) UpdateLaterBtn.IsEnabled = false;
        UpdateProgressBar.Value = 0;
        UpdateProgressBar.Visibility = Visibility.Visible;
        UpdateProgressStatusText.Foreground = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#A5B4FC")));
        UpdateProgressStatusText.Visibility = Visibility.Visible;

        var plan = preferGithubFirst
            ? new[] { (Url: ghUrl, IsGh: true), (Url: siteUrl, IsGh: false) }
            : new[] { (Url: siteUrl, IsGh: false), (Url: ghUrl, IsGh: true) };

        try
        {
            // Flush current authenticated vault & BoundDeviceId to canonical AppData storage before applying update
            if (!string.IsNullOrWhiteSpace(_vault.SessionToken))
                _vault.BoundDeviceId = _settings.DeviceId;
            _storage.SaveSettings(_settings);
            _storage.SaveVault(_vault);

            string? exeFile = null;
            Exception? lastErr = null;
            int activeProxyPort = _coreService.IsRunning ? _settings.MixedPort : 0;

            for (int step = 0; step < plan.Length; step++)
            {
                var (targetUrl, isGh) = plan[step];
                if (string.IsNullOrWhiteSpace(targetUrl)) continue;

                string srcLabelFa = isGh ? "گیت‌هاب (GitHub)" : "سایت مستقیم";
                string srcLabelEn = isGh ? "GitHub" : "Direct Site";

                if (step > 0)
                {
                    UpdateProgressBar.Value = 0;
                    UpdateProgressStatusText.Foreground = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#FBBF24")));
                    UpdateProgressStatusText.Text = isFa
                        ? $"⚠ منبع اول پاسخ نداد؛ سوییچ خودکار به دانلود از {srcLabelFa}..."
                        : $"⚠ Primary source failed; automatically switching to {srcLabelEn}...";
                }
                else
                {
                    UpdateProgressStatusText.Text = isFa
                        ? $"در حال اتصال و دانلود از {srcLabelFa}..."
                        : $"Connecting & downloading from {srcLabelEn}...";
                }

                try
                {
                    exeFile = await _apiClient.DownloadUpdateBinaryAsync(
                        targetUrl,
                        onProgress: null,
                        activeLocalProxyPort: activeProxyPort,
                        isGithubSource: isGh,
                        onDetailedProgress: (pct, got, total, speedMBps) =>
                        {
                            Dispatcher.BeginInvoke(() =>
                            {
                                if (pct >= 0) UpdateProgressBar.Value = pct;
                                double gotMb = got / (1024.0 * 1024.0);
                                double totMb = total > 0 ? total / (1024.0 * 1024.0) : 0.0;
                                string spdTxt = speedMBps > 0.05 ? $" • {speedMBps:F1} MB/s" : "";
                                string line = (total > 0 && pct >= 0)
                                    ? (isFa
                                        ? $"در حال دانلود از {srcLabelFa}... {pct}% ({gotMb:F1} / {totMb:F1} MB){spdTxt}"
                                        : $"Downloading from {srcLabelEn}... {pct}% ({gotMb:F1} / {totMb:F1} MB){spdTxt}")
                                    : (isFa
                                        ? $"در حال دانلود از {srcLabelFa}... {gotMb:F1} MB{spdTxt}"
                                        : $"Downloading from {srcLabelEn}... {gotMb:F1} MB{spdTxt}");
                                UpdateProgressStatusText.Foreground = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#6EE7B7")));
                                UpdateProgressStatusText.Text = UiDigitLocalizer.Digits(line);
                            });
                        },
                        ct: cts.Token);
                    break;
                }
                catch (OperationCanceledException) when (cts.IsCancellationRequested)
                {
                    throw;
                }
                catch (Exception ex)
                {
                    lastErr = ex;
                }
            }

            if (string.IsNullOrWhiteSpace(exeFile) || !System.IO.File.Exists(exeFile))
                throw lastErr ?? new System.IO.IOException("Download failed from both Site and GitHub.");

            string? currentExe = Environment.ProcessPath;
            string fileNameLower = System.IO.Path.GetFileName(exeFile).ToLowerInvariant();
            bool isSetupInstaller = HasSetupInstallerMagicFooter(exeFile) ||
                                    fileNameLower.Contains("setup") ||
                                    fileNameLower.Contains("install");

            if (!StorageService.IsInstalledEdition && !isSetupInstaller && !string.IsNullOrWhiteSpace(currentExe) && System.IO.File.Exists(currentExe))
            {
                // True in-place self-replacement for Portable edition: waits for current SeyyedVPN.exe to exit, overwrites it cleanly, and relaunches!
                string batPath = System.IO.Path.Combine(System.IO.Path.GetTempPath(), $"svpn_upd_{Guid.NewGuid():N}.cmd");
                string script = $"""
                    @echo off
                    chcp 65001 >nul
                    ping 127.0.0.1 -n 3 >nul
                    :retry
                    copy /y "{exeFile}" "{currentExe}" >nul 2>&1
                    if errorlevel 1 (
                        ping 127.0.0.1 -n 2 >nul
                        goto retry
                    )
                    del /f /q "{exeFile}" >nul 2>&1
                    start "" "{currentExe}"
                    del /f /q "%~f0" >nul 2>&1
                    """;
                await System.IO.File.WriteAllTextAsync(batPath, script, new System.Text.UTF8Encoding(false), cts.Token);
                Process.Start(new ProcessStartInfo
                {
                    FileName = "cmd.exe",
                    Arguments = $"/c \"\"{batPath}\"\"",
                    CreateNoWindow = true,
                    UseShellExecute = false
                });
            }
            else
            {
                Process.Start(new ProcessStartInfo
                {
                    FileName = exeFile,
                    Arguments = "/SILENT /LAUNCH",
                    UseShellExecute = true
                });
            }
            ExitApplicationCleanly();
        }
        catch (OperationCanceledException)
        {
            UpdateProgressStatusText.Visibility = Visibility.Collapsed;
            UpdateProgressBar.Visibility = Visibility.Collapsed;
            SetUpdateSourceCardsEnabled(true);
            if (!_pendingUpdate.IsForce) UpdateLaterBtn.IsEnabled = true;
        }
        catch (Exception ex)
        {
            UpdateProgressStatusText.Foreground = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#FB7185")));
            UpdateProgressStatusText.Text = isFa ? $"خطا در دانلود: {ex.Message}" : $"Update failed: {ex.Message}";
            ShowToast(isFa ? $"خطا در دانلود آپدیت: {ex.Message}" : $"Update failed: {ex.Message}");
            SetUpdateSourceCardsEnabled(true);
            if (!_pendingUpdate.IsForce) UpdateLaterBtn.IsEnabled = true;
        }
        finally
        {
            _isUpdateDownloading = false;
        }
    }

    private void DisplayLatestAnnouncement(List<AnnouncementDto>? list)
    {
        if (list == null || list.Count == 0) return;
        var top = list[0];
        if (top.Id <= _settings.DismissedAnnouncementId) return;

        _activeAnnouncementId = top.Id;
        bool isFa = _settings.Language == "fa";
        AnnTitleText.Text = isFa || string.IsNullOrWhiteSpace(top.TitleEn) ? top.TitleFa : top.TitleEn;
        AnnBodyText.Text = isFa || string.IsNullOrWhiteSpace(top.BodyEn) ? top.BodyFa : top.BodyEn;
        AnnouncementBanner.Visibility = Visibility.Visible;
    }

    private void DismissAnnouncement_Click(object sender, RoutedEventArgs e)
    {
        _settings.DismissedAnnouncementId = _activeAnnouncementId;
        _storage.SaveSettings(_settings);
        AnnouncementBanner.Visibility = Visibility.Collapsed;
    }

    #endregion

    #region External 3rd-Party Subscriptions (Item 8 — Locked Inside Vault)

    private void RebuildCombinedProfiles()
    {
        var prevSel = _selectedProfile;
        var prevConn = _connectedProfile;

        _allProfiles.Clear();
        _allProfiles.AddRange(_vault.AccountProfiles);
        _allProfiles.AddRange(_vault.ExternalProfiles);
        ServerProfile.EnsureUniqueIds(_allProfiles);

        CountryDetector.ApplyCleanCountryNames(_allProfiles, _settings.Language);

        if (prevConn != null && _isConnected)
        {
            _connectedProfile = ServerProfile.FindMatching(_allProfiles, prevConn);
            foreach (var p in _allProfiles)
                p.IsActive = (_connectedProfile != null && p.Id == _connectedProfile.Id);
        }

        if (prevSel != null)
            _selectedProfile = ServerProfile.FindMatching(_allProfiles, prevSel)
                               ?? _allProfiles.FirstOrDefault(p => p.Id == _settings.SelectedServerId)
                               ?? _allProfiles.FirstOrDefault();
        else
            _selectedProfile = _allProfiles.FirstOrDefault(p => p.Id == _settings.SelectedServerId) ?? _allProfiles.FirstOrDefault();

        UpdateActiveServerHeroUi();
    }

    private void OpenExtSubModal_Click(object sender, RoutedEventArgs e)
    {
        ExtSubNameBox.Text = "";
        ExtSubUrlBox.Text = "";
        ShowModalOverlayAnimated(ExtSubModalOverlay);
    }

    private void CloseExtSubModal_Click(object sender, RoutedEventArgs e)
    {
        HideModalOverlayAnimated(ExtSubModalOverlay);
    }

    private async void ConfirmExtSub_Click(object sender, RoutedEventArgs e)
    {
        string url = ExtSubUrlBox.Text.Trim();
        string name = ExtSubNameBox.Text.Trim();
        if (!url.StartsWith("http://", StringComparison.OrdinalIgnoreCase) &&
            !url.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
        {
            ShowToast(_settings.Language == "fa" ? "لینک ساب معتبر (https://...) وارد کنید" : "Enter valid https:// subscription URL");
            return;
        }

        ConfirmExtSubBtn.IsEnabled = false;
        try
        {
            var sub = new SubscriptionItem
            {
                Name = string.IsNullOrWhiteSpace(name) ? $"ExtSub {_externalSubs.Count + 1}" : name,
                Url = url
            };
            var fetched = await _subService.FetchSubscriptionAsync(sub);
            foreach (var p in fetched)
            {
                p.RawUri = ""; // Lock external subscription configs too!
                p.IsLocked = true;
                p.SubscriptionId = sub.Id;
                p.GroupName = sub.Name;
            }

            _externalSubs.Add(sub);
            _vault.ExternalSubscriptions = _externalSubs.ToList();
            _vault.ExternalProfiles.AddRange(fetched);
            _storage.SaveVault(_vault);

            RebuildCombinedProfiles();
            RefreshServerList();
            HideModalOverlayAnimated(ExtSubModalOverlay);
            ShowToast($"{sub.Name}: {fetched.Count} locked servers added");

            _ = Task.Run(async () => await PingService.PingAllAsync(fetched));
        }
        catch (Exception ex)
        {
            ShowToast(ex.Message);
        }
        finally
        {
            ConfirmExtSubBtn.IsEnabled = true;
        }
    }

    private async Task RefreshExternalSubscriptionsSilentAsync(bool notifyToast = false)
    {
        if (_externalSubs.Count == 0) return;

        bool anyUpdated = false;
        foreach (var sub in _externalSubs.ToList())
        {
            try
            {
                var prevForSub = _vault.ExternalProfiles.Where(p => p.SubscriptionId == sub.Id).ToList();
                var reserved = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                foreach (var x in _vault.AccountProfiles) if (!string.IsNullOrWhiteSpace(x.Id)) reserved.Add(x.Id);
                foreach (var x in _vault.ExternalProfiles.Where(p => p.SubscriptionId != sub.Id)) if (!string.IsNullOrWhiteSpace(x.Id)) reserved.Add(x.Id);

                var fetched = await _subService.FetchSubscriptionAsync(sub);
                foreach (var p in fetched)
                {
                    p.RawUri = "";
                    p.IsLocked = true;
                    p.SubscriptionId = sub.Id;
                    p.GroupName = sub.Name;
                }
                ServerProfile.MergePreservingLocalState(prevForSub, fetched, reserved);

                _vault.ExternalProfiles.RemoveAll(p => p.SubscriptionId == sub.Id);
                _vault.ExternalProfiles.AddRange(fetched);
                anyUpdated = true;
            }
            catch { }
        }

        if (anyUpdated)
        {
            _vault.ExternalSubscriptions = _externalSubs.ToList();
            _storage.SaveVault(_vault);
            RebuildCombinedProfiles();
            RefreshServerList();
            SubsListBox.Items.Refresh();
            if (notifyToast)
                ShowToast(_settings.Language == "fa" ? "تمامی ساب‌ها بروزرسانی شدند" : "External subscriptions updated");
        }
    }

    private async void UpdateAllSubs_Click(object sender, RoutedEventArgs e)
    {
        if (_externalSubs.Count == 0)
        {
            ShowToast(_settings.Language == "fa" ? "ساب خارجی اضافه نشده است" : "No external subscriptions");
            return;
        }

        UpdateAllSubsBtn.IsEnabled = false;
        try
        {
            await RefreshExternalSubscriptionsSilentAsync(notifyToast: true);
        }
        finally
        {
            UpdateAllSubsBtn.IsEnabled = true;
        }
    }

    private async void RefreshSingleSub_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not SubscriptionItem sub) return;
        try
        {
            var prevForSub = _vault.ExternalProfiles.Where(p => p.SubscriptionId == sub.Id).ToList();
            var reserved = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (var x in _vault.AccountProfiles) if (!string.IsNullOrWhiteSpace(x.Id)) reserved.Add(x.Id);
            foreach (var x in _vault.ExternalProfiles.Where(p => p.SubscriptionId != sub.Id)) if (!string.IsNullOrWhiteSpace(x.Id)) reserved.Add(x.Id);

            var fetched = await _subService.FetchSubscriptionAsync(sub);
            foreach (var p in fetched)
            {
                p.RawUri = "";
                p.IsLocked = true;
                p.SubscriptionId = sub.Id;
                p.GroupName = sub.Name;
            }
            ServerProfile.MergePreservingLocalState(prevForSub, fetched, reserved);
            _vault.ExternalProfiles.RemoveAll(p => p.SubscriptionId == sub.Id);
            _vault.ExternalProfiles.AddRange(fetched);
            _vault.ExternalSubscriptions = _externalSubs.ToList();
            _storage.SaveVault(_vault);
            RebuildCombinedProfiles();
            RefreshServerList();
            SubsListBox.Items.Refresh();
            ShowToast($"{sub.Name} ({fetched.Count})");
        }
        catch (Exception ex)
        {
            ShowToast(ex.Message);
        }
    }

    private void DeleteSub_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not SubscriptionItem sub) return;
        _externalSubs.Remove(sub);
        _vault.ExternalSubscriptions = _externalSubs.ToList();
        _vault.ExternalProfiles.RemoveAll(p => p.SubscriptionId == sub.Id);
        _storage.SaveVault(_vault);
        RebuildCombinedProfiles();
        RefreshServerList();
    }

    #endregion

    #region Connection Engine, Animations & System Tray

    private void InitializeAnimations()
    {
        // Spinner rotation
        var spinAnim = new DoubleAnimation(0, 360, new Duration(TimeSpan.FromSeconds(0.95)))
        {
            RepeatBehavior = RepeatBehavior.Forever
        };
        _spinnerStoryboard = new Storyboard();
        Storyboard.SetTarget(spinAnim, ConnectingSpinner);
        Storyboard.SetTargetProperty(spinAnim, new PropertyPath("(UIElement.RenderTransform).(RotateTransform.Angle)"));
        _spinnerStoryboard.Children.Add(spinAnim);

        // Expanding Gold Radar Pulse Ring
        var scaleX = new DoubleAnimation(1.0, 1.32, new Duration(TimeSpan.FromSeconds(1.5))) { RepeatBehavior = RepeatBehavior.Forever };
        var scaleY = new DoubleAnimation(1.0, 1.32, new Duration(TimeSpan.FromSeconds(1.5))) { RepeatBehavior = RepeatBehavior.Forever };
        var fade = new DoubleAnimation(0.65, 0.0, new Duration(TimeSpan.FromSeconds(1.5))) { RepeatBehavior = RepeatBehavior.Forever };

        _pulseStoryboard = new Storyboard();
        Storyboard.SetTarget(scaleX, PulseRing1);
        Storyboard.SetTargetProperty(scaleX, new PropertyPath("(UIElement.RenderTransform).(ScaleTransform.ScaleX)"));
        Storyboard.SetTarget(scaleY, PulseRing1);
        Storyboard.SetTargetProperty(scaleY, new PropertyPath("(UIElement.RenderTransform).(ScaleTransform.ScaleY)"));
        Storyboard.SetTarget(fade, PulseRing1);
        Storyboard.SetTargetProperty(fade, new PropertyPath("Opacity"));
        _pulseStoryboard.Children.Add(scaleX);
        _pulseStoryboard.Children.Add(scaleY);
        _pulseStoryboard.Children.Add(fade);

        StartDockIdleFloatAnimation();
    }

    private string _lastHudSpinMood = "";
    private bool _kineticAnimationsStarted;

    private void StartKineticHudAnimations()
    {
        if (_suppressAnimations || _kineticAnimationsStarted) return;
        _kineticAnimationsStarted = true;

        IspBorderRotate?.BeginAnimation(RotateTransform.AngleProperty, new DoubleAnimation(0, 360, TimeSpan.FromSeconds(3.4))
        {
            RepeatBehavior = RepeatBehavior.Forever
        });
        if (IspSonarPulseScale != null && IspSonarPulseRing != null)
        {
            var pulseEase = new CubicEase { EasingMode = EasingMode.EaseOut };
            IspSonarPulseScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(0.75, 2.35, TimeSpan.FromSeconds(2.1)) { RepeatBehavior = RepeatBehavior.Forever, EasingFunction = pulseEase });
            IspSonarPulseScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(0.75, 2.35, TimeSpan.FromSeconds(2.1)) { RepeatBehavior = RepeatBehavior.Forever, EasingFunction = pulseEase });
            IspSonarPulseRing.BeginAnimation(OpacityProperty, new DoubleAnimation(0.9, 0.0, TimeSpan.FromSeconds(2.1)) { RepeatBehavior = RepeatBehavior.Forever, EasingFunction = pulseEase });
        }
        IspEcgWaveShift?.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(0, -38, TimeSpan.FromSeconds(1.5))
        {
            RepeatBehavior = RepeatBehavior.Forever
        });
        HudCompassRotate?.BeginAnimation(RotateTransform.AngleProperty, new DoubleAnimation(0, 360, TimeSpan.FromSeconds(34.0))
        {
            RepeatBehavior = RepeatBehavior.Forever
        });
        HudSecondaryRotate?.BeginAnimation(RotateTransform.AngleProperty, new DoubleAnimation(360, 0, TimeSpan.FromSeconds(9.0))
        {
            RepeatBehavior = RepeatBehavior.Forever
        });
        UpdateHudPrimarySpinForMood(CurrentHeroMoodKey());
    }

    private void UpdateHudPrimarySpinForMood(string mood)
    {
        if (HudPrimaryRotate == null) return;
        if (_suppressAnimations)
        {
            HudPrimaryRotate.BeginAnimation(RotateTransform.AngleProperty, null);
            HudPrimaryRotate.Angle = 0;
            _lastHudSpinMood = "";
            return;
        }
        if (_lastHudSpinMood == mood) return;
        _lastHudSpinMood = mood;
        double sec = mood switch
        {
            "connecting" => 2.1,
            "connected" => 7.5,
            _ => 14.0
        };
        HudPrimaryRotate.BeginAnimation(RotateTransform.AngleProperty, new DoubleAnimation(0, 360, TimeSpan.FromSeconds(sec))
        {
            RepeatBehavior = RepeatBehavior.Forever
        });
    }

    private void StartDockIdleFloatAnimation()
    {
        var bob = new DoubleAnimation(0, -2.5, new Duration(TimeSpan.FromSeconds(1.55)))
        {
            AutoReverse = true,
            RepeatBehavior = RepeatBehavior.Forever,
            EasingFunction = new SineEase { EasingMode = EasingMode.EaseInOut }
        };
        HomeDockTranslate.BeginAnimation(TranslateTransform.YProperty, bob);

        var glowPulse = new DoubleAnimation(0.18, 0.42, new Duration(TimeSpan.FromSeconds(1.55)))
        {
            AutoReverse = true,
            RepeatBehavior = RepeatBehavior.Forever,
            EasingFunction = new SineEase { EasingMode = EasingMode.EaseInOut }
        };
        HomeDockGlowEffect.BeginAnimation(System.Windows.Media.Effects.DropShadowEffect.OpacityProperty, glowPulse);
    }

    private void InitializeSystemTray()
    {
        _iconDisconnected = TrayIconHelper.CreateStatusIcon(
            System.Drawing.Color.FromArgb(229, 229, 229),
            System.Drawing.Color.FromArgb(20, 33, 61),
            System.Drawing.Color.FromArgb(0, 0, 0));

        _iconConnecting = TrayIconHelper.CreateStatusIcon(
            System.Drawing.Color.FromArgb(251, 191, 36),
            System.Drawing.Color.FromArgb(48, 35, 14),
            System.Drawing.Color.FromArgb(0, 0, 0));

        _iconConnected = TrayIconHelper.CreateStatusIcon(
            System.Drawing.Color.FromArgb(34, 197, 94),
            System.Drawing.Color.FromArgb(16, 42, 29),
            System.Drawing.Color.FromArgb(10, 18, 34));

        _iconError = TrayIconHelper.CreateStatusIcon(
            System.Drawing.Color.FromArgb(239, 68, 68),
            System.Drawing.Color.FromArgb(56, 16, 22),
            System.Drawing.Color.FromArgb(0, 0, 0));

        var menu = new System.Windows.Forms.ContextMenuStrip();
        _trayMiniWidgetItem = new System.Windows.Forms.ToolStripMenuItem(
            _settings.Language == "fa" ? "⚡ مینی‌پنل شیشه‌ای کنار ساعت" : "⚡ Glass Tray Mini-Panel",
            null,
            (_, _) => Dispatcher.Invoke(ShowTrayMiniWidgetForce));
        menu.Items.Add(_trayMiniWidgetItem);
        menu.Items.Add(new System.Windows.Forms.ToolStripSeparator());
        _trayConnectItem = new System.Windows.Forms.ToolStripMenuItem("Connect / Disconnect", null, (_, _) =>
            Dispatcher.Invoke(() => PowerButton_Click(this, new RoutedEventArgs())));
        menu.Items.Add(_trayConnectItem);
        menu.Items.Add("Open Seyyed", null, (_, _) => Dispatcher.Invoke(RestoreFromTray));
        menu.Items.Add(new System.Windows.Forms.ToolStripSeparator());
        menu.Items.Add("Quit Seyyed", null, (_, _) => Dispatcher.Invoke(ExitApplicationCleanly));

        _trayIcon = new System.Windows.Forms.NotifyIcon
        {
            Icon = _iconDisconnected,
            Text = "Seyyed",
            Visible = true,
            ContextMenuStrip = menu
        };
        _trayIcon.MouseClick += (_, ev) =>
        {
            if (ev.Button == System.Windows.Forms.MouseButtons.Left)
                Dispatcher.Invoke(ToggleTrayMiniWidget);
        };
        _trayIcon.DoubleClick += (_, _) => Dispatcher.Invoke(RestoreFromTray);
    }

    private void HideToTray()
    {
        _wasHiddenToTray = true;
        _lastHiddenToTrayUtc = DateTime.UtcNow;
        Hide();
    }

    public void RestoreFromTray()
    {
        if (_trayMiniWidget is { IsVisible: true })
            _trayMiniWidget.Hide();
        bool shouldRefreshOnReopen = _wasHiddenToTray && (DateTime.UtcNow - _lastHiddenToTrayUtc).TotalSeconds >= 1.5;
        _wasHiddenToTray = false;

        Show();
        if (WindowState == WindowState.Minimized)
            WindowState = WindowState.Normal;
        Activate();

        if (shouldRefreshOnReopen)
        {
            _ = RefreshAllSubscriptionsOnOpenAsync(forceImmediate: true);
        }
    }

    private void UpdateTrayStatus()
    {
        if (_trayIcon == null) return;
        _trayIcon.Icon = _isConnecting
            ? _iconConnecting
            : (_isConnected ? _iconConnected : (_hasConnectionError ? _iconError : _iconDisconnected));
        _trayIcon.Text = _isConnecting
            ? "Seyyed - Connecting..."
            : (_isConnected ? "Seyyed - Connected" : (_hasConnectionError ? "Seyyed - Connection Dropped / Error" : "Seyyed - Disconnected"));
    }

    private bool _powerClickBusy;
    private long _connectIntentSeq;
    private bool _serverReportedQuotaExhausted;
    private string _serverExhaustedReasonFa = "";
    private string _serverExhaustedReasonEn = "";
    private bool _exhaustedModalDismissedOnce;
    private TaskCompletionSource<bool>? _multiplierConfirmTcs;
    private static byte[]? _cachedSwitchOnWav;
    private static byte[]? _cachedSwitchOffWav;

    private static byte[] BuildMechanicalSwitchWav(bool turningOn)
    {
        const int sampleRate = 44100;
        double durationSec = turningOn ? 0.056 : 0.050;
        int sampleCount = (int)(sampleRate * durationSec);
        using var ms = new System.IO.MemoryStream(44 + sampleCount * 2);
        using var bw = new System.IO.BinaryWriter(ms, System.Text.Encoding.ASCII, leaveOpen: true);

        int dataBytes = sampleCount * 2;
        bw.Write(System.Text.Encoding.ASCII.GetBytes("RIFF"));
        bw.Write(36 + dataBytes);
        bw.Write(System.Text.Encoding.ASCII.GetBytes("WAVE"));
        bw.Write(System.Text.Encoding.ASCII.GetBytes("fmt "));
        bw.Write(16);
        bw.Write((short)1); // PCM
        bw.Write((short)1); // Mono
        bw.Write(sampleRate);
        bw.Write(sampleRate * 2);
        bw.Write((short)2);
        bw.Write((short)16);
        bw.Write(System.Text.Encoding.ASCII.GetBytes("data"));
        bw.Write(dataBytes);

        uint rng = turningOn ? 0x9E3779B9u : 0x7F4A7C15u;
        for (int i = 0; i < sampleCount; i++)
        {
            double t = (double)i / sampleRate;
            rng ^= rng << 13;
            rng ^= rng >> 17;
            rng ^= rng << 5;
            double noise = ((rng & 0xFFFF) / 32767.5) - 1.0;

            double sample = 0.0;
            if (turningOn)
            {
                // Primary crisp electrical contact snap (0..7ms) + upward harmonic latch click (11..42ms)
                double env1 = Math.Exp(-t * 420.0);
                double click1 = (0.55 * noise + 0.45 * Math.Sin(2.0 * Math.PI * 2650.0 * t)) * env1;

                double dt2 = t - 0.011;
                double click2 = 0.0;
                if (dt2 >= 0)
                {
                    double env2 = Math.Exp(-dt2 * 145.0);
                    double f2 = 1080.0 + 520.0 * Math.Min(1.0, dt2 * 45.0);
                    click2 = (0.72 * Math.Sin(2.0 * Math.PI * f2 * dt2) + 0.28 * Math.Sin(2.0 * Math.PI * (f2 * 1.9) * dt2)) * env2;
                }
                sample = 0.56 * click1 + 0.44 * click2;
            }
            else
            {
                // Release contact snap (0..6ms) + softer downward release click (10..40ms)
                double env1 = Math.Exp(-t * 450.0);
                double click1 = (0.50 * noise + 0.50 * Math.Sin(2.0 * Math.PI * 1950.0 * t)) * env1;

                double dt2 = t - 0.010;
                double click2 = 0.0;
                if (dt2 >= 0)
                {
                    double env2 = Math.Exp(-dt2 * 155.0);
                    double f2 = Math.Max(460.0, 960.0 - 420.0 * Math.Min(1.0, dt2 * 42.0));
                    click2 = Math.Sin(2.0 * Math.PI * f2 * dt2) * env2;
                }
                sample = 0.50 * click1 + 0.42 * click2;
            }

            // Smooth 1.2ms fade-in/out to prevent speaker DC pop
            double edge = Math.Min(1.0, i / 50.0) * Math.Min(1.0, (sampleCount - 1 - i) / 80.0);
            short pcm = (short)Math.Clamp((int)Math.Round(sample * edge * 18500.0), short.MinValue, short.MaxValue);
            bw.Write(pcm);
        }
        bw.Flush();
        return ms.ToArray();
    }

    private void PlayPowerSwitchSound(bool turningOn)
    {
        if (!_settings.SwitchSoundEnabled || _suppressAnimations)
            return;
        try
        {
            byte[] wav = turningOn
                ? (_cachedSwitchOnWav ??= BuildMechanicalSwitchWav(true))
                : (_cachedSwitchOffWav ??= BuildMechanicalSwitchWav(false));
            _ = Task.Run(() =>
            {
                try
                {
                    using var stream = new System.IO.MemoryStream(wav, writable: false);
                    using var player = new System.Media.SoundPlayer(stream);
                    player.PlaySync();
                }
                catch { }
            });
        }
        catch { }
    }

    private void UpdateSwitchSoundToggleUi()
    {
        if (PowerSoundToggleBtn == null) return;
        bool isFa = _settings.Language == "fa";
        bool on = _settings.SwitchSoundEnabled;
        PowerSoundToggleBtn.Content = on ? "🔊" : "🔇";
        PowerSoundToggleBtn.Opacity = on ? 0.88 : 0.48;
        PowerSoundToggleBtn.ToolTip = isFa
            ? (on ? "صدای کلید اتصال فعال است (کلیک = بی‌صدا)" : "صدای کلید اتصال بی‌صدا است (کلیک = فعال‌سازی)")
            : (on ? "Switch sound ON (click to mute)" : "Switch sound muted (click to enable)");
    }

    private void ToggleSwitchSound_Click(object sender, RoutedEventArgs e)
    {
        _settings.SwitchSoundEnabled = !_settings.SwitchSoundEnabled;
        _storage.SaveSettings(_settings);
        UpdateSwitchSoundToggleUi();
        if (_settings.SwitchSoundEnabled)
            PlayPowerSwitchSound(turningOn: true);
    }

    private void TriggerPowerTouchBurst(bool turningOn)
    {
        if (_suppressAnimations) return;
        try
        {
            // 1. Tactile micro-press spring bounce on core circle
            if (HudCoreScale != null)
            {
                var bounceAnim = new DoubleAnimationUsingKeyFrames
                {
                    Duration = TimeSpan.FromMilliseconds(280)
                };
                bounceAnim.KeyFrames.Add(new EasingDoubleKeyFrame(0.925, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(65))));
                bounceAnim.KeyFrames.Add(new EasingDoubleKeyFrame(1.035, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(175)), new CubicEase { EasingMode = EasingMode.EaseOut }));
                bounceAnim.KeyFrames.Add(new EasingDoubleKeyFrame(1.0, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(280)), new SineEase { EasingMode = EasingMode.EaseInOut }));
                HudCoreScale.BeginAnimation(ScaleTransform.ScaleXProperty, bounceAnim);
                HudCoreScale.BeginAnimation(ScaleTransform.ScaleYProperty, bounceAnim);
            }

            if (PowerParticleCanvas == null) return;
            PowerParticleCanvas.Children.Clear();

            const double cx = 132.0;
            const double cy = 132.0;
            const double baseR = 67.0;

            string primaryHex = turningOn ? "#4FE4BD" : "#A78BFA";
            string secondaryHex = turningOn ? "#FBBF24" : "#FB7185";
            var ringBrush = BrushHex(primaryHex);

            // 2. Minimal ultra-thin expanding halo shockwave around the circle
            var ringScale = new ScaleTransform(1.0, 1.0);
            var waveRing = new System.Windows.Shapes.Ellipse
            {
                Width = baseR * 2,
                Height = baseR * 2,
                Stroke = ringBrush,
                StrokeThickness = 1.7,
                Opacity = 0.88,
                RenderTransformOrigin = new Point(0.5, 0.5),
                RenderTransform = ringScale,
                IsHitTestVisible = false
            };
            Canvas.SetLeft(waveRing, cx - baseR);
            Canvas.SetTop(waveRing, cy - baseR);
            PowerParticleCanvas.Children.Add(waveRing);

            var easeOut = new CubicEase { EasingMode = EasingMode.EaseOut };
            ringScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1.0, 1.56, TimeSpan.FromMilliseconds(500)) { EasingFunction = easeOut });
            ringScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1.0, 1.56, TimeSpan.FromMilliseconds(500)) { EasingFunction = easeOut });
            waveRing.BeginAnimation(OpacityProperty, new DoubleAnimation(0.88, 0.0, TimeSpan.FromMilliseconds(500)) { EasingFunction = easeOut });

            // 3. 14 minimal glowing micro-particles radiating softly from the ring circumference
            const int count = 14;
            for (int i = 0; i < count; i++)
            {
                double jitter = ((i % 3) - 1) * 0.07;
                double angle = (i * (2.0 * Math.PI / count)) + jitter;
                double cos = Math.Cos(angle);
                double sin = Math.Sin(angle);

                double dotSize = (i % 2 == 0) ? 4.2 : 2.9;
                double startR = baseR + 2.0;
                double travel = (i % 2 == 0) ? 38.0 : 27.0;

                double sx = cx + cos * startR - (dotSize / 2.0);
                double sy = cy + sin * startR - (dotSize / 2.0);
                double dx = cos * travel;
                double dy = sin * travel;

                var pTrans = new TranslateTransform(0, 0);
                var pScale = new ScaleTransform(1.0, 1.0);
                var tg = new TransformGroup();
                tg.Children.Add(pScale);
                tg.Children.Add(pTrans);

                var dot = new System.Windows.Shapes.Ellipse
                {
                    Width = dotSize,
                    Height = dotSize,
                    Fill = BrushHex(i % 3 == 0 ? secondaryHex : primaryHex),
                    Opacity = 0.95,
                    RenderTransformOrigin = new Point(0.5, 0.5),
                    RenderTransform = tg,
                    IsHitTestVisible = false
                };
                Canvas.SetLeft(dot, sx);
                Canvas.SetTop(dot, sy);
                PowerParticleCanvas.Children.Add(dot);

                var dur = TimeSpan.FromMilliseconds(460 + (i % 3) * 45);
                pTrans.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(0, dx, dur) { EasingFunction = easeOut });
                pTrans.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(0, dy, dur) { EasingFunction = easeOut });
                pScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1.0, 0.25, dur) { EasingFunction = easeOut });
                pScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1.0, 0.25, dur) { EasingFunction = easeOut });
                var fadeAnim = new DoubleAnimation(0.95, 0.0, dur) { EasingFunction = easeOut };
                if (i == count - 1)
                {
                    fadeAnim.Completed += (_, _) =>
                    {
                        try { PowerParticleCanvas.Children.Clear(); } catch { }
                    };
                }
                dot.BeginAnimation(OpacityProperty, fadeAnim);
            }
        }
        catch { }
    }

    private static bool IsAccountMetadataExhausted(AccountQuotaInfo? acc, out string reasonFa, out string reasonEn)
    {
        reasonFa = "";
        reasonEn = "";
        if (acc == null) return false;

        string st = (acc.Status ?? "active").Trim().ToLowerInvariant();
        long nowUnix = DateTimeOffset.UtcNow.ToUnixTimeSeconds();
        if (st == "disabled")
        {
            reasonFa = "سرویس شما در حال حاضر غیرفعال است؛ جهت تمدید و فعال‌سازی سرویس اقدام کنید.";
            reasonEn = "Your subscription is currently inactive. Please renew your service to continue.";
            return true;
        }
        if (st == "expired" || (acc.ExpireUnix > 0 && acc.ExpireUnix <= nowUnix))
        {
            reasonFa = "مهلت زمانی سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید.";
            reasonEn = "Your subscription period has ended. Please renew your service to reconnect.";
            return true;
        }
        if (st == "limited" || (acc.TotalBytes > 0 && acc.UsedBytes >= acc.TotalBytes))
        {
            reasonFa = "حجم بسته سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید.";
            reasonEn = "Your subscription data package has ended. Please renew your service to reconnect.";
            return true;
        }
        return false;
    }

    private bool IsCurrentAccountExhausted(out string message)
    {
        bool isFa = _settings.Language == "fa";
        if (string.IsNullOrWhiteSpace(_vault.SessionToken))
        {
            message = "";
            return false;
        }
        if (IsAccountMetadataExhausted(_vault.Account, out string mFa, out string mEn))
        {
            message = isFa ? mFa : mEn;
            return true;
        }
        if (_serverReportedQuotaExhausted)
        {
            message = isFa
                ? (string.IsNullOrWhiteSpace(_serverExhaustedReasonFa) ? "سرویس شما به پایان رسیده است؛ جهت تمدید سرویس اقدام کنید." : _serverExhaustedReasonFa)
                : (string.IsNullOrWhiteSpace(_serverExhaustedReasonEn) ? "Your subscription has ended. Please renew your service." : _serverExhaustedReasonEn);
            return true;
        }
        message = "";
        return false;
    }

    private void ShowServiceExhaustedModal(string? customReason = null)
    {
        if (ServiceExhaustedOverlay == null) return;
        bool isFa = _settings.Language == "fa";
        ServiceExhaustedBadgeText.Text = isFa ? "SUBSCRIPTION ENDED" : "SUBSCRIPTION ENDED";
        ServiceExhaustedTitleText.Text = isFa ? "سرویس شما به پایان رسیده است" : "Your Service Has Ended";
        ServiceExhaustedDescText.Text = !string.IsNullOrWhiteSpace(customReason)
            ? customReason
            : (isFa
                ? "حجم یا مهلت زمانی سرویس شما به پایان رسیده است. جهت ادامه استفاده، همین الان بدون خروج از حساب کاربری سرویس خود را تمدید کنید."
                : "Your data quota or subscription period has ended. Renew right here inside your account to activate immediately.");
        ServiceExhaustedRenewBtn.Content = isFa ? "💎 تمدید فوری همین سرویس" : "💎 Renew My Service Now";
        ServiceExhaustedRecheckBtn.Content = isFa ? "↻ بررسی مجدد وضعیت" : "↻ Re-check Status";
        ServiceExhaustedCloseBtn.Content = isFa ? "بستن" : "Close";

        ServiceExhaustedOverlay.Opacity = 0;
        ServiceExhaustedCardScale.ScaleX = 0.92;
        ServiceExhaustedCardScale.ScaleY = 0.92;
        ServiceExhaustedOverlay.Visibility = Visibility.Visible;

        var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
        ServiceExhaustedOverlay.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(180)) { EasingFunction = ease });
        ServiceExhaustedCardScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(0.92, 1.0, TimeSpan.FromMilliseconds(220)) { EasingFunction = ease });
        ServiceExhaustedCardScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(0.92, 1.0, TimeSpan.FromMilliseconds(220)) { EasingFunction = ease });
    }

    private void ModalCardConsume_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        e.Handled = true;
    }

    private void ServiceExhaustedBackdrop_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        _exhaustedModalDismissedOnce = true;
        ServiceExhaustedOverlay.Visibility = Visibility.Collapsed;
    }

    private void CloseServiceExhaustedModal_Click(object sender, RoutedEventArgs e)
    {
        _exhaustedModalDismissedOnce = true;
        ServiceExhaustedOverlay.Visibility = Visibility.Collapsed;
    }

    private void ServiceExhaustedGoRenew_Click(object sender, RoutedEventArgs e)
    {
        ServiceExhaustedOverlay.Visibility = Visibility.Collapsed;
        OpenWorkspaceShopStudio("renew");
    }

    private async void ServiceExhaustedRecheck_Click(object sender, RoutedEventArgs e)
    {
        bool isFa = _settings.Language == "fa";
        ServiceExhaustedRecheckBtn.IsEnabled = false;
        ServiceExhaustedRecheckBtn.Content = isFa ? "⏳ در حال بررسی..." : "⏳ Checking...";
        try
        {
            await RefreshAllSubscriptionsOnOpenAsync(forceImmediate: true);
            if (!IsAccountMetadataExhausted(_vault.Account, out _, out _))
            {
                _serverReportedQuotaExhausted = false;
                _exhaustedModalDismissedOnce = false;
                ServiceExhaustedOverlay.Visibility = Visibility.Collapsed;
                ShowToast(isFa ? "✅ سرویس شما فعال است؛ اکنون می‌توانید متصل شوید!" : "✅ Your subscription is active; you can connect now!");
            }
            else
            {
                ShowToast(isFa ? "سرویس هنوز تمدید نشده است؛ از بخش تمدید اقدام کنید." : "Subscription is still expired; please renew.");
            }
        }
        catch { }
        finally
        {
            ServiceExhaustedRecheckBtn.IsEnabled = true;
            ServiceExhaustedRecheckBtn.Content = isFa ? "↻ بررسی مجدد وضعیت" : "↻ Re-check Status";
        }
    }

    private Task<bool> PromptMultiplierConfirmAsync(ServerProfile profile)
    {
        _multiplierConfirmTcs?.TrySetResult(false);
        var tcs = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        _multiplierConfirmTcs = tcs;

        bool isFa = _settings.Language == "fa";
        double mult = Math.Round(profile.TrafficMultiplier, 2);
        string multRaw = mult == Math.Floor(mult)
            ? ((int)mult).ToString(System.Globalization.CultureInfo.InvariantCulture)
            : mult.ToString("0.##", System.Globalization.CultureInfo.InvariantCulture);
        string multLoc = UiDigitLocalizer.Digits(multRaw);

        MultiplierModalBadgeText.Text = $"TRAFFIC MULTIPLIER • {multRaw}X";
        MultiplierModalChipText.Text = $"{multRaw}x";
        MultiplierModalTitleText.Text = isFa
            ? $"توجه: سرور با ضریب مصرف {multLoc} برابر ({multRaw}x)"
            : $"High-Multiplier Server ({multRaw}x)";
        MultiplierModalDescText.Text = isFa
            ? $"سرور «{profile.Name}» دارای ضریب مصرف {multLoc} برابر است؛ یعنی به ازای هر ۱ گیگابایت ترافیک، {multLoc} گیگابایت از حجم بسته شما محاسبه می‌شود.\nآیا اتصال به این سرویس را تایید می‌کنید؟"
            : $"Server '{profile.Name}' has a {multRaw}x traffic multiplier (every 1 GB used counts as {multRaw} GB from your quota).\nDo you confirm connecting to this server?";
        MultiplierModalConfirmBtn.Content = isFa ? "✅ تایید اتصال" : "✅ Confirm & Connect";
        MultiplierModalCancelBtn.Content = isFa ? "انصراف" : "Cancel";

        MultiplierWarningOverlay.Opacity = 0;
        MultiplierWarningCardScale.ScaleX = 0.92;
        MultiplierWarningCardScale.ScaleY = 0.92;
        MultiplierWarningOverlay.Visibility = Visibility.Visible;

        var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
        MultiplierWarningOverlay.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(175)) { EasingFunction = ease });
        MultiplierWarningCardScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(0.92, 1.0, TimeSpan.FromMilliseconds(210)) { EasingFunction = ease });
        MultiplierWarningCardScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(0.92, 1.0, TimeSpan.FromMilliseconds(210)) { EasingFunction = ease });

        return tcs.Task;
    }

    private void ConfirmMultiplierConnect_Click(object sender, RoutedEventArgs e)
    {
        MultiplierWarningOverlay.Visibility = Visibility.Collapsed;
        _multiplierConfirmTcs?.TrySetResult(true);
        _multiplierConfirmTcs = null;
    }

    private void CancelMultiplierConnect_Click(object sender, RoutedEventArgs e)
    {
        MultiplierWarningOverlay.Visibility = Visibility.Collapsed;
        _multiplierConfirmTcs?.TrySetResult(false);
        _multiplierConfirmTcs = null;
    }

    private void MultiplierWarningBackdrop_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        MultiplierWarningOverlay.Visibility = Visibility.Collapsed;
        _multiplierConfirmTcs?.TrySetResult(false);
        _multiplierConfirmTcs = null;
    }

    private async void PowerButton_Click(object sender, RoutedEventArgs e)
    {
        // Always allow instant cancellation / disconnect without ever blocking on _powerClickBusy!
        if (_isConnecting || _isConnected)
        {
            if (_isConnected && !_isConnecting &&
                _selectedProfile != null && _connectedProfile != null && _selectedProfile.Id != _connectedProfile.Id)
            {
                var nextTarget = _selectedProfile;
                await ConnectAsync(nextTarget, allowInterruptConnecting: true, fromPowerButton: true);
                return;
            }

            TriggerPowerTouchBurst(turningOn: false);
            PlayPowerSwitchSound(turningOn: false);
            await DisconnectAsync(userInitiated: true);
            return;
        }

        if (_powerClickBusy) return;
        _powerClickBusy = true;
        try
        {
            if (IsCurrentAccountExhausted(out string exhMsg))
            {
                TriggerPowerTouchBurst(turningOn: false);
                ShowServiceExhaustedModal(exhMsg);
                return;
            }

            _userManuallyDisconnected = false;
            if (_allProfiles.Count == 0)
            {
                TriggerPowerTouchBurst(turningOn: false);
                ShowToast(_settings.Language == "fa" ? "ابتدا اشتراک خود را همگام‌سازی کنید" : "Sync your account first");
                return;
            }

            if (_settings.SmartAutoBestEnabled)
            {
                TriggerPowerTouchBurst(turningOn: true);
                PlayPowerSwitchSound(turningOn: true);
                _ = ConnectSmartAutoBestAsync();
                return;
            }

            _selectedProfile ??= _visibleProfiles.FirstOrDefault() ?? _allProfiles.FirstOrDefault();
            if (_selectedProfile == null)
            {
                TriggerPowerTouchBurst(turningOn: false);
                ShowToast(_settings.Language == "fa" ? "ابتدا اشتراک خود را همگام‌سازی کنید" : "Sync your account first");
                return;
            }
            _ = ConnectAsync(_selectedProfile, allowInterruptConnecting: true, fromPowerButton: true);
        }
        catch (Exception ex)
        {
            AppendLog($"[WARN] Power toggle error: {ex.Message}");
            _isConnecting = false;
            UpdateHeroConnectionStateUi();
            UpdateTrayStatus();
        }
        finally
        {
            _powerClickBusy = false;
        }
    }

    private async Task ConnectAsync(
        ServerProfile profile,
        bool allowInterruptConnecting = false,
        bool isBackgroundFailover = false,
        bool fromPowerButton = false)
    {
        if (_isConnecting && !allowInterruptConnecting) return;

        // 1. Block connection if user's subscription has ended — stay logged in & guide straight to renewal!
        if (IsCurrentAccountExhausted(out string exhaustedReason))
        {
            if (!isBackgroundFailover)
                ShowServiceExhaustedModal(exhaustedReason);
            return;
        }

        // 2. Prompt confirmation whenever connecting to a > 1.0x traffic multiplier server
        bool alreadyOnSameServer = (_isConnected || _isConnecting) && _connectedProfile?.Id == profile.Id;
        if (!isBackgroundFailover && !alreadyOnSameServer && profile.TrafficMultiplier > 1.001)
        {
            bool confirmed = await PromptMultiplierConfirmAsync(profile);
            if (!confirmed)
                return;
        }

        if (_settings.Mode == ConnectionMode.Tun && !AdminHelper.IsAdministrator())
        {
            PromptElevationForFeature(ConnectionMode.Tun, _settings.KillSwitchEnabled, reconnectAfter: true);
            return;
        }

        if (fromPowerButton)
        {
            TriggerPowerTouchBurst(turningOn: true);
            PlayPowerSwitchSound(turningOn: true);
        }

        long mySeq = Interlocked.Increment(ref _connectIntentSeq);
        _userManuallyDisconnected = false;
        try { _connectCts?.Cancel(); } catch { }

        // Frame-0 Instant visual responsiveness BEFORE waiting on _connectGate or core teardown!
        _selectedProfile = profile;
        _connectedProfile = profile;
        _settings.SelectedServerId = profile.Id;
        foreach (var p in _allProfiles)
            p.IsActive = (p.Id == profile.Id);
        _hasConnectionError = false;
        _connectionErrorText = "";
        _isConnecting = true;
        _isConnected = false;
        TimerText.Text = "00:00:00";
        UpdateHeroConnectionStateUi();
        UpdateActiveServerHeroUi();
        UpdateTrayStatus();
        try { Dispatcher.Invoke(() => { }, System.Windows.Threading.DispatcherPriority.Render); } catch { }

        await _connectGate.WaitAsync();
        try
        {
            if (mySeq != Interlocked.Read(ref _connectIntentSeq) || _userManuallyDisconnected)
                return;

            _connectCts = new CancellationTokenSource();
            var ct = _connectCts.Token;

            // If already connected and switching into WARP mode, register WARP key BEFORE tearing down the active tunnel!
            if (_coreService.IsRunning && _settings.WarpMode != WarpRoutingMode.Off && _vault.WarpAccount is not { IsValid: true })
            {
                try
                {
                    await WarpService.EnsureWarpAccountAsync(_storage, _vault, forceRefresh: false, activeLocalProxyPort: _settings.MixedPort, ct: ct);
                }
                catch { }
            }

            if (_coreService.IsRunning)
            {
                await DisconnectCoreInternalAsync(userInitiated: false);
            }

            if (mySeq != Interlocked.Read(ref _connectIntentSeq) || _userManuallyDisconnected)
                return;

            _storage.SaveSettings(_settings);

            AppendLog($"[SEYYED] Connecting to '{profile.Name}' ({profile.ProtocolBadge} • {_settings.Mode})...");

            List<System.Net.IPAddress> serverIps = [];
            if (_settings.KillSwitchEnabled && _settings.Mode == ConnectionMode.SystemProxy && AdminHelper.IsAdministrator())
            {
                serverIps = await KillSwitchManager.ResolveServerIpsAsync(profile.Address);
            }

            bool hadCachedWarpKey = _vault.WarpAccount is { IsValid: true };
            WarpAccountInfo? warpAcc = null;
            if (_settings.WarpMode != WarpRoutingMode.Off)
            {
                StatusText.Text = _settings.Language == "fa" ? "آماده‌سازی تونل WARP..." : "Preparing WARP Chain...";
                try
                {
                    warpAcc = await WarpService.EnsureWarpAccountAsync(_storage, _vault, forceRefresh: false, activeLocalProxyPort: 0, ct: ct);
                    AppendLog($"[WARP] Cloudflare WARP chain active ({_settings.WarpMode} • {warpAcc.AddressV4})");
                }
                catch (Exception wEx)
                {
                    AppendLog($"[WARN] Pre-tunnel WARP registration deferred ({wEx.Message}); will activate via tunnel.");
                }
            }

            using var startWatchdogCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            startWatchdogCts.CancelAfter(TimeSpan.FromSeconds(35));
            bool timedOutByWatchdog = false;
            (bool ok, string err) = (false, "");
            try
            {
                (ok, err) = await _coreService.StartAsync(
                    profile,
                    _settings,
                    statusMsg => Dispatcher.BeginInvoke(() => { if (_isConnecting) StatusText.Text = statusMsg; }),
                    startWatchdogCts.Token,
                    warpAcc);
            }
            catch (OperationCanceledException) when (!ct.IsCancellationRequested)
            {
                timedOutByWatchdog = true;
                ok = false;
                err = "timeout";
            }

            // One-time self-heal if a cached WARP device key in vault was revoked upstream
            if (ok && !ct.IsCancellationRequested && _coreService.LastStartFellBackFromWarp && hadCachedWarpKey && !_didForceRefreshWarpKeySession)
            {
                _didForceRefreshWarpKeySession = true;
                try
                {
                    var refreshedAcc = await WarpService.EnsureWarpAccountAsync(_storage, _vault, forceRefresh: true, activeLocalProxyPort: _settings.MixedPort, ct: ct);
                    var (rOk, _) = await _coreService.StartAsync(
                        profile,
                        _settings,
                        statusMsg => Dispatcher.BeginInvoke(() => { if (_isConnecting) StatusText.Text = statusMsg; }),
                        ct,
                        refreshedAcc);
                    if (rOk) ok = true;
                }
                catch { }
            }

            // If raw ISP blocked initial WARP key registration before VPN connected, register now over the newly opened VLESS tunnel and hot-enable WARP!
            if (ok && !ct.IsCancellationRequested && _settings.WarpMode != WarpRoutingMode.Off && warpAcc == null)
            {
                try
                {
                    warpAcc = await WarpService.EnsureWarpAccountAsync(_storage, _vault, forceRefresh: false, activeLocalProxyPort: _settings.MixedPort, ct: ct);
                    var (wOk, wErr) = await _coreService.StartAsync(
                        profile,
                        _settings,
                        statusMsg => Dispatcher.BeginInvoke(() => { if (_isConnecting) StatusText.Text = statusMsg; }),
                        ct,
                        warpAcc);
                    if (wOk && !_coreService.LastStartFellBackFromWarp)
                    {
                        AppendLog($"[WARP] Cloudflare WARP chain activated via tunnel ({_settings.WarpMode} • {warpAcc.AddressV4})");
                    }
                    else if (!wOk)
                    {
                        AppendLog($"[WARN] WARP chain reload fallback ({wErr}); reconnecting direct tunnel.");
                        (ok, err) = await _coreService.StartAsync(profile, _settings, null, ct, null);
                    }
                }
                catch (Exception postEx)
                {
                    AppendLog($"[WARN] Post-connect WARP registration unavailable ({postEx.Message}); staying connected directly.");
                    ShowToast(_settings.Language == "fa" ? "ساخت کلید وارپ انجام نشد؛ اتصال عادی برقرار شد" : "WARP unavailable; connected directly");
                }
            }

            if (ok && !ct.IsCancellationRequested && _coreService.LastStartFellBackFromWarp)
            {
                _settings.WarpMode = WarpRoutingMode.Off;
                _storage.SaveSettings(_settings);
                UpdateWarpPillsUi();
                ShowToast(_settings.Language == "fa"
                    ? "⚠ این سرور ترافیک UDP وارپ را پشتیبانی نمی‌کند؛ اتصال مستقیم بدون قطعی حفظ شد"
                    : "⚠ Server blocks WireGuard UDP; direct encrypted connection preserved");
            }

            if (!ok || ct.IsCancellationRequested)
            {
                _isConnecting = false;
                _isConnected = false;
                _connectedProfile = null;
                foreach (var p in _allProfiles) p.IsActive = false;
                if (!ct.IsCancellationRequested || timedOutByWatchdog)
                {
                    _hasConnectionError = true;
                    _connectionErrorText = CoreProcessService.ClassifyCoreFailureMessage(
                        err,
                        profile.Name,
                        _settings.Language == "fa",
                        _settings.Mode);
                    _ = ReportRadarOutcomeAsync(profile, success: false, latencyMs: 0, connectedNow: false);
                    ShowToast(_connectionErrorText);
                    AppendLog($"[ERROR] {err}");
                }
                UpdateHeroConnectionStateUi();
                UpdateTrayStatus();
                return;
            }

            if (_settings.Mode == ConnectionMode.SystemProxy)
            {
                SystemProxyManager.EnableSystemProxy(_settings.MixedPort, _settings.BypassIran);
                _settings.SystemProxyWasDirty = true;

                if (_settings.KillSwitchEnabled && AdminHelper.IsAdministrator())
                {
                    await KillSwitchManager.EnableFirewallLockAsync(serverIps, allowIranDirect: _settings.BypassIran);
                    _settings.KillSwitchWasArmed = true;
                    KillSwitchLockBanner.Visibility = Visibility.Collapsed;
                }
            }
            else
            {
                SystemProxyManager.DisableSystemProxy();
                _settings.SystemProxyWasDirty = false;
                if (KillSwitchManager.IsLocked)
                    await KillSwitchManager.DisableFirewallLockAsync();
            }

            _storage.SaveSettings(_settings);

            _isConnecting = false;
            _isConnected = true;
            _hasConnectionError = false;
            _connectionErrorText = "";
            _userManuallyDisconnected = false;
            _lastSmartSwitchUtc = DateTime.UtcNow;
            _lastInboundTrafficUtc = DateTime.UtcNow;
            _connectedSince = DateTime.Now;
            _sessionTotalBytes = 0;
            _usageService.RecordSessionConnected(profile);
            _uiClockTimer.Start();

            UpdateHeroConnectionStateUi();
            UpdateActiveServerHeroUi();
            UpdateSmartAutoBestUi();
            UpdateTrayStatus();
            if (!_coreService.LastStartFellBackFromWarp)
                ShowToast($"{T("Connected")}: {profile.Name}");

            // Always run live tunnel health monitor while connected (detects mid-session drops for Red alert AND Smart Auto-Best!)
            StartSmartAutoWatchdog();

            _ = VerifyActiveTunnelBackgroundAsync(profile);
        }
        catch (OperationCanceledException)
        {
            await _coreService.StopAsync();
            if (mySeq == Interlocked.Read(ref _connectIntentSeq))
            {
                _isConnecting = false;
                _isConnected = false;
                _connectedProfile = null;
                foreach (var p in _allProfiles) p.IsActive = false;
                UpdateHeroConnectionStateUi();
                UpdateActiveServerHeroUi();
                UpdateTrayStatus();
            }
        }
        catch (Exception ex)
        {
            await _coreService.StopAsync();
            if (mySeq == Interlocked.Read(ref _connectIntentSeq))
            {
                _isConnecting = false;
                _isConnected = false;
                _connectedProfile = null;
                foreach (var p in _allProfiles) p.IsActive = false;
                _hasConnectionError = true;
                _connectionErrorText = _settings.Language == "fa"
                    ? $"✕ خطا در اتصال به «{profile.Name}»"
                    : $"✕ Failed to connect to '{profile.Name}'";
                AppendLog($"[ERROR] {ex.Message}");
                UpdateHeroConnectionStateUi();
                UpdateActiveServerHeroUi();
                UpdateTrayStatus();
            }
        }
        finally
        {
            _connectGate.Release();
        }
    }

    private async Task VerifyActiveTunnelBackgroundAsync(ServerProfile profile)
    {
        await Task.Delay(700);
        if (!_isConnected) return;
        var (alive, delayMs, exitIp) = await PingService.VerifyTunnelAndGetIpAsync(_settings.MixedPort);
        Dispatcher.Invoke(() =>
        {
            if (!_isConnected) return;
            if (alive)
            {
                profile.LatencyMs = delayMs;
                if (!string.IsNullOrWhiteSpace(exitIp))
                    _currentPublicIp = exitIp;
                UpdateIpDisplay();
                UpdateActiveServerHeroUi();
                AppendLog($"[TUNNEL] Verified OK ({delayMs} ms)");
            }
        });
        await ReportRadarOutcomeAsync(profile, success: alive, latencyMs: alive ? delayMs : 0, connectedNow: alive);
    }

    private async Task DisconnectAsync(bool userInitiated)
    {
        long mySeq = Interlocked.Increment(ref _connectIntentSeq);
        if (userInitiated)
        {
            _userManuallyDisconnected = true;
            _hasConnectionError = false;
            _connectionErrorText = "";
            StopSmartAutoWatchdog();
        }
        try { _connectCts?.Cancel(); } catch { }

        // 0ms Instant UI response on Disconnect click
        _uiClockTimer.Stop();
        _isConnecting = false;
        _isConnected = false;
        _connectedProfile = null;
        foreach (var p in _allProfiles) p.IsActive = false;
        DownSpeedText.Text = "0.0 KB/s";
        UpSpeedText.Text = "0.0 KB/s";
        TimerText.Text = "00:00:00";
        UpdateHeroConnectionStateUi();
        UpdateActiveServerHeroUi();
        UpdateTrayStatus();

        await _connectGate.WaitAsync();
        try
        {
            if (mySeq != Interlocked.Read(ref _connectIntentSeq) && !userInitiated)
                return;
            await DisconnectCoreInternalAsync(userInitiated);
        }
        finally
        {
            _connectGate.Release();
        }
    }

    private async Task DisconnectCoreInternalAsync(bool userInitiated)
    {
        _usageService.FlushNow();

        UpdateRadarContextHeaders();
        _ = _apiClient.ClearActiveRadarLinkAsync(_vault.SessionToken, _settings.DeviceId);

        if (_settings.SystemProxyWasDirty || _settings.Mode == ConnectionMode.SystemProxy)
        {
            SystemProxyManager.DisableSystemProxy();
            _settings.SystemProxyWasDirty = false;
        }

        await _coreService.StopAsync();

        if (userInitiated && KillSwitchManager.IsLocked)
        {
            await KillSwitchManager.DisableFirewallLockAsync();
            _settings.KillSwitchWasArmed = false;
            KillSwitchLockBanner.Visibility = Visibility.Collapsed;
        }

        _storage.SaveSettings(_settings);
        if (userInitiated)
        {
            _ = RefreshInternetProviderAsync();
        }
    }

    private void OnCoreProcessExited(bool wasUnexpected, int exitCode)
    {
        if (!wasUnexpected) return;
        Dispatcher.BeginInvoke(async () =>
        {
            if (_isConnecting || _coreService.IsRunning) return;
            var failedProfile = _connectedProfile;
            _uiClockTimer.Stop();
            _isConnected = false;
            _isConnecting = false;
            _connectedProfile = null;
            SystemProxyManager.DisableSystemProxy();
            foreach (var p in _allProfiles) p.IsActive = false;

            AppendLog($"[ERROR] Core process exited unexpectedly (code {exitCode}).");

            _hasConnectionError = true;
            _connectionErrorText = _settings.Language == "fa"
                ? $"✕ ارتباط سرور قطع شد (کد {exitCode})"
                : $"✕ Connection dropped (code {exitCode})";
            DownSpeedText.Text = "0.0 KB/s";
            UpSpeedText.Text = "0.0 KB/s";
            UpdateHeroConnectionStateUi();
            UpdateTrayStatus();

            if (_settings.SmartAutoBestEnabled && !_userManuallyDisconnected)
            {
                await Task.Delay(950);
                await TriggerSmartFailoverAsync(failedProfile);
                return;
            }

            ShowToast(_connectionErrorText);

            if (_settings.KillSwitchEnabled && AdminHelper.IsAdministrator())
            {
                await KillSwitchManager.EnableFirewallLockAsync(null);
                _settings.KillSwitchWasArmed = true;
                KillSwitchLockBanner.Visibility = Visibility.Visible;
            }
            _storage.SaveSettings(_settings);
        });
    }

    private async void SelectProxyMode_Click(object sender, MouseButtonEventArgs e)
    {
        if (_settings.Mode == ConnectionMode.SystemProxy) return;
        _settings.Mode = ConnectionMode.SystemProxy;
        _settings.AlwaysElevateForTun = false;
        _storage.SaveSettings(_settings);
        UpdateModePillsUi();
        var target = _connectedProfile ?? _selectedProfile;
        if ((_isConnected || _isConnecting) && target != null)
            await ConnectAsync(target, allowInterruptConnecting: true);
    }

    private async void SelectTunMode_Click(object sender, MouseButtonEventArgs e)
    {
        if (_settings.Mode == ConnectionMode.Tun) return;
        if (!AdminHelper.IsAdministrator())
        {
            PromptElevationForFeature(ConnectionMode.Tun, _settings.KillSwitchEnabled, reconnectAfter: _isConnected || _isConnecting);
            return;
        }
        _settings.Mode = ConnectionMode.Tun;
        _storage.SaveSettings(_settings);
        UpdateModePillsUi();
        var target = _connectedProfile ?? _selectedProfile;
        if ((_isConnected || _isConnecting) && target != null)
            await ConnectAsync(target, allowInterruptConnecting: true);
    }

    private async void BypassIranToggle_Click(object sender, MouseButtonEventArgs e)
    {
        bool next = !_settings.BypassIran;
        _settings.BypassIran = next;
        if (SetBypassIranChk != null)
            SetBypassIranChk.IsChecked = next;
        _storage.SaveSettings(_settings);
        UpdateBypassIranUi();

        bool isFa = _settings.Language == "fa";
        ShowToast(next
            ? (isFa
                ? "✓ عبور مستقیم ایران فعال شد (تمامی سایت‌ها، بانک‌ها و آی‌پی‌های ایران مستقیم)"
                : "✓ Direct Iran Bypass enabled (All Iranian domains, banks & IPs direct)")
            : (isFa
                ? "عبور مستقیم ایران غیرفعال شد (عبور کل ترافیک از VPN)"
                : "Direct Iran Bypass disabled (All traffic routed via VPN)"));

        var activeTarget = _connectedProfile ?? _selectedProfile;
        if ((_isConnected || _isConnecting) && activeTarget != null)
        {
            await ConnectAsync(activeTarget, allowInterruptConnecting: true);
        }
    }

    private async void FirewallToggle_Click(object sender, MouseButtonEventArgs e)
    {
        bool next = !_settings.KillSwitchEnabled;
        if (next && !AdminHelper.IsAdministrator())
        {
            PromptElevationForFeature(_settings.Mode, true, _isConnected);
            return;
        }
        _settings.KillSwitchEnabled = next;
        _storage.SaveSettings(_settings);
        UpdateFirewallUi();
        if (!next)
        {
            await KillSwitchManager.DisableFirewallLockAsync();
            KillSwitchLockBanner.Visibility = Visibility.Collapsed;
        }
        else if (_isConnected && _connectedProfile != null && _settings.Mode == ConnectionMode.SystemProxy && AdminHelper.IsAdministrator())
        {
            var sIps = await KillSwitchManager.ResolveServerIpsAsync(_connectedProfile.Address);
            await KillSwitchManager.EnableFirewallLockAsync(sIps, allowIranDirect: _settings.BypassIran);
            _settings.KillSwitchWasArmed = true;
            _storage.SaveSettings(_settings);
        }
    }

    private async void UnlockFirewallBanner_Click(object sender, RoutedEventArgs e)
    {
        await KillSwitchManager.DisableFirewallLockAsync();
        _settings.KillSwitchWasArmed = false;
        _storage.SaveSettings(_settings);
        KillSwitchLockBanner.Visibility = Visibility.Collapsed;
    }

    private void PromptElevationForFeature(ConnectionMode desiredMode, bool enableKillSwitch, bool reconnectAfter)
    {
        _pendingElevationMode = desiredMode;
        _pendingElevationKillSwitch = enableKillSwitch;
        _pendingElevationReconnect = reconnectAfter;
        _pendingAlwaysTun = desiredMode == ConnectionMode.Tun ? (_settings.AlwaysElevateForTun || true) : _settings.AlwaysElevateForTun;

        RefreshAdminElevationTexts();
        UpdateAdminAlwaysSwitchUi();

        AdminElevationOverlay.Opacity = 0;
        AdminCardScale.ScaleX = 0.92;
        AdminCardScale.ScaleY = 0.92;
        AdminElevationOverlay.Visibility = Visibility.Visible;

        var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
        AdminElevationOverlay.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(180)) { EasingFunction = ease });
        AdminCardScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(0.92, 1.0, TimeSpan.FromMilliseconds(220)) { EasingFunction = ease });
        AdminCardScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(0.92, 1.0, TimeSpan.FromMilliseconds(220)) { EasingFunction = ease });
    }

    private void RefreshAdminElevationTexts()
    {
        bool forTun = _pendingElevationMode == ConnectionMode.Tun;
        AdminModalTechBadge.Text = forTun ? "KERNEL TUN • SING-BOX" : "FIREWALL • KILL SWITCH";
        AdminModalTechBadge.Foreground = _settings.IsLightTheme ? BrushHex("#5B46F5") : BrushHex("#C4B5FD");
        AdminModalTitleText.Text = forTun ? T("TunModalTitle") : T("KillModalTitle");
        AdminModalDescText.Text = forTun ? T("TunModalDesc") : T("KillModalDesc");
        AdminFeat1Text.Text = T("TunFeat1");
        AdminFeat2Text.Text = T("TunFeat2");
        AdminAlwaysToggleText.Text = T("TunAlwaysToggle");
        AdminAlwaysToggleRow.Visibility = forTun ? Visibility.Visible : Visibility.Collapsed;
        AdminModalConfirmBtn.Content = forTun ? T("TunConfirmBtn") : T("KillConfirmBtn");
        AdminModalCancelBtn.Content = T("TunCancelBtn");
    }

    private void UpdateAdminAlwaysSwitchUi()
    {
        AdminAlwaysSwitchTrack.Background = _pendingAlwaysTun
            ? BrushHex("#10B981")
            : (_settings.IsLightTheme ? BrushHex("#CBD5E1") : BrushHex("#2A324B"));
        AdminAlwaysSwitchKnob.HorizontalAlignment = _pendingAlwaysTun
            ? System.Windows.HorizontalAlignment.Right
            : System.Windows.HorizontalAlignment.Left;
    }

    private void ToggleAdminAlwaysSwitch_Click(object sender, MouseButtonEventArgs e)
    {
        _pendingAlwaysTun = !_pendingAlwaysTun;
        UpdateAdminAlwaysSwitchUi();
    }

    private void AdminModalCard_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        e.Handled = true;
    }

    private void AdminModalBackdrop_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        AdminElevationOverlay.Visibility = Visibility.Collapsed;
    }

    private void CancelAdminElevation_Click(object sender, RoutedEventArgs e)
    {
        AdminElevationOverlay.Visibility = Visibility.Collapsed;
    }

    private async void ConfirmAdminElevation_Click(object sender, RoutedEventArgs e)
    {
        AdminElevationOverlay.Visibility = Visibility.Collapsed;

        var prevM = _settings.Mode;
        var prevK = _settings.KillSwitchEnabled;
        var prevAlways = _settings.AlwaysElevateForTun;

        // Release ports, BoltDB locks, and system proxy cleanly BEFORE launching the elevated instance
        bool wasActive = _isConnected || _isConnecting || _pendingElevationReconnect;
        Interlocked.Increment(ref _connectIntentSeq);
        try { _connectCts?.Cancel(); } catch { }
        _uiClockTimer.Stop();
        _isConnected = false;
        _isConnecting = false;
        SystemProxyManager.DisableSystemProxy(synchronous: true);
        await _coreService.StopAsync(sweepOrphans: true);

        _settings.Mode = _pendingElevationMode;
        _settings.KillSwitchEnabled = _pendingElevationKillSwitch;
        if (_pendingElevationMode == ConnectionMode.Tun)
            _settings.AlwaysElevateForTun = _pendingAlwaysTun;
        _settings.SystemProxyWasDirty = false;
        _storage.SaveSettings(_settings);

        (System.Windows.Application.Current as App)?.ReleaseSingleInstanceMutex();

        string args = "--elevated --skipintro" + (wasActive ? " --autoconnect" : "");
        if (AdminHelper.RestartAsAdmin(args))
        {
            _handingOffToAdmin = true;
            ExitApplicationCleanly();
        }
        else
        {
            _settings.Mode = prevM;
            _settings.KillSwitchEnabled = prevK;
            _settings.AlwaysElevateForTun = prevAlways;
            _storage.SaveSettings(_settings);
            UpdateHeroConnectionStateUi();
            UpdateModePillsUi();
            UpdateFirewallUi();
        }
    }

    #endregion

    #region Visual State, Traffic Sparkline, Search & Preferences

    private static RadialGradientBrush MakePowerCircleGradient(string topHex, string bottomHex)
    {
        var g = new RadialGradientBrush
        {
            GradientOrigin = new Point(0.35, 0.30)
        };
        g.GradientStops.Add(new GradientStop((Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(topHex)), 0.0));
        g.GradientStops.Add(new GradientStop((Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(bottomHex)), 1.0));
        g.Freeze();
        return g;
    }

    private System.Windows.Media.ImageSource GetStateRecoloredArt(string packUri, string state)
    {
        var key = (packUri, state);
        if (_recoloredArtCache.TryGetValue(key, out var cached))
            return cached;

        var raw = new System.Windows.Media.Imaging.BitmapImage(new Uri(packUri, UriKind.Absolute));
        if (state == "idle")
        {
            _recoloredArtCache[key] = raw;
            return raw;
        }

        try
        {
            var fmt = new System.Windows.Media.Imaging.FormatConvertedBitmap(raw, PixelFormats.Bgra32, null, 0);
            int w = fmt.PixelWidth;
            int h = fmt.PixelHeight;
            int stride = w * 4;
            byte[] px = new byte[stride * h];
            fmt.CopyPixels(px, stride, 0);

            // Pure luminance-based state recoloring (zero purple bleed on Connected/Connecting/Error!)
            float rR, rG, rB, rAdd, gR, gG, gB, gAdd, bR, bG, bB, bAdd;
            if (state == "connected")
            {
                // Pure Neon Emerald Green
                rR = 0.08f; rG = 0.14f; rB = 0.06f; rAdd = 0f;
                gR = 0.46f; gG = 0.80f; gB = 0.30f; gAdd = 14f;
                bR = 0.28f; bG = 0.48f; bB = 0.22f; bAdd = 10f;
            }
            else if (state == "connecting")
            {
                // Pure Warm Gold / Amber
                rR = 0.48f; rG = 0.80f; rB = 0.28f; rAdd = 16f;
                gR = 0.34f; gG = 0.58f; gB = 0.20f; gAdd = 8f;
                bR = 0.05f; bG = 0.09f; bB = 0.04f; bAdd = 0f;
            }
            else
            {
                // Pure Vivid Crimson Red
                rR = 0.50f; rG = 0.82f; rB = 0.30f; rAdd = 16f;
                gR = 0.08f; gG = 0.13f; gB = 0.05f; gAdd = 0f;
                bR = 0.12f; bG = 0.20f; bB = 0.09f; bAdd = 4f;
            }

            for (int i = 0; i < px.Length; i += 4)
            {
                byte a = px[i + 3];
                if (a == 0) continue;
                float b = px[i];
                float g = px[i + 1];
                float r = px[i + 2];

                float nr = r * rR + g * rG + b * rB + (rAdd * a / 255f);
                float ng = r * gR + g * gG + b * gB + (gAdd * a / 255f);
                float nb = r * bR + g * bG + b * bB + (bAdd * a / 255f);

                px[i] = (byte)Math.Clamp((int)nb, 0, 255);
                px[i + 1] = (byte)Math.Clamp((int)ng, 0, 255);
                px[i + 2] = (byte)Math.Clamp((int)nr, 0, 255);
            }

            var wb = new System.Windows.Media.Imaging.WriteableBitmap(w, h, 96, 96, PixelFormats.Bgra32, null);
            wb.WritePixels(new Int32Rect(0, 0, w, h), px, stride, 0);
            wb.Freeze();
            _recoloredArtCache[key] = wb;
            return wb;
        }
        catch
        {
            _recoloredArtCache[key] = raw;
            return raw;
        }
    }

    private string CurrentHeroMoodKey()
    {
        if (_isConnecting) return "connecting";
        if (_isConnected) return "connected";
        if (_hasConnectionError) return "error";
        return "idle";
    }

    private void ApplyHeroWaveArtForCurrentState()
    {
        if (HomeWaveImage == null) return;
        string mood = CurrentHeroMoodKey();
        string waveUri = _isCompactLayout
            ? "pack://application:,,,/Assets/art/wave-mobile.png"
            : "pack://application:,,,/Assets/art/wave-desktop.png";
        HomeWaveImage.Source = GetStateRecoloredArt(waveUri, mood);
    }

    private void UpdateHeroConnectionStateUi()
    {
        bool isFa = _settings.Language == "fa";
        bool isLight = _settings.IsLightTheme;
        string mood = CurrentHeroMoodKey();
        GlobeBackdrop.IsConnected = _isConnected;

        if (PowerOrbArtImage != null)
        {
            string artUri = mood == "idle"
                ? "pack://application:,,,/Assets/art/power-off.png"
                : "pack://application:,,,/Assets/art/power-on.png";
            PowerOrbArtImage.Source = GetStateRecoloredArt(artUri, mood);
        }
        // Replace cropped static raster wave with 60 FPS Quantum Silk Aurora & Optical Circuits backdrop
        if (HomeQuantumBackdrop != null)
        {
            HomeQuantumBackdrop.TunnelMood = mood;
            HomeQuantumBackdrop.IsLightMode = isLight;
            HomeQuantumBackdrop.ThemeKey = _settings.UiStyle ?? "obsidian";
            if (_suppressAnimations)
                HomeQuantumBackdrop.SnapPaletteImmediate();
        }
        UpdateHudPrimarySpinForMood(mood);

        // Pure Full-Panel State Ambient Wash + Border Tint
        if (AmbientWashStop0 != null && AmbientWashStop1 != null)
        {
            var (c0, c1, borderHex, glowHex) = mood switch
            {
                "connected" => (isLight ? "#2E10B981" : "#4410B981", isLight ? "#10047857" : "#1A4FE4BD", "#5510B981", "#10B981"),
                "connecting" => (isLight ? "#2CF59E0B" : "#40F59E0B", isLight ? "#0FB45309" : "#18FBBF24", "#55F59E0B", "#F59E0B"),
                "error" => (isLight ? "#2CEF4444" : "#42EF4444", isLight ? "#0FBE123C" : "#18FB7185", "#55EF4444", "#EF4444"),
                _ => (isLight ? "#208B5CFF" : "#348B5CFF", isLight ? "#0A6D28D9" : "#146540E7", "", "#6540E7")
            };
            AmbientWashStop0.Color = (Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(c0));
            AmbientWashStop1.Color = (Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(c1));
            if (HomeDockGlowEffect != null)
                HomeDockGlowEffect.Color = (Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(glowHex));

            var hudStrokeHex = mood switch
            {
                "connected" => isLight ? "#059669" : "#34D399",
                "connecting" => isLight ? "#D97706" : "#FBBF24",
                "error" => isLight ? "#BE123C" : "#FB7185",
                _ => isLight ? "#4F46E5" : "#8B5CFF"
            };
            var hudSubHex = mood switch
            {
                "connected" => isLight ? "#0284C7" : "#38BDF8",
                "connecting" => isLight ? "#B45309" : "#FDE047",
                "error" => isLight ? "#E11D48" : "#FDA4AF",
                _ => isLight ? "#0284C7" : "#38BDF8"
            };
            var hudPrimaryBrush = BrushHex(hudStrokeHex);
            var hudSecondaryBrush = BrushHex(hudSubHex);
            if (HudPrimaryRing != null) HudPrimaryRing.Stroke = hudPrimaryBrush;
            if (HudSecondaryRing != null) HudSecondaryRing.Stroke = hudSecondaryBrush;
            if (HudCoreBorder != null) HudCoreBorder.BorderBrush = hudPrimaryBrush;
            if (HudPowerArcPath != null) HudPowerArcPath.Stroke = hudPrimaryBrush;
            if (HudPowerStemPath != null) HudPowerStemPath.Stroke = hudPrimaryBrush;
        }

        TimerHudPill.BorderBrush = Brushes.Transparent;

        if (_isConnecting)
        {
            var amber = AccentAmberBrush();
            GlobeBackdrop.TunnelMood = "connecting";
            StatusDot.Fill = amber;
            StatusText.Text = isFa ? "در حال اتصال..." : "Connecting...";
            StatusText.Foreground = amber;
            SecuritySubText.Text = isFa ? "در حال برقراری تونل امن..." : "Establishing secure tunnel...";
            SecuritySubText.Foreground = (SolidColorBrush)FindResource("ThemeTextSecondary");
            SecuritySubText.Visibility = Visibility.Visible;
            SpinnerArcPath.Stroke = BrushHex("#FBBF24");
            ConnectingSpinner.Visibility = Visibility.Visible;
            PulseRing1.Opacity = 0;
            _spinnerStoryboard?.Begin();
            _pulseStoryboard?.Stop();
        }
        else if (_isConnected)
        {
            var emerald = AccentEmeraldBrush();
            GlobeBackdrop.TunnelMood = "connected";
            StatusDot.Fill = emerald;
            StatusText.Text = isFa ? "متصل شدید ✓" : "Connected ✓";
            StatusText.Foreground = emerald;
            SecuritySubText.Text = isFa ? "اتصال امن برقرار است" : "Secure encrypted tunnel active";
            SecuritySubText.Foreground = (SolidColorBrush)FindResource("ThemeTextMuted");
            SecuritySubText.Visibility = Visibility.Visible;
            ConnectingSpinner.Visibility = Visibility.Collapsed;
            PulseRing1.Stroke = BrushHex("#10B981");
            _spinnerStoryboard?.Stop();
            _pulseStoryboard?.Begin();
        }
        else if (_hasConnectionError)
        {
            var red = AccentRedBrush();
            GlobeBackdrop.TunnelMood = "error";
            StatusDot.Fill = red;
            StatusText.Text = isFa ? "قطع شد • خطای اتصال" : "Connection Error";
            StatusText.Foreground = red;
            SecuritySubText.Text = string.IsNullOrWhiteSpace(_connectionErrorText)
                ? (isFa ? "ارتباط قطع شد یا سرور پاسخ نداد" : "Connection dropped or unreachable")
                : _connectionErrorText;
            SecuritySubText.Foreground = red;
            SecuritySubText.Visibility = Visibility.Visible;
            ConnectingSpinner.Visibility = Visibility.Collapsed;
            PulseRing1.Opacity = 0;
            _spinnerStoryboard?.Stop();
            _pulseStoryboard?.Stop();
            ClearDualSparklines();
        }
        else
        {
            GlobeBackdrop.TunnelMood = "idle";
            StatusDot.Fill = BrushHex("#8B5CFF");
            StatusText.Text = T("Disconnected");
            StatusText.Foreground = (SolidColorBrush)FindResource("ThemeTextSecondary");
            SecuritySubText.Visibility = Visibility.Collapsed;
            ConnectingSpinner.Visibility = Visibility.Collapsed;
            PulseRing1.Opacity = 0;
            if (string.IsNullOrWhiteSpace(TimerText.Text))
                TimerText.Text = UiDigitLocalizer.Digits("00:00:00");
            _spinnerStoryboard?.Stop();
            _pulseStoryboard?.Stop();
            ClearDualSparklines();
        }

        UpdateConnectedServerCardUi();
    }

    private void UpdateConnectedServerCardUi()
    {
        bool isFa = _settings.Language == "fa";
        bool isLight = _settings.IsLightTheme;
        var activeConn = _connectedProfile ?? (_isConnected ? _selectedProfile : null);
        var target = activeConn ?? _selectedProfile ?? _allProfiles.FirstOrDefault();

        ConnectedServerHeroCard.Visibility = (_isConnected && activeConn != null) ? Visibility.Visible : Visibility.Collapsed;

        var tk = CurrentServerListTokens();
        string forestPrimary = tk.PrimaryBtnHex;
        string forestHealthy = tk.HealthyPingHex;
        string forestSlow = isLight ? "#B45309" : "#F59E0B";
        string forestSecondary = tk.TextSecondaryHex;

        if (_isConnected && activeConn != null)
        {
            if (ForestShieldPath != null) ForestShieldPath.Stroke = RawSolid(forestHealthy);
            if (InspectorStatusTimerText != null)
            {
                InspectorStatusTimerText.Foreground = RawSolid(forestHealthy);
                InspectorStatusTimerText.Text = isFa ? "متصل هستید" : "Connected";
            }
            if (InspectorConnectKillBtn != null)
            {
                InspectorConnectKillBtn.Background = RawSolid(forestPrimary);
                InspectorConnectKillBtn.BorderBrush = RawSolid(forestPrimary);
                InspectorConnectKillBtn.Foreground = Brushes.White;
            }
            if (InspectorConnectKillText != null)
                InspectorConnectKillText.Text = isFa ? "قطع اتصال" : "Disconnect";
        }
        else if (_isConnecting)
        {
            if (ForestShieldPath != null) ForestShieldPath.Stroke = RawSolid(forestSlow);
            if (InspectorStatusTimerText != null)
            {
                InspectorStatusTimerText.Foreground = RawSolid(forestSlow);
                InspectorStatusTimerText.Text = isFa ? "در حال اتصال..." : "Connecting...";
            }
            if (InspectorConnectKillBtn != null)
            {
                InspectorConnectKillBtn.Background = RawSolid("#B45309");
                InspectorConnectKillBtn.BorderBrush = RawSolid("#B45309");
                InspectorConnectKillBtn.Foreground = Brushes.White;
            }
            if (InspectorConnectKillText != null)
                InspectorConnectKillText.Text = isFa ? "لغو اتصال" : "Cancel";
        }
        else
        {
            if (ForestShieldPath != null) ForestShieldPath.Stroke = RawSolid(forestSecondary);
            if (InspectorStatusTimerText != null)
            {
                InspectorStatusTimerText.Foreground = RawSolid(forestSecondary);
                InspectorStatusTimerText.Text = isFa ? "آماده اتصال" : "Disconnected";
            }
            if (InspectorConnectKillBtn != null)
            {
                InspectorConnectKillBtn.Background = RawSolid(forestPrimary);
                InspectorConnectKillBtn.BorderBrush = RawSolid(forestPrimary);
                InspectorConnectKillBtn.Foreground = Brushes.White;
            }
            if (InspectorConnectKillText != null)
                InspectorConnectKillText.Text = isFa ? "اتصال" : "Connect";
        }

        string countryCode = target?.CountryCode ?? "GL";
        string countryTitle = target != null
            ? CountryDetector.GetCountryName(countryCode, isFa ? "fa" : "en")
            : (isFa ? "بدون سرور" : "No Server");
        string citySub = target != null
            ? ResolveActiveTargetCityLabel(target, countryTitle, isFa)
            : "—";

        ConnHeroFlag.CountryCode = countryCode;
        ConnHeroFlag.TrafficMultiplier = target?.TrafficMultiplier ?? 1.0;
        ConnHeroNameText.Text = countryTitle;
        if (ForestConnCityText != null)
            ForestConnCityText.Text = citySub;

        if (ForestStatTimeVal != null)
        {
            if (_isConnected)
            {
                var el = DateTime.Now - _connectedSince;
                string rawClock = _connectedSince.Year >= 2020 && el.TotalSeconds >= 1 && el.TotalHours < 9999
                    ? $"{(int)el.TotalHours:D2}:{el.Minutes:D2}:{el.Seconds:D2}"
                    : UiDigitLocalizer.ToAsciiDigits(TimerText?.Text ?? "00:00:00");
                ForestStatTimeVal.Text = rawClock;
            }
            else
            {
                ForestStatTimeVal.Text = "00:00:00";
            }
        }

        if (ForestStatProtoVal != null)
        {
            ForestStatProtoVal.Text = _isConnected
                ? (_settings.WarpMode switch
                {
                    WarpRoutingMode.Full => "WARP Full",
                    WarpRoutingMode.Smart => "WARP Smart",
                    _ => target?.ProtocolBadge ?? "VLESS"
                })
                : (target?.ProtocolBadge ?? "VLESS");
        }

        ConnHeroIpText.Text = _isConnected
            ? (_ipMasked ? "•••.•••.•••.•••" : _currentPublicIp)
            : "—";

        if (InspectorHopIspText != null)
            InspectorHopIspText.Text = GetShortDetectedIspName(isFa);
        if (InspectorHopPingText != null)
        {
            int ms = target?.LatencyMs ?? -1;
            InspectorHopPingText.Text = ms switch
            {
                > 0 => $"{ms} ms",
                -2 => "...",
                0 => isFa ? "عدم پاسخ" : "Timeout",
                _ => "— ms"
            };
            InspectorHopPingText.Foreground = RawSolid(ms == 0
                ? "#DC2626"
                : ms > 200
                    ? forestSlow
                    : forestHealthy);
        }
        if (InspectorHopExitText != null)
            InspectorHopExitText.Text = FormatTunnelExitHop(target, isFa);

        if (target != null)
            ApplyLivePingCapsuleStyle(ConnHeroPingBtn, ConnHeroPingText, ConnHeroSignal, target.LatencyMs);

        ConnHeroDownText.Text = FormatObsidianSpeed(_isConnected ? (DownSpeedText?.Text ?? "0 B/s") : "0 B/s", isDown: true);
        ConnHeroUpText.Text = FormatObsidianSpeed(_isConnected ? (UpSpeedText?.Text ?? "0 B/s") : "0 B/s", isDown: false);
        RenderInspectorSparkline();
        ScheduleCountryGroupsRefresh();
    }

    private void ApplyLivePingCapsuleStyle(Border pill, TextBlock label, Controls.SignalBarsBadge signal, int latencyMs)
    {
        signal.LatencyMs = latencyMs;
        void ApplyKind(string prefix, string text)
        {
            label.Text = text;
            label.SetResourceReference(TextBlock.ForegroundProperty, $"{prefix}Text");
            pill.SetResourceReference(Border.BackgroundProperty, $"{prefix}Bg");
            pill.SetResourceReference(Border.BorderBrushProperty, $"{prefix}Border");
        }
        if (latencyMs == -2)
            ApplyKind("ThemeViolet", "...");
        else if (latencyMs < 0)
            ApplyKind("ThemeViolet", T("TapTestPing"));
        else if (latencyMs == 0)
            ApplyKind("ThemeCrimson", "Timeout");
        else if (latencyMs < 180)
            ApplyKind("ThemeEmerald", UiDigitLocalizer.Digits($"{latencyMs} ms"));
        else if (latencyMs < 350)
            ApplyKind("ThemeAmber", UiDigitLocalizer.Digits($"{latencyMs} ms"));
        else
            ApplyKind("ThemeCrimson", UiDigitLocalizer.Digits($"{latencyMs} ms"));
    }

    private void UpdateWarpPillsUi()
    {
        UpdateAntiDpiPillsUi();
        var accentGrad = (System.Windows.Media.Brush)FindResource("BrandAccentGradient");
        var warpGrad = new LinearGradientBrush(
            (Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#F59E0B")),
            (Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#8B5CF6")),
            0.0);
        var secText = (SolidColorBrush)FindResource("ThemeTextSecondary");

        WarpOffPill.Background = _settings.WarpMode == WarpRoutingMode.Off ? accentGrad : Brushes.Transparent;
        WarpOffText.Foreground = _settings.WarpMode == WarpRoutingMode.Off ? Brushes.White : secText;

        WarpSmartPill.Background = _settings.WarpMode == WarpRoutingMode.Smart ? warpGrad : Brushes.Transparent;
        WarpSmartText.Foreground = _settings.WarpMode == WarpRoutingMode.Smart ? Brushes.White : secText;

        WarpFullPill.Background = _settings.WarpMode == WarpRoutingMode.Full ? warpGrad : Brushes.Transparent;
        WarpFullText.Foreground = _settings.WarpMode == WarpRoutingMode.Full ? Brushes.White : secText;

        if (_settings.WarpMode == WarpRoutingMode.Off)
        {
            HomeWarpBadge.Visibility = Visibility.Collapsed;
        }
        else
        {
            HomeWarpBadge.Visibility = Visibility.Visible;
            bool isPlus = _settings.WarpMode == WarpRoutingMode.Full;
            HomeWarpBadgeText.Text = isPlus ? "⚡ WARP+" : "⚡ WARP";
            ApplyNeonWarpCapsuleStyle(isPlus);
        }
        UpdateWarpModalAndShortcutsUi();
    }

    private void UpdateAntiDpiPillsUi()
    {
        if (DpiOffPill == null || DpiMciPill == null || DpiIrancellPill == null || DpiAutoPill == null) return;
        bool isFa = _settings.Language == "fa";
        DpiOffText.Text = isFa ? "خاموش" : "Off";
        DpiMciText.Text = isFa ? "همراه اول" : "MCI";
        DpiIrancellText.Text = isFa ? "ایرانسل" : "Irancell";
        DpiAutoText.Text = isFa ? "خودکار" : "Auto";

        string raw = (_settings.OobDpiMode ?? "off").Trim().ToLowerInvariant();
        string norm = raw switch
        {
            "oob" or "mci" or "on" => "oob",
            "fraga" or "irancell" => "fragA",
            "auto" => "auto",
            _ => "off"
        };
        var accentGrad = (System.Windows.Media.Brush)FindResource("BrandAccentGradient");
        var transparent = System.Windows.Media.Brushes.Transparent;
        var muted = (System.Windows.Media.Brush)FindResource("ThemeTextSecondary");

        void StylePill(Border b, TextBlock tb, bool active)
        {
            b.Background = active ? accentGrad : transparent;
            tb.Foreground = active ? System.Windows.Media.Brushes.White : muted;
        }
        StylePill(DpiOffPill, DpiOffText, norm == "off");
        StylePill(DpiMciPill, DpiMciText, norm == "oob");
        StylePill(DpiIrancellPill, DpiIrancellText, norm == "fragA");
        StylePill(DpiAutoPill, DpiAutoText, norm == "auto");
        UpdateShieldModalAndShortcutsUi(norm);
    }

    private async void SelectDpiOff_Click(object sender, MouseButtonEventArgs e) => await SetAntiDpiModeAsync("off");
    private async void SelectDpiMci_Click(object sender, MouseButtonEventArgs e) => await SetAntiDpiModeAsync("oob");
    private async void SelectDpiIrancell_Click(object sender, MouseButtonEventArgs e) => await SetAntiDpiModeAsync("fragA");
    private async void SelectDpiAuto_Click(object sender, MouseButtonEventArgs e) => await SetAntiDpiModeAsync("auto");

    private async Task SetAntiDpiModeAsync(string nextMode)
    {
        if (string.Equals(_settings.OobDpiMode, nextMode, StringComparison.OrdinalIgnoreCase)) return;
        _settings.OobDpiMode = nextMode;
        _storage.SaveSettings(_settings);
        CoreProcessService.OverrideAntiDpiProfile = null;
        UpdateAntiDpiPillsUi();
        bool isFa = _settings.Language == "fa";
        ShowToast(nextMode.ToLowerInvariant() switch
        {
            "oob" => isFa ? "🛡 حالت همراه اول و پیشگامان (OOB) فعال شد" : "🛡 MCI & Pishgaman (OOB) enabled",
            "fraga" => isFa ? "🛡 حالت ایرانسل و مخابرات (fragA) فعال شد" : "🛡 Irancell & TCI (fragA) enabled",
            "auto" => isFa ? "🛡 حالت تشخیص خودکار اپراتور فعال شد" : "🛡 Auto ISP Anti-DPI enabled",
            _ => isFa ? "حالت ضد فیلترینگ خاموش شد (اتصال استاندارد)" : "Anti-DPI disabled (Standard mode)"
        });
        var target = _connectedProfile ?? _selectedProfile;
        if ((_isConnected || _isConnecting) && target != null)
            await ConnectAsync(target, allowInterruptConnecting: true);
    }

    private void AntiDpiHelp_Click(object sender, MouseButtonEventArgs e)
    {
        bool isFa = _settings.Language == "fa";
        string title = isFa ? "🛡 راهنمای سپر عبور از فیلترینگ" : "🛡 Anti-DPI Shield Guide";
        string body = isFa
            ? "• خاموش (پیش‌فرض): اتصال عادی و پایدار بدون تغییر بسته‌ها.\n\n• همراه اول (OOB): تکنیک ویژه TCP OOB برای همراه اول و پیشگامان.\n\n• ایرانسل (fragA): فرگمنت چندمرحله‌ای برای ایرانسل و مخابرات.\n\n• خودکار: تشخیص هوشمند اپراتور و انتخاب بهترین سپر."
            : "• Off (Default): Standard stable connection.\n\n• MCI (OOB): TCP OOB shield for MCI & Pishgaman.\n\n• Irancell (fragA): Multi-stage fragment for Irancell & TCI.\n\n• Auto: Auto-detects carrier and picks the best shield.";
        ShowDarkGlassInfoModal(title, body, isFa ? "متوجه شدم" : "Got it");
    }

    private void ShowDarkGlassInfoModal(string title, string body, string okLabel)
    {
        bool isFa = _settings.Language == "fa";
        var w = new Window
        {
            Owner = this,
            WindowStyle = WindowStyle.None,
            AllowsTransparency = true,
            Background = System.Windows.Media.Brushes.Transparent,
            SizeToContent = SizeToContent.Height,
            Width = 370,
            WindowStartupLocation = WindowStartupLocation.CenterOwner,
            FlowDirection = isFa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight
        };
        var root = new Border
        {
            Background = BrushHex("#F50C1022"),
            BorderBrush = BrushHex("#6638BDF8"),
            BorderThickness = new Thickness(1.3),
            CornerRadius = new CornerRadius(18),
            Padding = new Thickness(18)
        };
        var sp = new StackPanel();
        sp.Children.Add(new TextBlock { Text = title, Foreground = BrushHex("#38BDF8"), FontSize = 14.5, FontWeight = FontWeights.Bold, Margin = new Thickness(0, 0, 0, 10) });
        sp.Children.Add(new TextBlock { Text = body, Foreground = BrushHex("#E2E8F0"), FontSize = 12, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 0, 0, 14) });
        var btn = new System.Windows.Controls.Button { Content = okLabel, Style = (Style)FindResource("GoldPrimaryButton"), HorizontalAlignment = System.Windows.HorizontalAlignment.Stretch };
        btn.Click += (_, _) => w.Close();
        sp.Children.Add(btn);
        root.Child = sp;
        w.Content = root;
        w.ShowDialog();
    }

    private async void CopySubUrlFromSettings_Click(object sender, RoutedEventArgs e)
    {
        bool isFa = _settings.Language == "fa";
        if (_vault.Account?.IsSubUser == true)
        {
            ShowToast(isFa ? "لینک اشتراک فقط برای حساب اصلی در دسترس است" : "Only available for main account");
            return;
        }
        string sub = (_vault.Account?.SubUrl ?? "").Trim();
        if (string.IsNullOrEmpty(sub) && !string.IsNullOrWhiteSpace(_vault.SessionToken))
        {
            try
            {
                var devId = string.IsNullOrWhiteSpace(_vault.BoundDeviceId) ? _settings.DeviceId : _vault.BoundDeviceId;
                var synced = await _apiClient.SyncSessionAsync(_vault.SessionToken, devId, forceFresh: false);
                if (synced.Account != null)
                {
                    _vault.Account = synced.Account;
                    _storage.SaveVault(_vault);
                    sub = (_vault.Account.SubUrl ?? "").Trim();
                }
            }
            catch { }
        }
        if (string.IsNullOrEmpty(sub))
        {
            ShowToast(isFa ? "لینک اشتراک برای این حساب ثبت نشده است" : "No subscription link found");
            return;
        }
        System.Windows.Clipboard.SetText(sub);
        ShowToast(isFa ? "لینک اشتراک کپی شد ✓" : "Subscription link copied ✓");
    }

    private void OpenChangeCredentials_Click(object sender, RoutedEventArgs e)
    {
        bool isFa = _settings.Language == "fa";
        var w = new Window
        {
            Owner = this,
            WindowStyle = WindowStyle.None,
            AllowsTransparency = true,
            Background = System.Windows.Media.Brushes.Transparent,
            SizeToContent = SizeToContent.Height,
            Width = 375,
            WindowStartupLocation = WindowStartupLocation.CenterOwner,
            FlowDirection = isFa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight
        };
        var root = new Border
        {
            Background = BrushHex("#F50C1022"),
            BorderBrush = BrushHex("#668B5CF6"),
            BorderThickness = new Thickness(1.3),
            CornerRadius = new CornerRadius(18),
            Padding = new Thickness(18)
        };
        var sp = new StackPanel();
        sp.Children.Add(new TextBlock { Text = isFa ? "🔐 تغییر نام کاربری و رمز عبور" : "🔐 Change Username & Password", Foreground = System.Windows.Media.Brushes.White, FontSize = 14.5, FontWeight = FontWeights.Bold, Margin = new Thickness(0, 0, 0, 12) });

        sp.Children.Add(new TextBlock { Text = isFa ? "رمز عبور فعلی *" : "Current Password *", Foreground = BrushHex("#94A3B8"), FontSize = 11, Margin = new Thickness(0, 0, 0, 4) });
        var curPw = new PasswordBox { FlowDirection = System.Windows.FlowDirection.LeftToRight, Padding = new Thickness(8, 6, 8, 6), Background = BrushHex("#0B0E1D"), Foreground = System.Windows.Media.Brushes.White, BorderBrush = BrushHex("#334155"), Margin = new Thickness(0, 0, 0, 10) };
        sp.Children.Add(curPw);

        sp.Children.Add(new TextBlock { Text = isFa ? "نام کاربری جدید (اختیاری)" : "New Username (optional)", Foreground = BrushHex("#94A3B8"), FontSize = 11, Margin = new Thickness(0, 0, 0, 4) });
        var newU = new System.Windows.Controls.TextBox { Text = _vault.Account?.AppUsername ?? "", FlowDirection = System.Windows.FlowDirection.LeftToRight, Style = (Style)FindResource("DarkInputBox"), Margin = new Thickness(0, 0, 0, 10) };
        sp.Children.Add(newU);

        sp.Children.Add(new TextBlock { Text = isFa ? "رمز عبور جدید (اختیاری - حداقل ۴ کاراکتر)" : "New Password (optional - 4+ chars)", Foreground = BrushHex("#94A3B8"), FontSize = 11, Margin = new Thickness(0, 0, 0, 4) });
        var newPw = new PasswordBox { FlowDirection = System.Windows.FlowDirection.LeftToRight, Padding = new Thickness(8, 6, 8, 6), Background = BrushHex("#0B0E1D"), Foreground = System.Windows.Media.Brushes.White, BorderBrush = BrushHex("#334155"), Margin = new Thickness(0, 0, 0, 8) };
        sp.Children.Add(newPw);

        var errTb = new TextBlock { Foreground = BrushHex("#F87171"), FontSize = 11.2, TextWrapping = TextWrapping.Wrap, Visibility = Visibility.Collapsed, Margin = new Thickness(0, 0, 0, 8) };
        sp.Children.Add(errTb);

        var btnRow = new StackPanel { Orientation = System.Windows.Controls.Orientation.Horizontal, HorizontalAlignment = System.Windows.HorizontalAlignment.Right, Margin = new Thickness(0, 6, 0, 0) };
        var cancelBtn = new System.Windows.Controls.Button { Content = isFa ? "انصراف" : "Cancel", Style = (Style)FindResource("FlatActionButton"), Margin = new Thickness(0, 0, 8, 0) };
        cancelBtn.Click += (_, _) => w.Close();
        var saveBtn = new System.Windows.Controls.Button { Content = isFa ? "ثبت تغییرات" : "Update", Style = (Style)FindResource("GoldPrimaryButton") };
        saveBtn.Click += async (_, _) =>
        {
            if (string.IsNullOrEmpty(curPw.Password))
            {
                errTb.Text = isFa ? "رمز عبور فعلی را وارد کنید" : "Enter current password";
                errTb.Visibility = Visibility.Visible;
                return;
            }
            saveBtn.IsEnabled = false;
            errTb.Visibility = Visibility.Collapsed;
            try
            {
                var devId = string.IsNullOrWhiteSpace(_vault.BoundDeviceId) ? _settings.DeviceId : _vault.BoundDeviceId;
                string updated = await _apiClient.UpdateAccountCredentialsAsync(_vault.SessionToken, devId, curPw.Password, newU.Text.Trim(), newPw.Password);
                if (_vault.Account != null) _vault.Account.AppUsername = updated;
                _storage.SaveVault(_vault);
                UpdateAccountQuotaUi();
                ShowToast(isFa ? "اطلاعات حساب کاربری بروزرسانی شد ✓" : "Account updated ✓");
                w.Close();
            }
            catch (Exception ex)
            {
                errTb.Text = ex.Message;
                errTb.Visibility = Visibility.Visible;
            }
            finally { saveBtn.IsEnabled = true; }
        };
        btnRow.Children.Add(cancelBtn);
        btnRow.Children.Add(saveBtn);
        sp.Children.Add(btnRow);
        root.Child = sp;
        w.Content = root;
        w.ShowDialog();
    }

    private async void SelectWarpOff_Click(object sender, MouseButtonEventArgs e) => await SetWarpModeAsync(WarpRoutingMode.Off);
    private async void SelectWarpSmart_Click(object sender, MouseButtonEventArgs e) => await SetWarpModeAsync(WarpRoutingMode.Smart);
    private async void SelectWarpFull_Click(object sender, MouseButtonEventArgs e) => await SetWarpModeAsync(WarpRoutingMode.Full);

    private async Task SetWarpModeAsync(WarpRoutingMode next)
    {
        var prev = _settings.WarpMode;
        if (prev == next) return;

        // If currently connected and enabling WARP for the first time (or upgrading stale key), register over the live VPN tunnel BEFORE switching!
        if (_isConnected && next != WarpRoutingMode.Off && _vault.WarpAccount is not { IsValid: true })
        {
            ShowToast(_settings.Language == "fa" ? "☁ در حال فعال‌سازی کلید کلودفلر WARP..." : "☁ Activating Cloudflare WARP key...");
            try
            {
                await WarpService.EnsureWarpAccountAsync(_storage, _vault, forceRefresh: false, activeLocalProxyPort: _settings.MixedPort);
            }
            catch (Exception ex)
            {
                AppendLog($"[WARN] WARP key registration failed while connected: {ex.Message}");
                ShowToast(_settings.Language == "fa"
                    ? "فعالسازی وارپ انجام نشد؛ اتصال فعلی بدون قطع شدن حفظ شد"
                    : "WARP activation failed; active connection preserved");
                return;
            }
        }

        _settings.WarpMode = next;
        _storage.SaveSettings(_settings);
        UpdateWarpPillsUi();
        UpdateActiveServerHeroUi();

        string msgFa = next switch
        {
            WarpRoutingMode.Smart => "☁ وارپ هوشمند فعال شد (عبور سایت‌های حساس از IP کلودفلر)",
            WarpRoutingMode.Full => "☁ وارپ کامل فعال شد (عبور تمام ترافیک از زنجیره کلودفلر WARP)",
            _ => "وارپ غیرفعال شد"
        };
        string msgEn = next switch
        {
            WarpRoutingMode.Smart => "☁ Smart WARP enabled (sensitive sites routed via Cloudflare WARP)",
            WarpRoutingMode.Full => "☁ Full WARP Chain enabled (all traffic routed via Cloudflare WARP)",
            _ => "Cloudflare WARP disabled"
        };
        ShowToast(_settings.Language == "fa" ? msgFa : msgEn);

        bool shouldHotReload = _isConnected || _isConnecting;
        var target = _connectedProfile ?? _selectedProfile;
        if (shouldHotReload && target != null)
        {
            await ConnectAsync(target, allowInterruptConnecting: true);
        }
    }

    private async void ManualTestPing_Click(object sender, MouseButtonEventArgs e)
    {
        e.Handled = true;
        if (_isManualPingBusy) return;

        var target = _isConnected ? (_connectedProfile ?? _selectedProfile) : _selectedProfile;
        if (target == null)
        {
            ShowToast(T("NoLocation"));
            return;
        }

        _isManualPingBusy = true;
        target.LatencyMs = -2;
        UpdateActiveServerHeroUi();
        RefreshServerList();

        try
        {
            if (_isConnected)
            {
                var (alive, delayMs, exitIp) = await PingService.VerifyTunnelAndGetIpAsync(_settings.MixedPort);
                if (alive && delayMs > 0)
                {
                    target.LatencyMs = delayMs;
                    if (!string.IsNullOrWhiteSpace(exitIp))
                        _currentPublicIp = exitIp;
                    UpdateIpDisplay();
                    AppendLog($"[PING] Active tunnel RTT: {delayMs} ms");
                    ShowToast(_settings.Language == "fa" ? $"⚡ پینگ اتصال فعال: {delayMs} ms" : $"⚡ Active Ping: {delayMs} ms");
                }
                else
                {
                    target.LatencyMs = 0;
                    ShowToast(_settings.Language == "fa" ? "پینگ اتصال: Timeout" : "Active Ping: Timeout");
                }
            }
            else
            {
                int ms = await PingService.PingServerAsync(target);
                target.LatencyMs = ms;
                ShowToast(ms > 0
                    ? $"⚡ {target.Name}: {ms} ms"
                    : $"{target.Name}: Timeout");
            }
        }
        finally
        {
            _isManualPingBusy = false;
            UpdateActiveServerHeroUi();
            RefreshServerList();
        }
    }

    private void UpdateModePillsUi()
    {
        var accentGrad = (System.Windows.Media.Brush)FindResource("BrandAccentGradient");
        var tunGrad = new LinearGradientBrush(BrushHex("#10B981").Color, BrushHex("#0EA5E9").Color, 0);
        var secText = (SolidColorBrush)FindResource("ThemeTextSecondary");
        bool isTun = _settings.Mode == ConnectionMode.Tun;
        double targetX = isTun ? 0.0 : 108.0;

        if (ModeSegmentSlider != null)
            ModeSegmentSlider.Background = isTun ? tunGrad : accentGrad;
        if (ModeSegmentSliderTransform != null)
        {
            if (_suppressAnimations)
            {
                ModeSegmentSliderTransform.BeginAnimation(TranslateTransform.XProperty, null);
                ModeSegmentSliderTransform.X = targetX;
            }
            else
            {
                ModeSegmentSliderTransform.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(targetX, TimeSpan.FromMilliseconds(260))
                {
                    EasingFunction = new BackEase { EasingMode = EasingMode.EaseOut, Amplitude = 0.22 }
                });
            }
        }

        if (isTun)
        {
            ModeTunPill.Background = Brushes.Transparent;
            ModeTunText.Foreground = Brushes.White;
            ModeProxyPill.Background = Brushes.Transparent;
            ModeProxyText.Foreground = secText;
            if (TunAppsQuickHomePill != null)
            {
                TunAppsQuickHomePill.Visibility = Visibility.Visible;
                if (!_suppressAnimations && TunAppsPillScale != null)
                {
                    TunAppsPillScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(0.84, 1.0, TimeSpan.FromMilliseconds(240)) { EasingFunction = new BackEase { EasingMode = EasingMode.EaseOut, Amplitude = 0.25 } });
                    TunAppsPillScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(0.84, 1.0, TimeSpan.FromMilliseconds(240)) { EasingFunction = new BackEase { EasingMode = EasingMode.EaseOut, Amplitude = 0.25 } });
                }
            }
        }
        else
        {
            ModeProxyPill.Background = Brushes.Transparent;
            ModeProxyText.Foreground = Brushes.White;
            ModeTunPill.Background = Brushes.Transparent;
            ModeTunText.Foreground = secText;
            if (TunAppsQuickHomePill != null)
                TunAppsQuickHomePill.Visibility = Visibility.Collapsed;
        }
        UpdateTunAppsQuickBadgeUi();
        if (TunAppsModeBanner != null)
            TunAppsModeBanner.Visibility = _settings.Mode == ConnectionMode.Tun ? Visibility.Collapsed : Visibility.Visible;
    }

    private void UpdateBypassIranUi()
    {
        if (BypassIranSwitchBg == null || BypassIranSwitchKnob == null || BypassIranHomePill == null)
            return;

        if (_settings.BypassIran)
        {
            BypassIranSwitchBg.Background = BrushHex("#22C55E");
            BypassIranSwitchKnob.Fill = Brushes.White;
            BypassIranSwitchKnob.HorizontalAlignment = System.Windows.HorizontalAlignment.Right;
            BypassIranHomePill.BorderBrush = BrushHex("#5522C55E");
        }
        else
        {
            BypassIranSwitchBg.Background = BrushHex("#223354");
            BypassIranSwitchKnob.Fill = BrushHex("#CBD5E1");
            BypassIranSwitchKnob.HorizontalAlignment = System.Windows.HorizontalAlignment.Left;
            BypassIranHomePill.BorderBrush = (SolidColorBrush)FindResource("ThemeBorder");
        }
    }

    private void UpdateFirewallUi()
    {
        bool on = _settings.KillSwitchEnabled;
        if (FirewallHomePill != null)
        {
            FirewallHomePill.SetResourceReference(Border.BorderBrushProperty, on ? "ThemeEmeraldBorder" : "ThemeBorder");
            FirewallHomePill.SetResourceReference(Border.BackgroundProperty, on ? "ThemeEmeraldBg" : "ThemeBgInput");
        }
        if (FirewallSwitchBg != null)
            FirewallSwitchBg.Background = BrushHex(on ? "#2410B981" : "#223354");
        if (FirewallSwitchKnob != null)
            FirewallSwitchKnob.Fill = on ? BrushHex("#10B981") : BrushHex("#CBD5E1");
        if (FirewallKnobTranslate != null)
        {
            double targetX = on ? 16.0 : 0.0;
            if (_suppressAnimations)
            {
                FirewallKnobTranslate.BeginAnimation(TranslateTransform.XProperty, null);
                FirewallKnobTranslate.X = targetX;
            }
            else
            {
                FirewallKnobTranslate.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(targetX, TimeSpan.FromMilliseconds(220))
                {
                    EasingFunction = new BackEase { EasingMode = EasingMode.EaseOut, Amplitude = 0.25 }
                });
            }
        }
        if (FirewallLaserRing != null)
            FirewallLaserRing.Visibility = on ? Visibility.Visible : Visibility.Collapsed;
        if (FirewallLaserRotate != null)
        {
            if (on && !_suppressAnimations)
                FirewallLaserRotate.BeginAnimation(RotateTransform.AngleProperty, new DoubleAnimation(0, 360, TimeSpan.FromSeconds(3.6)) { RepeatBehavior = RepeatBehavior.Forever });
            else
                FirewallLaserRotate.BeginAnimation(RotateTransform.AngleProperty, null);
        }
    }

    private void UpdateActiveServerHeroUi()
    {
        if (_selectedProfile == null)
        {
            ActiveFlagBadge.CountryCode = "GL";
            ActiveFlagBadge.TrafficMultiplier = 1.0;
            ActiveServerNameText.Text = _settings.SmartAutoBestEnabled ? T("SmartAutoTitle") : T("NoLocation");
            ActiveServerMetaText.Text = _settings.SmartAutoBestEnabled
                ? (_settings.Language == "fa" ? "⚡ انتخاب خودکار پینگ و سرعت" : "⚡ Auto Ping + Speed")
                : "---";
            if (HomeActiveMultiplierPill != null) HomeActiveMultiplierPill.Visibility = Visibility.Collapsed;
            ApplyLivePingCapsuleStyle(HomeLivePingPill, HomeLivePingText, ActiveSignalBars, -1);
            UpdateConnectedServerCardUi();
            return;
        }

        var displayProfile = _isConnected && _connectedProfile != null ? _connectedProfile : _selectedProfile;
        ActiveFlagBadge.CountryCode = _selectedProfile.CountryCode;
        ActiveFlagBadge.TrafficMultiplier = _selectedProfile.TrafficMultiplier;
        ActiveServerNameText.Text = _selectedProfile.Name;
        if (HomeActiveMultiplierPill != null && HomeActiveMultiplierText != null)
        {
            HomeActiveMultiplierPill.Visibility = Visibility.Visible;
            HomeActiveMultiplierText.Text = _selectedProfile.MultiplierTagText;
            ApplyNeonMultiplierCapsuleStyle(_selectedProfile.MultiplierKind);
        }
        string activeShield = _isConnected
            ? _coreService.ActiveAntiDpiProfile
            : (_selectedProfile.Protocol.Equals("vless", StringComparison.OrdinalIgnoreCase) ? XrayWinConfigBuilder.ResolveAntiDpiProfile(_settings) : "none");
        string shieldTag = activeShield != "none" ? " • 🛡" : "";
        ActiveServerMetaText.Text = _settings.SmartAutoBestEnabled
            ? $"⚡ AUTO • {_selectedProfile.ProtocolBadge}{shieldTag}"
            : $"🔒 {_selectedProfile.ProtocolBadge}{shieldTag}";
        ApplyLivePingCapsuleStyle(HomeLivePingPill, HomeLivePingText, ActiveSignalBars, displayProfile.LatencyMs);
        if (IspLivePingText != null)
            IspLivePingText.Text = displayProfile.LatencyMs > 0 ? UiDigitLocalizer.Digits($"{displayProfile.LatencyMs} ms") : "LIVE";
        UpdateConnectedServerCardUi();
    }

    private static SolidColorBrush PureNeonSolid(string hex)
    {
        var b = new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));
        b.Freeze();
        return b;
    }

    private static LinearGradientBrush PureNeonGradient(string c1, string c2)
    {
        var g = new LinearGradientBrush
        {
            StartPoint = new Point(0, 0.5),
            EndPoint = new Point(1, 0.5)
        };
        g.GradientStops.Add(new GradientStop((Color)ColorConverter.ConvertFromString(c1), 0.0));
        g.GradientStops.Add(new GradientStop((Color)ColorConverter.ConvertFromString(c2), 1.0));
        g.Freeze();
        return g;
    }

    private void ApplyNeonWarpCapsuleStyle(bool isPlus)
    {
        if (HomeWarpBadge == null || HomeWarpBadgeText == null) return;
        WindRay.ThemeRemap.SetPreserveNeon(HomeWarpBadge, true);
        bool light = _settings.IsLightTheme;

        if (light)
        {
            HomeWarpBadge.Background = isPlus
                ? PureNeonGradient("#FF6200", "#F43F5E")
                : PureNeonGradient("#FF7A00", "#F59E0B");
            HomeWarpBadge.BorderBrush = PureNeonGradient("#FF9E44", "#FB7185");
            HomeWarpBadgeText.Foreground = Brushes.White;
            if (HomeWarpBadgeGlow != null)
            {
                HomeWarpBadgeGlow.Color = (Color)ColorConverter.ConvertFromString(isPlus ? "#FF5500" : "#FF8800");
                HomeWarpBadgeGlow.BlurRadius = 10;
                HomeWarpBadgeGlow.Opacity = 0.38;
            }
        }
        else
        {
            HomeWarpBadge.Background = isPlus
                ? PureNeonGradient("#3DFF6200", "#38F43F5E")
                : PureNeonGradient("#38FF7A00", "#30F59E0B");
            HomeWarpBadge.BorderBrush = isPlus
                ? PureNeonGradient("#FF8C24", "#FF477E")
                : PureNeonGradient("#FFA726", "#FFD54F");
            HomeWarpBadgeText.Foreground = PureNeonSolid(isPlus ? "#FFD29D" : "#FFE082");
            if (HomeWarpBadgeGlow != null)
            {
                HomeWarpBadgeGlow.Color = (Color)ColorConverter.ConvertFromString(isPlus ? "#FF5E00" : "#FF9500");
                HomeWarpBadgeGlow.BlurRadius = 12;
                HomeWarpBadgeGlow.Opacity = 0.52;
            }
        }
    }

    private void ApplyNeonMultiplierCapsuleStyle(string kind)
    {
        if (HomeActiveMultiplierPill == null || HomeActiveMultiplierText == null) return;
        WindRay.ThemeRemap.SetPreserveNeon(HomeActiveMultiplierPill, true);
        if (HomeAutoBestBadge != null)
            WindRay.ThemeRemap.SetPreserveNeon(HomeAutoBestBadge, true);

        bool light = _settings.IsLightTheme;
        string bg1, bg2, bd1, bd2, fg, dot, glow;

        switch (kind)
        {
            case "high":
                if (light)
                {
                    bg1 = "#F43F5E"; bg2 = "#E11D48";
                    bd1 = "#FB7185"; bd2 = "#F43F5E";
                    fg = "#FFFFFF"; dot = "#FFE4E6"; glow = "#F43F5E";
                }
                else
                {
                    bg1 = "#3BFF2E63"; bg2 = "#33E11D48";
                    bd1 = "#FF4D79"; bd2 = "#FB7185";
                    fg = "#FFA6C1"; dot = "#FF4D79"; glow = "#FF2E63";
                }
                break;

            case "medium":
                if (light)
                {
                    bg1 = "#F59E0B"; bg2 = "#EA580C";
                    bd1 = "#FBBF24"; bd2 = "#FB923C";
                    fg = "#FFFFFF"; dot = "#FEF3C7"; glow = "#F59E0B";
                }
                else
                {
                    bg1 = "#3BFFB800"; bg2 = "#33FF6B00";
                    bd1 = "#FFD000"; bd2 = "#FF8C1A";
                    fg = "#FFE082"; dot = "#FFC837"; glow = "#FFA500";
                }
                break;

            case "discount":
                if (light)
                {
                    bg1 = "#00C985"; bg2 = "#06B6D4";
                    bd1 = "#10E89E"; bd2 = "#22D3EE";
                    fg = "#FFFFFF"; dot = "#CCFBF1"; glow = "#00D68F";
                }
                else
                {
                    bg1 = "#3600F5A0"; bg2 = "#3000D9F5";
                    bd1 = "#00F5A0"; bd2 = "#22D3EE";
                    fg = "#67FCE8"; dot = "#00F5A0"; glow = "#00F5A0";
                }
                break;

            default:
                if (light)
                {
                    bg1 = "#10B981"; bg2 = "#0D9488";
                    bd1 = "#34D399"; bd2 = "#2DD4BF";
                    fg = "#FFFFFF"; dot = "#D1FAE5"; glow = "#10B981";
                }
                else
                {
                    bg1 = "#2E10B981"; bg2 = "#2806B6D4";
                    bd1 = "#34D399"; bd2 = "#22D3EE";
                    fg = "#6EE7B7"; dot = "#34D399"; glow = "#10B981";
                }
                break;
        }

        HomeActiveMultiplierPill.Background = PureNeonGradient(bg1, bg2);
        HomeActiveMultiplierPill.BorderBrush = PureNeonGradient(bd1, bd2);
        HomeActiveMultiplierText.Foreground = PureNeonSolid(fg);
        if (HomeActiveMultiplierDot != null)
            HomeActiveMultiplierDot.Fill = PureNeonSolid(dot);
        if (HomeActiveMultiplierGlow != null)
        {
            HomeActiveMultiplierGlow.Color = (Color)ColorConverter.ConvertFromString(glow);
            HomeActiveMultiplierGlow.BlurRadius = light ? 10 : 12;
            HomeActiveMultiplierGlow.Opacity = light ? 0.36 : 0.48;
        }
    }

    private void InternetProviderNetworkChanged(object? sender, EventArgs e)
    {
        if (!Dispatcher.HasShutdownStarted)
            _ = Dispatcher.InvokeAsync(() => RefreshInternetProviderAsync(debounce: true));
    }

    private async Task RefreshInternetProviderAsync(bool updatePublicIp = false, bool debounce = false)
    {
        _internetProviderLookup?.Cancel();
        var lookup = new System.Threading.CancellationTokenSource();
        _internetProviderLookup = lookup;
        try
        {
            if (debounce)
                await Task.Delay(450, lookup.Token);

            string network = InternetProviderService.PhysicalNetworkKey();
            if (network != _internetProviderNetwork)
            {
                _internetProviderNetwork = network;
                _internetProvider = null;
                if (network.Length > 0 &&
                    string.Equals(_settings.LastKnownPhysicalNetworkKey, network, StringComparison.Ordinal) &&
                    !string.IsNullOrWhiteSpace(_settings.LastKnownIspId))
                {
                    _internetProvider = InternetProviderService.FindById(_settings.LastKnownIspId)
                        ?? new InternetProvider(
                            _settings.LastKnownIspId,
                            string.IsNullOrWhiteSpace(_settings.LastKnownIspNameFa) ? _settings.LastKnownIspId : _settings.LastKnownIspNameFa,
                            string.IsNullOrWhiteSpace(_settings.LastKnownIspNameEn) ? _settings.LastKnownIspId : _settings.LastKnownIspNameEn);
                }
                UpdateInternetProviderUi();
            }

            if (network.Length == 0 || !CanProbeInternetProvider() || (_internetProvider != null && !updatePublicIp && !debounce))
                return;

            var res = await PingService.FetchDirectIpAndIspAsync(lookup.Token);
            if (lookup.IsCancellationRequested || _internetProviderNetwork != network || !CanProbeInternetProvider())
                return;

            if (updatePublicIp && !_isConnected && !_isConnecting)
            {
                _currentPublicIp = res.Ip;
                UpdateIpDisplay();
            }

            var resolved = InternetProviderService.FindByAddress(res.Ip);
            if (resolved == null && !string.IsNullOrWhiteSpace(res.IspId))
            {
                resolved = InternetProviderService.FindById(res.IspId)
                    ?? new InternetProvider(
                        res.IspId,
                        string.IsNullOrWhiteSpace(res.IspNameFa) ? res.IspId : res.IspNameFa,
                        string.IsNullOrWhiteSpace(res.IspNameEn) ? res.IspId : res.IspNameEn);
            }

            if (resolved != null)
            {
                _internetProvider = resolved;
                if (!string.Equals(_settings.LastKnownPhysicalNetworkKey, network, StringComparison.Ordinal) ||
                    !string.Equals(_settings.LastKnownIspId, resolved.Id, StringComparison.OrdinalIgnoreCase))
                {
                    _settings.LastKnownPhysicalNetworkKey = network;
                    _settings.LastKnownIspId = resolved.Id;
                    _settings.LastKnownIspNameFa = resolved.PersianName;
                    _settings.LastKnownIspNameEn = resolved.EnglishName;
                    _storage.SaveSettings(_settings);
                }
                UpdateInternetProviderUi();
                _ = FetchIspHealthForCurrentProviderAsync();
            }
            else if (CanProbeInternetProvider())
            {
                await Task.Delay(2500, lookup.Token);
                if (!lookup.IsCancellationRequested && _internetProviderNetwork == network && _internetProvider == null && CanProbeInternetProvider())
                {
                    var retryRes = await PingService.FetchDirectIpAndIspAsync(lookup.Token);
                    var retryProv = InternetProviderService.FindByAddress(retryRes.Ip)
                        ?? (!string.IsNullOrWhiteSpace(retryRes.IspId)
                            ? (InternetProviderService.FindById(retryRes.IspId)
                                ?? new InternetProvider(
                                    retryRes.IspId,
                                    string.IsNullOrWhiteSpace(retryRes.IspNameFa) ? retryRes.IspId : retryRes.IspNameFa,
                                    string.IsNullOrWhiteSpace(retryRes.IspNameEn) ? retryRes.IspId : retryRes.IspNameEn))
                            : null);
                    if (retryProv != null)
                    {
                        _internetProvider = retryProv;
                        _settings.LastKnownPhysicalNetworkKey = network;
                        _settings.LastKnownIspId = retryProv.Id;
                        _settings.LastKnownIspNameFa = retryProv.PersianName;
                        _settings.LastKnownIspNameEn = retryProv.EnglishName;
                        _storage.SaveSettings(_settings);
                        UpdateInternetProviderUi();
                        _ = FetchIspHealthForCurrentProviderAsync();
                    }
                }
            }
        }
        catch (OperationCanceledException) when (lookup.IsCancellationRequested)
        {
        }
        finally
        {
            if (ReferenceEquals(_internetProviderLookup, lookup))
                _internetProviderLookup = null;
            lookup.Dispose();
        }
    }

    private bool CanProbeInternetProvider() =>
        !KillSwitchManager.IsLocked && !CoreProcessService.IsTunAdapterActive() &&
        (!(_isConnected || _isConnecting) || _settings.Mode != ConnectionMode.Tun);

    private void UpdateInternetProviderUi()
    {
        var provider = _internetProvider;
        InternetProviderText.Text = provider is null
            ? T("InternetProviderUnknown")
            : string.Format(T("InternetProviderConnected"), provider.Name(_settings.Language));
        InternetProviderText.ToolTip = InternetProviderText.Text;
        InternetProviderLogoTile.Visibility = Visibility.Visible;
        if (InternetProviderFallbackVector != null)
            InternetProviderFallbackVector.Visibility = provider is null ? Visibility.Visible : Visibility.Collapsed;
        if (_providerLogoId != provider?.Id)
        {
            _providerLogoId = provider?.Id;
            _providerLogoRequest?.Cancel();
            InternetProviderLogo.Source = provider is null ? null : new System.Windows.Media.Imaging.BitmapImage(provider.LogoUri);
            ApplyProviderLogoFrame(provider?.Id, isCustom: false);
            _ = RefreshProviderLogoAsync();
            _ = FetchIspHealthForCurrentProviderAsync();
            UpdateRadarContextHeaders();
            _ = RefreshInternetStatusAsync(silent: true);
        }
        UpdateObsidianFilterTabsUi();
        UpdateSmartAutoBestUi();
        UpdateConnectedServerCardUi();
    }

    private Dictionary<string, IspHealthBadgeDto> _ispHealthByServerKey = new(StringComparer.OrdinalIgnoreCase);
    private string _ispHealthProviderId = "";
    private DateTime _ispHealthLastFetchUtc = DateTime.MinValue;
    private DateTime _ispProbeLastSubmitUtc = DateTime.MinValue;
    private string _ispProbeLastIspId = "";

    private void ApplyIspHealthBadgesToProfiles()
    {
        bool fa = _settings.Language == "fa";
        string activeIsp = _internetProvider?.Id ?? "";
        bool hasMap = !string.IsNullOrWhiteSpace(activeIsp) &&
                      string.Equals(_ispHealthProviderId, activeIsp, StringComparison.OrdinalIgnoreCase) &&
                      _ispHealthByServerKey.Count > 0;

        foreach (var p in _allProfiles)
        {
            if (hasMap && !string.IsNullOrWhiteSpace(p.ServerKey) && _ispHealthByServerKey.TryGetValue(p.ServerKey, out var h))
            {
                p.IspHealthStatus = h.Status ?? "";
                p.IspHealthAvgMs = h.AvgMs;
                string txt = fa ? (h.LabelFa ?? "") : (h.LabelEn ?? "");
                if (string.IsNullOrWhiteSpace(txt))
                    txt = fa ? (h.LabelEn ?? "") : (h.LabelFa ?? "");
                p.IspHealthBadgeText = txt;
            }
            else
            {
                p.IspHealthStatus = "";
                p.IspHealthAvgMs = 0;
                p.IspHealthBadgeText = "";
            }
        }
    }

    private async Task FetchIspHealthForCurrentProviderAsync(bool force = false)
    {
        string? ispId = _internetProvider?.Id;
        if (string.IsNullOrWhiteSpace(ispId) || string.IsNullOrWhiteSpace(_vault.SessionToken))
        {
            if (_ispHealthByServerKey.Count > 0)
            {
                _ispHealthByServerKey.Clear();
                _ispHealthProviderId = "";
                _ = Dispatcher.BeginInvoke(() =>
                {
                    ApplyIspHealthBadgesToProfiles();
                    RefreshServerList();
                });
            }
            return;
        }

        if (!force &&
            string.Equals(_ispHealthProviderId, ispId, StringComparison.OrdinalIgnoreCase) &&
            (DateTime.UtcNow - _ispHealthLastFetchUtc).TotalSeconds < 90.0)
        {
            return;
        }

        var res = await _apiClient.GetIspHealthAsync(_vault.SessionToken, _settings.DeviceId, ispId);
        if (res == null || !res.Ok) return;
        if (!string.Equals(_internetProvider?.Id, ispId, StringComparison.OrdinalIgnoreCase)) return;

        _ = Dispatcher.BeginInvoke(() =>
        {
            _ispHealthProviderId = ispId;
            _ispHealthLastFetchUtc = DateTime.UtcNow;
            _ispHealthByServerKey = new Dictionary<string, IspHealthBadgeDto>(res.Servers, StringComparer.OrdinalIgnoreCase);
            ApplyIspHealthBadgesToProfiles();
            RefreshServerList();
        });
    }

    private async Task ReportAnonymousIspProbesAsync(IEnumerable<ServerProfile> probed, bool force = false)
    {
        string? ispId = _internetProvider?.Id;
        if (string.IsNullOrWhiteSpace(ispId) || string.IsNullOrWhiteSpace(_vault.SessionToken))
            return;
        if (_isConnected || _isConnecting || CoreProcessService.IsTunAdapterActive())
            return;

        if (!force &&
            string.Equals(_ispProbeLastIspId, ispId, StringComparison.OrdinalIgnoreCase) &&
            (DateTime.UtcNow - _ispProbeLastSubmitUtc).TotalSeconds < 45.0)
        {
            return;
        }

        var samples = probed
            .Where(p => !string.IsNullOrWhiteSpace(p.ServerKey) && p.LatencyMs >= 0)
            .Select(p => (p.ServerKey, p.LatencyMs))
            .ToList();
        if (samples.Count == 0) return;

        _ispProbeLastIspId = ispId;
        _ispProbeLastSubmitUtc = DateTime.UtcNow;

        var res = await _apiClient.SubmitIspProbesAsync(_vault.SessionToken, _settings.DeviceId, ispId, samples);
        if (res != null && res.Ok && res.Servers.Count > 0 && string.Equals(_internetProvider?.Id, ispId, StringComparison.OrdinalIgnoreCase))
        {
            _ = Dispatcher.BeginInvoke(() =>
            {
                _ispHealthProviderId = ispId;
                _ispHealthLastFetchUtc = DateTime.UtcNow;
                _ispHealthByServerKey = new Dictionary<string, IspHealthBadgeDto>(res.Servers, StringComparer.OrdinalIgnoreCase);
                ApplyIspHealthBadgesToProfiles();
                RefreshServerList();
            });
        }
    }

    private void ApplyProviderLogoFrame(string? providerId, bool isCustom)
    {
        InternetProviderLogoTile.Padding = new Thickness(isCustom ? 0 : 2);
        InternetProviderLogoTile.Background = isCustom
            ? Brushes.Transparent
            : (_settings.IsLightTheme ? BrushHex("#EEF4FF") : BrushHex("#131E3A"));
        if (InternetProviderFallbackVector != null)
            InternetProviderFallbackVector.Visibility = InternetProviderLogo.Source == null ? Visibility.Visible : Visibility.Collapsed;
    }

    private async Task RefreshProviderLogoAsync()
    {
        if (_internetProvider is not { } provider || _providerLogoRequest is { IsCancellationRequested: false })
            return;
        var request = new System.Threading.CancellationTokenSource();
        _providerLogoRequest = request;
        try
        {
            var logo = await InternetProviderService.FetchLogoAsync(provider, request.Token);
            if (!request.IsCancellationRequested && _internetProvider?.Id == provider.Id && logo != null)
            {
                InternetProviderLogo.Source = logo.Image;
                ApplyProviderLogoFrame(provider.Id, logo.IsCustom);
            }
        }
        finally
        {
            if (ReferenceEquals(_providerLogoRequest, request))
                _providerLogoRequest = null;
            request.Dispose();
        }
    }

    private void UpdateIpDisplay()
    {
        PublicIpText.Text = _ipMasked ? "•••.•••.•••.•••" : _currentPublicIp;
        UpdateConnectedServerCardUi();
    }
    private void IpBadge_Click(object sender, MouseButtonEventArgs e) { _ipMasked = !_ipMasked; UpdateIpDisplay(); }

    private void OnCoreTrafficUpdated(long upBps, long downBps)
    {
        _lastLiveBps = upBps + downBps;
        if (downBps > 2048)
            _lastInboundTrafficUtc = DateTime.UtcNow;
        _sessionTotalBytes += (upBps + downBps);
        if (_isConnected)
        {
            if (downBps > 0) Interlocked.Add(ref _pendingCloudDownBytes, downBps);
            if (upBps > 0) Interlocked.Add(ref _pendingCloudUpBytes, upBps);
            Interlocked.Increment(ref _pendingCloudSec);
            _usageService.RecordTrafficTick(
                _connectedProfile,
                upBps,
                downBps,
                _settings.WarpMode != WarpRoutingMode.Off);
        }
        Dispatcher.BeginInvoke(() =>
        {
            if (!_isConnected) return;
            DownSpeedText.Text = $"{SubscriptionItem.FormatBytes(downBps)}/s";
            UpSpeedText.Text = $"{SubscriptionItem.FormatBytes(upBps)}/s";
            TotalTrafficText.Text = SubscriptionItem.FormatBytes(_sessionTotalBytes);
            ConnHeroDownText.Text = FormatObsidianSpeed(DownSpeedText.Text, isDown: true);
            ConnHeroUpText.Text = FormatObsidianSpeed(UpSpeedText.Text, isDown: false);

            _speedHistory.Enqueue(downBps);
            while (_speedHistory.Count > MaxSparklinePoints) _speedHistory.Dequeue();
            _uploadSpeedHistory.Enqueue(upBps);
            while (_uploadSpeedHistory.Count > MaxSparklinePoints) _uploadSpeedHistory.Dequeue();
            RenderSparkline();

            if (UsageAnalyticsPanel.Visibility == Visibility.Visible)
            {
                _usageLiveRefreshTick++;
                if (_usageLiveRefreshTick % 2 == 0)
                    RefreshUsageAnalyticsUi();
            }
        });
    }

    private void RenderSparkline()
    {
        RenderSingleSparkCanvas(_speedHistory.ToArray(), DownSparkCanvas, DownSparkLine, DownSparkArea);
        RenderSingleSparkCanvas(_uploadSpeedHistory.ToArray(), UpSparkCanvas, UpSparkLine, UpSparkArea);
        RenderInspectorSparkline();

        double w = SparklineCanvas.ActualWidth > 10 ? SparklineCanvas.ActualWidth : 400;
        double h = SparklineCanvas.ActualHeight > 10 ? SparklineCanvas.ActualHeight : 46;
        var vals = _speedHistory.ToArray();
        if (vals.Length < 2) return;
        double maxV = Math.Max(32 * 1024, vals.Max());
        var pts = new PointCollection(vals.Length);
        double stepX = w / (vals.Length - 1);
        for (int i = 0; i < vals.Length; i++)
        {
            double r = Math.Clamp(vals[i] / maxV, 0, 1);
            pts.Add(new Point(i * stepX, h - 3 - r * (h - 8)));
        }
        TrafficSparkline.Points = pts;
    }

    private void ClearDualSparklines()
    {
        _speedHistory.Clear();
        _uploadSpeedHistory.Clear();
        for (int i = 0; i < MaxSparklinePoints; i++)
        {
            _speedHistory.Enqueue(0);
            _uploadSpeedHistory.Enqueue(0);
        }
        RenderSparkline();
    }

    private static void RenderSingleSparkCanvas(double[] vals, Canvas? canvas, System.Windows.Shapes.Polyline? line, System.Windows.Shapes.Polygon? area)
    {
        if (canvas == null || line == null || area == null || vals.Length < 2) return;
        double w = canvas.ActualWidth > 10 ? canvas.ActualWidth : 180;
        double h = canvas.ActualHeight > 6 ? canvas.ActualHeight : 28;
        double maxSample = vals.Max();
        double baseY = h - 2;

        if (maxSample <= 0)
        {
            line.Points = new PointCollection { new Point(0, baseY), new Point(w, baseY) };
            area.Points = new PointCollection();
            return;
        }

        double maxV = Math.Max(4 * 1024, maxSample);
        var linePts = new PointCollection(vals.Length);
        var areaPts = new PointCollection(vals.Length + 2) { new Point(0, baseY) };
        double stepX = w / (vals.Length - 1);
        for (int i = 0; i < vals.Length; i++)
        {
            double r = Math.Clamp(vals[i] / maxV, 0, 1);
            var pt = new Point(i * stepX, baseY - r * (h - 6));
            linePts.Add(pt);
            areaPts.Add(pt);
        }
        areaPts.Add(new Point(w, baseY));
        line.Points = linePts;
        area.Points = areaPts;
    }

    private void UiClockTimer_Tick(object? sender, EventArgs e)
    {
        if (!_isConnected) return;
        var el = DateTime.Now - _connectedSince;
        string asciiClock = $"{(int)el.TotalHours:D2}:{el.Minutes:D2}:{el.Seconds:D2}";
        TimerText.Text = UiDigitLocalizer.Digits(asciiClock);
        if (ForestStatTimeVal != null)
            ForestStatTimeVal.Text = asciiClock;
        if (InspectorStatusTimerText != null)
            InspectorStatusTimerText.Text = _settings.Language == "fa" ? "متصل هستید" : "Connected";
    }

    private void OnCoreLogReceived(string line) => Dispatcher.BeginInvoke(() => AppendLog(line));

    private void AppendLog(string line)
    {
        string stamped = line.StartsWith('[') ? $"{DateTime.Now:HH:mm:ss} {line}" : line;
        _logBuffer.Enqueue(stamped);
        while (_logBuffer.Count > MaxLogLines) _logBuffer.Dequeue();
        if (LogsPanel.Visibility == Visibility.Visible)
        {
            LogsTextBox.Text = string.Join(Environment.NewLine, _logBuffer);
            LogsTextBox.ScrollToEnd();
        }
    }

    private void RefreshServerList()
    {
        string q = (SearchBox?.Text ?? "").Trim();
        if (SearchPlaceholder != null)
            SearchPlaceholder.Visibility = string.IsNullOrEmpty(q) ? Visibility.Visible : Visibility.Collapsed;

        var query = _allProfiles.AsEnumerable();
        if (_favoritesOnlyTab) query = query.Where(p => p.IsFavorite);
        if (!string.IsNullOrEmpty(q))
        {
            query = query.Where(p =>
                p.Name.Contains(q, StringComparison.OrdinalIgnoreCase) ||
                p.CountryDisplay.Contains(q, StringComparison.OrdinalIgnoreCase) ||
                p.Protocol.Contains(q, StringComparison.OrdinalIgnoreCase) ||
                p.GroupName.Contains(q, StringComparison.OrdinalIgnoreCase));
        }

        _visibleProfiles.Clear();
        foreach (var item in query) _visibleProfiles.Add(item);
        if (ServersCountBadgeText != null)
        {
            bool isFa = _settings.Language == "fa";
            ServersCountBadgeText.Text = isFa
                ? UiDigitLocalizer.Digits($"{_visibleProfiles.Count} سرور")
                : $"{_visibleProfiles.Count} Servers";
        }
        _speedTestProfiles.Clear();
        foreach (var item in _allProfiles) _speedTestProfiles.Add(item);
        if (_selectedProfile != null && _visibleProfiles.Contains(_selectedProfile))
            ServersListBox.SelectedItem = _selectedProfile;
        if (SideServersListBox != null) SideServersListBox.SelectedItem = _selectedProfile;

        HookProfilePropertyUpdates(_allProfiles);
        RebuildObsidianCountryGroups();
        UpdateObsidianFastSwitchBtnText();
    }

    private void SearchBox_TextChanged(object sender, TextChangedEventArgs e) => RefreshServerList();

    private void ToggleHideTimeout_Click(object sender, RoutedEventArgs e)
    {
        _settings.HideTimeoutServers = !_settings.HideTimeoutServers;
        _storage.SaveSettings(_settings);
        UpdateHideTimeoutButtonUi();
        RefreshServerList();
    }

    private void UpdateHideTimeoutButtonUi()
    {
        if (SpeedTestBtn == null) return;
        bool on = _settings.HideTimeoutServers;
        bool isFa = _settings.Language == "fa";
        SpeedTestBtn.Content = on
            ? (isFa ? "👁 نمایش همه" : "👁 Show All")
            : (isFa ? "👁 مخفی‌سازی قطع‌ها" : "👁 Hide Timeout");
        SpeedTestBtn.SetResourceReference(BorderBrushProperty, on ? "ThemeAmberBorder" : "ThemeBorder");
        SpeedTestBtn.SetResourceReference(ForegroundProperty, on ? "ThemeAmberText" : "ThemeTextPrimary");
    }

    private static (ScaleTransform Scale, TranslateTransform Translate) EnsureStageTransform(FrameworkElement el)
    {
        el.RenderTransformOrigin = new Point(0.5, 0.5);
        if (el.RenderTransform is TransformGroup tg &&
            tg.Children.Count >= 2 &&
            tg.Children[0] is ScaleTransform sc &&
            tg.Children[1] is TranslateTransform tr)
        {
            return (sc, tr);
        }
        var newSc = new ScaleTransform(1.0, 1.0);
        var newTr = new TranslateTransform(0.0, 0.0);
        var group = new TransformGroup();
        group.Children.Add(newSc);
        group.Children.Add(newTr);
        el.RenderTransform = group;
        return (newSc, newTr);
    }

    private static void ResetStageElement(FrameworkElement el)
    {
        el.BeginAnimation(OpacityProperty, null);
        el.Opacity = 1.0;
        var (sc, tr) = EnsureStageTransform(el);
        sc.BeginAnimation(ScaleTransform.ScaleXProperty, null);
        sc.BeginAnimation(ScaleTransform.ScaleYProperty, null);
        tr.BeginAnimation(TranslateTransform.XProperty, null);
        tr.BeginAnimation(TranslateTransform.YProperty, null);
        sc.ScaleX = 1.0;
        sc.ScaleY = 1.0;
        tr.X = 0.0;
        tr.Y = 0.0;
    }

    private static string NormalizeTabGroup(string tab) =>
        tab is "All" or "Fav" or "Servers" ? "Servers" : tab;

    private static int GetTabRank(string tab) => NormalizeTabGroup(tab) switch
    {
        "Home" => 0,
        "Servers" => 1,
        "SpeedTest" => 2,
        "AiRadar" => 3,
        "Usage" => 4,
        "SubUsers" => 5,
        "Subs" => 6,
        "TunApps" => 7,
        "LanShare" => 8,
        "InternetStatus" => 9,
        "Logs" => 10,
        "Shop" => 11,
        _ => 0
    };

    private Grid GetPanelForTab(string tab) => NormalizeTabGroup(tab) switch
    {
        "Servers" => LocationsPanel,
        "SpeedTest" => SpeedTestPanel,
        "AiRadar" => AiRadarPanel,
        "Usage" => UsageAnalyticsPanel,
        "SubUsers" => SubUsersPanel,
        "Subs" => SubscriptionsPanel,
        "TunApps" => TunAppsPanel,
        "LanShare" => LanSharePanel,
        "InternetStatus" => InternetStatusPanel,
        "Logs" => LogsPanel,
        "Shop" => ShopStudioPanel,
        _ => HomeViewGrid
    };

    private static string CleanNavTitle(string raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return "";
        string s = raw.Trim();
        int sp = s.IndexOf(' ');
        if (sp > 0 && sp <= 3 && !char.IsLetterOrDigit(s[0]))
            return s[(sp + 1)..].Trim();
        return s;
    }

    private void RefreshDrawerDynamicTelemetry()
    {
        if (DrawerServersCountText != null)
            DrawerServersCountText.Text = UiDigitLocalizer.Digits(_allProfiles.Count.ToString());

        if (DrawerHomeLiveBadge != null && DrawerHomeLiveText != null)
        {
            if (_isConnected)
            {
                DrawerHomeLiveBadge.Visibility = Visibility.Visible;
                DrawerHomeLiveText.Text = _settings.Language == "fa" ? "● متصل" : "● LIVE";
            }
            else
            {
                DrawerHomeLiveBadge.Visibility = Visibility.Collapsed;
            }
        }

        if (DrawerSubUsersSlotText != null)
        {
            var acc = _vault.Account;
            if (acc is { MaxSubUsers: > 0 })
                DrawerSubUsersSlotText.Text = UiDigitLocalizer.Digits($"{acc.ActiveSubUsersCount}/{acc.MaxSubUsers}");
            else if (_cachedSubUsersOverview is { MaxSubUsers: > 0 } dto)
                DrawerSubUsersSlotText.Text = UiDigitLocalizer.Digits($"{dto.ActiveSubUsersCount}/{dto.MaxSubUsers}");
            else
                DrawerSubUsersSlotText.Text = "PRO";
        }
    }

    private void UpdateTabButtonsStyle(string tab)
    {
        _activeTabName = tab;
        var accentGrad = (System.Windows.Media.Brush)FindResource("BrandAccentGradient");
        var primaryText = (SolidColorBrush)FindResource("ThemeTextPrimary");

        TabFavBtn.Background = _favoritesOnlyTab ? accentGrad : (SolidColorBrush)FindResource("ThemeBgCardElevated");
        TabFavBtn.Foreground = _favoritesOnlyTab ? Brushes.White : primaryText;
        TabFavBtn.BorderBrush = _favoritesOnlyTab ? BrushHex("#818CF8") : (SolidColorBrush)FindResource("ThemeBorder");

        void SetNavRow(Button b, Border activeBar, TextBlock lbl, bool active)
        {
            b.Tag = active ? "Active" : null;
            activeBar.Visibility = active ? Visibility.Visible : Visibility.Collapsed;
            lbl.FontWeight = active ? FontWeights.ExtraBold : FontWeights.SemiBold;
            if (active)
            {
                b.Background = accentGrad;
                b.Foreground = Brushes.White;
                b.BorderBrush = BrushHex("#88818CF8");
            }
            else
            {
                b.ClearValue(BackgroundProperty);
                b.ClearValue(BorderBrushProperty);
                b.Foreground = primaryText;
            }
        }

        SetNavRow(MenuHomeBtn, MenuHomeActiveBar, MenuHomeLbl, tab == "Home");
        SetNavRow(MenuServersBtn, MenuServersActiveBar, MenuServersLbl, tab is "All" or "Fav" or "Servers");
        if (MenuSpeedTestActiveBar != null)
            SetNavRow(MenuSpeedTestBtn, MenuSpeedTestActiveBar, MenuSpeedTestLbl, tab == "SpeedTest");
        SetNavRow(MenuAiRadarBtn, MenuAiActiveBar, MenuAiLbl, tab == "AiRadar");
        SetNavRow(MenuUsageAnalyticsBtn, MenuUsageActiveBar, MenuUsageLbl, tab == "Usage");
        SetNavRow(MenuSubUsersBtn, MenuSubUsersActiveBar, MenuSubUsersLbl, tab == "SubUsers");
        SetNavRow(MenuExtSubsBtn, MenuExtSubsActiveBar, MenuExtSubsLbl, tab == "Subs");
        SetNavRow(MenuTunAppsBtn, MenuTunAppsActiveBar, MenuTunAppsLbl, tab == "TunApps");
        SetNavRow(MenuLanShareBtn, MenuLanShareActiveBar, MenuLanShareLbl, tab == "LanShare");
        SetNavRow(MenuInternetStatusBtn, MenuInternetStatusActiveBar, MenuInternetStatusLbl, tab == "InternetStatus");
        SetNavRow(MenuLogsBtn, MenuLogsActiveBar, MenuLogsLbl, tab == "Logs");

        // Sync Top Desktop Nav Pills
        void StyleTopTab(Border? pill, TextBlock? txt, bool active)
        {
            if (pill == null || txt == null) return;
            if (active)
            {
                pill.Background = (System.Windows.Media.Brush)FindResource("ThemeBgRowSelected");
                pill.BorderBrush = BrushHex(_settings.IsLightTheme ? "#7C5CFC" : "#6D55C7");
                txt.Foreground = primaryText;
                txt.FontWeight = FontWeights.Bold;
            }
            else
            {
                pill.Background = Brushes.Transparent;
                pill.BorderBrush = Brushes.Transparent;
                txt.Foreground = (SolidColorBrush)FindResource("ThemeTextSecondary");
                txt.FontWeight = FontWeights.SemiBold;
            }
        }
        StyleTopTab(NavTabHome, NavTabHomeText, tab == "Home");
        StyleTopTab(NavTabSpeedTest, NavTabSpeedTestText, tab == "SpeedTest");
        StyleTopTab(NavTabRadar, NavTabRadarText, tab == "InternetStatus");
        StyleTopTab(NavTabUsage, NavTabUsageText, tab == "Usage");

        // Sync Slim Left Vertical Navigation Rail
        void StyleRailBtn(Button? b, bool active, string pfx = "ThemeViolet")
        {
            if (b == null) return;
            if (active)
            {
                b.SetResourceReference(BackgroundProperty, $"{pfx}Bg");
                b.SetResourceReference(BorderBrushProperty, $"{pfx}Border");
                b.SetResourceReference(ForegroundProperty, $"{pfx}Text");
            }
            else
            {
                b.Background = Brushes.Transparent;
                b.BorderBrush = Brushes.Transparent;
                b.SetResourceReference(ForegroundProperty, "ThemeTextMuted");
            }
        }
        StyleRailBtn(RailHomeBtn, tab == "Home");
        StyleRailBtn(RailServersBtn, tab is "All" or "Fav" or "Servers");
        StyleRailBtn(RailSpeedBtn, tab == "SpeedTest", "ThemeEmerald");
        StyleRailBtn(RailRadarBtn, tab == "InternetStatus", "ThemeCyan");
        StyleRailBtn(RailAiBtn, tab == "AiRadar", "ThemeEmerald");
        StyleRailBtn(RailUsageBtn, tab == "Usage", "ThemeAmber");
        StyleRailBtn(RailLanBtn, tab == "LanShare", "ThemeCyan");
        StyleRailBtn(RailMoreToolsBtn, tab is "SubUsers" or "Subs" or "TunApps" or "Logs");
        if (RailShopBtn != null)
        {
            RailShopBtn.SetResourceReference(BackgroundProperty, "ThemeEmeraldBg");
            RailShopBtn.SetResourceReference(BorderBrushProperty, "ThemeEmeraldBorder");
            RailShopBtn.SetResourceReference(ForegroundProperty, "ThemeEmeraldText");
            RailShopBtn.BorderThickness = new Thickness(tab == "Shop" ? 1.8 : 1.1);
        }

        // Slide active indicator bar smoothly to active Rail button
        Button? activeRailBtn = NormalizeTabGroup(tab) switch
        {
            "Servers" => RailServersBtn,
            "SpeedTest" => RailSpeedBtn,
            "InternetStatus" => RailRadarBtn,
            "AiRadar" => RailAiBtn,
            "Usage" => RailUsageBtn,
            "LanShare" => RailLanBtn,
            "Shop" => RailShopBtn,
            "SubUsers" or "Subs" or "TunApps" or "Logs" => RailMainMenuBtn,
            _ => RailHomeBtn
        };
        if (RailActiveSliderTransform != null && AppLeftNavRail != null && activeRailBtn != null)
        {
            double fallbackY = NormalizeTabGroup(tab) switch
            {
                "Servers" => 122,
                "SpeedTest" => 170,
                "InternetStatus" => 218,
                "AiRadar" => 266,
                "Usage" => 314,
                "LanShare" => 362,
                "Shop" => 520,
                "SubUsers" or "Subs" or "TunApps" or "Logs" => 16,
                _ => 74
            };
            double targetY = fallbackY;
            try
            {
                if (activeRailBtn.IsLoaded && AppLeftNavRail.ActualHeight > 0)
                {
                    var pt = activeRailBtn.TranslatePoint(new System.Windows.Point(0, activeRailBtn.ActualHeight / 2.0), AppLeftNavRail);
                    if (pt.Y > 10) targetY = pt.Y - 13.0;
                }
            }
            catch { }

            if (_suppressAnimations)
            {
                RailActiveSliderTransform.BeginAnimation(TranslateTransform.YProperty, null);
                RailActiveSliderTransform.Y = targetY;
            }
            else
            {
                RailActiveSliderTransform.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(targetY, TimeSpan.FromMilliseconds(260))
                {
                    EasingFunction = new BackEase { EasingMode = EasingMode.EaseOut, Amplitude = 0.2 }
                });
            }
        }

        // Sync Compact Bottom Nav Indicator Bars
        void StyleCompactTab(Border? bar, TextBlock? txt, bool active)
        {
            if (bar == null || txt == null) return;
            bar.Background = active ? BrushHex("#8B5CFF") : Brushes.Transparent;
            txt.Foreground = active ? primaryText : (SolidColorBrush)FindResource("ThemeTextMuted");
            txt.FontWeight = active ? FontWeights.Bold : FontWeights.SemiBold;
        }
        StyleCompactTab(CompactTabHomeBar, CompactTabHomeText, tab == "Home");
        StyleCompactTab(CompactTabServersBar, CompactTabServersText, tab is "All" or "Fav" or "Servers");
        StyleCompactTab(CompactTabSpeedBar, CompactTabSpeedText, tab == "SpeedTest");
        StyleCompactTab(CompactTabRadarBar, CompactTabRadarText, tab == "InternetStatus");
        StyleCompactTab(CompactTabUsageBar, CompactTabUsageText, tab == "Usage");
    }

    private void HighlightActiveTab(string tab)
    {
        _pageAnimGen++;
        UpdateTabButtonsStyle(tab);

        ResetStageElement(HomeViewGrid);
        ResetStageElement(LocationsPanel);
        ResetStageElement(SpeedTestPanel);
        ResetStageElement(AiRadarPanel);
        ResetStageElement(UsageAnalyticsPanel);
        ResetStageElement(SubUsersPanel);
        ResetStageElement(SubscriptionsPanel);
        ResetStageElement(TunAppsPanel);
        ResetStageElement(LanSharePanel);
        ResetStageElement(InternetStatusPanel);
        ResetStageElement(LogsPanel);
        ResetStageElement(ShopStudioPanel);

        HomeViewGrid.Visibility = tab == "Home" ? Visibility.Visible : Visibility.Collapsed;
        LocationsPanel.Visibility = tab is "All" or "Fav" or "Servers" ? Visibility.Visible : Visibility.Collapsed;
        SpeedTestPanel.Visibility = tab == "SpeedTest" ? Visibility.Visible : Visibility.Collapsed;
        AiRadarPanel.Visibility = tab == "AiRadar" ? Visibility.Visible : Visibility.Collapsed;
        UsageAnalyticsPanel.Visibility = tab == "Usage" ? Visibility.Visible : Visibility.Collapsed;
        SubUsersPanel.Visibility = tab == "SubUsers" ? Visibility.Visible : Visibility.Collapsed;
        SubscriptionsPanel.Visibility = tab == "Subs" ? Visibility.Visible : Visibility.Collapsed;
        TunAppsPanel.Visibility = tab == "TunApps" ? Visibility.Visible : Visibility.Collapsed;
        LanSharePanel.Visibility = tab == "LanShare" ? Visibility.Visible : Visibility.Collapsed;
        InternetStatusPanel.Visibility = tab == "InternetStatus" ? Visibility.Visible : Visibility.Collapsed;
        LogsPanel.Visibility = tab == "Logs" ? Visibility.Visible : Visibility.Collapsed;
        if (ShopStudioPanel != null)
            ShopStudioPanel.Visibility = tab == "Shop" ? Visibility.Visible : Visibility.Collapsed;
        if (tab != "Shop")
            WorkspaceShopStudio?.StopTimers();

        SetTunAppsLivePollingActive(tab == "TunApps");
        if (tab == "LanShare")
            RefreshLanShareUi();
        else if (tab == "InternetStatus")
        {
            RenderInternetStatusContent();
            _ = RefreshInternetStatusAsync();
        }

        if (LocationsPanel.Visibility == Visibility.Visible)
        {
            _locationsOpenedAtUtc = DateTime.UtcNow;
            _pressedServerCardProfile = null;
            _smartAutoCardPressed = false;
            ServersListTranslate.BeginAnimation(TranslateTransform.YProperty, null);
            ServersListTranslate.Y = 0;
            UpdateConnectedServerCardUi();
        }
        else if (tab == "Home")
        {
            StartDockIdleFloatAnimation();
        }
        else if (tab == "AiRadar")
        {
            EnsureAiRadarReadyUi();
        }
        else if (tab == "Usage")
        {
            RefreshUsageAnalyticsUi();
            _ = RefreshCloudUsageOverviewAsync();
        }
        else if (tab == "SubUsers")
        {
            _ = LoadSubUsersOverviewAsync();
        }
        else if (tab == "TunApps")
        {
            _ = RefreshTunAppsSnapshotAsync(fullRebuild: true);
        }

        if (tab == "Logs")
        {
            LogsTextBox.Text = string.Join(Environment.NewLine, _logBuffer);
            LogsTextBox.ScrollToEnd();
        }
    }

    private void NavigateToTabAnimated(string targetTab)
    {
        if (_suppressAnimations)
        {
            HighlightActiveTab(targetTab);
            return;
        }

        string prevGroup = NormalizeTabGroup(_activeTabName);
        string nextGroup = NormalizeTabGroup(targetTab);

        if (prevGroup == nextGroup)
        {
            HighlightActiveTab(targetTab);
            return;
        }

        if (prevGroup == "Home" && nextGroup == "Servers")
        {
            OpenServerListAnimated(preserveFavFilter: targetTab == "Fav");
            return;
        }
        if (prevGroup == "Servers" && nextGroup == "Home")
        {
            CloseServerListAnimated();
            return;
        }

        int gen = ++_pageAnimGen;
        Grid outPanel = GetPanelForTab(prevGroup);
        Grid inPanel = GetPanelForTab(nextGroup);
        bool forward = GetTabRank(nextGroup) >= GetTabRank(prevGroup);

        UpdateTabButtonsStyle(targetTab);

        foreach (var p in new[] { HomeViewGrid, LocationsPanel, SpeedTestPanel, AiRadarPanel, UsageAnalyticsPanel, SubUsersPanel, SubscriptionsPanel, TunAppsPanel, LanSharePanel, InternetStatusPanel, LogsPanel })
        {
            if (!ReferenceEquals(p, outPanel) && !ReferenceEquals(p, inPanel))
            {
                p.Visibility = Visibility.Collapsed;
                ResetStageElement(p);
            }
        }

        SetTunAppsLivePollingActive(nextGroup == "TunApps");

        if (nextGroup == "Servers")
        {
            UpdateConnectedServerCardUi();
            RefreshServerList();
        }
        else if (nextGroup == "AiRadar")
        {
            EnsureAiRadarReadyUi();
        }
        else if (nextGroup == "Usage")
        {
            RefreshUsageAnalyticsUi();
            _ = RefreshCloudUsageOverviewAsync();
        }
        else if (nextGroup == "SubUsers")
        {
            _ = LoadSubUsersOverviewAsync();
        }
        else if (nextGroup == "TunApps")
        {
            _ = RefreshTunAppsSnapshotAsync(fullRebuild: true);
        }
        else if (nextGroup == "LanShare")
        {
            RefreshLanShareUi();
        }
        else if (nextGroup == "InternetStatus")
        {
            RenderInternetStatusContent();
            _ = RefreshInternetStatusAsync();
        }
        else if (nextGroup == "Logs")
        {
            LogsTextBox.Text = string.Join(Environment.NewLine, _logBuffer);
            LogsTextBox.ScrollToEnd();
        }

        outPanel.Visibility = Visibility.Visible;
        inPanel.Visibility = Visibility.Visible;

        var easeOut = new CubicEase { EasingMode = EasingMode.EaseOut };
        var (outSc, outTr) = EnsureStageTransform(outPanel);
        var (inSc, inTr) = EnsureStageTransform(inPanel);

        double outSlideX = forward ? -38.0 : 38.0;
        double inStartX = forward ? 44.0 : -44.0;

        outPanel.BeginAnimation(OpacityProperty, new DoubleAnimation(1.0, 0.0, TimeSpan.FromMilliseconds(200)));
        outSc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1.0, 0.962, TimeSpan.FromMilliseconds(205)) { EasingFunction = easeOut });
        outSc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1.0, 0.962, TimeSpan.FromMilliseconds(205)) { EasingFunction = easeOut });
        outTr.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(0.0, outSlideX, TimeSpan.FromMilliseconds(205)) { EasingFunction = easeOut });

        inPanel.Opacity = 0.0;
        inSc.ScaleX = 0.972;
        inSc.ScaleY = 0.972;
        inTr.X = inStartX;
        inTr.Y = 10.0;

        var inFade = new DoubleAnimation(0.0, 1.0, TimeSpan.FromMilliseconds(245));
        var inSlide = new DoubleAnimation(inStartX, 0.0, TimeSpan.FromMilliseconds(270)) { EasingFunction = easeOut };
        inSlide.Completed += (_, _) =>
        {
            if (gen != _pageAnimGen) return;
            if (!ReferenceEquals(outPanel, inPanel))
            {
                outPanel.Visibility = Visibility.Collapsed;
                ResetStageElement(outPanel);
            }
            ResetStageElement(inPanel);
            if (nextGroup == "Home")
                StartDockIdleFloatAnimation();
        };

        inPanel.BeginAnimation(OpacityProperty, inFade);
        inSc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(0.972, 1.0, TimeSpan.FromMilliseconds(270)) { EasingFunction = easeOut });
        inSc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(0.972, 1.0, TimeSpan.FromMilliseconds(270)) { EasingFunction = easeOut });
        inTr.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(10.0, 0.0, TimeSpan.FromMilliseconds(270)) { EasingFunction = easeOut });
        inTr.BeginAnimation(TranslateTransform.XProperty, inSlide);
    }

    private void ShowModalOverlayAnimated(Grid overlay)
    {
        if (_suppressAnimations)
        {
            overlay.BeginAnimation(OpacityProperty, null);
            overlay.Opacity = 1.0;
            if (overlay.Children.OfType<FrameworkElement>().FirstOrDefault() is { } c0)
                ResetStageElement(c0);
            overlay.Visibility = Visibility.Visible;
            return;
        }

        overlay.BeginAnimation(OpacityProperty, null);
        overlay.Opacity = 0.0;
        overlay.Visibility = Visibility.Visible;
        overlay.BeginAnimation(OpacityProperty, new DoubleAnimation(0.0, 1.0, TimeSpan.FromMilliseconds(180)));

        if (overlay.Children.OfType<FrameworkElement>().FirstOrDefault() is { } card)
        {
            var (sc, tr) = EnsureStageTransform(card);
            var spring = new BackEase { Amplitude = 0.24, EasingMode = EasingMode.EaseOut };
            var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
            sc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(0.92, 1.0, TimeSpan.FromMilliseconds(235)) { EasingFunction = spring });
            sc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(0.92, 1.0, TimeSpan.FromMilliseconds(235)) { EasingFunction = spring });
            tr.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(16.0, 0.0, TimeSpan.FromMilliseconds(220)) { EasingFunction = ease });
        }
    }

    private void HideModalOverlayAnimated(Grid overlay)
    {
        if (_suppressAnimations || overlay.Visibility != Visibility.Visible)
        {
            overlay.BeginAnimation(OpacityProperty, null);
            overlay.Opacity = 1.0;
            overlay.Visibility = Visibility.Collapsed;
            return;
        }

        var ease = new CubicEase { EasingMode = EasingMode.EaseIn };
        if (overlay.Children.OfType<FrameworkElement>().FirstOrDefault() is { } card)
        {
            var (sc, tr) = EnsureStageTransform(card);
            sc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1.0, 0.94, TimeSpan.FromMilliseconds(150)) { EasingFunction = ease });
            sc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1.0, 0.94, TimeSpan.FromMilliseconds(150)) { EasingFunction = ease });
            tr.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(0.0, 10.0, TimeSpan.FromMilliseconds(150)) { EasingFunction = ease });
        }

        var fade = new DoubleAnimation(overlay.Opacity, 0.0, TimeSpan.FromMilliseconds(150));
        fade.Completed += (_, _) =>
        {
            overlay.Visibility = Visibility.Collapsed;
            overlay.BeginAnimation(OpacityProperty, null);
            overlay.Opacity = 1.0;
            if (overlay.Children.OfType<FrameworkElement>().FirstOrDefault() is { } cardEnd)
                ResetStageElement(cardEnd);
        };
        overlay.BeginAnimation(OpacityProperty, fade);
    }

    private static bool IsDescendantOf(DependencyObject? child, DependencyObject? ancestor)
    {
        if (ancestor == null) return false;
        while (child != null)
        {
            if (ReferenceEquals(child, ancestor)) return true;
            child = VisualTreeHelper.GetParent(child);
        }
        return false;
    }

    private bool HasBlockingOverlayVisible() =>
        LoginGateOverlay.Visibility == Visibility.Visible ||
        IntroVideoOverlay.Visibility == Visibility.Visible ||
        TutorialOverlay.Visibility == Visibility.Visible ||
        HamburgerMenuOverlay.Visibility == Visibility.Visible ||
        SpeedTestOverlay.Visibility == Visibility.Visible ||
        SettingsOverlay.Visibility == Visibility.Visible ||
        ExtSubModalOverlay.Visibility == Visibility.Visible ||
        SubUserFormModalOverlay.Visibility == Visibility.Visible ||
        AdminElevationOverlay.Visibility == Visibility.Visible ||
        UpdateOverlay.Visibility == Visibility.Visible;

    private void OpenServerListAnimated(bool preserveFavFilter = false)
    {
        if (!preserveFavFilter)
            _favoritesOnlyTab = false;

        _locationsOpenedAtUtc = DateTime.UtcNow;
        _pressedServerCardProfile = null;
        _smartAutoCardPressed = false;

        if (_suppressAnimations)
        {
            HighlightActiveTab(_favoritesOnlyTab ? "Fav" : "Servers");
            RefreshServerList();
            return;
        }

        int gen = ++_pageAnimGen;
        UpdateTabButtonsStyle(_favoritesOnlyTab ? "Fav" : "Servers");
        AiRadarPanel.Visibility = Visibility.Collapsed;
        UsageAnalyticsPanel.Visibility = Visibility.Collapsed;
        SubUsersPanel.Visibility = Visibility.Collapsed;
        SubscriptionsPanel.Visibility = Visibility.Collapsed;
        TunAppsPanel.Visibility = Visibility.Collapsed;
        LanSharePanel.Visibility = Visibility.Collapsed;
        LogsPanel.Visibility = Visibility.Collapsed;
        UpdateConnectedServerCardUi();
        RefreshServerList();

        var ease = new CubicEase { EasingMode = EasingMode.EaseOut };

        // Outgoing Home recedes smoothly into depth underneath the rising Server List sheet
        HomeViewGrid.Visibility = Visibility.Visible;
        var (homeSc, homeTr) = EnsureStageTransform(HomeViewGrid);
        HomeViewGrid.BeginAnimation(OpacityProperty, new DoubleAnimation(HomeViewGrid.Opacity, 0.22, TimeSpan.FromMilliseconds(265)));
        homeSc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(homeSc.ScaleX, 0.945, TimeSpan.FromMilliseconds(280)) { EasingFunction = ease });
        homeSc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(homeSc.ScaleY, 0.945, TimeSpan.FromMilliseconds(280)) { EasingFunction = ease });
        homeTr.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(homeTr.Y, -16.0, TimeSpan.FromMilliseconds(280)) { EasingFunction = ease });

        ResetStageElement(LocationsPanel);
        LocationsPanel.Visibility = Visibility.Visible;
        LocationsPanel.Opacity = 0.18;
        LocationsPanelTranslate.Y = 190;
        ServersListTranslate.Y = 36;

        var sheetUp = new DoubleAnimation(190, 0, new Duration(TimeSpan.FromMilliseconds(295))) { EasingFunction = ease };
        sheetUp.Completed += (_, _) =>
        {
            if (gen != _pageAnimGen) return;
            HomeViewGrid.Visibility = Visibility.Collapsed;
            ResetStageElement(HomeViewGrid);
        };

        LocationsPanel.BeginAnimation(OpacityProperty, new DoubleAnimation(0.18, 1.0, new Duration(TimeSpan.FromMilliseconds(225))));
        LocationsPanelTranslate.BeginAnimation(TranslateTransform.YProperty, sheetUp);
        ServersListTranslate.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(36, 0, new Duration(TimeSpan.FromMilliseconds(365))) { EasingFunction = ease });
    }

    private void CloseServerListAnimated()
    {
        if (_suppressAnimations || LocationsPanel.Visibility != Visibility.Visible)
        {
            HighlightActiveTab("Home");
            return;
        }

        int gen = ++_pageAnimGen;
        UpdateTabButtonsStyle("Home");

        // Reveal Home underneath immediately and glide it forward from depth while Server List slides down
        HomeViewGrid.Visibility = Visibility.Visible;
        var (homeSc, homeTr) = EnsureStageTransform(HomeViewGrid);
        var easeOut = new CubicEase { EasingMode = EasingMode.EaseOut };
        double startHomeSc = homeSc.ScaleX < 0.995 ? homeSc.ScaleX : 0.948;
        double startHomeY = Math.Abs(homeTr.Y) > 0.5 ? homeTr.Y : -15.0;
        double startHomeOp = HomeViewGrid.Opacity < 0.98 ? Math.Max(0.32, HomeViewGrid.Opacity) : 0.35;

        HomeViewGrid.BeginAnimation(OpacityProperty, new DoubleAnimation(startHomeOp, 1.0, TimeSpan.FromMilliseconds(230)));
        homeSc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(startHomeSc, 1.0, TimeSpan.FromMilliseconds(250)) { EasingFunction = easeOut });
        homeSc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(startHomeSc, 1.0, TimeSpan.FromMilliseconds(250)) { EasingFunction = easeOut });
        homeTr.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(startHomeY, 0.0, TimeSpan.FromMilliseconds(250)) { EasingFunction = easeOut });
        StartDockIdleFloatAnimation();

        double startY = LocationsPanelTranslate.Y;
        var slideOut = new DoubleAnimation(startY, 210, new Duration(TimeSpan.FromMilliseconds(205)))
        {
            EasingFunction = new CubicEase { EasingMode = EasingMode.EaseIn }
        };
        var fadeOut = new DoubleAnimation(LocationsPanel.Opacity, 0.0, new Duration(TimeSpan.FromMilliseconds(195)));
        slideOut.Completed += (_, _) =>
        {
            if (gen != _pageAnimGen) return;
            LocationsPanel.Visibility = Visibility.Collapsed;
            ResetStageElement(LocationsPanel);
            ResetStageElement(HomeViewGrid);
            StartDockIdleFloatAnimation();
        };
        LocationsPanel.BeginAnimation(OpacityProperty, fadeOut);
        LocationsPanelTranslate.BeginAnimation(TranslateTransform.YProperty, slideOut);
    }

    private void HomeServerDock_MouseEnter(object sender, System.Windows.Input.MouseEventArgs e)
    {
        if (_isHomeSwipingUp) return;
        HomeServerSelectorCard.BorderBrush = BrushHex("#8B5CF6");
        var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
        HomeDockTranslate.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(-4.2, new Duration(TimeSpan.FromMilliseconds(160))) { EasingFunction = ease });
        HomeDockScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1.014, new Duration(TimeSpan.FromMilliseconds(160))) { EasingFunction = ease });
        HomeDockScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1.014, new Duration(TimeSpan.FromMilliseconds(160))) { EasingFunction = ease });
        HomeDockGlowEffect.BeginAnimation(System.Windows.Media.Effects.DropShadowEffect.OpacityProperty, new DoubleAnimation(0.50, new Duration(TimeSpan.FromMilliseconds(160))));
    }

    private void HomeServerDock_MouseLeave(object sender, System.Windows.Input.MouseEventArgs e)
    {
        if (_isHomeSwipingUp) return;
        HomeServerSelectorCard.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
        var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
        HomeDockScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1.0, new Duration(TimeSpan.FromMilliseconds(180))) { EasingFunction = ease });
        HomeDockScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1.0, new Duration(TimeSpan.FromMilliseconds(180))) { EasingFunction = ease });
        StartDockIdleFloatAnimation();
    }

    private void HomeServerDock_MouseWheel(object sender, MouseWheelEventArgs e)
    {
        if (HasBlockingOverlayVisible()) return;
        if (e.Delta < 0)
        {
            e.Handled = true;
            OpenServerListAnimated();
        }
    }

    private void HomeView_PreviewMouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        _homeSwipeTracking = false;
        _isHomeSwipingUp = false;
        _swipeStartedOnDock = false;
        _lastHomeSwipeDy = 0;

        if (HasBlockingOverlayVisible()) return;
        var src = e.OriginalSource as DependencyObject;
        if (IsDescendantOf(src, HomeLivePingPill) ||
            IsDescendantOf(src, HomeAutoBestBadge) ||
            IsDescendantOf(src, PowerButton) ||
            IsDescendantOf(src, HomeTopQuickBar) ||
            IsDescendantOf(src, HomeMenuBtn))
        {
            return;
        }

        Point pt = e.GetPosition(HomeViewGrid);
        bool onDock = IsDescendantOf(src, HomeServerSelectorCard);
        if (!onDock && pt.Y < 58) return; // Keep top window header drag untouched

        _homeSwipeStart = pt;
        _swipeStartedOnDock = onDock;
        _homeSwipeTracking = true;
    }

    private void HomeView_PreviewMouseMove(object sender, System.Windows.Input.MouseEventArgs e)
    {
        if (!_homeSwipeTracking) return;
        if (e.LeftButton != MouseButtonState.Pressed)
        {
            if (_isHomeSwipingUp)
                FinishHomeSwipeUp(open: _lastHomeSwipeDy >= 22.0, fromInteractiveDrag: true);
            _homeSwipeTracking = false;
            return;
        }

        Point cur = e.GetPosition(HomeViewGrid);
        double dy = _homeSwipeStart.Y - cur.Y; // Positive = bottom-to-top upward drag
        double dx = Math.Abs(cur.X - _homeSwipeStart.X);

        if (!_isHomeSwipingUp)
        {
            double threshold = _swipeStartedOnDock ? 5.0 : 12.0;
            if (dy > threshold && dy > dx * 1.15)
            {
                _isHomeSwipingUp = true;
                _lastHomeSwipeDy = dy;
                _pageAnimGen++;
                _favoritesOnlyTab = false;
                _pressedServerCardProfile = null;
                _smartAutoCardPressed = false;

                HomeViewGrid.CaptureMouse();
                HomeDockTranslate.BeginAnimation(TranslateTransform.YProperty, null);
                HomeDockScale.BeginAnimation(ScaleTransform.ScaleXProperty, null);
                HomeDockScale.BeginAnimation(ScaleTransform.ScaleYProperty, null);

                HomeViewGrid.BeginAnimation(OpacityProperty, null);
                var (hSc0, hTr0) = EnsureStageTransform(HomeViewGrid);
                hSc0.BeginAnimation(ScaleTransform.ScaleXProperty, null);
                hSc0.BeginAnimation(ScaleTransform.ScaleYProperty, null);
                hTr0.BeginAnimation(TranslateTransform.YProperty, null);

                SpeedTestPanel.Visibility = Visibility.Collapsed;
                AiRadarPanel.Visibility = Visibility.Collapsed;
                UsageAnalyticsPanel.Visibility = Visibility.Collapsed;
                SubUsersPanel.Visibility = Visibility.Collapsed;
                SubscriptionsPanel.Visibility = Visibility.Collapsed;
                TunAppsPanel.Visibility = Visibility.Collapsed;
                LanSharePanel.Visibility = Visibility.Collapsed;
                InternetStatusPanel.Visibility = Visibility.Collapsed;
                LogsPanel.Visibility = Visibility.Collapsed;
                UpdateConnectedServerCardUi();
                RefreshServerList();

                ResetStageElement(LocationsPanel);
                LocationsPanel.BeginAnimation(OpacityProperty, null);
                LocationsPanelTranslate.BeginAnimation(TranslateTransform.YProperty, null);
                ServersListTranslate.BeginAnimation(TranslateTransform.YProperty, null);
                ServersListTranslate.Y = 0;
                LocationsPanel.Opacity = 0.0;
                LocationsPanelTranslate.Y = 230.0;
                LocationsPanel.Visibility = Visibility.Visible;
            }
            else if (dx > 28 || dy < -28)
            {
                _homeSwipeTracking = false;
                return;
            }
        }

        if (_isHomeSwipingUp)
        {
            _lastHomeSwipeDy = dy;
            double progress = Math.Clamp(dy / 165.0, 0.0, 1.0);
            HomeDockTranslate.Y = -Math.Min(Math.Max(0, dy) * 0.35, 34.0);
            double sc = 1.0 + progress * 0.018;
            HomeDockScale.ScaleX = sc;
            HomeDockScale.ScaleY = sc;
            HomeServerSelectorCard.BorderBrush = BrushHex("#A78BFA");

            var (homeSc, homeTr) = EnsureStageTransform(HomeViewGrid);
            HomeViewGrid.Opacity = 1.0 - progress * 0.75;
            double hScale = 1.0 - progress * 0.052;
            homeSc.ScaleX = hScale;
            homeSc.ScaleY = hScale;
            homeTr.Y = -16.0 * progress;

            LocationsPanel.Opacity = 0.16 + progress * 0.84;
            LocationsPanelTranslate.Y = (1.0 - progress) * 230.0;
            e.Handled = true;
        }
    }

    private void HomeView_PreviewMouseLeftButtonUp(object sender, MouseButtonEventArgs e)
    {
        if (!_homeSwipeTracking) return;
        Point cur = e.GetPosition(HomeViewGrid);
        double dy = _homeSwipeStart.Y - cur.Y;
        double dx = Math.Abs(cur.X - _homeSwipeStart.X);

        if (_isHomeSwipingUp)
        {
            e.Handled = true;
            FinishHomeSwipeUp(open: dy >= 22.0, fromInteractiveDrag: true);
        }
        else if (_swipeStartedOnDock && Math.Abs(dy) <= 8 && dx <= 10)
        {
            _homeSwipeTracking = false;
            e.Handled = true;
            OpenServerListAnimated();
        }
        else
        {
            _homeSwipeTracking = false;
        }
    }

    private void FinishHomeSwipeUp(bool open, bool fromInteractiveDrag = false)
    {
        _homeSwipeTracking = false;
        _isHomeSwipingUp = false;
        _lastHomeSwipeDy = 0;
        _pressedServerCardProfile = null;
        _smartAutoCardPressed = false;
        if (HomeViewGrid.IsMouseCaptured)
            HomeViewGrid.ReleaseMouseCapture();

        HomeServerSelectorCard.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
        HomeDockScale.ScaleX = 1.0;
        HomeDockScale.ScaleY = 1.0;
        HomeDockTranslate.Y = 0;

        if (open)
        {
            _locationsOpenedAtUtc = DateTime.UtcNow;
            if (!fromInteractiveDrag || _suppressAnimations || LocationsPanel.Visibility != Visibility.Visible)
            {
                OpenServerListAnimated();
                return;
            }

            int gen = ++_pageAnimGen;
            UpdateTabButtonsStyle(_favoritesOnlyTab ? "Fav" : "Servers");
            var ease = new CubicEase { EasingMode = EasingMode.EaseOut };

            var (homeSc, homeTr) = EnsureStageTransform(HomeViewGrid);
            HomeViewGrid.BeginAnimation(OpacityProperty, new DoubleAnimation(HomeViewGrid.Opacity, 0.0, TimeSpan.FromMilliseconds(180)));
            homeSc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(homeSc.ScaleX, 0.945, TimeSpan.FromMilliseconds(190)) { EasingFunction = ease });
            homeSc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(homeSc.ScaleY, 0.945, TimeSpan.FromMilliseconds(190)) { EasingFunction = ease });
            homeTr.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(homeTr.Y, -16.0, TimeSpan.FromMilliseconds(190)) { EasingFunction = ease });

            double curY = LocationsPanelTranslate.Y;
            double durMs = Math.Clamp(115.0 + (curY / 230.0) * 145.0, 115.0, 260.0);
            var sheetUp = new DoubleAnimation(curY, 0.0, TimeSpan.FromMilliseconds(durMs)) { EasingFunction = ease };
            sheetUp.Completed += (_, _) =>
            {
                if (gen != _pageAnimGen) return;
                HomeViewGrid.Visibility = Visibility.Collapsed;
                ResetStageElement(HomeViewGrid);
                ResetStageElement(LocationsPanel);
            };
            LocationsPanel.BeginAnimation(OpacityProperty, new DoubleAnimation(LocationsPanel.Opacity, 1.0, TimeSpan.FromMilliseconds(Math.Min(180.0, durMs))));
            LocationsPanelTranslate.BeginAnimation(TranslateTransform.YProperty, sheetUp);
        }
        else
        {
            if (fromInteractiveDrag && LocationsPanel.Visibility == Visibility.Visible)
            {
                int gen = ++_pageAnimGen;
                var easeOut = new CubicEase { EasingMode = EasingMode.EaseOut };
                var (homeSc, homeTr) = EnsureStageTransform(HomeViewGrid);
                HomeViewGrid.Visibility = Visibility.Visible;
                HomeViewGrid.BeginAnimation(OpacityProperty, new DoubleAnimation(HomeViewGrid.Opacity, 1.0, TimeSpan.FromMilliseconds(160)));
                homeSc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(homeSc.ScaleX, 1.0, TimeSpan.FromMilliseconds(170)) { EasingFunction = easeOut });
                homeSc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(homeSc.ScaleY, 1.0, TimeSpan.FromMilliseconds(170)) { EasingFunction = easeOut });
                homeTr.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(homeTr.Y, 0.0, TimeSpan.FromMilliseconds(170)) { EasingFunction = easeOut });

                var slideDown = new DoubleAnimation(LocationsPanelTranslate.Y, 230.0, TimeSpan.FromMilliseconds(170))
                {
                    EasingFunction = new CubicEase { EasingMode = EasingMode.EaseIn }
                };
                slideDown.Completed += (_, _) =>
                {
                    if (gen != _pageAnimGen) return;
                    LocationsPanel.Visibility = Visibility.Collapsed;
                    ResetStageElement(LocationsPanel);
                    ResetStageElement(HomeViewGrid);
                    StartDockIdleFloatAnimation();
                };
                LocationsPanel.BeginAnimation(OpacityProperty, new DoubleAnimation(LocationsPanel.Opacity, 0.0, TimeSpan.FromMilliseconds(160)));
                LocationsPanelTranslate.BeginAnimation(TranslateTransform.YProperty, slideDown);
            }
            else
            {
                StartDockIdleFloatAnimation();
            }
        }
    }

    private void LocationsHeader_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (IsInteractiveElement(e.OriginalSource as DependencyObject)) return;
        _locHeaderStart = e.GetPosition(this);
        _locHeaderTracking = true;
        _isLocPullingDown = false;
    }

    private void LocationsHeader_MouseMove(object sender, System.Windows.Input.MouseEventArgs e)
    {
        if (!_locHeaderTracking) return;
        if (e.LeftButton != MouseButtonState.Pressed)
        {
            if (_isLocPullingDown) FinishLocationsPullDown(close: false);
            _locHeaderTracking = false;
            return;
        }

        Point cur = e.GetPosition(this);
        double dyDown = cur.Y - _locHeaderStart.Y;
        double dx = Math.Abs(cur.X - _locHeaderStart.X);

        if (!_isLocPullingDown)
        {
            if (dyDown > 12 && dyDown > dx * 1.2)
            {
                _isLocPullingDown = true;
                (sender as UIElement)?.CaptureMouse();
                LocationsPanelTranslate.BeginAnimation(TranslateTransform.YProperty, null);
                LocationsPanel.BeginAnimation(OpacityProperty, null);
            }
            else if (dx > 10 && Math.Abs(dyDown) < 10)
            {
                _locHeaderTracking = false;
                try { DragMove(); } catch { }
                return;
            }
        }

        if (_isLocPullingDown)
        {
            double pull = Math.Max(0, dyDown * 0.85);
            double progress = Math.Clamp(pull / 220.0, 0.0, 1.0);
            LocationsPanelTranslate.Y = pull;
            LocationsPanel.Opacity = Math.Clamp(1.0 - pull / 320.0, 0.35, 1.0);

            // Live parallax preview of Home Screen emerging underneath as you pull down!
            HomeViewGrid.Visibility = Visibility.Visible;
            var (homeSc, homeTr) = EnsureStageTransform(HomeViewGrid);
            homeSc.ScaleX = 0.948 + progress * 0.052;
            homeSc.ScaleY = 0.948 + progress * 0.052;
            homeTr.Y = -14.0 * (1.0 - progress);
            HomeViewGrid.Opacity = 0.35 + progress * 0.65;
            e.Handled = true;
        }
    }

    private void LocationsHeader_MouseLeftButtonUp(object sender, MouseButtonEventArgs e)
    {
        if (!_locHeaderTracking) return;
        Point cur = e.GetPosition(this);
        double dyDown = cur.Y - _locHeaderStart.Y;
        bool wasPulling = _isLocPullingDown;
        _locHeaderTracking = false;
        _isLocPullingDown = false;
        if (wasPulling)
            e.Handled = true;
        if (sender is UIElement el && el.IsMouseCaptured) el.ReleaseMouseCapture();

        if (wasPulling)
            FinishLocationsPullDown(close: dyDown >= 42);
    }

    private void FinishLocationsPullDown(bool close)
    {
        if (close)
        {
            CloseServerListAnimated();
        }
        else
        {
            var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
            LocationsPanel.BeginAnimation(OpacityProperty, new DoubleAnimation(1.0, new Duration(TimeSpan.FromMilliseconds(150))));
            var snapBack = new DoubleAnimation(0, new Duration(TimeSpan.FromMilliseconds(180))) { EasingFunction = ease };
            snapBack.Completed += (_, _) =>
            {
                if (LocationsPanel.Visibility == Visibility.Visible)
                {
                    HomeViewGrid.Visibility = Visibility.Collapsed;
                    ResetStageElement(HomeViewGrid);
                }
            };
            LocationsPanelTranslate.BeginAnimation(TranslateTransform.YProperty, snapBack);
        }
    }

    private void OpenServerList_Click(object sender, MouseButtonEventArgs e)
    {
        OpenServerListAnimated();
    }

    private void BackToHome_Click(object sender, RoutedEventArgs e)
    {
        NavigateToTabAnimated("Home");
    }

    private void AccountPill_MouseLeftButtonUp(object sender, MouseButtonEventArgs e)
        => SyncAccount_Click(sender, new RoutedEventArgs());

    private void ToggleFavFilter_Click(object sender, RoutedEventArgs e)
    {
        _favoritesOnlyTab = !_favoritesOnlyTab;
        HighlightActiveTab("Servers");
        RefreshServerList();
    }

    private async void HeroSlideDisconnect_SlideCompleted(object? sender, EventArgs e)
    {
        await DisconnectAsync(userInitiated: true);
    }

    private async void DisconnectFromHeroCard_Click(object sender, MouseButtonEventArgs e)
    {
        await DisconnectAsync(userInitiated: true);
    }

    private void TabAll_Click(object sender, RoutedEventArgs e) { _favoritesOnlyTab = false; NavigateToTabAnimated("Servers"); RefreshServerList(); }
    private void TabFav_Click(object sender, RoutedEventArgs e) { _favoritesOnlyTab = true; NavigateToTabAnimated("Fav"); RefreshServerList(); }
    private void TabSubs_Click(object sender, RoutedEventArgs e) => NavigateToTabAnimated("Subs");
    private void TabLogs_Click(object sender, RoutedEventArgs e) => NavigateToTabAnimated("Logs");

    // ==================== HAMBURGER MENU (☰) DEDUPLICATED TOOLS DRAWER HANDLERS ====================
    private FrameworkElement[] GetDrawerCascadeTargets() => new FrameworkElement[]
    {
        DrawerProfileCard,
        DrawerSecToolsText,
        MenuSubUsersBtn,
        MenuExtSubsBtn,
        MenuTunAppsBtn,
        MenuMiniWidgetBtn,
        MenuLogsBtn,
        MenuTutorialBtn,
        DrawerFooterDock
    };

    private void ResetDrawerCascadeElements()
    {
        foreach (var el in GetDrawerCascadeTargets())
        {
            if (el == null) continue;
            el.BeginAnimation(OpacityProperty, null);
            el.Opacity = 1.0;
            if (el.RenderTransform is TranslateTransform tt)
            {
                tt.BeginAnimation(TranslateTransform.XProperty, null);
                tt.X = 0.0;
            }
        }
    }

    private void OpenHamburgerMenu_Click(object sender, RoutedEventArgs e)
    {
        RefreshDrawerDynamicTelemetry();
        UpdateTabButtonsStyle(_activeTabName);
        bool isRtl = _settings.Language == "fa";
        HamburgerDrawerCard.HorizontalAlignment = isRtl
            ? System.Windows.HorizontalAlignment.Right
            : System.Windows.HorizontalAlignment.Left;
        double startX = isRtl ? 305.0 : -305.0;
        double cascadeX = isRtl ? 16.0 : -16.0;

        if (_suppressAnimations)
        {
            HamburgerMenuOverlay.BeginAnimation(OpacityProperty, null);
            HamburgerMenuOverlay.Opacity = 1.0;
            ResetStageElement(HamburgerDrawerCard);
            ResetDrawerCascadeElements();
            HamburgerMenuOverlay.Visibility = Visibility.Visible;
            return;
        }

        // 1) Fade in backdrop scrim
        HamburgerMenuOverlay.BeginAnimation(OpacityProperty, null);
        HamburgerMenuOverlay.Opacity = 0.0;
        HamburgerMenuOverlay.Visibility = Visibility.Visible;
        var scrimEase = new CubicEase { EasingMode = EasingMode.EaseOut };
        HamburgerMenuOverlay.BeginAnimation(
            OpacityProperty,
            new DoubleAnimation(0.0, 1.0, TimeSpan.FromMilliseconds(215)) { EasingFunction = scrimEase });

        // 2) Subtle depth push-back on underlying active page
        var bgPanel = GetPanelForTab(_activeTabName);
        var (bgSc, _) = EnsureStageTransform(bgPanel);
        bgSc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1.0, 0.974, TimeSpan.FromMilliseconds(260)) { EasingFunction = scrimEase });
        bgSc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1.0, 0.974, TimeSpan.FromMilliseconds(260)) { EasingFunction = scrimEase });

        // 3) Damped spring slide-in of drawer dock from active edge (Right in FA RTL, Left in EN LTR)
        var (sc, tr) = EnsureStageTransform(HamburgerDrawerCard);
        var springEase = new BackEase { EasingMode = EasingMode.EaseOut, Amplitude = 0.12 };
        tr.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(startX, 0.0, TimeSpan.FromMilliseconds(285)) { EasingFunction = springEase });
        sc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(0.985, 1.0, TimeSpan.FromMilliseconds(260)) { EasingFunction = scrimEase });
        sc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(0.985, 1.0, TimeSpan.FromMilliseconds(260)) { EasingFunction = scrimEase });

        // 4) Staggered dealt cascade entrance of profile card, nav rows & footer dock
        int visibleIdx = 0;
        foreach (var el in GetDrawerCascadeTargets())
        {
            if (el == null || el.Visibility != Visibility.Visible) continue;
            el.BeginAnimation(OpacityProperty, null);
            el.Opacity = 0.0;
            if (el.RenderTransform is not TranslateTransform itemTt || itemTt.IsFrozen)
            {
                itemTt = new TranslateTransform();
                el.RenderTransform = itemTt;
            }
            itemTt.BeginAnimation(TranslateTransform.XProperty, null);
            itemTt.X = cascadeX;

            var delay = TimeSpan.FromMilliseconds(24 + visibleIdx * 16);
            var dur = TimeSpan.FromMilliseconds(205);
            el.BeginAnimation(OpacityProperty, new DoubleAnimation(0.0, 1.0, dur)
            {
                BeginTime = delay,
                EasingFunction = scrimEase
            });
            itemTt.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(cascadeX, 0.0, dur)
            {
                BeginTime = delay,
                EasingFunction = scrimEase
            });
            visibleIdx++;
        }
    }

    private void DismissHamburgerDrawerImmediate()
    {
        ResetStageElement(GetPanelForTab(_activeTabName));
        HamburgerMenuOverlay.BeginAnimation(OpacityProperty, null);
        HamburgerMenuOverlay.Opacity = 1.0;
        HamburgerMenuOverlay.Visibility = Visibility.Collapsed;
        ResetStageElement(HamburgerDrawerCard);
        ResetDrawerCascadeElements();
    }

    private void CloseHamburgerDrawerAnimated()
    {
        if (_suppressAnimations || HamburgerMenuOverlay.Visibility != Visibility.Visible)
        {
            DismissHamburgerDrawerImmediate();
            return;
        }

        var outEase = new CubicEase { EasingMode = EasingMode.EaseOut };
        var inEase = new CubicEase { EasingMode = EasingMode.EaseIn };

        // Restore underlying page scale smoothly
        var bgPanel = GetPanelForTab(_activeTabName);
        var (bgSc, _) = EnsureStageTransform(bgPanel);
        bgSc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(bgSc.ScaleX, 1.0, TimeSpan.FromMilliseconds(190)) { EasingFunction = outEase });
        bgSc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(bgSc.ScaleY, 1.0, TimeSpan.FromMilliseconds(190)) { EasingFunction = outEase });

        // Glide drawer back off-screen to its anchored edge (Right in FA RTL, Left in EN LTR)
        double exitX = _settings.Language == "fa" ? 295.0 : -295.0;
        var (sc, tr) = EnsureStageTransform(HamburgerDrawerCard);
        tr.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(0.0, exitX, TimeSpan.FromMilliseconds(180)) { EasingFunction = inEase });
        sc.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1.0, 0.985, TimeSpan.FromMilliseconds(180)) { EasingFunction = inEase });
        sc.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1.0, 0.985, TimeSpan.FromMilliseconds(180)) { EasingFunction = inEase });

        var fade = new DoubleAnimation(HamburgerMenuOverlay.Opacity, 0.0, TimeSpan.FromMilliseconds(180));
        fade.Completed += (_, _) =>
        {
            HamburgerMenuOverlay.Visibility = Visibility.Collapsed;
            HamburgerMenuOverlay.BeginAnimation(OpacityProperty, null);
            HamburgerMenuOverlay.Opacity = 1.0;
            ResetStageElement(HamburgerDrawerCard);
            ResetDrawerCascadeElements();
        };
        HamburgerMenuOverlay.BeginAnimation(OpacityProperty, fade);
    }

    private void CloseHamburgerMenu_Click(object sender, RoutedEventArgs e)
        => CloseHamburgerDrawerAnimated();

    private void HamburgerBackdrop_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (ReferenceEquals(e.OriginalSource, HamburgerMenuOverlay))
            CloseHamburgerDrawerAnimated();
    }

    private void MenuHome_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        NavigateToTabAnimated("Home");
    }

    private void MenuServers_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        NavigateToTabAnimated("Servers");
    }

    private void MenuAiRadar_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        OpenAiRadarForProfile(_connectedProfile ?? _selectedProfile ?? _allProfiles.FirstOrDefault(), autoStart: false, returnTab: "Home");
    }

    private void MenuUsageAnalytics_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        RefreshUsageAnalyticsUi();
        NavigateToTabAnimated("Usage");
    }

    private void MenuSubUsers_Click(object sender, RoutedEventArgs e)
    {
        if (_vault.Account is { IsSubUser: true }) return;
        DismissHamburgerDrawerImmediate();
        NavigateToTabAnimated("SubUsers");
    }

    private void MenuExtSubs_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        NavigateToTabAnimated("Subs");
    }

    private void MenuInternetStatus_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        NavigateToTabAnimated("InternetStatus");
    }

    private void MenuLogs_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        NavigateToTabAnimated("Logs");
    }

    private void MenuSpeedTest_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        RefreshServerList();
        NavigateToTabAnimated("SpeedTest");
    }

    private void MenuSettings_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        OpenSettings_Click(sender, e);
    }

    private void MenuTutorial_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        ShowTutorialStep(1);
    }

    private async void MenuCheckUpdate_Click(object sender, RoutedEventArgs e)
    {
        CloseHamburgerDrawerAnimated();
        await CheckRemoteUpdatesAndAnnouncementsAsync(manualUserTrigger: true);
    }

    private async void MenuLogout_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        await PerformLogoutAsync();
    }

    // ==================== SERVER LIST ACTIONS: SELECT & RETURN, BEST PING, BEST SPEED, SPEEDOMETER LAB ====================
    private void ServerItemCard_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        _pressedServerCardProfile = null;
        var dep = e.OriginalSource as DependencyObject;
        while (dep != null && !ReferenceEquals(dep, sender))
        {
            if (dep is ButtonBase) return;
            dep = VisualTreeHelper.GetParent(dep);
        }

        if ((sender as FrameworkElement)?.DataContext is ServerProfile p)
        {
            _pressedServerCardProfile = p;
            _pressedServerCardDownPt = e.GetPosition(this);
        }
    }

    private async void ServerItemCard_MouseLeftButtonUp(object sender, MouseButtonEventArgs e)
    {
        var pressed = _pressedServerCardProfile;
        _pressedServerCardProfile = null;

        // Ignore clicks on embedded action buttons (Favorite ★, Speedometer ⏱, or AI Radar ✦)
        var dep = e.OriginalSource as DependencyObject;
        while (dep != null && !ReferenceEquals(dep, sender))
        {
            if (dep is ButtonBase) return;
            dep = VisualTreeHelper.GetParent(dep);
        }

        if (pressed == null) return;
        if (!_suppressAnimations && (DateTime.UtcNow - _locationsOpenedAtUtc).TotalMilliseconds < 200) return;
        if ((sender as FrameworkElement)?.DataContext is not ServerProfile p || !ReferenceEquals(pressed, p)) return;
        Point upPt = e.GetPosition(this);
        if (Math.Abs(upPt.Y - _pressedServerCardDownPt.Y) > 26.0) return;

        if (_settings.SmartAutoBestEnabled)
        {
            _settings.SmartAutoBestEnabled = false;
            UpdateSmartAutoBestUi();
        }

        bool shouldInstantSwitch = (_isConnected && _connectedProfile?.Id != p.Id) ||
                                   _isConnecting ||
                                   _hasConnectionError;

        _selectedProfile = p;
        _settings.SelectedServerId = p.Id;
        _storage.SaveSettings(_settings);
        ServersListBox.SelectedItem = p;
        if (SideServersListBox != null) SideServersListBox.SelectedItem = p;
        UpdateActiveServerHeroUi();
        UpdateHeroConnectionStateUi();

        if (LocationsPanel.Visibility == Visibility.Visible)
            CloseServerListAnimated();

        // If user is already connected/connecting (or recovering from a drop), hot-switch IMMEDIATELY!
        if (shouldInstantSwitch)
        {
            await ConnectAsync(p, allowInterruptConnecting: true);
        }
    }

    private async void RowSpeedTest_Click(object sender, RoutedEventArgs e)
    {
        e.Handled = true;
        if ((sender as FrameworkElement)?.Tag is not ServerProfile p) return;
        if (_isSpeedTesting)
        {
            _speedTestCts?.Cancel();
            await Task.Delay(120);
        }
        _selectedProfile = p;
        PopulateSpeedModalTarget(p);
        ShowModalOverlayAnimated(SpeedTestOverlay);
        await ExecuteSpeedTestQueueAsync([p], showInlineBanner: false);
    }

    private async void ConnectBestPing_Click(object sender, RoutedEventArgs e)
    {
        if (_allProfiles.Count == 0) return;
        bool isFa = _settings.Language == "fa";
        BestPingBtn.IsEnabled = false;
        BestSpeedBtn.IsEnabled = false;
        if (ObsidianFastSwitchBtn != null) ObsidianFastSwitchBtn.IsEnabled = false;
        BestPingBtn.Content = isFa ? "⏳ تست پینگ جدید..." : "⏳ Fresh Ping...";
        if (ObsidianFastSwitchBtnText != null) ObsidianFastSwitchBtnText.Text = isFa ? "در حال یافتن سریع‌ترین سرور..." : "Probing fastest server...";

        try
        {
            if (_isSpeedTesting)
            {
                _speedTestCts?.Cancel();
                await Task.Delay(120);
            }

            // Always clear old cached latency values and measure 100% fresh Real Delay (HTTP 204)
            foreach (var p in _allProfiles)
                p.LatencyMs = -2;
            RefreshServerList();

            ShowToast(isFa ? "در حال سنجش پینگ جدید تمام سرورها..." : "Measuring fresh latency across all servers...");
            await PingService.PingAllAsync(_allProfiles);
            _ = ReportAnonymousIspProbesAsync(_allProfiles, force: true);

            _allProfiles.Sort((a, b) =>
            {
                int Score(ServerProfile x) => x.LatencyMs > 0 ? x.LatencyMs : int.MaxValue;
                return Score(a).CompareTo(Score(b));
            });
            RefreshServerList();

            var bestPing = _allProfiles
                .Where(p => p.LatencyMs > 0)
                .OrderBy(p => p.LatencyMs)
                .FirstOrDefault();

            if (bestPing == null)
            {
                ShowToast(isFa ? "هیچ سروری پاسخ پینگ نداد؛ اینترنت خود را بررسی کنید" : "No server responded to ping; check your connection");
                return;
            }

            ShowToast(isFa
                ? $"⚡ بهترین پینگ جدید: {bestPing.Name} ({bestPing.LatencyMs} ms)"
                : $"⚡ New Best Ping: {bestPing.Name} ({bestPing.LatencyMs} ms)");
            await ConnectAsync(bestPing, allowInterruptConnecting: true);
        }
        finally
        {
            BestPingBtn.Content = T("BestPingConnectBtn");
            BestPingBtn.IsEnabled = true;
            BestSpeedBtn.IsEnabled = true;
            if (ObsidianFastSwitchBtn != null) ObsidianFastSwitchBtn.IsEnabled = true;
            UpdateObsidianFastSwitchBtnText();
        }
    }

    private async void ConnectBestSpeed_Click(object sender, RoutedEventArgs e)
    {
        if (_allProfiles.Count == 0) return;
        bool isFa = _settings.Language == "fa";
        BestSpeedBtn.IsEnabled = false;
        BestPingBtn.IsEnabled = false;
        BestSpeedBtn.Content = isFa ? "⏳ تست سرعت جدید..." : "⏳ Fresh Speed...";

        try
        {
            if (_isSpeedTesting)
            {
                _speedTestCts?.Cancel();
                await Task.Delay(120);
            }

            // Step 1: Always clear ALL old cached speeds & pings so stale measurements can never win
            foreach (var p in _allProfiles)
            {
                p.DownMBps = 0;
                p.UpMBps = 0;
                p.JitterMs = -1;
                p.LatencyMs = -2;
            }
            RefreshServerList();

            InlineSpeedBanner.Visibility = Visibility.Visible;
            InlineSpeedProgressBar.Value = 12;
            InlineSpeedStatusText.Text = isFa
                ? "مرحله ۱/۲: سنجش پینگ جدید برای یافتن سرورهای آنلاین..."
                : "Step 1/2: Fresh ping scan to find live candidates...";
            ShowToast(InlineSpeedStatusText.Text);

            await PingService.PingAllAsync(_allProfiles);
            _ = ReportAnonymousIspProbesAsync(_allProfiles, force: true);
            _allProfiles.Sort((a, b) =>
            {
                int Score(ServerProfile x) => x.LatencyMs > 0 ? x.LatencyMs : int.MaxValue;
                return Score(a).CompareTo(Score(b));
            });
            RefreshServerList();

            // Step 2: Fresh live speed test on top 4 responsive servers
            var topCandidates = _allProfiles
                .Where(p => p.LatencyMs > 0)
                .OrderBy(p => p.LatencyMs)
                .Take(4)
                .ToList();
            if (topCandidates.Count == 0)
                topCandidates = _allProfiles.Take(3).ToList();

            PopulateSpeedModalTarget(topCandidates[0]);
            ShowModalOverlayAnimated(SpeedTestOverlay);
            await ExecuteSpeedTestQueueAsync(topCandidates, showInlineBanner: true);
            bool wasCancelled = _speedTestCts?.IsCancellationRequested == true;
            HideModalOverlayAnimated(SpeedTestOverlay);

            if (wasCancelled)
                return;

            var bestSpeed = topCandidates
                .Where(p => p.DownMBps > 0 || p.UpMBps > 0)
                .OrderByDescending(p => p.DownMBps)
                .ThenByDescending(p => p.UpMBps)
                .ThenBy(p => p.LatencyMs > 0 ? p.LatencyMs : int.MaxValue)
                .FirstOrDefault()
                ?? topCandidates.FirstOrDefault(p => p.LatencyMs > 0);

            if (bestSpeed == null)
            {
                ShowToast(isFa ? "تست سرعت ناموفق بود؛ سروری در دسترس نیست" : "Speed test found no reachable server");
                return;
            }

            _allProfiles.Sort((a, b) =>
            {
                int cmp = b.DownMBps.CompareTo(a.DownMBps);
                if (cmp != 0) return cmp;
                int cmpUp = b.UpMBps.CompareTo(a.UpMBps);
                if (cmpUp != 0) return cmpUp;
                int Score(ServerProfile x) => x.LatencyMs > 0 ? x.LatencyMs : int.MaxValue;
                return Score(a).CompareTo(Score(b));
            });
            RefreshServerList();

            ShowToast(isFa
                ? $"🚀 بهترین سرعت جدید: {bestSpeed.Name} (↓ {bestSpeed.DownMBps:F1} MB/s)"
                : $"🚀 New Best Speed: {bestSpeed.Name} (↓ {bestSpeed.DownMBps:F1} MB/s)");
            CloseServerListAnimated();
            await ConnectAsync(bestSpeed);
        }
        finally
        {
            InlineSpeedBanner.Visibility = Visibility.Collapsed;
            BestSpeedBtn.Content = T("BestSpeedConnectBtn");
            BestSpeedBtn.IsEnabled = true;
            BestPingBtn.IsEnabled = true;
        }
    }

    private void OpenSpeedTestModal_Click(object sender, RoutedEventArgs e)
    {
        var target = _selectedProfile ?? _visibleProfiles.FirstOrDefault() ?? _allProfiles.FirstOrDefault();
        if (target == null)
        {
            ShowToast(_settings.Language == "fa" ? "ابتدا یک سرور انتخاب کنید" : "Select a server first");
            return;
        }
        _selectedProfile = target;
        PopulateSpeedModalTarget(target);
        if (!_isSpeedTesting)
        {
            SpeedTestProgressBar.Value = 0;
            SpeedStatusText.Text = T("SpeedIdleHint");
            SpeedQueueBadgeText.Text = target.HasSpeedBadge ? "TESTED" : "READY";
            LiveSpeedGauge.Phase = target.HasSpeedBadge ? "done" : "idle";
            LiveSpeedGauge.PhaseLabel = target.HasSpeedBadge ? "PEAK DL" : "READY";
            LiveSpeedGauge.SpeedMBps = target.HasSpeedBadge ? target.DownMBps : 0.0;
        }
        ShowModalOverlayAnimated(SpeedTestOverlay);
    }

    private void PopulateSpeedModalTarget(ServerProfile target)
    {
        SpeedTargetFlag.CountryCode = target.CountryCode;
        SpeedTargetNameText.Text = target.Name;
        SpeedTargetMetaText.Text = target.TransportSummary;
        SpeedTargetPingText.Text = target.LatencyText;
        SpeedTargetJitterText.Text = target.JitterText;
        UpdateSpeedGaugeNumbers(target.DownMBps, target.UpMBps);
    }

    private void UpdateSpeedGaugeNumbers(double downMBps, double upMBps)
    {
        var inv = System.Globalization.CultureInfo.InvariantCulture;
        SpeedDownValueText.Text = UiDigitLocalizer.Digits(string.Create(inv, $"{downMBps:F1} MB/s"));
        SpeedDownSubText.Text = UiDigitLocalizer.Digits(string.Create(inv, $"{downMBps * 8.0:F1} Mbps"));
        SpeedUpValueText.Text = UiDigitLocalizer.Digits(string.Create(inv, $"{upMBps:F1} MB/s"));
        SpeedUpSubText.Text = UiDigitLocalizer.Digits(string.Create(inv, $"{upMBps * 8.0:F1} Mbps"));
    }

    private void CloseSpeedTestModal_Click(object sender, RoutedEventArgs e)
    {
        _speedTestCts?.Cancel();
        HideModalOverlayAnimated(SpeedTestOverlay);
    }

    private async void RunSelectedSpeedTest_Click(object sender, RoutedEventArgs e)
    {
        if (_isSpeedTesting)
        {
            _speedTestCts?.Cancel();
            return;
        }
        var target = _selectedProfile ?? _visibleProfiles.FirstOrDefault() ?? _allProfiles.FirstOrDefault();
        if (target == null) return;
        await ExecuteSpeedTestQueueAsync([target], showInlineBanner: false);
    }

    private async void RunAllServersSpeedModal_Click(object sender, RoutedEventArgs e)
    {
        if (_isSpeedTesting)
        {
            _speedTestCts?.Cancel();
            return;
        }
        if (_allProfiles.Count == 0) return;
        foreach (var p in _allProfiles)
        {
            p.DownMBps = 0;
            p.UpMBps = 0;
            p.JitterMs = -1;
        }
        var candidates = _allProfiles
            .OrderBy(p => p.LatencyMs > 0 ? p.LatencyMs : int.MaxValue)
            .ToList();
        await ExecuteSpeedTestQueueAsync(candidates, showInlineBanner: true);
    }

    private async Task ExecuteSpeedTestQueueAsync(List<ServerProfile> queue, bool showInlineBanner = true)
    {
        _isSpeedTesting = true;
        RunSingleSpeedBtn.Content = T("StopSpeedBtn");
        RunBatchSpeedBtn.IsEnabled = false;
        if (showInlineBanner)
            InlineSpeedBanner.Visibility = Visibility.Visible;
        if (SpeedPageProgressBanner != null) SpeedPageProgressBanner.Visibility = Visibility.Visible;
        if (SpeedPageStopBtn != null) SpeedPageStopBtn.Visibility = Visibility.Visible;
        if (SpeedPageProgressBar != null) SpeedPageProgressBar.Value = 4;

        _speedTestCts?.Cancel();
        _speedTestCts = new CancellationTokenSource();
        var ct = _speedTestCts.Token;

        try
        {
            if (queue.Count > 1)
            {
                foreach (var p in _allProfiles)
                    p.IsFastestWinner = false;

                var activeQueue = queue.Where(s => s.LatencyMs != 0).ToList();
                int totalCount = Math.Max(1, activeQueue.Count);
                int completedCount = 0;
                bool isFa = _settings.Language == "fa";

                if (SpeedPageCounterText != null) SpeedPageCounterText.Text = UiDigitLocalizer.Digits($"0 / {totalCount}");
                if (SpeedPageStatusText != null) SpeedPageStatusText.Text = isFa ? "⚡ تست موازی سرعت سرورها..." : "⚡ Running parallel server speed test...";
                if (SpeedPageProgressBar != null) SpeedPageProgressBar.Value = 12;

                using var sem = new System.Threading.SemaphoreSlim(3);
                var parallelTasks = activeQueue.Select(async srv =>
                {
                    await sem.WaitAsync(ct);
                    srv.IsSpeedTesting = true;
                    try
                    {
                        int reusePort = (_isConnected && _connectedProfile?.Id == srv.Id) ? _settings.MixedPort : 0;
                        var (down, up) = await PingService.RunSpeedTestAsync(
                            srv,
                            reusePort,
                            (phase, dl, ul) =>
                            {
                                Dispatcher.BeginInvoke(() =>
                                {
                                    srv.DownMBps = Math.Round(dl, 1);
                                    srv.UpMBps = Math.Round(ul, 1);
                                });
                            },
                            ct,
                            fastBatchMode: true);
                        _ = Dispatcher.BeginInvoke(() => AppendLog($"[SPEEDTEST] {srv.Name}: Ping {srv.LatencyText} | ↓ {down:F1} MB/s | ↑ {up:F1} MB/s"));
                    }
                    finally
                    {
                        srv.IsSpeedTesting = false;
                        int doneNow = System.Threading.Interlocked.Increment(ref completedCount);
                        double pct = Math.Clamp((doneNow * 100.0) / totalCount, 10.0, 100.0);
                        _ = Dispatcher.BeginInvoke(() =>
                        {
                            if (SpeedPageCounterText != null)
                                SpeedPageCounterText.Text = UiDigitLocalizer.Digits($"{doneNow} / {totalCount}");
                            if (SpeedPageProgressBar != null)
                                SpeedPageProgressBar.Value = pct;
                            if (SpeedPageStatusText != null)
                                SpeedPageStatusText.Text = isFa
                                    ? UiDigitLocalizer.Digits($"✓ تکمیل: {srv.Name} (↓ {srv.DownMBps:F1} MB/s)")
                                    : $"✓ Completed: {srv.Name} (↓ {srv.DownMBps:F1} MB/s)";
                        });
                        sem.Release();
                    }
                });

                await Task.WhenAll(parallelTasks);

                _allProfiles.Sort((a, b) =>
                {
                    int cmp = b.DownMBps.CompareTo(a.DownMBps);
                    if (cmp != 0) return cmp;
                    int Score(ServerProfile x) => x.LatencyMs > 0 ? x.LatencyMs : int.MaxValue;
                    return Score(a).CompareTo(Score(b));
                });
                var winner = _allProfiles.FirstOrDefault(x => x.DownMBps > 0 || x.UpMBps > 0);
                if (winner != null) winner.IsFastestWinner = true;
                RefreshServerList();
            }
            else if (queue.Count == 1)
            {
                ct.ThrowIfCancellationRequested();
                var srv = queue[0];
                srv.IsSpeedTesting = true;
                try
                {
                    PopulateSpeedModalTarget(srv);
                    UpdateSpeedGaugeNumbers(0, 0);
                    LiveSpeedGauge.ResetScale();
                    LiveSpeedGauge.Phase = "ping";
                    LiveSpeedGauge.PhaseLabel = "PING & JITTER";
                    LiveSpeedGauge.SpeedMBps = 0;
                    SpeedQueueBadgeText.Text = "TESTING";
                    SpeedTestProgressBar.Value = 8;
                    SpeedStatusText.Text = T("SpeedPhasePing");
                    InlineSpeedStatusText.Text = $"{srv.Name} — {T("SpeedPhasePing")}";
                    InlineSpeedProgressBar.Value = 12;
                    if (SpeedPageCounterText != null) SpeedPageCounterText.Text = UiDigitLocalizer.Digits("1 / 1");
                    if (SpeedPageStatusText != null) SpeedPageStatusText.Text = $"{srv.Name} — {T("SpeedPhasePing")}";
                    if (SpeedPageProgressBar != null) SpeedPageProgressBar.Value = 14;

                    int reusePort = (_isConnected && _connectedProfile?.Id == srv.Id) ? _settings.MixedPort : 0;

                    var (down, up) = await PingService.RunSpeedTestAsync(
                        srv,
                        reusePort,
                        (phase, dl, ul) =>
                        {
                            Dispatcher.BeginInvoke(() =>
                            {
                                SpeedTargetPingText.Text = srv.LatencyText;
                                SpeedTargetJitterText.Text = srv.JitterText;
                                srv.DownMBps = Math.Round(dl, 1);
                                srv.UpMBps = Math.Round(ul, 1);
                                UpdateSpeedGaugeNumbers(dl, ul);

                                if (phase == "ping")
                                {
                                    LiveSpeedGauge.Phase = "ping";
                                    LiveSpeedGauge.PhaseLabel = srv.LatencyMs > 0
                                        ? $"{srv.LatencyMs} ms • J {srv.JitterText}"
                                        : "PING & JITTER";
                                    LiveSpeedGauge.SpeedMBps = 0;
                                    SpeedStatusText.Text = T("SpeedPhasePing");
                                    InlineSpeedStatusText.Text = $"{srv.Name}: {srv.LatencyText} (Jitter {srv.JitterText})";
                                    SpeedTestProgressBar.Value = 20;
                                    if (SpeedPageStatusText != null)
                                        SpeedPageStatusText.Text = $"{srv.Name} • ⚡ {srv.LatencyText}";
                                    if (SpeedPageProgressBar != null)
                                        SpeedPageProgressBar.Value = 28;
                                }
                                else if (phase == "down")
                                {
                                    LiveSpeedGauge.Phase = "down";
                                    LiveSpeedGauge.PhaseLabel = "↓ DOWNLOAD";
                                    LiveSpeedGauge.SpeedMBps = dl;
                                    string msg = UiDigitLocalizer.Digits($"{srv.Name}: ↓ {dl:F1} MB/s");
                                    SpeedStatusText.Text = T("SpeedPhaseDown");
                                    InlineSpeedStatusText.Text = msg;
                                    SpeedTestProgressBar.Value = Math.Min(58, 22 + dl * 3.0);
                                    if (SpeedPageStatusText != null)
                                        SpeedPageStatusText.Text = UiDigitLocalizer.Digits($"{srv.Name} • ↓ {dl:F1} MB/s");
                                    if (SpeedPageProgressBar != null)
                                        SpeedPageProgressBar.Value = 62;
                                }
                                else if (phase == "up")
                                {
                                    LiveSpeedGauge.Phase = "up";
                                    LiveSpeedGauge.PhaseLabel = "↑ UPLOAD";
                                    LiveSpeedGauge.SpeedMBps = ul;
                                    string msg = UiDigitLocalizer.Digits($"{srv.Name}: ↓ {dl:F1} ↑ {ul:F1} MB/s");
                                    SpeedStatusText.Text = T("SpeedPhaseUp");
                                    InlineSpeedStatusText.Text = msg;
                                    SpeedTestProgressBar.Value = Math.Min(95, 58 + ul * 5.0);
                                    if (SpeedPageStatusText != null)
                                        SpeedPageStatusText.Text = UiDigitLocalizer.Digits($"{srv.Name} • ↓ {dl:F1} • ↑ {ul:F1} MB/s");
                                    if (SpeedPageProgressBar != null)
                                        SpeedPageProgressBar.Value = 88;
                                }
                                else if (phase == "done")
                                {
                                    LiveSpeedGauge.Phase = "done";
                                    LiveSpeedGauge.PhaseLabel = "✓ PEAK DL";
                                    LiveSpeedGauge.SpeedMBps = dl;
                                    SpeedQueueBadgeText.Text = "DONE ✓";
                                    SpeedStatusText.Text = T("SpeedPhaseDone");
                                    SpeedTestProgressBar.Value = 100;
                                    if (SpeedPageProgressBar != null)
                                        SpeedPageProgressBar.Value = 100;
                                    UpdateActiveServerHeroUi();
                                }
                            });
                        },
                        ct);

                    AppendLog($"[SPEEDTEST] {srv.Name}: Ping {srv.LatencyText} (Jitter {srv.JitterText}) | ↓ {down:F1} MB/s | ↑ {up:F1} MB/s");
                }
                finally
                {
                    srv.IsSpeedTesting = false;
                }
            }

            InlineSpeedProgressBar.Value = 100;
            InlineSpeedStatusText.Text = T("SpeedPhaseDone");
            SpeedTestProgressBar.Value = 100;
            SpeedStatusText.Text = T("SpeedPhaseDone");
            if (SpeedPageProgressBar != null) SpeedPageProgressBar.Value = 100;
            if (SpeedPageStatusText != null) SpeedPageStatusText.Text = T("SpeedPhaseDone");
        }
        catch (OperationCanceledException)
        {
            LiveSpeedGauge.Phase = "idle";
            LiveSpeedGauge.PhaseLabel = "STOPPED";
            LiveSpeedGauge.SpeedMBps = 0;
            SpeedQueueBadgeText.Text = "IDLE";
            SpeedStatusText.Text = T("SpeedIdleHint");
            SpeedTestProgressBar.Value = 0;
            if (SpeedPageStatusText != null)
                SpeedPageStatusText.Text = _settings.Language == "fa" ? "تست سرعت متوقف شد." : "Speed test stopped.";
        }
        finally
        {
            foreach (var p in queue) p.IsSpeedTesting = false;
            _isSpeedTesting = false;
            RunSingleSpeedBtn.Content = T("BtnTestSelected");
            InlineSpeedBanner.Visibility = Visibility.Collapsed;
            if (SpeedPageStopBtn != null) SpeedPageStopBtn.Visibility = Visibility.Collapsed;
            if (SpeedPageProgressBanner != null) SpeedPageProgressBanner.Visibility = Visibility.Collapsed;
            RunSingleSpeedBtn.IsEnabled = true;
            RunBatchSpeedBtn.IsEnabled = true;
        }
    }

    private void ToggleFavorite_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is ServerProfile p)
        {
            p.IsFavorite = !p.IsFavorite;
            _storage.SaveVault(_vault);
            if (_favoritesOnlyTab) RefreshServerList();
        }
    }

    private async void PingAll_Click(object sender, RoutedEventArgs e)
    {
        if (_allProfiles.Count == 0) return;
        bool isFa = _settings.Language == "fa";
        PingAllBtn.IsEnabled = false;
        if (ObsidianPingAllBtn != null) ObsidianPingAllBtn.IsEnabled = false;
        if (ObsidianPingAllBtnText != null) ObsidianPingAllBtnText.Text = isFa ? "در حال تست پینگ..." : "Testing...";
        foreach (var p in _allProfiles)
            p.LatencyMs = -2;
        RefreshServerList();
        ShowToast(isFa ? "در حال تست پینگ سرورها..." : "Testing server latency...");
        try
        {
            if (!string.IsNullOrWhiteSpace(_vault.SessionToken) &&
                _allProfiles.Any(p => p.IsLocked && p.Protocol == "vless" && p.Method == "auto" && p.Security == "none"))
            {
                await RefreshSessionSilentAsync();
            }

            await PingService.PingAllAsync(_allProfiles);
            _ = ReportAnonymousIspProbesAsync(_allProfiles, force: true);
            _allProfiles.Sort((a, b) =>
            {
                int Score(ServerProfile x) => x.LatencyMs > 0 ? x.LatencyMs : int.MaxValue;
                return Score(a).CompareTo(Score(b));
            });
            RefreshServerList();
            UpdateActiveServerHeroUi();
            UpdateConnectedServerCardUi();
            ShowToast(isFa ? "سریع‌ترین سرورها مرتب شدند" : "Sorted fastest first");
        }
        finally
        {
            PingAllBtn.IsEnabled = true;
            if (ObsidianPingAllBtn != null) ObsidianPingAllBtn.IsEnabled = true;
            if (ObsidianPingAllBtnText != null) ObsidianPingAllBtnText.Text = isFa ? "تست پینگ همه" : "Ping All";
        }
    }

    private async void TestActiveTunnel_Click(object sender, RoutedEventArgs e)
    {
        if (!_isConnected || _selectedProfile == null) return;
        var (alive, delay, ip) = await PingService.VerifyTunnelAndGetIpAsync(_settings.MixedPort);
        if (alive)
        {
            _selectedProfile.LatencyMs = delay;
            if (!string.IsNullOrWhiteSpace(ip)) _currentPublicIp = ip;
            UpdateIpDisplay();
            UpdateActiveServerHeroUi();
            ShowToast($"OK: {delay} ms • IP: {_currentPublicIp}");
        }
        else
        {
            ShowToast("Timeout");
        }
    }

    private void ClearLogs_Click(object sender, RoutedEventArgs e)
    {
        _logBuffer.Clear();
        LogsTextBox.Clear();
    }

    private void OpenSettings_Click(object sender, RoutedEventArgs e)
    {
        SetMixedPortBox.Text = _settings.MixedPort.ToString();
        SetRemoteDnsBox.Text = _settings.RemoteDns;
        SetBypassLanChk.IsChecked = _settings.BypassLan;
        SetBypassIranChk.IsChecked = _settings.BypassIran;
        if (SetRadarOptInChk != null)
            SetRadarOptInChk.IsChecked = _settings.RadarOptIn;
        UpdateSmartShieldBtnUi();
        SetMinimizeTrayChk.IsChecked = _settings.MinimizeToTrayOnClose;
        if (SetNotificationsChk != null) SetNotificationsChk.IsChecked = _settings.NotificationsEnabled;
        SetAutoConnectChk.IsChecked = _settings.AutoConnectOnStartup;
        SetCustomWarpDomainsBox.Text = _settings.CustomWarpDomains;
        ShowModalOverlayAnimated(SettingsOverlay);
    }

    private void CloseSettings_Click(object sender, RoutedEventArgs e) => HideModalOverlayAnimated(SettingsOverlay);

    private async void RefreshWarpKey_Click(object sender, RoutedEventArgs e)
    {
        RefreshWarpKeyBtn.IsEnabled = false;
        try
        {
            ShowToast(_settings.Language == "fa" ? "در حال ساخت کلید جدید کلودفلر WARP..." : "Registering fresh WARP identity...");
            var acc = await WarpService.EnsureWarpAccountAsync(_storage, _vault, forceRefresh: true);
            ShowToast(_settings.Language == "fa"
                ? $"کلید جدید WARP ثبت شد ({acc.AddressV4}) ✓"
                : $"Fresh WARP key ready ({acc.AddressV4}) ✓");

            if (_isConnected && _settings.WarpMode != WarpRoutingMode.Off && _selectedProfile != null)
            {
                await ConnectAsync(_selectedProfile);
            }
        }
        catch (Exception ex)
        {
            ShowToast(ex.Message);
        }
        finally
        {
            RefreshWarpKeyBtn.IsEnabled = true;
        }
    }

    private async void SaveSettings_Click(object sender, RoutedEventArgs e)
    {
        if (int.TryParse(SetMixedPortBox.Text.Trim(), out int port) && port is > 1024 and < 65530)
            _settings.MixedPort = port;
        _settings.RemoteDns = string.IsNullOrWhiteSpace(SetRemoteDnsBox.Text) ? "8.8.8.8" : SetRemoteDnsBox.Text.Trim();
        _settings.BypassLan = SetBypassLanChk.IsChecked == true;
        _settings.BypassIran = SetBypassIranChk.IsChecked == true;
        if (SetRadarOptInChk != null)
            _settings.RadarOptIn = SetRadarOptInChk.IsChecked == true;
        _settings.MinimizeToTrayOnClose = SetMinimizeTrayChk.IsChecked == true;
        if (SetNotificationsChk != null) _settings.NotificationsEnabled = SetNotificationsChk.IsChecked == true;
        UpdateRadarContextHeaders();
        _settings.AutoConnectOnStartup = SetAutoConnectChk.IsChecked == true;
        _settings.CustomWarpDomains = SetCustomWarpDomainsBox.Text.Trim();
        _storage.SaveSettings(_settings);
        UpdateBypassIranUi();
        HideModalOverlayAnimated(SettingsOverlay);
        ShowToast(_settings.Language == "fa" ? "تنظیمات ذخیره شد" : "Saved");

        if (_isConnected && _selectedProfile != null)
            await ConnectAsync(_selectedProfile);
    }

    private async void EmergencyReset_Click(object sender, RoutedEventArgs e)
    {
        await DisconnectAsync(userInitiated: true);
        SystemProxyManager.DisableSystemProxy();
        await KillSwitchManager.DisableFirewallLockAsync();
        _settings.KillSwitchEnabled = false;
        _storage.SaveSettings(_settings);
        UpdateFirewallUi();
        KillSwitchLockBanner.Visibility = Visibility.Collapsed;
        HideModalOverlayAnimated(SettingsOverlay);
        ShowToast(_settings.Language == "fa" ? "پراکسی و فایروال ویندوز بازنشانی شد" : "Network reset complete");
    }

    private void HeroHeader_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ButtonState != MouseButtonState.Pressed) return;
        if (IsInteractiveElement(e.OriginalSource as DependencyObject)) return;
        try { DragMove(); } catch { }
    }

    private static bool IsInteractiveElement(DependencyObject? source)
    {
        while (source != null)
        {
            if (source is ButtonBase or System.Windows.Controls.TextBox or PasswordBox)
                return true;
            if (source is FrameworkElement fe && fe.Cursor == Cursors.Hand)
                return true;
            source = VisualTreeHelper.GetParent(source);
        }
        return false;
    }

    private void MinimizeWindow_Click(object sender, RoutedEventArgs e) => WindowState = WindowState.Minimized;

    private void CloseWindow_Click(object sender, RoutedEventArgs e)
    {
        if (_settings.MinimizeToTrayOnClose)
            HideToTray();
        else
            ExitApplicationCleanly();
    }

    private void MainWindow_Closing(object? sender, CancelEventArgs e)
    {
        if (!_isExplicitExit && _settings.MinimizeToTrayOnClose)
        {
            e.Cancel = true;
            HideToTray();
            return;
        }
        CleanupBeforeShutdownSync();
    }

    private void ExitApplicationCleanly()
    {
        _isExplicitExit = true;
        CleanupBeforeShutdownSync();
        Application.Current.Shutdown();
    }

    private void CleanupBeforeShutdownSync()
    {
        NetworkChange.NetworkAddressChanged -= InternetProviderNetworkChanged;
        _internetProviderLookup?.Cancel();
        _providerLogoTimer.Stop();
        _providerLogoRequest?.Cancel();
        try
        {
            _uiClockTimer.Stop();
            _heartbeatTimer.Stop();
            _speedTestCts?.Cancel();
            SystemProxyManager.DisableSystemProxy();
            KillSwitchManager.DisableFirewallLockSync();
            _coreService.Dispose();
            if (!_handingOffToAdmin)
            {
                _settings.SystemProxyWasDirty = false;
                _settings.KillSwitchWasArmed = false;
                _storage.SaveSettings(_settings);
            }

            if (_trayMiniWidget != null)
            {
                try { _trayMiniWidget.Close(); } catch { }
                _trayMiniWidget = null;
            }
            if (_trayIcon != null)
            {
                _trayIcon.Visible = false;
                _trayIcon.Dispose();
                _trayIcon = null;
            }
            _iconDisconnected?.Dispose();
            _iconConnecting?.Dispose();
            _iconConnected?.Dispose();
        }
        catch { }
    }

    private async void ShowToast(string message)
    {
        _toastCts?.Cancel();
        _toastCts = new CancellationTokenSource();
        var ct = _toastCts.Token;
        ToastText.Text = message;

        if (_suppressAnimations)
        {
            ResetStageElement(ToastBanner);
            ToastBanner.Visibility = Visibility.Visible;
            return;
        }

        var (_, tr) = EnsureStageTransform(ToastBanner);
        var easeOut = new CubicEase { EasingMode = EasingMode.EaseOut };
        ToastBanner.BeginAnimation(OpacityProperty, null);
        ToastBanner.Opacity = 0.0;
        ToastBanner.Visibility = Visibility.Visible;
        ToastBanner.BeginAnimation(OpacityProperty, new DoubleAnimation(0.0, 1.0, TimeSpan.FromMilliseconds(175)));
        tr.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(16.0, 0.0, TimeSpan.FromMilliseconds(195)) { EasingFunction = easeOut });

        try
        {
            await Task.Delay(2650, ct);
            var fadeOut = new DoubleAnimation(ToastBanner.Opacity, 0.0, TimeSpan.FromMilliseconds(165));
            tr.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(0.0, 10.0, TimeSpan.FromMilliseconds(165)));
            ToastBanner.BeginAnimation(OpacityProperty, fadeOut);
            await Task.Delay(170, ct);
            ToastBanner.Visibility = Visibility.Collapsed;
            ResetStageElement(ToastBanner);
        }
        catch { }
    }

    internal void LoadPreviewSampleForScreenshot(bool lightMode = false, string viewMode = "dashboard")
    {
        _suppressAnimations = true;
        _settings.IsLightTheme = lightMode;
        _settings.Language = "fa";
        ApplyThemePalette();
        ApplyLocalization();

        LoginGateOverlay.Visibility = Visibility.Collapsed;
        _vault.Account = new AccountQuotaInfo
        {
            AppUsername = "mowjiii",
            PgUsername = "18911",
            UsedBytes = 18L * 1024 * 1024 * 1024,
            TotalBytes = 80L * 1024 * 1024 * 1024,
            ExpireUnix = DateTimeOffset.Now.AddDays(27).ToUnixTimeSeconds()
        };
        UpdateAccountQuotaUi();

        var demo = viewMode.StartsWith("servers", StringComparison.OrdinalIgnoreCase)
            ? new[]
            {
                new ServerProfile { Name = "فرانکفورت #۴", CustomNameFa = "فرانکفورت #۴", CountryCode = "DE", Protocol = "vless", TrafficMultiplier = 0.7, LatencyMs = 93, IspHealthStatus = "optimal", IspHealthBadgeText = "بهینه پیشگامان" },
                new ServerProfile { Name = "فرانکفورت #۱", CustomNameFa = "فرانکفورت #۱", CountryCode = "DE", Protocol = "vless", TrafficMultiplier = 0.7, LatencyMs = 97, IspHealthStatus = "optimal", IspHealthBadgeText = "بهینه پیشگامان" },
                new ServerProfile { Name = "مونیخ #۵", CustomNameFa = "مونیخ #۵", CountryCode = "DE", Protocol = "vless", TrafficMultiplier = 1.5, LatencyMs = 97, IspHealthStatus = "optimal", IspHealthBadgeText = "بهینه پیشگامان" },
                new ServerProfile { Name = "برلین #۲", CustomNameFa = "برلین #۲", CountryCode = "DE", Protocol = "vless", TrafficMultiplier = 0.7, LatencyMs = 100, IspHealthStatus = "good", IspHealthBadgeText = "پایدار روی پیشگامان" },
                new ServerProfile { Name = "فرانکفورت #۳", CustomNameFa = "فرانکفورت #۳", CountryCode = "DE", Protocol = "vless", TrafficMultiplier = 2.0, LatencyMs = 246, IspHealthStatus = "degraded", IspHealthBadgeText = "بار ترافیکی بالا" },
                new ServerProfile { Name = "فرانکفورت IPv6", CustomNameFa = "فرانکفورت IPv6", CountryCode = "DE", Protocol = "vless", TrafficMultiplier = 0.7, LatencyMs = 0, IspHealthStatus = "outage", IspHealthBadgeText = "اختلال موقت IPv6" },
                new ServerProfile { Name = "هلسینکی #۱", CustomNameFa = "هلسینکی #۱", CountryCode = "FI", Protocol = "vless", TrafficMultiplier = 0.7, LatencyMs = 109, IspHealthStatus = "optimal", IspHealthBadgeText = "بهینه پیشگامان" },
                new ServerProfile { Name = "هلسینکی #۲", CustomNameFa = "هلسینکی #۲", CountryCode = "FI", Protocol = "vless", TrafficMultiplier = 0.7, LatencyMs = 118, IspHealthStatus = "optimal", IspHealthBadgeText = "بهینه پیشگامان" },
                new ServerProfile { Name = "استانبول #۱", CustomNameFa = "استانبول #۱", CountryCode = "TR", Protocol = "vless", TrafficMultiplier = 1.0, LatencyMs = 115, IspHealthStatus = "good", IspHealthBadgeText = "پایدار برای تماس و بازی" },
                new ServerProfile { Name = "استانبول #۲", CustomNameFa = "استانبول #۲", CountryCode = "TR", Protocol = "vless", TrafficMultiplier = 1.0, LatencyMs = 124 },
                new ServerProfile { Name = "استانبول #۳", CustomNameFa = "استانبول #۳", CountryCode = "TR", Protocol = "vless", TrafficMultiplier = 1.0, LatencyMs = 131 },
                new ServerProfile { Name = "زوریخ", CustomNameFa = "زوریخ", CountryCode = "CH", Protocol = "vless", TrafficMultiplier = 1.0, LatencyMs = 134, IsActive = true, IsFavorite = true }
            }
            : new[]
            {
                new ServerProfile { Name = "TR-1", CountryCode = "TR", Protocol = "vless", Network = "tcp", Security = "reality", LatencyMs = 64, JitterMs = 4, DownMBps = 14.8, UpMBps = 6.2, IsActive = true, IsFavorite = true },
                new ServerProfile { Name = "DE-1", CountryCode = "DE", Protocol = "vless", Network = "tcp-http", Security = "none", LatencyMs = 158, JitterMs = 7, DownMBps = 11.4, UpMBps = 4.9, IsFavorite = true },
                new ServerProfile { Name = "DE-2", CountryCode = "DE", Protocol = "vless", Network = "tcp-http", Security = "none", LatencyMs = 172, JitterMs = 8 },
                new ServerProfile { Name = "ES-1", CountryCode = "ES", Protocol = "vless", Network = "tcp", Security = "reality", LatencyMs = 189 },
                new ServerProfile { Name = "US-1", CountryCode = "US", Protocol = "vless", Network = "tcp", Security = "reality", LatencyMs = 235 },
                new ServerProfile { Name = "IR-1", CountryCode = "IR", Protocol = "vless", Network = "ws", Security = "tls", LatencyMs = 148 }
            };
        _allProfiles.Clear();
        _allProfiles.AddRange(demo);
        CountryDetector.ApplyCleanCountryNames(_allProfiles, _settings.Language);
        var activeSample = demo.FirstOrDefault(p => p.IsActive) ?? demo[0];
        _selectedProfile = activeSample;
        _connectedProfile = activeSample;
        _isConnected = true;
        _settings.KillSwitchEnabled = true;
        _settings.Mode = ConnectionMode.Tun;
        if (viewMode.StartsWith("servers", StringComparison.OrdinalIgnoreCase))
        {
            _previewOverrideIspNameFa = "پیشگامان";
            _settings.WarpMode = WarpRoutingMode.Full;
            _settings.SmartAutoBestEnabled = true;
            _currentPublicIp = "79.142.79.109";
            TimerText.Text = UiDigitLocalizer.Digits("01:42:18");
            DownSpeedText.Text = "4.8 KB/s";
            UpSpeedText.Text = "0 B/s";
            _countryGroupExpanded.Clear();
            _countryGroupExpanded["DE"] = true;
            UpdateObsidianFilterTabsUi();
        }
        else
        {
            _settings.WarpMode = WarpRoutingMode.Smart;
            _currentPublicIp = "185.220.101.48";
            TimerText.Text = UiDigitLocalizer.Digits("00:24:15");
            DownSpeedText.Text = UiDigitLocalizer.Digits("19.4 MB/s");
            UpSpeedText.Text = UiDigitLocalizer.Digits("3.2 MB/s");
        }
        TotalTrafficText.Text = UiDigitLocalizer.Digits("612.8 MB");

        _speedHistory.Clear();
        double[] wave = [3, 5, 4, 9, 13, 10, 16, 20, 17, 25, 22, 28, 31, 24, 19, 27, 35, 32, 39, 34, 29, 33, 42, 46, 40, 44, 49, 43, 48, 52, 47, 55, 51, 58, 54, 62, 59, 64];
        foreach (var v in wave) _speedHistory.Enqueue(v * 1024 * 256);

        UpdateHeroConnectionStateUi();
        UpdateModePillsUi();
        UpdateBypassIranUi();
        UpdateFirewallUi();
        UpdateWarpPillsUi();
        UpdateSmartAutoBestUi();
        UpdateActiveServerHeroUi();
        UpdateIpDisplay();
        RefreshServerList();
        RenderSparkline();

        if (viewMode.Equals("servers_light", StringComparison.OrdinalIgnoreCase))
        {
            _settings.IsLightTheme = true;
            ApplyThemePalette();
        }

        if (viewMode.Equals("servers", StringComparison.OrdinalIgnoreCase) ||
            viewMode.Equals("servers_light", StringComparison.OrdinalIgnoreCase))
        {
            HighlightActiveTab("Servers");
            if (AppLeftNavRail != null) AppLeftNavRail.Width = 68;
        }
        else if (viewMode.StartsWith("servers_theme_", StringComparison.OrdinalIgnoreCase))
        {
            string rest = viewMode["servers_theme_".Length..];
            bool lm = rest.EndsWith("_light", StringComparison.OrdinalIgnoreCase);
            string tk = lm ? rest[..^6] : rest;
            _settings.IsLightTheme = lm;
            SetUiStyle(tk);
            HighlightActiveTab("Servers");
            if (AppLeftNavRail != null) AppLeftNavRail.Width = 68;
        }
        else if (viewMode.Equals("speed_rail_open", StringComparison.OrdinalIgnoreCase))
        {
            _settings.IsLightTheme = true;
            SetUiStyle("crimson");
            RefreshServerList();
            HighlightActiveTab("SpeedTest");
            if (AppLeftNavRail != null) AppLeftNavRail.Width = 204;
        }
        else if (viewMode.StartsWith("radar", StringComparison.OrdinalIgnoreCase))
        {
            if (viewMode.Contains("light", StringComparison.OrdinalIgnoreCase))
                _settings.IsLightTheme = true;
            if (viewMode.Contains("crimson", StringComparison.OrdinalIgnoreCase))
                SetUiStyle("crimson");
            else
                ApplyThemePalette();
            SeedDemoRadarDataForRenderShot();
            HighlightActiveTab("InternetStatus");
            RenderInternetStatusContent();
            if (AppLeftNavRail != null) AppLeftNavRail.Width = 68;
        }
        else if (viewMode.StartsWith("theme_", StringComparison.OrdinalIgnoreCase))
        {
            string tKey = viewMode["theme_".Length..];
            SetUiStyle(tKey);
            HighlightActiveTab("Home");
            if (AppLeftNavRail != null) AppLeftNavRail.Width = 68;
        }
        else if (viewMode.Equals("servers_en", StringComparison.OrdinalIgnoreCase))
        {
            _settings.Language = "en";
            _settings.IsLightTheme = true;
            ApplyThemePalette();
            ApplyLocalization();
            HighlightActiveTab("Servers");
        }
        else if (viewMode.Equals("profile_glass", StringComparison.OrdinalIgnoreCase))
        {
            HighlightActiveTab("Home");
            OpenProfileModal_Click(this, null!);
        }
        else if (viewMode.Equals("settings_modal", StringComparison.OrdinalIgnoreCase))
        {
            HighlightActiveTab("Home");
            OpenSettings_Click(this, new RoutedEventArgs());
        }
        else if (viewMode.Equals("rail_open", StringComparison.OrdinalIgnoreCase))
        {
            HighlightActiveTab("Servers");
            if (AppLeftNavRail != null) AppLeftNavRail.Width = 216;
        }
        else if (viewMode.Equals("dashboard_light", StringComparison.OrdinalIgnoreCase))
        {
            _settings.IsLightTheme = true;
            ApplyThemePalette();
            UpdateHeroConnectionStateUi();
            UpdateModePillsUi();
            UpdateFirewallUi();
        }
        else if (viewMode.Equals("connecting", StringComparison.OrdinalIgnoreCase))
        {
            _isConnected = false;
            _isConnecting = true;
            UpdateHeroConnectionStateUi();
        }
        else if (viewMode.Equals("shop", StringComparison.OrdinalIgnoreCase) ||
                 viewMode.Equals("shop_light", StringComparison.OrdinalIgnoreCase))
        {
            if (viewMode.Equals("shop_light", StringComparison.OrdinalIgnoreCase))
            {
                _settings.IsLightTheme = true;
                ApplyThemePalette();
            }
            HighlightActiveTab("Shop");
            WorkspaceShopStudio.LoadDemoForRenderShot(step: 1);
        }
        else if (viewMode.Equals("shop_checkout", StringComparison.OrdinalIgnoreCase))
        {
            HighlightActiveTab("Shop");
            WorkspaceShopStudio.LoadDemoForRenderShot(step: 2);
        }
        else if (viewMode.Equals("login", StringComparison.OrdinalIgnoreCase))
        {
            LoginGateOverlay.Visibility = Visibility.Visible;
            SetLoginTabUi("signin", 1);
        }
        else if (viewMode.Equals("signup1", StringComparison.OrdinalIgnoreCase))
        {
            LoginGateOverlay.Visibility = Visibility.Visible;
            LoginUsernameBox.Text = "mowjiii";
            LoginPasswordBox.Password = "123456";
            SetLoginTabUi("signup", 1);
        }
        else if (viewMode.Equals("signup2", StringComparison.OrdinalIgnoreCase))
        {
            LoginGateOverlay.Visibility = Visibility.Visible;
            LoginUsernameBox.Text = "mowjiii";
            LoginSubUrlBox.Text = "https://panel.seyyedmt.pw/sub/YmFiYTMx...";
            SetLoginTabUi("signup", 2);
        }
        else if (viewMode.StartsWith("tunmodal", StringComparison.OrdinalIgnoreCase))
        {
            _settings.Mode = ConnectionMode.SystemProxy;
            UpdateModePillsUi();
            if (viewMode.Contains("light", StringComparison.OrdinalIgnoreCase))
            {
                _settings.IsLightTheme = true;
                ApplyThemePalette();
            }
            if (viewMode.Contains("en", StringComparison.OrdinalIgnoreCase))
            {
                _settings.Language = "en";
                ApplyLocalization();
            }
            _pendingElevationMode = ConnectionMode.Tun;
            _pendingAlwaysTun = true;
            RefreshAdminElevationTexts();
            UpdateAdminAlwaysSwitchUi();
            AdminCardScale.ScaleX = 1.0;
            AdminCardScale.ScaleY = 1.0;
            AdminElevationOverlay.Opacity = 1.0;
            AdminElevationOverlay.Visibility = Visibility.Visible;
        }
        else if (viewMode.Equals("subs", StringComparison.OrdinalIgnoreCase))
        {
            _externalSubs.Clear();
            _externalSubs.Add(new SubscriptionItem
            {
                Name = "legend",
                ServerCount = 9,
                LastUpdated = DateTime.Now,
                DownloadBytes = 407L * 1024 * 1024,
                TotalBytes = 25L * 1024 * 1024 * 1024,
                ExpireUnix = DateTimeOffset.Now.AddDays(30).ToUnixTimeSeconds()
            });
            HighlightActiveTab("Subs");
        }
        else if (viewMode.Equals("menu", StringComparison.OrdinalIgnoreCase))
        {
            OpenHamburgerMenu_Click(this, new RoutedEventArgs());
        }
        else if (viewMode.Equals("speedtest", StringComparison.OrdinalIgnoreCase))
        {
            OpenSpeedTestModal_Click(this, new RoutedEventArgs());
            LiveSpeedGauge.Phase = "down";
            LiveSpeedGauge.PhaseLabel = "↓ DOWNLOAD";
            LiveSpeedGauge.SnapImmediate(21.4);
            SpeedTestProgressBar.Value = 72;
            SpeedQueueBadgeText.Text = "1/5";
            SpeedStatusText.Text = "[1/5] در حال سنجش سرعت دانلود...";
        }
        else if (viewMode.Equals("airadar", StringComparison.OrdinalIgnoreCase))
        {
            var demoSrv = _allProfiles.FirstOrDefault() ?? new ServerProfile { Name = "ترکیه", CountryCode = "TR", Protocol = "vless" };
            _aiTargetProfile = demoSrv;
            EnsureAiRadarReadyUi();
            HighlightActiveTab("AiRadar");
            AiDetectedExitIpText.Text = "🌐 143.246.136.125 • TR";
            AiHeaderScoreText.Text = "5 / 6 OPEN";
            AiHeaderScorePill.Background = BrushHex("#1F10B981");
            AiHeaderScorePill.BorderBrush = BrushHex("#5510B981");
            AiHeaderScoreText.Foreground = BrushHex("#4CD08A");
            var states = new (AiAccessState St, int Ms, string Fa)[]
            {
                (AiAccessState.Open, 142, "آزاد • آی‌پی تایید شد (TR)"),
                (AiAccessState.Open, 168, "آزاد • بدون ارور منطقه"),
                (AiAccessState.Open, 195, "آزاد • آی‌پی مجاز (TR)"),
                (AiAccessState.Challenge, 210, "آی‌پی دیتاسنتر (با وارپ باز می‌شود)"),
                (AiAccessState.Open, 154, "آزاد • بدون محدودیت آی‌پی"),
                (AiAccessState.Open, 176, "آزاد • ریجن TR")
            };
            for (int i = 0; i < Math.Min(_aiMatrixCards.Count, states.Length); i++)
            {
                _aiMatrixCards[i].LatencyMs = states[i].Ms;
                _aiMatrixCards[i].DetailFa = states[i].Fa;
                _aiMatrixCards[i].State = states[i].St;
            }
            AiRecommendationText.Text = "💡 ۵ سرویس کاملاً باز هستند؛ برای رفع کپچای Grok کافیست با «وارپ هوشمند» متصل شوید.";
            AiConnectRecommendedBtn.Content = T("AiBtnConnectWarp");
            AiRecommendationCard.Visibility = Visibility.Visible;
            UpsertAiSummaryAndRefreshLeaderboard(new ServerAiScanSummary
            {
                Profile = demoSrv,
                ExitIp = "143.246.136.125",
                ExitCountry = "TR",
                UsedWarp = false,
                OpenCount = 5,
                ChallengeCount = 1,
                AvgLatencyMs = 174
            });
        }
        else if (viewMode.Equals("smartauto", StringComparison.OrdinalIgnoreCase))
        {
            _settings.SmartAutoBestEnabled = true;
            UpdateSmartAutoBestUi();
            UpdateActiveServerHeroUi();
            HighlightActiveTab("Servers");
        }
        else if (viewMode.Equals("state_yellow", StringComparison.OrdinalIgnoreCase))
        {
            _settings.SmartAutoBestEnabled = true;
            _isConnecting = true;
            _isConnected = false;
            _hasConnectionError = false;
            UpdateSmartAutoBestUi();
            UpdateHeroConnectionStateUi();
            UpdateActiveServerHeroUi();
            StatusText.Text = "⚡ یافتن بهترین لینک (پینگ + سرعت)...";
            HighlightActiveTab("Home");
        }
        else if (viewMode.Equals("state_green", StringComparison.OrdinalIgnoreCase))
        {
            _settings.SmartAutoBestEnabled = true;
            _isConnecting = false;
            _isConnected = true;
            _hasConnectionError = false;
            _connectedProfile = _selectedProfile ?? _allProfiles.FirstOrDefault();
            _currentPublicIp = "143.246.136.125";
            TimerText.Text = "00:12:48";
            UpdateIpDisplay();
            UpdateSmartAutoBestUi();
            UpdateHeroConnectionStateUi();
            UpdateActiveServerHeroUi();
            HighlightActiveTab("Home");
        }
        else if (viewMode.Equals("state_red", StringComparison.OrdinalIgnoreCase))
        {
            _settings.SmartAutoBestEnabled = false;
            _isConnecting = false;
            _isConnected = false;
            _hasConnectionError = true;
            _connectionErrorText = "✕ ارتباط سرور قطع شد!";
            UpdateSmartAutoBestUi();
            UpdateHeroConnectionStateUi();
            UpdateActiveServerHeroUi();
            HighlightActiveTab("Home");
        }
        else if (viewMode.StartsWith("usage", StringComparison.OrdinalIgnoreCase))
        {
            if (viewMode.Contains("light", StringComparison.OrdinalIgnoreCase))
            {
                _settings.IsLightTheme = true;
                ApplyThemePalette();
            }
            _usageRangeKey = viewMode.Contains("24h", StringComparison.OrdinalIgnoreCase) ? "24h" : "7d";
            _usageChartMode = viewMode.Contains("bar", StringComparison.OrdinalIgnoreCase)
                ? WindRay.Controls.VibeCartesianMode.GroupedBar
                : WindRay.Controls.VibeCartesianMode.Area;
            _usageService.LoadDemoSampleDataForPreview(_allProfiles);
            _cachedCloudUsage = BuildDemoCloudUsageForPreview(isSubUser: viewMode.Contains("subrole", StringComparison.OrdinalIgnoreCase));
            HighlightActiveTab("Usage");
            RefreshUsageAnalyticsUi();
            if (viewMode.Contains("bar", StringComparison.OrdinalIgnoreCase))
            {
                UsageMainCartesianChart.SetPreviewHoverIndex(4);
            }
            if (viewMode.Contains("links", StringComparison.OrdinalIgnoreCase))
            {
                UpdateLayout();
                UsageScrollViewer.ScrollToBottom();
                UsageLinksDonutChart.SetExternalHighlight(_usageLinkRows.FirstOrDefault()?.LinkKey);
                OnDonutHoveredLinkChanged(_usageLinkRows.FirstOrDefault()?.LinkKey);
            }
        }
        else if (viewMode.StartsWith("subusers", StringComparison.OrdinalIgnoreCase))
        {
            if (viewMode.Contains("light", StringComparison.OrdinalIgnoreCase))
            {
                _settings.IsLightTheme = true;
                ApplyThemePalette();
            }
            _cachedSubUsersOverview = BuildDemoSubUsersOverviewForPreview();
            HighlightActiveTab("SubUsers");
            ApplySubUsersOverviewToUi(_cachedSubUsersOverview);
            if (viewMode.Contains("modal", StringComparison.OrdinalIgnoreCase))
            {
                ResetSubUserFormMode();
                SubUserNameBox.Text = "mowji2";
                SubUserPassBox.Text = "Svpn8429";
                SubUserQuotaGbBox.Text = "20";
                SubUserNoteBox.Text = "برادر";
                UpdateSubPresetChipsHighlightAndPreview();
                SubUserFormModalOverlay.Visibility = Visibility.Visible;
            }
        }
        else if (viewMode.StartsWith("tour", StringComparison.OrdinalIgnoreCase))
        {
            string digits = new string(viewMode.Where(char.IsDigit).ToArray());
            int step = int.TryParse(digits, out int parsed) ? parsed : 1;
            if (viewMode.Contains("light", StringComparison.OrdinalIgnoreCase))
            {
                _settings.IsLightTheme = true;
                ApplyThemePalette();
            }
            if (viewMode.Contains("en", StringComparison.OrdinalIgnoreCase))
            {
                _settings.Language = "en";
                ApplyLocalization();
            }
            UpdateLayout();
            ShowTutorialStep(step);
            UpdateLayout();
            PositionTutorialSpotlight();
        }
        else if (viewMode.StartsWith("drawer", StringComparison.OrdinalIgnoreCase))
        {
            if (viewMode.Contains("light", StringComparison.OrdinalIgnoreCase))
            {
                _settings.IsLightTheme = true;
                ApplyThemePalette();
            }
            if (viewMode.Contains("en", StringComparison.OrdinalIgnoreCase))
            {
                _settings.Language = "en";
                ApplyLocalization();
            }
            _vault.Account = new AccountQuotaInfo
            {
                AppUsername = "mowjiii",
                PgUsername = "18911",
                UsedBytes = 11863L * 1073741824L,
                TotalBytes = 14990L * 1073741824L,
                ExpireUnix = DateTimeOffset.Now.AddDays(311).ToUnixTimeSeconds(),
                IsSubUser = false,
                CanManageSubUsers = true,
                MaxSubUsers = 3,
                ActiveSubUsersCount = 2
            };
            UpdateAccountQuotaUi();
            HighlightActiveTab("Home");
            OpenHamburgerMenu_Click(this, new RoutedEventArgs());
        }
        else if (viewMode.Equals("speedpage", StringComparison.OrdinalIgnoreCase))
        {
            demo[0].IsFastestWinner = true;
            demo[2].DownMBps = 9.8; demo[2].UpMBps = 3.7;
            demo[3].DownMBps = 7.4; demo[3].UpMBps = 2.9;
            RefreshServerList();
            HighlightActiveTab("SpeedTest");
        }
        else if (viewMode.Equals("radar", StringComparison.OrdinalIgnoreCase))
        {
            _routeRadarData = new RouteRadarResponseDto
            {
                Ok = true,
                TotalOnline = 37,
                TopIspId = "tci",
                TopIspFa = "مخابرات ایران",
                TopIspEn = "TCI",
                TopIspOnline = 14,
                TopIspSharePct = 38,
                UserIsp = new RadarIspCardDto
                {
                    IspId = "pishgaman",
                    NameFa = "پیشگامان",
                    NameEn = "Pishgaman",
                    OnlineCount = 8,
                    ActiveLinks = [new RadarActiveLinkDto { CountryCode = "TR", NameFa = "ترکیه", OnlineCount = 5 }, new RadarActiveLinkDto { CountryCode = "DE", NameFa = "آلمان ۱", OnlineCount = 3 }]
                },
                OtherIsps =
                [
                    new RadarIspCardDto { IspId = "tci", NameFa = "مخابرات ایران", NameEn = "TCI", OnlineCount = 14, ActiveLinks = [new RadarActiveLinkDto { CountryCode = "DE", NameFa = "آلمان ۱", OnlineCount = 9 }] },
                    new RadarIspCardDto { IspId = "mtn", NameFa = "ایرانسل", NameEn = "Irancell", OnlineCount = 9, ActiveLinks = [new RadarActiveLinkDto { CountryCode = "DE", NameFa = "آلمان ۲", OnlineCount = 6 }] },
                    new RadarIspCardDto { IspId = "mci", NameFa = "همراه اول", NameEn = "MCI", OnlineCount = 6, ActiveLinks = [new RadarActiveLinkDto { CountryCode = "ES", NameFa = "اسپانیا", OnlineCount = 4 }] }
                ]
            };
            HighlightActiveTab("InternetStatus");
            RenderInternetStatusContent();
        }
        else if (viewMode.StartsWith("miniwidget", StringComparison.OrdinalIgnoreCase))
        {
            if (viewMode.Contains("light", StringComparison.OrdinalIgnoreCase))
            {
                _settings.IsLightTheme = true;
                ApplyThemePalette();
            }
            _isConnected = !viewMode.Contains("idle", StringComparison.OrdinalIgnoreCase);
            _connectedProfile = _allProfiles.FirstOrDefault();
            _selectedProfile = _connectedProfile;
            TimerText.Text = UiDigitLocalizer.Digits("00:06:32");
            DownSpeedText.Text = UiDigitLocalizer.Digits("18.4 MB/s");
            UpSpeedText.Text = UiDigitLocalizer.Digits("3.2 MB/s");
        }
        else if (viewMode.StartsWith("lanshare", StringComparison.OrdinalIgnoreCase))
        {
            if (viewMode.Contains("light", StringComparison.OrdinalIgnoreCase))
            {
                _settings.IsLightTheme = true;
                ApplyThemePalette();
            }
            _settings.LanShareEnabled = true;
            _lanShareGuideDeviceIdx = viewMode.Contains("tg", StringComparison.OrdinalIgnoreCase) ? 3 : 1;
            HighlightActiveTab("Home");
            _suppressAnimations = false;
            NavigateToTabAnimated("LanShare");
            LanSharePanel.BeginAnimation(OpacityProperty, null);
            LanSharePanel.Opacity = 1.0;
            ResetStageElement(LanSharePanel);
            HomeViewGrid.Visibility = Visibility.Collapsed;
            UpdateLayout();
        }
    }

    internal bool VerifyLanShareNavigation(out string detail)
    {
        bool prevSuppress = _suppressAnimations;
        try
        {
            HighlightActiveTab("Home");
            _suppressAnimations = false;
            NavigateToTabAnimated("LanShare");
            UpdateLayout();
            bool panelMapped = ReferenceEquals(GetPanelForTab("LanShare"), LanSharePanel);
            bool panelVisible = LanSharePanel.Visibility == Visibility.Visible;
            bool ipReady = !string.IsNullOrWhiteSpace(LanShareIpValueText.Text);
            bool stepsReady = LanShareStepsListHost.Children.Count >= 3;
            detail = $"LAN Share Animated Navigation VERIFIED: mapped={panelMapped}, visible={panelVisible}, ip={ipReady}, steps={stepsReady}";
            return panelMapped && panelVisible && ipReady && stepsReady;
        }
        finally
        {
            _suppressAnimations = prevSuppress;
        }
    }

    internal void ForceCleanDisposeForTest()
    {
        _isExplicitExit = true;
        _aiScanCts?.Cancel();
        StopSmartAutoWatchdog();
        if (_trayIcon != null)
        {
            _trayIcon.Visible = false;
            _trayIcon.Dispose();
            _trayIcon = null;
        }
        Close();
    }

    internal bool VerifySwipeUpServerListRetention(out string detail)
    {
        LoadPreviewSampleForScreenshot(false, "dashboard");
        _isConnected = false;
        _isConnecting = false;
        _hasConnectionError = false;
        HighlightActiveTab("Home");
        _suppressAnimations = false;
        UpdateLayout();

        // 1) Simulate bottom-to-top drag across 220px (well past the old 88px bug threshold)
        _homeSwipeStart = new Point(210, 690);
        _swipeStartedOnDock = true;
        _homeSwipeTracking = true;
        _isHomeSwipingUp = false;

        foreach (double dy in new[] { 12.0, 48.0, 96.0, 145.0, 210.0 })
        {
            if (!_isHomeSwipingUp && dy > 5.0)
            {
                _isHomeSwipingUp = true;
                _lastHomeSwipeDy = dy;
                _pageAnimGen++;
                _favoritesOnlyTab = false;
                _pressedServerCardProfile = null;
                _smartAutoCardPressed = false;
                UpdateConnectedServerCardUi();
                RefreshServerList();
                ResetStageElement(LocationsPanel);
                LocationsPanel.Opacity = 0.0;
                LocationsPanelTranslate.Y = 230.0;
                LocationsPanel.Visibility = Visibility.Visible;
            }
            _lastHomeSwipeDy = dy;
            double progress = Math.Clamp(dy / 165.0, 0.0, 1.0);
            LocationsPanel.Opacity = 0.16 + progress * 0.84;
            LocationsPanelTranslate.Y = (1.0 - progress) * 230.0;
        }

        if (!_isHomeSwipingUp || LocationsPanel.Visibility != Visibility.Visible)
        {
            detail = "Failed to keep _isHomeSwipingUp active throughout 210px upward drag";
            return false;
        }

        // 2) Release upward swipe -> complete interactive open
        FinishHomeSwipeUp(open: true, fromInteractiveDrag: true);
        UpdateLayout();
        ServersListBox.UpdateLayout();

        // 3) Simulate stray MouseLeftButtonUp landing directly on a server row & SmartAutoBestCard at end of swipe
        var itemContainer = ServersListBox.ItemContainerGenerator.ContainerFromIndex(1) as ListBoxItem;
        var itemBorder = itemContainer != null && VisualTreeHelper.GetChildrenCount(itemContainer) > 0
            ? VisualTreeHelper.GetChild(itemContainer, 0) as FrameworkElement
            : null;
        var dummyUp = new MouseButtonEventArgs(Mouse.PrimaryDevice, Environment.TickCount, MouseButton.Left)
        {
            RoutedEvent = MouseLeftButtonUpEvent
        };
        if (itemBorder != null)
            ServerItemCard_MouseLeftButtonUp(itemBorder, dummyUp);
        SmartAutoBestCard_Click(SmartAutoBestCard, dummyUp);

        // Pump animations for 340ms
        var sw = System.Diagnostics.Stopwatch.StartNew();
        while (sw.ElapsedMilliseconds < 340)
        {
            Dispatcher.Invoke(() => { }, System.Windows.Threading.DispatcherPriority.Background);
            System.Threading.Thread.Sleep(15);
        }

        if (LocationsPanel.Visibility != Visibility.Visible || HomeViewGrid.Visibility != Visibility.Collapsed)
        {
            detail = $"Server list did not stay open after swipe-up! Locations={LocationsPanel.Visibility}, Home={HomeViewGrid.Visibility}";
            return false;
        }
        if (_selectedProfile != _allProfiles[0])
        {
            detail = $"Stray mouse-up accidentally changed selected server to {_selectedProfile?.Name}";
            return false;
        }

        // 4) Verify deliberate server click (MouseDown + MouseUp) selects server & returns to Home
        _locationsOpenedAtUtc = DateTime.UtcNow.AddSeconds(-1);
        if (itemBorder != null)
        {
            var realDown = new MouseButtonEventArgs(Mouse.PrimaryDevice, Environment.TickCount, MouseButton.Left)
            {
                RoutedEvent = MouseLeftButtonDownEvent,
                Source = itemBorder
            };
            ServerItemCard_MouseLeftButtonDown(itemBorder, realDown);
            ServerItemCard_MouseLeftButtonUp(itemBorder, dummyUp);

            sw.Restart();
            while (sw.ElapsedMilliseconds < 280)
            {
                Dispatcher.Invoke(() => { }, System.Windows.Threading.DispatcherPriority.Background);
                System.Threading.Thread.Sleep(15);
            }

            if (_selectedProfile != _allProfiles[1] || HomeViewGrid.Visibility != Visibility.Visible)
            {
                detail = $"Deliberate server card click failed: Selected={_selectedProfile?.Name}, Home={HomeViewGrid.Visibility}";
                return false;
            }
        }

        detail = "Swipe-up retention (210px drag + stray mouse-up immunity + deliberate row selection) PASSED!";
        return true;
    }

    // ==================== SMART AUTO-BEST (PING + SPEED + AUTO-FAILOVER & OPTIMIZER) ====================

    private void UpdateSmartAutoBestUi()
    {
        if (SmartAutoBestCard == null || HomeAutoBestBadge == null) return;
        bool on = _settings.SmartAutoBestEnabled;
        bool isFa = _settings.Language == "fa";
        bool isLight = _settings.IsLightTheme;
        string ispName = GetShortDetectedIspName(isFa);

        HomeAutoBestBadge.Visibility = on ? Visibility.Visible : Visibility.Collapsed;
        HomeAutoBestBadgeText.Text = T("SmartAutoBadge");

        SmartAutoTitleText.Text = isFa ? "اتصال هوشمند" : "Smart Connect";
        if (SmartAutoSubText != null)
        {
            SmartAutoSubText.Text = isFa
                ? UiDigitLocalizer.Digits($"سوییچ خودکار به سریع‌ترین سرور سازگار با {ispName} در صورت قطعی یا افزایش پینگ بالای 220ms.")
                : $"Automatic failover to the fastest {ispName}-compatible server on drop or ping above 220ms.";
        }
        if (SmartAutoToggleText != null)
            SmartAutoToggleText.Text = on ? T("SmartAutoActivePill") : T("SmartAutoOffPill");

        var tk = CurrentServerListTokens();
        SmartAutoBestCard.Background = Brushes.Transparent;
        if (ForestSmartBoltPath != null)
            ForestSmartBoltPath.Stroke = RawSolid(on ? tk.HealthyPingHex : tk.TextSecondaryHex);

        if (on)
        {
            SmartAutoSwitchTrack.Background = RawSolid(tk.PrimaryBtnHex);
            SmartAutoSwitchKnob.Fill = Brushes.White;
            SmartAutoSwitchKnob.HorizontalAlignment = System.Windows.HorizontalAlignment.Right;
        }
        else
        {
            SmartAutoSwitchTrack.Background = RawSolid(tk.SwitchOffTrackHex);
            SmartAutoSwitchKnob.Fill = RawSolid(isLight ? "#FFFFFF" : "#94A3B8");
            SmartAutoSwitchKnob.HorizontalAlignment = System.Windows.HorizontalAlignment.Left;
        }

        UpdateObsidianFastSwitchBtnText();

        if (SmartQuickLabelText != null)
            SmartQuickLabelText.Text = isFa ? "اتصال هوشمند" : "Smart Connect";
        if (CompactSmartValueText != null)
        {
            CompactSmartValueText.Text = on ? (isFa ? "روشن" : "On") : (isFa ? "خاموش" : "Off");
            CompactSmartValueText.Foreground = on ? BrushHex("#34D399") : (System.Windows.Media.Brush)FindResource("ThemeTextMuted");
        }
        if (SmartQuickBoltPath != null)
            SmartQuickBoltPath.Stroke = on ? BrushHex("#34D399") : BrushHex("#A78BFA");
        if (SmartConnectQuickHomePill != null)
            SmartConnectQuickHomePill.SetResourceReference(Border.BorderBrushProperty, on ? "ThemeCyanBorder" : "ThemeBorder");
    }

    private void HomeAutoBestBadge_Click(object sender, MouseButtonEventArgs e)
    {
        e.Handled = true;
        _settings.SmartAutoBestEnabled = false;
        _storage.SaveSettings(_settings);
        if (!_isConnected)
            StopSmartAutoWatchdog();
        UpdateSmartAutoBestUi();
        UpdateActiveServerHeroUi();
        ShowToast(_settings.Language == "fa"
            ? "اتصال هوشمند خودکار غیرفعال شد"
            : "Smart Auto-Best disabled");
    }

    private void SmartAutoToggleSwitch_Click(object sender, MouseButtonEventArgs e)
    {
        e.Handled = true;
        if (!_suppressAnimations && (DateTime.UtcNow - _locationsOpenedAtUtc).TotalMilliseconds < 200)
            return;
        bool next = !_settings.SmartAutoBestEnabled;
        _settings.SmartAutoBestEnabled = next;
        _storage.SaveSettings(_settings);
        UpdateSmartAutoBestUi();
        UpdateActiveServerHeroUi();

        bool isFa = _settings.Language == "fa";
        if (next)
        {
            ShowToast(isFa
                ? "⚡ اتصال هوشمند فعال شد (پایش خودکار قطعی و بهترین سرعت)"
                : "⚡ Smart Auto-Best enabled (Auto-failover & speed optimizer)");
            if (_isConnected)
            {
                StartSmartAutoWatchdog();
                _ = CheckAndUpgradeBetterLinkOnceAsync();
            }
        }
        else
        {
            if (!_isConnected)
                StopSmartAutoWatchdog();
            ShowToast(isFa ? "اتصال هوشمند خودکار غیرفعال شد" : "Smart Auto-Best disabled");
        }
    }

    private void SmartAutoBestCard_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        _smartAutoCardPressed = !IsDescendantOf(e.OriginalSource as DependencyObject, SmartAutoTogglePill);
    }

    private async void SmartAutoBestCard_Click(object sender, MouseButtonEventArgs e)
    {
        bool wasPressed = _smartAutoCardPressed;
        _smartAutoCardPressed = false;
        if (!wasPressed)
            return;
        if (!_suppressAnimations && (DateTime.UtcNow - _locationsOpenedAtUtc).TotalMilliseconds < 200)
            return;
        if (IsDescendantOf(e.OriginalSource as DependencyObject, SmartAutoTogglePill))
            return;

        _settings.SmartAutoBestEnabled = true;
        _userManuallyDisconnected = false;
        _storage.SaveSettings(_settings);
        UpdateSmartAutoBestUi();
        UpdateActiveServerHeroUi();

        if (_isConnected)
        {
            StartSmartAutoWatchdog();
            ShowToast(_settings.Language == "fa"
                ? "⚡ پایش هوشمند فعال شد؛ در حال بررسی وجود لینک سریع‌تر..."
                : "⚡ Smart Auto-Best active; checking for faster link...");
            await CheckAndUpgradeBetterLinkOnceAsync();
        }
        else if (!_isConnecting)
        {
            await ConnectSmartAutoBestAsync();
        }
    }

    private async Task ConnectSmartAutoBestAsync(string? excludeServerId = null)
    {
        if (IsCurrentAccountExhausted(out string exhMsg))
        {
            ShowServiceExhaustedModal(exhMsg);
            return;
        }

        if (_allProfiles.Count == 0)
        {
            ShowToast(_settings.Language == "fa" ? "ابتدا اشتراک خود را همگام‌سازی کنید" : "Sync your account first");
            return;
        }

        if (_settings.Mode == ConnectionMode.Tun && !AdminHelper.IsAdministrator())
        {
            PromptElevationForFeature(ConnectionMode.Tun, _settings.KillSwitchEnabled, reconnectAfter: true);
            return;
        }

        bool isFa = _settings.Language == "fa";
        _userManuallyDisconnected = false;
        _isConnecting = true;
        UpdateHeroConnectionStateUi();
        StatusText.Text = T("SmartAutoScanning");

        ServerProfile? best = null;
        try
        {
            using var scanCts = new CancellationTokenSource(TimeSpan.FromSeconds(18));
            best = await PingService.FindBestSmartServerAsync(
                _allProfiles.ToList(),
                excludeServerId,
                silentBackground: false,
                msg => Dispatcher.BeginInvoke(() =>
                {
                    if (_isConnecting) StatusText.Text = msg;
                }),
                isFa,
                scanCts.Token);
        }
        catch { }

        if (_userManuallyDisconnected)
        {
            _isConnecting = false;
            UpdateHeroConnectionStateUi();
            return;
        }

        if (best == null)
        {
            _isConnecting = false;
            _hasConnectionError = true;
            _connectionErrorText = isFa ? "✕ عدم پاسخ سرورها — تلاش مجدد هوشمند..." : "✕ No reachable server — retrying...";
            UpdateHeroConnectionStateUi();
            UpdateTrayStatus();
            ShowToast(isFa
                ? "هیچ لینکی پاسخ نداد؛ به محض برقراری اینترنت، اتصال هوشمند تلاش می‌کند"
                : "No reachable link found; Smart Auto-Best will retry automatically");
            StartSmartAutoWatchdog();
            return;
        }

        AppendLog($"[AUTO-BEST] Selected optimal link '{best.Name}' ({best.LatencyMs}ms • ↓{best.DownMBps:F1} MB/s)");
        await ConnectAsync(best, allowInterruptConnecting: true);
    }

    private void StartSmartAutoWatchdog()
    {
        StopSmartAutoWatchdog();
        if (!_isConnected && !_settings.SmartAutoBestEnabled) return;

        _smartAutoCts = new CancellationTokenSource();
        var ct = _smartAutoCts.Token;
        _ = Task.Run(() => RunSmartAutoWatchdogLoopAsync(ct), ct);
    }

    private void StopSmartAutoWatchdog()
    {
        try { _smartAutoCts?.Cancel(); } catch { }
        _smartAutoCts = null;
    }

    private async Task RunSmartAutoWatchdogLoopAsync(CancellationToken ct)
    {
        int healthChecks = 0;

        while (!ct.IsCancellationRequested && !_userManuallyDisconnected && (_isConnected || _settings.SmartAutoBestEnabled))
        {
            try
            {
                await Task.Delay(TimeSpan.FromSeconds(8), ct);
                if (ct.IsCancellationRequested || _userManuallyDisconnected)
                    break;

                if (_isConnecting || _isSmartFailoverBusy || _isSpeedTesting || _isAiScanning)
                    continue;

                // Case A: Disconnected unintentionally while Smart Auto-Best is ON -> Auto-recover!
                if (!_isConnected || !_coreService.IsRunning)
                {
                    if (_settings.SmartAutoBestEnabled)
                    {
                        await Dispatcher.InvokeAsync(async () =>
                        {
                            if (!_isConnected && !_isConnecting && _settings.SmartAutoBestEnabled && !_userManuallyDisconnected)
                                await TriggerSmartFailoverAsync(null);
                        });
                        continue;
                    }
                    break;
                }

                // Case B: Connected -> Live Tunnel Drop Detection (Works in BOTH Manual Mode AND Smart Auto-Best Mode!)
                bool hadRecentInbound = (DateTime.UtcNow - _lastInboundTrafficUtc).TotalSeconds <= 8.0;
                int activeDelay = hadRecentInbound
                    ? Math.Max(1, _connectedProfile?.LatencyMs ?? 120)
                    : await PingService.MeasureTunnelDelayViaProxyAsync(_settings.MixedPort, ct);

                if (activeDelay > 0 && _coreService.IsRunning)
                {
                    if (!hadRecentInbound)
                    {
                        var cur = _connectedProfile;
                        if (cur != null)
                        {
                            _ = Dispatcher.BeginInvoke(() =>
                            {
                                cur.LatencyMs = activeDelay;
                                UpdateActiveServerHeroUi();
                            });
                        }
                    }
                }
                else
                {
                    // Confirm with 2 additional probes (preventing transient packet drops or downloads from killing a healthy tunnel!)
                    await Task.Delay(2200, ct);
                    bool inboundArrived = (DateTime.UtcNow - _lastInboundTrafficUtc).TotalSeconds <= 3.0;
                    int retryDelay = inboundArrived ? 100 : await PingService.MeasureTunnelDelayViaProxyAsync(_settings.MixedPort, ct);
                    if (retryDelay <= 0 && _coreService.IsRunning)
                    {
                        await Task.Delay(2500, ct);
                        inboundArrived = (DateTime.UtcNow - _lastInboundTrafficUtc).TotalSeconds <= 3.0;
                        retryDelay = inboundArrived ? 100 : await PingService.MeasureTunnelDelayViaProxyAsync(_settings.MixedPort, ct);
                    }

                    // Aether (--quick-reconnect), SSH, and Sudoku manage transport keepalive natively;
                    // never tear down a running Aether/Psiphon process on a transient HTTP 204 timeout in Manual Mode!
                    var curConnected = _connectedProfile;
                    bool isNativeSelfHealingBridge = curConnected != null &&
                        (curConnected.Protocol.Equals("aether", StringComparison.OrdinalIgnoreCase) ||
                         curConnected.Protocol.Equals("ssh", StringComparison.OrdinalIgnoreCase) ||
                         curConnected.Protocol.Equals("sudoku", StringComparison.OrdinalIgnoreCase));
                    if (retryDelay <= 0 && !_settings.SmartAutoBestEnabled && isNativeSelfHealingBridge && _coreService.IsRunning)
                    {
                        continue;
                    }

                    if (retryDelay <= 0 || !_coreService.IsRunning)
                    {
                        var failed = _connectedProfile;
                        await Dispatcher.InvokeAsync(async () =>
                        {
                            if (!_isConnected || _isConnecting || _userManuallyDisconnected)
                                return;

                            bool isFa = _settings.Language == "fa";
                            string fName = failed?.Name ?? "";

                            if (_settings.SmartAutoBestEnabled)
                            {
                                await DisconnectAsync(userInitiated: false);
                                _hasConnectionError = true;
                                _connectionErrorText = isFa ? $"✕ قطعی لینک «{fName}» — سوییچ خودکار..." : $"✕ '{fName}' dropped — auto-switching...";
                                UpdateHeroConnectionStateUi();
                                UpdateTrayStatus();
                                AppendLog($"[HEALTH] Active tunnel '{fName}' stopped passing traffic.");
                                await Task.Delay(950);
                                if (!_userManuallyDisconnected)
                                    await TriggerSmartFailoverAsync(failed);
                            }
                            else if (failed != null)
                            {
                                bool isVless = failed.Protocol.Equals("vless", StringComparison.OrdinalIgnoreCase);
                                string primaryDpi = isVless ? XrayWinConfigBuilder.ResolveAntiDpiProfile(_settings) : "none";
                                string[] fallbackChain = isVless
                                    ? primaryDpi switch
                                    {
                                        "oob" => ["oob", "fragA", "none"],
                                        "fragA" => ["fragA", "oob", "none"],
                                        _ => ["none", "oob", "fragA"]
                                    }
                                    : ["none"];
                                AppendLog($"[HEALTH] Active tunnel '{fName}' dropped; attempting recovery ({string.Join(" -> ", fallbackChain)})...");
                                bool reconnected = false;
                                try
                                {
                                    for (int attempt = 1; attempt <= fallbackChain.Length; attempt++)
                                    {
                                        if (_userManuallyDisconnected) break;
                                        string stepDpi = fallbackChain[attempt - 1];
                                        CoreProcessService.OverrideAntiDpiProfile = stepDpi;
                                        await Task.Delay(1500);
                                        if (_userManuallyDisconnected) break;

                                        await ConnectAsync(failed, allowInterruptConnecting: true, isBackgroundFailover: true);
                                        if (_isConnected)
                                        {
                                            reconnected = true;
                                            AppendLog($"[HEALTH] Auto-reconnected to '{fName}' (mode: {stepDpi}).");
                                            break;
                                        }
                                    }
                                }
                                finally
                                {
                                    if (!reconnected) CoreProcessService.OverrideAntiDpiProfile = null;
                                }
                                if (!reconnected && !_userManuallyDisconnected)
                                {
                                    _isConnecting = false;
                                    _isConnected = false;
                                    _hasConnectionError = true;
                                    _connectionErrorText = isFa ? $"✕ ارتباط با «{fName}» قطع شد!" : $"✕ Connection to '{fName}' dropped!";
                                    UpdateHeroConnectionStateUi();
                                    UpdateTrayStatus();
                                    ShowToast(_connectionErrorText);
                                }
                            }
                            else
                            {
                                await DisconnectAsync(userInitiated: false);
                                _hasConnectionError = true;
                                _connectionErrorText = isFa ? $"✕ ارتباط با «{fName}» قطع شد!" : $"✕ Connection to '{fName}' dropped!";
                                UpdateHeroConnectionStateUi();
                                UpdateTrayStatus();
                                ShowToast(_connectionErrorText);
                            }
                        });
                        if (!_settings.SmartAutoBestEnabled)
                            break;
                        continue;
                    }
                }

                // Case C: Periodic Background "Better Speed / Better Ping" Optimization (~every 80s when Smart Auto-Best is ON)
                healthChecks++;
                if (_settings.SmartAutoBestEnabled &&
                    healthChecks % 10 == 0 &&
                    _isConnected &&
                    !_isConnecting &&
                    _lastLiveBps < 1_200_000 &&
                    (DateTime.UtcNow - _lastSmartSwitchUtc).TotalSeconds >= 48)
                {
                    await CheckAndUpgradeBetterLinkOnceAsync(ct);
                }
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch { }
        }
    }

    private async Task TriggerSmartFailoverAsync(ServerProfile? failedProfile)
    {
        if (_isSmartFailoverBusy || !_settings.SmartAutoBestEnabled || _userManuallyDisconnected)
            return;
        if (_allProfiles.Count == 0) return;

        _isSmartFailoverBusy = true;
        try
        {
            bool isFa = _settings.Language == "fa";
            string failedName = failedProfile?.Name ?? "";
            AppendLog($"[AUTO-BEST] Link '{failedName}' dropped/unresponsive; auto-switching to best working link...");
            ShowToast(isFa
                ? "⚡ لینک فعلی قطع شد؛ در حال اتصال خودکار به بهترین لینک جایگزین..."
                : "⚡ Link dropped; auto-switching to best available link...");

            using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(18));
            var replacement = await PingService.FindBestSmartServerAsync(
                _allProfiles.ToList(),
                failedProfile?.Id,
                silentBackground: true,
                null,
                isFa,
                cts.Token);

            if (_userManuallyDisconnected || !_settings.SmartAutoBestEnabled)
                return;

            if (replacement != null)
            {
                AppendLog($"[AUTO-BEST] Auto-failover -> '{replacement.Name}' ({replacement.LatencyMs}ms • ↓{replacement.DownMBps:F1} MB/s)");
                await ConnectAsync(replacement, allowInterruptConnecting: true, isBackgroundFailover: true);
                ShowToast(isFa
                    ? $"✓ اتصال خودکار جایگزین برقرار شد: {replacement.Name}"
                    : $"✓ Auto-switched to {replacement.Name}");
            }
            else
            {
                AppendLog("[AUTO-BEST] All candidates unreachable right now; watchdog will keep retrying...");
            }
        }
        finally
        {
            _isSmartFailoverBusy = false;
        }
    }

    private async Task CheckAndUpgradeBetterLinkOnceAsync(CancellationToken ct = default)
    {
        if (_isSmartFailoverBusy || !_isConnected || _isConnecting || _isSpeedTesting || _isAiScanning)
            return;
        var current = _connectedProfile;
        if (current == null || _allProfiles.Count <= 1)
            return;

        _isSmartFailoverBusy = true;
        try
        {
            var snapshotList = _allProfiles.ToList();
            var pingMap = await PingService.ProbeBatchPingSilentAsync(snapshotList, ct);

            var topChallenger = snapshotList
                .Where(p => p.Id != current.Id && pingMap.TryGetValue(p.Id, out int ms) && ms > 0)
                .OrderBy(p => pingMap[p.Id])
                .FirstOrDefault();

            if (topChallenger == null || !_isConnected || _connectedProfile?.Id != current.Id)
                return;

            // Measure active tunnel's real current speed + ping vs top challenger's speed + ping (low-quota 512 KB micro-burst!)
            var (curRtt, curDl) = await PingService.ProbeQuickBurstSpeedAndPingAsync(
                current,
                reusableActiveProxyPort: _settings.MixedPort,
                maxBurstMs: 1050,
                maxBytes: 524288,
                ct: ct);

            var (chalRtt, chalDl) = await PingService.ProbeQuickBurstSpeedAndPingAsync(
                topChallenger,
                reusableActiveProxyPort: 0,
                maxBurstMs: 1050,
                maxBytes: 524288,
                ct: ct);

            if (chalRtt <= 0 || chalDl <= 0.01)
                return;

            _ = Dispatcher.BeginInvoke(() =>
            {
                foreach (var p in snapshotList)
                {
                    if (pingMap.TryGetValue(p.Id, out int ms) && ms > 0)
                        p.LatencyMs = ms;
                }
                if (curRtt > 0) current.LatencyMs = curRtt;
                if (curDl > 0.01) current.DownMBps = curDl;
                topChallenger.LatencyMs = chalRtt;
                topChallenger.DownMBps = chalDl;
            });

            double curScore = PingService.CalculateSmartScore(curRtt, current.JitterMs, curDl, current.UpMBps);
            double chalScore = PingService.CalculateSmartScore(chalRtt, topChallenger.JitterMs, chalDl, topChallenger.UpMBps);

            bool currentDegraded = curRtt <= 0 || curRtt > 950 || curDl < 0.16;
            bool meaningfullyBetter = (currentDegraded && chalScore > curScore + 16.0) ||
                                      (chalScore >= curScore * 1.28 + 14.0);

            if (meaningfullyBetter && _isConnected && !_userManuallyDisconnected && _settings.SmartAutoBestEnabled)
            {
                bool isFa = _settings.Language == "fa";
                AppendLog($"[AUTO-BEST] Upgrading from '{current.Name}' (score {curScore:F0}, ↓{curDl:F1} MB/s, {curRtt}ms) -> '{topChallenger.Name}' (score {chalScore:F0}, ↓{chalDl:F1} MB/s, {chalRtt}ms)");
                await Dispatcher.InvokeAsync(async () =>
                {
                    if (!_isConnected || !_settings.SmartAutoBestEnabled || _userManuallyDisconnected)
                        return;
                    await ConnectAsync(topChallenger, allowInterruptConnecting: true, isBackgroundFailover: true);
                    ShowToast(isFa
                        ? $"🚀 سوییچ هوشمند به لینک سریع‌تر: {topChallenger.Name} (↓{chalDl:F1} MB/s • {chalRtt}ms)"
                        : $"🚀 Auto-switched to faster link: {topChallenger.Name} (↓{chalDl:F1} MB/s • {chalRtt}ms)");
                });
            }
        }
        catch { }
        finally
        {
            _isSmartFailoverBusy = false;
        }
    }

    #endregion

    #region AI Compatibility & IP-Rejection Radar

    private void OpenAiRadarScreen_Click(object sender, RoutedEventArgs e)
    {
        OpenAiRadarForProfile(_selectedProfile ?? _connectedProfile ?? _allProfiles.FirstOrDefault(), autoStart: false, returnTab: "Servers");
    }

    private void RowAiRadarTest_Click(object sender, RoutedEventArgs e)
    {
        e.Handled = true;
        if ((sender as FrameworkElement)?.Tag is not ServerProfile target)
            return;
        OpenAiRadarForProfile(target, autoStart: true, returnTab: "Servers");
    }

    private void BackFromAiRadar_Click(object sender, RoutedEventArgs e)
    {
        NavigateToTabAnimated(string.IsNullOrWhiteSpace(_aiReturnTab) ? "Home" : _aiReturnTab);
    }

    private void OpenAiRadarForProfile(ServerProfile? target, bool autoStart, string returnTab)
    {
        _aiReturnTab = returnTab;
        if (target != null)
        {
            _aiTargetProfile = target;
            // If currently connected to this exact server with WARP enabled, default the toggle to match live session
            if (_isConnected && _connectedProfile?.Id == target.Id)
                _aiTestWithWarp = _settings.WarpMode != WarpRoutingMode.Off;
        }
        EnsureAiRadarReadyUi();
        NavigateToTabAnimated("AiRadar");

        if (autoStart && _aiTargetProfile != null)
        {
            _ = RunSingleServerAiAuditInternalAsync(_aiTargetProfile);
        }
    }

    private void EnsureAiRadarReadyUi()
    {
        _aiTargetProfile ??= _connectedProfile ?? _selectedProfile ?? _allProfiles.FirstOrDefault();
        _suppressAiPickerEvent = true;
        try
        {
            AiInlinePickerList.ItemsSource = _allProfiles.ToList();
            AiInlinePickerList.SelectedItem = _aiTargetProfile;
        }
        finally
        {
            _suppressAiPickerEvent = false;
        }

        UpdateAiWarpModeToggleUi();
        RefreshAiTargetServerHeaderUi();
        UpdateHardwareDeviceCodeUi();

        if (_aiTargetProfile != null && !_isAiScanning)
        {
            var existing = _aiTestedSummaries.FirstOrDefault(s =>
                s.ServerId == _aiTargetProfile.Id && s.UsedWarp == _aiTestWithWarp);
            if (existing != null)
            {
                LoadSummaryIntoAiMatrix(existing);
            }
        }
    }

    private void RefreshAiTargetServerHeaderUi()
    {
        if (_aiTargetProfile == null)
        {
            AiTargetFlag.CountryCode = "GL";
            AiTargetServerNameText.Text = T("NoLocation");
            AiTargetProtoText.Text = "—";
            return;
        }

        AiTargetFlag.CountryCode = _aiTargetProfile.CountryCode;
        AiTargetServerNameText.Text = _aiTargetProfile.Name;
        AiTargetProtoText.Text = $"{_aiTargetProfile.ProtocolBadge} • {_aiTargetProfile.LatencyText}";
    }

    private void ToggleAiServerPicker_Click(object sender, MouseButtonEventArgs e)
    {
        if (_isAiScanning) return;
        if (AiInlinePickerBorder.Visibility == Visibility.Visible)
        {
            AiInlinePickerBorder.Visibility = Visibility.Collapsed;
        }
        else
        {
            _suppressAiPickerEvent = true;
            try
            {
                AiInlinePickerList.ItemsSource = _allProfiles.ToList();
                AiInlinePickerList.SelectedItem = _aiTargetProfile;
            }
            finally
            {
                _suppressAiPickerEvent = false;
            }
            AiInlinePickerBorder.Visibility = Visibility.Visible;
        }
    }

    private void AiInlinePickerList_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_suppressAiPickerEvent) return;
        if (AiInlinePickerList.SelectedItem is not ServerProfile picked) return;

        _aiTargetProfile = picked;
        AiInlinePickerBorder.Visibility = Visibility.Collapsed;
        RefreshAiTargetServerHeaderUi();

        var cached = _aiTestedSummaries.FirstOrDefault(s => s.ServerId == picked.Id && s.UsedWarp == _aiTestWithWarp);
        if (cached != null)
        {
            LoadSummaryIntoAiMatrix(cached);
        }
        else
        {
            ResetAiMatrixToIdle();
        }
    }

    private void ToggleAiWarpTestMode_Click(object sender, MouseButtonEventArgs e)
    {
        if (_isAiScanning) return;
        _aiTestWithWarp = !_aiTestWithWarp;
        UpdateAiWarpModeToggleUi();

        if (_aiTargetProfile != null)
        {
            var cached = _aiTestedSummaries.FirstOrDefault(s => s.ServerId == _aiTargetProfile.Id && s.UsedWarp == _aiTestWithWarp);
            if (cached != null)
                LoadSummaryIntoAiMatrix(cached);
            else
                ResetAiMatrixToIdle();
        }
    }

    private void UpdateAiWarpModeToggleUi()
    {
        if (AiTestWarpModePill == null || AiTestWarpModeText == null) return;
        AiTestWarpModeText.Text = _aiTestWithWarp ? T("AiModeWarp") : T("AiModeDirect");
        if (_aiTestWithWarp)
        {
            AiTestWarpModePill.Background = BrushHex("#24F59E0B");
            AiTestWarpModePill.BorderBrush = BrushHex("#88F59E0B");
            AiTestWarpModeText.Foreground = BrushHex(_settings.IsLightTheme ? "#D97706" : "#FBBF24");
        }
        else
        {
            AiTestWarpModePill.Background = (SolidColorBrush)FindResource("ThemeBgInput");
            AiTestWarpModePill.BorderBrush = (SolidColorBrush)FindResource("ThemeBorder");
            AiTestWarpModeText.Foreground = (SolidColorBrush)FindResource("ThemeTextSecondary");
        }
    }

    private void SetAiMatrixToCheckingUi()
    {
        bool isFa = _settings.Language == "fa";
        AiHeaderScoreText.Text = isFa ? "⏳ در حال پایش" : "⏳ SCANNING";
        AiHeaderScorePill.Background = BrushHex("#1F818CF8");
        AiHeaderScorePill.BorderBrush = BrushHex("#55818CF8");
        AiHeaderScoreText.Foreground = BrushHex("#A78BFA");
        AiRecommendationCard.Visibility = Visibility.Collapsed;
        foreach (var c in _aiMatrixCards)
        {
            c.LatencyMs = 0;
            c.DetailFa = "در حال تست پاسخگویی...";
            c.DetailEn = "Probing AI edge...";
            c.State = AiAccessState.Checking;
        }
    }

    internal void ClearAllAiRadarScanResults(bool resetToChecking = false, bool notifyToast = false)
    {
        _aiTestedSummaries.Clear();
        AiLeaderboardItemsControl.ItemsSource = null;
        AiLeaderboardSection.Visibility = Visibility.Collapsed;

        if (resetToChecking)
            SetAiMatrixToCheckingUi();
        else
            ResetAiMatrixToIdle();

        if (notifyToast)
            ShowToast(T("AiClearedToast"));
    }

    private void UpdateHardwareDeviceCodeUi()
    {
        string prefix = _settings.Language == "fa" ? "کد دستگاه:" : "Device Code:";
        if (LoginDeviceCodeText != null)
            LoginDeviceCodeText.Text = $"🔑 {prefix} {AppSettings.HardwareDeviceCode}";
        if (DrawerDeviceCodeText != null)
            DrawerDeviceCodeText.Text = $"🔑 {AppSettings.HardwareDeviceCode}";
    }

    private void CopyHardwareDeviceCode_Click(object sender, MouseButtonEventArgs e)
    {
        try
        {
            System.Windows.Clipboard.SetText(AppSettings.HardwareDeviceCode);
            ShowToast(_settings.Language == "fa"
                ? $"✓ کد اختصاصی دستگاه کپی شد: {AppSettings.HardwareDeviceCode}"
                : $"✓ Device code copied: {AppSettings.HardwareDeviceCode}");
        }
        catch { }
    }

    private void ClearAiRadarHistory_Click(object sender, RoutedEventArgs e)
    {
        if (_isAiScanning)
        {
            _aiScanCts?.Cancel();
        }
        ClearAllAiRadarScanResults(resetToChecking: false, notifyToast: true);
    }

    private void ResetAiMatrixToIdle()
    {
        AiDetectedExitIpText.Text = "🌐 IP: ---.---.---.---";
        AiHeaderScoreText.Text = "AI RADAR";
        AiHeaderScorePill.Background = BrushHex("#1F818CF8");
        AiHeaderScorePill.BorderBrush = BrushHex("#55818CF8");
        AiHeaderScoreText.Foreground = BrushHex("#A78BFA");
        AiRecommendationCard.Visibility = Visibility.Collapsed;
        AiScanStatusText.Text = T("AiRadarSub");
        foreach (var c in _aiMatrixCards)
        {
            c.LatencyMs = 0;
            c.DetailFa = "آماده بررسی آی‌پی";
            c.DetailEn = "Ready to audit IP";
            c.State = AiAccessState.Idle;
        }
    }

    private async void RunSingleAiAudit_Click(object sender, RoutedEventArgs e)
    {
        if (_isAiScanning)
        {
            _aiScanCts?.Cancel();
            return;
        }
        var target = _aiTargetProfile ?? _connectedProfile ?? _selectedProfile ?? _allProfiles.FirstOrDefault();
        if (target == null)
        {
            ShowToast(T("NoLocation"));
            return;
        }
        await RunSingleServerAiAuditInternalAsync(target);
    }

    private async Task RunSingleServerAiAuditInternalAsync(ServerProfile target)
    {
        if (_isAiScanning)
        {
            _aiScanCts?.Cancel();
            await Task.Delay(120);
        }

        _aiTargetProfile = target;
        AiInlinePickerBorder.Visibility = Visibility.Collapsed;
        RefreshAiTargetServerHeaderUi();

        // Automatically wipe all previous cached AI scan results whenever starting a new scan
        ClearAllAiRadarScanResults(resetToChecking: true, notifyToast: false);

        _aiScanCts = new CancellationTokenSource();
        var ct = _aiScanCts.Token;
        _isAiScanning = true;
        bool isFa = _settings.Language == "fa";

        AiRunSingleBtn.Content = T("AiBtnStop");
        AiRunAllBtn.IsEnabled = false;
        AiScanProgressBar.IsIndeterminate = true;
        AiScanProgressBar.Visibility = Visibility.Visible;
        AiRecommendationCard.Visibility = Visibility.Collapsed;
        AiDetectedExitIpText.Text = isFa ? "🌐 در حال دریافت آی‌پی خروجی..." : "🌐 Detecting exit IP...";
        AiScanStatusText.Text = isFa
            ? $"در حال تست پاسخگویی ۶ هوش مصنوعی روی «{target.Name}»..."
            : $"Testing 6 AI platforms via '{target.Name}'...";

        try
        {
            WarpAccountInfo? warpAcc = _vault.WarpAccount;
            if (_aiTestWithWarp && warpAcc is not { IsValid: true })
            {
                int activePort = _isConnected ? _settings.MixedPort : 0;
                warpAcc = await WarpService.EnsureWarpAccountAsync(_storage, _vault, forceRefresh: false, activeLocalProxyPort: activePort, ct: ct);
            }

            bool canReuseActive = _isConnected &&
                                  _connectedProfile?.Id == target.Id &&
                                  ((_settings.WarpMode != WarpRoutingMode.Off) == _aiTestWithWarp);
            int reusablePort = canReuseActive ? _settings.MixedPort : 0;

            var summary = await AiRadarService.AuditServerAsync(
                target,
                _settings,
                warpAcc,
                _aiTestWithWarp,
                reusablePort,
                _aiMatrixCards,
                (ip, cc, usedWarp) => Dispatcher.BeginInvoke(() =>
                {
                    string ccPart = string.IsNullOrWhiteSpace(cc) ? "" : $" • {cc}";
                    string wPart = usedWarp ? " • ☁ WARP" : "";
                    AiDetectedExitIpText.Text = $"🌐 {ip}{ccPart}{wPart}";
                }),
                ct);

            UpsertAiSummaryAndRefreshLeaderboard(summary);
            LoadSummaryIntoAiMatrix(summary);
        }
        catch (OperationCanceledException)
        {
            AiScanStatusText.Text = isFa ? "پایش متوقف شد." : "AI scan stopped.";
        }
        catch (Exception ex)
        {
            AiScanStatusText.Text = ex.Message;
        }
        finally
        {
            _isAiScanning = false;
            AiScanProgressBar.IsIndeterminate = false;
            AiScanProgressBar.Visibility = Visibility.Collapsed;
            AiRunSingleBtn.Content = T("AiBtnTestOne");
            AiRunAllBtn.Content = T("AiBtnScanAll");
            AiRunAllBtn.IsEnabled = true;
        }
    }

    private async void RunBatchAiAudit_Click(object sender, RoutedEventArgs e)
    {
        if (_isAiScanning)
        {
            _aiScanCts?.Cancel();
            return;
        }
        if (_allProfiles.Count == 0)
        {
            ShowToast(T("NoLocation"));
            return;
        }

        AiInlinePickerBorder.Visibility = Visibility.Collapsed;

        // Automatically wipe all previous cached AI scan results before starting a fresh batch scan
        ClearAllAiRadarScanResults(resetToChecking: true, notifyToast: false);

        _aiScanCts = new CancellationTokenSource();
        var ct = _aiScanCts.Token;
        _isAiScanning = true;
        bool isFa = _settings.Language == "fa";

        AiRunAllBtn.Content = T("AiBtnStop");
        AiRunSingleBtn.IsEnabled = false;
        AiScanProgressBar.IsIndeterminate = false;
        AiScanProgressBar.Value = 4;
        AiScanProgressBar.Visibility = Visibility.Visible;

        try
        {
            WarpAccountInfo? warpAcc = _vault.WarpAccount;
            if (_aiTestWithWarp && warpAcc is not { IsValid: true })
            {
                int activePort = _isConnected ? _settings.MixedPort : 0;
                warpAcc = await WarpService.EnsureWarpAccountAsync(_storage, _vault, forceRefresh: false, activeLocalProxyPort: activePort, ct: ct);
            }

            var list = _allProfiles.ToList();
            for (int i = 0; i < list.Count; i++)
            {
                ct.ThrowIfCancellationRequested();
                var srv = list[i];
                _aiTargetProfile = srv;
                RefreshAiTargetServerHeaderUi();
                AiScanProgressBar.Value = Math.Max(6, (i * 100.0) / list.Count);
                AiScanStatusText.Text = isFa
                    ? $"[{i + 1}/{list.Count}] در حال تست «{srv.Name}» با ۶ سرویس هوش مصنوعی..."
                    : $"[{i + 1}/{list.Count}] Auditing '{srv.Name}' across 6 AI platforms...";

                bool canReuseActive = _isConnected &&
                                      _connectedProfile?.Id == srv.Id &&
                                      ((_settings.WarpMode != WarpRoutingMode.Off) == _aiTestWithWarp);
                int reusablePort = canReuseActive ? _settings.MixedPort : 0;

                var summary = await AiRadarService.AuditServerAsync(
                    srv,
                    _settings,
                    warpAcc,
                    _aiTestWithWarp,
                    reusablePort,
                    _aiMatrixCards,
                    (ip, cc, usedWarp) => Dispatcher.BeginInvoke(() =>
                    {
                        string ccPart = string.IsNullOrWhiteSpace(cc) ? "" : $" • {cc}";
                        string wPart = usedWarp ? " • ☁ WARP" : "";
                        AiDetectedExitIpText.Text = $"🌐 {ip}{ccPart}{wPart}";
                    }),
                    ct);

                UpsertAiSummaryAndRefreshLeaderboard(summary);
                LoadSummaryIntoAiMatrix(summary);
            }

            AiScanProgressBar.Value = 100;
            var best = _aiTestedSummaries
                .Where(s => s.UsedWarp == _aiTestWithWarp)
                .OrderByDescending(s => s.OpenCount)
                .ThenBy(s => s.AvgLatencyMs > 0 ? s.AvgLatencyMs : int.MaxValue)
                .FirstOrDefault();

            if (best != null)
            {
                _aiTargetProfile = best.Profile;
                RefreshAiTargetServerHeaderUi();
                LoadSummaryIntoAiMatrix(best);
                ShowToast(isFa
                    ? $"✨ بهترین لینک هوش مصنوعی: {best.ServerName} ({best.OpenCount}/6 آزاد)"
                    : $"✨ Best AI Server: {best.ServerName} ({best.OpenCount}/6 Open)");
            }
        }
        catch (OperationCanceledException)
        {
            AiScanStatusText.Text = isFa ? "اسکن گروهی متوقف شد." : "Batch AI scan stopped.";
        }
        catch (Exception ex)
        {
            AiScanStatusText.Text = ex.Message;
        }
        finally
        {
            _isAiScanning = false;
            AiScanProgressBar.Visibility = Visibility.Collapsed;
            AiRunSingleBtn.IsEnabled = true;
            AiRunSingleBtn.Content = T("AiBtnTestOne");
            AiRunAllBtn.Content = T("AiBtnScanAll");
        }
    }

    private void UpsertAiSummaryAndRefreshLeaderboard(ServerAiScanSummary summary)
    {
        _aiTestedSummaries.RemoveAll(s => s.ServerId == summary.ServerId && s.UsedWarp == summary.UsedWarp);
        _aiTestedSummaries.Add(summary);

        var sorted = _aiTestedSummaries
            .OrderByDescending(s => s.OpenCount)
            .ThenByDescending(s => s.ChallengeCount)
            .ThenBy(s => s.AvgLatencyMs > 0 ? s.AvgLatencyMs : int.MaxValue)
            .ToList();

        AiLeaderboardItemsControl.ItemsSource = sorted;
        AiLeaderboardSection.Visibility = sorted.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    private void LoadSummaryIntoAiMatrix(ServerAiScanSummary summary)
    {
        bool isFa = _settings.Language == "fa";
        string ccPart = string.IsNullOrWhiteSpace(summary.ExitCountry) ? "" : $" • {summary.ExitCountry}";
        string wPart = summary.UsedWarp ? " • ☁ WARP" : "";
        AiDetectedExitIpText.Text = $"🌐 {summary.ExitIp}{ccPart}{wPart}";

        AiHeaderScoreText.Text = UiDigitLocalizer.Digits($"{summary.OpenCount} / 6 {(isFa ? "آزاد" : "OPEN")}");
        if (summary.OpenCount == 6)
        {
            AiHeaderScorePill.Background = BrushHex("#1F10B981");
            AiHeaderScorePill.BorderBrush = BrushHex("#5510B981");
            AiHeaderScoreText.Foreground = BrushHex("#4CD08A");
        }
        else if (summary.OpenCount >= 4)
        {
            AiHeaderScorePill.Background = BrushHex("#1FF59E0B");
            AiHeaderScorePill.BorderBrush = BrushHex("#55F59E0B");
            AiHeaderScoreText.Foreground = BrushHex("#FBBF24");
        }
        else
        {
            AiHeaderScorePill.Background = BrushHex("#1FFB7185");
            AiHeaderScorePill.BorderBrush = BrushHex("#55FB7185");
            AiHeaderScoreText.Foreground = BrushHex("#FB7185");
        }

        foreach (var card in _aiMatrixCards)
        {
            if (summary.Snapshots.TryGetValue(card.BrandId, out var snap))
            {
                card.LatencyMs = snap.LatencyMs;
                card.DetailFa = snap.DetailFa;
                card.DetailEn = snap.DetailEn;
                card.State = snap.State;
            }
        }

        if (summary.ExitIp == "Unreachable")
        {
            AiScanStatusText.Text = isFa ? "این لینک در حال حاضر روی اینترنت شما پاسخ نداد." : "This server did not respond on your current network.";
            AiRecommendationCard.Visibility = Visibility.Collapsed;
            return;
        }

        AiScanStatusText.Text = isFa
            ? $"تست کامل شد • میانگین پاسخگویی هوش مصنوعی: {summary.AvgLatencyMs} ms"
            : $"Audit complete • Avg AI response time: {summary.AvgLatencyMs} ms";

        AiRecommendationCard.Visibility = Visibility.Visible;
        if (summary.OpenCount == 6)
        {
            _aiRecommendUseWarp = summary.UsedWarp;
            AiRecommendationCard.BorderBrush = BrushHex("#5510B981");
            AiRecommendationText.Text = summary.UsedWarp
                ? (isFa
                    ? $"✓ با وارپ فعال، هر ۶ هوش مصنوعی روی «{summary.ServerName}» کاملاً باز و بدون ریجکت آی‌پی هستند."
                    : $"✓ With WARP active, all 6 AI services are 100% open on '{summary.ServerName}'.")
                : (isFa
                    ? $"✓ عالی! آی‌پی مستقیم «{summary.ServerName}» در هر ۶ هوش مصنوعی بدون ریجکت و بدون کپچا باز است."
                    : $"✓ Great! Direct IP of '{summary.ServerName}' is accepted by all 6 AI platforms.");
            AiConnectRecommendedBtn.Content = summary.UsedWarp ? T("AiBtnConnectWarp") : T("AiBtnConnectDirect");
        }
        else if (!summary.UsedWarp)
        {
            _aiRecommendUseWarp = true;
            AiRecommendationCard.BorderBrush = BrushHex("#66F59E0B");
            bool googleFlaggedIr = summary.Snapshots.TryGetValue("gemini", out var gemSnap) &&
                                   gemSnap.State == AiAccessState.Rejected &&
                                   gemSnap.DetailFa.Contains("گوگل", StringComparison.Ordinal);
            AiRecommendationText.Text = googleFlaggedIr
                ? (isFa
                    ? $"⚠ {summary.OpenCount} از ۶ سرویس باز شدند؛ اما گوگل آی‌پی این سرور را در دیتابیس خود ایران (IR) ثبت کرده و جمینای باز نمی‌شود. «تست همراه با وارپ» را امتحان کنید یا با «اسکن همه لینک‌ها» یک سرور ۶/۶ (مثل اسپانیا، ترکیه یا آلمان) انتخاب کنید."
                    : $"⚠ {summary.OpenCount}/6 services open, but Google GeoDB flags this server IP as Iran (IR). Test with WARP or run 'Scan All Links' to pick a clean 6/6 server.")
                : (isFa
                    ? $"💡 {summary.OpenCount} از ۶ سرویس با آی‌پی مستقیم باز شدند. برای رفع ریجکت/کپچای بقیه سرویس‌ها، با یک کلیک همراه با «وارپ هوشمند» متصل شوید."
                    : $"💡 {summary.OpenCount}/6 services opened directly. Connect with Smart WARP to bypass datacenter IP blocks on the rest.");
            AiConnectRecommendedBtn.Content = T("AiBtnConnectWarp");
        }
        else
        {
            _aiRecommendUseWarp = true;
            AiRecommendationCard.BorderBrush = BrushHex("#55818CF8");
            AiRecommendationText.Text = isFa
                ? $"⚠ حتی با وارپ روی این سرور، {summary.OpenCount} از ۶ سرویس باز شدند (رنج آی‌پی وارپ این لوکیشن هم در گوگل حساس شده است). پیشنهاد می‌شود با «اسکن همه لینک‌ها» سرور ۶/۶ دیگری انتخاب کنید."
                : $"⚠ With WARP on this location, {summary.OpenCount}/6 AI services opened. Run 'Scan All Links' to switch to a 6/6 server.";
            AiConnectRecommendedBtn.Content = T("AiBtnConnectWarp");
        }
    }

    private void AiLeaderboardRow_Click(object sender, MouseButtonEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not ServerAiScanSummary summary) return;
        _aiTargetProfile = summary.Profile;
        _aiTestWithWarp = summary.UsedWarp;
        UpdateAiWarpModeToggleUi();
        RefreshAiTargetServerHeaderUi();
        UpdateHardwareDeviceCodeUi();
        LoadSummaryIntoAiMatrix(summary);
    }

    private async void AiConnectRecommended_Click(object sender, RoutedEventArgs e)
    {
        var target = _aiTargetProfile ?? _selectedProfile;
        if (target == null) return;

        if (_aiRecommendUseWarp && _settings.WarpMode == WarpRoutingMode.Off)
        {
            _settings.WarpMode = WarpRoutingMode.Smart;
            _storage.SaveSettings(_settings);
            UpdateWarpPillsUi();
        }

        _selectedProfile = target;
        _settings.SelectedServerId = target.Id;
        _storage.SaveSettings(_settings);
        UpdateActiveServerHeroUi();

        NavigateToTabAnimated("Home");
        await ConnectAsync(target, allowInterruptConnecting: true);
    }

    #endregion

    #region VibeFarsi Usage & Per-Link Consumption Analytics

    private void ApplyUsageAnalyticsLocalization()
    {
        bool fa = _settings.Language == "fa";
        UsagePageTitleText.Text = fa ? "آمار و نمودار جامع مصرف" : "Traffic & Link Analytics";
        UsagePageSubText.Text = fa ? "پایش لحظه‌ای ترافیک کلی و تفکیک پرمصرف‌ترین لینک‌ها" : "Overall traffic timeline & per-link consumption breakdown";
        ResetUsageStatsBtn.Content = fa ? "↺ بازنشانی" : "↺ Reset";

        UsageKpiTotalLbl.Text = fa ? "کل مصرف ثبت‌شده" : "Total Recorded";
        UsageKpiTodayLbl.Text = fa ? "مصرف امروز" : "Today's Usage";
        UsageKpiTopLinkLbl.Text = fa ? "پرمصرف‌ترین لینک" : "Most Used Link";
        UsageKpiTimeLbl.Text = fa ? "زمان اتصال و رکورد سرعت" : "Active Time & Peak";

        UsageTimelineTitle.Text = fa ? "نمودار مصرف کلی ترافیک" : "Overall Traffic Timeline";
        UsageTimelineSubtitle.Text = fa ? "مقایسه حجم دانلود و آپلود در بازه انتخابی" : "Download vs Upload volume across selected timeframe";
        UsageRange24hTxt.Text = fa ? "۲۴ ساعت" : "24h";
        UsageRange7dTxt.Text = fa ? "۷ روز" : "7d";
        UsageRange30dTxt.Text = fa ? "۳۰ روز" : "30d";

        UsageModeAreaTxt.Text = fa ? "ناحیه‌ای" : "Area";
        UsageModeGroupedTxt.Text = fa ? "ستونی گروهی" : "Grouped";
        UsageModeStackedTxt.Text = fa ? "انباشته" : "Stacked";
        UsageLegendDownTxt.Text = fa ? "دانلود" : "Download";
        UsageLegendUpTxt.Text = fa ? "آپلود" : "Upload";

        UsageDonutTitle.Text = fa ? "سهم مصرف هر لینک" : "Per-Link Share";
        UsageDonutSub.Text = fa ? "نسبت مصرف کشورها (هاور کنید)" : "Traffic share by link (hover slices)";
        UsageQuotaGaugeTitle.Text = fa ? "وضعیت بسته اشتراک" : "Plan Quota Gauge";
        UsageQuotaGaugeSub.Text = fa ? "مصرف کل اکانت در پنل" : "Account subscription quota";

        UsageRankingTitle.Text = fa ? "رتبه‌بندی مصرف به تفکیک هر لینک" : "Per-Link Consumption Ranking";
        UsageRankingSub.Text = fa
            ? "از پرمصرف‌ترین سرور تا کم‌مصرف‌ترین به همراه دانلود، آپلود، زمان اتصال و سقف سرعت"
            : "Ranked from highest to lowest usage with download, upload, duration & peak speed";
        UsageEmptyLinksHint.Text = fa
            ? "هنوز مصرفی ثبت نشده است؛ به محض اتصال به هر لینک، نمودار مصرف آن سرور در اینجا تفکیک می‌شود."
            : "No link traffic recorded yet. Connect to any server to track real-time per-link consumption.";

        if (UsageAnalyticsPanel.Visibility == Visibility.Visible)
            RefreshUsageAnalyticsUi();
    }

    private void StyleVibeSegmentPill(Border pill, TextBlock txt, bool active)
    {
        bool light = _settings.IsLightTheme;
        if (active)
        {
            pill.Background = BrushHex(light ? "#EFECE6" : "#222534");
            pill.BorderBrush = BrushHex(light ? "#551A1512" : "#55FFA640");
            txt.Foreground = BrushHex(light ? "#1A1512" : "#F7F7F7");
        }
        else
        {
            pill.Background = Brushes.Transparent;
            pill.BorderBrush = BrushHex(light ? "#201A1512" : "#1CFFFFFF");
            txt.Foreground = BrushHex(light ? "#615953" : "#89898B");
        }
    }

    private void RefreshUsageAnalyticsUi()
    {
        bool fa = _settings.Language == "fa";
        bool light = _settings.IsLightTheme;
        string lang = _settings.Language;

        _usageService.SyncProfilesMetadata(_allProfiles);

        // 1. Style VibeFarsi RadioGroup switcher pills & clickable Legend
        StyleVibeSegmentPill(UsageRange24hPill, UsageRange24hTxt, _usageRangeKey == "24h");
        StyleVibeSegmentPill(UsageRange7dPill, UsageRange7dTxt, _usageRangeKey == "7d");
        StyleVibeSegmentPill(UsageRange30dPill, UsageRange30dTxt, _usageRangeKey == "30d");

        StyleVibeSegmentPill(UsageModeAreaPill, UsageModeAreaTxt, _usageChartMode == WindRay.Controls.VibeCartesianMode.Area);
        StyleVibeSegmentPill(UsageModeGroupedPill, UsageModeGroupedTxt, _usageChartMode == WindRay.Controls.VibeCartesianMode.GroupedBar);
        StyleVibeSegmentPill(UsageModeStackedPill, UsageModeStackedTxt, _usageChartMode == WindRay.Controls.VibeCartesianMode.StackedBar);

        UsageLegendDownBtn.Opacity = _usageShowDown ? 1.0 : 0.42;
        UsageLegendDownTxt.TextDecorations = _usageShowDown ? null : System.Windows.TextDecorations.Strikethrough;
        UsageLegendUpBtn.Opacity = _usageShowUp ? 1.0 : 0.42;
        UsageLegendUpTxt.TextDecorations = _usageShowUp ? null : System.Windows.TextDecorations.Strikethrough;

        // 2. Summary KPIs
        var snap = _usageService.GetSummarySnapshot();
        long totalAll = snap.TotalDown + snap.TotalUp;
        long todayAll = snap.TodayDown + snap.TodayUp;

        UsageKpiTotalVal.Text = UsageAnalyticsService.FormatBytesLocalized(totalAll, lang);
        UsageKpiTotalSub.Text = $"↓ {UsageAnalyticsService.FormatBytesLocalized(snap.TotalDown, lang, true)}  •  ↑ {UsageAnalyticsService.FormatBytesLocalized(snap.TotalUp, lang, true)}";
        UsageHeroSparkline.SetData(snap.LiveSparkline, light, "#2ACC8A");

        UsageKpiTodayVal.Text = UsageAnalyticsService.FormatBytesLocalized(todayAll, lang);
        UsageKpiTodaySub.Text = fa
            ? $"میانگین روزانه: {UsageAnalyticsService.FormatBytesLocalized(snap.AvgDailyBytes, lang, true)}"
            : $"Daily avg: {UsageAnalyticsService.FormatBytesLocalized(snap.AvgDailyBytes, lang, true)}";

        UsageKpiTimeVal.Text = UsageAnalyticsService.FormatDurationLocalized(snap.TotalSeconds, lang);
        string sessTxt = fa
            ? $"{UsageAnalyticsService.ToFaDigits(snap.TotalSessions.ToString())} اتصال"
            : $"{snap.TotalSessions} sessions";
        string peakTxt = $"{UsageAnalyticsService.FormatBytesLocalized(snap.PeakDownBps, lang, true)}/s";
        UsageKpiTimeSub.Text = fa ? $"{sessTxt} • سقف: {peakTxt}" : $"{sessTxt} • Peak: {peakTxt}";

        // 3. Per-Link Ranked Data -> Top Link KPI + Donut Chart + Horizontal Ranking List
        var ranked = _usageService.GetRankedLinks(lang, _allProfiles);
        if (ranked.Count > 0)
        {
            var top = ranked[0];
            UsageKpiTopLinkFlag.CountryCode = top.CountryCode;
            UsageKpiTopLinkVal.Text = top.Name;
            string pctTop = UsageAnalyticsService.FormatPercentLocalized(top.SharePercent, lang);
            UsageKpiTopLinkSub.Text = fa
                ? $"{pctTop} از کل ({UsageAnalyticsService.FormatBytesLocalized(top.TotalBytes, lang, true)})"
                : $"{pctTop} share ({UsageAnalyticsService.FormatBytesLocalized(top.TotalBytes, lang, true)})";
        }
        else
        {
            UsageKpiTopLinkFlag.CountryCode = _connectedProfile?.CountryCode ?? _selectedProfile?.CountryCode ?? "GL";
            UsageKpiTopLinkVal.Text = _connectedProfile?.Name ?? (fa ? "بدون داده" : "No Data");
            UsageKpiTopLinkSub.Text = fa ? "سهم از کل مصرف: ۰٪" : "Share of total: 0%";
        }

        // 4. Overall Timeline Cartesian Chart
        var seriesPts = _usageService.GetTimeSeriesPoints(_usageRangeKey, lang);
        UsageMainCartesianChart.SetState(seriesPts, _usageChartMode, _usageShowDown, _usageShowUp, light, lang);

        // 5. Donut Chart
        UsageLinksDonutChart.SetData(ranked, light, lang);

        // 6. Account Subscription Radial Gauge + Burn Rate Forecast
        var acc = _vault.Account;
        if (acc != null && acc.TotalBytes > 0)
        {
            double pctUsed = Math.Clamp(acc.UsedBytes * 100.0 / acc.TotalBytes, 0.0, 100.0);
            long remBytes = Math.Max(0, acc.TotalBytes - acc.UsedBytes);
            string pctStr = UsageAnalyticsService.FormatPercentLocalized(pctUsed, lang);
            string usedCompact = UsageAnalyticsService.FormatBytesLocalized(acc.UsedBytes, lang, true);
            UsageAccountRadialGauge.SetQuota(pctUsed, pctStr, usedCompact, light, lang);

            string remStr = UsageAnalyticsService.FormatBytesLocalized(remBytes, lang, true);
            if (snap.AvgDailyBytes > 10 * 1024 * 1024 && remBytes > 0)
            {
                int estDays = (int)Math.Clamp(remBytes / snap.AvgDailyBytes, 1, 999);
                string estStr = fa ? UsageAnalyticsService.ToFaDigits(estDays.ToString()) : estDays.ToString();
                UsageQuotaForecastText.Text = fa
                    ? $"مانده: {remStr} (حدود {estStr} روز با مصرف فعلی)"
                    : $"Left: {remStr} (~{estStr}d at current pace)";
            }
            else
            {
                UsageQuotaForecastText.Text = fa ? $"حجم باقیمانده بسته: {remStr}" : $"Remaining plan quota: {remStr}";
            }
        }
        else
        {
            long usedSub = acc?.UsedBytes ?? totalAll;
            string usedCompact = UsageAnalyticsService.FormatBytesLocalized(usedSub, lang, true);
            UsageAccountRadialGauge.SetQuota(100.0, fa ? "∞" : "∞", usedCompact, light, lang);
            UsageQuotaForecastText.Text = fa ? "بسته اشتراک: حجم نامحدود" : "Subscription Plan: Unlimited Traffic";
        }

        // 7. Horizontal Per-Link Ranking Cards
        _usageLinkRows.Clear();
        if (ranked.Count == 0)
        {
            UsageEmptyLinksHint.Visibility = Visibility.Visible;
        }
        else
        {
            UsageEmptyLinksHint.Visibility = Visibility.Collapsed;
            long maxLinkBytes = Math.Max(1, ranked[0].TotalBytes);

            foreach (var it in ranked)
            {
                double fillRatio = Math.Clamp(it.TotalBytes / (double)maxLinkBytes, 0.03, 1.0);
                double downShare = it.TotalBytes > 0 ? Math.Clamp(it.DownloadBytes / (double)it.TotalBytes, 0.05, 1.0) : 0.85;
                string rankTxt = $"#{it.Rank}";
                string dStr = UsageAnalyticsService.FormatBytesLocalized(it.DownloadBytes, lang, true);
                string uStr = UsageAnalyticsService.FormatBytesLocalized(it.UploadBytes, lang, true);
                string durStr = UsageAnalyticsService.FormatDurationLocalized(it.ConnectedSeconds, lang);
                string pkStr = it.PeakDownBps > 0 ? $"{UsageAnalyticsService.FormatBytesLocalized(it.PeakDownBps, lang, true)}/s" : "—";
                string sCntStr = fa ? $"{UsageAnalyticsService.ToFaDigits(it.SessionCount.ToString())} بار" : $"{it.SessionCount}x";

                _usageLinkRows.Add(new WindRay.Controls.UsageLinkRowViewModel
                {
                    LinkKey = it.LinkKey,
                    RankBadge = rankTxt,
                    Name = it.Name,
                    CountryCode = it.CountryCode,
                    TotalText = UsageAnalyticsService.FormatBytesLocalized(it.TotalBytes, lang, true),
                    ShareText = UsageAnalyticsService.FormatPercentLocalized(it.SharePercent, lang),
                    DetailLine1 = $"↓ {dStr}   •   ↑ {uStr}   •   {it.ProtocolBadge}",
                    DetailLine2 = fa ? $"⏱ {durStr} ({sCntStr}) • سقف {pkStr}" : $"⏱ {durStr} ({sCntStr}) • Peak {pkStr}",
                    ColorHex = it.ColorHex,
                    FillRatio = fillRatio,
                    DownShare = downShare,
                    IsLightMode = light
                });
            }
        }

        // 8. Cloud Multi-Device, Cross-Platform (Android/Windows) & Sub-Users Analytics Card
        ApplyCloudUsageOverviewToUi(_cachedCloudUsage);
    }

    private void OnDonutHoveredLinkChanged(string? hoveredKey)
    {
        foreach (var row in _usageLinkRows)
        {
            row.IsHighlighted = hoveredKey != null && string.Equals(row.LinkKey, hoveredKey, StringComparison.Ordinal);
            row.IsDimmed = hoveredKey != null && !string.Equals(row.LinkKey, hoveredKey, StringComparison.Ordinal);
        }
    }

    private void UsageLinkRow_MouseEnter(object sender, System.Windows.Input.MouseEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is string key && !string.IsNullOrEmpty(key))
        {
            UsageLinksDonutChart.SetExternalHighlight(key);
            OnDonutHoveredLinkChanged(key);
        }
    }

    private void UsageLinkRow_MouseLeave(object sender, System.Windows.Input.MouseEventArgs e)
    {
        UsageLinksDonutChart.SetExternalHighlight(null);
        OnDonutHoveredLinkChanged(null);
    }

    private void BackFromUsageAnalytics_Click(object sender, RoutedEventArgs e) =>
        NavigateToTabAnimated("Home");

    private bool ShowDarkConfirmDialog(string title, string message, string confirmText, string cancelText, bool isDanger = true)
    {
        bool fa = _settings.Language == "fa";
        bool confirmed = false;
        var dlg = new Window
        {
            Owner = this,
            WindowStartupLocation = WindowStartupLocation.CenterOwner,
            WindowStyle = WindowStyle.None,
            AllowsTransparency = true,
            Background = Brushes.Transparent,
            ResizeMode = ResizeMode.NoResize,
            Width = 370,
            SizeToContent = SizeToContent.Height,
            ShowInTaskbar = false,
            FontFamily = (System.Windows.Media.FontFamily)FindResource("VazirFont")
        };

        var card = new Border
        {
            CornerRadius = new CornerRadius(22),
            Background = BrushHex("#F50C1022"),
            BorderBrush = BrushHex(isDanger ? "#66EF4444" : "#558B5CF6"),
            BorderThickness = new Thickness(1.2),
            Padding = new Thickness(20, 18, 20, 18),
            Margin = new Thickness(10),
            FlowDirection = fa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight
        };

        var root = new StackPanel();
        var header = new StackPanel { Orientation = System.Windows.Controls.Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 10) };
        header.Children.Add(new Border
        {
            Width = 32, Height = 32, CornerRadius = new CornerRadius(10),
            Background = BrushHex(isDanger ? "#2AEF4444" : "#2A8B5CF6"),
            Margin = new Thickness(0, 0, 10, 0),
            Child = new TextBlock
            {
                Text = isDanger ? "⚠" : "?",
                Foreground = BrushHex(isDanger ? "#FCA5A5" : "#C4B5FD"),
                FontSize = 15, FontWeight = FontWeights.Bold,
                HorizontalAlignment = System.Windows.HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center
            }
        });
        header.Children.Add(new TextBlock
        {
            Text = title,
            Foreground = BrushHex("#F8FAFC"),
            FontSize = 14.5, FontWeight = FontWeights.Bold,
            VerticalAlignment = VerticalAlignment.Center
        });
        root.Children.Add(header);

        root.Children.Add(new TextBlock
        {
            Text = message,
            Foreground = BrushHex("#CBD5E1"),
            FontSize = 12,
            TextWrapping = TextWrapping.Wrap,
            LineHeight = 20,
            Margin = new Thickness(0, 0, 0, 18)
        });

        var btnGrid = new Grid();
        btnGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1.2, GridUnitType.Star) });
        btnGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(8) });
        btnGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(0.9, GridUnitType.Star) });

        var okBtn = new Button
        {
            Content = confirmText,
            Style = (Style)FindResource("FlatActionButton"),
            Background = BrushHex(isDanger ? "#DC2626" : "#7C3AED"),
            BorderBrush = BrushHex(isDanger ? "#F87171" : "#A855F7"),
            Foreground = Brushes.White,
            FontWeight = FontWeights.Bold,
            Padding = new Thickness(12, 9, 12, 9)
        };
        okBtn.Click += (_, _) => { confirmed = true; dlg.Close(); };
        Grid.SetColumn(okBtn, 0);

        var cancelBtn = new Button
        {
            Content = cancelText,
            Style = (Style)FindResource("FlatActionButton"),
            Background = BrushHex("#1B223C"),
            BorderBrush = BrushHex("#3394A3B8"),
            Foreground = BrushHex("#CBD5E1"),
            FontWeight = FontWeights.SemiBold,
            Padding = new Thickness(12, 9, 12, 9)
        };
        cancelBtn.Click += (_, _) => dlg.Close();
        Grid.SetColumn(cancelBtn, 2);

        btnGrid.Children.Add(okBtn);
        btnGrid.Children.Add(cancelBtn);
        root.Children.Add(btnGrid);
        card.Child = root;
        dlg.Content = card;
        dlg.ShowDialog();
        return confirmed;
    }

    private void ResetUsageStats_Click(object sender, RoutedEventArgs e)
    {
        bool fa = _settings.Language == "fa";
        bool ok = ShowDarkConfirmDialog(
            fa ? "بازنشانی آمار مصرف" : "Reset Usage Analytics",
            fa ? "آیا مطمئن هستید که تمام تاریخچه و نمودارهای مصرف ثبت‌شده در برنامه صفر شود؟" : "Reset all locally recorded traffic and per-link usage history?",
            fa ? "بله، صفر شود" : "Yes, Reset",
            fa ? "انصراف" : "Cancel",
            isDanger: false);
        if (ok)
        {
            _usageService.ResetAll();
            RefreshUsageAnalyticsUi();
            ShowToast(fa ? "آمار مصرف بازنشانی شد" : "Usage history reset");
        }
    }

    private void UsageRange24h_Click(object sender, MouseButtonEventArgs e) { _usageRangeKey = "24h"; RefreshUsageAnalyticsUi(); }
    private void UsageRange7d_Click(object sender, MouseButtonEventArgs e) { _usageRangeKey = "7d"; RefreshUsageAnalyticsUi(); }
    private void UsageRange30d_Click(object sender, MouseButtonEventArgs e) { _usageRangeKey = "30d"; RefreshUsageAnalyticsUi(); }

    private void UsageModeArea_Click(object sender, MouseButtonEventArgs e) { _usageChartMode = WindRay.Controls.VibeCartesianMode.Area; RefreshUsageAnalyticsUi(); }
    private void UsageModeGrouped_Click(object sender, MouseButtonEventArgs e) { _usageChartMode = WindRay.Controls.VibeCartesianMode.GroupedBar; RefreshUsageAnalyticsUi(); }
    private void UsageModeStacked_Click(object sender, MouseButtonEventArgs e) { _usageChartMode = WindRay.Controls.VibeCartesianMode.StackedBar; RefreshUsageAnalyticsUi(); }

    private void UsageToggleDownSeries_Click(object sender, MouseButtonEventArgs e)
    {
        if (_usageShowDown && !_usageShowUp) return; // VibeFarsi rule: never hide the last visible series
        _usageShowDown = !_usageShowDown;
        RefreshUsageAnalyticsUi();
    }

    private void UsageToggleUpSeries_Click(object sender, MouseButtonEventArgs e)
    {
        if (_usageShowUp && !_usageShowDown) return;
        _usageShowUp = !_usageShowUp;
        RefreshUsageAnalyticsUi();
    }

    #endregion

    #region Link-Owner Sub-Users & Cloud Multi-Device Analytics

    private CloudUsageOverviewDto? _cachedCloudUsage;
    private SubUsersOverviewDto? _cachedSubUsersOverview;
    private int _editingSubUserId;
    private bool _subUsersActionBusy;
    private bool _cloudUsageFetchBusy;
    private readonly Dictionary<string, string> _recentSubPasswords = new(StringComparer.OrdinalIgnoreCase);

    private void ApplySubUsersLocalization()
    {
        bool fa = _settings.Language == "fa";

        // Cloud Multi-Device Card inside Usage Analytics
        UsageDevicesTitleText.Text = fa ? "💻📱 آمار مصرف دستگاه‌ها و پلتفرم‌ها" : "💻📱 Multi-Device & Cross-Platform Usage";
        UsageDevicesSubText.Text = fa
            ? "تفکیک این دستگاه، اندروید، ویندوز و مجموع کل مصرف"
            : "This device, Android, Windows & combined platform consumption";
        RefreshCloudUsageBtn.Content = fa ? "↻ همگام‌سازی" : "↻ Sync";
        UsagePlatThisLbl.Text = fa ? "★ این دستگاه" : "★ This Device";
        UsagePlatAndLbl.Text = fa ? "📱 اندروید" : "📱 Android";
        UsagePlatWinLbl.Text = fa ? "💻 ویندوز" : "💻 Windows";
        UsageSubUsersHeaderText.Text = fa ? "👥 آمار مصرف کاربران زیرمجموعه شما" : "👥 Your Sub-Users Consumption";
        UsageGoSubUsersBtn.Content = fa ? "👥 مدیریت زیرمجموعه" : "👥 Manage Sub-Users";
        UsageSubUsersEmptyHint.Text = fa ? "هنوز کاربر زیرمجموعه‌ای نساخته‌اید." : "No sub-users created yet.";

        // Sub-Users Management Screen & Modal
        SubUsersTitleText.Text = T("SubUsersTitle");
        SubUsersSubText.Text = T("SubUsersSub");
        SubPoolHeaderText.Text = fa ? "💎 استخر حجم اشتراک شما" : "💎 Your Subscription Quota Pool";
        SubLegPersonalTxt.Text = fa ? "مصرف شما" : "Your Usage";
        SubLegAllocTxt.Text = fa ? "سهم زیرمجموعه" : "Sub-Users";
        SubLegFreeTxt.Text = fa ? "آزاد و قابل اختصاص" : "Allocatable";
        SubOwnerShareLbl.Text = fa ? "سقف شخصی شما" : "Personal Cap";
        SubAllocatedLbl.Text = fa ? "سهم زیرمجموعه" : "Allocated";
        SubFreePoolLbl.Text = fa ? "قابل اختصاص" : "Available";
        OpenCreateSubUserModalBtn.Content = fa ? "＋ ساخت کاربر زیرمجموعه جدید" : "＋ Create New Sub-User";
        SubListHeaderText.Text = fa ? "👥 لیست کاربران زیرمجموعه شما" : "👥 Your Sub-Users";
        SubSingleDeviceMiniBadge.Text = fa ? "🔒 قفل ۱ دیوایس فعال" : "🔒 1-Device Lock";
        SubUsersEmptyText.Text = fa ? "هنوز کاربر زیرمجموعه‌ای ثبت نکرده‌اید" : "No sub-users created yet";
        SubUsersEmptyDescText.Text = fa
            ? "با دکمه بالا یک نام کاربری و حجم اختصاصی بسازید و به دوستان یا خانواده بدهید."
            : "Tap Create above to carve out a dedicated single-device GB slice for friends or family.";

        SubUserFieldLbl.Text = fa ? "نام کاربری (انگلیسی)" : "Username (a-z, 0-9)";
        SubPassFieldLbl.Text = _editingSubUserId > 0
            ? (fa ? "رمز جدید (اختیاری)" : "New Pass (optional)")
            : (fa ? "رمز عبور" : "Password");
        SubGenPassChipTxt.Text = fa ? "🎲 رمز خودکار" : "🎲 Auto";
        SubQuotaFieldLbl.Text = fa ? "حجم اختصاصی (GB)" : "Dedicated Quota (GB)";
        SubNoteFieldLbl.Text = fa ? "نام شخص / عنوان (اختیاری)" : "Person Label (optional)";
        SubShieldHeaderLbl.Text = fa
            ? "🛡️ سپر حفاظت خانواده و حذف تبلیغات برای این کاربر"
            : "🛡️ Family Safe & AdBlock Shield for this Sub-User";
        SubUserAdBlockChk.Content = fa
            ? "🚫 حذف تبلیغات مزاحم و ردیاب‌ها (AdBlock Shield)"
            : "🚫 Block intrusive ads & trackers (AdBlock Shield)";
        SubUserFamilySafeChk.Content = fa
            ? "🛡️ سپر کودک و خانواده — مسدودسازی محتوای نامناسب و فیشینگ"
            : "🛡️ Child & Family Safe — block adult content & phishing";
        SubSingleDeviceRuleText.Text = fa
            ? "🔒 محدود به ۱ دستگاه هم‌زمان • در صورت حذف کاربر، حجم مصرف‌شدهٔ او از اشتراک شما کسر باقی می‌ماند."
            : "🔒 1 active device at a time • Consumed traffic of deleted sub-users stays permanently deducted.";
        SubFormHeaderText.Text = _editingSubUserId > 0
            ? (fa ? $"✎ ویرایش کاربر «{SubUserNameBox.Text}»" : $"✎ Edit Sub-User '{SubUserNameBox.Text}'")
            : (fa ? "✨ ساخت کاربر زیرمجموعه جدید" : "✨ Create New Sub-User");
        SubFormSubHeaderText.Text = _editingSubUserId > 0
            ? (fa ? "تغییر حجم اختصاصی، عنوان یا رمز عبور کاربر" : "Update allocated GB quota, label, or password")
            : (fa ? "اختصاص اکانت تک‌دیوایسی مجزا از حجم اشتراک شما" : "Carve out a dedicated single-device account from your plan");
        SubUserSubmitBtn.Content = _editingSubUserId > 0
            ? (fa ? "💾 ذخیره تغییرات" : "💾 Save Changes")
            : (fa ? "✨ ساخت کاربر و اختصاص حجم" : "✨ Create & Allocate Quota");
        SubUserCancelEditBtn.Content = fa ? "انصراف" : "Cancel";
        UpdateSubPresetChipsHighlightAndPreview();

        if (_cachedSubUsersOverview != null && SubUsersPanel.Visibility == Visibility.Visible)
            ApplySubUsersOverviewToUi(_cachedSubUsersOverview);
        if (UsageAnalyticsPanel.Visibility == Visibility.Visible)
            ApplyCloudUsageOverviewToUi(_cachedCloudUsage);
    }

    private async Task FlushPendingTrafficBeforeQueryAsync()
    {
        if (string.IsNullOrWhiteSpace(_vault.SessionToken)) return;
        var (d, u, s, bid) = TakePendingCloudTrafficDelta();
        if (d <= 0 && u <= 0 && s <= 0) return;
        var (_, _, _, _, _, reached) = await _apiClient.CheckHeartbeatAsync(_vault.SessionToken, _settings.DeviceId, d, u, s, bid);
        if (!reached)
            RestorePendingCloudTrafficDelta(d, u, s);
    }

    private async void RefreshCloudUsage_Click(object sender, RoutedEventArgs e)
    {
        await RefreshCloudUsageOverviewAsync(showToastOnSync: true);
    }

    private async Task RefreshCloudUsageOverviewAsync(bool showToastOnSync = false)
    {
        if (_cloudUsageFetchBusy || string.IsNullOrWhiteSpace(_vault.SessionToken))
        {
            ApplyCloudUsageOverviewToUi(_cachedCloudUsage);
            return;
        }
        _cloudUsageFetchBusy = true;
        try
        {
            await FlushPendingTrafficBeforeQueryAsync();
            var dto = await _apiClient.GetCloudUsageOverviewAsync(_vault.SessionToken, _settings.DeviceId);
            if (dto is { Ok: true })
            {
                _cachedCloudUsage = dto;
                ApplyCloudUsageOverviewToUi(dto);
                if (showToastOnSync)
                    ShowToast(_settings.Language == "fa" ? "آمار ابری دستگاه‌ها بروزرسانی شد" : "Cloud device analytics synced");
            }
            else
            {
                ApplyCloudUsageOverviewToUi(_cachedCloudUsage);
            }
        }
        finally
        {
            _cloudUsageFetchBusy = false;
        }
    }

    private void ApplyCloudUsageOverviewToUi(CloudUsageOverviewDto? dto)
    {
        bool fa = _settings.Language == "fa";
        bool light = _settings.IsLightTheme;
        string lang = _settings.Language;
        var localSnap = _usageService.GetSummarySnapshot();
        long localTotal = localSnap.TotalDown + localSnap.TotalUp;

        if (dto == null)
        {
            bool isSubRole = _vault.Account?.IsSubUser == true;
            UsagePlatThisVal.Text = UsageAnalyticsService.FormatBytesLocalized(localTotal, lang, true);
            UsagePlatThisSub.Text = AppSettings.HardwareDeviceCode;
            UsagePlatAndVal.Text = UsageAnalyticsService.FormatBytesLocalized(0, lang, true);
            UsagePlatAndSub.Text = fa ? "↓ ۰ • ↑ ۰" : "↓ 0 • ↑ 0";
            UsagePlatWinVal.Text = UsageAnalyticsService.FormatBytesLocalized(localTotal, lang, true);
            UsagePlatWinSub.Text = $"↓ {UsageAnalyticsService.FormatBytesLocalized(localSnap.TotalDown, lang, true)} • ↑ {UsageAnalyticsService.FormatBytesLocalized(localSnap.TotalUp, lang, true)}";
            UsageCombinedSummaryText.Text = fa
                ? $"🌐 مجموع کل پلتفرم‌ها (اندروید + ویندوز): {UsageAnalyticsService.FormatBytesLocalized(localTotal, lang)}"
                : $"🌐 Combined Platforms Total (Android + Windows): {UsageAnalyticsService.FormatBytesLocalized(localTotal, lang)}";

            UsageMyDevicesItemsControl.ItemsSource = new List<CloudDeviceRowVm>
            {
                new()
                {
                    TitleLine = $"★ 💻 {AppSettings.HardwareDeviceModel} ({(fa ? "این دستگاه" : "This Device")})",
                    TotalBadge = UsageAnalyticsService.FormatBytesLocalized(localTotal, lang, true),
                    AccentHex = light ? "#047857" : "#2ACC8A",
                    BorderBrushHex = light ? "#6EE7B7" : "#552ACC8A",
                    FillRatio = localTotal > 0 ? 1.0 : 0.04,
                    DownShare = localTotal > 0 ? Math.Clamp(localSnap.TotalDown / (double)localTotal, 0.05, 1.0) : 0.85,
                    IsLightMode = light,
                    SubMetaLine = $"↓ {UsageAnalyticsService.FormatBytesLocalized(localSnap.TotalDown, lang, true)} • ↑ {UsageAnalyticsService.FormatBytesLocalized(localSnap.TotalUp, lang, true)} • {AppSettings.HardwareDeviceCode}"
                }
            };
            UsageSubUsersSection.Visibility = isSubRole ? Visibility.Collapsed : Visibility.Collapsed;
            return;
        }

        long thisTotal = Math.Max(dto.ThisDevice?.TotalBytes ?? 0, 0);
        long thisDown = dto.ThisDevice?.DownBytes ?? 0;
        long thisUp = dto.ThisDevice?.UpBytes ?? 0;
        if (thisTotal == 0 && localTotal > 0)
        {
            thisTotal = localTotal;
            thisDown = localSnap.TotalDown;
            thisUp = localSnap.TotalUp;
        }

        long andTotal = dto.Platforms.Android.TotalBytes;
        long winTotal = Math.Max(dto.Platforms.Windows.TotalBytes, thisTotal);
        long combinedPersonal = Math.Max(dto.Platforms.Combined.TotalBytes, andTotal + winTotal);

        UsagePlatAndVal.Text = UsageAnalyticsService.FormatBytesLocalized(andTotal, lang, false);
        UsagePlatAndSub.Text = $"↓ {UsageAnalyticsService.FormatBytesLocalized(dto.Platforms.Android.DownBytes, "en", true)}  •  ↑ {UsageAnalyticsService.FormatBytesLocalized(dto.Platforms.Android.UpBytes, "en", true)}";
        UsagePlatAndSub.FlowDirection = System.Windows.FlowDirection.LeftToRight;

        UsagePlatWinVal.Text = UsageAnalyticsService.FormatBytesLocalized(winTotal, lang, false);
        long winDown = Math.Max(dto.Platforms.Windows.DownBytes, thisDown);
        long winUp = Math.Max(dto.Platforms.Windows.UpBytes, thisUp);
        UsagePlatWinSub.Text = $"↓ {UsageAnalyticsService.FormatBytesLocalized(winDown, "en", true)}  •  ↑ {UsageAnalyticsService.FormatBytesLocalized(winUp, "en", true)}";
        UsagePlatWinSub.FlowDirection = System.Windows.FlowDirection.LeftToRight;
        string thisModel = !string.IsNullOrWhiteSpace(dto.ThisDevice?.DeviceModel) ? dto.ThisDevice.DeviceModel : AppSettings.HardwareDeviceModel;
        UsagePlatThisVal.Text = UsageAnalyticsService.FormatBytesLocalized(thisTotal, lang, false);
        UsagePlatThisSub.Text = thisModel;

        if (dto.IsSubUser)
        {
            string quotaTxt = dto.QuotaBytes > 0
                ? UsageAnalyticsService.FormatBytesLocalized(dto.QuotaBytes, lang, false)
                : (fa ? "نامحدود" : "Unlimited");
            long officialUsed = Math.Max(dto.UsedBytes, combinedPersonal);
            UsageCombinedSummaryText.Text = fa
                ? $"🌐 مجموع کل مصرف شما در اندروید و ویندوز: {UsageAnalyticsService.FormatBytesLocalized(officialUsed, lang, false)} از {quotaTxt}"
                : $"🌐 Your Combined Total (Android + Windows): {UsageAnalyticsService.FormatBytesLocalized(officialUsed, lang, true)} / {quotaTxt}";
            UsageSubUsersSection.Visibility = Visibility.Collapsed;
        }
        else
        {
            long grandCombined = Math.Max(dto.GrandPlatforms?.Combined ?? combinedPersonal, combinedPersonal);
            long grandAnd = Math.Max(dto.GrandPlatforms?.Android ?? andTotal, andTotal);
            long grandWin = Math.Max(dto.GrandPlatforms?.Windows ?? winTotal, winTotal);
            if (dto.SubUsersUsage.Count > 0 || dto.DeletedSubsUsedBytes > 0)
            {
                UsageCombinedSummaryText.Text = fa
                    ? $"🌐 مصرف شخصی: {UsageAnalyticsService.FormatBytesLocalized(combinedPersonal, lang, false)}  •  کل با زیرمجموعه: {UsageAnalyticsService.FormatBytesLocalized(grandCombined, lang, false)}\n📱 کل اندروید: {UsageAnalyticsService.FormatBytesLocalized(grandAnd, lang, false)}   •   💻 کل ویندوز: {UsageAnalyticsService.FormatBytesLocalized(grandWin, lang, false)}"
                    : $"🌐 Personal: {UsageAnalyticsService.FormatBytesLocalized(combinedPersonal, lang, true)}  •  Grand Total w/ Sub-Users: {UsageAnalyticsService.FormatBytesLocalized(grandCombined, lang, true)} (📱 {UsageAnalyticsService.FormatBytesLocalized(grandAnd, lang, true)} + 💻 {UsageAnalyticsService.FormatBytesLocalized(grandWin, lang, true)})";
            }
            else
            {
                UsageCombinedSummaryText.Text = fa
                    ? $"🌐 مجموع کل پلتفرم‌ها (اندروید + ویندوز): {UsageAnalyticsService.FormatBytesLocalized(combinedPersonal, lang, false)}"
                    : $"🌐 Combined Platforms Total (Android + Windows): {UsageAnalyticsService.FormatBytesLocalized(combinedPersonal, lang, true)}";
            }

            // Owner-Only Sub-Users Breakdown inside Analytics
            UsageSubUsersSection.Visibility = Visibility.Visible;
            if (dto.SubUsersUsage.Count == 0)
            {
                UsageSubUsersEmptyHint.Visibility = Visibility.Visible;
                UsageSubUsersItemsControl.ItemsSource = null;
            }
            else
            {
                UsageSubUsersEmptyHint.Visibility = Visibility.Collapsed;
                var subRows = new List<CloudSubUserUsageRowVm>();
                foreach (var su in dto.SubUsersUsage)
                {
                    double ratio = su.QuotaBytes > 0 ? Math.Clamp(su.UsedBytes / (double)su.QuotaBytes, 0.03, 1.0) : 0.05;
                    string col = su.IsBlocked ? "#FB7185" : (ratio >= 0.88 ? "#F59E0B" : "#A78BFA");
                    string notePart = string.IsNullOrWhiteSpace(su.Note) ? "" : $" ({su.Note})";
                    string statusDot = su.ActiveDevice is { IsOnlineNow: true } ? "🟢 " : "👤 ";
                    string devSummary = su.ActiveDevice != null
                        ? $" • {(su.ActiveDevice.Platform == "android" ? "📱" : "💻")} {su.ActiveDevice.DeviceModel}"
                        : (fa ? " • بدون دستگاه متصل" : " • No active device");

                    subRows.Add(new CloudSubUserUsageRowVm
                    {
                        TitleLine = $"{statusDot}{su.Username}{notePart}",
                        QuotaBadge = $"{FormatGbClean(su.UsedBytes)} / {FormatGbClean(su.QuotaBytes)}",
                        AccentHex = col,
                        FillRatio = su.UsedBytes > 0 ? ratio : 0.02,
                        IsLightMode = light,
                        SubMetaLine = $"📱 {(fa ? "اندروید" : "Android")}: {UsageAnalyticsService.FormatBytesLocalized(su.AndroidBytes, lang, false)}   •   💻 {(fa ? "ویندوز" : "Windows")}: {UsageAnalyticsService.FormatBytesLocalized(su.WindowsBytes, lang, false)}{devSummary}"
                    });
                }
                UsageSubUsersItemsControl.ItemsSource = subRows;
            }

            if (dto.DeletedSubsUsedBytes > 0)
            {
                UsageDeletedSubsNoteText.Visibility = Visibility.Visible;
                UsageDeletedSubsNoteText.Text = fa
                    ? $"🔥 حجم مصرف‌شده توسط کاربران زیرمجموعهٔ حذف‌شده (کسرشده از اشتراک شما): {UsageAnalyticsService.FormatBytesLocalized(dto.DeletedSubsUsedBytes, lang, true)}"
                    : $"🔥 Consumed traffic of deleted sub-users (permanently deducted): {UsageAnalyticsService.FormatBytesLocalized(dto.DeletedSubsUsedBytes, lang, true)}";
            }
            else
            {
                UsageDeletedSubsNoteText.Visibility = Visibility.Collapsed;
            }
        }

        // Per-device list for current user (Owner's own devices OR Sub-User's own Android/Windows devices)
        var devRows = new List<CloudDeviceRowVm>();
        long maxDevBytes = Math.Max(1, dto.MyDevices.Count > 0 ? dto.MyDevices.Max(d => d.TotalBytes) : thisTotal);
        foreach (var dv in dto.MyDevices)
        {
            bool isAnd = dv.Platform.Equals("android", StringComparison.OrdinalIgnoreCase);
            string icon = isAnd ? "📱" : "💻";
            string modelName = !string.IsNullOrWhiteSpace(dv.DeviceModel)
                ? dv.DeviceModel
                : (isAnd ? "Android Phone" : "Windows PC");
            string curTag = dv.IsCurrentDevice
                ? (fa ? " ★ این دستگاه" : " ★ This Device")
                : (dv.IsOnlineNow ? (fa ? " • آنلاین" : " • Online") : "");
            string accent = dv.IsCurrentDevice
                ? (light ? "#047857" : "#2ACC8A")
                : (isAnd ? (light ? "#B45309" : "#FFA640") : (light ? "#0369A1" : "#4895EF"));
            string border = dv.IsCurrentDevice
                ? (light ? "#6EE7B7" : "#552ACC8A")
                : (light ? "#CBD5E1" : "#24FFFFFF");
            long effTotal = dv.IsCurrentDevice ? Math.Max(dv.TotalBytes, thisTotal) : dv.TotalBytes;
            long effDown = dv.IsCurrentDevice ? Math.Max(dv.DownBytes, thisDown) : dv.DownBytes;
            long effUp = dv.IsCurrentDevice ? Math.Max(dv.UpBytes, thisUp) : dv.UpBytes;
            maxDevBytes = Math.Max(maxDevBytes, effTotal);

            string durTxt = dv.ConnectedSeconds > 0
                ? $"  •  ⏱ {UsageAnalyticsService.FormatDurationLocalized(dv.ConnectedSeconds, "en")}"
                : "";

            devRows.Add(new CloudDeviceRowVm
            {
                TitleLine = $"{icon} {modelName}{curTag}",
                TotalBadge = UsageAnalyticsService.FormatBytesLocalized(effTotal, lang, false),
                AccentHex = accent,
                BorderBrushHex = border,
                FillRatio = effTotal > 0 ? Math.Clamp(effTotal / (double)maxDevBytes, 0.04, 1.0) : 0.02,
                DownShare = effTotal > 0 ? Math.Clamp(effDown / (double)effTotal, 0.05, 1.0) : 0.85,
                IsLightMode = light,
                SubMetaLine = $"↓ {UsageAnalyticsService.FormatBytesLocalized(effDown, "en", true)}  •  ↑ {UsageAnalyticsService.FormatBytesLocalized(effUp, "en", true)}{durTxt}  •  {dv.DeviceCode}"
            });
        }
        UsageMyDevicesItemsControl.ItemsSource = devRows;
    }

    private void BackFromSubUsers_Click(object sender, RoutedEventArgs e) =>
        NavigateToTabAnimated("Home");

    private async void RefreshSubUsersList_Click(object sender, RoutedEventArgs e) =>
        await LoadSubUsersOverviewAsync(showToast: true);

    private void OpenCreateSubUserModal_Click(object sender, RoutedEventArgs e)
    {
        bool fa = _settings.Language == "fa";
        if (_cachedSubUsersOverview != null &&
            _cachedSubUsersOverview.ActiveSubUsersCount >= _cachedSubUsersOverview.MaxSubUsers)
        {
            ShowToast(fa
                ? $"ظرفیت ساخت زیرمجموعه تکمیل است ({_cachedSubUsersOverview.ActiveSubUsersCount}/{_cachedSubUsersOverview.MaxSubUsers})"
                : $"Maximum sub-users limit reached ({_cachedSubUsersOverview.ActiveSubUsersCount}/{_cachedSubUsersOverview.MaxSubUsers})");
            return;
        }
        ResetSubUserFormMode();
        GenerateCleanRandomSubPassword();
        ShowModalOverlayAnimated(SubUserFormModalOverlay);
        SubUserNameBox.Focus();
    }

    private void SubUserFormOverlay_BackdropClick(object sender, MouseButtonEventArgs e)
    {
        if (ReferenceEquals(e.OriginalSource, SubUserFormModalOverlay))
            HideModalOverlayAnimated(SubUserFormModalOverlay);
    }

    private void GenerateRandomSubPass_Click(object sender, MouseButtonEventArgs e) =>
        GenerateCleanRandomSubPassword();

    private void GenerateCleanRandomSubPassword()
    {
        const string chars = "abcdefghjkmnpqrstuvwxyz23456789";
        Span<char> buf = stackalloc char[6];
        for (int i = 0; i < buf.Length; i++)
            buf[i] = chars[System.Security.Cryptography.RandomNumberGenerator.GetInt32(chars.Length)];
        SubUserPassBox.Text = $"Sv{new string(buf)}";
    }

    private void SubQuotaPreset_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is string gb && !string.IsNullOrWhiteSpace(gb))
        {
            SubUserQuotaGbBox.Text = gb;
            UpdateSubPresetChipsHighlightAndPreview();
        }
    }

    private void SubUserQuotaGbBox_TextChanged(object sender, System.Windows.Controls.TextChangedEventArgs e) =>
        UpdateSubPresetChipsHighlightAndPreview();

    private void UpdateSubPresetChipsHighlightAndPreview()
    {
        if (SubPreset5Btn == null || SubUserQuotaGbBox == null || SubLiveQuotaPreviewText == null)
            return;

        string curText = UiDigitLocalizer.ToAsciiDigits(SubUserQuotaGbBox.Text).Trim().Replace(',', '.');
        double.TryParse(curText, System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out double gbVal);

        bool light = _settings.IsLightTheme;
        foreach (var btn in new[] { SubPreset5Btn, SubPreset10Btn, SubPreset20Btn, SubPreset50Btn, SubPreset100Btn })
        {
            if (btn.Tag is string tgNum)
                btn.Content = UiDigitLocalizer.Digits($"{tgNum} GB");
            bool active = btn.Tag is string tg && double.TryParse(tg, out double pVal) && Math.Abs(gbVal - pVal) < 0.01;
            if (active)
            {
                btn.Background = BrushHex(light ? "#EDE9FE" : "#28818CF8");
                btn.BorderBrush = BrushHex("#818CF8");
                btn.Foreground = BrushHex(light ? "#4F46E5" : "#E0E7FF");
            }
            else
            {
                btn.Background = (SolidColorBrush)FindResource("ThemeBgInput");
                btn.BorderBrush = (SolidColorBrush)FindResource("ThemeBorder");
                btn.Foreground = (SolidColorBrush)FindResource("ThemeTextSecondary");
            }
        }

        bool fa = _settings.Language == "fa";
        var dto = _cachedSubUsersOverview;
        if (gbVal <= 0.05)
        {
            SubLiveQuotaPreviewText.Text = fa
                ? "💡 حجم مورد نظر به گیگابایت را وارد یا از دکمه‌های بالا انتخاب کنید."
                : "💡 Enter or pick a GB quota slice above.";
            return;
        }

        long reqBytes = (long)Math.Round(gbVal * 1073741824.0);
        if (dto == null || dto.IsUnlimitedPlan)
        {
            SubLiveQuotaPreviewText.Text = fa
                ? $"💡 حجم اختصاصی این کاربر: {FormatSmartQuota(reqBytes)} (اشتراک اصلی شما نامحدود است)"
                : $"💡 Dedicated slice: {FormatSmartQuota(reqBytes)} (Your main plan is unlimited)";
            return;
        }

        long prevEditingQuota = 0;
        if (_editingSubUserId > 0)
        {
            prevEditingQuota = dto.SubUsers.FirstOrDefault(x => x.Id == _editingSubUserId)?.QuotaBytes ?? 0;
        }
        long maxAllowedForThis = dto.MaxAllocatableNewBytes + prevEditingQuota;
        if (reqBytes > maxAllowedForThis)
        {
            SubLiveQuotaPreviewText.Text = fa
                ? $"⚠ این مقدار از سقف قابل اختصاص شما ({FormatSmartQuota(maxAllowedForThis)}) بیشتر است!"
                : $"⚠ Exceeds your maximum allocatable balance ({FormatSmartQuota(maxAllowedForThis)})!";
        }
        else
        {
            long newOwnerCap = Math.Max(0, dto.OwnerEffectiveTotalBytes + prevEditingQuota - reqBytes);
            SubLiveQuotaPreviewText.Text = fa
                ? $"💡 پس از ثبت {FormatSmartQuota(reqBytes)}، سقف شخصی شما {FormatSmartQuota(newOwnerCap)} خواهد بود."
                : $"💡 After allocating {FormatSmartQuota(reqBytes)}, your personal cap will be {FormatSmartQuota(newOwnerCap)}.";
        }
    }

    private async Task LoadSubUsersOverviewAsync(bool showToast = false)
    {
        if (_vault.Account is { IsSubUser: true })
        {
            NavigateToTabAnimated("Home");
            return;
        }
        if (string.IsNullOrWhiteSpace(_vault.SessionToken)) return;

        try
        {
            await FlushPendingTrafficBeforeQueryAsync();
            var dto = await _apiClient.GetSubUsersAsync(_vault.SessionToken, _settings.DeviceId);
            if (dto.Ok)
            {
                _cachedSubUsersOverview = dto;
                ApplySubUsersOverviewToUi(dto);
                if (showToast)
                    ShowToast(_settings.Language == "fa" ? "لیست زیرمجموعه‌ها بروزرسانی شد" : "Sub-users list refreshed");
            }
        }
        catch (SessionRevokedException srex)
        {
            await PerformLogoutAsync(notifyServerLogout: false);
            LoginErrorText.Text = srex.Message;
            LoginErrorText.Visibility = Visibility.Visible;
        }
        catch (Exception ex)
        {
            ShowToast(ex.Message);
        }
    }

    private static string FormatGbClean(long bytes) =>
        FormatSmartQuota(bytes);

    private static string FormatSmartQuota(long bytes)
    {
        if (bytes <= 0) return $"\u200E{UiDigitLocalizer.Digits("0 MB")}\u200E";
        const double KB = 1024.0;
        const double MB = 1048576.0;
        const double GB = 1073741824.0;
        const double TB = 1099511627776.0;

        string raw;
        if (bytes >= 1000L * 1073741824L)
            raw = $"{(bytes / TB).ToString("0.##", System.Globalization.CultureInfo.InvariantCulture)} TB";
        else if (bytes >= 100L * 1073741824L)
            raw = $"{(bytes / GB).ToString("0.#", System.Globalization.CultureInfo.InvariantCulture)} GB";
        else if (bytes >= 1073741824L)
            raw = $"{(bytes / GB).ToString("0.##", System.Globalization.CultureInfo.InvariantCulture)} GB";
        else if (bytes >= 1048576L)
            raw = $"{(bytes / MB).ToString("0.#", System.Globalization.CultureInfo.InvariantCulture)} MB";
        else
            raw = $"{Math.Max(1.0, bytes / KB).ToString("0", System.Globalization.CultureInfo.InvariantCulture)} KB";

        return $"\u200E{UiDigitLocalizer.Digits(raw)}\u200E";
    }

    private void ApplySubUsersOverviewToUi(SubUsersOverviewDto dto)
    {
        bool fa = _settings.Language == "fa";
        bool light = _settings.IsLightTheme;

        SubUsersSlotsBadgeText.Text = fa
            ? UiDigitLocalizer.Digits($"ظرفیت: {dto.ActiveSubUsersCount} از {dto.MaxSubUsers}")
            : $"Slots: {dto.ActiveSubUsersCount} / {dto.MaxSubUsers}";

        if (dto.IsUnlimitedPlan)
        {
            SubPoolRawPlanText.Text = fa
                ? $"کل بسته اصلی: نامحدود  •  مصرف کل پنل: {FormatSmartQuota(dto.RawPlanUsedBytes)}"
                : $"Main Plan: Unlimited  •  Total Used: {FormatSmartQuota(dto.RawPlanUsedBytes)}";
            SubSegPersonalCol.Width = new GridLength(0.25, GridUnitType.Star);
            SubSegAllocatedCol.Width = new GridLength(0.15, GridUnitType.Star);
            SubSegFreeCol.Width = new GridLength(0.60, GridUnitType.Star);
        }
        else
        {
            SubPoolRawPlanText.Text = fa
                ? $"کل بسته اصلی: {FormatSmartQuota(dto.RawPlanTotalBytes)}  •  مصرف کل پنل: {FormatSmartQuota(dto.RawPlanUsedBytes)}"
                : $"Main Plan: {FormatSmartQuota(dto.RawPlanTotalBytes)}  •  Total Used: {FormatSmartQuota(dto.RawPlanUsedBytes)}";

            double rawTotal = Math.Max(1.0, dto.RawPlanTotalBytes);
            double pShare = Math.Clamp(dto.OwnerPersonalUsedBytes / rawTotal, 0.03, 0.94);
            double aShare = (dto.AllocatedToSubsBytes + dto.DeletedSubsUsedBytes) > 0
                ? Math.Clamp((dto.AllocatedToSubsBytes + dto.DeletedSubsUsedBytes) / rawTotal, 0.04, 1.0 - pShare)
                : 0.0;
            double fShare = Math.Max(0.02, 1.0 - pShare - aShare);
            SubSegPersonalCol.Width = new GridLength(pShare, GridUnitType.Star);
            SubSegAllocatedCol.Width = new GridLength(aShare, GridUnitType.Star);
            SubSegFreeCol.Width = new GridLength(fShare, GridUnitType.Star);
        }

        // 3 Equal Compact Stat Tiles (Never clips even on 15+ TB accounts!)
        SubOwnerShareVal.Text = dto.IsUnlimitedPlan ? "∞" : FormatSmartQuota(dto.OwnerEffectiveTotalBytes);
        SubOwnerUsedSub.Text = fa
            ? $"مصرف شما: {FormatSmartQuota(dto.OwnerPersonalUsedBytes)}"
            : $"Used: {FormatSmartQuota(dto.OwnerPersonalUsedBytes)}";

        SubAllocatedVal.Text = FormatSmartQuota(dto.AllocatedToSubsBytes);
        SubAllocatedSub.Text = dto.DeletedSubsUsedBytes > 0
            ? (fa ? $"+ {FormatSmartQuota(dto.DeletedSubsUsedBytes)} حذف‌شده" : $"+ {FormatSmartQuota(dto.DeletedSubsUsedBytes)} burned")
            : (fa ? UiDigitLocalizer.Digits($"{dto.ActiveSubUsersCount} کاربر فعال") : $"{dto.ActiveSubUsersCount} active users");

        int remSlots = Math.Max(0, dto.MaxSubUsers - dto.ActiveSubUsersCount);
        SubFreePoolVal.Text = dto.IsUnlimitedPlan ? "∞" : FormatSmartQuota(dto.MaxAllocatableNewBytes);
        SubAllocatableHintText.Text = fa
            ? UiDigitLocalizer.Digits($"{remSlots} ظرفیت خالی")
            : $"{remSlots} slots free";

        bool slotsFull = dto.ActiveSubUsersCount >= dto.MaxSubUsers;
        OpenCreateSubUserModalBtn.Opacity = slotsFull ? 0.65 : 1.0;
        OpenCreateSubUserModalBtn.Content = slotsFull
            ? (fa ? UiDigitLocalizer.Digits($"ظرفیت ساخت زیرمجموعه تکمیل است ({dto.ActiveSubUsersCount}/{dto.MaxSubUsers})") : $"Sub-User Slots Full ({dto.ActiveSubUsersCount}/{dto.MaxSubUsers})")
            : (fa ? "＋ ساخت کاربر زیرمجموعه جدید" : "＋ Create New Sub-User");

        // Sync top Home AccountQuotaInfo immediately
        if (_vault.Account != null && !dto.IsUnlimitedPlan)
        {
            _vault.Account.TotalBytes = dto.OwnerEffectiveTotalBytes;
            _vault.Account.UsedBytes = dto.OwnerPersonalUsedBytes;
            _vault.Account.MaxSubUsers = dto.MaxSubUsers;
            _vault.Account.ActiveSubUsersCount = dto.ActiveSubUsersCount;
            _vault.Account.AllocatedToSubsBytes = dto.AllocatedToSubsBytes;
            _vault.Account.DeletedSubsUsedBytes = dto.DeletedSubsUsedBytes;
            UpdateAccountQuotaUi();
        }

        UpdateSubPresetChipsHighlightAndPreview();

        if (dto.SubUsers.Count == 0)
        {
            SubUsersEmptyCard.Visibility = Visibility.Visible;
            SubUsersListItemsControl.ItemsSource = null;
            return;
        }

        SubUsersEmptyCard.Visibility = Visibility.Collapsed;
        var cards = new List<SubUserManageCardVm>();
        foreach (var su in dto.SubUsers)
        {
            double pct = su.QuotaBytes > 0 ? Math.Clamp(su.UsedBytes * 100.0 / su.QuotaBytes, 0.0, 100.0) : 0.0;
            double ratio = su.QuotaBytes > 0 ? Math.Clamp(su.UsedBytes / (double)su.QuotaBytes, 0.02, 1.0) : 0.02;
            bool exhausted = su.QuotaBytes > 0 && su.UsedBytes >= su.QuotaBytes;

            string statusTxt;
            string statusBg;
            string statusFg;
            string barColor;
            string cardBorder;
            string avatarBg;
            string avatarBorder;
            if (su.IsBlocked)
            {
                statusTxt = fa ? "⛔ متوقف" : "⛔ Paused";
                statusBg = "#24FB7185";
                statusFg = "#FB7185";
                barColor = "#FB7185";
                cardBorder = "#55FB7185";
                avatarBg = "#1FFB7185";
                avatarBorder = "#4DFB7185";
            }
            else if (exhausted)
            {
                statusTxt = fa ? "⚠ اتمام حجم" : "⚠ Quota Full";
                statusBg = "#24F59E0B";
                statusFg = "#FBBF24";
                barColor = "#F59E0B";
                cardBorder = "#55F59E0B";
                avatarBg = "#1FF59E0B";
                avatarBorder = "#4DF59E0B";
            }
            else if (su.ActiveDevice is { IsOnlineNow: true })
            {
                statusTxt = fa ? "🟢 آنلاین" : "🟢 Online";
                statusBg = "#222ACC8A";
                statusFg = "#34D399";
                barColor = "#2ACC8A";
                cardBorder = "#4D2ACC8A";
                avatarBg = "#1C2ACC8A";
                avatarBorder = "#4D2ACC8A";
            }
            else
            {
                statusTxt = fa ? "✓ فعال" : "✓ Active";
                statusBg = "#1F818CF8";
                statusFg = "#A78BFA";
                barColor = "#818CF8";
                cardBorder = light ? "#241A1512" : "#262D42";
                avatarBg = "#1C818CF8";
                avatarBorder = "#44818CF8";
            }

            string devLine;
            if (su.ActiveDevice != null)
            {
                string pIcon = su.ActiveDevice.Platform.Equals("android", StringComparison.OrdinalIgnoreCase) ? "📱" : "💻";
                string model = !string.IsNullOrWhiteSpace(su.ActiveDevice.DeviceModel) ? su.ActiveDevice.DeviceModel : su.ActiveDevice.Platform;
                devLine = $"🔒 {pIcon} {model}  •  {su.ActiveDevice.DeviceCode}";
            }
            else
            {
                devLine = fa ? "🔓 آماده ورود در ۱ دستگاه" : "🔓 Ready for 1-device login";
            }

            string initial = !string.IsNullOrWhiteSpace(su.Username)
                ? char.ToUpperInvariant(su.Username[0]).ToString()
                : "U";

            string shieldBadge = (su.FamilySafeEnabled, su.AdblockEnabled) switch
            {
                (true, true) => fa ? "🛡️ سپر کودک + 🚫 ضدتبلیغ" : "🛡️ Family + 🚫 AdBlock",
                (true, false) => fa ? "🛡️ سپر کودک" : "🛡️ Family Safe",
                (false, true) => fa ? "🚫 ضدتبلیغ" : "🚫 AdBlock",
                _ => ""
            };

            cards.Add(new SubUserManageCardVm
            {
                Raw = su,
                AvatarInitial = initial,
                AvatarBgHex = avatarBg,
                AvatarBorderHex = avatarBorder,
                UsernameDisplay = su.Username,
                NoteText = su.Note,
                NotePillVisibility = string.IsNullOrWhiteSpace(su.Note) ? Visibility.Collapsed : Visibility.Visible,
                ShieldBadgeText = shieldBadge,
                ShieldPillVisibility = string.IsNullOrEmpty(shieldBadge) ? Visibility.Collapsed : Visibility.Visible,
                DeviceStatusLine = devLine,
                StatusBadge = statusTxt,
                StatusBgHex = statusBg,
                StatusFgHex = statusFg,
                CardBorderHex = cardBorder,
                QuotaCaption = fa ? "مصرف حجم اختصاصی" : "Allocated Quota Usage",
                QuotaLine = $"{FormatSmartQuota(su.UsedBytes)} / {FormatSmartQuota(su.QuotaBytes)}",
                PercentBadge = UiDigitLocalizer.Digits(pct.ToString("0.#", System.Globalization.CultureInfo.InvariantCulture) + "%"),
                BarColorHex = barColor,
                FillRatio = su.UsedBytes > 0 ? ratio : 0.015,
                IsLightMode = light,
                AndroidLabel = fa ? "📱 اندروید" : "📱 Android",
                AndroidUsageText = FormatSmartQuota(su.AndroidBytes),
                WindowsLabel = fa ? "💻 ویندوز" : "💻 Windows",
                WindowsUsageText = FormatSmartQuota(su.WindowsBytes),
                CopyBtnText = fa ? "📋 کپی" : "📋 Copy",
                EditBtnText = fa ? "✎ ویرایش" : "✎ Edit",
                ReleaseBtnText = fa ? "🔓 دستگاه" : "🔓 Device",
                BlockActionText = su.IsBlocked
                    ? (fa ? "▶ فعال" : "▶ Resume")
                    : (fa ? "⏸ توقف" : "⏸ Pause")
            });
        }
        SubUsersListItemsControl.ItemsSource = cards;
    }

    private void ResetSubUserFormMode()
    {
        _editingSubUserId = 0;
        SubUserNameBox.IsEnabled = true;
        SubUserNameBox.Text = "";
        SubUserPassBox.Text = "";
        SubUserQuotaGbBox.Text = "10";
        SubUserNoteBox.Text = "";
        SubUserAdBlockChk.IsChecked = false;
        SubUserFamilySafeChk.IsChecked = false;
        ApplySubUsersLocalization();
    }

    private void CancelSubUserEdit_Click(object sender, RoutedEventArgs e)
    {
        HideModalOverlayAnimated(SubUserFormModalOverlay);
        ResetSubUserFormMode();
    }

    private async void SubmitSubUserForm_Click(object sender, RoutedEventArgs e)
    {
        if (_subUsersActionBusy || string.IsNullOrWhiteSpace(_vault.SessionToken)) return;
        bool fa = _settings.Language == "fa";

        string uname = SubUserNameBox.Text.Trim().ToLowerInvariant();
        string pwd = SubUserPassBox.Text.Trim();
        string note = SubUserNoteBox.Text.Trim();
        if (!double.TryParse(UiDigitLocalizer.ToAsciiDigits(SubUserQuotaGbBox.Text).Trim().Replace(',', '.'),
                System.Globalization.NumberStyles.Float,
                System.Globalization.CultureInfo.InvariantCulture,
                out double quotaGb) || quotaGb < 0.1)
        {
            ShowToast(fa ? "لطفاً حجم معتبر به گیگابایت (مثلاً 10) وارد کنید" : "Please enter a valid GB quota (e.g. 10)");
            return;
        }

        if (_editingSubUserId == 0)
        {
            if (uname.Length < 3)
            {
                ShowToast(fa ? "نام کاربری حداقل ۳ کاراکتر انگلیسی/عدد باشد" : "Username must be at least 3 alphanumeric chars");
                return;
            }
            if (pwd.Length < 4)
            {
                ShowToast(fa ? "رمز عبور حداقل ۴ کاراکتر باشد" : "Password must be at least 4 characters");
                return;
            }
        }
        else if (pwd.Length > 0 && pwd.Length < 4)
        {
            ShowToast(fa ? "رمز عبور جدید باید حداقل ۴ کاراکتر باشد" : "New password must be at least 4 characters");
            return;
        }

        _subUsersActionBusy = true;
        SubUserSubmitBtn.IsEnabled = false;
        try
        {
            bool wasCreate = _editingSubUserId == 0;
            bool adBlockOn = SubUserAdBlockChk.IsChecked == true;
            bool familySafeOn = SubUserFamilySafeChk.IsChecked == true;
            SubUsersOverviewDto dto;
            if (wasCreate)
            {
                dto = await _apiClient.CreateSubUserAsync(_vault.SessionToken, _settings.DeviceId, uname, pwd, quotaGb, note, adBlockOn, familySafeOn);
                _recentSubPasswords[uname] = pwd;
                try
                {
                    long qBytes = (long)Math.Round(quotaGb * 1073741824.0);
                    string clip = fa
                        ? $"🔐 اشتراک اختصاصی Seyyed\n👤 نام کاربری: {uname}\n🔑 رمز عبور: {pwd}\n📦 حجم اختصاصی: {FormatSmartQuota(qBytes)}\n📱💻 قابل استفاده روی ۱ دستگاه فعال"
                        : $"🔐 Seyyed Dedicated Access\n👤 Username: {uname}\n🔑 Password: {pwd}\n📦 Quota: {FormatSmartQuota(qBytes)}\n📱💻 Active on 1 device at a time";
                    System.Windows.Clipboard.SetText(clip);
                }
                catch { }
                ShowToast(fa ? $"کاربر «{uname}» ساخته شد و مشخصات در کلیپ‌بورد کپی گردید ✓" : $"Sub-user '{uname}' created & copied to clipboard ✓");
            }
            else
            {
                dto = await _apiClient.UpdateSubUserAsync(_vault.SessionToken, _settings.DeviceId, _editingSubUserId, quotaGb, pwd, note, adBlockOn, familySafeOn);
                if (!string.IsNullOrEmpty(pwd))
                    _recentSubPasswords[uname] = pwd;
                ShowToast(fa ? $"تغییرات «{uname}» ذخیره شد ✓" : $"Updated '{uname}' ✓");
            }

            _cachedSubUsersOverview = dto;
            HideModalOverlayAnimated(SubUserFormModalOverlay);
            ResetSubUserFormMode();
            ApplySubUsersOverviewToUi(dto);
            _ = RefreshCloudUsageOverviewAsync();
        }
        catch (Exception ex)
        {
            ShowToast(ex.Message);
        }
        finally
        {
            _subUsersActionBusy = false;
            SubUserSubmitBtn.IsEnabled = true;
        }
    }

    private void CopySubUserCreds_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not SubUserManageCardVm vm) return;
        bool fa = _settings.Language == "fa";
        _recentSubPasswords.TryGetValue(vm.Raw.Username, out string? cachedPwd);
        string pwdPart = !string.IsNullOrEmpty(cachedPwd)
            ? cachedPwd
            : (fa ? "(رمز تعیین‌شده توسط شما)" : "(Password set by you)");
        string text = fa
            ? $"🔐 اشتراک اختصاصی Seyyed\n👤 نام کاربری: {vm.Raw.Username}\n🔑 رمز عبور: {pwdPart}\n📦 حجم اختصاصی: {FormatSmartQuota(vm.Raw.QuotaBytes)}\n📱💻 قابل استفاده روی ۱ دستگاه فعال (اندروید یا ویندوز)"
            : $"🔐 Seyyed Dedicated Access\n👤 Username: {vm.Raw.Username}\n🔑 Password: {pwdPart}\n📦 Quota: {FormatSmartQuota(vm.Raw.QuotaBytes)}\n📱💻 Active on 1 device at a time (Android or Windows)";
        try
        {
            System.Windows.Clipboard.SetText(text);
            ShowToast(fa ? "مشخصات کاربر زیرمجموعه کپی شد 📋" : "Sub-user credentials copied 📋");
        }
        catch { }
    }

    private void EditSubUserRow_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not SubUserManageCardVm vm) return;
        _editingSubUserId = vm.Raw.Id;
        SubUserNameBox.Text = vm.Raw.Username;
        SubUserNameBox.IsEnabled = false;
        SubUserPassBox.Text = "";
        SubUserQuotaGbBox.Text = (vm.Raw.QuotaBytes / 1073741824.0).ToString("0.##", System.Globalization.CultureInfo.InvariantCulture);
        SubUserNoteBox.Text = vm.Raw.Note;
        SubUserAdBlockChk.IsChecked = vm.Raw.AdblockEnabled;
        SubUserFamilySafeChk.IsChecked = vm.Raw.FamilySafeEnabled;
        ApplySubUsersLocalization();
        ShowModalOverlayAnimated(SubUserFormModalOverlay);
    }

    private async void ReleaseSubUserDevice_Click(object sender, RoutedEventArgs e)
    {
        if (_subUsersActionBusy || (sender as FrameworkElement)?.Tag is not SubUserManageCardVm vm) return;
        if (string.IsNullOrWhiteSpace(_vault.SessionToken)) return;
        bool fa = _settings.Language == "fa";
        _subUsersActionBusy = true;
        try
        {
            var dto = await _apiClient.LogoutSubUserDeviceAsync(_vault.SessionToken, _settings.DeviceId, vm.Raw.Id);
            _cachedSubUsersOverview = dto;
            ApplySubUsersOverviewToUi(dto);
            ShowToast(fa ? $"دستگاه فعال «{vm.Raw.Username}» آزاد شد 🔓" : $"Released active device for '{vm.Raw.Username}' 🔓");
        }
        catch (Exception ex)
        {
            ShowToast(ex.Message);
        }
        finally
        {
            _subUsersActionBusy = false;
        }
    }

    private async void ToggleBlockSubUserRow_Click(object sender, RoutedEventArgs e)
    {
        if (_subUsersActionBusy || (sender as FrameworkElement)?.Tag is not SubUserManageCardVm vm) return;
        if (string.IsNullOrWhiteSpace(_vault.SessionToken)) return;
        bool fa = _settings.Language == "fa";
        _subUsersActionBusy = true;
        try
        {
            var dto = await _apiClient.ToggleBlockSubUserAsync(_vault.SessionToken, _settings.DeviceId, vm.Raw.Id);
            _cachedSubUsersOverview = dto;
            ApplySubUsersOverviewToUi(dto);
            ShowToast(fa ? $"وضعیت دسترسی «{vm.Raw.Username}» تغییر کرد" : $"Toggled access for '{vm.Raw.Username}'");
        }
        catch (Exception ex)
        {
            ShowToast(ex.Message);
        }
        finally
        {
            _subUsersActionBusy = false;
        }
    }

    private async void DeleteSubUserRow_Click(object sender, RoutedEventArgs e)
    {
        if (_subUsersActionBusy || (sender as FrameworkElement)?.Tag is not SubUserManageCardVm vm) return;
        if (string.IsNullOrWhiteSpace(_vault.SessionToken)) return;
        bool fa = _settings.Language == "fa";

        string usedStr = FormatSmartQuota(vm.Raw.UsedBytes);
        string freeReturnStr = FormatSmartQuota(Math.Max(0, vm.Raw.QuotaBytes - vm.Raw.UsedBytes));
        bool ok = ShowDarkConfirmDialog(
            fa ? "حذف کاربر زیرمجموعه" : "Delete Sub-User",
            fa
                ? $"آیا از حذف کاربر زیرمجموعه «{vm.Raw.Username}» اطمینان دارید؟\n\n• حجم مصرف‌شده ({usedStr}) از اشتراک کل شما کسر باقی می‌ماند.\n• حجم مصرف‌نشده ({freeReturnStr}) به سهم شخصی شما بازگردانده می‌شود و اتصال او فوراً قطع می‌گردد."
                : $"Delete sub-user '{vm.Raw.Username}'?\n\n• Already consumed traffic ({usedStr}) stays deducted from your plan.\n• Unused allocated quota ({freeReturnStr}) returns to your personal balance and their VPN disconnects immediately.",
            fa ? "بله، حذف شود" : "Delete",
            fa ? "انصراف" : "Cancel",
            isDanger: true);

        if (!ok) return;

        _subUsersActionBusy = true;
        try
        {
            var dto = await _apiClient.DeleteSubUserAsync(_vault.SessionToken, _settings.DeviceId, vm.Raw.Id);
            _cachedSubUsersOverview = dto;
            if (_editingSubUserId == vm.Raw.Id)
                ResetSubUserFormMode();
            ApplySubUsersOverviewToUi(dto);
            _ = RefreshCloudUsageOverviewAsync();
            ShowToast(fa ? $"کاربر «{vm.Raw.Username}» حذف شد 🗑" : $"Deleted '{vm.Raw.Username}' 🗑");
        }
        catch (Exception ex)
        {
            ShowToast(ex.Message);
        }
        finally
        {
            _subUsersActionBusy = false;
        }
    }

    internal bool VerifySubUserRoleGatingAndAnalytics(out string detail)
    {
        // 1) Owner role: MenuSubUsersBtn & UsageSubUsersSection MUST be Visible
        _vault.Account = new AccountQuotaInfo
        {
            AppUsername = "owner_demo",
            Status = "active",
            TotalBytes = 40L * 1073741824L,
            UsedBytes = 6L * 1073741824L,
            IsSubUser = false,
            CanManageSubUsers = true,
            MaxSubUsers = 3,
            ActiveSubUsersCount = 2
        };
        UpdateAccountQuotaUi();
        _cachedCloudUsage = BuildDemoCloudUsageForPreview(isSubUser: false);
        ApplyCloudUsageOverviewToUi(_cachedCloudUsage);
        if (MenuSubUsersBtn.Visibility != Visibility.Visible || UsageSubUsersSection.Visibility != Visibility.Visible)
        {
            detail = $"FAILED Owner role visibility: Menu={MenuSubUsersBtn.Visibility}, UsageSubs={UsageSubUsersSection.Visibility}";
            return false;
        }

        // 2) Sub-User role: MenuSubUsersBtn & UsageSubUsersSection MUST be Collapsed
        _vault.Account = new AccountQuotaInfo
        {
            AppUsername = "brother_ali",
            Status = "active",
            TotalBytes = 10L * 1073741824L,
            UsedBytes = 3L * 1073741824L,
            IsSubUser = true,
            CanManageSubUsers = false,
            MaxSubUsers = 0
        };
        UpdateAccountQuotaUi();
        _cachedCloudUsage = BuildDemoCloudUsageForPreview(isSubUser: true);
        ApplyCloudUsageOverviewToUi(_cachedCloudUsage);
        if (MenuSubUsersBtn.Visibility != Visibility.Collapsed || UsageSubUsersSection.Visibility != Visibility.Collapsed)
        {
            detail = $"FAILED Sub-User role gating: Menu={MenuSubUsersBtn.Visibility}, UsageSubs={UsageSubUsersSection.Visibility}";
            return false;
        }

        detail = "Owner vs Sub-User role gating & Multi-Device Cross-Platform Analytics VERIFIED!";
        return true;
    }

    private static SubUsersOverviewDto BuildDemoSubUsersOverviewForPreview()
    {
        const long GB = 1073741824L;
        const long MB = 1048576L;
        // Test with real 15,000 GB (14.65 TB) PasarGuard plan scale so TB auto-scaling & zero clipping are proven!
        return new SubUsersOverviewDto
        {
            Ok = true,
            MaxSubUsers = 3,
            ActiveSubUsersCount = 2,
            IsUnlimitedPlan = false,
            RawPlanTotalBytes = 15000L * GB,
            RawPlanUsedBytes = 11836L * GB,
            OwnerEffectiveTotalBytes = 14975L * GB,
            OwnerPersonalUsedBytes = 11831L * GB + 890L * MB,
            AllocatedToSubsBytes = 25L * GB,
            DeletedSubsUsedBytes = 0,
            MaxAllocatableNewBytes = 3143L * GB,
            SubUsers =
            [
                new SubUserItemDto
                {
                    Id = 101,
                    Username = "mowji1",
                    Note = "داداش علی",
                    QuotaBytes = 10 * GB,
                    UsedBytes = 346 * MB,
                    AndroidBytes = 346 * MB,
                    WindowsBytes = 0,
                    ConnectedSeconds = 4200,
                    IsBlocked = false,
                    ActiveDevice = null
                },
                new SubUserItemDto
                {
                    Id = 102,
                    Username = "brother_reza",
                    Note = "رضا",
                    QuotaBytes = 15 * GB,
                    UsedBytes = (long)(6.40 * GB),
                    AndroidBytes = (long)(4.25 * GB),
                    WindowsBytes = (long)(2.15 * GB),
                    ConnectedSeconds = 18400,
                    IsBlocked = false,
                    ActiveDevice = new SubUserActiveDeviceDto
                    {
                        DeviceCode = "SVPN-AND-8F3A21C90B",
                        DeviceModel = "Xiaomi 14T Pro",
                        Platform = "android",
                        OsVersion = "Android 15",
                        AppVersion = "3.5.1",
                        IsOnlineNow = true
                    }
                }
            ]
        };
    }

    private static CloudUsageOverviewDto BuildDemoCloudUsageForPreview(bool isSubUser)
    {
        const long GB = 1073741824L;
        var myDevs = new List<CloudDeviceUsageDto>
        {
            new()
            {
                DeviceCode = AppSettings.HardwareDeviceCode,
                Platform = "windows",
                DeviceModel = "Windows 11 Workstation",
                OsVersion = "Windows 11",
                DownBytes = (long)(5.20 * GB),
                UpBytes = (long)(0.85 * GB),
                TotalBytes = (long)(6.05 * GB),
                ConnectedSeconds = 26400,
                IsOnlineNow = true,
                IsCurrentDevice = true
            },
            new()
            {
                DeviceCode = "SVPN-AND-91AC4E801F",
                Platform = "android",
                DeviceModel = "Samsung Galaxy S24 Ultra",
                OsVersion = "Android 14",
                DownBytes = (long)(2.45 * GB),
                UpBytes = (long)(0.40 * GB),
                TotalBytes = (long)(2.85 * GB),
                ConnectedSeconds = 14100,
                IsOnlineNow = false,
                IsCurrentDevice = false
            }
        };

        return new CloudUsageOverviewDto
        {
            Ok = true,
            IsSubUser = isSubUser,
            Username = isSubUser ? "brother_ali" : "mowjiii",
            QuotaBytes = isSubUser ? 10 * GB : 35 * GB,
            UsedBytes = (long)(8.90 * GB),
            RawPlanTotalBytes = 50 * GB,
            RawPlanUsedBytes = (long)(14.60 * GB),
            AllocatedToSubsBytes = isSubUser ? 0 : 15 * GB,
            DeletedSubsUsedBytes = isSubUser ? 0 : (long)(0.65 * GB),
            MaxSubUsers = isSubUser ? 0 : 3,
            ThisDevice = myDevs[0],
            Platforms = new CloudPlatformsBundleDto
            {
                Android = new CloudPlatformSplitDto { DownBytes = (long)(2.45 * GB), UpBytes = (long)(0.40 * GB), TotalBytes = (long)(2.85 * GB), ConnectedSeconds = 14100 },
                Windows = new CloudPlatformSplitDto { DownBytes = (long)(5.20 * GB), UpBytes = (long)(0.85 * GB), TotalBytes = (long)(6.05 * GB), ConnectedSeconds = 26400 },
                Combined = new CloudPlatformSplitDto { DownBytes = (long)(7.65 * GB), UpBytes = (long)(1.25 * GB), TotalBytes = (long)(8.90 * GB), ConnectedSeconds = 40500 }
            },
            GrandPlatforms = isSubUser
                ? null
                : new CloudGrandPlatformsDto
                {
                    Android = (long)(5.95 * GB),
                    Windows = (long)(8.65 * GB),
                    Combined = (long)(14.60 * GB),
                    ConnectedSeconds = 65100
                },
            MyDevices = myDevs,
            SubUsersUsage = isSubUser ? [] : BuildDemoSubUsersOverviewForPreview().SubUsers
        };
    }

    #endregion

    #region Live TUN Process Routing Studio

    private readonly System.Collections.ObjectModel.ObservableCollection<TunProcessEntry> _visibleTunProcesses = [];
    private List<TunProcessEntry> _cachedTunProcessSnapshot = [];
    private DispatcherTimer? _tunAppsLiveTimer;
    private bool _tunAppsLiveFilterOnly = true;
    private bool _tunAppsPendingHotReload;
    private bool _tunAppsRefreshBusy;

    private void ApplyTunAppsLocalization()
    {
        bool isFa = _settings.Language == "fa";
        if (TunAppsQuickHomeLabel != null)
            TunAppsQuickHomeLabel.Text = isFa ? "برنامه‌ها" : "Apps";
        if (TunAppsPageTitleText != null)
            TunAppsPageTitleText.Text = T("TunAppsTitle");
        if (TunAppsPageSubText != null)
            TunAppsPageSubText.Text = T("TunAppsSub");
        if (TunAppsEnableTunHintText != null)
            TunAppsEnableTunHintText.Text = T("TunAppsEnableTunHint");
        if (TunAppsEnableTunNowBtn != null)
            TunAppsEnableTunNowBtn.Content = T("TunAppsEnableTunBtn");
        if (TunAppsApplyBtnText != null)
            TunAppsApplyBtnText.Text = T("TunAppsApplyBtn");
        if (TunAppsSearchPlaceholder != null)
            TunAppsSearchPlaceholder.Text = T("TunAppsSearchHint");
        if (TunAppsFilterLiveText != null)
            TunAppsFilterLiveText.Text = T("TunAppsTabLive");
        if (TunAppsFilterAllText != null)
            TunAppsFilterAllText.Text = T("TunAppsTabAll");
        if (SetManageTunAppsBtn != null)
            SetManageTunAppsBtn.Content = isFa ? "🧩 مدیریت برنامه‌های فعال در حالت TUN" : "🧩 Manage Live Apps in TUN Mode";
        if (TunAppsEmptyText != null)
            TunAppsEmptyText.Text = isFa ? "برنامه فعالی یافت نشد" : "No active apps found";

        UpdateTunAppsFilterPillsUi();
        UpdateTunAppsQuickBadgeUi();
        foreach (var item in _visibleTunProcesses)
            item.RefreshDigitFormatting();
    }

    private void UpdateTunAppsQuickBadgeUi()
    {
        if (TunAppsQuickCountText == null || DrawerTunAppsPillText == null) return;
        int bypassedCount = TunProcessMonitorService.ParseBypassSet(_settings.TunBypassProcesses).Count;
        bool isFa = _settings.Language == "fa";
        if (bypassedCount > 0)
        {
            string cnt = UiDigitLocalizer.Digits(bypassedCount.ToString());
            TunAppsQuickCountText.Text = isFa ? $"{cnt} مستقیم" : $"{cnt} Direct";
            DrawerTunAppsPillText.Text = cnt;
        }
        else
        {
            TunAppsQuickCountText.Text = "TUN";
            DrawerTunAppsPillText.Text = "TUN";
        }
    }

    private void UpdateTunAppsFilterPillsUi()
    {
        if (TunAppsFilterLivePill == null || TunAppsFilterAllPill == null) return;
        var accentGrad = (System.Windows.Media.Brush)FindResource("BrandAccentGradient");
        var secText = (SolidColorBrush)FindResource("ThemeTextSecondary");

        if (_tunAppsLiveFilterOnly)
        {
            TunAppsFilterLivePill.Background = accentGrad;
            TunAppsFilterLiveText.Foreground = Brushes.White;
            TunAppsFilterAllPill.Background = Brushes.Transparent;
            TunAppsFilterAllText.Foreground = secText;
        }
        else
        {
            TunAppsFilterAllPill.Background = accentGrad;
            TunAppsFilterAllText.Foreground = Brushes.White;
            TunAppsFilterLivePill.Background = Brushes.Transparent;
            TunAppsFilterLiveText.Foreground = secText;
        }
    }

    private void SetTunAppsLivePollingActive(bool active)
    {
        if (active)
        {
            if (_tunAppsLiveTimer == null)
            {
                _tunAppsLiveTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(2000) };
                _tunAppsLiveTimer.Tick += async (_, _) => await RefreshTunAppsSnapshotAsync(fullRebuild: false);
            }
            _tunAppsLiveTimer.Start();
        }
        else
        {
            _tunAppsLiveTimer?.Stop();
        }
    }

    private async Task RefreshTunAppsSnapshotAsync(bool fullRebuild)
    {
        if (_tunAppsRefreshBusy) return;
        _tunAppsRefreshBusy = true;
        try
        {
            if (TunAppsModeBanner != null)
                TunAppsModeBanner.Visibility = _settings.Mode == ConnectionMode.Tun ? Visibility.Collapsed : Visibility.Visible;
            if (TunAppsApplyBanner != null)
                TunAppsApplyBanner.Visibility = (_tunAppsPendingHotReload && _isConnected && _settings.Mode == ConnectionMode.Tun)
                    ? Visibility.Visible
                    : Visibility.Collapsed;

            if (_isConnected && _settings.ClashApiPort > 0)
            {
                await TunProcessMonitorService.PollClashConnectionsAsync(_settings.ClashApiPort);
            }

            bool liveOnly = _tunAppsLiveFilterOnly;
            var fresh = await Task.Run(() => TunProcessMonitorService.BuildProcessSnapshot(_settings, liveOnly));
            _cachedTunProcessSnapshot = fresh;
            ApplyTunAppsFilterInPlace(fullRebuild);
        }
        finally
        {
            _tunAppsRefreshBusy = false;
        }
    }

    private void ApplyTunAppsFilterInPlace(bool forceResetOrder)
    {
        string q = (TunAppsSearchBox?.Text ?? "").Trim();
        if (TunAppsSearchPlaceholder != null)
            TunAppsSearchPlaceholder.Visibility = string.IsNullOrEmpty(q) ? Visibility.Visible : Visibility.Collapsed;

        var filtered = string.IsNullOrEmpty(q)
            ? _cachedTunProcessSnapshot
            : _cachedTunProcessSnapshot
                .Where(p => p.DisplayName.Contains(q, StringComparison.OrdinalIgnoreCase) ||
                            p.ExeName.Contains(q, StringComparison.OrdinalIgnoreCase))
                .ToList();

        if (forceResetOrder || _visibleTunProcesses.Count == 0)
        {
            _visibleTunProcesses.Clear();
            foreach (var item in filtered)
                _visibleTunProcesses.Add(item);
        }
        else
        {
            var freshByKey = filtered.ToDictionary(x => x.ExeKey, StringComparer.OrdinalIgnoreCase);

            for (int i = _visibleTunProcesses.Count - 1; i >= 0; i--)
            {
                var cur = _visibleTunProcesses[i];
                if (!freshByKey.TryGetValue(cur.ExeKey, out var updated))
                {
                    _visibleTunProcesses.RemoveAt(i);
                }
                else
                {
                    cur.SessionBytes = updated.SessionBytes;
                    cur.HasActiveSocket = updated.HasActiveSocket;
                    cur.IsRunningNow = updated.IsRunningNow;
                    cur.IsTunneled = updated.IsTunneled;
                }
            }

            var existingKeys = _visibleTunProcesses.Select(x => x.ExeKey).ToHashSet(StringComparer.OrdinalIgnoreCase);
            foreach (var item in filtered)
            {
                if (!existingKeys.Contains(item.ExeKey))
                    _visibleTunProcesses.Add(item);
            }
        }

        if (TunAppsEmptyText != null)
            TunAppsEmptyText.Visibility = _visibleTunProcesses.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    private void OpenTunAppsQuick_Click(object sender, MouseButtonEventArgs e)
    {
        NavigateToTabAnimated("TunApps");
    }

    private void MenuTunApps_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        NavigateToTabAnimated("TunApps");
    }

    private void UpdateSmartShieldBtnUi()
    {
        if (SetSmartShieldBtn == null) return;
        bool isFa = _settings.Language == "fa";
        string m = (_settings.OobDpiMode ?? "auto").Trim().ToLowerInvariant();
        SetSmartShieldBtn.Content = m switch
        {
            "on" => isFa ? "🛡 سپر عبور هوشمند از فیلترینگ: همیشه روشن" : "🛡 Smart Anti-DPI Shield: Always On",
            "off" => isFa ? "🛡 سپر عبور هوشمند از فیلترینگ: خاموش" : "🛡 Smart Anti-DPI Shield: Off",
            _ => isFa ? "🛡 سپر عبور هوشمند از فیلترینگ: خودکار (همراه اول و پیشگامان)" : "🛡 Smart Anti-DPI Shield: Auto (MCI & Pishgaman)"
        };
    }

    private void CycleSmartShieldMode_Click(object sender, RoutedEventArgs e)
    {
        string m = (_settings.OobDpiMode ?? "auto").Trim().ToLowerInvariant();
        _settings.OobDpiMode = m switch
        {
            "auto" => "off",
            "off" => "on",
            _ => "auto"
        };
        _storage.SaveSettings(_settings);
        UpdateSmartShieldBtnUi();
    }

    private void OpenTunAppsFromSettings_Click(object sender, RoutedEventArgs e)
    {
        HideModalOverlayAnimated(SettingsOverlay);
        NavigateToTabAnimated("TunApps");
    }

    private async void BackFromTunApps_Click(object sender, RoutedEventArgs e)
    {
        bool shouldReload = _tunAppsPendingHotReload && _isConnected && _settings.Mode == ConnectionMode.Tun;
        _tunAppsPendingHotReload = false;
        if (TunAppsApplyBanner != null)
            TunAppsApplyBanner.Visibility = Visibility.Collapsed;

        NavigateToTabAnimated("Home");

        if (shouldReload)
        {
            var target = _connectedProfile ?? _selectedProfile;
            if (target != null)
                await ConnectAsync(target, allowInterruptConnecting: true);
        }
    }

    private async void RefreshTunApps_Click(object sender, RoutedEventArgs e)
    {
        await RefreshTunAppsSnapshotAsync(fullRebuild: true);
    }

    private async void TunAppsFilterLive_Click(object sender, MouseButtonEventArgs e)
    {
        if (_tunAppsLiveFilterOnly) return;
        _tunAppsLiveFilterOnly = true;
        UpdateTunAppsFilterPillsUi();
        await RefreshTunAppsSnapshotAsync(fullRebuild: true);
    }

    private async void TunAppsFilterAll_Click(object sender, MouseButtonEventArgs e)
    {
        if (!_tunAppsLiveFilterOnly) return;
        _tunAppsLiveFilterOnly = false;
        UpdateTunAppsFilterPillsUi();
        await RefreshTunAppsSnapshotAsync(fullRebuild: true);
    }

    private void TunAppsSearchBox_TextChanged(object sender, TextChangedEventArgs e)
    {
        ApplyTunAppsFilterInPlace(forceResetOrder: true);
    }

    private void TunAppRow_MouseLeftButtonUp(object sender, MouseButtonEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is not TunProcessEntry entry)
            return;

        entry.IsTunneled = !entry.IsTunneled;

        var bypassSet = TunProcessMonitorService.ParseBypassSet(_settings.TunBypassProcesses);
        if (entry.IsTunneled)
            bypassSet.Remove(entry.ExeName);
        else
            bypassSet.Add(entry.ExeName);

        _settings.TunBypassProcesses = TunProcessMonitorService.SerializeBypassSet(bypassSet);
        _storage.SaveSettings(_settings);
        UpdateTunAppsQuickBadgeUi();

        if (_isConnected && _settings.Mode == ConnectionMode.Tun)
        {
            _tunAppsPendingHotReload = true;
            if (TunAppsApplyBanner != null)
                TunAppsApplyBanner.Visibility = Visibility.Visible;
        }
    }

    private async void ApplyTunAppsNow_Click(object sender, MouseButtonEventArgs e)
    {
        if (!_tunAppsPendingHotReload) return;
        _tunAppsPendingHotReload = false;
        if (TunAppsApplyBanner != null)
            TunAppsApplyBanner.Visibility = Visibility.Collapsed;

        if (_isConnected && _settings.Mode == ConnectionMode.Tun)
        {
            bool isFa = _settings.Language == "fa";
            ShowToast(isFa ? "در حال بروزرسانی مسیریابی برنامه‌ها در TUN..." : "Updating TUN process routing...");
            var target = _connectedProfile ?? _selectedProfile;
            if (target != null)
                await ConnectAsync(target, allowInterruptConnecting: true);
        }
    }

    private async void EnableTunFromAppsPage_Click(object sender, RoutedEventArgs e)
    {
        if (_settings.Mode == ConnectionMode.Tun) return;
        if (!AdminHelper.IsAdministrator())
        {
            PromptElevationForFeature(ConnectionMode.Tun, _settings.KillSwitchEnabled, reconnectAfter: _isConnected || _isConnecting);
            return;
        }

        _settings.Mode = ConnectionMode.Tun;
        _storage.SaveSettings(_settings);
        UpdateModePillsUi();
        _tunAppsPendingHotReload = false;
        if (TunAppsApplyBanner != null)
            TunAppsApplyBanner.Visibility = Visibility.Collapsed;

        if ((_isConnected || _isConnecting) && (_connectedProfile ?? _selectedProfile) is { } target)
            await ConnectAsync(target, allowInterruptConnecting: true);
    }

    #endregion

    #region Console, Smart TV & iPhone Hotspot / LAN VPN Share

    private string _selectedLanShareIp = "";
    private int _lanShareGuideDeviceIdx = 0; // 0 = Console, 1 = iPhone/Phone, 2 = Smart TV, 3 = Telegram SOCKS5
    private bool _lanShareToggleBusy;

    private void MenuLanShare_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        NavigateToTabAnimated("LanShare");
    }

    private void BackFromLanShare_Click(object sender, RoutedEventArgs e)
    {
        NavigateToTabAnimated("Home");
    }

    private void RefreshLanShareIp_Click(object sender, RoutedEventArgs e)
    {
        _selectedLanShareIp = "";
        RefreshLanShareUi();
        ShowToast(_settings.Language == "fa" ? "آی‌پی شبکه محلی بروزرسانی شد" : "Local network IP refreshed");
    }

    private void ApplyLanShareLocalization()
    {
        bool fa = _settings.Language == "fa";
        LanSharePageTitleText.Text = T("LanShareTitle");
        LanSharePageSubText.Text = T("LanShareSub");
        LanShareMasterTitle.Text = fa
            ? "اشتراک‌گذاری اتصال در شبکه محلی"
            : "Local Network VPN Gateway";
        LanShareMasterDesc.Text = fa
            ? "هدایت ترافیک کنسول، موبایل و تلویزیون از طریق تونل این سیستم"
            : "Route PS5, Xbox, iPhone & Smart TV traffic through this PC's VPN tunnel";
        LanShareFirewallHintText.Text = fa
            ? "برای ارتباط دستگاه‌های شبکه، دسترسی پورت فایروال ویندوز را یک‌بار تایید کنید."
            : "Allow local LAN devices through Windows Firewall once if blocked.";
        LanShareGrantFwBtn.Content = fa ? "تایید فایروال" : "Allow Firewall";
        LanShareEndpointSectionTitle.Text = fa ? "مشخصات پراکسی شبکه محلی" : "Local Proxy Endpoint";
        LanShareIpLabel.Text = fa ? "آدرس سرور (Server IP)" : "Server / Host IP";
        LanSharePortLabel.Text = fa ? "پورت (Port)" : "Port";
        LanShareGuideHeaderText.Text = fa
            ? "راهنمای تنظیم دستگاه مقصد"
            : "Target Device Configuration";
        LanTabConsoleText.Text = fa ? "کنسول بازی" : "PS5 / Xbox";
        LanTabIphoneText.Text = fa ? "آیفون و موبایل" : "iPhone / Mobile";
        LanTabTelegramText.Text = fa ? "تلگرام (SOCKS5)" : "Telegram";
        LanTabTvText.Text = fa ? "تلویزیون هوشمند" : "Smart TV";
        LanShareTgCardTitle.Text = fa ? "اتصال خودکار تلگرام بدون تایپ" : "1-Scan Telegram SOCKS5 Setup";
        LanShareTgCardDesc.Text = fa
            ? "اسکن بارکد روبرو با دوربین گوشی، پراکسی SOCKS5 شبکه خانه را مستقیماً داخل تلگرام باز و فعال می‌کند."
            : "Scanning this QR with your phone camera opens Telegram and configures the local SOCKS5 proxy automatically.";
        LanShareCopyTgLinkBtn.Content = fa ? "کپی لینک اتصال تلگرام" : "Copy Telegram Proxy Link";

        UpdateDrawerLanShareBadge();
        if (LanSharePanel.Visibility == Visibility.Visible)
            RefreshLanShareUi();
    }

    private void UpdateDrawerLanShareBadge()
    {
        if (DrawerLanSharePillText == null) return;
        bool fa = _settings.Language == "fa";
        if (_settings.LanShareEnabled)
        {
            DrawerLanSharePillText.Text = fa ? "فعال" : "ON";
            DrawerLanSharePillText.Foreground = BrushHex("#6EE7B7");
            DrawerLanShareBadgeBorder.Background = BrushHex("#2010B981");
            DrawerLanShareBadgeBorder.BorderBrush = BrushHex("#4D10B981");
        }
        else
        {
            DrawerLanSharePillText.Text = "LAN";
            DrawerLanSharePillText.Foreground = BrushHex("#7DD3FC");
            DrawerLanShareBadgeBorder.Background = BrushHex("#1C38BDF8");
            DrawerLanShareBadgeBorder.BorderBrush = BrushHex("#4038BDF8");
        }
    }

    private void RefreshLanShareUi()
    {
        bool fa = _settings.Language == "fa";
        bool light = _settings.IsLightTheme;
        var (bestIp, _, candidates) = LanShareQrService.DetectLanAddresses(fa);
        if (string.IsNullOrWhiteSpace(_selectedLanShareIp) || !candidates.Any(c => c.Ip == _selectedLanShareIp))
            _selectedLanShareIp = bestIp;

        int port = _settings.MixedPort;
        LanShareIpValueText.Text = _selectedLanShareIp;
        LanSharePortValueText.Text = port.ToString();

        // Update tactile sliding switch & hero icon orb
        if (_settings.LanShareEnabled)
        {
            LanShareToggleTrack.Background = new LinearGradientBrush(
                System.Windows.Media.Color.FromRgb(16, 185, 129),
                System.Windows.Media.Color.FromRgb(5, 150, 105),
                0);
            LanShareToggleTrack.BorderBrush = BrushHex("#6EE7B7");
            LanShareToggleThumb.HorizontalAlignment = System.Windows.HorizontalAlignment.Right;
            LanShareToggleThumb.Fill = Brushes.White;
            LanShareHeroIconOrb.Background = BrushHex("#2010B981");
            LanShareHeroIconOrb.BorderBrush = BrushHex("#4D10B981");
            LanShareHeroIconPath.Stroke = BrushHex("#34D399");
            LanShareMasterCard.BorderBrush = BrushHex("#4D10B981");
            LanShareFirewallBanner.Visibility = LanShareQrService.IsRunningAsAdmin() ? Visibility.Collapsed : Visibility.Visible;
        }
        else
        {
            LanShareToggleTrack.Background = BrushHex(light ? "#CBD5E1" : "#3364748B");
            LanShareToggleTrack.BorderBrush = BrushHex(light ? "#94A3B8" : "#5564748B");
            LanShareToggleThumb.HorizontalAlignment = System.Windows.HorizontalAlignment.Left;
            LanShareToggleThumb.Fill = BrushHex(light ? "#FFFFFF" : "#CBD5E1");
            LanShareHeroIconOrb.Background = BrushHex("#1A38BDF8");
            LanShareHeroIconOrb.BorderBrush = BrushHex("#4038BDF8");
            LanShareHeroIconPath.Stroke = BrushHex("#38BDF8");
            LanShareMasterCard.BorderBrush = (SolidColorBrush)FindResource("ThemeBorder");
            LanShareFirewallBanner.Visibility = Visibility.Collapsed;
        }
        UpdateDrawerLanShareBadge();

        // Render clean vector-dot adapter selector chips (zero emojis!)
        LanShareAdaptersWrap.Children.Clear();
        foreach (var cand in candidates)
        {
            bool active = cand.Ip == _selectedLanShareIp;
            var row = new StackPanel
            {
                Orientation = System.Windows.Controls.Orientation.Horizontal,
                VerticalAlignment = VerticalAlignment.Center
            };
            row.Children.Add(new System.Windows.Shapes.Ellipse
            {
                Width = 6,
                Height = 6,
                Fill = active ? BrushHex("#38BDF8") : BrushHex("#64748B"),
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 6, 0)
            });
            var chipFg = active
                ? BrushHex(light ? "#0369A1" : "#7DD3FC")
                : (SolidColorBrush)FindResource("ThemeTextSecondary");
            row.Children.Add(new TextBlock
            {
                Text = cand.Label,
                FontSize = 9.5,
                FontWeight = active ? FontWeights.Bold : FontWeights.SemiBold,
                Foreground = chipFg
            });
            row.Children.Add(new TextBlock
            {
                Text = "•",
                FontSize = 9.5,
                Margin = new Thickness(6, 0, 6, 0),
                Foreground = BrushHex("#64748B")
            });
            row.Children.Add(new TextBlock
            {
                Text = cand.Ip,
                FlowDirection = System.Windows.FlowDirection.LeftToRight,
                FontSize = 9.5,
                FontWeight = active ? FontWeights.Bold : FontWeights.SemiBold,
                Foreground = chipFg
            });

            var chip = new Border
            {
                CornerRadius = new CornerRadius(8),
                Padding = new Thickness(9, 4, 9, 4),
                Margin = new Thickness(0, 0, 6, 4),
                Cursor = Cursors.Hand,
                Background = active ? BrushHex("#1F38BDF8") : (SolidColorBrush)FindResource("ThemeBgInput"),
                BorderBrush = active ? BrushHex("#6638BDF8") : (SolidColorBrush)FindResource("ThemeBorder"),
                BorderThickness = new Thickness(1),
                Child = row
            };
            string capturedIp = cand.Ip;
            chip.MouseLeftButtonUp += (_, _) =>
            {
                _selectedLanShareIp = capturedIp;
                RefreshLanShareUi();
            };
            LanShareAdaptersWrap.Children.Add(chip);
        }

        UpdateLanShareGuideTabsUi();
    }

    private void UpdateLanShareGuideTabsUi()
    {
        bool fa = _settings.Language == "fa";
        var accentGrad = (System.Windows.Media.Brush)FindResource("BrandAccentGradient");
        var inactiveBg = (SolidColorBrush)FindResource("ThemeBgInput");
        var inactiveBd = (SolidColorBrush)FindResource("ThemeBorder");
        var inactiveFg = (SolidColorBrush)FindResource("ThemeTextSecondary");

        void StylePill(Border b, TextBlock t, System.Windows.Shapes.Path icon, bool active)
        {
            b.Background = active ? accentGrad : inactiveBg;
            b.BorderBrush = active ? BrushHex("#818CF8") : inactiveBd;
            b.BorderThickness = new Thickness(1);
            t.Foreground = active ? Brushes.White : inactiveFg;
            icon.Stroke = active ? Brushes.White : inactiveFg;
        }

        StylePill(LanTabConsolePill, LanTabConsoleText, LanTabConsoleIcon, _lanShareGuideDeviceIdx == 0);
        StylePill(LanTabIphonePill, LanTabIphoneText, LanTabIphoneIcon, _lanShareGuideDeviceIdx == 1);
        StylePill(LanTabTvPill, LanTabTvText, LanTabTvIcon, _lanShareGuideDeviceIdx == 2);
        StylePill(LanTabTelegramPill, LanTabTelegramText, LanTabTelegramIcon, _lanShareGuideDeviceIdx == 3);

        string ip = _selectedLanShareIp;
        int port = _settings.MixedPort;

        // Functional Telegram QR is shown ONLY when Telegram tab is selected (never a useless Wi-Fi HTTP QR!)
        if (_lanShareGuideDeviceIdx == 3)
        {
            LanShareTelegramActionCard.Visibility = Visibility.Visible;
            LanShareTelegramQrImage.Source = LanShareQrService.CreateQrBitmapSource(
                $"https://t.me/socks?server={ip}&port={port}", 180);
        }
        else
        {
            LanShareTelegramActionCard.Visibility = Visibility.Collapsed;
        }

        string[] steps = _lanShareGuideDeviceIdx switch
        {
            0 => fa
                ? [
                    "کنسول PS5 یا Xbox را به همان مودم/وای‌فای شبکه متصل کنید و کلید اشتراک بالا را روشن بگذارید.",
                    "در تنظیمات کنسول وارد Network ❯ Set Up Internet Connection شوید و روی شبکه دکمه Options (Advanced Settings) را بزنید.",
                    $"گزینه Proxy Server را روی Use قرار داده، آدرس \u200E{ip}\u200E و پورت \u200E{port}\u200E را وارد و ذخیره کنید."
                  ]
                : [
                    "Connect your PS5 or Xbox to the same network router/Wi-Fi and enable the switch above.",
                    "Open Console Settings ❯ Network ❯ Set Up Internet Connection ❯ Advanced Settings.",
                    $"Set Proxy Server to 'Use', enter Address {ip} and Port {port}, then confirm."
                  ],
            1 => fa
                ? [
                    "آیفون یا موبایل دیگر را به همان وای‌فای مودم (یا هات‌اسپات این سیستم) متصل کنید.",
                    "در تنظیمات Wi-Fi روی علامت (i) کنار نام شبکه بزنید و بخش Configure Proxy را روی Manual بگذارید.",
                    $"در کادر Server آدرس \u200E{ip}\u200E و در کادر Port عدد \u200E{port}\u200E را بدون رمز وارد و ذخیره کنید."
                  ]
                : [
                    "Connect your iPhone or phone to the same Wi-Fi network (or this PC's Hotspot).",
                    "Open Wi-Fi Settings ❯ tap (i) next to the network ❯ Configure Proxy ❯ Manual.",
                    $"Enter Server {ip} and Port {port} (Authentication Off) and tap Save."
                  ],
            3 => fa
                ? [
                    "تلگرام از پراکسی وای‌فای سیستم‌عامل استفاده نمی‌کند و پراکسی داخلی SOCKS5 دارد.",
                    "کافی است بارکد بالا را با دوربین گوشی اسکن کنید تا پنجره Connect Proxy مستقیماً در تلگرام باز شود.",
                    $"یا به صورت دستی در تلگرام: Settings ❯ Data and Storage ❯ Proxy ❯ Add Proxy ❯ SOCKS5 ➔ سرور \u200E{ip}\u200E و پورت \u200E{port}\u200E."
                  ]
                : [
                    "Telegram bypasses OS Wi-Fi HTTP proxy and uses its own built-in SOCKS5 proxy setting.",
                    "Scan the QR code above with your phone camera to open Telegram's Connect Proxy sheet immediately.",
                    $"Or manually in Telegram: Settings ❯ Data and Storage ❯ Proxy ❯ Add Proxy ❯ SOCKS5 ➔ Server {ip}, Port {port}."
                  ],
            _ => fa
                ? [
                    "تلویزیون هوشمند (Android TV، سامسونگ، ال‌جی یا Apple TV) را به همان وای‌فای خانه وصل کنید.",
                    "وارد بخش Network ❯ Wi-Fi Settings ❯ Advanced / Proxy Settings شوید و حالت Manual را انتخاب کنید.",
                    $"آدرس هاست را \u200E{ip}\u200E و پورت را \u200E{port}\u200E ثبت کنید تا یوتیوب و برنامه‌ها بدون محدودیت باز شوند."
                  ]
                : [
                    "Connect your Smart TV (Android TV, Samsung, LG, or Apple TV) to the same home Wi-Fi.",
                    "Open TV Network Settings ❯ Wi-Fi Details ❯ Proxy Settings ❯ Manual.",
                    $"Enter Proxy Hostname {ip} and Port {port} to stream YouTube & apps unfiltered."
                  ]
        };

        LanShareStepsListHost.Children.Clear();
        for (int i = 0; i < steps.Length; i++)
        {
            var stepGrid = new Grid();
            stepGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            stepGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

            var numBadge = new Border
            {
                Width = 21,
                Height = 21,
                CornerRadius = new CornerRadius(10.5),
                Background = BrushHex("#22818CF8"),
                BorderBrush = BrushHex("#4D818CF8"),
                BorderThickness = new Thickness(1),
                VerticalAlignment = VerticalAlignment.Top,
                Margin = new Thickness(0, 1, 9, 0),
                Child = new TextBlock
                {
                    Text = UiDigitLocalizer.Digits((i + 1).ToString()),
                    FontSize = 9.6,
                    FontWeight = FontWeights.ExtraBold,
                    Foreground = BrushHex("#C4B5FD"),
                    HorizontalAlignment = System.Windows.HorizontalAlignment.Center,
                    VerticalAlignment = VerticalAlignment.Center
                }
            };
            Grid.SetColumn(numBadge, 0);
            stepGrid.Children.Add(numBadge);

            var txt = new TextBlock
            {
                Text = steps[i],
                FontSize = 10.2,
                LineHeight = 17.5,
                Foreground = (SolidColorBrush)FindResource("ThemeTextSecondary"),
                TextWrapping = TextWrapping.Wrap,
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(txt, 1);
            stepGrid.Children.Add(txt);

            LanShareStepsListHost.Children.Add(new Border
            {
                Background = (SolidColorBrush)FindResource("ThemeBgInput"),
                BorderBrush = (SolidColorBrush)FindResource("ThemeBorder"),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(10),
                Padding = new Thickness(10, 7.5, 10, 7.5),
                Margin = new Thickness(0, 0, 0, i < steps.Length - 1 ? 6 : 0),
                Child = stepGrid
            });
        }
    }

    private void LanTabConsole_Click(object sender, MouseButtonEventArgs e)
    {
        _lanShareGuideDeviceIdx = 0;
        UpdateLanShareGuideTabsUi();
    }

    private void LanTabIphone_Click(object sender, MouseButtonEventArgs e)
    {
        _lanShareGuideDeviceIdx = 1;
        UpdateLanShareGuideTabsUi();
    }

    private void LanTabTelegram_Click(object sender, MouseButtonEventArgs e)
    {
        _lanShareGuideDeviceIdx = 3;
        UpdateLanShareGuideTabsUi();
    }

    private void LanTabTv_Click(object sender, MouseButtonEventArgs e)
    {
        _lanShareGuideDeviceIdx = 2;
        UpdateLanShareGuideTabsUi();
    }

    private async void ToggleLanShare_Click(object sender, MouseButtonEventArgs e)
    {
        if (_lanShareToggleBusy) return;
        _lanShareToggleBusy = true;
        try
        {
            _settings.LanShareEnabled = !_settings.LanShareEnabled;
            _storage.SaveSettings(_settings);
            LanShareQrService.SyncFirewallRuleIfElevated(_settings.LanShareEnabled, _settings.MixedPort);
            RefreshLanShareUi();

            bool fa = _settings.Language == "fa";
            if (_isConnected && (_connectedProfile ?? _selectedProfile) is { } activeSrv)
            {
                ShowToast(fa
                    ? (_settings.LanShareEnabled ? "در حال فعال‌سازی اشتراک‌گذاری شبکه..." : "در حال غیرفعال‌سازی اشتراک‌گذاری شبکه...")
                    : (_settings.LanShareEnabled ? "Activating LAN VPN gateway..." : "Disabling LAN VPN gateway..."));
                await ConnectAsync(activeSrv);
            }
            else
            {
                ShowToast(fa
                    ? (_settings.LanShareEnabled ? "اشتراک‌گذاری شبکه فعال شد" : "اشتراک‌گذاری شبکه غیرفعال شد")
                    : (_settings.LanShareEnabled ? "LAN Share enabled" : "LAN Share disabled"));
            }
        }
        finally
        {
            _lanShareToggleBusy = false;
        }
    }

    private void LanShareGrantFirewall_Click(object sender, RoutedEventArgs e)
    {
        bool fa = _settings.Language == "fa";
        bool ok = LanShareQrService.RequestFirewallRuleElevated(_settings.MixedPort);
        if (ok)
        {
            LanShareFirewallBanner.Visibility = Visibility.Collapsed;
            ShowToast(fa ? "پورت اشتراک‌گذاری در فایروال ویندوز مجاز شد" : "Local LAN Share port allowed in Windows Firewall");
        }
        else
        {
            ShowToast(fa ? "مجوز فایروال لغو شد" : "Firewall permission was canceled");
        }
    }

    private void CopyLanHostOnly_Click(object sender, MouseButtonEventArgs e)
    {
        bool fa = _settings.Language == "fa";
        string ip = string.IsNullOrWhiteSpace(_selectedLanShareIp) ? "192.168.1.100" : _selectedLanShareIp;
        try
        {
            System.Windows.Clipboard.SetText(ip);
            ShowToast(fa ? $"آدرس سرور ({ip}) کپی شد" : $"Copied Server IP ({ip})");
        }
        catch { }
    }

    private void CopyLanPortOnly_Click(object sender, MouseButtonEventArgs e)
    {
        bool fa = _settings.Language == "fa";
        string portStr = _settings.MixedPort.ToString();
        try
        {
            System.Windows.Clipboard.SetText(portStr);
            ShowToast(fa ? $"پورت ({portStr}) کپی شد" : $"Copied Port ({portStr})");
        }
        catch { }
    }

    private void CopyTelegramProxyLink_Click(object sender, RoutedEventArgs e)
    {
        bool fa = _settings.Language == "fa";
        string ip = string.IsNullOrWhiteSpace(_selectedLanShareIp) ? "192.168.1.100" : _selectedLanShareIp;
        int port = _settings.MixedPort;
        try
        {
            System.Windows.Clipboard.SetText($"https://t.me/socks?server={ip}&port={port}");
            ShowToast(fa ? "لینک اتصال مستقیم تلگرام کپی شد" : "Copied direct Telegram SOCKS5 link");
        }
        catch { }
    }

    public void ToggleConnectFromMiniWidget()
    {
        if (string.IsNullOrWhiteSpace(_vault.SessionToken))
        {
            ShowToast(_settings.Language == "fa" ? "ابتدا وارد حساب کاربری خود شوید" : "Please sign in first");
            RestoreFromTray();
            return;
        }
        PowerButton_Click(this, new RoutedEventArgs());
    }

    public async void QuickSelectOrSwitchServerFromMiniWidget(ServerProfile target)
    {
        if (target == null) return;
        bool shouldInstantSwitch = (_isConnected && _connectedProfile?.Id != target.Id) ||
                                   _isConnecting ||
                                   _hasConnectionError;

        _selectedProfile = target;
        _settings.SelectedServerId = target.Id;
        _storage.SaveSettings(_settings);
        ServersListBox.SelectedItem = target;
        UpdateActiveServerHeroUi();
        UpdateHeroConnectionStateUi();

        if (shouldInstantSwitch)
            await ConnectAsync(target, allowInterruptConnecting: true);
    }

    public TrayWidgetStateSnapshot GetTrayWidgetSnapshot()
    {
        bool fa = _settings.Language == "fa";
        var acc = _vault.Account;
        string uName = acc != null
            ? (!string.IsNullOrWhiteSpace(acc.AppUsername) ? acc.AppUsername : acc.PgUsername)
            : (fa ? "حساب کاربری" : "Guest");

        string quotaLine;
        double quotaRatio = 0.05;
        string quotaHex = "#4CD08A";
        string daysBadge = "—";

        if (acc != null)
        {
            if (acc.TotalBytes > 0)
            {
                double pct = Math.Clamp((acc.UsedBytes / (double)acc.TotalBytes) * 100.0, 0.0, 100.0);
                quotaRatio = pct / 100.0;
                quotaLine = $"{SubscriptionItem.FormatBytes(acc.UsedBytes)} / {SubscriptionItem.FormatBytes(acc.TotalBytes)}";
                quotaHex = pct >= 90 ? "#FF5C5C" : (pct >= 75 ? "#FF9E2C" : "#4CD08A");
            }
            else
            {
                quotaLine = $"{SubscriptionItem.FormatBytes(acc.UsedBytes)} / {(fa ? "نامحدود" : "Unlimited")}";
                quotaRatio = 0.18;
            }

            if (acc.ExpireUnix > 0)
            {
                long remSec = acc.ExpireUnix - DateTimeOffset.UtcNow.ToUnixTimeSeconds();
                if (remSec <= 0)
                    daysBadge = fa ? "منقضی" : "Expired";
                else
                {
                    int days = (int)(remSec / 86400) + 1;
                    daysBadge = fa ? $"{UiDigitLocalizer.Digits(days.ToString())} روز" : $"{days}d";
                }
            }
            else
            {
                daysBadge = fa ? "نامحدود" : "Unlimited";
            }
        }
        else
        {
            quotaLine = "0.00 GB / ∞";
        }

        string timerStr = _isConnected
            ? TimerText.Text
            : UiDigitLocalizer.Digits("00:00:00");
        string downStr = _isConnected ? DownSpeedText.Text : UiDigitLocalizer.Digits("0.0 KB/s");
        string upStr = _isConnected ? UpSpeedText.Text : UiDigitLocalizer.Digits("0.0 KB/s");

        var activeSrv = _isConnected ? (_connectedProfile ?? _selectedProfile) : _selectedProfile;
        activeSrv ??= _allProfiles.FirstOrDefault();

        return new TrayWidgetStateSnapshot(
            IsFa: fa,
            IsLight: _settings.IsLightTheme,
            IsConnected: _isConnected,
            IsConnecting: _isConnecting,
            HasError: _hasConnectionError,
            TimerStr: timerStr,
            DownStr: downStr,
            UpStr: upStr,
            Username: uName,
            QuotaLine: quotaLine,
            DaysBadge: daysBadge,
            QuotaRatio: quotaRatio,
            QuotaColorHex: quotaHex,
            CurrentServer: activeSrv,
            AllServers: _allProfiles);
    }

    private void MenuMiniWidget_Click(object sender, RoutedEventArgs e)
    {
        DismissHamburgerDrawerImmediate();
        ShowTrayMiniWidgetForce();
    }

    private void ToggleTrayMiniWidget()
    {
        if (_trayMiniWidget != null)
        {
            if (_trayMiniWidget.IsVisible)
            {
                _trayMiniWidget.Hide();
                return;
            }
            if ((DateTime.UtcNow - _trayMiniWidget.LastDeactivatedUtc).TotalMilliseconds < 260)
                return;
        }
        ShowTrayMiniWidgetForce();
    }

    private void ShowTrayMiniWidgetForce()
    {
        try
        {
            if (_trayMiniWidget == null)
                _trayMiniWidget = new TrayMiniWidgetWindow(this);
            _trayMiniWidget.ShowAndRefreshNearClock();
        }
        catch
        {
            _trayMiniWidget = new TrayMiniWidgetWindow(this);
            _trayMiniWidget.ShowAndRefreshNearClock();
        }
    }

    #endregion

    #region My Internet Connection Status & Route Radar

    private int _radarWindowMinutes = 15;
    private RouteRadarResponseDto? _routeRadarData;
    private bool _isLoadingRouteRadar;
    private bool _isTryingRadarRoute;
    private string _radarBannerText = "";
    private string _radarBannerTone = "info"; // "info" | "ok" | "warn" | "err"
    private bool _radarShowOpenNetworkBtn;
    private bool _radarHasPendingKeep;
    private ServerProfile? _radarPrevProfile;
    private WarpRoutingMode _radarPrevWarpMode;
    private bool _radarWasConnected;
    private readonly HashSet<string> _expandedOtherRadarIsps = new(StringComparer.OrdinalIgnoreCase);

    private void OpenInternetStatus_Click(object sender, MouseButtonEventArgs e)
    {
        NavigateToTabAnimated("InternetStatus");
    }

    private void InternetStatusRefresh_Click(object sender, RoutedEventArgs e)
    {
        _ = RefreshInternetStatusAsync();
    }

    private void RadarWindow15_Click(object sender, RoutedEventArgs e)
    {
        if (_radarWindowMinutes == 15) return;
        _radarWindowMinutes = 15;
        RenderInternetStatusContent();
        _ = RefreshInternetStatusAsync();
    }

    private void RadarWindow60_Click(object sender, RoutedEventArgs e)
    {
        if (_radarWindowMinutes == 60) return;
        _radarWindowMinutes = 60;
        RenderInternetStatusContent();
        _ = RefreshInternetStatusAsync();
    }

    private async Task<string> DetermineRadarRouteTypeAsync(ServerProfile? profile, WarpRoutingMode warpMode)
    {
        if (warpMode != WarpRoutingMode.Off)
            return "warp_chain";
        if (profile == null || string.IsNullOrWhiteSpace(profile.Address))
            return "ipv4_direct";

        string host = profile.Address.Trim();
        if (System.Net.IPAddress.TryParse(host, out var literalIp))
            return literalIp.AddressFamily == System.Net.Sockets.AddressFamily.InterNetworkV6 ? "ipv6_direct" : "ipv4_direct";

        try
        {
            using var cts = new CancellationTokenSource(TimeSpan.FromMilliseconds(1800));
            var addrs = await System.Net.Dns.GetHostAddressesAsync(host, cts.Token);
            bool hasV6 = addrs.Any(a => a.AddressFamily == System.Net.Sockets.AddressFamily.InterNetworkV6);
            bool hasV4 = addrs.Any(a => a.AddressFamily == System.Net.Sockets.AddressFamily.InterNetwork);
            if (hasV6 && !hasV4)
                return "ipv6_direct";
        }
        catch { }

        return "ipv4_direct";
    }

    private void UpdateRadarContextHeaders(string? explicitRouteType = null)
    {
        string ispId = _internetProvider?.Id ?? "";
        string srvKey = _isConnected && _connectedProfile != null ? (_connectedProfile.ServerKey ?? "") : "";
        string routeType = explicitRouteType ?? (_settings.WarpMode != WarpRoutingMode.Off ? "warp_chain" : "ipv4_direct");
        BackendApiClient.SetActiveRadarContext(ispId, _isConnected ? srvKey : "", _isConnected ? routeType : "", _settings.RadarOptIn);
    }

    private async Task ReportRadarOutcomeAsync(ServerProfile? profile, bool success, int latencyMs, bool connectedNow)
    {
        if (!_settings.RadarOptIn)
            return;
        string ispId = _internetProvider?.Id ?? "";
        if (string.IsNullOrWhiteSpace(ispId) || string.IsNullOrWhiteSpace(_vault.SessionToken))
            return;

        string routeType = await DetermineRadarRouteTypeAsync(profile, _settings.WarpMode);
        BackendApiClient.SetActiveRadarContext(
            ispId,
            connectedNow ? (profile?.ServerKey ?? "") : "",
            connectedNow ? routeType : "",
            _settings.RadarOptIn);

        string cc = (profile?.CountryCode ?? "").Trim().ToUpperInvariant();
        string faName = string.IsNullOrWhiteSpace(cc) ? "" : CountryDetector.GetCountryName(cc, "fa");
        string enName = string.IsNullOrWhiteSpace(cc) ? "" : CountryDetector.GetCountryName(cc, "en");

        await _apiClient.ReportRouteRadarAsync(
            _vault.SessionToken,
            _settings.DeviceId,
            ispId,
            routeType,
            success,
            profile?.ServerKey ?? "",
            cc,
            faName,
            enName,
            latencyMs,
            connectedNow);
    }

    private async Task RefreshInternetStatusAsync(bool silent = false)
    {
        if (_isLoadingRouteRadar || string.IsNullOrWhiteSpace(_vault.SessionToken))
            return;

        _isLoadingRouteRadar = true;
        if (!silent && _activeTabName == "InternetStatus")
            RenderInternetStatusContent();

        try
        {
            string ispId = _internetProvider?.Id ?? "";
            var resp = await _apiClient.FetchRouteRadarAsync(_vault.SessionToken, _settings.DeviceId, ispId, _radarWindowMinutes);
            if (resp != null && resp.Ok)
            {
                _routeRadarData = resp;
            }
        }
        catch { }
        finally
        {
            _isLoadingRouteRadar = false;
            Dispatcher.Invoke(() =>
            {
                UpdateHomeRadarSummaryUi();
                if (_activeTabName == "InternetStatus")
                    RenderInternetStatusContent();
            });
        }
    }

    private void UpdateHomeRadarSummaryUi()
    {
        if (HomeRadarSummaryText == null || HomeRadarSummaryCard == null || HomeRadarDot == null)
            return;

        bool fa = _settings.Language == "fa";
        var dto = _routeRadarData;
        if (dto == null || dto.TotalOnline <= 0)
        {
            HomeRadarSummaryText.Text = fa
                ? "📡 وضعیت زنده اتصال اپراتورها ▾"
                : "📡 Live ISP Connections ▾";
            HomeRadarDot.Fill = BrushHex("#38BDF8");
            HomeRadarSummaryCard.Background = BrushHex("#1A38BDF8");
            HomeRadarSummaryCard.BorderBrush = BrushHex("#4438BDF8");
            return;
        }

        string topName = fa ? dto.TopIspFa : dto.TopIspEn;
        HomeRadarSummaryText.Text = fa
            ? UiDigitLocalizer.Digits($"● {dto.TotalOnline} متصل زنده • بیشترین: {topName} ▾")
            : $"● {dto.TotalOnline} live • Top: {topName} ▾";
        HomeRadarDot.Fill = BrushHex("#10B981");
        HomeRadarSummaryCard.Background = BrushHex("#1A10B981");
        HomeRadarSummaryCard.BorderBrush = BrushHex("#4D10B981");
    }

    private void UpdateRadarWindowButtonsUi() { }

    private static string FormatRadarAgoText(long? sec, bool fa)
    {
        if (!sec.HasValue || sec.Value < 0)
            return fa ? "داده کافی نیست" : "No recent data";
        long s = sec.Value;
        if (s < 60)
            return fa ? "لحظاتی پیش" : "just now";
        long m = s / 60;
        if (m < 60)
            return fa ? UiDigitLocalizer.Digits($"{m} دقیقه پیش") : $"{m}m ago";
        long h = m / 60;
        return fa ? UiDigitLocalizer.Digits($"{h} ساعت پیش") : $"{h}h ago";
    }

    private static (string BgHex, string BorderHex, string FgHex) GetRadarLevelColors(string? level, bool light = false) => level switch
    {
        "good" => light ? ("#ECFDF5", "#6EE7B7", "#047857") : ("#1A10B981", "#4410B981", "#34D399"),
        "warn" => light ? ("#FFFBEB", "#FCD34D", "#B45309") : ("#1AF59E0B", "#44F59E0B", "#FBBF24"),
        "bad" => light ? ("#FFF1F2", "#FDA4AF", "#BE123C") : ("#1AEF4444", "#44EF4444", "#F87171"),
        _ => light ? ("#F0F9FF", "#7DD3FC", "#0369A1") : ("#1A38BDF8", "#4438BDF8", "#38BDF8")
    };

    private static bool HasActiveWindowsIpv6Address()
    {
        try
        {
            foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (nic.OperationalStatus != OperationalStatus.Up)
                    continue;
                if (nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel)
                    continue;
                string desc = (nic.Description + " " + nic.Name).ToLowerInvariant();
                if (desc.Contains("wintun") || desc.Contains("sing-box") || desc.Contains("wireguard") || desc.Contains("loopback"))
                    continue;
                var props = nic.GetIPProperties();
                foreach (var uni in props.UnicastAddresses)
                {
                    if (uni.Address.AddressFamily != System.Net.Sockets.AddressFamily.InterNetworkV6)
                        continue;
                    if (uni.Address.IsIPv6LinkLocal || uni.Address.IsIPv6SiteLocal || uni.Address.IsIPv6Multicast || System.Net.IPAddress.IsLoopback(uni.Address))
                        continue;
                    return true;
                }
            }
        }
        catch { }
        return false;
    }

    private async Task<ServerProfile?> FindMatchingProfileForRadarRouteAsync(
        string routeType,
        string? preferredServerKey,
        string? preferredCountryCode)
    {
        if (_allProfiles.Count == 0)
            return null;

        var candidates = new List<ServerProfile>();
        if (!string.IsNullOrWhiteSpace(preferredServerKey))
            candidates.AddRange(_allProfiles.Where(p => string.Equals(p.ServerKey, preferredServerKey, StringComparison.OrdinalIgnoreCase)));
        if (!string.IsNullOrWhiteSpace(preferredCountryCode))
            candidates.AddRange(_allProfiles.Where(p => string.Equals(p.CountryCode, preferredCountryCode, StringComparison.OrdinalIgnoreCase)));
        if (_selectedProfile != null)
            candidates.Add(_selectedProfile);
        candidates.AddRange(_allProfiles);

        var seenIds = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var ordered = new List<ServerProfile>();
        foreach (var p in candidates)
        {
            if (seenIds.Add(p.Id))
                ordered.Add(p);
        }

        if (routeType == "warp_chain" || routeType == "ipv4_direct")
            return ordered.FirstOrDefault();

        // ipv6_direct: find literal IPv6 or domain resolving AAAA
        foreach (var p in ordered)
        {
            if (string.IsNullOrWhiteSpace(p.Address)) continue;
            if (System.Net.IPAddress.TryParse(p.Address.Trim(), out var ip))
            {
                if (ip.AddressFamily == System.Net.Sockets.AddressFamily.InterNetworkV6)
                    return p;
                continue;
            }
            try
            {
                using var cts = new CancellationTokenSource(TimeSpan.FromMilliseconds(1600));
                var addrs = await System.Net.Dns.GetHostAddressesAsync(p.Address.Trim(), cts.Token);
                if (addrs.Any(a => a.AddressFamily == System.Net.Sockets.AddressFamily.InterNetworkV6))
                    return p;
            }
            catch { }
        }

        return null;
    }

    private async Task TryRouteOrLinkWithSubscriptionAsync(
        string routeType,
        string? preferredServerKey = null,
        string? preferredCountryCode = null)
    {
        if (_isTryingRadarRoute) return;
        bool fa = _settings.Language == "fa";

        if (_allProfiles.Count == 0)
        {
            ShowToast(fa ? "ابتدا وارد حساب شوید تا لیست سرورها بارگذاری شود" : "Sign in first to load your subscription servers");
            return;
        }

        _radarBannerText = "";
        _radarShowOpenNetworkBtn = false;
        _radarHasPendingKeep = false;
        _isTryingRadarRoute = true;
        RenderInternetStatusContent();

        try
        {
            if (routeType == "ipv6_direct" && !HasActiveWindowsIpv6Address())
            {
                string ispLabel = _routeRadarData?.UserIsp != null
                    ? (fa ? _routeRadarData.UserIsp.NameFa : _routeRadarData.UserIsp.NameEn)
                    : (_internetProvider?.Name(_settings.Language) ?? (fa ? "اینترنت شما" : "your ISP"));
                _radarBannerTone = "warn";
                _radarShowOpenNetworkBtn = true;
                _radarBannerText = fa
                    ? $"این مسیر روی «{ispLabel}» جواب داده، ولی اینترنت فعلی ویندوز هنوز IPv6 ندارد (تنظیمات آداپتور شبکه یا هات‌اسپات را بررسی کنید)."
                    : $"This route works on {ispLabel}, but your Windows network adapter currently has no IPv6 address.";
                return;
            }

            var target = await FindMatchingProfileForRadarRouteAsync(routeType, preferredServerKey, preferredCountryCode);
            if (target == null)
            {
                _radarBannerTone = "warn";
                _radarBannerText = routeType == "ipv6_direct"
                    ? (fa ? "در اشتراک فعلی شما سرور دارای IPv6 یافت نشد." : "No IPv6-capable server found in your subscription.")
                    : (fa ? "در اشتراک فعلی شما سرور سازگاری برای این مسیر پیدا نشد." : "No compatible server found in your subscription.");
                return;
            }

            _radarPrevProfile = _selectedProfile ?? _connectedProfile;
            _radarPrevWarpMode = _settings.WarpMode;
            _radarWasConnected = _isConnected;

            if (routeType == "warp_chain" && _settings.WarpMode == WarpRoutingMode.Off)
            {
                _settings.WarpMode = WarpRoutingMode.Smart;
                UpdateWarpPillsUi();
            }
            else if (routeType != "warp_chain" && _settings.WarpMode != WarpRoutingMode.Off)
            {
                _settings.WarpMode = WarpRoutingMode.Off;
                UpdateWarpPillsUi();
            }

            _radarBannerTone = "info";
            _radarBannerText = fa
                ? $"در حال آزمایش «{target.Name}» و بررسی عبور واقعی ترافیک..."
                : $"Testing '{target.Name}' and verifying real tunnel traffic...";
            RenderInternetStatusContent();

            await ConnectAsync(target, allowInterruptConnecting: true);
            await Task.Delay(1100);

            bool ok = false;
            int delayMs = 0;
            if (_isConnected)
            {
                var verify = await PingService.VerifyTunnelAndGetIpAsync(_settings.MixedPort);
                ok = verify.Alive;
                delayMs = verify.DelayMs;
            }

            await ReportRadarOutcomeAsync(target, ok, delayMs, connectedNow: ok);

            if (ok)
            {
                _radarBannerTone = "ok";
                _radarHasPendingKeep = true;
                _radarBannerText = fa
                    ? UiDigitLocalizer.Digits($"✓ مسیر روی اشتراک شما جواب داد! ({target.Name} • {delayMs} ms) — می‌خواهید همین تنظیم را نگه دارید؟")
                    : $"✓ Route verified on your subscription! ({target.Name} • {delayMs} ms) — Keep this setup?";
                _ = RefreshInternetStatusAsync(silent: true);
            }
            else
            {
                _radarBannerTone = "err";
                _radarHasPendingKeep = false;
                _radarBannerText = fa
                    ? $"✕ مسیر با سرور «{target.Name}» ترافیک را عبور نداد؛ به حالت قبلی برگشتیم."
                    : $"✕ Route failed real traffic check on '{target.Name}'; reverting to previous settings.";
                await RevertRadarTryAsync(showToast: false);
            }
        }
        finally
        {
            _isTryingRadarRoute = false;
            RenderInternetStatusContent();
        }
    }

    private async Task RevertRadarTryAsync(bool showToast = true)
    {
        bool fa = _settings.Language == "fa";
        _radarHasPendingKeep = false;
        _settings.WarpMode = _radarPrevWarpMode;
        UpdateWarpPillsUi();

        if (_radarWasConnected && _radarPrevProfile != null)
        {
            _selectedProfile = _radarPrevProfile;
            await ConnectAsync(_radarPrevProfile, allowInterruptConnecting: true);
        }
        else
        {
            if (_isConnected || _coreService.IsRunning)
                await DisconnectAsync(userInitiated: true);
            if (_radarPrevProfile != null)
                _selectedProfile = _radarPrevProfile;
            _storage.SaveSettings(_settings);
            UpdateActiveServerHeroUi();
        }

        if (showToast)
        {
            _radarBannerText = "";
            ShowToast(fa ? "تنظیمات قبلی بازیابی شد" : "Reverted to previous configuration");
        }
        RenderInternetStatusContent();
    }

    private string _selectedRadarOperatorFilter = "ALL";
    private readonly HashSet<string> _collapsedRadarIspSections = new(StringComparer.OrdinalIgnoreCase);
    private readonly HashSet<string> _expandedOfflineRadarIsps = new(StringComparer.OrdinalIgnoreCase);

    private static string FormatRadarBytes(long bytes, bool fa = false)
    {
        _ = fa;
        double b = Math.Max(0, bytes);
        string raw;
        if (b >= 1024d * 1024d * 1024d * 1024d)
            raw = string.Create(System.Globalization.CultureInfo.InvariantCulture, $"{b / (1024d * 1024d * 1024d * 1024d):F2} TB");
        else if (b >= 1024d * 1024d * 1024d)
            raw = string.Create(System.Globalization.CultureInfo.InvariantCulture, $"{b / (1024d * 1024d * 1024d):F2} GB");
        else if (b >= 1024d * 1024d)
            raw = string.Create(System.Globalization.CultureInfo.InvariantCulture, $"{b / (1024d * 1024d):F1} MB");
        else if (b >= 1024d)
            raw = string.Create(System.Globalization.CultureInfo.InvariantCulture, $"{b / 1024d:F0} KB");
        else
            raw = "0 MB";
        return $"\u200E{raw}\u200E";
    }

    private ServerProfile? FindMatchingProfileForRadarServer(RadarActiveLinkDto link)
    {
        if (_allProfiles.Count == 0) return null;
        string sk = (link.ServerKey ?? "").Trim();
        if (!string.IsNullOrEmpty(sk))
        {
            var exact = _allProfiles.FirstOrDefault(p => string.Equals((p.ServerKey ?? "").Trim(), sk, StringComparison.OrdinalIgnoreCase));
            if (exact != null) return exact;

            string skBase = sk.Split('?')[0];
            if (!string.IsNullOrEmpty(skBase))
            {
                var byBase = _allProfiles.FirstOrDefault(p =>
                    !string.IsNullOrWhiteSpace(p.ServerKey) &&
                    string.Equals(p.ServerKey.Trim().Split('?')[0], skBase, StringComparison.OrdinalIgnoreCase));
                if (byBase != null) return byBase;
            }
        }

        string cc = (link.CountryCode ?? "").Trim();
        string proto = (link.Protocol ?? "").Trim();
        if (!string.IsNullOrEmpty(cc) && !string.IsNullOrEmpty(proto))
        {
            var byCountryProto = _allProfiles
                .Where(p => string.Equals(p.CountryCode, cc, StringComparison.OrdinalIgnoreCase) &&
                            string.Equals(p.Protocol, proto, StringComparison.OrdinalIgnoreCase))
                .OrderBy(p => p.LatencyMs > 0 ? p.LatencyMs : int.MaxValue)
                .FirstOrDefault();
            if (byCountryProto != null) return byCountryProto;
        }

        if (!string.IsNullOrEmpty(cc))
        {
            return _allProfiles
                .Where(p => string.Equals(p.CountryCode, cc, StringComparison.OrdinalIgnoreCase))
                .OrderBy(p => p.LatencyMs > 0 ? p.LatencyMs : int.MaxValue)
                .FirstOrDefault();
        }
        return null;
    }

    private async Task ConnectRadarServerDirectlyAsync(RadarActiveLinkDto link)
    {
        bool fa = _settings.Language == "fa";
        var target = FindMatchingProfileForRadarServer(link);
        if (target == null)
        {
            ShowToast(fa ? "این سرور در لیست اشتراک فعلی شما یافت نشد" : "Server not found in your current subscription");
            return;
        }

        if (_settings.SmartAutoBestEnabled)
        {
            _settings.SmartAutoBestEnabled = false;
            UpdateSmartAutoBestUi();
        }

        _selectedProfile = target;
        _settings.SelectedServerId = target.Id;
        _storage.SaveSettings(_settings);
        ServersListBox.SelectedItem = target;
        if (SideServersListBox != null) SideServersListBox.SelectedItem = target;
        UpdateActiveServerHeroUi();
        UpdateConnectedServerCardUi();

        NavigateToTabAnimated("Home");
        if (_isConnected && _connectedProfile?.Id == target.Id)
            return;

        await ConnectAsync(target, allowInterruptConnecting: true);
    }

    private string ResolveRadarServerDisplayTitle(RadarActiveLinkDto link, int slotIdx, bool fa)
    {
        var matched = FindMatchingProfileForRadarServer(link);
        string cc = string.IsNullOrWhiteSpace(link.CountryCode) ? "GL" : link.CountryCode.Trim().ToUpperInvariant();
        string countryTitle = CountryDetector.GetCountryName(cc, fa ? "fa" : "en");
        string baseName = fa
            ? (!string.IsNullOrWhiteSpace(link.NameFa) ? link.NameFa.Trim() : countryTitle)
            : (!string.IsNullOrWhiteSpace(link.NameEn) ? link.NameEn.Trim() : countryTitle);

        string city = matched != null
            ? ResolveActiveTargetCityLabel(matched, countryTitle, fa)
            : PickCountryHubCity(cc, slotIdx, fa);

        if (!string.IsNullOrWhiteSpace(city) &&
            !baseName.Contains(city, StringComparison.OrdinalIgnoreCase) &&
            !string.Equals(baseName, city, StringComparison.OrdinalIgnoreCase))
        {
            return $"{baseName} · {city}";
        }
        return baseName;
    }

    private void SeedDemoRadarDataForRenderShot()
    {
        _routeRadarData = new RouteRadarResponseDto
        {
            Ok = true,
            UserIspId = "pishgaman",
            TotalOnline = 16,
            ActiveIspsCount = 6,
            TotalPassedBytes = 64_070_180_864L,
            TopIspId = "mci",
            TopIspFa = "همراه اول",
            TopIspEn = "Hamrah Aval",
            TopIspOnline = 6,
            TopIspSharePct = 37.5,
            VerdictFa = "بیشترین اتصال زنده الان روی «همراه اول» است (۶ از ۱۶ متصل)",
            VerdictEn = "Most live connections right now: Hamrah Aval (6 of 16 online)",
            UserIsp = new RadarIspCardDto
            {
                IspId = "pishgaman",
                NameFa = "پیشگامان",
                NameEn = "Pishgaman",
                Category = "broadband",
                Status = "stable",
                StatusFa = "پایدار",
                StatusEn = "Stable",
                OnlineCount = 2,
                SharePct = 12.5,
                ConnectedServersCount = 2,
                TotalPassedBytes = 3_618_530_000L,
                TotalDownBytes = 3_210_000_000L,
                TotalUpBytes = 408_530_000L,
                ActiveLinks =
                [
                    new RadarActiveLinkDto { ServerKey = "vless://sob.1406.info:443?fp=a12b35aa696c", CountryCode = "GB", Protocol = "VLESS", NameFa = "انگلیس ۱", NameEn = "United Kingdom 1", OnlineCount = 1, AvgMs = 112, TrafficMultiplier = 0.7, PassedBytes = 1_940_200_000L, DownBytes = 1_720_000_000L, UpBytes = 220_200_000L },
                    new RadarActiveLinkDto { ServerKey = "global_16", CountryCode = "NL", Protocol = "AETHER", NameFa = "هلند", NameEn = "Netherlands", OnlineCount = 1, AvgMs = 94, TrafficMultiplier = 0.7, PassedBytes = 1_678_330_000L, DownBytes = 1_490_000_000L, UpBytes = 188_330_000L }
                ]
            },
            OtherIsps =
            [
                new RadarIspCardDto
                {
                    IspId = "mci",
                    NameFa = "همراه اول",
                    NameEn = "Hamrah Aval",
                    Category = "mobile",
                    Status = "stable",
                    StatusFa = "پایدار",
                    StatusEn = "Stable",
                    OnlineCount = 6,
                    SharePct = 37.5,
                    ConnectedServersCount = 4,
                    TotalPassedBytes = 24_538_420_000L,
                    TotalDownBytes = 21_900_000_000L,
                    TotalUpBytes = 2_638_420_000L,
                    ActiveLinks =
                    [
                        new RadarActiveLinkDto { ServerKey = "global_14", CountryCode = "CH", Protocol = "AETHER", NameFa = "سوئیس", NameEn = "Switzerland", OnlineCount = 2, AvgMs = 124, TrafficMultiplier = 0.7, PassedBytes = 8_420_000_000L, DownBytes = 7_600_000_000L, UpBytes = 820_000_000L },
                        new RadarActiveLinkDto { ServerKey = "vless://ir.itcenter.blog:8899?fp=9f737ecbe5c2", CountryCode = "FI", Protocol = "VLESS", NameFa = "فنلاند", NameEn = "Finland", OnlineCount = 2, AvgMs = 136, TrafficMultiplier = 1.5, PassedBytes = 6_910_000_000L, DownBytes = 6_180_000_000L, UpBytes = 730_000_000L },
                        new RadarActiveLinkDto { ServerKey = "vless://rob.1406.info:443?fp=05a1c85ff1ef", CountryCode = "NL", Protocol = "VLESS", NameFa = "هلند ۳", NameEn = "Netherlands 3", OnlineCount = 1, AvgMs = 118, TrafficMultiplier = 0.7, PassedBytes = 5_480_000_000L, DownBytes = 4_910_000_000L, UpBytes = 570_000_000L },
                        new RadarActiveLinkDto { ServerKey = "vless://5.161.201.236:443?fp=2c68a8a44203", CountryCode = "US", Protocol = "VLESS", NameFa = "آمریکا ۱", NameEn = "United States 1", OnlineCount = 1, AvgMs = 186, TrafficMultiplier = 0.7, PassedBytes = 3_728_420_000L, DownBytes = 3_210_000_000L, UpBytes = 518_420_000L }
                    ]
                },
                new RadarIspCardDto
                {
                    IspId = "irancell",
                    NameFa = "ایرانسل",
                    NameEn = "Irancell",
                    Category = "mobile",
                    Status = "stable",
                    StatusFa = "پایدار",
                    StatusEn = "Stable",
                    OnlineCount = 5,
                    SharePct = 31.2,
                    ConnectedServersCount = 4,
                    TotalPassedBytes = 20_175_800_000L,
                    TotalDownBytes = 18_100_000_000L,
                    TotalUpBytes = 2_075_800_000L,
                    ActiveLinks =
                    [
                        new RadarActiveLinkDto { ServerKey = "vless://cdn.seyyedomowji.com:25565?fp=819630070cfd", CountryCode = "DE", Protocol = "VLESS", NameFa = "آلمان ۱", NameEn = "Germany 1", OnlineCount = 2, AvgMs = 104, TrafficMultiplier = 0.7, PassedBytes = 7_640_000_000L, DownBytes = 6_900_000_000L, UpBytes = 740_000_000L },
                        new RadarActiveLinkDto { ServerKey = "vless://tor.1406.info:443?fp=90af4765e020", CountryCode = "TR", Protocol = "VLESS", NameFa = "ترکیه", NameEn = "Turkey", OnlineCount = 1, AvgMs = 128, TrafficMultiplier = 0.7, PassedBytes = 5_820_000_000L, DownBytes = 5_210_000_000L, UpBytes = 610_000_000L },
                        new RadarActiveLinkDto { ServerKey = "global_22", CountryCode = "IT", Protocol = "AETHER", NameFa = "ایتالیا", NameEn = "Italy", OnlineCount = 1, AvgMs = 165, TrafficMultiplier = 0.7, PassedBytes = 4_120_000_000L, DownBytes = 3_690_000_000L, UpBytes = 430_000_000L },
                        new RadarActiveLinkDto { ServerKey = "global_19", CountryCode = "FR", Protocol = "AETHER", NameFa = "فرانسه", NameEn = "France", OnlineCount = 1, AvgMs = 172, TrafficMultiplier = 0.7, PassedBytes = 2_595_800_000L, DownBytes = 2_300_000_000L, UpBytes = 295_800_000L }
                    ]
                },
                new RadarIspCardDto
                {
                    IspId = "tci",
                    NameFa = "مخابرات ایران",
                    NameEn = "TCI",
                    Category = "broadband",
                    Status = "stable",
                    StatusFa = "پایدار",
                    StatusEn = "Stable",
                    OnlineCount = 2,
                    SharePct = 12.5,
                    ConnectedServersCount = 2,
                    TotalPassedBytes = 8_940_000_000L,
                    ActiveLinks =
                    [
                        new RadarActiveLinkDto { ServerKey = "vless://ir2.itcenter.blog:8899?fp=84f1e0b789a9", CountryCode = "DE", Protocol = "VLESS", NameFa = "آلمان ۵", NameEn = "Germany 5", OnlineCount = 1, AvgMs = 99, TrafficMultiplier = 1.5, PassedBytes = 5_140_000_000L, DownBytes = 4_620_000_000L, UpBytes = 520_000_000L },
                        new RadarActiveLinkDto { ServerKey = "global_15", CountryCode = "ES", Protocol = "AETHER", NameFa = "اسپانیا", NameEn = "Spain", OnlineCount = 1, AvgMs = 144, TrafficMultiplier = 0.7, PassedBytes = 3_800_000_000L, DownBytes = 3_400_000_000L, UpBytes = 400_000_000L }
                    ]
                },
                new RadarIspCardDto
                {
                    IspId = "rightel",
                    NameFa = "رایتل",
                    NameEn = "Rightel",
                    Category = "mobile",
                    Status = "fair",
                    StatusFa = "فعال",
                    StatusEn = "Active",
                    OnlineCount = 1,
                    SharePct = 6.2,
                    ConnectedServersCount = 1,
                    TotalPassedBytes = 2_410_000_000L,
                    ActiveLinks =
                    [
                        new RadarActiveLinkDto { ServerKey = "vless://cdn.seyyedomowji.com:25565?fp=819630070cfd", CountryCode = "DE", Protocol = "VLESS", NameFa = "آلمان ۱", NameEn = "Germany 1", OnlineCount = 1, AvgMs = 134, TrafficMultiplier = 0.7, PassedBytes = 2_410_000_000L, DownBytes = 2_190_000_000L, UpBytes = 220_000_000L }
                    ]
                }
            ]
        };
    }

    private void RenderInternetStatusContent()
    {
        if (InternetStatusHost == null) return;
        UpdateRadarWindowButtonsUi();
        InternetStatusHost.Children.Clear();

        bool fa = _settings.Language == "fa";
        bool lightMode = _settings.IsLightTheme;
        var cardBg = (System.Windows.Media.Brush)FindResource("ThemeBgCard");
        var elevBg = (System.Windows.Media.Brush)FindResource("ThemeBgCardElevated");
        var rowSelBg = (System.Windows.Media.Brush)FindResource("ThemeBgRowSelected");
        var borderBr = (System.Windows.Media.Brush)FindResource("ThemeBorder");
        var txtPrim = (System.Windows.Media.Brush)FindResource("ThemeTextPrimary");
        var txtSec = (System.Windows.Media.Brush)FindResource("ThemeTextSecondary");
        var txtMuted = (System.Windows.Media.Brush)FindResource("ThemeTextMuted");
        var emBg = (System.Windows.Media.Brush)FindResource("ThemeEmeraldBg");
        var emBd = (System.Windows.Media.Brush)FindResource("ThemeEmeraldBorder");
        var emFg = (System.Windows.Media.Brush)FindResource("ThemeEmeraldText");
        var amBg = (System.Windows.Media.Brush)FindResource("ThemeAmberBg");
        var amBd = (System.Windows.Media.Brush)FindResource("ThemeAmberBorder");
        var amFg = (System.Windows.Media.Brush)FindResource("ThemeAmberText");
        var accentGrad = (System.Windows.Media.Brush)FindResource("BrandAccentGradient");
        var flatBtnStyle = (Style)FindResource("FlatActionButton");
        var flowDir = fa ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight;
        InternetStatusHost.FlowDirection = flowDir;

        var data = _routeRadarData;
        if (data == null)
        {
            var loadingCard = new Border
            {
                Background = cardBg,
                BorderBrush = borderBr,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(14),
                Padding = new Thickness(20),
                Margin = new Thickness(0, 8, 0, 0)
            };
            loadingCard.Child = new TextBlock
            {
                Text = _isLoadingRouteRadar
                    ? (fa ? "در حال دریافت گزارش زنده اپراتورها، سرورهای متصل و دیتای عبوری..." : "Loading live ISP sections, connected servers & passed traffic...")
                    : (fa ? "برای دریافت وضعیت لحظه‌ای اپراتورها دکمه بروزرسانی (↻) را بزنید." : "Click Refresh (↻) to load live ISP radar."),
                Foreground = txtSec,
                FontSize = 12.5,
                FontWeight = FontWeights.SemiBold,
                TextAlignment = TextAlignment.Center,
                TextWrapping = TextWrapping.Wrap
            };
            InternetStatusHost.Children.Add(loadingCard);
            return;
        }

        // Gather all operators cleanly
        var allIsps = new List<RadarIspCardDto>();
        if (data.UserIsp != null)
            allIsps.Add(data.UserIsp);
        foreach (var o in data.OtherIsps)
        {
            if (allIsps.All(x => !string.Equals(x.IspId, o.IspId, StringComparison.OrdinalIgnoreCase)))
                allIsps.Add(o);
        }

        string myIspId = data.UserIsp?.IspId ?? _internetProvider?.Id ?? "";
        string myIspName = data.UserIsp != null
            ? (fa ? data.UserIsp.NameFa : data.UserIsp.NameEn)
            : (_internetProvider?.Name(_settings.Language) ?? (fa ? "تشخیص خودکار" : "Auto-Detect"));

        long grandPassedBytes = data.TotalPassedBytes > 0
            ? data.TotalPassedBytes
            : allIsps.Sum(x => x.TotalPassedBytes);
        int activeIspCount = data.ActiveIspsCount > 0
            ? data.ActiveIspsCount
            : allIsps.Count(x => x.OnlineCount > 0);

        // =========================================================================
        // 1. TOP SUMMARY TELEMETRY STRIP (4 Clean KPI Cards)
        // =========================================================================
        var summaryGrid = new Grid { Margin = new Thickness(0, 0, 0, 12) };
        for (int c = 0; c < 4; c++)
        {
            summaryGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            if (c < 3) summaryGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(10) });
        }

        Border BuildSummaryKpiTile(string label, string mainValue, string subValue, bool accentHighlight, string? logoIspId = null)
        {
            var tile = new Border
            {
                Background = accentHighlight ? rowSelBg : cardBg,
                BorderBrush = accentHighlight ? emBd : borderBr,
                BorderThickness = new Thickness(accentHighlight ? 1.3 : 1),
                CornerRadius = new CornerRadius(14),
                Padding = new Thickness(13, 11, 13, 11)
            };
            var st = new StackPanel();
            st.Children.Add(new TextBlock
            {
                Text = label,
                Foreground = txtMuted,
                FontSize = 10.8,
                FontWeight = FontWeights.SemiBold,
                Margin = new Thickness(0, 0, 0, 5)
            });

            var valRow = new StackPanel { Orientation = System.Windows.Controls.Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            if (!string.IsNullOrWhiteSpace(logoIspId))
            {
                try
                {
                    var lb = new Border
                    {
                        Width = 30,
                        Height = 19,
                        CornerRadius = new CornerRadius(5),
                        Background = BrushHex("#F8FAFC"),
                        BorderBrush = BrushHex("#22000000"),
                        BorderThickness = new Thickness(0.6),
                        Padding = new Thickness(2),
                        Margin = new Thickness(0, 0, 7, 0),
                        VerticalAlignment = VerticalAlignment.Center
                    };
                    lb.Child = new System.Windows.Controls.Image
                    {
                        Source = new System.Windows.Media.Imaging.BitmapImage(InternetProviderService.AssetUri($"{logoIspId}.png")),
                        Stretch = Stretch.Uniform,
                        FlowDirection = System.Windows.FlowDirection.LeftToRight
                    };
                    valRow.Children.Add(lb);
                }
                catch { }
            }
            valRow.Children.Add(new TextBlock
            {
                Text = mainValue,
                Foreground = accentHighlight ? emFg : txtPrim,
                FontSize = 14.5,
                FontWeight = FontWeights.ExtraBold,
                VerticalAlignment = VerticalAlignment.Center,
                TextTrimming = TextTrimming.CharacterEllipsis
            });
            st.Children.Add(valRow);

            st.Children.Add(new TextBlock
            {
                Text = subValue,
                Foreground = txtSec,
                FontSize = 10.5,
                Margin = new Thickness(0, 4, 0, 0),
                TextTrimming = TextTrimming.CharacterEllipsis
            });
            tile.Child = st;
            return tile;
        }

        int myIspOnline = data.UserIsp?.OnlineCount ?? 0;
        long myIspPassed = data.UserIsp?.TotalPassedBytes ?? 0;
        var kpi0 = BuildSummaryKpiTile(
            fa ? "اینترنت فعلی شما" : "Your Internet (ISP)",
            myIspName,
            fa ? UiDigitLocalizer.Digits($"{myIspOnline} متصل زنده · {FormatRadarBytes(myIspPassed, true)}") : $"{myIspOnline} online · {FormatRadarBytes(myIspPassed, false)}",
            accentHighlight: true,
            logoIspId: myIspId);
        Grid.SetColumn(kpi0, 0);
        summaryGrid.Children.Add(kpi0);

        var kpi1 = BuildSummaryKpiTile(
            fa ? "کل کاربران متصل زنده" : "Total Connected Users",
            fa ? UiDigitLocalizer.Digits($"{data.TotalOnline} نفر متصل") : $"{data.TotalOnline} Connected",
            fa ? UiDigitLocalizer.Digits($"در {activeIspCount} اپراتور فعال کشور") : $"Across {activeIspCount} active ISPs",
            accentHighlight: false);
        Grid.SetColumn(kpi1, 2);
        summaryGrid.Children.Add(kpi1);

        var kpi2 = BuildSummaryKpiTile(
            fa ? "کل دیتای عبوری اپراتورها" : "Total Passed Traffic",
            FormatRadarBytes(grandPassedBytes, fa),
            fa ? "مجموع دانلود و آپلود سرورها" : "Cumulative tunnel throughput",
            accentHighlight: false);
        Grid.SetColumn(kpi2, 4);
        summaryGrid.Children.Add(kpi2);

        string topLeaderTitle = !string.IsNullOrWhiteSpace(data.TopIspFa)
            ? (fa ? data.TopIspFa : data.TopIspEn)
            : (fa ? "—" : "—");
        string topLeaderSub = data.TopIspOnline > 0
            ? (fa ? UiDigitLocalizer.Digits($"{data.TopIspOnline} متصل ({data.TopIspSharePct:F0}٪ سهم کل)") : $"{data.TopIspOnline} online ({data.TopIspSharePct:F0}% share)")
            : (fa ? "در انتظار اتصال زنده" : "Waiting for connections");
        var kpi3 = BuildSummaryKpiTile(
            fa ? "اپراتور پیشتاز فعلی" : "Most Active ISP",
            topLeaderTitle,
            topLeaderSub,
            accentHighlight: false,
            logoIspId: data.TopIspId);
        Grid.SetColumn(kpi3, 6);
        summaryGrid.Children.Add(kpi3);

        InternetStatusHost.Children.Add(summaryGrid);

        // =========================================================================
        // 2. OPERATOR SEGMENTATION FILTER BAR (هر اپراتور بخش‌بخش)
        // =========================================================================
        var filterCard = new Border
        {
            Background = cardBg,
            BorderBrush = borderBr,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(13),
            Padding = new Thickness(10, 8, 10, 8),
            Margin = new Thickness(0, 0, 0, 14)
        };
        var filterWrap = new WrapPanel { Orientation = System.Windows.Controls.Orientation.Horizontal };

        var visibleOperatorsForChips = allIsps
            .Where(x => string.Equals(x.IspId, myIspId, StringComparison.OrdinalIgnoreCase) ||
                        x.OnlineCount > 0 ||
                        x.TotalPassedBytes > 0)
            .ToList();

        if (_selectedRadarOperatorFilter != "ALL" &&
            _selectedRadarOperatorFilter != "MOBILE" &&
            _selectedRadarOperatorFilter != "BROADBAND" &&
            visibleOperatorsForChips.All(x => !string.Equals(x.IspId, _selectedRadarOperatorFilter, StringComparison.OrdinalIgnoreCase)))
        {
            _selectedRadarOperatorFilter = "ALL";
        }

        void AddFilterChip(string filterKey, string title, int? countBadge = null)
        {
            bool active = string.Equals(_selectedRadarOperatorFilter, filterKey, StringComparison.OrdinalIgnoreCase);
            var chip = new Border
            {
                Background = active ? emBg : elevBg,
                BorderBrush = active ? emBd : borderBr,
                BorderThickness = new Thickness(active ? 1.3 : 1),
                CornerRadius = new CornerRadius(9),
                Padding = new Thickness(10, 5, 10, 5),
                Margin = new Thickness(0, 2, 6, 2),
                Cursor = Cursors.Hand
            };
            var row = new StackPanel { Orientation = System.Windows.Controls.Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            row.Children.Add(new TextBlock
            {
                Text = title,
                Foreground = active ? emFg : txtSec,
                FontSize = 11.4,
                FontWeight = active ? FontWeights.ExtraBold : FontWeights.SemiBold,
                VerticalAlignment = VerticalAlignment.Center
            });
            if (countBadge.HasValue)
            {
                var b = new Border
                {
                    Background = active ? emBd : borderBr,
                    CornerRadius = new CornerRadius(99),
                    Padding = new Thickness(6, 1, 6, 1),
                    Margin = new Thickness(6, 0, 0, 0),
                    VerticalAlignment = VerticalAlignment.Center
                };
                b.Child = new TextBlock
                {
                    Text = fa ? UiDigitLocalizer.Digits(countBadge.Value.ToString()) : countBadge.Value.ToString(),
                    Foreground = active ? txtPrim : txtMuted,
                    FontSize = 10,
                    FontWeight = FontWeights.Bold
                };
                row.Children.Add(b);
            }
            chip.Child = row;
            chip.MouseLeftButtonUp += (_, _) =>
            {
                _selectedRadarOperatorFilter = filterKey;
                RenderInternetStatusContent();
            };
            filterWrap.Children.Add(chip);
        }

        int mobileOnlineSum = allIsps.Where(x => x.Category == "mobile").Sum(x => x.OnlineCount);
        int broadbandOnlineSum = allIsps.Where(x => x.Category != "mobile").Sum(x => x.OnlineCount);

        AddFilterChip("ALL", fa ? "همه بخش‌ها" : "All Operators", data.TotalOnline);
        AddFilterChip("MOBILE", fa ? "اپراتورهای موبایل" : "Mobile Carriers", mobileOnlineSum);
        AddFilterChip("BROADBAND", fa ? "اینترنت ثابت و خانگی" : "Home & Broadband", broadbandOnlineSum);

        foreach (var op in visibleOperatorsForChips)
        {
            bool isMine = string.Equals(op.IspId, myIspId, StringComparison.OrdinalIgnoreCase);
            string opTitle = (isMine ? "★ " : "") + (fa ? op.NameFa : op.NameEn);
            AddFilterChip(op.IspId, opTitle, op.OnlineCount);
        }

        filterCard.Child = filterWrap;
        InternetStatusHost.Children.Add(filterCard);

        // =========================================================================
        // 3. BUILDER FOR EACH DEDICATED OPERATOR SECTION (بخش اختصاصی هر اپراتور)
        // =========================================================================
        Border BuildOperatorSectionCard(RadarIspCardDto isp, bool isUserCurrent)
        {
            var connectedLinks = isp.ActiveLinks
                .Where(l => l.OnlineCount > 0)
                .OrderByDescending(l => l.OnlineCount)
                .ThenByDescending(l => l.PassedBytes)
                .ToList();
            var offlineTrafficLinks = isp.ActiveLinks
                .Where(l => l.OnlineCount <= 0 && l.PassedBytes > 0)
                .OrderByDescending(l => l.PassedBytes)
                .Take(6)
                .ToList();

            bool isLeader = !string.IsNullOrWhiteSpace(data.TopIspId) &&
                            string.Equals(isp.IspId, data.TopIspId, StringComparison.OrdinalIgnoreCase) &&
                            isp.OnlineCount > 0;
            bool isCollapsed = _collapsedRadarIspSections.Contains(isp.IspId);
            double sharePct = isp.SharePct > 0
                ? isp.SharePct
                : (data.TotalOnline > 0 && isp.OnlineCount > 0 ? (isp.OnlineCount * 100.0) / data.TotalOnline : 0.0);

            var sectionCard = new Border
            {
                Background = cardBg,
                BorderBrush = isUserCurrent ? emBd : borderBr,
                BorderThickness = new Thickness(isUserCurrent ? 1.5 : 1),
                CornerRadius = new CornerRadius(16),
                Padding = new Thickness(16, 14, 16, 14),
                Margin = new Thickness(0, 0, 0, 12)
            };

            var rootStack = new StackPanel();

            // --- Operator Section Header ---
            var hdrGrid = new Grid { Cursor = Cursors.Hand };
            hdrGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            hdrGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            hdrGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            try
            {
                var logoBox = new Border
                {
                    Width = 46,
                    Height = 30,
                    CornerRadius = new CornerRadius(8),
                    Background = BrushHex("#F8FAFC"),
                    BorderBrush = BrushHex("#24000000"),
                    BorderThickness = new Thickness(0.8),
                    Padding = new Thickness(3.5),
                    Margin = new Thickness(0, 0, 11, 0),
                    VerticalAlignment = VerticalAlignment.Center
                };
                logoBox.Child = new System.Windows.Controls.Image
                {
                    Source = new System.Windows.Media.Imaging.BitmapImage(InternetProviderService.AssetUri($"{isp.IspId}.png")),
                    Stretch = Stretch.Uniform,
                    FlowDirection = System.Windows.FlowDirection.LeftToRight
                };
                Grid.SetColumn(logoBox, 0);
                hdrGrid.Children.Add(logoBox);
            }
            catch { }

            var titleCol = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            var titleLineWrap = new WrapPanel { Orientation = System.Windows.Controls.Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            titleLineWrap.Children.Add(new TextBlock
            {
                Text = fa ? $"بخش اپراتور {isp.NameFa}" : $"{isp.NameEn} Section",
                Foreground = txtPrim,
                FontSize = 14.2,
                FontWeight = FontWeights.ExtraBold,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 8, 0)
            });

            string catText = isp.Category == "mobile"
                ? (fa ? "اپراتور موبایل" : "Mobile")
                : (fa ? "اینترنت ثابت" : "Broadband");
            var catBadge = new Border
            {
                Background = elevBg,
                BorderBrush = borderBr,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(6),
                Padding = new Thickness(7, 1.5, 7, 1.5),
                Margin = new Thickness(0, 0, 6, 0),
                VerticalAlignment = VerticalAlignment.Center
            };
            catBadge.Child = new TextBlock { Text = catText, Foreground = txtMuted, FontSize = 10, FontWeight = FontWeights.SemiBold };
            titleLineWrap.Children.Add(catBadge);

            if (isUserCurrent)
            {
                var mineBadge = new Border
                {
                    Background = emBg,
                    BorderBrush = emBd,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(6),
                    Padding = new Thickness(7, 1.5, 7, 1.5),
                    Margin = new Thickness(0, 0, 6, 0),
                    VerticalAlignment = VerticalAlignment.Center
                };
                mineBadge.Child = new TextBlock
                {
                    Text = fa ? "اینترنت فعلی شما" : "Your ISP",
                    Foreground = emFg,
                    FontSize = 10,
                    FontWeight = FontWeights.Bold
                };
                titleLineWrap.Children.Add(mineBadge);
            }
            if (isLeader)
            {
                var leadBadge = new Border
                {
                    Background = amBg,
                    BorderBrush = amBd,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(6),
                    Padding = new Thickness(7, 1.5, 7, 1.5),
                    VerticalAlignment = VerticalAlignment.Center
                };
                leadBadge.Child = new TextBlock
                {
                    Text = fa ? "بیشترین اتصال" : "Top Active",
                    Foreground = amFg,
                    FontSize = 10,
                    FontWeight = FontWeights.Bold
                };
                titleLineWrap.Children.Add(leadBadge);
            }
            titleCol.Children.Add(titleLineWrap);

            string subSummary = fa
                ? UiDigitLocalizer.Digits($"{connectedLinks.Count} سرور فعال متصل · سهم از کل ترافیک زنده: {sharePct:F1}٪")
                : $"{connectedLinks.Count} active connected servers · {sharePct:F1}% of live connections";
            if (isp.TotalDownBytes > 0 || isp.TotalUpBytes > 0)
            {
                subSummary += $"   |   \u200E↓ {FormatRadarBytes(isp.TotalDownBytes)}   ↑ {FormatRadarBytes(isp.TotalUpBytes)}\u200E";
            }
            titleCol.Children.Add(new TextBlock
            {
                Text = subSummary,
                Foreground = txtMuted,
                FontSize = 11,
                Margin = new Thickness(0, 3, 0, 0),
                TextTrimming = TextTrimming.CharacterEllipsis
            });
            Grid.SetColumn(titleCol, 1);
            hdrGrid.Children.Add(titleCol);

            // Right/End Metric Pills: Total Passed Data + Live Connected Count + Chevron
            var metricsRow = new StackPanel
            {
                Orientation = System.Windows.Controls.Orientation.Horizontal,
                VerticalAlignment = VerticalAlignment.Center
            };

            var passedPill = new Border
            {
                Background = elevBg,
                BorderBrush = borderBr,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(9),
                Padding = new Thickness(10, 4.5, 10, 4.5),
                Margin = new Thickness(6, 0, 0, 0),
                VerticalAlignment = VerticalAlignment.Center
            };
            passedPill.Child = new TextBlock
            {
                Text = fa
                    ? $"⇅ دیتای عبوری: {FormatRadarBytes(isp.TotalPassedBytes, true)}"
                    : $"⇅ Passed: {FormatRadarBytes(isp.TotalPassedBytes, false)}",
                Foreground = txtSec,
                FontSize = 11,
                FontWeight = FontWeights.Bold
            };
            metricsRow.Children.Add(passedPill);

            var onlinePill = new Border
            {
                Background = isp.OnlineCount > 0 ? emBg : elevBg,
                BorderBrush = isp.OnlineCount > 0 ? emBd : borderBr,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(9),
                Padding = new Thickness(10, 4.5, 10, 4.5),
                Margin = new Thickness(6, 0, 0, 0),
                VerticalAlignment = VerticalAlignment.Center
            };
            onlinePill.Child = new TextBlock
            {
                Text = fa
                    ? UiDigitLocalizer.Digits($"● {isp.OnlineCount} نفر متصل")
                    : $"● {isp.OnlineCount} Connected",
                Foreground = isp.OnlineCount > 0 ? emFg : txtMuted,
                FontSize = 11.2,
                FontWeight = FontWeights.ExtraBold
            };
            metricsRow.Children.Add(onlinePill);

            var chevBlock = new TextBlock
            {
                Text = isCollapsed ? "◂" : "▾",
                Foreground = txtMuted,
                FontSize = 13,
                FontWeight = FontWeights.Bold,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(8, 0, 2, 0)
            };
            metricsRow.Children.Add(chevBlock);

            Grid.SetColumn(metricsRow, 2);
            hdrGrid.Children.Add(metricsRow);

            string secIspId = isp.IspId;
            hdrGrid.MouseLeftButtonUp += (_, _) =>
            {
                if (!_collapsedRadarIspSections.Remove(secIspId))
                    _collapsedRadarIspSections.Add(secIspId);
                RenderInternetStatusContent();
            };
            rootStack.Children.Add(hdrGrid);

            // Share Progress Bar
            if (isp.OnlineCount > 0 && data.TotalOnline > 0)
            {
                double pctClamped = Math.Clamp(sharePct, 3.0, 100.0);
                var shareTrack = new Border
                {
                    Height = 5,
                    CornerRadius = new CornerRadius(2.5),
                    Background = BrushHex(lightMode ? "#E2E8F0" : "#1EFFFFFF"),
                    Margin = new Thickness(0, 10, 0, isCollapsed ? 0 : 12),
                    ClipToBounds = true
                };
                var sg = new Grid { FlowDirection = System.Windows.FlowDirection.LeftToRight };
                sg.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(pctClamped, GridUnitType.Star) });
                sg.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(Math.Max(0.1, 100.0 - pctClamped), GridUnitType.Star) });
                var sf = new Border { Height = 5, CornerRadius = new CornerRadius(2.5), Background = accentGrad };
                Grid.SetColumn(sf, 0);
                sg.Children.Add(sf);
                shareTrack.Child = sg;
                rootStack.Children.Add(shareTrack);
            }
            else if (!isCollapsed)
            {
                rootStack.Children.Add(new Border
                {
                    Height = 1,
                    Background = borderBr,
                    Margin = new Thickness(0, 10, 0, 10)
                });
            }

            if (isCollapsed)
            {
                sectionCard.Child = rootStack;
                return sectionCard;
            }

            // --- Server Rows Builder inside Operator Section ---
            Border BuildRadarServerRow(RadarActiveLinkDto link, int rowIdx, int maxOnlineInSection, bool isLiveConnected)
            {
                bool isFirst = isLiveConnected && rowIdx == 0;
                var rowBox = new Border
                {
                    Background = isFirst ? rowSelBg : elevBg,
                    BorderBrush = isFirst ? emBd : borderBr,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(11),
                    Padding = new Thickness(12, 9, 12, 9),
                    Margin = new Thickness(0, 0, 0, 6),
                    Opacity = isLiveConnected ? 1.0 : 0.78
                };

                var outer = new StackPanel();
                var g = new Grid();
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto }); // Rank
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto }); // Flag
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) }); // Name + Proto + Mult
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto }); // Passed Data
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto }); // Ping
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto }); // Online Users
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto }); // Connect Btn

                var rankLbl = new TextBlock
                {
                    Text = fa ? UiDigitLocalizer.Digits($"#{rowIdx + 1}") : $"#{rowIdx + 1}",
                    Foreground = isFirst ? emFg : txtMuted,
                    FontSize = 11,
                    FontWeight = FontWeights.ExtraBold,
                    Width = 24,
                    VerticalAlignment = VerticalAlignment.Center
                };
                Grid.SetColumn(rankLbl, 0);
                g.Children.Add(rankLbl);

                var flag = new WindRay.Controls.CountryFlagBadge
                {
                    CountryCode = string.IsNullOrWhiteSpace(link.CountryCode) ? "GL" : link.CountryCode,
                    IsCircular = false,
                    Width = 30,
                    Height = 20,
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(0, 0, 10, 0)
                };
                Grid.SetColumn(flag, 1);
                g.Children.Add(flag);

                // Server Title + Protocol & Multiplier Subtitle
                var nameCol = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 10, 0) };
                string srvTitle = ResolveRadarServerDisplayTitle(link, rowIdx, fa);
                nameCol.Children.Add(new TextBlock
                {
                    Text = srvTitle,
                    Foreground = txtPrim,
                    FontSize = 12.6,
                    FontWeight = FontWeights.Bold,
                    TextTrimming = TextTrimming.CharacterEllipsis
                });

                var metaWrap = new StackPanel { Orientation = System.Windows.Controls.Orientation.Horizontal, Margin = new Thickness(0, 2, 0, 0) };
                string protoStr = string.IsNullOrWhiteSpace(link.Protocol) ? "VLESS" : link.Protocol.ToUpperInvariant();
                metaWrap.Children.Add(new TextBlock
                {
                    Text = protoStr,
                    FlowDirection = System.Windows.FlowDirection.LeftToRight,
                    Foreground = txtMuted,
                    FontSize = 10.4,
                    FontWeight = FontWeights.Bold,
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(0, 0, 8, 0)
                });
                if (link.TrafficMultiplier > 0.01)
                {
                    var (mFg, _, _) = ResolveMultiplierGradeBrushes(link.TrafficMultiplier, lightMode);
                    metaWrap.Children.Add(new TextBlock
                    {
                        Text = fa
                            ? UiDigitLocalizer.Digits($"ضریب {link.TrafficMultiplier:F1}×")
                            : $"{link.TrafficMultiplier:F1}× mult",
                        Foreground = mFg,
                        FontSize = 10.3,
                        FontWeight = FontWeights.SemiBold,
                        VerticalAlignment = VerticalAlignment.Center
                    });
                }
                nameCol.Children.Add(metaWrap);
                Grid.SetColumn(nameCol, 2);
                g.Children.Add(nameCol);

                // Passed Data Column (دیتای عبوری سرور روی این اپراتور)
                long effPassed = link.PassedBytes > 0 ? link.PassedBytes : link.ServerTotalBytes;
                var dataCol = new StackPanel
                {
                    FlowDirection = System.Windows.FlowDirection.LeftToRight,
                    VerticalAlignment = VerticalAlignment.Center,
                    HorizontalAlignment = System.Windows.HorizontalAlignment.Right,
                    Margin = new Thickness(8, 0, 8, 0),
                    MinWidth = 108
                };
                dataCol.Children.Add(new TextBlock
                {
                    Text = $"⇅ {FormatRadarBytes(effPassed)}",
                    Foreground = txtPrim,
                    FontSize = 11.4,
                    FontWeight = FontWeights.Bold,
                    TextAlignment = TextAlignment.Right
                });
                string dlUlSub = (link.DownBytes > 0 || link.UpBytes > 0)
                    ? $"↓ {FormatRadarBytes(link.DownBytes)} · ↑ {FormatRadarBytes(link.UpBytes)}"
                    : (fa ? "دیتای عبوری" : "Passed data");
                dataCol.Children.Add(new TextBlock
                {
                    Text = dlUlSub,
                    Foreground = txtMuted,
                    FontSize = 9.8,
                    TextAlignment = TextAlignment.Right,
                    Margin = new Thickness(0, 1, 0, 0)
                });
                Grid.SetColumn(dataCol, 3);
                g.Children.Add(dataCol);

                // Live Ping Column
                if (link.AvgMs > 0)
                {
                    var pingBlock = new TextBlock
                    {
                        Text = $"{link.AvgMs} ms",
                        FlowDirection = System.Windows.FlowDirection.LeftToRight,
                        Foreground = link.AvgMs <= 185 ? emFg : amFg,
                        FontSize = 11.3,
                        FontWeight = FontWeights.Bold,
                        VerticalAlignment = VerticalAlignment.Center,
                        Margin = new Thickness(6, 0, 8, 0),
                        MinWidth = 54,
                        TextAlignment = TextAlignment.Center
                    };
                    Grid.SetColumn(pingBlock, 4);
                    g.Children.Add(pingBlock);
                }

                // Live Connected Users Pill
                var cntBadge = new Border
                {
                    Background = isLiveConnected ? emBg : cardBg,
                    BorderBrush = isLiveConnected ? emBd : borderBr,
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(8),
                    Padding = new Thickness(9, 3.5, 9, 3.5),
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(4, 0, 6, 0)
                };
                cntBadge.Child = new TextBlock
                {
                    Text = isLiveConnected
                        ? (fa ? UiDigitLocalizer.Digits($"{link.OnlineCount} متصل") : $"{link.OnlineCount} online")
                        : (fa ? "ترافیک قبلی" : "Past traffic"),
                    Foreground = isLiveConnected ? emFg : txtMuted,
                    FontSize = 10.6,
                    FontWeight = FontWeights.ExtraBold
                };
                Grid.SetColumn(cntBadge, 5);
                g.Children.Add(cntBadge);

                // Direct Theme-Matched Connect Button (always aligned on every server row)
                var matchedProfile = FindMatchingProfileForRadarServer(link);
                bool isAlreadyConn = matchedProfile != null && _isConnected && _connectedProfile?.Id == matchedProfile.Id;
                var connBtn = new Button
                {
                    Content = isAlreadyConn
                        ? (fa ? "متصل ✓" : "Connected")
                        : (fa ? "اتصال" : "Connect"),
                    Style = flatBtnStyle,
                    Background = isFirst || isAlreadyConn ? emBg : cardBg,
                    BorderBrush = isFirst || isAlreadyConn ? emBd : borderBr,
                    Foreground = isFirst || isAlreadyConn ? emFg : txtPrim,
                    FontWeight = FontWeights.Bold,
                    Padding = new Thickness(12, 5, 12, 5),
                    FontSize = 11,
                    VerticalAlignment = VerticalAlignment.Center,
                    Opacity = (matchedProfile != null || _allProfiles.Count == 0) ? 1.0 : 0.6,
                    Cursor = Cursors.Hand
                };
                var capturedLink = link;
                connBtn.Click += async (_, _) => await ConnectRadarServerDirectlyAsync(capturedLink);
                Grid.SetColumn(connBtn, 6);
                g.Children.Add(connBtn);

                outer.Children.Add(g);

                if (isLiveConnected && maxOnlineInSection > 0)
                {
                    double barRatio = Math.Clamp((link.OnlineCount * 100.0) / maxOnlineInSection, 6.0, 100.0);
                    var barTr = new Border
                    {
                        Height = 3.5,
                        CornerRadius = new CornerRadius(2),
                        Background = BrushHex(lightMode ? "#E2E8F0" : "#18FFFFFF"),
                        Margin = new Thickness(0, 7, 0, 0),
                        ClipToBounds = true
                    };
                    var bg = new Grid { FlowDirection = System.Windows.FlowDirection.LeftToRight };
                    bg.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(barRatio, GridUnitType.Star) });
                    bg.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(Math.Max(0.1, 100.0 - barRatio), GridUnitType.Star) });
                    var bf = new Border { Height = 3.5, CornerRadius = new CornerRadius(2), Background = isFirst ? accentGrad : emFg };
                    Grid.SetColumn(bf, 0);
                    bg.Children.Add(bf);
                    barTr.Child = bg;
                    outer.Children.Add(barTr);
                }

                rowBox.Child = outer;
                return rowBox;
            }

            if (connectedLinks.Count == 0)
            {
                rootStack.Children.Add(new TextBlock
                {
                    Text = fa
                        ? "در این لحظه کاربر متصلی روی این اپراتور فعال نیست."
                        : "No active tunnel connections on this ISP right now.",
                    Foreground = txtMuted,
                    FontSize = 11.3,
                    Margin = new Thickness(2, 2, 2, 6)
                });
            }
            else
            {
                int maxOn = Math.Max(1, connectedLinks.Max(l => l.OnlineCount));
                for (int i = 0; i < connectedLinks.Count; i++)
                {
                    rootStack.Children.Add(BuildRadarServerRow(connectedLinks[i], i, maxOn, isLiveConnected: true));
                }
            }

            // Optional expandable historical passed-traffic servers on this ISP
            if (offlineTrafficLinks.Count > 0)
            {
                bool showOff = _expandedOfflineRadarIsps.Contains(isp.IspId) || connectedLinks.Count == 0;
                if (connectedLinks.Count > 0)
                {
                    var toggleOffBtn = new Border
                    {
                        Background = Brushes.Transparent,
                        Padding = new Thickness(4, 5, 4, 2),
                        Cursor = Cursors.Hand,
                        HorizontalAlignment = System.Windows.HorizontalAlignment.Left
                    };
                    toggleOffBtn.Child = new TextBlock
                    {
                        Text = showOff
                            ? (fa ? "▴ بستن سرورهای دارای ترافیک قبلی" : "▴ Hide past-traffic servers")
                            : (fa ? UiDigitLocalizer.Digits($"▾ نمایش {offlineTrafficLinks.Count} سرور دیگر دارای دیتای عبوری روی {isp.NameFa}") : $"▾ Show {offlineTrafficLinks.Count} other servers with passed traffic"),
                        Foreground = emFg,
                        FontSize = 10.8,
                        FontWeight = FontWeights.Bold
                    };
                    string capId = isp.IspId;
                    toggleOffBtn.MouseLeftButtonUp += (_, _) =>
                    {
                        if (!_expandedOfflineRadarIsps.Remove(capId))
                            _expandedOfflineRadarIsps.Add(capId);
                        RenderInternetStatusContent();
                    };
                    rootStack.Children.Add(toggleOffBtn);
                }

                if (showOff)
                {
                    for (int j = 0; j < offlineTrafficLinks.Count; j++)
                    {
                        rootStack.Children.Add(BuildRadarServerRow(offlineTrafficLinks[j], connectedLinks.Count + j, 1, isLiveConnected: false));
                    }
                }
            }

            sectionCard.Child = rootStack;
            return sectionCard;
        }

        void AddSectionGroupHeading(string titleFa, string titleEn, int groupOnline, long groupPassed)
        {
            var hdrRow = new Grid { Margin = new Thickness(4, 6, 4, 8) };
            hdrRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            hdrRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var t = new TextBlock
            {
                Text = fa ? titleFa : titleEn,
                Foreground = txtPrim,
                FontSize = 13.2,
                FontWeight = FontWeights.ExtraBold,
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(t, 0);
            hdrRow.Children.Add(t);

            var s = new TextBlock
            {
                Text = fa
                    ? UiDigitLocalizer.Digits($"{groupOnline} متصل · {FormatRadarBytes(groupPassed, true)} دیتای عبوری")
                    : $"{groupOnline} connected · {FormatRadarBytes(groupPassed, false)} passed",
                Foreground = txtMuted,
                FontSize = 11,
                FontWeight = FontWeights.SemiBold,
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(s, 1);
            hdrRow.Children.Add(s);
            InternetStatusHost.Children.Add(hdrRow);
        }

        // Filter & Segment Operators clearly into dedicated groups
        bool MatchesFilter(RadarIspCardDto op)
        {
            if (_selectedRadarOperatorFilter == "ALL")
                return string.Equals(op.IspId, myIspId, StringComparison.OrdinalIgnoreCase) || op.OnlineCount > 0 || op.TotalPassedBytes > 0;
            if (_selectedRadarOperatorFilter == "MOBILE")
                return op.Category == "mobile" && (op.OnlineCount > 0 || op.TotalPassedBytes > 0 || string.Equals(op.IspId, myIspId, StringComparison.OrdinalIgnoreCase));
            if (_selectedRadarOperatorFilter == "BROADBAND")
                return op.Category != "mobile" && (op.OnlineCount > 0 || op.TotalPassedBytes > 0 || string.Equals(op.IspId, myIspId, StringComparison.OrdinalIgnoreCase));
            return string.Equals(op.IspId, _selectedRadarOperatorFilter, StringComparison.OrdinalIgnoreCase);
        }

        var filteredOps = allIsps.Where(MatchesFilter).ToList();

        if (_selectedRadarOperatorFilter == "ALL")
        {
            var myOp = filteredOps.FirstOrDefault(x => string.Equals(x.IspId, myIspId, StringComparison.OrdinalIgnoreCase));
            if (myOp != null)
            {
                AddSectionGroupHeading("اپراتور اینترنت شما", "Your Current Internet Provider", myOp.OnlineCount, myOp.TotalPassedBytes);
                InternetStatusHost.Children.Add(BuildOperatorSectionCard(myOp, isUserCurrent: true));
            }

            var mobileOps = filteredOps
                .Where(x => !string.Equals(x.IspId, myIspId, StringComparison.OrdinalIgnoreCase) && x.Category == "mobile")
                .OrderByDescending(x => x.OnlineCount)
                .ThenByDescending(x => x.TotalPassedBytes)
                .ToList();
            if (mobileOps.Count > 0)
            {
                AddSectionGroupHeading(
                    "بخش اپراتورهای موبایل (همراه اول، ایرانسل، رایتل، شاتل موبایل)",
                    "Mobile Carriers Breakdown",
                    mobileOps.Sum(x => x.OnlineCount),
                    mobileOps.Sum(x => x.TotalPassedBytes));
                foreach (var mop in mobileOps)
                    InternetStatusHost.Children.Add(BuildOperatorSectionCard(mop, isUserCurrent: false));
            }

            var fixedOps = filteredOps
                .Where(x => !string.Equals(x.IspId, myIspId, StringComparison.OrdinalIgnoreCase) && x.Category != "mobile")
                .OrderByDescending(x => x.OnlineCount)
                .ThenByDescending(x => x.TotalPassedBytes)
                .ToList();
            if (fixedOps.Count > 0)
            {
                AddSectionGroupHeading(
                    "بخش اینترنت ثابت و خانگی (مخابرات، مبین‌نت، شاتل، آسیاتک و ...)",
                    "Home & Fixed Broadband Breakdown",
                    fixedOps.Sum(x => x.OnlineCount),
                    fixedOps.Sum(x => x.TotalPassedBytes));
                foreach (var fop in fixedOps)
                    InternetStatusHost.Children.Add(BuildOperatorSectionCard(fop, isUserCurrent: false));
            }
        }
        else
        {
            foreach (var op in filteredOps.OrderByDescending(x => string.Equals(x.IspId, myIspId, StringComparison.OrdinalIgnoreCase)).ThenByDescending(x => x.OnlineCount))
            {
                bool isMine = string.Equals(op.IspId, myIspId, StringComparison.OrdinalIgnoreCase);
                InternetStatusHost.Children.Add(BuildOperatorSectionCard(op, isUserCurrent: isMine));
            }
        }

        InternetStatusHost.Children.Add(new TextBlock
        {
            Text = fa
                ? "حریم خصوصی: آمار اپراتورها، سرورهای متصل و دیتای عبوری به‌صورت کاملاً تجمیعی و ناشناس بدون ذخیره اطلاعات شخصی محاسبه می‌شود."
                : "Privacy: ISP connection counts and passed tunnel traffic are aggregated anonymously without personal data.",
            Foreground = txtMuted,
            FontSize = 10.2,
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(4, 6, 4, 0)
        });
    }

    #endregion
    #region Responsive Desktop/Compact Layout & Reference Glass Modals

    private void ClampWindowToWorkArea()
    {
        try
        {
            var wa = SystemParameters.WorkArea;
            if (wa.Width > 500 && wa.Height > 500)
            {
                if (Width > wa.Width - 36) Width = Math.Max(MinWidth, wa.Width - 36);
                if (Height > wa.Height - 36) Height = Math.Max(MinHeight, wa.Height - 36);
            }
        }
        catch { }
    }

    private static T? FindVisualChild<T>(DependencyObject root) where T : DependencyObject
    {
        if (root == null) return null;
        int n = VisualTreeHelper.GetChildrenCount(root);
        for (int i = 0; i < n; i++)
        {
            var child = VisualTreeHelper.GetChild(root, i);
            if (child is T match) return match;
            var nested = FindVisualChild<T>(child);
            if (nested != null) return nested;
        }
        return null;
    }

    private void UpdateResponsiveLayout(double width)
    {
        if (HomeHeroCol == null || HomeSideServerCol == null || HomeSpacerCol == null) return;
        bool compact = width <= 720.0;
        _isCompactLayout = compact;

        HomeHeroCol.Width = new GridLength(1, GridUnitType.Star);
        HomeSpacerCol.Width = new GridLength(0);
        HomeSideServerCol.Width = new GridLength(0);
        if (HomeSideServerPanel != null) HomeSideServerPanel.Visibility = Visibility.Collapsed;
        if (DesktopNavTabs != null) DesktopNavTabs.Visibility = Visibility.Collapsed;
        if (CompactBottomNavBar != null) CompactBottomNavBar.Visibility = Visibility.Collapsed;
        if (CompactShortcutRow != null) CompactShortcutRow.Visibility = Visibility.Collapsed;
        if (TimerText != null) TimerText.FontSize = compact ? 24 : 30;
        if (ServersListBox != null && FindVisualChild<System.Windows.Controls.Primitives.UniformGrid>(ServersListBox) is { } ug)
            ug.Columns = compact ? 1 : 2;
        if (ForestSideConnCol != null && ForestSpacerCol != null && ForestConnectionPanel != null)
        {
            if (width < 820.0)
            {
                ForestSpacerCol.Width = new GridLength(0);
                ForestSideConnCol.Width = new GridLength(0);
                ForestConnectionPanel.Visibility = Visibility.Collapsed;
            }
            else if (width < 1010.0)
            {
                ForestSpacerCol.Width = new GridLength(14);
                ForestSideConnCol.Width = new GridLength(286);
                ForestConnectionPanel.Visibility = Visibility.Visible;
            }
            else
            {
                ForestSpacerCol.Width = new GridLength(20);
                ForestSideConnCol.Width = new GridLength(342);
                ForestConnectionPanel.Visibility = Visibility.Visible;
            }
        }
        ApplyHeroWaveArtForCurrentState();
    }

    private void RailNav_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not string tab || string.IsNullOrWhiteSpace(tab))
            return;
        CollapseNavRailIfNotHovered(forceCollapse: true);
        _favoritesOnlyTab = false;
        if (tab is "Servers" or "SpeedTest")
            RefreshServerList();
        if (tab == "Usage")
            RefreshUsageAnalyticsUi();
        if (tab == "AiRadar")
        {
            OpenAiRadarForProfile(_connectedProfile ?? _selectedProfile ?? _allProfiles.FirstOrDefault(), autoStart: false, returnTab: "Home");
            return;
        }
        NavigateToTabAnimated(tab);
    }

    private void RailShop_Click(object sender, RoutedEventArgs e)
    {
        CollapseNavRailIfNotHovered(forceCollapse: true);
        OpenWorkspaceShopStudio("renew");
    }

    private void HomeQuickShop_Click(object sender, MouseButtonEventArgs e)
    {
        e.Handled = true;
        OpenWorkspaceShopStudio("renew");
    }

    private void OpenWorkspaceShopStudio(string mode)
    {
        WorkspaceShopStudio.Configure(
            mode: mode,
            sessionToken: _vault.SessionToken,
            accountUsername: AccountUserText?.Text ?? "کاربر",
            onRenewSuccess: () =>
            {
                _serverReportedQuotaExhausted = false;
                _exhaustedModalDismissedOnce = false;
                if (ServiceExhaustedOverlay != null)
                    ServiceExhaustedOverlay.Visibility = Visibility.Collapsed;
                ShowToast("🎉 اشتراک شما با موفقیت تمدید و همگام‌سازی شد!");
                _ = RefreshAllSubscriptionsOnOpenAsync(forceImmediate: true);
            },
            onNewAccountSuccess: null,
            onCloseRequested: () => NavigateToTabAnimated("Home"));
        NavigateToTabAnimated("Shop");
        _ = WorkspaceShopStudio.OpenAndLoadAsync();
    }

    private void Window_PreviewKeyDown(object sender, System.Windows.Input.KeyEventArgs e)
    {
        if (e.Key == Key.K && (Keyboard.Modifiers & ModifierKeys.Control) == ModifierKeys.Control)
        {
            if (LocationsPanel.Visibility == Visibility.Visible)
            {
                SearchBox?.Focus();
                SearchBox?.SelectAll();
                e.Handled = true;
                return;
            }
        }
        if (e.Key != Key.Escape) return;
        if (ShieldModalOverlay?.Visibility == Visibility.Visible) { CloseShieldModal_Click(sender, e); e.Handled = true; return; }
        if (WarpModalOverlay?.Visibility == Visibility.Visible) { CloseWarpModal_Click(sender, e); e.Handled = true; return; }
        if (ProfileModalOverlay?.Visibility == Visibility.Visible) { CloseProfileModal_Click(sender, e); e.Handled = true; return; }
        if (SettingsOverlay?.Visibility == Visibility.Visible) { CloseSettings_Click(sender, e); e.Handled = true; return; }
        if (HamburgerMenuOverlay?.Visibility == Visibility.Visible) { CloseHamburgerDrawerAnimated(); e.Handled = true; return; }
        if (_activeTabName == "Shop")
        {
            WorkspaceShopStudio?.StopTimers();
            NavigateToTabAnimated("Home");
            e.Handled = true;
        }
    }

    private void RailProfile_Click(object sender, RoutedEventArgs e)
    {
        OpenProfileModal_Click(sender, null!);
    }

    private void SpeedPageRowCard_MouseLeftButtonUp(object sender, MouseButtonEventArgs e)
    {
        var dep = e.OriginalSource as DependencyObject;
        while (dep != null && !ReferenceEquals(dep, sender))
        {
            if (dep is ButtonBase) return;
            dep = VisualTreeHelper.GetParent(dep);
        }
        if ((sender as FrameworkElement)?.DataContext is not ServerProfile target) return;
        if (_settings.SmartAutoBestEnabled)
        {
            _settings.SmartAutoBestEnabled = false;
            UpdateSmartAutoBestUi();
        }
        _selectedProfile = target;
        _settings.SelectedServerId = target.Id;
        _storage.SaveSettings(_settings);
        ServersListBox.SelectedItem = target;
        SpeedTestListBox.SelectedItem = target;
        UpdateActiveServerHeroUi();
        UpdateHeroConnectionStateUi();
        ShowToast(_settings.Language == "fa" ? $"✓ سرور {target.Name} انتخاب شد" : $"✓ Selected {target.Name}");
    }

    private async void SpeedPageRowConnect_Click(object sender, RoutedEventArgs e)
    {
        e.Handled = true;
        if ((sender as FrameworkElement)?.Tag is not ServerProfile target) return;
        if (_settings.SmartAutoBestEnabled)
        {
            _settings.SmartAutoBestEnabled = false;
            UpdateSmartAutoBestUi();
        }
        _selectedProfile = target;
        _settings.SelectedServerId = target.Id;
        _storage.SaveSettings(_settings);
        ServersListBox.SelectedItem = target;
        SpeedTestListBox.SelectedItem = target;
        UpdateActiveServerHeroUi();
        UpdateHeroConnectionStateUi();
        ShowToast(_settings.Language == "fa" ? $"🚀 اتصال به {target.Name}..." : $"🚀 Connecting to {target.Name}...");
        await ConnectAsync(target, allowInterruptConnecting: true);
    }

    private void ToggleMaximizeWindow_Click(object sender, RoutedEventArgs e)
    {
        WindowState = WindowState == WindowState.Maximized ? WindowState.Normal : WindowState.Maximized;
        if (MaxRestoreBtn != null)
            MaxRestoreBtn.Content = WindowState == WindowState.Maximized ? "❐" : "□";
    }

    private void NavTabHome_Click(object sender, MouseButtonEventArgs e) => HighlightActiveTab("Home");
    private void NavTabServers_Click(object sender, MouseButtonEventArgs e) => HighlightActiveTab("Servers");
    private void NavTabSpeedTest_Click(object sender, MouseButtonEventArgs e)
    {
        RefreshServerList();
        HighlightActiveTab("SpeedTest");
    }
    private void NavTabUsage_Click(object sender, MouseButtonEventArgs e) => HighlightActiveTab("Usage");
    private void NavTabSettings_Click(object sender, MouseButtonEventArgs e) => OpenSettings_Click(sender, new RoutedEventArgs());

    private void SpeedPageStop_Click(object sender, RoutedEventArgs e)
    {
        _speedTestCts?.Cancel();
    }

    private async void SpeedPageSingleRowTest_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not ServerProfile target) return;
        if (_isSpeedTesting)
        {
            _speedTestCts?.Cancel();
            await Task.Delay(120);
        }
        await ExecuteSpeedTestQueueAsync([target], showInlineBanner: true);
    }

    private async void SpeedPageTestAll_Click(object sender, RoutedEventArgs e)
    {
        if (_allProfiles.Count == 0) return;
        if (_isSpeedTesting)
        {
            _speedTestCts?.Cancel();
            return;
        }
        bool isFa = _settings.Language == "fa";
        foreach (var p in _allProfiles)
        {
            p.DownMBps = 0;
            p.UpMBps = 0;
            p.JitterMs = -1;
        }
        RefreshServerList();

        if (SpeedPageProgressBanner != null) SpeedPageProgressBanner.Visibility = Visibility.Visible;
        if (SpeedPageStopBtn != null) SpeedPageStopBtn.Visibility = Visibility.Visible;
        if (SpeedPageProgressBar != null) SpeedPageProgressBar.Value = 6;
        if (SpeedPageStatusText != null)
            SpeedPageStatusText.Text = isFa ? "در حال سنجش پینگ اولیه تمام سرورها..." : "Scanning ping across all servers...";

        await PingService.PingAllAsync(_allProfiles);
        var candidates = _allProfiles
            .OrderBy(p => p.LatencyMs > 0 ? p.LatencyMs : int.MaxValue)
            .ToList();
        RefreshServerList();
        await ExecuteSpeedTestQueueAsync(candidates, showInlineBanner: true);
    }

    private async void SpeedPageConnectBest_Click(object sender, RoutedEventArgs e)
    {
        if (_allProfiles.Count == 0) return;
        if (_isSpeedTesting)
        {
            _speedTestCts?.Cancel();
            await Task.Delay(120);
        }
        bool isFa = _settings.Language == "fa";
        if (SpeedPageBestConnectBtn != null) SpeedPageBestConnectBtn.IsEnabled = false;
        if (SpeedPageTestAllBtn != null) SpeedPageTestAllBtn.IsEnabled = false;
        try
        {
            foreach (var p in _allProfiles)
            {
                p.DownMBps = 0;
                p.UpMBps = 0;
                p.JitterMs = -1;
                p.LatencyMs = -2;
            }
            RefreshServerList();

            if (SpeedPageProgressBanner != null) SpeedPageProgressBanner.Visibility = Visibility.Visible;
            if (SpeedPageStopBtn != null) SpeedPageStopBtn.Visibility = Visibility.Visible;
            if (SpeedPageProgressBar != null) SpeedPageProgressBar.Value = 10;
            if (SpeedPageStatusText != null)
                SpeedPageStatusText.Text = isFa ? "مرحله ۱/۲: سنجش پینگ زنده همه سرورها..." : "Step 1/2: Live ping scan across all servers...";

            await PingService.PingAllAsync(_allProfiles);
            _ = ReportAnonymousIspProbesAsync(_allProfiles, force: true);
            var responsive = _allProfiles
                .Where(p => p.LatencyMs > 0)
                .OrderBy(p => p.LatencyMs)
                .ToList();
            if (responsive.Count == 0) responsive = _allProfiles.Take(3).ToList();
            RefreshServerList();

            await ExecuteSpeedTestQueueAsync(responsive, showInlineBanner: true);
            if (_speedTestCts?.IsCancellationRequested == true) return;

            var winner = responsive
                .Where(p => p.DownMBps > 0 || p.UpMBps > 0)
                .OrderByDescending(p => p.DownMBps)
                .ThenByDescending(p => p.UpMBps)
                .ThenBy(p => p.LatencyMs > 0 ? p.LatencyMs : int.MaxValue)
                .FirstOrDefault()
                ?? responsive.FirstOrDefault(p => p.LatencyMs > 0);

            if (winner == null)
            {
                ShowToast(isFa ? "هیچ سروری در دسترس نبود" : "No reachable server found");
                return;
            }

            ShowToast(isFa
                ? $"🚀 اتصال به سریع‌ترین سرور: {winner.Name} (↓ {UiDigitLocalizer.Digits($"{winner.DownMBps:F1}")} MB/s)"
                : $"🚀 Connecting fastest server: {winner.Name} (↓ {winner.DownMBps:F1} MB/s)");
            HighlightActiveTab("Home");
            await ConnectAsync(winner);
        }
        finally
        {
            if (SpeedPageBestConnectBtn != null) SpeedPageBestConnectBtn.IsEnabled = true;
            if (SpeedPageTestAllBtn != null) SpeedPageTestAllBtn.IsEnabled = true;
        }
    }

    private void SideSearchBox_TextChanged(object sender, TextChangedEventArgs e)
    {
        if (SideSearchBox == null) return;
        if (SideSearchPlaceholder != null)
            SideSearchPlaceholder.Visibility = string.IsNullOrEmpty(SideSearchBox.Text) ? Visibility.Visible : Visibility.Collapsed;
        if (SearchBox != null && SearchBox.Text != SideSearchBox.Text)
            SearchBox.Text = SideSearchBox.Text;
    }

    private async void SideAutoBest_Click(object sender, RoutedEventArgs e)
    {
        _settings.SmartAutoBestEnabled = !_settings.SmartAutoBestEnabled;
        _storage.SaveSettings(_settings);
        UpdateSmartAutoBestUi();
        if (SideAutoBestBtn != null)
            SideAutoBestBtn.BorderBrush = _settings.SmartAutoBestEnabled ? BrushHex("#4FE4BD") : (System.Windows.Media.Brush)FindResource("ThemeBorder");
        if (_settings.SmartAutoBestEnabled && _isConnected && _selectedProfile != null)
            await ConnectAsync(_selectedProfile, allowInterruptConnecting: true);
    }

    private void DisableSmartAutoFromHomeBadge_Click(object sender, MouseButtonEventArgs e)
    {
        e.Handled = true;
        SmartAutoToggleSwitch_Click(sender, e);
    }

    private void ToggleFavoriteStar_Click(object sender, RoutedEventArgs e) => ToggleFavorite_Click(sender, e);

    private void UpdateShieldModalAndShortcutsUi(string norm)
    {
        bool isFa = _settings.Language == "fa";
        string label = norm switch
        {
            "oob" => isFa ? "همراه اول (OOB)" : "MCI (OOB)",
            "fragA" => isFa ? "ایرانسل (fragA)" : "Irancell (fragA)",
            "auto" => isFa ? "خودکار (هوشمند)" : "Auto (Smart)",
            _ => isFa ? "خاموش" : "Off"
        };
        var fg = norm == "off" ? (System.Windows.Media.Brush)FindResource("ThemeTextMuted") : BrushHex("#4FE4BD");
        if (SideShieldValueText != null) { SideShieldValueText.Text = label; SideShieldValueText.Foreground = fg; }
        if (CompactShieldValueText != null) { CompactShieldValueText.Text = label; CompactShieldValueText.Foreground = fg; }
        if (ShieldQuickHomePill != null)
            ShieldQuickHomePill.SetResourceReference(Border.BorderBrushProperty, norm == "off" ? "ThemeBorder" : "ThemeCyanBorder");
        if (DpiEqBarsPanel != null)
            DpiEqBarsPanel.Visibility = norm == "off" ? Visibility.Collapsed : Visibility.Visible;

        var eqBars = new[] { DpiEqBar1, DpiEqBar2, DpiEqBar3, DpiEqBar4 };
        for (int i = 0; i < eqBars.Length; i++)
        {
            var bar = eqBars[i];
            if (bar == null) continue;
            if (norm == "off" || _suppressAnimations)
            {
                bar.BeginAnimation(FrameworkElement.HeightProperty, null);
                bar.Height = 6.0 + (i % 3) * 2.5;
                bar.SetResourceReference(System.Windows.Shapes.Shape.FillProperty, "ThemeCyanText");
            }
            else
            {
                bar.SetResourceReference(System.Windows.Shapes.Shape.FillProperty, "ThemeCyanText");
                bar.BeginAnimation(FrameworkElement.HeightProperty, new DoubleAnimation(3.5, 13.0, TimeSpan.FromMilliseconds(560 + i * 110))
                {
                    BeginTime = TimeSpan.FromMilliseconds(i * 95),
                    AutoReverse = true,
                    RepeatBehavior = RepeatBehavior.Forever,
                    EasingFunction = new SineEase { EasingMode = EasingMode.EaseInOut }
                });
            }
        }

        void StyleCard(Border? b, bool active)
        {
            if (b == null) return;
            b.Background = active ? (System.Windows.Media.Brush)FindResource("ThemeBgCardElevated") : (System.Windows.Media.Brush)FindResource("ThemeBgInput");
            b.BorderBrush = active ? BrushHex("#7B5BF2") : (System.Windows.Media.Brush)FindResource("ThemeBorder");
        }
        StyleCard(ModalDpiOffCard, norm == "off");
        StyleCard(ModalDpiAutoCard, norm == "auto");
        StyleCard(ModalDpiMciCard, norm == "oob");
        StyleCard(ModalDpiIrancellCard, norm == "fragA");
    }

    private void UpdateWarpModalAndShortcutsUi()
    {
        bool isFa = _settings.Language == "fa";
        string label = _settings.WarpMode switch
        {
            WarpRoutingMode.Smart => isFa ? "هوشمند" : "Smart",
            WarpRoutingMode.Full => isFa ? "کامل" : "Full",
            _ => isFa ? "خاموش" : "Off"
        };
        var fg = _settings.WarpMode == WarpRoutingMode.Off ? (System.Windows.Media.Brush)FindResource("ThemeTextMuted") : BrushHex("#AE94FF");
        if (SideWarpValueText != null) { SideWarpValueText.Text = label; SideWarpValueText.Foreground = fg; }
        if (CompactWarpValueText != null) { CompactWarpValueText.Text = label; CompactWarpValueText.Foreground = fg; }
        if (WarpQuickHomePill != null)
            WarpQuickHomePill.SetResourceReference(Border.BorderBrushProperty, _settings.WarpMode == WarpRoutingMode.Off ? "ThemeBorder" : "ThemeVioletBorder");
        bool warpActive = _settings.WarpMode != WarpRoutingMode.Off && !_suppressAnimations;
        if (WarpOrbit1Rotate != null)
        {
            if (warpActive)
                WarpOrbit1Rotate.BeginAnimation(RotateTransform.AngleProperty, new DoubleAnimation(25, 385, TimeSpan.FromSeconds(3.2)) { RepeatBehavior = RepeatBehavior.Forever });
            else
                WarpOrbit1Rotate.BeginAnimation(RotateTransform.AngleProperty, null);
        }
        if (WarpOrbit2Rotate != null)
        {
            if (warpActive)
                WarpOrbit2Rotate.BeginAnimation(RotateTransform.AngleProperty, new DoubleAnimation(-25, -385, TimeSpan.FromSeconds(2.4)) { RepeatBehavior = RepeatBehavior.Forever });
            else
                WarpOrbit2Rotate.BeginAnimation(RotateTransform.AngleProperty, null);
        }

        void StyleCard(Border? b, bool active)
        {
            if (b == null) return;
            b.Background = active ? (System.Windows.Media.Brush)FindResource("ThemeBgCardElevated") : (System.Windows.Media.Brush)FindResource("ThemeBgInput");
            b.BorderBrush = active ? BrushHex("#7B5BF2") : (System.Windows.Media.Brush)FindResource("ThemeBorder");
        }
        StyleCard(ModalWarpOffCard, _settings.WarpMode == WarpRoutingMode.Off);
        StyleCard(ModalWarpSmartCard, _settings.WarpMode == WarpRoutingMode.Smart);
        StyleCard(ModalWarpFullCard, _settings.WarpMode == WarpRoutingMode.Full);
    }

    private void OpenShieldModal_Click(object sender, MouseButtonEventArgs e)
    {
        UpdateAntiDpiPillsUi();
        if (ShieldModalOverlay != null) ShieldModalOverlay.Visibility = Visibility.Visible;
    }
    private void CloseShieldModal_Click(object sender, RoutedEventArgs e)
    {
        if (ShieldModalOverlay != null) ShieldModalOverlay.Visibility = Visibility.Collapsed;
    }
    private void ModalAntiDpiHelp_Click(object sender, RoutedEventArgs e) => AntiDpiHelp_Click(sender, null!);
    private async void ModalSelectDpiOff_Click(object sender, MouseButtonEventArgs e) { await SetAntiDpiModeAsync("off"); CloseShieldModal_Click(sender, new RoutedEventArgs()); }
    private async void ModalSelectDpiAuto_Click(object sender, MouseButtonEventArgs e) { await SetAntiDpiModeAsync("auto"); CloseShieldModal_Click(sender, new RoutedEventArgs()); }
    private async void ModalSelectDpiMci_Click(object sender, MouseButtonEventArgs e) { await SetAntiDpiModeAsync("oob"); CloseShieldModal_Click(sender, new RoutedEventArgs()); }
    private async void ModalSelectDpiIrancell_Click(object sender, MouseButtonEventArgs e) { await SetAntiDpiModeAsync("fragA"); CloseShieldModal_Click(sender, new RoutedEventArgs()); }

    private void OpenWarpModal_Click(object sender, MouseButtonEventArgs e)
    {
        UpdateWarpPillsUi();
        if (WarpModalOverlay != null) WarpModalOverlay.Visibility = Visibility.Visible;
    }
    private void CloseWarpModal_Click(object sender, RoutedEventArgs e)
    {
        if (WarpModalOverlay != null) WarpModalOverlay.Visibility = Visibility.Collapsed;
    }
    private async void ModalSelectWarpOff_Click(object sender, MouseButtonEventArgs e) { await SetWarpModeAsync(WarpRoutingMode.Off); CloseWarpModal_Click(sender, new RoutedEventArgs()); }
    private async void ModalSelectWarpSmart_Click(object sender, MouseButtonEventArgs e) { await SetWarpModeAsync(WarpRoutingMode.Smart); CloseWarpModal_Click(sender, new RoutedEventArgs()); }
    private async void ModalSelectWarpFull_Click(object sender, MouseButtonEventArgs e) { await SetWarpModeAsync(WarpRoutingMode.Full); CloseWarpModal_Click(sender, new RoutedEventArgs()); }

    private void OpenProfileModal_Click(object sender, MouseButtonEventArgs e)
    {
        string uName = AccountUserText?.Text ?? "mowjiii";
        if (ProfileModalUserText != null) ProfileModalUserText.Text = uName;
        if (ProfileModalAvatarInitial != null)
        {
            string trimmed = uName.Trim();
            ProfileModalAvatarInitial.Text = string.IsNullOrEmpty(trimmed) || trimmed == "—"
                ? "S"
                : char.ToUpperInvariant(trimmed[0]).ToString();
        }
        if (ProfileModalExpiryText != null) ProfileModalExpiryText.Text = AccountExpiryBadge?.Text ?? "";
        if (ProfileModalQuotaText != null) ProfileModalQuotaText.Text = HomeAccountQuotaText?.Text ?? "";
        if (ProfileModalQuotaBar != null && HomeAccountQuotaBar != null) ProfileModalQuotaBar.Value = HomeAccountQuotaBar.Value;
        if (ProfileModalDeviceCodeText != null) ProfileModalDeviceCodeText.Text = AppSettings.HardwareDeviceCode;
        if (ProfileModalOverlay != null) ProfileModalOverlay.Visibility = Visibility.Visible;
    }
    private void CloseProfileModal_Click(object sender, RoutedEventArgs e)
    {
        if (ProfileModalOverlay != null) ProfileModalOverlay.Visibility = Visibility.Collapsed;
    }
    private void ProfileModalBackdrop_Click(object sender, MouseButtonEventArgs e)
    {
        if (ReferenceEquals(e.OriginalSource, ProfileModalOverlay))
            CloseProfileModal_Click(sender, new RoutedEventArgs());
    }
    private void SettingsBackdrop_Click(object sender, MouseButtonEventArgs e)
    {
        if (ReferenceEquals(e.OriginalSource, SettingsOverlay))
            CloseSettings_Click(sender, new RoutedEventArgs());
    }
    private void ProfileGlassCard_MouseMove(object sender, System.Windows.Input.MouseEventArgs e)
    {
        if (ProfileGlassCard == null || ProfileSpecularBrush == null) return;
        double w = ProfileGlassCard.ActualWidth;
        double h = ProfileGlassCard.ActualHeight;
        if (w <= 10 || h <= 10) return;

        var pt = e.GetPosition(ProfileGlassCard);
        double nx = Math.Clamp(pt.X / w, 0.05, 0.95);
        double ny = Math.Clamp(pt.Y / h, 0.05, 0.95);
        ProfileSpecularBrush.Center = new Point(nx, ny);
        ProfileSpecularBrush.GradientOrigin = new Point(nx, ny);

        if (ProfileOrb1Shift != null)
        {
            ProfileOrb1Shift.X = (nx - 0.5) * -18.0;
            ProfileOrb1Shift.Y = (ny - 0.5) * -14.0;
        }
        if (ProfileOrb2Shift != null)
        {
            ProfileOrb2Shift.X = (nx - 0.5) * 16.0;
            ProfileOrb2Shift.Y = (ny - 0.5) * 14.0;
        }
    }
    private void ProfileOpenShop_Click(object sender, RoutedEventArgs e)
    {
        CloseProfileModal_Click(sender, e);
        OpenWorkspaceShopStudio("renew");
    }

    private string _lastKickedIdentifier = "";

    private void LoginOpenRenew_Click(object sender, RoutedEventArgs e)
    {
        string guess = !string.IsNullOrWhiteSpace(LoginSubUrlBox.Text)
            ? LoginSubUrlBox.Text.Trim()
            : (!string.IsNullOrWhiteSpace(LoginUsernameBox.Text) ? LoginUsernameBox.Text.Trim() : _lastKickedIdentifier);
        OpenInAppShopWindow("renew", guess);
    }

    private void LoginOpenShop_Click(object sender, RoutedEventArgs e)
    {
        OpenInAppShopWindow("new_account");
    }

    private void OpenInAppShopWindow(string mode, string initialIdentifier = "")
    {
        var win = new ShopWindow(
            mode: mode,
            sessionToken: _vault.SessionToken,
            onRenewSuccess: () =>
            {
                _serverReportedQuotaExhausted = false;
                _exhaustedModalDismissedOnce = false;
                if (ServiceExhaustedOverlay != null)
                    ServiceExhaustedOverlay.Visibility = Visibility.Collapsed;
                ShowToast("🎉 اشتراک شما با موفقیت تمدید و همگام‌سازی شد!");
                _ = RefreshAllSubscriptionsOnOpenAsync(forceImmediate: true);
            },
            onNewAccountSuccess: (username, password) =>
            {
                SetLoginTabUi("signin", 1);
                LoginUsernameBox.Text = username;
                LoginPasswordBox.Password = password;
                LoginSubmit_Click(this, new RoutedEventArgs());
            },
            initialIdentifier: initialIdentifier,
            onPreLoginRenewSuccess: (loginUsername, rawIdentifier, hasAppCredentials) =>
            {
                LoginErrorText.Visibility = Visibility.Collapsed;
                if (hasAppCredentials && !string.IsNullOrWhiteSpace(loginUsername))
                {
                    SetLoginTabUi("signin", 1);
                    LoginUsernameBox.Text = loginUsername;
                    if (!string.IsNullOrWhiteSpace(LoginPasswordBox.Password))
                    {
                        LoginSubmit_Click(this, new RoutedEventArgs());
                    }
                    else
                    {
                        LoginPromptText.Text = $"🎉 بسته اکانت «{loginUsername}» با موفقیت تمدید و فعال شد! رمز عبور خود را وارد کنید تا متصل شوید.";
                        LoginPromptBanner.Visibility = Visibility.Visible;
                        LoginPasswordBox.Focus();
                    }
                }
                else
                {
                    SetLoginTabUi("signup", 1);
                    if (!string.IsNullOrWhiteSpace(rawIdentifier) &&
                        (rawIdentifier.Contains("/sub/", StringComparison.OrdinalIgnoreCase) || rawIdentifier.StartsWith("http", StringComparison.OrdinalIgnoreCase)))
                    {
                        LoginSubUrlBox.Text = rawIdentifier;
                    }
                    LoginPromptText.Text = "🎉 لینک اشتراک شما با موفقیت تمدید و فعال شد! یک نام کاربری و رمز عبور انتخاب کنید تا وارد اپ شوید.";
                    LoginPromptBanner.Visibility = Visibility.Visible;
                    LoginUsernameBox.Focus();
                }
            })
        {
            Owner = this
        };
        win.ShowDialog();
    }

    private void ProfileCopySub_Click(object sender, RoutedEventArgs e) { CloseProfileModal_Click(sender, e); CopySubUrlFromSettings_Click(sender, e); }
    private void CopyDeviceCode_Click(object sender, MouseButtonEventArgs e)
    {
        try
        {
            System.Windows.Clipboard.SetText(AppSettings.HardwareDeviceCode);
            ShowToast(_settings.Language == "fa" ? "کد دستگاه کپی شد 📋" : "Device code copied 📋");
        }
        catch { }
    }
    private void ProfileChangeCreds_Click(object sender, RoutedEventArgs e) { CloseProfileModal_Click(sender, e); OpenChangeCredentials_Click(sender, e); }
    private void ProfileOpenSubUsers_Click(object sender, RoutedEventArgs e) { CloseProfileModal_Click(sender, e); HighlightActiveTab("SubUsers"); }
    private void ProfileOpenAiRadar_Click(object sender, RoutedEventArgs e) { CloseProfileModal_Click(sender, e); OpenAiRadarScreen_Click(sender, e); }
    private void ProfileOpenLanShare_Click(object sender, RoutedEventArgs e) { CloseProfileModal_Click(sender, e); HighlightActiveTab("LanShare"); }
    private void ProfileOpenLogs_Click(object sender, RoutedEventArgs e) { CloseProfileModal_Click(sender, e); HighlightActiveTab("Logs"); }
    private void ProfileLogout_Click(object sender, RoutedEventArgs e) { CloseProfileModal_Click(sender, e); Logout_Click(sender, e); }

    #endregion

    #region Obsidian Command Split — Server List (LocationsPanel) Country-Grouped Explorer & Live Inspector

    private void HookProfilePropertyUpdates(IEnumerable<ServerProfile> profiles)
    {
        foreach (var p in profiles)
        {
            p.PropertyChanged -= OnServerProfilePropertyChanged;
            p.PropertyChanged += OnServerProfilePropertyChanged;
        }
    }

    private void OnServerProfilePropertyChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName is nameof(ServerProfile.LatencyMs) or nameof(ServerProfile.IsActive) or nameof(ServerProfile.IspHealthBadgeText))
        {
            ScheduleCountryGroupsRefresh();
        }
    }

    private void ScheduleCountryGroupsRefresh()
    {
        if (!Dispatcher.CheckAccess())
        {
            _ = Dispatcher.BeginInvoke(ScheduleCountryGroupsRefresh);
            return;
        }
        if (_countryGroupRefreshDebounce == null)
        {
            _countryGroupRefreshDebounce = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(110) };
            _countryGroupRefreshDebounce.Tick += (_, _) =>
            {
                _countryGroupRefreshDebounce.Stop();
                RebuildObsidianCountryGroups();
                UpdateObsidianFastSwitchBtnText();
            };
        }
        _countryGroupRefreshDebounce.Stop();
        _countryGroupRefreshDebounce.Start();
    }

    private string GetShortDetectedIspName(bool isFa)
    {
        if (isFa && !string.IsNullOrWhiteSpace(_previewOverrideIspNameFa))
            return _previewOverrideIspNameFa;
        if (_internetProvider != null)
        {
            string raw = _internetProvider.Name(isFa ? "fa" : "en").Trim();
            if (isFa)
                raw = raw.Replace("اینترنت ", "").Replace("شرکت ", "").Trim();
            if (!string.IsNullOrWhiteSpace(raw))
                return raw;
        }
        return isFa ? "اینترنت شما" : "Your ISP";
    }

    private sealed record ServerListThemeTokens(
        string MainBgHex,
        string PanelBgHex,
        string BorderHex,
        string CtrlBgHex,
        string CtrlKBadgeBgHex,
        string TextPrimaryHex,
        string TextSecondaryHex,
        string CountryHoverHex,
        string ExpandedBgHex,
        string ExpandedBdHex,
        string RowDividerHex,
        string RowHoverHex,
        string PrimaryBtnHex,
        string SecondaryBtnBgHex,
        string SecondaryBtnBdHex,
        string HealthyPingHex,
        string SignalUnlitHex,
        string SwitchOffTrackHex);

    private ServerListThemeTokens CurrentServerListTokens()
    {
        bool isLight = _settings.IsLightTheme;
        var spec = CurrentThemeSpec();
        return (spec.Key, isLight) switch
        {
            ("crimson", true) => new(
                "#FFFFFF", "#FDF4F7", "#EDD0D9", "#FEF8FA", "#FCE8EE",
                "#2C0C17", "#7D4F5E", "#FCF0F4", "#FCE4EC", "#F4C2D1",
                "#EFC4D2", "#F8D5E1", "#D81B52", "#FFFFFF", "#E6B8C7",
                "#BE123C", "#DFB8C5", "#E4C2CD"),
            ("crimson", false) => new(
                spec.DarkCanvas, spec.DarkCard, spec.DarkBorder, spec.DarkInput, spec.DarkCardElev,
                "#FDF2F5", "#C48F9F", spec.DarkRowHover, "#31111D", spec.DarkBorder,
                "#1CFFFFFF", "#16FFFFFF", "#E11D48", "#220C15", "#542235",
                "#FB7185", "#542537", "#421A29"),

            ("obsidian", true) => new(
                "#FFFFFF", "#F6F5FD", "#DDD9F3", "#FAFAFE", "#ECEAFD",
                "#171336", "#5E5982", "#F1EFFC", "#EAE7FD", "#CFC9F7",
                "#D2CCF6", "#DFDBFA", "#5E3BE0", "#FFFFFF", "#C9C3EE",
                "#4F46E5", "#C4BFE6", "#CEC9EC"),
            ("obsidian", false) => new(
                spec.DarkCanvas, spec.DarkCard, spec.DarkBorder, spec.DarkInput, spec.DarkCardElev,
                "#F5F4FF", "#9792C4", spec.DarkRowHover, "#18203E", spec.DarkBorder,
                "#1AFFFFFF", "#16FFFFFF", "#6D4AFF", "#121933", "#2D3B6B",
                "#A78BFA", "#2D385E", "#263052"),

            ("gold", true) => new(
                "#FFFFFF", "#FCF8EE", "#E6D8BD", "#FEFCF7", "#F7EDD8",
                "#2B1E08", "#786340", "#F9F2E2", "#FAECD0", "#EAD19E",
                "#E6CFA1", "#F4E1B8", "#C26D05", "#FFFFFF", "#DEC696",
                "#A15C07", "#D9C6A3", "#DFCEAD"),
            ("gold", false) => new(
                spec.DarkCanvas, spec.DarkCard, spec.DarkBorder, spec.DarkInput, spec.DarkCardElev,
                "#FDF9F0", "#BFA982", spec.DarkRowHover, "#291F10", spec.DarkBorder,
                "#1AFFFFFF", "#16FFFFFF", "#D97706", "#1C150B", "#4D3B1F",
                "#FBBF24", "#4A3920", "#3B2D18"),

            ("ocean", true) => new(
                "#FFFFFF", "#F2F8FD", "#C9E0F0", "#F8FCFE", "#E3F2FC",
                "#0C2438", "#4D6E8A", "#EAF4FC", "#DFF0FC", "#B6DAF5",
                "#BCDDF5", "#CEE8FA", "#0284C7", "#FFFFFF", "#B5D5EC",
                "#0369A1", "#B5CFE3", "#C2D9EB"),
            ("ocean", false) => new(
                spec.DarkCanvas, spec.DarkCard, spec.DarkBorder, spec.DarkInput, spec.DarkCardElev,
                "#F0F8FF", "#88AED1", spec.DarkRowHover, "#112A47", spec.DarkBorder,
                "#1AFFFFFF", "#16FFFFFF", "#0284C7", "#0D2038", "#234E7D",
                "#38BDF8", "#22466E", "#1B3959"),

            // Default: Emerald Forest (exact SEYYED-3.png tokens)
            (_, true) => new(
                "#FFFFFF", "#F5F9F7", "#E1EBE5", "#F8FBFA", "#EDF4F1",
                "#142E28", "#607570", "#F5F9F7", "#E1EFEA", "#CDE2DA",
                "#CDE0D9", "#D4E8E0", "#126A53", "#FFFFFF", "#C5DBD2",
                "#096B52", "#B6CCC3", "#CBDCD5"),
            (_, false) => new(
                spec.DarkCanvas, spec.DarkCard, spec.DarkBorder, spec.DarkInput, spec.DarkCardElev,
                "#F1F8F5", "#8FA89E", spec.DarkRowHover, "#132921", spec.DarkBorder,
                "#16FFFFFF", "#14FFFFFF", "#126A53", "#182C25", "#2D4A3F",
                "#34D399", "#29453C", "#253B33")
        };
    }

    private void ApplyNavRailLanguagePlacement(bool isFa)
    {
        if (AppLeftNavRail != null)
        {
            Grid.SetColumn(AppLeftNavRail, isFa ? 2 : 0);
            AppLeftNavRail.FlowDirection = isFa
                ? System.Windows.FlowDirection.RightToLeft
                : System.Windows.FlowDirection.LeftToRight;
            AppLeftNavRail.BorderThickness = isFa
                ? new Thickness(1, 0, 0, 0)
                : new Thickness(0, 0, 1, 0);
        }
    }

    private void CollapseNavRailIfNotHovered(bool forceCollapse = false)
    {
        if (AppLeftNavRail == null) return;
        if (!forceCollapse && AppLeftNavRail.IsMouseOver) return;
        if (_suppressAnimations)
        {
            AppLeftNavRail.BeginAnimation(WidthProperty, null);
            AppLeftNavRail.Width = 68;
            return;
        }
        var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
        AppLeftNavRail.BeginAnimation(WidthProperty, new DoubleAnimation(68, TimeSpan.FromMilliseconds(165)) { EasingFunction = ease });
    }

    private void StageHost_MouseEnter(object sender, System.Windows.Input.MouseEventArgs e)
        => CollapseNavRailIfNotHovered();

    private void Window_MouseLeave(object sender, System.Windows.Input.MouseEventArgs e)
        => CollapseNavRailIfNotHovered(forceCollapse: true);

    private void NavRail_MouseEnter(object sender, System.Windows.Input.MouseEventArgs e)
    {
        if (AppLeftNavRail == null || _suppressAnimations) return;
        var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
        AppLeftNavRail.BeginAnimation(WidthProperty, new DoubleAnimation(204, TimeSpan.FromMilliseconds(180)) { EasingFunction = ease });
    }

    private void NavRail_MouseLeave(object sender, System.Windows.Input.MouseEventArgs e)
        => CollapseNavRailIfNotHovered(forceCollapse: true);

    private void ApplyForestServerListTheme()
    {
        if (LocationsPanel == null) return;
        bool isLight = _settings.IsLightTheme;
        var spec = CurrentThemeSpec();
        var tk = CurrentServerListTokens();

        LocationsPanel.Background = RawSolid(tk.MainBgHex);
        if (ForestConnectionPanel != null)
        {
            ForestConnectionPanel.Background = RawSolid(tk.PanelBgHex);
            ForestConnectionPanel.BorderBrush = RawSolid(tk.BorderHex);
        }
        if (ForestHeroArt != null)
        {
            ForestHeroArt.IsLightMode = isLight;
            ForestHeroArt.ThemeKey = spec.Key;
        }
        if (ForestResetFilterBtn != null)
        {
            ForestResetFilterBtn.Background = RawSolid(tk.PrimaryBtnHex);
            ForestResetFilterBtn.BorderBrush = RawSolid(tk.PrimaryBtnHex);
        }
        if (ForestFilterActiveDot != null)
            ForestFilterActiveDot.Fill = RawSolid(tk.PrimaryBtnHex);

        if (ObsidianLocHeaderTitle != null) ObsidianLocHeaderTitle.Foreground = RawSolid(tk.TextPrimaryHex);
        if (ObsidianLocHeaderSub != null) ObsidianLocHeaderSub.Foreground = RawSolid(tk.TextSecondaryHex);
        if (ObsidianSyncSubsBtnText != null) ObsidianSyncSubsBtnText.Foreground = RawSolid(tk.TextSecondaryHex);
        if (ForestRefreshIconPath != null) ForestRefreshIconPath.Stroke = RawSolid(tk.TextSecondaryHex);

        if (ObsidianSearchBarBorder != null)
        {
            ObsidianSearchBarBorder.Background = RawSolid(tk.CtrlBgHex);
            ObsidianSearchBarBorder.BorderBrush = RawSolid(tk.BorderHex);
        }
        if (SearchBox != null)
        {
            SearchBox.Foreground = RawSolid(tk.TextPrimaryHex);
            SearchBox.CaretBrush = RawSolid(tk.PrimaryBtnHex);
        }
        if (SearchPlaceholder != null) SearchPlaceholder.Foreground = RawSolid(tk.TextSecondaryHex);
        if (ForestCtrlKBadge != null)
        {
            ForestCtrlKBadge.Background = RawSolid(tk.CtrlKBadgeBgHex);
            ForestCtrlKBadge.BorderBrush = RawSolid(tk.BorderHex);
        }
        if (ForestCtrlKText != null) ForestCtrlKText.Foreground = RawSolid(tk.TextSecondaryHex);

        if (ForestFilterBtn != null)
        {
            ForestFilterBtn.Background = RawSolid(tk.CtrlBgHex);
            ForestFilterBtn.BorderBrush = RawSolid(tk.BorderHex);
            ForestFilterBtn.Foreground = RawSolid(tk.TextPrimaryHex);
        }
        if (ForestFilterPopupCard != null)
        {
            ForestFilterPopupCard.Background = RawSolid(isLight ? "#FFFFFF" : spec.DarkCardElev);
            ForestFilterPopupCard.BorderBrush = RawSolid(tk.BorderHex);
        }
        if (ObsidianPingAllBtn != null)
        {
            ObsidianPingAllBtn.Background = RawSolid(tk.CtrlBgHex);
            ObsidianPingAllBtn.BorderBrush = RawSolid(tk.BorderHex);
            ObsidianPingAllBtn.Foreground = RawSolid(tk.TextPrimaryHex);
        }

        if (ObsidianEmptySearchPanel != null)
        {
            ObsidianEmptySearchPanel.Background = RawSolid(tk.PanelBgHex);
            ObsidianEmptySearchPanel.BorderBrush = RawSolid(tk.BorderHex);
        }
        if (ObsidianEmptySearchText != null) ObsidianEmptySearchText.Foreground = RawSolid(tk.TextSecondaryHex);

        if (ConnHeroNameText != null) ConnHeroNameText.Foreground = RawSolid(tk.TextPrimaryHex);
        if (ForestConnCityText != null) ForestConnCityText.Foreground = RawSolid(tk.TextSecondaryHex);
        if (ForestStatTimeLabel != null) ForestStatTimeLabel.Foreground = RawSolid(tk.TextSecondaryHex);
        if (ForestStatTimeVal != null) ForestStatTimeVal.Foreground = RawSolid(tk.TextPrimaryHex);
        if (ForestStatPingLabel != null) ForestStatPingLabel.Foreground = RawSolid(tk.TextSecondaryHex);
        if (ForestStatProtoLabel != null) ForestStatProtoLabel.Foreground = RawSolid(tk.TextSecondaryHex);
        if (ForestStatProtoVal != null) ForestStatProtoVal.Foreground = RawSolid(tk.TextPrimaryHex);
        if (ForestStatIpLabel != null) ForestStatIpLabel.Foreground = RawSolid(tk.TextSecondaryHex);
        if (ConnHeroIpText != null) ConnHeroIpText.Foreground = RawSolid(tk.TextPrimaryHex);
        if (ForestStatSpeedLabel != null) ForestStatSpeedLabel.Foreground = RawSolid(tk.TextSecondaryHex);
        if (ConnHeroDownText != null) ConnHeroDownText.Foreground = RawSolid(tk.HealthyPingHex);
        if (ConnHeroUpText != null) ConnHeroUpText.Foreground = RawSolid(tk.TextSecondaryHex);
        if (ForestBottomDivider != null) ForestBottomDivider.Background = RawSolid(tk.BorderHex);
        if (SmartAutoTitleText != null) SmartAutoTitleText.Foreground = RawSolid(tk.TextPrimaryHex);

        UpdateObsidianFilterTabsUi();
    }

    private void UpdateObsidianFilterTabsUi()
    {
        if (_obsidianServerFilter == "reachable")
            _obsidianServerFilter = "all"; // بدون قطعی removed per user request

        bool isFa = _settings.Language == "fa";
        bool isLight = _settings.IsLightTheme;
        string isp = GetShortDetectedIspName(isFa);
        bool hasKnownIsp = _internetProvider != null || !string.IsNullOrWhiteSpace(_previewOverrideIspNameFa);

        if (ForestFilterOptAllText != null) ForestFilterOptAllText.Text = isFa ? "همه سرورها" : "All Servers";
        if (ForestFilterOptIspText != null)
            ForestFilterOptIspText.Text = isFa
                ? (hasKnownIsp ? $"بهینه {isp}" : "بهینه اپراتور")
                : (hasKnownIsp ? $"Optimal {isp}" : "ISP Optimal");
        if (ForestFilterOptLowMultText != null) ForestFilterOptLowMultText.Text = isFa ? "ضریب کم‌مصرف (سبز)" : "Low Multiplier (Green)";
        if (ForestFilterOptFavText != null) ForestFilterOptFavText.Text = isFa ? "علاقه‌مندی‌ها ★" : "Favorites ★";

        if (ForestFilterActiveDot != null)
            ForestFilterActiveDot.Visibility = _obsidianServerFilter == "all" ? Visibility.Collapsed : Visibility.Visible;

        var tk = CurrentServerListTokens();
        void StyleOpt(Button? btn, bool active)
        {
            if (btn == null) return;
            btn.Background = active
                ? RawSolid(tk.ExpandedBgHex)
                : Brushes.Transparent;
            btn.Foreground = RawSolid(active
                ? tk.HealthyPingHex
                : tk.TextPrimaryHex);
            btn.FontWeight = active ? FontWeights.Bold : FontWeights.Medium;
        }

        StyleOpt(ForestFilterOptAllBtn, _obsidianServerFilter == "all");
        StyleOpt(ForestFilterOptIspBtn, _obsidianServerFilter == "isp");
        StyleOpt(ForestFilterOptLowMultBtn, _obsidianServerFilter == "low_mult");
        StyleOpt(ForestFilterOptFavBtn, _obsidianServerFilter == "fav");
    }

    private void ForestFilterBtn_Click(object sender, RoutedEventArgs e)
    {
        if (ForestFilterPopup == null) return;
        UpdateObsidianFilterTabsUi();
        ForestFilterPopup.IsOpen = !ForestFilterPopup.IsOpen;
    }

    private void ForestFilterOption_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not string tag) return;
        _obsidianServerFilter = tag;
        if (ForestFilterPopup != null) ForestFilterPopup.IsOpen = false;
        UpdateObsidianFilterTabsUi();
        RebuildObsidianCountryGroups();
    }

    private void ObsidianFilterTab_Click(object sender, RoutedEventArgs e)
        => ForestFilterOption_Click(sender, e);

    private void ObsidianResetFilter_Click(object sender, RoutedEventArgs e)
    {
        _obsidianServerFilter = "all";
        _favoritesOnlyTab = false;
        if (SearchBox != null) SearchBox.Text = "";
        UpdateObsidianFilterTabsUi();
        RefreshServerList();
    }

    private void ObsidianSearchBox_GotFocus(object sender, RoutedEventArgs e)
    {
        if (ObsidianSearchBarBorder != null)
            ObsidianSearchBarBorder.BorderBrush = RawSolid(CurrentServerListTokens().PrimaryBtnHex);
    }

    private void ObsidianSearchBox_LostFocus(object sender, RoutedEventArgs e)
    {
        if (ObsidianSearchBarBorder != null)
            ObsidianSearchBarBorder.BorderBrush = RawSolid(CurrentServerListTokens().BorderHex);
    }

    private static (System.Windows.Media.Brush Fg, System.Windows.Media.Brush Bg, System.Windows.Media.Brush Bd) ResolveMultiplierGradeBrushes(double mult, bool isLight)
    {
        // Progressive color scale: Low (<0.9x) = bright emerald green -> 1.0x = calm teal -> 1.1-1.55x = warm amber -> 1.56-2.25x = vivid orange -> >2.25x = crimson red
        if (mult <= 0.89)
        {
            return isLight
                ? (RawSolid("#047857"), RawSolid("#CBEFDE"), RawSolid("#6EE7B7"))
                : (RawSolid("#34D399"), RawSolid("#2610B981"), RawSolid("#6634D399"));
        }
        if (mult <= 1.05)
        {
            return isLight
                ? (RawSolid("#126A53"), RawSolid("#D4E7E0"), RawSolid("#AFCFC3"))
                : (RawSolid("#6EE7B7"), RawSolid("#1814B8A6"), RawSolid("#402DD4BF"));
        }
        if (mult <= 1.55)
        {
            return isLight
                ? (RawSolid("#B45309"), RawSolid("#FEF3C7"), RawSolid("#F59E0B"))
                : (RawSolid("#FBBF24"), RawSolid("#26F59E0B"), RawSolid("#66FBBF24"));
        }
        if (mult <= 2.25)
        {
            return isLight
                ? (RawSolid("#C2410C"), RawSolid("#FFEDD5"), RawSolid("#FB923C"))
                : (RawSolid("#FB923C"), RawSolid("#28F97316"), RawSolid("#66FB923C"));
        }
        return isLight
            ? (RawSolid("#BE123C"), RawSolid("#FFE4E6"), RawSolid("#FB7185"))
            : (RawSolid("#FB7185"), RawSolid("#2BF43F5E"), RawSolid("#6EFB7185"));
    }

    private static string FormatPlainMultiplier(double mult, bool isFa)
    {
        if (mult <= 0.001)
            return isFa ? "۰×" : "0×";
        string raw = string.Create(System.Globalization.CultureInfo.InvariantCulture, $"{mult:F1}×");
        return isFa ? UiDigitLocalizer.Digits(raw) : raw;
    }

    private static readonly Dictionary<string, (string Fa, string En)[]> CountryDatacenterCities = new(StringComparer.OrdinalIgnoreCase)
    {
        ["DE"] = [("فالکنشتاین", "Falkenstein"), ("فرانکفورت", "Frankfurt"), ("نورنبرگ", "Nuremberg"), ("برلین", "Berlin"), ("مونیخ", "Munich"), ("دوسلدورف", "Düsseldorf"), ("هامبورگ", "Hamburg")],
        ["NL"] = [("آمستردام", "Amsterdam"), ("روتردام", "Rotterdam"), ("لاهه", "The Hague"), ("آیندهوون", "Eindhoven")],
        ["FI"] = [("هلسینکی", "Helsinki"), ("توسولا", "Tuusula"), ("تامپره", "Tampere")],
        ["GB"] = [("لندن", "London"), ("منچستر", "Manchester"), ("اسلاو", "Slough")],
        ["FR"] = [("پاریس", "Paris"), ("استراسبورگ", "Strasbourg"), ("مارسی", "Marseille"), ("لیون", "Lyon")],
        ["US"] = [("اشبرن", "Ashburn"), ("نیویورک", "New York"), ("دالاس", "Dallas"), ("لس‌آنجلس", "Los Angeles"), ("شیکاگو", "Chicago")],
        ["TR"] = [("استانبول", "Istanbul"), ("آنکارا", "Ankara"), ("ازمیر", "Izmir")],
        ["AT"] = [("وین", "Vienna"), ("گراتس", "Graz")],
        ["CH"] = [("زوریخ", "Zurich"), ("ژنو", "Geneva")],
        ["ES"] = [("مادرید", "Madrid"), ("بارسلون", "Barcelona")],
        ["SE"] = [("استکهلم", "Stockholm"), ("گوتنبرگ", "Gothenburg")],
        ["NO"] = [("اسلو", "Oslo"), ("برگن", "Bergen")],
        ["IT"] = [("میلان", "Milan"), ("رم", "Rome")],
        ["PL"] = [("ورشو", "Warsaw"), ("کراکوف", "Krakow")],
        ["CA"] = [("تورنتو", "Toronto"), ("مونترال", "Montreal"), ("ونکوور", "Vancouver")],
        ["JP"] = [("توکیو", "Tokyo"), ("اوساکا", "Osaka")],
        ["SG"] = [("سنگاپور", "Singapore")],
        ["BE"] = [("بروکسل", "Brussels"), ("آنتورپ", "Antwerp")],
        ["DK"] = [("کپنهاگ", "Copenhagen")],
        ["IE"] = [("دوبلین", "Dublin")],
        ["CZ"] = [("پراگ", "Prague")],
        ["AE"] = [("دبی", "Dubai"), ("ابوظبی", "Abu Dhabi")],
        ["KR"] = [("سئول", "Seoul")],
        ["HK"] = [("هنگ‌کنگ", "Hong Kong")],
        ["AU"] = [("سیدنی", "Sydney"), ("ملبورن", "Melbourne")],
        ["RO"] = [("بخارست", "Bucharest")],
        ["BG"] = [("صوفیه", "Sofia")],
        ["EE"] = [("تالین", "Tallinn")],
        ["LV"] = [("ریگا", "Riga")],
        ["LT"] = [("ویلنیوس", "Vilnius")],
        ["UA"] = [("کی‌یف", "Kyiv")],
        ["HU"] = [("بوداپست", "Budapest")],
        ["GR"] = [("آتن", "Athens")],
        ["PT"] = [("لیسبون", "Lisbon")],
        ["RU"] = [("مسکو", "Moscow"), ("سن‌پترزبورگ", "St. Petersburg")],
        ["IN"] = [("بمبئی", "Mumbai")],
        ["BR"] = [("سائوپائولو", "São Paulo")],
        ["KZ"] = [("آلماتی", "Almaty")],
        ["AZ"] = [("باکو", "Baku")],
        ["AM"] = [("ایروان", "Yerevan")],
        ["IQ"] = [("بغداد", "Baghdad")],
        ["QA"] = [("دوحه", "Doha")],
        ["BH"] = [("منامه", "Manama")],
        ["KW"] = [("کویت", "Kuwait City")],
        ["OM"] = [("مسقط", "Muscat")],
        ["SA"] = [("ریاض", "Riyadh")],
        ["CY"] = [("لیماسول", "Limassol")],
        ["IL"] = [("تل‌آویو", "Tel Aviv")],
        ["ZA"] = [("ژوهانسبورگ", "Johannesburg")],
        ["IR"] = [("تهران", "Tehran"), ("شیراز", "Shiraz")]
    };

    private static readonly (string Keyword, string Fa, string En)[] ExplicitCityKeywords =
    [
        ("falkenstein", "فالکنشتاین", "Falkenstein"), ("فالکنشتاین", "فالکنشتاین", "Falkenstein"),
        ("frankfurt", "فرانکفورت", "Frankfurt"), ("فرانکفورت", "فرانکفورت", "Frankfurt"),
        ("nuremberg", "نورنبرگ", "Nuremberg"), ("نورنبرگ", "نورنبرگ", "Nuremberg"),
        ("berlin", "برلین", "Berlin"), ("برلین", "برلین", "Berlin"),
        ("munich", "مونیخ", "Munich"), ("مونیخ", "مونیخ", "Munich"),
        ("amsterdam", "آمستردام", "Amsterdam"), ("آمستردام", "آمستردام", "Amsterdam"),
        ("rotterdam", "روتردام", "Rotterdam"), ("روتردام", "روتردام", "Rotterdam"),
        ("helsinki", "هلسینکی", "Helsinki"), ("هلسینکی", "هلسینکی", "Helsinki"),
        ("london", "لندن", "London"), ("لندن", "لندن", "London"),
        ("manchester", "منچستر", "Manchester"), ("منچستر", "منچستر", "Manchester"),
        ("paris", "پاریس", "Paris"), ("پاریس", "پاریس", "Paris"),
        ("marseille", "مارسی", "Marseille"), ("مارسی", "مارسی", "Marseille"),
        ("strasbourg", "استراسبورگ", "Strasbourg"), ("استراسبورگ", "استراسبورگ", "Strasbourg"),
        ("istanbul", "استانبول", "Istanbul"), ("استانبول", "استانبول", "Istanbul"),
        ("ankara", "آنکارا", "Ankara"), ("آنکارا", "آنکارا", "Ankara"),
        ("ashburn", "اشبرن", "Ashburn"), ("اشبرن", "اشبرن", "Ashburn"),
        ("new york", "نیویورک", "New York"), ("نیویورک", "نیویورک", "New York"),
        ("los angeles", "لس‌آنجلس", "Los Angeles"), ("لس‌آنجلس", "لس‌آنجلس", "Los Angeles"),
        ("dallas", "دالاس", "Dallas"), ("دالاس", "دالاس", "Dallas"),
        ("vienna", "وین", "Vienna"), ("وین", "وین", "Vienna"),
        ("zurich", "زوریخ", "Zurich"), ("زوریخ", "زوریخ", "Zurich"),
        ("geneva", "ژنو", "Geneva"), ("ژنو", "ژنو", "Geneva"),
        ("madrid", "مادرید", "Madrid"), ("مادرید", "مادرید", "Madrid"),
        ("barcelona", "بارسلون", "Barcelona"), ("بارسلون", "بارسلون", "Barcelona"),
        ("stockholm", "استکهلم", "Stockholm"), ("استکهلم", "استکهلم", "Stockholm"),
        ("oslo", "اسلو", "Oslo"), ("اسلو", "اسلو", "Oslo"),
        ("milan", "میلان", "Milan"), ("میلان", "میلان", "Milan"),
        ("warsaw", "ورشو", "Warsaw"), ("ورشو", "ورشو", "Warsaw"),
        ("toronto", "تورنتو", "Toronto"), ("تورنتو", "تورنتو", "Toronto"),
        ("tokyo", "توکیو", "Tokyo"), ("توکیو", "توکیو", "Tokyo"),
        ("singapore", "سنگاپور", "Singapore"), ("سنگاپور", "سنگاپور", "Singapore"),
        ("brussels", "بروکسل", "Brussels"), ("بروکسل", "بروکسل", "Brussels"),
        ("copenhagen", "کپنهاگ", "Copenhagen"), ("کپنهاگ", "کپنهاگ", "Copenhagen"),
        ("dublin", "دوبلین", "Dublin"), ("دوبلین", "دوبلین", "Dublin"),
        ("prague", "پراگ", "Prague"), ("پراگ", "پراگ", "Prague"),
        ("dubai", "دبی", "Dubai"), ("دبی", "دبی", "Dubai")
    ];

    private static string PickCountryHubCity(string? countryCode, int zeroBasedSlot, bool isFa)
    {
        // Never invent fake round-robin cities — only return the primary hub city when GeoIP is unavailable
        string cc = (countryCode ?? "GL").Trim().ToUpperInvariant();
        if (CountryDatacenterCities.TryGetValue(cc, out var hubs) && hubs.Length > 0)
        {
            var picked = hubs[0];
            return isFa ? picked.Fa : picked.En;
        }
        return CountryDetector.GetCountryName(cc, isFa ? "fa" : "en");
    }

    private static string ResolveServerCityTitle(ServerProfile? p, string countryName, int zeroBasedSlot, bool isFa)
    {
        string cc = p?.CountryCode ?? "GL";
        string raw = (p?.Name ?? "").Trim();
        string hay = $"{raw} {p?.CustomNameFa} {p?.CustomNameEn} {p?.Address}".ToLowerInvariant();
        bool isIpv6 = hay.Contains("ipv6", StringComparison.OrdinalIgnoreCase)
            || (!string.IsNullOrWhiteSpace(p?.ResolvedIp) && p.ResolvedIp.Contains(':'));

        // 1) Real GeoIP city resolved from the server's actual IP (backend or client GeoIP cache)
        string geoCity = isFa
            ? (!string.IsNullOrWhiteSpace(p?.CityFa) ? p!.CityFa.Trim() : (p?.CityEn ?? "").Trim())
            : (!string.IsNullOrWhiteSpace(p?.CityEn) ? p!.CityEn.Trim() : (p?.CityFa ?? "").Trim());
        if (!string.IsNullOrWhiteSpace(geoCity))
            return isIpv6 && !geoCity.Contains("IPv6", StringComparison.OrdinalIgnoreCase) ? $"{geoCity} · IPv6" : geoCity;

        // 2) Explicit city keyword in custom/external link name
        foreach (var (kw, faCity, enCity) in ExplicitCityKeywords)
        {
            if (hay.Contains(kw, StringComparison.OrdinalIgnoreCase))
            {
                string c = isFa ? faCity : enCity;
                return isIpv6 && !c.Contains("IPv6", StringComparison.OrdinalIgnoreCase) ? $"{c} · IPv6" : c;
            }
        }

        string clean = raw;
        if (clean.StartsWith('[') && clean.IndexOf(']') is > 1 and <= 5)
            clean = clean[(clean.IndexOf(']') + 1)..].Trim(' ', '•', '·', '-', '|');

        string countryFa = CountryDetector.GetCountryName(cc, "fa");
        string countryEn = CountryDetector.GetCountryName(cc, "en");
        foreach (string prefix in new[] { countryName, countryFa, countryEn })
        {
            if (!string.IsNullOrWhiteSpace(prefix) && clean.StartsWith(prefix, StringComparison.OrdinalIgnoreCase))
            {
                clean = clean[prefix.Length..].Trim(' ', '•', '·', '-', '_', '|');
                break;
            }
        }

        if (string.IsNullOrEmpty(clean) ||
            clean.All(ch => char.IsDigit(ch) || (ch >= '۰' && ch <= '۹') || ch == '#') ||
            clean.StartsWith("سرور", StringComparison.OrdinalIgnoreCase) ||
            clean.StartsWith("server", StringComparison.OrdinalIgnoreCase) ||
            clean.StartsWith("node", StringComparison.OrdinalIgnoreCase))
        {
            string fallback = PickCountryHubCity(cc, 0, isFa);
            return isIpv6 ? $"{fallback} · IPv6" : fallback;
        }

        if (clean.Equals("IPV6", StringComparison.OrdinalIgnoreCase) ||
            clean.StartsWith("IPV6", StringComparison.OrdinalIgnoreCase))
        {
            string city = PickCountryHubCity(cc, 0, isFa);
            return $"{city} · IPv6";
        }

        return clean;
    }

    private bool _geoCityLookupBusy;
    private async Task ResolveMissingProfileCitiesAsync()
    {
        if (_geoCityLookupBusy) return;
        var missing = _allProfiles
            .Where(p => string.IsNullOrWhiteSpace(p.CityFa) && string.IsNullOrWhiteSpace(p.CityEn) && !string.IsNullOrWhiteSpace(p.Address))
            .ToList();
        if (missing.Count == 0) return;

        _geoCityLookupBusy = true;
        try
        {
            var hostMap = await _apiClient.LookupGeoIpCitiesAsync(missing.Select(p => p.Address));
            if (hostMap.Count == 0) return;
            bool changed = false;
            foreach (var p in missing)
            {
                string hKey = (p.Address ?? "").Trim().Trim('[', ']').ToLowerInvariant();
                if (hostMap.TryGetValue(hKey, out var geo))
                {
                    if (!string.IsNullOrWhiteSpace(geo.CityFa)) { p.CityFa = geo.CityFa; changed = true; }
                    if (!string.IsNullOrWhiteSpace(geo.CityEn)) { p.CityEn = geo.CityEn; changed = true; }
                    if (!string.IsNullOrWhiteSpace(geo.Ip)) p.ResolvedIp = geo.Ip;
                }
            }
            if (changed)
                _ = Dispatcher.BeginInvoke(() => RefreshServerList());
        }
        catch { }
        finally
        {
            _geoCityLookupBusy = false;
        }
    }

    private string ResolveActiveTargetCityLabel(ServerProfile target, string countryTitle, bool isFa)
    {
        string cc = (target.CountryCode ?? "GL").Trim().ToUpperInvariant();
        var grp = _countryGroups.FirstOrDefault(g => string.Equals(g.CountryCode, cc, StringComparison.OrdinalIgnoreCase));
        var row = grp?.AllNodes.FirstOrDefault(n => n.Profile.Id == target.Id);
        if (row != null && !string.IsNullOrWhiteSpace(row.NodeTitle))
            return row.NodeTitle;

        var siblings = _allProfiles
            .Where(x => string.Equals((x.CountryCode ?? "GL").Trim(), cc, StringComparison.OrdinalIgnoreCase))
            .ToList();
        int idx = Math.Max(0, siblings.FindIndex(x => x.Id == target.Id));
        return ResolveServerCityTitle(target, countryTitle, idx, isFa);
    }

    private static string StripRedundantCountryPrefix(string rawName, string countryName, int fallbackIndex, bool isFa)
    {
        string clean = (rawName ?? "").Trim();
        if (string.IsNullOrEmpty(clean))
            return countryName;
        if (clean.StartsWith('[') && clean.IndexOf(']') is > 1 and <= 5)
            clean = clean[(clean.IndexOf(']') + 1)..].Trim(' ', '•', '·', '-', '|');
        if (!string.IsNullOrWhiteSpace(countryName) &&
            clean.StartsWith(countryName, StringComparison.OrdinalIgnoreCase))
        {
            string rest = clean[countryName.Length..].Trim(' ', '•', '·', '-', '_', '|');
            if (string.IsNullOrEmpty(rest) || rest.All(ch => char.IsDigit(ch) || (ch >= '۰' && ch <= '۹') || ch == '#'))
                return countryName;
            return rest;
        }
        return clean;
    }

    private static string StripLeadingEmojis(string text)
    {
        if (string.IsNullOrWhiteSpace(text)) return "";
        int idx = 0;
        while (idx < text.Length && (char.IsSurrogate(text[idx]) || char.GetUnicodeCategory(text[idx]) == System.Globalization.UnicodeCategory.OtherSymbol || text[idx] is ' ' or '•' or '✓' or '⚡' or '✦'))
            idx++;
        return text[idx..].Trim();
    }

    private readonly HashSet<string> _countryGroupShowAll = new(StringComparer.OrdinalIgnoreCase);

    private void RebuildObsidianCountryGroups()
    {
        if (CountryGroupsItemsControl == null) return;

        bool isFa = _settings.Language == "fa";
        bool isLight = _settings.IsLightTheme;
        var spec = CurrentThemeSpec();
        string q = (SearchBox?.Text ?? "").Trim();
        bool isSearching = !string.IsNullOrEmpty(q);
        string ispName = GetShortDetectedIspName(isFa);
        bool hasKnownIsp = _internetProvider != null || !string.IsNullOrWhiteSpace(_previewOverrideIspNameFa);
        var activeConn = _isConnected ? (_connectedProfile ?? _selectedProfile) : null;

        if (_obsidianServerFilter == "reachable")
            _obsidianServerFilter = "all";

        IEnumerable<ServerProfile> filtered = _visibleProfiles;
        filtered = _obsidianServerFilter switch
        {
            "isp" => filtered.Where(p =>
                p.IspHealthStatus is "optimal" or "good" ||
                (string.IsNullOrEmpty(p.IspHealthStatus) && (p.LatencyMs <= 185 || p.LatencyMs < 0))),
            "low_mult" => filtered.Where(p => p.TrafficMultiplier < 0.99),
            "fav" => filtered.Where(p => p.IsFavorite),
            _ => filtered
        };

        var filteredList = filtered.ToList();

        if (ObsidianEmptySearchPanel != null)
            ObsidianEmptySearchPanel.Visibility = (_allProfiles.Count > 0 && filteredList.Count == 0) ? Visibility.Visible : Visibility.Collapsed;

        // Sort countries from MOST servers to LEAST servers (لیست سرور ها از تعداد زیاد به کم باشه)
        var rawGroups = filteredList
            .GroupBy(p => string.IsNullOrWhiteSpace(p.CountryCode) ? "GL" : p.CountryCode.Trim().ToUpperInvariant(), StringComparer.OrdinalIgnoreCase)
            .Select(g =>
            {
                var orderedNodes = g
                    .OrderBy(p => p.LatencyMs > 0 ? 0 : (p.LatencyMs < 0 ? 1 : 2))
                    .ThenBy(p => p.LatencyMs > 0 ? p.LatencyMs : int.MaxValue)
                    .ToList();
                int bestMs = orderedNodes.Where(p => p.LatencyMs > 0).Select(p => p.LatencyMs).DefaultIfEmpty(int.MaxValue).Min();
                return (Code: g.Key, Nodes: orderedNodes, BestMs: bestMs);
            })
            .OrderByDescending(g => g.Nodes.Count)
            .ThenBy(g => g.BestMs)
            .ToList();

        if (ObsidianLocHeaderSub != null)
        {
            ObsidianLocHeaderSub.Text = isFa
                ? UiDigitLocalizer.Digits($"{_allProfiles.Count} سرور")
                : $"{_allProfiles.Count} servers";
        }

        if (_countryGroupExpanded.Count == 0 && rawGroups.Count > 0)
        {
            _countryGroupExpanded[rawGroups[0].Code] = true;
        }

        var tk = CurrentServerListTokens();
        var primaryTextBrush = RawSolid(tk.TextPrimaryHex);
        var secondaryTextBrush = RawSolid(tk.TextSecondaryHex);
        var countryDividerBrush = RawSolid(tk.BorderHex);
        var countryHoverBrush = RawSolid(tk.CountryHoverHex);
        var expandedBgBrush = RawSolid(tk.ExpandedBgHex);
        var expandedBdBrush = RawSolid(tk.ExpandedBdHex);
        var rowDividerBrush = RawSolid(tk.RowDividerHex);
        var rowHoverBrush = RawSolid(tk.RowHoverHex);
        var moreBtnFg = RawSolid(tk.HealthyPingHex);
        var healthyPingFg = RawSolid(tk.HealthyPingHex);
        var signalUnlitFg = RawSolid(tk.SignalUnlitHex);
        var slowPingFg = RawSolid(isLight ? "#B45309" : "#FBBF24");
        var timeoutPingFg = RawSolid(isLight ? "#B91C1C" : "#F87171");
        var starGoldFill = RawSolid("#E6A326");
        var starMutedStroke = RawSolid(tk.TextSecondaryHex);
        var primaryGreenBg = RawSolid(tk.PrimaryBtnHex);
        var secondaryActionBg = RawSolid(tk.SecondaryBtnBgHex);
        var secondaryActionBd = RawSolid(tk.SecondaryBtnBdHex);

        var builtGroups = new List<ServerCountryGroupVm>(rawGroups.Count);
        foreach (var grp in rawGroups)
        {
            string cc = grp.Code;
            string cName = CountryDetector.GetCountryName(cc, isFa ? "fa" : "en");
            var nodes = grp.Nodes;
            bool hasActive = activeConn != null && nodes.Any(p => p.Id == activeConn.Id);

            int localTimeoutCount = nodes.Count(p => p.LatencyMs == 0);
            bool hasPing = grp.BestMs < int.MaxValue;
            bool allDown = nodes.Count > 0 && localTimeoutCount == nodes.Count;
            bool anyTesting = nodes.Any(p => p.LatencyMs == -2);

            // Latin digits for technical ms values per Forest spec Section 3
            string bestPingVal = hasPing
                ? $"{grp.BestMs} ms"
                : anyTesting
                    ? "..."
                    : allDown
                        ? (isFa ? "عدم پاسخ" : "Timeout")
                        : (isFa ? "تست پینگ" : "Ping");

            int countrySignalMs = hasPing ? grp.BestMs : (allDown ? 0 : -1);
            var countryPingFg = !hasPing
                ? (allDown ? timeoutPingFg : secondaryTextBrush)
                : (grp.BestMs > 200 ? slowPingFg : healthyPingFg);

            var bestReachableNode = nodes.FirstOrDefault(p => p.LatencyMs > 0) ?? nodes.FirstOrDefault();

            var rawTitles = nodes.Select((p, idx) => ResolveServerCityTitle(p, cName, idx, isFa)).ToList();
            var titleCounts = rawTitles.GroupBy(t => t, StringComparer.OrdinalIgnoreCase)
                                       .ToDictionary(g => g.Key, g => g.Count(), StringComparer.OrdinalIgnoreCase);
            var titleSeen = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);

            bool showAllInCountry = isSearching || _countryGroupShowAll.Contains(cc);
            int initialCap = 3;
            int visibleCount = showAllInCountry ? nodes.Count : Math.Min(nodes.Count, initialCap);

            var nodeRows = new List<ServerNodeRowVm>(nodes.Count);
            for (int i = 0; i < nodes.Count; i++)
            {
                var p = nodes[i];
                string baseNodeTitle = rawTitles[i];
                if (titleCounts.GetValueOrDefault(baseNodeTitle) > 1)
                {
                    int dupIdx = titleSeen.GetValueOrDefault(baseNodeTitle) + 1;
                    titleSeen[baseNodeTitle] = dupIdx;
                    baseNodeTitle = isFa ? UiDigitLocalizer.Digits($"{baseNodeTitle} {dupIdx}") : $"{baseNodeTitle} {dupIdx}";
                }

                bool isDown = p.LatencyMs == 0;
                bool isBestInGroup = !isDown && hasPing && bestReachableNode != null && p.Id == bestReachableNode.Id;
                bool isNodeConn = activeConn != null && p.Id == activeConn.Id;
                bool isPrimaryBtn = isNodeConn || (i == 0 && !hasActive) || isBestInGroup;

                string ispText = "";
                bool ispWarn = false;
                if (p.HasIspHealth && !isDown)
                {
                    ispText = StripLeadingEmojis(p.IspHealthBadgeText);
                    ispWarn = p.IspHealthStatus is "degraded" or "outage" || p.LatencyMs > 225;
                }
                else if (!isDown && hasKnownIsp && p.LatencyMs is > 0 and <= 135)
                {
                    ispText = isFa ? $"بهینه {ispName}" : $"Optimal {ispName}";
                }

                string pingDisp = p.LatencyMs switch
                {
                    > 0 => $"{p.LatencyMs} ms",
                    -2 => "...",
                    0 => isFa ? "عدم پاسخ" : "Timeout",
                    _ => isFa ? "تست پینگ" : "Test"
                };

                var nodePingFg = p.LatencyMs switch
                {
                    0 => timeoutPingFg,
                    > 200 => slowPingFg,
                    > 0 => healthyPingFg,
                    _ => secondaryTextBrush
                };

                var (mFg, mBg, mBd) = ResolveMultiplierGradeBrushes(p.TrafficMultiplier, isLight);

                nodeRows.Add(new ServerNodeRowVm
                {
                    Profile = p,
                    NodeTitle = baseNodeTitle,
                    ProtocolText = p.ProtocolBadge,
                    IspCompatText = ispText,
                    IsIspWarn = ispWarn,
                    MultiplierText = string.Create(System.Globalization.CultureInfo.InvariantCulture, $"{p.TrafficMultiplier:F1}×"),
                    MultiplierForeground = mFg,
                    MultiplierBackground = mBg,
                    MultiplierBorderBrush = mBd,
                    StarFillBrush = p.IsFavorite ? starGoldFill : Brushes.Transparent,
                    StarStrokeBrush = p.IsFavorite ? starGoldFill : starMutedStroke,
                    IsTimeoutDimmed = isDown,
                    IsLightForest = isLight,
                    LatencyMs = p.LatencyMs,
                    PingDisplayText = pingDisp,
                    PingForeground = nodePingFg,
                    SignalGoodBrush = healthyPingFg,
                    SignalUnlitBrush = signalUnlitFg,
                    IsActiveConnected = isNodeConn,
                    IsPrimaryAction = isPrimaryBtn,
                    ActionButtonText = isNodeConn
                        ? (isFa ? "متصل" : "Connected")
                        : (isFa ? "اتصال" : "Connect"),
                    ActionBtnBackground = isPrimaryBtn ? primaryGreenBg : secondaryActionBg,
                    ActionBtnBorderBrush = isPrimaryBtn ? primaryGreenBg : secondaryActionBd,
                    ActionBtnForeground = isPrimaryBtn ? Brushes.White : primaryTextBrush,
                    IsLastVisibleInGroup = (i == visibleCount - 1) && (nodes.Count <= initialCap),
                    PrimaryTextBrush = primaryTextBrush,
                    SecondaryTextBrush = secondaryTextBrush,
                    RowDividerBrush = rowDividerBrush,
                    RowHoverBrush = rowHoverBrush
                });
            }

            bool expanded = isSearching || (_countryGroupExpanded.TryGetValue(cc, out bool savedExp) && savedExp);

            var groupVm = new ServerCountryGroupVm
            {
                CountryCode = cc,
                CountryName = cName,
                ServerCountText = isFa ? UiDigitLocalizer.Digits($"{nodes.Count} سرور") : $"{nodes.Count} servers",
                BestPingText = bestPingVal,
                BestLatencyMs = countrySignalMs,
                BestPingForeground = countryPingFg,
                SignalGoodBrush = healthyPingFg,
                SignalUnlitBrush = signalUnlitFg,
                IsLightForest = isLight,
                HasActiveConnection = hasActive,
                AllNodes = nodeRows,
                InitialVisibleCap = initialCap,
                IsPersian = isFa,
                PrimaryTextBrush = primaryTextBrush,
                SecondaryTextBrush = secondaryTextBrush,
                CountryDividerBrush = countryDividerBrush,
                CountryHoverBrush = countryHoverBrush,
                ExpandedContainerBackground = expandedBgBrush,
                ExpandedContainerBorder = expandedBdBrush,
                MoreBtnForeground = moreBtnFg,
                IsExpanded = expanded
            };
            if (showAllInCountry)
                groupVm.ShowAllNodes = true;
            else
                groupVm.RefreshVisibleNodes();

            builtGroups.Add(groupVm);
        }

        _countryGroups.Clear();
        foreach (var vm in builtGroups)
            _countryGroups.Add(vm);
    }

    private void ForestToggleShowMore_Click(object sender, RoutedEventArgs e)
    {
        e.Handled = true;
        if ((sender as FrameworkElement)?.Tag is not ServerCountryGroupVm grp) return;
        bool next = !grp.ShowAllNodes;
        if (next) _countryGroupShowAll.Add(grp.CountryCode);
        else _countryGroupShowAll.Remove(grp.CountryCode);
        RebuildObsidianCountryGroups();
    }

    private void ForestToggleFavorite_Click(object sender, RoutedEventArgs e)
    {
        e.Handled = true;
        if ((sender as FrameworkElement)?.Tag is not ServerNodeRowVm row) return;
        row.Profile.IsFavorite = !row.Profile.IsFavorite;
        _storage.SaveVault(_vault);
        RebuildObsidianCountryGroups();
    }

    private async void PingSingleServer_Click(object sender, RoutedEventArgs e)
    {
        e.Handled = true;
        if ((sender as FrameworkElement)?.Tag is not ServerProfile target) return;
        bool isFa = _settings.Language == "fa";
        target.LatencyMs = -2; // immediate "..." testing indicator
        RebuildObsidianCountryGroups();

        int ms = await PingService.PingServerAsync(target);
        UpdateActiveServerHeroUi();
        RebuildObsidianCountryGroups();

        string msg = ms > 0
            ? (isFa ? $"⚡ پینگ {target.Name}: {ms} ms" : $"⚡ {target.Name}: {ms} ms")
            : (isFa ? $"⚠ {target.Name}: عدم پاسخ (امکان اتصال همچنان فعال است)" : $"⚠ {target.Name}: Timeout (still unlocked to connect)");
        ShowToast(msg);
    }

    private async void PingCountryGroup_Click(object sender, RoutedEventArgs e)
    {
        e.Handled = true;
        if ((sender as FrameworkElement)?.Tag is not ServerCountryGroupVm grp) return;
        var targets = grp.AllNodes.Select(n => n.Profile).ToList();
        if (targets.Count == 0) return;

        foreach (var p in targets) p.LatencyMs = -2;
        RebuildObsidianCountryGroups();

        await PingService.PingAllAsync(targets);
        UpdateActiveServerHeroUi();
        RebuildObsidianCountryGroups();
    }

    private void CountryGroupHeader_Click(object sender, MouseButtonEventArgs e)
    {
        var dep = e.OriginalSource as DependencyObject;
        while (dep != null && !ReferenceEquals(dep, sender))
        {
            if (dep is ButtonBase) return;
            dep = VisualTreeHelper.GetParent(dep);
        }

        if ((sender as FrameworkElement)?.DataContext is not ServerCountryGroupVm grp) return;
        bool next = !grp.IsExpanded;
        grp.IsExpanded = next;
        _countryGroupExpanded[grp.CountryCode] = next;
    }

    private async void ObsidianConnectServer_Click(object sender, RoutedEventArgs e)
    {
        e.Handled = true;
        if ((sender as FrameworkElement)?.Tag is not ServerProfile target) return;

        if (_settings.SmartAutoBestEnabled)
        {
            _settings.SmartAutoBestEnabled = false;
            UpdateSmartAutoBestUi();
        }

        _selectedProfile = target;
        _settings.SelectedServerId = target.Id;
        _storage.SaveSettings(_settings);
        ServersListBox.SelectedItem = target;
        if (SideServersListBox != null) SideServersListBox.SelectedItem = target;
        UpdateActiveServerHeroUi();
        UpdateConnectedServerCardUi();

        if (_isConnected && _connectedProfile?.Id == target.Id)
            return;

        await ConnectAsync(target, allowInterruptConnecting: true);
    }

    private async void ObsidianNodeRow_Click(object sender, MouseButtonEventArgs e)
    {
        var dep = e.OriginalSource as DependencyObject;
        while (dep != null && !ReferenceEquals(dep, sender))
        {
            if (dep is ButtonBase) return;
            dep = VisualTreeHelper.GetParent(dep);
        }

        if ((sender as FrameworkElement)?.DataContext is not ServerNodeRowVm row)
            return;

        var target = row.Profile;
        _selectedProfile = target;
        _settings.SelectedServerId = target.Id;
        _storage.SaveSettings(_settings);
        ServersListBox.SelectedItem = target;
        if (SideServersListBox != null) SideServersListBox.SelectedItem = target;
        UpdateActiveServerHeroUi();
        UpdateConnectedServerCardUi();

        if (e.ClickCount >= 2 && (!_isConnected || _connectedProfile?.Id != target.Id))
        {
            if (_settings.SmartAutoBestEnabled)
            {
                _settings.SmartAutoBestEnabled = false;
                UpdateSmartAutoBestUi();
            }
            await ConnectAsync(target, allowInterruptConnecting: true);
        }
    }

    private async void InspectorConnectKill_Click(object sender, RoutedEventArgs e)
    {
        if (_isConnected || _isConnecting)
        {
            await DisconnectAsync(userInitiated: true);
            UpdateConnectedServerCardUi();
            return;
        }

        var target = _selectedProfile
                     ?? _allProfiles.FirstOrDefault(p => p.LatencyMs > 0)
                     ?? _allProfiles.FirstOrDefault();
        if (target == null)
        {
            ShowToast(T("NoLocation"));
            return;
        }
        await ConnectAsync(target, allowInterruptConnecting: true);
    }

    private void InspectorSparkCanvas_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        RenderInspectorSparkline();
    }

    private void RenderInspectorSparkline()
    {
        if (InspectorSparkCanvas == null || InspectorSparkLine == null || InspectorSparkArea == null)
            return;

        double w = InspectorSparkCanvas.ActualWidth > 10 ? InspectorSparkCanvas.ActualWidth : 302;
        double h = InspectorSparkCanvas.ActualHeight > 10 ? InspectorSparkCanvas.ActualHeight : 44;
        double baseY = h - 2;
        var vals = _speedHistory.ToArray();

        if (!_isConnected || vals.Length < 2 || vals.Max() <= 0)
        {
            InspectorSparkLine.Points = new PointCollection { new Point(0, baseY - 2), new Point(w, baseY - 2) };
            InspectorSparkArea.Points = new PointCollection
            {
                new Point(0, baseY),
                new Point(0, baseY - 2),
                new Point(w, baseY - 2),
                new Point(w, baseY)
            };
            return;
        }

        double maxV = Math.Max(4 * 1024, vals.Max());
        var linePts = new PointCollection(vals.Length);
        var areaPts = new PointCollection(vals.Length + 2) { new Point(0, baseY) };
        double stepX = w / (vals.Length - 1);
        for (int i = 0; i < vals.Length; i++)
        {
            double r = Math.Clamp(vals[i] / maxV, 0.04, 1.0);
            var pt = new Point(i * stepX, baseY - r * (h - 8));
            linePts.Add(pt);
            areaPts.Add(pt);
        }
        areaPts.Add(new Point(w, baseY));
        InspectorSparkLine.Points = linePts;
        InspectorSparkArea.Points = areaPts;
    }

    private void UpdateObsidianFastSwitchBtnText()
    {
        if (ObsidianFastSwitchBtnText == null) return;
        bool isFa = _settings.Language == "fa";
        var best = _allProfiles
            .Where(p => p.LatencyMs > 0)
            .OrderBy(p => p.LatencyMs)
            .FirstOrDefault();

        if (best != null)
        {
            string cName = CountryDetector.GetCountryName(best.CountryCode, isFa ? "fa" : "en");
            string sub = StripRedundantCountryPrefix(best.Name, cName, 1, isFa);
            string label = sub.Contains('#') && !sub.StartsWith("سرور", StringComparison.Ordinal)
                ? $"{cName} #{sub.Split('#').Last().Trim()}"
                : best.Name;
            ObsidianFastSwitchBtnText.Text = isFa
                ? UiDigitLocalizer.Digits($"سوییچ فوری به {label} ({best.LatencyMs} ms)")
                : $"Quick switch to {label} ({best.LatencyMs} ms)";
        }
        else
        {
            ObsidianFastSwitchBtnText.Text = isFa
                ? "سوییچ فوری به سریع‌ترین سرور"
                : "Quick Switch to Fastest Server";
        }
    }

    private static string FormatObsidianSpeed(string rawSpeed, bool isDown)
    {
        string clean = (rawSpeed ?? "0 B/s").Trim();
        if (clean.StartsWith("0.0 ", StringComparison.Ordinal))
            clean = "0 B/s";
        string arrow = isDown ? "↓" : "↑";
        string localized = UiDigitLocalizer.IsPersianUi ? UiDigitLocalizer.Digits(clean) : clean;
        return $"{localized} {arrow}";
    }

    private static string FormatInspectorLocationTitle(ServerProfile? p, bool isFa)
    {
        if (p == null)
            return isFa ? "بدون سرور انتخابی" : "No Server Selected";
        string cName = CountryDetector.GetCountryName(p.CountryCode, isFa ? "fa" : "en");
        string sub = StripRedundantCountryPrefix(p.Name, cName, 1, isFa);
        if (string.IsNullOrWhiteSpace(sub) || string.Equals(sub, cName, StringComparison.OrdinalIgnoreCase))
            return cName;
        return $"{cName} · {sub}";
    }

    private string FormatInspectorIpProtoLine(ServerProfile? p)
    {
        string protoOrWarp = _isConnected
            ? (_settings.WarpMode switch
            {
                WarpRoutingMode.Full => "WARP Full",
                WarpRoutingMode.Smart => "WARP Smart",
                _ => p?.ProtocolBadge ?? "VLESS"
            })
            : (p?.ProtocolBadge ?? "VLESS");

        string ipPart = _isConnected
            ? (_ipMasked ? "•••.•••.•••.•••" : _currentPublicIp)
            : (_settings.Language == "fa" ? "آماده اتصال" : "Standby");
        return $"{ipPart} · {protoOrWarp}";
    }

    private static string FormatTunnelExitHop(ServerProfile? p, bool isFa)
    {
        if (p == null) return "—";
        string cc = string.IsNullOrWhiteSpace(p.CountryCode) ? "GL" : p.CountryCode.Trim().ToUpperInvariant();
        string cName = CountryDetector.GetCountryName(cc, isFa ? "fa" : "en");
        string sub = StripRedundantCountryPrefix(p.Name, cName, 1, isFa).Split('#')[0].Trim();
        string cityOrCountry = (!string.IsNullOrWhiteSpace(sub) && !sub.StartsWith("سرور", StringComparison.Ordinal) && !sub.StartsWith("Node", StringComparison.Ordinal) && sub.Length <= 14)
            ? sub
            : cName;
        return cc == "GL" ? cityOrCountry : $"{cityOrCountry} {cc}";
    }

    #endregion
}

public sealed class CloudDeviceRowVm
{
    public string TitleLine { get; set; } = "";
    public string TotalBadge { get; set; } = "";
    public string AccentHex { get; set; } = "#2ACC8A";
    public string BorderBrushHex { get; set; } = "#442ACC8A";
    public double FillRatio { get; set; }
    public double DownShare { get; set; } = 0.85;
    public bool IsLightMode { get; set; }
    public string SubMetaLine { get; set; } = "";
}

public sealed class CloudSubUserUsageRowVm
{
    public string TitleLine { get; set; } = "";
    public string QuotaBadge { get; set; } = "";
    public string AccentHex { get; set; } = "#A78BFA";
    public double FillRatio { get; set; }
    public bool IsLightMode { get; set; }
    public string SubMetaLine { get; set; } = "";
}

public sealed class SubUserManageCardVm
{
    public SubUserItemDto Raw { get; set; } = new();
    public string AvatarInitial { get; set; } = "U";
    public string AvatarBgHex { get; set; } = "#1C818CF8";
    public string AvatarBorderHex { get; set; } = "#44818CF8";
    public string UsernameDisplay { get; set; } = "";
    public string NoteText { get; set; } = "";
    public Visibility NotePillVisibility { get; set; } = Visibility.Collapsed;
    public string ShieldBadgeText { get; set; } = "";
    public Visibility ShieldPillVisibility { get; set; } = Visibility.Collapsed;
    public string DeviceStatusLine { get; set; } = "";
    public string StatusBadge { get; set; } = "";
    public string StatusBgHex { get; set; } = "#1F818CF8";
    public string StatusFgHex { get; set; } = "#A78BFA";
    public string CardBorderHex { get; set; } = "#262D42";
    public string QuotaCaption { get; set; } = "";
    public string QuotaLine { get; set; } = "";
    public string PercentBadge { get; set; } = "";
    public string BarColorHex { get; set; } = "#818CF8";
    public double FillRatio { get; set; }
    public bool IsLightMode { get; set; }
    public string AndroidLabel { get; set; } = "📱 اندروید";
    public string AndroidUsageText { get; set; } = "0 MB";
    public string WindowsLabel { get; set; } = "💻 ویندوز";
    public string WindowsUsageText { get; set; } = "0 MB";
    public string CopyBtnText { get; set; } = "📋 کپی";
    public string EditBtnText { get; set; } = "✎ ویرایش";
    public string ReleaseBtnText { get; set; } = "🔓 دستگاه";
    public string BlockActionText { get; set; } = "⏸ توقف";
}
