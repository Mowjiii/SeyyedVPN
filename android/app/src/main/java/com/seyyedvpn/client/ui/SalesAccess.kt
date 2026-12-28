package com.seyyedvpn.client.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.seyyedvpn.client.core.BackendApi
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class SalesAccess(private val activity: Activity, private val device: String) {
    companion object {
        private val clients = listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram")
        fun openTelegram(activity: Activity, user: String, payload: String? = null) {
            require(user.matches(Regex("[a-zA-Z0-9_]{5,32}")))
            val uri = Uri.Builder().scheme("tg").authority("resolve").appendQueryParameter("domain", user)
            if (payload!=null) uri.appendQueryParameter("start",payload)
            for (pkg in clients) {
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW,uri.build()).setPackage(pkg))
                    return
                } catch (_:android.content.ActivityNotFoundException) { }
            }
            throw android.content.ActivityNotFoundException()
        }
    }
    private val store = activity.getSharedPreferences("sales.access", Context.MODE_PRIVATE)
    val proof get() = store.getString("proof", "") ?: ""
    private var task: Job? = null
    fun cancel() { task?.cancel() }

    private suspend fun call(path: String, data: JSONObject, bearer: String = "") = withContext(Dispatchers.IO) {
        val c = com.seyyedvpn.client.core.ResilientDnsHttps.openConnection(BackendApi.BASE_URL + "/api/v1/shop/telegram/" + path,9000,15000)
        try {
            c.connectTimeout = 9000
            c.readTimeout = 15000
            c.requestMethod = "POST"
            c.instanceFollowRedirects = false
            c.doOutput = true
            c.setRequestProperty("Content-Type","application/json")
            if (bearer.isNotBlank()) c.setRequestProperty("Authorization","Bearer " + bearer)
            c.outputStream.use { it.write(data.put("device_id",device).toString().toByteArray()) }
            if (c.responseCode != 200) {
                val detail = runCatching { JSONObject(c.errorStream.bufferedReader().use { it.readText() }).getString("detail") }.getOrNull()
                error(detail ?: "درخواست انجام نشد")
            }
            JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally { c.disconnect() }
    }

    private fun launch(finished: () -> Unit, block: suspend () -> Unit) {
        if (task?.isActive == true) return
        task = CoroutineScope(Dispatchers.Main).launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (!activity.isDestroyed) Toast.makeText(activity,
                    if (e is IllegalStateException) e.message else "ارتباط برقرار نشد، دوباره تلاش کنید",Toast.LENGTH_LONG).show()
            } finally { finished() }
        }
    }

    fun authorize(login: Boolean, finished: () -> Unit, success: (String) -> Unit) = launch(finished) {
        val request = JSONObject().put("action", if (login) "login" else "verify").put("proof", proof)
        val start = try { call("start", request) } catch (_:java.io.IOException) {
            delay(350)
            call("start", request)
        }
        if (start.optBoolean("verified")) {
            success("")
            return@launch
        }
        val ticket = start.getString("ticket")
        val key = start.getString("proof")
        val url = Uri.parse(start.getString("url"))
        check(url.scheme == "https" && url.host == "t.me")
        Toast.makeText(activity,"کد درخواست " + ticket.takeLast(5) + " را در ربات بررسی کنید",Toast.LENGTH_LONG).show()
        check(url.getQueryParameter("start")=="sv_"+ticket)
        try { openTelegram(activity,url.lastPathSegment.orEmpty(),"sv_"+ticket) }
        catch (_:android.content.ActivityNotFoundException) { error("ابتدا تلگرام را نصب کنید") }
        val poll = JSONObject().put("ticket",ticket).put("proof",key)
        val deadline = android.os.SystemClock.elapsedRealtime() + 300000
        while (android.os.SystemClock.elapsedRealtime() < deadline && !activity.isDestroyed) {
            delay(1400)
            val state = try { call("status",poll) } catch (_: java.io.IOException) { continue }
            if (state.optBoolean("verified")) {
                store.edit().putString("proof",key).apply()
                success(state.optString("login"))
                return@launch
            }
            if (state.optBoolean("expired")) break
        }
        error("تأیید لغو شد یا زمان درخواست تمام شد")
    }

    fun link(token: String) = launch({}) {
        call("link",JSONObject().put("proof",proof),token)
        Toast.makeText(activity,"سرویس به تلگرام متصل شد",Toast.LENGTH_SHORT).show()
    }

    fun rescue(finished: () -> Unit, ready: (List<String>,Int)->Unit) = launch(finished) {
        val result = call("rescue",JSONObject())
        val links = result.getJSONArray("links")
        ready(List(links.length()) { links.getString(it) },result.getInt("seconds"))
    }
}
