package com.zenithmobile.app.ui.web

import android.webkit.JavascriptInterface
import org.json.JSONObject

/**
 * JS → Kotlin 唯一入口。
 *
 * ★ 为什么只有一个方法：Prefs 有 47 项，如果一个配置一个 @JavascriptInterface，
 *   桥接面会膨胀到几十个方法，WebView 每次调用都要跨 JNI，方法数一多
 *   维护成本和出错概率都上去。改成「整帧下发 + 通用调用」两个方向就够。
 *
 * 调用契约（前端 app.js 里的 call()）：
 *   request  : { method: String, args: JSONObject }
 *   response : { data: Any }                      同步有结果
 *            | { pending: String }                异步，等 Kotlin 回调 __resolve
 *            | { error: String }                  出错
 *
 * ★ @JavascriptInterface 的方法运行在 WebView 的 JavaBridge 线程上，
 *   所以这里只做「解析 + 派发」，绝不做耗时 I/O。
 */
class WebBridge(
    private val dispatcher: (method: String, args: JSONObject) -> BridgeResult
) {

    @JavascriptInterface
    fun call(method: String, argsJson: String): String {
        return try {
            val args = if (argsJson.isBlank()) JSONObject() else JSONObject(argsJson)
            when (val r = dispatcher(method, args)) {
                is BridgeResult.Immediate -> r.json.toString()
                is BridgeResult.Pending -> JSONObject()
                    .put("pending", r.id)
                    .toString()
            }
        } catch (t: Throwable) {
            JSONObject()
                .put("error", t.message ?: t.javaClass.simpleName)
                .toString()
        }
    }
}

/** 桥接返回值 */
sealed interface BridgeResult {
    /** 立即有结果 */
    data class Immediate(val json: JSONObject) : BridgeResult

    /** 异步：Kotlin 完成后调用 [WebPage.pushResult] 回填 */
    data class Pending(val id: String) : BridgeResult
}
