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
        running = true
        stateListener = { updateNotification() }
        ProxyRunner.addListener(stateListener!!)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_ONE -> {
                val id = intent.getStringExtra(EXTRA_ACCOUNT)
                if (id != null) {
                    LogBus.append("[系统] 停止账号「${Accounts.labelOf(id)}」", id)
                    GuardState.setAccountWanted(this, id, false)
                    // ★ 标记必须在发停止命令之前就写好：进程退出是异步的，
                    //   等它退完再写，服务的 onDestroy 已经把自愈闹钟排出去了。
                    if (ProxyRunner.runningIds().none { it != id }) {
                        markUserStopped()
                        LogBus.append("[系统] 所有账号已停止（用户操作）")
                    }
                    ProxyRunner.engine(id).stop()
                }
                // 进程退出后由 onAccountExit 收服务；本来就没进程在跑的话这里直接收
                if (!ProxyRunner.anyAlive()) stopSelf()
                return if (GuardState.wantRun(this)) START_STICKY else START_NOT_STICKY
            }
            ACTION_STOP -> {
                // 用户亲手停的：清掉「期望运行」，看门狗和开机广播从此不再插手
                markUserStopped()
                GuardState.setWantedAccounts(this, emptySet())
                GuardState.log(this, "用户停止代理（全部账号）")
                Watcher.stopLoop()
                ProxyRunner.stopAll()
                if (!ProxyRunner.anyAlive()) stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val only = intent?.getStringExtra(EXTRA_ACCOUNT)
                // 系统重建服务（intent 为空）和保活拉起都不是用户点的：
                // 只恢复原来在跑的那几个号，用户单独停掉的不要顺手带起来
                val byUser = intent?.action == ACTION_START
                val wanted: Set<String> = when {
                    only != null -> setOf(only)
                    byUser -> Accounts.list().map { it.id }.toSet()
                    else -> GuardState.wantedAccounts(this)?.takeIf { it.isNotEmpty() }
                        ?: Accounts.list().map { it.id }.toSet()
                }
                startForeground(NOTIF_ID, buildNotification("正在启动…"))
                acquireWake()

                GuardState.setWantRun(this, true)
                GuardState.setUserStopped(this, false)
                GuardState.markBeat(this)
                GuardState.log(this, "代理启动（reason=${intent?.action ?: "stick"}）")
                beatHandler.removeCallbacks(beat)
                beatHandler.post(beat)
                if (GuardState.isEnabled(this)) GuardJobService.schedule(this)

                // 上一次 App 被杀后残留的 java 进程先清掉，免得端口被占
                runCatching { ProxyRunner.sweepOrphans(this) }
                // 多开：把账号表里的每个号都拉起来；个别失败不影响其它号
                // 带 EXTRA_ACCOUNT 时只拉那一个（设置页的单个「启动」）
                if (byUser) {
                    if (only != null) GuardState.setAccountWanted(this, only, true)
                    else GuardState.setWantedAccounts(this, wanted)
                    wanted.forEach { GuardState.clearCrash(this, it) }
                }
                var started = 0
                var lastErr: String? = null
                Accounts.list().filter { it.id in wanted }.forEach { a ->
                    // 已经在跑的不算失败。以前「全部启动」时它们全报错、started = 0，
                    // 服务会把自己停掉，进程就失去了前台服务的保护
                    if (ProxyRunner.isRunning(a.id)) {
                        // 正在收尾时又点了启动：等它退干净再起，别让这次点击白点
                        val e = ProxyRunner.engine(a.id)
                        if (byUser && e.state == ProxyRunner.State.STOPPING) e.restart(this)
                        return@forEach
                    }
                    val r = ProxyRunner.engine(a.id).start(this)
                    if (r.isSuccess) started++ else {
                        lastErr = r.exceptionOrNull()?.message
                        LogBus.append("[系统] 「${a.label}」启动失败：${lastErr}", a.id)
                    }
                }
                if (started == 0 && !ProxyRunner.anyAlive()) {
                    LogBus.append("[系统] 启动失败: ${lastErr ?: "没有可启动的账号"}")
                    // 启动失败就别让看门狗一直拉，否则会变成失败循环
                    GuardState.setWantRun(this, false)
                    GuardState.log(this, "启动失败，已清除期望运行标记")
                    stopSelf()
                    return START_NOT_STICKY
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

    /** 用户亲手停：看门狗、闹钟、定时任务、开机广播从此都不再插手 */
    private fun markUserStopped() {
        GuardState.setWantRun(this, false)
        GuardState.setUserStopped(this, true)
        Revive.cancel(this)
        GuardJobService.cancel(this)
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
        val running = ProxyRunner.runningIds()
        val (title, text) = when {
            running.isEmpty() -> {
                if (ProxyRunner.all().any { it.state == ProxyRunner.State.STARTING })
                    "正在启动…" to "等待 ZenithProxy 初始化"
                else "已停止" to "点按回到应用"
            }
            running.size == 1 -> {
                val id = running.first()
                Scope.with(id) {
                    "代理运行中 · ${Accounts.labelOf(id)}" to
                        "${Prefs.serverHost}:${Prefs.serverPort} · 端口 ${Prefs.bindPort}"
                }
            }
            else -> {
                val names = running.joinToString("、") { Accounts.labelOf(it) }
                "${running.size} 个账号运行中" to names
            }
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
        running = false
        beatHandler.removeCallbacks(beat)
        Watcher.stopLoop()
        stateListener?.let { ProxyRunner.removeListener(it) }
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null

        // 不是用户停的（即被 LMK / 省电策略干掉）→ 排 3 秒后的自愈闹钟
        val byUser = GuardState.isUserStopped(this)
        GuardState.log(this, "onDestroy（用户停=$byUser，期望运行=${GuardState.wantRun(this)}）")
        if (!byUser && GuardState.wantRun(this)) {
            // 崩溃计数在 onAccountExit 里做完了，这里只负责排闹钟
            Revive.schedule(this, pendingReviveMs, "destroy")
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.zenithmobile.app.START"
        /** 保活拉起：只恢复用户原来开着的账号 */
        const val ACTION_REVIVE = "com.zenithmobile.app.REVIVE_SERVICE"
        const val ACTION_STOP = "com.zenithmobile.app.STOP"
        const val ACTION_STOP_ONE = "com.zenithmobile.app.STOP_ONE"
        const val EXTRA_ACCOUNT = "account"
        const val NOTIF_ID = 1001
        private const val BEAT_MS = 20_000L
        private const val MAX_CRASH = 3

        /** 服务是否活着（主进程内有效） */
        @Volatile
        var running = false
            private set

        /** 服务销毁后多久自愈；崩溃时按次数退避 */
        @Volatile
        private var pendingReviveMs = 3_000L

        /** 服务在、且至少有一个代理进程活着 */
        fun healthy(): Boolean = running && ProxyRunner.anyAlive()

        fun revive(ctx: Context) {
            val i = Intent(ctx, ProxyService::class.java).setAction(ACTION_REVIVE)
            ContextCompat.startForegroundService(ctx, i)
        }

        /** 重启当前查看的账号，其它账号不受影响 */
        fun restart(ctx: Context) = ProxyRunner.engine().restart(ctx)

        fun start(ctx: Context) {
            val i = Intent(ctx, ProxyService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(ctx, i)
        }

        /** 只启动某一个账号（服务不退出，其它账号不受影响） */
        fun startOne(ctx: Context, id: String) {
            val i = Intent(ctx, ProxyService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_ACCOUNT, id)
            ContextCompat.startForegroundService(ctx, i)
        }

        /** 只停止某一个账号 */
        fun stopOne(ctx: Context, id: String) {
            val i = Intent(ctx, ProxyService::class.java)
                .setAction(ACTION_STOP_ONE)
                .putExtra(EXTRA_ACCOUNT, id)
            runCatching { ctx.startService(i) }
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, ProxyService::class.java).setAction(ACTION_STOP))
        }

        /**
         * 某个账号的进程退出了（在等退出的后台线程上调用）。
         *
         *  - 用户要求的：只收尾；最后一个号退出就把服务停掉。
         *  - 自己崩的：记一次；10 分钟内满 3 次就放弃这个号，否则按 3s → 6s 退避拉起。
         *    还有别的号在跑时服务不会销毁，等不到 onDestroy 的自愈，所以这里单独拉它。
         */
        fun onAccountExit(ctx: Context, id: String, code: Int, byUser: Boolean) {
            val othersAlive = ProxyRunner.anyAlive()
            pendingReviveMs = 3_000L

            if (byUser) {
                GuardState.setAccountWanted(ctx, id, false)
                if (!othersAlive) {
                    GuardState.setWantRun(ctx, false)
                    GuardState.setUserStopped(ctx, true)
                }
            } else if (GuardState.wantRun(ctx)) {
                val n = GuardState.bumpCrash(ctx, id)
                if (n >= MAX_CRASH) {
                    GuardState.setAccountWanted(ctx, id, false)
                    if (GuardState.wantedAccounts(ctx).isNullOrEmpty()) GuardState.setWantRun(ctx, false)
                    GuardState.log(ctx, "「${Accounts.labelOf(id)}」10 分钟内异常退出 $n 次，停止自愈（多半是配置或 jar 坏了）")
                    LogBus.append("[系统] 10 分钟内异常退出 $n 次，不再自动拉起，请检查配置后手动启动", id)
                } else {
                    val delay = minOf(60_000L, 3_000L shl (n - 1).coerceAtMost(4))
                    pendingReviveMs = delay
                    GuardState.log(ctx, "「${Accounts.labelOf(id)}」异常退出（exit=$code），第 $n 次自愈")
                    if (othersAlive && GuardState.isEnabled(ctx)) {
                        Handler(Looper.getMainLooper()).postDelayed({
                            val still = GuardState.wantedAccounts(ctx)?.contains(id) ?: true
                            if (still && Revive.shouldRun(ctx) && !ProxyRunner.isRunning(id)) {
                                runCatching { revive(ctx) }
                            }
                        }, delay)
                    }
                }
            }

            if (!othersAlive) runCatching { ctx.stopService(Intent(ctx, ProxyService::class.java)) }
        }
    }
}
