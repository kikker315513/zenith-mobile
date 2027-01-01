package com.zenithmobile.app.botctl

/** 命令输出的解析和翻译。纯文本处理，不依赖 Android，方便单测。 */
object BotCtlText {

    /** 英文提示 → 大白话。按「包含」匹配，命中第一条就用 */
    private val translate = listOf(
        "Unable to pathfind while not logged in" to "现在不能寻路：机器人还没进服，或者有玩家正在控制它",
        "Not logged in" to "机器人还没进服，先点「上线」",
        "Not online" to "机器人还没进服，先点「上线」",
        "Failed to send message" to "没发出去：机器人还没进服",
        "Unable to lookup profile" to "查不到这个正版玩家，检查名字有没有写错（离线服的名字加不进白名单）",
        "is not authorized to execute" to "面板没有权限执行这条命令，请到「日志」页的终端里执行",
        "Connecting..." to "正在连接服务器…",
        "Login Cancelled" to "已取消登录",
        "Already Connected" to "已经在线了",
        "Already Disconnected" to "已经是下线状态",
        "Pathing Stopped" to "已停止寻路",
        "No waypoints" to "还没有保存路径点"
    )

    fun isInvalid(raw: String) = raw.startsWith("Invalid command usage")

    /** 去掉 Discord 用的标记，翻译常见提示；格式不对时只留错误原因和用法 */
    fun clean(raw: String): String {
        val text = raw
            .replace(Regex("""\[Commands Wiki]\([^)]*\)"""), "")
            .replace("**", "").replace("||", "").replace("`", "")
            .trim()
        if (text.isEmpty()) return "没有输出，可能没有这条命令"
        if (isInvalid(text)) {
            val err = Regex("""(?m)^Error: (.+)$""").find(text)?.groupValues?.get(1)
            val usage = text.substringAfter("\nCommands\n", "").trim()
            return buildString {
                append("命令格式不对")
                if (err != null) append("：").append(err)
                if (usage.isNotEmpty()) append("\n\n可用写法：\n").append(usage)
            }
        }
        translate.firstOrNull { text.contains(it.first, ignoreCase = true) }?.let { return it.second }
        return text.replace(Regex("""\n{3,}"""), "\n\n")
    }

    /** 这段输出是不是代表没成功 */
    fun failed(raw: String): Boolean =
        raw.isBlank() || isInvalid(raw) || raw.startsWith("Error") || raw.startsWith("Not Authorized") ||
            raw.startsWith("Failed") || raw.startsWith("Not online")

    /** `status modules`：每行 "AntiAFK: on"。键统一小写 */
    fun modules(raw: String): Map<String, Boolean> = buildMap {
        Regex("""(?m)^\s*([A-Za-z ]+?):\s*(on|off)\b""", RegexOption.IGNORE_CASE).findAll(raw).forEach {
            put(it.groupValues[1].replace(" ", "").lowercase(), it.groupValues[2].equals("on", true))
        }
    }

    /** 自定义攻击目标：开着 targetCustom 时输出里有一行 [BLAZE, GHAST] */
    fun customTargets(raw: String): Set<String> =
        Regex("""(?m)^\[([A-Z_0-9, ]*)]$""").find(raw)?.groupValues?.get(1)
            ?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()

    /** 取 `status` 里的某一项 */
    fun field(raw: String, name: String): String =
        Regex("""(?m)^${Regex.escape(name)}:\s*(.+)$""").find(raw)?.groupValues?.get(1)?.trim().orEmpty()

    /** 玩家名：只放行合法字符，免得把别的参数带进命令 */
    fun playerName(s: String): String? =
        s.trim().takeIf { it.matches(Regex("""[A-Za-z0-9_]{1,16}""")) }

    /** "100 -200"、"100, 64, -200"、"x100 z-200" 都认；统一成空格分隔。数量不对返回 null */
    fun coords(s: String): String? {
        val n = s.replace(Regex("""[xyzXYZ=:,，/]"""), " ").trim().split(Regex("""\s+"""))
        if (n.size !in 2..3 || n.any { it.toDoubleOrNull() == null }) return null
        return n.joinToString(" ") { kotlin.math.floor(it.toDouble()).toLong().toString() }
    }

    /** 实体 / 方块 id */
    fun id(s: String): String? =
        s.trim().lowercase().removePrefix("minecraft:").takeIf { it.matches(Regex("""[a-z0-9_]+""")) }
}
