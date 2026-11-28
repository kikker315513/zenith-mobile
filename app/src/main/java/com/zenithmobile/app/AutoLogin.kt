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

    /** 本次进程生命周期内已经发过，避免重连时反复刷屏 */
    private var done = false
    private var enteredAt = 0L

    fun reset() {
        done = false
        enteredAt = 0L
    }

    /** 把模板里的占位符换成真值 */
    fun render(tpl: String, password: String = Prefs.serverPassword, user: String = Prefs.username): String =
        tpl.replace("{password}", password).replace("{user}", user)

    /**
     * 拼出这次要发的全部指令。模板里用了 {password} 但没填密码的条目会被丢掉，
     * 免得把 `{password}` 这几个字当成密码发给服务器。
     */
    fun buildCommands(): List<String> {
        val pwd = Prefs.serverPassword
        val user = Prefs.username
        val fromTpl = Prefs.loginCmdTemplate
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .filter { !(pwd.isBlank() && it.contains("{password}")) }
            .map { render(it, pwd, user) }

        val extras = Prefs.extraCmds
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && it != fromTpl.firstOrNull() }
            .map { render(it, pwd, user) }

        return (fromTpl + extras).filter { it.isNotBlank() }
    }

    fun onTick(ctx: Context, st: PlayerState.State) {
        if (done || !Prefs.autoLoginEnabled) return
        // 判据用"玩家真的在世界里"（插件 online = PlayerCache 里有 thePlayer），
        // 加上"服务器侧在线时长 > 0"兜底。不用 TCP 连上就算：
        // 握手 / 排队阶段连接也是通的，那时候直接发指令会被服务器丢掉。
        val entered = st.online || (st.queue?.onlineSec ?: -1L) > 0
        if (!entered) {
            // 还没进去（或者在排队）：计时清零，等真正进服那一刻再开始数
            enteredAt = 0L
            return
        }
        val now = System.currentTimeMillis()
        if (enteredAt == 0L) enteredAt = now
        if (now - enteredAt < Prefs.autoLoginDelaySec * 1000L) return

        val cmds = buildCommands()
        done = true
        if (cmds.isEmpty()) {
            LogBus.append("[自动登录] 进服了，但没有可发送的指令（密码 / 指令模板是空的）")
            return
        }

        LogBus.append("[自动登录] 进服了，${Prefs.autoLoginDelaySec} 秒后发送 ${cmds.size} 条指令")
        Thread({
            cmds.forEachIndexed { i, c ->
                if (i > 0) runCatching { Thread.sleep(900) }
                if (!ProxyRunner.isAlive) return@Thread
                val ok = ServerChat.send(c)
                if (!ok) {
                    // 只给一次重试机会：刚进服时 chat 包偶尔会被服务器丢掉
                    runCatching { Thread.sleep(1500) }
                    if (ProxyRunner.isAlive) ServerChat.send(c)
                }
            }
        }, "auto-login").apply { isDaemon = true }.start()
    }
}
