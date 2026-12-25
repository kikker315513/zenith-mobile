package com.zenithmobile.app

import android.content.Context
import android.os.Handler
import android.os.HandlerThread

/**
 * 看门狗，只跑在 :guard 进程里。
 *
 * 判断依据只有一条：主进程有没有在 75 秒内更新过心跳文件。
 * 没有 → 主进程已经被 LMK / 厂商省电策略干掉了 → 立刻拉起。
 *
 * 为什么它自己不会被一起杀掉：
 * :guard 进程承载着无障碍服务和通知使用权服务，这两个服务由 system_server 直接 bind，
 * 进程 importance 天然是 PERCEPTIBLE / VISIBLE 级别，oom_adj 在 100~200 之间，
 * 内存回收基本不会碰它。这是整条保活链的地基。
 */
object GuardWatchdog {

    private const val START_DELAY_MS = 6_000L
    private const val INTERVAL_MS = 25_000L

    @Volatile
    private var handler: Handler? = null

    @Volatile
    private var thread: HandlerThread? = null

    @Synchronized
    fun start(ctx: Context, host: String) {
        if (handler != null) return

        val app = ctx.applicationContext
        val t = HandlerThread("guard-watchdog").also { it.start() }
        val h = Handler(t.looper)
        thread = t
        handler = h

        GuardState.log(app, "看门狗启动（承载：$host，周期 ${INTERVAL_MS / 1000}s）")

        h.postDelayed(object : Runnable {
            override fun run() {
                // ScheduledExecutor 里抛一次异常就永久停摆，所以整个 tick 必须包住
                runCatching { tick(app, host) }.onFailure {
                    GuardState.log(app, "看门狗异常：${it.javaClass.simpleName} / ${it.message}")
                }
                h.postDelayed(this, INTERVAL_MS)
            }
        }, START_DELAY_MS)
    }

    /** 被动唤醒：通知到达时顺手查一次，不用等下一个 25 秒 */
    fun poke(ctx: Context) {
        val h = handler ?: return
        val app = ctx.applicationContext
        h.post { runCatching { tick(app, "poke") } }
    }

    /** 界面上的「立即自检」按钮 */
    fun checkNow(ctx: Context): String {
        val app = ctx.applicationContext
        val age = GuardState.beatAgeMs(app)
        return if (age <= Revive.STALE_MS) {
            "心跳正常：${age / 1000} 秒前"
        } else {
            val d = if (age == Long.MAX_VALUE) "无记录" else "${age / 1000} 秒前"
            tick(app, "manual")
            "心跳中断（$d），已执行拉起"
        }
    }

    fun isRunning(): Boolean = handler != null

    private fun tick(app: Context, host: String) {
        if (!GuardState.isEnabled(app)) return
        if (!GuardState.wantRun(app)) return

        val age = GuardState.beatAgeMs(app)
        if (age <= Revive.STALE_MS) return

        val desc = if (age == Long.MAX_VALUE) "无记录" else "${age / 1000}s 未更新"
        GuardState.log(app, "看门狗[$host] 发现主进程失联（$desc），执行拉起")
        Revive.tryRevive(app, "watchdog:$host")
    }
}
