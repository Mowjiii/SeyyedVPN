import Foundation

struct ServerProfile: Identifiable, Codable, Hashable {
    var id: String = UUID().uuidString
    var name: String
    var rawUri: String
    var protocolType: String // vless, vmess, trojan, ss, sudoku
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
    var latencyMs: Int = -1 // -1 untested, -2 testing, 0 timeout, >0 ms

    var protocolBadge: String {
        protocolType.uppercased()
    }
}

struct AccountQuota: Codable {
    var username: String = ""
    var usedBytes: Int64 = 0
    var totalBytes: Int64 = 0
    var remainingDays: Int = 0
    var isExpired: Bool = false
}

struct AppSettings: Codable {
    var selectedServerId: String = ""
    var bypassIran: Bool = true
    var antiDpiMode: String = "auto" // auto, oob, fragA, off
    var mixedPort: Int = 10808
    var deviceId: String = ""
    var deviceCode: String = ""
}

struct AppVault: Codable {
    var sessionToken: String = ""
    var username: String = ""
    var profiles: [ServerProfile] = []
    var quota: AccountQuota = AccountQuota()
}

enum TunnelState: Equatable {
    case disconnected
    case connecting
    case connected
    case error(String)
}
