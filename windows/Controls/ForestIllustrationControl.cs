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

    public bool IsLightMode
    {
        get => (bool)GetValue(IsLightModeProperty);
        set => SetValue(IsLightModeProperty, value);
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

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth > 0 ? ActualWidth : 340;
        double h = ActualHeight > 0 ? ActualHeight : 176;
        if (w <= 0 || h <= 0) return;

        bool light = IsLightMode;

        // Clip top rounded corners (18px) so it sits flush inside the 19px-radius Connection Panel
        var clip = CreateTopRoundedRect(new Rect(0, 0, w, h), 18.0);
        dc.PushClip(clip);

        // 1. Sky gradient backdrop
        var skyGrad = new LinearGradientBrush(
            (Color)ColorConverter.ConvertFromString(light ? "#DCEEE8" : "#11241F"),
            (Color)ColorConverter.ConvertFromString(light ? "#EAF4F0" : "#162E27"),
            new Point(0.5, 0.0),
            new Point(0.5, 1.0));
        skyGrad.Freeze();
        dc.DrawRectangle(skyGrad, null, new Rect(0, 0, w, h));

        // 2. Soft warm sun (Light) / misty moon (Dark)
        var sunBrush = Hex(light ? "#F5F0C6" : "#28483E");
        double sunR = h * 0.145;
        var sunCenter = new Point(w * 0.61, h * 0.31);
        dc.DrawEllipse(sunBrush, null, sunCenter, sunR, sunR);
        if (!light)
        {
            dc.DrawEllipse(Hex("#467566"), null, sunCenter, sunR * 0.66, sunR * 0.66);
        }

        // 3. Three small flying bird silhouettes
        var birdPen = new Pen(Hex(light ? "#204A3F" : "#8AB5A7"), 1.45)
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
        var farPeakBrush = Hex(light ? "#90B8AA" : "#1E3D34");
        var snowLitBrush = Hex(light ? "#F8FCFA" : "#7FA89B");
        var snowShadeBrush = Hex(light ? "#CFE3DC" : "#4E786B");

        // Secondary left peak
        dc.DrawGeometry(farPeakBrush, null, MakePoly(w, h,
            (0.04, 0.68), (0.17, 0.26), (0.31, 0.68)));
        dc.DrawGeometry(snowLitBrush, null, MakePoly(w, h,
            (0.17, 0.26), (0.125, 0.405), (0.155, 0.385), (0.17, 0.42)));
        dc.DrawGeometry(snowShadeBrush, null, MakePoly(w, h,
            (0.17, 0.26), (0.17, 0.42), (0.19, 0.39), (0.215, 0.41)));

        // Main taller Alpine peak
        dc.DrawGeometry(Hex(light ? "#83AE9F" : "#22453B"), null, MakePoly(w, h,
            (0.11, 0.72), (0.265, 0.165), (0.44, 0.72)));
        dc.DrawGeometry(snowLitBrush, null, MakePoly(w, h,
            (0.265, 0.165), (0.205, 0.35), (0.238, 0.325), (0.265, 0.37)));
        dc.DrawGeometry(snowShadeBrush, null, MakePoly(w, h,
            (0.265, 0.165), (0.265, 0.37), (0.292, 0.33), (0.325, 0.355)));

        // 5. Soft rolling mid-distant misty hills
        dc.DrawGeometry(Hex(light ? "#A3C7BB" : "#1B3930"), null, MakeRidge(w, h,
            (0.0, 0.56), (0.14, 0.49), (0.32, 0.54), (0.48, 0.44), (0.64, 0.48), (0.78, 0.38), (0.91, 0.47), (1.0, 0.52)));

        dc.DrawGeometry(Hex(light ? "#76A495" : "#18362D"), null, MakeRidge(w, h,
            (0.0, 0.58), (0.11, 0.52), (0.25, 0.60), (0.41, 0.54), (0.58, 0.62), (0.74, 0.51), (0.88, 0.59), (1.0, 0.65)));

        // 6. Back evergreen pine treeline
        DrawPineLayer(
            dc, w, h,
            Hex(light ? "#4E8574" : "#16382E"),
            baseTopRatio: 0.67,
            seedOffset: 0.0,
            treeCount: 28,
            spireHeightRatio: 0.15);

        // 7. Mid evergreen pine treeline
        DrawPineLayer(
            dc, w, h,
            Hex(light ? "#2E6756" : "#102C24"),
            baseTopRatio: 0.78,
            seedOffset: 0.37,
            treeCount: 24,
            spireHeightRatio: 0.18);

        // 8. Deep rich foreground pine silhouette
        DrawPineLayer(
            dc, w, h,
            Hex(light ? "#143D32" : "#0A1D17"),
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
