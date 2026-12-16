import Foundation

enum LinkParser {
    static func parseSubscription(_ raw: String) -> [ServerProfile] {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if !text.contains("://"), let decoded = decodeBase64Flexible(text) {
            text = decoded
        }
        var results: [ServerProfile] = []
        for line in text.components(separatedBy: .newlines) {
            let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { continue }
            if let p = parseSingle(trimmed) {
                results.append(p)
            }
        }
        return results
    }

    static func parseSingle(_ uri: String) -> ServerProfile? {
        let lower = uri.lowercased()
        if lower.hasPrefix("vless://") { return parseVless(uri) }
        if lower.hasPrefix("trojan://") { return parseTrojan(uri) }
        if lower.hasPrefix("vmess://") { return parseVmess(uri) }
        if lower.hasPrefix("ss://") { return parseShadowsocks(uri) }
        if lower.hasPrefix("sudoku://") { return parseSudoku(uri) }
        if lower.hasPrefix("ssh://") { return parseSsh(uri) }
        if lower.hasPrefix("aether://") { return parseAether(uri) }
        return nil
    }

    private static func parseAether(_ uri: String) -> ServerProfile? {
        let trimmed = uri.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.lowercased().hasPrefix("aether://") else { return nil }
        let afterScheme = String(trimmed.dropFirst("aether://".count))
        let hashSplit = afterScheme.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false)
        let beforeFrag = String(hashSplit[0])
        let fragName = hashSplit.count > 1 ? String(hashSplit[1]).removingPercentEncoding?.trimmingCharacters(in: .whitespacesAndNewlines) : nil

        let qSplit = beforeFrag.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false)
        let auth = String(qSplit[0]).trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let qRaw = qSplit.count > 1 ? String(qSplit[1]) : ""

        var q: [String: String] = [:]
        for part in qRaw.split(separator: "&") {
            let kv = part.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            if kv.count == 2 {
                let k = (String(kv[0]).removingPercentEncoding ?? String(kv[0])).lowercased()
                let v = (String(kv[1]).removingPercentEncoding ?? String(kv[1]))
                q[k] = v
            }
        }

        var host = "162.159.198.1"
        let tr = (q["transport"] ?? "h3").lowercased() == "h2" ? "h2" : "h3"
        var port = tr == "h2" ? 443 : 8443
        if !auth.isEmpty {
            if auth.hasPrefix("["), let close = auth.firstIndex(of: "]") {
                host = String(auth[auth.index(after: auth.startIndex)..<close])
                let tail = String(auth[auth.index(after: close)...])
                if tail.hasPrefix(":"), let p = Int(tail.dropFirst()) { port = p }
            } else if let colon = auth.lastIndex(of: ":"), let p = Int(auth[auth.index(after: colon)...]) {
                host = String(auth[..<colon])
                port = p
            } else {
                host = auth
            }
        }

        let proto = (q["protocol"] ?? "masque").lowercased()
        let psiphon = (q["psiphon"] ?? "off").lowercased()
        let region = (q["region"] ?? "").uppercased()
        let fallbackName = region.count == 2 ? "Aether (\(region))" : "Aether MASQUE"
        let uriWithoutFrag = "aether://\(beforeFrag)"
        return ServerProfile(
            id: stableId(uri),
            name: (fragName?.isEmpty == false ? fragName! : fallbackName),
            countryCode: region.count == 2 ? region : "GL",
            rawUri: uri,
            protocolType: "aether",
            address: host.isEmpty ? "162.159.198.1" : host,
            port: port,
            uuidOrPassword: uriWithoutFrag,
            network: tr,
            security: psiphon != "off" ? "\(proto)+psiphon" : proto,
            sni: (q["sni"]?.isEmpty == false ? q["sni"]! : "www.chess.com")
        )
    }

    private static func parseSsh(_ uri: String) -> ServerProfile? {
        guard let comps = URLComponents(string: uri),
              let host = comps.host, !host.isEmpty else { return nil }
        let port = comps.port ?? 22
        let user = comps.user?.removingPercentEncoding ?? "root"
        let pass = comps.password?.removingPercentEncoding ?? ""
        let q = Dictionary(uniqueKeysWithValues: (comps.queryItems ?? []).map { ($0.name.lowercased(), $0.value ?? "") })
        let trRaw = (q["transport"] ?? "direct").lowercased()
        let transport = ["direct", "ws", "wss"].contains(trRaw) ? trRaw : "direct"
        let wsPath = (q["path"]?.isEmpty == false ? q["path"]! : "/ssh-ws")
        let sni = (q["sni"]?.isEmpty == false ? q["sni"]! : host)
        let name = comps.fragment?.removingPercentEncoding?.trimmingCharacters(in: .whitespacesAndNewlines)
        return ServerProfile(
            id: stableId(uri),
            name: (name?.isEmpty == false ? name! : "SSH (\(host))"),
            rawUri: uri,
            protocolType: "ssh",
            address: host,
            port: port,
            uuidOrPassword: pass,
            network: transport,
            security: transport == "wss" ? "tls" : "none",
            sni: sni,
            path: wsPath,
            method: user.isEmpty ? "root" : user
        )
    }

    private static func parseVless(_ uri: String) -> ServerProfile? {
        guard let comps = URLComponents(string: uri),
              let host = comps.host, !host.isEmpty else { return nil }
        let port = comps.port ?? 443
        let uuid = comps.user ?? ""
        guard !uuid.isEmpty else { return nil }
        let q = Dictionary(uniqueKeysWithValues: (comps.queryItems ?? []).map { ($0.name.lowercased(), $0.value ?? "") })
        let name = comps.fragment?.removingPercentEncoding?.trimmingCharacters(in: .whitespacesAndNewlines)
        return ServerProfile(
            id: stableId(uri),
            name: (name?.isEmpty == false ? name! : host),
            rawUri: uri,
            protocolType: "vless",
            address: host,
            port: port,
            uuidOrPassword: uuid,
            network: (q["type"]?.isEmpty == false ? q["type"]! : "tcp").lowercased(),
            security: (q["security"]?.isEmpty == false ? q["security"]! : "none").lowercased(),
            sni: q["sni"] ?? "",
            publicKey: q["pbk"] ?? "",
            shortId: q["sid"] ?? "",
            fingerprint: (q["fp"]?.isEmpty == false ? q["fp"]! : "chrome"),
            path: q["path"] ?? "",
            hostHeader: q["host"] ?? "",
            flow: q["flow"] ?? "",
            method: (q["encryption"]?.isEmpty == false ? q["encryption"]! : "none"),
            mode: (q["mode"]?.isEmpty == false ? q["mode"]! : "auto")
        )
    }

    private static func parseTrojan(_ uri: String) -> ServerProfile? {
        guard let comps = URLComponents(string: uri),
              let host = comps.host, !host.isEmpty else { return nil }
        let port = comps.port ?? 443
        let pass = comps.user ?? ""
        guard !pass.isEmpty else { return nil }
        let q = Dictionary(uniqueKeysWithValues: (comps.queryItems ?? []).map { ($0.name.lowercased(), $0.value ?? "") })
        let name = comps.fragment?.removingPercentEncoding?.trimmingCharacters(in: .whitespacesAndNewlines)
        return ServerProfile(
            id: stableId(uri),
            name: (name?.isEmpty == false ? name! : host),
            rawUri: uri,
            protocolType: "trojan",
            address: host,
            port: port,
            uuidOrPassword: pass,
            network: (q["type"]?.isEmpty == false ? q["type"]! : "tcp").lowercased(),
            security: (q["security"]?.isEmpty == false ? q["security"]! : "tls").lowercased(),
            sni: q["sni"] ?? host,
            fingerprint: (q["fp"]?.isEmpty == false ? q["fp"]! : "chrome"),
            path: q["path"] ?? "",
            hostHeader: q["host"] ?? ""
        )
    }

    private static func parseVmess(_ uri: String) -> ServerProfile? {
        let b64 = String(uri.dropFirst("vmess://".count))
        guard let jsonStr = decodeBase64Flexible(b64),
              let data = jsonStr.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        let addr = (obj["add"] as? String) ?? ""
        let id = (obj["id"] as? String) ?? ""
        guard !addr.isEmpty, !id.isEmpty else { return nil }
        let port = Int("\(obj["port"] ?? "443")") ?? 443
        let ps = (obj["ps"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        return ServerProfile(
            id: stableId(uri),
            name: (ps?.isEmpty == false ? ps! : addr),
            rawUri: uri,
            protocolType: "vmess",
            address: addr,
            port: port,
            uuidOrPassword: id,
            network: ((obj["net"] as? String) ?? "tcp").lowercased(),
            security: ((obj["tls"] as? String) ?? "none").lowercased(),
            sni: (obj["sni"] as? String) ?? "",
            path: (obj["path"] as? String) ?? "",
            hostHeader: (obj["host"] as? String) ?? "",
            method: (obj["scy"] as? String) ?? "auto"
        )
    }

    private static func parseShadowsocks(_ uri: String) -> ServerProfile? {
        guard let comps = URLComponents(string: uri),
              let host = comps.host, !host.isEmpty else { return nil }
        let port = comps.port ?? 8388
        var method = "aes-256-gcm"
        var password = comps.password ?? ""
        if let user = comps.user {
            if password.isEmpty, let dec = decodeBase64Flexible(user), dec.contains(":") {
                let parts = dec.split(separator: ":", maxSplits: 1)
                method = String(parts[0])
                password = String(parts[1])
            } else {
                method = user
            }
        }
        guard !password.isEmpty else { return nil }
        let name = comps.fragment?.removingPercentEncoding?.trimmingCharacters(in: .whitespacesAndNewlines)
        return ServerProfile(
            id: stableId(uri),
            name: (name?.isEmpty == false ? name! : host),
            rawUri: uri,
            protocolType: "shadowsocks",
            address: host,
            port: port,
            uuidOrPassword: password,
            method: method
        )
    }

    private static func parseSudoku(_ uri: String) -> ServerProfile? {
        let rawBody = String(uri.dropFirst("sudoku://".count))
        let parts = rawBody.split(separator: "#", maxSplits: 1)
        let b64 = String(parts[0])
        let fragName = parts.count > 1 ? String(parts[1]).removingPercentEncoding : nil
        guard let jsonStr = decodeBase64Flexible(b64),
              let data = jsonStr.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        let host = (obj["h"] as? String) ?? ""
        let port = Int("\(obj["p"] ?? "443")") ?? 443
        guard !host.isEmpty else { return nil }
        return ServerProfile(
            id: stableId(uri),
            name: (fragName?.isEmpty == false ? fragName! : "SUDOKU • \(host)"),
            rawUri: uri,
            protocolType: "sudoku",
            address: host,
            port: port,
            uuidOrPassword: (obj["k"] as? String) ?? ""
        )
    }

    static func decodeBase64Flexible(_ s: String) -> String? {
        var str = s.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        let rem = str.count % 4
        if rem > 0 { str += String(repeating: "=", count: 4 - rem) }
        guard let data = Data(base64Encoded: str) else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func stableId(_ s: String) -> String {
        var hash: UInt64 = 5381
        for byte in s.utf8 { hash = ((hash << 5) &+ hash) &+ UInt64(byte) }
        return String(format: "%016llx", hash)
    }
}
