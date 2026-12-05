package com.zenithmobile.app.ui.web

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.json.JSONObject

/**
 * WebView 页面（Compose 包装器）。
 *
 * ★ 三处不能漏：
 *   1. shouldOverrideUrlLoading 拦掉外部 URL —— 否则 addJavascriptInterface
 *      暴露的桥接会被任意站点调用（页面里能直接调 startActivity、读配置）。
 *   2. onRelease 里 destroy() —— WebView 泄漏会持续吃内存，而这个 App
 *      本身已经跑着一个 600MB 的代理 JVM，内存余量不多。
 *   3. onPause/onResume —— WebView 有自己的渲染线程和定时器，不暂停会
 *      在后台继续耗电。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebPage(
    assetPath: String,
    onBridge: (method: String, args: JSONObject) -> BridgeResult,
    modifier: Modifier = Modifier,
    embed: Boolean = false,
    onWebViewReady: (WebView) -> Unit = {},
    onPageLoaded: (WebView) -> Unit = {},
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var webRef by remember { mutableStateOf<WebView?>(null) }

    WebAssetServer.init(ctx)

    AndroidView(
        modifier = modifier,
        factory = {
            WebView(it).apply {
                // 只允许本地 assets；不给文件系统的读权限
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mediaPlaybackRequiresUserGesture = true
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                settings.setGeolocationEnabled(false)
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                // 页面背景跟 Compose 背景一致，避免切换时闪白
                setBackgroundColor(AndroidColor.TRANSPARENT)

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        v: WebView,
                        request: WebResourceRequest
                    ): Boolean {
                        val url = request.url.toString()
                        // 只放行 AssetLoader 自己的源；其余一律拦下（不外跳）。
                        // 否则 addJavascriptInterface 暴露的桥接会被任意站点调用。
                        return !url.startsWith(WebAssetServer.ASSET_ORIGIN)
                    }

                    override fun shouldInterceptRequest(
                        v: WebView,
                        request: WebResourceRequest
                    ) = WebAssetServer.handle(request)

                    override fun onPageFinished(v: WebView, url: String) {
                        // ★ 诊断：把「JS 有没有跑完 + 有没有报错」读回来
                        v.evaluateJavascript(
                            "(function(){try{var p=document.querySelector(\".page--active\");var d=p?p.querySelector(\".doc\"):null;var h=document.querySelector(\".doc h1\");var sc=document.getElementById(\"scroll\");function r(el){if(!el)return null;var b=el.getBoundingClientRect();return [Math.round(b.width),Math.round(b.height),Math.round(b.top)];}var de=document.documentElement, cs=getComputedStyle(de);return JSON.stringify({iw:innerWidth,ih:innerHeight,dpr:devicePixelRatio,active:p?p.id:null,pageRect:r(p),docRect:r(d),scrollRect:r(sc),bodyH:document.body.scrollHeight,h1:h?h.textContent.slice(0,18):null,h1Rect:r(h),h1Color:h?getComputedStyle(h).color:null,pageDisplay:p?getComputedStyle(p).display:null,docOpacity:d?getComputedStyle(d).opacity:null,docVis:d?getComputedStyle(d).visibility:null,bg:cs.getPropertyValue(\"--background\").trim(),fg:cs.getPropertyValue(\"--on-background\").trim(),rootBg:getComputedStyle(document.body).backgroundColor,cls:de.className})}catch(e){return \"probe fail: \"+e}})()"
                        ) { r -> android.util.Log.w("ZenithWeb", "probe=$r") }
                        // 嵌入模式：宿主已提供顶栏和返回，页面自己的顶栏要藏掉，
                        // 否则会出现双标题栏。必须在页面加载完后注入。
                        if (embed) {
                            v.evaluateJavascript(
                                "document.documentElement.classList.add('embed');",
                                null
                            )
                        }
                        // 页面就绪：此时 JS 上下文才存在，
                        // 主题下发、状态推送都要放在这一步之后
                        onPageLoaded(v)
                    }
                }

                // ★ 诊断：把页面控制台输出转到 logcat（tag ZenithWeb）。
                //   没有 WebChromeClient 时 JS 报错是静默的 —— 页面会直接白屏。
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                        android.util.Log.w(
                            "ZenithWeb",
                            "${m.message()} @ ${m.sourceId()}:${m.lineNumber()}"
                        )
                        return true
                    }
                }

                addJavascriptInterface(WebBridge(onBridge), "Zenith")

                webRef = this
                loadUrl(WebAssetServer.ASSET_ORIGIN + "/assets/" + assetPath)
                onWebViewReady(this)
            }
        },
        onRelease = { web ->
            web.removeJavascriptInterface("Zenith")
            web.stopLoading()
            web.loadUrl("about:blank")
            web.destroy()
            if (webRef === web) webRef = null
        },
    )

    // 前后台：WebView 的渲染线程与定时器必须跟着生命周期走
    DisposableEffect(lifecycleOwner, webRef) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> webRef?.onResume()
                Lifecycle.Event.ON_PAUSE -> webRef?.onPause()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/**
 * 把当前状态整帧推给页面。
 *
 * ★ 页面里的 window.__onState 收到后只做局部更新，不整体重建 DOM ——
 *   这对应 Compose 侧「零重组」的目标。
 */
fun pushState(web: WebView?, json: JSONObject) {
    if (web == null) return
    val js = "window.__onState && window.__onState(${json});"
    web.evaluateJavascript(js, null)
}

/**
 * 异步结果回填：对应前端 window.__resolve(id, payload)。
 */
fun pushResult(web: WebView?, id: String, json: JSONObject) {
    if (web == null) return
    val safeId = id.replace("'", "")
    val js = "window.__resolve && window.__resolve('$safeId', ${json});"
    web.evaluateJavascript(js, null)
}

/**
 * 主题同步：把 Compose 的 colorScheme 转成 CSS 变量下发。
 *
 * ★ 深色模式和 Android 12+ 的动态取色（壁纸取色）只有 Compose 侧算得出来，
 *   WebView 的 prefers-color-scheme 拿不到壁纸色，所以必须显式下发。
 */
fun syncTheme(web: WebView?, dark: Boolean, primary: Int, onPrimary: Int,
              background: Int, onBackground: Int, surface: Int, onSurface: Int,
              surfaceVariant: Int, onSurfaceVariant: Int, outlineVariant: Int,
              error: Int, primaryContainer: Int, onPrimaryContainer: Int) {
    if (web == null) return
    // ★ 契约：前端 window.__syncTheme(vars) 接收「变量名 → 颜色值」的映射，
    //   并自己 setProperty 到 :root。Kotlin 这边直接给映射，不要塞 CSS 字符串。
    val vars = JSONObject()
        .put("--primary", hex(primary))
        .put("--on-primary", hex(onPrimary))
        .put("--primary-container", hex(primaryContainer))
        .put("--on-primary-container", hex(onPrimaryContainer))
        .put("--background", hex(background))
        .put("--on-background", hex(onBackground))
        .put("--surface", hex(surface))
        .put("--on-surface", hex(onSurface))
        .put("--surface-variant", hex(surfaceVariant))
        .put("--on-surface-variant", hex(onSurfaceVariant))
        .put("--outline-variant", hex(outlineVariant))
        .put("--error", hex(error))
        .put("--surface-container-low", hex(surface))
        // 深浅模式：前端据此切 html[data-theme]
        .put("--theme", if (dark) "dark" else "light")

    // 两步：先设 data-theme（决定用哪套令牌），再覆盖变量（动态取色等实际取值）
    web.evaluateJavascript(
        "document.documentElement.setAttribute('data-theme','${if (dark) "dark" else "light"}');",
        null
    )
    web.evaluateJavascript(
        "window.__syncTheme && window.__syncTheme($vars);",
        null
    )
}

/** 0xAARRGGBB → #RRGGBB */
private fun hex(c: Int): String = String.format("#%06X", 0xFFFFFF and c)
