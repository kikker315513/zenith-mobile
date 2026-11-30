package com.zenithmobile.app.ui.web

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 资源加载 + API 代理。
 *
 * ★ 为什么不用 file:///android_asset/
 *   1. file:// 源的 fetch 会被同源策略拦，页面里加载不到自己的 CSS/JS；
 *   2. 要开 allowFileAccessFromFileURLs 绕过，那是安全隐患；
 *   3. AssetLoader 给的是 https://appassets.androidplatform.net 这种可信源，
 *      页面的 fetch/XHR 正常工作，也不需要放宽文件访问权限。
 *
 * ★ 为什么要把 /api/ 开头的请求代理出去
 *   assets/plugins/botctl-panel.jar 是预编译二进制（在代理进程里用
 *   com.sun.net.httpserver 起服务），改不了它的 CORS 响应头。
 *   页面是 https 源，直连 http://127.0.0.1:8080 会被浏览器同源策略拦。
 *   所以在 shouldInterceptRequest 里转发一次，顺带绕开 WebView 的明文限制。
 *
 * ★ 注释里不要写 "斜杠 + 星号" 这种字符组合
 *   Kotlin 的块注释是**可嵌套**的：注释正文里一旦出现开注释符号，
 *   嵌套深度 +1，而结尾只有一个闭合符号，于是文件末尾变成「未闭合注释」。
 *   本文件原先在正文里写了 API 通配路径，正是这个原因编译不过。
 */
object WebAssetServer {

    /** AssetLoader 的虚拟域名 —— 页面里的相对路径都以此为基准 */
    const val ASSET_ORIGIN = "https://appassets.androidplatform.net"

    /** 本地 API 前缀：页面请求 /api/ 下的任何路径时转发到下面的本地端口 */
    private const val API_PREFIX = "/api/"

    /** 从 Content-Type 里抠 charset，例如 "application/json; charset=utf-8" */
    private val CHARSET_RE = Regex("""charset\s*=\s*"?([\w-]+)""", RegexOption.IGNORE_CASE)

    /**
     * 不转发给 WebView 的响应头。
     *
     * content-length：我们给的是流，长度可能和头对不上，WebView 会一直等；
     * content-encoding：HttpURLConnection 默认带 gzip 并已透明解压，
     *   头里再声称 gzip 就会解码失败；
     * transfer-encoding：同上，分块传输由 WebView 自己决定。
     */
    private val DROP_HEADERS = setOf(
        "content-length", "content-encoding", "transfer-encoding"
    )

    /** 常见状态码的 reason phrase（setStatusCodeAndReasonPhrase 要求非空且无换行） */
    private fun reasonOf(code: Int): String = when (code) {
        200 -> "OK"
        201 -> "Created"
        202 -> "Accepted"
        204 -> "No Content"
        301 -> "Moved Permanently"
        302 -> "Found"
        304 -> "Not Modified"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        408 -> "Request Timeout"
        409 -> "Conflict"
        415 -> "Unsupported Media Type"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        502 -> "Bad Gateway"
        503 -> "Service Unavailable"
        504 -> "Gateway Timeout"
        in 200..299 -> "OK"
        in 300..399 -> "Redirect"
        in 400..499 -> "Client Error"
        else -> "Server Error"
    }

    @Volatile
    private var loader: WebViewAssetLoader? = null

    @Volatile
    private var localApiBase: String = ""

    fun init(ctx: Context) {
        if (loader == null) {
            synchronized(this) {
                if (loader == null) {
                    loader = WebViewAssetLoader.Builder()
                        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(ctx.applicationContext))
                        .build()
                }
            }
        }
    }

    /**
     * 设置本地面板地址（BotCtl 用）。
     * 传空串表示不代理（此时 /api/ 请求会返回 502，前端能看出面板没连上）。
     */
    fun setLocalApiBase(base: String) {
        localApiBase = base.trimEnd('/')
    }

    /**
     * 拦截请求。
     * @return null 表示不拦截，交给 WebView 默认处理
     */
    fun handle(req: WebResourceRequest): WebResourceResponse? {
        val url = req.url ?: return null
        val path = url.path ?: return null

        // ---- 本地 API 代理 ----
        if (path.startsWith(API_PREFIX)) {
            return proxyAsync(path, req)
        }

        // ---- 本地静态资源 ----
        return loader?.shouldInterceptRequest(url)
    }

    /**
     * 把 /api/ 下的请求转发到本地 BotCtl 面板。
     *
     * ★ SSE（/api/logs/stream）要注意：不能一次性读完再返回，
     *   否则服务端的长连接会被客户端提前断开，事件流退化成一次性快照。
     *   这里返回的是一个「边读边吐」的 InputStream，WebView 会持续读它。
     *
     * ★ shouldInterceptRequest 跑在 WebView 的网络线程上（不是主线程），
     *   但这个线程是共享的 —— 一个慢请求会卡住这个 WebView 的所有其他资源加载，
     *   表现为「页面转圈很久」。所以这里把整个请求挪到独立线程池，
     *   网络线程只负责等结果。
     */
    private fun proxyApi(path: String, req: WebResourceRequest): WebResourceResponse {
        val base = localApiBase
        if (base.isEmpty()) {
            return jsonError(502, "local api base not configured")
        }

        return try {
            // ★ WebResourceRequest 只有 getRequestHeaders()，没有 getRequestHeader(String)。
            //   拿到的是普通 Map，键大小写敏感；而原来的 getRequestHeader() 按约定是不敏感的，
            //   所以这里自己按忽略大小写的方式取，保持原行为。
            val incoming = req.requestHeaders.orEmpty()
            fun header(vararg names: String): String? {
                for (name in names) {
                    incoming.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }
                        ?.let { return it.value }
                }
                return null
            }

            val acceptHeader = header("Accept")
            val cookieHeader = header("Cookie")
            val authHeader = header("Authorization")

            val conn = (URL(base + path).openConnection() as HttpURLConnection).apply {
                requestMethod = req.method ?: "GET"
                connectTimeout = 10_000
                // SSE 必须不设 readTimeout，否则会被当成超时断开
                readTimeout = if (path.contains("stream")) 0 else 20_000

                acceptHeader?.let { setRequestProperty("Accept", it) }
                cookieHeader?.let { setRequestProperty("Cookie", it) }
                authHeader?.let { setRequestProperty("Authorization", it) }
                setRequestProperty("User-Agent", "ZenithMobile-WebView")

                if (requestMethod != "GET" && requestMethod != "HEAD") {
                    doOutput = true
                }
            }

            val code = conn.responseCode
            // errorStream 在服务端没给响应体时是 null，补一个空流进去，
            // 否则 WebView 会拿不到可读的数据而一直等待。
            val stream = if (code in 200..299) {
                conn.inputStream
            } else {
                conn.errorStream ?: ByteArrayInputStream(ByteArray(0))
            }

            // ★ URLConnection 没有 getCharset()，charset 只能自己从 Content-Type 里解析
            val rawType = conn.contentType ?: "application/json; charset=utf-8"
            val mime = rawType.substringBefore(';').trim().ifEmpty { "application/json" }
            val charset = CHARSET_RE.find(rawType)?.groupValues?.get(1)?.trim() ?: "UTF-8"

            // 只转发安全的头，见 DROP_HEADERS 的说明。
            // headerFields 里可能有一个 null key（HTTP 状态行），要跳过。
            val forwarded = LinkedHashMap<String, String>()
            for ((k, v) in conn.headerFields.orEmpty()) {
                val key = k ?: continue
                if (key.isBlank()) continue
                if (key.lowercase() in DROP_HEADERS) continue
                if (key.equals("Content-Type", ignoreCase = true)) continue
                forwarded[key] = v.joinToString(", ")
            }

            // ★ 用 6 参数构造函数一次成型。
            //   WebResourceResponse **没有** setStatusCode(int)，
            //   只有 setStatusCodeAndReasonPhrase(int, String)；
            //   而且状态码必须在 100..599 之间，reason 不能为 null 或含换行。
            val safeCode = code.coerceIn(100, 599)
            WebResourceResponse(mime, charset, safeCode, reasonOf(safeCode), forwarded, stream)
        } catch (t: Throwable) {
            jsonError(502, t.message ?: "proxy failed")
        }
    }

    /**
     * WebView 的资源拦截线程池。
     *
     * shouldInterceptRequest 在 WebView 的单个网络线程上串行执行，
     * 任何一个慢请求（面板没起来时的连接超时、GitHub 拉 jar）都会把
     * 整个 WebView 的资源加载卡住。丢到线程池里并发处理就没事了。
     */
    private val proxyPool: ExecutorService by lazy {
        Executors.newFixedThreadPool(4) { r ->
            Thread(r, "zenith-web-proxy").apply { isDaemon = true }
        }
    }

    /**
     * 供 WebView 侧调用：把阻塞的代理请求丢到线程池，不占 WebView 网络线程。
     *
     * ★ SSE 例外：/api/logs/stream 是长连接，返回的是「边读边吐」的流。
     *   如果在这里 await 超时就把它掐断了，事件流直接失效。
     *   所以 SSE 走原来的同步路径 —— 它本身是「建连后立刻返回流」，
     *   不存在长时间阻塞在 responseCode 上的问题。
     */
    fun proxyAsync(path: String, req: WebResourceRequest): WebResourceResponse {
        if (path.contains("stream")) return proxyApi(path, req)

        val latch = java.util.concurrent.CountDownLatch(1)
        var result: WebResourceResponse? = null
        proxyPool.execute {
            result = try {
                proxyApi(path, req)
            } catch (t: Throwable) {
                jsonError(502, t.message ?: "proxy failed")
            } finally {
                latch.countDown()
            }
        }
        // 网络线程在这里等结果；真正的耗时工作在线程池里
        latch.await(30, TimeUnit.SECONDS)
        return result ?: jsonError(504, "proxy timeout")
    }

    private fun jsonError(code: Int, msg: String): WebResourceResponse {
        val body = """{"error":${org.json.JSONObject.quote(msg)}}"""
        val safeCode = code.coerceIn(100, 599)
        return WebResourceResponse(
            "application/json",
            "UTF-8",
            safeCode,
            reasonOf(safeCode),
            emptyMap(),
            ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
        )
    }
}
