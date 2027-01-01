package com.zenithmobile.app.botctl

import android.content.Context

/**
 * BotCtl 面板配置存储。对应原 App 的 SharedPreferences "botctl4"。
 * 面板地址、账号、cookie、隐私开关都存这里。
 */
object BotCtlPrefs {
    private const val NAME = "botctl_zenith"
    private var appCtx: Context? = null

    fun init(ctx: Context) { appCtx = ctx.applicationContext }
    private fun sp() = appCtx!!.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    var host: String
        get() = sp().getString("host", "") ?: ""
        set(v) = sp().edit().putString("host", v).apply()
    var user: String
        get() = sp().getString("user", "admin") ?: "admin"
        set(v) = sp().edit().putString("user", v).apply()
    var pass: String
        get() = sp().getString("pass", "") ?: ""
        set(v) = sp().edit().putString("pass", v).apply()
    var cookie: String
        get() = sp().getString("cookie", "") ?: ""
        set(v) = sp().edit().putString("cookie", v).apply()
    var hideSensitive: Boolean
        get() = sp().getBoolean("hide_sensitive", false)
        set(v) = sp().edit().putBoolean("hide_sensitive", v).apply()

    /** 用户手动指定了面板地址：不要再用本机插件的配置去覆盖它 */
    var manual: Boolean
        get() = sp().getBoolean("manual", false)
        set(v) = sp().edit().putBoolean("manual", v).apply()

    /** 面板基础地址：host 可以带端口，也可以不带（默认 8080） */
    fun base(): String {
        var h = host.trim().trimEnd('/')
        if (h.isEmpty()) return ""
        if (!h.startsWith("http://") && !h.startsWith("https://")) h = "http://$h"
        val afterScheme = h.substringAfter("://")
        if (!afterScheme.contains(":")) h = "$h:8080"
        return h
    }

    fun configured(): Boolean = host.trim().isNotEmpty() && pass.trim().isNotEmpty()
}
