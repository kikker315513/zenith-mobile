package com.zenithmobile.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * L1 文件通道：读写 `<插件目录>/<插件id>/panel.json`。
 *
 * 约定（见《插件面板规范》）：
 *  - 首次打开面板时，把 schema 里的 default 补进文件，插件直接读得到；
 *  - 用户改一个值，整文件原子替换（写 .tmp 再 rename），`__rev` 自增；
 *  - 插件自己写回这个文件并把 `__rev` 自增，App 下次读到就会刷新界面；
 *  - 不碰文件里 schema 之外的键 —— 插件可能在里面存自己的东西。
 */
class PanelStore(pluginDir: File, fileName: String) {

    val file: File = File(pluginDir, safeName(fileName))

    private fun safeName(name: String): String {
        // 路径只允许落在插件自己的目录里
        val n = name.trim().replace('\\', '/')
        if (n.isEmpty() || n.contains("..") || n.startsWith("/") || n.contains('/')) {
            return PluginPanels.DEFAULT_STATE_FILE
        }
        return n.ifEmpty { PluginPanels.DEFAULT_STATE_FILE }
    }

    @Synchronized
    fun load(): JSONObject {
        file.parentFile?.mkdirs()
        if (!file.exists()) return JSONObject()
        return runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() }
    }

    fun rev(): Int = load().optInt("__rev", 0)

    /** 文件不存在或缺少字段时补默认值；返回是否写过盘。 */
    @Synchronized
    fun ensureDefaults(fields: List<PluginPanels.Field>): Boolean {
        val root = load()
        var dirty = !file.exists()
        for (f in fields) {
            if (f.type in setOf("button", "stat", "log", "group")) continue
            if (has(root, f.key)) continue
            val v = PluginPanels.defaultValue(f) ?: continue
            putNested(root, f.key, v)
            dirty = true
        }
        if (dirty) write(root)
        return dirty
    }

    fun get(key: String): Any? = readNested(load(), key)

    @Synchronized
    fun set(key: String, value: Any?): Result<Unit> = runCatching {
        val root = load()
        putNested(root, key, value ?: JSONObject.NULL)
        bumpRev(root)
        write(root)
    }

    @Synchronized
    fun setMany(values: Map<String, Any?>): Result<Unit> = runCatching {
        val root = load()
        values.forEach { (k, v) -> putNested(root, k, v ?: JSONObject.NULL) }
        bumpRev(root)
        write(root)
    }

    private fun bumpRev(root: JSONObject) {
        root.put("__rev", root.optInt("__rev", 0) + 1)
        root.put("__updatedAt", System.currentTimeMillis())
    }

    private fun write(root: JSONObject) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(root.toString(2))
        // 同目录 rename 在 ext4/f2fs 上是原子的：插件不会读到写了一半的文件
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    // ---------------- 嵌套 key（a.b.c） ----------------

    private fun parts(key: String) = key.split('.').filter { it.isNotEmpty() }

    private fun has(root: JSONObject, key: String): Boolean {
        val p = parts(key)
        var cur: Any? = root
        for (i in p.indices) {
            cur = when (val c = cur) {
                is JSONObject -> if (c.has(p[i])) c.opt(p[i]) else return false
                else -> return false
            }
            if (i == p.size - 1) return true
        }
        return false
    }

    private fun readNested(root: JSONObject, key: String): Any? {
        val p = parts(key)
        var cur: Any? = root
        for (i in p.indices) {
            val c = cur as? JSONObject ?: return null
            if (!c.has(p[i])) return null
            cur = c.opt(p[i])
        }
        return if (cur == JSONObject.NULL) null else cur
    }

    private fun putNested(root: JSONObject, key: String, value: Any?) {
        val p = parts(key)
        if (p.isEmpty()) return
        var cur = root
        for (i in 0 until p.size - 1) {
            var next = cur.optJSONObject(p[i])
            if (next == null) {
                next = JSONObject()
                cur.put(p[i], next)
            }
            cur = next
        }
        cur.put(p.last(), value ?: JSONObject.NULL)
        // JSONArray 直接 put 会存成引用，写入前转成字符串更保险
        if (value is JSONArray) cur.put(p.last(), value)
    }
}
