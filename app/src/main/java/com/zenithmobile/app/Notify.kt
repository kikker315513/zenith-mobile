package com.zenithmobile.app

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * 把代理的关键事件推到手机外面。
 *
 * 设计原则：优先"不需要电脑、不需要自建服务"的通道（ntfy / pushplus / Telegram），
 * 让普通人三步就能用；OneBot（QQ 机器人）留作进阶选项，并且支持局域网自动搜索。
 */
object Notify {

    /**
     * 一个推送渠道的元数据。界面完全靠这个渲染，不用在 Activity 里写 if-else。
     */
    data class Channel(
        val key: String,
        val label: String,
        val urlTitle: String,
        val urlHint: String,
        val urlDefault: String,
        val needTarget: Boolean,
        val targetTitle: String,
        val targetHint: String,
        val needToken: Boolean,
        val tokenTitle: String,
        val tokenHint: String,
        val needsPc: Boolean,
        val guide: String,
        val helpUrl: String = ""
    )

    val CHANNELS = listOf(
        Channel(
            key = "ntfy",
            label = "ntfy 推送（最简单 · 不用注册）",
            urlTitle = "服务器",
            urlHint = "默认 https://ntfy.sh，不用改",
            urlDefault = "https://ntfy.sh",
            needTarget = true,
            targetTitle = "主题名",
            targetHint = "自己起一个，比如 zhuxiaozhu-zenith",
            needToken = false,
            tokenTitle = "访问令牌（可空）",
            tokenHint = "公共服务器留空即可",
            needsPc = false,
            guide = "① 手机装 ntfy App（应用商店/官网都能装，也有网页版）\n" +
                "② 在 App 里点 + ，订阅一个主题名，比如 zhuxiaozhu-zenith\n" +
                "③ 把同一个主题名填到上面「主题名」里，点测试\n\n" +
                "优点：不用注册、不用电脑。缺点：公共服务器上别人知道主题名也能看到你的推送，" +
                "所以主题名起得随机一点。",
            helpUrl = "https://ntfy.sh"
        ),
        Channel(
            key = "pushplus",
            label = "微信推送（pushplus · 国内推荐）",
            urlTitle = "接口地址",
            urlHint = "固定 https://www.pushplus.plus/send",
            urlDefault = "https://www.pushplus.plus/send",
            needTarget = false,
            targetTitle = "",
            targetHint = "",
            needToken = true,
            tokenTitle = "pushplus token",
            tokenHint = "在 pushplus.plus 微信扫码登录后复制",
            needsPc = false,
            guide = "① 微信打开 pushplus.plus → 扫码登录\n" +
                "② 首页就能看到你的 token，复制\n" +
                "③ 粘到上面，点测试，微信会收到一条消息\n\n" +
                "优点：手机上直接收到微信提醒，国内网络不用折腾。",
            helpUrl = "https://www.pushplus.plus"
        ),
        Channel(
            key = "telegram",
            label = "Telegram Bot（海外推荐）",
            urlTitle = "API 地址",
            urlHint = "默认 https://api.telegram.org",
            urlDefault = "https://api.telegram.org",
            needTarget = true,
            targetTitle = "chat_id",
            targetHint = "你自己的数字 ID，或群/频道的 ID",
            needToken = true,
            tokenTitle = "Bot Token",
            tokenHint = "找 @BotFather 要，形如 123456:ABC-DEF…",
            needsPc = false,
            guide = "① Telegram 里找 @BotFather → /newbot → 拿到 Token\n" +
                "② 先给你的 bot 发一条任意消息（重要，否则它不能给你发）\n" +
                "③ 找 @userinfobot 拿你自己的数字 ID，填到「chat_id」\n" +
                "④ 点测试",
            helpUrl = "https://t.me/BotFather"
        ),
        Channel(
            key = "bark",
            label = "Bark（iPhone 推荐）",
            urlTitle = "服务器",
            urlHint = "默认 https://api.day.app",
            urlDefault = "https://api.day.app",
            needTarget = false,
            targetTitle = "",
            targetHint = "",
            needToken = true,
            tokenTitle = "设备 Key",
            tokenHint = "Bark App 首页那一串",
            needsPc = false,
            guide = "① App Store 装 Bark\n" +
                "② 打开 App，首页那串 key 复制（形如 AbCdEf…）\n" +
                "③ 粘到「设备 Key」，点测试，手机会立刻响",
            helpUrl = "https://apps.apple.com/app/bark/id1403753865"
        ),
        Channel(
            key = "wecom",
            label = "企业微信群机器人",
            urlTitle = "Webhook 地址",
            urlHint = "群设置 → 群机器人 → 复制 Webhook",
            urlDefault = "",
            needTarget = false,
            targetTitle = "",
            targetHint = "",
            needToken = false,
            tokenTitle = "",
            tokenHint = "",
            needsPc = false,
            guide = "① 企业微信群里 → 右上角 … → 群机器人 → 添加\n" +
                "② 复制它的 Webhook 地址，整条粘到上面\n" +
                "③ 点测试\n\n" +
                "家里人都在微信里的话，这个比 QQ 机器人省事得多。",
            helpUrl = ""
        ),
        Channel(
            key = "dingtalk",
            label = "钉钉群机器人",
            urlTitle = "Webhook 地址",
            urlHint = "群设置 → 智能群助手 → 自定义机器人",
            urlDefault = "",
            needTarget = false,
            targetTitle = "",
            targetHint = "",
            needToken = false,
            tokenTitle = "",
            tokenHint = "",
            needsPc = false,
            guide = "① 钉钉群 → 群设置 → 智能群助手 → 添加机器人 → 自定义\n" +
                "② 安全设置里勾「自定义关键词」，填 Zenith（重要，不填会 310000 报错）\n" +
                "③ 复制 Webhook 地址粘到上面，点测试",
            helpUrl = ""
        ),
        Channel(
            key = "discord",
            label = "Discord Webhook",
            urlTitle = "Webhook 地址",
            urlHint = "频道设置 → 整合 → Webhook → 复制地址",
            urlDefault = "",
            needTarget = false,
            targetTitle = "",
            targetHint = "",
            needToken = false,
            tokenTitle = "",
            tokenHint = "",
            needsPc = false,
            guide = "① Discord 里对着频道点齿轮 → 整合 → Webhook → 新建\n" +
                "② 复制 Webhook URL，整条粘到上面\n" +
                "③ 点测试\n\n" +
                "这是纯推送：消息直接发到频道，不需要机器人上线。",
            helpUrl = ""
        ),
        Channel(
            key = "onebot_private",
            label = "QQ 机器人 · 私聊（本机或电脑都行）",
            urlTitle = "OneBot 地址",
            urlHint = "本机 http://127.0.0.1:3000 · 电脑 http://电脑IP:3000",
            urlDefault = "http://127.0.0.1:3000",
            needTarget = true,
            targetTitle = "QQ 号",
            targetHint = "收消息的那个 QQ 号",
            needToken = true,
            tokenTitle = "access_token（可空）",
            tokenHint = "NapCat 里设了才填",
            needsPc = true,
            guide = "QQ 没有「机器人给自己发消息」的官方接口，所以要有一个协议端（NapCat / Lagrange）\n" +
                "替你登录一个 QQ 号。它跑在哪台设备都行 —— 同一台手机也能跑，全程不需要第二台设备。\n\n" +
                "① 协议端开 HTTP 服务，端口 3000\n" +
                "② 点「自动搜索」，会先查本机，再查同一个 WiFi 里的电脑\n" +
                "③ 填收消息的 QQ 号，点测试\n\n" +
                "想在手机上直接跑？用下面那张卡片。",
            helpUrl = "https://napneko.github.io/"
        ),
        Channel(
            key = "onebot_group",
            label = "QQ 机器人 · 群（本机或电脑都行）",
            urlTitle = "OneBot 地址",
            urlHint = "本机 http://127.0.0.1:3000 · 电脑 http://电脑IP:3000",
            urlDefault = "http://127.0.0.1:3000",
            needTarget = true,
            targetTitle = "群号",
            targetHint = "要推送到的 QQ 群号",
            needToken = true,
            tokenTitle = "access_token（可空）",
            tokenHint = "NapCat 里设了才填",
            needsPc = true,
            guide = "步骤和私聊一样，区别只在最后填的是群号，机器人得先被拉进那个群。\n\n" +
                "① 协议端开 HTTP 服务，端口 3000（手机 / 电脑都行）\n" +
                "② 点「自动搜索」，本机会先被查到\n" +
                "③ 填群号，点测试",
            helpUrl = "https://napneko.github.io/"
        ),
        Channel(
            key = "raw",
            label = "自定义 HTTP（进阶）",
            urlTitle = "接口地址",
            urlHint = "会 POST {\"title\":…,\"body\":…}",
            urlDefault = "",
            needTarget = false,
            targetTitle = "",
            targetHint = "",
            needToken = true,
            tokenTitle = "Token（可空）",
            tokenHint = "会放在 Authorization: Bearer",
            needsPc = true,
            guide = "自己搭的服务就选这个：App 会 POST 一段 JSON\n\n" +
                "{\"title\":\"标题\",\"body\":\"正文\"}\n\n" +
                "有 token 就加到 Authorization: Bearer <token>。",
            helpUrl = ""
        )
    )

    fun channelOf(key: String): Channel = CHANNELS.firstOrNull { it.key == key } ?: CHANNELS[0]

    fun kindLabel(kind: String): String = channelOf(kind).label

    private val pool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "zenith-notify").apply { isDaemon = true }
    }

    private val lastSent = HashMap<String, Long>()

    private val connectRe = Regex("""Connected to (.+?)!""")
    private val queueRe = Regex("""Position in queue:\s*(\d+)""")

    // ---------------- 事件抓取 ----------------

    fun scan(ctx: Context, line: String) {
        if (!Prefs.notifyEnabled) return
        if (line.startsWith("[系统]") || line.startsWith("[通知]")) return

        connectRe.find(line)?.let { m ->
            if (Prefs.notifyConnect && throttle("connect", 20_000)) {
                push(ctx, "已连上服务器", "${m.groupValues[1]} · ${Prefs.serverHost}")
            }
            return
        }

        queueRe.find(line)?.let { m ->
            if (Prefs.notifyQueue && throttle("queue", 60_000)) {
                push(ctx, "正在排队", "位置：${m.groupValues[1]}")
            }
            return
        }

        if (Prefs.notifyDisconnect && looksDisconnected(line) && throttle("disc", 20_000)) {
            push(ctx, "连接断开", line.take(160))
        }
    }

    /** 登录验证码（由 Alerts 触发，保证只推一次） */
    fun onDeviceCode(ctx: Context, dc: Alerts.DeviceCode) {
        if (!Prefs.notifyEnabled || !Prefs.notifyLoginCode) return
        push(
            ctx, "微软登录验证码 ${dc.code}",
            "打开 ${dc.url} 输入 ${dc.code}\n15 分钟内有效"
        )
    }

    private fun looksDisconnected(line: String): Boolean {
        val l = line.lowercase()
        if (l.contains("disconnected") || l.contains("lost connection") ||
            l.contains("connection lost") || l.contains("was kicked")
        ) return true
        return l.contains("kicked") || l.contains("timed out")
    }

    private fun throttle(key: String, windowMs: Long): Boolean {
        synchronized(lastSent) {
            val now = System.currentTimeMillis()
            val last = lastSent[key] ?: 0L
            if (now - last < windowMs) return false
            lastSent[key] = now
            return true
        }
    }

    // ---------------- 发送 ----------------

    fun push(ctx: Context, title: String, body: String) {
        val kind = Prefs.notifyKind
        if (Prefs.notifyUrl.isEmpty() && channelOf(kind).urlDefault.isEmpty()) return
        pool.execute {
            val r = runCatching {
                send(kind, Prefs.notifyUrl, Prefs.notifyToken, Prefs.notifyTarget, title, Privacy.text(body))
            }
            r.onSuccess { out ->
                if (out.first in 200..299) LogBus.append("[通知] ${kindLabel(kind)} 推送成功")
                else LogBus.append("[通知] ${kindLabel(kind)} 推送失败 HTTP ${out.first} ${out.second.take(80)}")
            }.onFailure {
                LogBus.append("[通知] 推送失败：${it.message}")
            }
        }
    }

    /** 设置页「测试」按钮：同步发一条，把结果直接返回给界面 */
    fun test(kind: String, url: String, token: String, target: String): String {
        val ch = channelOf(kind)
        if (url.isEmpty() && ch.urlDefault.isEmpty()) return "先填${ch.urlTitle}"
        if (ch.needToken && token.isEmpty() && kind != "onebot_private" && kind != "onebot_group") {
            return "还差 ${ch.tokenTitle}"
        }
        if (ch.needTarget && target.isEmpty()) return "还差 ${ch.targetTitle}"
        return runCatching {
            val (code, body) = send(kind, url, token, target, "测试推送", "收到这条就说明通道通了")
            if (code in 200..299) "发送成功（HTTP $code）\n\n${body.take(300)}"
            else "服务器返回 HTTP $code\n\n${body.take(400)}"
        }.getOrElse { "发送失败：${it.message}" }
    }

    private fun send(
        kind: String, rawUrl: String, token: String, target: String,
        title: String, body: String
    ): Pair<Int, String> {
        val ch = channelOf(kind)
        val url = rawUrl.trim().ifEmpty { ch.urlDefault.trim() }
        val text = "【Zenith】$title\n$body"

        var endpoint = url
        var method = "POST"
        var payload: String? = null
        var contentType = "application/json; charset=utf-8"
        var bearer: String? = token.ifEmpty { null }
        val extra = HashMap<String, String>()

        when (kind) {
            // ntfy：POST <server>/<topic>，正文就是消息体
            "ntfy" -> {
                val base = url.trimEnd('/')
                val topic = target.trim().ifEmpty { "zenith-mobile" }
                endpoint = "$base/$topic"
                payload = text
                contentType = "text/plain; charset=utf-8"
                extra["Tags"] = "robot"
                if (title.all { it.code < 128 }) extra["Title"] = title
            }
            // pushplus：JSON {token,title,content}
            "pushplus" -> {
                endpoint = url.ifEmpty { ch.urlDefault }
                payload = JSONObject()
                    .put("token", token)
                    .put("title", title)
                    .put("content", text)
                    .put("template", "txt")
                    .toString()
            }
            // Telegram：/bot<token>/sendMessage
            "telegram" -> {
                val base = url.trimEnd('/').ifEmpty { "https://api.telegram.org" }
                endpoint = "$base/bot$token/sendMessage"
                payload = JSONObject()
                    .put("chat_id", target)
                    .put("text", text)
                    .put("disable_web_page_preview", true)
                    .toString()
                bearer = null
            }
            // Bark：POST /push
            "bark" -> {
                val base = url.trimEnd('/').ifEmpty { "https://api.day.app" }
                endpoint = "$base/push"
                payload = JSONObject()
                    .put("device_key", token)
                    .put("title", title)
                    .put("body", text)
                    .put("group", "Zenith")
                    .toString()
                bearer = null
            }
            // 企业微信 / 钉钉：webhook + 固定结构
            "wecom", "dingtalk" -> {
                payload = JSONObject()
                    .put("msgtype", "text")
                    .put("text", JSONObject().put("content", text))
                    .toString()
                bearer = null
            }
            // OneBot 11：直接 POST 到具体接口，扁平参数
            "onebot_private" -> {
                val base = if (url.contains("/send_")) url else url.trimEnd('/') + "/send_private_msg"
                endpoint = base
                payload = JSONObject()
                    .put("user_id", target.toLongOrNull() ?: 0L)
                    .put("message", text)
                    .toString()
            }
            "onebot_group" -> {
                val base = if (url.contains("/send_")) url else url.trimEnd('/') + "/send_group_msg"
                endpoint = base
                payload = JSONObject()
                    .put("group_id", target.toLongOrNull() ?: 0L)
                    .put("message", text)
                    .toString()
            }
            "discord" -> {
                payload = JSONObject()
                    .put("content", text)
                    .put("username", "Zenith Mobile")
                    .toString()
                bearer = null
            }
            else -> {
                payload = JSONObject().put("title", title).put("body", text).toString()
            }
        }

        if (method == "POST" && payload == null) payload = text

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8000
            readTimeout = 8000
            doOutput = true
            setRequestProperty("Content-Type", contentType)
            setRequestProperty("User-Agent", "ZenithMobile/1.3")
            bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
            extra.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            conn.outputStream.use { it.write((payload ?: "").toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val resp = runCatching {
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                stream?.bufferedReader()?.use { rd -> rd.readText() }.orEmpty()
            }.getOrDefault("")
            code to resp
        } finally {
            conn.disconnect()
        }
    }

    // 保留一个编码工具，某些老接口需要
    @Suppress("unused")
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
