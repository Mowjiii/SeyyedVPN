package com.seyyedvpn.client.ui

import com.seyyedvpn.client.core.CountryDetector
import com.seyyedvpn.client.model.ServerProfile
import java.util.Locale

internal class ServerPickerQuery {
    var family = "xray"
        private set

    fun belongs(profile: ServerProfile) = profile.protocol.equals("aether", true) == (family == "aether")

    fun selectFamily(key: String) {
        require(key == "xray" || key == "aether")
        if (family == key) return
        family = key
        clearFilters()
    }

    var search = ""
    var country = ""
    var protocol = ""
    var filter = "all"
    var sort = "ping"

    fun code(profile: ServerProfile) = profile.exitCountry.ifBlank { "GL" }.uppercase(Locale.ROOT)

    fun hasFilters() = search.isNotBlank() || country.isNotEmpty() || protocol.isNotEmpty() || filter != "all"

    fun clearFilters() {
        search = ""
        country = ""
        protocol = ""
        filter = "all"
    }

    private fun normalized(value: String) = value.lowercase(Locale.ROOT)
        .replace('ي', 'ی').replace('ك', 'ک').replace('\u200c', ' ')
        .map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")

    private val aetherNames = setOf("ather", "aether", "آتر", "اتر", "ایتر", "آیتر")
    fun requestsAether() = family == "aether" || normalized(search).split(' ').any { it in aetherNames }


    fun toggleFilter(key: String) {
        require(key == "fav" || key == "low_mult")
        filter = if (key == filter) "all" else key
    }

    private fun matches(profile: ServerProfile, terms: List<String>): Boolean {
        if (!belongs(profile)) return false
        val cc = code(profile)
        if (country.isNotEmpty() && country != cc) return false
        if (protocol.isNotEmpty() && !profile.protocol.equals(protocol, ignoreCase = true)) return false
        val inCategory = when (filter) {
            "fav" -> profile.isFavorite
            "low_mult" -> profile.trafficMultiplier < 0.99
            else -> true
        }
        if (!inCategory || terms.isEmpty()) return inCategory
        val aether = profile.protocol.equals("aether", true)
        val text = normalized(listOf(
            profile.name, profile.customNameFa, profile.customNameEn, cc,
            CountryDetector.getCountryName(cc, "fa"), CountryDetector.getCountryName(cc, "en"),
            profile.cityFa, profile.cityEn, profile.protocol, profile.routeLabel, profile.protocolBadge, profile.network,
            if (aether) profile.security else ""
        ).joinToString(" "))
        return terms.all { if (it in aetherNames) aether else text.contains(it) }
    }

    fun results(profiles: List<ServerProfile>, language: String): List<ServerProfile> {
        val terms = normalized(search).split(' ').filter { it.isNotBlank() }
        val filtered = profiles.filter { matches(it, terms) }
        // Positive samples first, then unmeasured, then timeouts. Never reorder the subscription.
        val latency = compareBy<ServerProfile> {
            when {
                it.latencyMs > 0 -> it.latencyMs
                it.latencyMs < 0 -> Int.MAX_VALUE - 1
                else -> Int.MAX_VALUE
            }
        }
        val comparator = when (sort) {
            "multiplier" -> compareBy<ServerProfile> { it.trafficMultiplier }.then(latency)
            "fav" -> compareByDescending<ServerProfile> { it.isFavorite }.then(latency)
            "country" -> compareBy<ServerProfile> { CountryDetector.getCountryName(code(it), language) }.then(latency)
            "default" -> return filtered
            else -> latency
        }
        return filtered.sortedWith(comparator)
    }
}
