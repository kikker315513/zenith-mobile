package com.zenithmobile.app

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * 多账号。
 *
 * 一个「账号」= 一整套独立配置（服务器、端口、账号类型、登录指令、堆大小…）
 * + 一个独立的工作目录（config.json / 日志 / 状态文件 / 插件）。
 *
 * 实现上用**键前缀**隔离配置：
 *  - 主账号（`main`）沿用原来的 key（`server_host`…），老用户升级后配置一动不动；
 *  - 其它账号用 `acct_<id>:server_host`。
 * 这套前缀由 [Prefs] 内部的 Store 透明加/去，所有 `Prefs.xxx` 调用点不用改。
 */
object Accounts {

    const val MAIN = "main"
    private const val NAME = "zenith_accounts"

    data class Item(val id: String, val label: String)

    private var appCtx: Context? = null
    private var items: MutableList<Item> = mutableListOf()
    private var active: String = MAIN

    /** 变更计数：Compose 读它来触发重组（Accounts 不是 State 对象） */
    var rev by mutableStateOf(0)
        private set

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        val sp = sp()
        items = decode(sp.getString("list", null)).ifEmpty { mutableListOf() }.toMutableList()
        if (items.isEmpty()) items.add(Item(MAIN, "默认"))
        active = sp.getString("active", MAIN) ?: MAIN
        if (items.none { it.id == active }) active = items.first().id
    }

    private fun sp() = appCtx!!.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    private fun decode(raw: String?): List<Item> = runCatching {
        val arr = JSONArray(raw ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id")
            if (id.isEmpty()) null else Item(id, o.optString("label").ifEmpty { id })
        }
    }.getOrDefault(emptyList())

    private fun persist() {
        rev++
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("id", it.id).put("label", it.label)) }
        sp().edit().putString("list", arr.toString()).putString("active", active).apply()
    }

    fun list(): List<Item> = items.toList()

    val activeId: String get() = active

    fun activeItem(): Item = items.firstOrNull { it.id == active } ?: Item(MAIN, "默认")

    fun isMain(): Boolean = active == MAIN

    fun idOf(label: String): String? = items.firstOrNull { it.label == label }?.id

    fun labelOf(id: String): String = items.firstOrNull { it.id == id }?.label ?: id

    /** 配置键前缀。主账号为空串 —— 保证老配置零迁移 */
    fun prefixFor(id: String): String = if (id == MAIN) "" else "acct_$id:"

    fun keyPrefix(): String = prefixFor(Scope.current())

    /** 日志前缀：只有一个账号时不加，免得刷屏 */
    fun tagOf(id: String): String = if (items.size <= 1) "" else "[${labelOf(id)}] "

    /** 这个账号已经用掉的监听端口 */
    fun usedPorts(except: String? = null): Set<Int> =
        items.filter { it.id != except }.map { Scope.with(it.id) { Prefs.bindPort } }.toSet()

    /** 新建账号时挑一个没被占的端口（主账号默认 25565，第二个起 25566…） */
    fun freePort(): Int {
        val used = usedPorts()
        var p = 25565
        while (used.contains(p)) p++
        return p
    }

    /** 切换当前账号（只改指针，不负责起停代理） */
    fun switchTo(id: String): Boolean {
        if (items.none { it.id == id } || id == active) return false
        active = id
        persist()
        return true
    }

    /** 新建账号，返回新账号（自动切过去） */
    fun create(ctx: android.content.Context, label: String): Item {
        val id = "a" + System.currentTimeMillis().toString(36).takeLast(6)
        val item = Item(id, label.ifBlank { "账号 ${items.size + 1}" })
        items.add(item)
        active = id
        persist()

        // 新账号的初始配置：端口必须错开，否则两个号同时跑会抢 25565。
        //
        // ★ 插件要保持开启：血量/坐标/队列/附近玩家都是内置状态桥插件写文件喂给 App 的，
        //   1.3.4 曾把子账号 pluginsEnabled 整体关掉，结果子账号状态永远空白。
        //   面板插件 (botctl-panel.jar) 才需要停用 —— 它固定起 8080 HTTP 服务，多开会撞端口。
        Scope.with(id) {
            Prefs.bindPort = freePort()
            Prefs.maxHeapMb = 384
            runCatching {
                val pd = java.io.File(ConfigRepo.dir(ctx), "plugins").apply { mkdirs() }
                // 根目录已经有的插件（状态桥 / 面板）拷一份过来
                java.io.File(ConfigRepo.root(ctx), "plugins").listFiles()?.forEach { src ->
                    if (src.isFile && (src.name.endsWith(".jar") || src.name.endsWith(".disabled"))) {
                        runCatching { src.copyTo(java.io.File(pd, src.name), overwrite = true) }
                    }
                }
                val panel = java.io.File(pd, "botctl-panel.jar")
                if (panel.exists() && !java.io.File(pd, "botctl-panel.jar.disabled").exists()) {
                    panel.renameTo(java.io.File(pd, "botctl-panel.jar.disabled"))
                }
                Prefs.subPanelOff = true
            }
        }
        return item
    }

    /** 删除账号（主账号不可删；删完自动切回主账号） */
    fun remove(id: String): Boolean {
        if (id == MAIN) return false
        val gone = items.removeAll { it.id == id }
        if (!gone) return false
        if (active == id) active = MAIN
        persist()
        return true
    }

    fun rename(id: String, label: String): Boolean {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0 || label.isBlank()) return false
        items[i] = items[i].copy(label = label.trim())
        persist()
        return true
    }
}
