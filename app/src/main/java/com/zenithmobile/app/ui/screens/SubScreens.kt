package com.zenithmobile.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenithmobile.app.ConfigRepo
import com.zenithmobile.app.Events
import com.zenithmobile.app.AutoLogin
import com.zenithmobile.app.LocalNotify
import com.zenithmobile.app.Notify
import com.zenithmobile.app.NetInfo
import com.zenithmobile.app.Prefs
import com.zenithmobile.app.Watcher
import com.zenithmobile.app.ui.MainViewModel
import com.zenithmobile.app.ui.components.BulletRow
import com.zenithmobile.app.ui.components.CardTitle
import com.zenithmobile.app.ui.components.Dim
import com.zenithmobile.app.ui.components.SectionHeader
import com.zenithmobile.app.ui.components.Field
import com.zenithmobile.app.ui.components.SubPageScaffold
import com.zenithmobile.app.ui.components.SwitchRow
import com.zenithmobile.app.ui.components.ZenithCard

// ====================================================================
// 进服自动登录
// ====================================================================

@Composable
fun AutoLoginScreen(vm: MainViewModel, onBack: () -> Unit = {}) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var enabled by remember { mutableStateOf(Prefs.autoLoginEnabled) }
    var delaySec by remember { mutableStateOf(Prefs.autoLoginDelaySec.toString()) }
    var extra by remember { mutableStateOf(Prefs.extraCmds) }

    // ★ onPause 自动保存三项
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            delaySec.toIntOrNull()?.let { Prefs.autoLoginDelaySec = it }
            Prefs.extraCmds = extra
            Prefs.autoLoginEnabled = enabled
        }
    }

    val tpl = Prefs.loginCmdTemplate.trim()
    val pwd = Prefs.serverPassword
    val pwdState = when {
        pwd.isNotEmpty() -> "密码：已填（${pwd.length} 位，日志里显示为 ****）"
        tpl.contains("{password}") -> "密码：未填 —— 含 {password} 的那条会被跳过，去账号页补上"
        else -> "密码：未填（指令里没用到 {password}，不影响）"
    }

    SubPageScaffold(title = "进服自动登录", onBack = onBack) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .then(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            ZenithCard {
                SwitchRow("进服后自动登录（用账号页填的密码）", enabled, { enabled = it })
                Dim("进服后先把「/login 密码」这类指令发给服务器，排队时不发，站进服务器之后才发。", Modifier.padding(top = 6.dp))
            }
            Spacer(Modifier.height(8.dp))
            ZenithCard {
                CardTitle("进服后先发这条")
                Spacer(Modifier.height(6.dp))
                Text(
                    tpl.ifEmpty { "（空：不会自动发登录指令）" },
                    fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), MaterialTheme.shapes.medium)
                        .padding(10.dp)
                )
                Dim(pwdState, Modifier.padding(top = 4.dp))
                TextButton(onClick = { vm.setNavigateSettings { }; vm.toast("去设置页改指令 / 填密码") }) {
                    Text("去账号页改指令 / 填密码", fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            ZenithCard {
                CardTitle("等几秒再发")
                Spacer(Modifier.height(6.dp))
                Field("秒（建议 3~10，给服务器加载地形的时间）", delaySec, { delaySec = it }, number = true)
            }
            Spacer(Modifier.height(8.dp))
            ZenithCard {
                CardTitle("之后再发（可选，一条一行）")
                Spacer(Modifier.height(6.dp))
                Field("/home\n/spawn 之类", extra, { extra = it }, mono = true, singleLine = false, minLines = 3)
                Dim("登录之后再往游戏里发的指令，一行一条。可以是 /home、/spawn、/tpa 某人 之类。", Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.height(8.dp))
            Dim("真正的发送时机由 Watcher 每秒采样判断「进去了没有」决定，所以锁屏 / 后台也照常生效。登录指令本身和密码在「设置 → MC 账号」里配。离开这个页面时自动保存。")
            Spacer(Modifier.height(20.dp))
        }
    }
}

// ====================================================================
// 通知
// ====================================================================

@Composable
fun NotifyScreen(vm: MainViewModel, onBack: () -> Unit = {}) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var enabled by remember { mutableStateOf(Prefs.notifyEnabled) }
    var kindIdx by remember { mutableStateOf(Notify.CHANNELS.indexOfFirst { it.key == Prefs.notifyKind }.coerceAtLeast(0)) }
    var url by remember { mutableStateOf(Prefs.notifyUrl) }
    var target by remember { mutableStateOf(Prefs.notifyTarget) }
    var token by remember { mutableStateOf(Prefs.notifyToken) }
    var evLogin by remember { mutableStateOf(Prefs.notifyLoginCode) }
    var evConnect by remember { mutableStateOf(Prefs.notifyConnect) }
    var evDisconnect by remember { mutableStateOf(Prefs.notifyDisconnect) }
    var evQueue by remember { mutableStateOf(Prefs.notifyQueue) }
    var lastDefaultUrl by remember { mutableStateOf(Notify.CHANNELS[kindIdx].urlDefault) }
    var msg by remember { mutableStateOf("") }
    var localOneBotText by remember { mutableStateOf("还没检查。点下面的按钮看看这台手机上有没有跑着 QQ 协议端。") }

    val ch = Notify.CHANNELS[kindIdx]

    SubPageScaffold(title = "通知", onBack = onBack) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .then(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Dim("登录验证码 / 上下线 / 排队 → 推到手机外面")
            Spacer(Modifier.height(16.dp))
            ZenithCard {
                SwitchRow("开启外部推送", enabled, { enabled = it })
                Dim("先挑一个渠道，下面只会出现它需要的格子。", Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(10.dp))
                // 渠道选择
                androidx.compose.foundation.layout.FlowRow {
                    Notify.CHANNELS.forEachIndexed { i, c ->
                        androidx.compose.material3.FilterChip(
                            selected = kindIdx == i,
                            onClick = {
                                kindIdx = i
                                val nc = Notify.CHANNELS[i]
                                if (url.isEmpty() || url == lastDefaultUrl) url = nc.urlDefault
                                if (!nc.needTarget) target = ""
                                if (!nc.needToken) token = ""
                                lastDefaultUrl = nc.urlDefault
                            },
                            label = { Text(c.label, fontSize = 12.sp) },
                            modifier = Modifier.padding(end = 6.dp, bottom = 6.dp)
                        )
                    }
                }
                Dim(ch.guide, Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(6.dp))
                Field(ch.urlTitle, url, { url = it })
                Dim(ch.urlHint, Modifier.padding(top = 2.dp))
                if (ch.needTarget) {
                    Spacer(Modifier.height(6.dp))
                    Field(ch.targetTitle, target, { target = it })
                    Dim(ch.targetHint, Modifier.padding(top = 2.dp))
                }
                if (ch.needToken) {
                    Spacer(Modifier.height(6.dp))
                    Field(ch.tokenTitle, token, { token = it })
                    Dim(ch.tokenHint, Modifier.padding(top = 2.dp))
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { testNotify(vm, ch.key, url, token, target) }, modifier = Modifier.weight(1f).height(44.dp)) { Text("发一条测试", fontSize = 13.sp) }
                    if (ch.key.startsWith("onebot")) {
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { scanLan(vm) { url = it } }, modifier = Modifier.weight(1f).height(44.dp)) { Text("自动搜索", fontSize = 13.sp) }
                    }
                }
                ch.helpUrl?.let { u ->
                    TextButton(onClick = { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u))) }) {
                        Text("这一步怎么弄？（打开帮助页）", fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Dim("要推的事件：")
                SwitchRow("登录验证码", evLogin, { evLogin = it })
                SwitchRow("连上服务器", evConnect, { evConnect = it })
                SwitchRow("断开 / 掉线", evDisconnect, { evDisconnect = it })
                SwitchRow("排队进度", evQueue, { evQueue = it })
            }

            Spacer(Modifier.height(12.dp))
            ZenithCard {
                CardTitle("QQ 机器人 · 本机")
                Dim("1. 在 Termux 里装 NapCat（点下面「怎么安装」有命令）\n2. 用 QQ 扫码登录\n3. 回这里点「检查本机」\n4. 填上要收消息的 QQ 号", Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(6.dp))
                Text(localOneBotText, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = {
                        localOneBotText = "正在检查 127.0.0.1:3000 / 3001 / 5700 …"
                        Thread {
                            val hits = NetInfo.localOneBot()
                            val text = if (hits.isEmpty())
                                "本机没找到 QQ 协议端。先在 Termux 里装好 NapCat 并用 QQ 扫码登录，再回来检查。"
                            else {
                                val info = NetInfo.oneBotInfo(hits[0], token)
                                val t = "找到 ${hits[0]}\n" +
                                    (if (info != null) "已登录 QQ：$info" else "服务在，但还没登录 —— 先去 Termux 里扫二维码") +
                                    "\n地址已自动填好，填上要收消息的 QQ 号，点「发一条测试」。"
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    url = hits[0]
                                    if (!Notify.CHANNELS[kindIdx].key.startsWith("onebot"))
                                        kindIdx = Notify.CHANNELS.indexOfFirst { it.key == "onebot_private" }
                                }
                                t
                            }
                            android.os.Handler(android.os.Looper.getMainLooper()).post { localOneBotText = text }
                        }.start()
                    }, modifier = Modifier.weight(1f).height(44.dp)) { Text("检查本机", fontSize = 13.sp) }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = {
                        vm.dialog = com.zenithmobile.app.ui.UiDialog(
                            title = "在同一台手机上装 QQ 协议端",
                            body = "1. 装 Termux（F-Droid 有）\n2. 打开 Termux，粘贴下面这条命令回车：\n\n$NAPCAT_CMD\n\n3. 装完用 QQ 扫码，然后回 ZenithMobile 点「检查本机」",
                            positive = "直接在本机装" to {
                                runCatching {
                                    val i = android.content.Intent().apply {
                                        setClassName("com.termux", "com.termux.app.RunCommandService")
                                        action = "com.termux.RUN_COMMAND"
                                        putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                                        putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", "$NAPCAT_CMD; echo; echo '装完用 QQ 扫码，然后回 ZenithMobile 点「检查本机」'"))
                                        putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                                        putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                                    }
                                    ctx.startService(i)
                                    vm.toast("已交给 Termux，看它的窗口")
                                }.onFailure {
                                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    cm.setPrimaryClip(android.content.ClipData.newPlainText("napcat", NAPCAT_CMD))
                                    vm.toast("命令已复制，到 Termux 里长按粘贴")
                                }
                            },
                            neutral = "只复制命令" to {
                                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("napcat", NAPCAT_CMD))
                                vm.toast("命令已复制，去 Termux 粘贴")
                            },
                            negative = "关闭" to null
                        )
                    }, modifier = Modifier.weight(1f).height(44.dp)) { Text("怎么安装", fontSize = 13.sp) }
                }
            }

            Spacer(Modifier.height(16.dp))
            Button(onClick = {
                // ★ save：校验 + 9 项 Prefs + ConfigRepo.apply
                if (enabled) {
                    if (url.isEmpty() && ch.urlDefault.isEmpty()) { vm.toast("还差${ch.urlTitle}"); return@Button }
                    if (ch.needTarget && target.isEmpty()) { vm.toast("还差${ch.targetTitle}"); return@Button }
                    if (ch.key in setOf("pushplus", "telegram", "bark") && token.isEmpty()) { vm.toast("还差${ch.tokenTitle}"); return@Button }
                }
                Prefs.notifyEnabled = enabled
                Prefs.notifyLoginCode = evLogin
                Prefs.notifyConnect = evConnect
                Prefs.notifyDisconnect = evDisconnect
                Prefs.notifyQueue = evQueue
                Prefs.notifyKind = ch.key
                Prefs.notifyUrl = url
                Prefs.notifyTarget = if (ch.needTarget) target else ""
                Prefs.notifyToken = if (ch.needToken) token else ""
                ConfigRepo.apply(ctx)
                msg = "已保存：${ch.label}"
                vm.toast("已保存")
            }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("保存并应用", fontSize = 15.sp) }
            if (msg.isNotEmpty()) Dim(msg, Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(28.dp))
        }
    }
}

private const val NAPCAT_CMD =
    "curl -o napcat.sh https://nclatest.znin.net/NapNeko/NapCat-Installer/main/script/install.termux.sh && bash napcat.sh"

private fun testNotify(vm: MainViewModel, key: String, url: String, token: String, target: String) {
    if (url.isEmpty()) { vm.toast("先填地址"); return }
    vm.toast("发送中…")
    Thread {
        val r = Notify.test(key, url, token, target)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            vm.dialog = com.zenithmobile.app.ui.UiDialog(title = "测试结果", body = r, positive = "知道了" to null)
        }
    }.start()
}

private fun scanLan(vm: MainViewModel, onFound: (String) -> Unit) {
    vm.toast("扫描 ${NetInfo.describe()} …")
    Thread {
        val hits = NetInfo.scanOneBot { }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            when (hits.size) {
                0 -> vm.dialog = com.zenithmobile.app.ui.UiDialog(
                    title = "没搜到 QQ 机器人",
                    body = "1. 确认协议端和手机在同一 WiFi\n2. 确认协议端的 HTTP 服务已开\n3. 检查防火墙\n4. 手动填地址也行",
                    positive = "知道了" to null
                )
                1 -> { onFound(hits[0]); vm.toast("已填入 ${hits[0]}") }
                else -> vm.dialog = com.zenithmobile.app.ui.UiDialog(
                    title = "搜到 ${hits.size} 个，选一个",
                    body = "",
                    items = hits,
                    onItem = { onFound(hits[it]) },
                    positive = "取消" to null
                )
            }
        }
    }.start()
}

// ====================================================================
// 角色日记
// ====================================================================

@Composable
fun EventsScreen(vm: MainViewModel, onBack: () -> Unit = {}) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var alertDamage by remember { mutableStateOf(Prefs.alertDamage) }
    var alertNear by remember { mutableStateOf(Prefs.alertNear) }
    var list by remember { mutableStateOf(Events.all(ctx)) }
    var reloadKey by remember { mutableStateOf(0) }

    androidx.compose.runtime.LaunchedEffect(reloadKey) {
        alertDamage = Prefs.alertDamage
        alertNear = Prefs.alertNear
        list = Events.all(ctx)
    }

    SubPageScaffold(
        title = "角色日记",
        onBack = onBack,
        actions = {
            TextButton(onClick = {
                vm.dialog = com.zenithmobile.app.ui.UiDialog(
                    title = "清空日记？", body = "只清掉这份记录，不影响代理运行。",
                    positive = "清空" to { Events.clear(ctx); reloadKey++ },
                    negative = "取消" to null
                )
            }) { Text("清空", fontSize = 12.sp) }
        }
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .then(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            val summary = if (list.isEmpty()) "还没有记录。代理跑起来、进服之后就会自动记。"
            else "共 ${list.size} 条 · 死亡 ${list.count { it.kind == Events.Kind.DEATH }} 次 · 最新在 ${list.first().time}"
            Dim(summary)
            Spacer(Modifier.height(12.dp))
            ZenithCard {
                Text("本地通知", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                SwitchRow("受伤 / 死亡提醒", alertDamage, {
                    alertDamage = it; Prefs.alertDamage = it
                    if (it) LocalNotify.ensureChannel(ctx)
                })
                SwitchRow("有玩家靠近提醒", alertNear, {
                    alertNear = it; Prefs.alertNear = it
                    if (it) LocalNotify.ensureChannel(ctx)
                })
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = {
                        val values = listOf(16, 24, 32, 48, 64, 96, 128)
                        vm.dialog = com.zenithmobile.app.ui.UiDialog(
                            title = "多远算「靠近」", body = "",
                            items = values.map { "$it 格" },
                            onItem = { Prefs.nearRadius = values[it]; reloadKey++ },
                            positive = "取消" to null
                        )
                    }, modifier = Modifier.weight(1f).height(38.dp)) { Text("半径 ${Prefs.nearRadius} 格", fontSize = 12.sp) }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = {
                        vm.dialog = com.zenithmobile.app.ui.UiDialog(
                            title = "靠近白名单",
                            body = "这些玩家进入半径时不提醒（大小写不敏感）。每行一个玩家名。",
                            positive = "保存" to { reloadKey++ },
                            negative = "取消" to null
                        )
                    }, modifier = Modifier.weight(1f).height(38.dp)) { Text("白名单 ${Watcher.whitelist().size} 人", fontSize = 12.sp) }
                }
                Dim(if (LocalNotify.enabled(ctx)) "白名单里的人靠近不提醒。同一个玩家 5 分钟内只提醒一次。"
                else "系统把这个应用的通知关掉了，下面的开关不会生效。", Modifier.padding(top = 6.dp))
                if (!LocalNotify.enabled(ctx)) {
                    TextButton(onClick = {
                        val i = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                        }
                        ctx.startActivity(i)
                    }) { Text("系统通知被关掉了，点这里去打开", fontSize = 11.sp, color = MaterialTheme.colorScheme.tertiary) }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (list.isEmpty()) {
                Dim("掉血、死亡、被谁打死、上下线\n都会记在这里。", Modifier.padding(top = 8.dp))
            }
            list.forEach { e ->
                val color = when (e.kind) {
                    Events.Kind.DEATH -> MaterialTheme.colorScheme.error
                    Events.Kind.DAMAGE, Events.Kind.WARN -> MaterialTheme.colorScheme.tertiary
                    Events.Kind.JOIN -> androidx.compose.ui.graphics.Color(0xFF146C2E)
                    Events.Kind.LEAVE -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.primary
                }
                Column(Modifier.padding(bottom = 14.dp).fillMaxWidth()) {
                    Text(
                        "${e.time}  ${e.kind.label}  ${e.title}",
                        fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = color,
                        lineHeight = 17.sp
                    )
                    Text(e.detail, fontSize = 12.5.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private typealias Events = com.zenithmobile.app.Events

// ====================================================================
// 外观
// ====================================================================

@Composable
fun AppearanceScreen(vm: MainViewModel, onBack: () -> Unit = {}) {
    // ★ 直接读 ThemeState（Compose state）：切一下整棵树就换主题，即时生效。
    //   原来这里用 remember 存了份本地副本，只有单选按钮自己重绘，
    //   MaterialTheme 没换，所以要重启 App 才能看到深色。
    val mode = com.zenithmobile.app.ui.theme.ThemeState.mode
    val reduce = com.zenithmobile.app.ui.theme.ThemeState.reduceMotion
    SubPageScaffold(title = "外观", onBack = onBack) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .then(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            ZenithCard {
                CardTitle("主题")
                Spacer(Modifier.height(6.dp))
                listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色").forEach { (k, label) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.RadioButton(
                            selected = mode == k,
                            onClick = { com.zenithmobile.app.ui.theme.ThemeState.changeMode(k) }
                        )
                        Text(label, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
                    }
                }
                Dim(
                    when (mode) {
                        "light" -> "已切换为浅色。强光下屏幕更清楚，OLED 屏会更费一点电。"
                        "dark" -> "已切换为深色。OLED 屏省电，夜里看着更舒服。"
                        else -> "跟随系统：手机开深色就深色，白天就是浅色。改动立刻生效，不用重启。"
                    },
                    Modifier.padding(top = 6.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            ZenithCard {
                CardTitle("动画")
                Spacer(Modifier.height(6.dp))
                SwitchRow("减少动效", reduce, {
                    com.zenithmobile.app.ui.theme.ThemeState.changeReduceMotion(it)
                })
                Dim("打开后：跳过启动动画、主页背景光斑不再飘动、区块直接显示。省电，也不晃眼。", Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.height(8.dp))
            Dim("启动画面固定是深色（品牌画面），不跟随这里的设置。")
            Spacer(Modifier.height(20.dp))
        }
    }
}

// ====================================================================
// 公网
// ====================================================================

@Composable
fun PublicScreen(onBack: () -> Unit = {}) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    SubPageScaffold(title = "内网穿透", onBack = onBack) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .then(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            ZenithCard {
                SectionHeader(Icons.Outlined.Info, "为什么连不上")
                Spacer(Modifier.height(12.dp))
                Dim("代理只监听了手机的内网地址。外网的朋友拿到的 192.168.x.x 在他那边是没用的，要走一层穿透才能连进来。")
            }
            Spacer(Modifier.height(12.dp))
            ZenithCard {
                SectionHeader(Icons.Outlined.AccountCircle, "用樱花 FRP，五步")
                Spacer(Modifier.height(12.dp))
                listOf(
                    "注册并实名" to "去 natfrp.com 注册并实名",
                    "建 TCP 隧道" to "本地端口填 ${Prefs.bindPort}",
                    "装客户端" to "下载樱花 FRP 客户端，登录并启动隧道",
                    "发给朋友" to "把它给你的「服务器 + 远程端口」发给朋友",
                    "MC 里连接" to "朋友在 MC 里填那个地址就行"
                ).forEachIndexed { i, (t, d) ->
                    if (i > 0) Spacer(Modifier.height(10.dp))
                    BulletRow("${i + 1}. $t", d)
                }
            }
            Spacer(Modifier.height(12.dp))
            ZenithCard {
                SectionHeader(Icons.Outlined.Warning, "务必看：等于把账号交出去")
                Spacer(Modifier.height(12.dp))
                Text(
                    "开了穿透，拿到地址的人就能用你的账号进服。别把地址发到群里，也别给不熟的人。",
                    fontSize = 13.sp, lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(Modifier.height(12.dp))
            ZenithCard {
                SectionHeader(Icons.Outlined.Info, "为什么没直接把穿透客户端塞进 App")
                Spacer(Modifier.height(12.dp))
                Dim("樱花 FRP 的客户端是闭源商业软件，并且需要实名账号登录，不适合打包进一个开源应用。自己装一个不麻烦，而且隧道信息你自己掌控更安全。")
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth()) {
                Button(onClick = {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val addr = "localhost:${Prefs.bindPort}"
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("addr", addr))
                    android.widget.Toast.makeText(ctx, "已复制 $addr", android.widget.Toast.LENGTH_SHORT).show()
                }, modifier = Modifier.weight(1f).height(48.dp)) {
                    Text("复制地址", fontSize = 13.sp, maxLines = 1)
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = {
                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.natfrp.com/"))) }
                }, modifier = Modifier.weight(1f).height(48.dp)) {
                    Text("打开 sakurafrp", fontSize = 13.sp, maxLines = 1)
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

// ====================================================================
// 关于
// ====================================================================

@Composable
fun AboutScreen(onBack: () -> Unit = {}) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
    SubPageScaffold(title = "使用说明", onBack = onBack) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .then(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Dim("Zenith Mobile · 手机上跑 ZenithProxy")
            Spacer(Modifier.height(12.dp))
            val sections = listOf(
                "首页只放三件事" to "角色状态（血量 / 饥饿 / 坐标）、连接地址（手机自己玩填 localhost，别的设备填局域网地址）、启动按钮。其他功能都在底部四个 Tab 里。",
                "第一次用" to "先点「一键安装运行环境」，解压内置的 OpenJDK（约 200 MB，全程离线，1 分钟）。装好后点「启动代理」，在 MC 里连 localhost:${Prefs.bindPort} 就行。",
                "登录微软账号" to "正版服要在「设置 → MC 账号」里选微软登录。启动代理后会弹一个验证码，点「复制并打开」去微软页面粘进去，15 分钟内有效。",
                "角色状态" to "进服后每秒刷新血量、饥饿、坐标、等级。数据来自内置插件 zenithmobile-state，关掉它就没数据了。",
                "角色日记" to "掉血、死亡、上下线都会记在「角色日记」里，凶手来自服务器死亡播报。",
                "本地提醒" to "在「角色日记」页打开「受伤提醒」或「靠近提醒」，手机会弹本地通知。白名单里的人不提醒，同一个人 5 分钟内只提醒一次。",
                "不开游戏看排队" to "不用启动游戏，直接问服务器现在排多少人。点「刷新」立即更新，平时每 30 秒自动更新。",
                "离线登录进不去？" to "有的服务器同时开了正版验证和离线登录。在「设置 → MC 账号」里把「离线兼容模式」打开就行。",
                "进服自动登录" to "在「设置 → MC 账号」里填服务器密码和登录指令（/login {password}），打开「进服后自动发送」。排队时不发，真正站进服务器之后才发。",
                "往游戏里发消息" to "在「日志」Tab 里切到「游戏内」，输入要发的话点发送。/ 开头当指令，其余当聊天。",
                "浅色 / 深色" to "在「设置 → 外观」里选跟随系统、浅色或深色。启动画面固定深色。",
                "内网穿透" to "在「设置 → 内网穿透」里，用樱花 FRP 做一条 TCP 隧道，把远程地址发给朋友。",
                "连不上" to "先看「日志」Tab 里代理有没有启动成功。再看 MC 里填的地址对不对：手机自己玩填 localhost:${Prefs.bindPort}，别的设备填「连接」卡片里那个局域网地址。",
                "没反应" to "代理启动后等几秒，日志里出现「Connected」才算连上。卡在「Starting」多半是运行环境没装好，点「重新安装运行环境」。"
            )
            sections.forEach { (t, b) ->
                ZenithCard(Modifier.padding(bottom = 12.dp)) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.Top) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .padding(top = 6.dp)
                                .background(
                                    MaterialTheme.colorScheme.primary,
                                    androidx.compose.foundation.shape.CircleShape
                                )
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(t, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface)
                            Dim(b, Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
            ZenithCard(Modifier.padding(bottom = 8.dp)) {
                Text("QQ 群", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    QQ_GROUP, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary
                )
                Dim("$QQ_GROUP\n装包、版本更新、某个服务器连不上，都在群里说。", Modifier.padding(top = 4.dp))
                TextButton(onClick = {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("qq", QQ_GROUP))
                    android.widget.Toast.makeText(ctx, "群号已复制，去 QQ 搜索加入", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("点这里复制群号", fontSize = 11.5.sp) }
            }
            ZenithCard {
                Text("版本", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                Dim("App $ver · 内置 ZenithProxy ${Prefs.channelVersion}\n内嵌 OpenJDK 25 · ARM64（只支持 arm64 手机）", Modifier.padding(top = 6.dp))
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

private const val QQ_GROUP = "1137754644"
