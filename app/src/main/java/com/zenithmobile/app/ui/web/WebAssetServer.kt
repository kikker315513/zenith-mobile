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
 * ★ 为什么不用 file:///android_asset/：
 *   1. file:// 源的 fetch 会被同源策略拦，页面里加载不到自己的 CSS/JS；
 *   2. 要开 allowFileAccessFromFileURLs 绕过，那是安全隐患；
 *   3. AssetLoader 给的是 https://appassets.androidplatform.net 这种可信源，
 *      页面的 fetch/XHR 正常工作，也不需要放宽文件访问权限。
 *
 * ★ 为什么要代理 /api/：
 *   assets/plugins/botctl-panel.jar 是预编译二进制（在代理进程里用
 *   com.sun.net.httpserver 起服务），改不了它的 CORS 响应头。
 *   页面是 https 源，直连 http://127.0.0.1:8080 会被浏览器同源策略拦。
 *   所以在 shouldInterceptRequest 里转发一次，顺带绕开 WebView 的明文限制。
 */
object WebAssetServer {

    /** AssetLoader 的虚拟域名 —— 页面里的相对路径都以此为基准 */
    const val ASSET_ORIGIN = "https://appassets.androidplatform.net"

    /** 本地 API 前缀：页面请求 /api/xxx 时转发到下面的本地端口 */
    private const val API_PREFIX = "/api/"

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
     * 把 /api/ 转发到本地 BotCtl 面板。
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
            val conn = URL(base + path).openConnection() as HttpURLConnection
            conn.requestMethod = req.method ?: "GET"
            conn.connectTimeout = 10_000
            // SSE 必须不设 readTimeout，否则会被当成超时断开
            conn.readTimeout = if (path.contains("stream")) 0 else 20_000
            val reqHeaders = req.requestHeaders
            conn.setRequestProperty("Accept", reqHeaders["Accept"] ?: "*/*")
            reqHeaders["Cookie"]?.let { conn.setRequestProperty("Cookie", it) }
            reqHeaders["Authorization"]?.let { conn.setRequestProperty("Authorization", it) }
            conn.setRequestProperty("User-Agent", "ZenithMobile-WebView")

            if (conn.requestMethod != "GET" && conn.requestMethod != "HEAD") {
                conn.doOutput = true
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val ctype = conn.contentType ?: "application/json; charset=utf-8"
            val charset = Regex("charset=([^;]+)", RegexOption.IGNORE_CASE)
                .find(ctype)?.groupValues?.get(1)?.trim()?.ifEmpty { null } ?: "UTF-8"

            WebResourceResponse(ctype, charset, stream).also { resp ->
                resp.responseHeaders = conn.headerFields.orEmpty()
                    .filterKeys { it != null }
                    .mapValues { (_, v) -> v.firstOrNull() ?: "" }
                if (code !in 200..299) resp.setStatusCodeAndReasonPhrase(code, "Proxied")
            }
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
        return WebResourceResponse(
            "application/json; charset=utf-8",
            "UTF-8",
            ByteArrayInputStream(body.toByteArray())
        ).also { resp -> resp.setStatusCodeAndReasonPhrase(code, "Proxied") }
    }
}
