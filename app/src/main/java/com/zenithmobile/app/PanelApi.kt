package com.zenithmobile.app

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * L2 HTTP 通道：跟插件自己起的本地面板接口说话。
 *
 * 只允许 127.0.0.1 / localhost（解析阶段已经拦过一次，这里再拦一次）。
 * 所有调用都是同步的，调用方负责放到 IO 线程。
 */
class PanelApi(
    private val spec: PluginPanels.Api,
    private val pluginDir: File
) {

    var base: String = spec.base
        private set
    private var token: String? = null
    private var cookie: String? = null

    /** 端口可能写死，也可能在插件的凭据文件里，启动时解一次。 */
    fun prepare(): Result<Unit> = runCatching {
        var port = spec.port
        if (port == null && spec.credsFile != null) {
            port = readPortFromCreds(File(pluginDir, spec.credsFile))
        }
        requireNotNull(port) { "插件没给端口，也没有可读的凭据文件" }
        require(port in 1..65535) { "端口不对：$port" }
        base = spec.base.replace("{port}", port.toString())
        if (!PluginPanels.isLoopback(base)) throw IllegalStateException("只允许本机接口")
    }

    private fun readPortFromCreds(f: File): Int? {
        if (!f.exists()) return null
        val text = runCatching { f.readText() }.getOrNull() ?: return null
        // JSON 优先（大多数插件的 config.json 是 JSON），退而求其次读 properties
        runCatching {
            val o = JSONObject(text)
            o.optJSONObject("webserver")?.let { ws ->
                if (ws.has("port")) return ws.optInt("port")
            }
            for (k in listOf("port", "webPort", "web_port", "httpPort")) {
                if (o.has(k)) return o.optInt(k)
            }
        }
        text.lineSequence().forEach { line ->
            val t = line.trim()
            if (!t.startsWith("#") && t.contains('=')) {
                val k = t.substringBefore('=').trim()
                if (k in setOf("port", "webPort", "web_port", "httpPort")) {
                    return t.substringAfter('=').trim().toIntOrNull()
                }
            }
        }
        return null
    }

    fun login(): Result<Unit> = runCatching {
        val path = spec.login ?: return@runCatching
        val creds = readCreds() ?: return@runCatching
        val body = JSONObject().apply {
            put("username", creds.first)
            put("password", creds.second)
        }
        val r = post(path, body, auth = false)
        val t = r.optString("token")
        if (t.isNotEmpty()) token = t
        cookie = r.optString("cookie").ifEmpty { cookie }
        Unit
    }

    private fun readCreds(): Pair<String, String>? {
        val name = spec.credsFile ?: return null
        val f = File(pluginDir, name)
        if (!f.exists()) return null
        return runCatching {
            val o = JSONObject(f.readText())
            var u = o.optString(spec.userKey)
            var p = o.optString(spec.passKey)
            if (u.isEmpty() && p.isEmpty()) {
                o.optJSONObject("web")?.let {
                    u = it.optString(spec.userKey)
                    p = it.optString(spec.passKey)
                }
                o.optJSONObject("webui")?.let {
                    if (u.isEmpty()) u = it.optString(spec.userKey)
                    if (p.isEmpty()) p = it.optString(spec.passKey)
                }
            }
            if (u.isEmpty() && p.isEmpty()) null else u to p
        }.getOrNull()
    }

    // ---------------- 协议 ----------------

    fun state(): Result<JSONObject> = get(spec.read)

    fun set(key: String, value: Any?): Result<JSONObject> = runCatching {
        val body = JSONObject().apply {
            put("key", key)
            put("value", value ?: JSONObject.NULL)
        }
        post(spec.write, body)
    }

    fun action(key: String): Result<JSONObject> = runCatching {
        val body = JSONObject().apply { put("key", key) }
        post(spec.action, body)
    }

    fun log(lines: Int, source: String? = null): Result<List<String>> = runCatching {
        val path = source ?: spec.log
        val url = join(path) + (if (path.contains('?')) "&" else "?") + "lines=$lines"
        val o = getAbsolute(url).getOrThrow()
        val arr = o.optJSONArray("lines") ?: return@runCatching emptyList()
        (0 until arr.length()).map { arr.optString(it) }
    }

    // ---------------- HTTP ----------------

    private fun join(path: String): String {
        val b = base.trimEnd('/')
        val p = if (path.startsWith("/")) path else "/$path"
        return b + p
    }

    private fun get(path: String): Result<JSONObject> = getAbsolute(join(path))

    private fun getAbsolute(url: String): Result<JSONObject> = runCatching {
        request(url, "GET", null)
    }.recoverCatching { e ->
        // 401 时重登一次再试（规范里答应过）
        if (e.message?.contains("401") == true && spec.login != null) {
            login().getOrThrow()
            request(url, "GET", null)
        } else {
            throw e
        }
    }

    private fun post(path: String, body: JSONObject, auth: Boolean = true): JSONObject =
        request(join(path), "POST", body, auth)

    private fun request(
        url: String,
        method: String,
        body: JSONObject?,
        auth: Boolean = true
    ): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000
            readTimeout = 6000
            requestMethod = method
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            if (auth) {
                token?.let { setRequestProperty("Authorization", "Bearer $it") }
                cookie?.let { setRequestProperty("Cookie", it) }
            }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
        }
        try {
            if (body != null) {
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val msg = when (code) {
                    401, 403 -> "接口拒绝访问（401）——插件要求登录，检查 credsFile 和 login"
                    404 -> "接口路径不存在（404）——api.read / write 写对了吗"
                    else -> "接口返回 HTTP $code"
                }
                throw IllegalStateException(msg)
            }
            // 顺手接住 Set-Cookie 里的 token
            conn.headerFields["Set-Cookie"]?.forEach { c ->
                val name = spec.tokenCookie
                if (name != null && c.startsWith("$name=")) {
                    cookie = c.substringBefore(';')
                }
            }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val o = if (text.isBlank()) JSONObject() else JSONObject(text)
            if (o.has("ok") && !o.optBoolean("ok", true)) {
                throw IllegalStateException(o.optString("error").ifEmpty { "插件返回失败" })
            }
            return o
        } catch (e: java.net.ConnectException) {
            throw IllegalStateException("连不上 127.0.0.1:${portOf(url)} —— 代理没在运行，或插件没起接口")
        } catch (e: java.net.SocketTimeoutException) {
            throw IllegalStateException("接口超时 —— 插件没响应")
        } finally {
            conn.disconnect()
        }
    }

    private fun portOf(url: String): String =
        url.substringAfter("://").substringBefore('/').substringAfter(':', "?")
}
