package com.zenithmobile.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 角色日记：掉血、死亡、上下线、以及死亡消息里的凶手。
 *
 * 数据两条来源：
 *  1. 插件写的 `zn-state.json` —— 每秒比对血量和在线状态，能抓到"掉了多少血"；
 *  2. 代理输出里的聊天/死亡消息 —— 能抓到"被谁打死的"。
 *
 * MC 客户端拿不到"谁攻击了我"这种信息（协议只发血量和受伤动画），
 * 所以凶手只能从服务器的死亡播报里读，这是唯一可靠来源。
 */
object Events {

    enum class Kind(val label: String) {
        DAMAGE("掉血"),
        DEATH("死亡"),
        JOIN("上服"),
        LEAVE("离线"),
        NEAR("玩家"),
        WARN("警告"),
        INFO("记录")
    }

    /** tick 里比出来的变化，交给 Watcher 决定要不要弹通知 */
    sealed class Change {
        data class Damage(
            val from: Float, val to: Float, val drop: Float, val coords: String
        ) : Change()

        data class Death(val coords: String) : Change()
    }

    data class Entry(
        val ts: Long,
        val kind: Kind,
        val title: String,
        val detail: String
    ) {
        val time: String
            get() = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(ts))
    }

    private const val MAX_LINES = 600
    private const val TRIM_TO = 400

    private val lock = Any()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    /**
     * 每个账号上一次的状态。多开时必须分开存：
     * 共用一份的话 A 满血、B 残血轮流采样，会被当成同一个人在反复掉血、上下线。
     */
    private val last = HashMap<String, PlayerState.State>()
    private var lastLogStamp = ""

    fun file(ctx: Context): File = File(ConfigRepo.dir(ctx), "zn-events.jsonl")

    // ---------------- 采样 ----------------

    /**
     * 由 Watcher 每 1.5 秒调一次；状态没变化时什么都不做。
     * 返回这一次发生的变化，调用方（Watcher）据此弹本地通知。
     */
    fun tick(ctx: Context, st: PlayerState.State?): List<Change> {
        if (st == null) return emptyList()
        synchronized(lock) {
            val prev = last.put(Scope.current(), st)
            if (prev == null) return emptyList()

            val out = ArrayList<Change>(2)

            if (prev.online && !st.online) {
                add(ctx, Kind.LEAVE, "离开服务器", "角色已离线")
            }
            if (!prev.online && st.online) {
                add(ctx, Kind.JOIN, "进入服务器", "坐标 ${st.coords}")
            }
            if (!st.online) return out

            // 死亡：血量归零或 alive 翻成 false
            if ((prev.alive && !st.alive) || (st.health <= 0f && prev.health > 0f)) {
                add(ctx, Kind.DEATH, "死亡", "坐标 ${st.coords}")
                out.add(Change.Death(st.coords))
                return out
            }

            val drop = prev.health - st.health
            if (st.alive && drop >= 0.4f) {
                add(
                    ctx, Kind.DAMAGE,
                    "掉血 -${fmtHealth(drop)}",
                    "${fmtHealth(prev.health)} → ${fmtHealth(st.health)}  ·  ${st.coords}"
                )
                // 通知里要数字，所以这里传原始值，格式化交给 LocalNotify
                out.add(Change.Damage(prev.health, st.health, drop, st.coords))
            }
            return out
        }
    }

    private fun fmtHealth(v: Float): String {
        val r = Math.round(v * 2) / 2f
        return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
    }

    // ---------------- 日志 ----------------

    private val deathPatterns = listOf(
        Regex("""(?i)([A-Za-z0-9_]{3,16}) was slain by ([A-Za-z0-9_]{3,16})"""),
        Regex("""(?i)([A-Za-z0-9_]{3,16}) was shot by ([A-Za-z0-9_]{3,16})"""),
        Regex("""(?i)([A-Za-z0-9_]{3,16}) was blown up by ([A-Za-z0-9_]{3,16})"""),
        Regex("""(?i)([A-Za-z0-9_]{3,16}) was killed by ([A-Za-z0-9_]{3,16})"""),
        Regex("""(?i)([A-Za-z0-9_]{3,16}) was fireballed by ([A-Za-z0-9_]{3,16})"""),
        Regex("""(?i)([A-Za-z0-9_]{3,16}) was impaled by ([A-Za-z0-9_]{3,16})""")
    )

    /** 挂在 LogBus 上，代理每打一行日志都会过一遍 */
    fun onLog(ctx: Context, line: String) {
        if (line.length < 16) return
        if (line == lastLogStamp) return
        if (!line.contains("was ") && !line.contains("slain") && !line.contains("Chat")) return

        val self = PlayerState.read(ctx)?.name.orEmpty()

        for (re in deathPatterns) {
            val m = re.find(line) ?: continue
            val victim = m.groupValues[1]
            val killer = m.groupValues[2]
            // 服务器会把全服所有人的死亡播报都发过来，只记自己那条
            if (self.isNotEmpty() && !victim.equals(self, ignoreCase = true)) return
            synchronized(lock) {
                lastLogStamp = line
                add(ctx, Kind.DEATH, "被 $killer 击杀", "死者 $victim")
            }
            if (Prefs.alertDamage) {
                val coords = PlayerState.read(ctx)?.coords.orEmpty()
                LocalNotify.death(ctx, coords, killer)
            }
            return
        }
    }

    // ---------------- 读写 ----------------

    fun add(ctx: Context, kind: Kind, title: String, detail: String) {
        synchronized(lock) {
            runCatching {
                val f = file(ctx)
                f.parentFile?.mkdirs()
                val line = JSONObject()
                    .put("ts", System.currentTimeMillis())
                    .put("kind", kind.name)
                    .put("title", title)
                    .put("detail", detail)
                    .toString() + "\n"

                // 太长的日志先裁一次，避免文件无限长
                if (f.exists() && f.length() > 256 * 1024) trim(f)

                f.appendText(line)
            }
        }
    }

    private fun trim(f: File) {
        runCatching {
            val lines = f.readLines()
            if (lines.size <= MAX_LINES) return
            f.writeText(lines.takeLast(TRIM_TO).joinToString("\n", postfix = "\n"))
        }
    }

    fun all(ctx: Context): List<Entry> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return runCatching {
            f.readLines().asReversed().mapNotNull { line ->
                if (line.isBlank()) return@mapNotNull null
                val j = JSONObject(line)
                Entry(
                    ts = j.optLong("ts", 0L),
                    kind = runCatching { Kind.valueOf(j.optString("kind")) }
                        .getOrDefault(Kind.INFO),
                    title = j.optString("title"),
                    detail = j.optString("detail")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun clear(ctx: Context) {
        synchronized(lock) {
            runCatching { file(ctx).writeText("") }
            last.remove(Scope.current())
        }
    }
}
