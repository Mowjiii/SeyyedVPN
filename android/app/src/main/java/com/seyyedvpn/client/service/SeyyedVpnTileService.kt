package com.seyyedvpn.client.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.seyyedvpn.client.MainActivity
import com.seyyedvpn.client.R
import com.seyyedvpn.client.core.CountryDetector
import com.seyyedvpn.client.core.StorageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@RequiresApi(Build.VERSION_CODES.N)
class SeyyedVpnTileService : TileService() {

    companion object {
        fun requestTileSync(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, SeyyedVpnTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }

    private var tileScope: CoroutineScope? = null
    private var collectJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        syncTileWithSnapshot(VpnStateBus.snapshot.value)
        collectJob?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        tileScope = scope
        collectJob = scope.launch {
            VpnStateBus.snapshot.collectLatest { snap ->
                syncTileWithSnapshot(snap)
            }
        }
    }

    override fun onStopListening() {
        collectJob?.cancel()
        collectJob = null
        tileScope?.cancel()
        tileScope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val runAction = Runnable { handleTileToggle() }
        if (isLocked) {
            unlockAndRun(runAction)
        } else {
            runAction.run()
        }
    }

    private fun handleTileToggle() {
        val snap = VpnStateBus.snapshot.value
        if (snap.state == TunnelState.CONNECTED || snap.state == TunnelState.CONNECTING) {
            try {
                val stopIntent = Intent(this, SeyyedVpnService::class.java).apply {
                    action = SeyyedVpnService.ACTION_DISCONNECT
                }
                startService(stopIntent)
            } catch (_: Exception) {
            }
            return
        }

        val storage = StorageManager(this)
        val settings = storage.loadSettings()
        val vault = storage.loadVault()
        val profiles = vault.accountProfiles + vault.externalProfiles
        val vpnPermReady = try { VpnService.prepare(this) == null } catch (_: Exception) { false }

        if (vpnPermReady && vault.sessionToken.isNotBlank() && profiles.isNotEmpty()) {
            val targetId = if (settings.smartAutoBest) {
                SeyyedVpnService.SERVER_ID_SMART_AUTO
            } else {
                settings.selectedServerId.ifBlank { profiles.first().id }
            }
            val startIntent = Intent(this, SeyyedVpnService::class.java).apply {
                action = SeyyedVpnService.ACTION_CONNECT
                putExtra(SeyyedVpnService.EXTRA_SERVER_ID, targetId)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(startIntent)
                } else {
                    startService(startIntent)
                }
                return
            } catch (_: Exception) {
                // Fall back cleanly to opening MainActivity
            }
        }

        openMainAppFromTile()
    }

    private fun openMainAppFromTile() {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val pi = PendingIntent.getActivity(
                    this,
                    4010,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launchIntent)
            }
        } catch (_: Exception) {
            try {
                startActivity(launchIntent)
            } catch (_: Exception) {
            }
        }
    }

    private fun syncTileWithSnapshot(snap: VpnUiSnapshot) {
        val tile = qsTile ?: return
        val storage = StorageManager(this)
        val settings = storage.loadSettings()
        val isFa = settings.language == "fa"

        tile.icon = Icon.createWithResource(this, R.drawable.ic_seyyed_notif)
        tile.label = "Seyyed"

        when (snap.state) {
            TunnelState.CONNECTED -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = snap.activeServerName.ifBlank {
                        if (isFa) "متصل" else "Connected"
                    }
                }
            }
            TunnelState.CONNECTING -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = if (isFa) "در حال اتصال..." else "Connecting..."
                }
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val vault = storage.loadVault()
                    val all = (vault.accountProfiles + vault.externalProfiles).toMutableList()
                    CountryDetector.applyCleanCountryNames(all, settings.language)
                    val selName = all.firstOrNull { it.id == settings.selectedServerId }?.name
                        ?: all.firstOrNull()?.name
                    tile.subtitle = if (!selName.isNullOrBlank()) {
                        selName
                    } else {
                        if (isFa) "آماده اتصال" else "Tap to Connect"
                    }
                }
            }
        }

        try {
            tile.updateTile()
        } catch (_: Exception) {
        }
    }
}
