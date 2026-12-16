import Foundation
import SwiftUI
import AppKit

@MainActor
final class AppViewModel: ObservableObject {
    // Persistent state
    @Published var settings: AppSettings = AppSettings()
    @Published var vault: AppVault = AppVault()
    @Published var announcements: [AnnouncementItem] = []

    // Navigation & UI
    @Published var currentScreen: AppScreen = .home
    @Published var drawerOpen: Bool = false
    @Published var authTab: Int = 0 // 0 Sign In, 1 Sign Up
    @Published var authBusy: Bool = false
    @Published var authError: String = ""
    @Published var toastMessage: String = ""
    @Published var isSyncing: Bool = false

    // Connection state
    @Published var tunnelState: TunnelState = .disconnected
    @Published var statusHeadline: String = ""
    @Published var activeShieldTag: String = "none" // none, oob, fragA
    @Published var exitIp: String = "---.---.---.---"
    @Published var ispKey: String = ""
    @Published var ispNameFa: String = "در حال شناسایی..."
    @Published var connectedSeconds: Int = 0
    @Published var downSpeedBps: Double = 0
    @Published var upSpeedBps: Double = 0
    @Published var downHistory: [Double] = Array(repeating: 0, count: 32)
    @Published var upHistory: [Double] = Array(repeating: 0, count: 32)
    @Published var livePingMs: Int = -1

    // Servers tools
    @Published var searchQuery: String = ""
    @Published var onlyFavorites: Bool = false
    @Published var hideTimeouts: Bool = false
    @Published var isPingingAll: Bool = false
    @Published var isSpeedTestingAll: Bool = false
    @Published var testingSpeedServerId: String? = nil

    // Radar / AI / Cloud Usage / Sub-Users / Logs
    @Published var totalOnlineRadar: Int = 0
    @Published var topRadarIspFa: String = ""
    @Published var radarIsps: [RadarIspSummary] = []
    @Published var isLoadingRadar: Bool = false

    @Published var aiResults: [AiPlatformResult] = []
    @Published var isTestingAi: Bool = false

    @Published var cloudUsage: CloudUsageOverview? = nil
    @Published var isLoadingUsage: Bool = false

    @Published var subUsersOverview: SubUsersOverview? = nil
    @Published var isLoadingSubUsers: Bool = false
    @Published var subUserError: String = ""

    @Published var logs: [String] = []
    @Published var lanIp: String = "127.0.0.1"

    let core = CoreManager()
    private var tickTimer: Timer?
    private var heartbeatCounter: Int = 0
    private var healthFailCount: Int = 0
    private var lastRxBytes: UInt64 = 0
    private var lastTxBytes: UInt64 = 0
    private var pendingDownDelta: Int64 = 0
    private var pendingUpDelta: Int64 = 0
    private var userRequestedDisconnect: Bool = false
    private var connectGeneration: Int = 0

    var isFa: Bool { settings.language == "fa" }
    var isLoggedIn: Bool { !vault.sessionToken.isEmpty }

    var selectedProfile: ServerProfile? {
        vault.profiles.first(where: { $0.id == settings.selectedServerId }) ?? vault.profiles.first
    }

    var filteredProfiles: [ServerProfile] {
        vault.profiles.filter { p in
            if onlyFavorites && !p.isFavorite { return false }
            if hideTimeouts && p.latencyMs == 0 { return false }
            if !searchQuery.trimmingCharacters(in: .whitespaces).isEmpty {
                let q = searchQuery.lowercased()
                let hay = "\(p.name) \(p.customNameFa) \(p.customNameEn) \(p.protocolType) \(p.countryCode)".lowercased()
                if !hay.contains(q) { return false }
            }
            return true
        }
    }

    private var appSupportDir: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
        let dir = base.appendingPathComponent("Seyyed", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private var settingsFile: URL { appSupportDir.appendingPathComponent("settings.json") }
    private var vaultFile: URL { appSupportDir.appendingPathComponent("vault.json") }

    init() {
        loadFromDisk()
        if settings.deviceId.isEmpty {
            settings.deviceId = UUID().uuidString.replacingOccurrences(of: "-", with: "")
            settings.deviceCode = BackendApi.hardwareDeviceCode(from: settings.deviceId)
            saveSettings()
        } else if settings.deviceCode.isEmpty {
            settings.deviceCode = BackendApi.hardwareDeviceCode(from: settings.deviceId)
            saveSettings()
        }
        lanIp = CoreManager.getLanIpAddress()

        core.onLog = { [weak self] line in
            Task { @MainActor in
                self?.appendLog(line)
            }
        }

        appendLog("[SEYYED] Seyyed macOS v\(BuildSecrets.versionName) (build \(BuildSecrets.versionCode)) ready.")
        appendLog("[DEVICE] Hardware Code: \(settings.deviceCode)")

        Task {
            await refreshIsp()
            if isLoggedIn {
                await syncSubscription(silent: true)
                await refreshLiveRadar()
            }
        }
    }

    // MARK: - Persistence

    private func loadFromDisk() {
        if let d = try? Data(contentsOf: settingsFile),
           let s = try? JSONDecoder().decode(AppSettings.self, from: d) {
            settings = s
        }
        if let d = try? Data(contentsOf: vaultFile),
           let v = try? JSONDecoder().decode(AppVault.self, from: d) {
            vault = v
        }
    }

    func saveSettings() {
        if let d = try? JSONEncoder().encode(settings) {
            try? d.write(to: settingsFile)
        }
    }

    func saveVault() {
        if let d = try? JSONEncoder().encode(vault) {
            try? d.write(to: vaultFile)
        }
    }

    func appendLog(_ msg: String) {
        let df = DateFormatter()
        df.dateFormat = "HH:mm:ss"
        let stamped = "\(df.string(from: Date())) \(msg)"
        logs.append(stamped)
        if logs.count > 300 { logs.removeFirst(logs.count - 300) }
    }

    func showToast(_ msg: String) {
        toastMessage = msg
        Task {
            try? await Task.sleep(nanoseconds: 2_600_000_000)
            if toastMessage == msg { toastMessage = "" }
        }
    }

    // MARK: - Auth & Sync

    func signIn(username: String, password: String) async {
        guard !username.trimmingCharacters(in: .whitespaces).isEmpty, !password.isEmpty else {
            authError = isFa ? "نام کاربری و رمز عبور را وارد کنید." : "Please enter username and password."
            return
        }
        authBusy = true; authError = ""
        defer { authBusy = false }
        do {
            let res = try await BackendApi.login(username: username, password: password, deviceId: settings.deviceId, deviceCode: settings.deviceCode)
            applySyncResponse(res, fallbackUsername: username)
            appendLog("[AUTH] Signed in as \(vault.username) (\(vault.profiles.count) servers loaded).")
            await refreshLiveRadar()
        } catch {
            authError = error.localizedDescription
            appendLog("[AUTH] Login error: \(error.localizedDescription)")
        }
    }

    func signUp(subUrl: String, username: String, password: String) async {
        guard !subUrl.trimmingCharacters(in: .whitespaces).isEmpty,
              !username.trimmingCharacters(in: .whitespaces).isEmpty,
              password.count >= 4 else {
            authError = isFa ? "لینک اشتراک، نام کاربری و رمز (حداقل ۴ کاراکتر) را وارد کنید." : "Enter subscription URL, username & password (4+ chars)."
            return
        }
        authBusy = true; authError = ""
        defer { authBusy = false }
        do {
            let res = try await BackendApi.completeSignUp(subUrl: subUrl, username: username, password: password, deviceId: settings.deviceId, deviceCode: settings.deviceCode)
            applySyncResponse(res, fallbackUsername: username)
            appendLog("[AUTH] Account created for \(vault.username) (\(vault.profiles.count) servers).")
            await refreshLiveRadar()
        } catch {
            authError = error.localizedDescription
            appendLog("[AUTH] SignUp error: \(error.localizedDescription)")
        }
    }

    func syncSubscription(silent: Bool = false) async {
        guard isLoggedIn else { return }
        if !silent { isSyncing = true }
        defer { isSyncing = false }
        do {
            let res = try await BackendApi.syncSession(token: vault.sessionToken, deviceId: settings.deviceId, deviceCode: settings.deviceCode, forceFresh: true)
            applySyncResponse(res, fallbackUsername: vault.username)
            appendLog("[SYNC] Updated \(vault.profiles.count) servers.")
            if !silent {
                showToast(isFa ? "اشتراک با \(vault.profiles.count) سرور به‌روزرسانی شد" : "Synced \(vault.profiles.count) servers")
            }
        } catch {
            appendLog("[SYNC] Error: \(error.localizedDescription)")
            if !silent { showToast(error.localizedDescription) }
        }
    }

    private func applySyncResponse(_ res: SyncApiResponse, fallbackUsername: String) {
        let oldLatencies = Dictionary(
            vault.profiles.map { ($0.id, ($0.latencyMs, $0.speedMbps)) },
            uniquingKeysWith: { first, _ in first }
        )
        let favSet = Set(settings.favoriteIds)
        var merged = res.profiles
        for i in merged.indices {
            merged[i].isFavorite = favSet.contains(merged[i].id)
            if let old = oldLatencies[merged[i].id] {
                merged[i].latencyMs = old.0
                merged[i].speedMbps = old.1
            }
        }
        vault.sessionToken = res.sessionToken
        vault.quota = res.account
        vault.username = res.account.appUsername.isEmpty ? fallbackUsername : res.account.appUsername
        if !merged.isEmpty || vault.profiles.isEmpty {
            vault.profiles = merged
        }
        announcements = res.announcements
        if settings.selectedServerId.isEmpty || !vault.profiles.contains(where: { $0.id == settings.selectedServerId }) {
            settings.selectedServerId = vault.profiles.first?.id ?? ""
        }
        saveVault()
        saveSettings()
    }

    func logout() async {
        disconnect(userInitiated: true)
        let tok = vault.sessionToken
        vault = AppVault()
        saveVault()
        drawerOpen = false
        currentScreen = .home
        if !tok.isEmpty {
            await BackendApi.logout(token: tok, deviceId: settings.deviceId, deviceCode: settings.deviceCode)
        }
    }

    // MARK: - ISP & Radar

    func refreshIsp() async {
        let info = await BackendApi.detectIsp()
        ispKey = info.key
        ispNameFa = info.nameFa
        if tunnelState == .disconnected && !info.ip.isEmpty {
            exitIp = info.ip
        }
    }

    func refreshLiveRadar() async {
        guard isLoggedIn else { return }
        isLoadingRadar = true
        defer { isLoadingRadar = false }
        let res = await BackendApi.fetchLiveRadar(token: vault.sessionToken, deviceId: settings.deviceId, deviceCode: settings.deviceCode, ispId: ispKey)
        totalOnlineRadar = res.totalOnline
        topRadarIspFa = res.topIspFa
        radarIsps = res.isps
    }

    // MARK: - Connection Engine (3-Step Anti-DPI Fallback + Auto-Reconnect)

    func toggleConnection() {
        switch tunnelState {
        case .connected, .connecting:
            disconnect(userInitiated: true)
        case .disconnected, .error:
            guard let p = selectedProfile else {
                showToast(isFa ? "هیچ سروری یافت نشد. اشتراک را رفرش کنید." : "No servers available. Refresh sync.")
                return
            }
            Task { await connect(profile: p) }
        }
    }

    func selectAndConnect(_ profile: ServerProfile) {
        settings.selectedServerId = profile.id
        saveSettings()
        currentScreen = .home
        Task { await connect(profile: profile) }
    }

    func connect(profile: ServerProfile) async {
        connectGeneration += 1
        let myGen = connectGeneration
        userRequestedDisconnect = false
        settings.selectedServerId = profile.id
        saveSettings()
        stopTimers()
        tunnelState = .connecting
        statusHeadline = isFa ? "در حال اتصال به «\(profile.displayName(isFa: true))»..." : "Connecting to \(profile.displayName(isFa: false))..."
        livePingMs = -2
        appendLog("[SEYYED] Connecting to '\(profile.displayName(isFa: true))' (\(profile.protocolBadge))...")

        // Ensure WARP keys if WARP Smart/Full is requested
        if settings.warpMode > 0 && vault.warpAccount?.isValid != true {
            appendLog("[WARP] Registering Cloudflare WARP credentials...")
            if let acc = try? await BackendApi.registerWarpAccount() {
                vault.warpAccount = acc
                saveVault()
                appendLog("[WARP] Credentials ready (\(acc.addressV4)).")
            } else {
                appendLog("[WARP] Registration failed; continuing without WARP.")
            }
        }
        guard !userRequestedDisconnect, myGen == connectGeneration else { return }

        // Build 3-step Anti-DPI fallback plan (exact parity with Windows & Android)
        var attempts: [String] = []
        if profile.protocolType.lowercased() == "vless" {
            let primary = CoreManager.resolveAntiDpiProfile(mode: settings.antiDpiMode, ispKey: ispKey)
            attempts.append(primary)
            if settings.antiDpiMode == "auto" {
                if primary == "oob" { attempts.append(contentsOf: ["fragA", "none"]) }
                else if primary == "fragA" { attempts.append(contentsOf: ["oob", "none"]) }
                else { attempts.append(contentsOf: ["oob", "fragA"]) }
            } else if primary != "none" {
                attempts.append("none")
            }
        } else {
            attempts = ["none"]
        }

        let port = settings.mixedPort > 1024 ? settings.mixedPort : 10808
        let cfgSettings = settings
        let cfgQuota = vault.quota
        let cfgWarp = vault.warpAccount
        let cfgIsp = ispKey
        let coreRef = core

        var connected = false
        var lastErr = ""

        for (idx, dpiMode) in attempts.enumerated() {
            guard !userRequestedDisconnect, myGen == connectGeneration else { return }
            if idx > 0 {
                appendLog("[FALLBACK] Retrying with Anti-DPI profile '\(dpiMode)'...")
                statusHeadline = isFa ? "تلاش مجدد با سپر «\(dpiMode == "none" ? "مستقیم" : dpiMode)»..." : "Retrying with '\(dpiMode)'..."
            }

            // Start Xray/SUDOKU completely off the Main Thread (never blocks UI!)
            let startErr: String? = await Task.detached(priority: .userInitiated) {
                do {
                    try coreRef.startCoreOnly(
                        profile: profile,
                        settings: cfgSettings,
                        quota: cfgQuota,
                        warpAccount: cfgWarp,
                        ispKey: cfgIsp,
                        overrideDpi: dpiMode
                    )
                    return nil
                } catch {
                    return error.localizedDescription
                }
            }.value

            guard !userRequestedDisconnect, myGen == connectGeneration else {
                Task.detached { coreRef.stopCoreOnly() }
                return
            }

            if let errMsg = startErr {
                lastErr = errMsg
                appendLog("[ERROR] Core start failed: \(errMsg)")
                continue
            }

            // Verify real traffic directly against local Xray proxy (before enabling System Proxy)
            let ping = await CoreManager.probeHttp204(port: port, timeout: 4.5)
            guard !userRequestedDisconnect, myGen == connectGeneration else {
                Task.detached { coreRef.stopCoreOnly() }
                return
            }

            if ping > 0 {
                connected = true
                livePingMs = ping
                updateProfileLatency(id: profile.id, ms: ping)
                activeShieldTag = coreRef.activeAntiDpiProfile
                appendLog("[TUNNEL] Verified OK (\(ping) ms) | Shield: \(activeShieldTag)")
                break
            } else {
                lastErr = isFa ? "سرور پاسخ نداد (Timeout)" : "Server did not respond (Timeout)"
                appendLog("[TUNNEL] Probe failed on '\(dpiMode)'")
                await Task.detached { coreRef.stopCoreOnly() }.value
                if idx < attempts.count - 1 {
                    try? await Task.sleep(nanoseconds: 500_000_000)
                }
            }
        }

        guard !userRequestedDisconnect, myGen == connectGeneration else { return }

        if connected {
            tunnelState = .connected
            statusHeadline = isFa ? "متصل به «\(profile.displayName(isFa: true))»" : "Connected to \(profile.displayName(isFa: false))"
            connectedSeconds = 0
            heartbeatCounter = 0
            healthFailCount = 0
            let counters = CoreManager.readSystemTrafficBytes()
            lastRxBytes = counters.rx
            lastTxBytes = counters.tx
            lanIp = CoreManager.getLanIpAddress()
            startTimers()

            // Enable macOS System Proxy ONCE on background thread (zero UI freeze!)
            let bypassIr = cfgSettings.bypassIran
            Task.detached(priority: .userInitiated) { [weak self] in
                let ok = coreRef.enableMacSystemProxy(port: port, bypassIran: bypassIr)
                if !ok {
                    await MainActor.run {
                        guard let self else { return }
                        self.showToast(self.isFa ? "پراکسی محلی فعال است (127.0.0.1:\(port))" : "Local proxy active on 127.0.0.1:\(port)")
                    }
                }
            }

            Task {
                let ip = await CoreManager.fetchExitIp(port: port)
                if !ip.isEmpty && tunnelState == .connected {
                    exitIp = ip
                }
            }
        } else {
            await Task.detached { coreRef.stopCoreOnly() }.value
            livePingMs = 0
            activeShieldTag = "none"
            tunnelState = .error(lastErr)
            statusHeadline = isFa ? "خطا در اتصال به «\(profile.displayName(isFa: true))»" : "Failed to connect to \(profile.displayName(isFa: false))"
        }
    }

    func disconnect(userInitiated: Bool) {
        connectGeneration += 1
        if userInitiated { userRequestedDisconnect = true }
        stopTimers()
        tunnelState = .disconnected
        activeShieldTag = "none"
        connectedSeconds = 0
        downSpeedBps = 0
        upSpeedBps = 0
        statusHeadline = isFa ? "قطع شده" : "Disconnected"
        appendLog("[SEYYED] Disconnected.")
        downSpeedBps = 0
        upSpeedBps = 0
        downHistory = Array(repeating: 0, count: 32)
        upHistory = Array(repeating: 0, count: 32)
        let coreRef = core
        Task.detached(priority: .userInitiated) {
            coreRef.stopAll()
        }
    }

    func shutdownForAppExit() {
        connectGeneration += 1
        userRequestedDisconnect = true
        stopTimers()
        core.stopAll()
    }

    private func startTimers() {
        stopTimers()
        tickTimer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            Task { @MainActor in
                self?.onTick()
            }
        }
    }

    private func stopTimers() {
        tickTimer?.invalidate()
        tickTimer = nil
    }

    private func onTick() {
        guard tunnelState == .connected else { return }
        connectedSeconds += 1

        // Live OS traffic delta
        let cur = CoreManager.readSystemTrafficBytes()
        let dRx = cur.rx >= lastRxBytes ? (cur.rx - lastRxBytes) : 0
        let dTx = cur.tx >= lastTxBytes ? (cur.tx - lastTxBytes) : 0
        lastRxBytes = cur.rx
        lastTxBytes = cur.tx
        downSpeedBps = Double(dRx)
        upSpeedBps = Double(dTx)
        downHistory.append(downSpeedBps)
        if downHistory.count > 32 { downHistory.removeFirst(downHistory.count - 32) }
        upHistory.append(upSpeedBps)
        if upHistory.count > 32 { upHistory.removeFirst(upHistory.count - 32) }
        pendingDownDelta += Int64(dRx)
        pendingUpDelta += Int64(dTx)

        // Core crash detection & auto-reconnect
        if !core.isRunning && !userRequestedDisconnect {
            appendLog("[WATCHDOG] Core stopped unexpectedly; attempting auto-reconnect...")
            if let p = selectedProfile {
                Task {
                    try? await Task.sleep(nanoseconds: 1_500_000_000)
                    if !userRequestedDisconnect { await connect(profile: p) }
                }
            }
            return
        }

        // Heartbeat every 30s
        heartbeatCounter += 1
        if heartbeatCounter >= 30 {
            heartbeatCounter = 0
            let downD = pendingDownDelta; pendingDownDelta = 0
            let upD = pendingUpDelta; pendingUpDelta = 0
            let sKey = selectedProfile?.serverKey ?? ""
            Task {
                let res = await BackendApi.sendHeartbeat(
                    token: vault.sessionToken,
                    deviceId: settings.deviceId,
                    deviceCode: settings.deviceCode,
                    ispId: ispKey,
                    activeServerKey: sKey,
                    downDelta: downD,
                    upDelta: upD
                )
                if res.shouldKick {
                    appendLog("[AUTH] Session revoked by server: \(res.reason)")
                    showToast(res.reason)
                    disconnect(userInitiated: true)
                }
            }

            // Smart Auto-Best live probe check
            if settings.smartAutoBest {
                let port = settings.mixedPort > 1024 ? settings.mixedPort : 10808
                Task {
                    let ms = await CoreManager.probeHttp204(port: port, timeout: 4.0)
                    if ms > 0 {
                        healthFailCount = 0
                        livePingMs = ms
                    } else {
                        healthFailCount += 1
                        if healthFailCount >= 2 {
                            appendLog("[SMART-AUTO] Current server unresponsive; switching to fastest server...")
                            await connectBestPing()
                        }
                    }
                }
            }
        }
    }

    func refreshActivePing() async {
        guard tunnelState == .connected else {
            if let p = selectedProfile { await pingServers([p]) }
            return
        }
        livePingMs = -2
        let port = settings.mixedPort > 1024 ? settings.mixedPort : 10808
        let ms = await CoreManager.probeHttp204(port: port, timeout: 4.5)
        livePingMs = ms
        if let p = selectedProfile { updateProfileLatency(id: p.id, ms: ms) }
    }

    // MARK: - Servers Tools (Ping, Speed, Best Ping, Best Speed, Favorites)

    func updateProfileLatency(id: String, ms: Int) {
        if let idx = vault.profiles.firstIndex(where: { $0.id == id }) {
            vault.profiles[idx].latencyMs = ms
        }
    }

    func pingAllServers() async {
        guard !isPingingAll, !vault.profiles.isEmpty else { return }
        await pingServers(vault.profiles)
    }

    func pingServers(_ targets: [ServerProfile]) async {
        isPingingAll = true
        for t in targets { updateProfileLatency(id: t.id, ms: -2) }
        appendLog("[PING] Testing \(targets.count) servers via Xray 26.12.8...")
        await core.pingBatch(profiles: targets, antiDpiMode: settings.antiDpiMode, ispKey: ispKey) { [weak self] pid, ms in
            Task { @MainActor in
                self?.updateProfileLatency(id: pid, ms: ms)
            }
        }
        isPingingAll = false
        let alive = vault.profiles.filter { $0.latencyMs > 0 }.count
        appendLog("[PING] Complete: \(alive)/\(vault.profiles.count) responsive.")
    }

    func connectBestPing() async {
        await pingAllServers()
        let best = vault.profiles.filter { $0.latencyMs > 0 }.min(by: { $0.latencyMs < $1.latencyMs })
        if let b = best {
            selectAndConnect(b)
        } else {
            showToast(isFa ? "هیچ سرور سالمی در این لحظه پاسخ نداد" : "No responsive servers found")
        }
    }

    func testSingleSpeed(_ profile: ServerProfile) async {
        guard testingSpeedServerId == nil else { return }
        testingSpeedServerId = profile.id
        appendLog("[SPEED] Measuring '\(profile.displayName(isFa: true))'...")
        let mbps = await core.measureSpeedMbps(profile: profile, antiDpiMode: settings.antiDpiMode, ispKey: ispKey)
        if let idx = vault.profiles.firstIndex(where: { $0.id == profile.id }) {
            vault.profiles[idx].speedMbps = mbps
        }
        testingSpeedServerId = nil
        appendLog(String(format: "[SPEED] '%@': %.1f Mbps", profile.displayName(isFa: true), mbps))
    }

    func testAllSpeedsAndConnectBest(connectAfter: Bool) async {
        guard !isSpeedTestingAll else { return }
        isSpeedTestingAll = true
        defer { isSpeedTestingAll = false }
        if vault.profiles.allSatisfy({ $0.latencyMs <= 0 }) {
            await pingAllServers()
        }
        let candidates = vault.profiles.filter { $0.latencyMs > 0 }.sorted { $0.latencyMs < $1.latencyMs }.prefix(5)
        for p in candidates {
            await testSingleSpeed(p)
        }
        if connectAfter, let best = vault.profiles.filter({ $0.speedMbps > 0 }).max(by: { $0.speedMbps < $1.speedMbps }) {
            selectAndConnect(best)
        }
    }

    func toggleFavorite(_ profile: ServerProfile) {
        if let idx = vault.profiles.firstIndex(where: { $0.id == profile.id }) {
            vault.profiles[idx].isFavorite.toggle()
            if vault.profiles[idx].isFavorite {
                if !settings.favoriteIds.contains(profile.id) { settings.favoriteIds.append(profile.id) }
            } else {
                settings.favoriteIds.removeAll { $0 == profile.id }
            }
            saveSettings()
        }
    }

    // MARK: - AI Radar

    func runAiRadar() async {
        guard tunnelState == .connected else {
            showToast(isFa ? "ابتدا به یک سرور متصل شوید" : "Please connect to a server first")
            return
        }
        isTestingAi = true
        aiResults = [
            AiPlatformResult(id: "chatgpt", name: "ChatGPT", icon: "🤖", status: "pending"),
            AiPlatformResult(id: "gemini", name: "Gemini", icon: "✨", status: "pending"),
            AiPlatformResult(id: "claude", name: "Claude", icon: "🧠", status: "pending"),
            AiPlatformResult(id: "grok", name: "Grok", icon: "⚡", status: "pending"),
            AiPlatformResult(id: "perplexity", name: "Perplexity", icon: "🔎", status: "pending"),
            AiPlatformResult(id: "copilot", name: "Copilot", icon: "💎", status: "pending")
        ]
        let port = settings.mixedPort > 1024 ? settings.mixedPort : 10808
        await CoreManager.testAiPlatforms(port: port) { [weak self] res in
            Task { @MainActor in
                if let idx = self?.aiResults.firstIndex(where: { $0.id == res.id }) {
                    self?.aiResults[idx] = res
                }
            }
        }
        isTestingAi = false
    }

    func clearAiRadar() {
        aiResults = []
    }

    // MARK: - Cloud Usage & Sub-Users

    func loadCloudUsage() async {
        guard isLoggedIn else { return }
        isLoadingUsage = true
        cloudUsage = await BackendApi.fetchCloudUsage(token: vault.sessionToken, deviceId: settings.deviceId, deviceCode: settings.deviceCode)
        isLoadingUsage = false
    }

    func loadSubUsers() async {
        guard isLoggedIn else { return }
        isLoadingSubUsers = true; subUserError = ""
        defer { isLoadingSubUsers = false }
        do {
            subUsersOverview = try await BackendApi.fetchSubUsers(token: vault.sessionToken, deviceId: settings.deviceId, deviceCode: settings.deviceCode)
        } catch {
            subUserError = error.localizedDescription
        }
    }

    func createSubUser(username: String, password: String, quotaGb: Double, adblock: Bool, familySafe: Bool) async -> Bool {
        subUserError = ""
        do {
            subUsersOverview = try await BackendApi.createSubUser(
                token: vault.sessionToken, deviceId: settings.deviceId, deviceCode: settings.deviceCode,
                username: username, password: password, quotaGb: quotaGb, adblock: adblock, familySafe: familySafe
            )
            showToast(isFa ? "کاربر زیرمجموعه ساخته شد" : "Sub-user created")
            return true
        } catch {
            subUserError = error.localizedDescription
            return false
        }
    }

    func toggleBlockSubUser(_ id: Int) async {
        if let ov = try? await BackendApi.toggleBlockSubUser(token: vault.sessionToken, deviceId: settings.deviceId, deviceCode: settings.deviceCode, subId: id) {
            subUsersOverview = ov
        }
    }

    func deleteSubUser(_ id: Int) async {
        if let ov = try? await BackendApi.deleteSubUser(token: vault.sessionToken, deviceId: settings.deviceId, deviceCode: settings.deviceCode, subId: id) {
            subUsersOverview = ov
            showToast(isFa ? "کاربر حذف شد و حجم باقی‌مانده بازگشت" : "Sub-user deleted")
        }
    }

    // MARK: - Setting Mutations (Reconnect live if active)

    func setAntiDpiMode(_ mode: String) {
        settings.antiDpiMode = mode
        saveSettings()
        if tunnelState == .connected, let p = selectedProfile {
            Task { await connect(profile: p) }
        }
    }

    func setWarpMode(_ mode: Int) {
        settings.warpMode = mode
        saveSettings()
        if tunnelState == .connected, let p = selectedProfile {
            Task { await connect(profile: p) }
        }
    }

    func setBypassIran(_ enabled: Bool) {
        settings.bypassIran = enabled
        saveSettings()
        if tunnelState == .connected, let p = selectedProfile {
            Task { await connect(profile: p) }
        }
    }

    func setLanShare(_ enabled: Bool) {
        settings.lanShareEnabled = enabled
        lanIp = CoreManager.getLanIpAddress()
        saveSettings()
        if tunnelState == .connected, let p = selectedProfile {
            Task { await connect(profile: p) }
        }
    }

    func copyToClipboard(_ text: String, toast: String) {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
        showToast(toast)
    }

    func updateCredentials(currentPassword: String, newUsername: String, newPassword: String) async throws {
        let updated = try await BackendApi.updateAccountCredentials(
            token: vault.sessionToken,
            deviceId: settings.deviceId,
            deviceCode: settings.deviceCode,
            currentPassword: currentPassword,
            newUsername: newUsername,
            newPassword: newPassword
        )
        vault.username = updated
        vault.quota.appUsername = updated
        saveVault()
        showToast(isFa ? "اطلاعات حساب کاربری بروزرسانی شد ✓" : "Account credentials updated ✓")
    }

    // MARK: - Formatters

    static func formatBytes(_ bytes: Int64) -> String {
        let b = Double(max(0, bytes))
        if b >= 1_099_511_627_776 { return String(format: "%.2f TB", b / 1_099_511_627_776) }
        if b >= 1_073_741_824 { return String(format: "%.2f GB", b / 1_073_741_824) }
        if b >= 1_048_576 { return String(format: "%.1f MB", b / 1_048_576) }
        if b >= 1024 { return String(format: "%.0f KB", b / 1024) }
        return "\(Int(b)) B"
    }

    static func formatSpeed(_ bps: Double) -> String {
        if bps >= 1_048_576 { return String(format: "%.2f MB/s", bps / 1_048_576) }
        if bps >= 1024 { return String(format: "%.1f KB/s", bps / 1024) }
        return String(format: "%.0f B/s", bps)
    }

    static func formatTimer(_ secs: Int) -> String {
        let h = secs / 3600
        let m = (secs % 3600) / 60
        let s = secs % 60
        return String(format: "%02d:%02d:%02d", h, m, s)
    }
}
