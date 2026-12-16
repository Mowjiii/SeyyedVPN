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

    public int LatencyMs
    {
        get => (int)GetValue(LatencyMsProperty);
        set => SetValue(LatencyMsProperty, value);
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
