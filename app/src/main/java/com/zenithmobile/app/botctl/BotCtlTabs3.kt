package com.zenithmobile.app.botctl

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material3.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenithmobile.app.ui.components.SectionHeader
import com.zenithmobile.app.ui.components.ZenithCard
import kotlinx.coroutines.launch
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.rememberCoroutineScope

/** 喊话页 */
@Composable
fun ChatTab(vm: BotCtlViewModel) {
    val st by vm.chatState
    var text by remember { mutableStateOf("") }
    var interval by remember { mutableStateOf("300") }
    var jitter by remember { mutableStateOf("30") }
    var suffix by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }

    // 先把面板里存的设置填进来。以前输入框永远是空的，点保存就把原来的消息全清了
    LaunchedEffect(st) {
        val s = st ?: return@LaunchedEffect
        if (loaded) return@LaunchedEffect
        loaded = true
        val arr = s.optJSONArray("messages")
        text = (0 until (arr?.length() ?: 0)).joinToString("\n") { arr!!.optString(it) }
        interval = s.optInt("intervalSec", 300).toString()
        jitter = s.optInt("jitterSec", 30).toString()
        suffix = s.optBoolean("letterSuffix", true)
    }

    fun save(enable: Boolean?) {
        val msgs = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val sec = interval.trim().toIntOrNull()
        val jit = jitter.trim().toIntOrNull()
        val title = if (enable == true) "开启喊话" else "保存喊话设置"
        when {
            !loaded -> vm.fail(title, "还没读到面板里的设置，稍等一下再试")
            enable == true && msgs.isEmpty() -> vm.fail(title, "先写至少一条消息")
            sec == null || sec < 30 -> vm.fail(title, "间隔最少 30 秒，太快会被服务器当成刷屏")
            jit == null || jit < 0 -> vm.fail(title, "抖动要填 0 或更大的数字")
            else -> vm.saveChat(msgs, sec, jit, suffix, enable)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ZenithCard {
            SectionHeader(Icons.Outlined.Send, "定时喊话")
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column {
                    val on = st?.optBoolean("enabled") == true
                    Text(
                        if (st == null) "读取中" else if (on) "运行中" else "已停止",
                        fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        color = if (on) Color(0xFF4CAF50) else Color.Gray
                    )
                    Text("状态", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column {
                    Text("${st?.optInt("sentCount") ?: 0}", fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary)
                    Text("已发送", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BotBtn("开启", { save(true) }, Modifier.weight(1f))
                BotOutlineBtn("停止", vm::stopChat, Modifier.weight(1f))
                BotOutlineBtn("立即发", vm::sendChatNow, Modifier.weight(1f))
            }
        }

        ZenithCard {
            SectionHeader(Icons.Outlined.Info, "消息内容")
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                label = { Text("一行一条，按顺序轮流发") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                shape = MaterialTheme.shapes.medium
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = interval, onValueChange = { interval = it }, label = { Text("间隔秒（≥30）") },
                    modifier = Modifier.weight(1f), singleLine = true, shape = MaterialTheme.shapes.medium
                )
                OutlinedTextField(
                    value = jitter, onValueChange = { jitter = it }, label = { Text("随机抖动秒") },
                    modifier = Modifier.weight(1f), singleLine = true, shape = MaterialTheme.shapes.medium
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("末尾加随机字母（防重复检测）", fontSize = 13.sp, modifier = Modifier.weight(1f))
                Switch(checked = suffix, onCheckedChange = { suffix = it })
            }
            Spacer(Modifier.height(8.dp))
            BotBtn("保存设置", { save(null) }, Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** 把地图交给系统里的图片查看器 / 浏览器打开；失败用 Toast 提示，不静默。 */
private fun pickExternally(ctx: android.content.Context, name: String, scope: kotlinx.coroutines.CoroutineScope) {
    scope.launch {
        // 先给个即时反馈：下载 + 唤起查看器要几百毫秒，不然像没点中
        Toast.makeText(ctx, "正在打开…", Toast.LENGTH_SHORT).show()
        val err = MapImages.shareOrView(ctx, BotCtlApi.mapImageUrl(name), name)
        if (err != null) Toast.makeText(ctx, err, Toast.LENGTH_SHORT).show()
    }
}

/** 地图页（云析风格） */
@Composable
fun MapTab(vm: BotCtlViewModel) {
    var radius by remember { mutableStateOf("6") }
    var zoom by remember { mutableStateOf<String?>(null) }
    val files by vm.mapFiles
    var askClear by remember { mutableStateOf(false) }
    if (askClear) AlertDialog(
        onDismissRequest = { askClear = false },
        title = { Text("清空所有地图？") },
        text = { Text("会删掉这个账号 maps 文件夹里的全部图片，不能恢复。已经存进相册的不受影响。") },
        confirmButton = { TextButton(onClick = { askClear = false; vm.clearMaps() }) { Text("清空") } },
        dismissButton = { TextButton(onClick = { askClear = false }) { Text("取消") } }
    )
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (BotCtlPrefs.pass.isBlank()) {
            Text(
                "面板还没设密码。插件把 /maps/* 当静态文件直接对外提供，同网段的人拿到地址就能下图。\n" +
                    "去「设置」分页点「生成面板密码」，重启代理后生效。",
                fontSize = 11.sp, lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f), MaterialTheme.shapes.large)
                    .padding(12.dp)
            )
        }

        ZenithCard {
            SectionHeader(Icons.Outlined.Info, "生成地图")
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = radius, onValueChange = { radius = it },
                label = { Text("范围（1 ~ 16 区块）") },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                shape = MaterialTheme.shapes.medium
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BotBtn("生成", {
                    val n = radius.trim().toIntOrNull()
                    if (n == null || n !in 1..16) vm.fail("生成地图", "范围要填 1 到 16 之间的整数")
                    else vm.generateMap(n)
                }, Modifier.weight(1f))
                BotOutlineBtn("刷新", vm::refreshMaps, Modifier.weight(1f))
                BotOutlineBtn("清空", { askClear = true }, Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            BotOutlineBtn("导出看到的地图画", vm::renderHeldMaps, Modifier.fillMaxWidth())
        }

        if (files.isEmpty()) {
            Text(
                "还没有地图。点「生成」会在机器人周围渲染，生成后在这里按缩略图列出。",
                fontSize = 12.sp, lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.large)
                    .padding(16.dp)
            )
        } else {
            Text("共 ${files.size} 张", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            files.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { name ->
                        ZenithCard(Modifier.weight(1f)) {
                            MapThumb(
                                name = name,
                                modifier = Modifier.fillMaxWidth().height(64.dp)
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                name.removeSuffix(".png"),
                                fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                            )
                            Row(Modifier.fillMaxWidth()) {
                                TextButton(onClick = { zoom = name }, contentPadding = PaddingValues(0.dp)) {
                                    Text("放大", fontSize = 10.sp)
                                }
                                TextButton(
                                    onClick = { pickExternally(ctx, name, scope) },
                                    contentPadding = PaddingValues(horizontal = 2.dp)
                                ) {
                                    Text("查看/分享", fontSize = 10.sp)
                                }
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { vm.deleteMap(name) }, contentPadding = PaddingValues(0.dp)) {
                                    Text("删除", fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }

    zoom?.let { name ->
        AlertDialog(
            onDismissRequest = { zoom = null },
            confirmButton = { TextButton(onClick = { zoom = null }) { Text("关闭") } },
            title = { Text(name.removeSuffix(".png"), fontSize = 15.sp) },
            text = {
                Column {
                    MapThumb(
                        name = name,
                        modifier = Modifier.fillMaxWidth().height(240.dp),
                        contentScale = ContentScale.Fit
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "用「查看/分享」可以存进相册；不再给出可直连的地址，避免被同网段的人直接拿走。",
                        fontSize = 9.sp, lineHeight = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pickExternally(ctx, name, scope) }) { Text("查看/分享") }
            }
        )
    }
}

/**
 * 设置页：面板凭据优先自动从插件 config.json 读取；手动填写折叠备用。
 * 目标服务器 & 游戏账号已在 Zenith 主界面，这里不再重复。
 */
@Composable
fun PanelTab(vm: BotCtlViewModel) {
    var host by remember { mutableStateOf(BotCtlPrefs.host) }
    var user by remember { mutableStateOf(BotCtlPrefs.user) }
    var pass by remember { mutableStateOf(BotCtlPrefs.pass) }
    var showPass by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(BotCtlPrefs.manual) }
    var autoMsg by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    // 连上 / 断开时重新读一遍：刚启动完代理，配置可能是这会儿才生成的
    val autoCreds = remember(vm.connected.value, vm.error.value) { BotCtlAuto.read(ctx) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 面板安全：没密码时一键补齐（issue #2）
        if (remember(autoCreds, autoMsg) { PanelGuard.needsPassword(ctx) }) {
            ZenithCard {
                SectionHeader(Icons.Outlined.Info, "面板安全")
                Spacer(Modifier.height(10.dp))
                Text(
                    "面板现在没有密码。插件把地图图片当静态文件直接对外提供，\n" +
                        "同一个 WiFi 下的设备只要知道地址就能把图拿走、也能触发发包。\n" +
                        "生成一个密码写进插件配置，重启代理后 /api/* 就必须带凭据。",
                    fontSize = 12.sp, lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                BotBtn("生成面板密码", {
                    PanelGuard.ensurePassword(ctx)
                        .onSuccess { pwd -> autoMsg = "已生成密码：$pwd\n重启代理后生效，App 会自动带上它登录" }
                        .onFailure { autoMsg = "生成失败：${it.message}" }
                }, Modifier.fillMaxWidth())
                if (autoMsg.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(autoMsg, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
        }

        // 自动识别状态
        ZenithCard {
            SectionHeader(Icons.Outlined.Info, "面板连接")
            Spacer(Modifier.height(12.dp))
            if (autoCreds != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(10.dp).clip(RoundedCornerShape(5.dp))
                            .background(Color(0xFF4CAF50))
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("已自动获取插件凭据", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(10.dp))
                CredRow("地址", autoCreds.host)
                CredRow("用户名", autoCreds.user)
                CredRow("密码", "••••••••（已自动读取）")
                Spacer(Modifier.height(12.dp))
                BotBtn(
                    if (vm.connected.value) "重新连接" else "连接面板",
                    vm::reconnect, Modifier.fillMaxWidth()
                )
            } else {
                Text(
                    "还没找到插件配置。先「启动代理」让 botctl-panel 跑一次，它会生成 config.json，之后这里会自动显示凭据。",
                    fontSize = 12.sp, lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                BotBtn("重新读取", vm::reconnect, Modifier.fillMaxWidth())
            }
            if (vm.connected.value) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF4CAF50)))
                    Spacer(Modifier.width(6.dp))
                    Text("面板已连接", fontSize = 12.sp, color = Color(0xFF4CAF50))
                }
            }
            if (autoMsg.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(autoMsg, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // 手动覆盖（折叠）
        ZenithCard {
            Row(
                Modifier.fillMaxWidth().clickable { manual = !manual },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("手动指定地址", fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(if (manual) "收起" else "展开", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
            }
            if (manual) {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = host, onValueChange = { host = it },
                    label = { Text("地址 IP:端口") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = user, onValueChange = { user = it }, label = { Text("用户名") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pass, onValueChange = { pass = it }, label = { Text("密码") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showPass = !showPass }) {
                            Text(if (showPass) "隐藏" else "显示", fontSize = 10.sp)
                        }
                    }
                )
                Spacer(Modifier.height(10.dp))
                BotBtn("保存并连接", {
                    if (host.isBlank()) vm.fail("手动连接", "先填面板地址")
                    else {
                        BotCtlPrefs.host = host.trim()
                        BotCtlPrefs.user = user.trim()
                        BotCtlPrefs.pass = pass
                        // 记住是手动的：以前一进页面就被本机配置覆盖，填了等于没填
                        BotCtlPrefs.manual = true
                        vm.reconnect()
                    }
                }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                BotOutlineBtn("改回自动（连本机）", {
                    BotCtlPrefs.manual = false
                    manual = false
                    vm.reconnect()
                }, Modifier.fillMaxWidth())
            }
        }

        // 说明
        ZenithCard {
            SectionHeader(Icons.Outlined.Info, "说明")
            Spacer(Modifier.height(10.dp))
            Text(
                "botctl-panel 插件跑在手机本机的 Zenith 代理里，App 与它同机，所以一般不用填地址，账号密码直接从插件的 config.json 读取，不需要你手填。\n\n" +
                    "配置文件：\nfiles/zenith/plugins/botctl/config.json",
                fontSize = 11.5.sp, lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun CredRow(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(k, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(64.dp))
        Text(v, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}
