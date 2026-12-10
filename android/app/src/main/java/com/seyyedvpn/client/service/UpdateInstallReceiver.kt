package com.seyyedvpn.client.service

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

object ApkInstallerHelper {
    private val KNOWN_OEM_INSTALLER_PACKAGES = listOf(
        "com.miui.packageinstaller",
        "com.miui.securitycenter",
        "com.miui.guardprovider",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.coloros.phonemanager",
        "com.oplus.appdetail",
        "com.vivo.appfilter",
        "com.huawei.appmarket"
    )

    fun launchSystemApkInstaller(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists() || apkFile.length() < 500_000L) return false
        val apkUri = try {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        } catch (_: Exception) {
            return false
        }

        val actions = listOf(
            Intent.ACTION_VIEW,
            @Suppress("DEPRECATION") Intent.ACTION_INSTALL_PACKAGE
        )

        for (action in actions) {
            val installIntent = Intent(action).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                clipData = ClipData.newRawUri("seyyedvpn_update", apkUri)
                putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                putExtra("android.intent.extra.INSTALLER_PACKAGE_NAME", context.packageName)
            }

            grantReadUriToInstallers(context, installIntent, apkUri)

            try {
                context.startActivity(installIntent)
                return true
            } catch (_: Exception) {
                // Try next action
            }
        }
        return false
    }

    private fun grantReadUriToInstallers(context: Context, intent: Intent, apkUri: android.net.Uri) {
        val pm = context.packageManager
        val targetPackages = LinkedHashSet<String>()
        targetPackages.addAll(KNOWN_OEM_INSTALLER_PACKAGES)

        try {
            val resolvedDefault = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            for (info in resolvedDefault) {
                info.activityInfo?.packageName?.takeIf { it.isNotBlank() }?.let { targetPackages.add(it) }
            }
        } catch (_: Exception) {
        }

        try {
            val resolvedAll = pm.queryIntentActivities(intent, 0)
            for (info in resolvedAll) {
                info.activityInfo?.packageName?.takeIf { it.isNotBlank() }?.let { targetPackages.add(it) }
            }
        } catch (_: Exception) {
        }

        for (pkg in targetPackages) {
            try {
                context.grantUriPermission(pkg, apkUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }
    }
}

class UpdateInstallReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_APK_PATH = "extra_apk_path"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        context.startActivity(confirmIntent)
                        return
                    } catch (_: Exception) {
                    }
                }
                tryFallbackViewInstaller(context, intent)
            }
            PackageInstaller.STATUS_SUCCESS -> {
                // Updated successfully
            }
            else -> {
                if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                    if (tryFallbackViewInstaller(context, intent)) {
                        return
                    }
                    val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                    if (msg.isNotBlank()) {
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun tryFallbackViewInstaller(context: Context, intent: Intent): Boolean {
        val apkPath = intent.getStringExtra(EXTRA_APK_PATH).orEmpty()
        if (apkPath.isBlank()) return false
        val apkFile = File(apkPath)
        return ApkInstallerHelper.launchSystemApkInstaller(context, apkFile)
    }
}
