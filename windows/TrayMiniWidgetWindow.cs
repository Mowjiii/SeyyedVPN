using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Effects;
using System.Windows.Shapes;
using System.Windows.Threading;
using WindRay.Controls;
using WindRay.Models;
using Application = System.Windows.Application;
using Brush = System.Windows.Media.Brush;
using Brushes = System.Windows.Media.Brushes;
using Button = System.Windows.Controls.Button;
using Cursors = System.Windows.Input.Cursors;
using FontFamily = System.Windows.Media.FontFamily;
using HorizontalAlignment = System.Windows.HorizontalAlignment;

namespace WindRay;

public sealed class TrayMiniWidgetWindow : Window
{
    private readonly MainWindow _ownerMain;
    private readonly DispatcherTimer _liveTimer;

    private readonly Border _outerGlassCard;
    private readonly TranslateTransform _slideTransform;
    private readonly Ellipse _statusDot;
    private readonly TextBlock _statusLabel;
    private readonly TextBlock _timerText;
    private readonly Button _openMainBtn;

    private readonly TextBlock _downSpeedVal;
    private readonly TextBlock _upSpeedVal;

    private readonly TextBlock _quotaUserText;
    private readonly Border _daysBadgeBorder;
    private readonly TextBlock _daysBadgeText;
    private readonly TextBlock _quotaNumsText;
    private readonly Border _quotaTrackBorder;
    private readonly Border _quotaFillBorder;

    private readonly CountryFlagBadge _activeFlag;
    private readonly TextBlock _activeCountryName;
    private readonly TextBlock _activePingText;
    private readonly Border _countryListHost;
    private readonly StackPanel _countryListStack;

    private readonly Border _connectActionPill;
    private readonly TextBlock _connectActionText;

    private bool _countryPopupOpen;
    public DateTime LastDeactivatedUtc { get; private set; } = DateTime.MinValue;

    public TrayMiniWidgetWindow(MainWindow ownerMain)
    {
        _ownerMain = ownerMain;
        Title = "SeyyedVPN Mini";
        Width = 324;
        SizeToContent = SizeToContent.Height;
        WindowStyle = WindowStyle.None;
        AllowsTransparency = true;
        Background = Brushes.Transparent;
        Topmost = true;
        ShowInTaskbar = false;
        ResizeMode = ResizeMode.NoResize;

        if (Application.Current.TryFindResource("VazirFont") is FontFamily vazir)
            FontFamily = vazir;

        _slideTransform = new TranslateTransform(0, 14);

        _outerGlassCard = new Border
        {
            Margin = new Thickness(10),
            CornerRadius = new CornerRadius(20),
            BorderThickness = new Thickness(1.2),
            Padding = new Thickness(14, 12, 14, 13),
            RenderTransform = _slideTransform,
            Effect = new DropShadowEffect
            {
                Color = Colors.Black,
                BlurRadius = 22,
                ShadowDepth = 4,
                Opacity = 0.55
            }
        };

        var rootStack = new StackPanel();

        // 1. Top Header: Status Dot + Brand/State + Timer + Open Main Window
        var headerGrid = new Grid { Margin = new Thickness(0, 0, 0, 10), FlowDirection = System.Windows.FlowDirection.LeftToRight };
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        _statusDot = new Ellipse
        {
            Width = 9,
            Height = 9,
            Fill = BrushHex("#64748B"),
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(0, 0, 7, 0)
        };
        Grid.SetColumn(_statusDot, 0);
        headerGrid.Children.Add(_statusDot);

        _statusLabel = new TextBlock
        {
            Text = "SEYYEDVPN",
            FontSize = 11.5,
            FontWeight = FontWeights.ExtraBold,
            VerticalAlignment = VerticalAlignment.Center
        };
        Grid.SetColumn(_statusLabel, 1);
        headerGrid.Children.Add(_statusLabel);

        _timerText = new TextBlock
        {
            Text = "00:00:00",
            FontFamily = new FontFamily("Consolas"),
            FontSize = 11.2,
            FontWeight = FontWeights.Bold,
            Foreground = BrushHex("#94A3B8"),
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(6, 0, 8, 0)
        };
        Grid.SetColumn(_timerText, 2);
        headerGrid.Children.Add(_timerText);

        _openMainBtn = new Button
        {
            Content = "↗",
            Width = 26,
            Height = 26,
            Padding = new Thickness(0),
            Cursor = Cursors.Hand,
            FontWeight = FontWeights.ExtraBold,
            FontSize = 12,
            BorderThickness = new Thickness(1)
        };
        if (Application.Current.TryFindResource("FlatActionButton") is Style flatStyle)
            _openMainBtn.Style = flatStyle;
        _openMainBtn.Click += (_, _) =>
        {
            Hide();
            _ownerMain.RestoreFromTray();
        };
        Grid.SetColumn(_openMainBtn, 3);
        headerGrid.Children.Add(_openMainBtn);
        rootStack.Children.Add(headerGrid);

        // 2. Live Dual Speed Tiles (Download / Upload)
        var speedGrid = new Grid { Margin = new Thickness(0, 0, 0, 9), FlowDirection = System.Windows.FlowDirection.LeftToRight };
        speedGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        speedGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(8) });
        speedGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        var (downCard, downVal) = BuildSpeedTile("↓ DOWNLOAD", "#34D399");
        _downSpeedVal = downVal;
        Grid.SetColumn(downCard, 0);
        speedGrid.Children.Add(downCard);

        var (upCard, upVal) = BuildSpeedTile("↑ UPLOAD", "#60A5FA");
        _upSpeedVal = upVal;
        Grid.SetColumn(upCard, 2);
        speedGrid.Children.Add(upCard);
        rootStack.Children.Add(speedGrid);

        // 3. Account Quota & Days Remaining Card
        var quotaCard = new Border
        {
            CornerRadius = new CornerRadius(12),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(10, 8, 10, 9),
            Margin = new Thickness(0, 0, 0, 9),
            Tag = "InsetCard"
        };
        var quotaStack = new StackPanel();
        var quotaTopRow = new Grid { Margin = new Thickness(0, 0, 0, 4), FlowDirection = System.Windows.FlowDirection.LeftToRight };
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
            CornerRadius = new CornerRadius(6),
            Background = BrushHex("#1E2ACC8A"),
            BorderBrush = BrushHex("#4D2ACC8A"),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(6, 1.5, 6, 1.5),
            Child = _daysBadgeText
        };
        Grid.SetColumn(_daysBadgeBorder, 1);
        quotaTopRow.Children.Add(_daysBadgeBorder);
        quotaStack.Children.Add(quotaTopRow);

        _quotaNumsText = new TextBlock
        {
            Text = "0.00 GB / ∞",
            FlowDirection = System.Windows.FlowDirection.LeftToRight,
            FontFamily = new FontFamily("Consolas"),
            FontSize = 10.2,
            FontWeight = FontWeights.Bold,
            Margin = new Thickness(0, 0, 0, 5)
        };
        quotaStack.Children.Add(_quotaNumsText);

        _quotaFillBorder = new Border
        {
            CornerRadius = new CornerRadius(3),
            HorizontalAlignment = HorizontalAlignment.Left,
            Width = 24,
            Background = BrushHex("#4CD08A")
        };
        _quotaTrackBorder = new Border
        {
            Height = 5.5,
            CornerRadius = new CornerRadius(3),
            Background = BrushHex("#3364748B"),
            Child = _quotaFillBorder
        };
        quotaStack.Children.Add(_quotaTrackBorder);
        quotaCard.Child = quotaStack;
        rootStack.Children.Add(quotaCard);

        // 4. 1-Click Quick Country Switcher Bar (◀  [Flag + Country + Ping ▾]  ▶)
        var switcherGrid = new Grid { Margin = new Thickness(0, 0, 0, 8), FlowDirection = System.Windows.FlowDirection.LeftToRight };
        switcherGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        switcherGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        switcherGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        var prevBtn = BuildArrowChip("◀");
        prevBtn.Margin = new Thickness(0, 0, 6, 0);
        prevBtn.MouseLeftButtonUp += (_, _) => CycleCountry(-1);
        Grid.SetColumn(prevBtn, 0);
        switcherGrid.Children.Add(prevBtn);

        var centerCountryCard = new Border
        {
            CornerRadius = new CornerRadius(12),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(9, 6, 9, 6),
            Cursor = Cursors.Hand,
            Tag = "InsetCard"
        };
        var centerCountryGrid = new Grid();
        centerCountryGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        centerCountryGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        centerCountryGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        _activeFlag = new CountryFlagBadge
        {
            CountryCode = "GL",
            IsCircular = false,
            Width = 30,
            Height = 20,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(0, 0, 8, 0)
        };
        Grid.SetColumn(_activeFlag, 0);
        centerCountryGrid.Children.Add(_activeFlag);

        _activeCountryName = new TextBlock
        {
            Text = "—",
            FontSize = 11.2,
            FontWeight = FontWeights.Bold,
            VerticalAlignment = VerticalAlignment.Center,
            TextTrimming = TextTrimming.CharacterEllipsis
        };
        Grid.SetColumn(_activeCountryName, 1);
        centerCountryGrid.Children.Add(_activeCountryName);

        _activePingText = new TextBlock
        {
            Text = "▾",
            FontSize = 9.8,
            FontWeight = FontWeights.Bold,
            Foreground = BrushHex("#34D399"),
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(6, 0, 0, 0)
        };
        Grid.SetColumn(_activePingText, 2);
        centerCountryGrid.Children.Add(_activePingText);

        centerCountryCard.Child = centerCountryGrid;
        centerCountryCard.MouseLeftButtonUp += (_, _) => ToggleQuickCountryDropdown();
        Grid.SetColumn(centerCountryCard, 1);
        switcherGrid.Children.Add(centerCountryCard);

        var nextBtn = BuildArrowChip("▶");
        nextBtn.Margin = new Thickness(6, 0, 0, 0);
        nextBtn.MouseLeftButtonUp += (_, _) => CycleCountry(+1);
        Grid.SetColumn(nextBtn, 2);
        switcherGrid.Children.Add(nextBtn);
        rootStack.Children.Add(switcherGrid);

        // Expandable Quick Country List (1-click country jump!)
        _countryListStack = new StackPanel();
        _countryListHost = new Border
        {
            Visibility = Visibility.Collapsed,
            MaxHeight = 148,
            CornerRadius = new CornerRadius(12),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(5),
            Margin = new Thickness(0, 0, 0, 9),
            Tag = "InsetCard",
            Child = new ScrollViewer
            {
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                Content = _countryListStack
            }
        };
        rootStack.Children.Add(_countryListHost);

        // 5. Instant Connect / Disconnect Action Pill
        _connectActionText = new TextBlock
        {
            Text = "⚡ اتصال سریع",
            Foreground = Brushes.White,
            FontSize = 11.8,
            FontWeight = FontWeights.ExtraBold,
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center
        };
        _connectActionPill = new Border
        {
            Height = 38,
            CornerRadius = new CornerRadius(13),
            Cursor = Cursors.Hand,
            BorderThickness = new Thickness(1),
            Child = _connectActionText
        };
        _connectActionPill.MouseLeftButtonUp += (_, _) => _ownerMain.ToggleConnectFromMiniWidget();
        rootStack.Children.Add(_connectActionPill);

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
        double h = ActualHeight > 40 ? ActualHeight : 310;
        double w = ActualWidth > 40 ? ActualWidth : Width;
        Left = Math.Max(workArea.Left + 8, workArea.Right - w - 8);
        Top = Math.Max(workArea.Top + 8, workArea.Bottom - h - 8);
    }

    private (Border Card, TextBlock ValText) BuildSpeedTile(string title, string valHex)
    {
        var valTxt = new TextBlock
        {
            Text = "0.0 KB/s",
            FontFamily = new FontFamily("Consolas"),
            FontSize = 12.0,
            FontWeight = FontWeights.ExtraBold,
            Foreground = BrushHex(valHex),
            Margin = new Thickness(0, 2, 0, 0)
        };
        var st = new StackPanel();
        st.Children.Add(new TextBlock
        {
            Text = title,
            FontSize = 8.8,
            FontWeight = FontWeights.Bold,
            Foreground = BrushHex("#94A3B8")
        });
        st.Children.Add(valTxt);
        var card = new Border
        {
            CornerRadius = new CornerRadius(11),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(10, 6, 10, 7),
            Tag = "InsetCard",
            Child = st
        };
        return (card, valTxt);
    }

    private Border BuildArrowChip(string symbol)
    {
        return new Border
        {
            Width = 32,
            Height = 34,
            CornerRadius = new CornerRadius(10),
            BorderThickness = new Thickness(1),
            Cursor = Cursors.Hand,
            Tag = "InsetCard",
            Child = new TextBlock
            {
                Text = symbol,
                FontSize = 10.5,
                FontWeight = FontWeights.ExtraBold,
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center
            }
        };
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
                Width = 24,
                Height = 16,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 8, 0)
            };
            Grid.SetColumn(flag, 0);
            rowGrid.Children.Add(flag);

            var nameTxt = new TextBlock
            {
                Text = srv.Name,
                FontSize = 10.4,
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
                Text = srv.LatencyMs > 0 ? $"{srv.LatencyMs} ms" : srv.ProtocolBadge,
                FontFamily = new FontFamily("Consolas"),
                FontSize = 9.4,
                FontWeight = FontWeights.Bold,
                Foreground = srv.LatencyMs > 0 ? BrushHex("#34D399") : BrushHex("#94A3B8"),
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(6, 0, 0, 0)
            };
            Grid.SetColumn(pingTxt, 2);
            rowGrid.Children.Add(pingTxt);

            var rowBorder = new Border
            {
                CornerRadius = new CornerRadius(8),
                Padding = new Thickness(7, 5, 7, 5),
                Margin = new Thickness(0, 0, 0, 2),
                Cursor = Cursors.Hand,
                Background = isCur ? BrushHex("#28818CF8") : Brushes.Transparent,
                BorderBrush = isCur ? BrushHex("#66818CF8") : Brushes.Transparent,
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

        // Theme glass palette
        string glassBg = snap.IsLight ? "#F5F8FAFC" : "#F00D1426";
        string glassBd = snap.IsConnected
            ? "#662ACC8A"
            : (snap.IsConnecting ? "#66FBBF24" : (snap.HasError ? "#66FB7185" : "#55818CF8"));
        string insetBg = snap.IsLight ? "#EEF1F5F9" : "#CC141E34";
        string insetBd = snap.IsLight ? "#CBD5E1" : "#2D3A58";
        string fgPrimary = snap.IsLight ? "#0F172A" : "#F8FAFC";
        string fgSecondary = snap.IsLight ? "#334155" : "#CBD5E1";

        _outerGlassCard.Background = BrushHex(glassBg);
        _outerGlassCard.BorderBrush = BrushHex(glassBd);

        ApplyInsetTheme(_outerGlassCard, BrushHex(insetBg), BrushHex(insetBd), BrushHex(fgPrimary));

        _openMainBtn.ToolTip = snap.IsFa ? "باز کردن پنجره اصلی برنامه" : "Open full SeyyedVPN window";

        if (snap.IsConnecting)
        {
            _statusDot.Fill = BrushHex("#FBBF24");
            _statusLabel.Text = snap.IsFa ? "در حال اتصال..." : "CONNECTING...";
            _statusLabel.Foreground = BrushHex("#FBBF24");
        }
        else if (snap.IsConnected)
        {
            _statusDot.Fill = BrushHex("#2ACC8A");
            _statusLabel.Text = snap.IsFa ? "● متصل و ایمن" : "● CONNECTED";
            _statusLabel.Foreground = BrushHex(snap.IsLight ? "#059669" : "#34D399");
        }
        else if (snap.HasError)
        {
            _statusDot.Fill = BrushHex("#FB7185");
            _statusLabel.Text = snap.IsFa ? "✕ خطا / قطع ارتباط" : "✕ DROPPED";
            _statusLabel.Foreground = BrushHex("#FB7185");
        }
        else
        {
            _statusDot.Fill = BrushHex("#64748B");
            _statusLabel.Text = "SEYYEDVPN";
            _statusLabel.Foreground = BrushHex(fgPrimary);
        }

        _timerText.Text = snap.TimerStr;
        _downSpeedVal.Text = snap.DownStr;
        _upSpeedVal.Text = snap.UpStr;

        _quotaUserText.Text = snap.Username;
        _quotaUserText.Foreground = BrushHex(fgPrimary);
        _daysBadgeText.Text = snap.DaysBadge;
        _quotaNumsText.Text = snap.QuotaLine;
        _quotaNumsText.Foreground = BrushHex(fgSecondary);

        double trackW = _quotaTrackBorder.ActualWidth > 20 ? _quotaTrackBorder.ActualWidth : 260;
        _quotaFillBorder.Width = Math.Max(6, trackW * Math.Clamp(snap.QuotaRatio, 0.02, 1.0));
        _quotaFillBorder.Background = BrushHex(snap.QuotaColorHex);

        if (snap.CurrentServer != null)
        {
            _activeFlag.CountryCode = snap.CurrentServer.CountryCode;
            _activeCountryName.Text = snap.CurrentServer.Name;
            _activeCountryName.Foreground = BrushHex(fgPrimary);
            _activePingText.Text = snap.CurrentServer.LatencyMs > 0
                ? $"{UiDigitLocalizer.Digits($"{snap.CurrentServer.LatencyMs} ms")} ▾"
                : "▾";
        }
        else
        {
            _activeFlag.CountryCode = "GL";
            _activeCountryName.Text = snap.IsFa ? "انتخاب سرور" : "Select Server";
            _activeCountryName.Foreground = BrushHex(fgSecondary);
            _activePingText.Text = "▾";
        }

        if (snap.IsConnecting)
        {
            _connectActionPill.Background = BrushHex("#2EF59E0B");
            _connectActionPill.BorderBrush = BrushHex("#77F59E0B");
            _connectActionText.Text = snap.IsFa ? "✕ لغو اتصال" : "✕ Cancel Connecting";
            _connectActionText.Foreground = BrushHex(snap.IsLight ? "#B45309" : "#FDE68A");
        }
        else if (snap.IsConnected)
        {
            _connectActionPill.Background = BrushHex("#2EFB7185");
            _connectActionPill.BorderBrush = BrushHex("#77FB7185");
            _connectActionText.Text = snap.IsFa ? "⏹ قطع اتصال" : "⏹ Disconnect VPN";
            _connectActionText.Foreground = BrushHex(snap.IsLight ? "#BE123C" : "#FECDD3");
        }
        else
        {
            if (Application.Current.TryFindResource("BrandAccentGradient") is Brush grad)
                _connectActionPill.Background = grad;
            else
                _connectActionPill.Background = BrushHex("#6366F1");
            _connectActionPill.BorderBrush = BrushHex("#88818CF8");
            _connectActionText.Text = snap.IsFa ? "⚡ اتصال سریع" : "⚡ Quick Connect";
            _connectActionText.Foreground = Brushes.White;
        }
    }

    private static void ApplyInsetTheme(DependencyObject parent, SolidColorBrush bg, SolidColorBrush bd, SolidColorBrush fg)
    {
        int count = VisualTreeHelper.GetChildrenCount(parent);
        for (int i = 0; i < count; i++)
        {
            var child = VisualTreeHelper.GetChild(parent, i);
            if (child is Border b && Equals(b.Tag, "InsetCard"))
            {
                b.Background = bg;
                b.BorderBrush = bd;
                if (b.Child is TextBlock arrowTxt)
                    arrowTxt.Foreground = fg;
            }
            ApplyInsetTheme(child, bg, bd, fg);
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
