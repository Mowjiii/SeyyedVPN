import Foundation
import CryptoKit

struct SyncApiResponse {
    var sessionToken: String
    var account: AccountQuota
    var profiles: [ServerProfile]
    var serversRev: Int64
    var announcements: [AnnouncementItem]
}

enum BackendApi {
    static let baseUrl = "https://api.itcenter.blog"

    static func hardwareDeviceCode(from deviceId: String) -> String {
        let digest = SHA256.hash(data: Data("seyyed-mac-hw|\(deviceId)".utf8))
        let alphabet = Array("ABCDEFGHJKLMNPQRSTUVWXYZ23456789")
        let bytes = Array(digest)
        var code = "SVPN-MAC-"
        for i in 0..<10 {
            code.append(alphabet[Int(bytes[i]) % alphabet.count])
        }
        return code
    }

    static var macModelName: String {
        var size = 0
        sysctlbyname("hw.model", nil, &size, nil, 0)
        if size > 0 {
            var buf = [CChar](repeating: 0, count: size)
            sysctlbyname("hw.model", &buf, &size, nil, 0)
            let s = String(cString: buf).trimmingCharacters(in: .whitespacesAndNewlines)
            if !s.isEmpty { return s }
        }
        return "Apple Mac"
    }

    static var macOsSummary: String {
        let v = ProcessInfo.processInfo.operatingSystemVersion
        return "macOS \(v.majorVersion).\(v.minorVersion).\(v.patchVersion)"
    }

    private static func attachHeaders(_ req: inout URLRequest, token: String?, deviceId: String, deviceCode: String, ispId: String = "", activeServerKey: String = "") {
        if let t = token, !t.isEmpty {
            req.setValue("Bearer \(t)", forHTTPHeaderField: "Authorization")
        }
        req.setValue("Seyyed-macOS/\(BuildSecrets.versionName)", forHTTPHeaderField: "User-Agent")
        req.setValue(deviceId, forHTTPHeaderField: "X-Device-Id")
        req.setValue(deviceCode, forHTTPHeaderField: "X-Device-Code")
        req.setValue(macModelName.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "Mac", forHTTPHeaderField: "X-Device-Model")
        req.setValue(macOsSummary.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "macOS", forHTTPHeaderField: "X-Os-Version")
        req.setValue(BuildSecrets.versionName, forHTTPHeaderField: "X-App-Version")
        req.setValue("\(BuildSecrets.versionCode)", forHTTPHeaderField: "X-App-Build")
        if !ispId.isEmpty { req.setValue(ispId, forHTTPHeaderField: "X-Isp-Id") }
        if !activeServerKey.isEmpty { req.setValue(activeServerKey, forHTTPHeaderField: "X-Active-Server-Key") }
    }

    static func decryptLockedServers(encryptedBase64: String, sessionToken: String, deviceId: String) -> [ServerProfile] {
        guard !encryptedBase64.isEmpty,
              let blob = Data(base64Encoded: encryptedBase64),
              blob.count >= 28 else { return [] }

        let keyMaterial = "\(BuildSecrets.transportPepper):\(sessionToken):\(deviceId)"
        let keyHash = SHA256.hash(data: Data(keyMaterial.utf8))
        let symKey = SymmetricKey(data: keyHash)

        let nonceData = blob.prefix(12)
        let tagData = blob.suffix(16)
        let cipherData = blob.subdata(in: 12..<(blob.count - 16))

        guard let nonce = try? AES.GCM.Nonce(data: nonceData),
              let sealedBox = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: cipherData, tag: tagData),
              let plainData = try? AES.GCM.open(sealedBox, using: symKey),
              let json = try? JSONSerialization.jsonObject(with: plainData) as? [String: Any],
              let links = json["links"] as? [String] else {
            return []
        }

        let metaArr = json["servers_meta"] as? [[String: Any]] ?? []
        var profiles: [ServerProfile] = []
        var seenIds = Set<String>()
        for (idx, link) in links.enumerated() {
            guard var p = LinkParser.parseSingle(link) else { continue }
            if idx < metaArr.count {
                let m = metaArr[idx]
                if let sk = m["server_key"] as? String, !sk.isEmpty {
                    p.serverKey = sk
                    p.id = LinkParser.stableId("sk:\(sk)|\(link)")
                }
                if let cc = m["country_code"] as? String, !cc.isEmpty { p.countryCode = cc.uppercased() }
                if let fa = m["name_fa"] as? String, !fa.isEmpty { p.customNameFa = fa }
                if let en = m["name_en"] as? String, !en.isEmpty { p.customNameEn = en }
                if let tm = m["traffic_multiplier"] as? Double, tm >= 0 { p.trafficMultiplier = tm }
                else if let tmNum = m["traffic_multiplier"] as? NSNumber, tmNum.doubleValue >= 0 { p.trafficMultiplier = tmNum.doubleValue }
            }
            if !seenIds.insert(p.id).inserted {
                p.id = LinkParser.stableId("\(p.id)|\(idx)")
                seenIds.insert(p.id)
            }
            p.isLocked = true
            profiles.append(p)
        }
        return profiles
    }

    private static func parseSyncResponse(_ data: Data, fallbackToken: String, deviceId: String) throws -> SyncApiResponse {
        let obj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
        let token = (obj["session_token"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? fallbackToken
        let enc = (obj["encrypted_payload"] as? String) ?? ""
        let serversRev = (obj["servers_rev"] as? Int64) ?? Int64((obj["servers_rev"] as? Int) ?? 0)

        var acc = AccountQuota()
        if let a = obj["account"] as? [String: Any] {
            acc.appUsername = (a["app_username"] as? String) ?? ""
            acc.pgUsername = (a["pg_username"] as? String) ?? ""
            acc.status = (a["status"] as? String) ?? "active"
            acc.usedBytes = (a["used_bytes"] as? Int64) ?? Int64((a["used_bytes"] as? Int) ?? 0)
            acc.totalBytes = (a["total_bytes"] as? Int64) ?? Int64((a["total_bytes"] as? Int) ?? 0)
            acc.expireUnix = (a["expire_unix"] as? Int64) ?? Int64((a["expire_unix"] as? Int) ?? 0)
            acc.maxDevices = (a["max_devices"] as? Int) ?? 3
            acc.isSubUser = (a["is_sub_user"] as? Bool) ?? false
            acc.canManageSubUsers = (a["can_manage_sub_users"] as? Bool) ?? !acc.isSubUser
            acc.maxSubUsers = (a["max_sub_users"] as? Int) ?? 3
            acc.activeSubUsersCount = (a["active_sub_users_count"] as? Int) ?? 0
            acc.adblockEnabled = (a["adblock_enabled"] as? Bool) ?? false
            acc.familySafeEnabled = (a["family_safe_enabled"] as? Bool) ?? false
            acc.subUrl = (a["sub_url"] as? String) ?? ""
        }

        var announcements: [AnnouncementItem] = []
        if let anns = obj["announcements"] as? [[String: Any]] {
            for item in anns {
                announcements.append(AnnouncementItem(
                    id: (item["id"] as? Int) ?? 0,
                    titleFa: (item["title_fa"] as? String) ?? "",
                    titleEn: (item["title_en"] as? String) ?? "",
                    bodyFa: (item["body_fa"] as? String) ?? "",
                    bodyEn: (item["body_en"] as? String) ?? ""
                ))
            }
        }

        let profiles = decryptLockedServers(encryptedBase64: enc, sessionToken: token, deviceId: deviceId)
        return SyncApiResponse(sessionToken: token, account: acc, profiles: profiles, serversRev: serversRev, announcements: announcements)
    }

    static func login(username: String, password: String, deviceId: String, deviceCode: String) async throws -> SyncApiResponse {
        var req = URLRequest(url: URL(string: "\(baseUrl)/api/v1/auth/login")!)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let body: [String: Any] = [
            "username": username.trimmingCharacters(in: .whitespacesAndNewlines),
            "password": password,
            "device_id": deviceId,
            "device_code": deviceCode,
            "device_name": Host.current().localizedName ?? "Mac",
            "device_model": macModelName,
            "os_version": macOsSummary,
            "app_version": BuildSecrets.versionName,
            "app_version_code": BuildSecrets.versionCode,
            "platform": "macos"
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if code < 200 || code >= 300 {
            let errObj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
            let msg = (errObj["detail"] as? String) ?? (errObj["message"] as? String) ?? "خطا در ورود (کد \(code))"
            throw NSError(domain: "SeyyedApi", code: code, userInfo: [NSLocalizedDescriptionKey: msg])
        }
        return try parseSyncResponse(data, fallbackToken: "", deviceId: deviceId)
    }

    static func completeSignUp(subUrl: String, username: String, password: String, deviceId: String, deviceCode: String) async throws -> SyncApiResponse {
        var req = URLRequest(url: URL(string: "\(baseUrl)/api/v1/auth/sub/complete")!)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let body: [String: Any] = [
            "sub_url": subUrl.trimmingCharacters(in: .whitespacesAndNewlines),
            "mode": "register",
            "username": username.trimmingCharacters(in: .whitespacesAndNewlines),
            "password": password,
            "device_id": deviceId,
            "device_code": deviceCode,
            "device_name": Host.current().localizedName ?? "Mac",
            "device_model": macModelName,
            "os_version": macOsSummary,
            "app_version": BuildSecrets.versionName,
            "app_version_code": BuildSecrets.versionCode,
            "platform": "macos"
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if code < 200 || code >= 300 {
            let errObj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
            let msg = (errObj["detail"] as? String) ?? "خطا در ثبت‌نام (کد \(code))"
            throw NSError(domain: "SeyyedApi", code: code, userInfo: [NSLocalizedDescriptionKey: msg])
        }
        return try parseSyncResponse(data, fallbackToken: "", deviceId: deviceId)
    }

    static func syncSession(token: String, deviceId: String, deviceCode: String, forceFresh: Bool = true) async throws -> SyncApiResponse {
        var req = URLRequest(url: URL(string: "\(baseUrl)/api/v1/client/sync")!)
        req.httpMethod = "POST"
        attachHeaders(&req, token: token, deviceId: deviceId, deviceCode: deviceCode)
        req.setValue(forceFresh ? "1" : "0", forHTTPHeaderField: "X-Force-Refresh")
        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if code < 200 || code >= 300 {
            let errObj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
            let msg = (errObj["detail"] as? String) ?? "خطا در همگام‌سازی (\(code))"
            throw NSError(domain: "SeyyedApi", code: code, userInfo: [NSLocalizedDescriptionKey: msg])
        }
        return try parseSyncResponse(data, fallbackToken: token, deviceId: deviceId)
    }

    static func logout(token: String, deviceId: String, deviceCode: String) async {
        var req = URLRequest(url: URL(string: "\(baseUrl)/api/v1/auth/logout")!)
        req.httpMethod = "POST"
        attachHeaders(&req, token: token, deviceId: deviceId, deviceCode: deviceCode)
        _ = try? await URLSession.shared.data(for: req)
    }

    static func updateAccountCredentials(token: String, deviceId: String, deviceCode: String, currentPassword: String, newUsername: String, newPassword: String) async throws -> String {
        var req = URLRequest(url: URL(string: "\(baseUrl)/api/v1/client/account/credentials")!)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        attachHeaders(&req, token: token, deviceId: deviceId, deviceCode: deviceCode)
        let body: [String: Any] = [
            "current_password": currentPassword,
            "new_username": newUsername.trimmingCharacters(in: .whitespacesAndNewlines),
            "new_password": newPassword
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        let obj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
        if code < 200 || code >= 300 {
            throw NSError(domain: "SeyyedApi", code: code, userInfo: [NSLocalizedDescriptionKey: (obj["detail"] as? String) ?? "خطا در بروزرسانی اطلاعات (\(code))"])
        }
        return (obj["app_username"] as? String) ?? newUsername
    }

    static func sendHeartbeat(token: String, deviceId: String, deviceCode: String, ispId: String, activeServerKey: String, downDelta: Int64 = 0, upDelta: Int64 = 0) async -> (shouldKick: Bool, reason: String) {
        var req = URLRequest(url: URL(string: "\(baseUrl)/api/v1/client/heartbeat?down_delta=\(downDelta)&up_delta=\(upDelta)")!)
        req.httpMethod = "GET"
        attachHeaders(&req, token: token, deviceId: deviceId, deviceCode: deviceCode, ispId: ispId, activeServerKey: activeServerKey)
        do {
            let (data, resp) = try await URLSession.shared.data(for: req)
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            if code == 401 || code == 403 {
                let obj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
                return (true, (obj["detail"] as? String) ?? "نشست منقضی شد")
            }
        } catch {}
        return (false, "")
    }

    static func detectIsp() async -> (key: String, nameFa: String, ip: String) {
        guard let url = URL(string: "\(baseUrl)/api/v1/client/my-ip") else { return ("", "نامشخص", "") }
        do {
            var req = URLRequest(url: url)
            req.timeoutInterval = 5
            let (data, _) = try await URLSession.shared.data(for: req)
            if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                let ip = (obj["ip"] as? String) ?? ""
                let ispId = (obj["isp_id"] as? String) ?? (obj["provider_key"] as? String) ?? ""
                let nameFa = (obj["isp_fa"] as? String) ?? (obj["provider_fa"] as? String) ?? (obj["isp"] as? String) ?? ""
                return (ispId.isEmpty ? nameFa.lowercased() : ispId.lowercased(), nameFa.isEmpty ? "نامشخص" : nameFa, ip)
            }
        } catch {}
        return ("", "نامشخص", "")
    }

    private static func parseRadarIsp(_ item: [String: Any], isUser: Bool) -> RadarIspSummary {
        var routes: [RadarRouteMetric] = []
        if let rArr = item["routes"] as? [[String: Any]] {
            for r in rArr {
                routes.append(RadarRouteMetric(
                    routeKey: (r["route_key"] as? String) ?? "",
                    titleFa: (r["title_fa"] as? String) ?? "",
                    titleEn: (r["title_en"] as? String) ?? "",
                    successRate: (r["success_rate"] as? Int) ?? Int((r["success_rate"] as? Double) ?? 0),
                    okCount: (r["ok_count"] as? Int) ?? 0,
                    totalCount: (r["total_count"] as? Int) ?? 0,
                    uniqueDevices: (r["unique_devices"] as? Int) ?? 0,
                    lastOkFa: (r["last_ok_fa"] as? String) ?? "",
                    lastOkEn: (r["last_ok_en"] as? String) ?? "",
                    sufficient: (r["sufficient"] as? Bool) ?? false,
                    recommended: (r["recommended"] as? Bool) ?? false
                ))
            }
        }
        return RadarIspSummary(
            ispId: (item["isp_id"] as? String) ?? "",
            nameFa: (item["name_fa"] as? String) ?? "",
            nameEn: (item["name_en"] as? String) ?? "",
            onlineCount: (item["online_now"] as? Int) ?? (item["online_count"] as? Int) ?? 0,
            isUserIsp: isUser,
            recommendedRouteKey: (item["recommended_route_key"] as? String) ?? "",
            routes: routes,
            topLinks: []
        )
    }

    static func fetchLiveRadar(token: String, deviceId: String, deviceCode: String, ispId: String) async -> (totalOnline: Int, topIspFa: String, isps: [RadarIspSummary]) {
        let q = ispId.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        var req = URLRequest(url: URL(string: "\(baseUrl)/api/v1/client/route-radar?isp_id=\(q)&window=15m")!)
        req.httpMethod = "GET"
        attachHeaders(&req, token: token, deviceId: deviceId, deviceCode: deviceCode, ispId: ispId)
        do {
            let (data, _) = try await URLSession.shared.data(for: req)
            if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                let total = (obj["total_online"] as? Int) ?? (obj["total_online_now"] as? Int) ?? 0
                let topFa = (obj["top_isp_fa"] as? String) ?? ""
                var list: [RadarIspSummary] = []
                if let userIsp = obj["user_isp"] as? [String: Any] {
                    list.append(parseRadarIsp(userIsp, isUser: true))
                }
                if let others = obj["other_isps"] as? [[String: Any]] {
                    for item in others {
                        let parsed = parseRadarIsp(item, isUser: false)
                        if !list.contains(where: { $0.ispId == parsed.ispId }) {
                            list.append(parsed)
                        }
                    }
                }
                return (total, topFa, list)
            }
        } catch {}
        return (0, "", [])
    }

    static func fetchCloudUsage(token: String, deviceId: String, deviceCode: String) async -> CloudUsageOverview? {
        var req = URLRequest(url: URL(string: "\(baseUrl)/api/v1/client/usage-overview")!)
        req.httpMethod = "GET"
        attachHeaders(&req, token: token, deviceId: deviceId, deviceCode: deviceCode)
        do {
            let (data, _) = try await URLSession.shared.data(for: req)
            guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
            var dto = CloudUsageOverview()
            dto.isSubUser = (obj["is_sub_user"] as? Bool) ?? false
            dto.username = (obj["username"] as? String) ?? ""
            dto.quotaBytes = (obj["quota_bytes"] as? Int64) ?? Int64((obj["quota_bytes"] as? Int) ?? 0)
            dto.usedBytes = (obj["used_bytes"] as? Int64) ?? Int64((obj["used_bytes"] as? Int) ?? 0)
            if let plats = obj["platforms"] as? [String: Any] {
                if let a = plats["android"] as? [String: Any] { dto.androidTotalBytes = Int64((a["total_bytes"] as? Int) ?? 0) }
                if let w = plats["windows"] as? [String: Any] { dto.windowsTotalBytes = Int64((w["total_bytes"] as? Int) ?? 0) }
                if let c = plats["combined"] as? [String: Any] { dto.combinedTotalBytes = Int64((c["total_bytes"] as? Int) ?? 0) }
            }
            if let devs = obj["my_devices"] as? [[String: Any]] {
                for d in devs {
                    dto.myDevices.append(CloudDeviceUsage(
                        deviceCode: (d["device_code"] as? String) ?? "",
                        platform: (d["platform"] as? String) ?? "",
                        deviceModel: (d["device_model"] as? String) ?? "",
                        osVersion: (d["os_version"] as? String) ?? "",
                        downBytes: Int64((d["down_bytes"] as? Int) ?? 0),
                        upBytes: Int64((d["up_bytes"] as? Int) ?? 0),
                        totalBytes: Int64((d["total_bytes"] as? Int) ?? 0),
                        isOnlineNow: (d["is_online_now"] as? Bool) ?? false,
                        isCurrentDevice: (d["is_current_device"] as? Bool) ?? false
                    ))
                }
            }
            return dto
        } catch { return nil }
    }

    static func fetchSubUsers(token: String, deviceId: String, deviceCode: String) async throws -> SubUsersOverview {
        var req = URLRequest(url: URL(string: "\(baseUrl)/api/v1/client/sub-users")!)
        req.httpMethod = "GET"
        attachHeaders(&req, token: token, deviceId: deviceId, deviceCode: deviceCode)
        let (data, _) = try await URLSession.shared.data(for: req)
        return parseSubUsersOverview(data)
    }

    static func createSubUser(token: String, deviceId: String, deviceCode: String, username: String, password: String, quotaGb: Double, adblock: Bool, familySafe: Bool) async throws -> SubUsersOverview {
        var req = URLRequest(url: URL(string: "\(baseUrl)/api/v1/client/sub-users/create")!)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        attachHeaders(&req, token: token, deviceId: deviceId, deviceCode: deviceCode)
        let body: [String: Any] = [
            "username": username.trimmingCharacters(in: .whitespacesAndNewlines),
            "password": password,
            "quota_gb": quotaGb,
            "adblock_enabled": adblock,
            "family_safe_enabled": familySafe
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if code < 200 || code >= 300 {
            let errObj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
            throw NSError(domain: "SeyyedApi", code: code, userInfo: [NSLocalizedDescriptionKey: (errObj["detail"] as? String) ?? "خطا در ساخت کاربر"])
        }
        return parseSubUsersOverview(data)
    }

    static func deleteSubUser(token: String, deviceId: String, deviceCode: String, subId: Int) async throws -> SubUsersOverview {
        var req = URLRequest(url: URL(string: "\(baseUrl)/api/v1/client/sub-users/\(subId)")!)
        req.httpMethod = "DELETE"
        attachHeaders(&req, token: token, deviceId: deviceId, deviceCode: deviceCode)
        let (data, _) = try await URLSession.shared.data(for: req)
        return parseSubUsersOverview(data)
    }

    static func toggleBlockSubUser(token: String, deviceId: String, deviceCode: String, subId: Int) async throws -> SubUsersOverview {
        var req = URLRequest(url: URL(string: "\(baseUrl)/api/v1/client/sub-users/\(subId)/toggle-block")!)
        req.httpMethod = "POST"
        attachHeaders(&req, token: token, deviceId: deviceId, deviceCode: deviceCode)
        let (data, _) = try await URLSession.shared.data(for: req)
        return parseSubUsersOverview(data)
    }

    private static func parseSubUsersOverview(_ data: Data) -> SubUsersOverview {
        var ov = SubUsersOverview()
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return ov }
        ov.maxSubUsers = (obj["max_sub_users"] as? Int) ?? 3
        ov.activeSubUsersCount = (obj["active_sub_users_count"] as? Int) ?? 0
        ov.rawPlanTotalBytes = Int64((obj["raw_plan_total_bytes"] as? Int) ?? 0)
        ov.rawPlanUsedBytes = Int64((obj["raw_plan_used_bytes"] as? Int) ?? 0)
        ov.ownerEffectiveTotalBytes = Int64((obj["owner_effective_total_bytes"] as? Int) ?? 0)
        ov.ownerPersonalUsedBytes = Int64((obj["owner_personal_used_bytes"] as? Int) ?? 0)
        ov.allocatedToSubsBytes = Int64((obj["allocated_to_subs_bytes"] as? Int) ?? 0)
        ov.maxAllocatableNewBytes = Int64((obj["max_allocatable_new_bytes"] as? Int) ?? 0)
        if let arr = obj["sub_users"] as? [[String: Any]] {
            for item in arr {
                var dev: SubUserActiveDevice? = nil
                if let d = item["active_device"] as? [String: Any] {
                    dev = SubUserActiveDevice(
                        deviceCode: (d["device_code"] as? String) ?? "",
                        deviceModel: (d["device_model"] as? String) ?? "",
                        platform: (d["platform"] as? String) ?? "",
                        appVersion: (d["app_version"] as? String) ?? "",
                        isOnlineNow: (d["is_online_now"] as? Bool) ?? false
                    )
                }
                ov.subUsers.append(SubUserItem(
                    id: (item["id"] as? Int) ?? 0,
                    username: (item["username"] as? String) ?? "",
                    note: (item["note"] as? String) ?? "",
                    quotaBytes: Int64((item["quota_bytes"] as? Int) ?? 0),
                    usedBytes: Int64((item["used_bytes"] as? Int) ?? 0),
                    isBlocked: (item["is_blocked"] as? Bool) ?? false,
                    adblockEnabled: (item["adblock_enabled"] as? Bool) ?? false,
                    familySafeEnabled: (item["family_safe_enabled"] as? Bool) ?? false,
                    activeDevice: dev
                ))
            }
        }
        return ov
    }

    static func registerWarpAccount() async throws -> WarpAccount {
        let privKey = Curve25519.KeyAgreement.PrivateKey()
        let pubB64 = privKey.publicKey.rawRepresentation.base64EncodedString()
        let privB64 = privKey.rawRepresentation.base64EncodedString()

        // 1) Primary: Seyyed backend relay (bypasses Iranian ISP SNI block on api.cloudflareclient.com; private key stays local!)
        if let relayUrl = URL(string: "\(baseUrl)/api/v1/warp/register") {
            var req = URLRequest(url: relayUrl)
            req.httpMethod = "POST"
            req.timeoutInterval = 12
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.setValue("Seyyed-macOS/\(BuildSecrets.versionName)", forHTTPHeaderField: "User-Agent")
            req.httpBody = try? JSONSerialization.data(withJSONObject: ["public_key": pubB64])
            if let (data, resp) = try? await URLSession.shared.data(for: req),
               let http = resp as? HTTPURLResponse, http.statusCode >= 200 && http.statusCode < 300,
               let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               (obj["ok"] as? Bool) == true {
                var acc = WarpAccount(privateKey: privB64)
                if let ppk = obj["peer_public_key"] as? String, !ppk.isEmpty { acc.peerPublicKey = ppk }
                if let v4 = obj["v4"] as? String, !v4.isEmpty { acc.addressV4 = v4.contains("/") ? v4 : "\(v4)/32" }
                if let v6 = obj["v6"] as? String, !v6.isEmpty { acc.addressV6 = v6.contains("/") ? v6 : "\(v6)/128" }
                let host = (obj["endpoint_host"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "188.114.98.224"
                let port = (obj["endpoint_port"] as? Int) ?? 500
                acc.endpoint = "\(host):\(port)"
                if let resArr = obj["reserved"] as? [Int], resArr.count >= 3 {
                    acc.reserved = Array(resArr.prefix(3))
                }
                return acc
            }
        }

        // 2) Direct Cloudflare fallback (outside Iran)
        var req = URLRequest(url: URL(string: "https://api.cloudflareclient.com/v0a2158/reg")!)
        req.httpMethod = "POST"
        req.timeoutInterval = 8
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("okhttp/3.12.1", forHTTPHeaderField: "User-Agent")
        let body: [String: Any] = ["key": pubB64, "install_id": "", "fcm_token": "", "tos": ISO8601DateFormatter().string(from: Date()), "type": "Android", "locale": "en_US"]
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard code >= 200 && code < 300,
              var obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw NSError(domain: "SeyyedWarp", code: code, userInfo: [NSLocalizedDescriptionKey: "ثبت کلید WARP ناموفق بود (HTTP \(code))"])
        }
        if let regId = obj["id"] as? String, let regTok = obj["token"] as? String, !regId.isEmpty, !regTok.isEmpty,
           let patchUrl = URL(string: "https://api.cloudflareclient.com/v0a2158/reg/\(regId)") {
            var pReq = URLRequest(url: patchUrl)
            pReq.httpMethod = "PATCH"
            pReq.timeoutInterval = 6
            pReq.setValue("application/json", forHTTPHeaderField: "Content-Type")
            pReq.setValue("Bearer \(regTok)", forHTTPHeaderField: "Authorization")
            pReq.httpBody = try? JSONSerialization.data(withJSONObject: ["warp_enabled": true])
            if let (pData, _) = try? await URLSession.shared.data(for: pReq),
               let pObj = try? JSONSerialization.jsonObject(with: pData) as? [String: Any] {
                obj = pObj
            }
        }
        var acc = WarpAccount(privateKey: privB64)
        acc.endpoint = "188.114.98.224:500"
        if let cfg = obj["config"] as? [String: Any] {
            if let cid = cfg["client_id"] as? String, let cdata = Data(base64Encoded: cid), cdata.count >= 3 {
                acc.reserved = [Int(cdata[0]), Int(cdata[1]), Int(cdata[2])]
            }
            if let iface = cfg["interface"] as? [String: Any], let addrs = iface["addresses"] as? [String: Any] {
                if let v4 = addrs["v4"] as? String { acc.addressV4 = v4.contains("/") ? v4 : "\(v4)/32" }
                if let v6 = addrs["v6"] as? String { acc.addressV6 = v6.contains("/") ? v6 : "\(v6)/128" }
            }
        }
        return acc
    }
}
