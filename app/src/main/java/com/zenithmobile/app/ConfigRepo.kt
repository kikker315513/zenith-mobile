package com.zenithmobile.app

import android.content.Context
import org.json.JSONObject

/**
 * 负责在手机存储里生成 / 修改 ZenithProxy 的两个配置文件：
 *  - config.json        : 代理主配置（服务器地址、viaversion、账号…）
 *  - launch_config.json : 启动器配置（构建通道、是否自动更新）
 *
 * 字段名全部按官方 3.8.2 生成的默认配置核对过，不是猜的。
 */
object ConfigRepo {

    const val CONFIG = "config.json"
    const val LAUNCH = "launch_config.json"

    /**
     * 数据目录：优先用「应用专属外部目录」—— /sdcard/Android/data/<包名>/files/zenith
     * 用户在文件管理器里能直接看到、导出 config / jar / 插件，无需 root；卸载时系统会一起清掉。
     * 外部目录不可用时（极少）回退到私有 filesDir。
     *
     * 注意：JRE 不在这里（RuntimeManager.jreDir），它必须留在私有目录才能 exec。
     */
    @Volatile
    private var migrated = false

    /** 账号目录缓存：dir() 每次刷新都要调，别每次都拼路径 + stat（多开时按 id 分开存） */
    private val dirCache = java.util.concurrent.ConcurrentHashMap<String, java.io.File>()

    /**
     * 共享根目录：jar、运行时不跟着账号走，只存一份。
     * 主账号的工作目录就是它（和历史版本完全一致）。
     */
    fun root(ctx: Context): java.io.File {
        val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        return java.io.File(base, "zenith").also {
            if (!it.exists()) it.mkdirs()
            // 迁移只做一次：dir() 被高频调用（每次刷新读 jar/config），
            // 每做一次 FUSE stat 都是主线程卡顿来源。
            if (!migrated) {
                synchronized(this) {
                    if (!migrated) {
                        migrateFromPrivate(ctx, it)
                        migrated = true
                    }
                }
            }
        }
    }

    /**
     * 当前账号的工作目录。主账号 = 根目录；其它账号在 `accounts/<id>` 下。
     * 目录里放 config.json / launch_config.json / log / maps / plugins / zn-state.json。
     */
    fun dir(ctx: Context): java.io.File {
        val who = Scope.current()
        dirCache[who]?.let { return it }
        val root = root(ctx)
        if (who == Accounts.MAIN) {
            dirCache[who] = root
            return root
        }
        val d = java.io.File(java.io.File(root, "accounts"), who)
        if (!d.exists()) {
            d.mkdirs()
            // 新账号要能加载内置插件：把根目录的插件拷一份过来（都是几十 KB）
            runCatching {
                java.io.File(root, "plugins").listFiles()?.forEach { src ->
                    if (src.isFile && src.name.endsWith(".jar")) {
                        src.copyTo(java.io.File(java.io.File(d, "plugins").apply { mkdirs() }, src.name), overwrite = true)
                    }
                }
            }
        }
        dirCache[who] = d
        return d
    }

    /** 一次性把旧私有目录 files/zenith 的内容搬到外部目录，保留用户已有配置和插件 */
    private fun migrateFromPrivate(ctx: Context, target: java.io.File) {
        val old = java.io.File(ctx.filesDir, "zenith")
        if (!old.exists() || old.absolutePath == target.absolutePath) return
        val flag = java.io.File(target, ".migrated")
        if (flag.exists()) return
        runCatching {
            old.walkTopDown().forEach { src ->
                if (src == old) return@forEach
                val rel = src.relativeTo(old)
                val dst = java.io.File(target, rel.path)
                if (src.isDirectory) dst.mkdirs()
                else if (!dst.exists() || dst.length() < src.length()) src.copyTo(dst, overwrite = true)
            }
            flag.writeText("1")
            LogBus.append("[系统] 数据已迁移到公共目录：${target.absolutePath}")
        }
    }

    /** 供 UI 显示当前数据目录路径 */
    fun displayPath(ctx: Context): String = dir(ctx).absolutePath

    fun configFile(ctx: Context) = java.io.File(dir(ctx), CONFIG)

    fun launchFile(ctx: Context) = java.io.File(dir(ctx), LAUNCH)

    /** jar 只有一份，放在共享根目录；工作目录（cwd）才分账号 */
    fun jarFile(ctx: Context) = java.io.File(root(ctx), "ZenithProxy.jar")

    private fun ensureDir(ctx: Context) {
        val d = dir(ctx)
        if (!d.exists()) d.mkdirs()
        if (!configFile(ctx).exists()) {
            ctx.assets.open("config.template.json").use { input ->
                configFile(ctx).outputStream().use { out -> input.copyTo(out) }
            }
        }
    }

    /** 把 App 里的设置写进 config.json，返回写入后的 JSON 文本 */
    fun apply(ctx: Context): String {
        ensureDir(ctx)
        val root = JSONObject(configFile(ctx).readText())

        // ---- 本机监听（手机客户端 / 局域网客户端连接的入口）----
        val server = root.optJSONObject("server") ?: JSONObject().also { root.put("server", it) }
        server.put("enabled", true)
        val bind = server.optJSONObject("bind") ?: JSONObject().also { server.put("bind", it) }
        // 默认只绑 127.0.0.1（本机）；用户在设置里打开「允许局域网」才监听 0.0.0.0
        bind.put("address", if (Prefs.allowLanClients) "0.0.0.0" else "127.0.0.1")
        bind.put("port", Prefs.bindPort)

        // 客户端 -> 代理这一段的身份校验。verifyUsers=true 时离线客户端会被踢
        // （Failed to verify username / 无效会话），手机上默认关掉。
        val allowOffline = Prefs.allowOfflineClients
        server.put("verifyUsers", !allowOffline)
        // 白名单在离线账号下不会自动收录（官方只在非离线账号时 autoAddClient），
        // 空列表会把所有人挡在 "no whitelist?"，所以允许离线连入时一并关掉。
        val extra = server.optJSONObject("extra")
            ?: JSONObject().also { server.put("extra", it) }
        val wl = extra.optJSONObject("whitelist")
            ?: JSONObject().also { extra.put("whitelist", it) }
        wl.put("enable", !allowOffline)

        // ---- 目标 MC 服务器 ----
        val client = root.optJSONObject("client") ?: JSONObject().also { root.put("client", it) }
        val dest = client.optJSONObject("server") ?: JSONObject().also { client.put("server", it) }
        dest.put("address", Prefs.serverHost)
        dest.put("port", Prefs.serverPort)
        client.put("autoConnect", Prefs.autoConnect)

        // ---- ViaVersion（核心：不同 MC 版本靠它翻译协议）----
        val via = client.optJSONObject("viaversion")
            ?: JSONObject().also { client.put("viaversion", it) }
        via.put("enabled", true)
        via.put("disableOn2b2t", Prefs.disableViaOn2b2t)
        if (Prefs.autoProtocol) {
            via.put("autoProtocolVersion", true)
            // 保留 protocolVersion 但不参与工作，写一个合法值避免历史配置干扰
            via.put("protocolVersion", McVersions.protocolOf(Prefs.targetVersion) ?: 769)
        } else {
            via.put("autoProtocolVersion", false)
            via.put("protocolVersion", Prefs.protocolVersion)
        }

        // 玩家 -> 代理这段也让 ViaVersion 接管，这样客户端用什么版本都能进
        val serverVia = server.optJSONObject("viaversion")
            ?: JSONObject().also { server.put("viaversion", it) }
        serverVia.put("enabled", true)
        serverVia.put("autoRemoveFromPipeline", true)

        // ---- 账号 ----
        val auth = root.optJSONObject("authentication")
            ?: JSONObject().also { root.put("authentication", it) }
        auth.put("accountType", Prefs.accountType)
        if (Prefs.username.isNotEmpty()) auth.put("username", Prefs.username)
        if (Prefs.email.isNotEmpty()) auth.put("email", Prefs.email)
        auth.put("openBrowserOnLogin", false)
        // 离线兼容模式：LoginStart 发全零 UUID，服务器才不会把离线客户端误判成
        // "第三方认证服务器"（3c3u.org 实测：发 nameUUID 会被要求正版验证并踢掉）
        if (Prefs.accountType.equals("offline", true) && Prefs.offlineCompat) {
            auth.put("offlineUUID", "00000000-0000-0000-0000-000000000000")
        } else {
            auth.remove("offlineUUID")
        }

        // ---- Discord 集成（官方自带，填 token + 频道 ID 就能在 DC 里收通知/发指令）----
        val dc = root.optJSONObject("discord")
            ?: JSONObject().also { root.put("discord", it) }
        dc.put("enable", Prefs.discordEnable)
        if (Prefs.discordToken.isNotEmpty()) dc.put("token", Prefs.discordToken.trim())
        if (Prefs.discordChannelId.isNotEmpty()) dc.put("channelId", Prefs.discordChannelId.trim())

        // ---- 插件系统（官方只支持 java 通道）----
        val pl = root.optJSONObject("plugins")
            ?: JSONObject().also { root.put("plugins", it) }
        pl.put("enabled", Prefs.pluginsEnabled)

        // ---- 手机上没有终端窗口，关掉 Discord / 数据库等无关重组件 ----
        root.optJSONObject("interactiveTerminal")?.put("enable", true)
        root.optJSONObject("autoUpdater")?.put("shouldReconnectAfterAutoUpdate", false)

        val text = root.toString(2)
        configFile(ctx).writeText(text)

        writeLaunchConfig(ctx)
        return text
    }

    /**
     * launch_config.json 决定 ZenithProxy 用哪个构建通道、会不会自己下载新 jar。
     * 手机上必须关掉自动更新，否则它会把内置 jar 替换掉并在后台重启。
     */
    fun writeLaunchConfig(ctx: Context) {
        ensureDir(ctx)
        val channel = Prefs.releaseChannel
        val version = Prefs.channelVersion
        val o = JSONObject()
        o.put("auto_update", false)
        o.put("auto_update_launcher", false)
        o.put("release_channel", channel)
        o.put("version", version)
        o.put("local_version", version)
        o.put("repo_owner", "rfresh2")
        o.put("repo_name", "ZenithProxy")
        launchFile(ctx).writeText(o.toString(2))
    }

    fun readRaw(ctx: Context): String {
        ensureDir(ctx)
        return configFile(ctx).readText()
    }

    fun writeRaw(ctx: Context, text: String) {
        ensureDir(ctx)
        JSONObject(text) // 先校验，非法 JSON 直接抛异常给调用方
        configFile(ctx).writeText(text)
    }

    /** 当前状态下 viaversion 块的样子，用于界面展示 */
    fun viaSummary(): String {
        return if (Prefs.autoProtocol) {
            "自动识别（${Prefs.targetVersion} 原生协议）"
        } else {
            "锁定协议 ${Prefs.protocolVersion}（${Prefs.targetVersion}）"
        }
    }
}
