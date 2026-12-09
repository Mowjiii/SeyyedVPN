using System.Drawing;
using System.Drawing.Drawing2D;
using System.Runtime.InteropServices;

namespace WindRay.Services;

public static class TrayIconHelper
{
    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool DestroyIcon(IntPtr hIcon);

    public static Icon CreateStatusIcon(Color ringColor, Color bgTop, Color bgBottom)
    {
        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(Color.Transparent);

            var rect = new Rectangle(2, 2, 28, 28);
            using var bgBrush = new LinearGradientBrush(rect, bgTop, bgBottom, 45f);
            g.FillEllipse(bgBrush, rect);

            using var arcPen = new Pen(ringColor, 2.8f)
            {
                StartCap = LineCap.Round,
                EndCap = LineCap.Round
            };
            g.DrawArc(arcPen, 6, 6, 20, 20, -55, 290);

            using var linePen = new Pen(ringColor, 2.8f)
            {
                StartCap = LineCap.Round,
                EndCap = LineCap.Round
            };
            g.DrawLine(linePen, 16, 5, 16, 15);
        }

        IntPtr hIcon = bmp.GetHicon();
        var cloned = (Icon)Icon.FromHandle(hIcon).Clone();
        DestroyIcon(hIcon);
        return cloned;
    }
}
