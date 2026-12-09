using System.Windows;
using System.Windows.Media;
using System.Windows.Threading;
using Brush = System.Windows.Media.Brush;
using Color = System.Windows.Media.Color;
using Pen = System.Windows.Media.Pen;
using Point = System.Windows.Point;

namespace WindRay.Controls;

/// <summary>
/// Animated circular launch orb with pulsing outer neon halo and cascading dual upward chevrons (⌃⌃)
/// inviting the user to swipe up or tap to open the Server List.
/// </summary>
public class AnimatedPullUpOrb : FrameworkElement
{
    private readonly DispatcherTimer _timer;
    private double _phase = 0.22; // Pre-seeded so static screenshots also show dynamic wave!

    private static readonly LinearGradientBrush OrbFill = CreateOrbBrush();
    private static readonly Pen SpecularRimPen = CreatePen(Color.FromArgb(85, 255, 255, 255), 1.0);

    public AnimatedPullUpOrb()
    {
        Width = 36;
        Height = 36;
        IsHitTestVisible = false;
        FlowDirection = System.Windows.FlowDirection.LeftToRight;

        _timer = new DispatcherTimer(DispatcherPriority.Render)
        {
            Interval = TimeSpan.FromMilliseconds(28)
        };
        _timer.Tick += (_, _) =>
        {
            _phase = (_phase + 0.022) % 1.0;
            InvalidateVisual();
        };

        Loaded += (_, _) => UpdateTimerState();
        Unloaded += (_, _) => _timer.Stop();
        IsVisibleChanged += (_, _) => UpdateTimerState();
    }

    private void UpdateTimerState()
    {
        if (IsLoaded && IsVisible)
            _timer.Start();
        else
            _timer.Stop();
    }

    private static LinearGradientBrush CreateOrbBrush()
    {
        var stops = new GradientStopCollection
        {
            new GradientStop(Color.FromRgb(59, 91, 255), 0.0),
            new GradientStop(Color.FromRgb(109, 74, 255), 0.52),
            new GradientStop(Color.FromRgb(147, 51, 234), 1.0)
        };
        var b = new LinearGradientBrush(stops, new Point(0, 0), new Point(1, 1));
        b.Freeze();
        return b;
    }

    private static Pen CreatePen(Color c, double thickness)
    {
        var brush = new SolidColorBrush(c);
        brush.Freeze();
        var p = new Pen(brush, thickness)
        {
            StartLineCap = PenLineCap.Round,
            EndLineCap = PenLineCap.Round,
            LineJoin = PenLineJoin.Round
        };
        p.Freeze();
        return p;
    }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth > 0 ? ActualWidth : Width;
        double h = ActualHeight > 0 ? ActualHeight : Height;
        if (w <= 0 || h <= 0) return;

        var center = new Point(w / 2.0, h / 2.0);
        double coreR = Math.Min(w, h) * 0.415;

        // 1) Expanding outer pulse halo ring
        double pulseT = _phase;
        double haloR = coreR + pulseT * 4.2;
        byte haloAlpha = (byte)Math.Clamp((1.0 - pulseT) * 145.0, 0, 255);
        var haloPen = new Pen(new SolidColorBrush(Color.FromArgb(haloAlpha, 167, 139, 250)), 1.35);
        dc.DrawEllipse(null, haloPen, center, haloR, haloR);

        // 2) Core violet-indigo gradient orb
        dc.DrawEllipse(OrbFill, SpecularRimPen, center, coreR, coreR);

        // 3) Cascading dual upward chevrons (⌃ above ⌃) floating upward
        double wave1 = Math.Sin(_phase * Math.PI * 2.0);
        double wave2 = Math.Sin((_phase - 0.22) * Math.PI * 2.0);

        double lift = -Math.Sin(_phase * Math.PI) * 1.9;
        byte alphaTop = (byte)Math.Clamp(155 + (wave2 * 0.5 + 0.5) * 100, 90, 255);
        byte alphaBot = (byte)Math.Clamp(140 + (wave1 * 0.5 + 0.5) * 115, 85, 255);

        DrawUpChevron(dc, center.X, center.Y - 2.7 + lift, 4.6, 2.7, alphaTop, 2.05);
        DrawUpChevron(dc, center.X, center.Y + 3.1 + lift * 0.75, 4.6, 2.7, alphaBot, 1.95);
    }

    private static void DrawUpChevron(DrawingContext dc, double cx, double cy, double halfW, double halfH, byte alpha, double stroke)
    {
        var geom = new StreamGeometry();
        using (var ctx = geom.Open())
        {
            ctx.BeginFigure(new Point(cx - halfW, cy + halfH * 0.55), false, false);
            ctx.LineTo(new Point(cx, cy - halfH * 0.75), true, true);
            ctx.LineTo(new Point(cx + halfW, cy + halfH * 0.55), true, true);
        }
        geom.Freeze();

        var pen = new Pen(new SolidColorBrush(Color.FromArgb(alpha, 255, 255, 255)), stroke)
        {
            StartLineCap = PenLineCap.Round,
            EndLineCap = PenLineCap.Round,
            LineJoin = PenLineJoin.Round
        };
        dc.DrawGeometry(null, pen, geom);
    }
}

/// <summary>
/// Ambient aurora diagonal shimmer + top glowing pull-up grabber handle across the Home Server Selector Dock.
/// </summary>
public class ServerDockShimmerOverlay : FrameworkElement
{
    private readonly DispatcherTimer _timer;
    private double _t = 0.35;

    public ServerDockShimmerOverlay()
    {
        IsHitTestVisible = false;
        FlowDirection = System.Windows.FlowDirection.LeftToRight;

        _timer = new DispatcherTimer(DispatcherPriority.Background)
        {
            Interval = TimeSpan.FromMilliseconds(33)
        };
        _timer.Tick += (_, _) =>
        {
            _t = (_t + 0.011) % 1.0;
            InvalidateVisual();
        };

        Loaded += (_, _) => UpdateTimerState();
        Unloaded += (_, _) => _timer.Stop();
        IsVisibleChanged += (_, _) => UpdateTimerState();
    }

    private void UpdateTimerState()
    {
        if (IsLoaded && IsVisible)
            _timer.Start();
        else
            _timer.Stop();
    }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth;
        double h = ActualHeight;
        if (w <= 10 || h <= 10) return;

        var clip = new RectangleGeometry(new Rect(0, 0, w, h), 19, 19);
        clip.Freeze();
        dc.PushClip(clip);

        // 1) Travelling diagonal aurora light sweep across the card
        // Sweep runs during [0.0 .. 0.65], pauses briefly during [0.65 .. 1.0] for natural rhythm
        if (_t < 0.68)
        {
            double p = _t / 0.68;
            double bandW = w * 0.42;
            double x0 = -bandW + p * (w + bandW * 2.0);
            var stops = new GradientStopCollection
            {
                new GradientStop(Color.FromArgb(0, 167, 139, 250), 0.0),
                new GradientStop(Color.FromArgb(26, 167, 139, 250), 0.45),
                new GradientStop(Color.FromArgb(40, 221, 214, 254), 0.52),
                new GradientStop(Color.FromArgb(0, 129, 140, 248), 1.0)
            };
            var sheen = new LinearGradientBrush(stops, new Point(x0, 0), new Point(x0 + bandW, h * 0.55))
            {
                MappingMode = BrushMappingMode.Absolute
            };
            dc.DrawRectangle(sheen, null, new Rect(0, 0, w, h));
        }

        // 2) Top glowing pull-up grabber pill (subtle breathing width & luminescence)
        double breath = 0.5 + 0.5 * Math.Sin(_t * Math.PI * 2.0);
        double pillW = 34.0 + breath * 12.0;
        double pillH = 3.2;
        double pillX = (w - pillW) / 2.0;
        double pillY = 4.2 - breath * 0.7;

        byte glowA = (byte)(36 + breath * 55);
        byte coreA = (byte)(120 + breath * 115);

        dc.DrawRoundedRectangle(
            new SolidColorBrush(Color.FromArgb(glowA, 139, 92, 246)),
            null,
            new Rect(pillX - 3, pillY - 1.2, pillW + 6, pillH + 2.4),
            3, 3);

        dc.DrawRoundedRectangle(
            new SolidColorBrush(Color.FromArgb(coreA, 196, 181, 253)),
            null,
            new Rect(pillX, pillY, pillW, pillH),
            1.8, 1.8);

        dc.Pop();
    }
}
