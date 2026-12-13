import Foundation

enum BackendApi {
    static let baseUrl = "https://api.itcenter.blog"

    static func signIn(username: String, password: String, deviceId: String, deviceCode: String) async throws -> (token: String, profiles: [ServerProfile], quota: AccountQuota) {
        let url = URL(string: "\(baseUrl)/api/v1/auth/login")!
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let body: [String: Any] = [
            "username": username.trimmingCharacters(in: .whitespacesAndNewlines),
            "password": password,
            "device_id": deviceId,
            "device_code": deviceCode,
            "platform": "macos",
            "app_version": "4.1.0",
            "version_code": 410,
            "device_model": ProcessInfo.processInfo.hostName
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, resp) = try await URLSession.shared.data(for: req)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        let obj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
        if status < 200 || status >= 300 {
            let detail = (obj["detail"] as? String) ?? (obj["message"] as? String) ?? "خطا در ورود (کد \(status))"
            throw NSError(domain: "SeyyedApi", code: status, userInfo: [NSLocalizedDescriptionKey: detail])
        }
        let token = (obj["session_token"] as? String) ?? (obj["token"] as? String) ?? ""
        if token.isEmpty {
            throw NSError(domain: "SeyyedApi", code: -1, userInfo: [NSLocalizedDescriptionKey: "توکن نامعتبر دریافت شد"])
        }
        let synced = try await syncSubscription(token: token, deviceId: deviceId, deviceCode: deviceCode)
        return (token, synced.profiles, synced.quota)
    }

    static func syncSubscription(token: String, deviceId: String, deviceCode: String) async throws -> (profiles: [ServerProfile], quota: AccountQuota) {
        let url = URL(string: "\(baseUrl)/api/v1/client/sync")!
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        let body: [String: Any] = [
            "device_id": deviceId,
            "device_code": deviceCode,
            "platform": "macos",
            "app_version": "4.1.0",
            "version_code": 410
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, resp) = try await URLSession.shared.data(for: req)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        let obj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
        if status < 200 || status >= 300 {
            let detail = (obj["detail"] as? String) ?? "خطا در همگام‌سازی (\(status))"
            throw NSError(domain: "SeyyedApi", code: status, userInfo: [NSLocalizedDescriptionKey: detail])
        }

        var profiles: [ServerProfile] = []
        if let links = obj["links"] as? [String] {
            for link in links {
                if let p = LinkParser.parseSingle(link) { profiles.append(p) }
            }
        } else if let raw = obj["subscription_raw"] as? String {
            profiles = LinkParser.parseSubscription(raw)
        }

        var quota = AccountQuota()
        quota.username = (obj["username"] as? String) ?? ""
        if let q = obj["quota"] as? [String: Any] {
            quota.usedBytes = (q["used_bytes"] as? Int64) ?? Int64((q["used_bytes"] as? Int) ?? 0)
            quota.totalBytes = (q["total_bytes"] as? Int64) ?? Int64((q["total_bytes"] as? Int) ?? 0)
            quota.remainingDays = (q["remaining_days"] as? Int) ?? 0
            quota.isExpired = (q["is_expired"] as? Bool) ?? false
        }
        return (profiles, quota)
    }

    static func detectIsp() async -> (key: String, nameFa: String, ip: String) {
        guard let url = URL(string: "\(baseUrl)/api/v1/client/my-ip") else { return ("", "نامشخص", "") }
        do {
            var req = URLRequest(url: url)
            req.timeoutInterval = 5
            let (data, _) = try await URLSession.shared.data(for: req)
            if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                let ip = (obj["ip"] as? String) ?? ""
                let isp = (obj["isp"] as? String) ?? (obj["provider"] as? String) ?? ""
                return (isp.lowercased(), isp.isEmpty ? "نامشخص" : isp, ip)
            }
        } catch {}
        return ("", "نامشخص", "")
    }
}
