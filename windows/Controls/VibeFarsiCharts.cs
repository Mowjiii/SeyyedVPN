using System.Globalization;
using System.Windows;
using System.Windows.Input;
using System.Windows.Media;
using WindRay.Services;
using Brush = System.Windows.Media.Brush;
using Brushes = System.Windows.Media.Brushes;
using Color = System.Windows.Media.Color;
using ColorConverter = System.Windows.Media.ColorConverter;
using FlowDirection = System.Windows.FlowDirection;
using FontFamily = System.Windows.Media.FontFamily;
using MouseEventArgs = System.Windows.Input.MouseEventArgs;
using Pen = System.Windows.Media.Pen;
using Point = System.Windows.Point;
using Size = System.Windows.Size;

namespace WindRay.Controls;

public enum VibeCartesianMode
{
    Area = 0,
    GroupedBar = 1,
    StackedBar = 2
}

internal static class VibeDrawHelpers
{
    private static FontFamily? _cachedVazirFont;

    public static FontFamily GetChartFont()
    {
        if (_cachedVazirFont != null) return _cachedVazirFont;
        try
        {
            if (System.Windows.Application.Current?.TryFindResource("VazirFont") is FontFamily ff)
            {
                _cachedVazirFont = ff;
                return ff;
            }
        }
        catch { }
        _cachedVazirFont = new FontFamily("Segoe UI");
        return _cachedVazirFont;
    }

    public static Color ParseHex(string hex) =>
        (Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(hex));

    public static SolidColorBrush BrushHex(string hex, double opacity = 1.0)
    {
        var c = ParseHex(hex);
        if (opacity < 0.999)
            c = Color.FromArgb((byte)Math.Clamp((int)Math.Round(c.A * opacity), 0, 255), c.R, c.G, c.B);
        var b = new SolidColorBrush(c);
        b.Freeze();
        return b;
    }

    public static FormattedText MakeText(
        Visual target,
        string text,
        double fontSize,
        Brush brush,
        bool bold = false,
        bool rtl = true)
    {
        double dpi = 1.0;
        try { dpi = VisualTreeHelper.GetDpi(target).PixelsPerDip; } catch { }
        var tf = new Typeface(
            GetChartFont(),
            FontStyles.Normal,
            bold ? FontWeights.Bold : FontWeights.Medium,
            FontStretches.Normal);
        return new FormattedText(
            text ?? "",
            CultureInfo.InvariantCulture,
            rtl ? FlowDirection.RightToLeft : FlowDirection.LeftToRight,
            tf,
            fontSize,
            brush,
            dpi);
    }

    public static void DrawTextAtLeft(DrawingContext dc, FormattedText ft, double leftX, double topY)
    {
        double originX = ft.FlowDirection == FlowDirection.RightToLeft ? (leftX + ft.Width) : leftX;
        dc.DrawText(ft, new Point(originX, topY));
    }

    public static void DrawTextCentered(DrawingContext dc, FormattedText ft, double centerX, double topY)
    {
        double originX = ft.FlowDirection == FlowDirection.RightToLeft
            ? (centerX + ft.Width * 0.5)
            : (centerX - ft.Width * 0.5);
        dc.DrawText(ft, new Point(originX, topY));
    }

    /// <summary>
    /// Builds a rectangle geometry with custom top/bottom/left/right corner radii (matching VibeFarsi outer-tip rx=4 bars).
    /// </summary>
    public static StreamGeometry BuildTipRoundedRect(Rect r, double tl, double tr, double br, double bl)
    {
        var g = new StreamGeometry();
        if (r.Width <= 0.2 || r.Height <= 0.2)
        {
            g.Freeze();
            return g;
        }

        double maxR = Math.Min(r.Width / 2.0, r.Height / 2.0);
        tl = Math.Min(tl, maxR);
        tr = Math.Min(tr, maxR);
        br = Math.Min(br, maxR);
        bl = Math.Min(bl, maxR);

        using (var ctx = g.Open())
        {
            ctx.BeginFigure(new Point(r.Left + tl, r.Top), isFilled: true, isClosed: true);
            ctx.LineTo(new Point(r.Right - tr, r.Top), isStroked: true, isSmoothJoin: false);
            if (tr > 0)
                ctx.ArcTo(new Point(r.Right, r.Top + tr), new Size(tr, tr), 0, false, SweepDirection.Clockwise, true, false);
            ctx.LineTo(new Point(r.Right, r.Bottom - br), true, false);
            if (br > 0)
                ctx.ArcTo(new Point(r.Right - br, r.Bottom), new Size(br, br), 0, false, SweepDirection.Clockwise, true, false);
            ctx.LineTo(new Point(r.Left + bl, r.Bottom), true, false);
            if (bl > 0)
                ctx.ArcTo(new Point(r.Left, r.Bottom - bl), new Size(bl, bl), 0, false, SweepDirection.Clockwise, true, false);
            ctx.LineTo(new Point(r.Left, r.Top + tl), true, false);
            if (tl > 0)
                ctx.ArcTo(new Point(r.Left + tl, r.Top), new Size(tl, tl), 0, false, SweepDirection.Clockwise, true, false);
        }
        g.Freeze();
        return g;
    }
}

/// <summary>
/// VibeFarsi /components/chart Sparkline widget (smooth polyline + subtle vertical fill + live endpoint pulse dot).
/// </summary>
public sealed class VibeFarsiSparkline : FrameworkElement
{
    private long[] _values = [];
    private bool _isLight;
    private string _accentHex = "#2ACC8A";

    public void SetData(long[]? values, bool isLightTheme, string accentHex = "#2ACC8A")
    {
        _values = values ?? [];
        _isLight = isLightTheme;
        _accentHex = accentHex;
        InvalidateVisual();
    }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth;
        double h = ActualHeight;
        if (w < 12 || h < 8) return;

        dc.DrawRectangle(Brushes.Transparent, null, new Rect(0, 0, w, h));
        if (_values.Length < 2) return;

        long maxV = Math.Max(1024L, _values.Max());
        double padX = 4.0;
        double padY = 4.0;
        double usableW = Math.Max(4, w - padX * 2);
        double usableH = Math.Max(4, h - padY * 2);

        var pts = new Point[_values.Length];
        for (int i = 0; i < _values.Length; i++)
        {
            double x = padX + (usableW * i / (_values.Length - 1.0));
            double ratio = Math.Clamp(_values[i] / (double)maxV, 0.0, 1.0);
            double y = padY + usableH * (1.0 - ratio);
            pts[i] = new Point(x, y);
        }

        var lineGeo = new StreamGeometry();
        var areaGeo = new StreamGeometry();
        using (var lc = lineGeo.Open())
        using (var ac = areaGeo.Open())
        {
            lc.BeginFigure(pts[0], false, false);
            ac.BeginFigure(new Point(pts[0].X, h - 1), true, true);
            ac.LineTo(pts[0], false, false);

            for (int i = 0; i < pts.Length - 1; i++)
            {
                double cx = (pts[i].X + pts[i + 1].X) * 0.5;
                var c1 = new Point(cx, pts[i].Y);
                var c2 = new Point(cx, pts[i + 1].Y);
                lc.BezierTo(c1, c2, pts[i + 1], true, true);
                ac.BezierTo(c1, c2, pts[i + 1], false, true);
            }
            ac.LineTo(new Point(pts[^1].X, h - 1), false, false);
        }
        lineGeo.Freeze();
        areaGeo.Freeze();

        var baseCol = VibeDrawHelpers.ParseHex(_accentHex);
        var grad = new LinearGradientBrush(
            Color.FromArgb((byte)(_isLight ? 52 : 68), baseCol.R, baseCol.G, baseCol.B),
            Color.FromArgb(0, baseCol.R, baseCol.G, baseCol.B),
            90.0);
        grad.Freeze();
        dc.DrawGeometry(grad, null, areaGeo);

        var pen = new Pen(VibeDrawHelpers.BrushHex(_accentHex), 2.0)
        {
            StartLineCap = PenLineCap.Round,
            EndLineCap = PenLineCap.Round,
            LineJoin = PenLineJoin.Round
        };
        pen.Freeze();
        dc.DrawGeometry(null, pen, lineGeo);

        var last = pts[^1];
        dc.DrawEllipse(VibeDrawHelpers.BrushHex(_accentHex, 0.28), null, last, 5.2, 5.2);
        dc.DrawEllipse(VibeDrawHelpers.BrushHex(_accentHex), null, last, 2.6, 2.6);
    }
}

/// <summary>
/// VibeFarsi /charts/area-chart & /charts/bar-chart interactive Cartesian chart supporting:
/// - Smooth Cubic Bézier Area Chart with vertical gradient (0.35 -> 0.02)
/// - Grouped Vertical Bar Chart (outer-tip rx=4, RTL sub-column order)
/// - Stacked Vertical Bar Chart (outer-tip rx=4)
/// - Right-side RTL value axis, dashed 3-3 gridlines, solid zero baseline, interactive crosshair & floating glass ChartTooltip.
/// </summary>
public sealed class VibeFarsiCartesianChart : FrameworkElement
{
    private List<ChartTimePoint> _points = [];
    private VibeCartesianMode _mode = VibeCartesianMode.Area;
    private bool _showDown = true;
    private bool _showUp = true;
    private bool _isLight;
    private string _lang = "fa";
    private int _hoverIndex = -1;

    // Force LeftToRight coordinate canvas internally so RTL Window FlowDirection doesn't mirror custom text drawing
    public VibeFarsiCartesianChart()
    {
        FlowDirection = FlowDirection.LeftToRight;
        ClipToBounds = true;
        Cursor = System.Windows.Input.Cursors.Cross;
    }

    public void SetPreviewHoverIndex(int idx)
    {
        _hoverIndex = idx;
        InvalidateVisual();
    }

    public void SetState(
        List<ChartTimePoint> points,
        VibeCartesianMode mode,
        bool showDownload,
        bool showUpload,
        bool isLightTheme,
        string lang)
    {
        _points = points ?? [];
        _mode = mode;
        _showDown = showDownload;
        _showUp = showUpload;
        if (!_showDown && !_showUp) _showDown = true;
        _isLight = isLightTheme;
        _lang = string.IsNullOrWhiteSpace(lang) ? "fa" : lang;
        if (_hoverIndex >= _points.Count) _hoverIndex = -1;
        InvalidateVisual();
    }

    protected override void OnMouseMove(MouseEventArgs e)
    {
        base.OnMouseMove(e);
        if (_points.Count == 0) return;
        var pos = e.GetPosition(this);
        var box = ComputePlotBox();
        if (pos.X < box.Left - 8 || pos.X > box.Right + 8)
        {
            if (_hoverIndex != -1) { _hoverIndex = -1; InvalidateVisual(); }
            return;
        }

        int n = _points.Count;
        int bestIdx = 0;
        double bestDist = double.MaxValue;
        for (int i = 0; i < n; i++)
        {
            double cx = GetCategoryCenterX(box, i, n);
            double d = Math.Abs(pos.X - cx);
            if (d < bestDist) { bestDist = d; bestIdx = i; }
        }

        if (_hoverIndex != bestIdx)
        {
            _hoverIndex = bestIdx;
            InvalidateVisual();
        }
    }

    protected override void OnMouseLeave(MouseEventArgs e)
    {
        base.OnMouseLeave(e);
        if (_hoverIndex != -1)
        {
            _hoverIndex = -1;
            InvalidateVisual();
        }
    }

    private Rect ComputePlotBox()
    {
        double w = Math.Max(120, ActualWidth);
        double h = Math.Max(120, ActualHeight);
        bool rtl = _lang == "fa";
        double axisReserve = 58.0;
        double left = rtl ? 10.0 : axisReserve;
        double right = rtl ? (w - axisReserve) : (w - 10.0);
        double top = 14.0;
        double bottom = h - 28.0;
        return new Rect(new Point(left, top), new Point(Math.Max(left + 20, right), Math.Max(top + 20, bottom)));
    }

    private double GetCategoryCenterX(Rect box, int index, int count)
    {
        if (count <= 1) return box.Left + box.Width * 0.5;
        if (_mode == VibeCartesianMode.Area)
        {
            double pad = 8.0;
            double span = Math.Max(10, box.Width - pad * 2);
            return box.Left + pad + (span * index / (count - 1.0));
        }
        else
        {
            double slot = box.Width / count;
            return box.Left + slot * (index + 0.5);
        }
    }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth;
        double h = ActualHeight;
        if (w < 60 || h < 60) return;

        bool fa = _lang == "fa";
        dc.DrawRectangle(Brushes.Transparent, null, new Rect(0, 0, w, h));

        var box = ComputePlotBox();
        var mutedBrush = VibeDrawHelpers.BrushHex(_isLight ? "#615953" : "#89898B");
        var fgBrush = VibeDrawHelpers.BrushHex(_isLight ? "#1A1512" : "#F7F7F7");
        var gridColor = _isLight ? "#221A1512" : "#1CFFFFFF";
        var zeroColor = _isLight ? "#441A1512" : "#38FFFFFF";

        var dashedGridPen = new Pen(VibeDrawHelpers.BrushHex(gridColor), 1.0)
        {
            DashStyle = new DashStyle([3.0, 3.0], 0)
        };
        dashedGridPen.Freeze();

        var zeroPen = new Pen(VibeDrawHelpers.BrushHex(zeroColor), 1.1);
        zeroPen.Freeze();

        // Compute nice ceiling max value
        long rawMax = 0;
        foreach (var p in _points)
        {
            long v = _mode == VibeCartesianMode.StackedBar
                ? ((_showDown ? p.DownloadBytes : 0) + (_showUp ? p.UploadBytes : 0))
                : Math.Max(_showDown ? p.DownloadBytes : 0, _showUp ? p.UploadBytes : 0);
            if (v > rawMax) rawMax = v;
        }
        long niceMax = ComputeNiceByteCeiling(rawMax);

        // 1. Horizontal Gridlines + Right-side (FA) or Left-side (EN) Value Axis Labels
        const int ticks = 4;
        for (int t = 0; t <= ticks; t++)
        {
            double frac = t / (double)ticks;
            double y = box.Bottom - box.Height * frac;
            dc.DrawLine(t == 0 ? zeroPen : dashedGridPen, new Point(box.Left, y), new Point(box.Right, y));

            long tickVal = (long)Math.Round(niceMax * frac);
            string tickTxt = UsageAnalyticsService.FormatBytesLocalized(tickVal, _lang, compactAxis: true);
            var ft = VibeDrawHelpers.MakeText(this, tickTxt, 10.0, mutedBrush, bold: false, rtl: fa);
            double tx = fa ? (box.Right + 8.0) : Math.Max(2.0, box.Left - ft.Width - 8.0);
            VibeDrawHelpers.DrawTextAtLeft(dc, ft, tx, y - ft.Height * 0.5);
        }

        if (_points.Count == 0) return;

        int n = _points.Count;
        var downBrush = VibeDrawHelpers.BrushHex("#FFA640"); // VibeFarsi --brand
        var upBrush = VibeDrawHelpers.BrushHex("#4895EF");   // VibeFarsi --chart-2
        var bgSurfaceColor = _isLight ? "#FBFAF7" : "#09090A";
        var bgDotFill = VibeDrawHelpers.BrushHex(bgSurfaceColor);

        // 2. Category X-Axis Labels (auto-thinned via labelStride so Persian dates never overlap)
        int stride = n <= 8 ? 1 : (n <= 16 ? 3 : 5);
        for (int i = 0; i < n; i++)
        {
            bool isEdgeOrTick = (i % stride == 0) || (i == n - 1);
            bool isHovered = i == _hoverIndex;
            if (!isEdgeOrTick && !isHovered) continue;
            if (!isHovered && i != n - 1 && (n - 1 - i) < stride / 2 + 1 && n > 8) continue;

            double cx = GetCategoryCenterX(box, i, n);
            var lblFt = VibeDrawHelpers.MakeText(this, _points[i].AxisLabel, 10.2, isHovered ? fgBrush : mutedBrush, bold: isHovered, rtl: fa);
            double lx = Math.Clamp(cx - lblFt.Width * 0.5, 2.0, Math.Max(2.0, w - lblFt.Width - 4.0));
            VibeDrawHelpers.DrawTextAtLeft(dc, lblFt, lx, box.Bottom + 6.0);
        }

        // 3. Plot Series
        if (_mode == VibeCartesianMode.Area)
        {
            if (_hoverIndex >= 0 && _hoverIndex < n)
            {
                double hx = GetCategoryCenterX(box, _hoverIndex, n);
                var crossPen = new Pen(VibeDrawHelpers.BrushHex(_isLight ? "#551A1512" : "#55F7F7F7"), 1.1)
                {
                    DashStyle = new DashStyle([2.0, 3.0], 0)
                };
                crossPen.Freeze();
                dc.DrawLine(crossPen, new Point(hx, box.Top), new Point(hx, box.Bottom));
            }

            if (_showDown)
                DrawSmoothAreaSeries(dc, box, p => p.DownloadBytes, niceMax, "#FFA640", bgDotFill);
            if (_showUp)
                DrawSmoothAreaSeries(dc, box, p => p.UploadBytes, niceMax, "#4895EF", bgDotFill);
        }
        else if (_mode == VibeCartesianMode.GroupedBar)
        {
            double slot = box.Width / n;
            int seriesCnt = (_showDown ? 1 : 0) + (_showUp ? 1 : 0);
            double groupW = Math.Min(36.0, slot * 0.68);
            double gap = seriesCnt == 2 ? Math.Min(3.0, groupW * 0.1) : 0.0;
            double barW = Math.Max(2.5, (groupW - gap) / seriesCnt);

            for (int i = 0; i < n; i++)
            {
                double cx = GetCategoryCenterX(box, i, n);
                if (i == _hoverIndex)
                {
                    dc.DrawRectangle(
                        VibeDrawHelpers.BrushHex(_isLight ? "#0C1A1512" : "#0CF7F7F7"),
                        null,
                        new Rect(cx - slot * 0.46, box.Top, slot * 0.92, box.Height));
                }

                double dim = (_hoverIndex >= 0 && _hoverIndex != i) ? 0.38 : 1.0;
                double startX = cx - groupW * 0.5;
                int subIdx = 0;

                // RTL sub-column ordering matching VibeFarsi BarChart: series 0 (Download) on right when FA
                var order = fa
                    ? new[] { ("up", _showUp, _points[i].UploadBytes, "#4895EF"), ("down", _showDown, _points[i].DownloadBytes, "#FFA640") }
                    : new[] { ("down", _showDown, _points[i].DownloadBytes, "#FFA640"), ("up", _showUp, _points[i].UploadBytes, "#4895EF") };

                foreach (var (_, active, bytes, hex) in order)
                {
                    if (!active) continue;
                    double hBar = niceMax > 0 ? Math.Clamp(bytes / (double)niceMax, 0.0, 1.0) * box.Height : 0.0;
                    if (bytes > 0 && hBar < 2.5) hBar = 2.5;
                    if (hBar > 0.5)
                    {
                        double bx = startX + subIdx * (barW + gap);
                        var rect = new Rect(bx, box.Bottom - hBar, barW, hBar);
                        var geo = VibeDrawHelpers.BuildTipRoundedRect(rect, 4.0, 4.0, 0, 0);
                        dc.DrawGeometry(VibeDrawHelpers.BrushHex(hex, dim), null, geo);
                    }
                    subIdx++;
                }
            }
        }
        else // StackedBar
        {
            double slot = box.Width / n;
            double barW = Math.Clamp(slot * 0.56, 3.5, 28.0);

            for (int i = 0; i < n; i++)
            {
                double cx = GetCategoryCenterX(box, i, n);
                if (i == _hoverIndex)
                {
                    dc.DrawRectangle(
                        VibeDrawHelpers.BrushHex(_isLight ? "#0C1A1512" : "#0CF7F7F7"),
                        null,
                        new Rect(cx - slot * 0.46, box.Top, slot * 0.92, box.Height));
                }

                double dim = (_hoverIndex >= 0 && _hoverIndex != i) ? 0.38 : 1.0;
                long dBytes = _showDown ? _points[i].DownloadBytes : 0;
                long uBytes = _showUp ? _points[i].UploadBytes : 0;
                double hDown = niceMax > 0 ? Math.Clamp(dBytes / (double)niceMax, 0.0, 1.0) * box.Height : 0.0;
                double hUp = niceMax > 0 ? Math.Clamp(uBytes / (double)niceMax, 0.0, 1.0) * box.Height : 0.0;
                double bx = cx - barW * 0.5;

                if (hDown > 0.5)
                {
                    double topRadius = hUp <= 0.5 ? 4.0 : 0.0;
                    var rDown = new Rect(bx, box.Bottom - hDown, barW, hDown);
                    dc.DrawGeometry(VibeDrawHelpers.BrushHex("#FFA640", dim), null, VibeDrawHelpers.BuildTipRoundedRect(rDown, topRadius, topRadius, 0, 0));
                }
                if (hUp > 0.5)
                {
                    var rUp = new Rect(bx, box.Bottom - hDown - hUp, barW, hUp);
                    dc.DrawGeometry(VibeDrawHelpers.BrushHex("#4895EF", dim), null, VibeDrawHelpers.BuildTipRoundedRect(rUp, 4.0, 4.0, 0, 0));
                }
            }
        }

        // 4. VibeFarsi Floating Popover ChartTooltip
        if (_hoverIndex >= 0 && _hoverIndex < n)
        {
            DrawVibeTooltip(dc, box, _points[_hoverIndex], GetCategoryCenterX(box, _hoverIndex, n), fa, fgBrush, mutedBrush);
        }
    }

    private void DrawSmoothAreaSeries(
        DrawingContext dc,
        Rect box,
        Func<ChartTimePoint, long> selector,
        long niceMax,
        string hex,
        Brush dotCenterBrush)
    {
        int n = _points.Count;
        var pts = new Point[n];
        for (int i = 0; i < n; i++)
        {
            double x = GetCategoryCenterX(box, i, n);
            double ratio = niceMax > 0 ? Math.Clamp(selector(_points[i]) / (double)niceMax, 0.0, 1.0) : 0.0;
            double y = box.Bottom - box.Height * ratio;
            pts[i] = new Point(x, y);
        }

        if (n >= 2)
        {
            var lineGeo = new StreamGeometry();
            var areaGeo = new StreamGeometry();
            using (var lc = lineGeo.Open())
            using (var ac = areaGeo.Open())
            {
                lc.BeginFigure(pts[0], false, false);
                ac.BeginFigure(new Point(pts[0].X, box.Bottom), true, true);
                ac.LineTo(pts[0], false, false);

                for (int i = 0; i < n - 1; i++)
                {
                    double cx = (pts[i].X + pts[i + 1].X) * 0.5;
                    var c1 = new Point(cx, pts[i].Y);
                    var c2 = new Point(cx, pts[i + 1].Y);
                    lc.BezierTo(c1, c2, pts[i + 1], true, true);
                    ac.BezierTo(c1, c2, pts[i + 1], false, true);
                }
                ac.LineTo(new Point(pts[^1].X, box.Bottom), false, false);
            }
            lineGeo.Freeze();
            areaGeo.Freeze();

            var col = VibeDrawHelpers.ParseHex(hex);
            var grad = new LinearGradientBrush(
                Color.FromArgb((byte)(_isLight ? 72 : 90), col.R, col.G, col.B),
                Color.FromArgb(4, col.R, col.G, col.B),
                90.0);
            grad.Freeze();
            dc.DrawGeometry(grad, null, areaGeo);

            var strokePen = new Pen(VibeDrawHelpers.BrushHex(hex), 2.1)
            {
                StartLineCap = PenLineCap.Round,
                EndLineCap = PenLineCap.Round,
                LineJoin = PenLineJoin.Round
            };
            strokePen.Freeze();
            dc.DrawGeometry(null, strokePen, lineGeo);
        }

        var ringPen = new Pen(VibeDrawHelpers.BrushHex(hex), 2.0);
        ringPen.Freeze();
        for (int i = 0; i < n; i++)
        {
            bool isHov = i == _hoverIndex;
            if (!isHov && n > 14) continue;
            double r = isHov ? 4.8 : 2.6;
            if (isHov)
                dc.DrawEllipse(VibeDrawHelpers.BrushHex(hex, 0.25), null, pts[i], 8.5, 8.5);
            dc.DrawEllipse(dotCenterBrush, ringPen, pts[i], r, r);
        }
    }

    private void DrawVibeTooltip(
        DrawingContext dc,
        Rect box,
        ChartTimePoint pt,
        double anchorX,
        bool fa,
        Brush fgBrush,
        Brush mutedBrush)
    {
        var titleFt = VibeDrawHelpers.MakeText(this, pt.TooltipTitle, 11.0, fgBrush, bold: true, rtl: fa);
        var rows = new List<(string SwatchHex, FormattedText Label, FormattedText Val)>();

        if (_showDown)
        {
            rows.Add((
                "#FFA640",
                VibeDrawHelpers.MakeText(this, fa ? "دانلود" : "Download", 10.5, mutedBrush, false, fa),
                VibeDrawHelpers.MakeText(this, UsageAnalyticsService.FormatBytesLocalized(pt.DownloadBytes, _lang), 10.5, fgBrush, true, fa)));
        }
        if (_showUp)
        {
            rows.Add((
                "#4895EF",
                VibeDrawHelpers.MakeText(this, fa ? "آپلود" : "Upload", 10.5, mutedBrush, false, fa),
                VibeDrawHelpers.MakeText(this, UsageAnalyticsService.FormatBytesLocalized(pt.UploadBytes, _lang), 10.5, fgBrush, true, fa)));
        }

        long sumBytes = (_showDown ? pt.DownloadBytes : 0) + (_showUp ? pt.UploadBytes : 0);
        var sumLbl = VibeDrawHelpers.MakeText(this, fa ? "جمع کل:" : "Total:", 10.2, mutedBrush, false, fa);
        var sumVal = VibeDrawHelpers.MakeText(this, UsageAnalyticsService.FormatBytesLocalized(sumBytes, _lang), 10.5, fgBrush, true, fa);

        double maxRowW = rows.Count > 0 ? rows.Max(r => 14.0 + r.Label.Width + 18.0 + r.Val.Width) : 120.0;
        double sumW = sumLbl.Width + 18.0 + sumVal.Width;
        double cardW = Math.Max(148.0, Math.Max(titleFt.Width, Math.Max(maxRowW, sumW)) + 24.0);
        double cardH = 16.0 + titleFt.Height + 6.0 + rows.Count * 19.0 + (rows.Count > 1 ? 24.0 : 4.0);

        // VibeFarsi RTL tooltip placement: left of point, auto-flipping right near left edge
        double tx = anchorX - cardW - 14.0;
        if (tx < box.Left + 4.0)
            tx = Math.Min(box.Right - cardW - 4.0, anchorX + 14.0);
        double ty = box.Top + 6.0;

        var cardRect = new Rect(tx, ty, cardW, cardH);
        var popBg = VibeDrawHelpers.BrushHex(_isLight ? "#F6FFFFFF" : "#F20D0D0E");
        var popBorder = new Pen(VibeDrawHelpers.BrushHex(_isLight ? "#281A1512" : "#26FFFFFF"), 1.0);
        popBorder.Freeze();

        // Soft drop shadow layer
        dc.DrawRoundedRectangle(VibeDrawHelpers.BrushHex("#38000000"), null, new Rect(tx + 1, ty + 3, cardW, cardH), 8.0, 8.0);
        dc.DrawRoundedRectangle(popBg, popBorder, cardRect, 8.0, 8.0);

        double cy = ty + 8.0;
        double headerX = fa ? (tx + cardW - 12.0 - titleFt.Width) : (tx + 12.0);
        VibeDrawHelpers.DrawTextAtLeft(dc, titleFt, headerX, cy);
        cy += titleFt.Height + 6.0;

        foreach (var (hex, lbl, val) in rows)
        {
            if (fa)
            {
                double swX = tx + cardW - 12.0 - 8.0;
                dc.DrawRoundedRectangle(VibeDrawHelpers.BrushHex(hex), null, new Rect(swX, cy + 4.0, 8.0, 8.0), 2.0, 2.0);
                VibeDrawHelpers.DrawTextAtLeft(dc, lbl, swX - 6.0 - lbl.Width, cy);
                VibeDrawHelpers.DrawTextAtLeft(dc, val, tx + 12.0, cy);
            }
            else
            {
                dc.DrawRoundedRectangle(VibeDrawHelpers.BrushHex(hex), null, new Rect(tx + 12.0, cy + 4.0, 8.0, 8.0), 2.0, 2.0);
                VibeDrawHelpers.DrawTextAtLeft(dc, lbl, tx + 26.0, cy);
                VibeDrawHelpers.DrawTextAtLeft(dc, val, tx + cardW - 12.0 - val.Width, cy);
            }
            cy += 19.0;
        }

        if (rows.Count > 1)
        {
            cy += 3.0;
            var sepPen = new Pen(VibeDrawHelpers.BrushHex(_isLight ? "#1E1A1512" : "#1EFFFFFF"), 1.0);
            sepPen.Freeze();
            dc.DrawLine(sepPen, new Point(tx + 10.0, cy), new Point(tx + cardW - 10.0, cy));
            cy += 5.0;
            if (fa)
            {
                VibeDrawHelpers.DrawTextAtLeft(dc, sumLbl, tx + cardW - 12.0 - sumLbl.Width, cy);
                VibeDrawHelpers.DrawTextAtLeft(dc, sumVal, tx + 12.0, cy);
            }
            else
            {
                VibeDrawHelpers.DrawTextAtLeft(dc, sumLbl, tx + 12.0, cy);
                VibeDrawHelpers.DrawTextAtLeft(dc, sumVal, tx + cardW - 12.0 - sumVal.Width, cy);
            }
        }
    }

    private static long ComputeNiceByteCeiling(long rawMax)
    {
        const long MB = 1024L * 1024L;
        const long GB = 1024L * MB;
        if (rawMax <= 10 * MB) return 10 * MB;

        double unit = rawMax >= GB ? GB : MB;
        double scaled = rawMax / unit;
        double exp = Math.Pow(10, Math.Floor(Math.Log10(scaled)));
        double frac = scaled / exp;
        double nice = frac <= 1.2 ? 1.2 : (frac <= 2.0 ? 2.0 : (frac <= 4.0 ? 4.0 : (frac <= 6.0 ? 6.0 : (frac <= 8.0 ? 8.0 : 10.0))));
        return (long)Math.Ceiling(nice * exp * unit);
    }
}

/// <summary>
/// VibeFarsi /charts/pie-chart Interactive Donut Chart (inner = r * 0.62, slide-out active slice, dynamic center summary).
/// </summary>
public sealed class VibeFarsiDonutChart : FrameworkElement
{
    private sealed record DonutSlice(string Key, string Name, long Bytes, double SharePct, string ColorHex, double StartDeg, double SweepDeg);

    private List<DonutSlice> _slices = [];
    private long _grandTotalBytes;
    private bool _isLight;
    private string _lang = "fa";
    private string? _hoveredKey;

    public event Action<string?>? HoveredLinkChanged;

    public VibeFarsiDonutChart()
    {
        FlowDirection = FlowDirection.LeftToRight;
        Cursor = System.Windows.Input.Cursors.Hand;
    }

    public void SetExternalHighlight(string? linkKey)
    {
        if (!string.Equals(_hoveredKey, linkKey, StringComparison.Ordinal))
        {
            _hoveredKey = linkKey;
            InvalidateVisual();
        }
    }

    public void SetData(IReadOnlyList<RankedLinkUsageItem> items, bool isLightTheme, string lang)
    {
        _isLight = isLightTheme;
        _lang = string.IsNullOrWhiteSpace(lang) ? "fa" : lang;
        bool fa = _lang == "fa";

        _slices.Clear();
        var nonZero = (items ?? []).Where(x => x.TotalBytes > 0).ToList();
        _grandTotalBytes = nonZero.Sum(x => x.TotalBytes);

        if (_grandTotalBytes > 0)
        {
            var top = nonZero.Take(6).ToList();
            long otherBytes = nonZero.Skip(6).Sum(x => x.TotalBytes);

            double curDeg = -90.0; // 12 o'clock clockwise
            foreach (var it in top)
            {
                double sweep = Math.Max(2.0, (it.TotalBytes / (double)_grandTotalBytes) * 360.0);
                if (curDeg + sweep > 270.0) sweep = Math.Max(0.5, 270.0 - curDeg);
                _slices.Add(new DonutSlice(it.LinkKey, it.Name, it.TotalBytes, it.SharePercent, it.ColorHex, curDeg, sweep));
                curDeg += sweep;
            }
            if (otherBytes > 0 && curDeg < 269.5)
            {
                double sweep = 270.0 - curDeg;
                double pct = otherBytes * 100.0 / _grandTotalBytes;
                _slices.Add(new DonutSlice("__other__", fa ? "سایر لینک‌ها" : "Other Links", otherBytes, pct, "#7C828D", curDeg, sweep));
            }
        }

        InvalidateVisual();
    }

    protected override void OnMouseMove(MouseEventArgs e)
    {
        base.OnMouseMove(e);
        if (_slices.Count == 0) return;

        var pos = e.GetPosition(this);
        double cx = ActualWidth * 0.5;
        double cy = ActualHeight * 0.5;
        double outerR = Math.Max(30, Math.Min(ActualWidth, ActualHeight) * 0.5 - 10.0);
        double innerR = outerR * 0.62;

        double dx = pos.X - cx;
        double dy = pos.Y - cy;
        double dist = Math.Sqrt(dx * dx + dy * dy);
        string? hit = null;

        if (dist >= innerR * 0.85 && dist <= outerR + 10.0)
        {
            double deg = Math.Atan2(dy, dx) * 180.0 / Math.PI;
            if (deg < -90.0) deg += 360.0;
            foreach (var s in _slices)
            {
                if (deg >= s.StartDeg && deg <= s.StartDeg + s.SweepDeg)
                {
                    hit = s.Key;
                    break;
                }
            }
        }

        if (!string.Equals(_hoveredKey, hit, StringComparison.Ordinal))
        {
            _hoveredKey = hit;
            HoveredLinkChanged?.Invoke(_hoveredKey);
            InvalidateVisual();
        }
    }

    protected override void OnMouseLeave(MouseEventArgs e)
    {
        base.OnMouseLeave(e);
        if (_hoveredKey != null)
        {
            _hoveredKey = null;
            HoveredLinkChanged?.Invoke(null);
            InvalidateVisual();
        }
    }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth;
        double h = ActualHeight;
        if (w < 60 || h < 60) return;

        bool fa = _lang == "fa";
        dc.DrawRectangle(Brushes.Transparent, null, new Rect(0, 0, w, h));

        double cx = w * 0.5;
        double cy = h * 0.5;
        double outerR = Math.Max(30, Math.Min(w, h) * 0.5 - 10.0);
        double innerR = outerR * 0.62;
        var center = new Point(cx, cy);

        var fgBrush = VibeDrawHelpers.BrushHex(_isLight ? "#1A1512" : "#F7F7F7");
        var mutedBrush = VibeDrawHelpers.BrushHex(_isLight ? "#615953" : "#89898B");

        if (_slices.Count == 0 || _grandTotalBytes <= 0)
        {
            double midR = (outerR + innerR) * 0.5;
            var emptyPen = new Pen(VibeDrawHelpers.BrushHex(_isLight ? "#181A1512" : "#18FFFFFF"), outerR - innerR);
            emptyPen.Freeze();
            dc.DrawEllipse(null, emptyPen, center, midR, midR);

            var zeroFt = VibeDrawHelpers.MakeText(this, fa ? "۰٪" : "0%", 16.0, fgBrush, true, fa);
            var subFt = VibeDrawHelpers.MakeText(this, fa ? "بدون مصرف" : "No Data", 10.2, mutedBrush, false, fa);
            VibeDrawHelpers.DrawTextCentered(dc, zeroFt, cx, cy - zeroFt.Height + 2);
            VibeDrawHelpers.DrawTextCentered(dc, subFt, cx, cy + 3);
            return;
        }

        var gapPen = new Pen(VibeDrawHelpers.BrushHex(_isLight ? "#FBFAF7" : "#0B0E17"), _slices.Count > 1 ? 1.8 : 0.0);
        gapPen.Freeze();

        DonutSlice? activeSlice = null;
        foreach (var s in _slices)
        {
            bool isHov = string.Equals(s.Key, _hoveredKey, StringComparison.Ordinal);
            if (isHov) activeSlice = s;
            double dim = (_hoveredKey != null && !isHov) ? 0.38 : 1.0;

            double offset = isHov && _slices.Count > 1 ? 5.5 : 0.0;
            double midRad = (s.StartDeg + s.SweepDeg * 0.5) * Math.PI / 180.0;
            var sc = new Point(cx + Math.Cos(midRad) * offset, cy + Math.Sin(midRad) * offset);

            var geo = BuildDonutArcGeometry(sc, innerR, outerR, s.StartDeg, s.SweepDeg);
            dc.DrawGeometry(VibeDrawHelpers.BrushHex(s.ColorHex, dim), _slices.Count > 1 ? gapPen : null, geo);
        }

        // Center VibeFarsi Summary (active slice % + link name + bytes, or resting grand total)
        if (activeSlice != null)
        {
            string pctTxt = UsageAnalyticsService.FormatPercentLocalized(activeSlice.SharePct, _lang);
            string byteTxt = UsageAnalyticsService.FormatBytesLocalized(activeSlice.Bytes, _lang, compactAxis: true);
            var mainFt = VibeDrawHelpers.MakeText(this, pctTxt, 16.5, VibeDrawHelpers.BrushHex(activeSlice.ColorHex), true, fa);
            var nameFt = VibeDrawHelpers.MakeText(this, activeSlice.Name, 10.8, fgBrush, true, fa);
            var subFt = VibeDrawHelpers.MakeText(this, byteTxt, 9.8, mutedBrush, false, fa);

            double totalH = mainFt.Height + nameFt.Height + subFt.Height - 2;
            double y0 = cy - totalH * 0.5;
            VibeDrawHelpers.DrawTextCentered(dc, mainFt, cx, y0);
            VibeDrawHelpers.DrawTextCentered(dc, nameFt, cx, y0 + mainFt.Height - 1);
            VibeDrawHelpers.DrawTextCentered(dc, subFt, cx, y0 + mainFt.Height + nameFt.Height - 2);
        }
        else
        {
            string totTxt = UsageAnalyticsService.FormatBytesLocalized(_grandTotalBytes, _lang, compactAxis: true);
            string subTxt = fa ? "کل مصرف لینک‌ها" : "Total Traffic";
            var mainFt = VibeDrawHelpers.MakeText(this, totTxt, 14.2, fgBrush, true, fa);
            var subFt = VibeDrawHelpers.MakeText(this, subTxt, 10.0, mutedBrush, false, fa);

            double y0 = cy - (mainFt.Height + subFt.Height) * 0.5;
            VibeDrawHelpers.DrawTextCentered(dc, mainFt, cx, y0);
            VibeDrawHelpers.DrawTextCentered(dc, subFt, cx, y0 + mainFt.Height + 1);
        }
    }

    private static Geometry BuildDonutArcGeometry(Point c, double rIn, double rOut, double startDeg, double sweepDeg)
    {
        if (sweepDeg >= 359.6)
        {
            return new CombinedGeometry(
                GeometryCombineMode.Exclude,
                new EllipseGeometry(c, rOut, rOut),
                new EllipseGeometry(c, rIn, rIn));
        }

        double a0 = startDeg * Math.PI / 180.0;
        double a1 = (startDeg + sweepDeg) * Math.PI / 180.0;
        bool large = sweepDeg > 180.0;

        var pOut0 = new Point(c.X + Math.Cos(a0) * rOut, c.Y + Math.Sin(a0) * rOut);
        var pOut1 = new Point(c.X + Math.Cos(a1) * rOut, c.Y + Math.Sin(a1) * rOut);
        var pIn1 = new Point(c.X + Math.Cos(a1) * rIn, c.Y + Math.Sin(a1) * rIn);
        var pIn0 = new Point(c.X + Math.Cos(a0) * rIn, c.Y + Math.Sin(a0) * rIn);

        var g = new StreamGeometry();
        using (var ctx = g.Open())
        {
            ctx.BeginFigure(pOut0, true, true);
            ctx.ArcTo(pOut1, new Size(rOut, rOut), 0, large, SweepDirection.Clockwise, true, false);
            ctx.LineTo(pIn1, true, false);
            ctx.ArcTo(pIn0, new Size(rIn, rIn), 0, large, SweepDirection.Counterclockwise, true, false);
        }
        g.Freeze();
        return g;
    }
}

/// <summary>
/// VibeFarsi /charts/radial-chart Open 270-degree Radial Quota Gauge with rounded endcaps and threshold colors.
/// </summary>
public sealed class VibeFarsiRadialGauge : FrameworkElement
{
    private double _percent;
    private string _centerTitle = "";
    private string _centerSubtitle = "";
    private bool _isLight;
    private string _lang = "fa";

    public VibeFarsiRadialGauge()
    {
        FlowDirection = FlowDirection.LeftToRight;
    }

    public void SetQuota(double usedPercent, string centerTitle, string centerSubtitle, bool isLightTheme, string lang)
    {
        _percent = Math.Clamp(usedPercent, 0.0, 100.0);
        _centerTitle = centerTitle ?? "";
        _centerSubtitle = centerSubtitle ?? "";
        _isLight = isLightTheme;
        _lang = string.IsNullOrWhiteSpace(lang) ? "fa" : lang;
        InvalidateVisual();
    }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth;
        double h = ActualHeight;
        if (w < 60 || h < 60) return;

        bool fa = _lang == "fa";
        double cx = w * 0.5;
        double cy = h * 0.52;
        double thick = 11.5;
        double r = Math.Max(26, Math.Min(w, h) * 0.5 - thick);

        string arcHex = _percent >= 88.0 ? "#F14D4C" : (_percent >= 70.0 ? "#FFA640" : "#2ACC8A");
        var trackPen = new Pen(VibeDrawHelpers.BrushHex(_isLight ? "#181A1512" : "#18FFFFFF"), thick)
        {
            StartLineCap = PenLineCap.Round,
            EndLineCap = PenLineCap.Round
        };
        trackPen.Freeze();
        dc.DrawGeometry(null, trackPen, BuildOpenArc(new Point(cx, cy), r, 135.0, 270.0));

        double activeSweep = 270.0 * (_percent / 100.0);
        if (activeSweep > 1.0)
        {
            var valPen = new Pen(VibeDrawHelpers.BrushHex(arcHex), thick)
            {
                StartLineCap = PenLineCap.Round,
                EndLineCap = PenLineCap.Round
            };
            valPen.Freeze();
            dc.DrawGeometry(null, valPen, BuildOpenArc(new Point(cx, cy), r, 135.0, activeSweep));
        }

        var fgBrush = VibeDrawHelpers.BrushHex(_isLight ? "#1A1512" : "#F7F7F7");
        var mutedBrush = VibeDrawHelpers.BrushHex(_isLight ? "#615953" : "#89898B");
        var mainFt = VibeDrawHelpers.MakeText(this, _centerTitle, 15.5, VibeDrawHelpers.BrushHex(arcHex), true, fa);
        var subFt = VibeDrawHelpers.MakeText(this, _centerSubtitle, 9.8, mutedBrush, false, fa);

        double y0 = cy - (mainFt.Height + subFt.Height) * 0.5;
        VibeDrawHelpers.DrawTextCentered(dc, mainFt, cx, y0);
        VibeDrawHelpers.DrawTextCentered(dc, subFt, cx, y0 + mainFt.Height + 1);
    }

    private static StreamGeometry BuildOpenArc(Point c, double r, double startDeg, double sweepDeg)
    {
        double a0 = startDeg * Math.PI / 180.0;
        double a1 = (startDeg + sweepDeg) * Math.PI / 180.0;
        var p0 = new Point(c.X + Math.Cos(a0) * r, c.Y + Math.Sin(a0) * r);
        var p1 = new Point(c.X + Math.Cos(a1) * r, c.Y + Math.Sin(a1) * r);
        var g = new StreamGeometry();
        using (var ctx = g.Open())
        {
            ctx.BeginFigure(p0, false, false);
            ctx.ArcTo(p1, new Size(r, r), 0, sweepDeg > 180.0, SweepDirection.Clockwise, true, false);
        }
        g.Freeze();
        return g;
    }
}

/// <summary>
/// VibeFarsi /charts/bar-chart Horizontal Ranking Bar (outer-tip rx=4, proportional fill + upload sub-segment + hover dim).
/// </summary>
public sealed class VibeFarsiHorizontalBar : FrameworkElement
{
    public static readonly DependencyProperty FillRatioProperty =
        DependencyProperty.Register(nameof(FillRatio), typeof(double), typeof(VibeFarsiHorizontalBar),
            new FrameworkPropertyMetadata(0.0, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty DownShareProperty =
        DependencyProperty.Register(nameof(DownShare), typeof(double), typeof(VibeFarsiHorizontalBar),
            new FrameworkPropertyMetadata(0.85, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty BarColorHexProperty =
        DependencyProperty.Register(nameof(BarColorHex), typeof(string), typeof(VibeFarsiHorizontalBar),
            new FrameworkPropertyMetadata("#FFA640", FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty IsDimmedProperty =
        DependencyProperty.Register(nameof(IsDimmed), typeof(bool), typeof(VibeFarsiHorizontalBar),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty IsLightModeProperty =
        DependencyProperty.Register(nameof(IsLightMode), typeof(bool), typeof(VibeFarsiHorizontalBar),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

    public double FillRatio { get => (double)GetValue(FillRatioProperty); set => SetValue(FillRatioProperty, value); }
    public double DownShare { get => (double)GetValue(DownShareProperty); set => SetValue(DownShareProperty, value); }
    public string BarColorHex { get => (string)GetValue(BarColorHexProperty); set => SetValue(BarColorHexProperty, value); }
    public bool IsDimmed { get => (bool)GetValue(IsDimmedProperty); set => SetValue(IsDimmedProperty, value); }
    public bool IsLightMode { get => (bool)GetValue(IsLightModeProperty); set => SetValue(IsLightModeProperty, value); }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth;
        double h = ActualHeight;
        if (w < 10 || h < 4) return;

        var trackBrush = VibeDrawHelpers.BrushHex(IsLightMode ? "#141A1512" : "#16FFFFFF");
        dc.DrawRoundedRectangle(trackBrush, null, new Rect(0, 0, w, h), 4.0, 4.0);

        double ratio = Math.Clamp(FillRatio, 0.0, 1.0);
        if (ratio <= 0.005) return;

        double fillW = Math.Max(6.0, w * ratio);
        double op = IsDimmed ? 0.35 : 1.0;
        string hex = string.IsNullOrWhiteSpace(BarColorHex) ? "#FFA640" : BarColorHex;

        // Outer tip rx=4 (matching VibeFarsi horizontal bar growing from start edge toward end edge)
        var fullGeo = VibeDrawHelpers.BuildTipRoundedRect(new Rect(0, 0, fillW, h), 2.0, 4.0, 4.0, 2.0);
        dc.DrawGeometry(VibeDrawHelpers.BrushHex(hex, op * 0.48), null, fullGeo);

        double dRatio = Math.Clamp(DownShare, 0.05, 1.0);
        double downW = Math.Max(4.0, fillW * dRatio);
        double tipR = dRatio >= 0.96 ? 4.0 : 1.5;
        var downGeo = VibeDrawHelpers.BuildTipRoundedRect(new Rect(0, 0, downW, h), 2.0, tipR, tipR, 2.0);
        dc.DrawGeometry(VibeDrawHelpers.BrushHex(hex, op), null, downGeo);
    }
}

public sealed class UsageLinkRowViewModel : System.ComponentModel.INotifyPropertyChanged
{
    private bool _isDimmed;
    private bool _isHighlighted;

    public string LinkKey { get; init; } = "";
    public string RankBadge { get; init; } = "#1";
    public string Name { get; init; } = "";
    public string CountryCode { get; init; } = "GL";
    public string TotalText { get; init; } = "";
    public string ShareText { get; init; } = "";
    public string DetailLine1 { get; init; } = "";
    public string DetailLine2 { get; init; } = "";
    public string ColorHex { get; init; } = "#FFA640";
    public double FillRatio { get; init; }
    public double DownShare { get; init; }
    public bool IsLightMode { get; init; }
    public Brush AccentBrush => VibeDrawHelpers.BrushHex(ColorHex);
    public Brush RankBgBrush => VibeDrawHelpers.BrushHex(ColorHex, 0.16);

    public bool IsDimmed
    {
        get => _isDimmed;
        set
        {
            if (_isDimmed != value)
            {
                _isDimmed = value;
                OnPropertyChanged(nameof(IsDimmed));
                OnPropertyChanged(nameof(RowOpacity));
            }
        }
    }

    public bool IsHighlighted
    {
        get => _isHighlighted;
        set
        {
            if (_isHighlighted != value)
            {
                _isHighlighted = value;
                OnPropertyChanged(nameof(IsHighlighted));
                OnPropertyChanged(nameof(CardBorderBrush));
            }
        }
    }

    public double RowOpacity => _isDimmed ? 0.55 : 1.0;

    public Brush CardBorderBrush => _isHighlighted
        ? VibeDrawHelpers.BrushHex(ColorHex, 0.85)
        : VibeDrawHelpers.BrushHex(IsLightMode ? "#221A1512" : "#1CFFFFFF");

    public event System.ComponentModel.PropertyChangedEventHandler? PropertyChanged;
    private void OnPropertyChanged(string name) =>
        PropertyChanged?.Invoke(this, new System.ComponentModel.PropertyChangedEventArgs(name));
}

