using System.Windows;
using System.Windows.Media;
using Brush = System.Windows.Media.Brush;
using Color = System.Windows.Media.Color;
using ColorConverter = System.Windows.Media.ColorConverter;
using Pen = System.Windows.Media.Pen;
using Point = System.Windows.Point;

namespace WindRay.Controls;

/// <summary>
/// Crisp vector Forest & layered Alpine mountain illustration matching SEYYED-3 Forest.svg
/// in both Light (#DCECE7 / #126A53) and Dark (#0F201B / #0A251E) palettes.
/// </summary>
public class ForestIllustrationControl : FrameworkElement
{
    public static readonly DependencyProperty IsLightModeProperty =
        DependencyProperty.Register(
            nameof(IsLightMode),
            typeof(bool),
            typeof(ForestIllustrationControl),
            new FrameworkPropertyMetadata(true, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty ThemeKeyProperty =
        DependencyProperty.Register(
            nameof(ThemeKey),
            typeof(string),
            typeof(ForestIllustrationControl),
            new FrameworkPropertyMetadata("forest", FrameworkPropertyMetadataOptions.AffectsRender));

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

    public ForestIllustrationControl()
    {
        Height = 176;
        IsHitTestVisible = false;
        FlowDirection = System.Windows.FlowDirection.LeftToRight;
    }

    private static SolidColorBrush Hex(string hex)
    {
        var b = new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));
        b.Freeze();
        return b;
    }

    private sealed record LandscapePalette(
        string SkyTop,
        string SkyBottom,
        string SunOuter,
        string SunInnerDark,
        string Bird,
        string FarPeak1,
        string FarPeak2,
        string SnowLit,
        string SnowShade,
        string HillBack,
        string HillMid,
        string PineBack,
        string PineMid,
        string PineFront);

    private static LandscapePalette ResolvePalette(string? rawKey, bool light)
    {
        string key = WindRay.ThemeRemap.NormalizeKey(rawKey);
        return (key, light) switch
        {
            ("crimson", true) => new(
                "#FCE6EC", "#FDF2F5", "#FDE0C4", "#5E192D", "#6E1D35",
                "#DDA0B2", "#CF899E", "#FFFBFD", "#F4D0DA",
                "#E6B3C2", "#C97A92", "#AE4D6B", "#862947", "#4D1125"),
            ("crimson", false) => new(
                "#260B14", "#33101C", "#591A2E", "#8F2D4B", "#E89BB1",
                "#4D1829", "#5C1D31", "#C47E93", "#8A475C",
                "#451525", "#3C1120", "#340E1B", "#260913", "#16040A"),

            ("obsidian", true) => new(
                "#E8E6FC", "#F3F2FE", "#FBF0C9", "#30286B", "#33296E",
                "#ACA5E8", "#9A91E0", "#FCFBFF", "#DCD8F8",
                "#BEB9EE", "#968FDB", "#6E63C6", "#4D41A6", "#281F6B"),
            ("obsidian", false) => new(
                "#11152C", "#181E3D", "#2E356B", "#525CA8", "#A7B0F5",
                "#252D59", "#2D3669", "#8E97D6", "#5E67A6",
                "#212852", "#1C2247", "#191E40", "#121630", "#0A0D1E"),

            ("gold", true) => new(
                "#FAEDD4", "#FDF6E7", "#FFF3B0", "#5C4314", "#5C4012",
                "#D8B97E", "#CCA866", "#FFFEFA", "#EFE0C2",
                "#E2C792", "#C49E59", "#9E7630", "#785519", "#452E09"),
            ("gold", false) => new(
                "#21190B", "#2E220F", "#574119", "#8C6927", "#E6C47E",
                "#423216", "#4F3B1A", "#BFA167", "#876E3E",
                "#3B2C13", "#33250F", "#2B1F0C", "#1F1608", "#120C04"),

            ("ocean", true) => new(
                "#DCEFFB", "#ECF7FE", "#FAF0C8", "#133E63", "#16466E",
                "#93C6E6", "#80B9DE", "#FAFDFF", "#CDE6F7",
                "#A8D3EE", "#7AB4DA", "#488FBE", "#246B9B", "#0E3F63"),
            ("ocean", false) => new(
                "#0A1C30", "#102844", "#1F4870", "#3874AD", "#8EC5F0",
                "#193B5E", "#1F466E", "#7EB3DC", "#4E82AB",
                "#163554", "#132E4A", "#102840", "#0B1D30", "#06111D"),

            // Default: Emerald Forest (exact SEYYED-3.png tokens)
            (_, true) => new(
                "#DCEEE8", "#EAF4F0", "#F5F0C6", "#28483E", "#204A3F",
                "#90B8AA", "#83AE9F", "#F8FCFA", "#CFE3DC",
                "#A3C7BB", "#76A495", "#4E8574", "#2E6756", "#143D32"),
            (_, false) => new(
                "#11241F", "#162E27", "#28483E", "#467566", "#8AB5A7",
                "#1E3D34", "#22453B", "#7FA89B", "#4E786B",
                "#1B3930", "#18362D", "#16382E", "#102C24", "#0A1D17")
        };
    }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth > 0 ? ActualWidth : 340;
        double h = ActualHeight > 0 ? ActualHeight : 176;
        if (w <= 0 || h <= 0) return;

        bool light = IsLightMode;
        var pal = ResolvePalette(ThemeKey, light);

        // Clip top rounded corners (18px) so it sits flush inside the 19px-radius Connection Panel
        var clip = CreateTopRoundedRect(new Rect(0, 0, w, h), 18.0);
        dc.PushClip(clip);

        // 1. Sky gradient backdrop
        var skyGrad = new LinearGradientBrush(
            (Color)ColorConverter.ConvertFromString(pal.SkyTop),
            (Color)ColorConverter.ConvertFromString(pal.SkyBottom),
            new Point(0.5, 0.0),
            new Point(0.5, 1.0));
        skyGrad.Freeze();
        dc.DrawRectangle(skyGrad, null, new Rect(0, 0, w, h));

        // 2. Soft warm sun (Light) / misty moon (Dark)
        var sunBrush = Hex(pal.SunOuter);
        double sunR = h * 0.145;
        var sunCenter = new Point(w * 0.61, h * 0.31);
        dc.DrawEllipse(sunBrush, null, sunCenter, sunR, sunR);
        if (!light)
        {
            dc.DrawEllipse(Hex(pal.SunInnerDark), null, sunCenter, sunR * 0.66, sunR * 0.66);
        }

        // 3. Three small flying bird silhouettes
        var birdPen = new Pen(Hex(pal.Bird), 1.45)
        {
            StartLineCap = PenLineCap.Round,
            EndLineCap = PenLineCap.Round,
            LineJoin = PenLineJoin.Round
        };
        birdPen.Freeze();
        DrawBird(dc, birdPen, w * 0.43, h * 0.19, 4.6);
        DrawBird(dc, birdPen, w * 0.48, h * 0.23, 5.2);
        DrawBird(dc, birdPen, w * 0.455, h * 0.285, 4.2);

        // 4. Distant snow-capped Alpine peaks on left-center
        var farPeakBrush = Hex(pal.FarPeak1);
        var snowLitBrush = Hex(pal.SnowLit);
        var snowShadeBrush = Hex(pal.SnowShade);

        // Secondary left peak
        dc.DrawGeometry(farPeakBrush, null, MakePoly(w, h,
            (0.04, 0.68), (0.17, 0.26), (0.31, 0.68)));
        dc.DrawGeometry(snowLitBrush, null, MakePoly(w, h,
            (0.17, 0.26), (0.125, 0.405), (0.155, 0.385), (0.17, 0.42)));
        dc.DrawGeometry(snowShadeBrush, null, MakePoly(w, h,
            (0.17, 0.26), (0.17, 0.42), (0.19, 0.39), (0.215, 0.41)));

        // Main taller Alpine peak
        dc.DrawGeometry(Hex(pal.FarPeak2), null, MakePoly(w, h,
            (0.11, 0.72), (0.265, 0.165), (0.44, 0.72)));
        dc.DrawGeometry(snowLitBrush, null, MakePoly(w, h,
            (0.265, 0.165), (0.205, 0.35), (0.238, 0.325), (0.265, 0.37)));
        dc.DrawGeometry(snowShadeBrush, null, MakePoly(w, h,
            (0.265, 0.165), (0.265, 0.37), (0.292, 0.33), (0.325, 0.355)));

        // 5. Soft rolling mid-distant misty hills
        dc.DrawGeometry(Hex(pal.HillBack), null, MakeRidge(w, h,
            (0.0, 0.56), (0.14, 0.49), (0.32, 0.54), (0.48, 0.44), (0.64, 0.48), (0.78, 0.38), (0.91, 0.47), (1.0, 0.52)));

        dc.DrawGeometry(Hex(pal.HillMid), null, MakeRidge(w, h,
            (0.0, 0.58), (0.11, 0.52), (0.25, 0.60), (0.41, 0.54), (0.58, 0.62), (0.74, 0.51), (0.88, 0.59), (1.0, 0.65)));

        // 6. Back evergreen pine treeline
        DrawPineLayer(
            dc, w, h,
            Hex(pal.PineBack),
            baseTopRatio: 0.67,
            seedOffset: 0.0,
            treeCount: 28,
            spireHeightRatio: 0.15);

        // 7. Mid evergreen pine treeline
        DrawPineLayer(
            dc, w, h,
            Hex(pal.PineMid),
            baseTopRatio: 0.78,
            seedOffset: 0.37,
            treeCount: 24,
            spireHeightRatio: 0.18);

        // 8. Deep rich foreground pine silhouette
        DrawPineLayer(
            dc, w, h,
            Hex(pal.PineFront),
            baseTopRatio: 0.88,
            seedOffset: 0.71,
            treeCount: 22,
            spireHeightRatio: 0.21);

        dc.Pop();
    }

    private static void DrawBird(DrawingContext dc, Pen pen, double cx, double cy, double span)
    {
        var g = new StreamGeometry();
        using (var ctx = g.Open())
        {
            ctx.BeginFigure(new Point(cx - span, cy - 1.2), false, false);
            ctx.QuadraticBezierTo(new Point(cx - span * 0.45, cy - 3.4), new Point(cx, cy), true, true);
            ctx.QuadraticBezierTo(new Point(cx + span * 0.45, cy - 3.4), new Point(cx + span, cy - 1.2), true, true);
        }
        g.Freeze();
        dc.DrawGeometry(null, pen, g);
    }

    private static StreamGeometry MakePoly(double w, double h, params (double X, double Y)[] pts)
    {
        var g = new StreamGeometry();
        using (var ctx = g.Open())
        {
            ctx.BeginFigure(new Point(pts[0].X * w, pts[0].Y * h), true, true);
            for (int i = 1; i < pts.Length; i++)
                ctx.LineTo(new Point(pts[i].X * w, pts[i].Y * h), true, false);
        }
        g.Freeze();
        return g;
    }

    private static StreamGeometry MakeRidge(double w, double h, params (double X, double Y)[] pts)
    {
        var g = new StreamGeometry();
        using (var ctx = g.Open())
        {
            ctx.BeginFigure(new Point(0, h), true, true);
            foreach (var p in pts)
                ctx.LineTo(new Point(p.X * w, p.Y * h), true, false);
            ctx.LineTo(new Point(w, h), true, false);
        }
        g.Freeze();
        return g;
    }

    private static void DrawPineLayer(
        DrawingContext dc,
        double w,
        double h,
        Brush brush,
        double baseTopRatio,
        double seedOffset,
        int treeCount,
        double spireHeightRatio)
    {
        var g = new StreamGeometry();
        using (var ctx = g.Open())
        {
            ctx.BeginFigure(new Point(-6, h), true, true);
            double step = (w + 12.0) / treeCount;
            for (int i = 0; i <= treeCount; i++)
            {
                double xCenter = -6.0 + i * step;
                // Gentle natural valley dip in center-right and higher flanks on left/right matching SEYYED-3.png
                double t = (double)i / treeCount;
                double slope = 0.08 * Math.Sin(t * Math.PI * 1.35) - 0.05 * Math.Cos(t * Math.PI * 2.1);
                double wave = 0.35 + 0.65 * Math.Abs(Math.Sin((i + 1.7) * 2.37 + seedOffset * 5.0));
                double spireH = h * spireHeightRatio * (0.58 + 0.52 * wave);
                double valleyY = h * (baseTopRatio + slope);
                double tipY = Math.Max(h * 0.36, valleyY - spireH);
                double halfW = step * 0.68;

                ctx.LineTo(new Point(xCenter - halfW, valleyY + 4), true, false);
                ctx.LineTo(new Point(xCenter - halfW * 0.42, tipY + spireH * 0.48), true, false);
                ctx.LineTo(new Point(xCenter - halfW * 0.62, tipY + spireH * 0.52), true, false);
                ctx.LineTo(new Point(xCenter, tipY), true, false);
                ctx.LineTo(new Point(xCenter + halfW * 0.62, tipY + spireH * 0.52), true, false);
                ctx.LineTo(new Point(xCenter + halfW * 0.42, tipY + spireH * 0.48), true, false);
                ctx.LineTo(new Point(xCenter + halfW, valleyY + 4), true, false);
            }
            ctx.LineTo(new Point(w + 6, h), true, false);
        }
        g.Freeze();
        dc.DrawGeometry(brush, null, g);
    }

    private static StreamGeometry CreateTopRoundedRect(Rect rect, double r)
    {
        var g = new StreamGeometry();
        using (var ctx = g.Open())
        {
            ctx.BeginFigure(new Point(rect.Left, rect.Bottom), true, true);
            ctx.LineTo(new Point(rect.Left, rect.Top + r), true, false);
            ctx.ArcTo(new Point(rect.Left + r, rect.Top), new System.Windows.Size(r, r), 0, false, SweepDirection.Clockwise, true, false);
            ctx.LineTo(new Point(rect.Right - r, rect.Top), true, false);
            ctx.ArcTo(new Point(rect.Right, rect.Top + r), new System.Windows.Size(r, r), 0, false, SweepDirection.Clockwise, true, false);
            ctx.LineTo(new Point(rect.Right, rect.Bottom), true, false);
        }
        g.Freeze();
        return g;
    }
}
