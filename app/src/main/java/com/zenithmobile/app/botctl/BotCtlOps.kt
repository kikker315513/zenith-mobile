package com.zenithmobile.app.botctl

/**
 * 由一条或几条命令拼成的操作。
 *
 * 返回 Result：成功是给人看的文字，失败的 message 也是给人看的文字。
 * 面板对「命令跑了但没成功」一样回 HTTP 200，所以必须看输出内容，不能只看状态码。
 */
object BotCtlOps {

    private val MODULE_CMDS = listOf(
        "antiAFK", "autoEat", "autoTotem", "autoArmor", "autoMend",
        "antiKick", "autoDisconnect", "autoReply", "autoRespawn", "autoReconnect", "killAura"
    )

    /** 跑一条命令，把输出整理成人话 */
    suspend fun run(cmd: String): Result<String> =
        BotCtlApi.command(cmd).mapCatching { raw ->
            val text = BotCtlText.clean(raw)
            if (BotCtlText.failed(raw)) throw Exception(text)
            text
        }

    /** 各模块现在是开是关 */
    suspend fun modules(): Result<Map<String, Boolean>> = BotCtlApi.command("status modules").map { raw ->
        val m = BotCtlText.modules(raw).toMutableMap()
        // status modules 里没有 autoMend，单独问一次
        BotCtlApi.command("autoMend").getOrNull()
            ?.let { BotCtlText.modules(it)["automend"] }?.let { m["automend"] = it }
        MODULE_CMDS.mapNotNull { k -> m[k.lowercase()]?.let { k to it } }.toMap()
    }

    suspend fun setModule(key: String, on: Boolean): Result<Map<String, Boolean>> {
        run("$key ${if (on) "on" else "off"}").onFailure { return Result.failure(it) }
        return modules()
    }

    // ---- 自动攻击的自定义目标 ----

    /**
     * 读目标列表。代理只在 targetCustom 打开时才把列表打出来，
     * 关着的话先打开读一下再关回去。
     */
    suspend fun targets(): Result<Set<String>> = runCatching {
        val now = BotCtlApi.command("killAura").getOrThrow()
        if (BotCtlText.field(now, "Target Custom").startsWith("on")) return@runCatching BotCtlText.customTargets(now)
        val opened = BotCtlApi.command("killAura targetCustom on").getOrThrow()
        val list = BotCtlText.customTargets(opened)
        BotCtlApi.command("killAura targetCustom off")
        list
    }

    /** 加 / 删一个目标。有目标才需要开 targetCustom，不开的话加了也不会打 */
    suspend fun setTarget(id: String, on: Boolean): Result<Set<String>> = runCatching {
        run("killAura targetCustom ${if (on) "add" else "del"} $id").getOrThrow()
        val list = BotCtlText.customTargets(BotCtlApi.command("killAura targetCustom on").getOrThrow())
        if (list.isEmpty()) BotCtlApi.command("killAura targetCustom off")
        list
    }

    // ---- 白名单 ----

    /**
     * ★ 不用面板的 POST /api/whitelist：插件把请求体读了两遍，第二遍永远是空的，
     *   所以那个接口无论传什么都回 400。改走代理自己的 whitelist 命令。
     */
    suspend fun whitelist(name: String, add: Boolean): Result<String> {
        val n = BotCtlText.playerName(name)
            ?: return Result.failure(Exception("玩家名只能是字母、数字、下划线，最多 16 位"))
        return run("whitelist ${if (add) "add" else "del"} $n").map { if (add) "已添加 $n" else "已删除 $n" }
    }
}
