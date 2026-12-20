using System.Diagnostics;
using System.Windows;
using System.Windows.Media;
using Brush = System.Windows.Media.Brush;
using Brushes = System.Windows.Media.Brushes;
using Color = System.Windows.Media.Color;
using Pen = System.Windows.Media.Pen;
using Point = System.Windows.Point;

namespace WindRay.Controls;

/// <summary>
/// 60 FPS Quantum Silk Aurora &amp; Symmetrical Optical Circuit Reactor backdrop.
/// Smoothly interpolates RGB colors across connection states and themes with zero dotted grids or sharp raster cutoffs.
/// </summary>
public class QuantumAuroraBackdrop : FrameworkElement
{
    public static readonly DependencyProperty TunnelMoodProperty =
        DependencyProperty.Register(
            nameof(TunnelMood),
            typeof(string),
            typeof(QuantumAuroraBackdrop),
            new FrameworkPropertyMetadata("idle", FrameworkPropertyMetadataOptions.AffectsRender, OnPaletteDepChanged));

    public static readonly DependencyProperty IsLightModeProperty =
        DependencyProperty.Register(
            nameof(IsLightMode),
            typeof(bool),
            typeof(QuantumAuroraBackdrop),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender, OnPaletteDepChanged));

    public static readonly DependencyProperty ThemeKeyProperty =
        DependencyProperty.Register(
            nameof(ThemeKey),
            typeof(string),
            typeof(QuantumAuroraBackdrop),
            new FrameworkPropertyMetadata("obsidian", FrameworkPropertyMetadataOptions.AffectsRender, OnPaletteDepChanged));

    public string TunnelMood
    {
        get => (string)GetValue(TunnelMoodProperty);
        set => SetValue(TunnelMoodProperty, value);
    }

    public bool IsLightMode
    {
        get => (bool)GetValue(IsLightModeProperty);
        set => SetValue(IsLightModeProperty, value);
    }

    public string ThemeKey
    {
        get => (string)GetValue(ThemeKeyProperty);
        set => SetValue(ThemeKeyProperty, value);
    }

    private struct Mote
    {
        public double X, Y, R, Vx, Vy, Phase;
    }

    private readonly Mote[] _motes;
    private readonly Stopwatch _clock = Stopwatch.StartNew();
    private double _lastSec;
    private double _time = 2.6;
    private bool _isRenderingHooked;

    // Smoothly interpolated RGB channels
    private double _r1 = 139, _g1 = 92, _b1 = 246;
    private double _r2 = 56, _g2 = 189, _b2 = 248;
    private double _speed = 1.05;

    private static readonly (double Dy, double BendX, double EndX, double StepY)[] TraceSpecs =
    [
        (-74, 172, 420, -22),
        (-26, 212, 462, -14),
        ( 28, 206, 456,  14),
        ( 76, 166, 405,  22)
    ];

    public QuantumAuroraBackdrop()
    {
        IsHitTestVisible = false;
        FlowDirection = System.Windows.FlowDirection.LeftToRight;

        _motes = new Mote[24];
        for (int i = 0; i < _motes.Length; i++)
        {
            _motes[i] = new Mote
            {
                X = (i * 0.137) % 1.0,
                Y = (i * 0.293) % 1.0,
                R = 1.0 + (i % 3) * 0.65,
                Vx = (i % 2 == 0 ? 1 : -1) * (0.012 + (i % 5) * 0.004),
                Vy = -(0.014 + (i % 4) * 0.004),
                Phase = i * 0.85
            };
        }

        Loaded += (_, _) => HookRendering(true);
        Unloaded += (_, _) => HookRendering(false);
        IsVisibleChanged += (_, _) => HookRendering(IsVisible && IsLoaded);
    }

    private static void OnPaletteDepChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        if (d is QuantumAuroraBackdrop b && !b.IsLoaded)
            b.SnapPaletteImmediate();
    }

    public void SnapPaletteImmediate()
    {
        var (tc1, tc2, tspd) = ResolveTargetPalette();
        _r1 = tc1.R; _g1 = tc1.G; _b1 = tc1.B;
        _r2 = tc2.R; _g2 = tc2.G; _b2 = tc2.B;
        _speed = tspd;
        InvalidateVisual();
    }

    private void HookRendering(bool enable)
    {
        if (enable && !_isRenderingHooked)
        {
            _lastSec = _clock.Elapsed.TotalSeconds;
            CompositionTarget.Rendering += OnCompositionRendering;
            _isRenderingHooked = true;
        }
        else if (!enable && _isRenderingHooked)
        {
            CompositionTarget.Rendering -= OnCompositionRendering;
            _isRenderingHooked = false;
        }
    }

    private void OnCompositionRendering(object? sender, EventArgs e)
    {
        if (!IsVisible || ActualWidth <= 10 || ActualHeight <= 10) return;

        double now = _clock.Elapsed.TotalSeconds;
        double dt = Math.Clamp(now - _lastSec, 0.001, 0.05);
        _lastSec = now;

        var (tc1, tc2, tspd) = ResolveTargetPalette();
        double k = Math.Min(1.0, dt * 4.8);
        _r1 += (tc1.R - _r1) * k;
        _g1 += (tc1.G - _g1) * k;
        _b1 += (tc1.B - _b1) * k;
        _r2 += (tc2.R - _r2) * k;
        _g2 += (tc2.G - _g2) * k;
        _b2 += (tc2.B - _b2) * k;
        _speed += (tspd - _speed) * k;

        _time += dt * _speed;

        for (int i = 0; i < _motes.Length; i++)
        {
            var m = _motes[i];
            m.X = (m.X + m.Vx * dt + 1.0) % 1.0;
            m.Y = (m.Y + m.Vy * dt + 1.0) % 1.0;
            _motes[i] = m;
        }

        InvalidateVisual();
    }

    private ((int R, int G, int B) C1, (int R, int G, int B) C2, double Speed) ResolveTargetPalette()
    {
        string mood = (TunnelMood ?? "idle").ToLowerInvariant();
        string theme = WindRay.ThemeRemap.NormalizeKey(ThemeKey);
        bool isLight = IsLightMode;

        return mood switch
        {
            "connecting" => isLight
                ? ((217, 119, 6), (245, 158, 11), 2.35)
                : ((245, 158, 11), (253, 224, 71), 2.35),
            "connected" => theme switch
            {
                "gold" => isLight ? ((180, 83, 9), (16, 185, 129), 1.45) : ((245, 158, 11), (16, 185, 129), 1.45),
                "ocean" => isLight ? ((2, 132, 199), (14, 165, 233), 1.45) : ((14, 165, 233), (45, 212, 191), 1.45),
                "crimson" => isLight ? ((190, 18, 60), (16, 185, 129), 1.45) : ((244, 63, 94), (52, 211, 153), 1.45),
                "forest" => isLight ? ((18, 106, 83), (16, 185, 129), 1.45) : ((16, 185, 129), (110, 231, 183), 1.45),
                _ => isLight ? ((5, 150, 105), (8, 145, 178), 1.45) : ((16, 185, 129), (34, 211, 238), 1.45)
            },
            "error" => isLight
                ? ((225, 29, 72), (234, 88, 12), 1.15)
                : ((244, 63, 94), (251, 146, 60), 1.15),
            _ => theme switch
            {
                "forest" => isLight
                    ? ((18, 106, 83), (13, 148, 136), 0.95)
                    : ((16, 185, 129), (20, 184, 166), 0.95),
                "gold" => isLight
                    ? ((180, 83, 9), (217, 119, 6), 0.95)
                    : ((217, 119, 6), (251, 191, 36), 0.95),
                "ocean" => isLight
                    ? ((3, 105, 161), (14, 165, 233), 0.95)
                    : ((14, 165, 233), (56, 189, 248), 0.95),
                "crimson" => isLight
                    ? ((190, 18, 60), (225, 29, 72), 0.95)
                    : ((244, 63, 94), (251, 113, 133), 0.95),
                _ => isLight
                    ? ((109, 40, 217), (8, 145, 178), 0.95)
                    : ((139, 92, 246), (56, 189, 248), 0.95)
            }
        };
    }

    private Color Col1(byte alpha) => Color.FromArgb(alpha, (byte)Math.Clamp(_r1, 0, 255), (byte)Math.Clamp(_g1, 0, 255), (byte)Math.Clamp(_b1, 0, 255));
    private Color Col2(byte alpha) => Color.FromArgb(alpha, (byte)Math.Clamp(_r2, 0, 255), (byte)Math.Clamp(_g2, 0, 255), (byte)Math.Clamp(_b2, 0, 255));

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth;
        double h = ActualHeight;
        if (w <= 10 || h <= 10) return;

        dc.PushClip(new RectangleGeometry(new Rect(0, 0, w, h)));

        bool isLight = IsLightMode;
        string mood = (TunnelMood ?? "idle").ToLowerInvariant();
        double cx = w * 0.5;
        double cy = h * 0.36;

        // Layer 0: Volumetric Radial Core Halo (smoothly fades to 0 — never rectangular crop)
        var coreHalo = new RadialGradientBrush
        {
            Center = new Point(0.5, 0.36),
            GradientOrigin = new Point(0.5, 0.36),
            RadiusX = 0.52,
            RadiusY = 0.48
        };
        coreHalo.GradientStops.Add(new GradientStop(Col1((byte)(isLight ? 36 : 62)), 0.0));
        coreHalo.GradientStops.Add(new GradientStop(Col2((byte)(isLight ? 16 : 26)), 0.48));
        coreHalo.GradientStops.Add(new GradientStop(Color.FromArgb(0, 0, 0, 0), 1.0));
        coreHalo.Freeze();
        dc.DrawRectangle(coreHalo, null, new Rect(0, 0, w, h));

        // Horizontal edge taper mask so ribbons & horizon streaks melt smoothly at left/right edges
        var hTaperMask = new LinearGradientBrush { StartPoint = new Point(0, 0.5), EndPoint = new Point(1, 0.5) };
        hTaperMask.GradientStops.Add(new GradientStop(Color.FromArgb(0, 0, 0, 0), 0.0));
        hTaperMask.GradientStops.Add(new GradientStop(Color.FromArgb(255, 0, 0, 0), 0.16));
        hTaperMask.GradientStops.Add(new GradientStop(Color.FromArgb(255, 0, 0, 0), 0.84));
        hTaperMask.GradientStops.Add(new GradientStop(Color.FromArgb(0, 0, 0, 0), 1.0));
        hTaperMask.Freeze();

        // Layer 1: 3 Volumetric Flowing Silk Aurora Ribbons (true closed Bézier wave bands, zero flat edge)
        dc.PushOpacityMask(hTaperMask);
        for (int r = 0; r < 3; r++)
        {
            double yOff = cy - 28 + r * 26;
            double amp1 = 56 + r * 22;
            double amp2 = 42 + r * 18;
            double phase = _time * (0.72 + r * 0.22) + r * 2.1;

            double p0y = yOff + Math.Sin(phase) * 28;
            double c1x = w * 0.28, c1y = yOff - Math.Cos(phase * 0.9) * amp1;
            double c2x = w * 0.68, c2y = yOff + Math.Sin(phase * 1.1) * amp2;
            double p3y = yOff - Math.Sin(phase * 0.8) * 24;

            double thick = 54 + r * 14;
            double b3y = p3y + thick * 0.65;
            double b2y = c2y + thick;
            double b1y = c1y + thick * 0.85;
            double b0y = p0y + thick * 0.65;

            var ribbonFill = new LinearGradientBrush
            {
                StartPoint = new Point(0, 0),
                EndPoint = new Point(0, 1)
            };
            byte a1 = (byte)(isLight ? 30 : 40);
            byte a2 = (byte)(isLight ? 16 : 22);
            ribbonFill.GradientStops.Add(new GradientStop(Color.FromArgb(0, 0, 0, 0), 0.0));
            ribbonFill.GradientStops.Add(new GradientStop(r % 2 == 0 ? Col1(a1) : Col2(a1), 0.25));
            ribbonFill.GradientStops.Add(new GradientStop(r % 2 == 0 ? Col2(a2) : Col1(a2), 0.72));
            ribbonFill.GradientStops.Add(new GradientStop(Color.FromArgb(0, 0, 0, 0), 1.0));
            ribbonFill.Freeze();

            var areaGeo = new StreamGeometry();
            using (var g = areaGeo.Open())
            {
                g.BeginFigure(new Point(0, p0y), true, true);
                g.BezierTo(new Point(c1x, c1y), new Point(c2x, c2y), new Point(w, p3y), true, true);
                g.LineTo(new Point(w, b3y), false, false);
                g.BezierTo(new Point(c2x, b2y), new Point(c1x, b1y), new Point(0, b0y), true, true);
            }
            areaGeo.Freeze();
            dc.DrawGeometry(ribbonFill, null, areaGeo);

            var crestGeo = new StreamGeometry();
            using (var g = crestGeo.Open())
            {
                g.BeginFigure(new Point(0, p0y), false, false);
                g.BezierTo(new Point(c1x, c1y), new Point(c2x, c2y), new Point(w, p3y), true, true);
            }
            crestGeo.Freeze();
            var crestPen = new Pen(new SolidColorBrush(r % 2 == 0 ? Col1((byte)(isLight ? 52 : 74)) : Col2((byte)(isLight ? 52 : 74))), 1.35);
            crestPen.Freeze();
            dc.DrawGeometry(null, crestPen, crestGeo);
        }
        dc.Pop(); // Pop hTaperMask

        // Layer 2: Equatorial Optical Horizon Streak
        var beamBrush = new LinearGradientBrush { StartPoint = new Point(0, 0.5), EndPoint = new Point(1, 0.5) };
        beamBrush.GradientStops.Add(new GradientStop(Color.FromArgb(0, 0, 0, 0), 0.0));
        beamBrush.GradientStops.Add(new GradientStop(Col2((byte)(isLight ? 42 : 56)), 0.24));
        beamBrush.GradientStops.Add(new GradientStop(Col1((byte)(isLight ? 78 : 112)), 0.5));
        beamBrush.GradientStops.Add(new GradientStop(Col2((byte)(isLight ? 42 : 56)), 0.76));
        beamBrush.GradientStops.Add(new GradientStop(Color.FromArgb(0, 0, 0, 0), 1.0));
        beamBrush.Freeze();
        var beamPen = new Pen(beamBrush, 1.5);
        beamPen.Freeze();
        dc.DrawLine(beamPen, new Point(0, cy), new Point(w, cy));

        // Layer 3: 8 Symmetrical Angular Optical Circuit Traces + Travelling Photon Pulses
        double scaleSpan = Math.Min(1.0, (w * 0.47) / 462.0);
        for (int idx = 0; idx < TraceSpecs.Length; idx++)
        {
            var tr = TraceSpecs[idx];
            var traceBrush = new SolidColorBrush(idx % 2 == 0 ? Col2((byte)(isLight ? 52 : 62)) : Col1((byte)(isLight ? 52 : 62)));
            traceBrush.Freeze();
            var tracePen = new Pen(traceBrush, 1.25) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round, LineJoin = PenLineJoin.Round };
            tracePen.Freeze();

            var nodeBrush = new SolidColorBrush(Col2((byte)(isLight ? 120 : 160)));
            nodeBrush.Freeze();
            var photonHalo = new SolidColorBrush(Col2((byte)(isLight ? 75 : 105)));
            photonHalo.Freeze();
            var photonCore = new SolidColorBrush(Col1(245));
            photonCore.Freeze();

            for (int d = -1; d <= 1; d += 2)
            {
                double sx = cx + d * (112 * scaleSpan);
                double sy = cy + tr.Dy;
                double mx1 = cx + d * (tr.BendX * scaleSpan);
                double mx2 = cx + d * ((tr.BendX + 34) * scaleSpan);
                double my2 = sy + tr.StepY;
                double ex = cx + d * (tr.EndX * scaleSpan);

                var geo = new StreamGeometry();
                using (var g = geo.Open())
                {
                    g.BeginFigure(new Point(sx, sy), false, false);
                    g.LineTo(new Point(mx1, sy), true, true);
                    g.LineTo(new Point(mx2, my2), true, true);
                    g.LineTo(new Point(ex, my2), true, true);
                }
                geo.Freeze();
                dc.DrawGeometry(null, tracePen, geo);
                dc.DrawEllipse(nodeBrush, null, new Point(ex, my2), 2.5, 2.5);

                double prog = (_time * 0.46 + idx * 0.23) % 1.0;
                if (mood == "connecting") prog = 1.0 - prog;

                double px = sx + (ex - sx) * prog;
                double py = sy;
                double absPx = Math.Abs(px - cx);
                double absMx1 = Math.Abs(mx1 - cx);
                double absMx2 = Math.Abs(mx2 - cx);
                if (absPx >= absMx2)
                    py = my2;
                else if (absPx > absMx1)
                {
                    double sub = (absPx - absMx1) / Math.Max(1.0, absMx2 - absMx1);
                    py = sy + (my2 - sy) * sub;
                }

                dc.DrawEllipse(photonHalo, null, new Point(px, py), 6.2, 6.2);
                dc.DrawEllipse(photonCore, null, new Point(px, py), 2.8, 2.8);
            }
        }

        // Layer 4: Drifting Starlight Bokeh Motes
        for (int i = 0; i < _motes.Length; i++)
        {
            var m = _motes[i];
            double pulse = 0.35 + 0.55 * Math.Sin(_time * 1.45 + m.Phase);
            byte a = (byte)Math.Clamp(pulse * (isLight ? 78 : 128), 10, 220);
            var b = new SolidColorBrush(Col2(a));
            b.Freeze();
            dc.DrawEllipse(b, null, new Point(m.X * w, m.Y * h), m.R, m.R);
        }

        dc.Pop();
    }
}
