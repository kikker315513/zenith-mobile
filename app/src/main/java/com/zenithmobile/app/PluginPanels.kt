package com.zenithmobile.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * 插件面板规范 v1 —— 解析 jar 里 `zenithproxy.plugin.json` 的 `panel` 段。
 *
 * 作者只写数据，App 负责画。这里把 JSON 变成一个不可变的 Spec，
 * 渲染层再按 Spec 生成原生控件；解析阶段就丢掉坏条目，坏一个不影响其他。
 */
object PluginPanels {

    const val SUPPORTED_SPEC = 1
    const val DEFAULT_STATE_FILE = "panel.json"

    data class Option(val v: String, val t: String)

    data class Field(
        val type: String,
        val key: String,
        val label: String,
        val help: String? = null,
        val default: Any? = null,
        val min: Double? = null,
        val max: Double? = null,
        val step: Double? = null,
        val unit: String? = null,
        val options: List<Option> = emptyList(),
        val placeholder: String? = null,
        val maxLen: Int = 200,
        val confirm: Boolean = false,
        val tone: String = "normal",
        val lines: Int = 100,
        val source: String? = null,
        val advanced: Boolean = false,
        val collapsed: Boolean = false,
        val format: String = "text"
    )

    data class Api(
        val base: String,
        val port: Int?,
        val credsFile: String?,
        val userKey: String,
        val passKey: String,
        val login: String?,
        val tokenCookie: String?,
        val read: String,
        val write: String,
        val action: String,
        val log: String
    )

    data class Spec(
        val spec: Int,
        val title: String,
        val desc: String?,
        val icon: String?,
        val order: Int,
        val minApp: String?,
        val stateFile: String,
        val api: Api?,
        val fields: List<Field>,
        val skipped: Int
    ) {
        val readable: Boolean get() = spec <= SUPPORTED_SPEC
    }

    /** 已知控件类型。不在这里的一律跳过（并在页脚提示）。 */
    val KNOWN = setOf("switch", "number", "slider", "text", "secret", "select",
        "multiselect", "button", "stat", "log", "group")

    fun parse(raw: JSONObject?): Spec? {
        if (raw == null) return null
        val spec = raw.optInt("spec", 0)
        val title = raw.optString("title").trim()
        // 标题是必填的：没有标题就没有入口，宁可不出入口也不显示一串 ID
        if (spec <= 0 || title.isEmpty()) return null

        val arr = raw.optJSONArray("schema") ?: JSONArray()
        val fields = ArrayList<Field>(arr.length())
        var skipped = 0
        for (i in 0 until arr.length()) {
            val f = parseField(arr.optJSONObject(i))
            if (f == null) skipped++ else fields.add(f)
        }
        if (fields.isEmpty()) return null

        return Spec(
            spec = spec,
            title = title,
            desc = raw.optString("desc").ifEmpty { null },
            icon = raw.optString("icon").ifEmpty { null },
            order = raw.optInt("order", 100),
            minApp = raw.optString("minApp").ifEmpty { null },
            stateFile = raw.optString("stateFile").ifEmpty { DEFAULT_STATE_FILE },
            api = parseApi(raw.optJSONObject("api")),
            fields = fields,
            skipped = skipped
        )
    }

    private fun parseField(o: JSONObject?): Field? {
        if (o == null) return null
        val type = o.optString("type").lowercase()
        val key = o.optString("key").trim()
        val label = o.optString("label").trim()
        if (type !in KNOWN || key.isEmpty() || label.isEmpty()) return null
        // 只允许文档里写的那套字符，避免作者写进奇怪的东西
        if (!key.matches(Regex("""[A-Za-z0-9_.\-]+"""))) return null

        val opts = ArrayList<Option>()
        val oa = o.optJSONArray("options")
        if (oa != null) {
            for (i in 0 until oa.length()) {
                val item = oa.optJSONObject(i) ?: continue
                val v = item.optString("v")
                if (v.isEmpty()) continue
                opts.add(Option(v, item.optString("t").ifEmpty { v }))
            }
        }
        // select / multiselect 没有可选项就没法用
        if ((type == "select" || type == "multiselect") && opts.isEmpty()) return null

        return Field(
            type = type,
            key = key,
            label = label,
            help = o.optString("help").ifEmpty { null },
            default = if (o.has("default")) o.opt("default") else null,
            min = if (o.has("min")) o.optDouble("min") else null,
            max = if (o.has("max")) o.optDouble("max") else null,
            step = if (o.has("step")) o.optDouble("step") else null,
            unit = o.optString("unit").ifEmpty { null },
            options = opts,
            placeholder = o.optString("placeholder").ifEmpty { null },
            maxLen = o.optInt("maxLen", 200).coerceIn(1, 4096),
            confirm = o.optBoolean("confirm", false),
            tone = o.optString("tone", "normal"),
            lines = o.optInt("lines", 100).coerceIn(10, 2000),
            source = o.optString("source").ifEmpty { null },
            advanced = o.optBoolean("advanced", false),
            collapsed = o.optBoolean("collapsed", false),
            format = o.optString("format", "text")
        )
    }

    private fun parseApi(o: JSONObject?): Api? {
        if (o == null) return null
        val base = o.optString("base").ifEmpty { "http://127.0.0.1:{port}" }
        // 硬性约束：只允许本机回路，别的地址一律不加载
        if (!isLoopback(base)) return null
        return Api(
            base = base,
            port = if (o.has("port")) o.optInt("port") else null,
            credsFile = o.optString("credsFile").ifEmpty { null },
            userKey = o.optString("userKey", "username"),
            passKey = o.optString("passKey", "password"),
            login = o.optString("login").ifEmpty { null },
            tokenCookie = o.optString("tokenCookie").ifEmpty { null },
            read = o.optString("read", "/ui/state").ifEmpty { "/ui/state" },
            write = o.optString("write", "/ui/set").ifEmpty { "/ui/set" },
            action = o.optString("action", "/ui/action").ifEmpty { "/ui/action" },
            log = o.optString("log", "/ui/log").ifEmpty { "/ui/log" }
        )
    }

    fun isLoopback(base: String): Boolean {
        val h = base.substringAfter("://", "").substringBefore('/')
            .substringBefore(':').lowercase()
        return h == "127.0.0.1" || h == "localhost"
    }

    /** 配置里写死的默认值 → panel.json 初始值。 */
    fun defaultValue(f: Field): Any? = when {
        f.default != null && f.default != JSONObject.NULL -> f.default
        f.type == "switch" -> false
        f.type == "number" || f.type == "slider" -> f.min ?: 0.0
        f.type == "text" || f.type == "secret" -> ""
        f.type == "multiselect" -> JSONArray()
        f.type == "select" -> f.options.firstOrNull()?.v ?: ""
        else -> null
    }
}
