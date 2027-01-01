package com.zenithmobile.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenithmobile.app.AccountSwitch
import com.zenithmobile.app.Accounts
import com.zenithmobile.app.AutoLogin
import com.zenithmobile.app.Bootstrap
import com.zenithmobile.app.ConfigRepo
import com.zenithmobile.app.McVersions
import com.zenithmobile.app.NetInfo
import com.zenithmobile.app.Prefs
import com.zenithmobile.app.ProxyRunner
import com.zenithmobile.app.ProxyService
import com.zenithmobile.app.Scope
import com.zenithmobile.app.ui.MainViewModel
import com.zenithmobile.app.ui.UiDialog
import com.zenithmobile.app.ui.components.CardTitle
import com.zenithmobile.app.ui.components.Dim
import com.zenithmobile.app.ui.components.Field
import com.zenithmobile.app.ui.components.SwitchRow
import com.zenithmobile.app.ui.components.ZenithCard
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import com.zenithmobile.app.GuardActivity
import com.zenithmobile.app.ui.components.MenuRow
import com.zenithmobile.app.ui.components.PageTitle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star

/**
 * 设置页。★ save() 的 18 项 Prefs 写入 + AutoLogin.reset + ConfigRepo.apply 不能丢。
 */
@Composable
fun SettingsScreen(vm: MainViewModel, onOpenSub: (String) -> Unit) {
    // ★ 表单是按账号读的：切换查看的账号后必须整个重建。
    //   以前没重建，切到 B 之后表单里还是 A 的内容，一保存就把 A 的服务器、
    //   端口、登录指令全写进了 B。
    val rev = Accounts.rev
    val who = remember(rev) { Accounts.activeId }
    val scroll = rememberScrollState()      // 放在 key 外面，切账号不跳回顶部
    androidx.compose.runtime.key(who) { SettingsContent(vm, onOpenSub, scroll) }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SettingsContent(
    vm: MainViewModel,
    onOpenSub: (String) -> Unit,
    scroll: androidx.compose.foundation.ScrollState
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    // ---- 表单状态（从 Prefs 初始化）----
    var host by remember { mutableStateOf(Prefs.serverHost) }
    var port by remember { mutableStateOf(Prefs.serverPort.toString()) }
    var bindPort by remember { mutableStateOf(Prefs.bindPort.toString()) }
    var allowLan by remember { mutableStateOf(Prefs.allowLanClients) }
    var allowOffline by remember { mutableStateOf(Prefs.allowOfflineClients) }
    var versionIdx by remember { mutableStateOf(McVersions.indexOf(Prefs.targetVersion)) }
    var versionExpanded by remember { mutableStateOf(false) }
    var autoProto by remember { mutableStateOf(Prefs.autoProtocol) }
    var protoText by remember { mutableStateOf(Prefs.protocolVersion.toString()) }
    var disableOn2b2t by remember { mutableStateOf(Prefs.disableViaOn2b2t) }
    var accountIdx by remember {
        mutableStateOf(ACCOUNT_TYPES.indexOfFirst { it.first == Prefs.accountType }.coerceAtLeast(0))
    }
    var username by remember { mutableStateOf(Prefs.username) }
    var loginCmd by remember { mutableStateOf(Prefs.loginCommand) }
    var autoLoginOn by remember { mutableStateOf(Prefs.autoLoginEnabled) }
    var offlineCompat by remember { mutableStateOf(Prefs.offlineCompat) }
    var autoConnect by remember { mutableStateOf(Prefs.autoConnect) }
    var heap by remember { mutableStateOf(Prefs.maxHeapMb.toString()) }
    var keepAwake by remember { mutableStateOf(Prefs.keepAwake) }
    var channelIdx by remember { mutableStateOf(McVersions.CHANNELS.indexOf(Prefs.releaseChannel).coerceAtLeast(0)) }
    var restartDialog by remember { mutableStateOf(false) }
    var savedNote by remember { mutableStateOf("") }

    // ---- 未保存检测：把所有表单值拍成快照比对 ----
    fun snapshot(): String = listOf(
        host, port, bindPort, allowLan, allowOffline, versionIdx, autoProto, protoText,
        disableOn2b2t, accountIdx, username, loginCmd, autoLoginOn,
        offlineCompat, autoConnect, heap, keepAwake, channelIdx
    ).joinToString("\u0001")
    var savedSnap by remember { mutableStateOf(snapshot()) }
    val dirty by remember { derivedStateOf { snapshot() != savedSnap } }
    androidx.compose.runtime.LaunchedEffect(dirty) { vm.settingsDirty = dirty }

    // 在「进服自动登录」子页里改了开关：同步过来，别让这里的旧值在保存时盖回去
    androidx.compose.runtime.LaunchedEffect(vm.autoLoginRev) {
        if (vm.autoLoginRev > 0 && autoLoginOn != Prefs.autoLoginEnabled) {
            val wasClean = !dirty
            autoLoginOn = Prefs.autoLoginEnabled
            if (wasClean) savedSnap = snapshot()
        }
    }

    /** 切换查看的账号；有没保存的改动先问一句 */
    fun viewAccount(id: String) {
        if (!dirty) { AccountSwitch.switchTo(ctx, id); vm.refresh(); return }
        vm.dialog = com.zenithmobile.app.ui.UiDialog(
            title = "设置有未保存的改动",
            body = "切换账号后，这里会换成另一个账号的设置。要先保存吗？",
            positive = "保存并切换" to {
                if (vm.saveSettingsNow()) {
                    if (ProxyRunner.isAlive) vm.toast("已保存，重启那个账号后生效")
                    AccountSwitch.switchTo(ctx, id)
                    vm.refresh()
                }
            },
            neutral = "不保存" to { AccountSwitch.switchTo(ctx, id); vm.refresh() },
            negative = "取消" to null
        )
    }

    // 网络枚举是阻塞操作（要遍历系统所有网卡），绝对不能在组合阶段跑。
    //
    // ★ 原来这里是：
    //     val netRows by remember { mutableStateOf(NetInfo.connectable()) }
    //   remember 是在**组合时**执行的，也就是说切到「设置」Tab 的那一帧，
    //   主线程会同步枚举一遍网卡（读 /proc/net/、跟每个网卡握手），
    //   低端机上能卡住几百毫秒 —— 表现就是「点底部导航栏切到设置，界面一顿」。
    //
    //   改成：先进空列表，组合完事后再到后台线程去枚举，回来再填。
    //   首帧显示「正在检测…」，几十毫秒后自动补上，用户感知不到等待。
    var netRows by remember { mutableStateOf<List<NetInfo.Iface>>(emptyList()) }
    var activeIface by remember { mutableStateOf<String?>(null) }
    var netLoading by remember { mutableStateOf(true) }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        netLoading = true
        // ★ 放到 IO 线程：NetInfo.connectable() 会遍历系统所有网卡，是阻塞 I/O
        val rows = withContext(kotlinx.coroutines.Dispatchers.IO) {
            NetInfo.connectable()
        }
        val iface = withContext(kotlinx.coroutines.Dispatchers.IO) {
            NetInfo.activeIfaceName(ctx)
        }
        netRows = rows
        activeIface = iface
        netLoading = false
    }

    fun renderNetHint(): String {
        val p = bindPort.toIntOrNull() ?: Prefs.bindPort
        // ★ 用上面已经取回来的 netRows 自己拼，不要调 NetInfo.addressRows ——
        //   它内部会走 connectable() → all()，而 all() 的 2 秒缓存一过期
        //   就重新枚举网卡（阻塞 I/O），于是每 2 秒就把组合阶段堵一次。
        val rows = netRows.filter { it.kind != "移动数据" && !it.ip.startsWith("169.254.") }
        // 还在后台枚举时别急着下结论 —— 显示"检测中"，
        // 否则会先闪一句"只检测到移动数据"，然后又变回来，看着像抽风。
        if (netLoading) return "正在检测网卡…"
        return if (rows.isEmpty()) "手机自己玩：localhost:$p\n其它设备：只检测到移动数据，连不上"
        else "手机自己玩：localhost:$p\n其它设备按连接方式选一行：\n" +
            rows.map { i ->
                val mark = if (activeIface != null && i.name == activeIface) "   ← 现在走这个" else ""
                "  ${NetInfo.pad(i.kind)}${i.ip}:$p$mark"
            }.joinToString("\n")
    }

    fun save(): Boolean {
        // ---- 校验（文案照搬）----
        val p = port.toIntOrNull()
        val bp = bindPort.toIntOrNull()
        val proto = protoText.toIntOrNull()
        val hp = heap.toIntOrNull()
        val isOffline = ACCOUNT_TYPES[accountIdx].first.equals("offline", ignoreCase = true)
        when {
            host.isBlank() -> { vm.toast("服务器地址不能为空"); return false }
            p == null || p !in 1..65535 -> { vm.toast("服务器端口不合法"); return false }
            bp == null || bp !in 1..65535 -> { vm.toast("监听端口不合法"); return false }
            !autoProto && (proto == null || proto < 1) -> { vm.toast("protocolVersion 不合法"); return false }
            hp == null || hp !in 192..2048 -> { vm.toast("堆内存建议 192~2048 MB"); return false }
            isOffline && username.isBlank() -> { vm.toast("离线登录要填游戏 ID，否则连不上"); return false }
        }
        val version = McVersions.nameAt(versionIdx)
        // ---- ★ 18 项 Prefs 写入 ----
        Prefs.serverHost = host.trim()
        Prefs.serverPort = p
        Prefs.bindPort = bp
        Prefs.allowLanClients = allowLan
        Prefs.targetVersion = version
        Prefs.autoProtocol = autoProto
        Prefs.protocolVersion = proto ?: McVersions.protocolOf(version) ?: 769
        Prefs.disableViaOn2b2t = disableOn2b2t
        val newAccountType = ACCOUNT_TYPES[accountIdx].first
        val accountTypeChanged = newAccountType != Prefs.accountType
        Prefs.accountType = newAccountType
        // 账号类型换过 → 上一个模式留下的报错提示不该再冒出来
        // （正版模式积累的「拿不到档案」切到离线后会被静默，但状态还在内存里）
        if (accountTypeChanged) com.zenithmobile.app.LoginIssues.clear()
        Prefs.offlineCompat = offlineCompat
        Prefs.username = username.trim()
        Prefs.loginCommand = loginCmd.trim()
        val tplEmpty = loginCmd.isBlank()
        Prefs.autoLoginEnabled = autoLoginOn && !tplEmpty
        Prefs.maxHeapMb = hp
        Prefs.keepAwake = keepAwake
        Prefs.autoConnect = autoConnect
        Prefs.allowOfflineClients = allowOffline
        // ★ AutoLogin.reset（只重置当前账号，别的号正在服里，重置会让它们又发一遍）
        AutoLogin.reset(Accounts.activeId)

        var note = ""
        if (autoLoginOn && tplEmpty) note = "；登录指令是空的，已关掉自动登录"
        else if (autoLoginOn && loginCmd.contains("你的密码"))
            note = "；指令里还是「你的密码」，记得换成真实密码"
        savedNote = note

        val text = ConfigRepo.apply(ctx)
        savedSnap = snapshot()
        vm.settingsDirty = false
        if (ProxyRunner.isAlive) {
            restartDialog = true
        } else {
            vm.toast("已保存并写入 config.json$note")
        }
        return true
    }

    // 供 MainShell 在切 Tab 时调用：保存并返回是否成功
    androidx.compose.runtime.DisposableEffect(Unit) {
        vm.registerSettingsSave { save() }
        onDispose { vm.registerSettingsSave { false } }
    }


    fun applyVersion(idx: Int) {
        versionIdx = idx
        val v = McVersions.nameAt(idx)
        val proto = McVersions.protocolOf(v)
        if (McVersions.isNative(v)) {
            autoProto = true
            protoText = proto?.toString() ?: protoText
            vm.toast("$v 是原生版本，已切回自动识别")
        } else {
            autoProto = false
            protoText = proto?.toString() ?: protoText
            vm.toast(proto?.let { "已自动写入 protocolVersion=$it（$v）" } ?: "这个版本没有内置协议号，请手动填")
        }
        val want = McVersions.suggestChannel(v)
        if (want != McVersions.CHANNELS[channelIdx]) {
            channelIdx = McVersions.CHANNELS.indexOf(want).coerceAtLeast(0)
        }
    }

    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        PageTitle("设置", "改完点「保存并应用」，运行中会提示重启")

        Spacer(Modifier.height(16.dp))
        // ---- 多账号 ----
        ZenithCard {
            // 进程状态不在 Compose 的 State 里，每秒重取一次。
            // runningIds 必须真的读到 tick，否则 tick 变了也不会触发重组
            val rev = Accounts.rev
            var tick by remember { mutableStateOf(0) }
            val runningIds = remember(tick, rev) { ProxyRunner.runningIds().toSet() }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                while (true) {
                    kotlinx.coroutines.delay(1000)
                    tick++
                }
            }
            var showNew by remember { mutableStateOf(false) }
            var showDel by remember { mutableStateOf(false) }
            var newName by remember { mutableStateOf("") }

            CardTitle("账号（可同时运行）")
            Spacer(Modifier.height(6.dp))
            Dim(
                "每个账号一套独立配置和目录，端口自动错开，可同时挂着。\n" +
                    "插件（面板）默认只给主账号开：面板是固定端口的 HTTP 服务，多开会打架。"
            )
            Spacer(Modifier.height(10.dp))

            Accounts.list().forEach { a ->
                val running = a.id in runningIds
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            a.label + if (Accounts.activeId == a.id) "  · 查看中" else "",
                            fontSize = 14.sp,
                            fontWeight = if (Accounts.activeId == a.id)
                                androidx.compose.ui.text.font.FontWeight.SemiBold
                            else androidx.compose.ui.text.font.FontWeight.Normal
                        )
                        Text(
                            if (running) "运行中 · 端口 ${Scope.with(a.id) { Prefs.bindPort }}" else "已停止",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (Accounts.activeId != a.id) {
                        TextButton(onClick = { viewAccount(a.id) }) {
                            Text("查看", fontSize = 12.sp)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            if (running) ProxyService.stopOne(ctx, a.id)
                            else if (Bootstrap.needsInstall(ctx)) vm.toast("还没装运行环境，先去主页安装")
                            else ProxyService.startOne(ctx, a.id)
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Text(if (running) "停止" else "启动", fontSize = 12.sp)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (Bootstrap.needsInstall(ctx)) vm.toast("还没装运行环境，先去主页安装")
                        else { ProxyService.start(ctx); vm.toast("正在启动全部账号…") }
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) { Text("全部启动", fontSize = 12.sp) }
                OutlinedButton(
                    onClick = { ProxyService.stop(ctx); vm.toast("正在停止全部账号…") },
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) { Text("全部停止", fontSize = 12.sp) }
                OutlinedButton(
                    onClick = { newName = "账号 ${Accounts.list().size + 1}"; showNew = true },
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) { Text("＋ 新建", fontSize = 12.sp) }
            }
            if (!Accounts.isMain()) {
                TextButton(onClick = { showDel = true }) {
                    Text("删除「${Accounts.activeItem().label}」", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                }
            }

            if (showNew) {
                AlertDialog(
                    onDismissRequest = { showNew = false },
                    title = { Text("新建账号") },
                    text = {
                        Column {
                            Text("填个名字，端口会自动错开；服务器和账号在切过去之后各自设。", fontSize = 13.sp)
                            Spacer(Modifier.height(8.dp))
                            Field("名字", newName, { newName = it })
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val item = Accounts.create(ctx, newName.trim())
                            showNew = false
                            vm.refresh()
                            vm.toast("已创建「${item.label}」")
                        }) { Text("创建并切换") }
                    },
                    dismissButton = { TextButton(onClick = { showNew = false }) { Text("取消") } }
                )
            }

            if (showDel) {
                AlertDialog(
                    onDismissRequest = { showDel = false },
                    title = { Text("删除账号") },
                    text = { Text("「${Accounts.activeItem().label}」的配置和日志目录都会被删除，切回默认账号。不可恢复。", fontSize = 13.sp) },
                    confirmButton = {
                        TextButton(onClick = {
                            val id = Accounts.activeId
                            showDel = false
                            runCatching { ProxyRunner.engine(id).killNow() }
                            AccountSwitch.switchTo(ctx, Accounts.MAIN)
                            Thread({
                                runCatching { Thread.sleep(1200) }
                                runCatching {
                                    val d = java.io.File(java.io.File(ConfigRepo.root(ctx), "accounts"), id)
                                    d.deleteRecursively()
                                }
                                Accounts.remove(id)
                            }, "account-del").apply { isDaemon = true }.start()
                            vm.toast("已删除，回到默认账号")
                        }) { Text("删除") }
                    },
                    dismissButton = { TextButton(onClick = { showDel = false }) { Text("取消") } }
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        // ---- 目标服务器 ----
        ZenithCard {
            CardTitle("目标服务器")
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth()) {
                Field("地址", host, { host = it }, Modifier.weight(2f))
                Spacer(Modifier.width(8.dp))
                Field("端口", port, { port = it }, Modifier.weight(1f), number = true)
            }
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
            ) {
                listOf("2b2t.org" to "2b2t 主服（北美）", "2b2t.xin" to "2b2t.xin（国内）", "3c3u.org" to "3c3u（国内）").forEach { (h, label) ->
                    FilterChip(
                        selected = host == h,
                        onClick = { host = h; port = "25565" },
                        label = { Text(label, fontSize = 12.sp, maxLines = 1) }
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Dim("本机监听端口（在 MC 里连 localhost:这个端口）")
            Spacer(Modifier.height(6.dp))
            Field("监听端口", bindPort, { bindPort = it }, number = true)
            Spacer(Modifier.height(8.dp))
            SwitchRow("允许局域网 / 热点 / VPN 连进来", allowLan, { allowLan = it })
            Spacer(Modifier.height(8.dp))
            // ★ 原来是一整块 Monospace 文本，靠空格对齐、也没法单独复制某一行。
            //   现在拆成一行一个组件：对齐靠布局不靠空格，每行都能长按复制。
            NetHintPanel(
                bindPort = bindPort,
                loading = netLoading,
                rows = netRows,
                allowLan = allowLan,
                activeIface = activeIface
            )
            Spacer(Modifier.height(8.dp))
            Dim(
                if (allowLan) "现在代理监听 0.0.0.0：同 WiFi / 热点 / VPN 的其它设备能用上面地址连进来。公共 WiFi 下建议关掉。"
                else "默认只监听 127.0.0.1，只有这台手机自己能连。要让电脑 / 平板 / VPN 连进来，打开上面「允许局域网」开关（别在公共 WiFi 下开）。"
            )
            SwitchRow(
                "允许离线客户端连进来（关掉本机正版验证）", allowOffline,
                { allowOffline = it }
            )
            Dim("开了这个，才轮到「客户端 → 手机代理」这一段。关掉的话，代理会要求连进来的客户端走正版验证：离线登录的客户端会报 Failed to verify username，正版但令牌失效的会报「登录失败：无效会话」。同时也会打开代理的白名单（离线账号下白名单不会自动收录，空列表会把人挡在 no whitelist?）。手机上绝大多数人用的是离线/第三方启动器，所以默认就是开的。开了以后，能连到这个端口的人都能用你的身份进服，别把端口暴露给不可信的网络。")
        }

        Spacer(Modifier.height(12.dp))
        // ---- 版本兼容 ----
        ZenithCard {
            CardTitle("版本兼容 (ViaVersion)")
            Dim("客户端版本和服务器不一致时，由 ViaVersion 在中间翻译。")
            Spacer(Modifier.height(8.dp))
            Text("目标版本", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = { versionExpanded = !versionExpanded },
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = MaterialTheme.shapes.medium
            ) {
                Text(
                    McVersions.DISPLAY[versionIdx],
                    fontSize = 14.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                val arrowRotation by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = if (versionExpanded) 180f else 0f,
                    animationSpec = androidx.compose.animation.core.spring(
                        dampingRatio = 0.8f, stiffness = 340f
                    ),
                    label = "arrow"
                )
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (versionExpanded) "收起" else "展开",
                    modifier = Modifier.graphicsLayer(rotationZ = arrowRotation)
                )
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = versionExpanded,
                enter = androidx.compose.animation.expandVertically(
                    expandFrom = androidx.compose.ui.Alignment.Top,
                    animationSpec = androidx.compose.animation.core.spring(
                        dampingRatio = 0.82f, stiffness = 300f
                    )
                ) + androidx.compose.animation.fadeIn(
                    animationSpec = androidx.compose.animation.core.tween(180)
                ),
                exit = androidx.compose.animation.shrinkVertically(
                    shrinkTowards = androidx.compose.ui.Alignment.Top,
                    animationSpec = androidx.compose.animation.core.tween(160)
                ) + androidx.compose.animation.fadeOut(
                    animationSpec = androidx.compose.animation.core.tween(120)
                )
            ) {
                Column {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                MaterialTheme.shapes.medium
                            )
                            .padding(8.dp),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
                    ) {
                        McVersions.DISPLAY.forEachIndexed { i, label ->
                            FilterChip(
                                selected = versionIdx == i,
                                onClick = { applyVersion(i); versionExpanded = false },
                                label = { Text(label, fontSize = 12.sp, maxLines = 1) }
                            )
                        }
                    }
                }
            }
            SwitchRow("自动识别协议 (autoProtocolVersion)", autoProto, { autoProto = it })
            Field(
                "protocolVersion", protoText, { protoText = it },
                Modifier.padding(top = 4.dp), mono = true, number = true
            )
            Spacer(Modifier.height(8.dp))
            val preview = if (autoProto)
                "client.viaversion = { enabled:true, autoProtocolVersion:true }\n// ${McVersions.nameAt(versionIdx)} 原生，无需锁定协议"
            else "client.viaversion = {\n  \"enabled\": true,\n  \"disableOn2b2t\": $disableOn2b2t,\n  \"autoProtocolVersion\": false,\n  \"protocolVersion\": ${protoText.toIntOrNull() ?: "-"}\n}"
            Text(
                preview, fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), MaterialTheme.shapes.medium)
                    .padding(10.dp)
            )
            SwitchRow("在 2b2t 上禁用 ViaVersion (disableOn2b2t)", disableOn2b2t, { disableOn2b2t = it })
        }

        Spacer(Modifier.height(12.dp))
        // ---- MC 账号 ----
        ZenithCard {
            CardTitle("MC 账号")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                ACCOUNT_TYPES.forEachIndexed { i, (_, label) ->
                    FilterChip(
                        selected = accountIdx == i,
                        onClick = {
                            accountIdx = i
                            // 切到离线账号而指令还是空的：先垫一句现成的，省得用户不知道要填什么
                            if (ACCOUNT_TYPES[i].first.equals("offline", true) && loginCmd.isEmpty())
                                loginCmd = "/login 你的密码"
                        },
                        label = { Text(label, fontSize = 12.sp, maxLines = 1) }
                    )
                }
            }
            Dim("纯正版服（2b2t 等）离线进不去；3c3u 这类混合验证服，开「离线兼容模式」打开就能进。", Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(6.dp))
            Field("游戏 ID（正版可留空，登录时自动填）", username, { username = it })
            Spacer(Modifier.height(6.dp))
            Field("登录指令（密码直接写进去，一行一条）", loginCmd, { loginCmd = it }, mono = true, singleLine = false, minLines = 2)
            Spacer(Modifier.height(6.dp))
            // 6 个快捷指令：固定 3 列网格铺满，避免换行后一行留空
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                listOf(
                    "/login" to "/login 你的密码",
                    "/l" to "/l 你的密码",
                    "/register" to "/register 你的密码 你的密码",
                    "先注册再登录" to "/login 你的密码\n/register 你的密码 你的密码",
                    "其他 / 自定义" to "",
                    "不要自动登录" to ""
                ).chunked(3).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
                    ) {
                        row.forEach { (label, cmd) ->
                            OutlinedButton(
                                onClick = {
                                    if (label == "其他 / 自定义") {
                                        loginCmd = ""
                                        vm.toast("直接写整句，比如 /login abc123")
                                    } else if (label == "不要自动登录") {
                                        loginCmd = ""
                                        autoLoginOn = false
                                    } else loginCmd = cmd
                                },
                                modifier = Modifier.weight(1f).height(38.dp),
                                shape = MaterialTheme.shapes.medium,
                                contentPadding = PaddingValues(horizontal = 2.dp)
                            ) {
                                Text(
                                    label, fontSize = 11.sp, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                            }
                        }
                        // 最后一行不足 3 个时补空位，保持列宽一致
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Dim("把「你的密码」换成真实密码。一行一条，按顺序发；开头是 / 就按指令发，否则当聊天发。日志里 /login 后面的内容会显示成 ****。", Modifier.padding(top = 4.dp))
            SwitchRow("进服后自动发送（真正站进服务器之后才发，排队时不发）", autoLoginOn, { autoLoginOn = it })
            if (ACCOUNT_TYPES[accountIdx].first.equals("offline", true)) {
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                SwitchRow("离线兼容模式（3c3u 这类混合验证服）", offlineCompat, { offlineCompat = it })
                Dim("有的服务器同时开了正版验证和离线登录。打开这个，代理会用「离线兼容」的方式握手：正版账号照样能进，离线账号也不会被踢。只对「offline」账号类型生效。")
            }
            SwitchRow("启动后自动连接服务器 (autoConnect)", autoConnect, { autoConnect = it })
        }

        if (android.os.Build.VERSION.SDK_INT >= 31) {
            Spacer(Modifier.height(12.dp))
            ZenithCard {
                CardTitle("Android 12+ 后台子进程限制")
                Spacer(Modifier.height(6.dp))
                Dim("系统会悄悄杀掉 App 派生的子进程（代理的 java 就是其中之一），这是「保活开了还是掉」最常见的原因。\n连一次电脑，执行下面两条 ADB 命令即可关掉（重启后仍有效，系统大版本更新后可能要重做）：")
                Spacer(Modifier.height(8.dp))
                Text(
                    "adb shell device_config put activity_manager max_phantom_processes 2147483647\n" +
                        "adb shell settings put global settings_enable_monitor_phantom_procs false",
                    fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                    runCatching {
                        cm.setPrimaryClip(
                            android.content.ClipData.newPlainText(
                                "adb",
                                "adb shell device_config put activity_manager max_phantom_processes 2147483647\n" +
                                    "adb shell settings put global settings_enable_monitor_phantom_procs false"
                            )
                        )
                    }
                    vm.toast("已复制两条 ADB 命令")
                }) { Text("复制 ADB 命令", fontSize = 12.sp) }
            }
        }

        Spacer(Modifier.height(12.dp))
        // ---- 性能 / 构建通道 ----
        ZenithCard {
            CardTitle("性能 / 构建通道")
            Spacer(Modifier.height(6.dp))
            Field("JVM 最大堆 (MB，建议 384~768)", heap, { heap = it }, number = true)
            SwitchRow("运行时持有唤醒锁", keepAwake, { keepAwake = it })
            Spacer(Modifier.height(6.dp))
            // ★ 只保留中文版。原来这里可以从 GitHub 下官方英文 jar，
            //   现在统一走 Gitee 上的中文分片，不再提供英文版下载入口。
            OutlinedButton(onClick = {
                vm.toast("正在重新下载中文版…")
                Thread {
                    val ok = Bootstrap.restoreBundledJar(ctx)
                    (ctx as? android.app.Activity)?.runOnUiThread {
                        if (ok) {
                            Prefs.releaseChannel = "java.1.21.4"
                            Prefs.channelVersion = "3.8.2+java.1.21.4+zh"
                            ConfigRepo.writeLaunchConfig(ctx)
                            vm.toast("中文版 jar 已就绪")
                        } else vm.toast("下载失败，检查网络")
                    }
                }.start()
            }, modifier = Modifier.fillMaxWidth().height(46.dp)) {
                Text("重新下载中文版 jar", fontSize = 13.sp)
            }
        }

        // ---- 更多 ----
        Spacer(Modifier.height(22.dp))
        Text("更多", fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        ZenithCard {
            // 保活页是原生 XML 页面（带四步授权引导和实时状态），直接起 Activity
            MenuRow(Icons.Filled.Favorite, "后台保活", "防止锁屏后被系统杀掉") {
                ctx.startActivity(android.content.Intent(ctx, GuardActivity::class.java))
            }
            MenuRow(Icons.Filled.Lock, "进服自动登录", "进服后按顺序发 /login 等指令") { onOpenSub("autologin") }
            MenuRow(Icons.Filled.Notifications, "推送通知", "验证码、上下线、排队推到手机外面") { onOpenSub("notify") }
            MenuRow(Icons.Filled.DateRange, "角色日记", "掉血、死亡、有人靠近的记录和提醒") { onOpenSub("events") }
            MenuRow(Icons.Filled.Star, "外观与隐私", "浅色 / 深色、隐藏坐标、减少动效") { onOpenSub("appearance") }
            MenuRow(Icons.Filled.Share, "内网穿透", "让外网的朋友也能连进来") { onOpenSub("public") }
            MenuRow(Icons.Filled.Info, "关于", "使用说明、常见问题、QQ 群") { onOpenSub("about") }
        }

        Spacer(Modifier.height(16.dp))
        if (!dirty) Button(onClick = { save() }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = MaterialTheme.shapes.large) {
            Text("保存并应用", fontSize = 15.sp)
        }
        // 有改动时底部会浮出保存条，多留一截免得挡住内容
        Spacer(Modifier.height(if (dirty) 96.dp else 28.dp))
    }

    // 页面很长，保存按钮在最底下。一有改动就在屏幕底部浮出来，不用再翻到底
    androidx.compose.animation.AnimatedVisibility(
        visible = dirty,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = androidx.compose.animation.slideInVertically { it } + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut()
    ) {
        androidx.compose.material3.Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 6.dp,
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.fillMaxWidth().padding(12.dp)
        ) {
            Row(
                Modifier.padding(start = 20.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("有未保存的改动", fontSize = 13.sp, modifier = Modifier.weight(1f))
                Button(onClick = { save() }) { Text("保存并应用", fontSize = 14.sp) }
            }
        }
    }
    }

    // 运行中保存 → 询问重启
    if (restartDialog) {
        AlertDialog(
            onDismissRequest = { restartDialog = false },
            title = { Text("已保存") },
            text = { Text("配置写好了，需要重启代理才生效。现在重启吗？$savedNote", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    restartDialog = false
                    ProxyService.restart(ctx)
                }) { Text("重启") }
            },
            dismissButton = { TextButton(onClick = { restartDialog = false }) { Text("稍后") } }
        )
    }
}

private val ACCOUNT_TYPES = listOf(
    "device_code" to "微软正版 · 设备码登录",
    "msa" to "微软正版 · 邮箱密码",
    "offline" to "离线 / 盗版服账号"
)


// ====================================================================
// 「服务器 / 版本」里的连接地址面板
// ====================================================================

/**
 * 连接地址面板。
 *
 * ★ 相比原来那整块 Monospace 文本的两处改动：
 *   1. 不再靠 `pad()` 补空格对齐（WiFi 后面跟着一长串空白），
 *      改成固定宽度的左列 + Row 布局，视觉整齐且没有空档；
 *   2. 每一行都能**长按复制**自己那条地址 —— 以前只有主页那个
 *      「复制地址」按钮能复制，而它复制的是局域网地址，
 *      想复制「手机自己玩」的 localhost 没地方点。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NetHintPanel(
    bindPort: String,
    loading: Boolean,
    rows: List<NetInfo.Iface>,
    allowLan: Boolean,
    activeIface: String?
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val p = bindPort.toIntOrNull() ?: Prefs.bindPort
    val cs = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val usable = rows.filter { it.kind != "移动数据" && !it.ip.startsWith("169.254.") }

    fun copyAddr(addr: String) {
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("zenith", addr))
        android.widget.Toast.makeText(ctx, "已复制 $addr", android.widget.Toast.LENGTH_SHORT).show()
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(cs.surfaceVariant.copy(alpha = 0.4f), shape)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        if (loading) {
            Text(
                "正在检测网卡…",
                fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                color = cs.onSurfaceVariant
            )
            return@Column
        }

        // ---- 行 1：手机自己玩（长按复制 localhost:端口）----
        AddrLine(
            label = "手机自己玩",
            value = "localhost:$p",
            active = false,
            shape = shape,
            onLongPress = { copyAddr("localhost:$p") }
        )

        // 没开局域网时代理只听 127.0.0.1，列出别的地址只会误导
        if (!allowLan) return@Column

        Spacer(Modifier.height(4.dp))

        if (usable.isEmpty()) {
            AddrLine(
                label = "其它设备",
                value = "只检测到移动数据，连不上",
                active = false,
                shape = shape,
                onLongPress = null
            )
        } else {
            Text(
                "其它设备按连接方式选一行：",
                fontSize = 11.sp,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 2.dp)
            )
            usable.forEach { i ->
                AddrLine(
                    label = i.kind,
                    value = "${i.ip}:$p",
                    active = activeIface != null && i.name == activeIface,
                    shape = shape,
                    onLongPress = { copyAddr("${i.ip}:$p") }
                )
            }
        }
    }
}

/** 一行「类型 + 地址」，长按复制 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AddrLine(
    label: String,
    value: String,
    active: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
    onLongPress: (() -> Unit)?
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .then(
                if (onLongPress != null) {
                    Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress)
                } else Modifier
            )
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // ★ 不给固定宽度：固定 64dp 时「WiFi」这种短标签右边会空一大块。
        //   这里让标签自己贴合内容，只和地址之间留 8dp。
        Text(
            label,
            fontSize = 11.sp,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp)
        )
        Text(
            value,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = cs.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (active) {
            Text("← 现在走这个", fontSize = 10.sp, color = cs.primary)
        }
    }
}
