package com.minyook.sllm2.ui

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

internal class WorkSessionRequired : IOException("감독관 코드를 입력해 주세요.")
internal class WorkServerError(message: String) : IOException(message)

internal class NetworkWorkScenario(
    context: Context,
    private val origin: String,
    role: WorkView,
) : WorkScenarioStore {
    private val sessionStorage = context.getSharedPreferences("field_guard_network_work", Context.MODE_PRIVATE)
    private val view = role.name.lowercase(Locale.ROOT)
    private val cookieKey = "$origin/$view"

    override fun read(): List<ScenarioOrder> {
        val session = session()
        if (view == "supervisor" && session.optJSONObject("supervisor") == null) throw WorkSessionRequired()
        val list = JSONArray(request("/api/work-orders?view=$view"))
        return List(list.length()) { index -> parseOrder(list.getJSONObject(index)) }
    }

    fun authenticate(code: String) {
        require(view == "supervisor")
        post("/api/supervisor/register", JSONObject().put("code", code))
    }

    fun lock() {
        require(view == "supervisor")
        post("/api/supervisor/lock", JSONObject())
    }

    override fun create(name: String, site: String, location: String, task: String): ScenarioOrder {
        require(view == "worker")
        val details = JSONObject().put("site", site).put("location", location).put("task", task)
        return parseOrder(post("/api/work-orders", JSONObject().put("name", name).put("details", details)))
    }

    override fun advance(order: ScenarioOrder, type: String, payload: JSONObject): ScenarioOrder {
        val action = JSONObject(payload.toString()).put("type", type)
        val body = JSONObject().put("view", view).put("name", order.worker)
            .put("revision", order.revision).put("action", action)
        return parseOrder(post("/api/work-orders/${order.id}/actions", body))
    }

    private fun session() = JSONObject(request("/api/session"))

    private fun post(path: String, body: JSONObject): JSONObject {
        val session = session()
        if (view == "supervisor" && path.startsWith("/api/work-orders/") &&
            session.optJSONObject("supervisor") == null) throw WorkSessionRequired()
        return JSONObject(request(path, body, session.getString("csrf")))
    }

    private fun request(path: String, body: JSONObject? = null, csrf: String? = null): String {
        val connection = URL(origin + path).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 4000
            connection.readTimeout = 4000
            connection.setRequestProperty("Accept", "application/json")
            sessionStorage.getString(cookieKey, null)?.let { connection.setRequestProperty("Cookie", it) }
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("X-FieldGuard-CSRF", requireNotNull(csrf))
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (status in 200..299) {
                val cookie = connection.getHeaderField("Set-Cookie")?.substringBefore(';')
                if (cookie != null && cookie.matches(Regex("fieldguard_session=[A-Za-z0-9_-]{43}"))) {
                    check(sessionStorage.edit().putString(cookieKey, cookie).commit())
                }
                return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
            val response = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val message = runCatching { JSONObject(response).optString("error") }.getOrDefault("")
            throw WorkServerError(message.ifBlank { "작업 서버 응답을 확인해 주세요. (HTTP $status)" })
        } finally {
            connection.disconnect()
        }
    }

    private fun parseOrder(json: JSONObject): ScenarioOrder {
        val id = json.getString("id")
        require(id.matches(Regex("[a-zA-Z0-9-]+")))
        val events = json.getJSONArray("events")
        return ScenarioOrder(
            id = id, revision = json.getInt("revision"), site = json.getString("site"),
            location = json.getString("location"), task = json.getString("task"),
            worker = json.getJSONObject("worker").getString("name"),
            status = WorkStatus.valueOf(json.getString("status").uppercase(Locale.ROOT)),
            inspection = json.getJSONObject("inspection"),
            approvedBy = json.optJSONObject("approvedBy")?.optString("name").orEmpty(),
            reason = json.optString("reason"), exitLocation = json.optString("exitLocation"),
            events = List(events.length()) { index ->
                events.getJSONObject(index).let { it.getString("action") to it.getString("message") }
            },
        )
    }
}
