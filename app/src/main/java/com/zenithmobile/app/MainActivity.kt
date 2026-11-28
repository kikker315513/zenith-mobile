package com.zenithmobile.app

import android.Manifest
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.view.updatePadding
import androidx.drawerlayout.widget.DrawerLayout
import com.zenithmobile.app.databinding.ActivityMainBinding
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var installing = false

    /** 服务器状态查询的节流状态（不开游戏也能看队列） */
    private var queryingStatus = false
    private var lastStatusAt = 0L
    private var statusBound = false
    /** 最近一次外部查询的结果，队列卡片用它补充"全服多少人" */
    private var lastStatus: ServerQuery.Status? = null

    /** 界面上正在展示的可用地址，复制时用 */
    private var lastAddresses: List<NetInfo.Iface> = emptyList()

    // ---- 动效状态：只在"值真的变了"时才播，避免每 1.5 秒抖一次 ----
    private var pillAnim: ValueAnimator? = null
    private var prevHp = -1f
    private var prevFood = -1
    private var prevCoords = ""
    private var prevQueue = ""

    private val deviceListener: (Alerts.DeviceCode) -> Unit = { dc ->
        ui.post { promptDeviceCode(dc) }
    }

    /** 登录失败（离线进正版服之类）：只在 App 前台时弹，后台靠通知 */
    private val loginListener: (LoginIssues.Issue) -> Unit = { issue ->
        ui.post { promptLoginIssue(issue) }
    }
    private var shownIssueAt = 0L

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 1500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        // 状态栏透明，让 Aurora 铺上去；同时把系统栏高度让给内容，标题不会被时间和电量压住
        SystemBars.applyFused(this)
        setupInsets()
        setupDrawer()

        b.btnInstall.setOnClickListener { confirmInstall() }
        b.btnRun.setOnClickListener { toggleRun() }
        b.btnRun.pressFeedback()

        // 三条杠：功能都收进抽屉，主页只留常用信息
        b.btnMenu.setOnClickListener { b.drawer.openDrawer(GravityCompat.START) }
        b.btnSettings.setOnClickListener { openDrawerTo(SettingsActivity::class.java) }
        b.btnConsole.setOnClickListener { openDrawerTo(ConsoleActivity::class.java) }
        b.btnNotify.setOnClickListener { openDrawerTo(NotifyActivity::class.java) }
        b.btnPlugins.setOnClickListener { openDrawerTo(PluginsActivity::class.java) }
        b.btnEvents.setOnClickListener { openDrawerTo(EventsActivity::class.java) }
        b.btnAutoLogin.setOnClickListener { openDrawerTo(AutoLoginActivity::class.java) }
        b.btnAppearance.setOnClickListener { openDrawerTo(AppearanceActivity::class.java) }
        b.btnShare.setOnClickListener { openDrawerTo(PublicActivity::class.java) }
        b.btnAbout.setOnClickListener { openDrawerTo(AboutActivity::class.java) }

        b.tvCoords.setOnClickListener {
            val st = PlayerState.read(this)
            if (st == null || !st.online) {
                toast("还没进服，没有坐标")
                return@setOnClickListener
            }
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm.setPrimaryClip(android.content.ClipData.newPlainText("coords", st.coords))
            toast("已复制坐标 ${st.coords}")
        }
        b.btnRefreshStatus.setOnClickListener {
            lastStatusAt = 0L
            // 手动刷新才给"正在问"的暗一下，自动刷新不加，免得每 30 秒闪一次
            b.btnRefreshStatus.animate().cancel()
            b.btnRefreshStatus.animate().alpha(0.38f).setDuration(110).start()
            maybeQueryStatus(force = true)
        }
        b.btnCopyLan.setOnClickListener { copyAddress() }

        // 长按地址直接给复制入口。
        // 以前这两个 TextView 是 textIsSelectable=true，指望系统的选择菜单，
        // 但主页每 1.5 秒刷新会重设 text，选择状态被清掉 → 菜单刚冒出来就消失。
        b.tvAddress.setOnLongClickListener {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            val addr = "localhost:${Prefs.bindPort}"
            cm.setPrimaryClip(android.content.ClipData.newPlainText("server address", addr))
            toast("已复制 $addr（只有这台手机能连）")
            true
        }
        b.tvLanAddress.setOnLongClickListener {
            copyAddress()
            true
        }

        b.tvEnvDetail.setOnLongClickListener {
            confirmInstall()
            true
        }

        Alerts.addListener(deviceListener)
        LoginIssues.addListener(loginListener)
        handleIntent(intent)

        askNotificationPermission()
        warnIfNotArm64()

        if (Bootstrap.needsInstall(this) && !Prefs.getInstalledOnce()) {
            AlertDialog.Builder(this)
                .setTitle("首次使用")
                .setMessage(
                    "需要先把内置运行环境（OpenJDK 25 ARM64 + ZenithProxy.jar）解压到应用私有目录，约 190 MB，全程离线，大约 1 分钟。\n\n装好之后点「启动代理」，再打开 Minecraft → 多人游戏 → 添加服务器，地址填 localhost 就能进。"
                )
                .setPositiveButton("开始安装") { _, _ -> doInstall() }
                .setNegativeButton("稍后", null)
                .show()
            Prefs.setInstalledOnce()
        }

        // 从启动页进来时，四个区块依次升起；从别的页面返回则不播
        if (intent.getBooleanExtra(EXTRA_INTRO, false)) {
            b.root.post { playIntro() }
        }
    }

    /**
     * 进入主页的编排：标题 → 角色状态 → 连接 → 性能，逐个从下方 22dp 处升起并淡入。
     * 和启动页那边"箭头飞走"接上，整体就不会是一次生硬的跳转。
     */
    private fun playIntro() {
        // 设置了"减少动效"就跳过，直接把界面摆好
        if (Prefs.reduceMotion) {
            listOf(b.topBar, b.cardPlayer, b.cardConn, b.cardPerf).forEach {
                it.alpha = 1f
                it.translationY = 0f
            }
            return
        }
        val blocks = listOf(b.topBar, b.cardPlayer, b.cardConn, b.cardPerf)
        val dy = 22f * resources.displayMetrics.density
        blocks.forEachIndexed { i, v ->
            v.alpha = 0f
            v.translationY = dy
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(30L + i * 85L)
                .setDuration(430L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.7f))
                .start()
        }
    }

    override fun onResume() {
        super.onResume()
        ui.removeCallbacks(ticker)
        ui.post(ticker)
        refresh()
        // 从通知点进来 / 切回前台时，如果刚拿到验证码就直接弹出来
        Alerts.last?.let { promptDeviceCode(it) }
        // 登录失败后切到后台、再回来时补一次提示
        LoginIssues.last?.let { promptLoginIssue(it) }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent?.let { handleIntent(it) }
    }

    /** 通知里的「复制验证码」会带 extra 进来 */
    private fun handleIntent(i: Intent) {
        val code = i.getStringExtra(EXTRA_COPY_CODE) ?: return
        Alerts.copyCode(this, code)
        toast("验证码已复制：$code")
        i.removeExtra(EXTRA_COPY_CODE)
        Alerts.last?.let { promptDeviceCode(it) }
    }

    /** 微软设备码登录弹窗：一个按钮复制+打开登录页，省得在日志里翻 */
    private fun promptDeviceCode(dc: Alerts.DeviceCode) {
        if (!Alerts.shouldPrompt(dc.code)) return
        Alerts.markPrompted(dc.code)
        AlertDialog.Builder(this)
            .setTitle("需要登录微软账号")
            .setMessage(
                "验证码：${dc.code}\n\n" +
                    "打开 ${dc.url} ，把验证码粘进去就行（15 分钟内有效）。\n\n" +
                    "点「复制并打开」会自动复制验证码并跳到登录页。"
            )
            .setPositiveButton("复制并打开") { _, _ ->
                Alerts.copyCode(this, dc.code)
                Alerts.openLoginPage(this, dc.url)
                Alerts.clearNotification(this)
            }
            .setNeutralButton("只复制") { _, _ ->
                Alerts.copyCode(this, dc.code)
                toast("已复制")
            }
            .setNegativeButton("稍后", null)
            .show()
    }

    /**
     * 把代理日志里的失败原因翻译成用户能看懂的话，并给出下一步。
     * 最典型的是「离线账号进正版服」—— 这类问题用户在群里问得最多，
     * 但日志里只有一句英文，看着就像"卡住了"。
     */
    private fun promptLoginIssue(issue: LoginIssues.Issue) {
        val important = issue.kind == LoginIssues.Kind.NEED_PREMIUM ||
            issue.kind == LoginIssues.Kind.THIRD_PARTY_AUTH
        // 皮肤/令牌那类在日志里留一行就够，别老弹窗
        if (!important) {
            toast(LoginIssues.explain(issue.kind).first)
            return
        }
        val now = System.currentTimeMillis()
        if (now - shownIssueAt < 60_000) return
        shownIssueAt = now

        val (title, body) = LoginIssues.explain(issue.kind)

        // 3c3u 这类混合验证服：改一个开关就能进，直接给一键打开
        if (issue.kind == LoginIssues.Kind.THIRD_PARTY_AUTH) {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(body)
                .setPositiveButton("打开离线兼容模式") { _, _ -> enableOfflineCompat() }
                .setNeutralButton("打开设置") { _, _ ->
                    startActivity(Intent(this, SettingsActivity::class.java))
                }
                .setNegativeButton("知道了", null)
                .show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(body)
            .setPositiveButton("改用微软登录") { _, _ -> switchToMicrosoft() }
            .setNeutralButton("复制服务器地址") { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm.setPrimaryClip(
                    android.content.ClipData.newPlainText(
                        "server", "${Prefs.serverHost}:${Prefs.serverPort}"
                    )
                )
                toast("已复制，方便去问服主/换服")
            }
            .setNegativeButton("知道了", null)
            .show()
    }

    /** 打开"离线兼容模式"（离线客户端登录包不带 UUID），让 3c3u 这类服放行 */
    private fun enableOfflineCompat() {
        Prefs.offlineCompat = true
        runCatching { ConfigRepo.apply(this) }
        LoginIssues.clear()
        if (ProxyRunner.isAlive) {
            toast("已打开，正在重启代理…")
            ProxyRunner.stop()
            Handler(Looper.getMainLooper()).postDelayed({ ProxyService.start(this) }, 2500)
        } else {
            toast("已打开，下次启动代理时生效")
        }
    }

    /** 一键把账号类型换成微软设备码登录，并停掉当前这次注定失败的连接 */
    private fun switchToMicrosoft() {
        Prefs.accountType = "device_code"
        runCatching { ConfigRepo.apply(this) }
        LoginIssues.clear()
        if (ProxyRunner.isAlive) {
            ProxyRunner.stop()
            ProxyService.stop(this)
            toast("已切换为微软登录，重新点「启动代理」，按弹出的验证码登录即可")
        } else {
            toast("已切换为微软登录，启动代理后按提示输入验证码")
        }
        refresh()
    }

    override fun onPause() {
        ui.removeCallbacks(ticker)
        // 后台没必要继续呼吸，回前台时 refresh() 会重新开
        pillAnim?.cancel()
        pillAnim = null
        b.tvStatus.alpha = 1f
        super.onPause()
    }

    override fun onDestroy() {
        Alerts.removeListener(deviceListener)
        LoginIssues.removeListener(loginListener)
        io.shutdown()
        super.onDestroy()
    }

    // ---------------- 安装 ----------------

    private fun confirmInstall() {
        if (installing) return
        val msg = if (RuntimeManager.isInstalled(this))
            "运行环境已就绪。重新安装会删除旧的 JRE 并重新解压（约 1 分钟）。"
        else
            "将解压内置 OpenJDK 25（arm64）并写入 ZenithProxy.jar，约 200 MB，全程离线。"
        AlertDialog.Builder(this)
            .setTitle("安装运行环境")
            .setMessage(msg)
            .setPositiveButton("开始") { _, _ -> doInstall() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun doInstall() {
        if (installing) return
        installing = true
        b.btnInstall.isEnabled = false
        b.progressInstall.visibility = android.view.View.VISIBLE
        b.progressInstall.progress = 0

        io.execute {
            val r = Bootstrap.install(this) { pct, text ->
                runOnUiThread {
                    b.progressInstall.progress = pct
                    b.tvEnvDetail.text = "$pct%  $text"
                }
            }
            runOnUiThread {
                installing = false
                b.btnInstall.isEnabled = true
                b.progressInstall.visibility = android.view.View.GONE
                if (r.isSuccess) {
                    toast("运行环境已就绪")
                } else {
                    b.tvEnvDetail.text = "安装失败：${r.exceptionOrNull()?.message}"
                    AlertDialog.Builder(this)
                        .setTitle("安装失败")
                        .setMessage(r.exceptionOrNull()?.stackTraceToString())
                        .setPositiveButton("知道了", null)
                        .show()
                }
                refresh()
            }
        }
    }

    // ---------------- 启停 ----------------

    private fun toggleRun() {
        when (ProxyRunner.state) {
            ProxyRunner.State.RUNNING, ProxyRunner.State.STARTING -> {
                ProxyRunner.stop()
                ProxyService.stop(this)
            }
            ProxyRunner.State.STOPPING -> toast("正在停止…")
            ProxyRunner.State.STOPPED -> {
                if (Bootstrap.needsInstall(this)) {
                    confirmInstall()
                    return
                }
                // 离线登录必须有 ID，否则代理会卡在认证阶段（日志里只有一句 profile 204）
                if (Prefs.accountType == "offline" && Prefs.username.isBlank()) {
                    AlertDialog.Builder(this)
                        .setTitle("还差一个游戏 ID")
                        .setMessage(
                            "你选的是离线登录，需要填一个游戏 ID（进服显示的名字）。\n\n" +
                                "顺便提醒：纯正版服离线进不去；像 3c3u 这种正版/离线都收的服，" +
                                "要在「设置 → MC 账号」里把「离线兼容模式」开着。"
                        )
                        .setPositiveButton("去填") { _, _ -> openDrawerTo(SettingsActivity::class.java) }
                        .setNegativeButton("取消", null)
                        .show()
                    return
                }
                maybeAskBattery()
                ConfigRepo.apply(this)
                ProxyService.start(this)
            }
        }
        ui.postDelayed({ refresh() }, 300)
    }

    private fun maybeAskBattery() {
        if (Prefs.getBatteryAsked()) return
        Prefs.setBatteryAsked()
        runCatching {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                AlertDialog.Builder(this)
                    .setTitle("避免后台被杀")
                    .setMessage("把本应用加入电池优化白名单，代理才能长时间挂在后台。")
                    .setPositiveButton("去设置") { _, _ ->
                        runCatching {
                            startActivity(
                                Intent(
                                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        }
                    }
                    .setNegativeButton("不用", null)
                    .show()
            }
        }
    }

    // ---------------- 刷新 UI ----------------

    private fun refresh() {
        // 环境
        val jreOk = RuntimeManager.isInstalled(this)
        val jarOk = ConfigRepo.jarFile(this).let { it.exists() && it.length() > 1_000_000 }
        // 环境：主页只留一行，装好之后把大按钮收起来（长按这行可以重装）
        val envReady = jreOk && jarOk
        if (!installing) {
            b.tvEnvDetail.text = if (envReady) {
                "运行环境已就绪 · JAR ${ConfigRepo.jarFile(this).length() / 1048576} MB" +
                    " · 长按可重装"
            } else {
                "运行环境未安装（约 200 MB，全程离线）"
            }
        }
        b.btnInstall.visibility =
            if (envReady && !installing) android.view.View.GONE else android.view.View.VISIBLE
        b.btnInstall.text = if (envReady) "重新安装运行环境" else "一键安装运行环境"

        // 状态
        val (label, color) = when {
            installing -> "安装中" to R.color.warn
            ProxyRunner.state == ProxyRunner.State.RUNNING ->
                if (ProxyRunner.isAlive) "运行中" to R.color.ok else "收尾中" to R.color.warn
            ProxyRunner.state == ProxyRunner.State.STARTING -> "启动中" to R.color.warn
            ProxyRunner.state == ProxyRunner.State.STOPPING -> "停止中" to R.color.warn
            jreOk && jarOk -> "已就绪" to R.color.accent
            else -> "未安装" to R.color.warn
        }
        b.tvStatus.text = label
        b.tvStatus.setTextColor(ContextCompat.getColor(this, color))

        val running = ProxyRunner.state == ProxyRunner.State.RUNNING ||
            ProxyRunner.state == ProxyRunner.State.STARTING
        b.btnRun.text = if (running) "停止代理" else "启动代理"
        b.btnRun.backgroundTintList = android.content.res.ColorStateList.valueOf(
            ContextCompat.getColor(this, if (running) R.color.err else R.color.accent)
        )
        // 跑起来的时候让状态胶囊轻轻呼吸，扫一眼就知道还活着
        setPillBreathing(running || installing)

        // 地址：本机一个，网络上可能有多个（WiFi / USB 共享 / 组网）。
        // 以前把"类型 + IP + 现在走这个"塞进同一行，一长就折行、被裁，所以拆成主地址 + 一行小字说明。
        b.tvAddress.setTextIfChanged("localhost:${Prefs.bindPort}")
        val rows = NetInfo.connectable()
        lastAddresses = rows
        val active = NetInfo.activeIfaceName(this)
        // 优先：当前实际上网的那张卡 → USB 共享 → 第一个可用的
        val primary = rows.firstOrNull { active != null && it.name == active }
            ?: rows.firstOrNull { it.kind == "USB 共享" }
            ?: rows.firstOrNull()
        if (primary != null) {
            b.tvLanAddress.setTextIfChanged("${primary.ip}:${Prefs.bindPort}")
            b.tvLanKind.setTextIfChanged(buildString {
                append(primary.kind)
                if (primary.name.isNotEmpty()) append(" · ").append(primary.name)
                if (active != null && primary.name == active) append(" · 当前线路")
                if (rows.size > 1) append(" · 另有 ${rows.size - 1} 个，点复制选")
            })
            b.tvLanLabel.setTextIfChanged("电脑 / 平板连过来填这个：")
            b.btnCopyLan.alpha = 1f
        } else {
            b.tvLanAddress.setTextIfChanged("暂时没有局域网地址")
            b.tvLanKind.setTextIfChanged("开 USB 网络共享，或连上同一个 WiFi")
            b.tvLanLabel.setTextIfChanged("别的设备要连进来，得先有局域网：")
            b.btnCopyLan.alpha = 0.5f
        }
        b.tvRoute.setTextIfChanged(
            "→ ${Prefs.serverHost}:${Prefs.serverPort} · MC ${Prefs.targetVersion}"
        )
        b.tvFooter.setTextIfChanged(
            if (rows.any { it.kind == "USB 共享" }) {
                "手机自己玩填 localhost；电脑要连就先开 USB 网络共享，地址用上面那个。"
            } else {
                "同一 WiFi / 热点 / ZeroTier / Tailscale 的设备，都填上面那个地址。"
            }
        )
        b.btnRun.isEnabled = !installing

        // 性能
        val pst = PlayerState.read(this)
        val s = Stats.sample(this)
        val live = ProxyRunner.pid > 0 && ProxyRunner.isAlive

        // CPU 优先用插件报的：插件在代理 JVM 内部，量的是自己的 CPU 时间（clock_gettime），
        // 不依赖 App 从外面读 /proc/<pid>。Android 10+ 对跨进程 /proc 越来越严，
        // 外面读不到就一直是"受限"，这也是之前怎么修都显示不出来 0% 之外东西的原因。
        val pluginCpu =
            if (pst != null && PlayerState.fresh(pst) && pst.cpu >= 0) pst.cpu else -1.0
        val cpu = when {
            pluginCpu >= 0 -> pluginCpu
            s.cpuKnown -> s.cpuPercent
            else -> -1.0
        }

        if (live) {
            if (cpu >= 0) {
                b.tvCpu.text = "%.1f%%".format(cpu)
                b.sparkline.push(cpu.toFloat())
            } else {
                b.tvCpu.text = "受限"
                b.sparkline.push(0f)
            }
            val rssMb = if (s.procRssMb > 0) s.procRssMb else (pst?.rss ?: 0.0)
            b.tvRss.text = if (rssMb > 0.5) "%.0f M".format(rssMb) else "--"
            b.tvNet.text = "%.0f/%.0fK".format(s.rxKbPerSec, s.txKbPerSec)
            b.tvUptime.text = "运行 " + Stats.formatUptime(s.uptimeSec)
            b.tvBatt.text = "${if (s.batteryPercent >= 0) s.batteryPercent.toString() + "%" else "--"} / " +
                "%.0f°".format(s.batteryTempC)
            val th = if (s.threadCount > 0) s.threadCount else (pst?.threads ?: 0)
            b.tvThreads.text = if (th > 0) "$th 线程" else "-- 线程"
        } else {
            b.tvCpu.text = "--"
            b.tvRss.text = "--"
            b.tvNet.text = "--"
            b.tvUptime.text = "--"
            b.tvBatt.text = "${if (s.batteryPercent >= 0) s.batteryPercent.toString() + "%" else "--"} / " +
                "%.0f°".format(s.batteryTempC)
            b.tvThreads.text = "未运行"
            b.sparkline.reset()
        }
        if (cpu < 0 && live) {
            b.tvCpuNote.visibility = android.view.View.VISIBLE
            b.tvCpuNote.text = "CPU 读数提示：" +
                (s.cpuNote.ifEmpty { "还没拿到插件状态，等下一条" }) +
                "（内存、网络、温度不受影响）"
        } else {
            b.tvCpuNote.visibility = android.view.View.GONE
        }

        maybeQueryStatus()
        renderPlayerState(pst)
        // 队列每秒跟着插件刷新，不用等 30 秒的外部查询
        renderQueue(pst, lastStatus)
    }

    // ---------------- 角色状态 ----------------

    /** 状态胶囊的呼吸：只改自身 alpha，不碰布局，代价可以忽略 */
    private fun setPillBreathing(on: Boolean) {
        if (on) {
            if (pillAnim == null) {
                pillAnim = ValueAnimator.ofFloat(1f, 0.55f, 1f).apply {
                    duration = 1900
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener { b.tvStatus.alpha = it.animatedValue as Float }
                    start()
                }
            }
        } else if (pillAnim != null) {
            pillAnim?.cancel()
            pillAnim = null
            b.tvStatus.animate().alpha(1f).setDuration(200).start()
        }
    }

    /**
     * 血量 / 饱食度 / 坐标来自内置插件每秒写的 zn-state.json。
     * 读到状态的同时喂给 Events 做比对，掉血和死亡就是这么记下来的。
     */
    private fun renderPlayerState(read: PlayerState.State? = null) {
        val st = read ?: PlayerState.read(this)
        // 日记 / 通知都由 Watcher 统一处理（服务里也有一份循环，会按 ts 去重）
        Watcher.tick(this)

        val running = ProxyRunner.isAlive
        val fresh = PlayerState.fresh(st)

        if (!fresh || st == null) {
            b.tvPlayerState.text = if (running) "等待状态…" else "未连接"
            b.tvPlayerState.setTextColor(ContextCompat.getColor(this, R.color.text_dim))
            b.tvHealth.text = "-- / 20"
            b.tvFood.text = "-- / 20"
            b.tvCoords.text = "-- / -- / --"
            b.tvLevel.text = "--"
            b.pbHealth.progress = 0
            b.pbFood.progress = 0
            b.tvStateHint.text = when {
                running -> "代理在跑，但还没连上服务器（或内置状态插件没加载）"
                else -> "启动代理并进服后，这里每秒刷新"
            }
            prevHp = -1f
            prevFood = -1
            prevCoords = ""
            return
        }

        if (!st.online) {
            b.tvPlayerState.text = "代理在线 · 未进服"
            b.tvPlayerState.setTextColor(ContextCompat.getColor(this, R.color.warn))
            b.tvHealth.text = "-- / 20"
            b.tvFood.text = "-- / 20"
            b.tvCoords.text = "-- / -- / --"
            b.tvLevel.text = "--"
            b.pbHealth.progress = 0
            b.pbFood.progress = 0
            b.tvStateHint.text = "代理已启动，还没进到服务器里"
            prevHp = -1f
            prevFood = -1
            prevCoords = ""
            return
        }

        b.tvPlayerState.text = "已进服"
        b.tvPlayerState.setTextColor(ContextCompat.getColor(this, R.color.ok))

        val hp = st.health.coerceIn(0f, 20f)
        b.pbHealth.max = 20
        // 第二个参数 true = 让进度条自己补间，掉血是"滑下去"而不是瞬间缺一块
        b.pbHealth.setProgress(hp.toInt(), true)
        b.tvHealth.text = "%s / 20".format(fmtHalf(st.health))
        b.tvHealth.setTextColor(
            ContextCompat.getColor(
                this,
                when {
                    st.health <= 6f -> R.color.err
                    st.health <= 12f -> R.color.warn
                    else -> R.color.text
                }
            )
        )

        b.pbFood.max = 20
        b.pbFood.setProgress(st.food.coerceIn(0, 20), true)
        b.tvFood.text = "${st.food} / 20"

        b.tvCoords.text = st.coords
        b.tvLevel.text = "Lv ${st.level} · ${st.xp} xp"

        // 值真变了才跳一下
        if (prevHp >= 0f && abs(hp - prevHp) >= 0.5f) b.tvHealth.pulse()
        prevHp = hp
        if (prevFood >= 0 && st.food != prevFood) b.tvFood.pulse(1.07f, 230)
        prevFood = st.food
        if (prevCoords.isNotEmpty() && prevCoords != st.coords) b.tvCoords.pulse(1.03f, 260)
        prevCoords = st.coords
        val near = st.near.filter { it.dist <= Prefs.nearRadius }
        b.tvStateHint.text = when {
            !st.alive -> "角色已死亡，等待自动重生"
            near.isNotEmpty() -> "附近 ${near.size} 人：" +
                near.take(3).joinToString("、") { "${it.name} ${it.dist.toInt()}格" } +
                if (near.size > 3) " …" else ""
            else -> "每秒刷新 · 数据来自内置插件"
        }
    }

    private fun fmtHalf(v: Float): String {
        val r = Math.round(v * 2) / 2f
        return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
    }

    // ---------------- 系统栏 / 抽屉 ----------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /**
     * 状态栏透明后，内容会跑到时间和电量底下。
     * 给主滚动区补 top/bottom，给抽屉面板补 top/bottom（它自己本来有 28dp / 20dp 内边距）。
     */
    private fun setupInsets() {
        SystemBars.padForBars(b.drawer) { top, bottom ->
            b.scrollMain.updatePadding(top = top, bottom = bottom)
            b.drawerPanel.updatePadding(
                left = dp(16),
                right = dp(16),
                top = dp(28) + top,
                bottom = dp(20) + bottom
            )
        }
    }

    private val drawerItems by lazy {
        listOf(
            b.btnSettings, b.btnAutoLogin, b.btnConsole, b.btnNotify,
            b.btnPlugins, b.btnEvents, b.btnAppearance, b.btnShare, b.btnAbout
        )
    }

    /**
     * 抽屉的动效：
     *  - 三条杠跟着手指进度变成叉（不是硬换图标）
     *  - 菜单项从左侧一个个滑进来，越靠下越晚，形成一条"展开"的节奏
     * 全部由滑动进度驱动，所以往回拉的时候也会原路退回去。
     */
    private fun setupDrawer() {
        b.drawer.setScrimColor(ContextCompat.getColor(this, R.color.scrim))
        drawerItems.forEach { it.alpha = 0f }

        b.drawer.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
                b.btnMenu.setProgress(slideOffset)
                val dx = 18f * resources.displayMetrics.density
                drawerItems.forEachIndexed { i, v ->
                    val k = ((slideOffset - i * 0.05f) / 0.55f).coerceIn(0f, 1f)
                    val e = 1f - (1f - k) * (1f - k)
                    v.alpha = e
                    v.translationX = -dx * (1f - e)
                }
            }

            override fun onDrawerClosed(drawerView: View) {
                b.btnMenu.animateTo(false)
            }
        })
    }

    private fun openDrawerTo(cls: Class<*>) {
        b.drawer.closeDrawer(GravityCompat.START)
        startActivity(Intent(this, cls))
    }

    // ---------------- 复制地址 ----------------

    /**
     * 一台手机可能同时挂着 WiFi、USB 共享、ZeroTier 三条网，
     * 只给一个地址容易复制错，所以有多个时就让人挑。
     */
    private fun copyAddress() {
        val cm = getSystemService(android.content.ClipboardManager::class.java)

        fun copy(text: String, note: String) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("server address", text))
            toast("已复制 $text$note")
            // 复制完让局域网地址跳一下，点没点中一目了然
            b.tvLanAddress.pulse(1.06f, 280)
        }

        // 每次点都重新看一眼网卡：插拔 USB、切 WiFi 之后缓存可能是旧的
        val list = NetInfo.connectable()
        lastAddresses = list
        when {
            // 没有局域网地址时也要给个结果，以前这里是直接 toast 一句"没地址"，
            // 再叠加按钮被置灰，用户就以为按钮坏了
            list.isEmpty() -> copy(
                "localhost:${Prefs.bindPort}",
                "（只有这台手机能连：现在没连 WiFi / USB 共享）"
            )
            list.size == 1 -> copy("${list[0].ip}:${Prefs.bindPort}", "（${list[0].kind}）")
            else -> {
                val labels = list.map {
                    "${it.kind} · ${it.ip}:${Prefs.bindPort}（${it.name}）"
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("复制哪个地址？")
                    .setItems(labels) { _, which ->
                        copy("${list[which].ip}:${Prefs.bindPort}", "（${list[which].kind}）")
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }
    }

    // ---------------- 服务器状态（不用开游戏） ----------------

    /**
     * 每 30 秒问一次服务器：队列多长、在线多少人、延迟多少。
     * 走的是 Minecraft 的服务器列表协议 + 2b2t 的公开队列接口，跟代理进程完全独立，
     * 所以用户可以完全不启动代理、不打开游戏，先看队伍多长再决定要不要挂。
     */
    private fun maybeQueryStatus(force: Boolean = false) {
        if (queryingStatus) return
        val now = System.currentTimeMillis()
        if (!force && now - lastStatusAt < 30_000) return
        lastStatusAt = now
        queryingStatus = true

        val host = Prefs.serverHost
        val port = Prefs.serverPort
        if (!statusBound) {
            b.tvStatusHint.text = "正在问 $host:$port …"
        }

        io.execute {
            val st = ServerQuery.status(host, port)
            ui.post {
                queryingStatus = false
                if (isFinishing || isDestroyed) return@post
                bindStatus(st)
            }
        }
    }

    private fun bindStatus(st: ServerQuery.Status) {
        statusBound = true
        lastStatus = st

        // 这一行现在只负责"全服有多少人"这类外部信息；
        // "我排第几 / 进去了没有"由 renderQueue 用插件数据画，两边不抢同一个 TextView。
        renderQueue(PlayerState.read(this), st)

        b.btnRefreshStatus.animate().alpha(1f).setDuration(200).start()

        val p = st.ping
        b.tvServerLine.text = if (p != null) {
            buildString {
                append("在线 ")
                append(if (p.online >= 0) p.online.toString() else "--")
                append(" / ")
                append(if (p.max >= 0) p.max.toString() else "--")
                if (p.latencyMs >= 0) append(" · 延迟 ${p.latencyMs} ms")
                if (p.version.isNotEmpty()) append(" · ${p.version}")
            }
        } else {
            "在线 -- / -- · 服务器没响应"
        }

        val motd = st.note.ifEmpty { p?.motd.orEmpty() }
        b.tvServerMotd.text = motd
        b.tvServerMotd.visibility =
            if (motd.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE

        b.tvStatusHint.text = "${st.host}:${st.port} · 每 30 秒自动更新"
    }

    /**
     * 队列卡片只有四种状态，用一句话说清"我现在到哪了"：
     *
     *   未启动  → 代理没跑，只能看全服队伍多长
     *   连接中  → 代理在跑，但还没排上（刚启动 / 断线重连）
     *   第 N 位 → 正在队列里，显示自己的位置，不是全服人数
     *   已进入  → 进了服务器，显示已在线多久
     *
     * 数据来自插件 1.3.0 的 q 段（Proxy#isInQueue / getQueuePosition），
     * 插件缺失时退回日志里的 "Position in queue"，再不行就用外部查询的数字。
     */
    private fun renderQueue(st: PlayerState.State?, ext: ServerQuery.Status? = lastStatus) {
        val q = st?.queue?.takeIf { PlayerState.fresh(st) }
        val alive = ProxyRunner.isAlive

        val big: String
        val sub: String
        val color: Int

        when {
            q != null && q.inQueue -> {
                big = if (q.pos > 0) "第 ${q.pos} 位" else "排队中"
                sub = buildString {
                    // 单行省略会从后面切，所以把最该看的（还要等多久）放最前。
                    // 这段要和"刷新"挤在同一行，字数得克制：中文超过 18 字就会被切。
                    val eta = fmtDuration(q.waitSec)
                    if (eta.isNotEmpty()) {
                        append("预计 ").append(eta)
                        if (q.total > 0) append(" · 全服 ").append(q.total).append(" 人")
                    } else {
                        append(if (q.prio) "优先队列" else "普通队列")
                        if (q.total > 0) append(" · 全服 ").append(q.total).append(" 人")
                    }
                }
                color = R.color.accent
            }

            q != null && q.entered -> {
                big = "已进入"
                sub = buildString {
                    fmtDuration(q.onlineSec).takeIf { it.isNotEmpty() }?.let {
                        append("在线 ").append(it)
                    }
                    val online = ext?.ping?.online ?: -1
                    if (online >= 0) {
                        if (isNotEmpty()) append(" · ")
                        append("全服 ").append(online)
                    }
                    if (isEmpty()) append("已经在服务器里了")
                }
                color = R.color.ok
            }

            alive -> {
                // 代理在跑但还没排上：刚启动、正在登录、或者刚被踢下来重连
                val logged = myQueuePosition()
                if (logged != null && logged > 0) {
                    big = "第 $logged 位"
                    sub = buildString {
                        append("普通队列")
                        ext?.queueText?.let { if (it.isNotEmpty()) append(" · 全服 $it 人") }
                    }
                    color = R.color.accent
                } else {
                    big = "连接中"
                    sub = "正在连服务器，排队后显示位置"
                    color = R.color.warn
                }
            }

            else -> {
                big = "未启动"
                sub = buildString {
                    val t = ext?.queueText.orEmpty()
                    val online = ext?.ping?.online ?: -1
                    if (t.isNotEmpty()) append("全服排队 ").append(t).append(" 人")
                    if (online >= 0) {
                        if (isNotEmpty()) append(" · ")
                        append("在线 ").append(online)
                    }
                    if (isEmpty()) append("启动代理后这里显示你排第几")
                }
                color = R.color.text_dim
            }
        }

        b.tvQueueBig.text = big
        b.tvQueueBig.setTextColor(ContextCompat.getColor(this, color))
        b.tvQueueSub.text = sub

        // 位置变了就跳一下，"第 123 位 → 第 122 位"这种推进肉眼能看见
        if (prevQueue.isNotEmpty() && prevQueue != big) b.tvQueueBig.pulse(1.10f, 300)
        prevQueue = big
    }

    /** 秒 → "2 小时 10 分" / "8 分钟" / "不到 1 分钟"；不知道就返回空串 */
    private fun fmtDuration(sec: Long): String {
        if (sec < 0) return ""
        if (sec < 60) return "不到 1 分钟"
        val m = sec / 60
        if (m < 60) return "$m 分钟"
        val h = m / 60
        val mm = m % 60
        return if (mm > 0) "$h 小时 $mm 分" else "$h 小时"
    }

    /**
     * 兜底：老插件（1.2.0 及更早）不写 q 段时，从日志里抓 "Position in queue: N"。
     * 1.3.0 起正常不会走到这里，留着是为了插件没被加载时不至于完全没数。
     */
    private fun myQueuePosition(): Int? {
        if (!ProxyRunner.isAlive) return null
        val lines = LogBus.snapshot()
        for (i in lines.indices.reversed()) {
            val m = queueLogRe.find(lines[i]) ?: continue
            return m.groupValues[1].toIntOrNull()
        }
        return null
    }

    private val queueLogRe = Regex("""(?i)(?:position in queue|queue position)\s*:\s*(\d{1,5})""")

    private fun warnIfNotArm64() {
        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        if (abis.none { it == "arm64-v8a" }) {
            AlertDialog.Builder(this)
                .setTitle("CPU 架构不支持")
                .setMessage(
                    "内置运行环境是 ARM64 版本，这台设备的 ABI 是：${abis.joinToString()}。\n" +
                        "JRE 无法启动，请在 arm64 手机上使用。"
                )
                .setPositiveButton("知道了", null)
                .show()
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 9)
            }
        }
    }

    private fun toast(s: String) =
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()

    /**
     * 内容没变就别重设。
     *
     * 主页每秒多刷一次，每次都 setText 的话：
     *  1) 文本被重新排版，长按选中会被系统取消（这就是"复制框闪一下就没了"）；
     *  2) 无谓地触发 measure/layout，低端机会看出来在抖。
     */
    private fun android.widget.TextView.setTextIfChanged(value: CharSequence) {
        if (text?.toString() == value.toString()) return
        text = value
    }

    companion object {
        const val EXTRA_COPY_CODE = "extra_copy_code"

        /** 从启动页进来时带上，用来播一次入场动画 */
        const val EXTRA_INTRO = "extra_intro"
    }
}
