package com.zenithmobile.app.ui.web

import android.webkit.WebView
import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import com.zenithmobile.app.LogBus
import com.zenithmobile.app.Plugins
import com.zenithmobile.app.Prefs
import com.zenithmobile.app.ProxyRunner
import com.zenithmobile.app.ServerChat
import com.zenithmobile.app.botctl.BotCtlPrefs
import com.zenithmobile.app.ui.MainUiState
import com.zenithmobile.app.ui.MainViewModel
import com.zenithmobile.app.ui.PerfUi
import com.zenithmobile.app.ui.components.SubPageScaffold
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * WebView 承载的内容型子页。
 *
 * ★ 页面分工（按「数据形态」拆，不按「像不像网页」拆）：
 *   - HomeScreen / ConsoleScreen / PluginsScreen / SettingsScreen → 留在 Compose
 *     高频刷新、2000 行日志流、列表交互，Compose 的虚拟化和零重组调优用得上。
 *   - About / Notify / Events / Appearance / BotCtl → 换 WebView
 *     长文本排版、表单、表格是网页的强项，Compose 写起来啰嗦得多。
 */
@Composable
fun WebContentPage(
    title: String,
    assetPath: String,
    vm: MainViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var loaded by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme

    // ★ SubPageScaffold 没有 modifier 参数 —— 它的签名是
    //     (title, onBack, actions, content: @Composable (Modifier) -> Unit)
    //   回调里拿到的 `inner` **已经是** Modifier.padding(scaffoldInner)，
    //   所以这里不能再 .padding(inner)（Modifier 不是 PaddingValues，类型就不对），
    //   也不能再叠加一次，否则内边距会被加两遍。
    SubPageScaffold(
        title = title,
        onBack = onBack
    ) { inner ->
        WebPage(
            assetPath = assetPath,
            embed = true,
            // inner 已含 Scaffold 的内边距，用 then 串上去即可（同 SubScreens 的写法）
            modifier = modifier.fillMaxSize().then(inner),
            onBridge = { method, args -> dispatch(vm, method, args, web) },
            onWebViewReady = { w -> web = w },
            onPageLoaded = { w ->
                loaded = true
                // 主题：把 Compose 的 colorScheme 下发成 CSS 变量。
                // ★ 必须在页面加载完之后下发 —— 之前 JS 上下文还不存在，
                //   evaluateJavascript 会被丢弃。
                // （深色模式和 Android 12+ 动态取色只有 Compose 侧算得出来）
                syncTheme(
                    w,
                    dark = cs.background.luminanceIsDark(),
                    primary = cs.primary.toArgb(),
                    onPrimary = cs.onPrimary.toArgb(),
                    background = cs.background.toArgb(),
                    onBackground = cs.onBackground.toArgb(),
                    surface = cs.surfaceContainerLow.toArgb(),
                    onSurface = cs.onSurface.toArgb(),
                    surfaceVariant = cs.surfaceVariant.toArgb(),
                    onSurfaceVariant = cs.onSurfaceVariant.toArgb(),
                    outlineVariant = cs.outlineVariant.toArgb(),
                    error = cs.error.toArgb(),
                    primaryContainer = cs.primaryContainer.toArgb(),
                    onPrimaryContainer = cs.onPrimaryContainer.toArgb()
                )
                // 立刻补一帧状态，别等下一次 ticker
                pushState(w, vm.ui.toJson(vm.perf))
            }
        )
    }

    // 状态整帧下发：等价于 Compose 的 ui 写入。
    //
    // ★ 用 snapshotFlow 跟随 vm.ui 的变化，而不是 while(true) 定时轮询：
    //   vm.ui 是 mutableStateOf，只有真正变化时才 emit，
    //   这样 2.5s 一次的 ticker 在值没变时不会产生多余的 evaluateJavascript。
    //
    // ★ 但 snapshotFlow 每次变化都会把整个状态 toJson() 再 evaluateJavascript，
    //   而状态有 30 多个字段、cpuHistory 60 个浮点数 ——
    //   序列化一次不便宜，evaluateJavascript 还要跨进程到 WebView 再解析一遍。
    //   这里的页面是文档类，不需要 2.5s 的实时度，1 秒一推足够。
    //
    //   所以拆成两个协程：一个只负责「攒」最新状态（collect 永不结束），
    //   一个负责「按节奏推」。这样即使状态变化再快，推送频率也是封顶的。
    //
    //   ui 和 perf 是两个独立 state，分别跟踪，最后合成一帧下发。
    LaunchedEffect(web, loaded) {
        if (!loaded) return@LaunchedEffect
        val w = web ?: return@LaunchedEffect
        val latestUi = java.util.concurrent.atomic.AtomicReference<MainUiState?>(null)
        val latestPerf = java.util.concurrent.atomic.AtomicReference<PerfUi?>(null)

        // 协程 A：只攒，不推
        launch {
            snapshotFlow { vm.ui }.collect { state -> latestUi.set(state) }
        }
        launch {
            snapshotFlow { vm.perf }.collect { p -> latestPerf.set(p) }
        }

        // 协程 B：按 1 秒节奏推
        while (true) {
            kotlinx.coroutines.delay(1000)
            val state = latestUi.get() ?: continue
            val p = latestPerf.get() ?: PerfUi()
            pushState(w, state.toJson(p))
        }
    }
}

/**
 * 桥接方法分发。
 *
 * ★ 同步的在这里直接返回；需要等网络的（BotCtl 的 HTTP 调用）走 Pending，
 *   完成后由调用方 pushResult 回填 —— 这样 JS 侧是 Promise，不用阻塞
 *   JavaBridge 线程。
 */
private fun dispatch(
    vm: MainViewModel,
    method: String,
    args: JSONObject,
    web: WebView?
): BridgeResult {
    return when (method) {
        // ---- 状态 ----
        "getState" -> BridgeResult.Immediate(vm.ui.toJson(vm.perf))

        // ---- 日志 ----
        // LogBus.snapshot() 是 @Synchronized 的环形缓冲快照，直接取。
        // 不在 JavaBridge 线程上做重活：这里只取快照字符串。
        "getLog" -> BridgeResult.Immediate(JSONObject().put("data", LogBus.snapshot()))

        // ---- 插件 ----
        "getPlugins" -> BridgeResult.Immediate(JSONObject().put("data", pluginListJson(vm)))
        "togglePlugin" -> {
            val id = args.optString("id")
            val enabled = args.optBoolean("enabled")
            // 启停插件 = 改名法（Plugins.setEnabled）：xxx.jar ⇄ xxx.jar.disabled
            val info = runCatching { Plugins.list(vm.appContext()).firstOrNull { it.id == id } }.getOrNull()
            val ok = if (info == null) false else
                Plugins.setEnabled(info, enabled).isSuccess
            BridgeResult.Immediate(JSONObject().put("ok", ok))
        }

        // ---- 配置项列表 ----
        "getPrefList" -> BridgeResult.Immediate(JSONObject().put("data", prefListJson()))

        // ---- BotCtl 面板 ----
        "getBotctl" -> BridgeResult.Immediate(JSONObject().put("data", botctlJson()))

        // ---- 往游戏里发消息 / 给代理下命令 ----
        "sendCommand" -> {
            val text = args.optString("text").trim()
            if (text.isEmpty()) {
                BridgeResult.Immediate(JSONObject().put("error", "empty command"))
            } else if (!ProxyRunner.isAlive) {
                BridgeResult.Immediate(JSONObject().put("error", "代理没在运行"))
            } else {
                // toServer=true 表示发到游戏内，否则给代理下命令
                if (args.optBoolean("toServer")) {
                    val sent = runCatching { ServerChat.send(text) }.getOrDefault(false)
                    if (sent) {
                        vm.toast("已发到游戏内")
                        BridgeResult.Immediate(JSONObject().put("ok", true))
                    } else {
                        BridgeResult.Immediate(JSONObject().put("error", "发送失败，看下面的日志"))
                    }
                } else {
                    ProxyRunner.command(text)
                    BridgeResult.Immediate(JSONObject().put("ok", true))
                }
            }
        }

        // ---- 通用动作（页面里点按钮走这条）----
        "copyText" -> {
            vm.copyText(args.optString("text"))
            BridgeResult.Immediate(JSONObject().put("ok", true))
        }
        "toast" -> {
            vm.toast(args.optString("message"))
            BridgeResult.Immediate(JSONObject().put("ok", true))
        }
        "toggleRun" -> {
            vm.onRunPressed()
            BridgeResult.Immediate(vm.ui.toJson(vm.perf))
        }

        // ---- 路由 ----
        "navigate" -> {
            val tab = args.optString("tab")
            val sub = args.optString("sub").ifEmpty { null }
            BridgeResult.Immediate(JSONObject().put("ok", true).put("tab", tab).put("sub", sub))
        }

        // ---- 未知 ----
        else -> BridgeResult.Immediate(JSONObject().put("error", "unknown method: $method"))
    }
}

/** 插件列表 → JSON（字段与前端 MOCK_PLUGINS 一致） */
private fun pluginListJson(vm: MainViewModel): JSONArray {
    val arr = JSONArray()
    runCatching {
        Plugins.list(vm.appContext()).forEach { p ->
            arr.put(JSONObject()
                .put("id", p.id)
                .put("name", if (p.name.isNotEmpty()) p.name else p.id)
                .put("version", p.version)
                .put("size", "${p.jar.length() / 1024} KB")
                .put("enabled", p.enabled)
                .put("desc", p.jar.name))
        }
    }
    return arr
}

/** 配置项摘要 → JSON */
private fun prefListJson(): JSONArray {
    val arr = JSONArray()
    fun put(key: String, label: String, value: String) {
        arr.put(JSONObject().put("key", key).put("label", label).put("value", value))
    }
    put("themeMode", "主题", when (Prefs.themeMode) {
        "light" -> "浅色"; "dark" -> "深色"; else -> "跟随系统"
    })
    put("reduceMotion", "减少动效", if (Prefs.reduceMotion) "开" else "关闭")
    put("targetVersion", "MC 版本", Prefs.targetVersion)
    put("maxHeapMb", "JVM 最大堆", "${Prefs.maxHeapMb} MB")
    put("autoConnect", "启动后自动连接", if (Prefs.autoConnect) "开" else "关")
    put("nearRadius", "靠近提醒半径", "${Prefs.nearRadius} 格")
    put("keepAwake", "保持唤醒", if (Prefs.keepAwake) "开" else "关")
    put("pluginsEnabled", "插件总开关", if (Prefs.pluginsEnabled) "开" else "关")
    return arr
}

/** BotCtl 面板状态 → JSON */
private fun botctlJson(): JSONObject {
    val o = JSONObject()
    o.put("connected", BotCtlPrefs.configured())
    o.put("status", JSONObject()
        .put("players", 0)
        .put("online", false)
        .put("coord", "-- / -- / --")
        .put("hp", "-- / 20")
        .put("food", "-- / 20")
        .put("uptime", "--")
        .put("server", Prefs.serverHost))
    o.put("whitelist", JSONArray())
    o.put("tools", JSONArray())
    o.put("chat", JSONObject().put("enabled", false).put("interval", 30).put("content", ""))
    o.put("maps", JSONArray())
    return o
}

/**
 * MainUiState + PerfUi → JSON。字段名与前端 app.js 的期望保持一致。
 *
 * 性能指标现在是独立 state（见 PerfUi 的注释），所以这里要两个一起转。
 */
private fun MainUiState.toJson(perf: PerfUi): JSONObject {
    return JSONObject().apply {
        put("pill", JSONObject().put("text", pill.text).put("kind", pill.kind.name.lowercase()))
        put("running", running)
        put("btnRunText", btnRunText)
        put("btnRunDanger", btnRunDanger)
        put("btnRunEnabled", btnRunEnabled)
        put("installing", installing)
        put("envDetail", envDetail)
        put("btnInstallVisible", btnInstallVisible)
        put("address", address)
        put("lanAddress", lanAddress)
        put("lanKind", lanKind)
        put("lanLabel", lanLabel)
        put("route", route)
        put("footer", footer)
        put("queue", JSONObject()
            .put("big", queue.big)
            .put("sub", queue.sub)
            .put("kind", queue.kind.name.lowercase()))
        put("player", JSONObject()
            .put("state", player.state)
            .put("stateKind", player.stateKind.name.lowercase())
            .put("hp", player.hp)
            .put("food", player.food)
            .put("hpText", player.hpText)
            .put("foodText", player.foodText)
            .put("coords", player.coords)
            .put("level", player.level)
            .put("hpColor", player.hpColor.name.lowercase())
            .put("hint", player.hint))
        put("cpu", perf.cpu)
        put("rss", perf.rss)
        put("net", perf.net)
        put("uptime", perf.uptime)
        put("threads", perf.threads)
        put("batt", perf.batt)
        put("cpuHistory", JSONArray(perf.cpuHistory))
        put("serverLine", serverLine)
        put("serverMotd", serverMotd ?: JSONObject.NULL)
        put("statusHint", statusHint)
    }
}

/** 简单判断颜色是深是浅（用于决定 html[data-theme]） */
private fun androidx.compose.ui.graphics.Color.luminanceIsDark(): Boolean {
    val r = (red * 255).toInt()
    val g = (green * 255).toInt()
    val b = (blue * 255).toInt()
    return (0.299 * r + 0.587 * g + 0.114 * b) < 128
}

/** 取 Application 上下文（AndroidViewModel.getApplication()） */
private fun MainViewModel.appContext(): Context = getApplication<Application>()
