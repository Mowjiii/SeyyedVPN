using System.Windows;
using System.Windows.Media;
using Brush = System.Windows.Media.Brush;
using Color = System.Windows.Media.Color;
using ColorConverter = System.Windows.Media.ColorConverter;

namespace WindRay.Controls;

/// <summary>
/// 4-bar ascending cellular signal quality indicator colored dynamically by server latency.
/// </summary>
public class SignalBarsBadge : FrameworkElement
{
    public static readonly DependencyProperty LatencyMsProperty =
        DependencyProperty.Register(
            nameof(LatencyMs),
            typeof(int),
            typeof(SignalBarsBadge),
            new FrameworkPropertyMetadata(-1, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty IsObsidianProperty =
        DependencyProperty.Register(
            nameof(IsObsidian),
            typeof(bool),
            typeof(SignalBarsBadge),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty IsLightForestProperty =
        DependencyProperty.Register(
            nameof(IsLightForest),
            typeof(bool),
            typeof(SignalBarsBadge),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty AccentBrushProperty =
        DependencyProperty.Register(
            nameof(AccentBrush),
            typeof(Brush),
            typeof(SignalBarsBadge),
            new FrameworkPropertyMetadata(null, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty UnlitBrushProperty =
        DependencyProperty.Register(
            nameof(UnlitBrush),
            typeof(Brush),
            typeof(SignalBarsBadge),
            new FrameworkPropertyMetadata(null, FrameworkPropertyMetadataOptions.AffectsRender));

    public int LatencyMs
    {
        get => (int)GetValue(LatencyMsProperty);
        set => SetValue(LatencyMsProperty, value);
    }

    public bool IsObsidian
    {
        get => (bool)GetValue(IsObsidianProperty);
        set => SetValue(IsObsidianProperty, value);
    }

    public bool IsLightForest
    {
        get => (bool)GetValue(IsLightForestProperty);
        set => SetValue(IsLightForestProperty, value);
    }

    public Brush? AccentBrush
    {
        get => (Brush?)GetValue(AccentBrushProperty);
        set => SetValue(AccentBrushProperty, value);
    }

    public Brush? UnlitBrush
    {
        get => (Brush?)GetValue(UnlitBrushProperty);
        set => SetValue(UnlitBrushProperty, value);
    }

    private static readonly Brush ObsMutedBrush = FreezeRawBrush("#29453C");
    private static readonly Brush ObsEmeraldBrush = FreezeRawBrush("#34D399");
    private static readonly Brush ObsAmberBrush = FreezeRawBrush("#F59E0B");
    private static readonly Brush ObsRedBrush = FreezeRawBrush("#F87171");
    private static readonly Brush ObsSkyBrush = FreezeRawBrush("#38BDF8");

    private static readonly Brush ForestLightMutedBrush = FreezeRawBrush("#B6CCC3");
    private static readonly Brush ForestLightGreenBrush = FreezeRawBrush("#096B52");
    private static readonly Brush ForestLightAmberBrush = FreezeRawBrush("#995811");
    private static readonly Brush ForestLightRedBrush = FreezeRawBrush("#B91C1C");

    private static SolidColorBrush FreezeRawBrush(string hex)
    {
        var b = new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));
        b.Freeze();
        return b;
    }

    private static readonly Brush MutedBrush = FreezeBrush("#33475569");
    private static readonly Brush EmeraldBrush = FreezeBrush("#22C55E");
    private static readonly Brush AmberBrush = FreezeBrush("#F59E0B");
    private static readonly Brush RedBrush = FreezeBrush("#EF4444");
    private static readonly Brush VioletBrush = FreezeBrush("#818CF8");

    public SignalBarsBadge()
    {
        Width = 17;
        Height = 13;
        IsHitTestVisible = false;
        FlowDirection = System.Windows.FlowDirection.LeftToRight;
    }

    private static SolidColorBrush FreezeBrush(string hex)
    {
        var b = new SolidColorBrush((Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(hex)));
        b.Freeze();
        return b;
    }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth > 0 ? ActualWidth : Width;
        double h = ActualHeight > 0 ? ActualHeight : Height;
        if (w <= 0 || h <= 0) return;

        int ms = LatencyMs;
        if (IsObsidian)
        {
            bool lf = IsLightForest;
            Brush unlit = UnlitBrush ?? (lf ? ForestLightMutedBrush : ObsMutedBrush);
            Brush goodB = AccentBrush ?? (lf ? ForestLightGreenBrush : ObsEmeraldBrush);
            Brush slowB = lf ? ForestLightAmberBrush : ObsAmberBrush;
            Brush badB = lf ? ForestLightRedBrush : ObsRedBrush;
            Brush testB = AccentBrush ?? (lf ? ForestLightGreenBrush : ObsSkyBrush);

            var (obsLit, obsBrush) = ms switch
            {
                -2 => (2, testB),
                -1 => (0, unlit),
                0 => (1, badB),
                <= 135 => (4, goodB),
                <= 180 => (3, goodB),
                <= 360 => (2, slowB),
                _ => (1, slowB)
            };
            double obW = 2.2;
            double obGap = Math.Max(1.3, (w - obW * 4) / 3.0);
            double[] obRatios = [0.26, 0.48, 0.72, 0.96];
            for (int i = 0; i < 4; i++)
            {
                double bh = Math.Max(3.0, h * obRatios[i]);
                double bx = i * (obW + obGap);
                double by = h - bh;
                dc.DrawRoundedRectangle(i < obsLit ? obsBrush : unlit, null, new Rect(bx, by, obW, bh), 0.85, 0.85);
            }
            return;
        }
        Brush dynGood = AccentBrush ?? FreezeBrush("#22C55E");
        Brush dynMuted = UnlitBrush ?? MutedBrush;
        var (litCount, activeBrush) = ms switch
        {
            -2 => (2, dynGood),
            -1 => (0, dynMuted),
            0 => (1, RedBrush),
            <= 150 => (4, dynGood),
            <= 250 => (3, dynGood),
            <= 380 => (2, AmberBrush),
            _ => (1, RedBrush)
        };

        double barW = 2.8;
        double gap = (w - barW * 4) / 3.0;
        double[] ratios = [0.34, 0.56, 0.78, 1.0];

        for (int i = 0; i < 4; i++)
        {
            double bh = Math.Max(3, h * ratios[i]);
            double bx = i * (barW + Math.Max(1.2, gap));
            double by = h - bh;
            Brush fill = i < litCount ? activeBrush : dynMuted;
            dc.DrawRoundedRectangle(fill, null, new Rect(bx, by, barW, bh), 1.3, 1.3);
        }
    }
}
