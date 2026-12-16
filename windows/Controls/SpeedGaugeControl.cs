using System.Globalization;
using System.Windows;
using System.Windows.Media;
using System.Windows.Threading;
using Brush = System.Windows.Media.Brush;
using Color = System.Windows.Media.Color;
using ColorConverter = System.Windows.Media.ColorConverter;
using FontFamily = System.Windows.Media.FontFamily;
using Pen = System.Windows.Media.Pen;
using Point = System.Windows.Point;

namespace WindRay.Controls;

/// <summary>
/// cc_ui_lab (.fx-gauge) 180-degree Semicircular Speedometer Gauge with spring needle physics and live tabular telemetry.
/// </summary>
public class SpeedGaugeControl : FrameworkElement
{
    public static readonly DependencyProperty SpeedMBpsProperty =
        DependencyProperty.Register(
            nameof(SpeedMBps),
            typeof(double),
            typeof(SpeedGaugeControl),
            new FrameworkPropertyMetadata(0.0, OnSpeedChanged));

    public static readonly DependencyProperty PhaseProperty =
        DependencyProperty.Register(
            nameof(Phase),
            typeof(string),
            typeof(SpeedGaugeControl),
            new FrameworkPropertyMetadata("idle", FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty PhaseLabelProperty =
        DependencyProperty.Register(
            nameof(PhaseLabel),
            typeof(string),
            typeof(SpeedGaugeControl),
            new FrameworkPropertyMetadata("READY", FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty IsLightModeProperty =
        DependencyProperty.Register(
            nameof(IsLightMode),
            typeof(bool),
            typeof(SpeedGaugeControl),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

    public double SpeedMBps
    {
        get => (double)GetValue(SpeedMBpsProperty);
        set => SetValue(SpeedMBpsProperty, value);
    }

    public string Phase
    {
        get => (string)GetValue(PhaseProperty);
        set => SetValue(PhaseProperty, value);
    }

    public string PhaseLabel
    {
        get => (string)GetValue(PhaseLabelProperty);
        set => SetValue(PhaseLabelProperty, value);
    }

    public bool IsLightMode
    {
        get => (bool)GetValue(IsLightModeProperty);
        set => SetValue(IsLightModeProperty, value);
    }

    private readonly DispatcherTimer _springTimer;
    private double _displaySpeed;
    private double _velocity;
    private double _peakSeen = 25.0;

    private static readonly Typeface MonoBold = new(new FontFamily("Consolas, Segoe UI"), FontStyles.Normal, FontWeights.Bold, FontStretches.Normal);
    private static readonly Typeface SansSemiBold = new(new FontFamily("Segoe UI"), FontStyles.Normal, FontWeights.SemiBold, FontStretches.Normal);

    public SpeedGaugeControl()
    {
        Width = 260;
        Height = 156;
        IsHitTestVisible = false;
        FlowDirection = System.Windows.FlowDirection.LeftToRight;

        _springTimer = new DispatcherTimer(DispatcherPriority.Render)
        {
            Interval = TimeSpan.FromMilliseconds(16)
        };
        _springTimer.Tick += OnSpringTick;
    }

    public void ResetScale()
    {
        _peakSeen = 25.0;
        _displaySpeed = 0;
        _velocity = 0;
        InvalidateVisual();
    }

    public void SnapImmediate(double speedMBps)
    {
        _springTimer.Stop();
        _displaySpeed = Math.Max(0, speedMBps);
        _velocity = 0;
        if (_displaySpeed > _peakSeen)
            _peakSeen = _displaySpeed <= 50 ? 50.0 : 100.0;
        InvalidateVisual();
    }

    private static void OnSpeedChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        if (d is SpeedGaugeControl g)
        {
            double target = Math.Max(0, (double)e.NewValue);
            if (target > g._peakSeen)
                g._peakSeen = target <= 50 ? 50.0 : 100.0;
            if (target == 0 && g.Phase == "idle")
                g._peakSeen = 25.0;

            if (!g._springTimer.IsEnabled)
                g._springTimer.Start();
        }
    }

    private void OnSpringTick(object? sender, EventArgs e)
    {
        double target = Math.Max(0, SpeedMBps);
        double force = (target - _displaySpeed) * 0.17;
        _velocity = (_velocity + force) * 0.74;
        _displaySpeed += _velocity;
        if (_displaySpeed < 0) { _displaySpeed = 0; _velocity = 0; }

        InvalidateVisual();

        if (Math.Abs(target - _displaySpeed) < 0.015 && Math.Abs(_velocity) < 0.015)
        {
            _displaySpeed = target;
            _velocity = 0;
            _springTimer.Stop();
            InvalidateVisual();
        }
    }

    private static Color Hex(string hex) => (Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(hex));

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth > 0 ? ActualWidth : Width;
        double h = ActualHeight > 0 ? ActualHeight : Height;
        if (w <= 20 || h <= 20) return;

        double dpi = VisualTreeHelper.GetDpi(this).PixelsPerDip;
        double cx = w / 2.0;
        double cy = h - 18.0;
        double radius = Math.Min(w * 0.42, h - 28.0);
        if (radius < 30) return;

        double maxScale = _peakSeen <= 25.0 ? 25.0 : (_peakSeen <= 50.0 ? 50.0 : 100.0);
        double ratio = Math.Clamp(_displaySpeed / maxScale, 0.0, 1.0);
        string phase = (Phase ?? "idle").ToLowerInvariant();
        bool light = IsLightMode;

        // Subtle radial ambient stage behind dial
        Color glowColor = phase switch
        {
            "up" => Color.FromArgb((byte)(light ? 35 : 55), 255, 138, 0),
            "down" => Color.FromArgb((byte)(light ? 35 : 60), 56, 189, 248),
            "done" => Color.FromArgb((byte)(light ? 35 : 55), 76, 208, 138),
            _ => Color.FromArgb((byte)(light ? 20 : 38), 59, 91, 255)
        };
        var radialGlow = new RadialGradientBrush(glowColor, Color.FromArgb(0, glowColor.R, glowColor.G, glowColor.B))
        {
            Center = new Point(0.5, 0.85),
            GradientOrigin = new Point(0.5, 0.85),
            RadiusX = 0.55,
            RadiusY = 0.78
        };
        dc.DrawRectangle(radialGlow, null, new Rect(0, 0, w, h));

        // 1. Background 180° Track Arc
        Color trackCol = light ? Hex("#E2E4EC") : Hex("#212638");
        var trackPen = new Pen(new SolidColorBrush(trackCol), 11.0)
        {
            StartLineCap = PenLineCap.Round,
            EndLineCap = PenLineCap.Round
        };
        DrawArc(dc, trackPen, cx, cy, radius, 180.0, 0.0);

        // 2. Active Gradient Sweep Arc
        if (ratio > 0.005)
        {
            LinearGradientBrush activeBrush = phase == "up"
                ? new LinearGradientBrush(Hex("#7C3AED"), Hex("#FF8A00"), 0.0)
                : new LinearGradientBrush(Hex("#3B5BFF"), Hex("#4CD08A"), 0.0);

            // Soft outer halo
            Color haloCol = phase == "up" ? Color.FromArgb(55, 255, 138, 0) : Color.FromArgb(55, 56, 189, 248);
            var haloPen = new Pen(new SolidColorBrush(haloCol), 17.0)
            {
                StartLineCap = PenLineCap.Round,
                EndLineCap = PenLineCap.Round
            };
            double endDeg = 180.0 - (ratio * 180.0);
            DrawArc(dc, haloPen, cx, cy, radius, 180.0, endDeg);

            var activePen = new Pen(activeBrush, 11.0)
            {
                StartLineCap = PenLineCap.Round,
                EndLineCap = PenLineCap.Round
            };
            DrawArc(dc, activePen, cx, cy, radius, 180.0, endDeg);
        }

        // 3. Radial Tick Marks & Scale Numbers (25 subdivisions, major every 5)
        Brush litTickBrush = new SolidColorBrush(phase == "up" ? Hex("#FF9E2C") : Hex("#4CD08A"));
        Brush dimTickBrush = new SolidColorBrush(light ? Hex("#CBD0DE") : Hex("#343B52"));
        Brush scaleTextBrush = new SolidColorBrush(light ? Hex("#64748B") : Hex("#6E7894"));

        int totalTicks = 25;
        for (int i = 0; i <= totalTicks; i++)
        {
            double tRatio = i / (double)totalTicks;
            double deg = 180.0 - tRatio * 180.0;
            double rad = deg * Math.PI / 180.0;
            bool isMajor = (i % 5 == 0);

            double rOuter = radius - 11.5;
            double rInner = isMajor ? radius - 20.5 : radius - 16.5;

            var p1 = new Point(cx + rOuter * Math.Cos(rad), cy - rOuter * Math.Sin(rad));
            var p2 = new Point(cx + rInner * Math.Cos(rad), cy - rInner * Math.Sin(rad));

            var tickPen = new Pen(tRatio <= ratio + 0.002 && ratio > 0.005 ? litTickBrush : dimTickBrush, isMajor ? 1.8 : 1.1)
            {
                StartLineCap = PenLineCap.Round,
                EndLineCap = PenLineCap.Round
            };
            dc.DrawLine(tickPen, p1, p2);

            if (isMajor && (i == 0 || i == totalTicks || i == 10 || i == 15))
            {
                // Draw endpoints 0 and Max cleanly outside/below
                if (i == 0 || i == totalTicks)
                {
                    int labelVal = (int)Math.Round(tRatio * maxScale);
                    var ft = new FormattedText(
                        labelVal.ToString(CultureInfo.InvariantCulture),
                        CultureInfo.InvariantCulture,
                        System.Windows.FlowDirection.LeftToRight,
                        MonoBold,
                        9.5,
                        scaleTextBrush,
                        dpi);
                    double lx = (i == 0) ? (cx - radius - 4) : (cx + radius - ft.Width + 4);
                    double ly = cy + 3;
                    dc.DrawText(ft, new Point(lx, ly));
                }
            }
        }

        // 4. Hollow-Center Ring Pointer Needle (unobstructed digital center!)
        double needleDeg = 180.0 - (ratio * 180.0);
        double needleRad = needleDeg * Math.PI / 180.0;
        Color needleColor = phase == "up" ? Hex("#FF9E2C") : (phase == "done" ? Hex("#4CD08A") : Hex("#60A5FA"));

        double nInner = radius * 0.60;
        double nOuter = radius - 3.0;
        var np1 = new Point(cx + nInner * Math.Cos(needleRad), cy - nInner * Math.Sin(needleRad));
        var np2 = new Point(cx + nOuter * Math.Cos(needleRad), cy - nOuter * Math.Sin(needleRad));

        var needleGlowPen = new Pen(new SolidColorBrush(Color.FromArgb(85, needleColor.R, needleColor.G, needleColor.B)), 6.0)
        {
            StartLineCap = PenLineCap.Round,
            EndLineCap = PenLineCap.Round
        };
        dc.DrawLine(needleGlowPen, np1, np2);

        var needleCorePen = new Pen(new SolidColorBrush(light ? Hex("#1E293B") : Hex("#F8FAFC")), 2.6)
        {
            StartLineCap = PenLineCap.Round,
            EndLineCap = PenLineCap.Round
        };
        dc.DrawLine(needleCorePen, np1, np2);
        dc.DrawEllipse(new SolidColorBrush(needleColor), null, np2, 3.6, 3.6);

        // 5. Center Digital Telemetry Readout (MB/s + Mbps + Phase Pill)
        Brush phaseBrush = new SolidColorBrush(phase switch
        {
            "down" => Hex("#38BDF8"),
            "up" => Hex("#FF8A00"),
            "done" => Hex("#4CD08A"),
            "ping" => Hex("#A78BFA"),
            _ => light ? Hex("#64748B") : Hex("#8B95B0")
        });

        var phaseText = new FormattedText(
            string.IsNullOrWhiteSpace(PhaseLabel) ? "READY" : PhaseLabel,
            CultureInfo.InvariantCulture,
            System.Windows.FlowDirection.LeftToRight,
            SansSemiBold,
            10.0,
            phaseBrush,
            dpi);
        dc.DrawText(phaseText, new Point(cx - phaseText.Width / 2.0, cy - radius * 0.56));

        string valStr = _displaySpeed >= 100
            ? _displaySpeed.ToString("0.0", CultureInfo.InvariantCulture)
            : _displaySpeed.ToString("0.00", CultureInfo.InvariantCulture);

        Brush mainTextBrush = new SolidColorBrush(light ? Hex("#0F172A") : Hex("#F4F6FB"));
        var speedFt = new FormattedText(
            valStr,
            CultureInfo.InvariantCulture,
            System.Windows.FlowDirection.LeftToRight,
            MonoBold,
            26.0,
            mainTextBrush,
            dpi);

        var unitFt = new FormattedText(
            " MB/s",
            CultureInfo.InvariantCulture,
            System.Windows.FlowDirection.LeftToRight,
            SansSemiBold,
            11.0,
            new SolidColorBrush(light ? Hex("#475569") : Hex("#94A3B8")),
            dpi);

        double totalMainW = speedFt.Width + unitFt.Width;
        double startX = cx - totalMainW / 2.0;
        double mainY = cy - 38.0;
        dc.DrawText(speedFt, new Point(startX, mainY));
        dc.DrawText(unitFt, new Point(startX + speedFt.Width, mainY + 11.0));

        double mbps = _displaySpeed * 8.0;
        var mbpsFt = new FormattedText(
            $"{mbps:0.0} Mbps",
            CultureInfo.InvariantCulture,
            System.Windows.FlowDirection.LeftToRight,
            MonoBold,
            10.5,
            new SolidColorBrush(light ? Hex("#64748B") : Hex("#7682A3")),
            dpi);
        dc.DrawText(mbpsFt, new Point(cx - mbpsFt.Width / 2.0, cy - 8.0));
    }

    private static void DrawArc(DrawingContext dc, Pen pen, double cx, double cy, double r, double startDeg, double endDeg)
    {
        double sweepDeg = startDeg - endDeg;
        if (sweepDeg <= 0.2) return;

        double sRad = startDeg * Math.PI / 180.0;
        double eRad = endDeg * Math.PI / 180.0;

        var pStart = new Point(cx + r * Math.Cos(sRad), cy - r * Math.Sin(sRad));
        var pEnd = new Point(cx + r * Math.Cos(eRad), cy - r * Math.Sin(eRad));

        var geom = new StreamGeometry();
        using (var ctx = geom.Open())
        {
            ctx.BeginFigure(pStart, false, false);
            ctx.ArcTo(
                pEnd,
                new System.Windows.Size(r, r),
                0,
                sweepDeg > 180.0,
                SweepDirection.Clockwise,
                true,
                false);
        }
        geom.Freeze();
        dc.DrawGeometry(null, pen, geom);
    }
}
