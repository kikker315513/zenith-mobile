package com.zenithmobile.app.botctl

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * BotCtl 面板 API 封装。对应原 App 的 Api.java + MainActivity 直连 helper。
 *
 * 两组认证：
 *  - login/dashboard/whitelist/logs/commands：Cookie（webui_token）
 *  - chat/raid/drink/maps：body 里带 user/pass
 */
object BotCtlApi {

    private const val UA = "BotCtl-Android/4.0"

    data class Resp(val ok: Boolean, val body: String, val cookie: String = "")

    private fun base(): String = BotCtlPrefs.base()

    /** 通用请求 */
    private fun request(
        path: String,
        method: String = "GET",
        json: String? = null,
        cookie: Boolean = true,
        acceptSse: Boolean = false
    ): Resp {
        val conn = URL(base() + path).openConnection() as HttpURLConnection
        conn.apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = if (acceptSse) 5000 else 20000
            setRequestProperty("User-Agent", UA)
            if (cookie && BotCtlPrefs.cookie.isNotEmpty()) {
                setRequestProperty("Cookie", BotCtlPrefs.cookie)
            }
            if (json != null) {
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                doOutput = true
            }
            if (acceptSse) setRequestProperty("Accept", "text/event-stream")
        }
        try {
            if (json != null) {
                conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val setCookie = conn.getHeaderField("Set-Cookie") ?: ""
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            return Resp(code in 200..299, text, setCookie)
        } finally {
            conn.disconnect()
        }
    }

    // ---------- 认证 ----------
    suspend fun login(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().apply {
                put("username", BotCtlPrefs.user)
                put("password", BotCtlPrefs.pass)
            }.toString()
            val r = request("/api/auth/login", "POST", body, cookie = false)
            if (!r.ok) return@withContext Result.failure(Exception("登录失败 HTTP ${r.body.take(80)}"))
            var token = ""
            // 从 Set-Cookie 取
            val m = Regex("webui_token=([^;]+)").find(r.cookie)
            if (m != null) token = "webui_token=" + m.groupValues[1]
            // 从 body 取
            if (token.isEmpty()) {
                runCatching { token = JSONObject(r.body).optString("token") }
                    .onFailure { token = "" }
            }
            BotCtlPrefs.cookie = token
            Result.success(token)
        } catch (t: Throwable) { Result.failure(t) }
    }

    suspend fun authStatus(): Boolean = withContext(Dispatchers.IO) {
        try {
            val r = request("/api/auth/status")
            r.ok && runCatching { JSONObject(r.body).optBoolean("authenticated") }.getOrDefault(false)
        } catch (t: Throwable) { false }
    }

    /** 确保已登录 */
    suspend fun ensureLogin(): Boolean {
        if (BotCtlPrefs.cookie.isNotEmpty() && authStatus()) return true
        return login().isSuccess
    }

    // ---------- 状态 ----------
    suspend fun dashboard(): Result<JSONObject> = withContext(Dispatchers.IO) {
        try {
            val r = request("/api/dashboard")
            if (!r.ok) Result.failure(Exception("HTTP ${r.body.take(80)}"))
            else Result.success(JSONObject(r.body))
        } catch (t: Throwable) { Result.failure(t) }
    }

    /** 执行命令（所有机器人操作的统一入口） */
    suspend fun command(cmd: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("command", cmd).toString()
            val r = request("/api/commands", "POST", body)
            if (!r.ok) return@withContext Result.failure(Exception("HTTP ${r.body.take(80)}"))
            val o = JSONObject(r.body)
            val out = o.optJSONArray("output")
            val text = buildString {
                if (out != null) for (i in 0 until out.length()) {
                    append(out.optString(i)); append('\n')
                }
            }.ifEmpty { o.optString("output") }
            Result.success(text)
        } catch (t: Throwable) { Result.failure(t) }
    }

    // ---------- 白名单 ----------
    suspend fun whitelist(): Result<JSONObject> = withContext(Dispatchers.IO) {
        try {
            val r = request("/api/whitelist")
            if (r.ok) Result.success(JSONObject(r.body)) else Result.failure(Exception(r.body.take(80)))
        } catch (t: Throwable) { Result.failure(t) }
    }

    suspend fun whitelistAdd(username: String, remove: Boolean = false): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val body = JSONObject().apply {
                    put("action", if (remove) "remove" else "add")
                    put("username", username)
                }.toString()
                val r = request("/api/whitelist", "POST", body)
                if (r.ok) Result.success(r.body) else Result.failure(Exception(r.body.take(80)))
            } catch (t: Throwable) { Result.failure(t) }
        }

    // ---------- helper 组（body 带 user/pass） ----------
    private fun authBody(): JSONObject = JSONObject().apply {
        put("user", BotCtlPrefs.user)
        put("pass", BotCtlPrefs.pass)
    }

    private suspend fun helperPost(path: String, extra: JSONObject.() -> Unit = {}): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            try {
                val body = authBody().apply(extra).toString()
                val r = request(path, "POST", body, cookie = false)
                if (r.ok) Result.success(JSONObject(r.body)) else Result.failure(Exception(r.body.take(100)))
            } catch (t: Throwable) { Result.failure(t) }
        }

    suspend fun chatGet() = helperPost("/api/chat/get")
    suspend fun chatSet(extra: JSONObject.() -> Unit) = helperPost("/api/chat/set", extra)
    suspend fun chatSend() = helperPost("/api/chat/send")
    suspend fun raidGet() = helperPost("/api/raid/get")
    suspend fun raidSet(extra: JSONObject.() -> Unit) = helperPost("/api/raid/set", extra)
    suspend fun raidCheck() = helperPost("/api/raid/check")
    suspend fun raidSimulate() = helperPost("/api/raid/simulate")
    suspend fun raidReset() = helperPost("/api/raid/reset")
    suspend fun drinkGet() = helperPost("/api/drink/get")
    suspend fun drinkSet(extra: JSONObject.() -> Unit) = helperPost("/api/drink/set", extra)
    suspend fun drinkNow() = helperPost("/api/drink/now")

    suspend fun mapsDelete(names: List<String>): Result<String> = withContext(Dispatchers.IO) {
        try {
            val body = authBody().put("names", JSONArray(names)).toString()
            val r = request("/api/maps/delete", "POST", body)
            if (r.ok) Result.success(r.body) else Result.failure(Exception(r.body.take(100)))
        } catch (t: Throwable) { Result.failure(t) }
    }

    suspend fun mapsClear(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val body = authBody().put("names", JSONArray()).toString()
            val r = request("/api/maps/clear", "POST", body)
            if (r.ok) Result.success(r.body) else Result.failure(Exception(r.body.take(100)))
        } catch (t: Throwable) { Result.failure(t) }
    }

    suspend fun mapIndex(bucket: Long): Result<JSONObject> = withContext(Dispatchers.IO) {
        try {
            val r = request("/maps/index_$bucket.json")
            if (r.ok) Result.success(JSONObject(r.body)) else Result.failure(Exception("no index"))
        } catch (t: Throwable) { Result.failure(t) }
    }

    /**
     * 取地图原图（字节）。
     *
     * ★ 不再让 UI 用裸 URL 直接 GET `/maps/xxx.png`：
     *   那条路由是插件直接托管的静态文件，谁拿到地址谁都能下（issue #2）。
     *   这里统一走一次带 Cookie 的请求，插件一旦给 /maps 加上校验，
     *   我们这边不用再改；同时界面里也不再暴露可直连的地址。
     */
    fun fetchMapBytes(name: String): ByteArray? {
        val b = base()
        if (b.isEmpty()) return null
        return try {
            val conn = URL(b + "/maps/" + URLEncoder.encode(name, "UTF-8")).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 20000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", UA)
            if (BotCtlPrefs.cookie.isNotEmpty()) {
                conn.setRequestProperty("Cookie", BotCtlPrefs.cookie)
            }
            conn.inputStream.use { input ->
                val buf = java.io.ByteArrayOutputStream()
                val tmp = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(tmp)
                    if (n <= 0) break
                    total += n
                    if (total > 12 * 1024 * 1024) return null   // 单张地图不可能这么大
                    buf.write(tmp, 0, n)
                }
                buf.toByteArray()
            }
        } catch (t: Throwable) {
            null
        }
    }

    fun mapImageUrl(name: String): String = base() + "/maps/" + URLEncoder.encode(name, "UTF-8")
}
