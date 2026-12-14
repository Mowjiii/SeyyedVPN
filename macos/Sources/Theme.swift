import SwiftUI
import AppKit
import CoreText

enum SeyyedTheme {
    // Reference Design System Palette (Dark Glass & Spatial Depth)
    static let bgDeep = Color(hex: 0x090A12)
    static let bgSurface = Color(hex: 0x0C0D18)
    static let bgCard = Color(hex: 0x11131F)
    static let bgCardElevated = Color(hex: 0x1D1838)
    static let bgInput = Color(hex: 0x141624)
    static let borderSubtle = Color(hex: 0x25283A)
    static let borderActive = Color(hex: 0x7B5BF2)
    static let neonCyan = Color(hex: 0x4FE4BD)
    static let neonViolet = Color(hex: 0xAE94FF)
    static let neonEmerald = Color(hex: 0x4FE4BD)
    static let neonAmber = Color(hex: 0xFBBF24)
    static let neonRed = Color(hex: 0xFB7185)
    static let textPrimary = Color(hex: 0xF6F6FF)
    static let textSecondary = Color(hex: 0xAEB3CC)
    static let textMuted = Color(hex: 0x858AA4)

    static let primaryGradient = LinearGradient(
        colors: [Color(hex: 0x6540E7), Color(hex: 0x8B5CFF)],
        startPoint: .leading,
        endPoint: .trailing
    )

    static let emeraldGradient = LinearGradient(
        colors: [Color(hex: 0x4FE4BD), Color(hex: 0x2DD4BF)],
        startPoint: .leading,
        endPoint: .trailing
    )

    static func timerFont(size: CGFloat) -> Font {
        if NSFont(name: "SpaceGrotesk-Medium", size: size) != nil {
            return .custom("SpaceGrotesk-Medium", size: size).monospacedDigit()
        }
        return .system(size: size, weight: .medium, design: .rounded).monospacedDigit()
    }

    static func brandFont(size: CGFloat) -> Font {
        if NSFont(name: "SpaceGrotesk-Bold", size: size) != nil {
            return .custom("SpaceGrotesk-Bold", size: size)
        }
        return .system(size: size, weight: .bold, design: .rounded)
    }

    static func registerBundledFonts() {
        guard let res = Bundle.main.resourcePath else { return }
        let names = [
            "SpaceGrotesk-Latin-500.ttf",
            "SpaceGrotesk-Latin-700.ttf",
            "Vazirmatn-400.ttf",
            "Vazirmatn-700.ttf"
        ]
        for n in names {
            let direct = URL(fileURLWithPath: (res as NSString).appendingPathComponent(n))
            let nested = URL(fileURLWithPath: (res as NSString).appendingPathComponent("fonts/\(n)"))
            let url = FileManager.default.fileExists(atPath: direct.path) ? direct : nested
            if FileManager.default.fileExists(atPath: url.path) {
                CTFontManagerRegisterFontsForURL(url as CFURL, .process, nil)
            }
        }
    }
}

enum SeyyedAssets {
    private static var cache: [String: NSImage] = [:]

    static func image(named fileName: String) -> NSImage? {
        if let hit = cache[fileName] { return hit }
        guard let res = Bundle.main.resourcePath else { return nil }
        let candidates = [
            (res as NSString).appendingPathComponent(fileName),
            (res as NSString).appendingPathComponent("art/\(fileName)")
        ]
        for path in candidates {
            if let img = NSImage(contentsOfFile: path) {
                cache[fileName] = img
                return img
            }
        }
        return nil
    }
}

extension Color {
    init(hex: UInt, alpha: Double = 1.0) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255.0,
            green: Double((hex >> 8) & 0xFF) / 255.0,
            blue: Double(hex & 0xFF) / 255.0,
            opacity: alpha
        )
    }
}

struct GlassCard<Content: View>: View {
    var cornerRadius: CGFloat = 18
    var fillColor: Color = SeyyedTheme.bgCard
    var borderColor: Color = SeyyedTheme.borderSubtle
    var padding: CGFloat = 14
    @ViewBuilder let content: () -> Content

    var body: some View {
        content()
            .padding(padding)
            .background(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .fill(fillColor)
                    .overlay(
                        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                            .stroke(borderColor, lineWidth: 1)
                    )
            )
    }
}

struct LiveSparklineView: View {
    let samples: [Double]
    let accentColor: Color

    var body: some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            guard w > 4, h > 4 else { return }
            let baseY = h - 2
            let maxVal = samples.max() ?? 0
            if maxVal <= 0 || samples.count < 2 {
                var flat = Path()
                flat.move(to: CGPoint(x: 0, y: baseY))
                flat.addLine(to: CGPoint(x: w, y: baseY))
                ctx.stroke(flat, with: .color(accentColor.opacity(0.45)), style: StrokeStyle(lineWidth: 1.5, lineCap: .round))
                return
            }

            let ceiling = max(4096.0, maxVal)
            let step = w / CGFloat(samples.count - 1)
            var linePath = Path()
            var fillPath = Path()

            for i in samples.indices {
                let x = CGFloat(i) * step
                let norm = min(1.0, max(0.0, samples[i] / ceiling))
                let y = baseY - CGFloat(norm) * (h - 6)
                if i == 0 {
                    linePath.move(to: CGPoint(x: x, y: y))
                    fillPath.move(to: CGPoint(x: x, y: baseY))
                    fillPath.addLine(to: CGPoint(x: x, y: y))
                } else {
                    let prevX = CGFloat(i - 1) * step
                    let prevNorm = min(1.0, max(0.0, samples[i - 1] / ceiling))
                    let prevY = baseY - CGFloat(prevNorm) * (h - 6)
                    let midX = (prevX + x) * 0.5
                    linePath.addCurve(to: CGPoint(x: x, y: y), control1: CGPoint(x: midX, y: prevY), control2: CGPoint(x: midX, y: y))
                    fillPath.addCurve(to: CGPoint(x: x, y: y), control1: CGPoint(x: midX, y: prevY), control2: CGPoint(x: midX, y: y))
                }
            }
            fillPath.addLine(to: CGPoint(x: w, y: baseY))
            fillPath.closeSubpath()

            ctx.fill(
                fillPath,
                with: .linearGradient(
                    Gradient(colors: [accentColor.opacity(0.32), accentColor.opacity(0.0)]),
                    startPoint: CGPoint(x: 0, y: 0),
                    endPoint: CGPoint(x: 0, y: baseY)
                )
            )
            ctx.stroke(linePath, with: .color(accentColor), style: StrokeStyle(lineWidth: 1.8, lineCap: .round, lineJoin: .round))
        }
    }
}

struct BrandLogoView: View {
    var size: CGFloat = 34

    private static let cachedImage: NSImage? = {
        SeyyedAssets.image(named: "logo.png")
    }()

    var body: some View {
        Group {
            if let img = Self.cachedImage {
                Image(nsImage: img)
                    .resizable()
                    .interpolation(.high)
                    .scaledToFit()
                    .frame(width: size, height: size)
                    .clipShape(RoundedRectangle(cornerRadius: size * 0.24, style: .continuous))
            } else {
                ZStack {
                    RoundedRectangle(cornerRadius: size * 0.24, style: .continuous)
                        .fill(LinearGradient(colors: [Color(hex: 0x261C54), Color(hex: 0x090A12)], startPoint: .topLeading, endPoint: .bottomTrailing))
                        .overlay(
                            RoundedRectangle(cornerRadius: size * 0.24, style: .continuous)
                                .stroke(SeyyedTheme.borderActive.opacity(0.8), lineWidth: 1.2)
                        )
                    Text("S")
                        .font(.system(size: size * 0.56, weight: .black, design: .rounded))
                        .foregroundStyle(SeyyedTheme.primaryGradient)
                }
                .frame(width: size, height: size)
            }
        }
    }
}

struct SubPageHeader: View {
    let title: String
    var subtitle: String = ""
    let onBack: () -> Void
    var trailing: AnyView? = nil

    var body: some View {
        HStack(spacing: 12) {
            Button(action: onBack) {
                Image(systemName: "arrow.right")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(SeyyedTheme.textPrimary)
                    .frame(width: 34, height: 34)
                    .background(Circle().fill(SeyyedTheme.bgCard))
                    .overlay(Circle().stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
            }
            .buttonStyle(.plain)

            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 16, weight: .bold))
                    .foregroundColor(SeyyedTheme.textPrimary)
                if !subtitle.isEmpty {
                    Text(subtitle)
                        .font(.system(size: 11))
                        .foregroundColor(SeyyedTheme.textMuted)
                }
            }
            Spacer()
            if let t = trailing { t }
        }
        .padding(.horizontal, 16)
        .padding(.top, 14)
        .padding(.bottom, 10)
    }
}
