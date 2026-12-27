package com.seyyedvpn.client.core

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import com.seyyedvpn.client.BuildConfig
import com.seyyedvpn.client.model.AccountQuota
import com.seyyedvpn.client.model.AnnouncementItem
import com.seyyedvpn.client.model.AppSettings
import com.seyyedvpn.client.model.CloudDeviceUsage
import com.seyyedvpn.client.model.CloudGrandPlatforms
import com.seyyedvpn.client.model.CloudPlatformSplit
import com.seyyedvpn.client.model.CloudPlatformsBundle
import com.seyyedvpn.client.model.CloudUsageOverview
import com.seyyedvpn.client.model.ServerProfile
import com.seyyedvpn.client.model.SubUserActiveDevice
import com.seyyedvpn.client.model.SubUserItem
import com.seyyedvpn.client.model.SubUsersOverview
import com.seyyedvpn.client.model.SubscriptionItem
import com.seyyedvpn.client.model.UpdateCheckInfo
import com.seyyedvpn.client.model.WarpAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.coroutines.coroutineContext
import kotlin.math.round

data class VaultData(
    var sessionToken: String = "",
    var boundDeviceId: String = "",
    var account: AccountQuota? = null,
    var accountProfiles: MutableList<ServerProfile> = mutableListOf(),
    var externalSubs: MutableList<SubscriptionItem> = mutableListOf(),
    var externalProfiles: MutableList<ServerProfile> = mutableListOf(),
    var warpAccount: WarpAccount? = null
)

class SessionRevokedException(message: String) : IllegalStateException(message)

class StorageManager(private val context: Context) {
    private val dir = context.filesDir
    private val settingsFile = File(dir, "settings_v2.json")
    private val vaultFile = File(dir, "vault_v2.svpn")

    init {
        // Delete any legacy v1 plaintext files
        File(dir, "profiles.json").takeIf { it.exists() }?.delete()
        File(dir, "subscriptions.json").takeIf { it.exists() }?.delete()
    }

    fun computeDefaultHardwareDeviceId(): String {
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "seyyed_dev"
        } catch (_: Exception) {
            "seyyed_dev"
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("SeyyedVPN_AndDeviceId_v1:${context.packageName}:$androidId".toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(32)
        for (i in 0 until 16) {
            sb.append(String.format("%02x", digest[i].toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun writeBytesAtomic(dest: File, bytes: ByteArray) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.flush()
            try { fos.fd.sync() } catch (_: Exception) {}
        }
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
    }

    fun loadSettings(): AppSettings {
        return try {
            if (!settingsFile.exists()) {
                val fresh = AppSettings(deviceId = computeDefaultHardwareDeviceId())
                saveSettings(fresh)
                return fresh
            }
            val o = JSONObject(settingsFile.readText(Charsets.UTF_8))
            val rawDevId = o.optString("deviceId", "")
            val resolvedDevId = rawDevId.ifBlank { computeDefaultHardwareDeviceId() }
            val loaded = AppSettings(
                language = o.optString("language", "fa"),
                isLightTheme = o.optBoolean("isLightTheme", false),
                tutorialDone = o.optBoolean("tutorialDone", false),
                spotlightTourDone = o.optBoolean("spotlightTourDone", false),
                deviceId = resolvedDevId,
                dismissedAnnId = o.optInt("dismissedAnnId", 0),
                bypassLan = o.optBoolean("bypassLan", true),
                bypassIran = o.optBoolean("bypassIran", true),
                remoteDns = o.optString("remoteDns", "8.8.8.8"),
                dnsMode = o.optString("dnsMode", if (o.optString("remoteDns", "8.8.8.8") == "8.8.8.8") "panel" else "custom"),
                mtu = o.optInt("mtu", 1400),
                selectedServerId = o.optString("selectedServerId", ""),
                smartAutoBest = o.optBoolean("smartAutoBest", false),
                warpMode = o.optInt("warpMode", 0).coerceIn(0, 2),
                oobDpiMode = o.optString("oobDpiMode", "off").ifBlank { "off" },
                customWarpDomains = o.optString("customWarpDomains", ""),
                customBypassPackages = o.optString("customBypassPackages", ""),
                excludedAutoBypassPackages = o.optString("excludedAutoBypassPackages", ""),
                lanShareEnabled = o.optBoolean("lanShareEnabled", false),
                enforceAdBlock = o.optBoolean("enforceAdBlock", false),
                enforceFamilySafe = o.optBoolean("enforceFamilySafe", false),
                radarOptIn = o.optBoolean("radarOptIn", true),
                switchSoundEnabled = o.optBoolean("switchSoundEnabled", true)
            )
            if (rawDevId.isBlank()) saveSettings(loaded)
            loaded
        } catch (_: Exception) {
            AppSettings(deviceId = computeDefaultHardwareDeviceId())
        }
    }

    fun saveSettings(s: AppSettings) {
        try {
            val o = JSONObject()
                .put("language", s.language)
                .put("isLightTheme", s.isLightTheme)
                .put("tutorialDone", s.tutorialDone)
                .put("spotlightTourDone", s.spotlightTourDone)
                .put("deviceId", s.deviceId.ifBlank { computeDefaultHardwareDeviceId() })
                .put("dismissedAnnId", s.dismissedAnnId)
                .put("bypassLan", s.bypassLan)
                .put("bypassIran", s.bypassIran)
                .put("remoteDns", s.remoteDns)
                .put("dnsMode", s.dnsMode)
                .put("mtu", s.mtu)
                .put("selectedServerId", s.selectedServerId)
                .put("smartAutoBest", s.smartAutoBest)
                .put("warpMode", s.warpMode)
                .put("oobDpiMode", s.oobDpiMode)
                .put("customWarpDomains", s.customWarpDomains)
                .put("customBypassPackages", s.customBypassPackages)
                .put("excludedAutoBypassPackages", s.excludedAutoBypassPackages)
                .put("lanShareEnabled", s.lanShareEnabled)
                .put("enforceAdBlock", s.enforceAdBlock)
                .put("enforceFamilySafe", s.enforceFamilySafe)
                .put("switchSoundEnabled", s.switchSoundEnabled)
                .put("radarOptIn", s.radarOptIn)
            writeBytesAtomic(settingsFile, o.toString().toByteArray(Charsets.UTF_8))
        } catch (_: Exception) {
        }
    }

    fun loadVault(): VaultData {
        return try {
            if (!vaultFile.exists()) return VaultData()
            val blob = vaultFile.readBytes()
            if (blob.size < 28) return VaultData()

            val nonce = blob.copyOfRange(0, 12)
            val ctAndTag = blob.copyOfRange(12, blob.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(deriveLocalKey(), "AES"), GCMParameterSpec(128, nonce))
            val plain = String(cipher.doFinal(ctAndTag), Charsets.UTF_8)

            val root = JSONObject(plain)
            val accObj = root.optJSONObject("account")
            val acc = if (accObj != null) {
                AccountQuota(
                    appUsername = accObj.optString("appUsername"),
                    pgUsername = accObj.optString("pgUsername"),
                    status = accObj.optString("status", "active"),
                    usedBytes = accObj.optLong("usedBytes"),
                    totalBytes = accObj.optLong("totalBytes"),
                    expireUnix = accObj.optLong("expireUnix"),
                    maxDevices = accObj.optInt("maxDevices", 3),
                    isSubUser = accObj.optBoolean("isSubUser", false),
                    canManageSubUsers = accObj.optBoolean("canManageSubUsers", !accObj.optBoolean("isSubUser", false)),
                    maxSubUsers = accObj.optInt("maxSubUsers", 3),
                    activeSubUsersCount = accObj.optInt("activeSubUsersCount", 0),
                    allocatedToSubsBytes = accObj.optLong("allocatedToSubsBytes", 0L),
                    deletedSubsUsedBytes = accObj.optLong("deletedSubsUsedBytes", 0L),
                    rawPlanTotalBytes = accObj.optLong("rawPlanTotalBytes", 0L),
                    rawPlanUsedBytes = accObj.optLong("rawPlanUsedBytes", 0L),
                    adblockEnabled = accObj.optBoolean("adblockEnabled", false),
                    familySafeEnabled = accObj.optBoolean("familySafeEnabled", false),
                    subUrl = accObj.optString("subUrl", "")
                )
            } else null

            val accProfiles = deserializeProfiles(root.optJSONArray("accountProfiles"))
                .filterNot { CountryDetector.isDummyInfoProfile(it.name, it.address, it.port) }
                .toMutableList()
            val extProfiles = deserializeProfiles(root.optJSONArray("externalProfiles"))
                .filterNot { CountryDetector.isDummyInfoProfile(it.name, it.address, it.port) }
                .toMutableList()
            accProfiles.forEach {
                if (it.adminCountryCode.isNotBlank()) {
                    it.countryCode = it.adminCountryCode.trim().uppercase()
                } else if (it.protocol.equals("aether", ignoreCase = true)) {
                    val aetherReg = AetherBridgeHelper.parseUri(AetherBridgeHelper.resolveProfileUri(it))?.region.orEmpty()
                    if (aetherReg.length == 2) {
                        it.countryCode = aetherReg
                    } else if (it.countryCode.isBlank() || it.countryCode == "GL") {
                        it.countryCode = CountryDetector.detectAndClean(it.name, "").first
                    }
                } else {
                    val fromRemark = CountryDetector.detectAndClean(it.name, "").first
                    if (fromRemark != "GL") {
                        it.countryCode = fromRemark
                    } else if (it.countryCode.isBlank() || it.countryCode == "GL") {
                        it.countryCode = CountryDetector.detectAndClean(it.name, it.address).first
                    }
                }
            }
            extProfiles.forEach {
                if (it.adminCountryCode.isNotBlank()) {
                    it.countryCode = it.adminCountryCode.trim().uppercase()
                } else if (it.protocol.equals("aether", ignoreCase = true)) {
                    val aetherReg = AetherBridgeHelper.parseUri(AetherBridgeHelper.resolveProfileUri(it))?.region.orEmpty()
                    if (aetherReg.length == 2) {
                        it.countryCode = aetherReg
                    } else if (it.countryCode.isBlank() || it.countryCode == "GL") {
                        it.countryCode = CountryDetector.detectAndClean(it.name, "").first
                    }
                } else {
                    val fromRemark = CountryDetector.detectAndClean(it.name, "").first
                    if (fromRemark != "GL") {
                        it.countryCode = fromRemark
                    } else if (it.countryCode.isBlank() || it.countryCode == "GL") {
                        it.countryCode = CountryDetector.detectAndClean(it.name, it.address).first
                    }
                }
            }
            ServerProfile.ensureUniqueIds(accProfiles, extProfiles)

            val warpObj = root.optJSONObject("warpAccount")
            val warpAcc = if (warpObj != null) {
                val rArr = warpObj.optJSONArray("reserved")
                val resList = if (rArr != null && rArr.length() >= 3) {
                    listOf(rArr.optInt(0, 0), rArr.optInt(1, 0), rArr.optInt(2, 0))
                } else listOf(0, 0, 0)
                WarpAccount(
                    privateKey = warpObj.optString("privateKey"),
                    publicKey = warpObj.optString("publicKey"),
                    deviceId = warpObj.optString("deviceId"),
                    addressV4 = warpObj.optString("addressV4", "172.16.0.2"),
                    addressV6 = warpObj.optString("addressV6"),
                    peerPublicKey = warpObj.optString("peerPublicKey", "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="),
                    endpointHost = warpObj.optString("endpointHost", "188.114.98.224"),
                    endpointPort = warpObj.optInt("endpointPort", 500),
                    reserved = resList,
                    warpActivated = warpObj.optBoolean("warpActivated", false)
                ).takeIf { it.isValid }
            } else null

            VaultData(
                sessionToken = root.optString("sessionToken"),
                boundDeviceId = root.optString("boundDeviceId"),
                account = acc,
                accountProfiles = accProfiles,
                externalSubs = deserializeSubs(root.optJSONArray("externalSubs")),
                externalProfiles = extProfiles,
                warpAccount = warpAcc
            )
        } catch (_: Exception) {
            VaultData()
        }
    }

    fun saveVault(v: VaultData) {
        try {
            ServerProfile.ensureUniqueIds(v.accountProfiles, v.externalProfiles)
            v.accountProfiles.forEach { it.rawUri = "" }
            v.externalProfiles.forEach { it.rawUri = "" }

            val root = JSONObject()
                .put("sessionToken", v.sessionToken)
                .put("boundDeviceId", v.boundDeviceId)
                .put("accountProfiles", serializeProfiles(v.accountProfiles))
                .put("externalSubs", serializeSubs(v.externalSubs))
                .put("externalProfiles", serializeProfiles(v.externalProfiles))

            v.warpAccount?.takeIf { it.isValid }?.let { w ->
                val resJson = JSONArray()
                w.reserved.take(3).forEach { resJson.put(it) }
                root.put(
                    "warpAccount",
                    JSONObject()
                        .put("privateKey", w.privateKey)
                        .put("publicKey", w.publicKey)
                        .put("deviceId", w.deviceId)
                        .put("addressV4", w.addressV4)
                        .put("addressV6", w.addressV6)
                        .put("peerPublicKey", w.peerPublicKey)
                        .put("endpointHost", w.endpointHost)
                        .put("endpointPort", w.endpointPort)
                        .put("reserved", resJson)
                        .put("warpActivated", w.warpActivated)
                )
            }

            v.account?.let { a ->
                root.put(
                    "account",
                    JSONObject()
                        .put("appUsername", a.appUsername)
                        .put("pgUsername", a.pgUsername)
                        .put("status", a.status)
                        .put("usedBytes", a.usedBytes)
                        .put("totalBytes", a.totalBytes)
                        .put("expireUnix", a.expireUnix)
                        .put("maxDevices", a.maxDevices)
                        .put("isSubUser", a.isSubUser)
                        .put("canManageSubUsers", a.canManageSubUsers)
                        .put("maxSubUsers", a.maxSubUsers)
                        .put("activeSubUsersCount", a.activeSubUsersCount)
                        .put("allocatedToSubsBytes", a.allocatedToSubsBytes)
                        .put("deletedSubsUsedBytes", a.deletedSubsUsedBytes)
                        .put("rawPlanTotalBytes", a.rawPlanTotalBytes)
                        .put("rawPlanUsedBytes", a.rawPlanUsedBytes)
                        .put("adblockEnabled", a.adblockEnabled)
                        .put("familySafeEnabled", a.familySafeEnabled)
                        .put("subUrl", a.subUrl)
                )
            }

            val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(deriveLocalKey(), "AES"), GCMParameterSpec(128, nonce))
            val ctAndTag = cipher.doFinal(root.toString().toByteArray(Charsets.UTF_8))

            writeBytesAtomic(vaultFile, nonce + ctAndTag)
        } catch (_: Exception) {
        }
    }

    /**
     * Used by SeyyedVpnService to look up the selected locked profile from the encrypted vault.
     */
    fun loadProfiles(): MutableList<ServerProfile> {
        val v = loadVault()
        val combined = mutableListOf<ServerProfile>()
        combined.addAll(v.accountProfiles)
        combined.addAll(v.externalProfiles)
        return combined
    }

    private fun deriveLocalKey(): ByteArray {
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "seyyed_dev"
        } catch (_: Exception) {
            "seyyed_dev"
        }
        val seed = "SeyyedVPN_AndroidVault_2026:${context.packageName}:$androidId"
        return MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
    }

    private fun serializeProfiles(list: List<ServerProfile>): JSONArray {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("countryCode", p.countryCode)
                    .put("protocol", p.protocol)
                    .put("address", p.address)
                    .put("port", p.port)
                    .put("uuidOrPassword", p.uuidOrPassword)
                    .put("method", p.method)
                    .put("alterId", p.alterId)
                    .put("flow", p.flow)
                    .put("network", p.network)
                    .put("headerType", p.headerType)
                    .put("hostHeader", p.hostHeader)
                    .put("path", p.path)
                    .put("serviceName", p.serviceName)
                    .put("security", p.security)
                    .put("sni", p.sni)
                    .put("fingerprint", p.fingerprint)
                    .put("alpn", p.alpn)
                    .put("allowInsecure", p.allowInsecure)
                    .put("pinnedPeerCertSha256", p.pinnedPeerCertSha256)
                    .put("verifyPeerCertByName", p.verifyPeerCertByName)
                    .put("realityPublicKey", p.realityPublicKey)
                    .put("realityShortId", p.realityShortId)
                    .put("realityPqv", p.realityPqv)
                    .put("spiderX", p.spiderX)
                    .put("xhttpMode", p.xhttpMode)
                    .put("subscriptionId", p.subscriptionId)
                    .put("groupName", p.groupName)
                    .put("customNameFa", p.customNameFa)
                    .put("customNameEn", p.customNameEn)
                    .put("cityFa", p.cityFa)
                    .put("cityEn", p.cityEn)
                    .put("resolvedIp", p.resolvedIp)
                    .put("adminCountryCode", p.adminCountryCode)
                    .put("serverKey", p.serverKey)
                    .put("trafficMultiplier", p.trafficMultiplier)
                    .put("isFavorite", p.isFavorite)
            )
        }
        return arr
    }

    private fun deserializeProfiles(arr: JSONArray?): MutableList<ServerProfile> {
        val list = mutableListOf<ServerProfile>()
        if (arr == null) return list
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(
                ServerProfile(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    countryCode = o.optString("countryCode", "GL"),
                    protocol = o.optString("protocol", "vless"),
                    address = o.optString("address"),
                    port = o.optInt("port", 443),
                    uuidOrPassword = o.optString("uuidOrPassword"),
                    method = o.optString("method", "auto"),
                    alterId = o.optInt("alterId", 0),
                    flow = o.optString("flow"),
                    network = o.optString("network", "tcp"),
                    headerType = o.optString("headerType", "none"),
                    hostHeader = o.optString("hostHeader"),
                    path = o.optString("path"),
                    serviceName = o.optString("serviceName"),
                    security = o.optString("security", "none"),
                    sni = o.optString("sni"),
                    fingerprint = o.optString("fingerprint", "chrome"),
                    alpn = o.optString("alpn"),
                    allowInsecure = o.optBoolean("allowInsecure", false),
                    pinnedPeerCertSha256 = o.optString("pinnedPeerCertSha256"),
                    verifyPeerCertByName = o.optString("verifyPeerCertByName"),
                    realityPublicKey = o.optString("realityPublicKey"),
                    realityShortId = o.optString("realityShortId"),
                    realityPqv = o.optString("realityPqv"),
                    spiderX = o.optString("spiderX"),
                    xhttpMode = o.optString("xhttpMode"),
                    rawUri = "",
                    subscriptionId = o.optString("subscriptionId"),
                    groupName = o.optString("groupName", "SeyyedVPN"),
                    customNameFa = o.optString("customNameFa"),
                    customNameEn = o.optString("customNameEn"),
                    cityFa = o.optString("cityFa"),
                    cityEn = o.optString("cityEn"),
                    resolvedIp = o.optString("resolvedIp"),
                    adminCountryCode = o.optString("adminCountryCode"),
                    serverKey = o.optString("serverKey"),
                    trafficMultiplier = o.optDouble("trafficMultiplier", 1.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 1.0,
                    isFavorite = o.optBoolean("isFavorite", false)
                )
            )
        }
        return list
    }

    private fun serializeSubs(subs: List<SubscriptionItem>): JSONArray {
        val arr = JSONArray()
        for (s in subs) {
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("url", s.url)
                    .put("lastUpdatedMs", s.lastUpdatedMs)
                    .put("serverCount", s.serverCount)
                    .put("uploadBytes", s.uploadBytes)
                    .put("downloadBytes", s.downloadBytes)
                    .put("totalBytes", s.totalBytes)
                    .put("expireUnix", s.expireUnix)
            )
        }
        return arr
    }

    private fun deserializeSubs(arr: JSONArray?): MutableList<SubscriptionItem> {
        val list = mutableListOf<SubscriptionItem>()
        if (arr == null) return list
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(
                SubscriptionItem(
                    id = o.optString("id"),
                    name = o.optString("name", "External Sub"),
                    url = o.optString("url"),
                    lastUpdatedMs = o.optLong("lastUpdatedMs", 0L),
                    serverCount = o.optInt("serverCount", 0),
                    uploadBytes = o.optLong("uploadBytes", 0L),
                    downloadBytes = o.optLong("downloadBytes", 0L),
                    totalBytes = o.optLong("totalBytes", 0L),
                    expireUnix = o.optLong("expireUnix", 0L)
                )
            )
        }
        return list
    }
}

data class SyncPayloadResult(
    val sessionToken: String,
    val account: AccountQuota,
    val lockedProfiles: List<ServerProfile>,
    val announcements: List<AnnouncementItem>,
    val serversRev: Long = 0L
)

data class HeartbeatResult(
    val shouldKick: Boolean,
    val quotaExhausted: Boolean = false,
    val reasonFa: String = "",
    val reasonEn: String = "",
    val serversRev: Long = 0L,
    val flushedBytes: Long = 0L
)

data class IspHealthBadge(
    val status: String = "",
    val avgMs: Int = 0,
    val successRate: Double = 0.0,
    val samples: Int = 0,
    val labelFa: String = "",
    val labelEn: String = ""
)

data class RadarRouteStat(
    val routeKey: String = "",
    val titleFa: String = "",
    val titleEn: String = "",
    val okCount: Int = 0,
    val totalCount: Int = 0,
    val uniqueDevices: Int = 0,
    val onlineCount: Int = 0,
    val successRate: Double = 0.0,
    val avgMs: Int = 0,
    val lastOkAt: Long = 0L,
    val lastOkFa: String = "—",
    val lastOkEn: String = "—",
    val sufficient: Boolean = false,
    val recommended: Boolean = false
)

data class RadarActiveLink(
    val serverKey: String = "",
    val countryCode: String = "GL",
    val protocol: String = "VLESS",
    val nameFa: String = "",
    val nameEn: String = "",
    val onlineCount: Int = 0,
    val successRate: Double = 0.0,
    val avgMs: Int = 0,
    val trafficMultiplier: Double = 1.0,
    val passedBytes: Long = 0L,
    val downBytes: Long = 0L,
    val upBytes: Long = 0L,
    val serverTotalBytes: Long = 0L
)

data class RadarIspCard(
    val ispId: String = "",
    val nameFa: String = "",
    val nameEn: String = "",
    val category: String = "broadband",
    val status: String = "insufficient",
    val statusFa: String = "",
    val statusEn: String = "",
    val score: Double = 0.0,
    val successRate: Double = 0.0,
    val onlineCount: Int = 0,
    val sharePct: Double = 0.0,
    val connectedServersCount: Int = 0,
    val totalPassedBytes: Long = 0L,
    val totalDownBytes: Long = 0L,
    val totalUpBytes: Long = 0L,
    val totalTests: Int = 0,
    val recommendedRouteKey: String = "",
    val recommendedRouteFa: String = "",
    val recommendedRouteEn: String = "",
    val routes: List<RadarRouteStat> = emptyList(),
    val activeLinks: List<RadarActiveLink> = emptyList()
)

data class RouteRadarResponse(
    val ok: Boolean = true,
    val window: String = "15m",
    val userIspId: String = "",
    val verdictFa: String = "",
    val verdictEn: String = "",
    val totalOnline: Int = 0,
    val activeIspsCount: Int = 0,
    val totalPassedBytes: Long = 0L,
    val topIspId: String = "",
    val topIspFa: String = "",
    val topIspEn: String = "",
    val topIspOnline: Int = 0,
    val topIspSharePct: Double = 0.0,
    val totalTests: Int = 0,
    val userIsp: RadarIspCard? = null,
    val otherIsps: List<RadarIspCard> = emptyList()
)

/**
 * Anti-sanction resilient HTTPS connector:
 * Transparently bypasses broken/filtered Iranian ISP DNS or blocked Android Private DNS
 * using direct UDP DNS (8.8.8.8 / 1.1.1.1 / Electro / Shecan) + DNS-over-HTTPS (DoH)
 * while enforcing full TLS SNI and strict SSL hostname certificate verification.
 */
object ResilientDnsHttps {
    private data class CachedIp(val ip: String, val expiresAtMs: Long)
    private val cache = ConcurrentHashMap<String, CachedIp>()

    private class SniSslSocketFactory(
        private val sniHost: String,
        private val handshakeTimeoutMs: Int
    ) : SSLSocketFactory() {
        private val delegate = getDefault() as SSLSocketFactory

        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

        private fun prepareAndVerify(sock: Socket): Socket {
            if (sock is SSLSocket) {
                sock.soTimeout = handshakeTimeoutMs
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    sock.sslParameters = sock.sslParameters.apply {
                        serverNames = listOf(SNIHostName(sniHost))
                    }
                } else {
                    try {
                        sock.javaClass.getMethod("setHostname", String::class.java).invoke(sock, sniHost)
                    } catch (_: Exception) {
                    }
                }
                sock.startHandshake()
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(sniHost, sock.session)) {
                    sock.close()
                    throw SSLPeerUnverifiedException("Hostname $sniHost not verified")
                }
            }
            return sock
        }

        override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket =
            prepareAndVerify(delegate.createSocket(s, sniHost, port, autoClose))

        override fun createSocket(host: String?, port: Int): Socket =
            prepareAndVerify(delegate.createSocket(host, port))

        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            prepareAndVerify(delegate.createSocket(host, port, localHost, localPort))

        override fun createSocket(host: InetAddress?, port: Int): Socket =
            prepareAndVerify(delegate.createSocket(host, port))

        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            prepareAndVerify(delegate.createSocket(address, port, localAddress, localPort))
    }

    fun openConnection(urlStr: String, connectTimeoutMs: Int = 12000, readTimeoutMs: Int = 12000): HttpURLConnection {
        val parsed = URL(urlStr)
        val host = parsed.host
        if (host.isNullOrBlank() || isLiteralIp(host) || !parsed.protocol.equals("https", ignoreCase = true)) {
            return (parsed.openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
            }
        }

        // 1) Try standard OS DNS first if it returns a clean, non-poisoned public IP
        val osIp = tryResolveCleanOsDns(host)
        if (osIp != null) {
            return (parsed.openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
            }
        }

        // 2) OS DNS failed (UnknownHostException) or was poisoned (10.10.34.x) -> resolve via UDP DNS / DoH!
        val fallbackIp = resolveFallbackIp(host)
        if (fallbackIp == null) {
            return (parsed.openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
            }
        }

        val portPart = if (parsed.port > 0) ":${parsed.port}" else ""
        val pathAndQuery = buildString {
            append(if (parsed.path.isNullOrEmpty()) "/" else parsed.path)
            if (!parsed.query.isNullOrEmpty()) append("?").append(parsed.query)
        }
        val directUrl = URL("https://$fallbackIp$portPart$pathAndQuery")
        return (directUrl.openConnection() as HttpsURLConnection).apply {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = false
            sslSocketFactory = SniSslSocketFactory(host, connectTimeoutMs)
            hostnameVerifier = HostnameVerifier { _, session ->
                HttpsURLConnection.getDefaultHostnameVerifier().verify(host, session)
            }
            setRequestProperty("Host", host)
        }
    }

    private val serverBootstrapCache = java.util.concurrent.ConcurrentHashMap<String, CachedIp>()

    fun prewarmHost(host: String) {
        Thread {
            try {
                if (tryResolveCleanOsDns(host) == null) {
                    resolveFallbackIp(host)
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    fun resolveHostIps(host: String): List<String> =
        listOfNotNull(tryResolveCleanOsDns(host) ?: resolveFallbackIp(host))

    /**
     * Resolves a VLESS/VMess/Trojan server hostname directly against global DNS (8.8.8.8 / 1.1.1.1)
     * supporting BOTH IPv4 (A) and IPv6-only (AAAA) nodes while rejecting Iranian ISP sinkholes (10.x)
     * and local Shecan/Electro SNI-proxy IPs so Xray bootstrap never deadlocks or hits a fake proxy IP!
     */
    fun resolveServerBootstrapIp(host: String): String? {
        val cleanHost = host.trim().trim('[', ']')
        if (cleanHost.isEmpty()) return null
        if (isLiteralIp(cleanHost)) return cleanHost

        val key = "${NetworkTester.physicalNetworkKey()}:${cleanHost.lowercase()}"
        val now = System.currentTimeMillis()
        if (serverBootstrapCache.size > 256) {
            serverBootstrapCache.forEach { (name, entry) ->
                if (entry.expiresAtMs <= now) serverBootstrapCache.remove(name, entry)
            }
        }
        serverBootstrapCache[key]?.let { if (it.expiresAtMs > now) return it.ip }

        // 1) Clean global UDP DNS for IPv4 A record
        for (resolver in listOf("8.8.8.8", "1.1.1.1")) {
            val v4 = queryUdpDnsRecord(cleanHost, resolver, qType = 1)
            if (v4 != null && !isAntiSanctionProxyIpStr(v4)) {
                serverBootstrapCache[key] = CachedIp(v4, now + 600_000L)
                return v4
            }
        }

        // 2) Clean global UDP DNS for IPv6 AAAA record (for IPv6-only servers like grman.1406.info / testy.1406.info)
        for (resolver in listOf("8.8.8.8", "1.1.1.1")) {
            val v6 = queryUdpDnsRecord(cleanHost, resolver, qType = 28)
            if (v6 != null) {
                serverBootstrapCache[key] = CachedIp(v6, now + 600_000L)
                return v6
            }
        }

        // 3) DoH JSON fallback (A then AAAA)
        for ((dohUrl, wantType) in listOf(
            "https://1.1.1.1/dns-query?name=$cleanHost&type=A" to 1,
            "https://8.8.8.8/resolve?name=$cleanHost&type=A" to 1,
            "https://1.1.1.1/dns-query?name=$cleanHost&type=AAAA" to 28
        )) {
            val dohIp = queryDohRecord(dohUrl, wantType)
            if (dohIp != null && !isAntiSanctionProxyIpStr(dohIp)) {
                serverBootstrapCache[key] = CachedIp(dohIp, now + 600_000L)
                return dohIp
            }
        }

        // 4) OS DNS fallback filtered against sinkholes & SNI proxies
        return try {
            val all = InetAddress.getAllByName(cleanHost)
            val best = all.firstOrNull { it is Inet4Address && isCleanPublicIp(it) && !isAntiSanctionProxyIpStr(it.hostAddress ?: "") }
                ?: all.firstOrNull { isCleanPublicIp(it) && !isAntiSanctionProxyIpStr(it.hostAddress ?: "") }
            best?.hostAddress?.also { ip ->
                serverBootstrapCache[key] = CachedIp(ip, now + 600_000L)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun isAntiSanctionProxyIpStr(ip: String): Boolean {
        if (ip.isBlank() || ip.contains(':')) return false
        val parts = ip.split('.')
        if (parts.size != 4) return false
        val b0 = parts[0].toIntOrNull() ?: return false
        val b1 = parts[1].toIntOrNull() ?: return false
        val b2 = parts[2].toIntOrNull() ?: return false
        if (b0 == 0 || b0 == 10 || b0 == 127) return true
        if (b0 == 185 && b1 == 255 && b2 in 88..91) return true
        if (b0 == 85 && b1 == 208 && (b2 == 254 || b2 == 255)) return true
        if (b0 == 178 && b1 == 22 && b2 == 122) return true
        if (b0 == 185 && b1 == 51 && b2 == 200) return true
        if (b0 == 78 && b1 == 157 && b2 == 42) return true
        return false
    }

    private fun queryDohRecord(dohUrl: String, wantType: Int): String? {
        return try {
            val c = (URL(dohUrl).openConnection() as HttpsURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2800
                readTimeout = 2800
                setRequestProperty("Accept", "application/dns-json")
            }
            try {
                if (c.responseCode in 200..299) {
                    val txt = c.inputStream.bufferedReader().use { it.readText() }
                    val ans = JSONObject(txt).optJSONArray("Answer")
                    if (ans != null) {
                        for (i in 0 until ans.length()) {
                            val item = ans.getJSONObject(i)
                            if (item.optInt("type") == wantType) {
                                val data = item.optString("data").trim()
                                if (data.isNotEmpty() && !data.startsWith("10.") && !data.startsWith("127.")) {
                                    return data
                                }
                            }
                        }
                    }
                }
                null
            } finally {
                c.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun isLiteralIp(host: String): Boolean {
        return host.contains(':') || host.all { it.isDigit() || it == '.' }
    }

    private fun isCleanPublicIp(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isAnyLocalAddress || addr.isLinkLocalAddress) return false
        if (addr is Inet4Address) {
            val b0 = addr.address[0].toInt() and 0xFF
            // Reject Iranian ISP DNS-poisoning sinkholes (10.x.x.x) and invalid 0.x / 127.x
            if (b0 == 0 || b0 == 10 || b0 == 127) return false
            // A FakeDNS address from an existing tunnel is never a real dial endpoint.
            if (b0 == 198 && (addr.address[1].toInt() and 0xff) in 18..19) return false
        }
        return true
    }

    private fun tryResolveCleanOsDns(host: String): String? {
        return try {
            val all = InetAddress.getAllByName(host)
            val cleanV4 = all.firstOrNull { it is Inet4Address && isCleanPublicIp(it) }
                ?: all.firstOrNull { isCleanPublicIp(it) }
            cleanV4?.hostAddress?.also { ip ->
                cache[host.lowercase()] = CachedIp(ip, System.currentTimeMillis() + 600_000L)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveFallbackIp(host: String): String? {
        val key = host.lowercase()
        val now = System.currentTimeMillis()
        cache[key]?.let { if (it.expiresAtMs > now) return it.ip }

        for (resolver in listOf("8.8.8.8", "1.1.1.1", "85.208.254.239", "178.22.122.100")) {
            val ip = queryUdpDnsARecord(host, resolver)
            if (ip != null) {
                cache[key] = CachedIp(ip, now + 600_000L)
                return ip
            }
        }

        for (dohUrl in listOf(
            "https://1.1.1.1/dns-query?name=$host&type=A",
            "https://8.8.8.8/resolve?name=$host&type=A"
        )) {
            try {
                val c = (URL(dohUrl).openConnection() as HttpsURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 3500
                    readTimeout = 3500
                    setRequestProperty("Accept", "application/dns-json")
                }
                try {
                    if (c.responseCode in 200..299) {
                        val txt = c.inputStream.bufferedReader().use { it.readText() }
                        val ans = JSONObject(txt).optJSONArray("Answer")
                        if (ans != null) {
                            for (i in 0 until ans.length()) {
                                val item = ans.getJSONObject(i)
                                if (item.optInt("type") == 1) {
                                    val data = item.optString("data").trim()
                                    if (data.isNotEmpty() && !data.startsWith("10.") && !data.startsWith("127.")) {
                                        cache[key] = CachedIp(data, now + 600_000L)
                                        return data
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    c.disconnect()
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun queryUdpDnsARecord(domain: String, dnsServerIp: String): String? =
        queryUdpDnsRecord(domain, dnsServerIp, qType = 1)

    private fun queryUdpDnsRecord(domain: String, dnsServerIp: String, qType: Int): String? {
        return try {
            val bos = ByteArrayOutputStream(96)
            bos.write(byteArrayOf(0xAB.toByte(), 0xCD.toByte(), 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
            for (label in domain.trim('.').split('.')) {
                val lb = label.toByteArray(Charsets.US_ASCII)
                if (lb.isEmpty() || lb.size > 63) return null
                bos.write(lb.size)
                bos.write(lb)
            }
            bos.write(0)
            bos.write(byteArrayOf(((qType shr 8) and 0xFF).toByte(), (qType and 0xFF).toByte(), 0x00, 0x01))
            val reqBytes = bos.toByteArray()

            DatagramSocket().use { sock ->
                sock.soTimeout = 1350
                val pkt = DatagramPacket(reqBytes, reqBytes.size, InetAddress.getByName(dnsServerIp), 53)
                sock.send(pkt)
                val buf = ByteArray(512)
                val resp = DatagramPacket(buf, buf.size)
                sock.receive(resp)
                if (resp.length < 12) return null
                val qdCount = ((buf[4].toInt() and 0xFF) shl 8) or (buf[5].toInt() and 0xFF)
                val anCount = ((buf[6].toInt() and 0xFF) shl 8) or (buf[7].toInt() and 0xFF)
                if (anCount <= 0) return null

                var offset = 12
                repeat(qdCount) {
                    offset = skipDnsName(buf, resp.length, offset) + 4
                }
                for (a in 0 until anCount) {
                    if (offset + 10 > resp.length) break
                    offset = skipDnsName(buf, resp.length, offset)
                    if (offset + 10 > resp.length) break
                    val rType = ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
                    val rdLen = ((buf[offset + 8].toInt() and 0xFF) shl 8) or (buf[offset + 9].toInt() and 0xFF)
                    offset += 10
                    if (offset + rdLen > resp.length) break
                    if (rType == 1 && rdLen == 4 && qType == 1) {
                        val b0 = buf[offset].toInt() and 0xFF
                        val b1 = buf[offset + 1].toInt() and 0xFF
                        val b2 = buf[offset + 2].toInt() and 0xFF
                        val b3 = buf[offset + 3].toInt() and 0xFF
                        if (b0 != 0 && b0 != 10 && b0 != 127) {
                            return "$b0.$b1.$b2.$b3"
                        }
                    } else if (rType == 28 && rdLen == 16 && qType == 28) {
                        val raw6 = buf.copyOfRange(offset, offset + 16)
                        val addr6 = InetAddress.getByAddress(raw6)
                        if (!addr6.isLoopbackAddress) {
                            return addr6.hostAddress
                        }
                    }
                    offset += rdLen
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun skipDnsName(buf: ByteArray, limit: Int, start: Int): Int {
        var idx = start
        while (idx < limit) {
            val len = buf[idx].toInt() and 0xFF
            if (len == 0) return idx + 1
            if ((len and 0xC0) == 0xC0) return idx + 2
            idx += 1 + len
        }
        return idx
    }
}

object BackendApi {
    const val BASE_URL = "https://api.itcenter.blog"
    const val CURRENT_VERSION_CODE = 450
    const val CURRENT_VERSION_NAME = "4.5.0"
    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val PEPPER: String
        get() = BuildConfig.SEYYEDVPN_PEPPER

    @Volatile
    private var cachedDeviceCode: String = ""
    @Volatile
    private var cachedDeviceModel: String = ""
    @Volatile
    private var cachedOsVersion: String = ""
    @Volatile
    private var cachedAppVerName: String = CURRENT_VERSION_NAME
    @Volatile
    private var cachedAppVerCode: Int = CURRENT_VERSION_CODE

    val hardwareDeviceCode: String
        get() {
            if (cachedDeviceCode.isNotBlank()) return cachedDeviceCode
            return computeDeviceCodeFromSeed("com.seyyedvpn.client:fallback:${Build.BOARD}:${Build.BRAND}:${Build.DEVICE}:${Build.MODEL}")
        }

    val hardwareDeviceModel: String
        get() = cachedDeviceModel.ifBlank { formatCleanBrandModel(Build.MANUFACTURER, Build.MODEL, "") }

    val hardwareOsSummary: String
        get() = cachedOsVersion.ifBlank {
            val abi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "arm64-v8a"
            "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) • $abi"
        }

    private val deviceName: String
        get() = hardwareDeviceModel

    fun initDeviceContext(context: Context) {
        try {
            val appCtx = context.applicationContext ?: context
            val androidId = try {
                Settings.Secure.getString(appCtx.contentResolver, Settings.Secure.ANDROID_ID) ?: "seyyed_dev"
            } catch (_: Exception) {
                "seyyed_dev"
            }
            cachedDeviceCode = computeDeviceCodeFromSeed(
                "${appCtx.packageName}:$androidId:${Build.BOARD}:${Build.BRAND}:${Build.DEVICE}:${Build.HARDWARE}"
            )
            val mktName = try {
                Settings.Global.getString(appCtx.contentResolver, "device_name")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: Settings.Secure.getString(appCtx.contentResolver, "bluetooth_name")?.trim().orEmpty()
            } catch (_: Exception) {
                ""
            }
            cachedDeviceModel = formatCleanBrandModel(Build.MANUFACTURER, Build.MODEL, mktName)
            val abi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "arm64-v8a"
            cachedOsVersion = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) • $abi"
            cachedAppVerName = getInstalledVersionName(appCtx)
            cachedAppVerCode = getInstalledVersionCode(appCtx)
        } catch (_: Exception) {
        }
    }

    private fun computeDeviceCodeFromSeed(seed: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("SeyyedVPN_HwCode_v1:android:$seed".toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(19)
        sb.append("SVPN-AND-")
        for (i in 0 until 10) {
            sb.append(CODE_ALPHABET[(digest[i].toInt() and 0xFF) % 32])
        }
        return sb.toString()
    }

    private fun formatCleanBrandModel(rawMfr: String?, rawModel: String?, marketingName: String?): String {
        val mfr = (rawMfr ?: "").trim().replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        val mdl = (rawModel ?: "").trim()
        val mkt = (marketingName ?: "").replace(Regex("[\\r\\n\\t]+"), " ").trim()

        val base = when {
            mfr.isBlank() -> mdl
            mdl.startsWith(mfr, ignoreCase = true) -> mdl
            else -> "$mfr $mdl"
        }.trim()

        if (mkt.isNotBlank() && !mkt.equals(mdl, ignoreCase = true) && !mkt.equals(base, ignoreCase = true)) {
            val cleanMkt = if (mfr.isNotBlank() && !mkt.startsWith(mfr, ignoreCase = true) &&
                (mkt.startsWith("Galaxy", true) || mkt.startsWith("Redmi", true) || mkt.startsWith("POCO", true) || mkt.startsWith("Pixel", true))
            ) {
                "$mfr $mkt"
            } else {
                mkt
            }
            return if (mdl.isNotBlank() && !cleanMkt.contains(mdl, ignoreCase = true)) {
                "$cleanMkt ($mdl)"
            } else {
                cleanMkt
            }
        }
        return base.ifBlank { "Android Phone" }
    }

    private fun urlEncodeHeader(s: String): String {
        return try {
            java.net.URLEncoder.encode(s, "UTF-8")
        } catch (_: Exception) {
            ""
        }
    }

    private val pendingCloudDown = java.util.concurrent.atomic.AtomicLong(0L)
    private val pendingCloudUp = java.util.concurrent.atomic.AtomicLong(0L)
    private val pendingCloudSec = java.util.concurrent.atomic.AtomicLong(0L)
    private val syncedSessionBytesBaseline = java.util.concurrent.atomic.AtomicLong(0L)
    val cachedIspHealthMap = java.util.concurrent.ConcurrentHashMap<String, com.seyyedvpn.client.core.IspHealthBadge>()

    @Volatile
    var latestDetectedIspId: String = ""
    @Volatile
    private var activeRadarIspId: String = ""
    @Volatile
    private var activeRadarServerKey: String = ""
    @Volatile
    private var activeRadarRouteKey: String = "ipv4_direct"
    @Volatile
    private var activeRadarOptIn: Boolean = false

    fun setActiveRadarContext(ispId: String, serverKey: String, routeKey: String, optIn: Boolean) {
        activeRadarIspId = ispId.trim().lowercase()
        activeRadarServerKey = serverKey.trim()
        activeRadarRouteKey = routeKey.trim().lowercase().ifBlank { "ipv4_direct" }
        activeRadarOptIn = optIn
    }

    fun clearLocalRadarContext() {
        activeRadarServerKey = ""
        activeRadarOptIn = false
    }

    fun computeRadarReporterHash(): String {
        val dayBucket = System.currentTimeMillis() / 86_400_000L
        val raw = "SVPN_RADAR:$hardwareDeviceCode:$dayBucket"
        return try {
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            digest.joinToString("") { "%02x".format(it) }.take(32)
        } catch (_: Exception) {
            raw.hashCode().toString()
        }
    }

    fun markQuotaSynced(sessionBytesAtSync: Long) {
        syncedSessionBytesBaseline.set(sessionBytesAtSync.coerceAtLeast(0L))
    }

    fun resetQuotaBaseline() {
        syncedSessionBytesBaseline.set(0L)
    }

    fun computeLiveUsedBytes(baseUsedBytes: Long, isConnectedOrConnecting: Boolean, currentSessionBytes: Long): Long {
        if (!isConnectedOrConnecting) return baseUsedBytes.coerceAtLeast(0L)
        val baseline = syncedSessionBytesBaseline.get()
        val delta = if (currentSessionBytes >= baseline) (currentSessionBytes - baseline) else currentSessionBytes
        return (baseUsedBytes + delta.coerceAtLeast(0L)).coerceAtLeast(0L)
    }

    fun addPendingTrafficDelta(downBytes: Long, upBytes: Long, sec: Long = 1L) {
        if (downBytes > 0L) pendingCloudDown.addAndGet(downBytes)
        if (upBytes > 0L) pendingCloudUp.addAndGet(upBytes)
        if (sec > 0L && (downBytes > 0L || upBytes > 0L)) pendingCloudSec.addAndGet(sec)
    }

    private data class TrafficDeltaBatch(val down: Long, val up: Long, val sec: Long, val batchId: String)

    private fun takePendingTrafficDelta(): TrafficDeltaBatch {
        val d = pendingCloudDown.getAndSet(0L)
        val u = pendingCloudUp.getAndSet(0L)
        val s = pendingCloudSec.getAndSet(0L)
        if (d <= 0L && u <= 0L && s <= 0L) return TrafficDeltaBatch(0L, 0L, 0L, "")
        val bid = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        return TrafficDeltaBatch(d, u, s, bid)
    }

    private fun restorePendingTrafficDelta(b: TrafficDeltaBatch) {
        if (b.down > 0L) pendingCloudDown.addAndGet(b.down)
        if (b.up > 0L) pendingCloudUp.addAndGet(b.up)
        if (b.sec > 0L) pendingCloudSec.addAndGet(b.sec)
    }

    private fun attachTelemetryHeaders(conn: HttpURLConnection, deviceId: String) {
        conn.setRequestProperty("X-Device-Id", deviceId)
        conn.setRequestProperty("X-Device-Code", hardwareDeviceCode)
        conn.setRequestProperty("X-Device-Model", urlEncodeHeader(hardwareDeviceModel))
        conn.setRequestProperty("X-Os-Version", urlEncodeHeader(hardwareOsSummary))
        conn.setRequestProperty("X-App-Version", cachedAppVerName.ifBlank { CURRENT_VERSION_NAME })
        conn.setRequestProperty("X-App-Build", (if (cachedAppVerCode > 0) cachedAppVerCode else CURRENT_VERSION_CODE).toString())
    }

    private fun attachTrafficDeltaHeaders(conn: HttpURLConnection, b: TrafficDeltaBatch) {
        if (b.batchId.isBlank() || (b.down <= 0L && b.up <= 0L && b.sec <= 0L)) return
        conn.setRequestProperty("X-Traffic-Down", b.down.coerceAtLeast(0L).toString())
        conn.setRequestProperty("X-Traffic-Up", b.up.coerceAtLeast(0L).toString())
        conn.setRequestProperty("X-Traffic-Sec", b.sec.coerceAtLeast(0L).toString())
        conn.setRequestProperty("X-Traffic-Batch", b.batchId)
    }

    fun parseQuotaExhaustedJson(body: String): Triple<Boolean, String, String> {
        if (body.isBlank()) return Triple(false, "", "")
        return try {
            val o = JSONObject(body)
            if (!o.optBoolean("quota_exhausted", false)) {
                return Triple(false, "", "")
            }
            val rFa = o.optString("reason_fa").ifBlank {
                "سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید."
            }
            val rEn = o.optString("reason_en").ifBlank {
                "Your service has ended. Please renew your package to reconnect."
            }
            Triple(true, rFa, rEn)
        } catch (_: Exception) {
            Triple(false, "", "")
        }
    }

    fun parseExplicitServerKickJson(body: String): Triple<Boolean, String, String> {
        if (body.isBlank()) return Triple(false, "", "")
        if (parseQuotaExhaustedJson(body).first) return Triple(false, "", "")
        return try {
            val o = JSONObject(body)
            val explicitSvpnKick = o.optBoolean("svpn_kick", false)
            val legacyOkKick = o.has("ok") && !o.optBoolean("ok", true) && o.optBoolean("kick", false)
            if (!explicitSvpnKick && !legacyOkKick) {
                return Triple(false, "", "")
            }
            val rFa = o.optString("reason_fa").ifBlank {
                o.optString("detail").ifBlank { "حساب کاربری شما توسط مدیریت مسدود یا ریست شد." }
            }
            val rEn = o.optString("reason_en").ifBlank {
                rFa.ifBlank { "Your session was suspended or revoked by administrator." }
            }
            Triple(true, rFa, rEn)
        } catch (_: Exception) {
            Triple(false, "", "")
        }
    }

    suspend fun checkHeartbeat(sessionToken: String, deviceId: String): HeartbeatResult = withContext(Dispatchers.IO) {
        if (sessionToken.isBlank()) return@withContext HeartbeatResult(false)
        val batch = takePendingTrafficDelta()
        try {
            val conn = ResilientDnsHttps.openConnection("$BASE_URL/api/v1/client/heartbeat", 5000, 5000).apply {
                requestMethod = "GET"
                setRequestProperty("Authorization", "Bearer $sessionToken")
                attachTelemetryHeaders(this, deviceId)
                attachTrafficDeltaHeaders(this, batch)
                if (activeRadarServerKey.isNotBlank()) {
                    setRequestProperty("X-Active-Server-Key", activeRadarServerKey)
                }
                if (activeRadarOptIn && activeRadarIspId.isNotBlank()) {
                    setRequestProperty("X-Isp-Id", activeRadarIspId)
                    setRequestProperty("X-Active-Route", activeRadarRouteKey)
                    setRequestProperty("X-Radar-Hash", computeRadarReporterHash())
                }
            }
            try {
                val code = conn.responseCode
                if (code == 401 || code == 403) {
                    val body = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val (isExhausted, qFa, qEn) = parseQuotaExhaustedJson(body)
                    if (isExhausted) {
                        return@withContext HeartbeatResult(
                            shouldKick = false,
                            quotaExhausted = true,
                            reasonFa = qFa,
                            reasonEn = qEn,
                            flushedBytes = batch.down + batch.up
                        )
                    }
                    val (isKick, rFa, rEn) = parseExplicitServerKickJson(body)
                    return@withContext if (isKick) {
                        HeartbeatResult(shouldKick = true, reasonFa = rFa, reasonEn = rEn, flushedBytes = batch.down + batch.up)
                    } else {
                        restorePendingTrafficDelta(batch)
                        HeartbeatResult(false)
                    }
                }
                if (code in 200..299) {
                    val okBody = conn.inputStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val rev = try { JSONObject(okBody).optLong("servers_rev", 0L) } catch (_: Exception) { 0L }
                    return@withContext HeartbeatResult(false, serversRev = rev, flushedBytes = batch.down + batch.up)
                }
                restorePendingTrafficDelta(batch)
                HeartbeatResult(false)
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            restorePendingTrafficDelta(batch)
            HeartbeatResult(false)
        }
    }

    suspend fun logoutSession(sessionToken: String, deviceId: String) = withContext(Dispatchers.IO) {
        if (sessionToken.isBlank()) return@withContext
        val batch = takePendingTrafficDelta()
        try {
            val conn = ResilientDnsHttps.openConnection("$BASE_URL/api/v1/auth/logout", 4500, 4500).apply {
                requestMethod = "POST"
                setRequestProperty("Authorization", "Bearer $sessionToken")
                attachTelemetryHeaders(this, deviceId)
                attachTrafficDeltaHeaders(this, batch)
                if (activeRadarServerKey.isNotBlank()) {
                    setRequestProperty("X-Active-Server-Key", activeRadarServerKey)
                }
                if (activeRadarOptIn && activeRadarIspId.isNotBlank()) {
                    setRequestProperty("X-Isp-Id", activeRadarIspId)
                    setRequestProperty("X-Active-Route", activeRadarRouteKey)
                    setRequestProperty("X-Radar-Hash", computeRadarReporterHash())
                }
            }
            try {
                conn.responseCode
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
        }
    }

    private fun requestAuthedJson(
        method: String,
        path: String,
        sessionToken: String,
        deviceId: String,
        payload: JSONObject? = null
    ): JSONObject {
        val conn = ResilientDnsHttps.openConnection("$BASE_URL$path", 14000, 20000).apply {
            requestMethod = method
            setRequestProperty("Authorization", "Bearer $sessionToken")
            attachTelemetryHeaders(this, deviceId)
            if (payload != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (payload != null) {
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                if (code == 401 || code == 403) {
                    val (isKick, rFa, _) = parseExplicitServerKickJson(body)
                    if (isKick) throw SessionRevokedException(rFa)
                }
                throw IllegalStateException(extractError(body, code))
            }
            return JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }

    private fun parseSubUserItem(o: JSONObject): SubUserItem {
        val devObj = o.optJSONObject("active_device")
        val actDev = if (devObj != null) {
            SubUserActiveDevice(
                deviceCode = devObj.optString("device_code"),
                deviceModel = devObj.optString("device_model"),
                platform = devObj.optString("platform"),
                osVersion = devObj.optString("os_version"),
                appVersion = devObj.optString("app_version"),
                isOnlineNow = devObj.optBoolean("is_online_now", false)
            )
        } else null
        return SubUserItem(
            id = o.optInt("id"),
            username = o.optString("username"),
            note = o.optString("note"),
            quotaBytes = o.optLong("quota_bytes"),
            usedBytes = o.optLong("used_bytes"),
            androidBytes = o.optLong("android_bytes"),
            windowsBytes = o.optLong("windows_bytes"),
            connectedSeconds = o.optLong("connected_seconds"),
            isBlocked = o.optBoolean("is_blocked", false),
            adblockEnabled = o.optBoolean("adblock_enabled", false),
            familySafeEnabled = o.optBoolean("family_safe_enabled", false),
            activeDevice = actDev
        )
    }

    private fun parseSubUsersOverview(o: JSONObject): SubUsersOverview {
        val arr = o.optJSONArray("sub_users")
        val list = mutableListOf<SubUserItem>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                list.add(parseSubUserItem(arr.getJSONObject(i)))
            }
        }
        return SubUsersOverview(
            ok = o.optBoolean("ok", true),
            maxSubUsers = o.optInt("max_sub_users", 3),
            activeSubUsersCount = o.optInt("active_sub_users_count", list.size),
            isUnlimitedPlan = o.optBoolean("is_unlimited_plan", false),
            rawPlanTotalBytes = o.optLong("raw_plan_total_bytes"),
            rawPlanUsedBytes = o.optLong("raw_plan_used_bytes"),
            ownerEffectiveTotalBytes = o.optLong("owner_effective_total_bytes"),
            ownerPersonalUsedBytes = o.optLong("owner_personal_used_bytes"),
            allocatedToSubsBytes = o.optLong("allocated_to_subs_bytes"),
            deletedSubsUsedBytes = o.optLong("deleted_subs_used_bytes"),
            maxAllocatableNewBytes = o.optLong("max_allocatable_new_bytes"),
            subUsers = list
        )
    }

    suspend fun getSubUsers(sessionToken: String, deviceId: String): SubUsersOverview = withContext(Dispatchers.IO) {
        parseSubUsersOverview(requestAuthedJson("GET", "/api/v1/client/sub-users", sessionToken, deviceId))
    }

    suspend fun createSubUser(
        sessionToken: String,
        deviceId: String,
        username: String,
        password: String,
        quotaGb: Double,
        note: String,
        adblockEnabled: Boolean = false,
        familySafeEnabled: Boolean = false
    ): SubUsersOverview = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("username", username)
            .put("password", password)
            .put("quota_gb", quotaGb)
            .put("note", note)
            .put("adblock_enabled", adblockEnabled)
            .put("family_safe_enabled", familySafeEnabled)
        parseSubUsersOverview(requestAuthedJson("POST", "/api/v1/client/sub-users/create", sessionToken, deviceId, body))
    }

    suspend fun updateSubUser(
        sessionToken: String,
        deviceId: String,
        subId: Int,
        quotaGb: Double,
        password: String,
        note: String,
        adblockEnabled: Boolean = false,
        familySafeEnabled: Boolean = false
    ): SubUsersOverview = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("quota_gb", quotaGb)
            .put("password", password)
            .put("note", note)
            .put("adblock_enabled", adblockEnabled)
            .put("family_safe_enabled", familySafeEnabled)
        parseSubUsersOverview(requestAuthedJson("POST", "/api/v1/client/sub-users/$subId/update", sessionToken, deviceId, body))
    }

    suspend fun toggleBlockSubUser(sessionToken: String, deviceId: String, subId: Int): SubUsersOverview = withContext(Dispatchers.IO) {
        parseSubUsersOverview(requestAuthedJson("POST", "/api/v1/client/sub-users/$subId/toggle-block", sessionToken, deviceId))
    }

    suspend fun updateAccountCredentials(
        sessionToken: String,
        deviceId: String,
        currentPassword: String,
        newUsername: String,
        newPassword: String
    ): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("current_password", currentPassword)
            .put("new_username", newUsername.trim())
            .put("new_password", newPassword)
        val res = requestAuthedJson("POST", "/api/v1/client/account/credentials", sessionToken, deviceId, body)
        res.optString("app_username", newUsername.trim())
    }

    suspend fun logoutSubUserDevice(sessionToken: String, deviceId: String, subId: Int): SubUsersOverview = withContext(Dispatchers.IO) {
        parseSubUsersOverview(requestAuthedJson("POST", "/api/v1/client/sub-users/$subId/logout-device", sessionToken, deviceId))
    }

    suspend fun deleteSubUser(sessionToken: String, deviceId: String, subId: Int): SubUsersOverview = withContext(Dispatchers.IO) {
        parseSubUsersOverview(requestAuthedJson("DELETE", "/api/v1/client/sub-users/$subId", sessionToken, deviceId))
    }

    private fun parseCloudDevice(o: JSONObject?): CloudDeviceUsage? {
        if (o == null) return null
        return CloudDeviceUsage(
            deviceCode = o.optString("device_code"),
            platform = o.optString("platform", "android"),
            deviceModel = o.optString("device_model"),
            osVersion = o.optString("os_version"),
            downBytes = o.optLong("down_bytes"),
            upBytes = o.optLong("up_bytes"),
            totalBytes = o.optLong("total_bytes"),
            connectedSeconds = o.optLong("connected_seconds"),
            isOnlineNow = o.optBoolean("is_online_now", false),
            isCurrentDevice = o.optBoolean("is_current_device", false)
        )
    }

    private fun parsePlatformSplit(o: JSONObject?): CloudPlatformSplit {
        if (o == null) return CloudPlatformSplit()
        return CloudPlatformSplit(
            downBytes = o.optLong("down_bytes"),
            upBytes = o.optLong("up_bytes"),
            totalBytes = o.optLong("total_bytes"),
            connectedSeconds = o.optLong("connected_seconds")
        )
    }

    suspend fun getCloudUsageOverview(sessionToken: String, deviceId: String): CloudUsageOverview? = withContext(Dispatchers.IO) {
        if (sessionToken.isBlank()) return@withContext null
        try {
            val o = requestAuthedJson("GET", "/api/v1/client/usage-overview", sessionToken, deviceId)
            val platObj = o.optJSONObject("platforms")
            val grandObj = o.optJSONObject("grand_platforms")
            val myDevs = mutableListOf<CloudDeviceUsage>()
            val devArr = o.optJSONArray("my_devices")
            if (devArr != null) {
                for (i in 0 until devArr.length()) {
                    parseCloudDevice(devArr.optJSONObject(i))?.let { myDevs.add(it) }
                }
            }
            val subUsageList = mutableListOf<SubUserItem>()
            val subArr = o.optJSONArray("sub_users_usage")
            if (subArr != null) {
                for (i in 0 until subArr.length()) {
                    subUsageList.add(parseSubUserItem(subArr.getJSONObject(i)))
                }
            }
            CloudUsageOverview(
                ok = o.optBoolean("ok", true),
                isSubUser = o.optBoolean("is_sub_user", false),
                username = o.optString("username"),
                quotaBytes = o.optLong("quota_bytes"),
                usedBytes = o.optLong("used_bytes"),
                rawPlanTotalBytes = o.optLong("raw_plan_total_bytes"),
                rawPlanUsedBytes = o.optLong("raw_plan_used_bytes"),
                allocatedToSubsBytes = o.optLong("allocated_to_subs_bytes"),
                deletedSubsUsedBytes = o.optLong("deleted_subs_used_bytes"),
                maxSubUsers = o.optInt("max_sub_users", 0),
                thisDevice = parseCloudDevice(o.optJSONObject("this_device")),
                platforms = CloudPlatformsBundle(
                    android = parsePlatformSplit(platObj?.optJSONObject("android")),
                    windows = parsePlatformSplit(platObj?.optJSONObject("windows")),
                    combined = parsePlatformSplit(platObj?.optJSONObject("combined"))
                ),
                grandPlatforms = if (grandObj != null) {
                    CloudGrandPlatforms(
                        android = grandObj.optLong("android"),
                        windows = grandObj.optLong("windows"),
                        combined = grandObj.optLong("combined"),
                        connectedSeconds = grandObj.optLong("connected_seconds")
                    )
                } else null,
                myDevices = myDevs,
                subUsersUsage = subUsageList
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseIspHealthMap(o: JSONObject?): Map<String, com.seyyedvpn.client.core.IspHealthBadge> {
        val srvObj = o?.optJSONObject("servers") ?: return emptyMap()
        val out = LinkedHashMap<String, com.seyyedvpn.client.core.IspHealthBadge>()
        val keys = srvObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val item = srvObj.optJSONObject(k) ?: continue
            out[k] = com.seyyedvpn.client.core.IspHealthBadge(
                status = item.optString("status"),
                avgMs = item.optInt("avg_ms", 0),
                successRate = item.optDouble("success_rate", 0.0),
                samples = item.optInt("samples", 0),
                labelFa = item.optString("label_fa"),
                labelEn = item.optString("label_en")
            )
        }
        return out
    }

    suspend fun fetchIspHealth(sessionToken: String, deviceId: String, ispId: String): Map<String, com.seyyedvpn.client.core.IspHealthBadge>? = withContext(Dispatchers.IO) {
        if (sessionToken.isBlank() || ispId.isBlank()) return@withContext null
        try {
            val encoded = java.net.URLEncoder.encode(ispId, "UTF-8")
            val o = requestAuthedJson("GET", "/api/v1/client/isp-health?isp_id=$encoded", sessionToken, deviceId)
            val parsed = parseIspHealthMap(o)
            cachedIspHealthMap.clear()
            cachedIspHealthMap.putAll(parsed)
            parsed
        } catch (_: Exception) {
            null
        }
    }

    suspend fun submitIspProbes(
        sessionToken: String,
        deviceId: String,
        ispId: String,
        samples: List<Pair<String, Int>>
    ): Map<String, com.seyyedvpn.client.core.IspHealthBadge>? = withContext(Dispatchers.IO) {
        if (sessionToken.isBlank() || ispId.isBlank() || samples.isEmpty()) return@withContext null
        try {
            val arr = JSONArray()
            for ((k, ms) in samples.take(60)) {
                if (k.isBlank() || ms < 0) continue
                arr.put(JSONObject().put("server_key", k).put("latency_ms", ms))
            }
            if (arr.length() == 0) return@withContext null
            val payload = JSONObject().put("isp_id", ispId).put("samples", arr)
            val o = requestAuthedJson("POST", "/api/v1/client/isp-probes", sessionToken, deviceId, payload)
            val parsed = parseIspHealthMap(o)
            cachedIspHealthMap.clear()
            cachedIspHealthMap.putAll(parsed)
            parsed
        } catch (_: Exception) {
            null
        }
    }

    private fun parseRadarIspCard(o: JSONObject?): RadarIspCard? {
        if (o == null) return null
        val routesArr = o.optJSONArray("routes")
        val routes = ArrayList<RadarRouteStat>()
        if (routesArr != null) {
            for (i in 0 until routesArr.length()) {
                val r = routesArr.optJSONObject(i) ?: continue
                routes.add(
                    RadarRouteStat(
                        routeKey = r.optString("route_key"),
                        titleFa = r.optString("title_fa"),
                        titleEn = r.optString("title_en"),
                        okCount = r.optInt("ok_count", 0),
                        totalCount = r.optInt("total_count", 0),
                        uniqueDevices = r.optInt("unique_devices", 0),
                        onlineCount = r.optInt("online_count", 0),
                        successRate = r.optDouble("success_rate", 0.0),
                        avgMs = r.optInt("avg_ms", 0),
                        lastOkAt = r.optLong("last_ok_at", 0L),
                        lastOkFa = r.optString("last_ok_fa", "—"),
                        lastOkEn = r.optString("last_ok_en", "—"),
                        sufficient = r.optBoolean("sufficient", false),
                        recommended = r.optBoolean("recommended", false)
                    )
                )
            }
        }
        val linksArr = o.optJSONArray("active_links")
        val links = ArrayList<RadarActiveLink>()
        if (linksArr != null) {
            for (i in 0 until linksArr.length()) {
                val l = linksArr.optJSONObject(i) ?: continue
                links.add(
                    RadarActiveLink(
                        serverKey = l.optString("server_key"),
                        countryCode = l.optString("country_code", "GL"),
                        protocol = l.optString("protocol", "VLESS"),
                        nameFa = l.optString("name_fa"),
                        nameEn = l.optString("name_en"),
                        onlineCount = l.optInt("online_count", 0),
                        successRate = l.optDouble("success_rate", 0.0),
                        avgMs = l.optInt("avg_ms", 0),
                        trafficMultiplier = l.optDouble("traffic_multiplier", 1.0),
                        passedBytes = l.optLong("passed_bytes", 0L),
                        downBytes = l.optLong("down_bytes", 0L),
                        upBytes = l.optLong("up_bytes", 0L),
                        serverTotalBytes = l.optLong("server_total_bytes", 0L)
                    )
                )
            }
        }
        return RadarIspCard(
            ispId = o.optString("isp_id"),
            nameFa = o.optString("name_fa"),
            nameEn = o.optString("name_en"),
            category = o.optString("category", "broadband"),
            status = o.optString("status", "insufficient"),
            statusFa = o.optString("status_fa"),
            statusEn = o.optString("status_en"),
            score = o.optDouble("score", 0.0),
            successRate = o.optDouble("success_rate", 0.0),
            onlineCount = o.optInt("online_count", 0),
            sharePct = o.optDouble("share_pct", 0.0),
            connectedServersCount = o.optInt("connected_servers_count", 0),
            totalPassedBytes = o.optLong("total_passed_bytes", 0L),
            totalDownBytes = o.optLong("total_down_bytes", 0L),
            totalUpBytes = o.optLong("total_up_bytes", 0L),
            totalTests = o.optInt("total_tests", 0),
            recommendedRouteKey = o.optString("recommended_route_key"),
            recommendedRouteFa = o.optString("recommended_route_fa"),
            recommendedRouteEn = o.optString("recommended_route_en"),
            routes = routes,
            activeLinks = links
        )
    }

    suspend fun fetchRouteRadar(
        sessionToken: String,
        deviceId: String,
        ispId: String,
        window: String = "15m"
    ): RouteRadarResponse? = withContext(Dispatchers.IO) {
        if (sessionToken.isBlank()) return@withContext null
        try {
            val qIsp = java.net.URLEncoder.encode(ispId, "UTF-8")
            val qWin = java.net.URLEncoder.encode(window, "UTF-8")
            val o = requestAuthedJson("GET", "/api/v1/client/route-radar?isp_id=$qIsp&window=$qWin", sessionToken, deviceId)
            val othersArr = o.optJSONArray("other_isps")
            val others = ArrayList<RadarIspCard>()
            if (othersArr != null) {
                for (i in 0 until othersArr.length()) {
                    parseRadarIspCard(othersArr.optJSONObject(i))?.let { others.add(it) }
                }
            }
            RouteRadarResponse(
                ok = o.optBoolean("ok", true),
                window = o.optString("window", window),
                userIspId = o.optString("user_isp_id"),
                verdictFa = o.optString("verdict_fa"),
                verdictEn = o.optString("verdict_en"),
                totalOnline = o.optInt("total_online", 0),
                activeIspsCount = o.optInt("active_isps_count", 0),
                totalPassedBytes = o.optLong("total_passed_bytes", 0L),
                topIspId = o.optString("top_isp_id"),
                topIspFa = o.optString("top_isp_fa"),
                topIspEn = o.optString("top_isp_en"),
                topIspOnline = o.optInt("top_isp_online", 0),
                topIspSharePct = o.optDouble("top_isp_share_pct", 0.0),
                totalTests = o.optInt("total_tests", 0),
                userIsp = parseRadarIspCard(o.optJSONObject("user_isp")),
                otherIsps = others
            )
        } catch (_: Exception) {
            null
        }
    }

    suspend fun reportRouteRadar(
        sessionToken: String,
        deviceId: String,
        ispId: String,
        routeKey: String,
        isOk: Boolean,
        latencyMs: Int,
        serverKey: String = ""
    ) = withContext(Dispatchers.IO) {
        if (sessionToken.isBlank() || ispId.isBlank()) return@withContext
        try {
            val body = JSONObject()
                .put("isp_id", ispId)
                .put("route_key", routeKey)
                .put("reporter_hash", computeRadarReporterHash())
                .put("is_ok", isOk)
                .put("latency_ms", latencyMs.coerceAtLeast(0))
                .put("server_key", serverKey)
            requestAuthedJson("POST", "/api/v1/client/route-radar/report", sessionToken, deviceId, body)
        } catch (_: Exception) {
        }
    }

    suspend fun clearActiveRadarLink(sessionToken: String, deviceId: String) = withContext(Dispatchers.IO) {
        clearLocalRadarContext()
        if (sessionToken.isBlank()) return@withContext
        try {
            val body = JSONObject()
                .put("isp_id", "")
                .put("reporter_hash", computeRadarReporterHash())
                .put("disconnected", true)
            requestAuthedJson("POST", "/api/v1/client/route-radar/report", sessionToken, deviceId, body)
        } catch (_: Exception) {
        }
    }

    private fun putDeviceTelemetryFields(req: JSONObject, deviceId: String): JSONObject {
        return req
            .put("device_id", deviceId)
            .put("device_code", hardwareDeviceCode)
            .put("device_name", deviceName)
            .put("device_model", hardwareDeviceModel)
            .put("os_version", hardwareOsSummary)
            .put("app_version", cachedAppVerName.ifBlank { CURRENT_VERSION_NAME })
            .put("app_version_code", if (cachedAppVerCode > 0) cachedAppVerCode else CURRENT_VERSION_CODE)
            .put("platform", "android")
    }

    suspend fun login(username: String, password: String, deviceId: String): SyncPayloadResult = withContext(Dispatchers.IO) {
        val req = putDeviceTelemetryFields(
            JSONObject()
                .put("username", username)
                .put("password", password),
            deviceId
        )
        val obj = postJson("/api/v1/auth/login", req)
        parseSyncObject(obj, deviceId)
    }

    suspend fun checkUsernameAvailable(username: String) = withContext(Dispatchers.IO) {
        postJson("/api/v1/auth/check-username", JSONObject().put("username", username))
    }

    suspend fun inspectSub(subUrl: String): JSONObject = withContext(Dispatchers.IO) {
        postJson("/api/v1/auth/sub/inspect", JSONObject().put("sub_url", subUrl))
    }

    suspend fun completeSub(subUrl: String, mode: String, username: String, password: String, deviceId: String): SyncPayloadResult =
        withContext(Dispatchers.IO) {
            val req = putDeviceTelemetryFields(
                JSONObject()
                    .put("sub_url", subUrl)
                    .put("mode", mode)
                    .put("username", username)
                    .put("password", password),
                deviceId
            )
            val obj = postJson("/api/v1/auth/sub/complete", req)
            parseSyncObject(obj, deviceId)
        }

    suspend fun authCodeRaw(codeOrLink: String, username: String?, password: String?, deviceId: String): JSONObject =
        withContext(Dispatchers.IO) {
            val req = putDeviceTelemetryFields(
                JSONObject().put("code_or_link", codeOrLink),
                deviceId
            )
            if (!username.isNullOrBlank()) req.put("username", username)
            if (!password.isNullOrBlank()) req.put("password", password)
            postJson("/api/v1/auth/code", req)
        }

    suspend fun syncSession(sessionToken: String, deviceId: String, forceFresh: Boolean = true): SyncPayloadResult = withContext(Dispatchers.IO) {
        val conn = ResilientDnsHttps.openConnection("$BASE_URL/api/v1/client/sync", 15000, 25000).apply {
            requestMethod = "POST"
            setRequestProperty("Authorization", "Bearer $sessionToken")
            attachTelemetryHeaders(this, deviceId)
            setRequestProperty("X-Force-Refresh", if (forceFresh) "1" else "0")
            if (activeRadarServerKey.isNotBlank()) {
                setRequestProperty("X-Active-Server-Key", activeRadarServerKey)
                if (activeRadarOptIn) {
                    if (activeRadarIspId.isNotBlank()) {
                        setRequestProperty("X-Isp-Id", activeRadarIspId)
                    }
                    setRequestProperty("X-Active-Route", activeRadarRouteKey)
                    setRequestProperty("X-Radar-Hash", computeRadarReporterHash())
                }
            }
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                if (code == 401 || code == 403) {
                    val (isKick, rFa, _) = parseExplicitServerKickJson(body)
                    if (isKick) throw SessionRevokedException(rFa)
                }
                throw IllegalStateException(extractError(body, code))
            }
            parseSyncObject(JSONObject(body), deviceId)
        } finally {
            conn.disconnect()
        }
    }

    private fun openUpdateHttpConnection(
        urlStr: String,
        useProxy: Boolean,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): HttpURLConnection {
        return if (useProxy) {
            val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 10809))
            (URL(urlStr).openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
            }
        } else {
            if (urlStr.startsWith("https://", ignoreCase = true)) {
                ResilientDnsHttps.openConnection(urlStr, connectTimeoutMs, readTimeoutMs).apply {
                    instanceFollowRedirects = false
                }
            } else {
                (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    instanceFollowRedirects = false
                }
            }
        }
    }

    suspend fun probeUpdateSourceLatencyMs(
        url: String,
        isGithubSource: Boolean,
        vpnTunnelConnected: Boolean
    ): Int = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext -1
        val modes = if (isGithubSource && vpnTunnelConnected) {
            listOf(true, false)
        } else if (vpnTunnelConnected) {
            listOf(false, true)
        } else {
            listOf(false)
        }

        for (useProxy in modes) {
            try {
                val startNs = System.nanoTime()
                var curUrl = url.trim()
                var hops = 0
                while (hops < 5) {
                    val conn = openUpdateHttpConnection(curUrl, useProxy, 3800, 3800).apply {
                        requestMethod = "GET"
                        setRequestProperty("Range", "bytes=0-0")
                        setRequestProperty("User-Agent", "SeyyedVPN-Android/$CURRENT_VERSION_NAME")
                    }
                    try {
                        val code = conn.responseCode
                        if (code in listOf(301, 302, 303, 307, 308)) {
                            val loc = conn.getHeaderField("Location").orEmpty().trim()
                            if (loc.isBlank()) break
                            curUrl = if (loc.startsWith("http://", true) || loc.startsWith("https://", true)) loc
                            else URL(URL(curUrl), loc).toString()
                            hops++
                            continue
                        }
                        if (code in 200..299) {
                            val ms = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(1)
                            return@withContext ms
                        }
                        break
                    } finally {
                        conn.disconnect()
                    }
                }
            } catch (_: Exception) {
                // Try fallback transport mode
            }
        }
        -1
    }

    suspend fun downloadUpdateApk(
        downloadUrl: String,
        destFile: File,
        isGithubSource: Boolean = false,
        vpnTunnelConnected: Boolean = false,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long, speedMBps: Double) -> Unit
    ): File = withContext(Dispatchers.IO) {
        destFile.parentFile?.mkdirs()
        val tmpFile = File(destFile.parentFile, "${destFile.name}.part")

        val modes = if (isGithubSource && vpnTunnelConnected) {
            listOf(true, false)
        } else if (vpnTunnelConnected) {
            listOf(false, true)
        } else {
            listOf(false)
        }

        var lastErr: Exception? = null
        for (useProxy in modes) {
            try {
                if (tmpFile.exists()) tmpFile.delete()
                var currentUrl = downloadUrl.trim()
                var redirects = 0
                while (redirects < 6) {
                    val conn = openUpdateHttpConnection(currentUrl, useProxy, 15000, 60000).apply {
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "SeyyedVPN-Android/$CURRENT_VERSION_NAME")
                        setRequestProperty("Accept", "*/*")
                    }
                    try {
                        val code = conn.responseCode
                        if (code in listOf(301, 302, 303, 307, 308)) {
                            val loc = conn.getHeaderField("Location").orEmpty().trim()
                            if (loc.isBlank()) throw IllegalStateException("Redirect missing Location header")
                            currentUrl = if (loc.startsWith("http://", true) || loc.startsWith("https://", true)) {
                                loc
                            } else {
                                URL(URL(currentUrl), loc).toString()
                            }
                            redirects++
                            continue
                        }
                        if (code !in 200..299) {
                            throw IllegalStateException("HTTP $code while downloading update")
                        }

                        val totalBytes = conn.contentLengthLong
                        var downloaded = 0L
                        var lastReportMs = 0L
                        val startMs = System.currentTimeMillis()

                        conn.inputStream.use { input ->
                            tmpFile.outputStream().buffered(64 * 1024).use { out ->
                                val buf = ByteArray(32 * 1024)
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val read = input.read(buf)
                                    if (read <= 0) break
                                    out.write(buf, 0, read)
                                    downloaded += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastReportMs >= 85L) {
                                        lastReportMs = now
                                        val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                                        val spd = if (now - startMs > 120L) (downloaded / (1024.0 * 1024.0)) / elapsedSec else 0.0
                                        val pct = if (totalBytes > 0) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else -1
                                        onProgress(pct, downloaded, totalBytes, spd)
                                    }
                                }
                                out.flush()
                            }
                        }

                        if (downloaded < 500_000L || (totalBytes > 0L && downloaded < totalBytes)) {
                            tmpFile.delete()
                            throw IllegalStateException("فایل دانلودشده ناقص است؛ مجدداً تلاش کنید / Incomplete APK download")
                        }

                        // Verify APK ZIP magic header (PK\x03\x04) so HTML proxy pages are never passed to PackageInstaller
                        val hasZipMagic = try {
                            tmpFile.inputStream().use { ins ->
                                val hdr = ByteArray(4)
                                ins.read(hdr) == 4 &&
                                    hdr[0] == 0x50.toByte() &&
                                    hdr[1] == 0x4B.toByte() &&
                                    hdr[2] == 0x03.toByte() &&
                                    hdr[3] == 0x04.toByte()
                            }
                        } catch (_: Exception) {
                            false
                        }
                        if (!hasZipMagic) {
                            tmpFile.delete()
                            throw IllegalStateException("فایل دریافت‌شده معتبر نیست؛ مجدداً تلاش کنید / Invalid APK archive")
                        }

                        val totalSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
                        val finalSpd = (downloaded / (1024.0 * 1024.0)) / totalSec
                        onProgress(100, downloaded, if (totalBytes > 0) totalBytes else downloaded, finalSpd)
                        if (destFile.exists()) destFile.delete()
                        if (!tmpFile.renameTo(destFile)) {
                            tmpFile.copyTo(destFile, overwrite = true)
                            tmpFile.delete()
                        }
                        try {
                            destFile.setReadable(true, false)
                        } catch (_: Exception) {
                        }
                        return@withContext destFile
                    } finally {
                        conn.disconnect()
                    }
                }
                throw IllegalStateException("Too many redirects while downloading update")
            } catch (ce: kotlinx.coroutines.CancellationException) {
                try { if (tmpFile.exists()) tmpFile.delete() } catch (_: Exception) {}
                throw ce
            } catch (e: Exception) {
                lastErr = e
                try { if (tmpFile.exists()) tmpFile.delete() } catch (_: Exception) {}
            }
        }
        throw (lastErr ?: IllegalStateException("Could not download update APK"))
    }

    fun getInstalledVersionCode(context: Context): Int {
        return try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode.toInt()
            else @Suppress("DEPRECATION") pi.versionCode
        } catch (_: Exception) {
            CURRENT_VERSION_CODE
        }
    }

    fun getInstalledVersionName(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: CURRENT_VERSION_NAME
        } catch (_: Exception) {
            CURRENT_VERSION_NAME
        }
    }

    suspend fun checkUpdate(context: Context? = null, vpnTunnelConnected: Boolean = false): UpdateCheckInfo? = withContext(Dispatchers.IO) {
        val verCode = if (context != null) getInstalledVersionCode(context) else CURRENT_VERSION_CODE
        try {
            val conn = ResilientDnsHttps.openConnection(
                "$BASE_URL/api/v1/client/update-check?platform=android&version_code=$verCode",
                10000,
                10000
            ).apply {
                requestMethod = "GET"
            }
            try {
                if (conn.responseCode in 200..299) {
                    val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    return@withContext UpdateCheckInfo(
                        hasUpdate = o.optBoolean("has_update", false),
                        isForce = o.optBoolean("is_force", false),
                        versionName = o.optString("version_name"),
                        versionCode = o.optInt("version_code"),
                        downloadUrl = o.optString("download_url"),
                        githubDownloadUrl = o.optString("github_download_url"),
                        changelogFa = o.optString("changelog_fa"),
                        changelogEn = o.optString("changelog_en"),
                        announcements = parseAnnouncements(o.optJSONArray("announcements"))
                    )
                }
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            // Fall through to GitHub Releases API backup check
        }

        val modes = if (vpnTunnelConnected) listOf(true, false) else listOf(false)
        for (useProxy in modes) {
            try {
                val conn = openUpdateHttpConnection(
                    "https://api.github.com/repos/Mowjiii/SeyyedVPN/releases/latest",
                    useProxy,
                    9000,
                    10000
                ).apply {
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "SeyyedVPN-Android/$CURRENT_VERSION_NAME")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                try {
                    if (conn.responseCode !in 200..299) continue
                    val root = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val tag = root.optString("tag_name").trim()
                    val vName = tag.trimStart('v', 'V')
                    var parsedCode = 0
                    var arm64Gh = ""
                    val assets = root.optJSONArray("assets")
                    if (assets != null) {
                        val codeRegex = Regex("-code(\\d+)\\.")
                        for (i in 0 until assets.length()) {
                            val a = assets.getJSONObject(i)
                            val name = a.optString("name")
                            val dl = a.optString("browser_download_url")
                            val m = codeRegex.find(name)
                            if (m != null) {
                                val c = m.groupValues[1].toIntOrNull() ?: 0
                                if (c > parsedCode) parsedCode = c
                            }
                            if (name.contains("arm64", ignoreCase = true) && name.endsWith(".apk", ignoreCase = true)) {
                                arm64Gh = dl
                            }
                        }
                    }
                    if (parsedCode <= verCode) {
                        return@withContext UpdateCheckInfo(hasUpdate = false)
                    }
                    val body = root.optString("body").trim()
                    return@withContext UpdateCheckInfo(
                        hasUpdate = true,
                        isForce = false,
                        versionName = vName,
                        versionCode = parsedCode,
                        downloadUrl = "$BASE_URL/downloads/SeyyedVPN-android-v$vName-code$parsedCode.apk",
                        githubDownloadUrl = arm64Gh,
                        changelogFa = body.ifBlank { "نسخه جدید v$vName از مخزن گیت‌هاب در دسترس است." },
                        changelogEn = body.ifBlank { "New release v$vName is available on GitHub." }
                    )
                } finally {
                    conn.disconnect()
                }
            } catch (_: Exception) {
            }
        }
        null
    }

    fun parseSyncObject(obj: JSONObject, deviceId: String): SyncPayloadResult {
        val tok = obj.optString("session_token")
        val accObj = obj.getJSONObject("account")
        val isSub = accObj.optBoolean("is_sub_user", false)
        val acc = AccountQuota(
            appUsername = accObj.optString("app_username"),
            pgUsername = accObj.optString("pg_username"),
            status = accObj.optString("status", "active"),
            usedBytes = accObj.optLong("used_bytes"),
            totalBytes = accObj.optLong("total_bytes"),
            expireUnix = accObj.optLong("expire_unix"),
            maxDevices = accObj.optInt("max_devices", 3),
            isSubUser = isSub,
            canManageSubUsers = accObj.optBoolean("can_manage_sub_users", !isSub),
            maxSubUsers = accObj.optInt("max_sub_users", 3),
            activeSubUsersCount = accObj.optInt("active_sub_users_count", 0),
            allocatedToSubsBytes = accObj.optLong("allocated_to_subs_bytes", 0L),
            deletedSubsUsedBytes = accObj.optLong("deleted_subs_used_bytes", 0L),
            rawPlanTotalBytes = accObj.optLong("raw_plan_total_bytes", 0L),
            rawPlanUsedBytes = accObj.optLong("raw_plan_used_bytes", 0L),
            adblockEnabled = accObj.optBoolean("adblock_enabled", false),
            familySafeEnabled = accObj.optBoolean("family_safe_enabled", false),
            subUrl = accObj.optString("sub_url", "")
        )
        val enc = obj.optString("encrypted_payload")
        val profiles = decryptAndParseProfiles(enc, tok, deviceId)
        val anns = parseAnnouncements(obj.optJSONArray("announcements"))
        val rev = obj.optLong("servers_rev", 0L)
        markQuotaSynced(com.seyyedvpn.client.service.VpnStateBus.snapshot.value.sessionBytes)
        return SyncPayloadResult(tok, acc, profiles, anns, rev)
    }

    private fun decryptAndParseProfiles(encryptedB64: String, sessionToken: String, deviceId: String): List<ServerProfile> {
        if (encryptedB64.isBlank()) return emptyList()
        val keyBytes = MessageDigest.getInstance("SHA-256")
            .digest("$PEPPER:$sessionToken:$deviceId".toByteArray(Charsets.UTF_8))
        val blob = Base64.decode(encryptedB64, Base64.DEFAULT)
        if (blob.size < 28) return emptyList()

        val nonce = blob.copyOfRange(0, 12)
        val ctAndTag = blob.copyOfRange(12, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonce))
        val plainJson = String(cipher.doFinal(ctAndTag), Charsets.UTF_8)

        val rootObj = JSONObject(plainJson)
        val arr = rootObj.optJSONArray("links") ?: return emptyList()
        val metaArr = rootObj.optJSONArray("servers_meta")
        val outList = mutableListOf<ServerProfile>()

        for (i in 0 until arr.length()) {
            val lnk = arr.optString(i)
            if (lnk.isBlank()) continue
            val meta = metaArr?.optJSONObject(i)
            val parsed = V2RayLinkParser.parseInput(lnk, "SeyyedVPN", "MAIN_ACCOUNT")
            for (p in parsed.profiles) {
                if (meta != null) {
                    val sk = meta.optString("server_key").trim()
                    if (sk.isNotEmpty()) p.serverKey = sk
                    val cc = meta.optString("country_code").trim().uppercase()
                    if (cc.isNotEmpty()) {
                        p.adminCountryCode = cc
                        p.countryCode = cc
                    }
                    p.customNameFa = meta.optString("name_fa").trim()
                    p.customNameEn = meta.optString("name_en").trim()
                    p.cityFa = meta.optString("city_fa").trim()
                    p.cityEn = meta.optString("city_en").trim()
                    p.resolvedIp = meta.optString("resolved_ip").trim()
                    val tm = meta.optDouble("traffic_multiplier", 1.0)
                    p.trafficMultiplier = if (!tm.isNaN() && tm >= 0.0) tm else 1.0
                }
                p.rawUri = "" // Wipe raw link so it can never be extracted
                outList.add(p)
            }
        }
        return outList
    }

    suspend fun lookupGeoIpCities(hosts: List<String>): Map<String, Triple<String, String, String>> = withContext(Dispatchers.IO) {
        val clean = hosts.map { it.trim().trim('[', ']').lowercase() }.filter { it.isNotEmpty() && it.length <= 180 }.distinct().take(50)
        if (clean.isEmpty()) return@withContext emptyMap()
        try {
            val arr = JSONArray()
            clean.forEach { arr.put(it) }
            val resp = postJson("/api/v1/client/geoip-cities", JSONObject().put("hosts", arr))
            val citiesObj = resp.optJSONObject("cities") ?: return@withContext emptyMap()
            val out = HashMap<String, Triple<String, String, String>>()
            val it = citiesObj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val o = citiesObj.optJSONObject(k) ?: continue
                val cfa = o.optString("city_fa").trim()
                val cen = o.optString("city_en").trim()
                val ip = o.optString("ip").trim()
                if (cfa.isNotEmpty() || cen.isNotEmpty()) {
                    out[k.lowercase()] = Triple(cfa, cen, ip)
                }
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun parseAnnouncements(arr: JSONArray?): List<AnnouncementItem> {
        val list = mutableListOf<AnnouncementItem>()
        if (arr == null) return list
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(
                AnnouncementItem(
                    id = o.optInt("id"),
                    titleFa = o.optString("title_fa"),
                    titleEn = o.optString("title_en"),
                    bodyFa = o.optString("body_fa"),
                    bodyEn = o.optString("body_en")
                )
            )
        }
        return list
    }

    private fun postJson(path: String, payload: JSONObject): JSONObject {
        var lastErr: Exception? = null
        for (attempt in 0..1) {
            val conn = ResilientDnsHttps.openConnection("$BASE_URL$path", 15000, 25000).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            try {
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) throw IllegalStateException(extractError(body, code))
                return JSONObject(body)
            } catch (e: java.net.SocketTimeoutException) {
                lastErr = e
                if (attempt == 1) {
                    throw IllegalStateException("پاسخ سرور با تأخیر مواجه شد؛ لطفاً مجدداً تلاش کنید / Server timed out, please retry")
                }
            } finally {
                conn.disconnect()
            }
        }
        throw (lastErr ?: IllegalStateException("Connection error"))
    }

    private fun extractError(body: String, code: Int): String {
        return try {
            JSONObject(body).optString("detail").ifBlank { "HTTP $code" }
        } catch (_: Exception) {
            "خطای ارتباط با سرور (کد $code)"
        }
    }
}

object SubscriptionFetcher {
    suspend fun fetch(sub: SubscriptionItem): List<ServerProfile> = withContext(Dispatchers.IO) {
        val conn = ResilientDnsHttps.openConnection(sub.url, 15000, 15000).apply {
            requestMethod = "GET"
            setRequestProperty("User-Agent", "v2rayNG/1.9.30")
            setRequestProperty("Accept", "*/*")
        }

        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")

            val userInfo = conn.getHeaderField("subscription-userinfo") ?: conn.getHeaderField("Subscription-Userinfo")
            if (!userInfo.isNullOrBlank()) {
                for (part in userInfo.split(';')) {
                    val eq = part.indexOf('=')
                    if (eq <= 0) continue
                    val k = part.substring(0, eq).trim().lowercase()
                    val v = part.substring(eq + 1).trim().substringBefore('.').toLongOrNull() ?: continue
                    when (k) {
                        "upload" -> sub.uploadBytes = v
                        "download" -> sub.downloadBytes = v
                        "total" -> sub.totalBytes = v
                        "expire" -> sub.expireUnix = v
                    }
                }
            }

            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val parsed = V2RayLinkParser.parseInput(body, sub.name, sub.id)
            parsed.profiles.forEach { it.rawUri = "" } // Lock external sub servers too
            sub.serverCount = parsed.profiles.size
            sub.lastUpdatedMs = System.currentTimeMillis()
            parsed.profiles
        } finally {
            conn.disconnect()
        }
    }
}

data class DirectIpIspResult(
    val ip: String,
    val ispId: String = "",
    val ispNameFa: String = "",
    val ispNameEn: String = ""
)

object NetworkTester {
    private val pingReferences = PingReferenceSelector()
    @Volatile private var networkLookup: InternetProviderLookup? = null

    internal fun initializeNetwork(context: Context) {
        if (networkLookup == null) networkLookup = InternetProviderLookup(context.applicationContext)
    }

    internal fun physicalNetworkKey(): Long? = runCatching {
        networkLookup?.physicalNetwork()?.networkHandle
    }.getOrNull()
    private const val CF_DOWN_URL = "https://speed.cloudflare.com/__down?bytes=16000000"
    private const val CF_UP_URL = "https://speed.cloudflare.com/__up"

    private val speedTestMutex = Mutex()
    private var sharedSpeedCtrl: CoreController? = null

    private fun createFreshSpeedController(): CoreController {
        val cb = object : CoreCallbackHandler {
            override fun startup(): Long = 0L
            override fun shutdown(): Long = 0L
            override fun onEmitStatus(code: Long, msg: String?): Long = 0L
        }
        return Libv2ray.newCoreController(cb)
    }

    private fun getOrCreateSpeedController(): CoreController {
        var ctrl = sharedSpeedCtrl
        if (ctrl == null) {
            ctrl = createFreshSpeedController()
            sharedSpeedCtrl = ctrl
        }
        return ctrl
    }

    /**
     * Measures TRUE V2Ray 1-RTT tunnel HTTP 204 latency (Real Delay matching v2rayN!)
     * using a fresh batch multi-inbound CoreController + immediate per-server streaming probes.
     */
    // Match the VPN bootstrap path. Keep the original hostname for SNI and HTTP Host.
    private fun pingHost(address: String): Pair<String, String>? {
        val host = address.trim().trim('[', ']')
        if (host.isEmpty() || ResilientDnsHttps.isLiteralIp(host)) return null
        return ResilientDnsHttps.resolveServerBootstrapIp(host)?.let { host to it }
    }

    private suspend fun pingHosts(profiles: List<ServerProfile>): Map<String, String> = coroutineScope {
        val limit = Semaphore(8)
        profiles.map { it.address }.distinct().map { address ->
            async(Dispatchers.IO) { limit.withPermit { pingHost(address) } }
        }.awaitAll().filterNotNull().toMap()
    }

    suspend fun pingAll(
        profiles: List<ServerProfile>,
        @Suppress("UNUSED_PARAMETER") settings: AppSettings = AppSettings(),
        onEachDone: (ServerProfile) -> Unit
    ) {
        if (profiles.isEmpty()) return
        profiles.forEach { it.latencyMs = -2 }

        speedTestMutex.withLock {
            withContext(Dispatchers.IO) {
                val sudokuProfiles = profiles.filter {
                    it.address.isNotBlank() && (
                        it.protocol.equals("sudoku", ignoreCase = true) ||
                            it.protocol.equals("ssh", ignoreCase = true) ||
                            it.protocol.equals("aether", ignoreCase = true)
                        )
                }
                val valid = profiles.filter {
                    it.address.isNotBlank() &&
                        !it.protocol.equals("sudoku", ignoreCase = true) &&
                        !it.protocol.equals("ssh", ignoreCase = true) &&
                        !it.protocol.equals("aether", ignoreCase = true)
                }
                val invalid = profiles.filter { it.address.isBlank() }
                for (inv in invalid) {
                    inv.latencyMs = 0
                    withContext(Dispatchers.Main) { onEachDone(inv) }
                }
                // Run Aether/SSH/Sudoku probes and Xray batch probes in parallel for ultra-fast ping
                coroutineScope {
                    val directJobs = sudokuProfiles.map { sp ->
                        async(Dispatchers.IO) {
                            sp.latencyMs = try {
                                val t0 = SystemClock.elapsedRealtime()
                                val targetHost = sp.address.trim().ifBlank { "162.159.198.1" }
                                val targetPort = if (sp.protocol.equals("aether", true) && sp.port !in listOf(80, 443, 2053, 2083, 2087, 2096, 8443)) 443 else sp.port
                                Socket().use { sock ->
                                    sock.connect(InetSocketAddress(targetHost, targetPort), 1200)
                                }
                                maxOf(1, (SystemClock.elapsedRealtime() - t0).toInt())
                            } catch (_: Exception) {
                                if (sp.protocol.equals("aether", true)) {
                                    try {
                                        val t1 = SystemClock.elapsedRealtime()
                                        Socket().use { sock2 ->
                                            sock2.connect(InetSocketAddress("162.159.198.2", 443), 900)
                                        }
                                        maxOf(1, (SystemClock.elapsedRealtime() - t1).toInt())
                                    } catch (_: Exception) {
                                        0
                                    }
                                } else {
                                    0
                                }
                            }
                            withContext(Dispatchers.Main) { onEachDone(sp) }
                        }
                    }

                    if (valid.isNotEmpty()) {
                        val items = valid.map { it to allocateFreePort() }
                        val ctrl = createFreshSpeedController()
                        var startedBatch = false

                        try {
                            val batchCfg = XrayConfigBuilder.buildBatchPingConfig(items, pingHosts(valid))
                            ctrl.startLoop(batchCfg, 0)
                            startedBatch = ctrl.isRunning && waitForLocalPort(items[0].second, 1200L)

                            if (startedBatch) {
                                val network = physicalNetworkKey()
                                // XHTTP cold starts can block each other on a shared edge.
                                // Retry only failed routes after the first wave has drained.
                                val sem = Semaphore(5)
                                suspend fun probe(profile: ServerProfile, port: Int, budget: Int): Int {
                                    val session = openWarmSslTunnelSession(profile, port, budget, network) ?: return 0
                                    return try {
                                        probeRttsOnOpenSession(session, sampleCount = 1).minOrNull() ?: session.warmMs
                                    } finally { session.close() }
                                }
                                items.map { (profile, port) ->
                                    async(Dispatchers.IO) {
                                        sem.withPermit {
                                            val ms = probe(profile, port, 10000)
                                            if (ms > 0 || !profile.network.equals("xhttp", true)) {
                                                profile.latencyMs = ms
                                                withContext(Dispatchers.Main) { onEachDone(profile) }
                                            }
                                        }
                                    }
                                }.awaitAll()
                                val retrySlots = Semaphore(2)
                                items.filter { it.first.latencyMs == -2 }.map { (profile, port) ->
                                    async(Dispatchers.IO) {
                                        retrySlots.withPermit {
                                            profile.latencyMs = probe(profile, port, 15000)
                                            withContext(Dispatchers.Main) { onEachDone(profile) }
                                        }
                                    }
                                }.awaitAll()
                            } else {
                                val fallbackSem = Semaphore(6)
                                valid.map { p ->
                                    async(Dispatchers.IO) {
                                        fallbackSem.withPermit {
                                            coroutineContext.ensureActive()
                                            val singleCtrl = createFreshSpeedController()
                                            p.latencyMs = measureSingleProfileFallbackLocked(singleCtrl, p)
                                            withContext(Dispatchers.Main) { onEachDone(p) }
                                        }
                                    }
                                }.awaitAll()
                            }
                        } finally {
                            try {
                                if (ctrl.isRunning) ctrl.stopLoop()
                            } catch (_: Exception) {}
                            for (p in valid) {
                                if (p.latencyMs == -2) {
                                    p.latencyMs = 0
                                    withContext(Dispatchers.Main) { onEachDone(p) }
                                }
                            }
                        }
                    }

                    directJobs.awaitAll()
                }
            }
        }
    }

    suspend fun pingOne(profile: ServerProfile, @Suppress("UNUSED_PARAMETER") settings: AppSettings = AppSettings()): Int =
        speedTestMutex.withLock {
            withContext(Dispatchers.IO) {
                if (profile.address.isBlank()) {
                    profile.latencyMs = 0
                    return@withContext 0
                }
                if (profile.protocol.equals("sudoku", ignoreCase = true) ||
                    profile.protocol.equals("ssh", ignoreCase = true) ||
                    profile.protocol.equals("aether", ignoreCase = true)
                ) {
                    val ms = try {
                        val t0 = SystemClock.elapsedRealtime()
                        val targetHost = profile.address.trim().ifBlank { "162.159.198.1" }
                        val targetPort = if (profile.protocol.equals("aether", true) && profile.port !in listOf(80, 443, 2053, 2083, 2087, 2096, 8443)) 443 else profile.port
                        Socket().use { sock ->
                            sock.connect(InetSocketAddress(targetHost, targetPort), 2800)
                        }
                        maxOf(1, (SystemClock.elapsedRealtime() - t0).toInt())
                    } catch (_: Exception) {
                        if (profile.protocol.equals("aether", true)) {
                            try {
                                val t1 = SystemClock.elapsedRealtime()
                                Socket().use { sock2 ->
                                    sock2.connect(InetSocketAddress("162.159.198.2", 443), 2400)
                                }
                                maxOf(1, (SystemClock.elapsedRealtime() - t1).toInt())
                            } catch (_: Exception) {
                                0
                            }
                        } else {
                            0
                        }
                    }
                    profile.latencyMs = ms
                    return@withContext ms
                }
                val ctrl = createFreshSpeedController()
                val ms = measureSingleProfileFallbackLocked(ctrl, profile)
                profile.latencyMs = ms
                ms
            }
        }

    private fun measureSingleProfileFallbackLocked(ctrl: CoreController, profile: ServerProfile): Int {
        val port = allocateFreePort()
        return try {
            try {
                if (ctrl.isRunning) ctrl.stopLoop()
            } catch (_: Exception) {}
            val hosts = pingHost(profile.address)?.let { mapOf(it) }.orEmpty()
            val cfg = XrayConfigBuilder.buildMinimalTestConfig(profile, httpPort = port, hosts = hosts)
            ctrl.startLoop(cfg, 0)
            if (!ctrl.isRunning || !waitForLocalPort(port, 800L)) return 0
            measureWarmTunnelHttp204(port, 10000)
        } catch (_: Exception) {
            0
        } finally {
            try {
                if (ctrl.isRunning) ctrl.stopLoop()
            } catch (_: Exception) {}
        }
    }

    private fun allocateFreePort(): Int {
        return ServerSocket(0).use { it.localPort }
    }

    private fun waitForLocalPort(port: Int, maxWaitMs: Long = 900L): Boolean {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            try {
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", port), 100)
                    return true
                }
            } catch (_: Exception) {
                try { Thread.sleep(20) } catch (_: InterruptedException) { break }
            }
        }
        return false
    }

    private class WarmSslTunnelSession(
        val profile: ServerProfile,
        val socket: SSLSocket,
        val request: ByteArray,
        val warmMs: Int
    ) {
        fun close() {
            try { socket.close() } catch (_: IOException) {}
        }
    }

    private fun openWarmSslTunnelSession(
        profile: ServerProfile, proxyPort: Int, timeoutMs: Int, network: Long? = physicalNetworkKey()
    ): WarmSslTunnelSession? = pingReferences.find(network, timeoutMs) { reference, budget ->
        tryWarmReference(profile, proxyPort, URL(reference), budget)
    }

    private fun tryWarmReference(
        profile: ServerProfile, proxyPort: Int, reference: URL, budget: Int
    ): WarmSslTunnelSession? {
        val host = reference.host
        val started = SystemClock.elapsedRealtime()
        val deadline = started + budget
        fun remaining(): Int {
            val left = deadline - SystemClock.elapsedRealtime()
            if (left <= 0) throw SocketTimeoutException()
            return left.toInt()
        }

        val raw = Socket()
        var ssl: SSLSocket? = null
        var keepSocket = false
        try {
            raw.tcpNoDelay = true
            raw.connect(InetSocketAddress("127.0.0.1", proxyPort), remaining())
            raw.soTimeout = remaining()
            val connect = "CONNECT $host:443 HTTP/1.1\r\nHost: $host:443\r\nProxy-Connection: keep-alive\r\n\r\n"
            raw.getOutputStream().apply {
                write(connect.toByteArray(Charsets.US_ASCII))
                flush()
            }
            if (readHttpStatus(raw, deadline) !in 200..299) return null

            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val tunnel = factory.createSocket(raw, host, 443, true) as SSLSocket
            ssl = tunnel
            tunnel.soTimeout = remaining()
            tunnel.startHandshake()
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, tunnel.session)) return null

            val request = ("GET ${reference.file} HTTP/1.1\r\nHost: $host\r\n" +
                "Connection: keep-alive\r\n\r\n").toByteArray(Charsets.US_ASCII)
            tunnel.getOutputStream().apply {
                write(request)
                flush()
            }
            if (readHttpStatus(tunnel, deadline) != HttpURLConnection.HTTP_NO_CONTENT) return null

            keepSocket = true
            val warmMs = (SystemClock.elapsedRealtime() - started).toInt().coerceAtLeast(1)
            return WarmSslTunnelSession(profile, tunnel, request, warmMs)
        } catch (_: IOException) {
            return null
        } finally {
            if (!keepSocket) {
                try { ssl?.close() } catch (_: IOException) {}
                try { raw.close() } catch (_: IOException) {}
            }
        }
    }

    private fun probeRttsOnOpenSession(session: WarmSslTunnelSession, sampleCount: Int): List<Int> {
        val results = mutableListOf<Int>()
        try {
            val socket = session.socket
            val out = socket.getOutputStream()
            for (i in 0 until sampleCount) {
                val started = SystemClock.elapsedRealtime()
                out.write(session.request)
                out.flush()
                if (readHttpStatus(socket, started + 1400) != HttpURLConnection.HTTP_NO_CONTENT) break
                results.add((SystemClock.elapsedRealtime() - started).toInt().coerceAtLeast(1))
            }
        } catch (_: IOException) {
        }
        return results
    }

    fun sampleWarmHttp204ViaLocalProxy(proxyPort: Int, sampleCount: Int = 2, timeoutMs: Int = 5600): List<Int> {
        val session = openWarmSslTunnelSession(ServerProfile(), proxyPort, timeoutMs) ?: return emptyList()
        return try {
            probeRttsOnOpenSession(session, sampleCount).ifEmpty { listOf(session.warmMs) }
        } finally {
            session.close()
        }
    }

    fun measureWarmTunnelHttp204(proxyPort: Int, timeoutMs: Int = 5600): Int {
        val samples = sampleWarmHttp204ViaLocalProxy(proxyPort, sampleCount = 2, timeoutMs = timeoutMs)
        return samples.minOrNull() ?: 0
    }

    private fun readHttpStatus(socket: Socket, deadline: Long): Int {
        val input = socket.getInputStream()
        val sb = StringBuilder(160)
        var state = 0
        var lastTimeout = 0
        while (sb.length < 8192) {
            val left = deadline - SystemClock.elapsedRealtime()
            if (left <= 0) throw SocketTimeoutException()
            if (lastTimeout == 0 || lastTimeout - left >= 25) {
                lastTimeout = left.toInt()
                socket.soTimeout = lastTimeout
            }
            val b = input.read()
            if (b < 0) break
            val ch = b.toChar()
            sb.append(ch)
            state = when {
                state == 0 && ch == '\r' -> 1
                state == 1 && ch == '\n' -> 2
                state == 2 && ch == '\r' -> 3
                state == 3 && ch == '\n' -> 4
                ch == '\r' -> 1
                else -> 0
            }
            if (state == 4) break
        }
        if (state != 4) return 0
        return sb.toString().substringBefore("\r\n").split(' ').getOrNull(1)?.toIntOrNull() ?: 0
    }

    /**
     * Ookla-style 3-phase real-world tunnel Speed Test:
     * 1) Ping & Jitter (keep-alive HTTP 204 RTT sampling)
     * 2) Download (Cloudflare Anycast Edge with 64KB warm-up discard + backend fallback)
     * 3) Upload (Server-acknowledged micro-batches so local proxy RAM buffering NEVER inflates speed!)
     * Reuses a single shared CoreController + minimal routing-free config so batch tests NEVER crash/OOM!
     */
    suspend fun runSpeedTest(
        profile: ServerProfile,
        settings: AppSettings,
        useActiveHttpProxy: Boolean,
        onProgress: (phase: String, downMBps: Double, upMBps: Double) -> Unit
    ): Pair<Double, Double> = speedTestMutex.withLock {
        withContext(Dispatchers.IO) {
            var ctrl: CoreController? = null
            var proxyPort = 10809

            try {
                if (!useActiveHttpProxy) {
                    if (profile.protocol.equals("aether", ignoreCase = true) ||
                        profile.protocol.equals("ssh", ignoreCase = true) ||
                        profile.protocol.equals("sudoku", ignoreCase = true)
                    ) {
                        val tcpMs = try {
                            val t0 = SystemClock.elapsedRealtime()
                            val targetHost = profile.address.trim().ifBlank { "162.159.198.1" }
                            val targetPort = if (profile.protocol.equals("aether", true) && profile.port !in listOf(80, 443, 2053, 2083, 2087, 2096, 8443)) 443 else profile.port
                            Socket().use { it.connect(InetSocketAddress(targetHost, targetPort), 2200) }
                            maxOf(1, (SystemClock.elapsedRealtime() - t0).toInt())
                        } catch (_: Exception) {
                            0
                        }
                        profile.latencyMs = tcpMs
                        return@withContext (0.0 to 0.0)
                    }
                    val tempHttp = allocateFreePort()
                    proxyPort = tempHttp
                    val cfgJson = XrayConfigBuilder.buildMinimalTestConfig(
                        profile = profile,
                        httpPort = tempHttp,
                        hosts = pingHost(profile.address)?.let { mapOf(it) }.orEmpty()
                    )
                    ctrl = getOrCreateSpeedController()
                    try {
                        if (ctrl.isRunning) ctrl.stopLoop()
                    } catch (_: Exception) {}

                    ctrl.startLoop(cfgJson, 0)
                    if (!ctrl.isRunning || !waitForLocalPort(tempHttp)) {
                        profile.latencyMs = 0
                        return@withContext (0.0 to 0.0)
                    }
                }

                val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort))

                // =========================================================================
                // PHASE 1: REAL PING & JITTER (Persistent warm tunnel HTTP 204 RTT samples)
                // =========================================================================
                withContext(Dispatchers.Main) { onProgress("ping", 0.0, 0.0) }
                val rttSamples = sampleWarmHttp204ViaLocalProxy(proxyPort, sampleCount = 5, timeoutMs = 5800)
                if (rttSamples.isEmpty()) {
                    profile.latencyMs = 0
                    return@withContext (0.0 to 0.0)
                }

                if (rttSamples.size >= 2) {
                    val sorted = rttSamples.sorted()
                    profile.latencyMs = sorted[sorted.size / 2]
                    var diffSum = 0.0
                    for (i in 1 until rttSamples.size) {
                        diffSum += kotlin.math.abs(rttSamples[i] - rttSamples[i - 1])
                    }
                    profile.jitterMs = (diffSum / (rttSamples.size - 1)).toInt().coerceAtLeast(1)
                } else {
                    profile.latencyMs = rttSamples[0]
                    profile.jitterMs = 1
                }

                withContext(Dispatchers.Main) { onProgress("ping", 0.0, 0.0) }
                coroutineContext.ensureActive()

                // =========================================================================
                // PHASE 2: REAL DOWNLOAD SPEED (Cloudflare Anycast Edge -> Backend Fallback)
                // =========================================================================
                var downMBps = 0.0
                withContext(Dispatchers.Main) { onProgress("down", 0.0, 0.0) }

                val downEndpoints = listOf(
                    CF_DOWN_URL,
                    "${BackendApi.BASE_URL}/api/v1/speedtest/down?bytes_count=12000000"
                )

                for (dlUrl in downEndpoints) {
                    coroutineContext.ensureActive()
                    val dlConn = (URL(dlUrl).openConnection(proxy) as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 4500
                        readTimeout = 4500
                        useCaches = false
                        setRequestProperty("Accept-Encoding", "identity")
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) SeyyedVPN/2.5")
                    }
                    try {
                        val tTotalStart = System.currentTimeMillis()
                        if (dlConn.responseCode in 200..299) {
                            val buf = ByteArray(32768)
                            val warmDiscard = 65536L // 64 KB warm-up discard
                            var warmRead = 0L
                            var measuredBytes = 0L
                            var tDlStart = 0L
                            var lastUi = 0L

                            dlConn.inputStream.use { input ->
                                while (true) {
                                    coroutineContext.ensureActive()
                                    if (System.currentTimeMillis() - tTotalStart >= 6200L) break
                                    val r = input.read(buf)
                                    if (r <= 0) break

                                    if (warmRead < warmDiscard) {
                                        warmRead += r
                                        if (warmRead >= warmDiscard) {
                                            measuredBytes = warmRead - warmDiscard
                                            tDlStart = System.currentTimeMillis()
                                        }
                                        continue
                                    }

                                    measuredBytes += r
                                    val now = System.currentTimeMillis()
                                    val dtMs = now - tDlStart
                                    if (tDlStart > 0L && dtMs >= 200L) {
                                        downMBps = (measuredBytes / (1024.0 * 1024.0)) / (dtMs / 1000.0)
                                        if (now - lastUi >= 135L) {
                                            lastUi = now
                                            val snapDl = downMBps
                                            withContext(Dispatchers.Main) { onProgress("down", snapDl, 0.0) }
                                        }
                                        if (dtMs >= 5000L) break
                                    }
                                }
                            }

                            val nowEnd = System.currentTimeMillis()
                            if (tDlStart > 0L && (nowEnd - tDlStart) >= 120L && measuredBytes > 0L) {
                                downMBps = (measuredBytes / (1024.0 * 1024.0)) / ((nowEnd - tDlStart) / 1000.0)
                            } else if (warmRead > 0L && (nowEnd - tTotalStart) >= 120L) {
                                downMBps = (warmRead / (1024.0 * 1024.0)) / ((nowEnd - tTotalStart) / 1000.0)
                            }

                            if (downMBps > 0.01) {
                                val snapDl = downMBps
                                withContext(Dispatchers.Main) { onProgress("down", snapDl, 0.0) }
                                break
                            }
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Try fallback endpoint
                    } finally {
                        dlConn.disconnect()
                    }
                }

                coroutineContext.ensureActive()

                // =========================================================================
                // PHASE 3: REAL SERVER-ACKNOWLEDGED UPLOAD SPEED (Zero local buffer inflation!)
                // =========================================================================
                var upMBps = 0.0
                withContext(Dispatchers.Main) { onProgress("up", downMBps, 0.0) }

                val randomPool = ByteArray(262144).also { SecureRandom().nextBytes(it) }
                val upEndpoints = listOf(
                    CF_UP_URL,
                    "${BackendApi.BASE_URL}/api/v1/speedtest/up"
                )

                var workingUpUrl: String? = null
                for (candidateUrl in upEndpoints) {
                    coroutineContext.ensureActive()
                    val probeConn = (URL(candidateUrl).openConnection(proxy) as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 4200
                        readTimeout = 4200
                        useCaches = false
                        setFixedLengthStreamingMode(16384)
                        setRequestProperty("Content-Type", "application/octet-stream")
                    }
                    try {
                        probeConn.outputStream.use { it.write(randomPool, 0, 16384) }
                        if (probeConn.responseCode in 200..299) {
                            try { probeConn.inputStream?.readBytes() } catch (_: Exception) {}
                            workingUpUrl = candidateUrl
                            break
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }

                if (workingUpUrl != null) {
                    var ackedBytes = 0L
                    val tUpStart = System.currentTimeMillis()

                    while (System.currentTimeMillis() - tUpStart < 4800L) {
                        coroutineContext.ensureActive()
                        val chunkSize = when {
                            upMBps >= 3.0 -> 262144
                            upMBps >= 1.0 -> 131072
                            else -> 65536
                        }
                        val remainMs = (5800L - (System.currentTimeMillis() - tUpStart)).coerceAtLeast(1600L).toInt()
                        val upConn = (URL(workingUpUrl).openConnection(proxy) as HttpURLConnection).apply {
                            requestMethod = "POST"
                            doOutput = true
                            connectTimeout = remainMs
                            readTimeout = remainMs
                            useCaches = false
                            setFixedLengthStreamingMode(chunkSize)
                            setRequestProperty("Content-Type", "application/octet-stream")
                        }
                        try {
                            upConn.outputStream.use { out ->
                                out.write(randomPool, 0, chunkSize)
                                out.flush()
                            }
                            val code = upConn.responseCode
                            if (code !in 200..299) break
                            try { upConn.inputStream?.readBytes() } catch (_: Exception) {}

                            ackedBytes += chunkSize
                            val elapsedSec = (System.currentTimeMillis() - tUpStart).coerceAtLeast(150L) / 1000.0
                            upMBps = (ackedBytes / (1024.0 * 1024.0)) / elapsedSec
                            val snapDl = downMBps
                            val snapUl = upMBps
                            withContext(Dispatchers.Main) { onProgress("up", snapDl, snapUl) }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            break
                        }
                    }
                }

                val finalDown = round(downMBps * 10.0) / 10.0
                val finalUp = round(upMBps * 10.0) / 10.0
                profile.downMBps = finalDown
                profile.upMBps = finalUp
                withContext(Dispatchers.Main) { onProgress("done", finalDown, finalUp) }
                finalDown to finalUp
            } finally {
                if (!useActiveHttpProxy && ctrl != null) {
                    try {
                        if (ctrl.isRunning) ctrl.stopLoop()
                    } catch (_: Exception) {}
                }
                System.gc()
                delay(200L)
            }
        }
    }

    suspend fun fetchDirectIpAndIsp(network: android.net.Network? = null): DirectIpIspResult =
        withContext(Dispatchers.IO) {
            // 1) Try SeyyedVPN direct edge (api.itcenter.blog) first — reachable directly inside Iran even when 1.1.1.1 is filtered!
            try {
                val targetUrl = URL("${BackendApi.BASE_URL}/api/v1/client/my-ip")
                val conn = (if (network != null) network.openConnection(targetUrl, Proxy.NO_PROXY)
                else targetUrl.openConnection(Proxy.NO_PROXY)) as HttpURLConnection
                conn.connectTimeout = 4500
                conn.readTimeout = 4500
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                try {
                    if (conn.responseCode in 200..299) {
                        val raw = conn.inputStream.bufferedReader().use { it.readText() }
                        val obj = org.json.JSONObject(raw)
                        val ip = obj.optString("ip", "").trim()
                        if (ip.isNotBlank()) {
                            return@withContext DirectIpIspResult(
                                ip = ip,
                                ispId = obj.optString("isp_id", "").trim(),
                                ispNameFa = obj.optString("isp_name_fa", "").trim(),
                                ispNameEn = obj.optString("isp_name_en", "").trim()
                            )
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (_: Exception) {
            }

            // 1b) Direct IP fallback (91.107.249.188 with SNI api.itcenter.blog) bound to physical network if carrier DNS poisoned/blocked
            try {
                val sniHost = URL(BackendApi.BASE_URL).host
                val rawTcp = (network?.socketFactory?.createSocket() ?: Socket()).apply {
                    soTimeout = 4500
                    connect(InetSocketAddress("91.107.249.188", 443), 4500)
                }
                val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                    .createSocket(rawTcp, sniHost, 443, true) as SSLSocket
                ssl.use { sock ->
                    sock.soTimeout = 4500
                    sock.sslParameters = sock.sslParameters.apply { serverNames = listOf(SNIHostName(sniHost)) }
                    sock.startHandshake()
                    if (HttpsURLConnection.getDefaultHostnameVerifier().verify(sniHost, sock.session)) {
                        val out = sock.outputStream
                        out.write("GET /api/v1/client/my-ip HTTP/1.1\r\nHost: $sniHost\r\nConnection: close\r\n\r\n".toByteArray())
                        out.flush()
                        val respText = sock.inputStream.bufferedReader().use { it.readText() }
                        val jsonStart = respText.indexOf('{')
                        if (jsonStart >= 0) {
                            val obj = org.json.JSONObject(respText.substring(jsonStart))
                            val ip = obj.optString("ip", "").trim()
                            if (ip.isNotBlank()) {
                                return@withContext DirectIpIspResult(
                                    ip = ip,
                                    ispId = obj.optString("isp_id", "").trim(),
                                    ispNameFa = obj.optString("isp_name_fa", "").trim(),
                                    ispNameEn = obj.optString("isp_name_en", "").trim()
                                )
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }

            // 2) Fallback public trace endpoints
            val traceUrls = listOf(
                "https://1.1.1.1/cdn-cgi/trace",
                "https://one.one.one.one/cdn-cgi/trace",
                "https://api.ipify.org"
            )
            for (traceUrl in traceUrls) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                try {
                    val url = URL(traceUrl)
                    val conn = (if (network != null) network.openConnection(url, Proxy.NO_PROXY)
                    else url.openConnection(Proxy.NO_PROXY)) as HttpURLConnection
                    conn.connectTimeout = 4500
                    conn.readTimeout = 4500
                    conn.instanceFollowRedirects = false
                    try {
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        val address = if (traceUrl.contains("cdn-cgi/trace")) {
                            body.lineSequence().firstOrNull { it.startsWith("ip=", ignoreCase = true) }?.substring(3)?.trim()
                        } else {
                            body.trim().takeIf { it.length in 7..45 && !it.contains('<') && !it.contains(' ') }
                        }
                        if (!address.isNullOrBlank()) return@withContext DirectIpIspResult(ip = address)
                    } finally {
                        conn.disconnect()
                    }
                } catch (_: IOException) {
                }
            }
            DirectIpIspResult(ip = "---.---.---.---")
        }

    suspend fun fetchPublicIp(viaLocalHttpProxy: Boolean, network: android.net.Network? = null): String =
        withContext(Dispatchers.IO) {
            if (!viaLocalHttpProxy) {
                return@withContext fetchDirectIpAndIsp(network).ip
            }
            val traceUrls = listOf("https://1.1.1.1/cdn-cgi/trace", "https://one.one.one.one/cdn-cgi/trace")
            for (traceUrl in traceUrls) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                try {
                    val url = URL(traceUrl)
                    val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 10809))
                    val conn = url.openConnection(proxy) as HttpURLConnection
                    conn.connectTimeout = 6000
                    conn.readTimeout = 6000
                    conn.instanceFollowRedirects = false
                    try {
                        val address = conn.inputStream.bufferedReader().useLines { lines ->
                            lines.firstOrNull { it.startsWith("ip=", ignoreCase = true) }?.substring(3)?.trim()
                        }
                        if (!address.isNullOrBlank()) return@withContext address
                    } finally {
                        conn.disconnect()
                    }
                } catch (_: IOException) {
                }
            }
            "---.---.---.---"
        }

    // =========================================================================
    // SMART AUTO-BEST (PING + SPEED) SCORING & NON-INTRUSIVE BACKGROUND PROBES
    // =========================================================================

    fun calculateSmartScore(latencyMs: Int, jitterMs: Int, downMBps: Double, upMBps: Double): Double {
        if (latencyMs <= 0) return 0.0
        var pingScore = 100.0 * (180.0 / (180.0 + latencyMs))
        if (jitterMs > 0) {
            pingScore -= minOf(10.0, jitterMs * 0.08)
        }
        val effSpeed = downMBps.coerceAtLeast(0.0) + 0.35 * upMBps.coerceAtLeast(0.0)
        val speedScore = minOf(160.0, effSpeed * 22.0)
        return (pingScore + speedScore).coerceAtLeast(1.0)
    }

    suspend fun probeBatchPingSilent(profiles: List<ServerProfile>): Map<String, Int> {
        if (profiles.isEmpty()) return emptyMap()
        val clones = profiles.map { it.copy() }
        pingAll(clones) {}
        return clones.associate { it.id to it.latencyMs }
    }

    suspend fun probeQuickBurstSpeedAndPing(
        profile: ServerProfile,
        useActiveHttpProxy: Boolean,
        maxBurstMs: Long = 1400L,
        maxBytes: Int = 819200
    ): Pair<Int, Double> = speedTestMutex.withLock {
        withContext(Dispatchers.IO) {
            var ctrl: CoreController? = null
            var proxyPort = 10809

            try {
                if (!useActiveHttpProxy) {
                    if (profile.protocol.equals("aether", ignoreCase = true) ||
                        profile.protocol.equals("ssh", ignoreCase = true) ||
                        profile.protocol.equals("sudoku", ignoreCase = true)
                    ) {
                        val tcpMs = try {
                            val t0 = SystemClock.elapsedRealtime()
                            val targetHost = profile.address.trim().ifBlank { "162.159.198.1" }
                            val targetPort = if (profile.protocol.equals("aether", true) && profile.port !in listOf(80, 443, 2053, 2083, 2087, 2096, 8443)) 443 else profile.port
                            Socket().use { it.connect(InetSocketAddress(targetHost, targetPort), 2200) }
                            maxOf(1, (SystemClock.elapsedRealtime() - t0).toInt())
                        } catch (_: Exception) {
                            0
                        }
                        return@withContext (tcpMs to if (tcpMs > 0) 1.0 else 0.0)
                    }
                    val tempHttp = allocateFreePort()
                    proxyPort = tempHttp
                    val cfgJson = XrayConfigBuilder.buildMinimalTestConfig(profile = profile, httpPort = tempHttp, hosts = pingHost(profile.address)?.let { mapOf(it) }.orEmpty())
                    ctrl = getOrCreateSpeedController()
                    try {
                        if (ctrl.isRunning) ctrl.stopLoop()
                    } catch (_: Exception) {}
                    ctrl.startLoop(cfgJson, 0)
                    if (!ctrl.isRunning || !waitForLocalPort(tempHttp, 1100L)) {
                        return@withContext (0 to 0.0)
                    }
                }

                val rttSamples = sampleWarmHttp204ViaLocalProxy(proxyPort, sampleCount = 2, timeoutMs = 4600)
                val bestRtt = rttSamples.minOrNull() ?: 0
                if (bestRtt <= 0) {
                    return@withContext (0 to 0.0)
                }

                val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort))
                val burstUrls = listOf(
                    "https://speed.cloudflare.com/__down?bytes=$maxBytes",
                    "${BackendApi.BASE_URL}/api/v1/speedtest/down?bytes_count=$maxBytes"
                )
                var downMBps = 0.0

                for (dlUrl in burstUrls) {
                    coroutineContext.ensureActive()
                    val dlConn = (URL(dlUrl).openConnection(proxy) as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 3600
                        readTimeout = 3600
                        useCaches = false
                        setRequestProperty("Accept-Encoding", "identity")
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) SeyyedVPN/3.2")
                    }
                    try {
                        val tTotalStart = System.currentTimeMillis()
                        if (dlConn.responseCode in 200..299) {
                            val buf = ByteArray(16384)
                            val warmDiscard = 32768L
                            var totalRead = 0L
                            var measured = 0L
                            var tBurstStart = 0L

                            dlConn.inputStream.use { input ->
                                while (totalRead < maxBytes) {
                                    coroutineContext.ensureActive()
                                    if (System.currentTimeMillis() - tTotalStart >= maxBurstMs + 450L) break
                                    val r = input.read(buf)
                                    if (r <= 0) break
                                    totalRead += r

                                    if (totalRead > warmDiscard) {
                                        if (tBurstStart == 0L) {
                                            measured = totalRead - warmDiscard
                                            tBurstStart = System.currentTimeMillis()
                                        } else {
                                            measured += r
                                            if (System.currentTimeMillis() - tBurstStart >= maxBurstMs) break
                                        }
                                    }
                                }
                            }

                            val nowEnd = System.currentTimeMillis()
                            if (tBurstStart > 0L && (nowEnd - tBurstStart) >= 80L && measured > 0L) {
                                downMBps = (measured / (1024.0 * 1024.0)) / ((nowEnd - tBurstStart) / 1000.0)
                            } else if (totalRead > 0L && (nowEnd - tTotalStart) >= 80L) {
                                downMBps = (totalRead / (1024.0 * 1024.0)) / ((nowEnd - tTotalStart) / 1000.0)
                            }

                            if (downMBps > 0.01) break
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    } finally {
                        dlConn.disconnect()
                    }
                }

                bestRtt to (round(downMBps * 100.0) / 100.0)
            } finally {
                if (!useActiveHttpProxy && ctrl != null) {
                    try {
                        if (ctrl.isRunning) ctrl.stopLoop()
                    } catch (_: Exception) {}
                }
            }
        }
    }

    suspend fun findBestSmartServer(
        allProfiles: List<ServerProfile>,
        excludeServerId: String? = null,
        silentBackground: Boolean = false,
        onProgressText: ((String) -> Unit)? = null,
        isFa: Boolean = true
    ): ServerProfile? {
        if (allProfiles.isEmpty()) return null

        var candidates = allProfiles.filter { excludeServerId.isNullOrBlank() || it.id != excludeServerId }
        if (candidates.isEmpty()) candidates = allProfiles

        onProgressText?.invoke(if (isFa) "⚡ سنجش پینگ لینک‌ها..." else "⚡ Scanning link latencies...")
        var pingMap = probeBatchPingSilent(candidates)

        if (pingMap.values.all { it <= 0 } && !excludeServerId.isNullOrBlank() && allProfiles.size > candidates.size) {
            candidates = allProfiles
            pingMap = probeBatchPingSilent(candidates)
        }

        if (!silentBackground) {
            withContext(Dispatchers.Main) {
                for (p in candidates) {
                    pingMap[p.id]?.let { p.latencyMs = it }
                }
            }
        }

        val topLive = candidates
            .filter { (pingMap[it.id] ?: 0) > 0 }
            .sortedBy { pingMap[it.id] ?: Int.MAX_VALUE }
            .take(3)

        if (topLive.isEmpty()) return null

        var bestServer: ServerProfile? = null
        var bestScore = -1.0

        for ((idx, srv) in topLive.withIndex()) {
            coroutineContext.ensureActive()
            onProgressText?.invoke(
                if (isFa) "🚀 تست سرعت سریع [${idx + 1}/${topLive.size}]: ${srv.name}..."
                else "🚀 Quick speed check [${idx + 1}/${topLive.size}]: ${srv.name}..."
            )
            val (rtt, dl) = probeQuickBurstSpeedAndPing(
                profile = srv,
                useActiveHttpProxy = false,
                maxBurstMs = if (silentBackground) 1150L else 1400L,
                maxBytes = if (silentBackground) 589824 else 851968
            )
            val effectiveMs = if (rtt > 0) rtt else (pingMap[srv.id] ?: 0)
            if (effectiveMs <= 0) continue

            withContext(Dispatchers.Main) {
                srv.latencyMs = effectiveMs
                if (dl > 0.01) srv.downMBps = dl
            }

            val score = calculateSmartScore(effectiveMs, srv.jitterMs, dl, srv.upMBps)
            if (score > bestScore) {
                bestScore = score
                bestServer = srv
            }
        }

        return bestServer ?: topLive.firstOrNull()
    }
}










