package com.zenithmobile.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/**
 * 最后一道兜底：每 15 分钟由系统唤醒一次，查心跳。
 *
 * 什么时候用得上：看门狗所在进程被 OEM 一起清了、精确闹钟被省电策略压掉、
 * 或者用户只给了电池白名单、没给无障碍。这时候只有 JobScheduler 还认这个应用
 * （它由系统统一调度，不依赖应用进程活着），能把代理拉回来。
 *
 * 15 分钟是系统允许的最小周期，注定了它只能当兜底，不能当主力。
 */
class GuardJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        val age = GuardState.beatAgeMs(this)
        if (Revive.shouldRun(this) && !ProxyService.healthy()) {
            val desc = if (age == Long.MAX_VALUE) "无记录" else "${age / 1000}s 未更新"
            GuardState.log(this, "定时任务兜底：代理没在跑（心跳 $desc），拉起")
            Revive.tryRevive(this, "jobscheduler")
        }
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = true

    companion object {
        private const val JOB_ID = 0x5A13
        private const val PERIOD_MS = 15 * 60 * 1000L

        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            val info = JobInfo.Builder(
                JOB_ID, ComponentName(ctx, GuardJobService::class.java)
            )
                .setPeriodic(PERIOD_MS)
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                .build()
            runCatching { js.schedule(info) }
        }

        fun cancel(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            runCatching { js.cancel(JOB_ID) }
        }
    }
}
