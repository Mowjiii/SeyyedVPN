import SwiftUI
import AppKit

enum SeyyedTheme {
    static let bgDeep = Color(hex: 0x070812)
    static let bgSurface = Color(hex: 0x101325)
    static let bgCard = Color(hex: 0x13172C)
    static let borderSubtle = Color.white.opacity(0.08)
    static let neonCyan = Color(hex: 0x38BDF8)
    static let neonViolet = Color(hex: 0x8B5CF6)
    static let neonEmerald = Color(hex: 0x10B981)
    static let neonAmber = Color(hex: 0xF59E0B)
    static let neonRed = Color(hex: 0xEF4444)
    static let textPrimary = Color(hex: 0xF8FAFC)
    static let textMuted = Color(hex: 0x94A3B8)

    static let primaryGradient = LinearGradient(
        colors: [neonCyan, neonViolet],
        startPoint: .leading,
        endPoint: .trailing
    )

    static let emeraldGradient = LinearGradient(
        colors: [Color(hex: 0x10B981), Color(hex: 0x059669)],
        startPoint: .leading,
        endPoint: .trailing
    )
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
    var cornerRadius: CGFloat = 16
    var borderColor: Color = SeyyedTheme.borderSubtle
    var padding: CGFloat = 14
    @ViewBuilder let content: () -> Content

    var body: some View {
        content()
            .padding(padding)
            .background(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .fill(SeyyedTheme.bgCard.opacity(0.88))
                    .overlay(
                        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                            .stroke(borderColor, lineWidth: 1)
                    )
            )
    }
}

struct BrandLogoView: View {
    var size: CGFloat = 34

    private static let cachedImage: NSImage? = {
        if let res = Bundle.main.resourcePath {
            let p = (res as NSString).appendingPathComponent("logo.png")
            if let img = NSImage(contentsOfFile: p) { return img }
        }
        return nil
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
                        .fill(LinearGradient(colors: [Color(hex: 0x1E1B4B), Color(hex: 0x090A16)], startPoint: .topLeading, endPoint: .bottomTrailing))
                        .overlay(
                            RoundedRectangle(cornerRadius: size * 0.24, style: .continuous)
                                .stroke(SeyyedTheme.neonViolet.opacity(0.7), lineWidth: 1.2)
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
                    .foregroundColor(.white)
                    .frame(width: 34, height: 34)
                    .background(Circle().fill(SeyyedTheme.bgCard))
                    .overlay(Circle().stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
            }
            .buttonStyle(.plain)

            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 16, weight: .bold))
                    .foregroundColor(.white)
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
