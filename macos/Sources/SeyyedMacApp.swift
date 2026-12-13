import SwiftUI
import AppKit

@MainActor
final class AppViewModel: ObservableObject {
    @Published var vault = AppVault()
    @Published var settings = AppSettings()
    @Published var tunnelState: TunnelState = .disconnected
    @Published var ispKey: String = ""
    @Published var ispName: String = "در حال تشخیص..."
    @Published var publicIp: String = ""
    @Published var elapsedSeconds: Int = 0
    @Published var statusMessage: String = ""
    @Published var isBusy: Bool = false
    @Published var showServers: Bool = false

    let core = CoreManager()
    private var timer: Timer?

    private var storeDir: URL {
        let appSup = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
        let dir = appSup.appendingPathComponent("Seyyed", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    init() {
        loadLocal()
        if settings.deviceId.isEmpty {
            settings.deviceId = UUID().uuidString
            settings.deviceCode = "MAC-" + String(settings.deviceId.prefix(6)).uppercased()
            saveLocal()
        }
        Task { await refreshIsp() }
        if !vault.sessionToken.isEmpty {
            Task { await syncAccount() }
        }
    }

    var selectedProfile: ServerProfile? {
        vault.profiles.first(where: { $0.id == settings.selectedServerId }) ?? vault.profiles.first
    }

    func loadLocal() {
        if let d = try? Data(contentsOf: storeDir.appendingPathComponent("settings.json")),
           let s = try? JSONDecoder().decode(AppSettings.self, from: d) { settings = s }
        if let d = try? Data(contentsOf: storeDir.appendingPathComponent("vault.json")),
           let v = try? JSONDecoder().decode(AppVault.self, from: d) { vault = v }
    }

    func saveLocal() {
        if let d = try? JSONEncoder().encode(settings) { try? d.write(to: storeDir.appendingPathComponent("settings.json")) }
        if let d = try? JSONEncoder().encode(vault) { try? d.write(to: storeDir.appendingPathComponent("vault.json")) }
    }

    func refreshIsp() async {
        let res = await BackendApi.detectIsp()
        ispKey = res.key
        ispName = res.nameFa
        publicIp = res.ip
    }

    func login(username: String, password: String) async {
        isBusy = true
        statusMessage = ""
        defer { isBusy = false }
        do {
            let res = try await BackendApi.signIn(username: username, password: password, deviceId: settings.deviceId, deviceCode: settings.deviceCode)
            vault.sessionToken = res.token
            vault.username = username
            vault.profiles = res.profiles
            vault.quota = res.quota
            if settings.selectedServerId.isEmpty, let first = res.profiles.first {
                settings.selectedServerId = first.id
            }
            saveLocal()
        } catch {
            statusMessage = error.localizedDescription
        }
    }

    func syncAccount() async {
        guard !vault.sessionToken.isEmpty else { return }
        isBusy = true
        defer { isBusy = false }
        do {
            let res = try await BackendApi.syncSubscription(token: vault.sessionToken, deviceId: settings.deviceId, deviceCode: settings.deviceCode)
            vault.profiles = res.profiles
            vault.quota = res.quota
            if selectedProfile == nil, let first = res.profiles.first { settings.selectedServerId = first.id }
            saveLocal()
        } catch {
            statusMessage = error.localizedDescription
        }
    }

    func logout() {
        disconnect()
        vault = AppVault()
        saveLocal()
    }

    func toggleConnection() {
        if tunnelState == .connected || tunnelState == .connecting {
            disconnect()
            return
        }
        guard let profile = selectedProfile else {
            statusMessage = "ابتدا اشتراک خود را همگام‌سازی کنید"
            return
        }
        tunnelState = .connecting
        statusMessage = ""
        do {
            try core.start(profile: profile, settings: settings, ispKey: ispKey)
            tunnelState = .connected
            elapsedSeconds = 0
            timer?.invalidate()
            timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
                Task { @MainActor in self?.elapsedSeconds += 1 }
            }
        } catch {
            tunnelState = .error(error.localizedDescription)
            statusMessage = error.localizedDescription
        }
    }

    func disconnect() {
        timer?.invalidate()
        timer = nil
        core.stop()
        tunnelState = .disconnected
        elapsedSeconds = 0
    }

    func selectServer(_ p: ServerProfile) {
        settings.selectedServerId = p.id
        saveLocal()
        showServers = false
        if tunnelState == .connected {
            disconnect()
            toggleConnection()
        }
    }

    var formattedTimer: String {
        let h = elapsedSeconds / 3600
        let m = (elapsedSeconds % 3600) / 60
        let s = elapsedSeconds % 60
        return String(format: "%02d:%02d:%02d", h, m, s)
    }

    func formatBytes(_ bytes: Int64) -> String {
        let gb = Double(bytes) / 1_073_741_824.0
        if gb >= 1024 { return String(format: "%.2f TB", gb / 1024.0) }
        return String(format: "%.2f GB", gb)
    }
}

struct ContentView: View {
    @ObservedObject var vm: AppViewModel
    @State private var userField = ""
    @State private var passField = ""

    var body: some View {
        ZStack {
            LinearGradient(colors: [Color(red: 0.04, green: 0.06, blue: 0.11), Color(red: 0.06, green: 0.08, blue: 0.16)], startPoint: .topLeading, endPoint: .bottomTrailing)
                .ignoresSafeArea()

            if vm.vault.sessionToken.isEmpty {
                loginView
            } else if vm.showServers {
                serversView
            } else {
                homeView
            }
        }
        .frame(width: 410, height: 680)
        .environment(\.layoutDirection, .rightToLeft)
    }

    private var loginView: some View {
        VStack(spacing: 18) {
            Spacer()
            Text("SEYYED")
                .font(.system(size: 30, weight: .black, design: .rounded))
                .foregroundStyle(LinearGradient(colors: [.white, Color(red: 0.65, green: 0.55, blue: 0.98)], startPoint: .leading, endPoint: .trailing))
            Text("ورود به حساب کاربری مک")
                .foregroundColor(.gray)
                .font(.subheadline)

            VStack(spacing: 12) {
                TextField("نام کاربری", text: $userField)
                    .textFieldStyle(.roundedBorder)
                SecureField("رمز عبور", text: $passField)
                    .textFieldStyle(.roundedBorder)
            }
            .padding(.horizontal, 36)

            if !vm.statusMessage.isEmpty {
                Text(vm.statusMessage).foregroundColor(.red).font(.caption).multilineTextAlignment(.center).padding(.horizontal)
            }

            Button(action: { Task { await vm.login(username: userField, password: passField) } }) {
                Text(vm.isBusy ? "در حال ورود..." : "ورود")
                    .font(.headline)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .background(LinearGradient(colors: [Color.purple, Color.cyan], startPoint: .leading, endPoint: .trailing))
                    .foregroundColor(.white)
                    .cornerRadius(12)
            }
            .buttonStyle(.plain)
            .padding(.horizontal, 36)
            .disabled(vm.isBusy || userField.isEmpty || passField.isEmpty)
            Spacer()
        }
    }

    private var homeView: some View {
        VStack(spacing: 16) {
            // Header
            HStack {
                Text("SEYYED")
                    .font(.system(size: 18, weight: .heavy, design: .rounded))
                    .foregroundColor(.white)
                Spacer()
                Button(action: { Task { await vm.syncAccount() } }) {
                    Image(systemName: "arrow.clockwise").foregroundColor(.cyan)
                }.buttonStyle(.plain)
                Button(action: { vm.logout() }) {
                    Image(systemName: "rectangle.portrait.and.arrow.right").foregroundColor(.red.opacity(0.85))
                }.buttonStyle(.plain).padding(.leading, 10)
            }
            .padding(.horizontal, 20)
            .padding(.top, 16)

            // Quota Card
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text(vm.vault.quota.username.isEmpty ? vm.vault.username : vm.vault.quota.username)
                        .font(.headline).foregroundColor(.white)
                    Spacer()
                    Text("\(vm.vault.quota.remainingDays) روز باقی‌مانده")
                        .font(.caption).padding(.horizontal, 10).padding(.vertical, 4)
                        .background(Color.green.opacity(0.18)).foregroundColor(.green).cornerRadius(10)
                }
                if vm.vault.quota.totalBytes > 0 {
                    let ratio = min(1.0, Double(vm.vault.quota.usedBytes) / Double(vm.vault.quota.totalBytes))
                    ProgressView(value: ratio).tint(.green)
                    HStack {
                        Text("\(vm.formatBytes(vm.vault.quota.usedBytes)) / \(vm.formatBytes(vm.vault.quota.totalBytes))")
                            .font(.caption2).foregroundColor(.gray)
                        Spacer()
                        Text("\(Int(ratio * 100))%").font(.caption2).foregroundColor(.white)
                    }
                }
            }
            .padding(14)
            .background(Color.white.opacity(0.06))
            .cornerRadius(16)
            .padding(.horizontal, 18)

            // Timer Pill
            VStack(spacing: 2) {
                Text(vm.formattedTimer)
                    .font(.system(size: 20, weight: .bold, design: .monospaced))
                    .foregroundColor(.white)
                Text("مدت زمان اتصال").font(.caption2).foregroundColor(.gray)
            }
            .padding(.horizontal, 18).padding(.vertical, 6)
            .background(Color.white.opacity(0.06)).cornerRadius(12)

            Spacer()

            // Glowing Power Orb
            Button(action: { vm.toggleConnection() }) {
                ZStack {
                    Circle()
                        .fill(orbColor.opacity(0.18))
                        .frame(width: 158, height: 158)
                    Circle()
                        .fill(Color(red: 0.08, green: 0.11, blue: 0.20))
                        .overlay(Circle().stroke(orbColor, lineWidth: 2.5))
                        .frame(width: 118, height: 118)
                    Image(systemName: "power")
                        .font(.system(size: 40, weight: .bold))
                        .foregroundColor(orbColor)
                }
            }
            .buttonStyle(.plain)

            Text(statusTitle)
                .font(.title3.bold())
                .foregroundColor(orbColor)

            Text("\(vm.publicIp.isEmpty ? "---" : vm.publicIp) • \(vm.ispName)")
                .font(.caption)
                .foregroundColor(.gray)
                .padding(.horizontal, 12).padding(.vertical, 4)
                .background(Color.white.opacity(0.05)).cornerRadius(12)

            Spacer()

            // Controls Card
            VStack(spacing: 10) {
                Toggle("عبور مستقیم سایت‌های ایرانی (.ir)", isOn: Binding(
                    get: { vm.settings.bypassIran },
                    set: { vm.settings.bypassIran = $0; vm.saveLocal() }
                )).foregroundColor(.white).font(.subheadline)

                HStack {
                    Text("🛡 سپر ضد فیلترینگ").foregroundColor(.white).font(.subheadline)
                    Spacer()
                    Picker("", selection: Binding(
                        get: { vm.settings.antiDpiMode },
                        set: { vm.settings.antiDpiMode = $0; vm.saveLocal() }
                    )) {
                        Text("خودکار").tag("auto")
                        Text("OOB").tag("oob")
                        Text("fragA").tag("fragA")
                        Text("خاموش").tag("off")
                    }
                    .pickerStyle(.segmented)
                    .frame(width: 210)
                }
            }
            .padding(14)
            .background(Color.white.opacity(0.06))
            .cornerRadius(16)
            .padding(.horizontal, 18)

            // Bottom Server Dock
            Button(action: { vm.showServers = true }) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(vm.selectedProfile?.name ?? "انتخاب سرور")
                            .font(.headline).foregroundColor(.white)
                        Text("\(vm.selectedProfile?.protocolBadge ?? "---")\(vm.core.activeAntiDpiProfile != "none" ? " • 🛡" : "")")
                            .font(.caption2).foregroundColor(.cyan)
                    }
                    Spacer()
                    Image(systemName: "chevron.up.circle.fill")
                        .font(.title2).foregroundColor(.purple)
                }
                .padding(14)
                .background(Color.white.opacity(0.08))
                .cornerRadius(16)
            }
            .buttonStyle(.plain)
            .padding(.horizontal, 18)
            .padding(.bottom, 16)
        }
    }

    private var serversView: some View {
        VStack(spacing: 12) {
            HStack {
                Text("لیست سرورها (\(vm.vault.profiles.count))")
                    .font(.headline).foregroundColor(.white)
                Spacer()
                Button("بازگشت") { vm.showServers = false }
                    .buttonStyle(.bordered)
            }
            .padding(.horizontal, 18).padding(.top, 16)

            ScrollView {
                LazyVStack(spacing: 8) {
                    ForEach(vm.vault.profiles) { p in
                        Button(action: { vm.selectServer(p) }) {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(p.name).foregroundColor(.white).font(.subheadline.bold())
                                    Text(p.protocolBadge).foregroundColor(.gray).font(.caption2)
                                }
                                Spacer()
                                if vm.selectedProfile?.id == p.id {
                                    Image(systemName: "checkmark.circle.fill").foregroundColor(.green)
                                }
                            }
                            .padding(12)
                            .background(vm.selectedProfile?.id == p.id ? Color.purple.opacity(0.25) : Color.white.opacity(0.06))
                            .cornerRadius(12)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    private var orbColor: Color {
        switch vm.tunnelState {
        case .connected: return .green
        case .connecting: return .orange
        case .error: return .red
        case .disconnected: return .cyan
        }
    }

    private var statusTitle: String {
        switch vm.tunnelState {
        case .connected: return "متصل شد"
        case .connecting: return "در حال اتصال..."
        case .error(let msg): return msg
        case .disconnected: return "قطع شده"
        }
    }
}

@main
struct SeyyedMacApp: App {
    @StateObject private var vm = AppViewModel()

    var body: some Scene {
        WindowGroup("Seyyed") {
            ContentView(vm: vm)
                .onDisappear { vm.disconnect() }
        }
        .windowResizability(.contentSize)
    }
}
