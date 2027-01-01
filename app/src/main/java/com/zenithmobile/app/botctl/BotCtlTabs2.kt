package com.zenithmobile.app.botctl

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material3.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenithmobile.app.ui.components.SectionHeader
import com.zenithmobile.app.ui.components.ZenithCard

/** 代理命令名 → 开关名称。顺序就是页面上的顺序 */
private val MODULES = listOf(
    "antiAFK" to "防挂机被踢", "autoEat" to "自动进食", "autoTotem" to "自动图腾",
    "autoArmor" to "自动穿甲", "autoMend" to "自动经验修补", "autoRespawn" to "死后自动重生",
    "autoReconnect" to "掉线自动重连", "autoDisconnect" to "危险时自动下线",
    "autoReply" to "自动回复私聊", "killAura" to "自动攻击",
    "antiKick" to "踢掉挂机的控制者"
)

/** 功能页：自动化模块 / 寻路 / 信息查询 / 任意命令。结果统一显示在页面底部 */
@Composable
fun ToolsTab(vm: BotCtlViewModel, onOverlay: (String) -> Unit) {
    var cmd by remember { mutableStateOf("") }
    var goto by remember { mutableStateOf("") }
    val mods by vm.modules

    /** 输入框内容检查好再发，空着点按钮要说清楚该填什么 */
    fun path(title: String, what: String, arg: String?, build: (String) -> String) {
        if (arg == null) vm.fail(title, what) else vm.run(build(arg), title)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 自动化模块
        ZenithCard {
            SectionHeader(Icons.Outlined.Build, "自动化模块")
            Spacer(Modifier.height(8.dp))
            MODULES.forEach { (key, label) ->
                ModuleSwitch(label, mods[key]) { on -> vm.setModule(key, label, on) }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BotOutlineBtn("自动攻击目标", { onOverlay("killaura") }, Modifier.weight(1f))
                BotOutlineBtn("袭击助手", { onOverlay("raid") }, Modifier.weight(1f))
            }
        }

        // Baritone
        ZenithCard {
            SectionHeader(Icons.Outlined.PlayArrow, "寻路 (Baritone)")
            Spacer(Modifier.height(8.dp))
            Text(
                "要机器人在服里、并且没有玩家正在控制它才能用。",
                fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = goto, onValueChange = { goto = it },
                label = { Text("坐标 / 玩家名 / 方块 id") },
                placeholder = { Text("100 -200 · Steve · diamond_ore", fontSize = 13.sp) },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                shape = MaterialTheme.shapes.medium
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BotBtn("前往", {
                    path("前往", "填 x z 或 x y z，用空格隔开，例如 100 -200", BotCtlText.coords(goto)) { "pathfinder goto $it" }
                }, Modifier.weight(1f))
                BotOutlineBtn("跟随", {
                    path("跟随", "填要跟随的玩家名", BotCtlText.playerName(goto)) { "pathfinder follow $it" }
                }, Modifier.weight(1f))
                BotOutlineBtn("挖矿", {
                    path("挖矿", "填方块的英文 id，例如 diamond_ore", BotCtlText.id(goto)) { "pathfinder mine $it" }
                }, Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BotOutlineBtn("停止", { vm.run("pathfinder stop", "停止寻路") }, Modifier.weight(1f))
                BotOutlineBtn("状态", { vm.run("pathfinder status", "寻路状态") }, Modifier.weight(1f))
            }
        }

        // 信息查询
        ZenithCard {
            SectionHeader(Icons.Outlined.Refresh, "信息查询")
            Spacer(Modifier.height(8.dp))
            FlowRowCompat {
                listOf(
                    "inventory" to "背包", "tablist" to "在线玩家", "raycast" to "准星",
                    "waypoints list" to "路径点", "queueStatus" to "2b2t 队列", "tasks list" to "任务"
                ).forEach { (c, label) ->
                    AssistChip(onClick = { vm.run(c, label) }, label = { Text(label, fontSize = 12.sp) })
                }
                // 这两条必须带玩家名，查的是机器人自己
                listOf("stats" to "2b2t 统计", "playtime" to "2b2t 时长").forEach { (c, label) ->
                    AssistChip(onClick = {
                        val me = BotCtlText.playerName(vm.dash.value?.optString("username").orEmpty())
                        if (me == null) vm.fail(label, "还不知道机器人的名字，先上线一次")
                        else vm.run("$c $me", label)
                    }, label = { Text(label, fontSize = 12.sp) })
                }
            }
        }

        // 任意命令
        ZenithCard {
            SectionHeader(Icons.Outlined.Send, "命令")
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = cmd, onValueChange = { cmd = it },
                label = { Text("代理命令，例如 help 或 sendMessage 你好") },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                shape = MaterialTheme.shapes.medium
            )
            Spacer(Modifier.height(10.dp))
            BotBtn("执行", {
                if (cmd.isBlank()) vm.fail("执行命令", "先输入命令") else vm.run(cmd.trim(), cmd.trim())
            }, Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** checked 为 null = 还没读到真实状态，先禁用。以前一律显示「关」，和实际对不上 */
@Composable
private fun ModuleSwitch(label: String, checked: Boolean?, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked == true, onCheckedChange = onChange, enabled = checked != null)
    }
}

/** FlowRow 的兼容封装（避免到处加 OptIn） */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun FlowRowCompat(content: @Composable androidx.compose.foundation.layout.FlowRowScope.() -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) { content() }
}
