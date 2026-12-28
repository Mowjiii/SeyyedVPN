package com.seyyedvpn.client.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Base64
import com.seyyedvpn.client.MainActivity
import com.seyyedvpn.client.R
import com.seyyedvpn.client.core.AetherBridgeHelper
import com.seyyedvpn.client.core.AetherTransportFailure
import com.seyyedvpn.client.core.ParsedAetherConfig
import com.seyyedvpn.client.core.BackendApi
import com.seyyedvpn.client.core.CountryDetector
import com.seyyedvpn.client.core.NetworkTester
import com.seyyedvpn.client.core.ResilientDnsHttps
import com.seyyedvpn.client.core.StorageManager
import com.seyyedvpn.client.core.UsageAnalyticsManager
import com.seyyedvpn.client.core.WarpManager
import com.seyyedvpn.client.core.XrayConfigBuilder
import com.seyyedvpn.client.model.ServerProfile
import com.seyyedvpn.client.model.SubscriptionItem
import com.seyyedvpn.client.model.WarpAccount
import go.Seq
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

class SeyyedVpnService : VpnService() {

    companion object {
        @Volatile var rescueLinks: List<String> = emptyList()
        @Volatile var rescueUntil = 0L
        @Volatile var rescueRunning = false
        const val ACTION_CONNECT = "com.seyyedvpn.client.ACTION_CONNECT"
        const val ACTION_DISCONNECT = "com.seyyedvpn.client.ACTION_DISCONNECT"
        const val ACTION_SMART_REFRESH = "com.seyyedvpn.client.ACTION_SMART_REFRESH"
        const val EXTRA_SERVER_ID = "server_id"
        const val SERVER_ID_SMART_AUTO = "__SMART_AUTO_BEST__"
        const val SERVER_ID_BEST_PING = "__WIDGET_BEST_PING__"
        const val SERVER_ID_BEST_SPEED = "__WIDGET_BEST_SPEED__"

        private const val CHANNEL_ID = "windray_vpn_channel"
        private const val NOTIF_ID = 1001

        private val coreEnvInitialized = AtomicBoolean(false)

        @Volatile
        private var activeController: CoreController? = null

        @Volatile
        private var didForceRefreshWarpKeySession = false

        private const val IRAN_GEO_BUNDLE_REV = "v330_full_ir"

        fun ensureIranGeoAssetsExtracted(context: Context): Boolean {
            return try {
                val appCtx = context.applicationContext
                val prefs = appCtx.getSharedPreferences("windray_core", Context.MODE_PRIVATE)
                val domTarget = File(appCtx.filesDir, "sey_iran_domains.dat")
                val ipTarget = File(appCtx.filesDir, "sey_iran_ip.dat")
                val stamped = prefs.getString("iran_geo_rev", null)

                if (stamped == IRAN_GEO_BUNDLE_REV &&
                    domTarget.exists() && domTarget.length() > 500_000L &&
                    ipTarget.exists() && ipTarget.length() > 10_000L
                ) {
                    return true
                }

                fun unpackGzAsset(assetName: String, dst: File) {
                    val tmp = File(dst.parentFile, "${dst.name}.tmp")
                    appCtx.assets.open(assetName).use { rawIn ->
                        GZIPInputStream(rawIn).use { gzIn ->
                            FileOutputStream(tmp).use { fos ->
                                gzIn.copyTo(fos, 32 * 1024)
                            }
                        }
                    }
                    if (dst.exists()) dst.delete()
                    tmp.renameTo(dst)
                }

                unpackGzAsset("sey_iran_domains.bin", domTarget)
                unpackGzAsset("sey_iran_ip.bin", ipTarget)
                prefs.edit().putString("iran_geo_rev", IRAN_GEO_BUNDLE_REV).apply()
                true
            } catch (e: Exception) {
                VpnStateBus.appendLog("[GEO-IR WARN] ${e.message}")
                false
            }
        }

        fun ensureCoreInitialized(context: Context) {
            BackendApi.initDeviceContext(context)
            NetworkTester.initializeNetwork(context)
            ensureIranGeoAssetsExtracted(context)
            if (coreEnvInitialized.compareAndSet(false, true)) {
                try {
                    Seq.setContext(context.applicationContext)
                    val prefs = context.getSharedPreferences("windray_core", Context.MODE_PRIVATE)
                    var key = prefs.getString("xudp_key", null)
                    if (key.isNullOrBlank()) {
                        val bytes = ByteArray(32)
                        SecureRandom().nextBytes(bytes)
                        key = Base64.encodeToString(
                            bytes,
                            Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE
                        )
                        prefs.edit().putString("xudp_key", key).apply()
                    }
                    Libv2ray.initCoreEnv(context.filesDir.absolutePath, key)
                    VpnStateBus.appendLog("[CORE] ${Libv2ray.checkVersionX()}")
                } catch (e: Exception) {
                    coreEnvInitialized.set(false)
                    VpnStateBus.appendLog("[CORE INIT ERR] ${e.message}")
                }
            }
        }

        fun measureActiveDelayMs(): Long {
            val ctrl = activeController ?: return -1L
            if (!ctrl.isRunning) return -1L
            return try {
                NetworkTester.measureWarmTunnelHttp204(10809, 5500).toLong()
            } catch (_: Exception) {
                -1L
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tunnelMutex = Mutex()
    private var tunnelLaunchJob: Job? = null
    private var smartWatchdogJob: Job? = null
    private var vpnInterface: ParcelFileDescriptor? = null
    @Volatile
    private var coreController: CoreController? = null
    private var statsJob: Job? = null
    private val heartbeatBusy = AtomicBoolean(false)
    private val smartBusy = AtomicBoolean(false)
    private val connectIntentSeq = java.util.concurrent.atomic.AtomicLong(0L)

    @Volatile
    private var userDisconnectedExplicitly = false

    @Volatile
    private var lastSmartSwitchAtMs = 0L

    @Volatile
    private var lastTrafficActiveAtMs = 0L

    @Volatile
    private var lastLiveBps = 0L

    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val networkEvents = Channel<Unit>(Channel.CONFLATED)
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        private val states = mutableMapOf<Network, Pair<Boolean, Boolean>>()

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val state = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) to usable(caps)
            if (states.put(network, state) != state) networkEvents.trySend(Unit)
        }

        override fun onLost(network: Network) {
            states.remove(network)
            networkEvents.trySend(Unit)
        }
    }

    // Validation can fail on networks that block Android's own connectivity probe.
    private fun usable(caps: NetworkCapabilities) =
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        (Build.VERSION.SDK_INT < 28 ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED))

    @Suppress("DEPRECATION")
    private fun hasUplink() = runCatching {
        connectivity.allNetworks.any { connectivity.getNetworkCapabilities(it)?.let(::usable) == true }
    }.getOrDefault(true)

    override fun onCreate() {
        super.onCreate()
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching { connectivity.registerNetworkCallback(request, networkCallback) }
            .onFailure { VpnStateBus.appendLog("[HEALTH] Network callbacks unavailable; polling") }
        ensureCoreInitialized(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_CONNECT
        if (action == ACTION_DISCONNECT) {
            val mySeq = connectIntentSeq.incrementAndGet()
            userDisconnectedExplicitly = true
            smartWatchdogJob?.cancel()
            smartWatchdogJob = null
            tunnelLaunchJob?.cancel()
            tunnelLaunchJob = null

            // 0ms instant UI response + unblock any in-flight bridge wait immediately
            VpnStateBus.update {
                it.copy(
                    state = TunnelState.DISCONNECTED,
                    connectingHint = "",
                    lastError = "",
                    downBps = 0L,
                    upBps = 0L
                )
            }
            try { sudokuProcess?.destroyForcibly() } catch (_: Exception) {}

            serviceScope.launch {
                tunnelMutex.withLock {
                    if (connectIntentSeq.get() == mySeq || userDisconnectedExplicitly) {
                        disconnectTunnel()
                    }
                }
            }
            return START_NOT_STICKY
        }

        if (action == ACTION_SMART_REFRESH) {
            val s = StorageManager(this).loadSettings()
            val curState = VpnStateBus.snapshot.value.state
            if (!userDisconnectedExplicitly && (curState == TunnelState.CONNECTED || s.smartAutoBest)) {
                ensureSmartWatchdogRunning()
                if (s.smartAutoBest && curState == TunnelState.CONNECTED) {
                    serviceScope.launch {
                        checkAndUpgradeBetterLinkInService()
                    }
                }
            } else if (!s.smartAutoBest && curState != TunnelState.CONNECTED && curState != TunnelState.CONNECTING) {
                smartWatchdogJob?.cancel()
                smartWatchdogJob = null
            }
            return START_STICKY
        }

        val mySeq = connectIntentSeq.incrementAndGet()
        smartWatchdogJob?.cancel()
        smartWatchdogJob = null
        userDisconnectedExplicitly = false
        val requestedId = intent?.getStringExtra(EXTRA_SERVER_ID).orEmpty()
        startForegroundCompat(buildNotification("Seyyed • Connecting...", "Establishing encrypted tunnel"))

        // 0ms instant connecting visual state BEFORE waiting on tunnelMutex or previous core teardown!
        VpnStateBus.update {
            it.copy(
                state = TunnelState.CONNECTING,
                lastError = "",
                connectingHint = if (StorageManager(this).loadSettings().language == "fa") "در حال آماده‌سازی هسته..." else "Starting core..."
            )
        }

        tunnelLaunchJob?.cancel()
        // Immediately unblock any previous in-flight Aether/SSH/Sudoku bridge startup holding tunnelMutex
        try { sudokuProcess?.destroyForcibly() } catch (_: Exception) {}

        tunnelLaunchJob = serviceScope.launch {
            when (requestedId) {
                SERVER_ID_SMART_AUTO -> startSmartBestScanAndConnect(mySeq)
                SERVER_ID_BEST_PING -> startBestPingScanAndConnect(mySeq)
                SERVER_ID_BEST_SPEED -> startBestSpeedScanAndConnect(mySeq)
                else -> {
                    tunnelMutex.withLock {
                        if (!userDisconnectedExplicitly && connectIntentSeq.get() == mySeq) {
                            startTunnelInternal(requestedId, expectedSeq = mySeq)
                        }
                    }
                }
            }
        }
        return START_STICKY
    }

    private suspend fun startBestPingScanAndConnect(expectedSeq: Long) {
        val storage = StorageManager(this)
        val settings = storage.loadSettings()
        val vault = storage.loadVault()
        val profiles = (vault.accountProfiles + vault.externalProfiles).toMutableList()
        CountryDetector.applyCleanCountryNames(profiles, settings.language)

        if (profiles.isEmpty()) {
            VpnStateBus.update {
                it.copy(state = TunnelState.DISCONNECTED, connectingHint = "", lastError = "No server profiles")
            }
            SeyyedVpnWidgetProvider.refreshAll(this)
            stopForegroundCompat()
            stopSelf()
            return
        }

        val isFa = settings.language == "fa"
        val hint = if (isFa) "⚡ اسکن بهترین پینگ..." else "⚡ Scanning best ping..."
        VpnStateBus.update {
            it.copy(state = TunnelState.CONNECTING, connectingHint = hint, lastError = "")
        }
        updateNotification("Seyyed • Best Ping", hint)
        SeyyedVpnWidgetProvider.refreshLiveTelemetry(this)

        val pingMap = try {
            NetworkTester.probeBatchPingSilent(profiles)
        } catch (_: Exception) {
            emptyMap()
        }
        if (userDisconnectedExplicitly || connectIntentSeq.get() != expectedSeq) return

        for (p in profiles) {
            pingMap[p.id]?.let { p.latencyMs = it }
        }
        try { storage.saveVault(vault) } catch (_: Exception) {}

        val best = profiles.filter { it.latencyMs > 0 }.minByOrNull { it.latencyMs }
            ?: profiles.firstOrNull()

        if (best == null) {
            VpnStateBus.update {
                it.copy(
                    state = TunnelState.ERROR,
                    connectingHint = "",
                    lastError = if (isFa) "✕ سروری پاسخ نداد" else "✕ No server responded"
                )
            }
            SeyyedVpnWidgetProvider.refreshAll(this)
            stopForegroundCompat()
            stopSelf()
            return
        }

        settings.selectedServerId = best.id
        settings.smartAutoBest = false
        storage.saveSettings(settings)
        VpnStateBus.appendLog("[WIDGET] Best Ping -> '${best.name}' (${best.latencyMs}ms)")
        tunnelMutex.withLock {
            if (!userDisconnectedExplicitly && connectIntentSeq.get() == expectedSeq) {
                startTunnelInternal(best.id, expectedSeq = expectedSeq)
            }
        }
    }

    private suspend fun startBestSpeedScanAndConnect(expectedSeq: Long) {
        val storage = StorageManager(this)
        val settings = storage.loadSettings()
        val vault = storage.loadVault()
        val profiles = (vault.accountProfiles + vault.externalProfiles).toMutableList()
        CountryDetector.applyCleanCountryNames(profiles, settings.language)

        if (profiles.isEmpty()) {
            VpnStateBus.update {
                it.copy(state = TunnelState.DISCONNECTED, connectingHint = "", lastError = "No server profiles")
            }
            SeyyedVpnWidgetProvider.refreshAll(this)
            stopForegroundCompat()
            stopSelf()
            return
        }

        val isFa = settings.language == "fa"
        val hint = if (isFa) "🚀 اسکن بهترین سرعت..." else "🚀 Scanning best speed..."
        VpnStateBus.update {
            it.copy(state = TunnelState.CONNECTING, connectingHint = hint, lastError = "")
        }
        updateNotification("Seyyed • Best Speed", hint)
        SeyyedVpnWidgetProvider.refreshLiveTelemetry(this)

        val best = try {
            NetworkTester.findBestSmartServer(
                allProfiles = profiles,
                excludeServerId = null,
                silentBackground = false,
                onProgressText = { msg ->
                    if (!userDisconnectedExplicitly) {
                        VpnStateBus.update { it.copy(connectingHint = msg) }
                        SeyyedVpnWidgetProvider.refreshLiveTelemetry(this@SeyyedVpnService)
                    }
                },
                isFa = isFa
            )
        } catch (_: Exception) {
            null
        }
        if (userDisconnectedExplicitly || connectIntentSeq.get() != expectedSeq) return

        try { storage.saveVault(vault) } catch (_: Exception) {}

        val chosen = best ?: profiles.firstOrNull { it.latencyMs > 0 } ?: profiles.firstOrNull()
        if (chosen == null) {
            VpnStateBus.update {
                it.copy(
                    state = TunnelState.ERROR,
                    connectingHint = "",
                    lastError = if (isFa) "✕ سروری در دسترس نیست" else "✕ No reachable server"
                )
            }
            SeyyedVpnWidgetProvider.refreshAll(this)
            stopForegroundCompat()
            stopSelf()
            return
        }

        settings.selectedServerId = chosen.id
        settings.smartAutoBest = false
        storage.saveSettings(settings)
        VpnStateBus.appendLog("[WIDGET] Best Speed -> '${chosen.name}' (${chosen.latencyMs}ms)")
        tunnelMutex.withLock {
            if (!userDisconnectedExplicitly && connectIntentSeq.get() == expectedSeq) {
                startTunnelInternal(chosen.id, expectedSeq = expectedSeq)
            }
        }
    }

    private suspend fun startSmartBestScanAndConnect(expectedSeq: Long) {
        val storage = StorageManager(this)
        val settings = storage.loadSettings()
        val vault = storage.loadVault()
        val profiles = (vault.accountProfiles + vault.externalProfiles).toMutableList()
        CountryDetector.applyCleanCountryNames(profiles, settings.language)

        if (profiles.isEmpty()) {
            VpnStateBus.update {
                it.copy(state = TunnelState.DISCONNECTED, connectingHint = "", lastError = "No server profiles")
            }
            stopForegroundCompat()
            stopSelf()
            return
        }

        val isFa = settings.language == "fa"
        val initHint = if (isFa) "⚡ یافتن بهترین لینک (پینگ + سرعت)..." else "⚡ Finding best link (Ping + Speed)..."
        VpnStateBus.update {
            it.copy(
                state = TunnelState.CONNECTING,
                connectingHint = initHint,
                lastError = ""
            )
        }
        updateNotification("Seyyed • Smart Auto", initHint)

        val best = try {
            NetworkTester.findBestSmartServer(
                allProfiles = profiles,
                excludeServerId = null,
                silentBackground = false,
                onProgressText = { msg ->
                    if (!userDisconnectedExplicitly) {
                        VpnStateBus.update { it.copy(connectingHint = msg) }
                    }
                },
                isFa = isFa
            )
        } catch (_: Exception) {
            null
        }

        if (userDisconnectedExplicitly || connectIntentSeq.get() != expectedSeq) return

        if (best == null) {
            VpnStateBus.appendLog("[AUTO-BEST] No reachable link right now; watchdog will retry automatically...")
            val errTxt = if (isFa) "✕ عدم پاسخ سرورها — تلاش مجدد هوشمند..." else "✕ No reachable server — retrying..."
            VpnStateBus.update {
                it.copy(
                    state = TunnelState.ERROR,
                    connectingHint = "",
                    lastError = errTxt,
                    smartSwitchNotice = if (isFa) {
                        "هیچ لینکی پاسخ نداد؛ اتصال هوشمند در پس‌زمینه تلاش می‌کند"
                    } else {
                        "No reachable link found; Smart Auto-Best will retry automatically"
                    }
                )
            }
            if (settings.smartAutoBest) {
                ensureSmartWatchdogRunning()
            } else {
                stopForegroundCompat()
                stopSelf()
            }
            return
        }

        settings.selectedServerId = best.id
        storage.saveSettings(settings)
        VpnStateBus.appendLog("[AUTO-BEST] Selected optimal link '${best.name}' (${best.latencyMs}ms • ↓${String.format(java.util.Locale.US, "%.1f", best.downMBps)} MB/s)")
        tunnelMutex.withLock {
            if (!userDisconnectedExplicitly && connectIntentSeq.get() == expectedSeq) {
                startTunnelInternal(best.id, expectedSeq = expectedSeq)
            }
        }
    }

    private suspend fun startTunnelInternal(requestedId: String, recovering: Boolean = false, expectedSeq: Long = -1L) {
        val jobCtx = currentCoroutineContext()
        jobCtx.ensureActive()
        fun isStaleOrCancelled(): Boolean =
            userDisconnectedExplicitly || !jobCtx.isActive || (expectedSeq >= 0L && connectIntentSeq.get() != expectedSeq)

        if (isStaleOrCancelled()) return
        try {
            if (!recovering) {
                XrayConfigBuilder.overrideAntiDpiProfile = null
            }
            // Stop existing tunnel cleanly if hot-switching servers or toggling WARP
            stopCoreAndInterfaceOnly()

            val storage = StorageManager(this)
            val settings = storage.loadSettings()
            if (settings.bypassIran) ensureIranGeoAssetsExtracted(this)
            val vault = storage.loadVault()
            val rescue = requestedId=="checkout-rescue"
            rescueRunning = rescue
            val acc = if (rescue) null else vault.account
            if (acc != null) {
                val st = acc.status.trim().lowercase(java.util.Locale.US)
                val nowUnix = System.currentTimeMillis() / 1000L
                val isTimeExp = acc.expireUnix > 0L && acc.expireUnix <= nowUnix
                val isVolExp = acc.totalBytes > 0L && acc.usedBytes >= acc.totalBytes
                if (st in listOf("expired", "limited", "disabled") || isTimeExp || isVolExp) {
                    val exhMsg = if (settings.language == "fa") {
                        "سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید."
                    } else {
                        "Your service has ended. Please renew your package to reconnect."
                    }
                    VpnStateBus.update {
                        it.copy(
                            state = TunnelState.DISCONNECTED,
                            connectingHint = "",
                            quotaExhaustedReason = exhMsg
                        )
                    }
                    stopForegroundCompat()
                    stopSelf()
                    return
                }
            }
            val enforceAd = vault.account?.adblockEnabled == true
            val enforceFam = vault.account?.familySafeEnabled == true
            if (settings.enforceAdBlock != enforceAd || settings.enforceFamilySafe != enforceFam) {
                settings.enforceAdBlock = enforceAd
                settings.enforceFamilySafe = enforceFam
                storage.saveSettings(settings)
            }
            val profiles = if (rescue) {
                val remaining = rescueUntil - android.os.SystemClock.elapsedRealtime()
                check(remaining>0)
                val candidates = rescueLinks.mapNotNull {
                    com.seyyedvpn.client.core.V2RayLinkParser.parseSingleLink(it,"Checkout")
                }
                val best = NetworkTester.firstCheckoutRoute(candidates) ?: run {
                    currentCoroutineContext().ensureActive()
                    check(!isStaleOrCancelled() && rescueUntil > android.os.SystemClock.elapsedRealtime())
                    VpnStateBus.update { it.copy(connectingHint = "در حال بررسی مسیرهای جایگزین تلگرام…") }
                    delay(200)
                    NetworkTester.firstCheckoutRoute(candidates.asReversed())
                        ?: error("✕ هیچ مسیر اضطراری پاسخ نداد. دوباره تلاش کنید.")
                }
                val left = rescueUntil - android.os.SystemClock.elapsedRealtime()
                check(left > 0) { "✕ مهلت دسترسی اضطراری تمام شد" }
                val sequence = connectIntentSeq.get()
                serviceScope.launch {
                    kotlinx.coroutines.delay(left)
                    if (rescueRunning && connectIntentSeq.get()==sequence) stopSelf()
                }
                mutableListOf(best)
            } else (vault.accountProfiles + vault.externalProfiles).toMutableList()
            CountryDetector.applyCleanCountryNames(profiles, settings.language)
            val targetId = requestedId.ifBlank { settings.selectedServerId }
            val profile = profiles.firstOrNull { it.id == targetId } ?: profiles.firstOrNull()

            if (profile == null) {
                VpnStateBus.appendLog("[ERROR] No server profile available to connect.")
                VpnStateBus.update {
                    it.copy(state = TunnelState.DISCONNECTED, lastError = "No server selected")
                }
                stopForegroundCompat()
                stopSelf()
                return
            }

            VpnStateBus.update {
                it.copy(
                    state = TunnelState.CONNECTING,
                    activeServerId = profile.id,
                    activeServerName = profile.name,
                    lastError = ""
                )
            }
            SeyyedVpnWidgetProvider.refreshAll(this@SeyyedVpnService)
            VpnStateBus.appendLog("[WINDRAY] Connecting to '${profile.name}' (${profile.protocol.uppercase()})...")

            // Pre-resolve server hostname BEFORE establishing VpnService TUN so carrier DNS / Circular Xray DNS
            // NEVER deadlocks or returns a poisoned ISP/Shecan/Electro IP!
            val isNativeBridge = profile.protocol.equals("aether", ignoreCase = true) ||
                profile.protocol.equals("sudoku", ignoreCase = true)
            val preResolvedIp = if (isNativeBridge) null else ResilientDnsHttps.resolveServerBootstrapIp(profile.address)
            if (isStaleOrCancelled()) throw CancellationException("Connect superseded")

            fun establishTunFd(): ParcelFileDescriptor {
                val b = Builder()
                    .setSession("Seyyed")
                    .setMtu(settings.mtu.coerceIn(1280, 9000))
                    .addAddress("10.10.14.1", 30)
                    .addRoute("0.0.0.0", 0)
                    // Capture IPv6 as well so mobile carrier native IPv6 (MCI/Irancell 5G) never leaks real geolocation outside VPN
                    .addAddress("fd00::1", 126)
                    .addRoute("::", 0)
                    // Use virtual TUN peer 10.10.14.2 (intercepted by Xray port-53 dns-out) instead of 1.1.1.1 / 8.8.8.8
                    // so Android netd Opportunistic DoT (port 853) and Chrome Automatic DoH NEVER bypass Iran Split-DNS!
                    .addDnsServer("10.10.14.2")

                val disallowedPackages = com.seyyedvpn.client.core.IranAppBypassDetector
                    .resolvePackagesToDisallow(this@SeyyedVpnService, settings)
                var excludedIranAppsCount = 0
                if (rescue) {
                    var clients=0
                    for (pkg in listOf("org.telegram.messenger","org.telegram.messenger.web","org.thunderdog.challegram")) {
                        try { b.addAllowedApplication(pkg); clients++ } catch (_:android.content.pm.PackageManager.NameNotFoundException) {}
                    }
                    check(clients>0) { "تلگرام روی دستگاه پیدا نشد" }
                } else for (pkg in disallowedPackages) {
                    try {
                        b.addDisallowedApplication(pkg)
                        if (pkg != packageName) excludedIranAppsCount++
                    } catch (_: Exception) {
                    }
                }
                if (excludedIranAppsCount > 0) {
                    VpnStateBus.appendLog("[BYPASS-IR] Excluded $excludedIranAppsCount Iranian/banking apps from VPN interface (TRANSPORT_VPN hidden)")
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    b.setMetered(false)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                    try { b.setUnderlyingNetworks(null) } catch (_: Exception) {}
                }
                return b.establish()
                    ?: throw IllegalStateException("Android VpnService permission was not granted or establish() returned null")
            }

            fun startCoreInstance(
                cfgJson: String, bridge: ParsedAetherConfig? = null
            ): Pair<ParcelFileDescriptor, CoreController> {
                stopCoreAndInterfaceOnly()
                if (profile.protocol.equals("sudoku", ignoreCase = true)) {
                    val bin = java.io.File(applicationInfo.nativeLibraryDir, "libsudoku.so")
                    if (!bin.exists()) {
                        throw IllegalStateException("Sudoku core binary (libsudoku.so) not found on this device architecture")
                    }
                    val suUri = com.seyyedvpn.client.core.V2RayLinkParser.buildSudokuLinkWithPort(profile.uuidOrPassword, 10818)
                    val pb = ProcessBuilder(bin.absolutePath, "-link", suUri).redirectErrorStream(true)
                    sudokuProcess = pb.start()
                    Thread.sleep(280)
                    VpnStateBus.appendLog("[SUDOKU] Local bridge started on 127.0.0.1:10818")
                } else if (profile.protocol.equals("ssh", ignoreCase = true)) {
                    val bin = java.io.File(applicationInfo.nativeLibraryDir, "libsshbridge.so")
                    if (!bin.exists()) {
                        throw IllegalStateException("SSH bridge binary (libsshbridge.so) not found on this device architecture")
                    }
                    val sshUri = profile.rawUri.ifBlank { com.seyyedvpn.client.core.V2RayLinkParser.buildSshLink(profile) }
                    val resolvedIp = try {
                        java.net.InetAddress.getAllByName(profile.address)
                            .firstOrNull { it is java.net.Inet4Address }?.hostAddress
                            ?: java.net.InetAddress.getByName(profile.address)?.hostAddress
                            ?: ""
                    } catch (_: Exception) { "" }
                    val cmd = mutableListOf(bin.absolutePath, "-link", sshUri, "-listen", "127.0.0.1:10819")
                    if (resolvedIp.isNotBlank()) {
                        cmd.add("-ip")
                        cmd.add(resolvedIp)
                    }
                    val pb = ProcessBuilder(cmd).redirectErrorStream(true)
                    sudokuProcess = pb.start()
                    Thread.sleep(850)
                    if (sudokuProcess?.isAlive != true) {
                        val errOut = try { sudokuProcess?.inputStream?.bufferedReader()?.readText()?.take(240) ?: "" } catch (_: Exception) { "" }
                        throw IllegalStateException("SSH tunnel connection failed: $errOut")
                    }
                    VpnStateBus.appendLog("[SSH] Local bridge started (${profile.network}) on 127.0.0.1:10819")
                } else if (bridge != null) {
                    sudokuProcess = AetherBridgeHelper.startAetherSession(
                        context = this@SeyyedVpnService,
                        cfg = bridge,
                        dialPort = 10820,
                        shouldAbort = ::isStaleOrCancelled
                    )
                }
                if (isStaleOrCancelled()) {
                    stopCoreAndInterfaceOnly()
                    throw CancellationException("Connect superseded")
                }
                val fd = establishTunFd()
                vpnInterface = fd

                lateinit var ctrlRef: CoreController
                val callback = object : CoreCallbackHandler {
                    override fun startup(): Long {
                        VpnStateBus.appendLog("[XRAY] Core started")
                        return 0L
                    }

                    override fun shutdown(): Long {
                        if (coreController === ctrlRef) {
                            VpnStateBus.appendLog("[XRAY] Core stopped")
                        }
                        return 0L
                    }

                    override fun onEmitStatus(code: Long, msg: String?): Long {
                        if (!msg.isNullOrBlank() && coreController === ctrlRef) {
                            VpnStateBus.appendLog("[XRAY] $msg")
                        }
                        return 0L
                    }
                }

                val ctrl = Libv2ray.newCoreController(callback)
                ctrlRef = ctrl
                coreController = ctrl
                activeController = ctrl
                ctrl.startLoop(cfgJson, fd.fd)
                if (!ctrl.isRunning) {
                    throw IllegalStateException("Xray core did not enter running state")
                }
                return fd to ctrl
            }

            var pfd: ParcelFileDescriptor
            var controller: CoreController

            val isAetherProfile = profile.protocol.equals("aether", ignoreCase = true)
            if (settings.warpMode == 0 || isAetherProfile) {
                val directCfg = XrayConfigBuilder.buildConfig(
                    profile = profile,
                    settings = settings,
                    includeTun = true,
                    warpAccount = null,
                    preResolvedServerIp = if (isAetherProfile) null else preResolvedIp
                )
                fun verifiedAether(): Pair<ParcelFileDescriptor, CoreController> {
                    val cfg = AetherBridgeHelper.parseUri(AetherBridgeHelper.resolveProfileUri(profile))
                        ?: throw IllegalStateException("Invalid Aether profile")
                    val attempts = AetherBridgeHelper.transportAttempts(cfg)
                    for ((index, attempt) in attempts.withIndex()) {
                        if (isStaleOrCancelled()) throw CancellationException("Connect superseded")
                        val fa = settings.language == "fa"
                        val hint = when {
                            index > 0 && fa -> "تلاش دوباره با HTTP/2…"
                            index > 0 -> "Retrying with HTTP/2…"
                            fa -> "در حال اتصال به Aether…"
                            else -> "Connecting to Aether…"
                        }
                        VpnStateBus.update { it.copy(connectingHint = hint) }
                        try {
                            val pair = startCoreInstance(directCfg, attempt)
                            val check = if (fa) "بررسی ارتباط تونل…" else "Verifying tunnel…"
                            VpnStateBus.update { it.copy(connectingHint = check) }
                            // The local SOCKS greeting alone does not establish Internet access.
                            val rtt = NetworkTester.measureWarmTunnelHttp204(10809, 8500)
                            if (isStaleOrCancelled()) throw CancellationException("Connect superseded")
                            if (rtt <= 0 || sudokuProcess?.isAlive != true || !pair.second.isRunning) {
                                throw AetherTransportFailure()
                            }
                            VpnStateBus.appendLog("[AETHER] HTTPS 204 verified via " + attempt.transport)
                            return pair
                        } catch (e: AetherTransportFailure) {
                            if (isStaleOrCancelled()) throw CancellationException("Connect superseded")
                            if (index == attempts.lastIndex) throw e
                            VpnStateBus.appendLog("[AETHER] QUIC unavailable. Retrying once over HTTP/2.")
                        }
                    }
                    throw AetherTransportFailure()
                }
                val pair = if (isAetherProfile) verifiedAether() else startCoreInstance(directCfg)
                pfd = pair.first
                controller = pair.second

                if (!isAetherProfile && (recovering || settings.smartAutoBest)) {
                    val verifyHint = if (settings.language == "fa") "بررسی ارتباط تونل..." else "Verifying tunnel..."
                    VpnStateBus.update { it.copy(connectingHint = verifyHint) }
                    val alive = WarpManager.probeWarpTunnel(10809, 3800) || measureActiveDelayMs() > 0L
                    if (!alive) {
                        throw IllegalStateException(
                            if (settings.language == "fa") "✕ خطا در اتصال به «${profile.name}»"
                            else "✕ Failed to connect to '${profile.name}'"
                        )
                    }
                }
            } else {
                val hadCachedKey = (vault.warpAccount?.isValid == true)
                var warpAcc: WarpAccount? = null
                try {
                    warpAcc = WarpManager.ensureWarpAccount(storage, vault, forceRefresh = false, localHttpProxyPort = 0)
                } catch (wEx: Exception) {
                    VpnStateBus.appendLog("[WARN] Pre-tunnel WARP registration deferred (${wEx.message}); activating via tunnel.")
                }

                // If carrier blocked direct WARP registration, bring up direct VLESS first and register over 127.0.0.1:10809
                if (warpAcc == null) {
                    val bootstrapDirectCfg = XrayConfigBuilder.buildConfig(
                        profile = profile,
                        settings = settings,
                        includeTun = true,
                        warpAccount = null,
                        preResolvedServerIp = preResolvedIp
                    )
                    val bootPair = startCoreInstance(bootstrapDirectCfg)
                    pfd = bootPair.first
                    controller = bootPair.second
                    try {
                        warpAcc = WarpManager.ensureWarpAccount(storage, vault, forceRefresh = false, localHttpProxyPort = 10809)
                    } catch (postEx: Exception) {
                        VpnStateBus.appendLog("[WARN] Post-connect WARP registration unavailable (${postEx.message}); keeping direct VPN tunnel.")
                    }
                } else {
                    // Placeholder initialized inside candidate loop below
                    pfd = ParcelFileDescriptor.dup(java.io.FileDescriptor.out)
                    pfd.close()
                    controller = Libv2ray.newCoreController(object : CoreCallbackHandler {
                        override fun startup() = 0L
                        override fun shutdown() = 0L
                        override fun onEmitStatus(code: Long, msg: String?) = 0L
                    })
                }

                if (warpAcc != null) {
                    val mName = if (settings.warpMode == 2) "Full" else "Smart"
                    var warpVerified = false
                    var firstAliveFallback: Pair<String, Int>? = null
                    var lastAttemptWasAlive = false
                    val candidates = WarpManager.buildCandidateEndpoints(warpAcc, profile, preResolvedIp)

                    for ((idx, ep) in candidates.withIndex()) {
                        val (epHost, epPort) = ep
                        if (idx > 0) {
                            VpnStateBus.appendLog("[WARP] Switching endpoint to $epHost:$epPort for '${profile.name}'...")
                        }
                        val warpCfg = XrayConfigBuilder.buildConfig(
                            profile = profile,
                            settings = settings,
                            includeTun = true,
                            warpAccount = warpAcc,
                            preResolvedServerIp = preResolvedIp,
                            overrideWarpHost = epHost,
                            overrideWarpPort = epPort
                        )
                        val pair = startCoreInstance(warpCfg)
                        pfd = pair.first
                        controller = pair.second

                        val probeMs = if (idx == 0) 4600 else 4000
                        val probe = WarpManager.probeWarpGoogleClean(10809, probeMs)
                        if (probe.alive && probe.googleClean) {
                            WarpManager.rememberWorkingEndpoint(profile, epHost, epPort)
                            VpnStateBus.appendLog("[WARP] Clean dual-stack WARP verified ($mName • Google Geo=${probe.googleCountry} via $epHost:$epPort)")
                            warpVerified = true
                            break
                        }
                        if (probe.alive) {
                            if (firstAliveFallback == null) firstAliveFallback = ep
                            lastAttemptWasAlive = true
                            WarpManager.clearRememberedEndpoint(profile)
                            VpnStateBus.appendLog("[WARP] Endpoint $epHost:$epPort responded (Google Geo=${probe.googleCountry}); rotating to clean slice for Gemini...")
                            continue
                        }
                        lastAttemptWasAlive = false
                        VpnStateBus.appendLog("[WARN] WARP handshake timed out on $epHost:$epPort via '${profile.name}'.")
                    }

                    if (!warpVerified && firstAliveFallback != null) {
                        if (!lastAttemptWasAlive) {
                            val fbCfg = XrayConfigBuilder.buildConfig(
                                profile = profile,
                                settings = settings,
                                includeTun = true,
                                warpAccount = warpAcc,
                                preResolvedServerIp = preResolvedIp,
                                overrideWarpHost = firstAliveFallback.first,
                                overrideWarpPort = firstAliveFallback.second
                            )
                            val fbPair = startCoreInstance(fbCfg)
                            pfd = fbPair.first
                            controller = fbPair.second
                        }
                        warpVerified = true
                    }

                    // One-time self-heal in case cached WARP device key was invalidated upstream
                    if (!warpVerified && hadCachedKey && !didForceRefreshWarpKeySession) {
                        didForceRefreshWarpKeySession = true
                        try {
                            val directCfg = XrayConfigBuilder.buildConfig(
                                profile = profile,
                                settings = settings,
                                includeTun = true,
                                warpAccount = null,
                                preResolvedServerIp = preResolvedIp
                            )
                            val dPair = startCoreInstance(directCfg)
                            pfd = dPair.first
                            controller = dPair.second

                            val refreshedAcc = WarpManager.ensureWarpAccount(storage, vault, forceRefresh = true, localHttpProxyPort = 10809)
                            val primaryEp = WarpManager.buildCandidateEndpoints(refreshedAcc, profile, preResolvedIp).first()
                            val retryCfg = XrayConfigBuilder.buildConfig(
                                profile = profile,
                                settings = settings,
                                includeTun = true,
                                warpAccount = refreshedAcc,
                                preResolvedServerIp = preResolvedIp,
                                overrideWarpHost = primaryEp.first,
                                overrideWarpPort = primaryEp.second
                            )
                            val rPair = startCoreInstance(retryCfg)
                            pfd = rPair.first
                            controller = rPair.second
                            if (WarpManager.probeWarpTunnel(10809, 2900)) {
                                WarpManager.rememberWorkingEndpoint(profile, primaryEp.first, primaryEp.second)
                                VpnStateBus.appendLog("[WARP] Refreshed WARP key & verified tunnel via ${primaryEp.first}:${primaryEp.second}")
                                warpVerified = true
                            }
                        } catch (_: Exception) {
                        }
                    }

                    // Graceful non-disconnecting fallback if this specific upstream server blocks all WireGuard UDP packets
                    if (!warpVerified) {
                        val fallbackDirectCfg = XrayConfigBuilder.buildConfig(
                            profile = profile,
                            settings = settings,
                            includeTun = true,
                            warpAccount = null,
                            preResolvedServerIp = preResolvedIp
                        )
                        val fbPair = startCoreInstance(fallbackDirectCfg)
                        pfd = fbPair.first
                        controller = fbPair.second

                        val directAlive = WarpManager.probeWarpTunnel(10809, 2800)
                        if (directAlive) {
                            VpnStateBus.appendLog("[WARN] Server '${profile.name}' blocks WireGuard UDP; preserving direct encrypted connection.")
                            settings.warpMode = 0
                            storage.saveSettings(settings)
                            val notice = if (settings.language == "fa") {
                                "⚠ این سرور ترافیک UDP وارپ را پشتیبانی نمی‌کند؛ اتصال مستقیم بدون قطعی حفظ شد"
                            } else {
                                "⚠ Server blocks WireGuard UDP; direct encrypted connection preserved"
                            }
                            VpnStateBus.update { it.copy(warpFallbackNotice = notice) }
                        } else {
                            // Outer server itself is unreachable on this carrier (e.g. offline node or IPv6-only node on IPv4-only Wi-Fi);
                            // keep user's warpMode preference intact and report server unreachable!
                            throw IllegalStateException(
                                if (settings.language == "fa") "سرور '${profile.name}' روی اینترنت فعلی در دسترس نیست"
                                else "Server '${profile.name}' is unreachable on current network"
                            )
                        }
                    }
                }
            }

            if (isStaleOrCancelled()) {
                stopCoreAndInterfaceOnly()
                return
            }
            val now = System.currentTimeMillis()
            lastSmartSwitchAtMs = now
            lastTrafficActiveAtMs = now
            VpnStateBus.update {
                it.copy(
                    state = TunnelState.CONNECTED,
                    activeServerId = profile.id,
                    activeServerName = profile.name,
                    connectedSinceMs = now,
                    downBps = 0L,
                    upBps = 0L,
                    sessionBytes = 0L,
                    sparkline = List(36) { 0L },
                    connectingHint = "",
                    lastError = ""
                )
            }
            SeyyedVpnWidgetProvider.refreshAll(this@SeyyedVpnService)
            VpnStateBus.appendLog("[WINDRAY] Connected to '${profile.name}' (TUN fd=${pfd.fd})")

            val notifTitle = if (settings.smartAutoBest) "Connected ⚡ AUTO • ${profile.name}" else "Connected • ${profile.name}"
            updateNotification(
                notifTitle,
                "↓ 0.0 KB/s   ↑ 0.0 KB/s"
            )

            UsageAnalyticsManager.recordSessionConnected(this@SeyyedVpnService, profile)
            BackendApi.setActiveRadarContext(
                BackendApi.latestDetectedIspId,
                profile.serverKey,
                if (settings.warpMode != 0) "warp_chain" else "ipv4_direct",
                settings.radarOptIn
            )
            startTrafficStatsLoop(profile, settings.warpMode != 0, controller)
            if (vault.sessionToken.isNotBlank()) {
                val devId = vault.boundDeviceId.ifBlank { settings.deviceId }
                val optIn = settings.radarOptIn
                val isWarp = settings.warpMode != 0
                val isV6Host = profile.address.contains(':') || preResolvedIp?.contains(':') == true
                serviceScope.launch {
                    try {
                        val routeKey = when {
                            isWarp -> "warp_chain"
                            isV6Host -> "ipv6_direct"
                            else -> {
                                val cm = getSystemService(android.net.ConnectivityManager::class.java)
                                val (has4, has6) = if (cm != null) com.seyyedvpn.client.core.Ipv6ApnPreflight.checkHostIpSupport(cm, profile.address) else (true to false)
                                if (has6 && !has4) "ipv6_direct" else "ipv4_direct"
                            }
                        }
                        val ispId = BackendApi.latestDetectedIspId.ifBlank {
                            val cm = getSystemService(android.net.ConnectivityManager::class.java)
                            val physNet = cm?.let { c ->
                                @Suppress("DEPRECATION")
                                c.allNetworks.firstOrNull { n ->
                                    val nc = c.getNetworkCapabilities(n)
                                    nc != null && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                                }
                            }
                            if (physNet != null) com.seyyedvpn.client.core.InternetProviderLookup(this@SeyyedVpnService).mobileProvider(physNet)?.id.orEmpty() else ""
                        }
                        BackendApi.setActiveRadarContext(ispId, profile.serverKey, routeKey, optIn)
                        if (ispId.isNotBlank() && optIn) {
                            delay(350L)
                            val verifyMs = NetworkTester.measureWarmTunnelHttp204(10809, 4500)
                            BackendApi.reportRouteRadar(
                                vault.sessionToken,
                                devId,
                                ispId,
                                routeKey,
                                isOk = verifyMs > 0,
                                latencyMs = verifyMs.coerceAtLeast(0),
                                serverKey = profile.serverKey
                            )
                        }
                    } catch (_: Exception) {
                    }
                }
            }
            // Always run live tunnel health monitor while connected (for Red drop detection in Manual mode + Smart Auto-Best!)
            if (!userDisconnectedExplicitly) {
                ensureSmartWatchdogRunning()
            }
        } catch (ce: CancellationException) {
            stopCoreAndInterfaceOnly()
            throw ce
        } catch (e: Exception) {
            if (isStaleOrCancelled()) {
                stopCoreAndInterfaceOnly()
                return
            }
            val s = StorageManager(this).loadSettings()
            val isFa = s.language == "fa"
            if (requestedId=="checkout-rescue") rescueRunning=false
            val rawMsg = e.message ?: e.javaClass.simpleName
            val lowMsg = rawMsg.lowercase(java.util.Locale.US)
            val uiErr = when {
                rawMsg.startsWith("✕") -> rawMsg
                lowMsg.contains("establish() returned null") || lowMsg.contains("permission was not granted") -> {
                    if (isFa) "✕ اختلال با فیلترشکن دیگر (Always-On) یا عدم مجوز ساخت تونل VPN"
                    else "✕ Conflict with another Always-On VPN or missing VPN permission"
                }
                lowMsg.contains("address already in use") || lowMsg.contains("eaddrinuse") || lowMsg.contains("bind") -> {
                    if (isFa) "✕ تداخل پورت شبکه با هسته فیلترشکن دیگر؛ لطفاً اپ VPN دیگر را ببندید"
                    else "✕ Port conflict with another VPN core; close other VPN apps"
                }
                lowMsg.contains("binary") && lowMsg.contains("not found") -> {
                    if (isFa) "✕ فایل هسته اتصال روی این معماری پردازنده یافت نشد"
                    else "✕ Core binary missing for this CPU architecture"
                }
                lowMsg.contains("unreachable") || lowMsg.contains("در دسترس نیست") || lowMsg.contains("timeout") || lowMsg.contains("timed out") -> {
                    if (isFa) "✕ سرور در مهلت مقرر پاسخ نداد؛ سرور دیگری را انتخاب کنید"
                    else "✕ Server did not respond in time; try another server"
                }
                else -> {
                    if (isFa) "✕ خطا در راه‌اندازی هسته یا اتصال سرور" else "✕ Core Startup or Connection Failed"
                }
            }
            VpnStateBus.appendLog("[ERROR] Tunnel start failed: $rawMsg")
            stopCoreAndInterfaceOnly()
            currentCoroutineContext().ensureActive()
            if (recovering) {
                val hint = if (s.language == "fa") "در انتظار اتصال مجدد…" else "Waiting to reconnect…"
                VpnStateBus.update {
                    it.copy(state = TunnelState.CONNECTING, connectingHint = hint, downBps = 0L, upBps = 0L)
                }
                updateNotification("Seyyed", hint)
                SeyyedVpnWidgetProvider.refreshAll(this)
                return
            }
            VpnStateBus.update {
                it.copy(
                    state = TunnelState.ERROR,
                    downBps = 0L,
                    upBps = 0L,
                    connectingHint = "",
                    lastError = uiErr,
                    smartSwitchNotice = uiErr
                )
            }
            SeyyedVpnWidgetProvider.refreshAll(this@SeyyedVpnService)
            if (s.smartAutoBest && !userDisconnectedExplicitly) {
                ensureSmartWatchdogRunning()
            } else {
                stopForegroundCompat()
                stopSelf()
            }
        }
    }

    private fun startTrafficStatsLoop(profile: ServerProfile, warpActive: Boolean, controller: CoreController) {
        val serverName = profile.name
        statsJob?.cancel()
        statsJob = serviceScope.launch {
            var notifTick = 0
            while (isActive && controller.isRunning) {
                delay(1000L)
                var upDelta = 0L
                var downDelta = 0L

                try {
                    val raw = controller.queryAllOutboundTrafficStats().orEmpty()
                    // Format: tag,direction,value;tag,direction,value;
                    if (raw.isNotEmpty()) {
                        for (entry in raw.split(';')) {
                            if (entry.isBlank()) continue
                            val cols = entry.split(',')
                            if (cols.size == 3 && cols[0] == "proxy") {
                                val v = cols[2].toLongOrNull() ?: 0L
                                if (cols[1] == "uplink") upDelta += v
                                else if (cols[1] == "downlink") downDelta += v
                            }
                        }
                    }
                } catch (_: Exception) {
                }

                lastLiveBps = downDelta + upDelta
                if (downDelta + upDelta > 0L) {
                    lastTrafficActiveAtMs = System.currentTimeMillis()
                }
                UsageAnalyticsManager.recordTrafficTick(this@SeyyedVpnService, profile, upDelta, downDelta, warpActive)
                BackendApi.addPendingTrafficDelta(downDelta, upDelta, 1L)

                VpnStateBus.update { cur ->
                    val nextHistory = (cur.sparkline.drop(1) + downDelta)
                    cur.copy(
                        downBps = downDelta,
                        upBps = upDelta,
                        sessionBytes = cur.sessionBytes + downDelta + upDelta,
                        sparkline = nextHistory
                    )
                }

                notifTick++
                if (notifTick % 2 == 0) {
                    val snap = VpnStateBus.snapshot.value
                    val autoFlag = StorageManager(this@SeyyedVpnService).loadSettings().smartAutoBest
                    val hdr = if (autoFlag) "Connected ⚡ AUTO • $serverName" else "Connected • $serverName"
                    updateNotification(
                        hdr,
                        "↓ ${SubscriptionItem.formatBytes(downDelta)}/s   ↑ ${SubscriptionItem.formatBytes(upDelta)}/s   •   ${SubscriptionItem.formatBytes(snap.sessionBytes)}"
                    )
                }
                // Avoid spamming widget RemoteViews every 3s (causes launcher flicker);
                // widget updates on state changes, manual Refresh button, and 60s background quota sync.

                // Live Server Block / Device Revoke Heartbeat Check (Instant Disconnect within 5 seconds)
                if (notifTick % 5 == 0 && heartbeatBusy.compareAndSet(false, true)) {
                    serviceScope.launch {
                        try {
                            val storage = StorageManager(this@SeyyedVpnService)
                            val v = storage.loadVault()
                            val s = storage.loadSettings()
                            if (v.sessionToken.isNotBlank()) {
                                val devId = v.boundDeviceId.ifBlank { s.deviceId }
                                val hb = BackendApi.checkHeartbeat(v.sessionToken, devId)
                                if (hb.quotaExhausted) {
                                    val reason = if (s.language == "fa") {
                                        hb.reasonFa.ifBlank { "سرویس شما به پایان رسیده است؛ جهت تمدید سرویس اقدام کنید." }
                                    } else {
                                        hb.reasonEn.ifBlank { "Your service has ended. Please renew your package to reconnect." }
                                    }
                                    v.account?.let { acc ->
                                        if (acc.status.equals("active", ignoreCase = true)) {
                                            acc.status = "limited"
                                        }
                                        storage.saveVault(v)
                                    }
                                    VpnStateBus.appendLog("[QUOTA] Service ended; disconnecting tunnel without logging out: $reason")
                                    VpnStateBus.update { it.copy(quotaExhaustedReason = reason) }
                                    disconnectTunnel()
                                } else if (hb.shouldKick) {
                                    val reason = if (s.language == "fa") {
                                        hb.reasonFa.ifBlank { "حساب کاربری شما توسط مدیریت مسدود شد و اتصال قطع گردید." }
                                    } else {
                                        hb.reasonEn.ifBlank { "Your account was suspended by admin and VPN disconnected." }
                                    }
                                    v.sessionToken = ""
                                    v.boundDeviceId = ""
                                    v.account = null
                                    v.accountProfiles.clear()
                                    storage.saveVault(v)
                                    VpnStateBus.appendLog("[SECURITY] Live session revoked by server: $reason")
                                    VpnStateBus.update { it.copy(kickedReason = reason) }
                                    disconnectTunnel()
                                } else if (notifTick % 60 == 0) {
                                    // Background live quota sync every 30s while actively connected
                                    try {
                                        val res = BackendApi.syncSession(v.sessionToken, devId, forceFresh = false)
                                        v.account = res.account
                                        storage.saveVault(v)
                                        SeyyedVpnWidgetProvider.refreshLiveTelemetry(this@SeyyedVpnService)
                                    } catch (_: Exception) {
                                    }
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            heartbeatBusy.set(false)
                        }
                    }
                }
            }
        }
    }

    @Synchronized
    private fun ensureSmartWatchdogRunning() {
        if (smartWatchdogJob?.isActive == true) return
        smartWatchdogJob = serviceScope.launch {
            var healthTicks = 0
            var failures = 0
            var consecutiveProbeFails = 0
            while (isActive && !userDisconnectedExplicitly) {
                val waitMs = if (failures == 0) 10000L else minOf(30000L, 1000L shl minOf(failures, 5))
                val changed = withTimeoutOrNull(waitMs) { networkEvents.receive() } != null
                if (changed) {
                    delay(450)
                    networkEvents.tryReceive()
                }
                if (!isActive || userDisconnectedExplicitly) break
                if (smartBusy.get() || tunnelLaunchJob?.isActive == true) continue
                val st = StorageManager(this@SeyyedVpnService)
                val s = st.loadSettings()
                val snap = VpnStateBus.snapshot.value
                if (snap.state == TunnelState.CONNECTING && failures == 0) continue
                if (snap.state == TunnelState.DISCONNECTED && !s.smartAutoBest) break
                if (!hasUplink()) {
                    // Keep the existing TUN while offline. No retries are consumed.
                    continue
                }
                val ctrl = coreController
                if (snap.state != TunnelState.CONNECTED && failures == 0) {
                    if (s.smartAutoBest) performSmartFailoverInService(snap.activeServerId)
                    continue
                }
                val id = snap.activeServerId
                val v = st.loadVault()
                val activeProf = (v.accountProfiles + v.externalProfiles).firstOrNull { it.id == id }
                val activeProto = activeProf?.protocol?.lowercase().orEmpty()
                val isNativeSelfHealingBridge = activeProto in setOf("aether", "ssh", "sudoku")
                val bridgeAlive = !isNativeSelfHealingBridge || (sudokuProcess?.isAlive == true)

                val running = runCatching { ctrl?.isRunning == true }.getOrDefault(false) && bridgeAlive

                // In Manual Mode, never tear down a running self-healing bridge (Aether/SSH/Sudoku) on idle 204 timeouts!
                if (running && !s.smartAutoBest && isNativeSelfHealingBridge) {
                    consecutiveProbeFails = 0
                    continue
                }

                val recent = System.currentTimeMillis() - lastTrafficActiveAtMs <= 8000L
                val probeDead = running && (!recent || changed) && measureActiveDelayMs() <= 0L
                if (probeDead) {
                    consecutiveProbeFails++
                } else if (running) {
                    consecutiveProbeFails = 0
                }

                val requiredFails = if (changed) 2 else 3
                if (!running || consecutiveProbeFails >= requiredFails) {
                    if (running) {
                        delay(1200)
                        if (!hasUplink() || System.currentTimeMillis() - lastTrafficActiveAtMs < 1500L ||
                            measureActiveDelayMs() > 0L) {
                            consecutiveProbeFails = 0
                            continue
                        }
                    }
                    if (!isActive || userDisconnectedExplicitly || ctrl !== coreController) continue
                    if (id.isBlank()) continue
                    consecutiveProbeFails = 0
                    val isVless = activeProto == "vless"
                    val primary = XrayConfigBuilder.resolveAntiDpiProfile(s)
                    val modes = if (!isVless) {
                        listOf("none")
                    } else when (primary) {
                        "oob" -> listOf("oob", "fragA", "none")
                        "fragA" -> listOf("fragA", "oob", "none")
                        else -> listOf("none", "oob", "fragA")
                    }
                    tunnelMutex.withLock {
                        currentCoroutineContext().ensureActive()
                        if (userDisconnectedExplicitly || coreController !== ctrl || !hasUplink()) return@withLock
                        if (VpnService.prepare(this@SeyyedVpnService) != null) {
                            disconnectTunnel()
                            return@withLock
                        }
                        VpnStateBus.appendLog("[HEALTH] Restoring tunnel, attempt ${failures + 1}")
                        val previous = XrayConfigBuilder.overrideAntiDpiProfile
                        XrayConfigBuilder.overrideAntiDpiProfile = modes[failures % modes.size]
                        try {
                            startTunnelInternal(if (rescueRunning) "checkout-rescue" else id, recovering = true)
                        } finally {
                            XrayConfigBuilder.overrideAntiDpiProfile = previous
                        }
                        if (VpnStateBus.snapshot.value.state == TunnelState.CONNECTED) {
                            failures = 0
                            VpnStateBus.appendLog("[HEALTH] Tunnel verified")
                        } else {
                            failures++
                        }
                    }
                    if (failures > 0 && s.smartAutoBest && hasUplink() && isActive && !userDisconnectedExplicitly) {
                        performSmartFailoverInService(id)
                        if (VpnStateBus.snapshot.value.state == TunnelState.CONNECTED) failures = 0
                    }
                    continue
                }

                // Case C: Periodic Background "Better Speed / Better Ping" Optimizer (~every 80s when Smart Auto-Best is ON)
                healthTicks++
                if (s.smartAutoBest &&
                    healthTicks % 10 == 0 &&
                    lastLiveBps < 1_200_000L &&
                    (System.currentTimeMillis() - lastSmartSwitchAtMs) >= 48_000L
                ) {
                    checkAndUpgradeBetterLinkInService()
                }
            }
        }
    }

    private suspend fun performSmartFailoverInService(failedServerId: String?) {
        if (!smartBusy.compareAndSet(false, true)) return
        try {
            val storage = StorageManager(this)
            val s = storage.loadSettings()
            if (!s.smartAutoBest || userDisconnectedExplicitly) return

            val v = storage.loadVault()
            val profiles = (v.accountProfiles + v.externalProfiles).toMutableList()
            if (profiles.isEmpty()) return
            CountryDetector.applyCleanCountryNames(profiles, s.language)

            val isFa = s.language == "fa"
            val failedName = profiles.firstOrNull { it.id == failedServerId }?.name.orEmpty()
            VpnStateBus.appendLog("[AUTO-BEST] Link '$failedName' dropped; auto-switching to best working link...")
            VpnStateBus.update {
                it.copy(
                    smartSwitchNotice = if (isFa) {
                        "⚡ لینک فعلی قطع شد؛ در حال اتصال خودکار به بهترین لینک جایگزین..."
                    } else {
                        "⚡ Link dropped; auto-switching to best available link..."
                    }
                )
            }

            val replacement = NetworkTester.findBestSmartServer(
                allProfiles = profiles,
                excludeServerId = failedServerId,
                silentBackground = true,
                onProgressText = null,
                isFa = isFa
            )

            if (userDisconnectedExplicitly || !StorageManager(this).loadSettings().smartAutoBest) return

            if (replacement != null) {
                s.selectedServerId = replacement.id
                storage.saveSettings(s)
                VpnStateBus.appendLog("[AUTO-BEST] Auto-failover -> '${replacement.name}' (${replacement.latencyMs}ms • ↓${String.format(java.util.Locale.US, "%.1f", replacement.downMBps)} MB/s)")
                tunnelMutex.withLock {
                    startTunnelInternal(replacement.id)
                }
                VpnStateBus.update {
                    it.copy(
                        smartSwitchNotice = if (isFa) {
                            "✓ اتصال خودکار جایگزین برقرار شد: ${replacement.name}"
                        } else {
                            "✓ Auto-switched to ${replacement.name}"
                        }
                    )
                }
            }
        } catch (_: Exception) {
        } finally {
            smartBusy.set(false)
        }
    }

    private suspend fun checkAndUpgradeBetterLinkInService() {
        if (!smartBusy.compareAndSet(false, true)) return
        try {
            val storage = StorageManager(this)
            val s = storage.loadSettings()
            if (!s.smartAutoBest || userDisconnectedExplicitly) return

            val snap = VpnStateBus.snapshot.value
            if (snap.state != TunnelState.CONNECTED || snap.activeServerId.isBlank()) return

            val v = storage.loadVault()
            val profiles = (v.accountProfiles + v.externalProfiles).toMutableList()
            if (profiles.size <= 1) return
            CountryDetector.applyCleanCountryNames(profiles, s.language)

            val current = profiles.firstOrNull { it.id == snap.activeServerId } ?: return
            val pingMap = NetworkTester.probeBatchPingSilent(profiles)

            val challenger = profiles
                .filter { it.id != current.id && (pingMap[it.id] ?: 0) > 0 }
                .minByOrNull { pingMap[it.id] ?: Int.MAX_VALUE }
                ?: return

            if (VpnStateBus.snapshot.value.state != TunnelState.CONNECTED || userDisconnectedExplicitly) return

            val (curRtt, curDl) = NetworkTester.probeQuickBurstSpeedAndPing(
                profile = current,
                useActiveHttpProxy = true,
                maxBurstMs = 1050L,
                maxBytes = 524288
            )
            val (chalRtt, chalDl) = NetworkTester.probeQuickBurstSpeedAndPing(
                profile = challenger,
                useActiveHttpProxy = false,
                maxBurstMs = 1050L,
                maxBytes = 524288
            )

            if (chalRtt <= 0 || chalDl <= 0.01) return

            val curScore = NetworkTester.calculateSmartScore(curRtt, current.jitterMs, curDl, current.upMBps)
            val chalScore = NetworkTester.calculateSmartScore(chalRtt, challenger.jitterMs, chalDl, challenger.upMBps)

            val currentDegraded = curRtt <= 0 || curRtt > 950 || curDl < 0.16
            val meaningfullyBetter = (currentDegraded && chalScore > curScore + 16.0) ||
                (chalScore >= curScore * 1.28 + 14.0)

            if (meaningfullyBetter && !userDisconnectedExplicitly && StorageManager(this).loadSettings().smartAutoBest) {
                val isFa = s.language == "fa"
                val dlFmt = String.format(java.util.Locale.US, "%.1f", chalDl)
                s.selectedServerId = challenger.id
                storage.saveSettings(s)
                VpnStateBus.appendLog("[AUTO-BEST] Upgrading from '${current.name}' (score ${curScore.toInt()}, ↓${String.format(java.util.Locale.US, "%.1f", curDl)} MB/s, ${curRtt}ms) -> '${challenger.name}' (score ${chalScore.toInt()}, ↓$dlFmt MB/s, ${chalRtt}ms)")
                tunnelMutex.withLock {
                    startTunnelInternal(challenger.id)
                }
                VpnStateBus.update {
                    it.copy(
                        smartSwitchNotice = if (isFa) {
                            "🚀 سوییچ هوشمند به لینک سریع‌تر: ${challenger.name} (↓$dlFmt MB/s • ${chalRtt}ms)"
                        } else {
                            "🚀 Auto-switched to faster link: ${challenger.name} (↓$dlFmt MB/s • ${chalRtt}ms)"
                        }
                    )
                }
            }
        } catch (_: Exception) {
        } finally {
            smartBusy.set(false)
        }
    }

    private fun disconnectTunnel() {
        userDisconnectedExplicitly = true
        smartWatchdogJob?.cancel()
        smartWatchdogJob = null
        VpnStateBus.appendLog("[WINDRAY] Disconnecting...")
        stopCoreAndInterfaceOnly()
        serviceScope.launch {
            try {
                val st = StorageManager(this@SeyyedVpnService)
                val v = st.loadVault()
                val s = st.loadSettings()
                BackendApi.clearActiveRadarLink(v.sessionToken, v.boundDeviceId.ifBlank { s.deviceId })
            } catch (_: Exception) {
            }
        }
        VpnStateBus.update {
            it.copy(
                state = TunnelState.DISCONNECTED,
                connectingHint = "",
                lastError = "",
                downBps = 0L,
                upBps = 0L
            )
        }
        SeyyedVpnWidgetProvider.refreshAll(this)
        stopForegroundCompat()
        stopSelf()
    }

    @Volatile
    private var sudokuProcess: Process? = null

    private fun stopCoreAndInterfaceOnly() {
        statsJob?.cancel()
        statsJob = null
        try { UsageAnalyticsManager.flushNow(this) } catch (_: Exception) {}

        val su = sudokuProcess
        sudokuProcess = null
        com.seyyedvpn.client.core.AetherBridgeHelper.stopAetherSession(this, su)

        val ctrl = coreController
        coreController = null
        if (activeController === ctrl) activeController = null

        try {
            if (ctrl != null && ctrl.isRunning) {
                ctrl.stopLoop()
            }
        } catch (_: Exception) {
        }

        try {
            Thread.sleep(90)
        } catch (_: InterruptedException) {
        }

        try {
            vpnInterface?.close()
        } catch (_: Exception) {
        }
        vpnInterface = null
    }

    override fun onRevoke() {
        disconnectTunnel()
        super.onRevoke()
    }

    override fun onDestroy() {
        rescueRunning=false
        rescueLinks=emptyList()
        userDisconnectedExplicitly = true
        serviceScope.cancel()
        runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        stopCoreAndInterfaceOnly()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } catch (_: Exception) {
                startForeground(NOTIF_ID, notification)
            }
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "WindRay VPN Status",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows live WindRay VPN connection status and speed"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(title: String, text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(title, text))
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, SeyyedVpnService::class.java).apply {
            action = ACTION_DISCONNECT
        }
        val stopPi = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val disconnectAction = Notification.Action.Builder(
            null,
            "Disconnect",
            stopPi
        ).build()

        return builder
            .setSmallIcon(R.drawable.ic_seyyed_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(disconnectAction)
            .build()
    }
}
