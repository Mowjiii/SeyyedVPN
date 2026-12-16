import Foundation

struct ServerProfile: Identifiable, Codable, Hashable {
    var id: String = UUID().uuidString
    var serverKey: String = ""
    var name: String
    var customNameFa: String = ""
    var customNameEn: String = ""
    var countryCode: String = "GL"
    var rawUri: String
    var protocolType: String // vless, vmess, trojan, shadowsocks, sudoku
    var address: String
    var port: Int
    var uuidOrPassword: String
    var network: String = "tcp"
    var security: String = "none"
    var sni: String = ""
    var publicKey: String = ""
    var shortId: String = ""
    var fingerprint: String = "chrome"
    var path: String = ""
    var hostHeader: String = ""
    var flow: String = ""
    var method: String = "none"
    var mode: String = "auto"
    var isLocked: Bool = true
    var isFavorite: Bool = false
    var trafficMultiplier: Double = 1.0
    var latencyMs: Int = -1 // -1 untested, -2 testing, 0 timeout, >0 ms
    var speedMbps: Double = 0

    var hasMultiplier: Bool {
        abs(trafficMultiplier - 1.0) >= 0.05
    }

    func multiplierShortLabel(isFa: Bool) -> String {
        let raw = abs(trafficMultiplier - trafficMultiplier.rounded()) < 0.01
            ? "\(Int(trafficMultiplier.rounded()))x"
            : String(format: "%.1fx", trafficMultiplier)
        guard isFa else { return raw }
        let faDigits = ["۰","۱","۲","۳","۴","۵","۶","۷","۸","۹"]
        return raw.map { ch in
            if let v = ch.asciiValue, v >= 48 && v <= 57 { return faDigits[Int(v - 48)] }
            return String(ch)
        }.joined()
    }

    func multiplierPillText(isFa: Bool) -> String {
        if trafficMultiplier <= 0.001 { return isFa ? "رایگان • ۰x" : "Free • 0x" }
        let num = multiplierShortLabel(isFa: isFa)
        if trafficMultiplier < 0.95 { return isFa ? "ضریب کمتر \(num)" : "Lower \(num)" }
        if trafficMultiplier > 1.05 { return isFa ? "ضریب \(num)" : num }
        return isFa ? "بدون ضریب" : "1x"
    }

    var protocolBadge: String {
        protocolType.uppercased()
    }

    func displayName(isFa: Bool) -> String {
        if isFa && !customNameFa.isEmpty { return customNameFa }
        if !isFa && !customNameEn.isEmpty { return customNameEn }
        return name
    }

    var flagEmoji: String {
        let cc = countryCode.uppercased()
        if cc.count == 2 && cc != "GL" {
            let base: UInt32 = 127397
            var scalarView = String.UnicodeScalarView()
            for v in cc.unicodeScalars {
                if let s = UnicodeScalar(base + v.value) { scalarView.append(s) }
            }
            if scalarView.count == 2 { return String(scalarView) }
        }
        let lower = (name + " " + customNameFa + " " + customNameEn).lowercased()
        if lower.contains("آلمان") || lower.contains("germany") || lower.contains("frankfurt") { return "🇩🇪" }
        if lower.contains("هلند") || lower.contains("netherland") || lower.contains("amsterdam") { return "🇳🇱" }
        if lower.contains("ترکیه") || lower.contains("turkey") || lower.contains("istanbul") { return "🇹🇷" }
        if lower.contains("فرانسه") || lower.contains("france") || lower.contains("paris") { return "🇫🇷" }
        if lower.contains("آمریکا") || lower.contains("امریکا") || lower.contains("usa") || lower.contains("united states") { return "🇺🇸" }
        if lower.contains("انگلیس") || lower.contains("uk") || lower.contains("london") { return "🇬🇧" }
        if lower.contains("فنلاند") || lower.contains("finland") { return "🇫🇮" }
        if lower.contains("ایران") || lower.contains("iran") || lower.contains("ضریب") { return "🇮🇷" }
        if lower.contains("سوئد") || lower.contains("sweden") { return "🇸🇪" }
        if lower.contains("سوئیس") || lower.contains("switzerland") { return "🇨🇭" }
        if lower.contains("کانادا") || lower.contains("canada") { return "🇨🇦" }
        if lower.contains("امارات") || lower.contains("uae") || lower.contains("dubai") { return "🇦🇪" }
        if lower.contains("سنگاپور") || lower.contains("singapore") { return "🇸🇬" }
        return "🌐"
    }
}

struct AccountQuota: Codable {
    var appUsername: String = ""
    var pgUsername: String = ""
    var status: String = "active"
    var usedBytes: Int64 = 0
    var totalBytes: Int64 = 0
    var expireUnix: Int64 = 0
    var maxDevices: Int = 3
    var isSubUser: Bool = false
    var canManageSubUsers: Bool = true
    var maxSubUsers: Int = 3
    var activeSubUsersCount: Int = 0
    var adblockEnabled: Bool = false
    var familySafeEnabled: Bool = false
    var subUrl: String = ""

    var remainingDays: Int {
        guard expireUnix > 0 else { return 0 }
        let diff = Double(expireUnix) - Date().timeIntervalSince1970
        return max(0, Int(ceil(diff / 86400.0)))
    }
}

struct AnnouncementItem: Identifiable, Codable {
    var id: Int
    var titleFa: String
    var titleEn: String
    var bodyFa: String
    var bodyEn: String
}

struct SubUserActiveDevice: Codable {
    var deviceCode: String = ""
    var deviceModel: String = ""
    var platform: String = ""
    var appVersion: String = ""
    var isOnlineNow: Bool = false
}

struct SubUserItem: Identifiable, Codable {
    var id: Int
    var username: String
    var note: String
    var quotaBytes: Int64
    var usedBytes: Int64
    var isBlocked: Bool
    var adblockEnabled: Bool
    var familySafeEnabled: Bool
    var activeDevice: SubUserActiveDevice?
}

struct SubUsersOverview: Codable {
    var maxSubUsers: Int = 3
    var activeSubUsersCount: Int = 0
    var rawPlanTotalBytes: Int64 = 0
    var rawPlanUsedBytes: Int64 = 0
    var ownerEffectiveTotalBytes: Int64 = 0
    var ownerPersonalUsedBytes: Int64 = 0
    var allocatedToSubsBytes: Int64 = 0
    var maxAllocatableNewBytes: Int64 = 0
    var subUsers: [SubUserItem] = []
}

struct CloudDeviceUsage: Identifiable, Codable {
    var id: String { deviceCode }
    var deviceCode: String
    var platform: String
    var deviceModel: String
    var osVersion: String
    var downBytes: Int64
    var upBytes: Int64
    var totalBytes: Int64
    var isOnlineNow: Bool
    var isCurrentDevice: Bool
}

struct CloudUsageOverview: Codable {
    var isSubUser: Bool = false
    var username: String = ""
    var quotaBytes: Int64 = 0
    var usedBytes: Int64 = 0
    var androidTotalBytes: Int64 = 0
    var windowsTotalBytes: Int64 = 0
    var combinedTotalBytes: Int64 = 0
    var myDevices: [CloudDeviceUsage] = []
    var subUsersUsage: [SubUserItem] = []
}

struct RadarRouteMetric: Identifiable {
    var id: String { routeKey }
    var routeKey: String
    var titleFa: String
    var titleEn: String
    var successRate: Int
    var okCount: Int
    var totalCount: Int
    var uniqueDevices: Int
    var lastOkFa: String
    var lastOkEn: String
    var sufficient: Bool
    var recommended: Bool
}

struct RadarIspSummary: Identifiable {
    var id: String { ispId }
    var ispId: String
    var nameFa: String
    var nameEn: String
    var onlineCount: Int
    var isUserIsp: Bool = false
    var recommendedRouteKey: String = ""
    var routes: [RadarRouteMetric] = []
    var topLinks: [(name: String, count: Int)] = []
}

struct AiPlatformResult: Identifiable {
    var id: String
    var name: String
    var icon: String
    var status: String // "pending", "ok", "blocked"
    var latencyMs: Int = 0
}

struct WarpAccount: Codable {
    var privateKey: String = ""
    var peerPublicKey: String = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="
    var addressV4: String = "172.16.0.2/32"
    var addressV6: String = ""
    var endpoint: String = "188.114.98.224:500"
    var reserved: [Int] = [0, 0, 0]
    var isValid: Bool { !privateKey.isEmpty && !addressV4.isEmpty }
}

struct AppSettings: Codable {
    var language: String = "fa" // fa, en
    var selectedServerId: String = ""
    var bypassIran: Bool = true
    var antiDpiMode: String = "off" // off, oob, fragA, auto
    var warpMode: Int = 0 // 0 Off, 1 Smart, 2 Full
    var smartAutoBest: Bool = false
    var lanShareEnabled: Bool = false
    var remoteDns: String = "8.8.8.8"
    var mixedPort: Int = 10808
    var deviceId: String = ""
    var deviceCode: String = ""
    var favoriteIds: [String] = []
}

struct AppVault: Codable {
    var sessionToken: String = ""
    var username: String = ""
    var profiles: [ServerProfile] = []
    var quota: AccountQuota = AccountQuota()
    var warpAccount: WarpAccount? = nil
}

enum TunnelState: Equatable {
    case disconnected
    case connecting
    case connected
    case error(String)
}

enum AppScreen: String {
    case home, servers, aiRadar, internetStatus, usage, subUsers, lanShare, logs, settings
}
