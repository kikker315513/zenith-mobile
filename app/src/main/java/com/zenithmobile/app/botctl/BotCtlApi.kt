package com.zenithmobile.app.botctl

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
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

    data class Resp(val ok: Boolean, val body: String, val cookie: String = "", val code: Int = 200)

    /** 非 2xx 时把面板给的原因掏出来 */
    private fun fail(r: Resp): Exception {
        val why = runCatching {
            val o = JSONObject(r.body)
            o.optString("error").ifEmpty { o.optString("message") }
        }.getOrDefault("")
        return Exception(why.ifEmpty { "面板返回 HTTP ${r.code}" })
    }

    /** 网络异常翻成人话 */
    private fun net(t: Throwable): Throwable = when (t) {
        is java.net.ConnectException -> Exception("连不上面板（${BotCtlPrefs.host}），代理可能还没启动完")
        is java.net.SocketTimeoutException -> Exception("面板没有响应，稍后再试")
        is java.net.UnknownHostException -> Exception("面板地址不对：${BotCtlPrefs.host}")
        else -> t
    }

    private fun base(): String = BotCtlPrefs.base()

    /**
     * 带 Cookie 的请求。代理一重启，插件内存里的登录状态就没了，旧 Cookie 全部 401；
     * 所以遇到 401 自动重新登录一次再试，不用用户退出去重进。
     */
    private fun request(path: String, method: String = "GET", json: String? = null, cookie: Boolean = true): Resp {
        val r = raw(path, method, json, cookie)
        if (r.code != 401 || !cookie) return r
        return if (loginNow().isSuccess) raw(path, method, json, true) else r
    }

    private fun raw(path: String, method: String, json: String?, cookie: Boolean): Resp {
        val conn = URL(base() + path).openConnection() as HttpURLConnection
        conn.apply {
            requestMethod = method
            connectTimeout = 5000
            readTimeout = 20000
            setRequestProperty("User-Agent", UA)
            if (cookie && BotCtlPrefs.cookie.isNotEmpty()) {
                setRequestProperty("Cookie", BotCtlPrefs.cookie)
            }
            if (json != null) {
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                doOutput = true
            }
        }
        try {
            if (json != null) {
                conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val setCookie = conn.getHeaderField("Set-Cookie") ?: ""
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            return Resp(code in 200..299, text, setCookie, code)
        } finally {
            conn.disconnect()
        }
    }

    // ---------- 认证 ----------
    suspend fun login(): Result<String> = withContext(Dispatchers.IO) { loginNow() }

    @Synchronized
    private fun loginNow(): Result<String> =
        try {
            val body = JSONObject().apply {
                put("username", BotCtlPrefs.user)
                put("password", BotCtlPrefs.pass)
            }.toString()
            val r = raw("/api/auth/login", "POST", body, cookie = false)
            if (!r.ok) throw fail(r)
            var token = ""
            // 从 Set-Cookie 取
            val m = Regex("webui_token=([^;]+)").find(r.cookie)
            if (m != null) token = "webui_token=" + m.groupValues[1]
            // 从 body 取
            if (token.isEmpty()) {
                runCatching { JSONObject(r.body).optString("token") }.getOrDefault("")
                    .takeIf { it.isNotEmpty() }?.let { token = "webui_token=$it" }
            }
            BotCtlPrefs.cookie = token
            Result.success(token)
        } catch (t: Throwable) { Result.failure(net(t)) }

    suspend fun authStatus(): Boolean = withContext(Dispatchers.IO) {
        try {
            val r = raw("/api/auth/status", "GET", null, true)
            r.ok && runCatching { JSONObject(r.body).optBoolean("authenticated") }.getOrDefault(false)
        } catch (t: Throwable) { false }
    }

    /** 确保已登录 */
    suspend fun ensureLogin(): Result<Unit> {
        if (BotCtlPrefs.cookie.isNotEmpty() && authStatus()) return Result.success(Unit)
        return login().map { }
    }

    // ---------- 状态 ----------
    suspend fun dashboard(): Result<JSONObject> = withContext(Dispatchers.IO) {
        try {
            val r = request("/api/dashboard")
            if (!r.ok) Result.failure(fail(r))
            else Result.success(JSONObject(r.body))
        } catch (t: Throwable) { Result.failure(net(t)) }
    }

    /** 执行命令（所有机器人操作的统一入口） */
    suspend fun command(cmd: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("command", cmd).toString()
            val r = request("/api/commands", "POST", body)
            if (!r.ok) return@withContext Result.failure(fail(r))
            val o = JSONObject(r.body)
            val out = o.optJSONArray("output")
            val text = if (out == null) o.optString("output")
            else (0 until out.length()).joinToString("\n") { out.optString(it) }
            Result.success(text.trim())
        } catch (t: Throwable) { Result.failure(net(t)) }
    }

    // ---------- 白名单 ----------
    suspend fun whitelist(): Result<JSONObject> = withContext(Dispatchers.IO) {
        try {
            val r = request("/api/whitelist")
            if (r.ok) Result.success(JSONObject(r.body)) else Result.failure(fail(r))
        } catch (t: Throwable) { Result.failure(net(t)) }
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
                if (!r.ok) throw fail(r)
                // ★ 没做成的时候面板也回 200，只在内容里写 success=false
                val o = JSONObject(r.body)
                if (!o.optBoolean("success", true)) {
                    throw Exception(o.optString("error").ifEmpty { o.optString("message") }
                        .ifEmpty { o.optString("lastResult") }.ifEmpty { "没有成功" })
                }
                Result.success(o)
            } catch (t: Throwable) { Result.failure(net(t)) }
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
            if (r.ok) Result.success(r.body) else Result.failure(fail(r))
        } catch (t: Throwable) { Result.failure(t) }
    }

    suspend fun mapsClear(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val body = authBody().put("names", JSONArray()).toString()
            val r = request("/api/maps/clear", "POST", body)
            if (r.ok) Result.success(r.body) else Result.failure(fail(r))
        } catch (t: Throwable) { Result.failure(t) }
    }

    /** 在 IO 线程调用 */
    fun mapIndex(bucket: Long): Result<JSONObject> = runCatching {
        val r = raw("/maps/index_$bucket.json", "GET", null, true)
        if (!r.ok) throw fail(r)
        JSONObject(r.body)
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

    /** 面板就在这台手机上（不是手动填的远程地址） */
    fun isLocal(): Boolean = !BotCtlPrefs.manual

    fun mapImageUrl(name: String): String = base() + "/maps/" + URLEncoder.encode(name, "UTF-8")
}
