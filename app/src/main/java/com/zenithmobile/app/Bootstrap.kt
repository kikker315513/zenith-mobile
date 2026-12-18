package com.zenithmobile.app

import android.content.Context
import java.io.File

/**
 * 首次使用的"一键安装运行环境"：拷贝 jar + 解压 JRE + 生成配置。
 */
object Bootstrap {

    fun needsInstall(ctx: Context): Boolean {
        val jarOk = ConfigRepo.jarFile(ctx).let { it.exists() && it.length() > 1_000_000 }
        return !jarOk || !RuntimeManager.isInstalled(ctx)
    }

    fun install(ctx: Context, onProgress: (Int, String) -> Unit): Result<String> {
        return try {
            onProgress(0, "准备运行环境…")
            // 运行时文件不再内置：本地没有就联网下载分片（首次约 120M）
            val jar = ConfigRepo.jarFile(ctx)
            if (!jar.exists() || jar.length() < 1_000_000) {
                onProgress(1, "下载 ZenithProxy.jar（首次，约 61 MB）…")
                val fr = RuntimeFetch.fetch(ctx, "jar", jar) { pct, text ->
                    onProgress(1 + pct * 24 / 100, text)
                }
                fr.getOrThrow()
            }
            val pack = RuntimeManager.packFile(ctx)
            if (!pack.exists() || pack.length() < 1_000_000) {
                onProgress(25, "下载运行环境 JRE（首次，约 59 MB）…")
                val fr = RuntimeFetch.fetch(ctx, "jre", pack) { pct, text ->
                    onProgress(25 + pct * 20 / 100, text)
                }
                fr.getOrThrow()
            }

            onProgress(46, "检查 ZenithProxy.jar…")
            copyJarIfNeeded(ctx)

            val r = RuntimeManager.install(ctx) { pct, text ->
                onProgress(46 + pct * 50 / 100, text)
            }
            r.getOrThrow()

            onProgress(97, "写入配置…")
            ConfigRepo.apply(ctx)
            ensureBundledPlugins(ctx)
            LogBus.append("[系统] 运行环境安装完成：${r.getOrNull()?.lineSequence()?.firstOrNull() ?: ""}")
            Result.success(r.getOrNull() ?: "")
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * 内置插件（zn-state-bridge.jar）：把血量/饱食度/坐标/附近玩家写出来给 App 读。
     * 用户手动删了会补回来；BUNDLED_REV 变了（插件升级）就强制覆盖旧版本，
     * 否则老用户装的还是 1.0.0，读不到 near 字段。
     */
    private const val BUNDLED_REV = 4

    /**
     * 1.4.2：给所有账号补齐内置插件，并修掉老版本子账号的两个坑：
     *  - 1.3.4 新建的子账号被整体关了插件（pluginsEnabled=false）→ 恢复，状态桥要跑；
     *  - 子账号的面板插件停用（固定 8080，多开会抢端口），状态桥保持启用。
     *
     * 每个账号只在 Scope 里做一次；subPanelOff 只首次自动停用，之后用户手动改回不再干预。
     */
    fun ensureBundledPluginsAll(ctx: Context) {
        Accounts.list().forEach { a ->
            Scope.with(a.id) {
                runCatching { ensureBundledPlugins(ctx) }
                if (a.id != Accounts.MAIN) {
                    runCatching {
                        if (!Prefs.pluginsEnabled) Prefs.pluginsEnabled = true
                        if (!Prefs.subPanelOff) {
                            val pd = Plugins.dir(ctx)
                            val panel = File(pd, "botctl-panel.jar")
                            if (panel.exists()) panel.renameTo(File(pd, "botctl-panel.jar.disabled"))
                            Prefs.subPanelOff = true
                        }
                    }
                }
            }
        }
    }

    fun ensureBundledPlugins(ctx: Context) {
        runCatching {
            val dir = Plugins.dir(ctx)
            dir.mkdirs()
            val force = Prefs.bundledPluginRev < BUNDLED_REV
            val names = ctx.assets.list("plugins").orEmpty()
            names.filter { it.endsWith(".jar") }.forEach { name ->
                val target = File(dir, name)
                if (!force) {
                    if (target.exists() && target.length() > 0) return@forEach
                    if (File(dir, "$name.disabled").exists()) return@forEach
                }
                // 被用户禁用过的不强行启用，只替换文件内容
                val disabled = File(dir, "$name.disabled")
                val out = if (disabled.exists()) disabled else target
                ctx.assets.open("plugins/$name").use { input ->
                    out.outputStream().use { o -> input.copyTo(o) }
                }
                if (out != target) target.delete()
                LogBus.append(
                    if (force) "[系统] 内置插件已更新 $name" else "[系统] 已安装内置插件 $name"
                )
            }
            if (force) Prefs.bundledPluginRev = BUNDLED_REV
        }
    }

    private fun copyJarIfNeeded(ctx: Context) {
        val target = ConfigRepo.jarFile(ctx)
        target.parentFile?.mkdirs()
        if (target.exists() && target.length() > 1_000_000) return
        // 不再内置 jar：调用方 install() 已先联网下载，到这里还没有就是真的缺
        throw IllegalStateException("ZenithProxy.jar 未下载成功，请检查网络后重试")
    }

    /** 重新下载 jar（换通道失败/文件损坏时用）；调用方需在后台线程 */
    fun restoreBundledJar(ctx: Context): Boolean = runCatching {
        val target = ConfigRepo.jarFile(ctx)
        // 清掉已下载的分片缓存，强制重新拉取
        File(ctx.cacheDir, "fetch-jar").deleteRecursively()
        target.delete()
        RuntimeFetch.fetch(ctx, "jar", target) { _, _ -> }.getOrThrow()
        target.exists()
    }.getOrDefault(false)
}
