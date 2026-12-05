package com.zenithmobile.app.botctl

import android.content.Context
import com.zenithmobile.app.ConfigRepo
import org.json.JSONObject
import java.io.File

/**
 * 自动获取 BotCtl 面板凭据。
 *
 * botctl-panel 插件装在手机本机的 ZenithProxy 里，首次启动会把自己的配置写到
 * <工作目录>/plugins/botctl/config.json，含 port / username / password。
 * App 与插件同机同沙盒，直接读这个文件即可，用户无需手动填地址和密码。
 */
object BotCtlAuto {

    fun configFile(ctx: Context): File =
        File(File(ConfigRepo.dir(ctx), "plugins/botctl"), "config.json")

    data class Creds(val host: String, val user: String, val pass: String)

    /** 读取插件配置；读不到返回 null（说明插件还没跑过或没装） */
    fun read(ctx: Context): Creds? {
        val f = configFile(ctx)
        if (!f.exists() || f.length() < 10) return null
        return runCatching {
            val o = JSONObject(f.readText())
            val port = o.optInt("port", 8080)
            val user = o.optString("username").ifEmpty { "admin" }
            val pass = o.optString("password")
            if (pass.isEmpty()) null else Creds("localhost:$port", user, pass)
        }.getOrNull()
    }

    /**
     * 把读到的凭据写进 Prefs（覆盖旧的）。返回是否成功。
     * 插件配置里地址恒为 localhost，因为插件就跑在手机上的代理进程里。
     */
    fun applyToPrefs(ctx: Context): Boolean {
        val c = read(ctx) ?: return false
        BotCtlPrefs.host = c.host
        BotCtlPrefs.user = c.user
        BotCtlPrefs.pass = c.pass
        return true
    }

    /** 自动准备并登录：有配置就直接连 */
    suspend fun autoConnect(ctx: Context): Result<String> {
        if (!applyToPrefs(ctx)) {
            return Result.failure(Exception("没有找到插件配置，请先启动一次代理让插件生成配置"))
        }
        return BotCtlApi.login()
    }
}
