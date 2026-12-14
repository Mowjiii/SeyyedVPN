import Foundation
import Darwin

final class CoreManager: @unchecked Sendable {
    private var xrayProc: Process?
    private var sudokuProc: Process?
    private var tempConfigUrl: URL?
    private var proxyEnabledServices: [String] = []
    private let lock = NSLock()

    var activeAntiDpiProfile: String = "none"
    var onLog: ((String) -> Void)?

    private func emit(_ msg: String) {
        onLog?(msg)
    }

    static func locateCoreDir() -> String? {
        if let resPath = Bundle.main.resourcePath {
            let bundled = (resPath as NSString).appendingPathComponent("core")
            if FileManager.default.fileExists(atPath: bundled) { return bundled }
        }
        let local = (FileManager.default.currentDirectoryPath as NSString).appendingPathComponent("core")
        if FileManager.default.fileExists(atPath: local) { return local }
        return nil
    }

    static func locateCoreBinary(_ name: String) -> String? {
        if let dir = locateCoreDir() {
            let p = (dir as NSString).appendingPathComponent(name)
            if FileManager.default.isExecutableFile(atPath: p) { return p }
        }
        return nil
    }

    static func hasGeoAsset(_ filename: String) -> Bool {
        guard let dir = locateCoreDir() else { return false }
        let p = (dir as NSString).appendingPathComponent(filename)
        return FileManager.default.fileExists(atPath: p)
    }

    static func resolveAntiDpiProfile(mode: String, ispKey: String) -> String {
        let m = mode.lowercased()
        if m == "oob" { return "oob" }
        if m == "fraga" { return "fragA" }
        if m == "off" { return "none" }
        let isp = ispKey.lowercased()
        if isp.contains("mci") || isp.contains("hamrah") || isp.contains("pishgaman") { return "oob" }
        if isp.contains("irancell") || isp.contains("mtn") || isp.contains("tci") || isp.contains("mokhaberat") { return "fragA" }
        return "none"
    }

    static func buildSudokuLinkWithPort(rawUri: String, localMixedPort: Int) -> String {
        let stripped = rawUri.hasPrefix("sudoku://") ? String(rawUri.dropFirst("sudoku://".count)) : rawUri
        let b64Body = stripped.split(separator: "#", maxSplits: 1).first.map(String.init) ?? stripped
        guard let jsonStr = LinkParser.decodeBase64Flexible(b64Body),
              let data = jsonStr.data(using: .utf8),
              var obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return rawUri
        }
        obj["m"] = localMixedPort
        guard let outData = try? JSONSerialization.data(withJSONObject: obj) else { return rawUri }
        let outB64 = outData.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
        return "sudoku://\(outB64)"
    }

    var isRunning: Bool {
        lock.lock()
        defer { lock.unlock() }
        return (xrayProc?.isRunning == true) || (sudokuProc?.isRunning == true)
    }

    /// Starts Xray (+ optional SUDOKU bridge) WITHOUT touching macOS System Proxy.
    /// Must be called from a background thread (never on MainActor!).
    func startCoreOnly(
        profile: ServerProfile,
        settings: AppSettings,
        quota: AccountQuota,
        warpAccount: WarpAccount?,
        ispKey: String,
        overrideDpi: String? = nil
    ) throws {
        stopCoreOnly()

        let listenPort = settings.mixedPort > 1024 ? settings.mixedPort : 10808
        let listenAddr = settings.lanShareEnabled ? "0.0.0.0" : "127.0.0.1"
        let isSudoku = profile.protocolType.lowercased() == "sudoku"
        let isSsh = profile.protocolType.lowercased() == "ssh"

        guard let xrayBin = Self.locateCoreBinary("xray") else {
            throw NSError(domain: "SeyyedCore", code: 2, userInfo: [NSLocalizedDescriptionKey: "هسته Xray 26.12.8 در بسته برنامه یافت نشد"])
        }

        var sudokuBridgePort: Int? = nil
        if isSudoku {
            guard let sudokuBin = Self.locateCoreBinary("sudoku") else {
                throw NSError(domain: "SeyyedCore", code: 1, userInfo: [NSLocalizedDescriptionKey: "هسته SUDOKU در بسته برنامه یافت نشد"])
            }
            let bridgePort = Self.findFreePort(startingAt: 16120)
            let bridgeLink = Self.buildSudokuLinkWithPort(rawUri: profile.rawUri, localMixedPort: bridgePort)
            let sp = Process()
            sp.executableURL = URL(fileURLWithPath: sudokuBin)
            sp.arguments = ["-link", bridgeLink]
            let sPipe = Pipe()
            sp.standardOutput = sPipe
            sp.standardError = sPipe
            sPipe.fileHandleForReading.readabilityHandler = { [weak self] fh in
                let d = fh.availableData
                if d.isEmpty {
                    fh.readabilityHandler = nil
                    return
                }
                if let txt = String(data: d, encoding: .utf8) {
                    for line in txt.components(separatedBy: .newlines) where !line.isEmpty {
                        self?.emit("[SUDOKU] \(line)")
                    }
                }
            }
            try sp.run()
            lock.lock(); sudokuProc = sp; lock.unlock()
            sudokuBridgePort = bridgePort
            activeAntiDpiProfile = "none"
            emit("[SUDOKU] Bridge started on 127.0.0.1:\(bridgePort)")
            Thread.sleep(forTimeInterval: 0.30)
            if !sp.isRunning {
                let code = sp.terminationStatus
                stopCoreOnly()
                throw NSError(domain: "SeyyedCore", code: Int(code), userInfo: [NSLocalizedDescriptionKey: "هسته SUDOKU متوقف شد (کد \(code))"])
            }
        } else if isSsh {
            guard let sshBin = Self.locateCoreBinary("ssh-bridge") else {
                throw NSError(domain: "SeyyedCore", code: 1, userInfo: [NSLocalizedDescriptionKey: "هسته SSH در بسته برنامه یافت نشد"])
            }
            let bridgePort = Self.findFreePort(startingAt: 16180)
            let sshUri: String
            if !profile.rawUri.isEmpty {
                sshUri = profile.rawUri
            } else {
                let u = (profile.method.isEmpty ? "root" : profile.method).addingPercentEncoding(withAllowedCharacters: .urlUserAllowed) ?? "root"
                let pw = profile.uuidOrPassword.addingPercentEncoding(withAllowedCharacters: .urlPasswordAllowed) ?? ""
                let tr = profile.network.isEmpty ? "direct" : profile.network.lowercased()
                let path = (profile.path.isEmpty ? "/ssh-ws" : profile.path).addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "/ssh-ws"
                let sni = (profile.sni.isEmpty ? profile.address : profile.sni).addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? profile.address
                sshUri = "ssh://\(u):\(pw)@\(profile.address):\(profile.port)?transport=\(tr)&path=\(path)&sni=\(sni)"
            }
            let sp = Process()
            sp.executableURL = URL(fileURLWithPath: sshBin)
            sp.arguments = ["-link", sshUri, "-listen", "127.0.0.1:\(bridgePort)"]
            let sPipe = Pipe()
            sp.standardOutput = sPipe
            sp.standardError = sPipe
            sPipe.fileHandleForReading.readabilityHandler = { [weak self] fh in
                let d = fh.availableData
                if d.isEmpty {
                    fh.readabilityHandler = nil
                    return
                }
                if let txt = String(data: d, encoding: .utf8) {
                    for line in txt.components(separatedBy: .newlines) where !line.isEmpty {
                        self?.emit("[SSH] \(line)")
                    }
                }
            }
            try sp.run()
            lock.lock(); sudokuProc = sp; lock.unlock()
            sudokuBridgePort = bridgePort
            activeAntiDpiProfile = "none"
            emit("[SSH] Bridge started (\(profile.network)) on 127.0.0.1:\(bridgePort)")
            Thread.sleep(forTimeInterval: 0.45)
            if !sp.isRunning {
                let code = sp.terminationStatus
                stopCoreOnly()
                throw NSError(domain: "SeyyedCore", code: Int(code), userInfo: [NSLocalizedDescriptionKey: "اتصال SSH برقرار نشد (کد \(code))"])
            }
        }

        let dpi: String
        if isSudoku || isSsh {
            dpi = "none"
        } else if let ov = overrideDpi {
            dpi = ov
        } else if profile.protocolType.lowercased() == "vless" {
            dpi = Self.resolveAntiDpiProfile(mode: settings.antiDpiMode, ispKey: ispKey)
        } else {
            dpi = "none"
        }
        activeAntiDpiProfile = dpi
        if dpi != "none" {
            emit("[ANTI-DPI] Smart Shield '\(dpi)' enabled.")
        }

        let cfgDict = buildXrayConfig(
            profile: profile,
            listenAddr: listenAddr,
            listenPort: listenPort,
            sudokuBridgePort: sudokuBridgePort,
            bypassIran: settings.bypassIran,
            antiDpi: dpi,
            warpMode: settings.warpMode,
            warpAccount: warpAccount,
            adblock: quota.adblockEnabled,
            familySafe: quota.familySafeEnabled
        )
        let data = try JSONSerialization.data(withJSONObject: cfgDict, options: [.prettyPrinted])
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("seyyed_xray_\(UUID().uuidString).json")
        try data.write(to: tmp)

        let xp = Process()
        xp.executableURL = URL(fileURLWithPath: xrayBin)
        xp.arguments = ["run", "-c", tmp.path]
        var env = ProcessInfo.processInfo.environment
        if let cdir = Self.locateCoreDir() {
            env["XRAY_LOCATION_ASSET"] = cdir
        }
        xp.environment = env

        let pipe = Pipe()
        xp.standardOutput = pipe
        xp.standardError = pipe
        pipe.fileHandleForReading.readabilityHandler = { [weak self] fh in
            let d = fh.availableData
            if d.isEmpty {
                fh.readabilityHandler = nil
                return
            }
            if let txt = String(data: d, encoding: .utf8) {
                for line in txt.components(separatedBy: .newlines) where !line.isEmpty {
                    self?.emit("[XRAY] \(line)")
                }
            }
        }

        try xp.run()
        lock.lock()
        xrayProc = xp
        tempConfigUrl = tmp
        lock.unlock()

        Thread.sleep(forTimeInterval: 0.22)
        if !xp.isRunning {
            let code = xp.terminationStatus
            stopCoreOnly()
            throw NSError(domain: "SeyyedCore", code: Int(code), userInfo: [NSLocalizedDescriptionKey: "هسته Xray متوقف شد (کد \(code))"])
        }
    }

    /// Stops only Xray/SUDOKU processes immediately (zero networksetup overhead).
    func stopCoreOnly() {
        lock.lock()
        let xp = xrayProc; xrayProc = nil
        let sp = sudokuProc; sudokuProc = nil
        let tmp = tempConfigUrl; tempConfigUrl = nil
        lock.unlock()

        if let p = xp {
            (p.standardOutput as? Pipe)?.fileHandleForReading.readabilityHandler = nil
            if p.isRunning { p.terminate() }
        }
        if let s = sp {
            (s.standardOutput as? Pipe)?.fileHandleForReading.readabilityHandler = nil
            if s.isRunning { s.terminate() }
        }
        if let url = tmp { try? FileManager.default.removeItem(at: url) }
        activeAntiDpiProfile = "none"
    }

    /// Stops processes AND disables macOS System Proxy (run on background thread).
    func stopAll() {
        stopCoreOnly()
        disableMacSystemProxy()
    }

    // MARK: - Xray 26.12.8 Config Builder

    private func buildProxyOutbound(profile: ServerProfile, tag: String, dialerTag: String?, sudokuBridgePort: Int?) -> [String: Any] {
        if let sPort = sudokuBridgePort {
            return [
                "tag": tag,
                "protocol": "socks",
                "settings": [
                    "servers": [["address": "127.0.0.1", "port": sPort]]
                ]
            ]
        }

        var proxyOb: [String: Any] = ["tag": tag, "protocol": profile.protocolType.lowercased()]
        switch profile.protocolType.lowercased() {
        case "vless":
            // patterniha/Xray-core v26.12.8 Flat VLESS settings
            var s: [String: Any] = [
                "address": profile.address,
                "port": profile.port,
                "id": profile.uuidOrPassword,
                "encryption": profile.method.isEmpty ? "none" : profile.method
            ]
            if !profile.flow.isEmpty && profile.network == "tcp" { s["flow"] = profile.flow }
            proxyOb["settings"] = s
        case "trojan":
            proxyOb["settings"] = ["servers": [["address": profile.address, "port": profile.port, "password": profile.uuidOrPassword]]]
        case "vmess":
            proxyOb["settings"] = ["vnext": [["address": profile.address, "port": profile.port, "users": [["id": profile.uuidOrPassword, "security": profile.method.isEmpty ? "auto" : profile.method]]]]]
        default:
            proxyOb["settings"] = ["servers": [["address": profile.address, "port": profile.port, "method": profile.method.isEmpty ? "aes-256-gcm" : profile.method, "password": profile.uuidOrPassword]]]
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
            ss["tlsSettings"] = [
                "serverName": profile.sni.isEmpty ? profile.address : profile.sni,
                "fingerprint": profile.fingerprint.isEmpty ? "chrome" : profile.fingerprint
            ]
        }
        if profile.network == "xhttp" {
            ss["xhttpSettings"] = [
                "path": profile.path.isEmpty ? "/" : profile.path,
                "mode": profile.mode.isEmpty ? "auto" : profile.mode
            ]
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
        return proxyOb
    }

    private func buildAntiDpiOutbound(tag: String) -> [String: Any] {
        if tag == "tcp-oob" {
            return [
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
            ]
        }
        return [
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
        ]
    }

    private func buildXrayConfig(
        profile: ServerProfile,
        listenAddr: String,
        listenPort: Int,
        sudokuBridgePort: Int?,
        bypassIran: Bool,
        antiDpi: String,
        warpMode: Int,
        warpAccount: WarpAccount?,
        adblock: Bool,
        familySafe: Bool
    ) -> [String: Any] {
        var outbounds: [[String: Any]] = []
        let dialerTag: String? = (antiDpi == "oob") ? "tcp-oob" : ((antiDpi == "fragA") ? "tcp-fragment-tls" : nil)

        outbounds.append(buildProxyOutbound(profile: profile, tag: "proxy", dialerTag: dialerTag, sudokuBridgePort: sudokuBridgePort))

        if let dTag = dialerTag {
            outbounds.append(buildAntiDpiOutbound(tag: dTag))
        }

        let warpActive = (warpMode == 1 || warpMode == 2) && (warpAccount?.isValid == true)
        if warpActive, let w = warpAccount {
            var addrs = [w.addressV4.contains("/") ? w.addressV4 : "\(w.addressV4)/32"]
            if !w.addressV6.isEmpty {
                addrs.append(w.addressV6.contains("/") ? w.addressV6 : "\(w.addressV6)/128")
            }
            let ep = (w.endpoint.isEmpty || w.endpoint.hasPrefix("162.159.192.")) ? "188.114.98.224:500" : w.endpoint
            outbounds.append([
                "tag": "warp",
                "protocol": "wireguard",
                "settings": [
                    "secretKey": w.privateKey,
                    "address": addrs,
                    "peers": [[
                        "publicKey": w.peerPublicKey,
                        "endpoint": ep,
                        "keepAlive": 25
                    ]],
                    "reserved": w.reserved.count >= 3 ? Array(w.reserved.prefix(3)) : [0, 0, 0],
                    "mtu": 1220,
                    "noKernelTun": true,
                    "domainStrategy": w.addressV6.isEmpty ? "UseIPv4" : "UseIPv6v4"
                ],
                "streamSettings": [
                    "sockopt": ["dialerProxy": "proxy"]
                ]
            ])
        }

        outbounds.append(["tag": "direct", "protocol": "freedom"])
        outbounds.append(["tag": "block", "protocol": "block"])

        let hasGeosite = Self.hasGeoAsset("geosite.dat")
        let hasGeoip = Self.hasGeoAsset("geoip.dat")

        var rules: [[String: Any]] = []

        if warpActive {
            rules.append(["type": "field", "inboundTag": ["dns-internal"], "ip": ["8.8.4.4/32"], "outboundTag": "direct"])
            rules.append(["type": "field", "inboundTag": ["dns-internal"], "outboundTag": "proxy"])
        }

        if adblock {
            if hasGeosite {
                rules.append(["type": "field", "domain": ["geosite:category-ads-all"], "outboundTag": "block"])
            } else {
                rules.append(["type": "field", "domain": ["domain:doubleclick.net", "domain:googlesyndication.com", "domain:googleadservices.com", "domain:adservice.google.com"], "outboundTag": "block"])
            }
        }
        if familySafe && hasGeosite {
            rules.append(["type": "field", "domain": ["geosite:category-porn"], "outboundTag": "block"])
        }

        let privateCidrs = ["127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "::1/128", "fc00::/7", "fe80::/10"]
        rules.append(["type": "field", "ip": privateCidrs, "outboundTag": "direct"])
        rules.append(["type": "field", "domain": ["domain:local", "domain:localhost", "full:api.itcenter.blog"], "outboundTag": "direct"])

        if bypassIran {
            rules.append(["type": "field", "domain": ["domain:ir"], "outboundTag": "direct"])
            if hasGeoip {
                rules.append(["type": "field", "ip": ["geoip:ir"], "outboundTag": "direct"])
            }
        }

        if warpActive && warpMode == 1 {
            let smartDomains = [
                "domain:openai.com", "domain:chatgpt.com", "domain:oaistatic.com", "domain:oaiusercontent.com",
                "domain:anthropic.com", "domain:claude.ai",
                "domain:gemini.google.com", "domain:generativelanguage.googleapis.com", "domain:aistudio.google.com",
                "domain:x.ai", "domain:grok.com",
                "domain:perplexity.ai", "domain:copilot.microsoft.com",
                "domain:spotify.com", "domain:netflix.com"
            ]
            rules.append(["type": "field", "domain": smartDomains, "outboundTag": "warp"])
        }

        let defaultOut = (warpActive && warpMode == 2) ? "warp" : "proxy"
        rules.append(["type": "field", "network": "tcp,udp", "outboundTag": defaultOut])

        var config: [String: Any] = [
            "log": ["loglevel": "warning"],
            "inbounds": [[
                "tag": "mixed-in",
                "listen": listenAddr,
                "port": listenPort,
                "protocol": "mixed",
                "sniffing": ["enabled": true, "destOverride": ["http", "tls", "quic"]],
                "settings": ["auth": "noauth", "udp": true]
            ]],
            "outbounds": outbounds,
            "routing": ["domainStrategy": "AsIs", "rules": rules]
        ]

        if warpActive {
            var dnsServers: [Any] = ["tcp://1.1.1.1", "tcp://1.0.0.1"]
            let cleanHost = profile.address.trimmingCharacters(in: .whitespacesAndNewlines)
            if !cleanHost.isEmpty {
                dnsServers.append([
                    "address": "8.8.4.4",
                    "domains": ["full:\(cleanHost)"],
                    "queryStrategy": "UseIP",
                    "skipFallback": true
                ])
            }
            config["dns"] = [
                "tag": "dns-internal",
                "queryStrategy": "UseIP",
                "servers": dnsServers
            ]
        }

        return config
    }

    // MARK: - Proxied URLSession Helper

    static func makeProxiedSession(port: Int, timeout: TimeInterval = 5.0) -> URLSession {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = timeout
        cfg.timeoutIntervalForResource = timeout + 2
        cfg.connectionProxyDictionary = [
            "HTTPEnable": 1,
            "HTTPProxy": "127.0.0.1",
            "HTTPPort": port,
            "HTTPSEnable": 1,
            "HTTPSProxy": "127.0.0.1",
            "HTTPSPort": port
        ]
        return URLSession(configuration: cfg)
    }

    static func probeHttp204(port: Int, timeout: TimeInterval = 4.5) async -> Int {
        let session = makeProxiedSession(port: port, timeout: timeout)
        defer { session.invalidateAndCancel() }
        let urls = [
            "https://www.gstatic.com/generate_204",
            "http://cp.cloudflare.com/generate_204"
        ]
        for uStr in urls {
            guard let u = URL(string: uStr) else { continue }
            var req = URLRequest(url: u)
            req.httpMethod = "GET"
            req.cachePolicy = .reloadIgnoringLocalAndRemoteCacheData
            let t0 = DispatchTime.now().uptimeNanoseconds
            do {
                let (_, resp) = try await session.data(for: req)
                let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
                if code == 204 || (code >= 200 && code < 400) {
                    let ms = Int((DispatchTime.now().uptimeNanoseconds - t0) / 1_000_000)
                    return max(1, ms)
                }
            } catch {}
        }
        return 0
    }

    static func fetchExitIp(port: Int) async -> String {
        let session = makeProxiedSession(port: port, timeout: 6.0)
        defer { session.invalidateAndCancel() }
        let endpoints = ["https://api.ipify.org", "https://icanhazip.com", "https://ifconfig.me/ip"]
        for ep in endpoints {
            guard let u = URL(string: ep) else { continue }
            do {
                let (d, resp) = try await session.data(from: u)
                if (resp as? HTTPURLResponse)?.statusCode == 200,
                   let txt = String(data: d, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines),
                   !txt.isEmpty, txt.count <= 45 {
                    return txt
                }
            } catch {}
        }
        return ""
    }

    // MARK: - Real Batch Parallel Ping (Xray Multi-Inbound + SUDOKU)

    func pingBatch(
        profiles: [ServerProfile],
        antiDpiMode: String,
        ispKey: String,
        onResult: @escaping @Sendable (String, Int) -> Void
    ) async {
        let xrayProfiles = profiles.filter {
            let p = $0.protocolType.lowercased()
            return p != "sudoku" && p != "ssh"
        }
        let sudokuProfiles = profiles.filter {
            let p = $0.protocolType.lowercased()
            return p == "sudoku" || p == "ssh"
        }

        if !xrayProfiles.isEmpty, let xrayBin = Self.locateCoreBinary("xray") {
            let basePort = Self.findFreePort(startingAt: 22100)
            var inbounds: [[String: Any]] = []
            var outbounds: [[String: Any]] = []
            var rules: [[String: Any]] = []
            var needOob = false
            var needFragA = false

            for (idx, p) in xrayProfiles.enumerated() {
                let port = basePort + idx
                let inTag = "in-\(idx)"
                let outTag = "out-\(idx)"
                let dpi = p.protocolType.lowercased() == "vless" ? Self.resolveAntiDpiProfile(mode: antiDpiMode, ispKey: ispKey) : "none"
                let dTag: String? = (dpi == "oob") ? "tcp-oob" : ((dpi == "fragA") ? "tcp-fragment-tls" : nil)
                if dTag == "tcp-oob" { needOob = true }
                if dTag == "tcp-fragment-tls" { needFragA = true }

                inbounds.append([
                    "tag": inTag,
                    "listen": "127.0.0.1",
                    "port": port,
                    "protocol": "mixed",
                    "settings": ["auth": "noauth", "udp": false]
                ])
                outbounds.append(buildProxyOutbound(profile: p, tag: outTag, dialerTag: dTag, sudokuBridgePort: nil))
                rules.append(["type": "field", "inboundTag": [inTag], "outboundTag": outTag])
            }
            if needOob { outbounds.append(buildAntiDpiOutbound(tag: "tcp-oob")) }
            if needFragA { outbounds.append(buildAntiDpiOutbound(tag: "tcp-fragment-tls")) }
            outbounds.append(["tag": "direct", "protocol": "freedom"])

            let cfg: [String: Any] = [
                "log": ["loglevel": "none"],
                "inbounds": inbounds,
                "outbounds": outbounds,
                "routing": ["rules": rules]
            ]
            let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("seyyed_ping_\(UUID().uuidString).json")
            if let data = try? JSONSerialization.data(withJSONObject: cfg) {
                try? data.write(to: tmp)
                let proc = Process()
                proc.executableURL = URL(fileURLWithPath: xrayBin)
                proc.arguments = ["run", "-c", tmp.path]
                proc.standardOutput = Pipe()
                proc.standardError = Pipe()
                if (try? proc.run()) != nil {
                    try? await Task.sleep(nanoseconds: 350_000_000)
                    await withTaskGroup(of: Void.self) { group in
                        for (idx, p) in xrayProfiles.enumerated() {
                            let port = basePort + idx
                            let pid = p.id
                            group.addTask {
                                let ms = await Self.probeHttp204(port: port, timeout: 4.5)
                                onResult(pid, ms)
                            }
                        }
                    }
                    if proc.isRunning { proc.terminate() }
                } else {
                    for p in xrayProfiles { onResult(p.id, 0) }
                }
                try? FileManager.default.removeItem(at: tmp)
            }
        } else {
            for p in xrayProfiles { onResult(p.id, 0) }
        }

        if !sudokuProfiles.isEmpty, let sudokuBin = Self.locateCoreBinary("sudoku") {
            for (idx, p) in sudokuProfiles.enumerated() {
                let port = Self.findFreePort(startingAt: 23500 + idx * 3)
                let link = Self.buildSudokuLinkWithPort(rawUri: p.rawUri, localMixedPort: port)
                let proc = Process()
                proc.executableURL = URL(fileURLWithPath: sudokuBin)
                proc.arguments = ["-link", link]
                proc.standardOutput = Pipe()
                proc.standardError = Pipe()
                if (try? proc.run()) != nil {
                    try? await Task.sleep(nanoseconds: 400_000_000)
                    let ms = await Self.probeHttp204(port: port, timeout: 5.0)
                    onResult(p.id, ms)
                    if proc.isRunning { proc.terminate() }
                } else {
                    onResult(p.id, 0)
                }
            }
        } else {
            for p in sudokuProfiles { onResult(p.id, 0) }
        }
    }

    // MARK: - Single-Server Cloudflare Speed Test (Mbps)

    func measureSpeedMbps(profile: ServerProfile, antiDpiMode: String, ispKey: String) async -> Double {
        let port = Self.findFreePort(startingAt: 24100)
        var proc: Process?
        var tmpUrl: URL?

        defer {
            if let p = proc, p.isRunning { p.terminate() }
            if let u = tmpUrl { try? FileManager.default.removeItem(at: u) }
        }

        if profile.protocolType.lowercased() == "sudoku" {
            guard let sudokuBin = Self.locateCoreBinary("sudoku") else { return 0 }
            let sp = Process()
            sp.executableURL = URL(fileURLWithPath: sudokuBin)
            sp.arguments = ["-link", Self.buildSudokuLinkWithPort(rawUri: profile.rawUri, localMixedPort: port)]
            sp.standardOutput = Pipe(); sp.standardError = Pipe()
            guard (try? sp.run()) != nil else { return 0 }
            proc = sp
            try? await Task.sleep(nanoseconds: 450_000_000)
        } else {
            guard let xrayBin = Self.locateCoreBinary("xray") else { return 0 }
            let dpi = profile.protocolType.lowercased() == "vless" ? Self.resolveAntiDpiProfile(mode: antiDpiMode, ispKey: ispKey) : "none"
            let dTag: String? = (dpi == "oob") ? "tcp-oob" : ((dpi == "fragA") ? "tcp-fragment-tls" : nil)
            var obs = [buildProxyOutbound(profile: profile, tag: "proxy", dialerTag: dTag, sudokuBridgePort: nil)]
            if let d = dTag { obs.append(buildAntiDpiOutbound(tag: d)) }
            let cfg: [String: Any] = [
                "log": ["loglevel": "none"],
                "inbounds": [["tag": "in", "listen": "127.0.0.1", "port": port, "protocol": "mixed", "settings": ["auth": "noauth", "udp": false]]],
                "outbounds": obs
            ]
            let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("seyyed_spd_\(UUID().uuidString).json")
            guard let d = try? JSONSerialization.data(withJSONObject: cfg), (try? d.write(to: tmp)) != nil else { return 0 }
            tmpUrl = tmp
            let xp = Process()
            xp.executableURL = URL(fileURLWithPath: xrayBin)
            xp.arguments = ["run", "-c", tmp.path]
            xp.standardOutput = Pipe(); xp.standardError = Pipe()
            guard (try? xp.run()) != nil else { return 0 }
            proc = xp
            try? await Task.sleep(nanoseconds: 350_000_000)
        }

        let session = Self.makeProxiedSession(port: port, timeout: 7.0)
        defer { session.invalidateAndCancel() }
        guard let url = URL(string: "https://speed.cloudflare.com/__down?bytes=3000000") else { return 0 }
        let t0 = DispatchTime.now().uptimeNanoseconds
        do {
            let (data, resp) = try await session.data(from: url)
            guard (resp as? HTTPURLResponse)?.statusCode == 200, data.count > 20_000 else { return 0 }
            let secs = max(0.05, Double(DispatchTime.now().uptimeNanoseconds - t0) / 1_000_000_000.0)
            return (Double(data.count) * 8.0) / (secs * 1_000_000.0)
        } catch {
            return 0
        }
    }

    // MARK: - 6-Brand AI Radar Tester

    static func testAiPlatforms(port: Int, onUpdate: @escaping @Sendable (AiPlatformResult) -> Void) async {
        let targets: [(id: String, name: String, icon: String, url: String)] = [
            ("chatgpt", "ChatGPT", "🤖", "https://chatgpt.com/cdn-cgi/trace"),
            ("gemini", "Gemini", "✨", "https://gemini.google.com/"),
            ("claude", "Claude", "🧠", "https://claude.ai/cdn-cgi/trace"),
            ("grok", "Grok", "⚡", "https://grok.com/"),
            ("perplexity", "Perplexity", "🔎", "https://www.perplexity.ai/"),
            ("copilot", "Copilot", "💎", "https://copilot.microsoft.com/")
        ]

        await withTaskGroup(of: Void.self) { group in
            for t in targets {
                group.addTask {
                    let session = makeProxiedSession(port: port, timeout: 6.5)
                    defer { session.invalidateAndCancel() }
                    var req = URLRequest(url: URL(string: t.url)!)
                    req.setValue("Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0) AppleWebKit/537.36", forHTTPHeaderField: "User-Agent")
                    let t0 = DispatchTime.now().uptimeNanoseconds
                    do {
                        let (data, resp) = try await session.data(for: req)
                        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
                        let ms = max(1, Int((DispatchTime.now().uptimeNanoseconds - t0) / 1_000_000))
                        let body = String(data: data.prefix(2048), encoding: .utf8)?.lowercased() ?? ""
                        let geoBlocked = body.contains("loc=ir") || body.contains("unsupported_country") || body.contains("not available in your country")
                        let ok = !geoBlocked && (code == 200 || code == 301 || code == 302 || (code == 403 && !body.contains("country")))
                        onUpdate(AiPlatformResult(id: t.id, name: t.name, icon: t.icon, status: ok ? "ok" : "blocked", latencyMs: ms))
                    } catch {
                        onUpdate(AiPlatformResult(id: t.id, name: t.name, icon: t.icon, status: "blocked", latencyMs: 0))
                    }
                }
            }
        }
    }

    // MARK: - Safe Non-Hanging macOS System Proxy (Primary Interface Only + Timeout)

    @discardableResult
    private static func runWithTimeout(_ path: String, args: [String], timeoutSec: Double = 3.0) -> (status: Int32, stdout: String) {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: path)
        p.arguments = args
        let outPipe = Pipe()
        p.standardOutput = outPipe
        p.standardError = Pipe()
        do {
            try p.run()
        } catch {
            return (-1, "")
        }

        let deadline = Date().addingTimeInterval(timeoutSec)
        while p.isRunning && Date() < deadline {
            Thread.sleep(forTimeInterval: 0.04)
        }
        if p.isRunning {
            p.terminate()
            return (-2, "")
        }
        let data = outPipe.fileHandleForReading.readDataToEndOfFile()
        return (p.terminationStatus, String(data: data, encoding: .utf8) ?? "")
    }

    private func primaryMacNetworkServices() -> [String] {
        // 1. Detect primary default route BSD interface (e.g. en0)
        let routeRes = Self.runWithTimeout("/sbin/route", args: ["-n", "get", "default"], timeoutSec: 2.0)
        var primaryDevice = ""
        for line in routeRes.stdout.components(separatedBy: .newlines) {
            let t = line.trimmingCharacters(in: .whitespaces)
            if t.hasPrefix("interface:") {
                primaryDevice = t.replacingOccurrences(of: "interface:", with: "").trimmingCharacters(in: .whitespaces)
                break
            }
        }

        // 2. Map BSD device (en0) -> macOS Network Service name (Wi-Fi / Ethernet)
        let hwRes = Self.runWithTimeout("/usr/sbin/networksetup", args: ["-listallhardwareports"], timeoutSec: 2.0)
        var matched: [String] = []
        var fallbackWiFiEth: [String] = []
        var currentPort = ""
        for line in hwRes.stdout.components(separatedBy: .newlines) {
            let t = line.trimmingCharacters(in: .whitespaces)
            if t.hasPrefix("Hardware Port:") {
                currentPort = t.replacingOccurrences(of: "Hardware Port:", with: "").trimmingCharacters(in: .whitespaces)
            } else if t.hasPrefix("Device:") {
                let dev = t.replacingOccurrences(of: "Device:", with: "").trimmingCharacters(in: .whitespaces)
                if !primaryDevice.isEmpty && dev == primaryDevice && !currentPort.isEmpty {
                    matched.append(currentPort)
                }
                if currentPort == "Wi-Fi" || currentPort.contains("Ethernet") || currentPort.contains("USB") {
                    if !fallbackWiFiEth.contains(currentPort) { fallbackWiFiEth.append(currentPort) }
                }
            }
        }

        if !matched.isEmpty { return matched }
        if !fallbackWiFiEth.isEmpty { return Array(fallbackWiFiEth.prefix(2)) }
        return ["Wi-Fi"]
    }

    @discardableResult
    func enableMacSystemProxy(port: Int, bypassIran: Bool) -> Bool {
        let services = primaryMacNetworkServices()
        let portStr = "\(port)"
        var bypass = ["localhost", "127.0.0.1", "*.local", "api.itcenter.blog"]
        if bypassIran { bypass.append("*.ir") }

        var allOk = true
        for svc in services {
            let r1 = Self.runWithTimeout("/usr/sbin/networksetup", args: ["-setwebproxy", svc, "127.0.0.1", portStr], timeoutSec: 3.0)
            let r2 = Self.runWithTimeout("/usr/sbin/networksetup", args: ["-setsecurewebproxy", svc, "127.0.0.1", portStr], timeoutSec: 3.0)
            let r3 = Self.runWithTimeout("/usr/sbin/networksetup", args: ["-setsocksfirewallproxy", svc, "127.0.0.1", portStr], timeoutSec: 3.0)
            _ = Self.runWithTimeout("/usr/sbin/networksetup", args: ["-setproxybypassdomains", svc] + bypass, timeoutSec: 3.0)
            if r1.status != 0 || r2.status != 0 || r3.status != 0 {
                allOk = false
            }
        }

        if !allOk {
            // Single clean macOS administrator prompt fallback if Sonoma/Sequoia requires auth
            let bypassStr = bypass.map { "'\($0)'" }.joined(separator: " ")
            let cmds = services.map { svc in
                let s = svc.replacingOccurrences(of: "'", with: "'\\''")
                return "networksetup -setwebproxy '\(s)' 127.0.0.1 \(portStr) && networksetup -setsecurewebproxy '\(s)' 127.0.0.1 \(portStr) && networksetup -setsocksfirewallproxy '\(s)' 127.0.0.1 \(portStr) && networksetup -setproxybypassdomains '\(s)' \(bypassStr)"
            }.joined(separator: " && ")
            let osa = "do shell script \"\(cmds.replacingOccurrences(of: "\"", with: "\\\""))\" with administrator privileges"
            let r = Self.runWithTimeout("/usr/bin/osascript", args: ["-e", osa], timeoutSec: 25.0)
            allOk = (r.status == 0)
        }

        lock.lock()
        proxyEnabledServices = services
        lock.unlock()

        if allOk {
            emit("[PROXY] macOS System Proxy enabled on \(services.joined(separator: ", ")) (127.0.0.1:\(port))")
        } else {
            emit("[PROXY] System proxy needs permission; local proxy active at 127.0.0.1:\(port)")
        }
        return allOk
    }

    func disableMacSystemProxy() {
        lock.lock()
        var services = proxyEnabledServices
        proxyEnabledServices = []
        lock.unlock()

        if services.isEmpty { return }
        var allOk = true
        for svc in services {
            let r1 = Self.runWithTimeout("/usr/sbin/networksetup", args: ["-setwebproxystate", svc, "off"], timeoutSec: 2.0)
            let r2 = Self.runWithTimeout("/usr/sbin/networksetup", args: ["-setsecurewebproxystate", svc, "off"], timeoutSec: 2.0)
            let r3 = Self.runWithTimeout("/usr/sbin/networksetup", args: ["-setsocksfirewallproxystate", svc, "off"], timeoutSec: 2.0)
            if r1.status != 0 || r2.status != 0 || r3.status != 0 { allOk = false }
        }
        if !allOk {
            let cmds = services.map { svc in
                let s = svc.replacingOccurrences(of: "'", with: "'\\''")
                return "networksetup -setwebproxystate '\(s)' off && networksetup -setsecurewebproxystate '\(s)' off && networksetup -setsocksfirewallproxystate '\(s)' off"
            }.joined(separator: " && ")
            let osa = "do shell script \"\(cmds.replacingOccurrences(of: "\"", with: "\\\""))\" with administrator privileges"
            _ = Self.runWithTimeout("/usr/bin/osascript", args: ["-e", osa], timeoutSec: 15.0)
        }
        emit("[PROXY] macOS System Proxy disabled.")
    }

    // MARK: - Socket, LAN IP & Traffic Utilities

    static func findFreePort(startingAt start: Int) -> Int {
        for p in start..<(start + 300) {
            let sock = Darwin.socket(AF_INET, SOCK_STREAM, 0)
            if sock < 0 { continue }
            defer { Darwin.close(sock) }
            var addr = sockaddr_in()
            addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
            addr.sin_family = sa_family_t(AF_INET)
            addr.sin_port = in_port_t(UInt16(p).bigEndian)
            addr.sin_addr = in_addr(s_addr: inet_addr("127.0.0.1"))
            let res = withUnsafePointer(to: &addr) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                    Darwin.bind(sock, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
                }
            }
            if res == 0 { return p }
        }
        return start
    }

    static func getLanIpAddress() -> String {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return "127.0.0.1" }
        defer { freeifaddrs(ifaddr) }
        var cur: UnsafeMutablePointer<ifaddrs>? = first
        while let ptr = cur {
            let flags = Int32(ptr.pointee.ifa_flags)
            let name = String(cString: ptr.pointee.ifa_name)
            if (flags & IFF_UP) != 0 && (flags & IFF_LOOPBACK) == 0,
               let sa = ptr.pointee.ifa_addr, sa.pointee.sa_family == UInt8(AF_INET),
               name.hasPrefix("en") {
                var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                if getnameinfo(sa, socklen_t(sa.pointee.sa_len), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST) == 0 {
                    let ip = String(cString: host)
                    if !ip.hasPrefix("169.254.") { return ip }
                }
            }
            cur = ptr.pointee.ifa_next
        }
        return "127.0.0.1"
    }

    static func readSystemTrafficBytes() -> (rx: UInt64, tx: UInt64) {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return (0, 0) }
        defer { freeifaddrs(ifaddr) }
        var rx: UInt64 = 0
        var tx: UInt64 = 0
        var cur: UnsafeMutablePointer<ifaddrs>? = first
        while let ptr = cur {
            let name = String(cString: ptr.pointee.ifa_name)
            if name.hasPrefix("en"),
               let sa = ptr.pointee.ifa_addr, sa.pointee.sa_family == UInt8(AF_LINK),
               let data = ptr.pointee.ifa_data {
                let ifData = data.assumingMemoryBound(to: if_data.self).pointee
                rx &+= UInt64(ifData.ifi_ibytes)
                tx &+= UInt64(ifData.ifi_obytes)
            }
            cur = ptr.pointee.ifa_next
        }
        return (rx, tx)
    }
}
