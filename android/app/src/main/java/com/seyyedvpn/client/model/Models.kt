package com.seyyedvpn.client.model

import java.util.Locale
import java.util.UUID

object UiDigitLocalizer {
    @Volatile
    var isPersianUi: Boolean = true

    fun digits(input: String?): String {
        if (input.isNullOrEmpty() || !isPersianUi) return input ?: ""
        val chars = input.toCharArray()
        for (i in chars.indices) {
            val c = chars[i]
            when {
                c in '0'..'9' -> chars[i] = ('۰'.code + (c.code - '0'.code)).toChar()
                c == '%' -> chars[i] = '٪'
            }
        }
        return String(chars)
    }

    fun smartTitleDigits(input: String?): String {
        if (input.isNullOrEmpty() || !isPersianUi) return input ?: ""
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            if (input[i] in '0'..'9') {
                val attachedStart = i > 0 && isAsciiLetter(input[i - 1])
                var j = i
                while (j < input.length && (input[j] in '0'..'9' || input[j] == '.')) j++
                val attachedEnd = j < input.length && isAsciiLetter(input[j])
                for (k in i until j) {
                    val c = input[k]
                    if (!attachedStart && !attachedEnd && c in '0'..'9') {
                        sb.append(('۰'.code + (c.code - '0'.code)).toChar())
                    } else {
                        sb.append(c)
                    }
                }
                i = j
            } else {
                sb.append(input[i])
                i++
            }
        }
        return sb.toString()
    }

    fun toAsciiDigits(input: String?): String {
        if (input.isNullOrEmpty()) return ""
        val chars = input.toCharArray()
        for (i in chars.indices) {
            val c = chars[i]
            when {
                c in '۰'..'۹' -> chars[i] = ('0'.code + (c.code - '۰'.code)).toChar()
                c in '٠'..'٩' -> chars[i] = ('0'.code + (c.code - '٠'.code)).toChar()
                c == '٫' || c == '،' -> chars[i] = '.'
            }
        }
        return String(chars)
    }

    private fun isAsciiLetter(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z'
}

data class AccountQuota(
    val appUsername: String = "",
    val pgUsername: String = "",
    var status: String = "active",
    var usedBytes: Long = 0L,
    var totalBytes: Long = 0L,
    val expireUnix: Long = 0L,
    val maxDevices: Int = 3,
    val isSubUser: Boolean = false,
    val canManageSubUsers: Boolean = true,
    var maxSubUsers: Int = 3,
    var activeSubUsersCount: Int = 0,
    var allocatedToSubsBytes: Long = 0L,
    var deletedSubsUsedBytes: Long = 0L,
    val rawPlanTotalBytes: Long = 0L,
    val rawPlanUsedBytes: Long = 0L,
    val adblockEnabled: Boolean = false,
    val familySafeEnabled: Boolean = false,
    val subUrl: String = ""
)

data class SubUserActiveDevice(
    val deviceCode: String = "",
    val deviceModel: String = "",
    val platform: String = "",
    val osVersion: String = "",
    val appVersion: String = "",
    val isOnlineNow: Boolean = false
)

data class SubUserItem(
    val id: Int = 0,
    val username: String = "",
    val note: String = "",
    val quotaBytes: Long = 0L,
    val usedBytes: Long = 0L,
    val androidBytes: Long = 0L,
    val windowsBytes: Long = 0L,
    val connectedSeconds: Long = 0L,
    val isBlocked: Boolean = false,
    val adblockEnabled: Boolean = false,
    val familySafeEnabled: Boolean = false,
    val activeDevice: SubUserActiveDevice? = null
)

data class SubUsersOverview(
    val ok: Boolean = true,
    val maxSubUsers: Int = 3,
    val activeSubUsersCount: Int = 0,
    val isUnlimitedPlan: Boolean = false,
    val rawPlanTotalBytes: Long = 0L,
    val rawPlanUsedBytes: Long = 0L,
    val ownerEffectiveTotalBytes: Long = 0L,
    val ownerPersonalUsedBytes: Long = 0L,
    val allocatedToSubsBytes: Long = 0L,
    val deletedSubsUsedBytes: Long = 0L,
    val maxAllocatableNewBytes: Long = 0L,
    val subUsers: List<SubUserItem> = emptyList()
)

data class CloudDeviceUsage(
    val deviceCode: String = "",
    val platform: String = "android",
    val deviceModel: String = "",
    val osVersion: String = "",
    val downBytes: Long = 0L,
    val upBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val connectedSeconds: Long = 0L,
    val isOnlineNow: Boolean = false,
    val isCurrentDevice: Boolean = false
)

data class CloudPlatformSplit(
    val downBytes: Long = 0L,
    val upBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val connectedSeconds: Long = 0L
)

data class CloudPlatformsBundle(
    val android: CloudPlatformSplit = CloudPlatformSplit(),
    val windows: CloudPlatformSplit = CloudPlatformSplit(),
    val combined: CloudPlatformSplit = CloudPlatformSplit()
)

data class CloudGrandPlatforms(
    val android: Long = 0L,
    val windows: Long = 0L,
    val combined: Long = 0L,
    val connectedSeconds: Long = 0L
)

data class CloudUsageOverview(
    val ok: Boolean = true,
    val isSubUser: Boolean = false,
    val username: String = "",
    val quotaBytes: Long = 0L,
    val usedBytes: Long = 0L,
    val rawPlanTotalBytes: Long = 0L,
    val rawPlanUsedBytes: Long = 0L,
    val allocatedToSubsBytes: Long = 0L,
    val deletedSubsUsedBytes: Long = 0L,
    val maxSubUsers: Int = 0,
    val thisDevice: CloudDeviceUsage? = null,
    val platforms: CloudPlatformsBundle = CloudPlatformsBundle(),
    val grandPlatforms: CloudGrandPlatforms? = null,
    val myDevices: List<CloudDeviceUsage> = emptyList(),
    val subUsersUsage: List<SubUserItem> = emptyList()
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
    val githubDownloadUrl: String = "",
    val changelogFa: String = "",
    val changelogEn: String = "",
    val announcements: List<AnnouncementItem> = emptyList()
) {
    fun resolveSiteUrl(): String {
        if (downloadUrl.isNotBlank()) return downloadUrl.trim()
        if (versionName.isNotBlank() && versionCode > 0) {
            return "https://api.itcenter.blog/downloads/SeyyedVPN-android-v$versionName-code$versionCode.apk"
        }
        return ""
    }

    fun resolveGithubUrl(supportsArm64: Boolean): String {
        if (!supportsArm64 && versionName.isNotBlank() && versionCode > 0) {
            return "https://github.com/Mowjiii/SeyyedVPN/releases/download/v$versionName/SeyyedVPN-Android-universal-v$versionName-code$versionCode.apk"
        }
        if (githubDownloadUrl.isNotBlank()) return githubDownloadUrl.trim()
        if (versionName.isNotBlank() && versionCode > 0) {
            return "https://github.com/Mowjiii/SeyyedVPN/releases/download/v$versionName/SeyyedVPN-Android-arm64-v$versionName-code$versionCode.apk"
        }
        return ""
    }
}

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
    var pinnedPeerCertSha256: String = "",
    var verifyPeerCertByName: String = "",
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
    var cityFa: String = "",
    var cityEn: String = "",
    var resolvedIp: String = "",
    var adminCountryCode: String = "",
    var serverKey: String = "",
    var trafficMultiplier: Double = 1.0,
    var isFavorite: Boolean = false,
    var latencyMs: Int = -1,
    var jitterMs: Int = -1,
    var downMBps: Double = 0.0,
    var upMBps: Double = 0.0,
    var isSpeedTesting: Boolean = false,
    var ispHealthStatus: String = "",
    var ispHealthLabelFa: String = "",
    var ispHealthLabelEn: String = "",
    var ispHealthAvgMs: Int = 0
) {
    @Transient var exitCountry = ""
    val routeLabel: String get() = when {
        port == 22 || port == 25556 -> "Cdn"
        listOf(hostHeader, sni, address).any { it.contains("fastly", true) } -> "Fastly"
        security.equals("reality", true) || realityPublicKey.isNotBlank() -> "Reality"
        protocol.equals("aether", true) -> "Ather"
        else -> protocolBadge
    }

    fun ispHealthBadgeText(isFa: Boolean): String {
        val txt = if (isFa) ispHealthLabelFa else ispHealthLabelEn
        return txt.ifBlank { if (isFa) ispHealthLabelEn else ispHealthLabelFa }
    }

    fun stableSyncKey(): String {
        val sk = serverKey.trim()
        if (sk.isNotEmpty()) return "sk:${sk.lowercase(Locale.ROOT)}"
        val cc = adminCountryCode.trim().ifEmpty { countryCode.trim() }
        return "ep:${protocol.trim()}|${address.trim()}|$port|${uuidOrPassword.trim()}|${path.trim()}|${sni.trim()}|$cc|${customNameFa.trim()}|${customNameEn.trim()}|${name.trim()}".lowercase(Locale.ROOT)
    }

    companion object {
        fun newUniqueId(): String = UUID.randomUUID().toString().replace("-", "")

        fun findMatching(candidates: Iterable<ServerProfile>, target: ServerProfile?): ServerProfile? {
            if (target == null) return null
            val tid = target.id.trim()
            if (tid.isNotEmpty()) {
                candidates.firstOrNull { it.id == tid }?.let { return it }
            }
            val key = target.stableSyncKey()
            return candidates.firstOrNull { it.stableSyncKey() == key }
        }

        fun ensureUniqueIds(vararg lists: Iterable<ServerProfile>) {
            val seen = HashSet<String>()
            for (list in lists) {
                for (p in list) {
                    val cur = p.id.trim()
                    if (cur.isEmpty() || !seen.add(cur)) {
                        var fresh = newUniqueId()
                        while (!seen.add(fresh)) fresh = newUniqueId()
                        p.id = fresh
                    }
                }
            }
        }

        fun mergePreservingLocalState(
            previous: Iterable<ServerProfile>,
            incoming: Iterable<ServerProfile>,
            reservedIds: MutableSet<String> = HashSet()
        ) {
            val prevQueues = HashMap<String, ArrayDeque<ServerProfile>>()
            for (old in previous) {
                prevQueues.getOrPut(old.stableSyncKey()) { ArrayDeque() }.addLast(old)
            }
            for (p in incoming) {
                val match = prevQueues[p.stableSyncKey()]?.removeFirstOrNull()
                if (match != null) {
                    val candidateId = match.id.trim()
                    if (candidateId.isNotEmpty() && reservedIds.add(candidateId)) {
                        p.id = candidateId
                    } else {
                        var fresh = newUniqueId()
                        while (!reservedIds.add(fresh)) fresh = newUniqueId()
                        p.id = fresh
                    }
                    p.isFavorite = match.isFavorite
                    p.latencyMs = match.latencyMs
                    p.jitterMs = match.jitterMs
                    p.downMBps = match.downMBps
                    p.upMBps = match.upMBps
                    if (p.cityFa.isBlank() && match.cityFa.isNotBlank()) p.cityFa = match.cityFa
                    if (p.cityEn.isBlank() && match.cityEn.isNotBlank()) p.cityEn = match.cityEn
                    if (p.resolvedIp.isBlank() && match.resolvedIp.isNotBlank()) p.resolvedIp = match.resolvedIp
                } else {
                    val cur = p.id.trim()
                    if (cur.isEmpty() || !reservedIds.add(cur)) {
                        var fresh = newUniqueId()
                        while (!reservedIds.add(fresh)) fresh = newUniqueId()
                        p.id = fresh
                    }
                }
            }
        }
    }
    val jitterText: String
        get() = if (jitterMs >= 0) UiDigitLocalizer.digits("$jitterMs ms") else "—"

    val hasSpeedBadge: Boolean
        get() = downMBps > 0.0 || upMBps > 0.0

    val speedBadgeText: String
        get() = if (hasSpeedBadge) UiDigitLocalizer.digits(String.format(Locale.US, "↓%.1f ↑%.1f MB/s", downMBps, upMBps)) else ""

    val speedBtnText: String
        get() = if (isSpeedTesting) "⏳" else "⏱"

    val pingDisplayLine: String
        get() {
            if (isSpeedTesting) {
                return UiDigitLocalizer.digits(String.format(Locale.US, "Testing... ↓%.1f ↑%.1f", downMBps, upMBps))
            }
            if (hasSpeedBadge && latencyMs > 0) {
                return UiDigitLocalizer.digits(String.format(Locale.US, "%d ms • ↓%.1f ↑%.1f MB/s", latencyMs, downMBps, upMBps))
            }
            val pingPart = when {
                latencyMs == -2 -> "Ping: ..."
                latencyMs == -1 -> "$protocolBadge • ${if (UiDigitLocalizer.isPersianUi) "آماده" else "Ready"}"
                latencyMs == 0 -> "Ping: Timeout"
                else -> UiDigitLocalizer.digits("Ping: $latencyMs ms")
            }
            return if (hasSpeedBadge) {
                UiDigitLocalizer.digits(String.format(Locale.US, "↓%.1f ↑%.1f MB/s", downMBps, upMBps))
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
            else -> UiDigitLocalizer.digits("$latencyMs ms")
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
                used > 0L -> formatBytes(used)
                else -> if (UiDigitLocalizer.isPersianUi) "${UiDigitLocalizer.digits(serverCount.toString())} سرور" else "$serverCount servers"
            }
        }

    val expiryText: String
        get() {
            val fa = UiDigitLocalizer.isPersianUi
            if (expireUnix <= 0L) return if (fa) "بدون انقضا" else "No Expiry"
            val diffMs = (expireUnix * 1000L) - System.currentTimeMillis()
            if (diffMs < 0) return if (fa) "منقضی شده" else "Expired"
            val days = (diffMs / (1000L * 3600L * 24L)).toInt() + 1
            return if (fa) "${UiDigitLocalizer.digits(days.toString())} روز باقی‌مانده" else "$days days left"
        }

    companion object {
        fun formatBytes(bytes: Long): String {
            val raw = when {
                bytes < 1024L -> "$bytes B"
                else -> {
                    val kb = bytes / 1024.0
                    if (kb < 1024.0) String.format(Locale.US, "%.1f KB", kb)
                    else {
                        val mb = kb / 1024.0
                        if (mb < 1024.0) String.format(Locale.US, "%.1f MB", mb)
                        else {
                            val gb = mb / 1024.0
                            if (gb < 1000.0) String.format(Locale.US, "%.2f GB", gb)
                            else {
                                val tb = gb / 1024.0
                                String.format(Locale.US, "%.2f TB", tb)
                            }
                        }
                    }
                }
            }
            return UiDigitLocalizer.digits(raw)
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
    var uiStyle: String = "obsidian",
    var tutorialDone: Boolean = false,
    var spotlightTourDone: Boolean = false,
    var deviceId: String = UUID.randomUUID().toString().replace("-", ""),
    var dismissedAnnId: Int = 0,
    var bypassLan: Boolean = true,
    var bypassIran: Boolean = true,
    var remoteDns: String = "8.8.8.8",
    var dnsMode: String = "panel",
    var mtu: Int = 1400,
    var selectedServerId: String = "",
    var smartAutoBest: Boolean = false,
    var warpMode: Int = 0, // 0 = Off, 1 = Smart WARP, 2 = Full WARP
    var oobDpiMode: String = "off", // "off", "oob" (MCI), "fragA" (Irancell), "auto"
    var customWarpDomains: String = "",
    var customBypassPackages: String = "",
    var excludedAutoBypassPackages: String = "",
    var lanShareEnabled: Boolean = false,
    var enforceAdBlock: Boolean = false,
    var enforceFamilySafe: Boolean = false,
    var radarOptIn: Boolean = true,
    var switchSoundEnabled: Boolean = true
)
