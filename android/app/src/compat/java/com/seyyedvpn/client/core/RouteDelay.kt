package com.seyyedvpn.client.core

import com.seyyedvpn.client.model.ServerProfile
import libv2ray.Libv2ray
import org.json.JSONObject
import org.json.JSONArray

internal object RouteDelay {
    const val supported = true
    fun test(profile: ServerProfile, retry: Boolean): Int = try {
        val cfg = JSONObject(XrayConfigBuilder.buildMinimalTestConfig(profile))
        val proxy = cfg.getJSONArray("outbounds").getJSONObject(0)
        proxy.optJSONObject("streamSettings")?.optJSONObject("sockopt")?.remove("domainStrategy")
        val test = JSONObject().put("outbounds", JSONArray().put(proxy))
        val url = if (retry) "https://cp.cloudflare.com/generate_204" else "https://connectivitycheck.gstatic.com/generate_204"
        Libv2ray.measureOutboundDelay(test.toString(), url, if (retry) 6L else 4L).coerceIn(0L,60000L).toInt()
    } catch (_: Exception) { 0 }
}
