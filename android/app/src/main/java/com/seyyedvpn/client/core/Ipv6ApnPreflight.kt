package com.seyyedvpn.client.core

import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.CancellationSignal
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal object Ipv6ApnPreflight {
    fun isDeviceIpv6Ready(connectivity: ConnectivityManager): Boolean {
        val network = connectivity.activeNetwork ?: return false
        val caps = connectivity.getNetworkCapabilities(network) ?: return false
        val targetNet = if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) {
            network
        } else {
            @Suppress("DEPRECATION")
            connectivity.allNetworks.firstOrNull { net ->
                val nc = connectivity.getNetworkCapabilities(net)
                nc != null &&
                    nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                    nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } ?: return false
        }
        val links = connectivity.getLinkProperties(targetNet) ?: return false
        return hasIpv6Route(links)
    }

    suspend fun checkHostIpSupport(connectivity: ConnectivityManager, host: String): Pair<Boolean, Boolean> {
        val clean = host.trim().trim('[', ']')
        if (clean.isEmpty()) return false to false
        if (clean.contains(':')) return false to true
        if (clean.all { it.isDigit() || it == '.' }) return true to false

        val physNet = @Suppress("DEPRECATION") connectivity.allNetworks.firstOrNull { net ->
            val nc = connectivity.getNetworkCapabilities(net)
            nc != null &&
                nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } ?: connectivity.activeNetwork

        if (physNet != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pair = withTimeoutOrNull(2200) {
                coroutineScope {
                    val v4 = async { lookup(physNet, clean, DnsResolver.TYPE_A) }
                    val v6 = async { lookup(physNet, clean, DnsResolver.TYPE_AAAA) }
                    (v4.await() == true) to (v6.await() == true)
                }
            }
            if (pair != null && (pair.first || pair.second)) return pair
        }

        return withContext(Dispatchers.IO) {
            try {
                val addrs = (physNet?.getAllByName(clean) ?: InetAddress.getAllByName(clean)).toList()
                val hasV4 = addrs.any { it !is Inet6Address }
                val hasV6 = addrs.any { it is Inet6Address }
                hasV4 to hasV6
            } catch (_: Exception) {
                val boot = ResilientDnsHttps.resolveServerBootstrapIp(clean)
                if (boot?.contains(':') == true) (false to true) else (true to false)
            }
        }
    }

    suspend fun needsSetup(connectivity: ConnectivityManager, hosts: List<String>): Boolean {
        val network = connectivity.activeNetwork ?: return false
        val caps = connectivity.getNetworkCapabilities(network) ?: return false
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        ) return false
        val links = connectivity.getLinkProperties(network) ?: return false
        if (hasIpv6Route(links)) return false

        val endpoints = hosts.map { it.trim().trim('[', ']') }.distinct()
        val ipv6Only = withTimeoutOrNull(2800) {
            endpoints.isNotEmpty() && endpoints.all { isIpv6Only(network, it) }
        } ?: false
        if (!ipv6Only || connectivity.activeNetwork != network) return false
        return connectivity.getLinkProperties(network)?.let { !hasIpv6Route(it) } == true
    }

    private fun hasIpv6Route(links: LinkProperties): Boolean =
        links.linkAddresses.any {
            it.address is Inet6Address && !it.address.isLinkLocalAddress && !it.address.isLoopbackAddress
        } && links.routes.any { it.destination.address is Inet6Address && it.isDefaultRoute }

    private suspend fun isIpv6Only(network: Network, host: String): Boolean {
        if (host.contains(':')) return true
        if (host.isEmpty() || host.all { it.isDigit() || it == '.' }) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return coroutineScope {
                // Explicit AAAA lookup works even when the network has no IPv6 route yet.
                val v4 = async { lookup(network, host, DnsResolver.TYPE_A) }
                val v6 = async { lookup(network, host, DnsResolver.TYPE_AAAA) }
                v4.await() == false && v6.await() == true
            }
        }
        return withContext(Dispatchers.IO) {
            try {
                val addresses = network.getAllByName(host)
                addresses.isNotEmpty() && addresses.all { it is Inet6Address }
            } catch (_: UnknownHostException) {
                ResilientDnsHttps.resolveServerBootstrapIp(host)?.contains(':') == true
            }
        }
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.Q)
    private suspend fun lookup(network: Network, host: String, type: Int): Boolean? =
        suspendCancellableCoroutine { continuation ->
            val cancellation = CancellationSignal()
            continuation.invokeOnCancellation { cancellation.cancel() }
            DnsResolver.getInstance().query(
                network, host, type, DnsResolver.FLAG_EMPTY, { it.run() }, cancellation,
                object : DnsResolver.Callback<List<InetAddress>> {
                    override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                        continuation.resume(if (rcode == 0) answer.isNotEmpty() else null)
                    }

                    override fun onError(error: DnsResolver.DnsException) {
                        continuation.resume(null)
                    }
                }
            )
        }
}
