package com.zenithmobile.app

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 主进程与 :guard 守护进程之间的共享状态。
 *
 * 为什么不用 SharedPreferences：两个进程各有一份内存缓存，
 * MODE_MULTI_PROCESS 从 API 23 起已废弃且不保证可见性。
 * 心跳、期望运行标记、用户停止标记这三个必须跨进程实时可见，
 * 所以统一落到 filesDir 的普通文件上——同一个 uid 的不同进程访问同一 filesDir 是安全的。
 *
 * 只有「期望运行（want）」这一条是真正的关键：
 * 没有它，看门狗会在用户手动停掉代理之后继续把它拉起来，变成打不死的小强，
 * 用户会觉得这软件有病、还费电。
 */
object GuardState {

    private const val FILE_BEAT = "guard.beat"
    private const val FILE_WANT = "guard.want"
    private const val FILE_STOP = "guard.stop"
    private const val FILE_LOG = "guard.log"
    private const val LOG_LIMIT = 96 * 1024

    private fun file(ctx: Context, name: String) = File(ctx.filesDir, name)

    // ---------------- 心跳 ----------------

    /** 代理服务每 20 秒写一次 */
    fun markBeat(ctx: Context) {
        runCatching { file(ctx, FILE_BEAT).writeText(System.currentTimeMillis().toString()) }
    }

    /** 距上次心跳多少毫秒；从没写过返回 Long.MAX_VALUE */
    fun beatAgeMs(ctx: Context): Long {
        val f = file(ctx, FILE_BEAT)
        if (!f.exists()) return Long.MAX_VALUE
        val t = runCatching { f.readText().trim().toLong() }.getOrDefault(0L)
        if (t <= 0L) return Long.MAX_VALUE
        return (System.currentTimeMillis() - t).coerceAtLeast(0L)
    }

    /** 测试用：把心跳倒推回去，模拟"主进程刚被杀" */
    fun backdateBeat(ctx: Context, byMs: Long) {
        val now = System.currentTimeMillis() - byMs
        runCatching { file(ctx, FILE_BEAT).writeText(now.toString()) }
    }

    // ---------------- 期望运行 ----------------

    /**
     * 用户是否希望代理在跑。
     * 只有这里为 true，看门狗 / 闹钟 / 开机广播才会动手拉起；
     * 用户点「停止代理」时立刻置 false。
     */
    fun wantRun(ctx: Context): Boolean = file(ctx, FILE_WANT).exists()

    fun setWantRun(ctx: Context, on: Boolean) {
        runCatching {
            if (on) file(ctx, FILE_WANT).writeText("1") else file(ctx, FILE_WANT).delete()
        }
    }

    /** 用户在界面上明确按了「停止」，连开机自启都要停 */
    fun isUserStopped(ctx: Context): Boolean = file(ctx, FILE_STOP).exists()

    fun setUserStopped(ctx: Context, stopped: Boolean) {
        runCatching {
            if (stopped) file(ctx, FILE_STOP).writeText("1") else file(ctx, FILE_STOP).delete()
        }
    }

    // ---------------- 崩溃计数 ----------------

    private const val FILE_CRASH = "guard.crash"
    private const val CRASH_WINDOW_MS = 10 * 60 * 1000L

    /**
     * 记录一次异常退出，返回最近 10 分钟内的次数。
     * 用它是为了防止「配置写坏了 → 进程秒退 → 看门狗拉起 → 又秒退」的死循环，
     * 那种循环会发热、掉电，比不保活还糟。
     */
    fun bumpCrash(ctx: Context): Int {
        val now = System.currentTimeMillis()
        val f = file(ctx, FILE_CRASH)
        val old = runCatching {
            f.readText().trim().split(',').mapNotNull { it.toLongOrNull() }
        }.getOrDefault(emptyList())
        val recent = old.filter { now - it < CRASH_WINDOW_MS } + now
        runCatching { f.writeText(recent.joinToString(",")) }
        return recent.size
    }

    /** 跑起来之后清零 */
    fun clearCrash(ctx: Context) {
        runCatching { file(ctx, FILE_CRASH).delete() }
    }

    // ---------------- 日志 ----------------

    fun log(ctx: Context, msg: String) {
        synchronized(GuardState::class.java) {
            runCatching {
                val f = file(ctx, FILE_LOG)
                val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
                f.appendText("[$stamp] $msg\n")
                if (f.length() > LOG_LIMIT) {
                    val keep = f.readLines().takeLast(120)
                    f.writeText(keep.joinToString("\n", postfix = "\n"))
                }
            }
        }
    }

    fun logs(ctx: Context, max: Int = 60): List<String> {
        val f = file(ctx, FILE_LOG)
        if (!f.exists()) return emptyList()
        return runCatching { f.readLines().takeLast(max) }.getOrDefault(emptyList())
    }

    fun clearLogs(ctx: Context) {
        runCatching { file(ctx, FILE_LOG).delete() }
    }
}
