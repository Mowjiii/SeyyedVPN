package com.seyyedvpn.client.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.UnknownHostException

internal data class InternetProvider(val id: String, val persianName: String, val englishName: String) {
    fun name(language: String) = if (language == "fa") persianName else englishName
    val logoPath: String get() = "internet_providers/$id.png"
}

internal data class InternetProviderLogo(val bitmap: Bitmap, val isCustom: Boolean)

internal class InternetProviderLookup(private val context: Context) {
    private data class AddressRange(val first: ByteArray, val last: ByteArray, val provider: InternetProvider)

    val connectivity: ConnectivityManager = context.getSystemService(ConnectivityManager::class.java)
    private val catalog by lazy {
        readRows("providers.tsv").associate { row ->
            row[0] to (InternetProvider(row[0], row[1], row[2]) to row[3].split(',').filter(String::isNotEmpty))
        }
    }
    private val bySimCode by lazy {
        catalog.values.flatMap { (provider, codes) -> codes.map { it to provider } }.toMap()
    }
    private val ranges by lazy {
        readRows("ranges.tsv").map { row ->
            AddressRange(
                requireNotNull(parseNumeric(row[0])),
                requireNotNull(parseNumeric(row[1])),
                catalog.getValue(row[2]).first
            )
        }.groupBy { it.first.size }
    }

    @Suppress("DEPRECATION")
    fun physicalNetwork(): Network? {
        val active = connectivity.activeNetwork
        val activeCaps = active?.let(connectivity::getNetworkCapabilities)
        if (activeCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) == true) return active
        if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) return null

        return connectivity.allNetworks.mapNotNull { network ->
            val caps = connectivity.getNetworkCapabilities(network) ?: return@mapNotNull null
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return@mapNotNull null
            network to caps
        }.maxWithOrNull(
            compareBy<Pair<Network, NetworkCapabilities>> {
                it.second.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }.thenBy {
                it.second.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    it.second.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            }
        )?.first
    }

    fun mobileProvider(network: Network): InternetProvider? {
        if (connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) != true) {
            return null
        }

        val manager = context.getSystemService(TelephonyManager::class.java) ?: return null
        val code = try {
            val subscriptionId = if (Build.VERSION.SDK_INT >= 30) {
                SubscriptionManager.getActiveDataSubscriptionId()
            } else {
                SubscriptionManager.getDefaultDataSubscriptionId()
            }
            val forData = if (subscriptionId >= 0) manager.createForSubscriptionId(subscriptionId) else manager
            forData.simOperator
        } catch (_: SecurityException) {
            return null
        } catch (_: UnsupportedOperationException) {
            return null
        }
        return bySimCode[code]
    }

    fun fetchLogo(provider: InternetProvider): InternetProviderLogo? {
        val maxBytes = 384 * 1024
        try {
            val url = "${BackendApi.BASE_URL}/api/v1/client/internet-providers/${provider.id}/logo"
            val connection = ResilientDnsHttps.openConnection(url, 4500, 4500)
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                if (connection.responseCode != HttpURLConnection.HTTP_OK ||
                    connection.contentType?.substringBefore(';') != "image/png" ||
                    connection.contentLength > maxBytes) return null

                val bytes = connection.inputStream.use { input ->
                    val result = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (result.size() + count > maxBytes) return null
                        result.write(buffer, 0, count)
                    }
                    result.toByteArray()
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outMimeType != "image/png" || bounds.outWidth !in 1..256 || bounds.outHeight !in 1..256)
                    return null
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
                val isCustom = connection.getHeaderField("X-SeyyedVPN-Logo").equals("custom", ignoreCase = true)
                return InternetProviderLogo(bitmap, isCustom)
            } finally {
                connection.disconnect()
            }
        } catch (_: IOException) {
            return null
        }
    }

    fun findById(id: String): InternetProvider? = catalog[id.trim().lowercase()]?.first

    fun findByAddress(publicIp: String): InternetProvider? {
        val address = parseNumeric(publicIp) ?: return null
        val possible = ranges[address.size] ?: return null
        var low = 0
        var high = possible.lastIndex
        while (low <= high) {
            val middle = low + (high - low) / 2
            val range = possible[middle]
            when {
                compareAddresses(address, range.first) < 0 -> high = middle - 1
                compareAddresses(address, range.last) > 0 -> low = middle + 1
                else -> return range.provider
            }
        }
        return null
    }

    private fun compareAddresses(left: ByteArray, right: ByteArray): Int {
        for (i in left.indices) {
            val difference = (left[i].toInt() and 255) - (right[i].toInt() and 255)
            if (difference != 0) return difference
        }
        return 0
    }

    private fun parseNumeric(value: String): ByteArray? {
        if (':' !in value) {
            val octets = value.split('.')
            if (octets.size != 4) return null
            return ByteArray(4) { i ->
                val number = octets[i].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
                number.toByte()
            }
        }
        if (!value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
            return null
        }
        return try {
            InetAddress.getByName(value).address
        } catch (_: UnknownHostException) {
            null
        }
    }

    private fun readRows(fileName: String): List<List<String>> =
        context.assets.open("internet_providers/$fileName").bufferedReader().useLines { lines ->
            lines.filter { it.isNotEmpty() && it[0] != '#' }.map { it.split('\t') }.toList()
        }
}
