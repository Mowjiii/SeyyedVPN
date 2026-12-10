using System.Windows;
using System.Windows.Media;
using Color = System.Windows.Media.Color;
using ColorConverter = System.Windows.Media.ColorConverter;
using Pen = System.Windows.Media.Pen;
using Point = System.Windows.Point;

namespace WindRay.Controls;

/// <summary>
/// Procedural Cyber Network Globe + Diagonal Meteor Speed Lines backdrop matching the reference dark space UI.
/// </summary>
public class CyberGlobeBackdrop : FrameworkElement
{
    public static readonly DependencyProperty IsConnectedProperty =
        DependencyProperty.Register(
            nameof(IsConnected),
            typeof(bool),
            typeof(CyberGlobeBackdrop),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty IsLightModeProperty =
        DependencyProperty.Register(
            nameof(IsLightMode),
            typeof(bool),
            typeof(CyberGlobeBackdrop),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty TunnelMoodProperty =
        DependencyProperty.Register(
            nameof(TunnelMood),
            typeof(string),
            typeof(CyberGlobeBackdrop),
            new FrameworkPropertyMetadata("idle", FrameworkPropertyMetadataOptions.AffectsRender));

    public bool IsConnected
    {
        get => (bool)GetValue(IsConnectedProperty);
        set => SetValue(IsConnectedProperty, value);
    }

    public bool IsLightMode
    {
        get => (bool)GetValue(IsLightModeProperty);
        set => SetValue(IsLightModeProperty, value);
    }

    public string TunnelMood
    {
        get => (string)GetValue(TunnelMoodProperty);
        set => SetValue(TunnelMoodProperty, value);
    }

    public CyberGlobeBackdrop()
    {
        IsHitTestVisible = false;
        FlowDirection = System.Windows.FlowDirection.LeftToRight;
    }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth > 0 ? ActualWidth : 412;
        double h = ActualHeight > 0 ? ActualHeight : 726;
        if (w <= 10 || h <= 10) return;

        dc.PushClip(new RectangleGeometry(new Rect(0, 0, w, h)));

        // 1. Upper Diagonal Meteor Speed Streaks (subtle violet/cyan glow)
        byte streakAlpha = IsLightMode ? (byte)22 : (byte)28;
        var streakPen = new Pen(new SolidColorBrush(Color.FromArgb(streakAlpha, 124, 92, 252)), 1.6)
        {
            StartLineCap = PenLineCap.Round,
            EndLineCap = PenLineCap.Round
        };
        (double x1, double y1, double len)[] streaks =
        [
            (w * 0.08, h * 0.14, 65),
            (w * 0.18, h * 0.09, 48),
            (w * 0.72, h * 0.11, 74),
            (w * 0.84, h * 0.17, 52),
            (w * 0.04, h * 0.34, 58),
            (w * 0.78, h * 0.36, 68)
        ];
        foreach (var (sx, sy, len) in streaks)
        {
            dc.DrawLine(streakPen, new Point(sx, sy), new Point(sx + len, sy - len * 0.58));
        }

        // 2. Lower Cyber Horizon Glow
        var globeCenter = new Point(w * 0.5, h * 1.03);
        double globeR = w * 0.72;

        string mood = (TunnelMood ?? "").ToLowerInvariant();
        if (string.IsNullOrEmpty(mood))
            mood = IsConnected ? "connected" : "idle";

        Color glowCore = mood switch
        {
            "connected" => Color.FromArgb(IsLightMode ? (byte)40 : (byte)76, 34, 197, 94),
            "connecting" => Color.FromArgb(IsLightMode ? (byte)42 : (byte)80, 245, 158, 11),
            "error" => Color.FromArgb(IsLightMode ? (byte)46 : (byte)86, 239, 68, 68),
            _ => Color.FromArgb(IsLightMode ? (byte)36 : (byte)76, 99, 102, 241)
        };
        var horizonGlow = new RadialGradientBrush(glowCore, Colors.Transparent)
        {
            Center = new Point(0.5, 0.85),
            GradientOrigin = new Point(0.5, 0.85),
            RadiusX = 0.75,
            RadiusY = 0.52
        };
        dc.DrawRectangle(horizonGlow, null, new Rect(0, h * 0.38, w, h * 0.62));

        // 3. Curved Globe Rim + Latitude & Longitude Arcs
        Color wireCol = mood switch
        {
            "connected" => Color.FromArgb(IsLightMode ? (byte)48 : (byte)60, 34, 197, 94),
            "connecting" => Color.FromArgb(IsLightMode ? (byte)48 : (byte)60, 245, 158, 11),
            "error" => Color.FromArgb(IsLightMode ? (byte)52 : (byte)66, 239, 68, 68),
            _ => IsLightMode ? Color.FromArgb(42, 79, 70, 229) : Color.FromArgb(48, 129, 140, 248)
        };
        var rimPen = new Pen(new SolidColorBrush(wireCol), 1.3);
        var thinPen = new Pen(new SolidColorBrush(Color.FromArgb((byte)(wireCol.A * 0.65), wireCol.R, wireCol.G, wireCol.B)), 0.9);

        dc.DrawEllipse(null, rimPen, globeCenter, globeR, globeR * 0.64);
        dc.DrawEllipse(null, thinPen, globeCenter, globeR * 0.82, globeR * 0.49);
        dc.DrawEllipse(null, thinPen, globeCenter, globeR * 0.60, globeR * 0.34);
        dc.DrawEllipse(null, thinPen, globeCenter, globeR * 0.36, globeR * 0.64);

        // 4. Constellation Mesh Nodes across Lower Globe
        (double nx, double ny)[] nodes =
        [
            (0.14, 0.76), (0.25, 0.69), (0.37, 0.73), (0.48, 0.66),
            (0.61, 0.71), (0.74, 0.68), (0.86, 0.77), (0.21, 0.83),
            (0.35, 0.86), (0.52, 0.81), (0.68, 0.84), (0.81, 0.88),
            (0.43, 0.76), (0.58, 0.77)
        ];

        int[,] edges =
        {
            {0, 1}, {1, 2}, {2, 3}, {3, 4}, {4, 5}, {5, 6},
            {0, 7}, {1, 7}, {2, 8}, {7, 8}, {8, 9}, {3, 12},
            {12, 9}, {12, 13}, {4, 13}, {13, 10}, {5, 10}, {9, 10}, {10, 11}, {6, 11}
        };

        var meshPen = new Pen(new SolidColorBrush(Color.FromArgb(IsLightMode ? (byte)35 : (byte)48, 129, 140, 248)), 0.85);
        for (int i = 0; i < edges.GetLength(0); i++)
        {
            var a = nodes[edges[i, 0]];
            var b = nodes[edges[i, 1]];
            dc.DrawLine(meshPen, new Point(a.nx * w, a.ny * h), new Point(b.nx * w, b.ny * h));
        }

        var dotBrush = new SolidColorBrush(Color.FromArgb(IsLightMode ? (byte)110 : (byte)165, 165, 180, 252));
        var haloBrush = new SolidColorBrush(Color.FromArgb(35, 99, 102, 241));
        foreach (var (nx, ny) in nodes)
        {
            var pt = new Point(nx * w, ny * h);
            dc.DrawEllipse(haloBrush, null, pt, 4.5, 4.5);
            dc.DrawEllipse(dotBrush, null, pt, 1.9, 1.9);
        }

        // Active State Beacon Dot on Globe (Green = Connected, Yellow = Connecting, Red = Error/Dropped)
        if (mood is "connected" or "connecting" or "error")
        {
            Color bCol = mood switch
            {
                "connected" => Color.FromRgb(34, 197, 94),
                "connecting" => Color.FromRgb(251, 191, 36),
                _ => Color.FromRgb(239, 68, 68)
            };
            var beacon = new Point(w * 0.37, h * 0.73);
            dc.DrawEllipse(new SolidColorBrush(Color.FromArgb(58, bCol.R, bCol.G, bCol.B)), null, beacon, 11.5, 11.5);
            dc.DrawEllipse(new SolidColorBrush(Color.FromArgb(128, bCol.R, bCol.G, bCol.B)), null, beacon, 6.2, 6.2);
            dc.DrawEllipse(new SolidColorBrush(bCol), null, beacon, 3.3, 3.3);
        }

        dc.Pop();
    }
}
