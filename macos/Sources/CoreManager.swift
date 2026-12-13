import Foundation

final class CoreManager {
    private var xrayProc: Process?
    private var sudokuProc: Process?
    private var tempConfigUrl: URL?

    var activeAntiDpiProfile: String = "none"

    static func locateCoreBinary(_ name: String) -> String? {
        if let resPath = Bundle.main.resourcePath {
            let bundled = (resPath as NSString).appendingPathComponent("core/\(name)")
            if FileManager.default.isExecutableFile(atPath: bundled) { return bundled }
        }
        let local = (FileManager.default.currentDirectoryPath as NSString).appendingPathComponent("core/\(name)")
        if FileManager.default.isExecutableFile(atPath: local) { return local }
        return nil
    }

    func resolveAntiDpiProfile(mode: String, ispKey: String) -> String {
        let m = mode.lowercased()
        if m == "oob" { return "oob" }
        if m == "fraga" { return "fragA" }
        if m == "off" { return "none" }
        let isp = ispKey.lowercased()
        if isp.contains("mci") || isp.contains("hamrah") || isp.contains("pishgaman") { return "oob" }
        if isp.contains("irancell") || isp.contains("mtn") || isp.contains("tci") || isp.contains("mokhaberat") { return "fragA" }
        return "none"
    }

    func start(profile: ServerProfile, settings: AppSettings, ispKey: String, overrideDpi: String? = nil) throws {
        stop()

        let port = settings.mixedPort > 1024 ? settings.mixedPort : 10808
        if profile.protocolType.lowercased() == "sudoku" {
            guard let sudokuBin = Self.locateCoreBinary("sudoku") else {
                throw NSError(domain: "SeyyedCore", code: 1, userInfo: [NSLocalizedDescriptionKey: "هسته sudoku یافت نشد"])
            }
            let p = Process()
            p.executableURL = URL(fileURLWithPath: sudokuBin)
            p.arguments = ["-l", "127.0.0.1:\(port)", "-u", profile.rawUri]
            try p.run()
            sudokuProc = p
            activeAntiDpiProfile = "none"
            enableMacSystemProxy(port: port, bypassIran: settings.bypassIran)
            return
        }

        guard let xrayBin = Self.locateCoreBinary("xray") else {
            throw NSError(domain: "SeyyedCore", code: 2, userInfo: [NSLocalizedDescriptionKey: "هسته Xray 26.12.8 یافت نشد"])
        }

        let dpi = overrideDpi ?? (profile.protocolType.lowercased() == "vless" ? resolveAntiDpiProfile(mode: settings.antiDpiMode, ispKey: ispKey) : "none")
        activeAntiDpiProfile = dpi

        let cfgDict = buildXrayConfig(profile: profile, port: port, bypassIran: settings.bypassIran, antiDpi: dpi)
        let data = try JSONSerialization.data(withJSONObject: cfgDict, options: [.prettyPrinted])
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("seyyed_xray_\(UUID().uuidString).json")
        try data.write(to: tmp)
        tempConfigUrl = tmp

        let p = Process()
        p.executableURL = URL(fileURLWithPath: xrayBin)
        p.arguments = ["run", "-c", tmp.path]
        try p.run()
        xrayProc = p

        enableMacSystemProxy(port: port, bypassIran: settings.bypassIran)
    }

    func stop() {
        disableMacSystemProxy()
        if let p = xrayProc, p.isRunning { p.terminate() }
        xrayProc = nil
        if let s = sudokuProc, s.isRunning { s.terminate() }
        sudokuProc = nil
        if let url = tempConfigUrl {
            try? FileManager.default.removeItem(at: url)
            tempConfigUrl = nil
        }
        activeAntiDpiProfile = "none"
    }

    private func buildXrayConfig(profile: ServerProfile, port: Int, bypassIran: Bool, antiDpi: String) -> [String: Any] {
        var outbounds: [[String: Any]] = []
        let dialerTag: String? = (antiDpi == "oob") ? "tcp-oob" : ((antiDpi == "fragA") ? "tcp-fragment-tls" : nil)

        var proxyOb: [String: Any] = ["tag": "proxy", "protocol": profile.protocolType.lowercased()]
        switch profile.protocolType.lowercased() {
        case "vless":
            // patterniha Xray 26.12.8 Flat VLESS settings
            var settings: [String: Any] = [
                "address": profile.address,
                "port": profile.port,
                "id": profile.uuidOrPassword,
                "encryption": profile.method.isEmpty ? "none" : profile.method
            ]
            if !profile.flow.isEmpty && profile.network == "tcp" { settings["flow"] = profile.flow }
            proxyOb["settings"] = settings
        case "trojan":
            proxyOb["settings"] = ["servers": [["address": profile.address, "port": profile.port, "password": profile.uuidOrPassword]]]
        case "vmess":
            proxyOb["settings"] = ["vnext": [["address": profile.address, "port": profile.port, "users": [["id": profile.uuidOrPassword, "security": profile.method.isEmpty ? "auto" : profile.method]]]]]
        default:
            proxyOb["settings"] = ["servers": [["address": profile.address, "port": profile.port, "method": profile.method, "password": profile.uuidOrPassword]]]
        }

        var ss: [String: Any] = ["network": profile.network.isEmpty ? "tcp" : profile.network]
        if profile.security == "reality" {
            ss["security"] = "reality"
            ss["realitySettings"] = [
                "fingerprint": profile.fingerprint.isEmpty ? "chrome" : profile.fingerprint,
                "serverName": profile.sni,
                "publicKey": profile.publicKey,
                "shortId": profile.shortId,
                "spiderX": ""
            ]
        } else if profile.security == "tls" {
            ss["security"] = "tls"
            ss["tlsSettings"] = ["serverName": profile.sni.isEmpty ? profile.address : profile.sni, "fingerprint": profile.fingerprint.isEmpty ? "chrome" : profile.fingerprint]
        }
        if profile.network == "xhttp" {
            ss["xhttpSettings"] = ["path": profile.path.isEmpty ? "/" : profile.path, "mode": profile.mode.isEmpty ? "auto" : profile.mode]
        } else if profile.network == "ws" {
            var ws: [String: Any] = ["path": profile.path.isEmpty ? "/" : profile.path]
            if !profile.hostHeader.isEmpty { ws["headers"] = ["Host": profile.hostHeader] }
            ss["wsSettings"] = ws
        } else if profile.network == "grpc" {
            ss["grpcSettings"] = ["serviceName": profile.path]
        }
        if let dTag = dialerTag {
            ss["sockopt"] = ["dialerProxy": dTag]
        }
        proxyOb["streamSettings"] = ss
        outbounds.append(proxyOb)

        if dialerTag == "tcp-oob" {
            outbounds.append([
                "tag": "tcp-oob",
                "protocol": "direct",
                "streamSettings": [
                    "finalmask": [
                        "tcp": [
                            ["type": "merge", "settings": ["times": 100, "delayMs": 30, "maxBytes": 16384]],
                            ["type": "fragment", "settings": ["packets": "1-1", "lengths": ["43"], "delays": ["30"], "maxSplit": "2"]]
                        ]
                    ],
                    "sockopt": [
                        "dialMode": "oob.0,0",
                        "tcpUserTimeout": 4000,
                        "domainStrategy": "ForceIP",
                        "happyEyeballs": ["tryDelayMs": 300, "prioritizeIPv6": true, "interleave": 4, "assuranceFirstInterleave": true, "maxConcurrentTry": 32]
                    ]
                ]
            ])
        } else if dialerTag == "tcp-fragment-tls" {
            outbounds.append([
                "tag": "tcp-fragment-tls",
                "protocol": "direct",
                "streamSettings": [
                    "finalmask": [
                        "tcp": [
                            ["type": "merge", "settings": ["times": 100, "delayMs": 30, "maxBytes": 16384]],
                            ["type": "fragment", "settings": ["packets": "tlshello", "lengths": ["6", "32", "1"], "delays": ["0"], "maxSplit": "0"]],
                            ["type": "fragment", "settings": ["packets": "1-1", "lengths": ["48", "1"], "delays": ["1"], "maxSplit": "11"]]
                        ]
                    ],
                    "sockopt": [
                        "tcpUserTimeout": 4000,
                        "domainStrategy": "ForceIP",
                        "happyEyeballs": ["tryDelayMs": 300, "prioritizeIPv6": true, "interleave": 4, "assuranceFirstInterleave": true, "maxConcurrentTry": 32]
                    ]
                ]
            ])
        }

        outbounds.append(["tag": "direct", "protocol": "freedom"])
        outbounds.append(["tag": "block", "protocol": "block"])

        var rules: [[String: Any]] = []
        if bypassIran {
            rules.append(["type": "field", "domain": ["domain:ir", "geosite:private"], "outboundTag": "direct"])
            rules.append(["type": "field", "ip": ["geoip:private"], "outboundTag": "direct"])
        }
        rules.append(["type": "field", "network": "tcp,udp", "outboundTag": "proxy"])

        return [
            "log": ["loglevel": "warning"],
            "inbounds": [[
                "tag": "mixed-in",
                "listen": "127.0.0.1",
                "port": port,
                "protocol": "mixed",
                "sniffing": ["enabled": true, "destOverride": ["http", "tls", "quic"]],
                "settings": ["udp": true, "ip": "127.0.0.1"]
            ]],
            "outbounds": outbounds,
            "routing": ["domainStrategy": "IPOnDemand", "rules": rules]
        ]
    }

    private func activeMacNetworkServices() -> [String] {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/usr/sbin/networksetup")
        p.arguments = ["-listallnetworkservices"]
        let pipe = Pipe()
        p.standardOutput = pipe
        try? p.run()
        p.waitUntilExit()
        let out = String(data: pipe.fileHandleForReading.readDataToEndOfFile(), encoding: .utf8) ?? ""
        return out.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty && !$0.hasPrefix("An asterisk") && !$0.hasPrefix("*") }
    }

    private func runNetSetup(_ args: [String]) {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/usr/sbin/networksetup")
        p.arguments = args
        try? p.run()
        p.waitUntilExit()
    }

    private func enableMacSystemProxy(port: Int, bypassIran: Bool) {
        let portStr = "\(port)"
        for svc in activeMacNetworkServices() {
            runNetSetup(["-setwebproxy", svc, "127.0.0.1", portStr])
            runNetSetup(["-setsecurewebproxy", svc, "127.0.0.1", portStr])
            runNetSetup(["-setsocksfirewallproxy", svc, "127.0.0.1", portStr])
            if bypassIran {
                runNetSetup(["-setproxybypassdomains", svc, "localhost", "127.0.0.1", "*.local", "*.ir"])
            }
        }
    }

    private func disableMacSystemProxy() {
        for svc in activeMacNetworkServices() {
            runNetSetup(["-setwebproxystate", svc, "off"])
            runNetSetup(["-setsecurewebproxystate", svc, "off"])
            runNetSetup(["-setsocksfirewallproxystate", svc, "off"])
        }
    }
}
