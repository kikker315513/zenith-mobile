package com.zenithmobile.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 自愈闹钟的落点。
 *
 * 触发时先看心跳再动手：
 *  - 心跳还在   → 上一轮已经救活了，链到此为止，不再排新闹钟（不耗电）；
 *  - 心跳断了   → 拉起，并排 30 秒后的复查；复查仍断就再来一轮（最多 5 轮）。
 */
class ReviveReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val age = GuardState.beatAgeMs(app)

        if (age <= Revive.STALE_MS) {
            GuardState.log(app, "自愈闹钟：心跳正常（${age / 1000}s 前），链结束")
            return
        }

        val round = intent.getIntExtra(EXTRA_ROUND, 0)
        val desc = if (age == Long.MAX_VALUE) "无记录" else "${age / 1000}s 未更新"
        GuardState.log(app, "自愈闹钟：主进程失联（$desc），第 ${round + 1} 轮拉起")

        Revive.tryRevive(app, "alarm#${round + 1}")

        if (round < MAX_ROUND) {
            val next = Intent(app, ReviveReceiver::class.java)
                .setAction(ACTION)
                .putExtra(EXTRA_ROUND, round + 1)
            val pi = android.app.PendingIntent.getBroadcast(
                app,
                REQUEST_CODE,
                next,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    android.app.PendingIntent.FLAG_IMMUTABLE
            )
            val am = app.getSystemService(android.app.AlarmManager::class.java)
            runCatching {
                am?.setExactAndAllowWhileIdle(
                    android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    android.os.SystemClock.elapsedRealtime() + RECHECK_MS,
                    pi
                )
            }
            GuardState.log(app, "已排 ${RECHECK_MS / 1000}s 后的复查")
        }
    }

    companion object {
        const val ACTION = "com.zenithmobile.app.REVIVE"
        private const val EXTRA_ROUND = "round"
        private const val REQUEST_CODE = 0x5A12
        private const val RECHECK_MS = 30_000L
        private const val MAX_ROUND = 5
    }
}
