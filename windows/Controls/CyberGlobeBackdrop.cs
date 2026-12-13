using System.Windows;
using System.Windows.Media;
using Color = System.Windows.Media.Color;
using Point = System.Windows.Point;

namespace WindRay.Controls;

/// <summary>
/// Spatial Dark Glassmorphism backdrop with a refined dotted world map and soft ambient aurora glow.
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

    // Stylized 44x20 dotted world map silhouette (Americas, Europe, Africa, Asia, Oceania)
    private static readonly string[] WorldMapMask =
    [
        "....######..........########................",
        "..##########.......############.............",
        ".############.....################..........",
        "..###########.....###################.......",
        "...#########......####################......",
        "....#######........##################.......",
        ".....#####..........################........",
        "......###...........##############..........",
        ".......##............###########............",
        "........###..........##########.............",
        "........#####.........########..............",
        ".........######........######...............",
        "..........#####........#####.........###....",
        "..........####..........####........#####...",
        "...........###...........###........#####...",
        "...........##.............##.........###....",
        "............#................................",
        "............................................."
    ];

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

        string mood = (TunnelMood ?? "").ToLowerInvariant();
        if (string.IsNullOrEmpty(mood))
            mood = IsConnected ? "connected" : "idle";

        // 1. Soft Spatial Ambient Aurora Orbs (Cyan / Indigo / Emerald)
        Color primaryAurora = mood switch
        {
            "connected" => Color.FromArgb(IsLightMode ? (byte)32 : (byte)54, 16, 185, 129),
            "connecting" => Color.FromArgb(IsLightMode ? (byte)32 : (byte)54, 245, 158, 11),
            "error" => Color.FromArgb(IsLightMode ? (byte)34 : (byte)58, 239, 68, 68),
            _ => Color.FromArgb(IsLightMode ? (byte)28 : (byte)46, 6, 182, 212)
        };
        Color secondaryAurora = mood switch
        {
            "connected" => Color.FromArgb(IsLightMode ? (byte)24 : (byte)44, 56, 189, 248),
            _ => Color.FromArgb(IsLightMode ? (byte)26 : (byte)46, 124, 58, 237)
        };

        var topCenterGlow = new RadialGradientBrush(primaryAurora, Colors.Transparent)
        {
            Center = new Point(0.5, 0.38),
            GradientOrigin = new Point(0.5, 0.38),
            RadiusX = 0.62,
            RadiusY = 0.34
        };
        dc.DrawRectangle(topCenterGlow, null, new Rect(0, 0, w, h));

        var leftGlow = new RadialGradientBrush(secondaryAurora, Colors.Transparent)
        {
            Center = new Point(0.14, 0.72),
            GradientOrigin = new Point(0.14, 0.72),
            RadiusX = 0.45,
            RadiusY = 0.32
        };
        dc.DrawRectangle(leftGlow, null, new Rect(0, 0, w, h));

        // 2. Refined Dotted World Map behind the Hero Power Orb
        int rows = WorldMapMask.Length;
        int cols = WorldMapMask[0].Length;
        double mapX = w * 0.04;
        double mapY = h * 0.22;
        double mapW = w * 0.92;
        double mapH = h * 0.30;
        double stepX = mapW / cols;
        double stepY = mapH / rows;
        double dotR = Math.Max(1.15, Math.Min(stepX, stepY) * 0.24);

        var dotBrush = new SolidColorBrush(IsLightMode
            ? Color.FromArgb(42, 71, 85, 105)
            : Color.FromArgb(46, 148, 163, 184));
        dotBrush.Freeze();

        var centerHighlightBrush = new SolidColorBrush(mood switch
        {
            "connected" => Color.FromArgb(85, 52, 211, 153),
            "connecting" => Color.FromArgb(85, 251, 191, 36),
            "error" => Color.FromArgb(85, 248, 113, 113),
            _ => Color.FromArgb(75, 56, 189, 248)
        });
        centerHighlightBrush.Freeze();

        double centerX = w * 0.5;
        double centerY = h * 0.38;
        double highlightRadius = w * 0.30;

        for (int r = 0; r < rows; r++)
        {
            string line = WorldMapMask[r];
            for (int c = 0; c < cols; c++)
            {
                if (line[c] != '#') continue;
                double px = mapX + c * stepX + stepX * 0.5;
                double py = mapY + r * stepY + stepY * 0.5;
                double dx = px - centerX;
                double dy = py - centerY;
                bool nearOrb = (dx * dx + dy * dy) < (highlightRadius * highlightRadius);
                dc.DrawEllipse(nearOrb ? centerHighlightBrush : dotBrush, null, new Point(px, py), dotR, dotR);
            }
        }

        // 3. Subtle Bottom Dock Glow
        var bottomGlow = new RadialGradientBrush(
            Color.FromArgb(IsLightMode ? (byte)20 : (byte)38, 6, 182, 212),
            Colors.Transparent)
        {
            Center = new Point(0.5, 0.96),
            GradientOrigin = new Point(0.5, 0.96),
            RadiusX = 0.55,
            RadiusY = 0.14
        };
        dc.DrawRectangle(bottomGlow, null, new Rect(0, h * 0.78, w, h * 0.22));

        dc.Pop();
    }
}
