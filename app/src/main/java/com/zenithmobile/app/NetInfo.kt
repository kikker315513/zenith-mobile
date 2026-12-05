package com.zenithmobile.app

import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 网络身份探测：手机在局域网里到底叫什么地址。
 *
 * 用户不需要知道"内网 IP"是什么，这里直接算出来给他看，
 * 顺便把局域网里可能跑着的 OneBot（QQ 机器人）一并找出来。
 */
object NetInfo {

    data class Iface(val name: String, val ip: String, val kind: String)

    /** 主页每 1.5 秒刷一次，枚举网卡没必要那么勤，缓存 2 秒 */
    private var cacheAt = 0L
    private var cacheValue: List<Iface> = emptyList()

    /** 所有可用的 IPv4 地址，按"对用户有用"排序 */
    fun all(): List<Iface> {
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (cacheValue.isNotEmpty() && now - cacheAt < 2000) return cacheValue
        }
        val fresh = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .flatMap { nif ->
                    val name = nif.name ?: ""
                    nif.inetAddresses.toList()
                        .filterIsInstance<Inet4Address>()
                        .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                        .mapNotNull { a ->
                            val ip = a.hostAddress ?: return@mapNotNull null
                            Iface(name, ip, kindOf(name, ip))
                        }
                }
                .distinctBy { it.ip }
                .sortedBy { rank(it) }
        }.getOrDefault(emptyList())

        synchronized(this) {
            cacheValue = fresh
            cacheAt = now
        }
        return fresh
    }

    private fun rank(i: Iface): Int = when (i.kind) {
        "WiFi" -> 0
        "USB 共享" -> 1
        "热点" -> 2
        "有线" -> 3
        "组网" -> 4
        "虚拟网卡" -> 5
        else -> 6
    }

    private fun kindOf(name: String, ip: String): String {
        val n = name.lowercase()
        return when {
            n.startsWith("wlan") -> "WiFi"
            // USB 网络共享：手机给电脑供网（rndis/ncm）或电脑给手机供网（usb0）
            n.startsWith("rndis") || n.startsWith("usb") || n.startsWith("ncm") -> "USB 共享"
            n.startsWith("ap") || n.startsWith("swlan") || n.startsWith("softap") -> "热点"
            n.startsWith("eth") -> "有线"
            n.startsWith("tun") || n.startsWith("ppp") || n.startsWith("wg") ||
                n.startsWith("tailscale") || n.startsWith("zt") -> "组网"
            n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("pdp") ||
                n.startsWith("clat") -> "移动数据"
            else -> if (isPrivateIp(ip)) "虚拟网卡" else "移动数据"
        }
    }

    fun isPrivateIp(ip: String): Boolean =
        ip.startsWith("192.168.") || ip.startsWith("10.") ||
            Regex("""^172\.(1[6-9]|2\d|3[01])\.\d+\.\d+$""").matches(ip)

    /** 玩家该填的那个地址：优先 WiFi / USB 共享 / 热点这种"别的设备也在这个网里"的 */
    fun lanAddress(): Iface? =
        all().firstOrNull { it.kind in listOf("WiFi", "USB 共享", "热点", "有线") }
            ?: all().firstOrNull { it.kind == "组网" }

    /**
     * 能拿来给别人填的地址（移动数据的运营商内网 IP 别的设备连不上，排除）。
     *
     * 一台手机经常同时挂着好几个网：WiFi + USB 共享 + ZeroTier。
     * 只显示一个"最可能对的"会让人猜错，所以界面把能用的都列出来，让用户自己对号入座。
     */
    fun connectable(): List<Iface> =
        all().filter { it.kind != "移动数据" && !it.ip.startsWith("169.254.") }

    /** 界面上的地址行：类型 + IP:端口，中文按两个字符宽补齐，等宽字体下能对齐 */
    fun addressRows(port: Int, activeName: String? = null): List<String> =
        connectable().map { i ->
            val mark = if (activeName != null && i.name == activeName) "   ← 现在走这个" else ""
            "${pad(i.kind)}${i.ip}:$port$mark"
        }

    /**
     * 当前默认上网走的哪张网卡（wlan0 / rmnet_data0 / rndis0 …）。
     * USB 连电脑上网时，这张卡就是电脑那端该填的地址。
     */
    fun activeIfaceName(ctx: android.content.Context): String? = try {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        cm?.activeNetwork?.let { cm.getLinkProperties(it)?.interfaceName }
    } catch (_: Throwable) {
        null
    }

    /** 中文按两个字符宽补齐，等宽字体下能对齐 */
    fun pad(kind: String): String {
        var width = 0
        for (c in kind) width += if (c.code > 0x2E7F) 2 else 1
        return kind + " ".repeat((9 - width).coerceAtLeast(1))
    }

    /** 代理监听在 0.0.0.0，所以本机 / 局域网 / 组网都能连 */
    fun playAddress(port: Int): String {
        val lan = lanAddress()
        return if (lan != null) "${lan.ip}:$port" else "localhost:$port"
    }

    /** 给界面用的一句话说明 */
    fun describe(): String {
        val list = connectable()
        val lan = lanAddress()
        return if (lan == null) {
            "只检测到移动数据，别的设备连不上"
        } else if (list.size > 1) {
            "${lan.kind} · ${lan.ip}（还有 ${list.size - 1} 个地址）"
        } else {
            "${lan.kind} · ${lan.ip}"
        }
    }

    /** USB 连电脑时，电脑那端就是靠这个网段找到手机的 */
    fun hasUsb(): Boolean = all().any { it.kind == "USB 共享" }

    fun subnet24(): String? {
        val lan = lanAddress() ?: return null
        if (!isPrivateIp(lan.ip)) return null
        val parts = lan.ip.split('.')
        if (parts.size != 4) return null
        return parts.take(3).joinToString(".")
    }

    /**
     * 在同一个 /24 网段里找 OneBot HTTP 服务（NapCat / Lagrange / go-cqhttp）。
     * 这一步是为了救"我不知道电脑 IP 是多少"的人：搜到就直接填好地址。
     *
     * 先查 127.0.0.1 —— 手机上直接跑 NapCat（Termux）时，服务就在本机，
     * 这样"一台手机搞定 QQ 机器人"不需要任何局域网。
     */
    fun scanOneBot(onProgress: (String) -> Unit = {}): List<String> {
        val hits = CopyOnWriteArrayList<String>()

        // 本机回环优先：Termux 里跑的 NapCat 就在这里
        onProgress("先看本机有没有…")
        localOneBot().forEach {
            hits.add(it)
            onProgress("本机找到 $it")
        }

        val base = subnet24() ?: return hits.toList()
        val ports = listOf(3000, 3001, 5700, 5701, 8080, 8888)
        val hosts = (1..254).toList()
        val total = hosts.size * ports.size
        val done = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(48)
        val deadline = System.currentTimeMillis() + 22_000

        hosts.forEach { h ->
            ports.forEach { p ->
                pool.execute {
                    if (System.currentTimeMillis() > deadline) return@execute
                    val host = "$base.$h"
                    if (probe(host, p, 420)) {
                        val url = "http://$host:$p"
                        if (!hits.contains(url)) {
                            hits.add(url)
                            onProgress("找到 $host:$p")
                        }
                    }
                    val n = done.incrementAndGet()
                    if (n % 60 == 0) onProgress("已扫描 $n / $total")
                }
            }
        }
        pool.shutdown()
        runCatching { pool.awaitTermination(24, TimeUnit.SECONDS) }
        return hits.toList()
    }

    /** 本机（回环）上的 OneBot 端口 */
    fun localOneBot(): List<String> {
        val hits = ArrayList<String>()
        listOf(3000, 3001, 5700, 5701, 8080, 8888).forEach { p ->
            if (probe("127.0.0.1", p, 350)) hits.add("http://127.0.0.1:$p")
        }
        return hits
    }

    /** 拿这个 OneBot 现在登录的是哪个 QQ，用来让用户确认"接对号了" */
    fun oneBotInfo(base: String, token: String = ""): String? = runCatching {
        val url = base.trim().trimEnd('/') + "/get_login_info"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 2500
            readTimeout = 2500
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (token.isNotEmpty()) setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            conn.outputStream.use { it.write("{}".toByteArray()) }
            if (conn.responseCode !in 200..299) return@runCatching null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val data = org.json.JSONObject(body).optJSONObject("data") ?: return@runCatching null
            val nick = data.optString("nickname")
            val uid = data.optLong("user_id")
            if (nick.isEmpty() && uid == 0L) null else "$nick ($uid)"
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /** 端口能连 + /get_login_info 返回 OneBot 的 JSON 才算命中 */
    private fun probe(host: String, port: Int, timeoutMs: Int): Boolean {
        val sock = runCatching {
            Socket().apply {
                connect(InetSocketAddress(host, port), timeoutMs)
                soTimeout = 1500
            }
        }.getOrNull() ?: return false
        return try {
            val out = sock.getOutputStream()
            out.write(
                ("GET /get_login_info HTTP/1.1\r\nHost: $host:$port\r\n" +
                    "Connection: close\r\nAccept: application/json\r\n\r\n").toByteArray()
            )
            out.flush()
            val text = sock.getInputStream().bufferedReader().readText()
            val statusLine = text.lineSequence().firstOrNull().orEmpty()
            val body = text.substringAfter("\r\n\r\n", text)
            val okHttp = statusLine.contains(" 200") || statusLine.contains(" 401") ||
                statusLine.contains(" 403")
            okHttp && (body.contains("retcode") || body.contains("user_id") ||
                body.contains("nickname") || statusLine.contains(" 401") ||
                statusLine.contains(" 403"))
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { sock.close() }
        }
    }

    /** 直连测一下某个地址通不通，返回中文结论 */
    fun reach(url: String, timeoutMs: Int = 3000): String = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
        }
        try {
            "可达（HTTP ${conn.responseCode}）"
        } finally {
            conn.disconnect()
        }
    }.getOrElse { e ->
        when (e) {
            is SocketTimeoutException -> "连接超时（可能不在同一个网段）"
            is java.net.ConnectException -> "端口没开放（服务没启动或被防火墙挡了）"
            is java.net.UnknownHostException -> "地址写错了（域名解析失败）"
            else -> e.message ?: "连不上"
        }
    }
}
