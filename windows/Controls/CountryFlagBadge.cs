using System.Collections.Concurrent;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using Color = System.Windows.Media.Color;
using ColorConverter = System.Windows.Media.ColorConverter;
using Pen = System.Windows.Media.Pen;
using Point = System.Windows.Point;

namespace WindRay.Controls;

/// <summary>
/// Renders authentic official 3:2 country flag PNGs uncropped inside a glossy rounded badge (or circle if explicitly requested).
/// </summary>
public class CountryFlagBadge : FrameworkElement
{
    private static readonly ConcurrentDictionary<string, BitmapImage?> FlagCache = new(StringComparer.OrdinalIgnoreCase);

    public static readonly DependencyProperty CountryCodeProperty =
        DependencyProperty.Register(
            nameof(CountryCode),
            typeof(string),
            typeof(CountryFlagBadge),
            new FrameworkPropertyMetadata("GL", FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty IsCircularProperty =
        DependencyProperty.Register(
            nameof(IsCircular),
            typeof(bool),
            typeof(CountryFlagBadge),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty TrafficMultiplierProperty =
        DependencyProperty.Register(
            nameof(TrafficMultiplier),
            typeof(double),
            typeof(CountryFlagBadge),
            new FrameworkPropertyMetadata(1.0, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty CornerRadiusProperty =
        DependencyProperty.Register(
            nameof(CornerRadius),
            typeof(double),
            typeof(CountryFlagBadge),
            new FrameworkPropertyMetadata(-1.0, FrameworkPropertyMetadataOptions.AffectsRender));

    public string CountryCode
    {
        get => (string)GetValue(CountryCodeProperty);
        set => SetValue(CountryCodeProperty, value);
    }

    public bool IsCircular
    {
        get => (bool)GetValue(IsCircularProperty);
        set => SetValue(IsCircularProperty, value);
    }

    public double TrafficMultiplier
    {
        get => (double)GetValue(TrafficMultiplierProperty);
        set => SetValue(TrafficMultiplierProperty, value);
    }

    public double CornerRadius
    {
        get => (double)GetValue(CornerRadiusProperty);
        set => SetValue(CornerRadiusProperty, value);
    }

    public CountryFlagBadge()
    {
        Width = 44;
        Height = 30;
        IsHitTestVisible = false;
        FlowDirection = System.Windows.FlowDirection.LeftToRight;
        RenderOptions.SetBitmapScalingMode(this, BitmapScalingMode.HighQuality);
    }

    private static BitmapImage? TryGetFlagBitmap(string code)
    {
        if (string.IsNullOrWhiteSpace(code) || code.Equals("GL", StringComparison.OrdinalIgnoreCase))
            return null;

        string lower = code.Trim().ToLowerInvariant();
        if (lower == "uk") lower = "gb";

        return FlagCache.GetOrAdd(lower, key =>
        {
            try
            {
                var uri = new Uri($"pack://application:,,,/Assets/Flags/{key}.png", UriKind.Absolute);
                var bmp = new BitmapImage();
                bmp.BeginInit();
                bmp.UriSource = uri;
                bmp.CacheOption = BitmapCacheOption.OnLoad;
                bmp.EndInit();
                bmp.Freeze();
                return bmp;
            }
            catch
            {
                return null;
            }
        });
    }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth > 0 ? ActualWidth : Width;
        double h = ActualHeight > 0 ? ActualHeight : Height;
        if (w <= 0 || h <= 0) return;

        var rect = new Rect(0.6, 0.6, Math.Max(1, w - 1.2), Math.Max(1, h - 1.2));
        var center = new Point(w / 2.0, h / 2.0);
        double rx = rect.Width / 2.0;
        double ry = rect.Height / 2.0;
        bool customCorner = CornerRadius >= 0.0;
        double corner = customCorner ? CornerRadius : Math.Min(6.5, Math.Min(w, h) * 0.22);

        Geometry clipGeo = IsCircular
            ? new EllipseGeometry(center, rx, ry)
            : new RectangleGeometry(rect, corner, corner);

        string code = (CountryCode ?? "GL").Trim().ToUpperInvariant();
        var flagBmp = TryGetFlagBitmap(code);

        dc.PushClip(clipGeo);

        if (flagBmp != null && flagBmp.PixelWidth > 0 && flagBmp.PixelHeight > 0)
        {
            bool isSquareTile = customCorner && !IsCircular && Math.Abs(w - h) <= 3.0;
            if (!IsCircular && !isSquareTile)
            {
                // Draw full 3:2 flag uncropped so stars, emblems, and crescents are 100% visible
                dc.DrawImage(flagBmp, rect);
            }
            else
            {
                double scale = Math.Max(rect.Width / flagBmp.PixelWidth, rect.Height / flagBmp.PixelHeight);
                double dw = flagBmp.PixelWidth * scale;
                double dh = flagBmp.PixelHeight * scale;
                double xAnchor = (isSquareTile && code is "US" or "ES" or "AE" or "CZ" or "GR" or "AU" or "PT") ? 0.20 : 0.5;
                double dx = rect.X + (rect.Width - dw) * xAnchor;
                double dy = rect.Y + (rect.Height - dh) / 2.0;
                dc.DrawImage(flagBmp, new Rect(dx, dy, dw, dh));
            }

            // Subtle top specular glass sheen (cc_ui_lab tactile surface finish)
            var sheen = new LinearGradientBrush(
                Color.FromArgb((byte)(customCorner ? 24 : 36), 255, 255, 255),
                Color.FromArgb(0, 255, 255, 255),
                new Point(0, 0),
                new Point(0, 0.55));
            dc.DrawRectangle(sheen, null, rect);
        }
        else if (customCorner)
        {
            var grad = new LinearGradientBrush(
                (Color)ColorConverter.ConvertFromString("#1E293B"),
                (Color)ColorConverter.ConvertFromString("#0F172A"),
                45);
            dc.DrawRectangle(grad, null, rect);

            double gr = Math.Min(w, h) * 0.34;
            var accentPen = new Pen(new SolidColorBrush((Color)ColorConverter.ConvertFromString("#34D399")), 1.3);
            dc.DrawEllipse(null, accentPen, center, gr, gr);
            dc.DrawEllipse(null, accentPen, center, gr * 0.48, gr);
            dc.DrawLine(accentPen, new Point(center.X - gr, center.Y), new Point(center.X + gr, center.Y));
        }
        else
        {
            var grad = new LinearGradientBrush(
                (Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#1E243B")),
                (Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#0F1322")),
                45);
            dc.DrawRectangle(grad, null, rect);

            double gr = Math.Min(w, h) * 0.34;
            var accentPen = new Pen(new SolidColorBrush((Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map("#7C93FF"))), 1.3);
            dc.DrawEllipse(null, accentPen, center, gr, gr);
            dc.DrawEllipse(null, accentPen, center, gr * 0.48, gr);
            dc.DrawLine(accentPen, new Point(center.X - gr, center.Y), new Point(center.X + gr, center.Y));
        }

        dc.Pop();

        var borderPen = new Pen(new SolidColorBrush(Color.FromArgb((byte)(customCorner ? 36 : 78), 255, 255, 255)), 1.0);
        if (IsCircular)
            dc.DrawEllipse(null, borderPen, center, rx, ry);
        else
            dc.DrawRoundedRectangle(null, borderPen, rect, corner, corner);
    }
}
