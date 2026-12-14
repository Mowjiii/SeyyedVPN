import SwiftUI
import AppKit

@main
struct SeyyedMacApp: App {
    @StateObject private var vm = AppViewModel()

    init() {
        SeyyedTheme.registerBundledFonts()
    }

    var body: some Scene {
        WindowGroup("Seyyed") {
            RootShellView(vm: vm)
                .frame(minWidth: 420, idealWidth: 1120, maxWidth: .infinity, minHeight: 680, idealHeight: 780, maxHeight: .infinity)
                .preferredColorScheme(.dark)
                .onReceive(NotificationCenter.default.publisher(for: NSApplication.willTerminateNotification)) { _ in
                    vm.shutdownForAppExit()
                }
        }
        .windowStyle(.hiddenTitleBar)
        .windowResizability(.automatic)

        MenuBarExtra {
            MenuBarContentView(vm: vm)
        } label: {
            HStack(spacing: 4) {
                Image(systemName: vm.tunnelState == .connected ? "shield.checkered" : "shield")
                Text(vm.tunnelState == .connected ? "Seyyed • ON" : "Seyyed")
            }
        }
    }
}

struct MenuBarContentView: View {
    @ObservedObject var vm: AppViewModel

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if vm.isLoggedIn {
                Text(vm.tunnelState == .connected
                     ? "● متصل به \(vm.selectedProfile?.displayName(isFa: true) ?? "سرور")"
                     : "○ Seyyed آماده اتصال")
                Divider()
                Button(vm.tunnelState == .connected ? "قطع اتصال (Disconnect)" : "اتصال سریع (Connect)") {
                    vm.toggleConnection()
                }
                if !vm.vault.profiles.isEmpty {
                    Menu("تغییر سریع سرور") {
                        ForEach(vm.vault.profiles.prefix(8)) { p in
                            Button("\(p.flagEmoji) \(p.displayName(isFa: vm.isFa))") {
                                vm.selectAndConnect(p)
                            }
                        }
                    }
                }
                Divider()
            }
            Button("نمایش پنجره Seyyed") {
                NSApp.activate(ignoringOtherApps: true)
                NSApp.windows.first?.makeKeyAndOrderFront(nil)
            }
            Button("خروج کامل (Quit)") {
                vm.shutdownForAppExit()
                NSApp.terminate(nil)
            }
        }
    }
}

// MARK: - Root Shell (Auth vs Main App + Drawer + Toast)

struct RootShellView: View {
    @ObservedObject var vm: AppViewModel

    var body: some View {
        ZStack {
            SeyyedTheme.bgDeep.ignoresSafeArea()

            if !vm.isLoggedIn {
                AuthView(vm: vm)
            } else {
                Group {
                    switch vm.currentScreen {
                    case .home:
                        HomeDashboardView(vm: vm)
                    case .servers:
                        ServersScreenView(vm: vm)
                    case .aiRadar:
                        AiRadarScreenView(vm: vm)
                    case .internetStatus:
                        InternetStatusScreenView(vm: vm)
                    case .usage:
                        UsageAnalyticsScreenView(vm: vm)
                    case .subUsers:
                        SubUsersScreenView(vm: vm)
                    case .lanShare:
                        LanShareScreenView(vm: vm)
                    case .logs:
                        LogsScreenView(vm: vm)
                    case .settings:
                        SettingsScreenView(vm: vm)
                    }
                }

                if vm.drawerOpen {
                    Color.black.opacity(0.6)
                        .ignoresSafeArea()
                        .onTapGesture { withAnimation(.easeOut(duration: 0.2)) { vm.drawerOpen = false } }

                    HStack {
                        NavigationDrawerView(vm: vm)
                            .frame(width: 280)
                            .transition(.move(edge: .leading))
                        Spacer()
                    }
                }
            }

            if !vm.toastMessage.isEmpty {
                VStack {
                    Spacer()
                    Text(vm.toastMessage)
                        .font(.system(size: 12.5, weight: .bold))
                        .foregroundColor(SeyyedTheme.textPrimary)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(Capsule().fill(SeyyedTheme.bgCardElevated.opacity(0.96)))
                        .overlay(Capsule().stroke(SeyyedTheme.borderActive.opacity(0.7), lineWidth: 1))
                        .shadow(color: .black.opacity(0.45), radius: 10, y: 4)
                        .padding(.bottom, 22)
                }
                .transition(.opacity)
            }
        }
        .environment(\.layoutDirection, vm.isFa ? .rightToLeft : .leftToRight)
    }
}

// MARK: - 2-Tab Auth View (Sign In + Sign Up with Sub Link)

struct AuthView: View {
    @ObservedObject var vm: AppViewModel
    @State private var username = ""
    @State private var password = ""
    @State private var subUrl = ""

    var body: some View {
        VStack(spacing: 18) {
            Spacer()

            VStack(spacing: 10) {
                BrandLogoView(size: 72)
                    .shadow(color: SeyyedTheme.borderActive.opacity(0.5), radius: 18)

                HStack(spacing: 6) {
                    Text("SEYYED")
                        .font(SeyyedTheme.brandFont(size: 24))
                        .foregroundColor(SeyyedTheme.textPrimary)
                    Text("MAC")
                        .font(.system(size: 11, weight: .bold, design: .monospaced))
                        .foregroundColor(SeyyedTheme.neonEmerald)
                        .padding(.horizontal, 7).padding(.vertical, 2)
                        .background(Capsule().fill(SeyyedTheme.neonEmerald.opacity(0.15)))
                }

                Text(vm.isFa ? "نسخه بومی اپل سیلیکون • هسته Xray 26.12.8 + سپر هوشمند" : "Native Apple Silicon • Xray 26.12.8 + Smart Shield")
                    .font(.system(size: 11.5))
                    .foregroundColor(SeyyedTheme.textMuted)
            }

            HStack(spacing: 6) {
                tabBtn(title: vm.isFa ? "ورود به حساب" : "Sign In", active: vm.authTab == 0) { vm.authTab = 0; vm.authError = "" }
                tabBtn(title: vm.isFa ? "ثبت‌نام با لینک اشتراک" : "Sign Up (Sub Link)", active: vm.authTab == 1) { vm.authTab = 1; vm.authError = "" }
            }
            .padding(4)
            .background(RoundedRectangle(cornerRadius: 12).fill(SeyyedTheme.bgCard))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
            .frame(maxWidth: 400)

            GlassCard(cornerRadius: 20, borderColor: SeyyedTheme.borderActive.opacity(0.45), padding: 18) {
                VStack(spacing: 12) {
                    if vm.authTab == 1 {
                        authField(icon: "link", placeholder: vm.isFa ? "لینک اشتراک (Subscription URL)" : "Subscription URL", text: $subUrl, isSecure: false)
                    }
                    authField(icon: "person.fill", placeholder: vm.isFa ? "نام کاربری" : "Username", text: $username, isSecure: false)
                    authField(icon: "lock.fill", placeholder: vm.isFa ? "رمز عبور" : "Password", text: $password, isSecure: true)

                    if !vm.authError.isEmpty {
                        Text(vm.authError)
                            .font(.system(size: 11.5, weight: .semibold))
                            .foregroundColor(SeyyedTheme.neonRed)
                            .multilineTextAlignment(.center)
                    }

                    Button {
                        Task {
                            if vm.authTab == 0 {
                                await vm.signIn(username: username, password: password)
                            } else {
                                await vm.signUp(subUrl: subUrl, username: username, password: password)
                            }
                        }
                    } label: {
                        HStack {
                            if vm.authBusy {
                                ProgressView().scaleEffect(0.7).tint(.white)
                            } else {
                                Text(vm.authTab == 0 ? (vm.isFa ? "ورود امن و دریافت سرورها" : "Sign In & Sync") : (vm.isFa ? "ساخت حساب و ورود" : "Create Account"))
                                    .font(.system(size: 13.5, weight: .bold))
                            }
                        }
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(RoundedRectangle(cornerRadius: 12).fill(SeyyedTheme.primaryGradient))
                    }
                    .buttonStyle(.plain)
                    .disabled(vm.authBusy)
                }
            }
            .frame(maxWidth: 400)

            Button {
                vm.copyToClipboard(vm.settings.deviceCode, toast: vm.isFa ? "کد سخت‌افزاری کپی شد" : "Hardware code copied")
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "cpu")
                    Text("\(vm.isFa ? "کد دستگاه:" : "Device:") \(vm.settings.deviceCode)")
                        .font(.system(size: 11, design: .monospaced))
                    Image(systemName: "doc.on.doc").font(.system(size: 10))
                }
                .foregroundColor(SeyyedTheme.textMuted)
                .padding(.horizontal, 12).padding(.vertical, 6)
                .background(Capsule().fill(SeyyedTheme.bgCard))
            }
            .buttonStyle(.plain)

            Spacer()
        }
        .padding(.horizontal, 24)
    }

    private func tabBtn(title: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 12, weight: .bold))
                .foregroundColor(active ? .white : SeyyedTheme.textMuted)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
                .background(RoundedRectangle(cornerRadius: 9).fill(active ? SeyyedTheme.primaryGradient : LinearGradient(colors: [.clear], startPoint: .leading, endPoint: .trailing)))
        }
        .buttonStyle(.plain)
    }

    private func authField(icon: String, placeholder: String, text: Binding<String>, isSecure: Bool) -> some View {
        HStack(spacing: 8) {
            Image(systemName: icon).foregroundColor(SeyyedTheme.neonViolet).frame(width: 18)
            if isSecure {
                SecureField(placeholder, text: text).textFieldStyle(.plain).foregroundColor(SeyyedTheme.textPrimary)
            } else {
                TextField(placeholder, text: text).textFieldStyle(.plain).foregroundColor(SeyyedTheme.textPrimary)
            }
        }
        .padding(.horizontal, 12).padding(.vertical, 10)
        .background(RoundedRectangle(cornerRadius: 11).fill(SeyyedTheme.bgInput))
        .overlay(RoundedRectangle(cornerRadius: 11).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
    }
}

// MARK: - Responsive Home Dashboard (Wide 2-Column >850px | Compact 1-Column <=850px)

struct HomeDashboardView: View {
    @ObservedObject var vm: AppViewModel
    @State private var showShieldModal = false
    @State private var showWarpModal = false
    @State private var showProfileModal = false
    @State private var spinAngle: Double = 0

    var isConnected: Bool { vm.tunnelState == .connected }
    var isConnecting: Bool { vm.tunnelState == .connecting }

    var shieldSummaryText: String {
        switch vm.settings.antiDpiMode.lowercased() {
        case "oob": return vm.isFa ? "همراه اول (OOB)" : "MCI (OOB)"
        case "fraga": return vm.isFa ? "ایرانسل (fragA)" : "Irancell (fragA)"
        case "auto": return vm.isFa ? "خودکار (هوشمند)" : "Auto (Smart)"
        default: return vm.isFa ? "خاموش" : "Off"
        }
    }

    var warpSummaryText: String {
        switch vm.settings.warpMode {
        case 1: return vm.isFa ? "هوشمند" : "Smart"
        case 2: return vm.isFa ? "کامل" : "Full"
        default: return vm.isFa ? "خاموش" : "Off"
        }
    }

    var body: some View {
        GeometryReader { geo in
            let isWide = geo.size.width > 850
            let heroRatio: CGFloat = geo.size.width > 1070 ? 0.59 : 0.56

            ZStack {
                VStack(spacing: 0) {
                    topBar(isWide: isWide)

                    if let ann = vm.announcements.first {
                        GlassCard(cornerRadius: 12, fillColor: SeyyedTheme.bgCardElevated, borderColor: SeyyedTheme.borderActive.opacity(0.6), padding: 9) {
                            HStack(spacing: 8) {
                                Text("📢")
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(vm.isFa ? ann.titleFa : ann.titleEn).font(.system(size: 11.5, weight: .bold)).foregroundColor(SeyyedTheme.neonViolet)
                                    Text(vm.isFa ? ann.bodyFa : ann.bodyEn).font(.system(size: 10.5)).foregroundColor(SeyyedTheme.textPrimary).lineLimit(2)
                                }
                                Spacer()
                            }
                        }
                        .padding(.horizontal, 18)
                        .padding(.top, 8)
                    }

                    if isWide {
                        HStack(spacing: 16) {
                            heroPanel(isWide: true)
                                .frame(width: max(460, (geo.size.width - 52) * heroRatio))
                            sideServerPickerPanel
                                .frame(maxWidth: .infinity)
                        }
                        .padding(.horizontal, 18)
                        .padding(.vertical, 14)
                        .frame(maxHeight: .infinity)
                    } else {
                        heroPanel(isWide: false)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 10)
                            .frame(maxHeight: .infinity)

                        compactBottomNavBar
                    }
                }

                if showShieldModal {
                    ShieldModalView(vm: vm, isPresented: $showShieldModal)
                }
                if showWarpModal {
                    WarpModalView(vm: vm, isPresented: $showWarpModal)
                }
                if showProfileModal {
                    ProfileModalView(vm: vm, isPresented: $showProfileModal)
                }
            }
        }
    }

    // MARK: Top Bar

    private func topBar(isWide: Bool) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                Button {
                    withAnimation(.easeOut(duration: 0.2)) { vm.drawerOpen = true }
                } label: {
                    Image(systemName: "line.3.horizontal")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(SeyyedTheme.textSecondary)
                        .frame(width: 34, height: 34)
                        .background(RoundedRectangle(cornerRadius: 10).fill(SeyyedTheme.bgCard))
                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
                }
                .buttonStyle(.plain)

                BrandLogoView(size: 30)

                Text("SEYYED")
                    .font(SeyyedTheme.brandFont(size: 16.5))
                    .foregroundColor(SeyyedTheme.textPrimary)

                if isWide {
                    Spacer()
                    HStack(spacing: 6) {
                        navPill(vm.isFa ? "خانه" : "Home", active: vm.currentScreen == .home) { vm.currentScreen = .home }
                        navPill(vm.isFa ? "رادار اینترنت" : "Radar", active: vm.currentScreen == .internetStatus) { vm.currentScreen = .internetStatus }
                        navPill(vm.isFa ? "مصرف" : "Usage", active: vm.currentScreen == .usage) { vm.currentScreen = .usage }
                        navPill(vm.isFa ? "تنظیمات" : "Settings", active: vm.currentScreen == .settings) { vm.currentScreen = .settings }
                    }
                    Spacer()
                } else {
                    Spacer()
                }

                Button {
                    vm.settings.language = vm.isFa ? "en" : "fa"
                    vm.saveSettings()
                } label: {
                    Text(vm.isFa ? "EN" : "FA")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundColor(SeyyedTheme.textSecondary)
                        .padding(.horizontal, 8).padding(.vertical, 6)
                        .background(RoundedRectangle(cornerRadius: 9).fill(SeyyedTheme.bgCard))
                        .overlay(RoundedRectangle(cornerRadius: 9).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
                }
                .buttonStyle(.plain)

                if !isWide {
                    Button { vm.currentScreen = .settings } label: {
                        Image(systemName: "gearshape.fill")
                            .font(.system(size: 13.5))
                            .foregroundColor(SeyyedTheme.textSecondary)
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(SeyyedTheme.bgCard))
                            .overlay(Circle().stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }

                Button { showProfileModal = true } label: {
                    HStack(spacing: 7) {
                        ZStack {
                            Circle()
                                .fill(SeyyedTheme.bgCardElevated)
                                .overlay(Circle().stroke(SeyyedTheme.borderActive, lineWidth: 1))
                                .frame(width: 26, height: 26)
                            Text(String((vm.vault.username.first ?? "S")).uppercased())
                                .font(SeyyedTheme.brandFont(size: 11.5))
                                .foregroundColor(SeyyedTheme.textPrimary)
                        }
                        if isWide {
                            Text(vm.vault.username.isEmpty ? "user" : vm.vault.username)
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(SeyyedTheme.textPrimary)
                                .lineLimit(1)
                        }
                    }
                    .padding(.horizontal, isWide ? 8 : 3)
                    .padding(.vertical, 4)
                    .background(Capsule().fill(SeyyedTheme.bgCard))
                    .overlay(Capsule().stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 18)
            .padding(.top, 12)
            .padding(.bottom, 10)

            Rectangle().fill(SeyyedTheme.borderSubtle).frame(height: 1)
        }
    }

    private func navPill(_ title: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 12.5, weight: active ? .bold : .medium))
                .foregroundColor(active ? SeyyedTheme.textPrimary : SeyyedTheme.textSecondary)
                .padding(.horizontal, 14)
                .padding(.vertical, 6)
                .background(RoundedRectangle(cornerRadius: 10).fill(active ? SeyyedTheme.bgCardElevated : Color.clear))
                .overlay(RoundedRectangle(cornerRadius: 10).stroke(active ? SeyyedTheme.borderActive.opacity(0.6) : Color.clear, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    // MARK: Hero Connect Panel

    private func heroPanel(isWide: Bool) -> some View {
        VStack(spacing: 10) {
            // Corner Utility Row: ISP Carrier Pill (opens Radar) + Live online count
            HStack {
                Button { vm.currentScreen = .internetStatus } label: {
                    HStack(spacing: 6) {
                        Circle().fill(SeyyedTheme.neonEmerald).frame(width: 6.5, height: 6.5)
                        Text(vm.ispNameFa)
                            .font(.system(size: 11.5, weight: .semibold))
                            .foregroundColor(SeyyedTheme.textSecondary)
                        if vm.totalOnlineRadar > 0 {
                            Text("• \(vm.totalOnlineRadar)")
                                .font(.system(size: 10.5, weight: .bold, design: .monospaced))
                                .foregroundColor(SeyyedTheme.neonEmerald)
                        }
                    }
                    .padding(.horizontal, 10).padding(.vertical, 5)
                    .background(Capsule().fill(SeyyedTheme.bgInput))
                    .overlay(Capsule().stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
                }
                .buttonStyle(.plain)

                Spacer()

                Text("PROXY")
                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                    .foregroundColor(SeyyedTheme.neonEmerald)
                    .padding(.horizontal, 8).padding(.vertical, 4)
                    .background(Capsule().fill(SeyyedTheme.neonEmerald.opacity(0.14)))
                    .overlay(Capsule().stroke(SeyyedTheme.neonEmerald.opacity(0.4), lineWidth: 1))
            }

            // Status + Floating Space Grotesk Timer
            VStack(spacing: 3) {
                HStack(spacing: 6) {
                    Circle().fill(statusColor).frame(width: 8, height: 8)
                    Text(statusTitle)
                        .font(.system(size: 14.5, weight: .bold))
                        .foregroundColor(statusColor)
                }

                Text(AppViewModel.formatTimer(vm.connectedSeconds))
                    .font(SeyyedTheme.timerFont(size: isWide ? 42 : 35))
                    .foregroundColor(SeyyedTheme.textPrimary)
                    .environment(\.layoutDirection, .leftToRight)

                if case .error(let msg) = vm.tunnelState {
                    Text(msg)
                        .font(.system(size: 11.5))
                        .foregroundColor(SeyyedTheme.neonRed)
                        .lineLimit(1)
                } else if isConnecting && !vm.statusHeadline.isEmpty {
                    Text(vm.statusHeadline)
                        .font(.system(size: 11.5))
                        .foregroundColor(SeyyedTheme.textSecondary)
                        .lineLimit(1)
                }
            }

            // Wave Art + Glowing 2.5x Halo Orb
            ZStack {
                if let waveImg = SeyyedAssets.image(named: isWide ? "wave-desktop.png" : "wave-mobile.png") {
                    Image(nsImage: waveImg)
                        .resizable()
                        .scaledToFill()
                        .opacity(isConnected ? 0.94 : (isConnecting ? 0.72 : 0.45))
                        .allowsHitTesting(false)
                }

                ZStack {
                    if let orbImg = SeyyedAssets.image(named: (isConnected || isConnecting) ? "power-on.png" : "power-off.png") {
                        Image(nsImage: orbImg)
                            .resizable()
                            .scaledToFit()
                            .frame(width: isWide ? 290 : 250, height: isWide ? 290 : 250)
                            .allowsHitTesting(false)
                    } else {
                        Circle()
                            .fill(isConnected ? SeyyedTheme.primaryGradient : LinearGradient(colors: [Color(hex: 0x1B1D2D), Color(hex: 0x11131F)], startPoint: .top, endPoint: .bottom))
                            .frame(width: 120, height: 120)
                            .overlay(Circle().stroke(isConnected ? SeyyedTheme.borderActive : SeyyedTheme.borderSubtle, lineWidth: 2))
                            .shadow(color: isConnected ? SeyyedTheme.borderActive.opacity(0.6) : .clear, radius: 24)
                        Image(systemName: "power")
                            .font(.system(size: 34, weight: .bold))
                            .foregroundColor(.white)
                    }

                    if isConnecting {
                        Circle()
                            .trim(from: 0, to: 0.28)
                            .stroke(Color.white, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                            .frame(width: isWide ? 124 : 110, height: isWide ? 124 : 110)
                            .rotationEffect(.degrees(spinAngle))
                            .onAppear {
                                withAnimation(.linear(duration: 1.0).repeatForever(autoreverses: false)) {
                                    spinAngle = 360
                                }
                            }
                            .onDisappear { spinAngle = 0 }
                            .allowsHitTesting(false)
                    }

                    // Orb-only hit target so halo never steals clicks
                    Button { vm.toggleConnection() } label: {
                        Circle()
                            .fill(Color.white.opacity(0.001))
                            .frame(width: isWide ? 120 : 108, height: isWide ? 120 : 108)
                    }
                    .buttonStyle(.plain)
                    .contentShape(Circle())
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .clipped()

            // Clickable Public IP Row
            Button {
                if !vm.exitIp.hasPrefix("---") {
                    vm.copyToClipboard(vm.exitIp, toast: vm.isFa ? "آی‌پی کپی شد: \(vm.exitIp)" : "IP copied: \(vm.exitIp)")
                }
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "globe").font(.system(size: 11.5)).foregroundColor(SeyyedTheme.neonViolet)
                    Text(vm.exitIp)
                        .font(SeyyedTheme.timerFont(size: 12.5))
                        .foregroundColor(SeyyedTheme.textSecondary)
                    if !vm.exitIp.hasPrefix("---") {
                        Image(systemName: "doc.on.doc").font(.system(size: 10)).foregroundColor(SeyyedTheme.textMuted)
                    }
                }
                .padding(.vertical, 2)
            }
            .buttonStyle(.plain)
            .environment(\.layoutDirection, .leftToRight)

            // Active Server Summary Card
            GlassCard(cornerRadius: 18, fillColor: SeyyedTheme.bgCardElevated, borderColor: Color(hex: 0x3A3163), padding: 12) {
                HStack(spacing: 10) {
                    if let p = vm.selectedProfile {
                        Text(p.flagEmoji)
                            .font(.system(size: 24))
                            .frame(width: 36, height: 36)
                            .background(Circle().fill(SeyyedTheme.bgInput))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(p.displayName(isFa: vm.isFa))
                                .font(.system(size: 14, weight: .bold))
                                .foregroundColor(SeyyedTheme.textPrimary)
                                .lineLimit(1)
                            HStack(spacing: 5) {
                                Text(p.protocolBadge)
                                    .font(.system(size: 10.5, weight: .semibold, design: .monospaced))
                                    .foregroundColor(SeyyedTheme.textMuted)
                                if vm.activeShieldTag != "none" {
                                    Text("• 🛡 \(vm.activeShieldTag.uppercased())")
                                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                                        .foregroundColor(SeyyedTheme.neonEmerald)
                                }
                            }
                        }
                    } else {
                        Text("🌐").font(.system(size: 22))
                        Text(vm.isFa ? "انتخاب سرور" : "Select Server").font(.system(size: 14, weight: .bold)).foregroundColor(SeyyedTheme.textPrimary)
                    }
                    Spacer()

                    Button { Task { await vm.refreshActivePing() } } label: {
                        let ms = vm.livePingMs != -1 ? vm.livePingMs : (vm.selectedProfile?.latencyMs ?? -1)
                        HStack(spacing: 4) {
                            Circle().fill(ms > 0 ? SeyyedTheme.neonEmerald : (ms == 0 ? SeyyedTheme.neonRed : SeyyedTheme.textMuted)).frame(width: 6, height: 6)
                            Text(ms == -2 ? "..." : (ms > 0 ? "\(ms) ms" : (ms == 0 ? "Timeout" : "Ping")))
                                .font(SeyyedTheme.timerFont(size: 11))
                                .foregroundColor(ms > 0 ? SeyyedTheme.neonEmerald : (ms == 0 ? SeyyedTheme.neonRed : SeyyedTheme.textSecondary))
                        }
                        .padding(.horizontal, 9).padding(.vertical, 5)
                        .background(Capsule().fill(SeyyedTheme.neonEmerald.opacity(0.12)))
                        .overlay(Capsule().stroke(SeyyedTheme.neonEmerald.opacity(0.35), lineWidth: 1))
                    }
                    .buttonStyle(.plain)

                    if !isWide {
                        Image(systemName: vm.isFa ? "chevron.left" : "chevron.right")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(SeyyedTheme.textMuted)
                    }
                }
            }
            .contentShape(Rectangle())
            .onTapGesture { if !isWide { vm.currentScreen = .servers } }

            // Dual Live Speed Sparklines (Download #4FE4BD | Upload #AE94FF)
            HStack(spacing: 10) {
                GlassCard(cornerRadius: 16, fillColor: SeyyedTheme.bgInput, borderColor: SeyyedTheme.borderSubtle, padding: 10) {
                    VStack(spacing: 5) {
                        HStack {
                            Text(vm.isFa ? "↓ دانلود" : "↓ Down").font(.system(size: 10.5, weight: .semibold)).foregroundColor(SeyyedTheme.textMuted)
                            Spacer()
                            Text(AppViewModel.formatSpeed(vm.downSpeedBps))
                                .font(SeyyedTheme.timerFont(size: 12))
                                .foregroundColor(SeyyedTheme.neonEmerald)
                        }
                        LiveSparklineView(samples: vm.downHistory, accentColor: SeyyedTheme.neonEmerald)
                            .frame(height: 26)
                    }
                }

                GlassCard(cornerRadius: 16, fillColor: SeyyedTheme.bgInput, borderColor: SeyyedTheme.borderSubtle, padding: 10) {
                    VStack(spacing: 5) {
                        HStack {
                            Text(vm.isFa ? "↑ آپلود" : "↑ Up").font(.system(size: 10.5, weight: .semibold)).foregroundColor(SeyyedTheme.textMuted)
                            Spacer()
                            Text(AppViewModel.formatSpeed(vm.upSpeedBps))
                                .font(SeyyedTheme.timerFont(size: 12))
                                .foregroundColor(SeyyedTheme.neonViolet)
                        }
                        LiveSparklineView(samples: vm.upHistory, accentColor: SeyyedTheme.neonViolet)
                            .frame(height: 26)
                    }
                }
            }
            .environment(\.layoutDirection, .leftToRight)

            // Compact Mode Shortcut Cards (Shield + WARP)
            if !isWide {
                shieldAndWarpShortcutRow
            }
        }
        .padding(isWide ? 18 : 2)
        .background(
            Group {
                if isWide {
                    RoundedRectangle(cornerRadius: 24, style: .continuous)
                        .fill(SeyyedTheme.bgCard)
                        .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
                }
            }
        )
    }

    // MARK: Wide Desktop Persistent Server Picker Panel

    private var sideServerPickerPanel: some View {
        VStack(spacing: 10) {
            HStack {
                Text(vm.isFa ? "انتخاب سرور" : "Select Server")
                    .font(.system(size: 15.5, weight: .bold))
                    .foregroundColor(SeyyedTheme.textPrimary)
                Spacer()
                Button { Task { await vm.pingAllServers() } } label: {
                    HStack(spacing: 4) {
                        if vm.isPingingAll { ProgressView().scaleEffect(0.55) }
                        Text(vm.isFa ? "📡 تست پینگ" : "📡 Ping")
                            .font(.system(size: 11, weight: .bold))
                            .foregroundColor(SeyyedTheme.textPrimary)
                    }
                    .padding(.horizontal, 10).padding(.vertical, 5)
                    .background(RoundedRectangle(cornerRadius: 10).fill(SeyyedTheme.bgInput))
                    .overlay(RoundedRectangle(cornerRadius: 10).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
                }
                .buttonStyle(.plain)

                Button { vm.onlyFavorites.toggle() } label: {
                    Image(systemName: vm.onlyFavorites ? "star.fill" : "star")
                        .font(.system(size: 12))
                        .foregroundColor(vm.onlyFavorites ? SeyyedTheme.neonAmber : SeyyedTheme.textMuted)
                        .frame(width: 30, height: 28)
                        .background(RoundedRectangle(cornerRadius: 9).fill(SeyyedTheme.bgInput))
                        .overlay(RoundedRectangle(cornerRadius: 9).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }

            HStack(spacing: 8) {
                HStack(spacing: 6) {
                    Image(systemName: "magnifyingglass").font(.system(size: 12)).foregroundColor(SeyyedTheme.textMuted)
                    TextField(vm.isFa ? "جستجوی سرور یا کشور..." : "Search servers...", text: $vm.searchQuery)
                        .textFieldStyle(.plain)
                        .font(.system(size: 12))
                        .foregroundColor(SeyyedTheme.textPrimary)
                }
                .padding(.horizontal, 10).padding(.vertical, 8)
                .background(RoundedRectangle(cornerRadius: 12).fill(SeyyedTheme.bgInput))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))

                Button {
                    vm.settings.smartAutoBest.toggle()
                    vm.saveSettings()
                    if vm.settings.smartAutoBest { Task { await vm.connectBestPing() } }
                } label: {
                    Text(vm.isFa ? "⚡ خودکار" : "⚡ Auto")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundColor(vm.settings.smartAutoBest ? SeyyedTheme.neonEmerald : SeyyedTheme.textSecondary)
                        .padding(.horizontal, 10).padding(.vertical, 8)
                        .background(RoundedRectangle(cornerRadius: 11).fill(vm.settings.smartAutoBest ? SeyyedTheme.neonEmerald.opacity(0.14) : SeyyedTheme.bgInput))
                        .overlay(RoundedRectangle(cornerRadius: 11).stroke(vm.settings.smartAutoBest ? SeyyedTheme.neonEmerald.opacity(0.5) : SeyyedTheme.borderSubtle, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }

            ScrollView {
                LazyVStack(spacing: 7) {
                    ForEach(vm.filteredProfiles) { profile in
                        ServerRowCard(vm: vm, profile: profile)
                    }
                }
            }

            shieldAndWarpShortcutRow
        }
        .padding(16)
        .background(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .fill(SeyyedTheme.bgCard)
                .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
        )
    }

    private var shieldAndWarpShortcutRow: some View {
        HStack(spacing: 8) {
            Button { showShieldModal = true } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(vm.isFa ? "🛡 سپر اتصال" : "🛡 Shield").font(.system(size: 12, weight: .bold)).foregroundColor(SeyyedTheme.textPrimary)
                        Text(shieldSummaryText).font(.system(size: 10.5)).foregroundColor(vm.settings.antiDpiMode == "off" ? SeyyedTheme.textMuted : SeyyedTheme.neonEmerald).lineLimit(1)
                    }
                    Spacer()
                    Image(systemName: vm.isFa ? "chevron.left" : "chevron.right").font(.system(size: 11)).foregroundColor(SeyyedTheme.textMuted)
                }
                .padding(.horizontal, 12).padding(.vertical, 9)
                .background(RoundedRectangle(cornerRadius: 14).fill(SeyyedTheme.bgInput))
                .overlay(RoundedRectangle(cornerRadius: 14).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
            }
            .buttonStyle(.plain)

            Button { showWarpModal = true } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(vm.isFa ? "☁ وارپ" : "☁ WARP").font(.system(size: 12, weight: .bold)).foregroundColor(SeyyedTheme.textPrimary)
                        Text(warpSummaryText).font(.system(size: 10.5)).foregroundColor(vm.settings.warpMode == 0 ? SeyyedTheme.textMuted : SeyyedTheme.neonViolet).lineLimit(1)
                    }
                    Spacer()
                    Image(systemName: vm.isFa ? "chevron.left" : "chevron.right").font(.system(size: 11)).foregroundColor(SeyyedTheme.textMuted)
                }
                .padding(.horizontal, 12).padding(.vertical, 9)
                .background(RoundedRectangle(cornerRadius: 14).fill(SeyyedTheme.bgInput))
                .overlay(RoundedRectangle(cornerRadius: 14).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
            }
            .buttonStyle(.plain)
        }
    }

    private var compactBottomNavBar: some View {
        VStack(spacing: 0) {
            Rectangle().fill(SeyyedTheme.borderSubtle).frame(height: 1)
            HStack {
                bottomTab("house.fill", vm.isFa ? "خانه" : "Home", .home)
                bottomTab("globe", vm.isFa ? "سرورها" : "Servers", .servers)
                bottomTab("dot.radiowaves.left.and.right", vm.isFa ? "رادار اینترنت" : "Radar", .internetStatus)
                bottomTab("chart.pie.fill", vm.isFa ? "مصرف" : "Usage", .usage)
            }
            .frame(height: 58)
            .background(SeyyedTheme.bgSurface)
        }
    }

    private func bottomTab(_ icon: String, _ title: String, _ target: AppScreen) -> some View {
        let active = vm.currentScreen == target
        return Button { vm.currentScreen = target } label: {
            VStack(spacing: 4) {
                RoundedRectangle(cornerRadius: 2).fill(active ? Color(hex: 0x8B5CFF) : Color.clear).frame(width: 26, height: 2.5)
                Image(systemName: icon).font(.system(size: 14)).foregroundColor(active ? Color(hex: 0x8B5CFF) : SeyyedTheme.textMuted)
                Text(title).font(.system(size: 10.5, weight: active ? .bold : .medium)).foregroundColor(active ? SeyyedTheme.textPrimary : SeyyedTheme.textMuted)
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(.plain)
    }

    private var statusColor: Color {
        switch vm.tunnelState {
        case .connected: return SeyyedTheme.neonEmerald
        case .connecting: return SeyyedTheme.neonAmber
        case .error: return SeyyedTheme.neonRed
        case .disconnected: return SeyyedTheme.textSecondary
        }
    }

    private var statusTitle: String {
        switch vm.tunnelState {
        case .connected: return vm.isFa ? "اتصال امن" : "Secured"
        case .connecting: return vm.isFa ? "در حال اتصال..." : "Connecting..."
        case .error: return vm.isFa ? "خطای اتصال" : "Connection Error"
        case .disconnected: return vm.isFa ? "قطع شده" : "Disconnected"
        }
    }
}

// MARK: - Centered Dark-Glass Modals (Shield, WARP, Profile)

struct ShieldModalView: View {
    @ObservedObject var vm: AppViewModel
    @Binding var isPresented: Bool

    var body: some View {
        ZStack {
            Color.black.opacity(0.65).ignoresSafeArea().onTapGesture { isPresented = false }
            GlassCard(cornerRadius: 22, fillColor: SeyyedTheme.bgCard, borderColor: SeyyedTheme.borderActive.opacity(0.6), padding: 20) {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text(vm.isFa ? "🛡 سپر عبور هوشمند (Anti-DPI)" : "🛡 Anti-DPI Shield")
                            .font(.system(size: 15, weight: .bold)).foregroundColor(SeyyedTheme.textPrimary)
                        Spacer()
                        Button { isPresented = false } label: {
                            Image(systemName: "xmark").foregroundColor(SeyyedTheme.textMuted)
                        }.buttonStyle(.plain)
                    }
                    shieldOption("off", vm.isFa ? "خاموش (استاندارد)" : "Off (Standard)", vm.isFa ? "اتصال مستقیم و پایدار بدون تغییر بسته‌ها" : "Clean standard connection")
                    shieldOption("auto", vm.isFa ? "خودکار (هوشمند)" : "Auto (Smart)", vm.isFa ? "تشخیص خودکار اپراتور و انتخاب بهترین سپر" : "Auto-detect carrier and pick optimal shield")
                    shieldOption("oob", vm.isFa ? "همراه اول و پیشگامان (OOB)" : "MCI & Pishgaman (OOB)", vm.isFa ? "تکنیک TCP OOB مخصوص همراه اول و پیشگامان" : "TCP OOB bypass for MCI & Pishgaman")
                    shieldOption("fragA", vm.isFa ? "ایرانسل و مخابرات (fragA)" : "Irancell & TCI (fragA)", vm.isFa ? "فرگمنت دو مرحله‌ای مخصوص ایرانسل و مخابرات" : "Multi-stage TLS fragment for Irancell & TCI")
                }
            }
            .frame(maxWidth: 420)
            .padding(20)
        }
    }

    private func shieldOption(_ key: String, _ title: String, _ desc: String) -> some View {
        let active = vm.settings.antiDpiMode.lowercased() == key.lowercased()
        return Button {
            vm.setAntiDpiMode(key)
            isPresented = false
        } label: {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).font(.system(size: 13, weight: .bold)).foregroundColor(SeyyedTheme.textPrimary)
                    Text(desc).font(.system(size: 11)).foregroundColor(SeyyedTheme.textMuted)
                }
                Spacer()
                if active { Image(systemName: "checkmark.circle.fill").foregroundColor(SeyyedTheme.neonEmerald) }
            }
            .padding(12)
            .background(RoundedRectangle(cornerRadius: 14).fill(active ? SeyyedTheme.bgCardElevated : SeyyedTheme.bgInput))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(active ? SeyyedTheme.borderActive : SeyyedTheme.borderSubtle, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

struct WarpModalView: View {
    @ObservedObject var vm: AppViewModel
    @Binding var isPresented: Bool

    var body: some View {
        ZStack {
            Color.black.opacity(0.65).ignoresSafeArea().onTapGesture { isPresented = false }
            GlassCard(cornerRadius: 22, fillColor: SeyyedTheme.bgCard, borderColor: SeyyedTheme.borderActive.opacity(0.6), padding: 20) {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text(vm.isFa ? "☁ کلودفلر وارپ (WARP)" : "☁ Cloudflare WARP")
                            .font(.system(size: 15, weight: .bold)).foregroundColor(SeyyedTheme.textPrimary)
                        Spacer()
                        Button { isPresented = false } label: {
                            Image(systemName: "xmark").foregroundColor(SeyyedTheme.textMuted)
                        }.buttonStyle(.plain)
                    }
                    warpOption(0, vm.isFa ? "خاموش" : "Off", vm.isFa ? "عبور مستقیم ترافیک از آی‌پی سرور انتخابی" : "Use server IP directly")
                    warpOption(1, vm.isFa ? "هوشمند (Smart WARP)" : "Smart WARP", vm.isFa ? "مخصوص ChatGPT، Gemini، Claude و سرویس‌های حساس به IP" : "Routes AI & IP-sensitive services via WARP")
                    warpOption(2, vm.isFa ? "کامل (Full WARP)" : "Full WARP", vm.isFa ? "عبور تمام ترافیک خروجی از آی‌پی کلودفلر" : "Routes all traffic via Cloudflare WARP")
                }
            }
            .frame(maxWidth: 420)
            .padding(20)
        }
    }

    private func warpOption(_ mode: Int, _ title: String, _ desc: String) -> some View {
        let active = vm.settings.warpMode == mode
        return Button {
            vm.setWarpMode(mode)
            isPresented = false
        } label: {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).font(.system(size: 13, weight: .bold)).foregroundColor(SeyyedTheme.textPrimary)
                    Text(desc).font(.system(size: 11)).foregroundColor(SeyyedTheme.textMuted)
                }
                Spacer()
                if active { Image(systemName: "checkmark.circle.fill").foregroundColor(SeyyedTheme.neonEmerald) }
            }
            .padding(12)
            .background(RoundedRectangle(cornerRadius: 14).fill(active ? SeyyedTheme.bgCardElevated : SeyyedTheme.bgInput))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(active ? SeyyedTheme.borderActive : SeyyedTheme.borderSubtle, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

struct ProfileModalView: View {
    @ObservedObject var vm: AppViewModel
    @Binding var isPresented: Bool

    var body: some View {
        ZStack {
            Color.black.opacity(0.65).ignoresSafeArea().onTapGesture { isPresented = false }
            GlassCard(cornerRadius: 22, fillColor: SeyyedTheme.bgCard, borderColor: SeyyedTheme.borderActive.opacity(0.6), padding: 20) {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text(vm.isFa ? "حساب کاربری" : "Account Profile")
                            .font(.system(size: 15.5, weight: .bold)).foregroundColor(SeyyedTheme.textPrimary)
                        Spacer()
                        Button {
                            Task { await vm.syncSubscription(silent: false) }
                        } label: {
                            Image(systemName: "arrow.clockwise").foregroundColor(SeyyedTheme.neonViolet)
                        }.buttonStyle(.plain)
                        Button { isPresented = false } label: {
                            Image(systemName: "xmark").foregroundColor(SeyyedTheme.textMuted)
                        }.buttonStyle(.plain)
                    }

                    let total = vm.vault.quota.totalBytes
                    let used = vm.vault.quota.usedBytes
                    let ratio = total > 0 ? min(1.0, Double(used) / Double(total)) : 0.15

                    GlassCard(cornerRadius: 16, fillColor: SeyyedTheme.bgCardElevated, borderColor: SeyyedTheme.borderActive.opacity(0.5), padding: 13) {
                        VStack(alignment: .leading, spacing: 7) {
                            HStack {
                                Text(vm.vault.username).font(.system(size: 15, weight: .bold)).foregroundColor(SeyyedTheme.textPrimary)
                                Spacer()
                                if vm.vault.quota.remainingDays > 0 {
                                    Text(vm.isFa ? "\(vm.vault.quota.remainingDays) روز باقی‌مانده" : "\(vm.vault.quota.remainingDays)d left")
                                        .font(.system(size: 10.5, weight: .bold))
                                        .foregroundColor(SeyyedTheme.neonEmerald)
                                        .padding(.horizontal, 8).padding(.vertical, 3)
                                        .background(Capsule().fill(SeyyedTheme.neonEmerald.opacity(0.15)))
                                }
                            }
                            Text("\(AppViewModel.formatBytes(used)) / \(total > 0 ? AppViewModel.formatBytes(total) : "∞")")
                                .font(SeyyedTheme.timerFont(size: 11.5))
                                .foregroundColor(SeyyedTheme.textSecondary)
                            GeometryReader { geo in
                                ZStack(alignment: .leading) {
                                    Capsule().fill(SeyyedTheme.bgInput)
                                    Capsule().fill(SeyyedTheme.emeraldGradient).frame(width: max(8, geo.size.width * ratio))
                                }
                            }
                            .frame(height: 5.5)
                        }
                    }

                    if !vm.vault.quota.isSubUser && !vm.vault.quota.subUrl.isEmpty {
                        profileBtn(vm.isFa ? "📋 کپی لینک اشتراک (Subscription)" : "📋 Copy Subscription Link", color: SeyyedTheme.neonEmerald) {
                            vm.copyToClipboard(vm.vault.quota.subUrl, toast: vm.isFa ? "لینک اشتراک کپی شد ✓" : "Sub link copied ✓")
                            isPresented = false
                        }
                    }
                    if vm.vault.quota.canManageSubUsers {
                        profileBtn(vm.isFa ? "👥 کاربران زیرمجموعه" : "👥 Sub-Users") { isPresented = false; vm.currentScreen = .subUsers }
                    }
                    profileBtn(vm.isFa ? "🤖 رادار هوش مصنوعی" : "🤖 AI Radar") { isPresented = false; vm.currentScreen = .aiRadar }
                    profileBtn(vm.isFa ? "📡 اشتراک اینترنت (LAN Share)" : "📡 LAN Share") { isPresented = false; vm.currentScreen = .lanShare }
                    profileBtn(vm.isFa ? "📜 لاگ‌های زنده هسته" : "📜 Live Core Logs") { isPresented = false; vm.currentScreen = .logs }
                    profileBtn(vm.isFa ? "⚙ تنظیمات و تغییر رمز عبور" : "⚙ Settings & Credentials") { isPresented = false; vm.currentScreen = .settings }
                    profileBtn(vm.isFa ? "🚪 خروج از حساب" : "🚪 Sign Out", color: SeyyedTheme.neonRed) {
                        isPresented = false
                        Task { await vm.logout() }
                    }
                }
            }
            .frame(maxWidth: 420)
            .padding(20)
        }
    }

    private func profileBtn(_ title: String, color: Color = SeyyedTheme.textPrimary, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                Text(title).font(.system(size: 12.5, weight: .bold)).foregroundColor(color)
                Spacer()
                Image(systemName: vm.isFa ? "chevron.left" : "chevron.right").font(.system(size: 11)).foregroundColor(SeyyedTheme.textMuted)
            }
            .padding(.horizontal, 12).padding(.vertical, 9)
            .background(RoundedRectangle(cornerRadius: 12).fill(SeyyedTheme.bgInput))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Slide-Out Navigation Drawer

struct NavigationDrawerView: View {
    @ObservedObject var vm: AppViewModel

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                BrandLogoView(size: 36)
                VStack(alignment: .leading, spacing: 2) {
                    Text("SEYYED").font(SeyyedTheme.brandFont(size: 15)).foregroundColor(SeyyedTheme.textPrimary)
                    Text(vm.vault.username).font(.system(size: 11.5)).foregroundColor(SeyyedTheme.neonEmerald)
                }
                Spacer()
                Button {
                    withAnimation(.easeOut(duration: 0.2)) { vm.drawerOpen = false }
                } label: {
                    Image(systemName: "xmark").foregroundColor(SeyyedTheme.textMuted)
                }
                .buttonStyle(.plain)
            }
            .padding(.bottom, 10)

            Divider().background(SeyyedTheme.borderSubtle)

            drawerRow("house.fill", vm.isFa ? "خانه" : "Home", .home)
            drawerRow("globe", vm.isFa ? "لیست سرورها و کشورها" : "Servers", .servers)
            drawerRow("dot.radiowaves.left.and.right", vm.isFa ? "رادار وضعیت اینترنت" : "Live ISP Radar", .internetStatus)
            drawerRow("sparkles", vm.isFa ? "پایش هوش مصنوعی (AI Radar)" : "AI Radar", .aiRadar)
            drawerRow("chart.bar.xaxis", vm.isFa ? "آمار و آنالیز مصرف" : "Usage Analytics", .usage)
            if vm.vault.quota.canManageSubUsers {
                drawerRow("person.2.fill", vm.isFa ? "مدیریت کاربران زیرمجموعه" : "Sub-Users", .subUsers)
            }
            drawerRow("wifi", vm.isFa ? "اشتراک‌گذاری Wi-Fi / LAN" : "LAN Share", .lanShare)
            drawerRow("terminal.fill", vm.isFa ? "لاگ‌های زنده هسته" : "Live Logs", .logs)
            drawerRow("gearshape.fill", vm.isFa ? "تنظیمات" : "Settings", .settings)

            Spacer()

            Divider().background(SeyyedTheme.borderSubtle)

            Button {
                Task { await vm.logout() }
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: "rectangle.portrait.and.arrow.right").foregroundColor(SeyyedTheme.neonRed)
                    Text(vm.isFa ? "خروج از حساب" : "Sign Out").font(.system(size: 13, weight: .bold)).foregroundColor(SeyyedTheme.neonRed)
                }
                .padding(.vertical, 8)
            }
            .buttonStyle(.plain)

            Text("Seyyed macOS v\(BuildSecrets.versionName) • Apple Silicon")
                .font(.system(size: 10))
                .foregroundColor(SeyyedTheme.textMuted)
        }
        .padding(18)
        .frame(maxHeight: .infinity)
        .background(SeyyedTheme.bgSurface)
        .overlay(Rectangle().frame(width: 1).foregroundColor(SeyyedTheme.borderSubtle), alignment: .trailing)
    }

    private func drawerRow(_ icon: String, _ title: String, _ target: AppScreen) -> some View {
        let active = vm.currentScreen == target
        return Button {
            vm.currentScreen = target
            withAnimation(.easeOut(duration: 0.2)) { vm.drawerOpen = false }
        } label: {
            HStack(spacing: 10) {
                Image(systemName: icon)
                    .font(.system(size: 13))
                    .foregroundColor(active ? SeyyedTheme.neonViolet : SeyyedTheme.textMuted)
                    .frame(width: 22)
                Text(title)
                    .font(.system(size: 13, weight: active ? .bold : .medium))
                    .foregroundColor(active ? SeyyedTheme.textPrimary : SeyyedTheme.textSecondary)
                Spacer()
            }
            .padding(.horizontal, 10).padding(.vertical, 9)
            .background(RoundedRectangle(cornerRadius: 10).fill(active ? SeyyedTheme.bgCardElevated : Color.clear))
        }
        .buttonStyle(.plain)
    }
}
