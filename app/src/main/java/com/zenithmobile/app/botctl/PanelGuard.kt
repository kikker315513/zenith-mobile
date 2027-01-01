package com.zenithmobile.app.botctl

import android.content.Context
import org.json.JSONObject

/**
 * 面板安全（对应 issue #2：不需要密码就能发包给面板拿地图图片）。
 *
 * 根因在插件侧：botctl-panel 把 `/maps` 下的图当静态文件直接托管，
 * 只要 port 能被访问到，不带任何凭据也能把图下走；`/api` 下也有一批
 * 只校验 body 里 user/pass 的路由，密码为空时等于全开。
 *
 * 我们能改的是它读的那份 config.json：没有密码就生成一个强密码写进去，
 * 面板随之开启鉴权，App 再从同一个文件把密码读回来自动登录。
 * 顺手把 authEnabled 显式写成 true，避免默认值在不同版本里不一致。
 */
object PanelGuard {

    private const val ALPHABET = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    /** 现成的密码有就复用（用户自己设过的不动） */
    fun ensurePassword(ctx: Context): Result<String> {
        val f = BotCtlAuto.configFile(ctx)
        if (!f.exists() || f.length() < 2) {
            return Result.failure(Exception("还没有插件配置文件，先启动一次代理"))
        }
        return runCatching {
            val o = JSONObject(f.readText())
            val old = o.optString("password").trim()
            if (old.isNotEmpty()) {
                o.put("authEnabled", true)
                f.writeText(o.toString(2))
                return@runCatching old
            }
            val pwd = randomPassword(16)
            o.put("password", pwd)
            o.put("authEnabled", true)
            if (o.optString("username").isEmpty()) o.put("username", "admin")
            f.writeText(o.toString(2))

            // 让 App 立刻能用新密码连面板，不用等下次读配置。
            // ★ 手动指定了别的面板时不能动：这里改的是本机插件，覆盖掉就连不回用户填的那台了。
            //   改回自动时会重新读配置，新密码不会丢。
            if (!BotCtlPrefs.manual) {
                val port = o.optInt("port", 8080)
                BotCtlPrefs.host = "localhost:$port"
                BotCtlPrefs.user = o.optString("username").ifEmpty { "admin" }
                BotCtlPrefs.pass = pwd
                BotCtlPrefs.cookie = ""
            }
            pwd
        }
    }

    /** 配置已经生成、但密码是空的。还没生成配置不算（插件第一次启动会自己写一个随机密码） */
    fun needsPassword(ctx: Context): Boolean = runCatching {
        val f = BotCtlAuto.configFile(ctx)
        f.exists() && f.length() > 2 && JSONObject(f.readText()).optString("password").isBlank()
    }.getOrDefault(false)

    private fun randomPassword(n: Int): String {
        val rnd = java.security.SecureRandom()
        return (1..n).map { ALPHABET[rnd.nextInt(ALPHABET.length)] }.joinToString("")
    }
}
