import SwiftUI

// MARK: - 1. Servers Screen (Matches Windows & Android 1-to-1)

struct ServersScreenView: View {
    @ObservedObject var vm: AppViewModel

    var body: some View {
        VStack(spacing: 10) {
            SubPageHeader(
                title: vm.isFa ? "لیست کشورها" : "Server Locations",
                subtitle: vm.isFa ? "\(vm.vault.profiles.count) سرور فعال" : "\(vm.vault.profiles.count) servers",
                onBack: { vm.currentScreen = .home },
                trailing: AnyView(
                    HStack(spacing: 8) {
                        Button {
                            vm.onlyFavorites.toggle()
                        } label: {
                            Image(systemName: vm.onlyFavorites ? "star.fill" : "star")
                                .foregroundColor(vm.onlyFavorites ? SeyyedTheme.neonAmber : SeyyedTheme.textMuted)
                                .frame(width: 32, height: 32)
                                .background(Circle().fill(SeyyedTheme.bgCard))
                                .overlay(Circle().stroke(vm.onlyFavorites ? SeyyedTheme.neonAmber.opacity(0.6) : SeyyedTheme.borderSubtle, lineWidth: 1))
                        }
                        .buttonStyle(.plain)

                        Button {
                            Task { await vm.syncSubscription(silent: false) }
                        } label: {
                            Image(systemName: "arrow.clockwise")
                                .foregroundColor(SeyyedTheme.neonCyan)
                                .frame(width: 32, height: 32)
                                .background(Circle().fill(SeyyedTheme.bgCard))
                                .overlay(Circle().stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }
                )
            )

            // Smart Auto-Best Toggle Card
            GlassCard(cornerRadius: 14, borderColor: vm.settings.smartAutoBest ? SeyyedTheme.neonEmerald.opacity(0.5) : SeyyedTheme.borderSubtle, padding: 12) {
                HStack(spacing: 10) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 10)
                            .fill(SeyyedTheme.neonEmerald.opacity(0.15))
                            .frame(width: 34, height: 34)
                        Image(systemName: "bolt.fill")
                            .foregroundColor(SeyyedTheme.neonEmerald)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(vm.isFa ? "اتصال هوشمند بهترین لینک (پینگ + سرعت)" : "Smart Auto-Best Link")
                            .font(.system(size: 12.5, weight: .bold))
                            .foregroundColor(.white)
                        Text(vm.isFa ? "سوییچ خودکار هنگام قطعی لینک به سریع‌ترین سرور" : "Auto-switch on drop to fastest server")
                            .font(.system(size: 10.5))
                            .foregroundColor(SeyyedTheme.textMuted)
                    }
                    Spacer()
                    Toggle("", isOn: Binding(
                        get: { vm.settings.smartAutoBest },
                        set: { vm.settings.smartAutoBest = $0; vm.saveSettings() }
                    ))
                    .toggleStyle(.switch)
                    .labelsHidden()
                }
            }
            .padding(.horizontal, 14)

            // Dual Gradient Action Buttons: Best Ping & Best Speed
            HStack(spacing: 10) {
                Button {
                    Task { await vm.connectBestPing() }
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "bolt.fill")
                        Text(vm.isFa ? "اتصال بهترین پینگ" : "Best Ping")
                            .font(.system(size: 12.5, weight: .bold))
                    }
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(SeyyedTheme.emeraldGradient))
                }
                .buttonStyle(.plain)
                .disabled(vm.isPingingAll)

                Button {
                    Task { await vm.testAllSpeedsAndConnectBest(connectAfter: true) }
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "gauge.with.dots.needle.67percent")
                        Text(vm.isFa ? "اتصال بهترین سرعت" : "Best Speed")
                            .font(.system(size: 12.5, weight: .bold))
                    }
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(SeyyedTheme.primaryGradient))
                }
                .buttonStyle(.plain)
                .disabled(vm.isSpeedTestingAll)
            }
            .padding(.horizontal, 14)

            // Search + Ping + Speed + AI + Hide Timeout Bar
            VStack(spacing: 8) {
                HStack(spacing: 8) {
                    HStack(spacing: 6) {
                        Image(systemName: "magnifyingglass")
                            .foregroundColor(SeyyedTheme.textMuted)
                            .font(.system(size: 12))
                        TextField(vm.isFa ? "جستجوی نام کشور..." : "Search server...", text: $vm.searchQuery)
                            .textFieldStyle(.plain)
                            .font(.system(size: 12))
                            .foregroundColor(.white)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 7)
                    .background(RoundedRectangle(cornerRadius: 10).fill(SeyyedTheme.bgCard))
                    .overlay(RoundedRectangle(cornerRadius: 10).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))

                    toolChip(
                        icon: vm.isPingingAll ? "hourglass" : "antenna.radiowaves.left.and.right",
                        label: vm.isFa ? "پینگ" : "Ping",
                        color: SeyyedTheme.neonCyan
                    ) {
                        Task { await vm.pingAllServers() }
                    }

                    toolChip(
                        icon: vm.isSpeedTestingAll ? "hourglass" : "speedometer",
                        label: vm.isFa ? "سرعت" : "Speed",
                        color: SeyyedTheme.neonViolet
                    ) {
                        Task { await vm.testAllSpeedsAndConnectBest(connectAfter: false) }
                    }

                    toolChip(
                        icon: "sparkles",
                        label: vm.isFa ? "هوش مصنوعی" : "AI",
                        color: SeyyedTheme.neonEmerald
                    ) {
                        vm.currentScreen = .aiRadar
                    }
                }

                HStack {
                    Button {
                        vm.hideTimeouts.toggle()
                    } label: {
                        HStack(spacing: 5) {
                            Image(systemName: vm.hideTimeouts ? "eye.slash.fill" : "eye")
                                .font(.system(size: 10.5))
                            Text(vm.isFa ? "مخفی‌سازی سرورهای Timeout" : "Hide Timeout Servers")
                                .font(.system(size: 11, weight: .semibold))
                        }
                        .foregroundColor(vm.hideTimeouts ? SeyyedTheme.neonEmerald : SeyyedTheme.textMuted)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(Capsule().fill(vm.hideTimeouts ? SeyyedTheme.neonEmerald.opacity(0.14) : SeyyedTheme.bgCard))
                        .overlay(Capsule().stroke(vm.hideTimeouts ? SeyyedTheme.neonEmerald.opacity(0.5) : SeyyedTheme.borderSubtle, lineWidth: 1))
                    }
                    .buttonStyle(.plain)

                    Spacer()

                    let alive = vm.vault.profiles.filter { $0.latencyMs > 0 }.count
                    if alive > 0 {
                        Text(vm.isFa ? "\(alive) سرور سالم" : "\(alive) healthy")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundColor(SeyyedTheme.neonEmerald)
                    }
                }
            }
            .padding(.horizontal, 14)

            // Server List
            if vm.filteredProfiles.isEmpty {
                Spacer()
                VStack(spacing: 10) {
                    Image(systemName: "server.rack")
                        .font(.system(size: 32))
                        .foregroundColor(SeyyedTheme.textMuted)
                    Text(vm.vault.profiles.isEmpty
                         ? (vm.isFa ? "هیچ سروری دریافت نشد. دکمه رفرش بالا را بزنید." : "No servers loaded. Tap refresh.")
                         : (vm.isFa ? "سروری با این فیلتر پیدا نشد." : "No matching servers."))
                        .font(.system(size: 12.5))
                        .foregroundColor(SeyyedTheme.textMuted)
                }
                Spacer()
            } else {
                ScrollView {
                    LazyVStack(spacing: 8) {
                        ForEach(vm.filteredProfiles) { profile in
                            ServerRowCard(vm: vm, profile: profile)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.bottom, 16)
                }
            }
        }
    }

    private func toolChip(icon: String, label: String, color: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 4) {
                Image(systemName: icon)
                    .font(.system(size: 11, weight: .bold))
                Text(label)
                    .font(.system(size: 11, weight: .bold))
            }
            .foregroundColor(color)
            .padding(.horizontal, 9)
            .padding(.vertical, 7)
            .background(RoundedRectangle(cornerRadius: 10).fill(color.opacity(0.12)))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(color.opacity(0.35), lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

struct ServerRowCard: View {
    @ObservedObject var vm: AppViewModel
    let profile: ServerProfile

    var isSelected: Bool { vm.settings.selectedServerId == profile.id }

    private var multAccentColor: Color {
        if profile.trafficMultiplier < 0.95 { return Color(red: 0.20, green: 0.83, blue: 0.60) }
        if profile.trafficMultiplier >= 2.5 { return Color(red: 0.98, green: 0.44, blue: 0.52) }
        if profile.trafficMultiplier > 1.05 { return Color(red: 0.98, green: 0.75, blue: 0.14) }
        return Color(red: 0.20, green: 0.83, blue: 0.60)
    }

    var body: some View {
        HStack(spacing: 10) {
            ZStack {
                Circle()
                    .fill(Color.white.opacity(0.06))
                Text(profile.flagEmoji)
                    .font(.system(size: 22))
            }
            .frame(width: 36, height: 36)
            .clipShape(Circle())
            .overlay(Circle().stroke(Color.white.opacity(0.28), lineWidth: 0.9))

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(profile.displayName(isFa: vm.isFa))
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(.white)
                        .lineLimit(1)

                    Text(profile.multiplierPillText(isFa: vm.isFa))
                        .font(.system(size: 9.0, weight: .bold))
                        .foregroundColor(multAccentColor)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 1.5)
                        .background(Capsule().fill(multAccentColor.opacity(0.15)))
                        .overlay(Capsule().stroke(multAccentColor.opacity(0.55), lineWidth: 0.9))
                }

                HStack(spacing: 6) {
                    Text(profile.protocolBadge)
                        .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                        .foregroundColor(SeyyedTheme.neonCyan)
                        .padding(.horizontal, 5)
                        .padding(.vertical, 1.5)
                        .background(RoundedRectangle(cornerRadius: 4).fill(SeyyedTheme.neonCyan.opacity(0.14)))

                    pingBadge

                    if profile.speedMbps > 0 {
                        Text(String(format: "%.1f Mbps", profile.speedMbps))
                            .font(.system(size: 10, weight: .semibold, design: .monospaced))
                            .foregroundColor(SeyyedTheme.neonViolet)
                    }
                }
            }

            Spacer(minLength: 4)

            // Favorite Star
            Button { vm.toggleFavorite(profile) } label: {
                Image(systemName: profile.isFavorite ? "star.fill" : "star")
                    .font(.system(size: 13))
                    .foregroundColor(profile.isFavorite ? SeyyedTheme.neonAmber : SeyyedTheme.textMuted)
                    .frame(width: 26, height: 26)
            }
            .buttonStyle(.plain)

            // Speed test single server
            Button {
                Task { await vm.testSingleSpeed(profile) }
            } label: {
                if vm.testingSpeedServerId == profile.id {
                    ProgressView().scaleEffect(0.55).frame(width: 26, height: 26)
                } else {
                    Image(systemName: "speedometer")
                        .font(.system(size: 12))
                        .foregroundColor(SeyyedTheme.textPrimary)
                        .frame(width: 26, height: 26)
                        .background(Circle().fill(Color.white.opacity(0.06)))
                }
            }
            .buttonStyle(.plain)

            // Connect Arrow
            Button { vm.selectAndConnect(profile) } label: {
                Image(systemName: isSelected && vm.tunnelState == .connected ? "checkmark" : "chevron.left")
                    .font(.system(size: 11, weight: .bold))
                    .foregroundColor(isSelected ? .white : SeyyedTheme.textMuted)
                    .frame(width: 26, height: 26)
                    .background(Circle().fill(isSelected ? SeyyedTheme.neonViolet : Color.white.opacity(0.06)))
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(isSelected ? SeyyedTheme.bgCardElevated : SeyyedTheme.bgInput)
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .stroke(isSelected ? SeyyedTheme.borderActive : SeyyedTheme.borderSubtle, lineWidth: isSelected ? 1.3 : 1)
                )
        )
        .contentShape(Rectangle())
        .onTapGesture {
            vm.selectAndConnect(profile)
        }
    }

    @ViewBuilder
    private var pingBadge: some View {
        if profile.latencyMs == -2 {
            Text("...")
                .font(.system(size: 10.5, weight: .bold, design: .monospaced))
                .foregroundColor(SeyyedTheme.neonAmber)
        } else if profile.latencyMs == 0 {
            Text("Timeout")
                .font(.system(size: 10.5, weight: .bold, design: .monospaced))
                .foregroundColor(SeyyedTheme.neonRed)
        } else if profile.latencyMs > 0 {
            let c: Color = profile.latencyMs < 260 ? SeyyedTheme.neonEmerald : (profile.latencyMs < 650 ? SeyyedTheme.neonAmber : SeyyedTheme.neonRed)
            Text("\(profile.latencyMs) ms")
                .font(.system(size: 10.5, weight: .bold, design: .monospaced))
                .foregroundColor(c)
        } else {
            Text("---")
                .font(.system(size: 10.5, design: .monospaced))
                .foregroundColor(SeyyedTheme.textMuted)
        }
    }
}

// MARK: - 2. AI Radar Screen (6 Platforms + Clear Button)

struct AiRadarScreenView: View {
    @ObservedObject var vm: AppViewModel

    let cols = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]

    var body: some View {
        VStack(spacing: 12) {
            SubPageHeader(
                title: vm.isFa ? "پایش هوش مصنوعی (AI Radar)" : "AI Compatibility Radar",
                subtitle: vm.isFa ? "بررسی دسترسی بدون تحریم روی سرور فعلی" : "Check geo-unblocking on active server",
                onBack: { vm.currentScreen = .home }
            )

            HStack(spacing: 10) {
                Button {
                    Task { await vm.runAiRadar() }
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: vm.isTestingAi ? "hourglass" : "sparkles")
                        Text(vm.isFa ? "شروع اسکن ۶ پلتفرم هوش مصنوعی" : "Scan 6 AI Platforms")
                            .font(.system(size: 12.5, weight: .bold))
                    }
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .background(RoundedRectangle(cornerRadius: 12).fill(SeyyedTheme.primaryGradient))
                }
                .buttonStyle(.plain)
                .disabled(vm.isTestingAi)

                if !vm.aiResults.isEmpty {
                    Button {
                        vm.clearAiRadar()
                    } label: {
                        Text(vm.isFa ? "پاک کردن" : "Clear")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(SeyyedTheme.neonRed)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 10)
                            .background(RoundedRectangle(cornerRadius: 12).fill(SeyyedTheme.neonRed.opacity(0.14)))
                            .overlay(RoundedRectangle(cornerRadius: 12).stroke(SeyyedTheme.neonRed.opacity(0.4), lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 14)

            if vm.aiResults.isEmpty {
                Spacer()
                VStack(spacing: 8) {
                    Text("🤖 ✨ 🧠 ⚡")
                        .font(.system(size: 28))
                    Text(vm.isFa ? "برای بررسی ChatGPT، Gemini، Claude و Grok دکمه اسکن را بزنید" : "Tap Scan to test ChatGPT, Gemini, Claude, Grok, Perplexity & Copilot")
                        .font(.system(size: 12))
                        .foregroundColor(SeyyedTheme.textMuted)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 24)
                }
                Spacer()
            } else {
                ScrollView {
                    LazyVGrid(columns: cols, spacing: 10) {
                        ForEach(vm.aiResults) { item in
                            GlassCard(cornerRadius: 14, borderColor: item.status == "ok" ? SeyyedTheme.neonEmerald.opacity(0.55) : (item.status == "blocked" ? SeyyedTheme.neonRed.opacity(0.45) : SeyyedTheme.borderSubtle), padding: 12) {
                                VStack(spacing: 6) {
                                    Text(item.icon).font(.system(size: 24))
                                    Text(item.name)
                                        .font(.system(size: 13, weight: .bold))
                                        .foregroundColor(.white)
                                    if item.status == "pending" {
                                        ProgressView().scaleEffect(0.6)
                                    } else if item.status == "ok" {
                                        Text(vm.isFa ? "باز و بدون تحریم • \(item.latencyMs)ms" : "Available • \(item.latencyMs)ms")
                                            .font(.system(size: 10.5, weight: .bold))
                                            .foregroundColor(SeyyedTheme.neonEmerald)
                                    } else {
                                        Text(vm.isFa ? "محدود / تحریم" : "Blocked / Geo-Restricted")
                                            .font(.system(size: 10.5, weight: .bold))
                                            .foregroundColor(SeyyedTheme.neonRed)
                                    }
                                }
                                .frame(maxWidth: .infinity)
                            }
                        }
                    }
                    .padding(.horizontal, 14)
                }
            }
            Spacer()
        }
    }
}

// MARK: - 3. Live Internet Status Radar Screen

struct InternetStatusScreenView: View {
    @ObservedObject var vm: AppViewModel

    var body: some View {
        VStack(spacing: 12) {
            SubPageHeader(
                title: vm.isFa ? "وضعیت اتصال اینترنت من" : "Live Internet Radar",
                subtitle: vm.isFa ? "آمار لحظه‌ای اپراتورها و بهترین سرورها" : "Real-time ISP health & best servers",
                onBack: { vm.currentScreen = .home },
                trailing: AnyView(
                    Button {
                        Task { await vm.refreshLiveRadar() }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .foregroundColor(SeyyedTheme.neonCyan)
                            .frame(width: 32, height: 32)
                            .background(Circle().fill(SeyyedTheme.bgCard))
                    }
                    .buttonStyle(.plain)
                )
            )

            GlassCard(cornerRadius: 14, borderColor: SeyyedTheme.neonEmerald.opacity(0.45), padding: 14) {
                HStack {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(vm.isFa ? "اپراتور فعلی شما: \(vm.ispNameFa)" : "Your ISP: \(vm.ispNameFa)")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(.white)
                        Text(vm.isFa ? "کاربران آنلاین در شبکه سید: \(vm.totalOnlineRadar)" : "Live online Seyyed users: \(vm.totalOnlineRadar)")
                            .font(.system(size: 11.5))
                            .foregroundColor(SeyyedTheme.neonEmerald)
                    }
                    Spacer()
                    Circle().fill(SeyyedTheme.neonEmerald).frame(width: 10, height: 10)
                }
            }
            .padding(.horizontal, 14)

            if vm.isLoadingRadar {
                Spacer(); ProgressView(); Spacer()
            } else {
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(vm.radarIsps) { isp in
                            GlassCard(cornerRadius: 14, padding: 12) {
                                VStack(alignment: .leading, spacing: 8) {
                                    HStack {
                                        Text(vm.isFa ? (isp.nameFa.isEmpty ? isp.ispId : isp.nameFa) : (isp.nameEn.isEmpty ? isp.ispId : isp.nameEn))
                                            .font(.system(size: 13.5, weight: .bold))
                                            .foregroundColor(.white)
                                        Spacer()
                                        Text(vm.isFa ? "\(isp.onlineCount) متصل زنده" : "\(isp.onlineCount) live")
                                            .font(.system(size: 11, weight: .bold))
                                            .foregroundColor(SeyyedTheme.neonEmerald)
                                            .padding(.horizontal, 8)
                                            .padding(.vertical, 3)
                                            .background(Capsule().fill(SeyyedTheme.neonEmerald.opacity(0.14)))
                                    }
                                    if isp.routes.isEmpty {
                                        Text(vm.isFa ? "داده کافی در ۱۵ دقیقه اخیر ثبت نشده است" : "Not enough samples in last 15m")
                                            .font(.system(size: 11))
                                            .foregroundColor(SeyyedTheme.textMuted)
                                    } else {
                                        ForEach(isp.routes) { route in
                                            VStack(alignment: .leading, spacing: 5) {
                                                HStack {
                                                    Text(vm.isFa ? (route.titleFa.isEmpty ? route.routeKey : route.titleFa) : (route.titleEn.isEmpty ? route.routeKey : route.titleEn))
                                                        .font(.system(size: 12, weight: .bold))
                                                        .foregroundColor(SeyyedTheme.textPrimary)
                                                    if route.recommended {
                                                        Text(vm.isFa ? "پیشنهادی" : "Best")
                                                            .font(.system(size: 9.5, weight: .bold))
                                                            .foregroundColor(SeyyedTheme.neonEmerald)
                                                            .padding(.horizontal, 6).padding(.vertical, 2)
                                                            .background(Capsule().fill(SeyyedTheme.neonEmerald.opacity(0.15)))
                                                    }
                                                    Spacer()
                                                    Text(route.sufficient ? "\(route.successRate)%" : (vm.isFa ? "کم‌داده" : "Low"))
                                                        .font(SeyyedTheme.timerFont(size: 11.5))
                                                        .foregroundColor(route.successRate >= 70 ? SeyyedTheme.neonEmerald : (route.successRate >= 40 ? SeyyedTheme.neonAmber : SeyyedTheme.neonRed))
                                                }
                                                GeometryReader { rGeo in
                                                    ZStack(alignment: .leading) {
                                                        Capsule().fill(SeyyedTheme.bgInput)
                                                        Capsule()
                                                            .fill(route.successRate >= 70 ? SeyyedTheme.neonEmerald : (route.successRate >= 40 ? SeyyedTheme.neonAmber : SeyyedTheme.neonRed))
                                                            .frame(width: max(4, rGeo.size.width * CGFloat(min(100, max(0, route.successRate))) / 100.0))
                                                    }
                                                }
                                                .frame(height: 5)
                                                HStack {
                                                    Text("\(route.okCount)/\(route.totalCount) OK • \(route.uniqueDevices) dev")
                                                        .font(.system(size: 10, design: .monospaced))
                                                        .foregroundColor(SeyyedTheme.textMuted)
                                                    Spacer()
                                                    let lastOk = vm.isFa ? route.lastOkFa : route.lastOkEn
                                                    if !lastOk.isEmpty {
                                                        Text(lastOk).font(.system(size: 10)).foregroundColor(SeyyedTheme.textMuted)
                                                    }
                                                }
                                            }
                                            .padding(.top, 2)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.bottom, 16)
                }
            }
        }
        .onAppear { Task { await vm.refreshLiveRadar() } }
    }
}

// MARK: - 4. Cloud Usage Analytics Screen

struct UsageAnalyticsScreenView: View {
    @ObservedObject var vm: AppViewModel

    var body: some View {
        VStack(spacing: 12) {
            SubPageHeader(
                title: vm.isFa ? "آمار و آنالیز مصرف" : "Usage Analytics",
                subtitle: vm.isFa ? "مصرف کل اشتراک و دستگاه‌های متصل" : "Cloud quota & active devices",
                onBack: { vm.currentScreen = .home },
                trailing: AnyView(
                    Button { Task { await vm.loadCloudUsage() } } label: {
                        Image(systemName: "arrow.clockwise")
                            .foregroundColor(SeyyedTheme.neonCyan)
                            .frame(width: 32, height: 32)
                            .background(Circle().fill(SeyyedTheme.bgCard))
                    }
                    .buttonStyle(.plain)
                )
            )

            if vm.isLoadingUsage {
                Spacer(); ProgressView(); Spacer()
            } else if let u = vm.cloudUsage {
                ScrollView {
                    VStack(spacing: 12) {
                        GlassCard(cornerRadius: 16, borderColor: SeyyedTheme.neonCyan.opacity(0.4), padding: 14) {
                            VStack(alignment: .leading, spacing: 8) {
                                HStack {
                                    Text(u.username)
                                        .font(.system(size: 14, weight: .bold))
                                        .foregroundColor(.white)
                                    Spacer()
                                    Text("\(AppViewModel.formatBytes(u.usedBytes)) / \(AppViewModel.formatBytes(u.quotaBytes))")
                                        .font(.system(size: 12, weight: .bold, design: .monospaced))
                                        .foregroundColor(SeyyedTheme.neonCyan)
                                }
                                let ratio = u.quotaBytes > 0 ? min(1.0, Double(u.usedBytes) / Double(u.quotaBytes)) : 0
                                GeometryReader { geo in
                                    ZStack(alignment: .leading) {
                                        Capsule().fill(Color.white.opacity(0.08))
                                        Capsule().fill(SeyyedTheme.primaryGradient).frame(width: geo.size.width * ratio)
                                    }
                                }
                                .frame(height: 7)

                                HStack(spacing: 12) {
                                    statBadge(title: "Android", val: AppViewModel.formatBytes(u.androidTotalBytes), color: SeyyedTheme.neonEmerald)
                                    statBadge(title: "Windows", val: AppViewModel.formatBytes(u.windowsTotalBytes), color: SeyyedTheme.neonCyan)
                                    statBadge(title: vm.isFa ? "کل دستگاه‌ها" : "Total", val: AppViewModel.formatBytes(u.combinedTotalBytes), color: SeyyedTheme.neonViolet)
                                }
                                .padding(.top, 4)
                            }
                        }

                        Text(vm.isFa ? "دستگاه‌های ثبت‌شده شما (\(u.myDevices.count))" : "Your Devices (\(u.myDevices.count))")
                            .font(.system(size: 12.5, weight: .bold))
                            .foregroundColor(SeyyedTheme.textMuted)
                            .frame(maxWidth: .infinity, alignment: .leading)

                        ForEach(u.myDevices) { dev in
                            GlassCard(cornerRadius: 14, borderColor: dev.isCurrentDevice ? SeyyedTheme.neonViolet.opacity(0.6) : SeyyedTheme.borderSubtle, padding: 12) {
                                HStack(spacing: 10) {
                                    Circle()
                                        .fill(dev.isOnlineNow ? SeyyedTheme.neonEmerald : SeyyedTheme.textMuted)
                                        .frame(width: 8, height: 8)
                                    VStack(alignment: .leading, spacing: 2) {
                                        HStack(spacing: 6) {
                                            Text(dev.deviceModel.isEmpty ? dev.platform.uppercased() : dev.deviceModel)
                                                .font(.system(size: 12.5, weight: .bold))
                                                .foregroundColor(.white)
                                            if dev.isCurrentDevice {
                                                Text(vm.isFa ? "این دستگاه" : "This Mac")
                                                    .font(.system(size: 9.5, weight: .bold))
                                                    .foregroundColor(SeyyedTheme.neonCyan)
                                                    .padding(.horizontal, 5).padding(.vertical, 1)
                                                    .background(Capsule().fill(SeyyedTheme.neonCyan.opacity(0.16)))
                                            }
                                        }
                                        Text("\(dev.deviceCode) • \(dev.osVersion)")
                                            .font(.system(size: 10.5, design: .monospaced))
                                            .foregroundColor(SeyyedTheme.textMuted)
                                    }
                                    Spacer()
                                    Text(AppViewModel.formatBytes(dev.totalBytes))
                                        .font(.system(size: 11.5, weight: .bold, design: .monospaced))
                                        .foregroundColor(.white)
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.bottom, 16)
                }
            } else {
                Spacer()
                Text(vm.isFa ? "اطلاعات مصرف دریافت نشد." : "No usage data.")
                    .foregroundColor(SeyyedTheme.textMuted)
                Spacer()
            }
        }
        .onAppear { Task { await vm.loadCloudUsage() } }
    }

    private func statBadge(title: String, val: String, color: Color) -> some View {
        VStack(spacing: 3) {
            Text(title).font(.system(size: 10)).foregroundColor(SeyyedTheme.textMuted)
            Text(val).font(.system(size: 11.5, weight: .bold, design: .monospaced)).foregroundColor(color)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 7)
        .background(RoundedRectangle(cornerRadius: 10).fill(Color.white.opacity(0.04)))
    }
}

// MARK: - 5. Sub-Users Manager (With Dark Glass Confirm Modal)

struct SubUsersScreenView: View {
    @ObservedObject var vm: AppViewModel
    @State private var showCreateForm = false
    @State private var newUsername = ""
    @State private var newPassword = ""
    @State private var newQuotaGb = "10"
    @State private var newAdblock = true
    @State private var newFamilySafe = false
    @State private var pendingDeleteSub: SubUserItem? = nil

    var body: some View {
        ZStack {
            VStack(spacing: 12) {
                SubPageHeader(
                    title: vm.isFa ? "مدیریت کاربران زیرمجموعه" : "Sub-Users Manager",
                    subtitle: vm.isFa ? "اختصاص حجم مجزا به دوستان و خانواده" : "Allocate quota to family & friends",
                    onBack: { vm.currentScreen = .home },
                    trailing: AnyView(
                        Button { Task { await vm.loadSubUsers() } } label: {
                            Image(systemName: "arrow.clockwise")
                                .foregroundColor(SeyyedTheme.neonCyan)
                                .frame(width: 32, height: 32)
                                .background(Circle().fill(SeyyedTheme.bgCard))
                        }
                        .buttonStyle(.plain)
                    )
                )

                if vm.isLoadingSubUsers {
                    Spacer(); ProgressView(); Spacer()
                } else if let ov = vm.subUsersOverview {
                    ScrollView {
                        VStack(spacing: 12) {
                            // Pool Summary Card
                            GlassCard(cornerRadius: 16, borderColor: SeyyedTheme.neonViolet.opacity(0.45), padding: 14) {
                                VStack(spacing: 10) {
                                    HStack {
                                        Text(vm.isFa ? "💎 استخر حجم اشتراک شما" : "💎 Your Quota Pool")
                                            .font(.system(size: 13.5, weight: .bold))
                                            .foregroundColor(.white)
                                        Spacer()
                                        Text(vm.isFa ? "ظرفیت: \(ov.activeSubUsersCount) از \(ov.maxSubUsers)" : "\(ov.activeSubUsersCount) / \(ov.maxSubUsers)")
                                            .font(.system(size: 11, weight: .bold))
                                            .foregroundColor(SeyyedTheme.neonCyan)
                                            .padding(.horizontal, 8).padding(.vertical, 3)
                                            .background(Capsule().fill(SeyyedTheme.neonCyan.opacity(0.14)))
                                    }

                                    HStack(spacing: 8) {
                                        poolBox(vm.isFa ? "سقف شخصی" : "Personal", AppViewModel.formatBytes(ov.ownerEffectiveTotalBytes), SeyyedTheme.neonEmerald)
                                        poolBox(vm.isFa ? "سهم زیرمجموعه" : "Allocated", AppViewModel.formatBytes(ov.allocatedToSubsBytes), SeyyedTheme.neonAmber)
                                        poolBox(vm.isFa ? "قابل اختصاص" : "Available", AppViewModel.formatBytes(ov.maxAllocatableNewBytes), SeyyedTheme.neonCyan)
                                    }

                                    Button {
                                        showCreateForm.toggle()
                                    } label: {
                                        Text(vm.isFa ? "+ ساخت کاربر زیرمجموعه جدید" : "+ Create New Sub-User")
                                            .font(.system(size: 13, weight: .bold))
                                            .foregroundColor(.white)
                                            .frame(maxWidth: .infinity)
                                            .padding(.vertical, 10)
                                            .background(RoundedRectangle(cornerRadius: 12).fill(SeyyedTheme.primaryGradient))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }

                            if showCreateForm {
                                GlassCard(cornerRadius: 14, borderColor: SeyyedTheme.neonCyan.opacity(0.5), padding: 12) {
                                    VStack(spacing: 8) {
                                        TextField(vm.isFa ? "نام کاربری جدید" : "Username", text: $newUsername)
                                            .textFieldStyle(.roundedBorder)
                                        SecureField(vm.isFa ? "رمز عبور" : "Password", text: $newPassword)
                                            .textFieldStyle(.roundedBorder)
                                        TextField(vm.isFa ? "حجم به گیگابایت (مثلاً 10)" : "Quota (GB)", text: $newQuotaGb)
                                            .textFieldStyle(.roundedBorder)
                                        Toggle(vm.isFa ? "مسدودسازی تبلیغات (AdBlock)" : "AdBlock", isOn: $newAdblock)
                                            .foregroundColor(.white).font(.system(size: 12))
                                        Toggle(vm.isFa ? "حالت خانواده (Family Safe)" : "Family Safe", isOn: $newFamilySafe)
                                            .foregroundColor(.white).font(.system(size: 12))
                                        if !vm.subUserError.isEmpty {
                                            Text(vm.subUserError).font(.system(size: 11)).foregroundColor(SeyyedTheme.neonRed)
                                        }
                                        Button {
                                            Task {
                                                let ok = await vm.createSubUser(
                                                    username: newUsername,
                                                    password: newPassword,
                                                    quotaGb: Double(newQuotaGb) ?? 10,
                                                    adblock: newAdblock,
                                                    familySafe: newFamilySafe
                                                )
                                                if ok {
                                                    newUsername = ""; newPassword = ""; showCreateForm = false
                                                }
                                            }
                                        } label: {
                                            Text(vm.isFa ? "ثبت و ساخت کاربر" : "Create User")
                                                .font(.system(size: 12.5, weight: .bold))
                                                .foregroundColor(.white)
                                                .frame(maxWidth: .infinity).padding(.vertical, 8)
                                                .background(RoundedRectangle(cornerRadius: 10).fill(SeyyedTheme.emeraldGradient))
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }

                            ForEach(ov.subUsers) { sub in
                                GlassCard(cornerRadius: 14, borderColor: sub.isBlocked ? SeyyedTheme.neonRed.opacity(0.5) : SeyyedTheme.borderSubtle, padding: 12) {
                                    VStack(alignment: .leading, spacing: 8) {
                                        HStack {
                                            Text(sub.username)
                                                .font(.system(size: 14, weight: .bold))
                                                .foregroundColor(.white)
                                            if sub.adblockEnabled {
                                                badgePill("AdBlock", SeyyedTheme.neonCyan)
                                            }
                                            if sub.familySafeEnabled {
                                                badgePill("Family", SeyyedTheme.neonEmerald)
                                            }
                                            Spacer()
                                            Text("\(AppViewModel.formatBytes(sub.usedBytes)) / \(AppViewModel.formatBytes(sub.quotaBytes))")
                                                .font(.system(size: 11, design: .monospaced))
                                                .foregroundColor(SeyyedTheme.textMuted)
                                        }
                                        HStack(spacing: 8) {
                                            Button {
                                                Task { await vm.toggleBlockSubUser(sub.id) }
                                            } label: {
                                                Text(sub.isBlocked ? (vm.isFa ? "رفع مسدودی" : "Unblock") : (vm.isFa ? "مسدود کردن" : "Block"))
                                                    .font(.system(size: 11, weight: .bold))
                                                    .foregroundColor(sub.isBlocked ? SeyyedTheme.neonEmerald : SeyyedTheme.neonAmber)
                                                    .padding(.horizontal, 10).padding(.vertical, 5)
                                                    .background(Capsule().fill((sub.isBlocked ? SeyyedTheme.neonEmerald : SeyyedTheme.neonAmber).opacity(0.14)))
                                            }
                                            .buttonStyle(.plain)

                                            Button {
                                                pendingDeleteSub = sub
                                            } label: {
                                                Text(vm.isFa ? "حذف کاربر" : "Delete")
                                                    .font(.system(size: 11, weight: .bold))
                                                    .foregroundColor(SeyyedTheme.neonRed)
                                                    .padding(.horizontal, 10).padding(.vertical, 5)
                                                    .background(Capsule().fill(SeyyedTheme.neonRed.opacity(0.14)))
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                }
                            }
                        }
                        .padding(.horizontal, 14)
                        .padding(.bottom, 16)
                    }
                } else {
                    Spacer()
                    Text(vm.subUserError.isEmpty ? (vm.isFa ? "اطلاعاتی یافت نشد" : "No data") : vm.subUserError)
                        .foregroundColor(SeyyedTheme.textMuted)
                    Spacer()
                }
            }

            // Dark Glass Confirm Delete Modal (Zero ugly white alerts!)
            if let sub = pendingDeleteSub {
                Color.black.opacity(0.65).ignoresSafeArea()
                GlassCard(cornerRadius: 18, borderColor: SeyyedTheme.neonRed.opacity(0.6), padding: 18) {
                    VStack(spacing: 12) {
                        Text(vm.isFa ? "حذف کاربر زیرمجموعه" : "Delete Sub-User")
                            .font(.system(size: 15, weight: .bold))
                            .foregroundColor(.white)
                        Text(vm.isFa
                             ? "آیا از حذف «\(sub.username)» اطمینان دارید؟ حجم مصرف‌نشده به اشتراک شما بازگردانده می‌شود و اتصال او فوراً قطع خواهد شد."
                             : "Delete '\(sub.username)'? Unused quota returns to your pool and active sessions will be disconnected.")
                            .font(.system(size: 12))
                            .foregroundColor(SeyyedTheme.textMuted)
                            .multilineTextAlignment(.center)
                        HStack(spacing: 10) {
                            Button { pendingDeleteSub = nil } label: {
                                Text(vm.isFa ? "انصراف" : "Cancel")
                                    .font(.system(size: 12.5, weight: .bold))
                                    .foregroundColor(.white)
                                    .frame(maxWidth: .infinity).padding(.vertical, 9)
                                    .background(RoundedRectangle(cornerRadius: 10).fill(Color.white.opacity(0.08)))
                            }
                            .buttonStyle(.plain)

                            Button {
                                let id = sub.id
                                pendingDeleteSub = nil
                                Task { await vm.deleteSubUser(id) }
                            } label: {
                                Text(vm.isFa ? "بله، حذف شود" : "Yes, Delete")
                                    .font(.system(size: 12.5, weight: .bold))
                                    .foregroundColor(.white)
                                    .frame(maxWidth: .infinity).padding(.vertical, 9)
                                    .background(RoundedRectangle(cornerRadius: 10).fill(SeyyedTheme.neonRed))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(.horizontal, 28)
            }
        }
        .onAppear { Task { await vm.loadSubUsers() } }
    }

    private func poolBox(_ title: String, _ val: String, _ color: Color) -> some View {
        VStack(spacing: 3) {
            Text(title).font(.system(size: 10)).foregroundColor(color)
            Text(val).font(.system(size: 12, weight: .bold, design: .monospaced)).foregroundColor(.white)
        }
        .frame(maxWidth: .infinity).padding(.vertical, 8)
        .background(RoundedRectangle(cornerRadius: 10).fill(Color.white.opacity(0.04)))
    }

    private func badgePill(_ text: String, _ color: Color) -> some View {
        Text(text)
            .font(.system(size: 9.5, weight: .bold))
            .foregroundColor(color)
            .padding(.horizontal, 6).padding(.vertical, 2)
            .background(Capsule().fill(color.opacity(0.15)))
    }
}

// MARK: - 6. LAN Share Screen

struct LanShareScreenView: View {
    @ObservedObject var vm: AppViewModel

    var body: some View {
        VStack(spacing: 14) {
            SubPageHeader(
                title: vm.isFa ? "اشتراک‌گذاری روی Wi-Fi / LAN" : "Share Proxy on Wi-Fi / LAN",
                subtitle: vm.isFa ? "اتصال آیفون، کنسول و تلویزیون به VPN این مک" : "Share VPN with iPhone, PS5 & Smart TV",
                onBack: { vm.currentScreen = .home }
            )

            GlassCard(cornerRadius: 16, borderColor: vm.settings.lanShareEnabled ? SeyyedTheme.neonEmerald.opacity(0.55) : SeyyedTheme.borderSubtle, padding: 16) {
                VStack(spacing: 12) {
                    HStack {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(vm.isFa ? "فعال‌سازی اشتراک شبکه محلی" : "Enable LAN Proxy Sharing")
                                .font(.system(size: 13.5, weight: .bold))
                                .foregroundColor(.white)
                            Text(vm.isFa ? "پورت Mixed روی 0.0.0.0 باز می‌شود" : "Listens on 0.0.0.0 for LAN devices")
                                .font(.system(size: 11))
                                .foregroundColor(SeyyedTheme.textMuted)
                        }
                        Spacer()
                        Toggle("", isOn: Binding(
                            get: { vm.settings.lanShareEnabled },
                            set: { vm.setLanShare($0) }
                        ))
                        .toggleStyle(.switch)
                        .labelsHidden()
                    }

                    Divider().background(SeyyedTheme.borderSubtle)

                    HStack {
                        VStack(alignment: .leading, spacing: 3) {
                            Text("HTTP / SOCKS5 Address")
                                .font(.system(size: 10.5))
                                .foregroundColor(SeyyedTheme.textMuted)
                            Text("\(vm.lanIp):\(vm.settings.mixedPort)")
                                .font(.system(size: 16, weight: .bold, design: .monospaced))
                                .foregroundColor(SeyyedTheme.neonCyan)
                        }
                        Spacer()
                        Button {
                            vm.copyToClipboard("\(vm.lanIp):\(vm.settings.mixedPort)", toast: vm.isFa ? "آدرس پراکسی کپی شد" : "Copied LAN proxy")
                        } label: {
                            Text(vm.isFa ? "کپی" : "Copy")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(.white)
                                .padding(.horizontal, 12).padding(.vertical, 6)
                                .background(RoundedRectangle(cornerRadius: 8).fill(SeyyedTheme.neonViolet))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(.horizontal, 14)

            GlassCard(cornerRadius: 14, padding: 14) {
                VStack(alignment: .leading, spacing: 6) {
                    Text(vm.isFa ? "راهنمای اتصال سریع:" : "Quick Setup:")
                        .font(.system(size: 12.5, weight: .bold))
                        .foregroundColor(.white)
                    Text(vm.isFa
                         ? "۱. هر دو دستگاه روی یک Wi-Fi باشند.\n۲. در تنظیمات Wi-Fi گوشی یا کنسول، Proxy را روی Manual بگذارید.\n۳. IP را \(vm.lanIp) و Port را \(vm.settings.mixedPort) وارد کنید."
                         : "1. Connect both devices to the same Wi-Fi.\n2. Set Manual HTTP Proxy on your phone/console.\n3. Enter Server \(vm.lanIp) and Port \(vm.settings.mixedPort).")
                        .font(.system(size: 11.5))
                        .foregroundColor(SeyyedTheme.textMuted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 14)

            Spacer()
        }
        .onAppear { vm.lanIp = CoreManager.getLanIpAddress() }
    }
}

// MARK: - 7. Live Logs Screen

struct LogsScreenView: View {
    @ObservedObject var vm: AppViewModel

    var body: some View {
        VStack(spacing: 10) {
            SubPageHeader(
                title: vm.isFa ? "لاگ‌های زنده هسته" : "Live Core Logs",
                subtitle: "patterniha/Xray-core v26.12.8 + SUDOKU",
                onBack: { vm.currentScreen = .home },
                trailing: AnyView(
                    HStack(spacing: 8) {
                        Button {
                            vm.copyToClipboard(vm.logs.joined(separator: "\n"), toast: vm.isFa ? "لاگ‌ها کپی شد" : "Logs copied")
                        } label: {
                            Text(vm.isFa ? "کپی" : "Copy")
                                .font(.system(size: 11, weight: .bold))
                                .foregroundColor(SeyyedTheme.neonCyan)
                                .padding(.horizontal, 10).padding(.vertical, 5)
                                .background(Capsule().fill(SeyyedTheme.neonCyan.opacity(0.14)))
                        }
                        .buttonStyle(.plain)

                        Button { vm.logs.removeAll() } label: {
                            Text(vm.isFa ? "پاک" : "Clear")
                                .font(.system(size: 11, weight: .bold))
                                .foregroundColor(SeyyedTheme.neonRed)
                                .padding(.horizontal, 10).padding(.vertical, 5)
                                .background(Capsule().fill(SeyyedTheme.neonRed.opacity(0.14)))
                        }
                        .buttonStyle(.plain)
                    }
                )
            )

            ScrollView {
                LazyVStack(alignment: .leading, spacing: 4) {
                    ForEach(Array(vm.logs.enumerated()), id: \.offset) { _, line in
                        Text(line)
                            .font(.system(size: 10.5, design: .monospaced))
                            .foregroundColor(line.contains("ERROR") || line.contains("failed") ? SeyyedTheme.neonRed : (line.contains("OK") || line.contains("Shield") ? SeyyedTheme.neonEmerald : Color(hex: 0xCBD5E1)))
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                .padding(12)
            }
            .background(RoundedRectangle(cornerRadius: 14).fill(Color(hex: 0x090C18)))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(SeyyedTheme.borderSubtle, lineWidth: 1))
            .padding(.horizontal, 14)
            .padding(.bottom, 14)
        }
    }
}

// MARK: - 8. Settings Screen (Copyable Hardware Code, Anti-DPI, WARP, Port)

struct SettingsScreenView: View {
    @ObservedObject var vm: AppViewModel
    @State private var portText: String = ""
    @State private var showCredsForm: Bool = false
    @State private var curPw: String = ""
    @State private var newUser: String = ""
    @State private var newPw: String = ""
    @State private var credsErr: String = ""
    @State private var credsBusy: Bool = false

    var body: some View {
        VStack(spacing: 12) {
            SubPageHeader(
                title: vm.isFa ? "تنظیمات سید" : "Seyyed Settings",
                subtitle: "v\(BuildSecrets.versionName) (build \(BuildSecrets.versionCode)) • Apple Silicon",
                onBack: { vm.currentScreen = .home }
            )

            ScrollView {
                VStack(spacing: 12) {
                    // Hardware Device Code Card (for Admin Whitelist)
                    GlassCard(cornerRadius: 14, borderColor: SeyyedTheme.neonCyan.opacity(0.45), padding: 14) {
                        HStack {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(vm.isFa ? "کد سخت‌افزاری این مک (Whitelist)" : "Hardware Device Code")
                                    .font(.system(size: 11))
                                    .foregroundColor(SeyyedTheme.textMuted)
                                Text(vm.settings.deviceCode)
                                    .font(.system(size: 14, weight: .bold, design: .monospaced))
                                    .foregroundColor(SeyyedTheme.neonCyan)
                            }
                            Spacer()
                            Button {
                                vm.copyToClipboard(vm.settings.deviceCode, toast: vm.isFa ? "کد سخت‌افزاری کپی شد" : "Device code copied")
                            } label: {
                                Text(vm.isFa ? "کپی" : "Copy")
                                    .font(.system(size: 11.5, weight: .bold))
                                    .foregroundColor(.white)
                                    .padding(.horizontal, 12).padding(.vertical, 6)
                                    .background(RoundedRectangle(cornerRadius: 8).fill(SeyyedTheme.neonViolet))
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    // Core Settings
                    GlassCard(cornerRadius: 14, padding: 14) {
                        VStack(spacing: 12) {
                            HStack {
                                Text(vm.isFa ? "زبان برنامه" : "Language")
                                    .font(.system(size: 12.5, weight: .semibold)).foregroundColor(.white)
                                Spacer()
                                Picker("", selection: Binding(
                                    get: { vm.settings.language },
                                    set: { vm.settings.language = $0; vm.saveSettings() }
                                )) {
                                    Text("فارسی").tag("fa")
                                    Text("English").tag("en")
                                }
                                .pickerStyle(.segmented)
                                .frame(width: 150)
                            }

                            Divider().background(SeyyedTheme.borderSubtle)

                            HStack {
                                Text(vm.isFa ? "پورت پراکسی محلی" : "Local Mixed Port")
                                    .font(.system(size: 12.5, weight: .semibold)).foregroundColor(.white)
                                Spacer()
                                TextField("10808", text: $portText)
                                    .textFieldStyle(.roundedBorder)
                                    .frame(width: 90)
                                    .onChange(of: portText) { val in
                                        if let p = Int(val), p > 1024, p < 65000 {
                                            vm.settings.mixedPort = p
                                            vm.saveSettings()
                                        }
                                    }
                            }

                            Divider().background(SeyyedTheme.borderSubtle)

                            Toggle(vm.isFa ? "عبور مستقیم دامنه‌ها و آی‌پی‌های ایران (.ir)" : "Bypass Iran Domains & IPs", isOn: Binding(
                                get: { vm.settings.bypassIran },
                                set: { vm.setBypassIran($0) }
                            ))
                            .foregroundColor(.white)
                            .font(.system(size: 12.5))

                            Divider().background(SeyyedTheme.borderSubtle)

                            HStack {
                                Text(vm.isFa ? "کلید Cloudflare WARP" : "Cloudflare WARP Key")
                                    .font(.system(size: 12.5)).foregroundColor(.white)
                                Spacer()
                                Button {
                                    Task {
                                        if let acc = try? await BackendApi.registerWarpAccount() {
                                            vm.vault.warpAccount = acc
                                            vm.saveVault()
                                            vm.showToast(vm.isFa ? "کلید جدید WARP ثبت شد" : "New WARP key registered")
                                        }
                                    }
                                } label: {
                                    Text(vm.isFa ? "↻ کلید جدید وارپ" : "↻ Renew WARP")
                                        .font(.system(size: 11.5, weight: .bold))
                                        .foregroundColor(SeyyedTheme.neonAmber)
                                        .padding(.horizontal, 10).padding(.vertical, 6)
                                        .background(RoundedRectangle(cornerRadius: 8).fill(SeyyedTheme.neonAmber.opacity(0.14)))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    // Copy Subscription Link & Change Credentials Card
                    GlassCard(cornerRadius: 14, borderColor: SeyyedTheme.neonViolet.opacity(0.4), padding: 14) {
                        VStack(spacing: 10) {
                            if !vm.vault.quota.isSubUser {
                                Button {
                                    let sub = vm.vault.quota.subUrl.trimmingCharacters(in: .whitespacesAndNewlines)
                                    if !sub.isEmpty {
                                        vm.copyToClipboard(sub, toast: vm.isFa ? "لینک اشتراک کپی شد ✓" : "Subscription link copied ✓")
                                    } else {
                                        Task {
                                            await vm.syncSubscription(silent: true)
                                            let fresh = vm.vault.quota.subUrl.trimmingCharacters(in: .whitespacesAndNewlines)
                                            if !fresh.isEmpty {
                                                vm.copyToClipboard(fresh, toast: vm.isFa ? "لینک اشتراک کپی شد ✓" : "Subscription link copied ✓")
                                            } else {
                                                vm.showToast(vm.isFa ? "لینک اشتراک ثبت نشده است" : "No subscription URL")
                                            }
                                        }
                                    }
                                } label: {
                                    Text(vm.isFa ? "📋 کپی لینک اشتراک (Subscription)" : "📋 Copy Subscription Link")
                                        .font(.system(size: 12.5, weight: .bold))
                                        .foregroundColor(SeyyedTheme.neonCyan)
                                        .frame(maxWidth: .infinity).padding(.vertical, 9)
                                        .background(RoundedRectangle(cornerRadius: 10).fill(SeyyedTheme.neonCyan.opacity(0.14)))
                                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(SeyyedTheme.neonCyan.opacity(0.4), lineWidth: 1))
                                }
                                .buttonStyle(.plain)
                            }

                            Button {
                                newUser = vm.vault.username
                                showCredsForm.toggle()
                                credsErr = ""
                            } label: {
                                Text(vm.isFa ? "🔐 تغییر نام کاربری و رمز عبور" : "🔐 Change Username & Password")
                                    .font(.system(size: 12.5, weight: .bold))
                                    .foregroundColor(.white)
                                    .frame(maxWidth: .infinity).padding(.vertical, 9)
                                    .background(RoundedRectangle(cornerRadius: 10).fill(SeyyedTheme.neonViolet.opacity(0.28)))
                                    .overlay(RoundedRectangle(cornerRadius: 10).stroke(SeyyedTheme.neonViolet.opacity(0.55), lineWidth: 1))
                            }
                            .buttonStyle(.plain)

                            if showCredsForm {
                                VStack(spacing: 8) {
                                    SecureField(vm.isFa ? "رمز عبور فعلی *" : "Current Password *", text: $curPw)
                                        .textFieldStyle(.roundedBorder)
                                    TextField(vm.isFa ? "نام کاربری جدید (اختیاری)" : "New Username (optional)", text: $newUser)
                                        .textFieldStyle(.roundedBorder)
                                    SecureField(vm.isFa ? "رمز عبور جدید (اختیاری)" : "New Password (optional)", text: $newPw)
                                        .textFieldStyle(.roundedBorder)
                                    if !credsErr.isEmpty {
                                        Text(credsErr).font(.system(size: 11)).foregroundColor(SeyyedTheme.neonRed)
                                    }
                                    Button {
                                        credsBusy = true; credsErr = ""
                                        Task {
                                            defer { credsBusy = false }
                                            do {
                                                try await vm.updateCredentials(currentPassword: curPw, newUsername: newUser, newPassword: newPw)
                                                curPw = ""; newPw = ""; showCredsForm = false
                                            } catch {
                                                credsErr = error.localizedDescription
                                            }
                                        }
                                    } label: {
                                        Text(vm.isFa ? "ثبت تغییرات" : "Save Credentials")
                                            .font(.system(size: 12, weight: .bold))
                                            .foregroundColor(.white)
                                            .frame(maxWidth: .infinity).padding(.vertical, 8)
                                            .background(RoundedRectangle(cornerRadius: 9).fill(SeyyedTheme.emeraldGradient))
                                    }
                                    .buttonStyle(.plain)
                                    .disabled(credsBusy)
                                }
                                .padding(.top, 4)
                            }
                        }
                    }

                    Button {
                        Task { await vm.logout() }
                    } label: {
                        Text(vm.isFa ? "خروج از حساب کاربری" : "Sign Out")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(SeyyedTheme.neonRed)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 11)
                            .background(RoundedRectangle(cornerRadius: 12).fill(SeyyedTheme.neonRed.opacity(0.14)))
                            .overlay(RoundedRectangle(cornerRadius: 12).stroke(SeyyedTheme.neonRed.opacity(0.45), lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 14)
                .padding(.bottom, 16)
            }
        }
        .onAppear { portText = "\(vm.settings.mixedPort)" }
    }
}
