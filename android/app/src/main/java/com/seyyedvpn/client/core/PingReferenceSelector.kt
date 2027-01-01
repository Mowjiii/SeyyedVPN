package com.seyyedvpn.client.core

import java.util.concurrent.ConcurrentHashMap

internal class PingReferenceSelector {
    private class Preference(val url: String)
    private val preferred = ConcurrentHashMap<Long, Preference>()

    fun <T : Any> find(network: Long?, timeoutMs: Int, probe: (String, Int) -> T?): T? {
        val previous = network?.let(preferred::get)
        val ordered = if (previous == null) urls else listOf(previous.url) + urls.filter { it != previous.url }

        for ((index, url) in ordered.withIndex()) {
            val fallbackBudget = (timeoutMs * 3 / 10).coerceAtLeast(1)
            val budget = if (index == 0) (timeoutMs - (ordered.size - 1) * fallbackBudget).coerceAtLeast(1)
                else fallbackBudget
            val result = probe(url, budget) ?: continue
            if (network != null && url != previous?.url) {
                val choice = Preference(url)
                if (previous == null) preferred.putIfAbsent(network, choice)
                else preferred.replace(network, previous, choice)
            }
            return result
        }
        return null
    }

    private companion object {
        val urls = listOf(
            "https://connectivitycheck.gstatic.com/generate_204",
            "https://cp.cloudflare.com/generate_204",
            "https://www.qualcomm.cn/generate_204"
        )
    }
}
