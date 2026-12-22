using System.Globalization;
using System.IO;
using System.Net.Http;
using System.Text;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Shapes;
using System.Windows.Threading;
using WindRay.Models;
using WindRay.Services;
using Brush = System.Windows.Media.Brush;
using Brushes = System.Windows.Media.Brushes;
using Button = System.Windows.Controls.Button;
using Color = System.Windows.Media.Color;
using ColorConverter = System.Windows.Media.ColorConverter;
using HorizontalAlignment = System.Windows.HorizontalAlignment;
using Orientation = System.Windows.Controls.Orientation;
using Panel = System.Windows.Controls.Panel;
using Point = System.Windows.Point;
using Rectangle = System.Windows.Shapes.Rectangle;
using TextBox = System.Windows.Controls.TextBox;

namespace WindRay.Controls;

/// <summary>
/// Full-featured 60 FPS animated 3-step Subscription Studio:
/// 3-column bento tier cards with rotating beam + sheen, sticky summary dock,
/// 3D mouse-tilt bank card, rotating sonar radar, BEP20 laser QR, and self-drawing SVG checkmark.
/// </summary>
public sealed class ShopStudioView : Grid
{
    private sealed class PlanDto
    {
        public int Id { get; set; }
        public string NameFa { get; set; } = "";
        public string Badge { get; set; } = "";
        public string DescFa { get; set; } = "";
        public double DataGb { get; set; }
        public int DurationDays { get; set; }
        public int MaxDevices { get; set; }
        public int PriceToman { get; set; }
        public double PriceUsdt { get; set; }
        public bool IsFeatured { get; set; }
    }

    private sealed class LookupAccountInfo
    {
        public string RenewTargetToken { get; set; } = "";
        public string DisplayUsername { get; set; } = "";
        public string LoginUsername { get; set; } = "";
        public bool HasAppCredentials { get; set; }
        public string Status { get; set; } = "active";
        public string StatusFa { get; set; } = "";
        public double UsedGb { get; set; }
        public double LimitGb { get; set; }
        public double RemainingGb { get; set; }
        public int RemainingDays { get; set; }
    }

    private string _mode = "renew";
    private string _sessionToken = "";
    private string _accountUsername = "کاربر";
    private Action? _onRenewSuccess;
    private Action<string, string>? _onNewAccountSuccess;
    private Action<string, string, bool>? _onPreLoginRenewSuccess;
    private Action? _onCloseRequested;

    private string _preLoginLookupInput = "";
    private LookupAccountInfo? _lookedUpAccount;
    private bool _lookupBusy;

    private bool IsLoggedIn => !string.IsNullOrWhiteSpace(_sessionToken);

    private readonly StackPanel _rootStack;
    private readonly Border _feedbackBanner;
    private readonly TextBlock _feedbackText;
    private readonly DispatcherTimer _pollTimer;
    private readonly DispatcherTimer _countdownTimer;

    private List<PlanDto> _plans = [];
    private bool _cardEnabled = true;
    private bool _bep20Enabled = true;
    private int _selectedPlanId;
    private string _selectedMethod = "card";
    private string _appliedCoupon = "";
    private int _discountToman;
    private string _couponNote = "";
    private string _newUsername = "";
    private string _newPassword = "";
    private string _activeOrderCode = "";
    private JsonElement? _activeOrder;
    private string _receiptB64 = "";
    private int _currentManualUnlockSec = 300;
    private bool _lastCheckoutManualUnlocked;
    private bool _manualDrawerOpen;
    private bool _isRenderShotMode;

    private TextBlock? _countdownText;
    private Border? _countdownFill;

    public ShopStudioView()
    {
        FlowDirection = System.Windows.FlowDirection.RightToLeft;
        Margin = new Thickness(0);

        RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });

        _feedbackText = new TextBlock
        {
            FontSize = 11.8,
            FontWeight = FontWeights.Bold,
            TextWrapping = TextWrapping.Wrap
        };
        _feedbackText.SetResourceReference(TextBlock.ForegroundProperty, "ThemeEmeraldText");
        _feedbackBanner = new Border
        {
            CornerRadius = new CornerRadius(10),
            Padding = new Thickness(12, 7, 12, 7),
            Margin = new Thickness(0, 0, 0, 10),
            BorderThickness = new Thickness(1),
            Visibility = Visibility.Collapsed,
            Child = _feedbackText
        };
        _feedbackBanner.SetResourceReference(Border.BackgroundProperty, "ThemeEmeraldBg");
        _feedbackBanner.SetResourceReference(Border.BorderBrushProperty, "ThemeEmeraldBorder");
        SetRow(_feedbackBanner, 0);
        Children.Add(_feedbackBanner);

        _rootStack = new StackPanel { Margin = new Thickness(2, 0, 2, 12) };
        var scroller = new ScrollViewer
        {
            Content = _rootStack,
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled
        };
        SetRow(scroller, 1);
        Children.Add(scroller);

        _pollTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(6) };
        _pollTimer.Tick += async (_, _) => await PollOrderAsync();

        _countdownTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _countdownTimer.Tick += (_, _) => OnCountdownTick();

        Unloaded += (_, _) => StopTimers();
    }

    public void Configure(
        string mode,
        string sessionToken,
        string accountUsername,
        Action? onRenewSuccess,
        Action<string, string>? onNewAccountSuccess,
        Action? onCloseRequested,
        string initialLookupIdentifier = "",
        Action<string, string, bool>? onPreLoginRenewSuccess = null)
    {
        _mode = string.IsNullOrWhiteSpace(mode) ? "renew" : mode;
        _sessionToken = sessionToken ?? "";
        _accountUsername = string.IsNullOrWhiteSpace(accountUsername) ? "کاربر" : accountUsername;
        _onRenewSuccess = onRenewSuccess;
        _onNewAccountSuccess = onNewAccountSuccess;
        _onPreLoginRenewSuccess = onPreLoginRenewSuccess;
        _onCloseRequested = onCloseRequested;
        _preLoginLookupInput = (initialLookupIdentifier ?? "").Trim();
        _lookedUpAccount = null;
        _lookupBusy = false;
        _isRenderShotMode = false;
        _feedbackBanner.Visibility = Visibility.Collapsed;
    }

    public void StopTimers()
    {
        _pollTimer.Stop();
        _countdownTimer.Stop();
    }

    public async Task OpenAndLoadAsync()
    {
        StopTimers();
        _activeOrder = null;
        _activeOrderCode = "";
        _receiptB64 = "";
        _manualDrawerOpen = false;
        await LoadCatalogAsync();
        if (!IsLoggedIn && _mode == "renew" && !string.IsNullOrWhiteSpace(_preLoginLookupInput) && _lookedUpAccount == null)
        {
            await LookupAccountAsync(_preLoginLookupInput, renderAfter: true);
        }
    }

    public void LoadDemoForRenderShot(int step = 1)
    {
        StopTimers();
        _isRenderShotMode = true;
        _feedbackBanner.Visibility = Visibility.Collapsed;
        _cardEnabled = true;
        _bep20Enabled = true;
        _selectedMethod = "card";
        _appliedCoupon = "OFF20";
        _discountToman = 49000;
        _couponNote = "کد تخفیف ۲۰٪ با موفقیت اعمال شد";

        _plans =
        [
            new PlanDto { Id = 1, NameFa = "یک‌ماهه ۵۰ گیگ", Badge = "اقتصادی", DescFa = "مناسب استفاده روزمره، تلگرام، اینستاگرام و وب‌گردی", DataGb = 50, DurationDays = 30, MaxDevices = 3, PriceToman = 145000, PriceUsdt = 1.80 },
            new PlanDto { Id = 2, NameFa = "یک‌ماهه ۱۰۰ گیگ", Badge = "پرفروش‌ترین", DescFa = "سرعت نامحدود، اولویت VIP روی گیم، یوتیوب و استریم 4K", DataGb = 100, DurationDays = 30, MaxDevices = 4, PriceToman = 245000, PriceUsdt = 3.00, IsFeatured = true },
            new PlanDto { Id = 3, NameFa = "سه‌ماهه ۲۵۰ گیگ", Badge = "حرفه‌ای + AI", DescFa = "ایده‌آل ترید، برنامه‌نویسی، هوش مصنوعی و چند دستگاه", DataGb = 250, DurationDays = 90, MaxDevices = 5, PriceToman = 590000, PriceUsdt = 7.20 },
            new PlanDto { Id = 4, NameFa = "تست ۱۰ گیگ", Badge = "استارتر", DescFa = "بسته سریع ۱۰ روزه برای تست سرعت و پایداری سرورها", DataGb = 10, DurationDays = 10, MaxDevices = 2, PriceToman = 39000, PriceUsdt = 0.50 },
            new PlanDto { Id = 5, NameFa = "شش‌ماهه ۵۰۰ گیگ", Badge = "خانوادگی", DescFa = "حجم سنگین + پشتیبانی اختصاصی درگاه‌های پایدار", DataGb = 500, DurationDays = 180, MaxDevices = 6, PriceToman = 1090000, PriceUsdt = 13.40 },
            new PlanDto { Id = 6, NameFa = "یکساله ۱ ترابایت", Badge = "پرچمدار", DescFa = "یک سال اینترنت بی‌دغدغه با بالاترین ضریب صرفه‌جویی", DataGb = 1000, DurationDays = 365, MaxDevices = 8, PriceToman = 1980000, PriceUsdt = 24.50 }
        ];
        _selectedPlanId = 2;

        if (step == 2)
        {
            const string demoOrdJson = """
            {
              "order_code": "ORD-8492",
              "status": "pending",
              "payment_method": "card",
              "exact_toman": 196861,
              "exact_usdt": 2.400,
              "card_number": "6037997544182910",
              "card_holder": "امیرحسین سیدی",
              "bank_name": "بانک ملی ایران",
              "bep20_wallet": "0x742d35Cc6634C0532925a3b844Bc9e7595f8f2A1",
              "manual_unlock_in_sec": 299
            }
            """;
            using var doc = JsonDocument.Parse(demoOrdJson);
            _activeOrder = doc.RootElement.Clone();
            _activeOrderCode = "ORD-8492";
            RenderCheckout(_activeOrder.Value, 299, animate: false);
            return;
        }

        RenderCatalog(animate: false);
    }

    private void ShowInlineFeedback(string msg, bool isError = false)
    {
        _feedbackText.Text = msg;
        _feedbackBanner.SetResourceReference(Border.BackgroundProperty, isError ? "ThemeCrimsonBg" : "ThemeEmeraldBg");
        _feedbackBanner.SetResourceReference(Border.BorderBrushProperty, isError ? "ThemeCrimsonBorder" : "ThemeEmeraldBorder");
        _feedbackText.SetResourceReference(TextBlock.ForegroundProperty, isError ? "ThemeCrimsonText" : "ThemeEmeraldText");
        _feedbackBanner.Visibility = Visibility.Visible;
    }

    private static SolidColorBrush BrushHex(string hex)
    {
        var b = (SolidColorBrush)new BrushConverter().ConvertFromString(hex)!;
        b.Freeze();
        return b;
    }

    private static LinearGradientBrush GradBrush(string c1, string c2, double angle = 35)
    {
        var g = new LinearGradientBrush { StartPoint = new Point(0, 0), EndPoint = new Point(1, 1) };
        g.GradientStops.Add(new GradientStop((Color)ColorConverter.ConvertFromString(c1), 0));
        g.GradientStops.Add(new GradientStop((Color)ColorConverter.ConvertFromString(c2), 1));
        if (Math.Abs(angle) > 0.1) g.RelativeTransform = new RotateTransform(angle, 0.5, 0.5);
        return g;
    }

    private static string Fmt(int n) => UiDigitLocalizer.Digits(n.ToString("#,0", CultureInfo.InvariantCulture));

    private static string FormatCardGroups(string raw)
    {
        string digits = new(raw.Where(char.IsDigit).ToArray());
        if (digits.Length < 12) return raw;
        var sb = new StringBuilder();
        for (int i = 0; i < digits.Length; i++)
        {
            if (i > 0 && i % 4 == 0) sb.Append("  ");
            sb.Append(digits[i]);
        }
        return sb.ToString();
    }

    private Button MakeActionButton(string text, Brush? bg, Brush? fg, Action onClick, Brush? border = null, double fontSize = 12.5, Thickness? pad = null, double radius = 11)
    {
        var btn = new Button
        {
            Content = text,
            Foreground = fg ?? Brushes.White,
            Background = bg ?? GradBrush("#10B981", "#0EA5E9", 0),
            BorderBrush = border ?? Brushes.Transparent,
            BorderThickness = new Thickness(border != null ? 1.1 : 0),
            FontSize = fontSize,
            FontWeight = FontWeights.Bold,
            Padding = pad ?? new Thickness(14, 9, 14, 9),
            Cursor = System.Windows.Input.Cursors.Hand,
            RenderTransformOrigin = new Point(0.5, 0.5),
            RenderTransform = new ScaleTransform(1, 1)
        };
        var tpl = new ControlTemplate(typeof(Button));
        var bdFactory = new FrameworkElementFactory(typeof(Border));
        bdFactory.SetValue(Border.CornerRadiusProperty, new CornerRadius(radius));
        bdFactory.SetBinding(Border.BackgroundProperty, new System.Windows.Data.Binding("Background") { RelativeSource = System.Windows.Data.RelativeSource.TemplatedParent });
        bdFactory.SetBinding(Border.BorderBrushProperty, new System.Windows.Data.Binding("BorderBrush") { RelativeSource = System.Windows.Data.RelativeSource.TemplatedParent });
        bdFactory.SetBinding(Border.BorderThicknessProperty, new System.Windows.Data.Binding("BorderThickness") { RelativeSource = System.Windows.Data.RelativeSource.TemplatedParent });
        bdFactory.SetBinding(Border.PaddingProperty, new System.Windows.Data.Binding("Padding") { RelativeSource = System.Windows.Data.RelativeSource.TemplatedParent });

        var cp = new FrameworkElementFactory(typeof(ContentPresenter));
        cp.SetValue(HorizontalAlignmentProperty, HorizontalAlignment.Center);
        cp.SetValue(VerticalAlignmentProperty, VerticalAlignment.Center);
        bdFactory.AppendChild(cp);
        tpl.VisualTree = bdFactory;
        btn.Template = tpl;

        btn.MouseEnter += (_, _) =>
        {
            if (_isRenderShotMode) return;
            ((ScaleTransform)btn.RenderTransform).BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1.025, TimeSpan.FromMilliseconds(140)));
            ((ScaleTransform)btn.RenderTransform).BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1.025, TimeSpan.FromMilliseconds(140)));
        };
        btn.MouseLeave += (_, _) =>
        {
            if (_isRenderShotMode) return;
            ((ScaleTransform)btn.RenderTransform).BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1.0, TimeSpan.FromMilliseconds(140)));
            ((ScaleTransform)btn.RenderTransform).BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1.0, TimeSpan.FromMilliseconds(140)));
        };
        btn.Click += (_, e) =>
        {
            e.Handled = true;
            onClick();
        };
        return btn;
    }

    private UIElement BuildTopHeader(int step)
    {
        var wrap = new StackPanel { Margin = new Thickness(0, 0, 0, 12) };

        var headerGrid = new Grid { Margin = new Thickness(0, 0, 0, 10) };
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        // Left: Animated floating gem badge + titles
        var leftSp = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        var gemFloat = new TranslateTransform(0, 0);
        if (!_isRenderShotMode)
        {
            gemFloat.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(0, -3.5, TimeSpan.FromSeconds(1.6))
            {
                AutoReverse = true,
                RepeatBehavior = RepeatBehavior.Forever,
                EasingFunction = new SineEase { EasingMode = EasingMode.EaseInOut }
            });
        }
        var gemBox = new Border
        {
            Width = 42,
            Height = 42,
            CornerRadius = new CornerRadius(13),
            BorderThickness = new Thickness(1.2),
            Margin = new Thickness(0, 0, 11, 0),
            RenderTransform = gemFloat,
            Child = new TextBlock { Text = "💎", FontSize = 18, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center }
        };
        gemBox.SetResourceReference(Border.BackgroundProperty, "ThemeEmeraldBg");
        gemBox.SetResourceReference(Border.BorderBrushProperty, "ThemeEmeraldBorder");
        leftSp.Children.Add(gemBox);

        var titles = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        var hTitle = new TextBlock
        {
            Text = _mode == "new_account" ? "خرید اشتراک جدید Seyyed" : "استودیوی اشتراک و تمدید هوشمند",
            FontSize = 18,
            FontWeight = FontWeights.ExtraBold
        };
        hTitle.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextPrimary");
        var hSub = new TextBlock
        {
            Text = "تحویل خودکار زیر ۱۰ ثانیه • کارت‌به‌کارت هوشمند + BEP20 آنی",
            FontSize = 11.2,
            Margin = new Thickness(0, 2, 0, 0)
        };
        hSub.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
        titles.Children.Add(hTitle);
        titles.Children.Add(hSub);
        leftSp.Children.Add(titles);
        SetColumn(leftSp, 0);
        headerGrid.Children.Add(leftSp);

        // Right: 3-Step Visual Stepper + Crisp Close Button
        var rightSp = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };

        var stepperBd = new Border
        {
            CornerRadius = new CornerRadius(11),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(4),
            Margin = new Thickness(0, 0, 10, 0)
        };
        stepperBd.SetResourceReference(Border.BackgroundProperty, "ThemeBgCard");
        stepperBd.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
        var stepperStack = new StackPanel { Orientation = Orientation.Horizontal };
        string[] steps = ["۱. انتخاب پلن", "۲. پرداخت دقیق", "۳. فعال‌سازی آنی"];
        for (int i = 0; i < steps.Length; i++)
        {
            bool isCur = (i + 1) == step;
            bool done = (i + 1) < step;
            var pill = new Border
            {
                CornerRadius = new CornerRadius(8),
                Padding = new Thickness(10, 5, 10, 5),
                Margin = new Thickness(i == 0 ? 0 : 4, 0, 0, 0),
                Background = isCur ? GradBrush("#10B981", "#0D9488", 0) : Brushes.Transparent
            };
            if (done) pill.SetResourceReference(Border.BackgroundProperty, "ThemeEmeraldBg");

            var lbl = new TextBlock
            {
                Text = steps[i],
                FontSize = 11.2,
                FontWeight = isCur ? FontWeights.ExtraBold : FontWeights.SemiBold
            };
            if (isCur) lbl.Foreground = Brushes.White;
            else if (done) lbl.SetResourceReference(TextBlock.ForegroundProperty, "ThemeEmeraldText");
            else lbl.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
            pill.Child = lbl;
            stepperStack.Children.Add(pill);
        }
        stepperBd.Child = stepperStack;
        rightSp.Children.Add(stepperBd);

        var closeFg = BrushHex("#FB7185");
        var closeBg = BrushHex("#22F43F5E");
        var closeBorder = BrushHex("#66F43F5E");
        var closeBtn = MakeActionButton("✕  بستن (Esc)", closeBg, closeFg, () =>
        {
            StopTimers();
            _onCloseRequested?.Invoke();
        }, closeBorder, 11.5, new Thickness(12, 7, 12, 7), 10);
        rightSp.Children.Add(closeBtn);
        SetColumn(rightSp, 1);
        headerGrid.Children.Add(rightSp);

        wrap.Children.Add(headerGrid);

        // Target account banner OR Pre-Login Mode Switcher + Account Lookup Studio
        if (!IsLoggedIn && step == 1)
        {
            wrap.Children.Add(BuildPreLoginModeAndLookupBar());
            return wrap;
        }

        var targetBanner = new Border
        {
            CornerRadius = new CornerRadius(12),
            Padding = new Thickness(14, 8, 14, 8),
            BorderThickness = new Thickness(1)
        };
        targetBanner.SetResourceReference(Border.BackgroundProperty, "ThemeEmeraldBg");
        targetBanner.SetResourceReference(Border.BorderBrushProperty, "ThemeEmeraldBorder");
        var tbGrid = new Grid();
        string targetDisplayUser = (!IsLoggedIn && _lookedUpAccount != null) ? _lookedUpAccount.DisplayUsername : _accountUsername;
        var tbTxt = new TextBlock
        {
            Text = _mode == "new_account"
                ? "حساب هدف: ساخت و تحویل فوری اشتراک کاملاً جدید با لینک ساب اختصاصی"
                : $"حساب هدف: تمدید و افزایش حجم اکانت «{targetDisplayUser}» (باقی‌مانده فعلی به پلن جدید اضافه می‌شود)",
            FontSize = 11.8,
            FontWeight = FontWeights.SemiBold,
            VerticalAlignment = VerticalAlignment.Center
        };
        tbTxt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextPrimary");
        tbGrid.Children.Add(tbTxt);

        var syncTag = new TextBlock
        {
            Text = "AUTO-SYNC ACTIVE",
            FlowDirection = System.Windows.FlowDirection.LeftToRight,
            HorizontalAlignment = HorizontalAlignment.Right,
            VerticalAlignment = VerticalAlignment.Center,
            FontSize = 10.5,
            FontWeight = FontWeights.Bold
        };
        syncTag.SetResourceReference(TextBlock.ForegroundProperty, "ThemeEmeraldText");
        tbGrid.Children.Add(syncTag);
        targetBanner.Child = tbGrid;
        wrap.Children.Add(targetBanner);

        return wrap;
    }

    private UIElement BuildPreLoginModeAndLookupBar()
    {
        var panel = new StackPanel();

        // 1) 2-Mode Segmented Switcher: [ 🔄 تمدید بسته / اکانت قبلی ]  [ ✨ خرید اشتراک جدید ]
        var switchCard = new Border
        {
            CornerRadius = new CornerRadius(13),
            Padding = new Thickness(5),
            BorderThickness = new Thickness(1.1),
            Margin = new Thickness(0, 0, 0, 10)
        };
        switchCard.SetResourceReference(Border.BackgroundProperty, "ThemeBgCard");
        switchCard.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");

        var swGrid = new Grid();
        swGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        swGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(6) });
        swGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        Border MakeModeTab(string targetMode, string title, string subtitle)
        {
            bool active = _mode == targetMode;
            var tab = new Border
            {
                CornerRadius = new CornerRadius(10),
                Padding = new Thickness(12, 8, 12, 8),
                BorderThickness = new Thickness(active ? 1.4 : 0),
                Cursor = System.Windows.Input.Cursors.Hand,
                Background = active
                    ? (targetMode == "renew" ? GradBrush("#7C3AED", "#0EA5E9", 0) : GradBrush("#10B981", "#0D9488", 0))
                    : Brushes.Transparent
            };
            if (active)
                tab.BorderBrush = BrushHex("#55FFFFFF");

            var sp = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center };
            var t1 = new TextBlock
            {
                Text = title,
                FontSize = 12.4,
                FontWeight = FontWeights.ExtraBold,
                HorizontalAlignment = HorizontalAlignment.Center
            };
            if (active) t1.Foreground = Brushes.White;
            else t1.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextPrimary");

            var t2 = new TextBlock
            {
                Text = subtitle,
                FontSize = 10.3,
                Margin = new Thickness(0, 1.5, 0, 0),
                HorizontalAlignment = HorizontalAlignment.Center
            };
            if (active) t2.Foreground = BrushHex("#E2E8F0");
            else t2.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");

            sp.Children.Add(t1);
            sp.Children.Add(t2);
            tab.Child = sp;

            tab.MouseLeftButtonUp += (_, _) =>
            {
                if (_mode == targetMode) return;
                _mode = targetMode;
                _feedbackBanner.Visibility = Visibility.Collapsed;
                RenderCatalog(animate: false);
            };
            return tab;
        }

        var renewTab = MakeModeTab("renew", "🔄 تمدید بسته / اکانت قبلی", "شناسایی هوشمند با یوزرنیم یا لینک اشتراک (حتی اکانت منقضی‌شده)");
        var newTab = MakeModeTab("new_account", "✨ خرید اشتراک کاملاً جدید", "ساخت آنی اکانت و لینک اشتراک اختصاصی جدید");
        SetColumn(renewTab, 0);
        SetColumn(newTab, 2);
        swGrid.Children.Add(renewTab);
        swGrid.Children.Add(newTab);
        switchCard.Child = swGrid;
        panel.Children.Add(switchCard);

        if (_mode == "new_account")
        {
            var newBanner = new Border
            {
                CornerRadius = new CornerRadius(12),
                Padding = new Thickness(14, 8, 14, 8),
                BorderThickness = new Thickness(1)
            };
            newBanner.SetResourceReference(Border.BackgroundProperty, "ThemeEmeraldBg");
            newBanner.SetResourceReference(Border.BorderBrushProperty, "ThemeEmeraldBorder");
            var nbTxt = new TextBlock
            {
                Text = "حساب هدف: ساخت و تحویل فوری اشتراک کاملاً جدید با نام کاربری و رمز دلخواه شما",
                FontSize = 11.6,
                FontWeight = FontWeights.SemiBold
            };
            nbTxt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextPrimary");
            newBanner.Child = nbTxt;
            panel.Children.Add(newBanner);
            return panel;
        }

        // 2) Pre-Login Renewal Account Lookup Card
        if (_lookedUpAccount == null)
        {
            var lookupCard = new Border
            {
                CornerRadius = new CornerRadius(14),
                Padding = new Thickness(14, 11, 14, 11),
                BorderThickness = new Thickness(1.3)
            };
            lookupCard.SetResourceReference(Border.BackgroundProperty, "ThemeBgCardElevated");
            lookupCard.SetResourceReference(Border.BorderBrushProperty, "ThemeCyanBorder");

            var lSp = new StackPanel();
            var headRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 7) };
            var hTitle = new TextBlock
            {
                Text = "🔍 نام کاربری یا لینک اشتراک (ساب) خود را وارد کنید تا اکانت شما شناسایی و تمدید شود:",
                FontSize = 12,
                FontWeight = FontWeights.Bold
            };
            hTitle.SetResourceReference(TextBlock.ForegroundProperty, "ThemeCyanText");
            headRow.Children.Add(hTitle);
            lSp.Children.Add(headRow);

            var inpGrid = new Grid();
            inpGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            inpGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(8) });
            inpGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            inpGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(8) });
            inpGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var identBox = new TextBox
            {
                Text = _preLoginLookupInput,
                FlowDirection = System.Windows.FlowDirection.LeftToRight,
                Height = 36,
                Padding = new Thickness(11, 0, 11, 0),
                VerticalContentAlignment = VerticalAlignment.Center,
                FontSize = 12.5,
                BorderThickness = new Thickness(1.1),
                ToolTip = "نام کاربری (مثلاً ali2026) یا لینک کامل ساب (https://.../sub/...)"
            };
            identBox.SetResourceReference(TextBox.BackgroundProperty, "ThemeBgInput");
            identBox.SetResourceReference(TextBox.ForegroundProperty, "ThemeTextPrimary");
            identBox.SetResourceReference(TextBox.BorderBrushProperty, "ThemeBorder");
            identBox.TextChanged += (_, _) => _preLoginLookupInput = identBox.Text.Trim();
            identBox.KeyDown += async (_, ke) =>
            {
                if (ke.Key == Key.Enter)
                {
                    ke.Handled = true;
                    _preLoginLookupInput = identBox.Text.Trim();
                    await LookupAccountAsync(_preLoginLookupInput, renderAfter: true);
                }
            };
            SetColumn(identBox, 0);
            inpGrid.Children.Add(identBox);

            var pasteBtn = MakeActionButton(
                "📋 جای‌گذاری لینک",
                BrushHex("#1F8B5CF6"),
                BrushHex("#C4B5FD"),
                async () =>
                {
                    try
                    {
                        string clip = (System.Windows.Clipboard.GetText() ?? "").Trim();
                        if (!string.IsNullOrWhiteSpace(clip))
                        {
                            identBox.Text = clip;
                            _preLoginLookupInput = clip;
                            await LookupAccountAsync(clip, renderAfter: true);
                        }
                    }
                    catch { }
                },
                BrushHex("#558B5CF6"),
                11.5,
                new Thickness(12, 7, 12, 7),
                10);
            SetColumn(pasteBtn, 2);
            inpGrid.Children.Add(pasteBtn);

            var lookupBtn = MakeActionButton(
                _lookupBusy ? "⏳ در حال شناسایی..." : "⚡ شناسایی اکانت",
                GradBrush("#7C3AED", "#0EA5E9", 0),
                Brushes.White,
                async () =>
                {
                    _preLoginLookupInput = identBox.Text.Trim();
                    await LookupAccountAsync(_preLoginLookupInput, renderAfter: true);
                },
                null,
                12,
                new Thickness(15, 7, 15, 7),
                10);
            SetColumn(lookupBtn, 4);
            inpGrid.Children.Add(lookupBtn);

            lSp.Children.Add(inpGrid);

            var hintTxt = new TextBlock
            {
                Text = "💡 پشتیبانی از نام کاربری اپ، نام کاربری پاسارگارد، لینک اشتراک (https://.../sub/...) و کد SVPN حتی پس از اتمام حجم یا تاریخ.",
                FontSize = 10.6,
                Margin = new Thickness(0, 6, 0, 0)
            };
            hintTxt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
            lSp.Children.Add(hintTxt);

            lookupCard.Child = lSp;
            panel.Children.Add(lookupCard);
        }
        else
        {
            var info = _lookedUpAccount;
            var foundCard = new Border
            {
                CornerRadius = new CornerRadius(14),
                Padding = new Thickness(14, 10, 14, 10),
                BorderThickness = new Thickness(1.4)
            };
            foundCard.SetResourceReference(Border.BackgroundProperty, "ThemeEmeraldBg");
            foundCard.SetResourceReference(Border.BorderBrushProperty, "ThemeEmeraldBorder");

            var fGrid = new Grid();
            fGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            fGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var fLeft = new StackPanel();
            var topLine = new WrapPanel { VerticalAlignment = VerticalAlignment.Center };

            var okTxt = new TextBlock
            {
                Text = $"✅ اکانت شناسایی شد: «{info.DisplayUsername}»",
                FontSize = 13,
                FontWeight = FontWeights.ExtraBold,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 8, 0)
            };
            okTxt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeEmeraldText");
            topLine.Children.Add(okTxt);

            bool isWarn = info.Status is "expired" or "limited" or "disabled";
            var stBadge = new Border
            {
                CornerRadius = new CornerRadius(7),
                Padding = new Thickness(8, 2, 8, 2),
                BorderThickness = new Thickness(1),
                Margin = new Thickness(0, 0, 6, 0)
            };
            stBadge.SetResourceReference(Border.BackgroundProperty, isWarn ? "ThemeCrimsonBg" : "ThemeCyanBg");
            stBadge.SetResourceReference(Border.BorderBrushProperty, isWarn ? "ThemeCrimsonBorder" : "ThemeCyanBorder");
            var stTxt = new TextBlock { Text = info.StatusFa, FontSize = 10.5, FontWeight = FontWeights.Bold };
            stTxt.SetResourceReference(TextBlock.ForegroundProperty, isWarn ? "ThemeCrimsonText" : "ThemeCyanText");
            stBadge.Child = stTxt;
            topLine.Children.Add(stBadge);

            string volSummary = info.LimitGb > 0
                ? $"📦 مصرف: {UiDigitLocalizer.Digits(info.UsedGb.ToString("0.#", CultureInfo.InvariantCulture))} از {UiDigitLocalizer.Digits(info.LimitGb.ToString("0.#", CultureInfo.InvariantCulture))} گیگ"
                : "📦 حجم نامحدود";
            string daySummary = info.RemainingDays >= 0
                ? $"⏳ باقی‌مانده: {UiDigitLocalizer.Digits(info.RemainingDays.ToString())} روز"
                : "⏳ بدون محدودیت زمانی";

            var statsTxt = new TextBlock
            {
                Text = $"{volSummary}  •  {daySummary}",
                FontSize = 11.2,
                FontWeight = FontWeights.SemiBold,
                VerticalAlignment = VerticalAlignment.Center
            };
            statsTxt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextPrimary");
            topLine.Children.Add(statsTxt);

            fLeft.Children.Add(topLine);

            var subDesc = new TextBlock
            {
                Text = "هر بسته‌ای از لیست زیر انتخاب و پرداخت کنید، بلافاصله روی همین لینک و اکانت شارژ و فعال می‌شود.",
                FontSize = 11,
                Margin = new Thickness(0, 3, 0, 0)
            };
            subDesc.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextSecondary");
            fLeft.Children.Add(subDesc);

            SetColumn(fLeft, 0);
            fGrid.Children.Add(fLeft);

            var changeBtn = MakeActionButton(
                "✎ تغییر اکانت",
                BrushHex("#1F8B5CF6"),
                BrushHex("#C4B5FD"),
                () =>
                {
                    _lookedUpAccount = null;
                    _feedbackBanner.Visibility = Visibility.Collapsed;
                    RenderCatalog(animate: false);
                },
                BrushHex("#558B5CF6"),
                11.2,
                new Thickness(11, 6, 11, 6),
                9);
            changeBtn.VerticalAlignment = VerticalAlignment.Center;
            SetColumn(changeBtn, 1);
            fGrid.Children.Add(changeBtn);

            foundCard.Child = fGrid;
            panel.Children.Add(foundCard);
        }

        return panel;
    }

    private async Task<bool> LookupAccountAsync(string rawInput, bool renderAfter = true)
    {
        string ident = (rawInput ?? "").Trim();
        if (string.IsNullOrWhiteSpace(ident))
        {
            ShowInlineFeedback("لطفاً نام کاربری یا لینک اشتراک خود را وارد کنید.", isError: true);
            return false;
        }
        if (_lookupBusy) return false;
        _lookupBusy = true;
        try
        {
            using var http = BackendApiClient.CreateResilientHttpClient(TimeSpan.FromSeconds(12), useProxy: true);
            var payload = JsonSerializer.Serialize(new { identifier = ident });
            var res = await http.PostAsync(
                $"{BackendApiClient.ApiBaseUrl}/api/v1/shop/lookup-account",
                new StringContent(payload, Encoding.UTF8, "application/json"));
            string txt = await res.Content.ReadAsStringAsync();
            using var doc = JsonDocument.Parse(txt);
            var root = doc.RootElement;
            if (!res.IsSuccessStatusCode)
            {
                _lookedUpAccount = null;
                string err = root.TryGetProperty("detail", out var d) ? (d.GetString() ?? "اکانت پیدا نشد") : "اکانت پیدا نشد";
                ShowInlineFeedback(err, isError: true);
                if (renderAfter) RenderCatalog(animate: false);
                return false;
            }

            _lookedUpAccount = new LookupAccountInfo
            {
                RenewTargetToken = root.TryGetProperty("renew_target_token", out var rt) ? (rt.GetString() ?? "") : "",
                DisplayUsername = root.TryGetProperty("display_username", out var du) ? (du.GetString() ?? ident) : ident,
                LoginUsername = root.TryGetProperty("login_username", out var lu) ? (lu.GetString() ?? "") : "",
                HasAppCredentials = root.TryGetProperty("has_app_credentials", out var hc) && hc.GetBoolean(),
                Status = root.TryGetProperty("status", out var st) ? (st.GetString() ?? "active") : "active",
                StatusFa = root.TryGetProperty("status_fa", out var sfa) ? (sfa.GetString() ?? "شناسایی شد") : "شناسایی شد",
                UsedGb = root.TryGetProperty("used_gb", out var ug) ? ug.GetDouble() : 0,
                LimitGb = root.TryGetProperty("limit_gb", out var lg) ? lg.GetDouble() : 0,
                RemainingGb = root.TryGetProperty("remaining_gb", out var rg) ? rg.GetDouble() : 0,
                RemainingDays = root.TryGetProperty("remaining_days", out var rd) ? rd.GetInt32() : -1
            };
            _accountUsername = _lookedUpAccount.DisplayUsername;
            _feedbackBanner.Visibility = Visibility.Collapsed;
            if (renderAfter) RenderCatalog(animate: false);
            return true;
        }
        catch (Exception ex)
        {
            ShowInlineFeedback($"خطا در شناسایی اکانت: {ex.Message}", isError: true);
            return false;
        }
        finally
        {
            _lookupBusy = false;
        }
    }

    private async Task LoadCatalogAsync()
    {
        _rootStack.Children.Clear();
        _rootStack.Children.Add(BuildTopHeader(1));
        var loadTxt = new TextBlock
        {
            Text = "✨ در حال دریافت لیست پلن‌های ویژه فروشگاه...",
            FontSize = 14,
            FontWeight = FontWeights.Bold,
            HorizontalAlignment = HorizontalAlignment.Center,
            Margin = new Thickness(0, 70, 0, 70)
        };
        loadTxt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeVioletText");
        if (!_isRenderShotMode)
        {
            loadTxt.BeginAnimation(OpacityProperty, new DoubleAnimation(1.0, 0.45, TimeSpan.FromMilliseconds(900))
            {
                AutoReverse = true,
                RepeatBehavior = RepeatBehavior.Forever
            });
        }
        _rootStack.Children.Add(loadTxt);

        try
        {
            using var http = BackendApiClient.CreateResilientHttpClient(TimeSpan.FromSeconds(12), useProxy: true);
            string json = await http.GetStringAsync($"{BackendApiClient.ApiBaseUrl}/api/v1/shop/catalog");
            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;
            _cardEnabled = !root.TryGetProperty("card_enabled", out var ce) || ce.GetBoolean();
            _bep20Enabled = !root.TryGetProperty("bep20_enabled", out var be) || be.GetBoolean();
            var list = new List<PlanDto>();
            if (root.TryGetProperty("plans", out var arr) && arr.ValueKind == JsonValueKind.Array)
            {
                foreach (var p in arr.EnumerateArray())
                {
                    list.Add(new PlanDto
                    {
                        Id = p.GetProperty("id").GetInt32(),
                        NameFa = p.GetProperty("name_fa").GetString() ?? "",
                        Badge = p.TryGetProperty("badge_text", out var b) ? (b.GetString() ?? "") : "",
                        DescFa = p.TryGetProperty("description_fa", out var d) ? (d.GetString() ?? "") : "",
                        DataGb = p.GetProperty("data_gb").GetDouble(),
                        DurationDays = p.GetProperty("duration_days").GetInt32(),
                        MaxDevices = p.TryGetProperty("max_devices", out var md) ? md.GetInt32() : 3,
                        PriceToman = p.GetProperty("price_toman").GetInt32(),
                        PriceUsdt = p.GetProperty("price_usdt").GetDouble(),
                        IsFeatured = p.TryGetProperty("is_featured", out var f) && f.GetInt32() == 1
                    });
                }
            }
            _plans = list;
            if (_selectedPlanId == 0 && _plans.Count > 0)
                _selectedPlanId = (_plans.FirstOrDefault(x => x.IsFeatured) ?? _plans[0]).Id;
            if (!_cardEnabled && _bep20Enabled) _selectedMethod = "bep20";
            RenderCatalog(animate: true);
        }
        catch (Exception ex)
        {
            _rootStack.Children.Clear();
            _rootStack.Children.Add(BuildTopHeader(1));
            ShowInlineFeedback($"خطا در دریافت کاتالوگ فروشگاه: {ex.Message}", isError: true);
            _rootStack.Children.Add(MakeActionButton("↻ تلاش مجدد", GradBrush("#7C3AED", "#10B981", 0), Brushes.White, () => _ = LoadCatalogAsync()));
        }
    }

    private void RenderCatalog(bool animate = false)
    {
        _pollTimer.Stop();
        _countdownTimer.Stop();
        _rootStack.Children.Clear();
        _rootStack.Children.Add(BuildTopHeader(1));

        if (_plans.Count == 0)
        {
            var emptyTxt = new TextBlock { Text = "هیچ پلنی یافت نشد.", FontSize = 13, HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 40, 0, 20) };
            emptyTxt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
            _rootStack.Children.Add(emptyTxt);
            return;
        }

        // 2-Column Layout: 3-column bento tier grid + Sticky 290px checkout dock
        var layout = new Grid();
        layout.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        layout.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(14) });
        layout.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(290) });

        var tierGrid = new UniformGrid { Columns = 3, VerticalAlignment = VerticalAlignment.Top };
        for (int idx = 0; idx < _plans.Count; idx++)
        {
            var plan = _plans[idx];
            bool sel = plan.Id == _selectedPlanId;
            var card = BuildTierCard(plan, sel, idx, animate);
            tierGrid.Children.Add(card);
        }
        SetColumn(tierGrid, 0);
        layout.Children.Add(tierGrid);

        var dock = BuildSummaryDock();
        SetColumn(dock, 2);
        layout.Children.Add(dock);

        _rootStack.Children.Add(layout);
    }

    private Border BuildTierCard(PlanDto plan, bool sel, int idx, bool animate)
    {
        var card = new Border
        {
            CornerRadius = new CornerRadius(16),
            Padding = new Thickness(14, 13, 14, 13),
            Margin = new Thickness(5),
            BorderThickness = new Thickness(sel ? 1.8 : 1.1),
            ClipToBounds = true,
            Cursor = System.Windows.Input.Cursors.Hand
        };

        var tt = new TranslateTransform(0, 0);
        card.RenderTransform = tt;

        if (sel)
        {
            card.SetResourceReference(Border.BackgroundProperty, "ThemeBgCardElevated");
            var beamRot = new RotateTransform(0, 0.5, 0.5);
            var beam = new LinearGradientBrush { StartPoint = new Point(0, 0), EndPoint = new Point(1, 1), RelativeTransform = beamRot };
            beam.GradientStops.Add(new GradientStop((Color)ColorConverter.ConvertFromString("#10B981"), 0.0));
            beam.GradientStops.Add(new GradientStop((Color)ColorConverter.ConvertFromString("#22D3EE"), 0.45));
            beam.GradientStops.Add(new GradientStop((Color)ColorConverter.ConvertFromString("#8B5CF6"), 0.78));
            beam.GradientStops.Add(new GradientStop((Color)ColorConverter.ConvertFromString("#10B981"), 1.0));
            card.BorderBrush = beam;
            if (!_isRenderShotMode)
            {
                beamRot.BeginAnimation(RotateTransform.AngleProperty, new DoubleAnimation(0, 360, TimeSpan.FromSeconds(3.2))
                {
                    RepeatBehavior = RepeatBehavior.Forever
                });
            }
        }
        else
        {
            card.SetResourceReference(Border.BackgroundProperty, "ThemeBgCard");
            card.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
        }

        card.MouseEnter += (_, _) =>
        {
            if (!_isRenderShotMode)
                tt.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(-4, TimeSpan.FromMilliseconds(170)) { EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut } });
            if (!sel) card.SetResourceReference(Border.BorderBrushProperty, "ThemeEmeraldBorder");
        };
        card.MouseLeave += (_, _) =>
        {
            if (!_isRenderShotMode)
                tt.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(0, TimeSpan.FromMilliseconds(170)));
            if (!sel) card.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
        };
        card.MouseLeftButtonUp += (_, _) =>
        {
            _selectedPlanId = plan.Id;
            _appliedCoupon = "";
            _discountToman = 0;
            _couponNote = "";
            RenderCatalog(animate: false);
        };

        var rootGrid = new Grid();
        var sp = new StackPanel();

        // Badge + check
        var top = new Grid { Margin = new Thickness(0, 0, 0, 8) };
        if (!string.IsNullOrWhiteSpace(plan.Badge))
        {
            string pfx = plan.IsFeatured ? "ThemeAmber" : (idx % 2 == 0 ? "ThemeCyan" : "ThemeViolet");
            var bdg = new Border
            {
                HorizontalAlignment = HorizontalAlignment.Left,
                CornerRadius = new CornerRadius(7),
                BorderThickness = new Thickness(1),
                Padding = new Thickness(8, 2.5, 8, 2.5)
            };
            bdg.SetResourceReference(Border.BackgroundProperty, $"{pfx}Bg");
            bdg.SetResourceReference(Border.BorderBrushProperty, $"{pfx}Border");
            var bdgTxt = new TextBlock { Text = plan.Badge, FontSize = 10, FontWeight = FontWeights.Bold };
            bdgTxt.SetResourceReference(TextBlock.ForegroundProperty, $"{pfx}Text");
            bdg.Child = bdgTxt;
            top.Children.Add(bdg);
        }

        var checkDot = new Border
        {
            Width = 20,
            Height = 20,
            CornerRadius = new CornerRadius(10),
            HorizontalAlignment = HorizontalAlignment.Right,
            Background = sel ? GradBrush("#10B981", "#22D3EE", 0) : Brushes.Transparent,
            BorderThickness = new Thickness(sel ? 0 : 1.3),
            Child = new TextBlock { Text = sel ? "✓" : "", Foreground = Brushes.White, FontSize = 11, FontWeight = FontWeights.ExtraBold, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center }
        };
        if (!sel) checkDot.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
        top.Children.Add(checkDot);
        sp.Children.Add(top);

        var nameTxt = new TextBlock { Text = plan.NameFa, FontSize = 15, FontWeight = FontWeights.ExtraBold };
        nameTxt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextPrimary");
        sp.Children.Add(nameTxt);

        var descTxt = new TextBlock
        {
            Text = string.IsNullOrWhiteSpace(plan.DescFa) ? "سرعت بالا و اتصال پایدار روی همه اپراتورها" : plan.DescFa,
            FontSize = 11,
            TextWrapping = TextWrapping.Wrap,
            MinHeight = 32,
            Margin = new Thickness(0, 4, 0, 8)
        };
        descTxt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
        sp.Children.Add(descTxt);

        // Spec chips
        var chips = new WrapPanel { Margin = new Thickness(0, 0, 0, 10) };
        string vol = plan.DataGb > 0 ? UiDigitLocalizer.Digits($"{(int)plan.DataGb} گیگ") : "نامحدود ∞";
        foreach (string c in new[] { $"📦 {vol}", $"⏳ {UiDigitLocalizer.Digits(plan.DurationDays.ToString())} روز", $"📱 {UiDigitLocalizer.Digits(plan.MaxDevices.ToString())} دستگاه" })
        {
            var cp = new Border
            {
                CornerRadius = new CornerRadius(7),
                BorderThickness = new Thickness(1),
                Padding = new Thickness(7, 2.5, 7, 2.5),
                Margin = new Thickness(0, 0, 5, 4)
            };
            cp.SetResourceReference(Border.BackgroundProperty, "ThemeBgInput");
            cp.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
            var ct = new TextBlock { Text = c, FontSize = 10.2, FontWeight = FontWeights.SemiBold };
            ct.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextSecondary");
            cp.Child = ct;
            chips.Children.Add(cp);
        }
        sp.Children.Add(chips);

        // Price footer
        var divider = new Border { Height = 1, Opacity = 0.65, Margin = new Thickness(0, 2, 0, 8) };
        divider.SetResourceReference(Border.BackgroundProperty, "ThemeBorder");
        sp.Children.Add(divider);

        var pGrid = new Grid();
        int finalT = (sel && _discountToman > 0) ? Math.Max(1000, plan.PriceToman - _discountToman) : plan.PriceToman;
        var priceTxt = new TextBlock
        {
            Text = $"{Fmt(finalT)} تومان",
            FontSize = 15,
            FontWeight = FontWeights.ExtraBold,
            VerticalAlignment = VerticalAlignment.Center
        };
        priceTxt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeEmeraldText");
        pGrid.Children.Add(priceTxt);

        var usdtTxt = new TextBlock
        {
            Text = "≈ " + UiDigitLocalizer.Digits(string.Create(CultureInfo.InvariantCulture, $"{plan.PriceUsdt:F2} USDT")),
            FlowDirection = System.Windows.FlowDirection.LeftToRight,
            HorizontalAlignment = HorizontalAlignment.Right,
            VerticalAlignment = VerticalAlignment.Center,
            FontSize = 10.5,
            FontWeight = FontWeights.Bold
        };
        usdtTxt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
        pGrid.Children.Add(usdtTxt);
        sp.Children.Add(pGrid);
        rootGrid.Children.Add(sp);

        // Sweeping diagonal glass sheen overlay on selected card
        if (sel && !_isRenderShotMode)
        {
            var sheenTrans = new TranslateTransform(-200, 0);
            var sheen = new Border
            {
                Width = 90,
                Margin = new Thickness(-10, -25, 0, -25),
                HorizontalAlignment = HorizontalAlignment.Left,
                IsHitTestVisible = false,
                RenderTransform = new TransformGroup
                {
                    Children =
                    {
                        new SkewTransform(-22, 0),
                        sheenTrans
                    }
                },
                Background = new LinearGradientBrush
                {
                    StartPoint = new Point(0, 0),
                    EndPoint = new Point(1, 0),
                    GradientStops =
                    {
                        new GradientStop(Color.FromArgb(0, 255, 255, 255), 0.0),
                        new GradientStop(Color.FromArgb(26, 255, 255, 255), 0.5),
                        new GradientStop(Color.FromArgb(0, 255, 255, 255), 1.0)
                    }
                }
            };
            sheenTrans.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(-140, 340, TimeSpan.FromSeconds(3.4))
            {
                RepeatBehavior = RepeatBehavior.Forever
            });
            rootGrid.Children.Add(sheen);
        }

        card.Child = rootGrid;
        if (animate && !_isRenderShotMode)
        {
            card.Opacity = 0;
            tt.Y = 14;
            var delay = TimeSpan.FromMilliseconds(35 + idx * 45);
            card.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(220)) { BeginTime = delay });
            tt.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(14, 0, TimeSpan.FromMilliseconds(260))
            {
                BeginTime = delay,
                EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut }
            });
        }
        return card;
    }

    private Border BuildSummaryDock()
    {
        var dock = new Border
        {
            CornerRadius = new CornerRadius(16),
            Padding = new Thickness(15),
            Margin = new Thickness(0, 5, 0, 5),
            BorderThickness = new Thickness(1.2)
        };
        dock.SetResourceReference(Border.BackgroundProperty, "ThemeBgCardElevated");
        dock.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");

        var sp = new StackPanel();
        var dockHead = new TextBlock { Text = "خلاصه سفارش و پرداخت", FontSize = 14, FontWeight = FontWeights.ExtraBold, Margin = new Thickness(0, 0, 0, 10) };
        dockHead.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextPrimary");
        sp.Children.Add(dockHead);

        var selPlan = _plans.FirstOrDefault(p => p.Id == _selectedPlanId) ?? _plans[0];
        string vol = selPlan.DataGb > 0 ? UiDigitLocalizer.Digits($"{(int)selPlan.DataGb} گیگ") : "نامحدود";

        void AddRow(string key, string val, string fgKey = "ThemeTextPrimary")
        {
            var row = new Grid { Margin = new Thickness(0, 0, 0, 7) };
            var kt = new TextBlock { Text = key, FontSize = 11.8 };
            kt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
            var vt = new TextBlock { Text = val, FontSize = 12, FontWeight = FontWeights.Bold, HorizontalAlignment = HorizontalAlignment.Right };
            vt.SetResourceReference(TextBlock.ForegroundProperty, fgKey);
            row.Children.Add(kt);
            row.Children.Add(vt);
            sp.Children.Add(row);
        }

        AddRow("پلن انتخابی:", selPlan.NameFa);
        AddRow("حجم و مدت:", $"{vol} • {UiDigitLocalizer.Digits(selPlan.DurationDays.ToString())} روز");
        if (!IsLoggedIn && _mode == "renew")
        {
            AddRow(
                "اکانت هدف تمدید:",
                _lookedUpAccount != null ? $"✓ {_lookedUpAccount.DisplayUsername}" : "ابتدا بالا شناسایی کنید ↑",
                _lookedUpAccount != null ? "ThemeEmeraldText" : "ThemeAmberText");
        }

        // Coupon section
        var cpLbl = new TextBlock { Text = "کد تخفیف:", FontSize = 11.2, Margin = new Thickness(0, 6, 0, 5) };
        cpLbl.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
        sp.Children.Add(cpLbl);

        var cpGrid = new Grid { Margin = new Thickness(0, 0, 0, 5) };
        cpGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        cpGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(6) });
        cpGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        var cpBox = new TextBox
        {
            Text = _appliedCoupon,
            FlowDirection = System.Windows.FlowDirection.LeftToRight,
            Height = 34,
            Padding = new Thickness(9, 0, 9, 0),
            VerticalContentAlignment = VerticalAlignment.Center,
            FontSize = 12,
            BorderThickness = new Thickness(1)
        };
        cpBox.SetResourceReference(TextBox.BackgroundProperty, "ThemeBgInput");
        cpBox.SetResourceReference(TextBox.ForegroundProperty, "ThemeTextPrimary");
        cpBox.SetResourceReference(TextBox.BorderBrushProperty, "ThemeBorder");
        SetColumn(cpBox, 0);

        var cpBtn = MakeActionButton("اعمال", BrushHex("#2A8B5CF6"), BrushHex("#C4B5FD"), async () => await ValidateCouponAsync(cpBox.Text.Trim()), BrushHex("#668B5CF6"), 11.5, new Thickness(12, 6, 12, 6), 9);
        SetColumn(cpBtn, 2);
        cpGrid.Children.Add(cpBox);
        cpGrid.Children.Add(cpBtn);
        sp.Children.Add(cpGrid);

        if (!string.IsNullOrWhiteSpace(_couponNote))
        {
            var cn = new TextBlock { Text = $"✓ {_couponNote}", FontSize = 10.8, FontWeight = FontWeights.Bold, Margin = new Thickness(0, 0, 0, 8), TextWrapping = TextWrapping.Wrap };
            cn.SetResourceReference(TextBlock.ForegroundProperty, _discountToman > 0 ? "ThemeEmeraldText" : "ThemeCrimsonText");
            sp.Children.Add(cn);
        }

        TextBox? userBox = null;
        PasswordBox? passBox = null;
        if (_mode == "new_account")
        {
            var newLbl = new TextBlock { Text = "مشخصات اکانت جدید:", FontSize = 11.2, FontWeight = FontWeights.Bold, Margin = new Thickness(0, 4, 0, 5) };
            newLbl.SetResourceReference(TextBlock.ForegroundProperty, "ThemeVioletText");
            sp.Children.Add(newLbl);

            userBox = new TextBox
            {
                Text = _newUsername,
                FlowDirection = System.Windows.FlowDirection.LeftToRight,
                Height = 34,
                Padding = new Thickness(9, 0, 9, 0),
                Margin = new Thickness(0, 0, 0, 6),
                VerticalContentAlignment = VerticalAlignment.Center,
                ToolTip = "نام کاربری انگلیسی"
            };
            userBox.SetResourceReference(TextBox.BackgroundProperty, "ThemeBgInput");
            userBox.SetResourceReference(TextBox.ForegroundProperty, "ThemeTextPrimary");
            userBox.SetResourceReference(TextBox.BorderBrushProperty, "ThemeBorder");
            sp.Children.Add(userBox);

            passBox = new PasswordBox
            {
                Password = _newPassword,
                FlowDirection = System.Windows.FlowDirection.LeftToRight,
                Height = 34,
                Padding = new Thickness(9, 0, 9, 0),
                Margin = new Thickness(0, 0, 0, 8),
                VerticalContentAlignment = VerticalAlignment.Center,
                ToolTip = "رمز عبور"
            };
            passBox.SetResourceReference(PasswordBox.BackgroundProperty, "ThemeBgInput");
            passBox.SetResourceReference(PasswordBox.ForegroundProperty, "ThemeTextPrimary");
            passBox.SetResourceReference(PasswordBox.BorderBrushProperty, "ThemeBorder");
            sp.Children.Add(passBox);
        }

        // Method switcher pills
        var mLbl = new TextBlock { Text = "روش پرداخت خودکار:", FontSize = 11.2, Margin = new Thickness(0, 4, 0, 6) };
        mLbl.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
        sp.Children.Add(mLbl);

        var mGrid = new Grid { Margin = new Thickness(0, 0, 0, 12) };
        mGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        mGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(8) });
        mGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        Border MakeMethodTab(string key, string label, bool enabled)
        {
            bool active = _selectedMethod == key;
            var b = new Border
            {
                CornerRadius = new CornerRadius(10),
                Padding = new Thickness(8, 8, 8, 8),
                BorderThickness = new Thickness(active ? 1.4 : 1),
                Opacity = enabled ? 1.0 : 0.4,
                Cursor = enabled ? System.Windows.Input.Cursors.Hand : System.Windows.Input.Cursors.Arrow
            };
            b.SetResourceReference(Border.BackgroundProperty, active ? "ThemeEmeraldBg" : "ThemeBgInput");
            b.SetResourceReference(Border.BorderBrushProperty, active ? "ThemeEmeraldBorder" : "ThemeBorder");
            var txt = new TextBlock { Text = label, FontSize = 11.2, FontWeight = FontWeights.Bold, HorizontalAlignment = HorizontalAlignment.Center };
            txt.SetResourceReference(TextBlock.ForegroundProperty, active ? "ThemeEmeraldText" : "ThemeTextSecondary");
            b.Child = txt;
            if (enabled)
            {
                b.MouseLeftButtonUp += (_, _) =>
                {
                    _selectedMethod = key;
                    if (userBox != null) _newUsername = userBox.Text.Trim();
                    if (passBox != null) _newPassword = passBox.Password.Trim();
                    RenderCatalog(animate: false);
                };
            }
            return b;
        }
        var cardPill = MakeMethodTab("card", "💳 کارت به کارت", _cardEnabled);
        var bepPill = MakeMethodTab("bep20", "🪙 تتر BEP20", _bep20Enabled);
        SetColumn(cardPill, 0);
        SetColumn(bepPill, 2);
        mGrid.Children.Add(cardPill);
        mGrid.Children.Add(bepPill);
        sp.Children.Add(mGrid);

        var div = new Border { Height = 1, Margin = new Thickness(0, 0, 0, 10) };
        div.SetResourceReference(Border.BackgroundProperty, "ThemeBorder");
        sp.Children.Add(div);

        int payToman = Math.Max(1000, selPlan.PriceToman - _discountToman);
        long payRial = (long)payToman * 10L;
        double payUsdt = Math.Max(0.1, selPlan.PriceUsdt * (payToman / Math.Max(1.0, selPlan.PriceToman)));
        AddRow("مبلغ نهایی قابل پرداخت:",
            _selectedMethod == "bep20"
                ? UiDigitLocalizer.Digits(string.Create(CultureInfo.InvariantCulture, $"{payUsdt:F2} USDT"))
                : $"{Fmt((int)Math.Min(int.MaxValue, payRial))} ریال",
            "ThemeEmeraldText");

        var cta = MakeActionButton(
            "ساخت فاکتور آنی و پرداخت ←",
            GradBrush("#10B981", "#0EA5E9", 0),
            Brushes.White,
            async () =>
            {
                if (userBox != null) _newUsername = userBox.Text.Trim();
                if (passBox != null) _newPassword = passBox.Password.Trim();
                await CreateOrderAsync();
            },
            null,
            12.8,
            new Thickness(14, 11, 14, 11),
            12);
        cta.Margin = new Thickness(0, 6, 0, 0);
        sp.Children.Add(cta);

        dock.Child = sp;
        return dock;
    }

    private async Task ValidateCouponAsync(string code)
    {
        if (string.IsNullOrWhiteSpace(code)) return;
        try
        {
            using var http = BackendApiClient.CreateResilientHttpClient(TimeSpan.FromSeconds(10), useProxy: true);
            var payload = JsonSerializer.Serialize(new { plan_id = _selectedPlanId, coupon_code = code });
            var res = await http.PostAsync($"{BackendApiClient.ApiBaseUrl}/api/v1/shop/validate-coupon", new StringContent(payload, Encoding.UTF8, "application/json"));
            string txt = await res.Content.ReadAsStringAsync();
            using var doc = JsonDocument.Parse(txt);
            if (!res.IsSuccessStatusCode)
            {
                _appliedCoupon = code;
                _discountToman = 0;
                _couponNote = doc.RootElement.TryGetProperty("detail", out var d) ? (d.GetString() ?? "کد معتبر نیست") : "کد معتبر نیست";
                RenderCatalog(animate: false);
                return;
            }
            _appliedCoupon = doc.RootElement.GetProperty("coupon_code").GetString() ?? code;
            _discountToman = doc.RootElement.GetProperty("discount_toman").GetInt32();
            _couponNote = $"{Fmt(_discountToman)} تومان تخفیف اعمال شد";
            RenderCatalog(animate: false);
        }
        catch (Exception ex)
        {
            ShowInlineFeedback($"خطا در بررسی کد تخفیف: {ex.Message}", isError: true);
        }
    }

    private async Task CreateOrderAsync()
    {
        try
        {
            if (!IsLoggedIn && _mode == "renew" && _lookedUpAccount == null)
            {
                if (string.IsNullOrWhiteSpace(_preLoginLookupInput))
                {
                    ShowInlineFeedback("لطفاً ابتدا در کادر بالای صفحه، نام کاربری یا لینک اشتراک خود را وارد و شناسایی کنید.", isError: true);
                    return;
                }
                bool found = await LookupAccountAsync(_preLoginLookupInput, renderAfter: false);
                if (!found || _lookedUpAccount == null) return;
            }

            using var http = BackendApiClient.CreateResilientHttpClient(TimeSpan.FromSeconds(15), useProxy: true);
            if (!string.IsNullOrWhiteSpace(_sessionToken))
                http.DefaultRequestHeaders.TryAddWithoutValidation("Authorization", $"Bearer {_sessionToken}");
            var payload = JsonSerializer.Serialize(new
            {
                plan_id = _selectedPlanId,
                payment_method = _selectedMethod,
                order_type = _mode,
                coupon_code = _appliedCoupon,
                desired_username = _newUsername,
                desired_password = _newPassword,
                renew_target_token = (!IsLoggedIn && _mode == "renew" && _lookedUpAccount != null) ? _lookedUpAccount.RenewTargetToken : "",
                renew_identifier = (!IsLoggedIn && _mode == "renew") ? _preLoginLookupInput : "",
                device_id = AppSettings.HardwareDeviceCode,
                client_platform = "windows"
            });
            var res = await http.PostAsync($"{BackendApiClient.ApiBaseUrl}/api/v1/shop/orders", new StringContent(payload, Encoding.UTF8, "application/json"));
            string txt = await res.Content.ReadAsStringAsync();
            using var doc = JsonDocument.Parse(txt);
            if (!res.IsSuccessStatusCode)
            {
                ShowInlineFeedback(doc.RootElement.TryGetProperty("detail", out var d) ? (d.GetString() ?? "خطا در ثبت سفارش") : "خطا در ثبت سفارش", isError: true);
                return;
            }
            var ord = doc.RootElement.GetProperty("order").Clone();
            _activeOrderCode = ord.GetProperty("order_code").GetString() ?? "";
            _activeOrder = ord;
            _currentManualUnlockSec = 45;
            _lastCheckoutManualUnlocked = false;
            _manualDrawerOpen = false;
            _feedbackBanner.Visibility = Visibility.Collapsed;
            RenderCheckout(ord, 45, animate: true);
            _pollTimer.Start();
            _countdownTimer.Start();
        }
        catch (Exception ex)
        {
            ShowInlineFeedback($"خطا در ثبت سفارش: {ex.Message}", isError: true);
        }
    }

    private void OnCountdownTick()
    {
        if (_activeOrder == null) return;
        string st = _activeOrder.Value.TryGetProperty("status", out var s) ? (s.GetString() ?? "pending") : "pending";
        if (st != "pending")
        {
            _countdownTimer.Stop();
            return;
        }
        if (_currentManualUnlockSec > 0)
        {
            _currentManualUnlockSec--;
            UpdateCountdownVisuals();
            if (_currentManualUnlockSec == 0 && !_lastCheckoutManualUnlocked)
            {
                _manualDrawerOpen = true;
                RenderCheckout(_activeOrder.Value, 0, animate: true);
            }
        }
    }

    private void UpdateCountdownVisuals()
    {
        if (_countdownText != null)
        {
            string mmss = UiDigitLocalizer.Digits($"{_currentManualUnlockSec / 60:D2}:{_currentManualUnlockSec % 60:D2}");
            _countdownText.Text = mmss;
        }
        if (_countdownFill != null && _countdownFill.Parent is Grid g && g.ActualWidth > 0)
        {
            double pct = Math.Clamp(_currentManualUnlockSec / 45.0, 0.04, 1.0);
            _countdownFill.Width = g.ActualWidth * pct;
        }
    }

    private async Task PollOrderAsync()
    {
        if (string.IsNullOrWhiteSpace(_activeOrderCode)) return;
        try
        {
            using var http = BackendApiClient.CreateResilientHttpClient(TimeSpan.FromSeconds(10), useProxy: true);
            string devIdQ = Uri.EscapeDataString(AppSettings.HardwareDeviceCode);
            string txt = await http.GetStringAsync($"{BackendApiClient.ApiBaseUrl}/api/v1/shop/orders/{_activeOrderCode}?device_id={devIdQ}");
            using var doc = JsonDocument.Parse(txt);
            var ord = doc.RootElement.Clone();
            _activeOrder = ord;
            string st = ord.GetProperty("status").GetString() ?? "pending";
            int manualSec = ord.TryGetProperty("manual_unlock_in_sec", out var ms) ? ms.GetInt32() : 0;
            string tempSt = ord.TryGetProperty("temp_status", out var ts) ? (ts.GetString() ?? "") : "";
            string devMismatchMsg = ord.TryGetProperty("device_mismatch_msg", out var dm) ? (dm.GetString() ?? "") : "";
            if (!string.IsNullOrEmpty(devMismatchMsg))
            {
                ShowInlineFeedback(devMismatchMsg, isError: true);
            }
            else if (tempSt == "active")
            {
                int mb = ord.TryGetProperty("temp_service_mb", out var mbp) ? mbp.GetInt32() : 500;
                int hrs = ord.TryGetProperty("temp_service_hours", out var hp) ? hp.GetInt32() : 24;
                ShowInlineFeedback($"⚡ تا تایید نهایی رسید ارسالی، سرویس موقت {mb} مگابایتی ({hrs} ساعته) برای شما فعال شد!", isError: false);
            }
            else if (tempSt == "revoked")
            {
                ShowInlineFeedback("❌ رسید رد شد و سرویس موقت قطع گردید.", isError: true);
            }
            else if (st == "rejected")
            {
                bool isFake = ord.TryGetProperty("is_fake_receipt", out var fp) && fp.GetBoolean();
                ShowInlineFeedback(isFake ? "🚫 رسید فیک تشخیص داده شد؛ دسترسی حساب و دستگاه مسدود گردید." : "❌ رسید پرداخت رد شد.", isError: true);
            }
            _currentManualUnlockSec = manualSec;
            bool shouldRebuild = (st != "pending") || (manualSec <= 0 && !_lastCheckoutManualUnlocked);
            if (shouldRebuild)
            {
                if (manualSec <= 0) _manualDrawerOpen = true;
                RenderCheckout(ord, manualSec, animate: true);
            }
            else
            {
                UpdateCountdownVisuals();
            }
            if (st != "pending")
            {
                _pollTimer.Stop();
                _countdownTimer.Stop();
            }
        }
        catch { }
    }

    private void RenderCheckout(JsonElement ord, int manualUnlockSec, bool animate = false)
    {
        _countdownText = null;
        _countdownFill = null;
        _currentManualUnlockSec = manualUnlockSec;
        _lastCheckoutManualUnlocked = manualUnlockSec <= 0;

        _rootStack.Children.Clear();
        string code = ord.GetProperty("order_code").GetString() ?? "";
        string status = ord.GetProperty("status").GetString() ?? "pending";
        string method = ord.GetProperty("payment_method").GetString() ?? "card";
        _rootStack.Children.Add(BuildTopHeader(status == "paid" ? 3 : 2));

        if (status == "paid")
        {
            StopTimers();
            _rootStack.Children.Add(BuildSuccessStage(ord, code));
            return;
        }

        var topNavRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 10) };
        var backBtn = MakeActionButton("→ بازگشت و تغییر پلن", BrushHex("#1F8B5CF6"), BrushHex("#C4B5FD"), () => RenderCatalog(animate: false), BrushHex("#558B5CF6"), 11.5, new Thickness(12, 6, 12, 6), 9);
        topNavRow.Children.Add(backBtn);
        _rootStack.Children.Add(topNavRow);

        var grid = new Grid();
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1.05, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(14) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(0.95, GridUnitType.Star) });

        // Left Column: Destination Card (3D Tilt Bank Card OR Laser QR BEP20)
        var destPanel = new Border { CornerRadius = new CornerRadius(17), Padding = new Thickness(16), BorderThickness = new Thickness(1.1) };
        destPanel.SetResourceReference(Border.BackgroundProperty, "ThemeBgCard");
        destPanel.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
        var destSp = new StackPanel();

        if (method == "bep20")
        {
            var head = new Grid { Margin = new Thickness(0, 0, 0, 12) };
            var ht = new TextBlock { Text = "🪙 پرداخت خودکار ارز دیجیتال (BEP20)", FontSize = 14, FontWeight = FontWeights.ExtraBold };
            ht.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextPrimary");
            head.Children.Add(ht);
            var netBadge = new Border { HorizontalAlignment = HorizontalAlignment.Right, CornerRadius = new CornerRadius(7), Padding = new Thickness(8, 2.5, 8, 2.5), BorderThickness = new Thickness(1) };
            netBadge.SetResourceReference(Border.BackgroundProperty, "ThemeCyanBg");
            netBadge.SetResourceReference(Border.BorderBrushProperty, "ThemeCyanBorder");
            var nbt = new TextBlock { Text = "BNB Smart Chain", FlowDirection = System.Windows.FlowDirection.LeftToRight, FontSize = 10, FontWeight = FontWeights.Bold };
            nbt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeCyanText");
            netBadge.Child = nbt;
            head.Children.Add(netBadge);
            destSp.Children.Add(head);

            // Deterministic Crisp Vector QR + Emerald Laser Scan
            string wallet = ord.TryGetProperty("bep20_wallet", out var we) ? (we.GetString() ?? "") : "";
            var qrHost = new Grid { Width = 138, Height = 138, HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 4, 0, 12) };
            var qrBox = new Border
            {
                CornerRadius = new CornerRadius(15),
                Background = Brushes.White,
                BorderBrush = BrushHex("#8810B981"),
                BorderThickness = new Thickness(2),
                Padding = new Thickness(10),
                ClipToBounds = true
            };
            qrBox.Child = BuildDeterministicQrCanvas(wallet);
            qrHost.Children.Add(qrBox);

            var laserTrans = new TranslateTransform(0, 12);
            var laserLine = new Border
            {
                Height = 3,
                Width = 122,
                VerticalAlignment = VerticalAlignment.Top,
                HorizontalAlignment = HorizontalAlignment.Center,
                CornerRadius = new CornerRadius(2),
                IsHitTestVisible = false,
                RenderTransform = laserTrans,
                Background = GradBrush("#10B981", "#22D3EE", 0)
            };
            if (!_isRenderShotMode)
            {
                laserTrans.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(12, 122, TimeSpan.FromSeconds(2.1))
                {
                    AutoReverse = true,
                    RepeatBehavior = RepeatBehavior.Forever,
                    EasingFunction = new SineEase { EasingMode = EasingMode.EaseInOut }
                });
            }
            qrHost.Children.Add(laserLine);
            destSp.Children.Add(qrHost);

            string usdt = ord.GetProperty("exact_usdt").GetDouble().ToString("F3", CultureInfo.InvariantCulture);
            var uLbl = new TextBlock { Text = "مبلغ دقیق تتر برای واریز:", FontSize = 11.5, HorizontalAlignment = HorizontalAlignment.Center };
            uLbl.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
            destSp.Children.Add(uLbl);
            var uBig = new TextBlock
            {
                Text = $"{usdt} USDT",
                FlowDirection = System.Windows.FlowDirection.LeftToRight,
                FontSize = 21,
                FontWeight = FontWeights.ExtraBold,
                HorizontalAlignment = HorizontalAlignment.Center,
                Margin = new Thickness(0, 3, 0, 10)
            };
            uBig.SetResourceReference(TextBlock.ForegroundProperty, "ThemeEmeraldText");
            destSp.Children.Add(uBig);

            var walletRow = new Border { CornerRadius = new CornerRadius(11), BorderThickness = new Thickness(1), Padding = new Thickness(10, 7, 10, 7), Margin = new Thickness(0, 0, 0, 10) };
            walletRow.SetResourceReference(Border.BackgroundProperty, "ThemeBgInput");
            walletRow.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
            var wg = new Grid();
            wg.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            wg.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var wt = new TextBlock { Text = wallet, FlowDirection = System.Windows.FlowDirection.LeftToRight, FontSize = 11, VerticalAlignment = VerticalAlignment.Center, TextTrimming = TextTrimming.CharacterEllipsis };
            wt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeCyanText");
            SetColumn(wt, 0);
            var wCopy = MakeActionButton("📋 کپی", BrushHex("#248B5CF6"), BrushHex("#C4B5FD"), () => { System.Windows.Clipboard.SetText(wallet); ShowInlineFeedback("آدرس ولت BEP20 کپی شد"); }, BrushHex("#558B5CF6"), 11, new Thickness(10, 4, 10, 4), 8);
            SetColumn(wCopy, 1);
            wg.Children.Add(wt);
            wg.Children.Add(wCopy);
            walletRow.Child = wg;
            destSp.Children.Add(walletRow);

            destSp.Children.Add(MakeActionButton("📋 کپی مبلغ دقیق USDT", GradBrush("#10B981", "#0EA5E9", 0), Brushes.White, () => { System.Windows.Clipboard.SetText(usdt); ShowInlineFeedback("مبلغ تتر کپی شد"); }));
        }
        else
        {
            string cn = ord.TryGetProperty("card_number", out var cne) ? (cne.GetString() ?? "") : "";
            string ch = ord.TryGetProperty("card_holder", out var che) ? (che.GetString() ?? "") : "";
            string bk = ord.TryGetProperty("bank_name", out var bke) ? (bke.GetString() ?? "") : "";

            var head = new Grid { Margin = new Thickness(0, 0, 0, 12) };
            var ht = new TextBlock { Text = "💳 کارت به کارت هوشمند", FontSize = 14, FontWeight = FontWeights.ExtraBold };
            ht.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextPrimary");
            head.Children.Add(ht);
            var ordTag = new TextBlock { Text = code, FlowDirection = System.Windows.FlowDirection.LeftToRight, HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center, FontSize = 11, FontWeight = FontWeights.Bold };
            ordTag.SetResourceReference(TextBlock.ForegroundProperty, "ThemeAmberText");
            head.Children.Add(ordTag);
            destSp.Children.Add(head);

            // Interactive 3D Tilt Metallic Bank Card
            var tiltSkew = new SkewTransform(0, 0);
            var tiltScale = new ScaleTransform(1, 1);
            var card3d = new Border
            {
                Height = 168,
                CornerRadius = new CornerRadius(17),
                Padding = new Thickness(18, 16, 18, 16),
                Margin = new Thickness(0, 0, 0, 12),
                BorderBrush = BrushHex("#5522D3EE"),
                BorderThickness = new Thickness(1.2),
                Cursor = System.Windows.Input.Cursors.Hand,
                ClipToBounds = true,
                RenderTransformOrigin = new Point(0.5, 0.5),
                RenderTransform = new TransformGroup { Children = { tiltSkew, tiltScale } },
                Background = new LinearGradientBrush
                {
                    StartPoint = new Point(0, 0),
                    EndPoint = new Point(1, 1),
                    GradientStops =
                    {
                        new GradientStop((Color)ColorConverter.ConvertFromString("#161D3F"), 0.0),
                        new GradientStop((Color)ColorConverter.ConvertFromString("#0D1329"), 0.52),
                        new GradientStop((Color)ColorConverter.ConvertFromString("#0F2D33"), 1.0)
                    }
                }
            };

            var glareBrush = new RadialGradientBrush
            {
                Center = new Point(0.5, 0.5),
                GradientOrigin = new Point(0.5, 0.5),
                RadiusX = 0.55,
                RadiusY = 0.55,
                GradientStops =
                {
                    new GradientStop(Color.FromArgb(46, 255, 255, 255), 0.0),
                    new GradientStop(Color.FromArgb(0, 255, 255, 255), 1.0)
                }
            };
            var glareLayer = new Border { Background = glareBrush, IsHitTestVisible = false, Opacity = 0, Margin = new Thickness(-18) };

            card3d.MouseMove += (_, e) =>
            {
                if (_isRenderShotMode) return;
                Point p = e.GetPosition(card3d);
                double nx = Math.Clamp(p.X / Math.Max(1, card3d.ActualWidth), 0, 1);
                double ny = Math.Clamp(p.Y / Math.Max(1, card3d.ActualHeight), 0, 1);
                tiltSkew.AngleX = (0.5 - ny) * 4.5;
                tiltSkew.AngleY = (nx - 0.5) * 4.5;
                tiltScale.ScaleX = 1.015;
                tiltScale.ScaleY = 1.015;
                glareBrush.Center = new Point(nx, ny);
                glareBrush.GradientOrigin = new Point(nx, ny);
                glareLayer.Opacity = 1;
            };
            card3d.MouseLeave += (_, _) =>
            {
                if (_isRenderShotMode) return;
                tiltSkew.BeginAnimation(SkewTransform.AngleXProperty, new DoubleAnimation(0, TimeSpan.FromMilliseconds(220)));
                tiltSkew.BeginAnimation(SkewTransform.AngleYProperty, new DoubleAnimation(0, TimeSpan.FromMilliseconds(220)));
                tiltScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(1, TimeSpan.FromMilliseconds(220)));
                tiltScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(1, TimeSpan.FromMilliseconds(220)));
                glareLayer.BeginAnimation(OpacityProperty, new DoubleAnimation(0, TimeSpan.FromMilliseconds(220)));
            };
            card3d.MouseLeftButtonUp += (_, _) =>
            {
                System.Windows.Clipboard.SetText(cn.Replace("-", "").Replace(" ", ""));
                ShowInlineFeedback("شماره کارت کپی شد");
            };

            var cOverlay = new Grid();
            cOverlay.Children.Add(glareLayer);
            var cardStack = new StackPanel();
            var topRow = new Grid();
            topRow.Children.Add(new Border
            {
                Width = 38,
                Height = 26,
                CornerRadius = new CornerRadius(6),
                HorizontalAlignment = HorizontalAlignment.Left,
                Background = GradBrush("#FDE68A", "#D97706", 45),
                BorderBrush = BrushHex("#88FFFFFF"),
                BorderThickness = new Thickness(1)
            });
            topRow.Children.Add(new TextBlock
            {
                Text = string.IsNullOrWhiteSpace(bk) ? "کارت مقصد" : $"{bk} • کلیک برای کپی",
                Foreground = BrushHex("#E2E8F0"),
                FontSize = 11.2,
                FontWeight = FontWeights.SemiBold,
                HorizontalAlignment = HorizontalAlignment.Right,
                VerticalAlignment = VerticalAlignment.Center
            });
            cardStack.Children.Add(topRow);
            cardStack.Children.Add(new TextBlock
            {
                Text = FormatCardGroups(cn),
                Foreground = Brushes.White,
                FontSize = 19.5,
                FontWeight = FontWeights.ExtraBold,
                FlowDirection = System.Windows.FlowDirection.LeftToRight,
                HorizontalAlignment = HorizontalAlignment.Center,
                Margin = new Thickness(0, 24, 0, 18)
            });
            var cardFoot = new Grid();
            cardFoot.Children.Add(new TextBlock { Text = $"به نام: {ch}", Foreground = BrushHex("#6EE7B7"), FontSize = 12, FontWeight = FontWeights.Bold, HorizontalAlignment = HorizontalAlignment.Left });
            cardFoot.Children.Add(new TextBlock { Text = "📋 لمس کپی", Foreground = BrushHex("#CBD5E1"), FontSize = 11, HorizontalAlignment = HorizontalAlignment.Right });
            cardStack.Children.Add(cardFoot);
            cOverlay.Children.Add(cardStack);
            card3d.Child = cOverlay;
            destSp.Children.Add(card3d);

            // Unique Amount Spotlight in Rials (strictly LTR number + RTL unit so digits never reverse, ready for Iranian bank apps)
            int exactT = ord.GetProperty("exact_toman").GetInt32();
            long exactRial = (long)exactT * 10L;
            string exactRialFormatted = UiDigitLocalizer.Digits(exactRial.ToString("#,0", CultureInfo.InvariantCulture));
            var uniqBox = new Border
            {
                CornerRadius = new CornerRadius(13),
                Padding = new Thickness(13, 10, 13, 10),
                BorderThickness = new Thickness(1.2),
                BorderBrush = BrushHex("#99F59E0B"),
                Background = BrushHex("#1FF59E0B")
            };
            var ug = new Grid();
            ug.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            ug.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var uLeft = new StackPanel();
            var uCap = new TextBlock { Text = "دقیقاً این مبلغ یکتا (به ریال) را واریز کنید تا فوری تایید شود:", FontSize = 11 };
            uCap.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
            uLeft.Children.Add(uCap);

            var amtLine = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 6, 0, 0), VerticalAlignment = VerticalAlignment.Center };
            var rialBadge = new Border
            {
                CornerRadius = new CornerRadius(8),
                Background = GradBrush("#F59E0B", "#FBBF24", 0),
                Padding = new Thickness(10, 2, 10, 2),
                Margin = new Thickness(0, 0, 0, 0),
                VerticalAlignment = VerticalAlignment.Center,
                FlowDirection = System.Windows.FlowDirection.LeftToRight,
                Child = new TextBlock
                {
                    Text = exactRialFormatted,
                    FlowDirection = System.Windows.FlowDirection.LeftToRight,
                    Foreground = BrushHex("#0B0F1F"),
                    FontSize = 19.5,
                    FontWeight = FontWeights.Black
                }
            };
            if (!_isRenderShotMode)
            {
                rialBadge.BeginAnimation(OpacityProperty, new DoubleAnimation(1.0, 0.78, TimeSpan.FromMilliseconds(950))
                {
                    AutoReverse = true,
                    RepeatBehavior = RepeatBehavior.Forever
                });
            }
            amtLine.Children.Add(rialBadge);

            var curTxt = new TextBlock
            {
                Text = "ریال",
                FontSize = 14,
                FontWeight = FontWeights.ExtraBold,
                Margin = new Thickness(7, 0, 0, 0),
                VerticalAlignment = VerticalAlignment.Center
            };
            curTxt.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextPrimary");
            amtLine.Children.Add(curTxt);
            uLeft.Children.Add(amtLine);
            SetColumn(uLeft, 0);
            ug.Children.Add(uLeft);

            var cpUniq = MakeActionButton("📋 کپی مبلغ", GradBrush("#F59E0B", "#D97706", 0), Brushes.White, () =>
            {
                System.Windows.Clipboard.SetText(exactRial.ToString(CultureInfo.InvariantCulture));
                ShowInlineFeedback("مبلغ دقیق (به ریال) کپی شد");
            }, BrushHex("#CCF59E0B"), 11.5, new Thickness(12, 7, 12, 7), 9);
            cpUniq.VerticalAlignment = VerticalAlignment.Center;
            SetColumn(cpUniq, 1);
            ug.Children.Add(cpUniq);
            uniqBox.Child = ug;
            destSp.Children.Add(uniqBox);
        }

        destPanel.Child = destSp;
        SetColumn(destPanel, 0);
        grid.Children.Add(destPanel);

        // Right Column: Live 360° Rotating Sonar Radar + Countdown + Manual Submission
        var radarPanel = new Border { CornerRadius = new CornerRadius(17), Padding = new Thickness(16), BorderThickness = new Thickness(1.1) };
        radarPanel.SetResourceReference(Border.BackgroundProperty, "ThemeBgCard");
        radarPanel.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
        var rSp = new StackPanel();

        var rCard = new Border { CornerRadius = new CornerRadius(14), Padding = new Thickness(14), BorderThickness = new Thickness(1), Margin = new Thickness(0, 0, 0, 12) };
        rCard.SetResourceReference(Border.BackgroundProperty, "ThemeBgCardElevated");
        rCard.SetResourceReference(Border.BorderBrushProperty, "ThemeEmeraldBorder");
        var rcGrid = new Grid();
        rcGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        rcGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(14) });
        rcGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        // 76x76 360° Rotating Sonar Radar Canvas
        var radarCanvas = new Canvas { Width = 76, Height = 76, VerticalAlignment = VerticalAlignment.Center };
        void AddCircle(double r, double alpha)
        {
            var el = new Ellipse { Width = r * 2, Height = r * 2, Stroke = BrushHex("#10B981"), StrokeThickness = 1.1, Opacity = alpha };
            Canvas.SetLeft(el, 38 - r);
            Canvas.SetTop(el, 38 - r);
            radarCanvas.Children.Add(el);
        }
        AddCircle(34, 0.35);
        AddCircle(22, 0.25);
        AddCircle(10, 0.40);

        var sweepRot = new RotateTransform(0, 38, 38);
        var sweep = new System.Windows.Shapes.Path
        {
            Data = Geometry.Parse("M 38,38 L 38,4 A 34,34 0 0 1 72,38 Z"),
            RenderTransform = sweepRot,
            Fill = new LinearGradientBrush
            {
                StartPoint = new Point(0, 0),
                EndPoint = new Point(1, 1),
                GradientStops =
                {
                    new GradientStop(Color.FromArgb(185, 16, 185, 129), 0.0),
                    new GradientStop(Color.FromArgb(0, 34, 211, 238), 1.0)
                }
            }
        };
        if (!_isRenderShotMode)
        {
            sweepRot.BeginAnimation(RotateTransform.AngleProperty, new DoubleAnimation(0, 360, TimeSpan.FromSeconds(2.3))
            {
                RepeatBehavior = RepeatBehavior.Forever
            });
        }
        radarCanvas.Children.Add(sweep);
        var cDot = new Ellipse { Width = 8, Height = 8, Fill = BrushHex("#10B981") };
        Canvas.SetLeft(cDot, 34); Canvas.SetTop(cDot, 34);
        radarCanvas.Children.Add(cDot);
        SetColumn(radarCanvas, 0);
        rcGrid.Children.Add(radarCanvas);

        var radarInfo = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        var rTop = new Grid();
        var rTitle = new TextBlock
        {
            Text = method == "bep20" ? "رادار اسکن بلاک‌چین فعال است" : "رادار تایید پیامکی فعال است",
            FontSize = 12.8,
            FontWeight = FontWeights.ExtraBold
        };
        rTitle.SetResourceReference(TextBlock.ForegroundProperty, "ThemeEmeraldText");
        rTop.Children.Add(rTitle);

        _countdownText = new TextBlock
        {
            Text = UiDigitLocalizer.Digits($"{manualUnlockSec / 60:D2}:{manualUnlockSec % 60:D2}"),
            FlowDirection = System.Windows.FlowDirection.LeftToRight,
            HorizontalAlignment = HorizontalAlignment.Right,
            FontSize = 13.5,
            FontWeight = FontWeights.Bold
        };
        _countdownText.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextPrimary");
        rTop.Children.Add(_countdownText);
        radarInfo.Children.Add(rTop);

        var rSub = new TextBlock
        {
            Text = method == "bep20" ? "در حال پایش تراکنش روی شبکه BEP20..." : "در انتظار دریافت پیامک واریز یکتا از بانک شما...",
            FontSize = 11,
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(0, 4, 0, 8)
        };
        rSub.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
        radarInfo.Children.Add(rSub);

        var track = new Grid { Height = 7, ClipToBounds = true };
        var bgBar = new Border { CornerRadius = new CornerRadius(4), BorderThickness = new Thickness(0.8) };
        bgBar.SetResourceReference(Border.BackgroundProperty, "ThemeBgInput");
        bgBar.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
        track.Children.Add(bgBar);
        _countdownFill = new Border { CornerRadius = new CornerRadius(4), HorizontalAlignment = HorizontalAlignment.Left, Width = 140, Background = GradBrush("#10B981", "#22D3EE", 0) };
        track.Children.Add(_countdownFill);
        track.Loaded += (_, _) => UpdateCountdownVisuals();
        radarInfo.Children.Add(track);

        SetColumn(radarInfo, 2);
        rcGrid.Children.Add(radarInfo);
        rCard.Child = rcGrid;
        rSp.Children.Add(rCard);

        if (method == "bep20")
        {
            var txLbl = new TextBlock { Text = "کد تراکنش (TxHash) — اختیاری:", FontSize = 11.2, Margin = new Thickness(0, 2, 0, 6) };
            txLbl.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
            rSp.Children.Add(txLbl);
            var txBox = new TextBox
            {
                FlowDirection = System.Windows.FlowDirection.LeftToRight,
                Height = 36,
                Padding = new Thickness(10, 0, 10, 0),
                VerticalContentAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, 0, 10),
                ToolTip = "0x..."
            };
            txBox.SetResourceReference(TextBox.BackgroundProperty, "ThemeBgInput");
            txBox.SetResourceReference(TextBox.ForegroundProperty, "ThemeTextPrimary");
            txBox.SetResourceReference(TextBox.BorderBrushProperty, "ThemeBorder");
            rSp.Children.Add(txBox);
            rSp.Children.Add(MakeActionButton("⚡ بررسی فوری تراکنش BEP20", GradBrush("#0EA5E9", "#10B981", 0), Brushes.White, async () => await SubmitTxOrReceiptAsync(txBox.Text.Trim(), "")));
        }
        else
        {
            var instantChkBtn = MakeActionButton(
                "⚡ واریز کردم — بررسی آنی پرداخت",
                GradBrush("#10B981", "#0EA5E9", 0),
                Brushes.White,
                async () => await SubmitTxOrReceiptAsync("", ""),
                null,
                12.0,
                new Thickness(12, 8, 12, 8),
                10);
            instantChkBtn.Margin = new Thickness(0, 0, 0, 8);
            rSp.Children.Add(instantChkBtn);

            var toggleDrawerBtn = MakeActionButton(
                _manualDrawerOpen ? "▲ بستن بخش ارسال دستی رسید" : "📎 ارسال دستی رسید (در صورت تاخیر پیامک)",
                BrushHex("#1A8B5CF6"),
                BrushHex("#C4B5FD"),
                () =>
                {
                    _manualDrawerOpen = !_manualDrawerOpen;
                    RenderCheckout(ord, _currentManualUnlockSec, animate: false);
                },
                BrushHex("#558B5CF6"),
                11.5,
                new Thickness(12, 8, 12, 8),
                10);
            toggleDrawerBtn.Margin = new Thickness(0, 0, 0, 10);
            rSp.Children.Add(toggleDrawerBtn);

            if (_manualDrawerOpen || manualUnlockSec <= 0)
            {
                var manBox = new Border { CornerRadius = new CornerRadius(12), Padding = new Thickness(12), BorderThickness = new Thickness(1) };
                manBox.SetResourceReference(Border.BackgroundProperty, "ThemeBgInput");
                manBox.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
                var msp = new StackPanel();
                var noteBox = new TextBox
                {
                    Height = 34,
                    Padding = new Thickness(10, 0, 10, 0),
                    VerticalContentAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(0, 0, 0, 8),
                    ToolTip = "شماره پیگیری یا ۴ رقم آخر کارت"
                };
                noteBox.SetResourceReference(TextBox.BackgroundProperty, "ThemeBgCard");
                noteBox.SetResourceReference(TextBox.ForegroundProperty, "ThemeTextPrimary");
                noteBox.SetResourceReference(TextBox.BorderBrushProperty, "ThemeBorder");
                msp.Children.Add(noteBox);

                var pickBtn = MakeActionButton(
                    string.IsNullOrEmpty(_receiptB64) ? "🖼 انتخاب عکس رسید واریزی" : "✅ تصویر رسید انتخاب شد (تغییر)",
                    BrushHex("#1C38BDF8"),
                    BrushHex("#7DD3FC"),
                    () =>
                    {
                        var ofd = new Microsoft.Win32.OpenFileDialog { Filter = "Images|*.jpg;*.jpeg;*.png;*.webp" };
                        if (ofd.ShowDialog() == true)
                        {
                            byte[] bytes = File.ReadAllBytes(ofd.FileName);
                            if (bytes.Length <= 3 * 1024 * 1024)
                            {
                                _receiptB64 = Convert.ToBase64String(bytes);
                                RenderCheckout(ord, _currentManualUnlockSec, animate: false);
                            }
                            else
                            {
                                ShowInlineFeedback("حجم تصویر رسید نباید بیشتر از ۳ مگابایت باشد.", isError: true);
                            }
                        }
                    },
                    BrushHex("#5538BDF8"),
                    11.5,
                    new Thickness(10, 7, 10, 7),
                    9);
                pickBtn.Margin = new Thickness(0, 0, 0, 8);
                msp.Children.Add(pickBtn);
                msp.Children.Add(MakeActionButton("📤 ثبت و ارسال رسید برای تایید ادمین", GradBrush("#F59E0B", "#EA580C", 0), Brushes.White, async () => await SubmitTxOrReceiptAsync("", noteBox.Text.Trim())));
                manBox.Child = msp;
                rSp.Children.Add(manBox);
            }
        }

        radarPanel.Child = rSp;
        SetColumn(radarPanel, 2);
        grid.Children.Add(radarPanel);

        _rootStack.Children.Add(grid);
        if (animate && !_isRenderShotMode)
        {
            grid.Opacity = 0;
            grid.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(260)));
        }
    }

    private UIElement BuildSuccessStage(JsonElement ord, string code)
    {
        var card = new Border
        {
            MaxWidth = 580,
            CornerRadius = new CornerRadius(20),
            Padding = new Thickness(28),
            Margin = new Thickness(0, 18, 0, 0),
            BorderThickness = new Thickness(1.6),
            HorizontalAlignment = HorizontalAlignment.Center
        };
        card.SetResourceReference(Border.BackgroundProperty, "ThemeBgCardElevated");
        card.SetResourceReference(Border.BorderBrushProperty, "ThemeEmeraldBorder");

        var sp = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center };

        // Dual Shockwave + Self-Drawing Checkmark
        var ringGrid = new Grid { Width = 92, Height = 92, Margin = new Thickness(0, 0, 0, 14) };
        if (!_isRenderShotMode)
        {
            for (int r = 0; r < 2; r++)
            {
                var swScale = new ScaleTransform(0.8, 0.8);
                var sw = new Ellipse
                {
                    Width = 84,
                    Height = 84,
                    Stroke = BrushHex("#10B981"),
                    StrokeThickness = 2,
                    RenderTransformOrigin = new Point(0.5, 0.5),
                    RenderTransform = swScale
                };
                var begin = TimeSpan.FromSeconds(r * 1.1);
                swScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(0.85, 1.55, TimeSpan.FromSeconds(2.2)) { BeginTime = begin, RepeatBehavior = RepeatBehavior.Forever });
                swScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(0.85, 1.55, TimeSpan.FromSeconds(2.2)) { BeginTime = begin, RepeatBehavior = RepeatBehavior.Forever });
                sw.BeginAnimation(OpacityProperty, new DoubleAnimation(0.85, 0.0, TimeSpan.FromSeconds(2.2)) { BeginTime = begin, RepeatBehavior = RepeatBehavior.Forever });
                ringGrid.Children.Add(sw);
            }
        }

        ringGrid.Children.Add(new Ellipse
        {
            Width = 74,
            Height = 74,
            Fill = BrushHex("#2610B981"),
            Stroke = BrushHex("#10B981"),
            StrokeThickness = 2.4
        });

        var checkPath = new System.Windows.Shapes.Path
        {
            Data = Geometry.Parse("M 26,47 L 39,59 L 64,33"),
            Stroke = BrushHex("#10B981"),
            StrokeThickness = 4.5,
            StrokeStartLineCap = PenLineCap.Round,
            StrokeEndLineCap = PenLineCap.Round,
            StrokeLineJoin = PenLineJoin.Round,
            StrokeDashArray = new DoubleCollection { 65, 65 },
            StrokeDashOffset = _isRenderShotMode ? 0 : 65
        };
        if (!_isRenderShotMode)
        {
            checkPath.BeginAnimation(Shape.StrokeDashOffsetProperty, new DoubleAnimation(65, 0, TimeSpan.FromMilliseconds(650))
            {
                BeginTime = TimeSpan.FromMilliseconds(120),
                EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut }
            });
        }
        ringGrid.Children.Add(checkPath);
        sp.Children.Add(ringGrid);

        var okTitle = new TextBlock { Text = "اشتراک شما با موفقیت فعال شد!", FontSize = 20, FontWeight = FontWeights.ExtraBold, HorizontalAlignment = HorizontalAlignment.Center };
        okTitle.SetResourceReference(TextBlock.ForegroundProperty, "ThemeEmeraldText");
        sp.Children.Add(okTitle);

        var okSub = new TextBlock { Text = $"سفارش {code} تایید شد و حجم جدید به‌صورت خودکار با اکانت شما همگام گردید.", FontSize = 12.2, Margin = new Thickness(0, 6, 0, 18), HorizontalAlignment = HorizontalAlignment.Center };
        okSub.SetResourceReference(TextBlock.ForegroundProperty, "ThemeTextMuted");
        sp.Children.Add(okSub);

        string ctaDoneTxt = (!IsLoggedIn && _mode == "renew")
            ? "ورود به اکانت تمدیدشده و اتصال فوری ←"
            : "بازگشت به صفحه اتصال و استفاده فوری ←";
        sp.Children.Add(MakeActionButton(ctaDoneTxt, GradBrush("#10B981", "#0EA5E9", 0), Brushes.White, () =>
        {
            _onCloseRequested?.Invoke();
            if (_mode == "new_account")
            {
                string u = ord.TryGetProperty("created_username", out var cu) && !string.IsNullOrWhiteSpace(cu.GetString()) ? cu.GetString()! : _newUsername;
                _onNewAccountSuccess?.Invoke(u, _newPassword);
            }
            else if (!IsLoggedIn && _onPreLoginRenewSuccess != null)
            {
                string loginU = ord.TryGetProperty("renewed_username", out var ru) && !string.IsNullOrWhiteSpace(ru.GetString())
                    ? ru.GetString()!
                    : (_lookedUpAccount?.LoginUsername ?? _lookedUpAccount?.DisplayUsername ?? "");
                bool hasCreds = ord.TryGetProperty("has_app_credentials", out var hc)
                    ? hc.GetBoolean()
                    : (_lookedUpAccount?.HasAppCredentials ?? !string.IsNullOrWhiteSpace(loginU));
                _onPreLoginRenewSuccess.Invoke(loginU, _preLoginLookupInput, hasCreds);
            }
            else
            {
                _onRenewSuccess?.Invoke();
            }
        }, null, 13.5, new Thickness(24, 11, 24, 11), 12));

        card.Child = sp;
        return card;
    }

    private static Canvas BuildDeterministicQrCanvas(string seed)
    {
        var cv = new Canvas { Width = 114, Height = 114, Background = Brushes.White };
        var dark = BrushHex("#0F172A");
        var emerald = BrushHex("#10B981");

        void AddFinder(double x, double y)
        {
            var outer = new Rectangle { Width = 27, Height = 27, RadiusX = 4, RadiusY = 4, Fill = dark };
            Canvas.SetLeft(outer, x); Canvas.SetTop(outer, y); cv.Children.Add(outer);
            var mid = new Rectangle { Width = 17, Height = 17, RadiusX = 2, RadiusY = 2, Fill = Brushes.White };
            Canvas.SetLeft(mid, x + 5); Canvas.SetTop(mid, y + 5); cv.Children.Add(mid);
            var inner = new Rectangle { Width = 9, Height = 9, RadiusX = 1.5, RadiusY = 1.5, Fill = dark };
            Canvas.SetLeft(inner, x + 9); Canvas.SetTop(inner, y + 9); cv.Children.Add(inner);
        }
        AddFinder(3, 3);
        AddFinder(84, 3);
        AddFinder(3, 84);

        uint hash = 2166136261;
        foreach (char c in seed)
            hash = (hash ^ c) * 16777619;

        const double cell = 5.4;
        for (int r = 0; r < 19; r++)
        {
            for (int c = 0; c < 19; c++)
            {
                bool inFinder = (r < 6 && c < 6) || (r < 6 && c > 12) || (r > 12 && c < 6);
                bool inCenter = r >= 7 && r <= 11 && c >= 7 && c <= 11;
                if (inFinder || inCenter) continue;
                uint bit = (hash ^ (uint)(r * 31 + c * 17)) * 2654435761;
                if ((bit & 3) == 0)
                {
                    var mod = new Rectangle { Width = cell - 0.6, Height = cell - 0.6, RadiusX = 1, RadiusY = 1, Fill = dark };
                    Canvas.SetLeft(mod, 4 + c * cell);
                    Canvas.SetTop(mod, 4 + r * cell);
                    cv.Children.Add(mod);
                }
            }
        }
        var centerLogo = new Border
        {
            Width = 22,
            Height = 22,
            CornerRadius = new CornerRadius(6),
            Background = emerald,
            Child = new TextBlock { Text = "₮", Foreground = Brushes.White, FontSize = 13, FontWeight = FontWeights.Black, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center }
        };
        Canvas.SetLeft(centerLogo, 46); Canvas.SetTop(centerLogo, 46);
        cv.Children.Add(centerLogo);
        return cv;
    }

    private async Task SubmitTxOrReceiptAsync(string txHash, string note)
    {
        try
        {
            using var http = BackendApiClient.CreateResilientHttpClient(TimeSpan.FromSeconds(15), useProxy: true);
            var payload = JsonSerializer.Serialize(new
            {
                tx_hash = txHash,
                receipt_note = note,
                receipt_image_b64 = _receiptB64,
                device_id = AppSettings.HardwareDeviceCode,
                client_platform = "windows"
            });
            var res = await http.PostAsync($"{BackendApiClient.ApiBaseUrl}/api/v1/shop/orders/{_activeOrderCode}/verify-tx", new StringContent(payload, Encoding.UTF8, "application/json"));
            string txt = await res.Content.ReadAsStringAsync();
            using var doc = JsonDocument.Parse(txt);
            string msg = doc.RootElement.TryGetProperty("message", out var m) ? (m.GetString() ?? "ثبت شد") : "ثبت شد";
            ShowInlineFeedback(msg, !res.IsSuccessStatusCode);
            await PollOrderAsync();
        }
        catch (Exception ex)
        {
            ShowInlineFeedback(ex.Message, isError: true);
        }
    }
}
