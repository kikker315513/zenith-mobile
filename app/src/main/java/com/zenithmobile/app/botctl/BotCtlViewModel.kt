package com.zenithmobile.app.botctl

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

/** 账号条目 */
data class BotAccount(val name: String, val type: String) // premium | offline
/** 服务器条目 */
data class BotServer(val addr: String)
/** 日志条目 */
data class BotLog(val level: String, val category: String, val text: String)

/**
 * BotCtl 控制台 ViewModel。管理 8 个 Tab 的状态、轮询、SSE 日志。
 */
class BotCtlViewModel(app: Application) : AndroidViewModel(app) {

    val dash = mutableStateOf<JSONObject?>(null)
    val statusText = mutableStateOf("")
    val whitelist = mutableStateOf<JSONObject?>(null)
    val logs = mutableStateOf<List<BotLog>>(emptyList())
    val connected = mutableStateOf(false)
    val busy = mutableStateOf("")
    val error = mutableStateOf("")
    val logFilter = mutableStateOf(0) // 0全部 1个人死亡 2服务器死亡 3附近玩家 4聊天 5系统

    val chatState = mutableStateOf<JSONObject?>(null)
    val raidState = mutableStateOf<JSONObject?>(null)
    val drinkState = mutableStateOf<JSONObject?>(null)
    val mapFiles = mutableStateOf<List<String>>(emptyList())
    val mapHost = mutableStateOf(0L)

    val accounts = mutableStateOf<List<BotAccount>>(emptyList())
    val servers = mutableStateOf<List<BotServer>>(emptyList())
    val deviceCode = mutableStateOf("")

    private var pollJob: Job? = null
    private var sseJob: Job? = null
    private val logBuffer = ArrayDeque<BotLog>()

    init { BotCtlPrefs.init(app); loadLocal() }

    private fun loadLocal() {
        accounts.value = runCatching {
            val a = JSONArray(BotCtlPrefs.accountsJson)
            (0 until a.length()).map { val o = a.getJSONObject(it); BotAccount(o.optString("n"), o.optString("t")) }
        }.getOrDefault(emptyList())
        servers.value = runCatching {
            val a = JSONArray(BotCtlPrefs.serversJson)
            (0 until a.length()).map { BotServer(a.optString(it)) }
        }.getOrDefault(emptyList())
    }

    fun saveAccounts() {
        val a = JSONArray()
        accounts.value.forEach { a.put(JSONObject().put("n", it.name).put("t", it.type)) }
        BotCtlPrefs.accountsJson = a.toString()
    }

    fun saveServers() {
        val a = JSONArray()
        servers.value.forEach { a.put(it.addr) }
        BotCtlPrefs.serversJson = a.toString()
    }

    fun addAccount(name: String, offline: Boolean) {
        if (name.isBlank()) return
        accounts.value = accounts.value + BotAccount(name.trim(), if (offline) "offline" else "premium")
        saveAccounts()
    }

    fun removeAccount(name: String) {
        accounts.value = accounts.value.filterNot { it.name == name }
        saveAccounts()
    }

    fun addServer(addr: String) {
        if (addr.isBlank()) return
        val a = addr.trim()
        if (a !in servers.value.map { it.addr }) {
            servers.value = servers.value + BotServer(a); saveServers()
        }
    }

    /** 自动连接：读插件生成的 config.json 拿凭据，无需手动填 */
    fun autoConnect() {
        viewModelScope.launch {
            busy.value = "读取插件配置…"
            error.value = ""
            val ok = withContext(Dispatchers.IO) {
                BotCtlAuto.applyToPrefs(getApplication())
            }
            if (!ok) {
                busy.value = ""
                error.value = "未找到插件配置（先启动一次代理，让 botctl-panel 生成配置）"
                return@launch
            }
            busy.value = "连接面板…"
            if (BotCtlApi.ensureLogin()) {
                connected.value = true
                busy.value = ""
                startPolling()
                startSse()
                refreshAll()
            } else {
                busy.value = ""
                error.value = "自动登录失败，请在「面板」页手动检查"
            }
        }
    }

    /** 连接面板：登录 + 开始轮询 + SSE */
    fun connect() {
        error.value = ""
        viewModelScope.launch {
            busy.value = "连接面板…"
            if (!BotCtlApi.ensureLogin()) {
                error.value = "登录失败，检查地址/账号/密码"
                busy.value = ""; return@launch
            }
            connected.value = true
            busy.value = ""
            startPolling()
            startSse()
            refreshAll()
        }
    }

    fun disconnect() {
        pollJob?.cancel(); sseJob?.cancel()
        pollJob = null; sseJob = null
        connected.value = false
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching {
                    BotCtlApi.dashboard().getOrNull()?.let { dash.value = it }
                    BotCtlApi.command("status").getOrNull()?.let { statusText.value = it }
                    BotCtlApi.chatGet().getOrNull()?.let { chatState.value = it }
                    BotCtlApi.raidGet().getOrNull()?.let { raidState.value = it }
                    BotCtlApi.drinkGet().getOrNull()?.let { drinkState.value = it }
                }
                delay(4000)
            }
        }
    }

    /** SSE 日志流（简化：用命令轮询代替 SSE，避免长连接占用；后续可换真 SSE） */
    private fun startSse() {
        sseJob?.cancel()
        sseJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                val r = BotCtlApi.command("log tail").getOrNull()
                if (!r.isNullOrBlank()) {
                    r.lines().takeLast(200).forEach { line -> appendLog(line) }
                }
                delay(3000)
            }
        }
    }

    private fun appendLog(line: String) {
        val cat = when {
            line.contains("死亡") || line.contains("Death") -> "个人死亡"
            line.contains("Visual Range") || line.contains("附近") -> "附近玩家"
            line.contains("«") || line.contains("<") -> "聊天"
            else -> "系统"
        }
        val item = BotLog("", cat, line)
        synchronized(logBuffer) {
            logBuffer.addLast(item)
            while (logBuffer.size > 600) logBuffer.removeFirst()
            logs.value = logBuffer.toList().takeLast(200)
        }
    }

    fun clearLogs() { synchronized(logBuffer) { logBuffer.clear(); logs.value = emptyList() } }

    fun refreshWhitelist() {
        viewModelScope.launch(Dispatchers.IO) {
            BotCtlApi.whitelist().getOrNull()?.let { whitelist.value = it }
        }
    }

    /** 供 UI 在后台执行面板 API 调用 */
    fun api(action: suspend () -> Unit) { viewModelScope.launch(Dispatchers.IO) { action() } }

    fun refreshAll() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                BotCtlApi.dashboard().getOrNull()?.let { dash.value = it }
                BotCtlApi.whitelist().getOrNull()?.let { whitelist.value = it }
            }
        }
    }

    /** 执行命令并显示输出 */
    fun runCommand(cmd: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            busy.value = "执行中…"
            val r = withContext(Dispatchers.IO) { BotCtlApi.command(cmd) }
            busy.value = ""
            onResult(r.getOrElse { "失败：${it.message}" })
        }
    }

    fun connectBot() = runCommand("connect") { }
    fun disconnectBot() = runCommand("disconnect") { }
    fun switchServer(addr: String, onResult: (String) -> Unit) =
        runCommand("server $addr") { runCommand("connect") { onResult(it) } }

    fun whitelistAdd(name: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { BotCtlApi.whitelistAdd(name) }
            onResult(if (r.isSuccess) "已添加" else "失败：${r.exceptionOrNull()?.message}")
            refreshAll()
        }
    }

    fun whitelistRemove(name: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { BotCtlApi.whitelistAdd(name, remove = true) }
            onResult(if (r.isSuccess) "已删除" else "失败：${r.exceptionOrNull()?.message}")
            refreshAll()
        }
    }

    fun switchAccount(acc: BotAccount, onResult: (String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            BotCtlApi.command("disconnect")
            if (acc.type == "premium") {
                BotCtlApi.command("auth type deviceCode")
                if (BotCtlPrefs.lastPremium != acc.name) BotCtlApi.command("auth clear")
                BotCtlPrefs.lastPremium = acc.name
            } else {
                BotCtlApi.command("unsupported auth type offline")
                BotCtlApi.command("unsupported auth offlineUsername ${acc.name}")
            }
            val r = BotCtlApi.command("connect")
            withContext(Dispatchers.Main) { onResult(r.getOrElse { "失败" }) }
        }
    }

    fun generateMap(radius: Int, onResult: (String) -> Unit) {
        viewModelScope.launch {
            busy.value = "生成地图…"
            withContext(Dispatchers.IO) {
                BotCtlApi.command("map generate $radius")
                delay(3000)
                BotCtlApi.command("map render all")
                delay(5000)
            }
            busy.value = ""
            loadMapIndex()
            onResult("已生成")
        }
    }

    fun loadMapIndex() {
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis() / 1000
            for (d in longArrayOf(0, -1, 1, -2, 2, -3, 3, -5, 5, -8, 8, -15, 15, -30, 30)) {
                val bucket = (now + d) / 20 + BotCtlPrefs.host.hashCode() % 3 // 近似时钟偏移
                val r = BotCtlApi.mapIndex(bucket).getOrNull() ?: continue
                val files = r.optJSONArray("files") ?: continue
                val names = (0 until files.length()).map { files.getJSONObject(it).optString("n") }
                mapHost.value = bucket
                mapFiles.value = names
                break
            }
        }
    }

    fun deleteMap(name: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { BotCtlApi.mapsDelete(listOf(name)) }
            loadMapIndex()
        }
    }

    fun clearMaps() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { BotCtlApi.mapsClear() }
            loadMapIndex()
        }
    }

    override fun onCleared() { super.onCleared(); disconnect() }
}
