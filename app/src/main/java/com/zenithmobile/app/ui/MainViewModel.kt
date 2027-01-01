package com.zenithmobile.app.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zenithmobile.app.LogBus
import com.zenithmobile.app.Alerts
import com.zenithmobile.app.AutoLogin
import com.zenithmobile.app.Bootstrap
import com.zenithmobile.app.ConfigRepo
import com.zenithmobile.app.LoginIssues
import com.zenithmobile.app.NetInfo
import com.zenithmobile.app.PlayerState
import com.zenithmobile.app.Prefs
import com.zenithmobile.app.ProxyRunner
import com.zenithmobile.app.ProxyService
import com.zenithmobile.app.RuntimeManager
import com.zenithmobile.app.ServerQuery
import com.zenithmobile.app.Stats
import com.zenithmobile.app.Watcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * 主页 ViewModel：把原 MainActivity 的全部业务逻辑搬过来。
 * UI 层只渲染 [ui] 状态，不碰业务类。
 *
 * ★ 不能丢的：每轮刷新先 Watcher.tick；toggleRun 的完整分支；
 *   Alerts/LoginIssues 监听；首次安装/电池/ARM64 三个一次性检查。
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx: Context get() = getApplication()
    private val io = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())

    // ---------- 可观察状态 ----------
    var ui by mutableStateOf(MainUiState())
        private set

    /**
     * 性能指标，独立于 [ui]。
     *
     * ★ 每 2.5 秒变一次，跟 ui 分开放是为了让性能刷新只重组性能卡，
     *   不牵连角色状态卡、连接卡（见 PerfUi 的注释）。
     */
    var perf by mutableStateOf(PerfUi())
        private set

    // 弹窗队列（一次性事件）
    var dialog by mutableStateOf<UiDialog?>(null)

    var toast by mutableStateOf<String?>(null)

    /** 各页面统一用这个弹 Toast */
    fun toast(msg: String) { toast = msg }

    // ---------- 内部 ----------
    private var installing = false
    private var queryingStatus = false
    private var lastStatusAt = 0L
    private var statusBound = false
    private var lastStatus: ServerQuery.Status? = null
    private var lastAddresses: List<NetInfo.Iface> = emptyList()
    // 环境状态不常变，缓存起来避免每次刷新都 stat 61MB 的 jar（FUSE 挂载上很慢）
    @Volatile
    private var cachedJreOk = false
    @Volatile
    private var cachedJarMb = 0L
    @Volatile
    private var envCacheAt = 0L
    private var prevHp = -1f
    private var prevFood = -1f
    private var prevCoords = ""
    private var shownIssueAt = 0L
    private var tickerJob: Job? = null
    /** 只有主页可见时才把 state 写进 ui，避免其他 Tab 被每 1.5s 的重组打断切换动画 */
    @Volatile
    private var homeVisible = true
    @Volatile
    private var switching = false
    /** beginSwitch 的时间戳，用于超时兜底 */
    @Volatile
    private var switchStartedAt = 0L

    fun setHomeVisible(visible: Boolean) { homeVisible = visible }

    /**
     * 切 Tab 瞬间调用：暂停一切 ui 写入直到恢复，保证切换动画零重组干扰。
     *
     * ★ 加了超时兜底：恢复写入靠 UI 层的 LaunchedEffect(currentTab, subRoute)
     *   延时 400ms 后回调 endSwitch()。万一状态没变导致 effect 不重启，
     *   switching 就会永远停在 true —— 界面从此不再刷新，看起来像"卡死了"。
     *   这里记录开始时间，超过 1 秒就自动放行，最坏情况只是动画期间多几次重组。
     */
    fun beginSwitch() {
        switching = true
        switchStartedAt = System.currentTimeMillis()
    }

    fun endSwitch(home: Boolean) {
        switching = false
        switchStartedAt = 0L
        homeVisible = home
        // ★ 切回主页时立刻补一帧。
        //   非主页期间 ticker 是不写 ui 的（省电、避免无谓重组），
        //   所以切回来时如果干等下一个 2.5 秒的 tick，界面会先显示一份
        //   几秒前的旧数据，看着像"点了没反应"。这里主动刷新一次。
        if (home) refresh()
    }

    /** switching 是不是已经卡住太久（该放行了） */
    private fun switchTimedOut(): Boolean {
        val t = switchStartedAt
        return t > 0 && System.currentTimeMillis() - t > 1_000
    }

    // ===== 设置页未保存提醒 =====
    /** 设置页是否有未保存改动（由 SettingsScreen 维护） */
    var settingsDirty by mutableStateOf(false)

    /** 「进服自动登录」子页改过开关后 +1，设置页据此刷新自己那份，免得保存时又改回旧值 */
    var autoLoginRev by mutableStateOf(0)
    /** 设置页注册的保存动作，返回是否保存成功 */
    private var saveSettingsAction: (() -> Boolean)? = null

    fun registerSettingsSave(action: () -> Boolean) { saveSettingsAction = action }
    /** 供外部（切 Tab 弹框）触发保存；返回是否成功 */
    fun saveSettingsNow(): Boolean = saveSettingsAction?.invoke() ?: false
    private val cpuRing = ArrayDeque<Float>()

    private fun pushCpu(v: Float) {
        cpuRing.addLast(v.coerceIn(0f, 100f))
        while (cpuRing.size > 60) cpuRing.removeFirst()
    }

    // ---------- 监听器 ----------
    private val deviceListener: (Alerts.DeviceCode) -> Unit = { dc ->
        uiHandler.post { promptDeviceCode(dc) }
    }
    private val loginListener: (LoginIssues.Issue) -> Unit = { issue ->
        uiHandler.post { promptLoginIssue(issue) }
    }

    init {
        Alerts.addListener(deviceListener)
        LoginIssues.addListener(loginListener)
        askNotificationPermission()
        warnIfNotArm64()
        checkFirstRun()
        resumeTicker()
    }

    override fun onCleared() {
        super.onCleared()
        Alerts.removeListener(deviceListener)
        LoginIssues.removeListener(loginListener)
        io.shutdown()
    }

    // ================= 生命周期 =================

    fun onResume() {
        Watcher.setUiVisible(true)
        resumeTicker()
        refresh()
        Alerts.last?.let { promptDeviceCode(it) }
        LoginIssues.last?.let { promptLoginIssue(it) }
    }

    fun onPause() {
        Watcher.setUiVisible(false)
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun resumeTicker() {
        tickerJob?.cancel()
        // 在 IO 线程跑：refresh 里有大量同步 I/O（读文件/枚举网卡/采样），
        // 放主线程会堵住点击，导致切 Tab 要等几秒才响应。
        tickerJob = viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                refreshOnIo()
                // 2.5s：主页数据没必要 1.5s 一刷，降低重组频率 = 点击时不撞重组 = 不掉帧
                delay(2500)
            }
        }
    }

    /** 通知栏「复制验证码」按钮走这里 */
    fun handleIntent(i: Intent) {
        val code = i.getStringExtra(EXTRA_COPY_CODE)
        if (code != null) {
            Alerts.copyCode(ctx, code)
            toast("验证码已复制：$code")
            i.removeExtra(EXTRA_COPY_CODE)
            Alerts.last?.let { promptDeviceCode(it) }
        }
    }

    // ================= 核心刷新 =================

    /** ticker 在 IO 线程调用：算完 state 回主线程写 ui，绝不阻塞主线程。 */
    private fun refreshOnIo() {
        // 安装状态是主线程写的，进 IO 线程前先取一份快照带过去
        val carried = carryFromUi()
        val (next, nextPerf) = computeUiState(carried)
        // 非主页/切换中：后台数据照常算，但不写 ui → 零重组干扰
        // ★ 切换卡住超过 1 秒就放行，别让界面永远停更（见 beginSwitch 的注释）
        if ((!homeVisible || switching) && !switchTimedOut()) return
        uiHandler.post {
            ui = next
            perf = nextPerf
            maybeQueryStatus()
        }
    }

    /**
     * 即时刷新。
     *
     * ★ 这里原来是在主线程直接 `ui = computeUiState()`，而 computeUiState()
     *   内部全是同步 I/O：读 zn-state.json、枚举网卡、读 /proc/<pid>/stat。
     *   而 refresh() 的调用点全是「用户刚点了某个按钮」的时刻：
     *   onResume / bindStatus / toggleRun / switchToMicrosoft。
     *   主线程被这些 I/O 堵住，用户看到的就是「点了要愣一下」——
     *   这就是「UI 有延迟」的主要来源，跟渲染快慢无关。
     *
     *   现在改成：IO 线程算，主线程只负责写 state。
     *   写 state 本身是纯内存操作，瞬时完成。
     */
    fun refresh() {
        val carried = carryFromUi()
        if (io.isShutdown) return   // 页面已销毁，迟到的回调不要再提交任务，否则直接崩
        io.execute {
            val (next, nextPerf) = computeUiState(carried)
            uiHandler.post {
                ui = next
                perf = nextPerf
                maybeQueryStatus()
            }
        }
    }

    /** 主线程取一份当前状态快照，供 IO 线程计算新帧时使用 */
    private fun carryFromUi() = Carried(
        installProgress = ui.installProgress,
        envDetail = ui.envDetail,
        installing = installing,
        statusHint = ui.statusHint,
        serverLine = ui.serverLine,
        serverMotd = ui.serverMotd,
        querying = ui.querying,
    )

    /**
     * 计算一帧 UI 状态；内部全是同步 I/O，调用方负责放到非主线程。
     *
     * @param carried 从主线程带过来的、需要跨线程保留的字段。
     *        不能在 IO 线程直接读 `ui`（mutableStateOf 不是线程安全的，
     *        跨线程读会读到撕裂的中间值）。
     */
    private fun computeUiState(carried: Carried): Pair<MainUiState, PerfUi> {
        Watcher.tick(ctx)
        val st = PlayerState.read(ctx)
        val s = Stats.sample(ctx)
        val live = ProxyRunner.pid > 0 && ProxyRunner.isAlive

        // ---- 环境（10 秒缓存一次，避免每次都 stat 大文件导致掉帧）----
        val nowEnv = System.currentTimeMillis()
        if (nowEnv - envCacheAt > 10_000) {
            cachedJreOk = RuntimeManager.isInstalled(ctx)
            cachedJarMb = ConfigRepo.jarFile(ctx)?.let {
                if (it.exists() && it.length() > 1L shl 20) it.length() / 1048576 else 0L
            } ?: 0L
            envCacheAt = nowEnv
        }
        val jreOk = cachedJreOk
        val envReady = jreOk && cachedJarMb > 0

        // ---- 状态胶囊 ----
        val pill = when {
            carried.installing -> Pill("安装中", PillKind.Warn)
            ProxyRunner.state == ProxyRunner.State.RUNNING ->
                if (ProxyRunner.isAlive) Pill("运行中", PillKind.Ok) else Pill("收尾中", PillKind.Warn)
            ProxyRunner.state == ProxyRunner.State.STARTING -> Pill("启动中", PillKind.Warn)
            ProxyRunner.state == ProxyRunner.State.STOPPING -> Pill("停止中", PillKind.Warn)
            envReady -> Pill("已就绪", PillKind.Accent)
            else -> Pill("未安装", PillKind.Warn)
        }
        val running = ProxyRunner.state == ProxyRunner.State.RUNNING && ProxyRunner.isAlive
        val btnRunText = if (running || ProxyRunner.state == ProxyRunner.State.STARTING) "停止代理" else "启动代理"
        val btnRunDanger = running

        // ---- 地址 ----
        val rows = NetInfo.connectable()
        lastAddresses = rows
        val active = NetInfo.activeIfaceName(ctx)
        val primary = rows.firstOrNull { it.name == active }
            ?: rows.firstOrNull { it.kind.contains("USB") }
            ?: rows.firstOrNull()
        // 1.4.0 起默认只监听 127.0.0.1，这时把局域网地址摆出来只会让人连不上
        val lanOn = Prefs.allowLanClients
        val lanAddr = primary?.takeIf { lanOn }?.let { "${it.ip}:${Prefs.bindPort}" }
        val lanKind = primary?.takeIf { lanOn }?.let { iface ->
            buildString {
                append(iface.kind)
                if (iface.name.isNotEmpty()) append(" · ").append(iface.name)
                if (iface.name == active) append(" · 当前线路")
                if (rows.size > 1) append(" · 另有 ${rows.size - 1} 个，点复制选")
            }
        }
        val hasUsb = rows.any { it.kind.contains("USB") }

        // ---- 性能 ----
        val fresh = PlayerState.fresh(st)
        val cpu = when {
            fresh && st != null && st.cpu >= 0 -> st.cpu.toFloat()
            s.cpuKnown -> s.cpuPercent.toFloat()
            else -> -1f
        }
        if (live) pushCpu(cpu) else cpuRing.clear()

        // ---- 队列 ----
        val queue = computeQueue(st, live)

        val state = MainUiState(
            pill = pill,
            running = running,
            btnRunText = btnRunText,
            btnRunDanger = btnRunDanger,
            btnRunEnabled = !carried.installing,
            installing = carried.installing,
            installProgress = carried.installProgress,
            envDetail = if (carried.installing) carried.envDetail else if (envReady)
                "运行环境已就绪 · JAR $cachedJarMb MB · 长按可重装"
            else "运行环境未安装（需联网下载约 120 MB）",
            btnInstallVisible = !(envReady && !carried.installing),
            btnInstallText = if (envReady) "重新安装运行环境" else "一键安装运行环境",
            address = "localhost:${Prefs.bindPort}",
            lanAddress = lanAddr ?: if (lanOn) "暂时没有局域网地址" else "",
            lanKind = lanKind ?: if (lanOn) "开 USB 网络共享，或连上同一个 WiFi" else "",
            lanLabel = when {
                lanAddr != null -> "电脑 / 平板连过来填这个"
                lanOn -> "别的设备要连进来，得先有局域网"
                else -> "现在只有这台手机能连。要让电脑 / 平板连进来，去「设置 → 目标服务器」打开「允许局域网」。"
            },
            route = "→ ${Prefs.serverHost}:${Prefs.serverPort} · MC ${Prefs.targetVersion}",
            footer = if (!lanOn) "" else if (hasUsb) "手机自己玩填 localhost；电脑要连就先开 USB 网络共享，地址用上面那个。"
            else "同一 WiFi / 热点 / ZeroTier / Tailscale 的设备，都填上面那个地址。",
            queue = queue,
            player = buildPlayer(st, running),
            // ★ 服务器状态这几个字段不在 computeUiState 里算（它们由
            //   bindStatus 每 30 秒异步查一次后写进 ui）。
            //   如果这里不原样带过去，每次 refresh 都会把它们重置成默认值，
            //   界面上「在线 842 / 2000 · 延迟 87 ms」就会周期性消失。
            statusHint = carried.statusHint,
            serverLine = carried.serverLine,
            serverMotd = carried.serverMotd,
            querying = carried.querying
        )

        // 性能指标单独一份：它每 2.5 秒变一次，跟 ui 分开走，
        // 这样性能刷新不会让角色卡、连接卡跟着重组。
        val perfState = PerfUi(
            cpu = if (live) (if (cpu >= 0) "%.1f%%".format(cpu) else "受限") else "--",
            cpuNote = if (cpu < 0 && live) s.cpuNote ?: "还没拿到插件状态，等下一条" else null,
            rss = if (live) (s.procRssMb ?: st?.rss?.takeIf { it > 0.5f })?.let { "%.0f M".format(it) } ?: "--" else "--",
            net = if (live) "%.0f/%.0fK".format(s.rxKbPerSec, s.txKbPerSec) else "--",
            uptime = if (live) "运行 " + Stats.formatUptime(s.uptimeSec) else "未运行",
            threads = s.threadCount?.let { "$it 线程" } ?: st?.threads?.let { "$it 线程" } ?: "-- 线程",
            batt = "${s.batteryPercent?.let { "$it%" } ?: "--"} / ${s.batteryTempC?.let { "$it°" } ?: "--"}",
            cpuHistory = cpuRing.toList()
        )
        return state to perfState
    }

    private fun buildPlayer(st: PlayerState.State?, alive: Boolean): PlayerUi {
        val fresh = PlayerState.fresh(st)
        if (!fresh || st == null) {
            return PlayerUi(
                state = if (alive) "等待状态…" else "未连接",
                stateKind = PillKind.Dim,
                hp = 0f, food = 0f, hpText = "-- / 20", foodText = "-- / 20",
                coords = "-- / -- / --", level = "Lv --",
                hint = if (alive) "代理在跑，但还没连上服务器（或内置状态插件没加载）"
                else "启动代理并进服后，这里每秒刷新"
            )
        }
        if (!st.online) {
            return PlayerUi(
                state = "代理在线 · 未进服", stateKind = PillKind.Warn,
                hp = 0f, food = 0f, hpText = "-- / 20", foodText = "-- / 20",
                coords = "-- / -- / --", level = "Lv --",
                hint = "代理已启动，还没进到服务器里"
            )
        }
        val hp = st.health.toFloat()
        val food = st.food.toFloat()
        val hpColor = when {
            hp <= 6 -> PillKind.Err
            hp <= 12 -> PillKind.Warn
            else -> PillKind.Text
        }
        val near = st.near.filter { it.dist <= Prefs.nearRadius }
        val hint = when {
            !st.alive -> "角色已死亡，等待自动重生"
            near.isNotEmpty() -> "附近 ${near.size} 人：" +
                near.take(3).joinToString("、") { "${it.name} ${it.dist.toInt()} 格" } +
                if (near.size > 3) " …" else ""
            else -> "每秒刷新 · 数据来自内置插件"
        }
        return PlayerUi(
            state = "已进服", stateKind = PillKind.Ok,
            hp = hp, food = food,
            hpText = fmtHalf(hp) + " / 20", foodText = fmtHalf(food) + " / 20",
            coords = st.coords, level = "Lv ${st.level} · ${st.xp} xp",
            hpColor = hpColor, hint = hint,
            hpPulse = Math.abs(hp - prevHp) >= 0.5f,
            foodPulse = food != prevFood,
            coordsPulse = st.coords != prevCoords
        ).also {
            prevHp = hp; prevFood = food; prevCoords = st.coords
        }
    }

    private fun computeQueue(st: PlayerState.State?, alive: Boolean): QueueUi {
        val ext = lastStatus
        val q = st?.queue
        if (q != null && PlayerState.fresh(st)) {
            // 队列人数没拉到时插件给 -1，别显示成「全服 -1 人」
            val total = if (q.total >= 0) " · 全服 ${q.total} 人" else ""
            if (q.inQueue) {
                val big = if (q.pos > 0) "第 ${q.pos} 位" else "排队中"
                val sub = if (q.waitSec != null && q.waitSec >= 0)
                    "预计 ${fmtDuration(q.waitSec)}" + total
                else (if (q.prio) "优先队列" else "普通队列") + total
                return QueueUi(big, sub, PillKind.Accent)
            }
            if (q.entered) {
                val sub = if (q.onlineSec >= 0) "在线 ${fmtDuration(q.onlineSec)}" else "已经在服务器里了"
                return QueueUi("已进入", sub + total, PillKind.Ok)
            }
        }
        if (alive) {
            val pos = myQueuePosition()
            return if (pos != null && pos > 0)
                QueueUi("第 $pos 位", "普通队列 · 全服 ${ext?.ping?.online ?: "--"} 人", PillKind.Warn)
            else QueueUi("连接中", "正在连服务器，排队后显示位置", PillKind.Warn)
        }
        val sub = ext?.ping?.let { "全服排队 ${it.online} 人 · 在线 ${it.max}" }
            ?: "启动代理后这里显示你排第几"
        return QueueUi("未启动", sub, PillKind.Dim)
    }

    private fun myQueuePosition(): Int? {
        // ★ 用 LogBus.lastMatch 而不是 snapshot().lastOrNull{}：
        //   snapshot() 会复制全部 1500 行日志，而这里每 2.5 秒查一次。
        //   正则也提成常量，别每次调用都重新编译一遍。
        return QUEUE_POS_RE.find(LogBus.lastMatch(QUEUE_POS_RE) ?: "")?.groupValues?.get(1)?.toIntOrNull()
    }

    // ================= 状态查询 =================

    fun maybeQueryStatus(force: Boolean = false) {
        if (queryingStatus || io.isShutdown) return
        val now = System.currentTimeMillis()
        if (!force && now - lastStatusAt < 30_000) return
        lastStatusAt = now
        queryingStatus = true
        ui = ui.copy(statusHint = "正在问 ${Prefs.serverHost}:${Prefs.serverPort} …", querying = true)
        io.execute {
            val st = ServerQuery.status(Prefs.serverHost, Prefs.serverPort)
            uiHandler.post {
                queryingStatus = false
                bindStatus(st)
            }
        }
    }

    private fun bindStatus(st: ServerQuery.Status) {
        statusBound = true
        lastStatus = st
        val p = st.ping
        ui = ui.copy(
            querying = false,
            serverLine = if (p != null)
                "在线 ${p.online} / ${p.max}" + (p.latencyMs?.let { " · 延迟 $it ms" } ?: "") +
                    // version 是非空 String，不能写 ?.let —— 清洗后可能为空串，
                    // 那样会拼出一个孤零零的 " · "。
                    (p.version.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
            else "在线 -- / -- · 服务器没响应",
            serverMotd = st.note ?: p?.motd,
            statusHint = "${Prefs.serverHost}:${Prefs.serverPort} · 每 30 秒自动更新"
        )
        refresh()
    }

    // ================= 动作 =================

    fun toggleRun() {
        when (ProxyRunner.state) {
            ProxyRunner.State.RUNNING, ProxyRunner.State.STARTING -> {
                ProxyRunner.stop()
                ProxyService.stop(ctx)
            }
            ProxyRunner.State.STOPPING -> toast("正在停止…")
            ProxyRunner.State.STOPPED -> {
                if (Bootstrap.needsInstall(ctx)) { confirmInstall(); return }
                if (Prefs.accountType == "offline" && Prefs.username.isBlank()) {
                    dialog = UiDialog(
                        title = "还差一个游戏 ID",
                        body = "离线登录要先有一个游戏 ID（随便起一个，比如 Steve）。\n\n" +
                            "去「设置 → MC 账号」里填一下，顺便确认「离线兼容模式」开着。",
                        positive = "去填" to { navigateSettings() },
                        negative = "取消" to null
                    )
                    return
                }
                maybeAskBattery()
                ConfigRepo.apply(ctx)
                ProxyService.start(ctx)
            }
        }
        viewModelScope.launch { delay(300); refresh() }
    }

    fun onRunPressed() {
        toggleRun()
    }

    private var navigateSettings: () -> Unit = {}
    fun setNavigateSettings(fn: () -> Unit) { navigateSettings = fn }

    fun confirmInstall() {
        if (installing) return
        val body = if (!Bootstrap.needsInstall(ctx))
            "运行环境已就绪。重新安装会删除旧的 JRE 并重新解压（约 1 分钟）。"
        else "会联网下载 OpenJDK 25（arm64）和 ZenithProxy.jar，约 120 MB，解压后占用约 300 MB。建议连 WiFi；中途断了再点一次会接着下。"
        dialog = UiDialog(
            title = "安装运行环境", body = body,
            positive = "开始" to { doInstall() },
            negative = "取消" to null
        )
    }

    private fun doInstall() {
        installing = true
        ui = ui.copy(installing = true, installProgress = 0, envDetail = "0%  准备中…")
        io.execute {
            val res = Bootstrap.install(ctx) { pct, text ->
                uiHandler.post {
                    ui = ui.copy(installProgress = pct, envDetail = "$pct%  $text")
                }
            }
            uiHandler.post {
                installing = false
                ui = ui.copy(installing = false, installProgress = null)
                if (res.isSuccess) {
                    envCacheAt = 0L  // 强制下次刷新重算环境状态
                    toast("运行环境已就绪")
                }
                else {
                    ui = ui.copy(envDetail = "安装失败")
                    val err = res.exceptionOrNull()
                    val raw = err?.message ?: "未知错误"
                    // 空间不足单独提示；其余显示真实错误，避免一律甩锅给存储空间
                    val body = when {
                        raw.contains("No space", true) || raw.contains("ENOSPC", true) ||
                            raw.contains("空间", true) ->
                            "存储空间不足，至少留出 500 MB 再试。\n\n原始错误：$raw"
                        raw.contains("下载失败") || raw.contains("校验失败") ||
                            raw.contains("timeout", true) || raw.contains("resolve host", true) ->
                            "下载没完成。检查网络后再点一次安装，已经下好的部分不用重下。\n\n原始错误：$raw"
                        else ->
                            "解压或自检 JRE 时出错（不一定是空间问题）。\n\n真实错误：\n$raw\n\n" +
                                "把这段报错发出来，才能定位是缺库、权限还是自检失败。"
                    }
                    dialog = UiDialog(
                        title = "安装失败",
                        body = body,
                        positive = "知道了" to null
                    )
                }
                refresh()
            }
        }
    }

    private fun maybeAskBattery() {
        if (Prefs.getBatteryAsked()) return
        Prefs.setBatteryAsked()
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) return
        dialog = UiDialog(
            title = "避免后台被杀",
            body = "把本应用加入电池优化白名单，代理才能长时间挂在后台。",
            positive = "去设置" to {
                runCatching {
                    ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:${ctx.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                }
            },
            negative = "不用" to null
        )
    }

    fun copyAddress() {
        if (!Prefs.allowLanClients) { copy("localhost:${Prefs.bindPort}", ""); return }
        val rows = NetInfo.connectable()
        when {
            rows.isEmpty() -> copy("localhost:${Prefs.bindPort}", "（只有这台手机能连：现在没连 WiFi / USB 共享）")
            rows.size == 1 -> copy("${rows[0].ip}:${Prefs.bindPort}", "（${rows[0].kind}）")
            else -> dialog = UiDialog(
                title = "复制哪个地址？",
                body = "",
                items = rows.map { "${it.kind} · ${it.ip}:${Prefs.bindPort}（${it.name}）" },
                onItem = { idx ->
                    val r = rows[idx]
                    copy("${r.ip}:${Prefs.bindPort}", "（${r.kind}）")
                },
                negative = "取消" to null
            )
        }
    }

    fun copyCoords() {
        val st = PlayerState.read(ctx)
        if (st == null || !st.online) { toast("还没进服，没有坐标"); return }
        if (com.zenithmobile.app.Privacy.hideCoords) { toast("坐标已隐藏，先点「显示坐标」"); return }
        copy(st.coords, "")
    }

    fun copyText(text: String) = copy(text, "")

    private fun copy(text: String, note: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("zenith", text))
        toast("已复制 $text$note")
    }

    fun dismissDialog() { dialog = null }
    fun consumeToast() { toast = null }

    // ================= 弹窗：设备码 / 登录问题 =================

    private fun promptDeviceCode(dc: Alerts.DeviceCode) {
        if (!Alerts.shouldPrompt(dc.code)) return
        Alerts.markPrompted(dc.code)
        dialog = UiDialog(
            title = "需要登录微软账号",
            body = "验证码：${dc.code}\n\n打开 ${dc.url} ，把验证码粘进去就行（15 分钟内有效）。\n\n" +
                "点「复制并打开」会自动复制验证码并跳到登录页。",
            positive = "复制并打开" to {
                Alerts.copyCode(ctx, dc.code)
                Alerts.openLoginPage(ctx, dc.url)
                Alerts.clearNotification(ctx)
            },
            neutral = "只复制" to { Alerts.copyCode(ctx, dc.code); toast("已复制") },
            negative = "稍后" to null
        )
    }

    private fun promptLoginIssue(issue: LoginIssues.Issue) {
        // ★ 兜底：onResume 会重放 LoginIssues.last，切到离线模式后
        //   历史残留的「拿不到档案」不该再弹出来。
        if (!LoginIssues.shouldPrompt(issue)) return
        val (title, body) = LoginIssues.explain(issue.kind)
        if (issue.kind != LoginIssues.Kind.NEED_PREMIUM &&
            issue.kind != LoginIssues.Kind.THIRD_PARTY_AUTH) {
            toast(body); return
        }
        val now = System.currentTimeMillis()
        if (now - shownIssueAt < 60_000) return
        shownIssueAt = now
        dialog = when (issue.kind) {
            LoginIssues.Kind.THIRD_PARTY_AUTH -> UiDialog(
                title = title, body = body,
                positive = "打开离线兼容模式" to { enableOfflineCompat() },
                neutral = "打开设置" to { navigateSettings() },
                negative = "知道了" to null
            )
            else -> UiDialog(
                title = title, body = body,
                positive = "改用微软登录" to { switchToMicrosoft() },
                neutral = "复制服务器地址" to {
                    copy("${Prefs.serverHost}:${Prefs.serverPort}", "，方便去问服主/换服")
                },
                negative = "知道了" to null
            )
        }
    }

    fun enableOfflineCompat() {
        Prefs.offlineCompat = true
        runCatching { ConfigRepo.apply(ctx) }
        LoginIssues.clear()
        if (ProxyRunner.isAlive) {
            toast("已打开，正在重启代理…")
            ProxyService.restart(ctx)
        } else toast("已打开，下次启动代理时生效")
    }

    fun switchToMicrosoft() {
        Prefs.accountType = "device_code"
        ConfigRepo.apply(ctx)
        LoginIssues.clear()
        if (ProxyRunner.isAlive) {
            ProxyRunner.stop()
            ProxyService.stop(ctx)
            toast("已切换为微软登录，重新点「启动代理」，按弹出的验证码登录即可")
        } else toast("已切换为微软登录，启动代理后按提示输入验证码")
        refresh()
    }

    // ================= 一次性检查 =================

    private fun checkFirstRun() {
        if (Bootstrap.needsInstall(ctx) && !Prefs.getInstalledOnce()) {
            Prefs.setInstalledOnce()
            dialog = UiDialog(
                title = "首次使用",
                body = "第一次用要先联网下载运行环境（约 120 MB，建议连 WiFi），之后就不用再下了。\n\n" +
                    "装好后点「启动代理」就能跑。",
                positive = "开始安装" to { doInstall() },
                negative = "稍后" to null
            )
        }
    }

    private fun askNotificationPermission() {
        // Android 13+ 通知权限：Compose 里用 rememberLauncherForActivityResult 更合适，
        // 这里只置标志，由 UI 层首次渲染时触发请求。
        if (android.os.Build.VERSION.SDK_INT >= 33) needNotifPerm = true
    }
    var needNotifPerm = false
        private set

    private fun warnIfNotArm64() {
        if (!android.os.Build.SUPPORTED_ABIS.contains("arm64-v8a")) {
            dialog = UiDialog(
                title = "CPU 架构不支持",
                body = "内置运行环境是 ARM64 版本，这台设备的 ABI 是：" +
                    android.os.Build.SUPPORTED_ABIS.joinToString() + "。JRE 无法启动，请在 arm64 手机上使用。",
                positive = "知道了" to null
            )
        }
    }

    /**
     * 跨线程传递的字段快照。
     *
     * computeUiState() 在 IO 线程跑，而 [ui] 是 Compose 的 mutableStateOf，
     * 跨线程读它不安全（可能读到撕裂的中间值）。
     * 需要从主线程带过去的字段，在进 IO 线程前先取一份快照。
     */
    private data class Carried(
        val installProgress: Int?,
        val envDetail: String,
        val installing: Boolean,
        // 服务器状态：由 bindStatus 异步写入，计算新帧时必须原样带过去
        val statusHint: String,
        val serverLine: String,
        val serverMotd: String?,
        val querying: Boolean,
    )

    companion object {
        const val EXTRA_COPY_CODE = "copy_code"

        /** 代理日志里的排队位置；提成常量避免每次刷新重新编译正则 */
        private val QUEUE_POS_RE = Regex("Position in queue: (\\d+)")
    }
}

// ================= UI 状态模型 =================

enum class PillKind { Ok, Warn, Err, Accent, Dim, Text }

data class Pill(val text: String, val kind: PillKind)

data class PlayerUi(
    val state: String,
    val stateKind: PillKind,
    val hp: Float, val food: Float,
    val hpText: String, val foodText: String,
    val coords: String, val level: String,
    val hpColor: PillKind = PillKind.Text,
    val hint: String = "",
    val hpPulse: Boolean = false,
    val foodPulse: Boolean = false,
    val coordsPulse: Boolean = false
)

data class QueueUi(val big: String, val sub: String, val kind: PillKind)

/**
 * 性能指标 —— 单独一个 state。
 *
 * ★ 为什么从 MainUiState 里拆出来：
 *   这些字段每 2.5 秒就变一次（CPU 曲线、内存、网络、线程数…）。
 *   如果它们跟地址、按钮文案放在同一个 state 里，
 *   那么每次性能刷新都会让整个 MainUiState 变成「新对象」，
 *   所有读 ui 的 Compose 组件全部重组 —— 包括根本用不到这些字段的
 *   角色状态卡、连接卡。等于每 2.5 秒白重排一遍整页。
 *
 *   拆开之后，性能卡只订阅 perf，其他卡只订阅 ui，
 *   各自只在自己关心的数据变化时重组。
 */
data class PerfUi(
    val cpu: String = "--",
    val cpuNote: String? = null,
    val rss: String = "--",
    val net: String = "--",
    val uptime: String = "未运行",
    val threads: String = "-- 线程",
    val batt: String = "-- / --",
    val cpuHistory: List<Float> = emptyList(),
)

data class MainUiState(
    val pill: Pill = Pill("未安装", PillKind.Warn),
    val running: Boolean = false,
    val btnRunText: String = "启动代理",
    val btnRunDanger: Boolean = false,
    val btnRunEnabled: Boolean = true,
    val installing: Boolean = false,
    val installProgress: Int? = null,
    val envDetail: String = "",
    val btnInstallVisible: Boolean = true,
    val btnInstallText: String = "一键安装运行环境",
    val address: String = "localhost:25565",
    val lanAddress: String = "正在检测…",
    val lanKind: String = "",
    val lanLabel: String = "电脑 / 平板连过来填这个：",
    val route: String = "",
    val footer: String = "",
    val queue: QueueUi = QueueUi("--", "正在查询…", PillKind.Dim),
    val player: PlayerUi = PlayerUi("未连接", PillKind.Dim, 0f, 0f, "-- / 20", "-- / 20", "-- / -- / --", "Lv --"),
    val statusHint: String = "不用启动游戏，直接问服务器现在排多少人",
    val serverLine: String = "",
    val serverMotd: String? = null,
    val querying: Boolean = false
)

/** 一次性弹窗 */
data class UiDialog(
    val title: String,
    val body: String,
    val positive: Pair<String, (() -> Unit)?> = "知道了" to null,
    val neutral: Pair<String, (() -> Unit)?>? = null,
    val negative: Pair<String, (() -> Unit)?>? = null,
    val items: List<String>? = null,
    val onItem: ((Int) -> Unit)? = null
)

private fun ArrayDeque<Float>.push(v: Float) {
    addLast(v)
    while (size > 60) removeFirst()
}
private fun ArrayDeque<Float>.reset() { clear() }

private fun fmtHalf(v: Float) = when {
    v == v.toInt().toFloat() -> v.toInt().toString()
    else -> "%.1f".format(v)
}

internal fun fmtDuration(sec: Long): String = when {
    sec < 0 -> ""
    sec < 60 -> "不到 1 分钟"
    sec < 3600 -> "${sec / 60} 分钟"
    else -> "${sec / 3600} 小时" + (sec % 3600 / 60).let { if (it > 0) " $it 分" else "" }
}
