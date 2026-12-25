package com.zenithmobile.app

import android.content.Context

/**
 * 进服自动登录 / 自动指令。
 *
 * 很多离线服进服后要先打 `/login 密码`，有的还要 `/tpa` 之类。
 * 代理本身没有"进服后执行一串指令"的功能，所以在 App 侧做：
 * 状态文件里出现"已进入"之后，等 N 秒（留出加载地形的时间），按顺序把指令发给游戏。
 *
 * 指令由两部分拼成：
 *  1. 登录指令模板（[Prefs.loginCmdTemplate]，默认 `/login {password}`）
 *  2. 追加指令（[Prefs.extraCmds]），一条一行
 * 模板里 {password} / {user} 会替换成用户填的密码和游戏 ID，
 * 所以换号只需要改账号页，不用回来改指令。
 *
 * 触发条件用插件的 q 段（不在队列里 + 连接通了），比看"血量变化"可靠：
 * 出生在虚空、或者一进服就被关笼子里，血量不变也不会漏。
 */
object AutoLogin {

    /** 这次进服已经发过的账号（多开时每个号各记各的，避免互相顶掉） */
    private val done = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** 每个账号「刚进服」的计时起点 */
    private val enteredAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** 每个账号当前这条服务器连接是什么时候建立的，用来认出「断线重连过」 */
    private val sessionAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** 连接起点偏移超过这么多才算换了一条连接（在线秒数是整秒，采样有抖动） */
    private const val SESSION_JITTER_MS = 4_000L

    fun reset() {
        done.clear()
        enteredAt.clear()
        sessionAt.clear()
    }

    /** 只重置一个账号，不影响其它正在跑的号 */
    fun reset(id: String) {
        done.remove(id)
        enteredAt.remove(id)
        sessionAt.remove(id)
    }

    /** 把模板里的占位符换成真值 */
    fun render(tpl: String, password: String = Prefs.serverPassword, user: String = Prefs.username): String =
        tpl.replace("{password}", password).replace("{user}", user)

    /**
     * 拼出这次要发的全部指令。
     *
     * 主指令来自单框的 [Prefs.loginCommand]（用户直接写 `/login 密码`）。
     * 里面如果还留着 {password} 但密码是空的，那一条会被丢掉 ——
     * 免得把 `{password}` 这几个字当成密码发给服务器。
     *
     * 旧版的「模板 + 追加」只在单框为空时兜底，纯属升级瞬间的保险。
     */
    fun buildCommands(): List<String> {
        val pwd = Prefs.serverPassword
        val user = Prefs.username

        val main = Prefs.loginCommand
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .filter { !(pwd.isBlank() && it.contains("{password}")) }
            .map { render(it, pwd, user) }
            .ifEmpty { legacyTemplate(pwd, user) }

        val extras = Prefs.extraCmds
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && it != main.firstOrNull() }
            .map { render(it, pwd, user) }

        return (main + extras).filter { it.isNotBlank() }
    }

    /** 单框为空时的兜底：老版本的模板 + 追加指令 */
    private fun legacyTemplate(pwd: String, user: String): List<String> {
        val tpl = Prefs.loginCmdTemplate
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .filter { !(pwd.isBlank() && it.contains("{password}")) }
        return if (tpl.isEmpty()) emptyList() else tpl.map { render(it, pwd, user) }
    }

    fun onTick(ctx: Context, st: PlayerState.State) {
        val who = Scope.current()
        val q = st.queue

        // ★ 断线重连后要重新登录。代理默认 5 秒就自动重连，而息屏时 10 秒才采样一次，
        //   很可能根本看不到「离线」那一刻，所以另外比对连接的建立时间。
        val online = q?.onlineSec ?: -1L
        if (online > 0) {
            val began = st.ts - online * 1000L
            val old = sessionAt[who]
            if (old != null && began - old > SESSION_JITTER_MS) {
                done.remove(who)
                enteredAt.remove(who)
            }
            if (old == null || kotlin.math.abs(began - old) > SESSION_JITTER_MS) sessionAt[who] = began
        }
        // 判据用"玩家真的在世界里"（插件 online = PlayerCache 里有 thePlayer），
        // 加上"服务器侧在线时长 > 0"兜底。不用 TCP 连上就算：
        // 握手 / 排队阶段连接也是通的，那时候直接发指令会被服务器丢掉。
        // 死亡重生时 online 会短暂翻成 false，但连接还在，靠后半句兜住，不会误判成离开。
        val entered = q?.inQueue != true && (st.online || (q?.connected == true && online > 0))
        if (!entered) {
            // 还没进去 / 在排队 / 已经断开：全部清零，等下一次真正进服再开始数
            enteredAt.remove(who)
            // 没有队列段（旧插件）时分不清是断线还是重生，宁可不重发
            if (q != null) done.remove(who)
            return
        }
        if (who in done || !Prefs.autoLoginEnabled) return
        val now = System.currentTimeMillis()
        val since = enteredAt[who] ?: now.also { enteredAt[who] = it }
        if (now - since < Prefs.autoLoginDelaySec * 1000L) return

        val cmds = buildCommands()
        done.add(who)
        if (cmds.isEmpty()) {
            LogBus.append("[自动登录] 进服了，但没有可发送的指令（密码 / 指令模板是空的）")
            return
        }

        LogBus.append("[自动登录] 已进服 ${Prefs.autoLoginDelaySec} 秒，发送 ${cmds.size} 条指令")
        Thread({
            cmds.forEachIndexed { i, c ->
                if (i > 0) runCatching { Thread.sleep(900) }
                // 发指令要落到"这个账号"的进程上
                if (!Scope.with(who) { ProxyRunner.isAlive }) return@Thread
                val ok = Scope.with(who) { ServerChat.send(c) }
                if (!ok) {
                    // 只给一次重试机会：刚进服时 chat 包偶尔会被服务器丢掉
                    runCatching { Thread.sleep(1500) }
                    Scope.with(who) { if (ProxyRunner.isAlive) ServerChat.send(c) }
                }
            }
        }, "auto-login").apply { isDaemon = true }.start()
    }
}
