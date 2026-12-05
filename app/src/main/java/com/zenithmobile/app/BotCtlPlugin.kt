package com.zenithmobile.app

import android.content.Context
import java.io.File

/**
 * botctl-panel 插件专项管理。
 * 检测手机 Zenith 的 plugins/ 目录里有没有 botctl 插件，内置 jar 可一键安装。
 */
object BotCtlPlugin {
    const val ID = "botctl"

    fun detect(ctx: Context): Plugins.Info? =
        Plugins.list(ctx).firstOrNull { it.id.equals(ID, ignoreCase = true) }

    fun isInstalled(ctx: Context): Boolean = detect(ctx) != null

    /** 从 assets 内置的 jar 一键安装 */
    fun installBundled(ctx: Context): Result<Plugins.Info> = runCatching {
        val dir = Plugins.dir(ctx)
        val target = File(dir, "botctl-panel.jar")
        ctx.assets.open("plugins/botctl-panel.jar").use { input ->
            target.outputStream().use { out -> input.copyTo(out) }
        }
        // 若之前是禁用状态（.disabled），删掉旧的
        File(dir, "botctl-panel.jar.disabled").delete()
        Plugins.Info(
            jar = target,
            id = ID,
            version = "1.0.0",
            name = "BotCtl Panel",
            enabled = true
        )
    }

    /** 面板地址提示：手机本机跑插件时用 localhost:8080 */
    fun suggestedHost(): String = "localhost:8080"
}
