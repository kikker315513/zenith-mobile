package com.zenithmobile.app

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * 前台服务：保证代理在锁屏 / 切后台后不被系统回收，并提供常驻通知一键停止。
 */
class ProxyService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var stateListener: (() -> Unit)? = null
    private val beatHandler = Handler(Looper.getMainLooper())

    /** 每 20 秒往 guard.beat 写一次时间戳，:guard 进程里的看门狗靠它判断本进程死没死 */
    private val beat = object : Runnable {
        override fun run() {
            GuardState.markBeat(this@ProxyService)
            beatHandler.postDelayed(this, BEAT_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        stateListener = {
            if (ProxyRunner.state == ProxyRunner.State.RUNNING) {
                GuardState.clearCrash(this)
            }
            updateNotification()
        }
        ProxyRunner.addListener(stateListener!!)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                // 用户亲手停的：清掉「期望运行」，看门狗和开机广播从此不再插手
                GuardState.setWantRun(this, false)
                GuardState.setUserStopped(this, true)
                Revive.cancel(this)
                GuardJobService.cancel(this)
                GuardState.log(this, "用户停止代理")
                Watcher.stopLoop()
                ProxyRunner.stop()
                return START_NOT_STICKY
            }
            else -> {
                startForeground(NOTIF_ID, buildNotification("正在启动…"))
                acquireWake()

                GuardState.setWantRun(this, true)
                GuardState.setUserStopped(this, false)
                GuardState.markBeat(this)
                GuardState.log(this, "代理启动（reason=${intent?.action ?: "stick"}）")
                beatHandler.removeCallbacks(beat)
                beatHandler.post(beat)
                if (Prefs.guardEnabled) GuardJobService.schedule(this)

                val r = ProxyRunner.start(this)
                r.onFailure {
                    LogBus.append("[系统] 启动失败: ${it.message}")
                    // 启动失败就别让看门狗一直拉，否则会变成失败循环
                    GuardState.setWantRun(this, false)
                    GuardState.log(this, "启动失败，已清除期望运行标记")
                    stopSelf()
                }
                // 采样放这儿：锁屏 / 切后台也继续记日记、弹受伤和靠近提醒
                Watcher.ensureChannel(this)
                Watcher.startLoop(this)
                updateNotification()
            }
        }
        return START_STICKY
    }

    /** 从最近任务里划掉时，系统不会回调 onDestroy，这里抢一个自愈机会 */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (GuardState.wantRun(this)) {
            GuardState.log(this, "任务被划掉，排 1s 自愈闹钟")
            Revive.schedule(this, 1_000L, "task-removed")
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun acquireWake() {
        if (!Prefs.keepAwake) return
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Zenith::proxy").apply {
                setReferenceCounted(false)
            }
        }
        runCatching { if (wakeLock?.isHeld == false) wakeLock?.acquire(12 * 60 * 60 * 1000L) }
    }

    private fun updateNotification() {
        val (title, text) = when (ProxyRunner.state) {
            ProxyRunner.State.RUNNING -> "代理运行中" to
                "${Prefs.serverHost}:${Prefs.serverPort} · 端口 ${Prefs.bindPort} · ${Prefs.targetVersion}"
            ProxyRunner.State.STARTING -> "正在启动…" to "等待 ZenithProxy 初始化"
            ProxyRunner.State.STOPPING -> "正在停止…" to "正在关闭连接"
            ProxyRunner.State.STOPPED -> "已停止" to "点按回到应用"
        }
        runCatching {
            val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            nm.notify(NOTIF_ID, buildNotification(text, title))
        }
    }

    private fun buildNotification(
        text: String,
        title: String = "Zenith Mobile"
    ): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or pendingFlag()
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ProxyService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or pendingFlag()
        )
        return NotificationCompat.Builder(this, App.CHANNEL_PROXY)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel, "停止代理", stop
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun pendingFlag(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

    override fun onDestroy() {
        beatHandler.removeCallbacks(beat)
        Watcher.stopLoop()
        stateListener?.let { ProxyRunner.removeListener(it) }
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null

        // 不是用户停的（即被 LMK / 省电策略干掉）→ 排 3 秒后的自愈闹钟
        val byUser = GuardState.isUserStopped(this)
        GuardState.log(this, "onDestroy（用户停=$byUser，期望运行=${GuardState.wantRun(this)}）")
        if (!byUser && GuardState.wantRun(this)) {
            val code = ProxyRunner.exitCode
            if (code != null && code != 0) {
                val n = GuardState.bumpCrash(this)
                if (n >= MAX_CRASH) {
                    GuardState.setWantRun(this, false)
                    GuardState.log(this, "10 分钟内异常退出 $n 次，停止自愈（多半是配置或 jar 坏了）")
                } else {
                    GuardState.log(this, "进程异常退出（exit=$code），第 $n 次自愈")
                    Revive.schedule(this, 3_000L, "crash#$n")
                }
            } else {
                Revive.schedule(this, 3_000L, "destroy")
            }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.zenithmobile.app.START"
        const val ACTION_STOP = "com.zenithmobile.app.STOP"
        const val NOTIF_ID = 1001
        private const val BEAT_MS = 20_000L
        private const val MAX_CRASH = 3

        fun start(ctx: Context) {
            val i = Intent(ctx, ProxyService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, ProxyService::class.java).setAction(ACTION_STOP))
        }

        fun onRunnerExit(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, ProxyService::class.java)) }
        }
    }
}
