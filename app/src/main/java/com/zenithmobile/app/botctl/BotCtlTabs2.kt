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

/** 功能页：目标服务器 / 自动化模块 / Baritone / 信息查询 / 任意命令 */
@Composable
fun ToolsTab(vm: BotCtlViewModel, onOverlay: (String) -> Unit) {
    var cmd by remember { mutableStateOf("") }
    var out by remember { mutableStateOf("") }
    var goto by remember { mutableStateOf("") }
    var mods by remember { mutableStateOf(emptyMap<String, Boolean>()) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 自动化模块
        ZenithCard {
            SectionHeader(Icons.Outlined.Build, "自动化模块")
            Spacer(Modifier.height(8.dp))
            val modules = listOf(
                "antiAFK" to "防挂机踢出", "autoEat" to "自动进食", "autoTotem" to "自动图腾",
                "autoArmor" to "自动穿甲", "autoMend" to "自动修复", "antiKick" to "防踢",
                "autoDisconnect" to "危险自动下线", "autoReply" to "自动回复", "killAura" to "自动攻击"
            )
            modules.forEach { (key, label) ->
                ModuleSwitch(label, mods[key] ?: false) { on ->
                    mods = mods + (key to on)
                    vm.runCommand("$key ${if (on) "on" else "off"}") { out = it }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BotOutlineBtn("自动攻击白名单", { onOverlay("killaura") }, Modifier.weight(1f))
                BotOutlineBtn("袭击助手", { onOverlay("raid") }, Modifier.weight(1f))
            }
        }

        // Baritone
        ZenithCard {
            SectionHeader(Icons.Outlined.PlayArrow, "寻路 (Baritone)")
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = goto, onValueChange = { goto = it },
                label = { Text("坐标 x z / 玩家名 / 方块 id") },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                shape = MaterialTheme.shapes.medium
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BotBtn("前往", { vm.runCommand("pathfinder goto $goto") { out = it } }, Modifier.weight(1f))
                BotOutlineBtn("跟随", { vm.runCommand("pathfinder follow $goto") { out = it } }, Modifier.weight(1f))
                BotOutlineBtn("挖矿", { vm.runCommand("pathfinder mine $goto") { out = it } }, Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BotOutlineBtn("停止", { vm.runCommand("pathfinder stop") { out = it } }, Modifier.weight(1f))
                BotOutlineBtn("状态", { vm.runCommand("pathfinder status") { out = it } }, Modifier.weight(1f))
            }
        }

        // 信息查询
        ZenithCard {
            SectionHeader(Icons.Outlined.Refresh, "信息查询")
            Spacer(Modifier.height(8.dp))
            FlowRowCompat {
                listOf(
                    "stats" to "统计", "playtime" to "时长", "inventory" to "背包",
                    "tablist" to "Tab", "raycast" to "准星", "waypoints list" to "路径点",
                    "queueStatus" to "队列", "tasks list" to "任务"
                ).forEach { (c, label) ->
                    AssistChip(onClick = { vm.runCommand(c) { out = it } }, label = { Text(label, fontSize = 11.sp) })
                }
            }
        }

        // 任意命令
        ZenithCard {
            SectionHeader(Icons.Outlined.Send, "命令")
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = cmd, onValueChange = { cmd = it },
                label = { Text("sendMessage 你好 / 任意命令") },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                shape = MaterialTheme.shapes.medium
            )
            Spacer(Modifier.height(10.dp))
            BotBtn("执行", { if (cmd.isNotBlank()) vm.runCommand(cmd) { out = it } }, Modifier.fillMaxWidth())
        }

        // 输出
        if (out.isNotEmpty()) {
            ZenithCard {
                Text("输出", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                Text(
                    out, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                    lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun ModuleSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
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
