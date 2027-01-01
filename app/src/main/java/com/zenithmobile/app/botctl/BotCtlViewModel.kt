package com.zenithmobile.app.botctl

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zenithmobile.app.Accounts
import com.zenithmobile.app.BotCtlPlugin
import com.zenithmobile.app.ConfigRepo
import com.zenithmobile.app.ProxyRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 一次操作的结果，显示在页面底部 */
data class BotResult(val title: String, val text: String, val ok: Boolean)

/**
 * BotCtl 控制台 ViewModel。
 *
 * ★ 只在页面打开时轮询（open / close），而且只查当前分页要用的数据。
 *   以前进过一次就一直在后台跑，每 3 秒还发一条代理根本不认识的 `log tail`，白白耗电。
 * ★ 断了会自己重连；代理重启后旧登录失效也会自动重新登录。
 */
class BotCtlViewModel(app: Application) : AndroidViewModel(app) {

    val dash = mutableStateOf<JSONObject?>(null)
    val statusText = mutableStateOf("")
    val whitelist = mutableStateOf<JSONObject?>(null)
    val connected = mutableStateOf(false)
    val busy = mutableStateOf("")

    /** 连不上时的原因，顶部横幅显示 */
    val error = mutableStateOf("")

    /** 最近一次操作的结果，底部显示 */
    val result = mutableStateOf<BotResult?>(null)

    val modules = mutableStateOf<Map<String, Boolean>>(emptyMap())
    val targets = mutableStateOf<Set<String>?>(null)
    val chatState = mutableStateOf<JSONObject?>(null)
    val raidState = mutableStateOf<JSONObject?>(null)
    val drinkState = mutableStateOf<JSONObject?>(null)
    val mapFiles = mutableStateOf<List<String>>(emptyList())

    var tab by mutableIntStateOf(0)
        private set

    /** 袭击助手窗口开着时才查它的状态 */
    @Volatile
    var raidOpen = false

    private var loop: Job? = null
    private var owner = ""

    /** 操作排队执行：连点几个开关时按顺序来，不会互相打架 */
    private val lock = Mutex()

    init { BotCtlPrefs.init(app) }

    /** 机器人此刻真的在服里（排队不算） */
    val online: Boolean get() = dash.value?.optBoolean("connected") == true

    // ---------------- 打开 / 关闭 ----------------

    fun open() {
        // 换了查看的账号：上一个号的数据不能留着
        val who = Accounts.activeId
        if (owner != who) {
            owner = who
            clearData()
            BotCtlPrefs.cookie = ""
        }
        if (loop?.isActive == true) return
        loop = viewModelScope.launch(Dispatchers.IO) { runLoop() }
    }

    fun close() {
        loop?.cancel()
        loop = null
        connected.value = false
        busy.value = ""
    }

    fun reconnect() {
        close()
        BotCtlPrefs.cookie = ""
        open()
    }

    fun selectTab(i: Int) {
        tab = i
        result.value = null
        if (connected.value) viewModelScope.launch(Dispatchers.IO) { loadTab(first = true) }
    }

    private fun clearData() {
        dash.value = null; statusText.value = ""; whitelist.value = null
        modules.value = emptyMap(); targets.value = null
        chatState.value = null; raidState.value = null; drinkState.value = null
        mapFiles.value = emptyList(); result.value = null; error.value = ""
    }

    private suspend fun runLoop() {
        var misses = 0
        var round = 0
        while (viewModelScope.isActive) {
            if (!connected.value) {
                if (dash.value == null) busy.value = "连接面板…"
                val why = connectOnce()
                busy.value = ""
                if (why != null) {
                    error.value = why
                    delay(4000)
                    continue
                }
                error.value = ""
                connected.value = true
                misses = 0
                round = 0
                loadTab(first = true)
            }
            val r = BotCtlApi.dashboard()
            r.onSuccess { dash.value = it; misses = 0 }
            if (r.isFailure && ++misses >= 2) {
                connected.value = false
                dash.value = null
                continue
            }
            loadTab(first = round % 5 == 4)
            round++
            delay(3000)
        }
    }

    /** 连一次。成功返回 null，失败返回给人看的原因 */
    private suspend fun connectOnce(): String? {
        val ctx = getApplication<Application>()
        if (!BotCtlPrefs.manual) {
            if (!ProxyRunner.isAlive) return "代理没在运行。先回主页启动代理，这里会自动连上。"
            val plugin = BotCtlPlugin.detect(ctx)
                ?: return "这个账号没有装面板插件。到「插件」页点一键安装，再重启代理。"
            if (!plugin.enabled) {
                return if (Accounts.activeId == Accounts.list().firstOrNull()?.id)
                    "面板插件被停用了。到「插件」页打开 BotCtl，再重启代理。"
                else "子账号默认不开面板（端口会和主账号撞）。切回主账号就能用。"
            }
            if (!BotCtlAuto.applyToPrefs(ctx)) return "代理还在启动，面板马上就好…"
        }
        return BotCtlApi.ensureLogin().exceptionOrNull()?.let { it.message ?: "登录面板失败" }
    }

    /** 当前分页要的数据。first=true 时顺带刷新变化慢的部分 */
    private suspend fun loadTab(first: Boolean) {
        when (tab) {
            0 -> BotCtlApi.command("status").onSuccess { statusText.value = it }
            1 -> if (first) BotCtlApi.whitelist().onSuccess { whitelist.value = it }
            2 -> {
                if (first) lock.withLock { BotCtlOps.modules().onSuccess { modules.value = it } }
                if (raidOpen) loadRaid()
            }
            3 -> BotCtlApi.chatGet().onSuccess { chatState.value = it }
            4 -> if (first) loadMaps()
        }
    }

    // ---------------- 操作 ----------------

    private fun act(title: String, block: suspend () -> Result<String>) {
        viewModelScope.launch {
            lock.withLock {
                busy.value = title
                val r = withContext(Dispatchers.IO) { block() }
                busy.value = ""
                result.value = BotResult(title, r.getOrElse { it.message ?: "失败" }, r.isSuccess)
            }
        }
    }

    fun run(cmd: String, title: String = cmd) = act(title) { BotCtlOps.run(cmd) }

    fun fail(title: String, why: String) { result.value = BotResult(title, why, false) }

    fun refresh() { viewModelScope.launch(Dispatchers.IO) {
        BotCtlApi.dashboard().onSuccess { dash.value = it }
        loadTab(first = true)
    } }

    fun setModule(key: String, label: String, on: Boolean) = act("$label · ${if (on) "开启" else "关闭"}") {
        BotCtlOps.setModule(key, on).map {
            modules.value = it
            if (it[key] == on) "已${if (on) "开启" else "关闭"}" else throw Exception("代理没有接受这次修改")
        }
    }

    fun loadTargets() { viewModelScope.launch(Dispatchers.IO) {
        lock.withLock { BotCtlOps.targets().onSuccess { targets.value = it } }
    } }

    fun setTarget(id: String, on: Boolean) = act("自动攻击目标") {
        BotCtlOps.setTarget(id, on).map {
            targets.value = it
            if (on) "已加入 $id" else "已移除 $id"
        }
    }

    fun whitelistAdd(name: String, done: () -> Unit) = act("添加白名单") {
        BotCtlOps.whitelist(name, true).also { r ->
            BotCtlApi.whitelist().onSuccess { whitelist.value = it }
            if (r.isSuccess) withContext(Dispatchers.Main) { done() }
        }
    }

    fun whitelistRemove(name: String) = act("删除白名单") {
        BotCtlOps.whitelist(name, false).also { BotCtlApi.whitelist().onSuccess { whitelist.value = it } }
    }

    // ---- 喊话 ----

    fun saveChat(messages: List<String>, interval: Int, jitter: Int, suffix: Boolean, enable: Boolean?) =
        act(if (enable == true) "开启喊话" else "保存喊话设置") {
            BotCtlApi.chatSet {
                put("messages", JSONArray(messages))
                put("intervalSec", interval)
                put("jitterSec", jitter)
                put("letterSuffix", suffix)
                if (enable != null) put("enabled", enable)
            }.map {
                chatState.value = it
                if (enable == true) "已开启，约 $interval 秒后发第一条" else "已保存"
            }
        }

    fun stopChat() = act("停止喊话") {
        BotCtlApi.chatSet { put("enabled", false) }.map { chatState.value = it; "已停止" }
    }

    fun sendChatNow() = act("立即喊话") {
        // 插件不管有没有发出去都回「已发送」，所以这里自己先看在不在服里
        if (!online) Result.failure(Exception("机器人还没进服，先点「上线」"))
        else BotCtlApi.chatSend().map { chatState.value = it; "已发送：${it.optString("lastText")}" }
    }

    // ---- 袭击助手 / 喝瓶 ----

    private suspend fun loadRaid() {
        BotCtlApi.raidGet().onSuccess { raidState.value = it }
        BotCtlApi.drinkGet().onSuccess { drinkState.value = it }
    }

    fun openRaid() {
        raidOpen = true
        viewModelScope.launch(Dispatchers.IO) { loadRaid() }
    }

    fun raid(title: String, block: suspend () -> Result<JSONObject>) =
        act(title) { block().map { raidState.value = it; "好了" } }

    fun drink(title: String, block: suspend () -> Result<JSONObject>) =
        act(title) {
            block().map { drinkState.value = it; it.optString("lastResult").ifEmpty { "好了" } }
        }

    // ---- 地图 ----

    /**
     * ★ 本机直接列 maps 目录。面板的 /maps/index_xxx.json 是作者电脑上一个定时脚本生成的，
     *   手机上根本没有，所以以前地图明明生成了，列表却永远是空的。
     */
    private fun loadMaps() {
        mapFiles.value = if (BotCtlApi.isLocal()) {
            mapDir().listFiles { f -> f.isFile && f.name.endsWith(".png") && f.length() > 0 }
                ?.sortedByDescending { it.lastModified() }?.take(40)?.map { it.name }.orEmpty()
        } else remoteMaps()
    }

    private fun mapDir() = File(ConfigRepo.dir(getApplication()), "maps")

    /** 远程面板：索引文件名带 20 秒一格的时间戳，往前后各试几格（两边时钟可能有偏差） */
    private fun remoteMaps(): List<String> {
        val now = System.currentTimeMillis() / 20_000
        for (d in longArrayOf(0, -1, 1, -2, 2, -3, 3, -4, 4)) {
            val files = BotCtlApi.mapIndex(now + d).getOrNull()?.optJSONArray("files") ?: continue
            return (0 until files.length()).map { files.getJSONObject(it).optString("n") }.take(40)
        }
        return emptyList()
    }

    fun refreshMaps() { viewModelScope.launch(Dispatchers.IO) { loadMaps(); MapImages.changed() } }

    fun generateMap(view: Int) = act("生成地图") {
        if (!online) Result.failure(Exception("机器人还没进服，没有区块可以画。先点「上线」"))
        else BotCtlOps.run("map generate ${view.coerceIn(1, 16)}").map { loadMaps(); MapImages.changed(); "已生成，在下面的列表里" }
    }

    fun renderHeldMaps() = act("导出地图画") {
        BotCtlOps.run("map render all").map { out ->
            loadMaps()
            MapImages.changed()
            val n = BotCtlText.field(out, "Map Count")
            if (n.isEmpty() || n == "0") "代理手上没有地图画的画面。先让机器人拿着地图，或走到挂着地图的展示框旁边；已经这样做了还是没有，就让机器人下线再上线，服务器会重新发一次。" else "已导出 $n 张"
        }
    }

    fun deleteMap(name: String) = act("删除地图") {
        deleteMaps(listOf(name)).map { "已删除" }
    }

    fun clearMaps() = act("清空地图") {
        val r = if (BotCtlApi.isLocal()) deleteMaps(mapDir().list()?.filter { it.endsWith(".png") }.orEmpty())
        else BotCtlApi.mapsClear().map { }
        loadMaps()
        MapImages.changed()
        r.map { "已清空" }
    }

    private suspend fun deleteMaps(names: List<String>): Result<Unit> {
        val r = if (BotCtlApi.isLocal()) runCatching {
            names.forEach { n ->
                val f = File(mapDir(), File(n).name)
                if (f.exists() && !f.delete()) throw Exception("删不掉 ${f.name}")
            }
        } else BotCtlApi.mapsDelete(names).map { }
        loadMaps()
        MapImages.changed()
        return r
    }

    override fun onCleared() { super.onCleared(); close() }
}
