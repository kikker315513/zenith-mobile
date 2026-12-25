package com.zenithmobile.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock

/**
 * 统一的「把代理拉起来」入口。
 *
 * 所有调用方（看门狗、闹钟、开机广播、主界面）都走这里，
 * 这样「该不该拉」只需要写一遍：
 *   1. 用户明确停掉了        → 不拉；
 *   2. 用户压根没在跑代理    → 不拉（否则手机放兜里自己跑代理，纯耗电）；
 *   3. 保活总开关关着        → 只做最基础的 START_STICKY，不主动拉。
 *
 * 本应用 targetSdk = 28，所以 Android 12 的后台 FGS 启动限制不生效
 * （该限制按 targetSdk >= 31 判定），精确闹钟也是自动授予的。
 * 但代码仍按新系统的语义写，未来抬 targetSdk 时不用重写。
 */
object Revive {

    const val STALE_MS = 75_000L

    private const val REQUEST_CODE = 0x5A11

    /** 立刻拉起 */
    fun tryRevive(ctx: Context, reason: String) {
        val app = ctx.applicationContext
        if (!shouldRun(app)) {
            GuardState.log(app, "跳过拉起（$reason）：${whyNot(app)}")
            return
        }
        try {
            ProxyService.revive(app)
            GuardState.log(app, "已请求拉起代理（$reason）")
        } catch (t: Throwable) {
            GuardState.log(app, "拉起被拒（${t.javaClass.simpleName}: ${t.message}），改用闹钟兜底")
            schedule(app, 3_000L, reason)
        }
    }

    /** 排一个精确闹钟，到点由 [ReviveReceiver] 复查并拉起 */
    fun schedule(ctx: Context, delayMs: Long, reason: String) {
        val app = ctx.applicationContext
        if (!shouldRun(app)) return

        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            app,
            REQUEST_CODE,
            Intent(app, ReviveReceiver::class.java).setAction(ReviveReceiver.ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val at = SystemClock.elapsedRealtime() + delayMs

        try {
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
                GuardState.log(app, "已排 ${delayMs}ms 后的自愈闹钟（$reason）")
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
                GuardState.log(app, "无精确闹钟权限，降级为非精确闹钟（$reason）")
            }
        } catch (t: Throwable) {
            GuardState.log(app, "排闹钟失败：${t.javaClass.simpleName}")
        }
    }

    fun cancel(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            ctx,
            REQUEST_CODE,
            Intent(ctx, ReviveReceiver::class.java).setAction(ReviveReceiver.ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching { am.cancel(pi) }
    }

    fun shouldRun(ctx: Context): Boolean {
        if (!GuardState.isEnabled(ctx)) return false
        if (GuardState.isUserStopped(ctx)) return false
        return GuardState.wantRun(ctx)
    }

    private fun whyNot(ctx: Context): String = when {
        !GuardState.isEnabled(ctx) -> "保活总开关关着"
        GuardState.isUserStopped(ctx) -> "用户主动停止了"
        !GuardState.wantRun(ctx) -> "代理本来就没在跑"
        else -> "不该拉"
    }
}
