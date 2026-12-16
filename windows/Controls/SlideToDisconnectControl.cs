using System.Globalization;
using System.Windows;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using Brush = System.Windows.Media.Brush;
using Color = System.Windows.Media.Color;
using ColorConverter = System.Windows.Media.ColorConverter;
using Cursors = System.Windows.Input.Cursors;
using FontFamily = System.Windows.Media.FontFamily;
using MouseEventArgs = System.Windows.Input.MouseEventArgs;
using Pen = System.Windows.Media.Pen;
using Point = System.Windows.Point;

namespace WindRay.Controls;

/// <summary>
/// cc_ui_lab (.fx-slide-to-unlock) bidirectional animated Slide-to-Disconnect track with spring snap-back physics.
/// Supports smooth dragging either left-to-right OR right-to-left.
/// </summary>
public class SlideToDisconnectControl : FrameworkElement
{
    public static readonly DependencyProperty LabelTextProperty =
        DependencyProperty.Register(
            nameof(LabelText),
            typeof(string),
            typeof(SlideToDisconnectControl),
            new FrameworkPropertyMetadata("برای قطع اتصال بکشید", FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty IsLightModeProperty =
        DependencyProperty.Register(
            nameof(IsLightMode),
            typeof(bool),
            typeof(SlideToDisconnectControl),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

    public string LabelText
    {
        get => (string)GetValue(LabelTextProperty);
        set => SetValue(LabelTextProperty, value);
    }

    public bool IsLightMode
    {
        get => (bool)GetValue(IsLightModeProperty);
        set => SetValue(IsLightModeProperty, value);
    }

    public event EventHandler? SlideCompleted;

    private bool _isDragging;
    private bool _dragFromRight;
    private double _dragStartX;
    private double _progress; // 0.0 .. 1.0
    private double _velocity;
    private bool _latched;
    private double _shimmerPhase;
    private readonly DispatcherTimer _animTimer;

    private static readonly Typeface UiBold = new(new FontFamily("Segoe UI, Tahoma"), FontStyles.Normal, FontWeights.SemiBold, FontStretches.Normal);

    public SlideToDisconnectControl()
    {
        Height = 46;
        MinWidth = 180;
        Cursor = Cursors.Hand;
        FlowDirection = System.Windows.FlowDirection.LeftToRight;

        _animTimer = new DispatcherTimer(DispatcherPriority.Render)
        {
            Interval = TimeSpan.FromMilliseconds(16)
        };
        _animTimer.Tick += OnAnimTick;
        Loaded += (_, _) => { ResetState(); _animTimer.Start(); };
        Unloaded += (_, _) => _animTimer.Stop();
        IsVisibleChanged += (_, _) =>
        {
            if (IsVisible) { ResetState(); _animTimer.Start(); }
            else _animTimer.Stop();
        };
    }

    public void ResetState()
    {
        _isDragging = false;
        _dragFromRight = false;
        _latched = false;
        _progress = 0;
        _velocity = 0;
        InvalidateVisual();
    }

    private void OnAnimTick(object? sender, EventArgs e)
    {
        _shimmerPhase = (_shimmerPhase + 0.035) % 1.0;

        if (!_isDragging)
        {
            double target = _latched ? 1.0 : 0.0;
            if (Math.Abs(target - _progress) > 0.002 || Math.Abs(_velocity) > 0.002)
            {
                double force = (target - _progress) * 0.22;
                _velocity = (_velocity + force) * 0.72;
                _progress += _velocity;
                if (_progress < 0 && !_latched)
                {
                    _progress = Math.Max(-0.04, _progress);
                }
                if (_progress > 1.0) _progress = 1.0;
            }
            else
            {
                _progress = target;
                _velocity = 0;
            }
        }

        InvalidateVisual();
    }

    protected override void OnMouseLeftButtonDown(MouseButtonEventArgs e)
    {
        base.OnMouseLeftButtonDown(e);
        if (_latched) return;

        double w = ActualWidth > 0 ? ActualWidth : 280;
        Point pt = e.GetPosition(this);
        _isDragging = true;
        _dragStartX = pt.X;
        // If grabbed on the right third, allow dragging right-to-left; otherwise left-to-right
        _dragFromRight = pt.X > w * 0.65;
        _velocity = 0;
        CaptureMouse();
        e.Handled = true;
        InvalidateVisual();
    }

    protected override void OnMouseMove(MouseEventArgs e)
    {
        base.OnMouseMove(e);
        if (!_isDragging || _latched) return;

        double w = ActualWidth > 0 ? ActualWidth : 280;
        double pad = 4.0;
        double thumbSize = Math.Max(30, (ActualHeight > 0 ? ActualHeight : Height) - pad * 2);
        double maxTravel = Math.Max(40, w - thumbSize - pad * 2);

        Point pt = e.GetPosition(this);
        double dx = pt.X - _dragStartX;

        if (!_dragFromRight && dx < -16 && _dragStartX > w * 0.42)
        {
            _dragFromRight = true;
        }
        else if (_dragFromRight && dx > 16 && _dragStartX < w * 0.58)
        {
            _dragFromRight = false;
        }

        double raw = _dragFromRight ? (-dx / maxTravel) : (dx / maxTravel);
        _progress = Math.Clamp(raw, 0.0, 1.0);
        InvalidateVisual();
    }

    protected override void OnMouseLeftButtonUp(MouseButtonEventArgs e)
    {
        base.OnMouseLeftButtonUp(e);
        if (!_isDragging) return;

        _isDragging = false;
        ReleaseMouseCapture();
        e.Handled = true;

        if (_progress >= 0.72)
        {
            _latched = true;
            _progress = 1.0;
            InvalidateVisual();

            var resetDelay = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(220) };
            resetDelay.Tick += (_, _) =>
            {
                resetDelay.Stop();
                SlideCompleted?.Invoke(this, EventArgs.Empty);
                ResetState();
            };
            resetDelay.Start();
        }
    }

    private static Color Hex(string hex) => (Color)ColorConverter.ConvertFromString(WindRay.ThemeRemap.Map(hex));

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth > 0 ? ActualWidth : 280;
        double h = ActualHeight > 0 ? ActualHeight : Height;
        if (w <= 30 || h <= 16) return;

        double dpi = VisualTreeHelper.GetDpi(this).PixelsPerDip;
        double radius = h / 2.0;
        double pad = 4.0;
        double thumbSize = h - pad * 2.0;
        double maxTravel = Math.Max(10, w - thumbSize - pad * 2.0);
        double p = Math.Clamp(_progress, 0.0, 1.0);
        bool light = IsLightMode;

        var trackRect = new Rect(0.5, 0.5, w - 1.0, h - 1.0);

        // 1. Pill Track Surface
        Brush trackBg = new SolidColorBrush(light ? Hex("#EEF0F6") : Hex("#101320"));
        Pen trackBorder = new(new SolidColorBrush(
            p > 0.1 ? Color.FromArgb((byte)(90 + p * 140), 255, 92, 92)
                    : (light ? Hex("#D5DAE6") : Hex("#283048"))), 1.1);
        dc.DrawRoundedRectangle(trackBg, trackBorder, trackRect, radius, radius);

        // 2. Progressive Danger/Disconnect Trail Fill
        double thumbX = _dragFromRight
            ? (w - pad - thumbSize - p * maxTravel)
            : (pad + p * maxTravel);

        if (p > 0.01)
        {
            var trailBrush = new LinearGradientBrush(
                Color.FromArgb((byte)(55 + p * 120), 124, 58, 237),
                Color.FromArgb((byte)(90 + p * 140), 255, 92, 92),
                _dragFromRight ? 180.0 : 0.0);

            Rect fillRect = _dragFromRight
                ? new Rect(thumbX, pad, (w - pad) - thumbX, thumbSize)
                : new Rect(pad, pad, (thumbX + thumbSize) - pad, thumbSize);

            dc.DrawRoundedRectangle(trailBrush, null, fillRect, thumbSize / 2.0, thumbSize / 2.0);
        }

        // 3. Center Caption & Shimmering Chevrons
        double textAlpha = Math.Clamp(1.0 - p * 1.45, 0.0, 1.0);
        if (textAlpha > 0.03)
        {
            Color baseTxt = light ? Hex("#334155") : Hex("#D8DFEE");
            Brush txtBrush = new SolidColorBrush(Color.FromArgb((byte)(textAlpha * 235), baseTxt.R, baseTxt.G, baseTxt.B));

            var ft = new FormattedText(
                LabelText ?? "Slide to Disconnect",
                CultureInfo.CurrentUICulture,
                System.Windows.FlowDirection.LeftToRight,
                UiBold,
                12.5,
                txtBrush,
                dpi);
            dc.DrawText(ft, new Point((w - ft.Width) / 2.0 + 10.0, (h - ft.Height) / 2.0));

            // Animated 3-chevron shimmer on right
            double chevBaseX = w - 38.0;
            double chevMidY = h / 2.0;
            for (int i = 0; i < 3; i++)
            {
                double wave = Math.Sin((_shimmerPhase * Math.PI * 2.0) - i * 0.85);
                byte a = (byte)(textAlpha * (70 + Math.Max(0, wave) * 140));
                var chevPen = new Pen(new SolidColorBrush(Color.FromArgb(a, 165, 180, 252)), 1.6)
                {
                    StartLineCap = PenLineCap.Round,
                    EndLineCap = PenLineCap.Round,
                    LineJoin = PenLineJoin.Round
                };
                double cx = chevBaseX + i * 7.5;
                dc.DrawLine(chevPen, new Point(cx - 3, chevMidY - 4), new Point(cx + 1.5, chevMidY));
                dc.DrawLine(chevPen, new Point(cx + 1.5, chevMidY), new Point(cx - 3, chevMidY + 4));
            }
        }

        // 4. Tactile 3D Glowing Handle
        var thumbCenter = new Point(thumbX + thumbSize / 2.0, h / 2.0);
        double tr = thumbSize / 2.0;

        // Ambient glow
        Color glowCol = p > 0.45 ? Color.FromArgb(95, 255, 92, 92) : Color.FromArgb(85, 99, 102, 241);
        dc.DrawEllipse(new SolidColorBrush(glowCol), null, thumbCenter, tr + 2.5, tr + 2.5);

        var thumbGrad = p > 0.48
            ? new LinearGradientBrush(Hex("#FF6B6B"), Hex("#E11D48"), 45.0)
            : new LinearGradientBrush(Hex("#4F6BFF"), Hex("#7C3AED"), 45.0);
        var thumbRim = new Pen(new SolidColorBrush(Color.FromArgb(110, 255, 255, 255)), 1.0);
        dc.DrawEllipse(thumbGrad, thumbRim, thumbCenter, tr, tr);

        // Power / Arrow glyph inside handle
        var iconPen = new Pen(System.Windows.Media.Brushes.White, 2.0)
        {
            StartLineCap = PenLineCap.Round,
            EndLineCap = PenLineCap.Round,
            LineJoin = PenLineJoin.Round
        };

        if (_latched)
        {
            // Checkmark
            dc.DrawLine(iconPen, new Point(thumbCenter.X - 5, thumbCenter.Y + 0.5), new Point(thumbCenter.X - 1.5, thumbCenter.Y + 4.5));
            dc.DrawLine(iconPen, new Point(thumbCenter.X - 1.5, thumbCenter.Y + 4.5), new Point(thumbCenter.X + 5.5, thumbCenter.Y - 4));
        }
        else if (_dragFromRight && p > 0.04)
        {
            // Left arrow
            dc.DrawLine(iconPen, new Point(thumbCenter.X + 5, thumbCenter.Y), new Point(thumbCenter.X - 5, thumbCenter.Y));
            dc.DrawLine(iconPen, new Point(thumbCenter.X - 1, thumbCenter.Y - 4.2), new Point(thumbCenter.X - 5, thumbCenter.Y));
            dc.DrawLine(iconPen, new Point(thumbCenter.X - 1, thumbCenter.Y + 4.2), new Point(thumbCenter.X - 5, thumbCenter.Y));
        }
        else
        {
            // Right arrow
            dc.DrawLine(iconPen, new Point(thumbCenter.X - 5, thumbCenter.Y), new Point(thumbCenter.X + 5, thumbCenter.Y));
            dc.DrawLine(iconPen, new Point(thumbCenter.X + 1, thumbCenter.Y - 4.2), new Point(thumbCenter.X + 5, thumbCenter.Y));
            dc.DrawLine(iconPen, new Point(thumbCenter.X + 1, thumbCenter.Y + 4.2), new Point(thumbCenter.X + 5, thumbCenter.Y));
        }
    }
}
