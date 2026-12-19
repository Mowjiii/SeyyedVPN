using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using WindRay.Controls;
using Brushes = System.Windows.Media.Brushes;

namespace WindRay;

/// <summary>
/// Standalone modal host for pre-login "new_account" purchases, backed by ShopStudioView
/// with working ✕ and Esc dismissal (never intercepted by DragMove).
/// </summary>
public sealed class ShopWindow : Window
{
    private readonly ShopStudioView _studio;

    public ShopWindow(
        string mode,
        string sessionToken,
        Action onRenewSuccess,
        Action<string, string> onNewAccountSuccess,
        string initialIdentifier = "",
        Action<string, string, bool>? onPreLoginRenewSuccess = null)
    {
        Title = "فروشگاه اشتراک Seyyed";
        Width = 980;
        Height = 720;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        WindowStyle = WindowStyle.None;
        AllowsTransparency = true;
        Background = Brushes.Transparent;
        FlowDirection = System.Windows.FlowDirection.RightToLeft;
        FontFamily = System.Windows.Application.Current?.TryFindResource("VazirFont") as System.Windows.Media.FontFamily
            ?? new System.Windows.Media.FontFamily(new Uri("pack://application:,,,/"), "./Assets/Fonts/#Vazirmatn");

        _studio = new ShopStudioView();
        _studio.Configure(
            mode: mode,
            sessionToken: sessionToken,
            accountUsername: "کاربر",
            onRenewSuccess: () =>
            {
                onRenewSuccess();
                Close();
            },
            onNewAccountSuccess: (u, p) =>
            {
                Close();
                onNewAccountSuccess(u, p);
            },
            onCloseRequested: Close,
            initialLookupIdentifier: initialIdentifier,
            onPreLoginRenewSuccess: (u, rawIdent, hasCreds) =>
            {
                Close();
                if (onPreLoginRenewSuccess != null)
                    onPreLoginRenewSuccess(u, rawIdent, hasCreds);
                else
                    onRenewSuccess();
            });

        var rootGrid = new Grid();
        rootGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(16) });
        rootGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });

        // Top 16px drag-grip strip only — never blocks the ✕ button or headers below!
        var dragStrip = new Border
        {
            Background = Brushes.Transparent,
            Cursor = System.Windows.Input.Cursors.SizeAll,
            Child = new Border
            {
                Width = 44,
                Height = 4,
                CornerRadius = new CornerRadius(2),
                Opacity = 0.45,
                HorizontalAlignment = System.Windows.HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center
            }
        };
        if (dragStrip.Child is Border pill)
            pill.SetResourceReference(Border.BackgroundProperty, "ThemeTextMuted");
        dragStrip.MouseLeftButtonDown += (_, e) =>
        {
            if (e.ChangedButton == MouseButton.Left)
            {
                try { DragMove(); } catch { }
            }
        };
        Grid.SetRow(dragStrip, 0);
        rootGrid.Children.Add(dragStrip);

        _studio.Margin = new Thickness(18, 4, 18, 16);
        Grid.SetRow(_studio, 1);
        rootGrid.Children.Add(_studio);

        var outer = new Border
        {
            CornerRadius = new CornerRadius(22),
            BorderThickness = new Thickness(1.4),
            Child = rootGrid,
            Margin = new Thickness(8),
            Opacity = 0,
            RenderTransform = new TranslateTransform(0, 14)
        };
        outer.SetResourceReference(Border.BackgroundProperty, "ThemeBgCanvas");
        outer.SetResourceReference(Border.BorderBrushProperty, "ThemeBorder");
        Content = outer;

        PreviewKeyDown += (_, e) =>
        {
            if (e.Key == Key.Escape)
            {
                e.Handled = true;
                Close();
            }
        };

        Closed += (_, _) => _studio.StopTimers();

        Loaded += async (_, _) =>
        {
            outer.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(220)));
            ((TranslateTransform)outer.RenderTransform).BeginAnimation(
                TranslateTransform.YProperty,
                new DoubleAnimation(14, 0, TimeSpan.FromMilliseconds(240)) { EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut } });
            await _studio.OpenAndLoadAsync();
        };
    }
}
