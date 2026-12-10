using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Effects;
using System.Windows.Media.Imaging;
using System.Windows.Shapes;
using System.Windows.Threading;
using WindRay.Controls;
using WindRay.Models;
using Application = System.Windows.Application;
using Brush = System.Windows.Media.Brush;
using Brushes = System.Windows.Media.Brushes;
using Button = System.Windows.Controls.Button;
using Color = System.Windows.Media.Color;
using Cursors = System.Windows.Input.Cursors;
using FontFamily = System.Windows.Media.FontFamily;
using HorizontalAlignment = System.Windows.HorizontalAlignment;
using Path = System.Windows.Shapes.Path;

namespace WindRay;

public sealed class TrayMiniWidgetWindow : Window
{
    private readonly MainWindow _ownerMain;
    private readonly DispatcherTimer _liveTimer;

    private readonly Border _outerGlassCard;
    private readonly TranslateTransform _slideTransform;

    private readonly Border _statusPillBorder;
    private readonly Ellipse _statusDot;
    private readonly TextBlock _statusLabel;
    private readonly TextBlock _timerText;
    private readonly Button _openMainBtn;

    private readonly Border _powerHeroCard;
    private readonly CountryFlagBadge _activeFlag;
    private readonly TextBlock _activeCountryName;
    private readonly TextBlock _activeMetaSubText;
    private readonly Border _powerOrbBorder;
    private readonly Path _powerOrbIcon;

    private readonly Border _countryListHost;
    private readonly StackPanel _countryListStack;

    private readonly Border _speedStripCard;
    private readonly TextBlock _downTitleLbl;
    private readonly TextBlock _upTitleLbl;
    private readonly TextBlock _downSpeedVal;
    private readonly TextBlock _upSpeedVal;

    private readonly Border _quotaCard;
    private readonly TextBlock _quotaUserText;
    private readonly Border _daysBadgeBorder;
    private readonly TextBlock _daysBadgeText;
    private readonly TextBlock _quotaNumsText;
    private readonly TextBlock _quotaPctText;
    private readonly Border _quotaTrackBorder;
    private readonly Border _quotaFillBorder;

    private readonly Border _prevCountryBtn;
    private readonly Border _nextCountryBtn;
    private readonly Path _prevCountryIcon;
    private readonly Path _nextCountryIcon;
    private readonly Path _expandBtnIcon;

    private bool _countryPopupOpen;
    public DateTime LastDeactivatedUtc { get; private set; } = DateTime.MinValue;

    public TrayMiniWidgetWindow(MainWindow ownerMain)
    {
        _ownerMain = ownerMain;
        Title = "SeyyedVPN Mini";
        Width = 328;
        SizeToContent = SizeToContent.Height;
        WindowStyle = WindowStyle.None;
        AllowsTransparency = true;
        Background = Brushes.Transparent;
        Topmost = true;
        ShowInTaskbar = false;
        ResizeMode = ResizeMode.NoResize;
        UseLayoutRounding = true;
        SnapsToDevicePixels = true;

        if (Application.Current.TryFindResource("VazirFont") is FontFamily vazir)
            FontFamily = vazir;

        _slideTransform = new TranslateTransform(0, 14);

        _outerGlassCard = new Border
        {
            Margin = new Thickness(10),
            CornerRadius = new CornerRadius(22),
            BorderThickness = new Thickness(1.15),
            Padding = new Thickness(14, 13, 14, 14),
            RenderTransform = _slideTransform,
            Effect = new DropShadowEffect
            {
                Color = Colors.Black,
                BlurRadius = 26,
                ShadowDepth = 6,
                Opacity = 0.58
            }
        };

        var rootStack = new StackPanel();

        // =========================================================================
        // 1. TOP BAR: Brand Title + Clean Status Pill + Tabular Timer + Expand Icon
        // =========================================================================
        var headerGrid = new Grid
        {
            Margin = new Thickness(0, 0, 0, 11),
            FlowDirection = System.Windows.FlowDirection.LeftToRight
        };
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        var brandRow = new StackPanel
        {
            Orientation = System.Windows.Controls.Orientation.Horizontal,
            VerticalAlignment = VerticalAlignment.Center
        };
        brandRow.Children.Add(new TextBlock
        {
            Text = "SEYYED",
            FontSize = 11.4,
            FontWeight = FontWeights.ExtraBold,
            Foreground = BrushHex("#F8FAFC")
        });
        brandRow.Children.Add(new TextBlock
        {
            Text = "VPN",
            FontSize = 11.4,
            FontWeight = FontWeights.ExtraBold,
            Foreground = BrushHex("#818CF8")
        });
        Grid.SetColumn(brandRow, 0);
        headerGrid.Children.Add(brandRow);

        _statusDot = new Ellipse
        {
            Width = 6.5,
            Height = 6.5,
            Fill = BrushHex("#64748B"),
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(0, 0, 5, 0)
        };
        _statusLabel = new TextBlock
        {
            Text = "آماده",
            FontSize = 9.6,
            FontWeight = FontWeights.Bold,
            VerticalAlignment = VerticalAlignment.Center
        };
        var statusInner = new StackPanel
        {
            Orientation = System.Windows.Controls.Orientation.Horizontal,
            VerticalAlignment = VerticalAlignment.Center
        };
        statusInner.Children.Add(_statusDot);
        statusInner.Children.Add(_statusLabel);

        _statusPillBorder = new Border
        {
            CornerRadius = new CornerRadius(8),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(7, 2, 8, 2),
            Margin = new Thickness(8, 0, 0, 0),
            VerticalAlignment = VerticalAlignment.Center,
            Child = statusInner
        };
        Grid.SetColumn(_statusPillBorder, 1);
        headerGrid.Children.Add(_statusPillBorder);

        _timerText = new TextBlock
        {
            Text = "00:00:00",
            FontSize = 11.2,
            FontWeight = FontWeights.Bold,
            Foreground = BrushHex("#94A3B8"),
            VerticalAlignment = VerticalAlignment.Center,
            HorizontalAlignment = HorizontalAlignment.Right,
            Margin = new Thickness(6, 0, 8, 0)
        };
        Grid.SetColumn(_timerText, 3);
        headerGrid.Children.Add(_timerText);

        _expandBtnIcon = CreateStrokePath("M 8,16 L 16,8 M 10,8 L 16,8 L 16,14", "#CBD5E1", 1.8, 13, 13);
        _openMainBtn = new Button
        {
            Width = 27,
            Height = 27,
            Padding = new Thickness(0),
            Cursor = Cursors.Hand,
            BorderThickness = new Thickness(1),
            Content = _expandBtnIcon
        };
        if (Application.Current.TryFindResource("FlatActionButton") is Style flatStyle)
            _openMainBtn.Style = flatStyle;
        _openMainBtn.Click += (_, _) =>
        {
            Hide();
            _ownerMain.RestoreFromTray();
        };
        Grid.SetColumn(_openMainBtn, 4);
        headerGrid.Children.Add(_openMainBtn);
        rootStack.Children.Add(headerGrid);

        // =========================================================================
        // 2. HERO CONNECTION & COUNTRY DECK: [Flag + Country + Ping + < >] | [Power]
        // =========================================================================
        _powerHeroCard = new Border
        {
            CornerRadius = new CornerRadius(16),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(11, 10, 11, 10),
            Margin = new Thickness(0, 0, 0, 9)
        };

        var heroGrid = new Grid { FlowDirection = System.Windows.FlowDirection.LeftToRight };
        heroGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        heroGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        heroGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        heroGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        // Flag + Country Selector Trigger
        var countryClickZone = new Border
        {
            Background = Brushes.Transparent,
            Cursor = Cursors.Hand,
            Padding = new Thickness(2, 2, 6, 2)
        };
        var countryRow = new Grid();
        countryRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        countryRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        _activeFlag = new CountryFlagBadge
        {
            CountryCode = "GL",
            IsCircular = false,
            Width = 36,
            Height = 24,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(0, 0, 10, 0)
        };
        Grid.SetColumn(_activeFlag, 0);
        countryRow.Children.Add(_activeFlag);

        var countryTextStack = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        var countryTitleLine = new StackPanel
        {
            Orientation = System.Windows.Controls.Orientation.Horizontal,
            VerticalAlignment = VerticalAlignment.Center
        };
        _activeCountryName = new TextBlock
        {
            Text = "—",
            FontSize = 12.2,
            FontWeight = FontWeights.ExtraBold,
            MaxWidth = 118,
            TextTrimming = TextTrimming.CharacterEllipsis,
            VerticalAlignment = VerticalAlignment.Center
        };
        countryTitleLine.Children.Add(_activeCountryName);
        countryTitleLine.Children.Add(CreateStrokePath("M 7,10 L 12,15 L 17,10", "#94A3B8", 1.8, 11, 11, new Thickness(5, 1, 0, 0)));
        countryTextStack.Children.Add(countryTitleLine);

        _activeMetaSubText = new TextBlock
        {
            Text = "VLESS • Ready",
            FontSize = 9.6,
            FontWeight = FontWeights.SemiBold,
            Foreground = BrushHex("#94A3B8"),
            Margin = new Thickness(0, 1, 0, 0)
        };
        countryTextStack.Children.Add(_activeMetaSubText);

        Grid.SetColumn(countryTextStack, 1);
        countryRow.Children.Add(countryTextStack);
        countryClickZone.Child = countryRow;
        countryClickZone.MouseLeftButtonUp += (_, _) => ToggleQuickCountryDropdown();
        Grid.SetColumn(countryClickZone, 1);
        heroGrid.Children.Add(countryClickZone);

        // Minimalist Vector Stepper (< | >)
        var stepperStack = new StackPanel
        {
            Orientation = System.Windows.Controls.Orientation.Horizontal,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(4, 0, 10, 0)
        };
        _prevCountryIcon = CreateStrokePath("M 14,7 L 9,12 L 14,17", "#CBD5E1", 1.8, 12, 12);
        _prevCountryBtn = new Border
        {
            Width = 26,
            Height = 28,
            CornerRadius = new CornerRadius(8, 0, 0, 8),
            BorderThickness = new Thickness(1, 1, 0.5, 1),
            Cursor = Cursors.Hand,
            Child = _prevCountryIcon
        };
        _prevCountryBtn.MouseLeftButtonUp += (_, _) => CycleCountry(-1);

        _nextCountryIcon = CreateStrokePath("M 10,7 L 15,12 L 10,17", "#CBD5E1", 1.8, 12, 12);
        _nextCountryBtn = new Border
        {
            Width = 26,
            Height = 28,
            CornerRadius = new CornerRadius(0, 8, 8, 0),
            BorderThickness = new Thickness(0.5, 1, 1, 1),
            Cursor = Cursors.Hand,
            Child = _nextCountryIcon
        };
        _nextCountryBtn.MouseLeftButtonUp += (_, _) => CycleCountry(+1);

        stepperStack.Children.Add(_prevCountryBtn);
        stepperStack.Children.Add(_nextCountryBtn);
        Grid.SetColumn(stepperStack, 2);
        heroGrid.Children.Add(stepperStack);

        // Glowing Vector Power Orb Button
        _powerOrbIcon = CreateStrokePath("M 7.2,6.8 A 6.8,6.8 0 1 0 16.8,6.8 M 12,3.4 L 12,11.6", "#FFFFFF", 2.2, 19, 19);
        _powerOrbBorder = new Border
        {
            Width = 44,
            Height = 44,
            CornerRadius = new CornerRadius(22),
            BorderThickness = new Thickness(1.5),
            Cursor = Cursors.Hand,
            VerticalAlignment = VerticalAlignment.Center,
            Child = _powerOrbIcon,
            Effect = new DropShadowEffect
            {
                Color = Color.FromRgb(99, 102, 241),
                BlurRadius = 16,
                ShadowDepth = 0,
                Opacity = 0.45
            }
        };
        _powerOrbBorder.MouseLeftButtonUp += (_, _) => _ownerMain.ToggleConnectFromMiniWidget();
        Grid.SetColumn(_powerOrbBorder, 3);
        heroGrid.Children.Add(_powerOrbBorder);

        _powerHeroCard.Child = heroGrid;
        rootStack.Children.Add(_powerHeroCard);

        // Expandable Country List Dropdown
        _countryListStack = new StackPanel();
        _countryListHost = new Border
        {
            Visibility = Visibility.Collapsed,
            MaxHeight = 152,
            CornerRadius = new CornerRadius(14),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(5),
            Margin = new Thickness(0, 0, 0, 9),
            Child = new ScrollViewer
            {
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                Content = _countryListStack
            }
        };
        rootStack.Children.Add(_countryListHost);

        // =========================================================================
        // 3. UNIFIED DUAL TELEMETRY STRIP (Vector Orbs + Vazirmatn Tabular Speeds)
        // =========================================================================
        _speedStripCard = new Border
        {
            CornerRadius = new CornerRadius(14),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(11, 8, 11, 8),
            Margin = new Thickness(0, 0, 0, 9),
            FlowDirection = System.Windows.FlowDirection.LeftToRight
        };
        var speedGrid = new Grid();
        speedGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        speedGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1) });
        speedGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        var (downPane, downLbl, downVal) = BuildTelemetryHalf(
            isDown: true,
            orbBg: "#1A10B981",
            orbBorder: "#3D10B981",
            accentHex: "#34D399");
        _downTitleLbl = downLbl;
        _downSpeedVal = downVal;
        Grid.SetColumn(downPane, 0);
        speedGrid.Children.Add(downPane);

        var divider = new Border
        {
            Width = 1,
            Margin = new Thickness(6, 2, 10, 2),
            Background = BrushHex("#2A64748B")
        };
        Grid.SetColumn(divider, 1);
        speedGrid.Children.Add(divider);

        var (upPane, upLbl, upVal) = BuildTelemetryHalf(
            isDown: false,
            orbBg: "#1A38BDF8",
            orbBorder: "#3D38BDF8",
            accentHex: "#60A5FA");
        _upTitleLbl = upLbl;
        _upSpeedVal = upVal;
        Grid.SetColumn(upPane, 2);
        speedGrid.Children.Add(upPane);

        _speedStripCard.Child = speedGrid;
        rootStack.Children.Add(_speedStripCard);

        // =========================================================================
        // 4. COMPACT ACCOUNT QUOTA & EXPIRY BAR
        // =========================================================================
        _quotaCard = new Border
        {
            CornerRadius = new CornerRadius(14),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(11, 8, 11, 9)
        };
        var quotaStack = new StackPanel();
        var quotaTopRow = new Grid
        {
            Margin = new Thickness(0, 0, 0, 5),
            FlowDirection = System.Windows.FlowDirection.LeftToRight
        };
        quotaTopRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        quotaTopRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        _quotaUserText = new TextBlock
        {
            Text = "—",
            FontSize = 10.8,
            FontWeight = FontWeights.ExtraBold,
            VerticalAlignment = VerticalAlignment.Center
        };
        Grid.SetColumn(_quotaUserText, 0);
        quotaTopRow.Children.Add(_quotaUserText);

        _daysBadgeText = new TextBlock
        {
            Text = "—",
            FontSize = 9.4,
            FontWeight = FontWeights.Bold,
            Foreground = BrushHex("#34D399")
        };
        _daysBadgeBorder = new Border
        {
            CornerRadius = new CornerRadius(7),
            Background = BrushHex("#1A10B981"),
            BorderBrush = BrushHex("#4410B981"),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(7, 1.5, 7, 1.5),
            Child = _daysBadgeText
        };
        Grid.SetColumn(_daysBadgeBorder, 1);
        quotaTopRow.Children.Add(_daysBadgeBorder);
        quotaStack.Children.Add(quotaTopRow);

        _quotaFillBorder = new Border
        {
            CornerRadius = new CornerRadius(2.5),
            HorizontalAlignment = HorizontalAlignment.Left,
            Width = 28,
            Background = BrushHex("#34D399")
        };
        _quotaTrackBorder = new Border
        {
            Height = 4.8,
            CornerRadius = new CornerRadius(2.5),
            Background = BrushHex("#2E64748B"),
            Margin = new Thickness(0, 0, 0, 5),
            Child = _quotaFillBorder
        };
        quotaStack.Children.Add(_quotaTrackBorder);

        var quotaBottomRow = new Grid { FlowDirection = System.Windows.FlowDirection.LeftToRight };
        quotaBottomRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        quotaBottomRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        _quotaNumsText = new TextBlock
        {
            Text = "0.00 GB / ∞",
            FontSize = 9.8,
            FontWeight = FontWeights.SemiBold,
            VerticalAlignment = VerticalAlignment.Center
        };
        Grid.SetColumn(_quotaNumsText, 0);
        quotaBottomRow.Children.Add(_quotaNumsText);

        _quotaPctText = new TextBlock
        {
            Text = "",
            FontSize = 9.6,
            FontWeight = FontWeights.Bold,
            Foreground = BrushHex("#94A3B8"),
            VerticalAlignment = VerticalAlignment.Center
        };
        Grid.SetColumn(_quotaPctText, 1);
        quotaBottomRow.Children.Add(_quotaPctText);
        quotaStack.Children.Add(quotaBottomRow);

        _quotaCard.Child = quotaStack;
        rootStack.Children.Add(_quotaCard);

        _outerGlassCard.Child = rootStack;
        Content = _outerGlassCard;

        _liveTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(850) };
        _liveTimer.Tick += (_, _) => RefreshFromMainState();

        Loaded += (_, _) =>
        {
            RefreshFromMainState();
            PositionNearSystemTrayClock();
            PlayEntranceAnimation();
            _liveTimer.Start();
        };

        SizeChanged += (_, _) =>
        {
            if (IsLoaded)
                PositionNearSystemTrayClock();
        };

        Deactivated += (_, _) =>
        {
            LastDeactivatedUtc = DateTime.UtcNow;
            _liveTimer.Stop();
            Hide();
        };

        Closed += (_, _) => _liveTimer.Stop();
    }

    private static (Grid Root, TextBlock TitleLbl, TextBlock SpeedVal) BuildTelemetryHalf(
        bool isDown,
        string orbBg,
        string orbBorder,
        string accentHex)
    {
        var g = new Grid();
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        string arrowGeo = isDown
            ? "M 12,6 L 12,17.2 M 7.8,13.2 L 12,17.5 L 16.2,13.2"
            : "M 12,18 L 12,6.8 M 7.8,10.8 L 12,6.5 L 16.2,10.8";

        var orb = new Border
        {
            Width = 26,
            Height = 26,
            CornerRadius = new CornerRadius(8),
            Background = BrushHex(orbBg),
            BorderBrush = BrushHex(orbBorder),
            BorderThickness = new Thickness(1),
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(0, 0, 8, 0),
            Child = CreateStrokePath(arrowGeo, accentHex, 1.9, 12, 12)
        };
        Grid.SetColumn(orb, 0);
        g.Children.Add(orb);

        var st = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        var titleTxt = new TextBlock
        {
            Text = isDown ? "Download" : "Upload",
            FontSize = 8.9,
            FontWeight = FontWeights.SemiBold,
            Foreground = BrushHex("#94A3B8")
        };
        var speedTxt = new TextBlock
        {
            Text = "0.0 KB/s",
            FontSize = 11.4,
            FontWeight = FontWeights.ExtraBold,
            Foreground = BrushHex(accentHex),
            Margin = new Thickness(0, 1, 0, 0)
        };
        st.Children.Add(titleTxt);
        st.Children.Add(speedTxt);
        Grid.SetColumn(st, 1);
        g.Children.Add(st);

        return (g, titleTxt, speedTxt);
    }

    private static Path CreateStrokePath(
        string data,
        string strokeHex,
        double thickness,
        double width,
        double height,
        Thickness? margin = null)
    {
        return new Path
        {
            Data = Geometry.Parse(data),
            Stroke = BrushHex(strokeHex),
            StrokeThickness = thickness,
            StrokeStartLineCap = PenLineCap.Round,
            StrokeEndLineCap = PenLineCap.Round,
            StrokeLineJoin = PenLineJoin.Round,
            Stretch = Stretch.Uniform,
            Width = width,
            Height = height,
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = margin ?? new Thickness(0)
        };
    }

    public void ShowAndRefreshNearClock()
    {
        _countryPopupOpen = false;
        _countryListHost.Visibility = Visibility.Collapsed;
        RefreshFromMainState();
        Show();
        UpdateLayout();
        PositionNearSystemTrayClock();
        Activate();
        PlayEntranceAnimation();
        _liveTimer.Start();
    }

    internal void SavePreviewPng(string outputPath)
    {
        RefreshFromMainState();
        Show();
        UpdateLayout();
        _outerGlassCard.BeginAnimation(OpacityProperty, null);
        _outerGlassCard.Opacity = 1.0;
        _slideTransform.BeginAnimation(TranslateTransform.YProperty, null);
        _slideTransform.Y = 0;
        RefreshFromMainState();
        UpdateLayout();

        int w = Math.Max(1, (int)Math.Ceiling(ActualWidth));
        int h = Math.Max(1, (int)Math.Ceiling(ActualHeight));
        var rtb = new RenderTargetBitmap(w, h, 96, 96, PixelFormats.Pbgra32);
        rtb.Render(this);
        var enc = new PngBitmapEncoder();
        enc.Frames.Add(BitmapFrame.Create(rtb));
        Directory.CreateDirectory(System.IO.Path.GetDirectoryName(outputPath)!);
        using var fs = File.Create(outputPath);
        enc.Save(fs);
        Close();
    }

    private void PlayEntranceAnimation()
    {
        _outerGlassCard.Opacity = 0;
        _slideTransform.Y = 14;
        _outerGlassCard.BeginAnimation(OpacityProperty,
            new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(170))
            {
                EasingFunction = new QuadraticEase { EasingMode = EasingMode.EaseOut }
            });
        _slideTransform.BeginAnimation(TranslateTransform.YProperty,
            new DoubleAnimation(14, 0, TimeSpan.FromMilliseconds(195))
            {
                EasingFunction = new QuadraticEase { EasingMode = EasingMode.EaseOut }
            });
    }

    private void PositionNearSystemTrayClock()
    {
        var workArea = SystemParameters.WorkArea;
        double h = ActualHeight > 40 ? ActualHeight : 285;
        double w = ActualWidth > 40 ? ActualWidth : Width;
        Left = Math.Max(workArea.Left + 8, workArea.Right - w - 8);
        Top = Math.Max(workArea.Top + 8, workArea.Bottom - h - 8);
    }

    private void CycleCountry(int delta)
    {
        var snap = _ownerMain.GetTrayWidgetSnapshot();
        if (snap.AllServers.Count == 0) return;
        int curIdx = snap.CurrentServer != null
            ? snap.AllServers.ToList().FindIndex(p => p.Id == snap.CurrentServer.Id)
            : 0;
        if (curIdx < 0) curIdx = 0;
        int nextIdx = (curIdx + delta + snap.AllServers.Count) % snap.AllServers.Count;
        _ownerMain.QuickSelectOrSwitchServerFromMiniWidget(snap.AllServers[nextIdx]);
        RefreshFromMainState();
    }

    private void ToggleQuickCountryDropdown()
    {
        _countryPopupOpen = !_countryPopupOpen;
        if (_countryPopupOpen)
        {
            PopulateQuickCountryList();
            _countryListHost.Visibility = Visibility.Visible;
        }
        else
        {
            _countryListHost.Visibility = Visibility.Collapsed;
        }
        UpdateLayout();
        PositionNearSystemTrayClock();
    }

    private void PopulateQuickCountryList()
    {
        _countryListStack.Children.Clear();
        var snap = _ownerMain.GetTrayWidgetSnapshot();
        foreach (var srv in snap.AllServers)
        {
            bool isCur = snap.CurrentServer?.Id == srv.Id;
            var rowGrid = new Grid { FlowDirection = System.Windows.FlowDirection.LeftToRight };
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var flag = new CountryFlagBadge
            {
                CountryCode = srv.CountryCode,
                IsCircular = false,
                Width = 25,
                Height = 17,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 9, 0)
            };
            Grid.SetColumn(flag, 0);
            rowGrid.Children.Add(flag);

            var nameTxt = new TextBlock
            {
                Text = srv.Name,
                FontSize = 10.6,
                FontWeight = isCur ? FontWeights.ExtraBold : FontWeights.SemiBold,
                Foreground = isCur
                    ? BrushHex(snap.IsLight ? "#4338CA" : "#C4B5FD")
                    : BrushHex(snap.IsLight ? "#0F172A" : "#E2E8F0"),
                VerticalAlignment = VerticalAlignment.Center,
                TextTrimming = TextTrimming.CharacterEllipsis
            };
            Grid.SetColumn(nameTxt, 1);
            rowGrid.Children.Add(nameTxt);

            var pingTxt = new TextBlock
            {
                Text = srv.LatencyMs > 0 ? UiDigitLocalizer.Digits($"{srv.LatencyMs} ms") : srv.ProtocolBadge,
                FontSize = 9.6,
                FontWeight = FontWeights.Bold,
                Foreground = srv.LatencyMs > 0 ? BrushHex("#34D399") : BrushHex("#94A3B8"),
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(6, 0, 0, 0)
            };
            Grid.SetColumn(pingTxt, 2);
            rowGrid.Children.Add(pingTxt);

            var rowBorder = new Border
            {
                CornerRadius = new CornerRadius(9),
                Padding = new Thickness(8, 5.5, 8, 5.5),
                Margin = new Thickness(0, 0, 0, 2),
                Cursor = Cursors.Hand,
                Background = isCur ? BrushHex("#24818CF8") : Brushes.Transparent,
                BorderBrush = isCur ? BrushHex("#55818CF8") : Brushes.Transparent,
                BorderThickness = new Thickness(1),
                Child = rowGrid
            };
            var captured = srv;
            rowBorder.MouseLeftButtonUp += (_, _) =>
            {
                _countryPopupOpen = false;
                _countryListHost.Visibility = Visibility.Collapsed;
                _ownerMain.QuickSelectOrSwitchServerFromMiniWidget(captured);
                RefreshFromMainState();
                UpdateLayout();
                PositionNearSystemTrayClock();
            };
            _countryListStack.Children.Add(rowBorder);
        }
    }

    public void RefreshFromMainState()
    {
        var snap = _ownerMain.GetTrayWidgetSnapshot();

        Brush outerBg = snap.IsLight
            ? new LinearGradientBrush(Color.FromRgb(248, 250, 252), Color.FromRgb(241, 245, 249), 65)
            : new LinearGradientBrush(Color.FromRgb(11, 16, 30), Color.FromRgb(18, 25, 46), 65);
        string outerBd = snap.IsConnected
            ? "#5510B981"
            : (snap.IsConnecting ? "#55F59E0B" : (snap.HasError ? "#55FB7185" : (snap.IsLight ? "#CBD5E1" : "#36466B")));

        var insetBg = BrushHex(snap.IsLight ? "#F2FFFFFF" : "#B8141E35");
        var insetBd = BrushHex(snap.IsLight ? "#E2E8F0" : "#283552");
        var fgPrimary = BrushHex(snap.IsLight ? "#0F172A" : "#F8FAFC");
        var fgSecondary = BrushHex(snap.IsLight ? "#475569" : "#94A3B8");

        _outerGlassCard.Background = outerBg;
        _outerGlassCard.BorderBrush = BrushHex(outerBd);

        _powerHeroCard.Background = insetBg;
        _powerHeroCard.BorderBrush = snap.IsConnected ? BrushHex("#4410B981") : insetBd;
        _countryListHost.Background = insetBg;
        _countryListHost.BorderBrush = insetBd;
        _speedStripCard.Background = insetBg;
        _speedStripCard.BorderBrush = insetBd;
        _quotaCard.Background = insetBg;
        _quotaCard.BorderBrush = insetBd;

        var stepBg = BrushHex(snap.IsLight ? "#E2E8F0" : "#1C2844");
        _prevCountryBtn.Background = stepBg;
        _prevCountryBtn.BorderBrush = insetBd;
        _nextCountryBtn.Background = stepBg;
        _nextCountryBtn.BorderBrush = insetBd;
        _prevCountryIcon.Stroke = fgPrimary;
        _nextCountryIcon.Stroke = fgPrimary;
        _expandBtnIcon.Stroke = fgPrimary;

        _openMainBtn.ToolTip = snap.IsFa ? "باز کردن پنجره اصلی" : "Open main window";
        _downTitleLbl.Text = snap.IsFa ? "دانلود" : "Download";
        _upTitleLbl.Text = snap.IsFa ? "آپلود" : "Upload";

        // Status Pill (single clean glowing dot + text — NEVER double dots!)
        if (snap.IsConnecting)
        {
            _statusDot.Fill = BrushHex("#FBBF24");
            _statusLabel.Text = snap.IsFa ? "اتصال..." : "Connecting";
            _statusLabel.Foreground = BrushHex(snap.IsLight ? "#B45309" : "#FDE68A");
            _statusPillBorder.Background = BrushHex("#1FF59E0B");
            _statusPillBorder.BorderBrush = BrushHex("#4DF59E0B");
        }
        else if (snap.IsConnected)
        {
            _statusDot.Fill = BrushHex("#10B981");
            _statusLabel.Text = snap.IsFa ? "متصل" : "Protected";
            _statusLabel.Foreground = BrushHex(snap.IsLight ? "#047857" : "#6EE7B7");
            _statusPillBorder.Background = BrushHex("#1F10B981");
            _statusPillBorder.BorderBrush = BrushHex("#4D10B981");
        }
        else if (snap.HasError)
        {
            _statusDot.Fill = BrushHex("#FB7185");
            _statusLabel.Text = snap.IsFa ? "قطع شد" : "Dropped";
            _statusLabel.Foreground = BrushHex("#FB7185");
            _statusPillBorder.Background = BrushHex("#1FFB7185");
            _statusPillBorder.BorderBrush = BrushHex("#4DFB7185");
        }
        else
        {
            _statusDot.Fill = BrushHex("#64748B");
            _statusLabel.Text = snap.IsFa ? "آماده" : "Standby";
            _statusLabel.Foreground = fgSecondary;
            _statusPillBorder.Background = BrushHex(snap.IsLight ? "#E2E8F0" : "#1E293B");
            _statusPillBorder.BorderBrush = insetBd;
        }

        _timerText.Text = snap.TimerStr;
        _timerText.Foreground = snap.IsConnected ? BrushHex(snap.IsLight ? "#059669" : "#6EE7B7") : fgSecondary;

        _downSpeedVal.Text = snap.DownStr;
        _upSpeedVal.Text = snap.UpStr;

        // Quota & Days (Explicit FlowDirection prevents RTL BiDi reversal like "روز ۳۰"!)
        _quotaUserText.Text = snap.Username;
        _quotaUserText.Foreground = fgPrimary;
        _daysBadgeText.FlowDirection = snap.IsFa
            ? System.Windows.FlowDirection.RightToLeft
            : System.Windows.FlowDirection.LeftToRight;
        _daysBadgeText.Text = snap.DaysBadge;

        _quotaNumsText.Text = snap.QuotaLine;
        _quotaNumsText.Foreground = fgSecondary;
        int pctInt = (int)Math.Round(Math.Clamp(snap.QuotaRatio, 0.0, 1.0) * 100.0);
        _quotaPctText.Text = UiDigitLocalizer.Digits($"{pctInt}%");

        double trackW = _quotaTrackBorder.ActualWidth > 20 ? _quotaTrackBorder.ActualWidth : 268;
        _quotaFillBorder.Width = Math.Max(6, trackW * Math.Clamp(snap.QuotaRatio, 0.02, 1.0));
        _quotaFillBorder.Background = BrushHex(snap.QuotaColorHex);

        // Active Country & Protocol/Ping Metadata
        if (snap.CurrentServer != null)
        {
            _activeFlag.CountryCode = snap.CurrentServer.CountryCode;
            _activeCountryName.Text = snap.CurrentServer.Name;
            _activeCountryName.Foreground = fgPrimary;

            if (snap.CurrentServer.LatencyMs > 0)
            {
                string msStr = UiDigitLocalizer.Digits($"{snap.CurrentServer.LatencyMs} ms");
                _activeMetaSubText.Text = $"{snap.CurrentServer.ProtocolBadge}  •  {msStr}";
                _activeMetaSubText.Foreground = BrushHex(snap.IsLight ? "#059669" : "#34D399");
            }
            else
            {
                _activeMetaSubText.Text = $"{snap.CurrentServer.ProtocolBadge}  •  {(snap.IsFa ? "آماده" : "Ready")}";
                _activeMetaSubText.Foreground = fgSecondary;
            }
        }
        else
        {
            _activeFlag.CountryCode = "GL";
            _activeCountryName.Text = snap.IsFa ? "انتخاب سرور" : "Select Server";
            _activeCountryName.Foreground = fgSecondary;
            _activeMetaSubText.Text = "—";
        }

        // Signature Glowing Power Orb State
        if (snap.IsConnecting)
        {
            _powerOrbBorder.Background = new LinearGradientBrush(Color.FromRgb(245, 158, 11), Color.FromRgb(217, 119, 6), 45);
            _powerOrbBorder.BorderBrush = BrushHex("#FDE68A");
            _powerOrbIcon.Stroke = Brushes.White;
            if (_powerOrbBorder.Effect is DropShadowEffect dse) dse.Color = Color.FromRgb(245, 158, 11);
        }
        else if (snap.IsConnected)
        {
            _powerOrbBorder.Background = new LinearGradientBrush(Color.FromRgb(16, 185, 129), Color.FromRgb(5, 150, 105), 45);
            _powerOrbBorder.BorderBrush = BrushHex("#A7F3D0");
            _powerOrbIcon.Stroke = Brushes.White;
            if (_powerOrbBorder.Effect is DropShadowEffect dse) dse.Color = Color.FromRgb(16, 185, 129);
        }
        else
        {
            if (Application.Current.TryFindResource("BrandAccentGradient") is Brush grad)
                _powerOrbBorder.Background = grad;
            else
                _powerOrbBorder.Background = new LinearGradientBrush(Color.FromRgb(124, 92, 252), Color.FromRgb(79, 134, 247), 45);
            _powerOrbBorder.BorderBrush = BrushHex("#A5B4FC");
            _powerOrbIcon.Stroke = Brushes.White;
            if (_powerOrbBorder.Effect is DropShadowEffect dse) dse.Color = Color.FromRgb(124, 92, 252);
        }
    }

    private static SolidColorBrush BrushHex(string hex)
        => (SolidColorBrush)new BrushConverter().ConvertFromString(hex)!;
}

public sealed record TrayWidgetStateSnapshot(
    bool IsFa,
    bool IsLight,
    bool IsConnected,
    bool IsConnecting,
    bool HasError,
    string TimerStr,
    string DownStr,
    string UpStr,
    string Username,
    string QuotaLine,
    string DaysBadge,
    double QuotaRatio,
    string QuotaColorHex,
    ServerProfile? CurrentServer,
    IReadOnlyList<ServerProfile> AllServers);
