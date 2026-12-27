package com.seyyedvpn.client.ui

import java.net.InetAddress

internal object IpLabel {
    // Limit parsing to literal addresses. Never resolve a host name from a web response.
    private val v6 = Regex("[0-9a-fA-F:.]{2,45}")

    fun address(raw: String): String {
        val ip = raw.trim()
        if (':' in ip) {
            if (!v6.matches(ip)) return ""
            return if (runCatching { InetAddress.getByName(ip) }.isSuccess) ip else ""
        }
        val parts = ip.split('.')
        return if (parts.size == 4 && parts.all {
            it.length in 1..3 && it.all { c -> c in '0'..'9' } && it.toInt() <= 255
        }) ip else ""
    }

    fun text(ip: String, masked: Boolean, pending: Boolean, fa: Boolean): String = when {
        masked -> if (fa) "نمایش آی‌پی" else "Show IP"
        ip.isNotEmpty() -> ip
        pending -> if (fa) "در حال دریافت آی‌پی…" else "Checking IP…"
        else -> if (fa) "آی‌پی در دسترس نیست · تلاش دوباره" else "IP unavailable · Retry"
    }
}
