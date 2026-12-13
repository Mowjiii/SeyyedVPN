import SwiftUI
import AppKit

@main
struct SeyyedMacApp: App {
    @StateObject private var vm = AppViewModel()

    var body: some Scene {
        WindowGroup("Seyyed") {
            RootShellView(vm: vm)
                .frame(minWidth: 440, idealWidth: 460, maxWidth: 520, minHeight: 740, idealHeight: 820, maxHeight: 920)
                .preferredColorScheme(.dark)
                .onReceive(NotificationCenter.default.publisher(for: NSApplication.willTerminateNotification)) { _ in
                    vm.shutdownForAppExit()
                }
        }
        .windowStyle(.hiddenTitleBar)
        .windowResizability(.contentSize)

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
            // Deep Obsidian-Neon ambient backdrop
            SeyyedTheme.bgDeep.ignoresSafeArea()
            RadialGradient(
                colors: [
                    (vm.tunnelState == .connected ? SeyyedTheme.neonEmerald : SeyyedTheme.neonViolet).opacity(0.18),
                    Color.clear
                ],
                center: .center,
                startRadius: 20,
                endRadius: 340
            )
            .ignoresSafeArea()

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

                // Slide-Out Navigation Drawer
                if vm.drawerOpen {
                    Color.black.opacity(0.55)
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

            // Floating Toast Overlay
            if !vm.toastMessage.isEmpty {
                VStack {
                    Spacer()
                    Text(vm.toastMessage)
                        .font(.system(size: 12.5, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(Capsule().fill(Color(hex: 0x1E293B).opacity(0.95)))
                        .overlay(Capsule().stroke(SeyyedTheme.neonCyan.opacity(0.6), lineWidth: 1))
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
                    .shadow(color: SeyyedTheme.neonViolet.opacity(0.55), radius: 18)

                HStack(spacing: 4) {
                    Text("SEYYED")
                        .font(.system(size: 24, weight: .black, design: .rounded))
                        .foregroundColor(.white)
                    Text("MAC")
                        .font(.system(size: 11, weight: .bold, design: .monospaced))
                        .foregroundColor(SeyyedTheme.neonCyan)
                        .padding(.horizontal, 6).padding(.vertical, 2)
                        .background(Capsule().fill(SeyyedTheme.neonCyan.opacity(0.15)))
                }

                Text(vm.isFa ? "نسخه بومی اپل سیلیکون • هسته Xray 26.12.8 + ضد فیلترینگ هوشمند" : "Native Apple Silicon • Xray 26.12.8 + Smart Anti-DPI")
                    .font(.system(size: 11.5))
                    .foregroundColor(SeyyedTheme.textMuted)
            }

            // Segmented Tabs: Sign In / Sign Up
            HStack(spacing: 6) {
                tabBtn(title: vm.isFa ? "ورود به حساب" : "Sign In", active: vm.authTab == 0) { vm.authTab = 0; vm.authError = "" }
                tabBtn(title: vm.isFa ? "ثبت‌نام با لینک اشتراک" : "Sign Up (Sub Link)", active: vm.authTab == 1) { vm.authTab = 1; vm.authError = "" }
            }
            .padding(4)
            .background(RoundedRectangle(cornerRadius: 12).fill(SeyyedTheme.bgCard))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
            .padding(.horizontal, 26)

            GlassCard(cornerRadius: 18, borderColor: SeyyedTheme.neonViolet.opacity(0.35), padding: 18) {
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
            .padding(.horizontal, 26)

            // Copyable Hardware Code for Whitelist
            Button {
                vm.copyToClipboard(vm.settings.deviceCode, toast: vm.isFa ? "کد سخت‌افزاری کپی شد" : "Hardware code copied")
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "cpu")
                    Text("\(vm.isFa ? "کد دستگاه:" : "Device:") \(vm.settings.deviceCode)")
                        .font(.system(size: 11, design: .monospaced))
                    Image(systemName: "doc.on.doc")
                        .font(.system(size: 10))
                }
                .foregroundColor(SeyyedTheme.textMuted)
                .padding(.horizontal, 12).padding(.vertical, 6)
                .background(Capsule().fill(SeyyedTheme.bgCard))
            }
            .buttonStyle(.plain)

            Spacer()
        }
    }

    private func tabBtn(title: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 12, weight: .bold))
                .foregroundColor(active ? .white : SeyyedTheme.textMuted)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
                .background(RoundedRectangle(cornerRadius: 9).fill(active ? SeyyedTheme.neonViolet.opacity(0.85) : Color.clear))
        }
        .buttonStyle(.plain)
    }

    private func authField(icon: String, placeholder: String, text: Binding<String>, isSecure: Bool) -> some View {
        HStack(spacing: 8) {
            Image(systemName: icon)
                .foregroundColor(SeyyedTheme.neonCyan)
                .frame(width: 18)
            if isSecure {
                SecureField(placeholder, text: text)
                    .textFieldStyle(.plain)
                    .foregroundColor(.white)
            } else {
                TextField(placeholder, text: text)
                    .textFieldStyle(.plain)
                    .foregroundColor(.white)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(RoundedRectangle(cornerRadius: 11).fill(Color(hex: 0x0B0E1D)))
        .overlay(RoundedRectangle(cornerRadius: 11).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
    }
}

// MARK: - Home Dashboard (1-to-1 Parity with Windows & Android)

struct HomeDashboardView: View {
    @ObservedObject var vm: AppViewModel
    @State private var showDpiHelp = false

    var orbAccent: Color {
        switch vm.tunnelState {
        case .connected: return SeyyedTheme.neonEmerald
        case .connecting: return SeyyedTheme.neonAmber
        case .error: return SeyyedTheme.neonRed
        case .disconnected: return SeyyedTheme.neonCyan
        }
    }

    var body: some View {
        VStack(spacing: 11) {
            // 1. Top Header Bar
            HStack(spacing: 10) {
                Button {
                    withAnimation(.easeOut(duration: 0.2)) { vm.drawerOpen = true }
                } label: {
                    Image(systemName: "line.3.horizontal")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(.white)
                        .frame(width: 34, height: 34)
                        .background(RoundedRectangle(cornerRadius: 10).fill(SeyyedTheme.bgCard))
                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
                }
                .buttonStyle(.plain)

                BrandLogoView(size: 32)

                Text("SEYYED")
                    .font(.system(size: 16, weight: .black, design: .rounded))
                    .foregroundColor(.white)

                Text("PROXY")
                    .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                    .foregroundColor(SeyyedTheme.neonEmerald)
                    .padding(.horizontal, 7).padding(.vertical, 3)
                    .background(Capsule().fill(SeyyedTheme.neonEmerald.opacity(0.14)))
                    .overlay(Capsule().stroke(SeyyedTheme.neonEmerald.opacity(0.45), lineWidth: 1))

                Spacer()

                Button {
                    vm.settings.language = vm.isFa ? "en" : "fa"
                    vm.saveSettings()
                } label: {
                    Text(vm.isFa ? "EN" : "FA")
                        .font(.system(size: 11.5, weight: .bold))
                        .foregroundColor(SeyyedTheme.textPrimary)
                        .padding(.horizontal, 8).padding(.vertical, 5)
                        .background(RoundedRectangle(cornerRadius: 8).fill(SeyyedTheme.bgCard))
                }
                .buttonStyle(.plain)

                Button { vm.currentScreen = .settings } label: {
                    Image(systemName: "gearshape.fill")
                        .font(.system(size: 14))
                        .foregroundColor(SeyyedTheme.neonViolet)
                        .frame(width: 32, height: 32)
                        .background(Circle().fill(SeyyedTheme.bgCard))
                        .overlay(Circle().stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)

            // 2. Announcement Banner (if any)
            if let ann = vm.announcements.first {
                GlassCard(cornerRadius: 12, borderColor: SeyyedTheme.neonAmber.opacity(0.45), padding: 9) {
                    HStack(spacing: 8) {
                        Text("📢")
                        VStack(alignment: .leading, spacing: 2) {
                            Text(vm.isFa ? ann.titleFa : ann.titleEn)
                                .font(.system(size: 11.5, weight: .bold)).foregroundColor(SeyyedTheme.neonAmber)
                            Text(vm.isFa ? ann.bodyFa : ann.bodyEn)
                                .font(.system(size: 10.5)).foregroundColor(SeyyedTheme.textPrimary).lineLimit(2)
                        }
                        Spacer()
                    }
                }
                .padding(.horizontal, 16)
            }

            // 3. Account Quota Card
            GlassCard(cornerRadius: 16, borderColor: SeyyedTheme.borderSubtle, padding: 12) {
                VStack(spacing: 8) {
                    HStack {
                        HStack(spacing: 6) {
                            Circle().fill(SeyyedTheme.neonEmerald).frame(width: 7, height: 7)
                            Text(vm.vault.username)
                                .font(.system(size: 13.5, weight: .bold))
                                .foregroundColor(.white)
                        }
                        Spacer()
                        if vm.vault.quota.remainingDays > 0 {
                            Text(vm.isFa ? "\(vm.vault.quota.remainingDays) روز باقی‌مانده" : "\(vm.vault.quota.remainingDays)d left")
                                .font(.system(size: 10.5, weight: .bold))
                                .foregroundColor(SeyyedTheme.neonEmerald)
                                .padding(.horizontal, 9).padding(.vertical, 3.5)
                                .background(Capsule().fill(SeyyedTheme.neonEmerald.opacity(0.14)))
                                .overlay(Capsule().stroke(SeyyedTheme.neonEmerald.opacity(0.4), lineWidth: 1))
                        }
                        Button {
                            Task { await vm.syncSubscription(silent: false) }
                        } label: {
                            Image(systemName: "arrow.clockwise")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(SeyyedTheme.neonViolet)
                                .rotationEffect(.degrees(vm.isSyncing ? 360 : 0))
                        }
                        .buttonStyle(.plain)
                    }

                    let total = vm.vault.quota.totalBytes
                    let used = vm.vault.quota.usedBytes
                    let ratio = total > 0 ? min(1.0, Double(used) / Double(total)) : 0
                    let pct = Int(ratio * 100)

                    HStack {
                        Text("\(AppViewModel.formatBytes(used)) / \(total > 0 ? AppViewModel.formatBytes(total) : "∞")")
                            .font(.system(size: 11, weight: .bold, design: .monospaced))
                            .foregroundColor(SeyyedTheme.textPrimary)
                        Spacer()
                        Text("\(pct)%")
                            .font(.system(size: 11, weight: .bold, design: .monospaced))
                            .foregroundColor(SeyyedTheme.textMuted)
                    }

                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Capsule().fill(Color.white.opacity(0.08))
                            Capsule()
                                .fill(ratio > 0.85 ? LinearGradient(colors: [SeyyedTheme.neonAmber, SeyyedTheme.neonRed], startPoint: .leading, endPoint: .trailing) : SeyyedTheme.primaryGradient)
                                .frame(width: max(6, geo.size.width * ratio))
                        }
                    }
                    .frame(height: 5.5)
                }
            }
            .padding(.horizontal, 16)

            // 4. Compact Glass Timer
            VStack(spacing: 4) {
                Text(vm.isFa ? "مدت زمان اتصال" : "Connection Duration")
                    .font(.system(size: 11))
                    .foregroundColor(SeyyedTheme.textMuted)
                Text(AppViewModel.formatTimer(vm.connectedSeconds))
                    .font(.system(size: 28, weight: .heavy, design: .monospaced))
                    .foregroundColor(.white)
                    .padding(.horizontal, 26)
                    .padding(.vertical, 8)
                    .background(RoundedRectangle(cornerRadius: 14).fill(SeyyedTheme.bgCard.opacity(0.9)))
                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(orbAccent.opacity(0.3), lineWidth: 1))
            }

            // 5. Glowing Power Orb
            Button { vm.toggleConnection() } label: {
                ZStack {
                    Circle()
                        .fill(orbAccent.opacity(0.16))
                        .frame(width: 132, height: 132)
                        .blur(radius: 14)

                    Circle()
                        .stroke(orbAccent.opacity(0.32), lineWidth: 1.5)
                        .frame(width: 116, height: 116)

                    Circle()
                        .fill(LinearGradient(colors: [Color(hex: 0x151932), Color(hex: 0x090C1A)], startPoint: .topLeading, endPoint: .bottomTrailing))
                        .frame(width: 96, height: 96)
                        .overlay(
                            Circle()
                                .stroke(orbAccent.opacity(0.9), lineWidth: 2.2)
                        )
                        .shadow(color: orbAccent.opacity(0.45), radius: 14)

                    if vm.tunnelState == .connecting {
                        ProgressView().scaleEffect(1.1).tint(SeyyedTheme.neonAmber)
                    } else {
                        Image(systemName: "power")
                            .font(.system(size: 32, weight: .bold))
                            .foregroundColor(vm.tunnelState == .disconnected ? .white : orbAccent)
                    }
                }
            }
            .buttonStyle(.plain)

            // 6. Status + Exit IP + ISP Pill + Live Radar Pill
            VStack(spacing: 5) {
                Text(vm.statusHeadline.isEmpty ? (vm.isFa ? "آماده برقراری اتصال ایمن" : "Ready to connect") : vm.statusHeadline)
                    .font(.system(size: 13.5, weight: .bold))
                    .foregroundColor(orbAccent == SeyyedTheme.neonCyan ? .white : orbAccent)
                    .lineLimit(1)

                HStack(spacing: 5) {
                    Image(systemName: "globe")
                        .font(.system(size: 11))
                        .foregroundColor(SeyyedTheme.neonViolet)
                    Text(vm.exitIp)
                        .font(.system(size: 11.5, weight: .semibold, design: .monospaced))
                        .foregroundColor(SeyyedTheme.textMuted)
                }

                HStack(spacing: 8) {
                    Text(vm.isFa ? "اینترنت شما: \(vm.ispNameFa)" : "ISP: \(vm.ispNameFa)")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundColor(SeyyedTheme.textPrimary)
                        .padding(.horizontal, 12).padding(.vertical, 5)
                        .background(Capsule().fill(SeyyedTheme.bgCard))
                        .overlay(Capsule().stroke(SeyyedTheme.borderSubtle, lineWidth: 1))

                    Button { vm.currentScreen = .internetStatus } label: {
                        HStack(spacing: 4) {
                            Circle().fill(SeyyedTheme.neonEmerald).frame(width: 6, height: 6)
                            Text(vm.isFa
                                 ? "\(vm.totalOnlineRadar) متصل زنده\(vm.topRadarIspFa.isEmpty ? "" : " • \(vm.topRadarIspFa)") ▾"
                                 : "\(vm.totalOnlineRadar) live ▾")
                                .font(.system(size: 10.5, weight: .bold))
                                .foregroundColor(SeyyedTheme.neonEmerald)
                        }
                        .padding(.horizontal, 10).padding(.vertical, 5)
                        .background(Capsule().fill(SeyyedTheme.neonEmerald.opacity(0.12)))
                        .overlay(Capsule().stroke(SeyyedTheme.neonEmerald.opacity(0.35), lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }
            }

            // 7. Live Download / Upload Speed Card
            GlassCard(cornerRadius: 14, padding: 10) {
                HStack {
                    HStack(spacing: 8) {
                        Image(systemName: "arrow.down")
                            .font(.system(size: 11, weight: .bold))
                            .foregroundColor(SeyyedTheme.neonEmerald)
                            .frame(width: 26, height: 26)
                            .background(Circle().fill(SeyyedTheme.neonEmerald.opacity(0.15)))
                        VStack(alignment: .leading, spacing: 1) {
                            Text("Download").font(.system(size: 10)).foregroundColor(SeyyedTheme.textMuted)
                            Text(AppViewModel.formatSpeed(vm.downSpeedBps))
                                .font(.system(size: 12.5, weight: .bold, design: .monospaced))
                                .foregroundColor(.white)
                        }
                    }
                    Spacer()
                    Divider().frame(height: 26).background(SeyyedTheme.borderSubtle)
                    Spacer()
                    HStack(spacing: 8) {
                        Image(systemName: "arrow.up")
                            .font(.system(size: 11, weight: .bold))
                            .foregroundColor(SeyyedTheme.neonViolet)
                            .frame(width: 26, height: 26)
                            .background(Circle().fill(SeyyedTheme.neonViolet.opacity(0.15)))
                        VStack(alignment: .leading, spacing: 1) {
                            Text("Upload").font(.system(size: 10)).foregroundColor(SeyyedTheme.textMuted)
                            Text(AppViewModel.formatSpeed(vm.upSpeedBps))
                                .font(.system(size: 12.5, weight: .bold, design: .monospaced))
                                .foregroundColor(.white)
                        }
                    }
                }
            }
            .padding(.horizontal, 16)

            // 8. Control Deck (Anti-DPI Shield with ? Popup + WARP)
            VStack(spacing: 8) {
                // Anti-DPI Smart Shield Bar
                HStack(spacing: 4) {
                    Button { showDpiHelp = true } label: {
                        Text(vm.isFa ? "؟" : "?")
                            .font(.system(size: 11, weight: .bold))
                            .foregroundColor(SeyyedTheme.neonCyan)
                            .frame(width: 22, height: 22)
                            .background(Circle().fill(SeyyedTheme.neonCyan.opacity(0.16)))
                            .overlay(Circle().stroke(SeyyedTheme.neonCyan.opacity(0.5), lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                    .popover(isPresented: $showDpiHelp) {
                        VStack(alignment: .leading, spacing: 8) {
                            Text(vm.isFa ? "🛡 راهنمای سپر عبور از فیلترینگ" : "🛡 Anti-DPI Shield Guide")
                                .font(.system(size: 13, weight: .bold))
                                .foregroundColor(SeyyedTheme.neonCyan)
                            Text(vm.isFa
                                 ? "• خاموش (پیش‌فرض): اتصال عادی و پایدار.\n• همراه اول (OOB): بهینه برای همراه اول و پیشگامان.\n• ایرانسل (fragA): فرگمنت چندمرحله‌ای برای ایرانسل و مخابرات.\n• خودکار: تشخیص هوشمند اپراتور و انتخاب خودکار."
                                 : "• Off (Default): Standard stable connection.\n• MCI (OOB): Optimized for MCI & Pishgaman.\n• Irancell (fragA): Multi-stage fragment for Irancell & TCI.\n• Auto: Auto-detects your carrier.")
                                .font(.system(size: 11.5))
                                .foregroundColor(.white)
                        }
                        .padding(14)
                        .frame(width: 280)
                        .background(SeyyedTheme.bgSurface)
                    }
                    dpiSegment("off", vm.isFa ? "خاموش" : "Off")
                    dpiSegment("oob", vm.isFa ? "همراه اول" : "MCI")
                    dpiSegment("fragA", vm.isFa ? "ایرانسل" : "Irancell")
                    dpiSegment("auto", vm.isFa ? "خودکار" : "Auto")
                }
                .padding(4)
                .background(RoundedRectangle(cornerRadius: 12).fill(SeyyedTheme.bgCard))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))

                // WARP Mode Bar
                HStack(spacing: 4) {
                    Text(vm.isFa ? "☁️ وارپ" : "☁️ WARP")
                        .font(.system(size: 10.5, weight: .bold))
                        .foregroundColor(SeyyedTheme.neonAmber)
                        .padding(.horizontal, 6)
                    warpSegment(0, vm.isFa ? "خاموش" : "Off")
                    warpSegment(1, vm.isFa ? "هوشمند" : "Smart")
                    warpSegment(2, vm.isFa ? "کامل" : "Full")
                }
                .padding(4)
                .background(RoundedRectangle(cornerRadius: 12).fill(SeyyedTheme.bgCard))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
            }
            .padding(.horizontal, 16)

            Spacer(minLength: 4)

            // 9. Bottom Server Dock (Flag + Name + Live Shield Tag + Ping + Open Servers)
            GlassCard(cornerRadius: 18, borderColor: SeyyedTheme.neonViolet.opacity(0.45), padding: 12) {
                HStack(spacing: 10) {
                    if let p = vm.selectedProfile {
                        Text(p.flagEmoji).font(.system(size: 26))

                        VStack(alignment: .leading, spacing: 3) {
                            Text(p.displayName(isFa: vm.isFa))
                                .font(.system(size: 13.5, weight: .bold))
                                .foregroundColor(.white)
                                .lineLimit(1)
                            HStack(spacing: 5) {
                                Text(p.protocolBadge)
                                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                                    .foregroundColor(SeyyedTheme.textMuted)
                                if vm.activeShieldTag != "none" {
                                    Text("• 🛡 \(vm.activeShieldTag.uppercased())")
                                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                                        .foregroundColor(SeyyedTheme.neonCyan)
                                }
                            }
                        }
                    } else {
                        Text("🌐").font(.system(size: 24))
                        Text(vm.isFa ? "انتخاب سرور" : "Select Server")
                            .font(.system(size: 13.5, weight: .bold))
                            .foregroundColor(.white)
                    }

                    Spacer()

                    // Live Ping Pill
                    Button {
                        Task { await vm.refreshActivePing() }
                    } label: {
                        HStack(spacing: 4) {
                            let ms = vm.livePingMs != -1 ? vm.livePingMs : (vm.selectedProfile?.latencyMs ?? -1)
                            Circle()
                                .fill(ms > 0 ? SeyyedTheme.neonEmerald : (ms == 0 ? SeyyedTheme.neonRed : SeyyedTheme.textMuted))
                                .frame(width: 6, height: 6)
                            Text(ms == -2 ? "..." : (ms > 0 ? "\(ms) ms" : (ms == 0 ? "Timeout" : "Ping")))
                                .font(.system(size: 11, weight: .bold, design: .monospaced))
                                .foregroundColor(ms > 0 ? SeyyedTheme.neonEmerald : (ms == 0 ? SeyyedTheme.neonRed : SeyyedTheme.textMuted))
                        }
                        .padding(.horizontal, 10).padding(.vertical, 6)
                        .background(Capsule().fill(Color.white.opacity(0.05)))
                        .overlay(Capsule().stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
                    }
                    .buttonStyle(.plain)

                    // Open Server List Button
                    Button { vm.currentScreen = .servers } label: {
                        Image(systemName: "chevron.up.circle.fill")
                            .font(.system(size: 26))
                            .foregroundStyle(SeyyedTheme.primaryGradient)
                    }
                    .buttonStyle(.plain)
                }
            }
            .contentShape(Rectangle())
            .onTapGesture { vm.currentScreen = .servers }
            .padding(.horizontal, 16)
            .padding(.bottom, 14)
        }
    }

    private func togglePill(label: String, isOn: Bool, accent: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                Text(label)
                    .font(.system(size: 11.5, weight: .bold))
                    .foregroundColor(.white)
                Spacer()
                Circle()
                    .fill(isOn ? accent : Color.white.opacity(0.2))
                    .frame(width: 10, height: 10)
            }
            .padding(.horizontal, 12).padding(.vertical, 9)
            .background(RoundedRectangle(cornerRadius: 12).fill(SeyyedTheme.bgCard))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(isOn ? accent.opacity(0.5) : SeyyedTheme.borderSubtle, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func dpiSegment(_ key: String, _ title: String) -> some View {
        let active = vm.settings.antiDpiMode == key
        return Button { vm.setAntiDpiMode(key) } label: {
            Text(title)
                .font(.system(size: 11, weight: .bold))
                .foregroundColor(active ? .white : SeyyedTheme.textMuted)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 6)
                .background(RoundedRectangle(cornerRadius: 8).fill(active ? SeyyedTheme.neonViolet.opacity(0.9) : Color.clear))
        }
        .buttonStyle(.plain)
    }

    private func warpSegment(_ mode: Int, _ title: String) -> some View {
        let active = vm.settings.warpMode == mode
        return Button { vm.setWarpMode(mode) } label: {
            Text(title)
                .font(.system(size: 11, weight: .bold))
                .foregroundColor(active ? .white : SeyyedTheme.textMuted)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 6)
                .background(RoundedRectangle(cornerRadius: 8).fill(active ? SeyyedTheme.primaryGradient : LinearGradient(colors: [.clear], startPoint: .leading, endPoint: .trailing)))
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
                BrandLogoView(size: 38)
                VStack(alignment: .leading, spacing: 2) {
                    Text("SEYYED")
                        .font(.system(size: 15, weight: .black))
                        .foregroundColor(.white)
                    Text(vm.vault.username)
                        .font(.system(size: 11.5))
                        .foregroundColor(SeyyedTheme.neonCyan)
                }
                Spacer()
                Button {
                    withAnimation(.easeOut(duration: 0.2)) { vm.drawerOpen = false }
                } label: {
                    Image(systemName: "xmark")
                        .foregroundColor(SeyyedTheme.textMuted)
                }
                .buttonStyle(.plain)
            }
            .padding(.bottom, 10)

            Divider().background(SeyyedTheme.borderSubtle)

            drawerRow("globe", vm.isFa ? "لیست سرورها و کشورها" : "Servers", .servers)
            drawerRow("dot.radiowaves.left.and.right", vm.isFa ? "وضعیت اتصال اینترنت من" : "Live ISP Radar", .internetStatus)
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
                    Image(systemName: "rectangle.portrait.and.arrow.right")
                        .foregroundColor(SeyyedTheme.neonRed)
                    Text(vm.isFa ? "خروج از حساب" : "Sign Out")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(SeyyedTheme.neonRed)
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
        .background(Color(hex: 0x0C0F20))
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
                    .foregroundColor(active ? SeyyedTheme.neonCyan : SeyyedTheme.textMuted)
                    .frame(width: 22)
                Text(title)
                    .font(.system(size: 13, weight: active ? .bold : .medium))
                    .foregroundColor(active ? .white : SeyyedTheme.textPrimary)
                Spacer()
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 9)
            .background(RoundedRectangle(cornerRadius: 10).fill(active ? SeyyedTheme.neonViolet.opacity(0.22) : Color.clear))
        }
        .buttonStyle(.plain)
    }
}
