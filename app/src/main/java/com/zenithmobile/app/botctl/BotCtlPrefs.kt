package com.zenithmobile.app.botctl

import android.content.Context

/**
 * BotCtl 面板配置存储。对应原 App 的 SharedPreferences "botctl4"。
 * 面板地址、账号、cookie、隐私开关、账号列表、服务器列表都存这里。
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
    var nearbyNotify: Boolean
        get() = sp().getBoolean("nearby_notify", false)
        set(v) = sp().edit().putBoolean("nearby_notify", v).apply()
    var accountsJson: String
        get() = sp().getString("accounts", "[]") ?: "[]"
        set(v) = sp().edit().putString("accounts", v).apply()
    var serversJson: String
        get() = sp().getString("servers", "[]") ?: "[]"
        set(v) = sp().edit().putString("servers", v).apply()
    var lastPremium: String
        get() = sp().getString("last_premium", "") ?: ""
        set(v) = sp().edit().putString("last_premium", v).apply()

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
