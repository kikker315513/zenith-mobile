package com.zenithmobile.app

import android.content.Context
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * 状态采样 + 本地提醒的唯一入口。
 *
 * 为什么单独放一个 object：采样原来绑在主界面的 1.5 秒刷新里，主界面被系统回收之后
 * 就不再采样，通知自然也不会弹。现在改成两条驱动：
 *  1. 主界面在前台时顺手调（界面刷新本来就要读状态）；
 *  2. 代理运行时由 [ProxyService] 里的循环调（锁屏、切后台也照常工作）。
 * 两条路都走 [tick]，用 `zn-state.json` 的 ts 去重，不会重复记日记、重复弹通知。
 *
 * 多开之后每个账号有自己的 zn-state.json，所以去重时间戳、「刚才在附近的玩家」
 * 这些状态都要按账号分开存（[Acc]）；采样线程遍历正在运行的账号，
 * 每个账号进来先 `Scope.with(id)`，里面读写的就都是它自己的文件。
 */
object Watcher {

    private val lock = Any()

    /** 单账号的采样状态 */
    private class Acc {
        var lastTs = -1L
        var lastState: PlayerState.State? = null
        /** 上一次采样里"在半径内"的玩家名，用来判断"新来的" */
        var inside: Set<String> = emptySet()
        /** 每个玩家上次提醒的时间，避免来回晃就狂弹 */
        val notifiedAt = HashMap<String, Long>()
    }

    private val accs = HashMap<String, Acc>()

    private fun acc(id: String): Acc = accs.getOrPut(id) { Acc() }

    private const val NEAR_COOLDOWN_MS = 5 * 60 * 1000L

    private var executor: ScheduledExecutorService? = null

    fun ensureChannel(ctx: Context) = LocalNotify.ensureChannel(ctx)

    // ---------------- 采样 ----------------

    fun tick(ctx: Context) {
        val id = Scope.current()
        val st = PlayerState.read(ctx) ?: return
        if (!PlayerState.fresh(st)) return

        synchronized(lock) {
            val a = acc(id)
            if (st.ts == a.lastTs) return
            a.lastTs = st.ts
            val changes = Events.tick(ctx, st)
            a.lastState = st

            changes.forEach { c ->
                when (c) {
                    is Events.Change.Death -> {
                        if (Prefs.alertDamage) LocalNotify.death(ctx, c.coords, accountId = id)
                    }

                    is Events.Change.Damage -> {
                        if (Prefs.alertDamage) {
                            LocalNotify.damage(ctx, c.from, c.to, c.drop, c.coords, id)
                        }
                    }
                }
            }

            checkNear(ctx, st, a, id)
            // 进服后自动打 /login 之类（关掉就没动作）
            runCatching { AutoLogin.onTick(ctx, st) }
        }
    }

    /** 附近玩家：从"不在"变成"在"才算来人了 */
    private fun checkNear(ctx: Context, st: PlayerState.State, a: Acc, id: String) {
        if (!st.online) {
            a.inside = emptySet()
            return
        }
        if (!Prefs.alertNear || st.near.isEmpty()) {
            a.inside = st.near.map { it.name }.toSet()
            return
        }

        val radius = Prefs.nearRadius.toDouble()
        val white = whitelist()
        val now = System.currentTimeMillis()

        val nowInside = st.near.filter { it.dist <= radius }
        val names = nowInside.map { it.name }.toSet()

        nowInside.forEach { n ->
            if (n.name in a.inside) return@forEach          // 一直在，不是新来的
            if (white.contains(n.name.lowercase())) return@forEach  // 白名单，不提醒
            if (now - (a.notifiedAt[n.name] ?: 0L) < NEAR_COOLDOWN_MS) return@forEach

            a.notifiedAt[n.name] = now
            Events.add(ctx, Events.Kind.NEAR, "发现 ${n.name}", "距离 ${n.dist.toInt()} 格 · ${n.coords}")
            LocalNotify.near(ctx, n.name, n.dist, n.coords, id)
            LogBus.append("[提醒] ${n.name} 出现在 ${n.dist.toInt()} 格内", id)
        }

        a.inside = names
        // 清掉太久没出现的人，避免 map 无限长
        if (a.notifiedAt.size > 200) {
            a.notifiedAt.entries.removeAll { now - it.value > 24 * 3600_000L }
        }
    }

    fun whitelist(): Set<String> =
        Prefs.nearWhitelist.split(',', '\n', ';', '，', ' ', '\t')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()

    // ---------------- 后台采样循环 ----------------

    /**
     * 后台采样循环：代理启动时挂上，锁屏 / 切后台也继续记日记、弹通知。
     *
     * ★ 这里原来用的是 Handler(Looper.getMainLooper())，每 1.5 秒在主线程跑一次 tick()。
     *   而 tick() 里有：读 zn-state.json（文件 I/O）、Events.tick（写日记文件）、
     *   LocalNotify（发系统通知，要 Binder 通信）。
     *   代理一跑起来就全程占着主线程 —— 表现就是「代理在跑的时候界面总是卡的」，
     *   点什么都慢半拍。跟 ticker 的 2.5s 刷新叠在一起更明显。
     *
     *   现在改成单线程后台执行器，主线程彻底解放。
     *
     * ★ 周期从 1.5s 放到 2s：插件本身就是 1 秒写一次文件，
     *   原来 1.5s 采样有一半是白读（ts 没变直接 return），
     *   2s 仍然落在「6 秒算新鲜」的窗口里，手感没区别。
     */
    @Synchronized
    fun startLoop(ctx: Context) {
        // 已经在采样就别重来：重来会清掉所有账号的状态，
        // 单独启动 B 号会让正在跑的 A 号又发一遍 /login
        if (executor != null) return
        val app = ctx.applicationContext
        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "zenith-watcher").apply { isDaemon = true }
        }
        exec.scheduleWithFixedDelay({
            runCatching { loopTick(app) }
        }, 0, 1_000, TimeUnit.MILLISECONDS)
        executor = exec
    }

    // ---- 自适应采样：界面可见 1.5s / 亮屏后台 5s / 息屏 10s ----
    @Volatile
    private var uiVisible = false
    @Volatile
    private var lastSweep = 0L

    /** MainActivity 的 ON_RESUME / ON_PAUSE 调这里 */
    fun setUiVisible(v: Boolean) {
        if (uiVisible == v) return
        uiVisible = v
        if (v) lastSweep = 0L   // 回到界面立刻补一拍，不让人等
    }

    private fun intervalMs(ctx: Context): Long {
        val screenOn = runCatching {
            (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive
        }.getOrDefault(true)
        return when {
            uiVisible && screenOn -> 1_500L
            screenOn -> 5_000L
            else -> 10_000L
        }
    }

    private fun loopTick(ctx: Context) {
        val now = System.currentTimeMillis()
        if (lastSweep != 0L && now - lastSweep < intervalMs(ctx)) return
        lastSweep = now
        tickAll(ctx)
    }

    /** 遍历所有正在运行的账号，各自套作用域采样 */
    private fun tickAll(ctx: Context) {
        Accounts.list().forEach { a ->
            if (ProxyRunner.isRunning(a.id)) {
                Scope.with(a.id) { runCatching { tick(ctx) } }
            }
        }
    }

    @Synchronized
    fun stopLoop() {
        executor?.shutdownNow()
        executor = null
        AutoLogin.reset()
        synchronized(lock) {
            // 代理停了，下次启动别拿旧状态做对比
            accs.clear()
        }
    }
}
