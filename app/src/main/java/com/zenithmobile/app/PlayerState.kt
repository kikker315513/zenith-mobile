package com.zenithmobile.app

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * 玩家状态（血量 / 饱食度 / 坐标 / 等级）。
 *
 * 数据来自内置插件 `zn-state-bridge`：它跑在代理进程里，每秒把 PlayerCache 写一份
 * `zn-state.json`。之所以要插件，是因为 MC 的 tab list 里没有血量，代理命令行的
 * status 也只输出 Health 不输出饱食度 —— 这两个值只有代理内存里有。
 */
object PlayerState {

    /** 附近的一个玩家（来自插件每秒扫的实体缓存） */
    data class Near(
        val name: String,
        val dist: Double,
        val x: Double,
        val y: Double,
        val z: Double
    ) {
        val coords: String get() = "${x.toInt()} / ${y.toInt()} / ${z.toInt()}"
    }

    /**
     * 队列状态（来自插件 1.3.0 的 q 段）。
     *
     * 之前是从代理日志里正则抓 "Position in queue: N"，两个问题：
     * 代理不是每刷新一次位置就打一行日志，抓到的值经常是几秒前的；
     * 而且分不清"在排队"和"已经进去了"。现在直接读 Proxy 的内存字段。
     */
    data class Queue(
        /** 正在排队 */
        val inQueue: Boolean,
        /** 队列位置，刚进队列时为 0 */
        val pos: Int,
        /** 优先队列（2b2t 付费队列） */
        val prio: Boolean,
        /** 全服排队人数，-1 未知 */
        val total: Int,
        /** 估算等待秒数，-1 未知 */
        val waitSec: Long,
        /** 累计在线秒数，-1 未知 */
        val onlineSec: Long,
        /** 客户端会话已连上目标服务器 */
        val connected: Boolean
    ) {
        /** 已经进服：不在队列里，但连接是通的 */
        val entered: Boolean get() = !inQueue && connected
    }

    data class State(
        val online: Boolean,
        val x: Double,
        val y: Double,
        val z: Double,
        val health: Float,
        val food: Int,
        val saturation: Float,
        val level: Int,
        val xp: Int,
        val alive: Boolean,
        val ts: Long,
        val name: String = "",
        val near: List<Near> = emptyList(),
        /** 插件自报的进程 CPU 占用（占整机百分比），读不到是 -1 */
        val cpu: Double = -1.0,
        /** 插件自报的进程常驻内存 MB */
        val rss: Double = 0.0,
        /** 插件自报的线程数 */
        val threads: Int = 0,
        /** 队列状态；插件是 1.2.0 及更早版本时为 null */
        val queue: Queue? = null
    ) {
        val ageMs: Long get() = System.currentTimeMillis() - ts
        val coords: String
            get() = "${x.toInt()} / ${y.toInt()} / ${z.toInt()}"
    }

    fun file(ctx: Context): File = File(ConfigRepo.dir(ctx), "zn-state.json")

    fun read(ctx: Context): State? = runCatching {
        val f = file(ctx)
        if (!f.exists()) return@runCatching null
        val j = JSONObject(f.readText())
        val near = j.optJSONArray("near")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val n = o.optString("name")
                if (n.isEmpty()) null else Near(
                    name = n,
                    dist = o.optDouble("d", 0.0),
                    x = o.optDouble("x", 0.0),
                    y = o.optDouble("y", 0.0),
                    z = o.optDouble("z", 0.0)
                )
            }
        }.orEmpty()

        val queue = j.optJSONObject("q")?.let { q ->
            Queue(
                inQueue = q.optBoolean("in", false),
                pos = q.optInt("pos", 0),
                prio = q.optBoolean("prio", false),
                total = q.optInt("total", -1),
                waitSec = q.optLong("wait", -1L),
                onlineSec = q.optLong("online", -1L),
                connected = q.optBoolean("conn", false)
            )
        }

        State(
            online = j.optBoolean("online", false),
            x = j.optDouble("x", 0.0),
            y = j.optDouble("y", 0.0),
            z = j.optDouble("z", 0.0),
            health = j.optDouble("health", 20.0).toFloat(),
            food = j.optInt("food", 20),
            saturation = j.optDouble("saturation", 0.0).toFloat(),
            level = j.optInt("level", 0),
            xp = j.optInt("xp", 0),
            alive = j.optBoolean("alive", true),
            ts = j.optLong("ts", 0L),
            name = j.optString("name", ""),
            near = near,
            cpu = if (j.has("cpu")) j.optDouble("cpu", -1.0) else -1.0,
            rss = j.optDouble("rss", 0.0),
            threads = j.optInt("threads", 0),
            queue = queue
        )
    }.getOrNull()

    /** 插件每秒写一次，超过 6 秒没更新说明代理已经停了 */
    fun fresh(s: State?): Boolean = s != null && s.ts > 0 && s.ageMs in 0..6000
}
