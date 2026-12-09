package com.seyyedvpn.client.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Base64
import com.seyyedvpn.client.MainActivity
import com.seyyedvpn.client.R
import com.seyyedvpn.client.core.BackendApi
import com.seyyedvpn.client.core.ResilientDnsHttps
import com.seyyedvpn.client.core.StorageManager
import com.seyyedvpn.client.core.WarpManager
import com.seyyedvpn.client.core.XrayConfigBuilder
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
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

class SeyyedVpnService : VpnService() {

    companion object {
        const val ACTION_CONNECT = "com.seyyedvpn.client.ACTION_CONNECT"
        const val ACTION_DISCONNECT = "com.seyyedvpn.client.ACTION_DISCONNECT"
        const val EXTRA_SERVER_ID = "server_id"

        private const val CHANNEL_ID = "windray_vpn_channel"
        private const val NOTIF_ID = 1001

        private val coreEnvInitialized = AtomicBoolean(false)

        @Volatile
        private var activeController: CoreController? = null

        @Volatile
        private var didForceRefreshWarpKeySession = false

        fun ensureCoreInitialized(context: Context) {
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
                val warm = com.seyyedvpn.client.core.NetworkTester.measureWarmTunnelHttp204(10809, 5500)
                if (warm > 0) warm.toLong() else ctrl.measureDelay("https://www.gstatic.com/generate_204")
            } catch (_: Exception) {
                -1L
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tunnelMutex = Mutex()
    private var tunnelLaunchJob: Job? = null
    private var vpnInterface: ParcelFileDescriptor? = null
    private var coreController: CoreController? = null
    private var statsJob: Job? = null
    private val heartbeatBusy = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        ensureCoreInitialized(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_CONNECT
        if (action == ACTION_DISCONNECT) {
            tunnelLaunchJob?.cancel()
            tunnelLaunchJob = null
            serviceScope.launch {
                tunnelMutex.withLock {
                    disconnectTunnel()
                }
            }
            return START_NOT_STICKY
        }

        val requestedId = intent?.getStringExtra(EXTRA_SERVER_ID).orEmpty()
        startForegroundCompat(buildNotification("SeyyedVPN • Connecting...", "Establishing encrypted tunnel"))

        tunnelLaunchJob?.cancel()
        tunnelLaunchJob = serviceScope.launch {
            tunnelMutex.withLock {
                startTunnelInternal(requestedId)
            }
        }
        return START_STICKY
    }

    private suspend fun startTunnelInternal(requestedId: String) {
        try {
            // Stop existing tunnel cleanly if hot-switching servers or toggling WARP
            stopCoreAndInterfaceOnly()

            val storage = StorageManager(this)
            val settings = storage.loadSettings()
            val vault = storage.loadVault()
            val profiles = (vault.accountProfiles + vault.externalProfiles)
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
            VpnStateBus.appendLog("[WINDRAY] Connecting to '${profile.name}' (${profile.protocol.uppercase()})...")

            // Pre-resolve server hostname BEFORE establishing VpnService TUN so carrier DNS / Circular Xray DNS
            // NEVER deadlocks or returns a poisoned ISP/Shecan/Electro IP!
            val preResolvedIp = ResilientDnsHttps.resolveServerBootstrapIp(profile.address)

            fun establishTunFd(): ParcelFileDescriptor {
                val b = Builder()
                    .setSession("SeyyedVPN")
                    .setMtu(settings.mtu.coerceIn(1280, 9000))
                    .addAddress("10.10.14.1", 30)
                    .addRoute("0.0.0.0", 0)
                    // Capture IPv6 as well so mobile carrier native IPv6 (MCI/Irancell 5G) never leaks real geolocation outside VPN
                    .addAddress("fd00::1", 126)
                    .addRoute("::", 0)
                    .addDnsServer("1.1.1.1")
                    .addDnsServer("8.8.8.8")
                try {
                    // Exclude SeyyedVPN itself so Xray's outbound sockets use physical Wi-Fi/Cellular directly
                    b.addDisallowedApplication(packageName)
                } catch (e: Exception) {
                    VpnStateBus.appendLog("[WARN] Disallow self package failed: ${e.message}")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    b.setMetered(false)
                }
                return b.establish()
                    ?: throw IllegalStateException("Android VpnService permission was not granted or establish() returned null")
            }

            fun startCoreInstance(cfgJson: String): Pair<ParcelFileDescriptor, CoreController> {
                stopCoreAndInterfaceOnly()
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

            if (settings.warpMode == 0) {
                val directCfg = XrayConfigBuilder.buildConfig(
                    profile = profile,
                    settings = settings,
                    includeTun = true,
                    warpAccount = null,
                    preResolvedServerIp = preResolvedIp
                )
                val pair = startCoreInstance(directCfg)
                pfd = pair.first
                controller = pair.second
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

                        val probeMs = if (idx == 0) 3100 else 2500
                        if (WarpManager.probeWarpTunnel(10809, probeMs)) {
                            WarpManager.rememberWorkingEndpoint(profile, epHost, epPort)
                            VpnStateBus.appendLog("[WARP] Cloudflare WARP chain verified ($mName • ${warpAcc.addressV4} via $epHost:$epPort)")
                            warpVerified = true
                            break
                        }
                        VpnStateBus.appendLog("[WARN] WARP handshake timed out on $epHost:$epPort via '${profile.name}'.")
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

            val now = System.currentTimeMillis()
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
                    lastError = ""
                )
            }
            VpnStateBus.appendLog("[WINDRAY] Connected to '${profile.name}' (TUN fd=${pfd.fd})")

            updateNotification(
                "Connected • ${profile.name}",
                "↓ 0.0 KB/s   ↑ 0.0 KB/s"
            )

            startTrafficStatsLoop(profile.name, controller)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            VpnStateBus.appendLog("[ERROR] Tunnel start failed: $msg")
            stopCoreAndInterfaceOnly()
            VpnStateBus.update {
                it.copy(
                    state = TunnelState.DISCONNECTED,
                    downBps = 0L,
                    upBps = 0L,
                    lastError = msg
                )
            }
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun startTrafficStatsLoop(serverName: String, controller: CoreController) {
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
                    updateNotification(
                        "Connected • $serverName",
                        "↓ ${SubscriptionItem.formatBytes(downDelta)}/s   ↑ ${SubscriptionItem.formatBytes(upDelta)}/s   •   ${SubscriptionItem.formatBytes(snap.sessionBytes)}"
                    )
                }

                // Live Server Block / Device Revoke Heartbeat Check (Instant Disconnect within 5 seconds)
                if (notifTick % 5 == 0 && heartbeatBusy.compareAndSet(false, true)) {
                    serviceScope.launch {
                        try {
                            val storage = StorageManager(this@SeyyedVpnService)
                            val v = storage.loadVault()
                            val s = storage.loadSettings()
                            if (v.sessionToken.isNotBlank()) {
                                val hb = BackendApi.checkHeartbeat(v.sessionToken, s.deviceId)
                                if (hb.shouldKick) {
                                    val reason = if (s.language == "fa") {
                                        hb.reasonFa.ifBlank { "حساب کاربری شما توسط مدیریت مسدود شد و اتصال قطع گردید." }
                                    } else {
                                        hb.reasonEn.ifBlank { "Your account was suspended by admin and VPN disconnected." }
                                    }
                                    v.sessionToken = ""
                                    v.account = null
                                    v.accountProfiles.clear()
                                    storage.saveVault(v)
                                    VpnStateBus.appendLog("[SECURITY] Live session revoked by server: $reason")
                                    VpnStateBus.update { it.copy(kickedReason = reason) }
                                    disconnectTunnel()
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

    private fun disconnectTunnel() {
        VpnStateBus.appendLog("[WINDRAY] Disconnecting...")
        stopCoreAndInterfaceOnly()
        VpnStateBus.update {
            it.copy(
                state = TunnelState.DISCONNECTED,
                downBps = 0L,
                upBps = 0L
            )
        }
        stopForegroundCompat()
        stopSelf()
    }

    private fun stopCoreAndInterfaceOnly() {
        statsJob?.cancel()
        statsJob = null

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
        stopCoreAndInterfaceOnly()
        serviceScope.cancel()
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
