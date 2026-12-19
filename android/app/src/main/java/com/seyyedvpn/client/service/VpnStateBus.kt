package com.seyyedvpn.client.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class TunnelState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

data class VpnUiSnapshot(
    val state: TunnelState = TunnelState.DISCONNECTED,
    val activeServerId: String = "",
    val activeServerName: String = "",
    val connectedSinceMs: Long = 0L,
    val downBps: Long = 0L,
    val upBps: Long = 0L,
    val sessionBytes: Long = 0L,
    val sparkline: List<Long> = List(36) { 0L },
    val lastError: String = "",
    val kickedReason: String = "",
    val quotaExhaustedReason: String = "",
    val warpFallbackNotice: String = "",
    val smartSwitchNotice: String = "",
    val connectingHint: String = ""
)

object VpnStateBus {
    private val _snapshot = MutableStateFlow(VpnUiSnapshot())
    val snapshot: StateFlow<VpnUiSnapshot> = _snapshot.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val endpointRegex = Regex("""\b(?:(?:25[0-5]|2[0-4]\d|[01]?\d\d?)\.){3}(?:25[0-5]|2[0-4]\d|[01]?\d\d?)(?::\d+)?\b|[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}:\d+""")

    fun update(transform: (VpnUiSnapshot) -> VpnUiSnapshot) {
        _snapshot.value = transform(_snapshot.value)
    }

    fun appendLog(msg: String) {
        if (msg.isBlank()) return
        val sanitized = endpointRegex.replace(msg.trim()) { m ->
            if (m.value.startsWith("127.0.0.1") || m.value.startsWith("10.10.")) m.value else "[LOCKED-NODE]"
        }
        val line = "${timeFmt.format(Date())}  $sanitized"
        _logs.value = (_logs.value + line).takeLast(220)
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }
}
