package com.zenithmobile.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/**
 * 不开游戏、不启动代理，直接问服务器"现在什么情况"。
 *
 * 两条路：
 *  1. Server List Ping —— Minecraft 的服务器列表那一套 TCP 协议，任何服务器都支持，
 *     能拿到在线人数 / 最大人数 / MOTD / 延迟，队列信息通常就印在 MOTD 里。
 *  2. 2b2t.vc 的公开接口 —— 2b2t 官服的队列长度（普通 / 优先）有现成 API，比抓 MOTD 准。
 *
 * 所以用户完全可以躺在后台不排队，先看看队伍多长再决定要不要挂上去。
 */
object ServerQuery {

    data class Ping(
        val online: Int,
        val max: Int,
        val latencyMs: Long,
        val version: String,
        val motd: String
    )

    data class QueueInfo(val regular: Int, val prio: Int, val updated: String)

    data class Status(
        val host: String,
        val port: Int,
        val ping: Ping?,
        val queue: QueueInfo?,
        /** 从 MOTD 里抠出来的队列数字（非 2b2t 服常用） */
        val motdQueue: Int?,
        val note: String
    ) {
        /** 主界面那个大字：优先队列信息，没有就退 MOTD */
        val queueText: String
            get() = when {
                queue != null && queue.regular >= 0 -> queue.regular.toString()
                motdQueue != null -> motdQueue.toString()
                else -> "--"
            }

        val queueSub: String
            get() = when {
                queue != null && queue.prio >= 0 -> "优先队列 ${queue.prio} 人"
                queue != null -> "普通队列（2b2t.vc）"
                motdQueue != null -> "来自服务器 MOTD"
                ping == null -> "连不上，检查网络"
                else -> "这个服务器不显示队列"
            }
    }

    // ---------------- 对外 ----------------

    fun status(host: String, port: Int = 25565, timeoutMs: Int = 3500): Status {
        val p = ping(host, port, timeoutMs) ?: pingViaApi(host, timeoutMs)
        val q = if (is2b2tOfficial(host)) queueApi(timeoutMs) else null
        val mq = p?.motd?.takeIf { it.isNotBlank() }?.let { motdQueue(it) }
        val note = when {
            p == null && q == null -> "服务器没响应（离线、改端口了，或本机网络被墙）"
            p == null -> "MOTD 拿不到，队列数据来自 2b2t.vc"
            else -> ""
        }
        return Status(host, port, p, q, mq, note)
    }

    fun is2b2tOfficial(host: String): Boolean {
        val h = host.lowercase().trim().removeSuffix(".")
        return h == "2b2t.org" || h == "2b2t.net" || h == "www.2b2t.org"
    }

    /** "host:port" / "http://host:port" 都能吃 */
    fun split(address: String): Pair<String, Int> {
        var s = address.trim()
        s = s.removePrefix("minecraft://").removePrefix("http://").removePrefix("https://")
        s = s.trimEnd('/')
        if (s.isEmpty()) return "" to 25565
        val i = s.lastIndexOf(':')
        if (i <= 0) return s to 25565
        val port = s.substring(i + 1).toIntOrNull() ?: return s to 25565
        return s.substring(0, i) to port
    }

    // ---------------- Server List Ping ----------------

    fun ping(host: String, port: Int, timeoutMs: Int = 3500): Ping? = try {
        Socket().use { sock ->
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress(host, port), timeoutMs)
            sock.soTimeout = timeoutMs

            val t0 = System.nanoTime()

            // handshake: 协议号用 767（1.21.1），status 请求对协议号不敏感
            val body = ByteArrayOutputStream()
            val bd = DataOutputStream(body)
            writeVarInt(bd, 0x00)
            writeVarInt(bd, 767)
            val hostBytes = host.toByteArray(Charsets.UTF_8)
            writeVarInt(bd, hostBytes.size)
            bd.write(hostBytes)
            bd.writeShort(port)
            writeVarInt(bd, 1)

            val payload = body.toByteArray()
            val frame = ByteArrayOutputStream()
            val fd = DataOutputStream(frame)
            writeVarInt(fd, payload.size)
            fd.write(payload)
            // status request: 长度 1，包 ID 0x00
            fd.write(byteArrayOf(0x01, 0x00))
            fd.flush()

            val out = sock.getOutputStream()
            out.write(frame.toByteArray())
            out.flush()

            val input = DataInputStream(sock.getInputStream())
            val len = readVarInt(input)
            if (len <= 0 || len > (1 shl 22)) return null
            if (readVarInt(input) != 0x00) return null
            val strLen = readVarInt(input)
            if (strLen <= 0 || strLen > (1 shl 22)) return null
            val buf = ByteArray(strLen)
            input.readFully(buf)
            val latency = (System.nanoTime() - t0) / 1_000_000

            val j = JSONObject(String(buf, Charsets.UTF_8))
            val players = j.optJSONObject("players")
            Ping(
                online = players?.optInt("online", -1) ?: -1,
                max = players?.optInt("max", -1) ?: -1,
                latencyMs = latency,
                version = clean(j.optJSONObject("version")?.optString("name").orEmpty()),
                motd = clean(flatten(j.opt("description")))
            )
        }
    } catch (_: Throwable) {
        null
    }

    private fun writeVarInt(out: DataOutputStream, value: Int) {
        var v = value
        while (true) {
            if (v and 0x7F.inv() == 0) {
                out.write(v)
                return
            }
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
    }

    private fun readVarInt(input: InputStream): Int {
        var numRead = 0
        var result = 0
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException()
            result = result or ((b and 0x7F) shl (7 * numRead))
            numRead++
            if (numRead > 5) throw java.io.IOException("VarInt too big")
            if (b and 0x80 == 0) return result
        }
    }

    // ---------------- 2b2t 队列接口 ----------------

    fun queueApi(timeoutMs: Int = 4000): QueueInfo? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("https://api.2b2t.vc/queue").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", "ZenithMobile")
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val j = JSONObject(text)
            QueueInfo(
                regular = j.optInt("regular", -1),
                prio = j.optInt("prio", -1),
                updated = j.optString("time").orEmpty()
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /**
     * 有些网络直连 25565 会被运营商掐掉（尤其移动数据），这时改用 mcsrvstat 的 HTTP 查询兜底。
     */
    private fun pingViaApi(host: String, timeoutMs: Int): Ping? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("https://api.mcsrvstat.us/3/$host").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", "ZenithMobile")
            }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val j = JSONObject(text)
            if (!j.optBoolean("online", false)) return null
            val players = j.optJSONObject("players")
            val motdArr = j.optJSONObject("motd")?.optJSONArray("clean")
            val motd = if (motdArr != null) (0 until motdArr.length()).joinToString(" ") {
                motdArr.optString(it)
            } else ""
            Ping(
                online = players?.optInt("online", -1) ?: -1,
                max = players?.optInt("max", -1) ?: -1,
                latencyMs = -1,
                version = clean(j.optString("version")),
                motd = clean(motd)
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    // ---------------- MOTD 解析 ----------------

    private val queuePatterns = listOf(
        Regex("""(?i)position\s+in\s+queue\s*[:=]?\s*(\d{1,5})"""),
        Regex("""(?i)\bin\s+queue\s*[:=]?\s*(\d{1,5})"""),
        Regex("""(?i)\bqueue\s*[:=]\s*(\d{1,5})"""),
        Regex("""(?i)(\d{1,5})\s*(?:players?\s+)?in\s+queue""")
    )

    fun motdQueue(motd: String): Int? {
        for (re in queuePatterns) {
            val m = re.find(motd) ?: continue
            m.groupValues[1].toIntOrNull()?.let { return it }
        }
        return null
    }

    /**
     * 颜色码 §a §l 之类全去掉。
     *
     * ★ 服务器经常把 version.name 填成自己的名字（例如 `§53C3U.org§r`），
     *   不清洗就直接漏到界面上，看着像乱码。
     *   这里用 \\u00A7 而不是字面的 §：源码里写成符号字符时，
     *   一旦文件编码没保住就会变成别的字节，匹配直接失效。
     */
    private fun clean(s: String): String = s
        .replace(Regex("\\u00A7."), "")
        .replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun flatten(o: Any?): String {
        when (o) {
            null -> return ""
            is String -> return o
            is JSONObject -> {
                val sb = StringBuilder()
                if (o.has("text")) sb.append(o.optString("text"))
                if (o.has("translate")) sb.append(o.optString("translate"))
                o.optJSONArray("extra")?.let { arr ->
                    for (i in 0 until arr.length()) sb.append(flatten(arr.opt(i)))
                }
                if (sb.isEmpty() && o.has("description")) sb.append(flatten(o.opt("description")))
                return sb.toString()
            }
            is JSONArray -> {
                val sb = StringBuilder()
                for (i in 0 until o.length()) sb.append(flatten(o.opt(i)))
                return sb.toString()
            }
            else -> return o.toString()
        }
    }
}
