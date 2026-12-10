package com.seyyedvpn.client.model

import java.util.UUID

data class AccountQuota(
    val appUsername: String = "",
    val pgUsername: String = "",
    val status: String = "active",
    val usedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val expireUnix: Long = 0L,
    val maxDevices: Int = 3
)

data class AnnouncementItem(
    val id: Int,
    val titleFa: String,
    val titleEn: String,
    val bodyFa: String,
    val bodyEn: String
)

data class UpdateCheckInfo(
    val hasUpdate: Boolean = false,
    val isForce: Boolean = false,
    val versionName: String = "",
    val versionCode: Int = 0,
    val downloadUrl: String = "",
    val changelogFa: String = "",
    val changelogEn: String = "",
    val announcements: List<AnnouncementItem> = emptyList()
)

data class ServerProfile(
    var id: String = UUID.randomUUID().toString().replace("-", ""),
    var name: String = "Server",
    var countryCode: String = "GL",
    var protocol: String = "vless",
    var address: String = "",
    var port: Int = 443,
    var uuidOrPassword: String = "",
    var method: String = "auto",
    var alterId: Int = 0,
    var flow: String = "",
    var network: String = "tcp",
    var headerType: String = "none",
    var hostHeader: String = "",
    var path: String = "",
    var serviceName: String = "",
    var security: String = "none",
    var sni: String = "",
    var fingerprint: String = "chrome",
    var alpn: String = "",
    var allowInsecure: Boolean = false,
    var realityPublicKey: String = "",
    var realityShortId: String = "",
    var realityPqv: String = "",
    var spiderX: String = "",
    var xhttpMode: String = "",
    var rawUri: String = "",
    var subscriptionId: String = "",
    var groupName: String = "SeyyedVPN",
    var customNameFa: String = "",
    var customNameEn: String = "",
    var adminCountryCode: String = "",
    var isFavorite: Boolean = false,
    var latencyMs: Int = -1,
    var jitterMs: Int = -1,
    var downMBps: Double = 0.0,
    var upMBps: Double = 0.0,
    var isSpeedTesting: Boolean = false
) {
    val jitterText: String
        get() = if (jitterMs >= 0) "$jitterMs ms" else "—"

    val hasSpeedBadge: Boolean
        get() = downMBps > 0.0 || upMBps > 0.0

    val speedBadgeText: String
        get() = if (hasSpeedBadge) String.format(java.util.Locale.US, "↓%.1f ↑%.1f MB/s", downMBps, upMBps) else ""

    val speedBtnText: String
        get() = if (isSpeedTesting) "⏳" else "⏱"

    val pingDisplayLine: String
        get() {
            if (isSpeedTesting) {
                return String.format(java.util.Locale.US, "Testing... ↓%.1f ↑%.1f", downMBps, upMBps)
            }
            if (hasSpeedBadge && latencyMs > 0) {
                return String.format(java.util.Locale.US, "%d ms • ↓%.1f ↑%.1f MB/s", latencyMs, downMBps, upMBps)
            }
            val pingPart = when {
                latencyMs == -2 -> "Ping: ..."
                latencyMs == -1 -> "$protocolBadge • Ready"
                latencyMs == 0 -> "Ping: Timeout"
                else -> "Ping: $latencyMs ms"
            }
            return if (hasSpeedBadge) {
                String.format(java.util.Locale.US, "↓%.1f ↑%.1f MB/s", downMBps, upMBps)
            } else pingPart
        }

    val protocolBadge: String
        get() = when (protocol.uppercase()) {
            "SHADOWSOCKS" -> "SS"
            else -> protocol.uppercase()
        }

    val transportSummary: String
        get() {
            val net = when (network.lowercase()) {
                "tcp-http" -> "TCP"
                else -> network.uppercase()
            }
            val sec = when (security.lowercase()) {
                "reality" -> "Reality"
                "tls" -> "TLS"
                else -> "Direct"
            }
            return "🔒 $groupName • $net/$sec"
        }

    val latencyText: String
        get() = when {
            latencyMs == -2 -> "..."
            latencyMs == -1 -> "—"
            latencyMs == 0 -> "Timeout"
            else -> "$latencyMs ms"
        }
}

data class SubscriptionItem(
    var id: String = UUID.randomUUID().toString().replace("-", ""),
    var name: String = "External Sub",
    var url: String = "",
    var lastUpdatedMs: Long = 0L,
    var serverCount: Int = 0,
    var uploadBytes: Long = 0L,
    var downloadBytes: Long = 0L,
    var totalBytes: Long = 0L,
    var expireUnix: Long = 0L
) {
    val usagePercent: Int
        get() {
            if (totalBytes <= 0L) return 0
            val pct = (((uploadBytes + downloadBytes).toDouble() / totalBytes.toDouble()) * 100.0).toInt()
            return pct.coerceIn(0, 100)
        }

    val usageText: String
        get() {
            val used = uploadBytes + downloadBytes
            return when {
                totalBytes > 0L -> "${formatBytes(used)} / ${formatBytes(totalBytes)}"
                used > 0L -> "${formatBytes(used)}"
                else -> "$serverCount servers"
            }
        }

    val expiryText: String
        get() {
            if (expireUnix <= 0L) return "No Expiry"
            val diffMs = (expireUnix * 1000L) - System.currentTimeMillis()
            if (diffMs < 0) return "Expired"
            val days = (diffMs / (1000L * 3600L * 24L)).toInt() + 1
            return "$days days left"
        }

    companion object {
        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format("%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format("%.1f MB", mb)
            val gb = mb / 1024.0
            if (gb < 1024.0) return String.format("%.2f GB", gb)
            val tb = gb / 1024.0
            return String.format("%.2f TB", tb)
        }
    }
}

data class WarpAccount(
    val privateKey: String = "",
    val publicKey: String = "",
    val deviceId: String = "",
    val addressV4: String = "172.16.0.2",
    val addressV6: String = "",
    val peerPublicKey: String = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=",
    val endpointHost: String = "188.114.98.224",
    val endpointPort: Int = 500,
    val reserved: List<Int> = listOf(0, 0, 0),
    val warpActivated: Boolean = false
) {
    val isValid: Boolean
        get() = warpActivated &&
            privateKey.isNotBlank() &&
            peerPublicKey.isNotBlank() &&
            addressV4.isNotBlank() &&
            !endpointHost.startsWith("162.159.192.")
}

data class AppSettings(
    var language: String = "fa", // "fa" or "en"
    var isLightTheme: Boolean = false,
    var tutorialDone: Boolean = false,
    var spotlightTourDone: Boolean = false,
    var deviceId: String = UUID.randomUUID().toString().replace("-", ""),
    var dismissedAnnId: Int = 0,
    var bypassLan: Boolean = true,
    var bypassIran: Boolean = true,
    var remoteDns: String = "8.8.8.8",
    var mtu: Int = 1400,
    var selectedServerId: String = "",
    var smartAutoBest: Boolean = false,
    var warpMode: Int = 0, // 0 = Off, 1 = Smart WARP, 2 = Full WARP
    var customWarpDomains: String = ""
)
