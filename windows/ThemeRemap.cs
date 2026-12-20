using System.Runtime.CompilerServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using System.Windows.Shapes;
using Color = System.Windows.Media.Color;
using Brush = System.Windows.Media.Brush;
using Panel = System.Windows.Controls.Panel;
using Control = System.Windows.Controls.Control;
using Border = System.Windows.Controls.Border;
using TextBlock = System.Windows.Controls.TextBlock;
using Shape = System.Windows.Shapes.Shape;

namespace WindRay;

/// <summary>
/// Runtime palette remapper for the 4 Seyyed visual styles (obsidian / gold / chrome / spatial).
/// Brand hues (violet, emerald, sky, dark-navy surfaces) are hue-shifted into the selected style;
/// amber / red semantic colors and neutrals are preserved.
/// </summary>
public static class ThemeRemap
{
    public static string Style { get; set; } = "obsidian";

    private sealed record P(double PHue, double SHue, double THue, double PSat, double SSat, double TSat, double BgHue, double BgMul, double BgCap);

    private static P? Params() => NormalizeKey(Style) switch
    {
        "forest" => new P(160, 152, 168, 0.92, 0.95, 0.85, 160, 0.72, 0.36),
        "gold" => new P(40, 46, 36, 1.0, 1.0, 0.92, 38, 0.75, 0.42),
        "ocean" => new P(201, 189, 208, 0.98, 0.92, 0.92, 208, 1.05, 0.58),
        "crimson" => new P(346, 336, 14, 0.96, 0.92, 0.88, 344, 0.82, 0.44),
        _ => null // obsidian (default cosmic violet)
    };

    public static string NormalizeKey(string? raw) => (raw ?? "obsidian").Trim().ToLowerInvariant() switch
    {
        "forest" or "spatial" => "forest",
        "gold" => "gold",
        "ocean" or "chrome" => "ocean",
        "crimson" or "ruby" => "crimson",
        _ => "obsidian"
    };

    public static string Map(string hex)
    {
        var p = Params();
        if (p == null || string.IsNullOrEmpty(hex) || hex[0] != '#') return hex;
        if (hex.Length != 7 && hex.Length != 9) return hex;
        if (!uint.TryParse(hex.AsSpan(1), System.Globalization.NumberStyles.HexNumber, null, out uint body)) return hex;
        int alpha = hex.Length == 9 ? (int)((body >> 24) & 0xFF) : -1;
        var c = MapColor(Color.FromRgb((byte)((body >> 16) & 0xFF), (byte)((body >> 8) & 0xFF), (byte)(body & 0xFF)), p);
        return alpha >= 0 ? $"#{alpha:X2}{c.R:X2}{c.G:X2}{c.B:X2}" : $"#{c.R:X2}{c.G:X2}{c.B:X2}";
    }

    private static Color MapColor(Color src, P p)
    {
        double r = src.R / 255.0, g = src.G / 255.0, b = src.B / 255.0;
        double mx = Math.Max(r, Math.Max(g, b)), mn = Math.Min(r, Math.Min(g, b));
        double l = (mx + mn) / 2.0, d = mx - mn, s = 0, h = 0;
        if (d > 0.0001)
        {
            s = d / (1.0 - Math.Abs(2.0 * l - 1.0));
            if (mx == r) h = 60.0 * (((g - b) / d) % 6.0);
            else if (mx == g) h = 60.0 * (((b - r) / d) + 2.0);
            else h = 60.0 * (((r - g) / d) + 4.0);
            if (h < 0) h += 360.0;
        }
        if (s < 0.12 || l > 0.88) return src;

        double nh, ns;
        bool darkSurface = l < 0.27 && h >= 190 && h <= 300;
        if (darkSurface) { nh = p.BgHue; ns = Math.Min(s * p.BgMul, p.BgCap); }
        else if (h >= 130 && h <= 180) { nh = p.SHue; ns = Math.Clamp(s * p.SSat, 0, 1); }
        else if (h > 180 && h <= 222) { nh = p.THue; ns = Math.Clamp(s * p.TSat, 0, 1); }
        else if (h > 222 && h <= 312) { nh = p.PHue; ns = Math.Clamp(s * p.PSat, 0, 1); }
        else return src;

        double cc = (1.0 - Math.Abs(2.0 * l - 1.0)) * ns;
        double hp = nh / 60.0;
        double x = cc * (1.0 - Math.Abs(hp % 2.0 - 1.0));
        double r1 = 0, g1 = 0, b1 = 0;
        if (hp < 1) { r1 = cc; g1 = x; }
        else if (hp < 2) { r1 = x; g1 = cc; }
        else if (hp < 3) { g1 = cc; b1 = x; }
        else if (hp < 4) { g1 = x; b1 = cc; }
        else if (hp < 5) { r1 = x; b1 = cc; }
        else { r1 = cc; b1 = x; }
        double m = l - cc / 2.0;
        return Color.FromArgb(src.A,
            (byte)Math.Clamp((int)Math.Round((r1 + m) * 255), 0, 255),
            (byte)Math.Clamp((int)Math.Round((g1 + m) * 255), 0, 255),
            (byte)Math.Clamp((int)Math.Round((b1 + m) * 255), 0, 255));
    }

    public static Color MapColor(Color c)
    {
        var p = Params();
        return p == null ? c : MapColor(c, p);
    }

    /// <summary>Returns a remapped copy of a brush (or the same instance when nothing changes).</summary>
    public static Brush? RemapBrush(Brush? b)
    {
        var p = Params();
        if (b == null) return b;
        if (b is SolidColorBrush sb)
        {
            var nc = p == null ? sb.Color : MapColor(sb.Color, p);
            if (nc == sb.Color) return b;
            return new SolidColorBrush(nc) { Opacity = sb.Opacity };
        }
        if (b is GradientBrush gb)
        {
            bool changed = false;
            var stops = new GradientStopCollection();
            foreach (var st in gb.GradientStops)
            {
                var nc = p == null ? st.Color : MapColor(st.Color, p);
                if (nc != st.Color) changed = true;
                stops.Add(new GradientStop(nc, st.Offset));
            }
            if (!changed) return b;
            GradientBrush nb = gb switch
            {
                LinearGradientBrush lg => new LinearGradientBrush(stops, lg.StartPoint, lg.EndPoint) { MappingMode = lg.MappingMode, SpreadMethod = lg.SpreadMethod, Opacity = lg.Opacity },
                RadialGradientBrush rg => new RadialGradientBrush(stops) { Center = rg.Center, GradientOrigin = rg.GradientOrigin, RadiusX = rg.RadiusX, RadiusY = rg.RadiusY, MappingMode = rg.MappingMode, SpreadMethod = rg.SpreadMethod, Opacity = rg.Opacity },
                _ => gb
            };
            return nb;
        }
        return b;
    }

    private sealed class Entry { public Brush? Original; public Brush? Assigned; public bool Skip; }
    private static readonly ConditionalWeakTable<DependencyObject, Dictionary<DependencyProperty, Entry>> _table = new();

    private static readonly (Type type, DependencyProperty[] props)[] _targets =
    {
        (typeof(Border), new[] { Border.BackgroundProperty, Border.BorderBrushProperty }),
        (typeof(Panel), new[] { Panel.BackgroundProperty }),
        (typeof(Shape), new[] { Shape.FillProperty, Shape.StrokeProperty }),
        (typeof(TextBlock), new[] { TextBlock.ForegroundProperty, TextBlock.BackgroundProperty }),
        (typeof(Control), new[] { Control.BackgroundProperty, Control.ForegroundProperty, Control.BorderBrushProperty }),
    };

    private static void ProcessProp(DependencyObject d, DependencyProperty prop)
    {
        var map = _table.GetOrCreateValue(d);
        var cur = d.GetValue(prop) as Brush;
        if (!map.TryGetValue(prop, out var e))
        {
            e = new Entry();
            map[prop] = e;
            var vs = DependencyPropertyHelper.GetValueSource(d, prop);
            if (vs.IsExpression || vs.BaseValueSource != BaseValueSource.Local)
            {
                e.Skip = true; // driven by DynamicResource, Binding, Style, or Template
                return;
            }
            e.Original = cur;
            var nb = RemapBrush(cur);
            if (!ReferenceEquals(nb, cur)) { d.SetValue(prop, nb); e.Assigned = nb; }
            return;
        }
        if (e.Skip) return;
        if (e.Assigned != null && ReferenceEquals(cur, e.Assigned) || (e.Assigned == null && ReferenceEquals(cur, e.Original)))
        {
            var nb = RemapBrush(e.Original);
            if (!ReferenceEquals(nb, cur)) d.SetValue(prop, nb);
            e.Assigned = ReferenceEquals(nb, e.Original) ? null : nb;
        }
        else
        {
            // brush changed externally (code-behind state color) - adopt as new baseline
            e.Original = cur;
            e.Assigned = null;
        }
    }

    public static readonly DependencyProperty PreserveNeonProperty =
        DependencyProperty.RegisterAttached(
            "PreserveNeon",
            typeof(bool),
            typeof(ThemeRemap),
            new PropertyMetadata(false));

    public static void SetPreserveNeon(DependencyObject element, bool value) => element.SetValue(PreserveNeonProperty, value);
    public static bool GetPreserveNeon(DependencyObject element) => (bool)element.GetValue(PreserveNeonProperty);

    public static void RemapAll(DependencyObject root)
    {
        if (root == null) return;
        try
        {
            if (GetPreserveNeon(root)) return;
            foreach (var (type, props) in _targets)
            {
                if (type.IsInstanceOfType(root))
                    foreach (var pr in props) ProcessProp(root, pr);
            }
            int n = VisualTreeHelper.GetChildrenCount(root);
            for (int i = 0; i < n; i++) RemapAll(VisualTreeHelper.GetChild(root, i));
        }
        catch { /* never let theming break the UI */ }
    }
}
