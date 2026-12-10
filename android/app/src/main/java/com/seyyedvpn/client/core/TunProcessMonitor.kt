package com.seyyedvpn.client.core

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.os.Build
import android.os.Process
import android.util.LruCache
import com.seyyedvpn.client.model.AppSettings
import com.seyyedvpn.client.model.SubscriptionItem
import com.seyyedvpn.client.model.UiDigitLocalizer

data class TunAppEntry(
    val packageName: String,
    val displayName: String,
    val uid: Int,
    val isAutoIranOrBank: Boolean,
    val isUserApp: Boolean,
    var usageBytes: Long,
    var isLiveActive: Boolean,
    var isTunneled: Boolean
) {
    val usageText: String
        get() = if (usageBytes > 0L) {
            SubscriptionItem.formatBytes(usageBytes)
        } else {
            UiDigitLocalizer.digits("0 B")
        }
}

object TunProcessMonitor {

    private val iconCache = LruCache<String, Drawable>(160)

    fun hasUsageAccessPermission(context: Context): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            if (mode == AppOpsManager.MODE_ALLOWED) return true

            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return false
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 86_400_000L, now)
            !stats.isNullOrEmpty()
        } catch (_: Exception) {
            false
        }
    }

    fun loadCachedAppIcon(context: Context, packageName: String): Drawable? {
        synchronized(iconCache) {
            iconCache.get(packageName)?.let { return it }
        }
        return try {
            val pm = context.packageManager
            val ico = pm.getApplicationIcon(packageName)
            synchronized(iconCache) {
                iconCache.put(packageName, ico)
            }
            ico
        } catch (_: Exception) {
            try {
                context.packageManager.defaultActivityIcon
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun queryUidBytesAndRecentPackages(
        context: Context,
        hasUsagePerm: Boolean
    ): Pair<Map<Int, Long>, Set<String>> {
        val bytesByUid = HashMap<Int, Long>()
        val recentPkgs = HashSet<String>()
        val now = System.currentTimeMillis()

        if (hasUsagePerm) {
            val start24h = now - 86_400_000L
            val endWindow = now + 60_000L
            val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as? NetworkStatsManager
            if (nsm != null) {
                @Suppress("DEPRECATION")
                val netTypes = intArrayOf(
                    ConnectivityManager.TYPE_WIFI,
                    ConnectivityManager.TYPE_MOBILE
                )
                for (netType in netTypes) {
                    var stats: NetworkStats? = null
                    try {
                        @Suppress("DEPRECATION")
                        stats = nsm.querySummary(netType, null, start24h, endWindow)
                        if (stats != null) {
                            val bucket = NetworkStats.Bucket()
                            while (stats.hasNextBucket()) {
                                stats.getNextBucket(bucket)
                                val uid = bucket.uid
                                if (uid > 0) {
                                    val delta = (bucket.rxBytes.coerceAtLeast(0L)) + (bucket.txBytes.coerceAtLeast(0L))
                                    if (delta > 0L) {
                                        bytesByUid[uid] = (bytesByUid[uid] ?: 0L) + delta
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {
                    } finally {
                        try {
                            stats?.close()
                        } catch (_: Exception) {
                        }
                    }
                }
            }

            try {
                val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                if (usm != null) {
                    val uList = usm.queryUsageStats(
                        UsageStatsManager.INTERVAL_DAILY,
                        now - 14_400_000L,
                        endWindow
                    )
                    if (uList != null) {
                        val activeCutoff = now - 7_200_000L // Active within last 2 hours
                        for (u in uList) {
                            val pkg = u.packageName ?: continue
                            if (u.lastTimeUsed >= activeCutoff || u.totalTimeInForeground > 0L) {
                                recentPkgs.add(pkg)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        return bytesByUid to recentPkgs
    }

    fun countBypassedApps(context: Context, settings: AppSettings): Int {
        val disallowed = IranAppBypassDetector.resolvePackagesToDisallow(context, settings)
        return disallowed.count { it != context.packageName }
    }

    fun buildAppsSnapshot(
        context: Context,
        settings: AppSettings,
        liveOnly: Boolean
    ): List<TunAppEntry> {
        val selfPkg = context.packageName
        val pm = context.packageManager
        val customSet = IranAppBypassDetector.parseCsvSet(settings.customBypassPackages)
        val excludedAutoSet = IranAppBypassDetector.parseCsvSet(settings.excludedAutoBypassPackages)
        val hasUsagePerm = hasUsageAccessPermission(context)
        val (uidBytesMap, recentPkgs) = queryUidBytesAndRecentPackages(context, hasUsagePerm)

        val rawList = ArrayList<TunAppEntry>()
        val seen = HashSet<String>()

        fun tryAddAppInfo(ai: ApplicationInfo) {
            val pkg = ai.packageName ?: return
            if (pkg == selfPkg || !seen.add(pkg)) return

            val isPureSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            val label = try { ai.loadLabel(pm)?.toString().orEmpty() } catch (_: Exception) { pkg }
            val isAuto = IranAppBypassDetector.isAutoDetectedIranOrBankingApp(pkg, label, isPureSystem)
            val isBypassed = customSet.contains(pkg) ||
                (settings.bypassIran && isAuto && !excludedAutoSet.contains(pkg))

            // Keep list clean: skip internal AOSP system utilities unless user customized them
            if (isPureSystem && !isAuto && !isBypassed &&
                (pkg.startsWith("com.android.") || pkg == "android")
            ) {
                return
            }

            var used = uidBytesMap[ai.uid] ?: 0L
            if (used <= 0L) {
                try {
                    val rx = TrafficStats.getUidRxBytes(ai.uid)
                    val tx = TrafficStats.getUidTxBytes(ai.uid)
                    if (rx >= 0L || tx >= 0L) {
                        used = rx.coerceAtLeast(0L) + tx.coerceAtLeast(0L)
                    }
                } catch (_: Exception) {
                }
            }

            val isLive = used > 0L || recentPkgs.contains(pkg)
            rawList.add(
                TunAppEntry(
                    packageName = pkg,
                    displayName = label.ifBlank { pkg },
                    uid = ai.uid,
                    isAutoIranOrBank = isAuto,
                    isUserApp = !isPureSystem,
                    usageBytes = used,
                    isLiveActive = isLive,
                    isTunneled = !isBypassed
                )
            )
        }

        try {
            val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val activities = pm.queryIntentActivities(mainIntent, 0)
            for (ri in activities) {
                val ai = ri.activityInfo?.applicationInfo ?: continue
                tryAddAppInfo(ai)
            }
        } catch (_: Exception) {
        }

        for (knownPkg in IranAppBypassDetector.KNOWN_EXACT_IRAN_BANK_PACKAGES) {
            if (knownPkg == selfPkg || seen.contains(knownPkg)) continue
            try {
                @Suppress("DEPRECATION")
                val ai = pm.getApplicationInfo(knownPkg, 0)
                tryAddAppInfo(ai)
            } catch (_: Exception) {
            }
        }

        val hasAnyLiveTelemetry = rawList.any { it.usageBytes > 0L || it.isLiveActive }

        val filtered = if (!liveOnly) {
            rawList
        } else if (hasAnyLiveTelemetry) {
            rawList.filter { it.isLiveActive || it.usageBytes > 0L || !it.isTunneled }
        } else {
            // Before usage telemetry permission is enabled, show all user apps & custom rules cleanly
            rawList.filter { it.isUserApp || !it.isTunneled || it.isAutoIranOrBank }
                .ifEmpty { rawList }
        }

        return filtered.sortedWith(
            compareByDescending<TunAppEntry> { it.usageBytes }
                .thenByDescending { it.isLiveActive }
                .thenByDescending { !it.isTunneled }
                .thenByDescending { it.isUserApp }
                .thenBy { it.displayName.lowercase() }
        )
    }
}
