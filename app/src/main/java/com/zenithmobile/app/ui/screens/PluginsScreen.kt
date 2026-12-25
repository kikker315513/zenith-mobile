package com.zenithmobile.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.zenithmobile.app.ui.components.PageTitle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenithmobile.app.BotCtlPlugin
import com.zenithmobile.app.ConfigRepo
import com.zenithmobile.app.Plugins
import com.zenithmobile.app.Prefs
import com.zenithmobile.app.ProxyRunner
import com.zenithmobile.app.ProxyService
import com.zenithmobile.app.ui.MainViewModel
import com.zenithmobile.app.ui.components.CardTitle
import com.zenithmobile.app.ui.components.Dim
import com.zenithmobile.app.ui.components.ZenithCard
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.zenithmobile.app.PluginPanelActivity
import com.zenithmobile.app.PluginPanels

/**
 * 插件 Tab。逻辑与原 PluginsFragment 一致：
 * 开关即写 Prefs + ConfigRepo.apply；内置插件禁删；安装后可选重启。
 */
@Composable
fun PluginsScreen(vm: MainViewModel, onOpenBotCtl: () -> Unit = {}) {
    // 每个账号有自己的插件目录和开关，切换查看的账号后整页要重新读
    val rev = com.zenithmobile.app.Accounts.rev
    val who = remember(rev) { com.zenithmobile.app.Accounts.activeId }
    androidx.compose.runtime.key(who) { PluginsContent(vm, onOpenBotCtl) }
}

@Composable
private fun PluginsContent(vm: MainViewModel, onOpenBotCtl: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var enabled by remember { mutableStateOf(Prefs.pluginsEnabled) }
    var list by remember { mutableStateOf<List<Plugins.Info>>(emptyList()) }
    var botctlInstalled by remember { mutableStateOf(BotCtlPlugin.isInstalled(ctx)) }
    var loading by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf<Plugins.Info?>(null) }
    var confirmDel by remember { mutableStateOf<Plugins.Info?>(null) }
    var showInstall by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    // ★ 局部函数只能引用「前面已声明」的，所以 load 必须先于 afterInstalled 出现。
    suspend fun load() {
        loading = true
        list = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Plugins.list(ctx) }
        botctlInstalled = BotCtlPlugin.isInstalled(ctx)
        loading = false
    }

    /** 安装成功后统一的收尾：提示 + 可选重启 + 刷新列表 */
    fun afterInstalled(installed: Plugins.Info) {
        vm.dialog = com.zenithmobile.app.ui.UiDialog(
            title = "装好了",
            body = "${installed.name.ifEmpty { installed.id }} v${installed.version}\n\n重启代理后生效。现在重启吗？",
            positive = "重启" to {
                if (ProxyRunner.isAlive) {
                    ProxyService.restart(ctx)
                } else vm.toast("代理没在跑，下次启动就会加载")
            },
            negative = "稍后" to null
        )
        scope.launch { load() }
    }

    fun afterFailed(e: Throwable) {
        vm.dialog = com.zenithmobile.app.ui.UiDialog(
            title = "安装失败",
            body = e.message ?: "未知错误",
            positive = "知道了" to null
        )
    }

    // ★ 从手机本地导入 jar。
    //
    //   用 GetContent 而不是 OpenDocument：
    //   OpenDocument（SAF）会强制打开系统自带的「打开文档」界面，
    //   用户只能在那一个界面里翻，用不了 MT 管理器 / 第三方文件管理器。
    //   GetContent 走的是 ACTION_GET_CONTENT，系统会先弹「用哪个应用打开」，
    //   里面的「选择」就是 MT 管理器注册的入口 —— 和平时装插件的手感一致。
    //
    //   两者都返回 content:// ，读一次流就够，不需要持久化授权。
    val pickJar = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        vm.toast("正在导入…")
        Thread {
            val r = Plugins.installFromUri(ctx, uri)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                r.onSuccess { afterInstalled(it) }.onFailure { afterFailed(it) }
            }
        }.start()
    }

    LaunchedEffect(Unit) { load() }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        PageTitle("插件", "给代理加功能的 jar。开关是临时停用，文件还留着。")

        Spacer(Modifier.height(14.dp))
        ZenithCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("启用插件系统", fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(checked = enabled, onCheckedChange = { on ->
                    enabled = on
                    Prefs.pluginsEnabled = on
                    ConfigRepo.apply(ctx)
                    vm.toast(if (on) "已开启，重启代理后生效" else "已关闭，重启代理后生效")
                })
            }
            Dim("插件目录：" + Plugins.dir(ctx).absolutePath, Modifier.padding(top = 6.dp), mono = true)
        }

        // ---- botctl-panel 专项 ----
        Spacer(Modifier.height(14.dp))
        ZenithCard {
            CardTitle("botctl-panel 专项")
            Spacer(Modifier.height(6.dp))
            if (botctlInstalled) {
                Dim("✅ 已检测到 botctl-panel 插件。打开控制台可管理机器人的状态、白名单、日志、命令、地图、喊话等全部功能。", Modifier.padding(top = 2.dp))
                Spacer(Modifier.height(10.dp))
                Button(onClick = onOpenBotCtl, modifier = Modifier.fillMaxWidth().height(44.dp),
                    shape = RoundedCornerShape(12.dp)) {
                    Text("打开 BotCtl 控制台")
                }
                Dim("提示：首次使用要在控制台「账号」页填面板地址（手机本机填 localhost:8080）、用户名 admin 和面板密码。插件装好后需重启代理生效。", Modifier.padding(top = 8.dp))
            } else {
                Dim("未检测到 botctl-panel 插件。这是一键安装的面板插件：装好后可在 App 内直接管理机器人的全部功能（状态 / 白名单 / 日志 / 命令 / 版本 / 喊话 / 地图 / 账号）。", Modifier.padding(top = 2.dp))
                Spacer(Modifier.height(10.dp))
                Button(onClick = {
                    val r = BotCtlPlugin.installBundled(ctx)
                    if (r.isSuccess) {
                        botctlInstalled = true
                        vm.toast("已安装 botctl-panel，重启代理后生效")
                    } else vm.toast("安装失败：${r.exceptionOrNull()?.message}")
                }, modifier = Modifier.fillMaxWidth().height(44.dp), shape = RoundedCornerShape(12.dp)) {
                    Text("一键安装 botctl-panel")
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            CardTitle("已装的插件", Modifier.weight(1f))
            Text(if (loading) "读取中…" else "${list.size} 个", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            // ★ 刷新入口：插件目录可能被别的途径改过（拷进来、代理生成），
            //   放标题行随手能点。底部原来的「刷新列表」按钮已经合并到这里。
            TextButton(
                onClick = { scope.launch { load() } },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp)
            ) {
                Text("刷新", fontSize = 12.sp)
            }
        }

        if (!loading && list.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                "还没装任何插件。\n\n点下面的「装插件」，粘贴 jar 链接或 GitHub 仓库就行。",
                fontSize = 11.5.sp, lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                    .padding(14.dp)
            )
        }

        list.forEach { p -> PluginRow(p, onInfo = { info = p }, onDelete = { confirmDel = p }, onReload = { scope.launch { load() } }) }

        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            Button(
                onClick = { showInstall = true },
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(12.dp)
            ) { Text("装插件") }
            Spacer(Modifier.width(8.dp))
            // ★ 本地导入：手机上已经下好的 jar（群里下的、浏览器下的）
            //   不用再去找一个公网直链，选文件就行。
            OutlinedButton(
                onClick = { pickJar.launch("*/*") },
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(12.dp)
            ) { Text("导入 jar") }
        }

        Spacer(Modifier.height(14.dp))
        ZenithCard {
            CardTitle("怎么用")
            Dim(
                "· 打开开关 → 插件生效；关掉 = 临时停用，文件保留，随时能开。\n" +
                "· 改了开关、装了新插件，都要重启代理才生效。\n" +
                "· 每个账号有自己的一套插件，这里显示的是当前查看的账号。\n" +
                "· 只有 java 通道的插件可用（本应用默认就是这个）。",
                Modifier.padding(top = 6.dp)
            )
            Spacer(Modifier.height(8.dp))
            Dim("zenithmobile-state 是随应用一起装的内置插件：它能在代理里观察血量 / 饱食度 / 坐标 / CPU，并把状态写成文件，App 读它显示出来。角色日记、本地提醒也靠这一个。", Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(28.dp))
    }

    // 详情
    info?.let { p ->
        val builtin = p.id == "zenithmobile-state"
        AlertDialog(
            onDismissRequest = { info = null },
            title = { Text(p.name.ifEmpty { p.id }, fontWeight = FontWeight.SemiBold) },
            text = {
                Column {
                    Text("ID：${p.id}\n版本：${p.version.ifEmpty { "-" }}\n状态：${if (p.enabled) "启用中" else "已停用"}\n大小：${p.jar.length() / 1024} KB\n\n文件：\n${p.jar.absolutePath}" +
                        if (builtin) "\n\n内置插件：负责把血量 / 饱食度 / 坐标 / CPU 写给 App，建议一直开着。" else "",
                        fontSize = 13.sp, lineHeight = 19.sp)
                }
            },
            confirmButton = { TextButton(onClick = { info = null }) { Text("知道了") } }
        )
    }

    // 删除确认
    confirmDel?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDel = null },
            title = { Text("删除 ${p.name.ifEmpty { p.id }}？") },
            text = { Text("文件会被彻底删掉，要恢复得重新下载安装。", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    val ok = Plugins.remove(p)
                    vm.toast(if (ok) "已删除" else "删除失败（文件可能被代理占用，先停代理）")
                    confirmDel = null
                    scope.launch { load() }
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDel = null }) { Text("取消") } }
        )
    }

    // 安装
    if (showInstall) {
        var input by remember { mutableStateOf("") }
        var progress by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { if (progress == null) showInstall = false },
            title = { Text("安装插件", fontWeight = FontWeight.SemiBold) },
            text = {
                Column {
                    Text("支持 jar 直链，或 GitHub 仓库（自动取最新 release 里的 jar）。\n本地已有 jar？关掉这个对话框，点下面的「导入 jar」。", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = input, onValueChange = { input = it },
                        placeholder = { Text("https://…/plugin.jar 或 owner/repo", fontSize = 13.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    progress?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = progress == null && input.isNotBlank(),
                    onClick = {
                        val src = input.trim()
                        progress = "准备中…"
                        Thread {
                            val r = Plugins.install(ctx, src) { msg ->
                                android.os.Handler(android.os.Looper.getMainLooper()).post { progress = msg }
                            }
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                progress = null
                                showInstall = false
                                r.onSuccess { afterInstalled(it) }.onFailure { afterFailed(it) }
                            }
                        }.start()
                    }
                ) { Text("下载并安装") }
            },
            dismissButton = {
                TextButton(onClick = { showInstall = false }, enabled = progress == null) { Text("取消") }
            }
        )
    }
}

@Composable
private fun PluginRow(p: Plugins.Info, onInfo: () -> Unit, onDelete: () -> Unit, onReload: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val builtin = p.id == "zenithmobile-state"
    ZenithCard(Modifier.padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                p.name.ifEmpty { p.id }, fontSize = 14.5.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f), maxLines = 1
            )
            Switch(checked = p.enabled, onCheckedChange = { on ->
                val r = Plugins.setEnabled(p, on)
                r.onSuccess {
                    android.widget.Toast.makeText(
                        ctx,
                        when {
                            builtin && !on -> "已停用 —— 角色状态和日记会跟着停，重启代理后生效"
                            on -> "已启用，重启代理后生效"
                            else -> "已停用（文件保留），重启代理后生效"
                        },
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    onReload()
                }
            })
        }
        Text(
            "v${p.version.ifEmpty { "-" }} · ${p.jar.length() / 1024} KB · ${p.id}",
            fontFamily = FontFamily.Monospace, fontSize = 10.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            if (builtin) {
                Text(
                    "内置", fontSize = 9.5.sp, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            // 插件自己在 manifest 里写了 panel 段，才有这个入口
            if (PluginPanels.parse(p.panel) != null) {
                TextButton(onClick = {
                    if (!p.enabled) {
                        android.widget.Toast.makeText(
                            ctx, "先打开插件开关（并重启代理），面板里的接口才连得上",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                    PluginPanelActivity.open(ctx, p.id)
                }) { Text("面板", fontSize = 11.5.sp, fontWeight = FontWeight.Bold) }
            }
            TextButton(onClick = onInfo) { Text("详情", fontSize = 11.5.sp) }
            if (!builtin) {
                TextButton(onClick = onDelete) { Text("删除", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
