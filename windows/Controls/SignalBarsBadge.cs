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

    private static readonly Brush ObsMutedBrush = FreezeRawBrush("#24FFFFFF");
    private static readonly Brush ObsEmeraldBrush = FreezeRawBrush("#10B981");
    private static readonly Brush ObsAmberBrush = FreezeRawBrush("#FBBF24");
    private static readonly Brush ObsRedBrush = FreezeRawBrush("#F43F5E");
    private static readonly Brush ObsSkyBrush = FreezeRawBrush("#38BDF8");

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
            var (obsLit, obsBrush) = ms switch
            {
                -2 => (2, ObsSkyBrush),
                -1 => (0, ObsMutedBrush),
                0 => (1, ObsRedBrush),
                <= 160 => (4, ObsEmeraldBrush),
                <= 220 => (3, ObsEmeraldBrush),
                <= 380 => (2, ObsAmberBrush),
                _ => (1, ObsRedBrush)
            };
            double obW = 2.5;
            double obGap = Math.Max(1.2, (w - obW * 4) / 3.0);
            double[] obRatios = [0.28, 0.50, 0.74, 0.96];
            for (int i = 0; i < 4; i++)
            {
                double bh = Math.Max(3.2, h * obRatios[i]);
                double bx = i * (obW + obGap);
                double by = h - bh;
                dc.DrawRoundedRectangle(i < obsLit ? obsBrush : ObsMutedBrush, null, new Rect(bx, by, obW, bh), 0.85, 0.85);
            }
            return;
        }
        var (litCount, activeBrush) = ms switch
        {
            -2 => (2, VioletBrush),
            -1 => (0, MutedBrush),
            0 => (1, RedBrush),
            <= 150 => (4, EmeraldBrush),
            <= 250 => (3, EmeraldBrush),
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
            Brush fill = i < litCount ? activeBrush : MutedBrush;
            dc.DrawRoundedRectangle(fill, null, new Rect(bx, by, barW, bh), 1.3, 1.3);
        }
    }
}
