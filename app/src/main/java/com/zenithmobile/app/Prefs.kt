package com.zenithmobile.app

import android.content.Context
import android.content.SharedPreferences

/**
 * 全部可配置项的唯一来源。ConfigRepo 会把这里的值写进 ZenithProxy 的 config.json。
 */
object Prefs {

    private lateinit var prefs: SharedPreferences
    private lateinit var sp: Store

    fun init(ctx: Context) {
        // 账号要先就位：Store 的键前缀取决于「当前是哪个账号」
        Accounts.init(ctx)
        prefs = ctx.getSharedPreferences("zenith_mobile", Context.MODE_PRIVATE)
        sp = Store(prefs)
        migrateLegacyLogin()
        migrateLoginCommand()
    }

    /**
     * 1.3.3 起登录指令只有一个框：用户直接填「/login 你的密码」。
     *
     * 旧版是「服务器密码」+「指令模板（{password} 占位）」两个框，
     * 很多人不知道该填哪个，填了密码不填模板、或者模板里没写 {password}，
     * 结果进服什么也不发。这里在升级时把两个框的内容合成一句真指令，
     * 用户打开设置就能看到自己那条现成的。
     */
    private fun migrateLoginCommand() {
        if (sp.contains("login_cmd_one")) return
        val tpl = sp.getString("login_cmd_tpl", "/login {password}") ?: "/login {password}"
        val pwd = sp.getString("server_password", "") ?: ""
        val user = sp.getString("username", "") ?: ""
        val merged = tpl.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            // 没填密码时，含 {password} 的那条发出去只会报错，迁移时直接丢掉
            .filter { !(pwd.isBlank() && it.contains("{password}")) }
            .joinToString("\n") { it.replace("{password}", pwd).replace("{user}", user) }
        sp.edit().putString("login_cmd_one", merged).apply()
    }

    /**
     * 老版本只有一坨 auto_login_cmds 文本框。升级后拆成「登录指令模板 + 追加指令」，
     * 第一条当模板（顺手把示例里的"你的密码"换成占位符），剩下的进追加区。
     */
    private fun migrateLegacyLogin() {
        if (sp.contains("login_cmd_tpl")) return
        val legacy = sp.getString("auto_login_cmds", null) ?: return
        val lines = legacy.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        if (lines.isEmpty()) return
        val first = lines.first()
            .replace("你的密码", "{password}")
            .replace("你的密碼", "{password}")
        sp.edit()
            .putString("login_cmd_tpl", first)
            .putString("extra_cmds", lines.drop(1).joinToString("\n"))
            .apply()
    }

    /**
     * 代理监听地址：false（默认）= 只监听 127.0.0.1，本机才能连；
     * true = 0.0.0.0，同一 WiFi / 热点 / VPN 的其它设备也能连进来。
     *
     * ★ 为什么默认关：连进来的人不用过正版验证就能进代理（见 allowOfflineClients），
     *   公共 WiFi 下等于把入口敞开。需要局域网 / 串流时再去设置里显式打开。
     */
    var allowLanClients: Boolean
        get() = sp.getBoolean("allow_lan_clients", false)
        set(v) = sp.edit().putBoolean("allow_lan_clients", v).apply()

    // ---- 目标 MC 服务器 ----
    var serverHost: String
        get() = sp.getString("server_host", "2b2t.org") ?: "2b2t.org"
        set(v) = sp.edit().putString("server_host", v.trim()).apply()

    var serverPort: Int
        get() = sp.getInt("server_port", 25565)
        set(v) = sp.edit().putInt("server_port", v).apply()

    // ---- 本机监听（手机 / 局域网 / VPN 都连这个端口）----
    var bindPort: Int
        get() = sp.getInt("bind_port", 25565)
        set(v) = sp.edit().putInt("bind_port", v).apply()

    // ---- 版本兼容 ----
    /** 目标服务器的 MC 版本，默认 1.21.4（代理原生支持，最稳） */
    var targetVersion: String
        get() = sp.getString("target_version", McVersions.DEFAULT) ?: McVersions.DEFAULT
        set(v) = sp.edit().putString("target_version", v).apply()

    /** true = 让 ViaVersion 自己嗅探（1.21.4 原生时推荐） */
    var autoProtocol: Boolean
        get() = sp.getBoolean("auto_protocol", true)
        set(v) = sp.edit().putBoolean("auto_protocol", v).apply()

    /** autoProtocol = false 时使用的协议号 */
    var protocolVersion: Int
        get() = sp.getInt("protocol_version", 769)
        set(v) = sp.edit().putInt("protocol_version", v).apply()

    /** ViaVersion 是否在 2b2t 上禁用（官方默认 true） */
    var disableViaOn2b2t: Boolean
        get() = sp.getBoolean("disable_via_2b2t", true)
        set(v) = sp.edit().putBoolean("disable_via_2b2t", v).apply()

    // ---- 账号 ----
    var accountType: String
        get() = sp.getString("account_type", "device_code") ?: "device_code"
        set(v) = sp.edit().putString("account_type", v).apply()

    var username: String
        get() = sp.getString("username", "") ?: ""
        set(v) = sp.edit().putString("username", v.trim()).apply()

    var email: String
        get() = sp.getString("email", "") ?: ""
        set(v) = sp.edit().putString("email", v.trim()).apply()

    /**
     * 离线账号进「混合验证服」（3c3u 这类 simultaneously 支持正版/离线的服）用。
     *
     * 打开后 config 里写 offlineUUID = 全零，登录时 LoginStart 发 0000...0000，
     * 服务器据此判定为纯离线客户端 → 不发加密请求 → 直接放行。
     * 如果客户端发的是按名字算出来的 UUID，服务器会当成「第三方认证」并踢掉：
     *   You are not logged into your Minecraft online account.
     *   We do not accept third-party auth server. Please use offline account instead.
     */
    var offlineCompat: Boolean
        get() = sp.getBoolean("offline_compat", true)
        set(v) = sp.edit().putBoolean("offline_compat", v).apply()

    var autoConnect: Boolean
        get() = sp.getBoolean("auto_connect", true)
        set(v) = sp.edit().putBoolean("auto_connect", v).apply()

    /**
     * 是否允许离线客户端连进「手机上的代理服务器」。
     *
     * 对应 config 的 server.verifyUsers（取反）。开着时 verifyUsers=false，
     * 代理不再要求客户端做 Mojang 校验，离线客户端能进；
     * 关掉时 verifyUsers=true，离线客户端会报 Failed to verify username，
     * 正版客户端令牌失效则报「登录失败：无效会话」。
     */
    var allowOfflineClients: Boolean
        get() = sp.getBoolean("allow_offline_clients", true)
        set(v) = sp.edit().putBoolean("allow_offline_clients", v).apply()

    // ---- 性能 ----
    var maxHeapMb: Int
        get() = sp.getInt("max_heap", 512)
        set(v) = sp.edit().putInt("max_heap", v).apply()

    var keepAwake: Boolean
        get() = sp.getBoolean("keep_awake", true)
        set(v) = sp.edit().putBoolean("keep_awake", v).apply()

    // ---- 保活（:guard 守护进程）----

    /** 总开关：默认关。开了才会启用看门狗和自愈闹钟，需要用户自己授权 */
    // ★ 保活管的是整个 App 进程，不属于某个账号，所以直接读写不带前缀的键。
    //   以前走 Store，切到子账号查看时读到的是子账号那份（默认关），
    //   主账号的保活会跟着一起失效。跨进程判断请用 GuardState.isEnabled。
    var guardEnabled: Boolean
        get() = prefs.getBoolean("guard_enabled", false)
        set(v) = prefs.edit().putBoolean("guard_enabled", v).apply()

    /** 最近一次体检时间，界面显示「多久没体检了」 */
    var guardCheckedAt: Long
        get() = sp.getLong("guard_checked_at", 0L)
        set(v) = sp.edit().putLong("guard_checked_at", v).apply()

    // ---- jar 通道 ----
    /** 例如 java.1.21.4 */
    var releaseChannel: String
        get() = sp.getString("release_channel", "java.1.21.4") ?: "java.1.21.4"
        set(v) = sp.edit().putString("release_channel", v).apply()

    /** 例如 3.8.2+java.1.21.4 */
    var channelVersion: String
        get() = sp.getString("channel_version", "3.8.2+java.1.21.4") ?: "3.8.2+java.1.21.4"
        set(v) = sp.edit().putString("channel_version", v).apply()

    // ---- 一次性提示标记 ----
    fun getInstalledOnce(): Boolean = prefs.getBoolean("flag_first_open", false)
    fun setInstalledOnce() = prefs.edit().putBoolean("flag_first_open", true).apply()

    fun getBatteryAsked(): Boolean = prefs.getBoolean("flag_battery_asked", false)
    fun setBatteryAsked() = prefs.edit().putBoolean("flag_battery_asked", true).apply()

    // ---- Discord 机器人（ZenithProxy 原生支持）----
    var discordEnable: Boolean
        get() = sp.getBoolean("discord_enable", false)
        set(v) = sp.edit().putBoolean("discord_enable", v).apply()

    var discordToken: String
        get() = sp.getString("discord_token", "") ?: ""
        set(v) = sp.edit().putString("discord_token", v.trim()).apply()

    var discordChannelId: String
        get() = sp.getString("discord_channel_id", "") ?: ""
        set(v) = sp.edit().putString("discord_channel_id", v.trim()).apply()

    // ---- 插件系统 ----
    /** 子账号建号时是否已经自动停用过面板插件（只做一次，之后用户手动改了不再动） */
    var subPanelOff: Boolean
        get() = sp.getBoolean("sub_panel_off", false)
        set(v) = sp.edit().putBoolean("sub_panel_off", v).apply()

    var pluginsEnabled: Boolean
        get() = sp.getBoolean("plugins_enabled", true)
        set(v) = sp.edit().putBoolean("plugins_enabled", v).apply()

    // ---- 外部通知推送 ----
    /** ntfy | pushplus | telegram | bark | wecom | dingtalk | discord | onebot_private | onebot_group | raw */
    var notifyKind: String
        get() = sp.getString("notify_kind", "ntfy") ?: "ntfy"
        set(v) = sp.edit().putString("notify_kind", v).apply()

    var notifyEnabled: Boolean
        get() = sp.getBoolean("notify_enabled", false)
        set(v) = sp.edit().putBoolean("notify_enabled", v).apply()

    /** OneBot: http://ip:3000 ；Discord: webhook 完整地址 */
    var notifyUrl: String
        get() = sp.getString("notify_url", "") ?: ""
        set(v) = sp.edit().putString("notify_url", v.trim()).apply()

    /** OneBot access_token（没设就留空） */
    var notifyToken: String
        get() = sp.getString("notify_token", "") ?: ""
        set(v) = sp.edit().putString("notify_token", v.trim()).apply()

    /** OneBot 的 QQ 号 / 群号 */
    var notifyTarget: String
        get() = sp.getString("notify_target", "") ?: ""
        set(v) = sp.edit().putString("notify_target", v.trim()).apply()

    var notifyLoginCode: Boolean
        get() = sp.getBoolean("notify_login_code", true)
        set(v) = sp.edit().putBoolean("notify_login_code", v).apply()

    var notifyConnect: Boolean
        get() = sp.getBoolean("notify_connect", true)
        set(v) = sp.edit().putBoolean("notify_connect", v).apply()

    var notifyDisconnect: Boolean
        get() = sp.getBoolean("notify_disconnect", true)
        set(v) = sp.edit().putBoolean("notify_disconnect", v).apply()

    var notifyQueue: Boolean
        get() = sp.getBoolean("notify_queue", false)
        set(v) = sp.edit().putBoolean("notify_queue", v).apply()

    // ---- 本地通知（手机自己弹，不走外部渠道）----
    /** 掉血 / 死亡时弹通知 */
    var alertDamage: Boolean
        get() = sp.getBoolean("alert_damage", true)
        set(v) = sp.edit().putBoolean("alert_damage", v).apply()

    /** 有玩家进入附近范围时弹通知 */
    var alertNear: Boolean
        get() = sp.getBoolean("alert_near", true)
        set(v) = sp.edit().putBoolean("alert_near", v).apply()

    /** 玩家靠近判定半径（格） */
    var nearRadius: Int
        get() = sp.getInt("near_radius", 48)
        set(v) = sp.edit().putInt("near_radius", v).apply()

    /** 白名单：这些人靠近不提醒。逗号 / 换行 / 空格分隔 */
    var nearWhitelist: String
        get() = sp.getString("near_whitelist", "") ?: ""
        set(v) = sp.edit().putString("near_whitelist", v).apply()

    // ---- 外观 ----
    /** system（跟随系统）| light | dark */
    var themeMode: String
        get() = prefs.getString("theme_mode", "system") ?: "system"   // 全 App 一份，不分账号
        set(v) = prefs.edit().putString("theme_mode", v).apply()

    /** 关掉之后：主页氛围光不跑、进场动画直接显示（省电 / 觉得晃眼时用） */
    var reduceMotion: Boolean
        get() = prefs.getBoolean("reduce_motion", false)
        set(v) = prefs.edit().putBoolean("reduce_motion", v).apply()

    /** 隐藏坐标：主页、日志、日记、通知、导出一起生效。全 App 一份 */
    var hideCoords: Boolean
        get() = prefs.getBoolean("hide_coords", false)
        set(v) = prefs.edit().putBoolean("hide_coords", v).apply()

    // ---- 进服自动登录 / 自动指令 ----
    /** 进服后自动把下面几条指令发到游戏里（/login 密码 这类） */
    var autoLoginEnabled: Boolean
        get() = sp.getBoolean("auto_login_enabled", false)
        set(v) = sp.edit().putBoolean("auto_login_enabled", v).apply()

    /** 进服后等几秒再发，留出服务器加载地形的时间 */
    var autoLoginDelaySec: Int
        get() = sp.getInt("auto_login_delay", 5)
        set(v) = sp.edit().putInt("auto_login_delay", v.coerceIn(1, 120)).apply()

    /** 一条一行，按顺序发；以 / 开头的当指令发 */
    var autoLoginCmds: String
        get() = sp.getString("auto_login_cmds", "/login 你的密码") ?: ""
        set(v) = sp.edit().putString("auto_login_cmds", v).apply()

    /**
     * 进服后要发的登录指令，一行一条，密码直接写在里面（`/login 你的密码`）。
     *
     * ★ 1.3.3 起取代了「服务器密码 + 指令模板」两个框：
     *   用户不用再理解 {password} 占位符，看到什么就填什么。
     *   占位符仍然兼容（老配置、进阶用户），发送前会替换掉。
     */
    var loginCommand: String
        get() = sp.getString("login_cmd_one", "") ?: ""
        set(v) = sp.edit().putString("login_cmd_one", v.trim()).apply()

    /**
     * 服务器登录密码（离线服进服后 /login 用的那个）。
     * 只存在本机，日志里会被 AutoLogin 打码。
     *
     * @deprecated 1.3.3 起不再出现在界面上，仅用于兼容 {password} 占位符和旧配置。
     */
    var serverPassword: String
        get() = sp.getString("server_password", "") ?: ""
        set(v) = sp.edit().putString("server_password", v).apply()

    /**
     * 登录指令模板。支持两个占位符：
     *  {password} → [serverPassword]，{user} → [username]
     * 默认 /login {password}，够覆盖绝大多数离线服；改过指令的服可以自己写。
     */
    var loginCmdTemplate: String
        get() = sp.getString("login_cmd_tpl", "/login {password}") ?: ""
        set(v) = sp.edit().putString("login_cmd_tpl", v).apply()

    /** 登录之后还要发的其它指令，一条一行 */
    var extraCmds: String
        get() = sp.getString("extra_cmds", "") ?: ""
        set(v) = sp.edit().putString("extra_cmds", v).apply()

    // ---- 日志页的发送目标 ----
    /** true = 发到游戏（聊天 / 指令）；false = 发到代理终端 */
    var consoleSendToServer: Boolean
        get() = sp.getBoolean("console_send_server", false)
        set(v) = sp.edit().putBoolean("console_send_server", v).apply()

    // ---- 内置插件版本（决定要不要覆盖旧插件）----
    var bundledPluginRev: Int
        get() = sp.getInt("bundled_plugin_rev", 0)
        set(v) = sp.edit().putInt("bundled_plugin_rev", v).apply()
}

/**
 * 带账号前缀的 SharedPreferences 包装。
 *
 * 为什么不在每个 getter 里手写前缀：这里有 80 多个配置项，
 * 逐个改既容易漏，也会把 `sp.getString("x", d)` 这种写法变得难读。
 * 包一层之后，`Prefs` 内部的代码行一行都不用动，切账号只改 [Accounts.activeId]。
 */
private class Store(private val raw: SharedPreferences) {

    fun k(key: String): String = Accounts.keyPrefix() + key   // 前缀跟 Scope.current() 走

    fun getString(key: String, def: String?): String? = raw.getString(k(key), def)
    fun getInt(key: String, def: Int): Int = raw.getInt(k(key), def)
    fun getBoolean(key: String, def: Boolean): Boolean = raw.getBoolean(k(key), def)
    fun getLong(key: String, def: Long): Long = raw.getLong(k(key), def)
    fun contains(key: String): Boolean = raw.contains(k(key))

    fun edit(): Ed = Ed(raw.edit(), this)

    class Ed internal constructor(private val e: SharedPreferences.Editor, private val s: Store) {
        fun putString(key: String, v: String?): Ed { e.putString(s.k(key), v); return this }
        fun putInt(key: String, v: Int): Ed { e.putInt(s.k(key), v); return this }
        fun putBoolean(key: String, v: Boolean): Ed { e.putBoolean(s.k(key), v); return this }
        fun putLong(key: String, v: Long): Ed { e.putLong(s.k(key), v); return this }
        fun remove(key: String): Ed { e.remove(s.k(key)); return this }
        fun apply() = e.apply()
    }
}
