package com.zenithmobile.app.botctl

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenithmobile.app.ui.components.ZenithCard

/** 开关行（浮层内共用） */
@Composable
private fun OverlaySwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** killAura 生物白名单浮层 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KillAuraOverlay(vm: BotCtlViewModel, onClose: () -> Unit) {
    val groups = linkedMapOf(
        "下界" to listOf("blaze", "ghast", "magma_cube", "piglin_brute", "wither_skeleton"),
        "主世界敌对" to listOf("zombie", "skeleton", "spider", "creeper", "enderman", "witch"),
        "主世界中立" to listOf("wolf", "polar_bear", "iron_golem", "bee"),
        "主世界被动" to listOf("cow", "pig", "sheep", "chicken"),
        "末地" to listOf("enderman", "shulker", "endermite"),
        "Boss" to listOf("wither", "ender_dragon", "warden"),
        "其他" to listOf("player", "armor_stand", "minecart")
    )
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var custom by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("完成") } },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("自动攻击白名单", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text("已选 ${selected.size}", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState())
            ) {
                groups.forEach { (g, ids) ->
                    Text(
                        g, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                    )
                    ids.distinct().forEach { id ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = id in selected,
                                onCheckedChange = { on ->
                                    selected = if (on) selected + id else selected - id
                                    vm.runCommand("killAura targetCustom ${if (on) "add" else "del"} $id") { }
                                    if (on) vm.runCommand("killAura on") { }
                                }
                            )
                            Text(id, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = custom, onValueChange = { custom = it },
                    label = { Text("自定义实体 id") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )
                Spacer(Modifier.height(6.dp))
                BotOutlineBtn("添加自定义", {
                    val id = custom.trim().removePrefix("minecraft:").lowercase()
                    if (id.isNotBlank()) {
                        selected = selected + id
                        vm.runCommand("killAura targetCustom add $id") { }
                        custom = ""
                    }
                }, Modifier.fillMaxWidth())
            }
        }
    )
}

/** 袭击助手浮层 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RaidOverlay(vm: BotCtlViewModel, onClose: () -> Unit) {
    val st by vm.raidState
    val drink by vm.drinkState
    var enabled by remember { mutableStateOf(st?.optBoolean("enabled") ?: false) }
    var autoFight by remember { mutableStateOf(true) }
    var autoEat by remember { mutableStateOf(true) }
    var antiAfk by remember { mutableStateOf(true) }
    var drinkOn by remember { mutableStateOf(drink?.optBoolean("enabled") ?: false) }
    var drinkSec by remember { mutableStateOf("${drink?.optInt("seconds") ?: 15}") }
    var out by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("完成") } },
        title = { Text("袭击助手", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                OverlaySwitch("启用助手", enabled) { on ->
                    enabled = on
                    vm.api { BotCtlApi.raidSet { put("enabled", on) } }
                }
                OverlaySwitch("自动打袭击怪", autoFight) { autoFight = it }
                OverlaySwitch("期间开启自动进食", autoEat) { autoEat = it }
                OverlaySwitch("期间开启防挂机", antiAfk) { antiAfk = it }
                Spacer(Modifier.height(6.dp))
                BotOutlineBtn("保存选项", {
                    vm.api {
                        BotCtlApi.raidSet {
                            put("autoFight", autoFight)
                            put("autoEat", autoEat)
                            put("antiAfk", antiAfk)
                        }
                    }
                }, Modifier.fillMaxWidth())

                HorizontalDivider(Modifier.padding(vertical = 12.dp))

                Text("自动喝不祥之瓶", fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary)
                OverlaySwitch("启用自动喝", drinkOn) { on ->
                    drinkOn = on
                    vm.api { BotCtlApi.drinkSet { put("enabled", on) } }
                }
                OutlinedTextField(
                    value = drinkSec, onValueChange = { drinkSec = it },
                    label = { Text("间隔秒（≥10）") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BotBtn("保存间隔", {
                        vm.api { BotCtlApi.drinkSet { put("seconds", drinkSec.toIntOrNull() ?: 15) } }
                    }, Modifier.weight(1f))
                    BotOutlineBtn("立即喝", {
                        vm.api {
                            val r = BotCtlApi.drinkNow()
                            out = r.getOrNull()?.optString("lastResult") ?: "失败"
                        }
                    }, Modifier.weight(1f))
                }

                HorizontalDivider(Modifier.padding(vertical = 12.dp))

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BotOutlineBtn("检测", { vm.api { BotCtlApi.raidCheck() } }, Modifier.weight(1f))
                    BotOutlineBtn("模拟", { vm.api { BotCtlApi.raidSimulate() } }, Modifier.weight(1f))
                    BotOutlineBtn("结束", { vm.api { BotCtlApi.raidReset() } }, Modifier.weight(1f))
                }

                st?.let {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(8.dp))
                            .padding(10.dp)
                    ) {
                        Column {
                            Text(
                                "助手${if (it.optBoolean("enabled")) "已启用" else "未启用"} · " +
                                    "袭击中：${if (it.optBoolean("active")) "是" else "否"}",
                                fontSize = 11.sp
                            )
                            Text(
                                "${it.optString("raidTitle").ifEmpty { "—" }} · ${it.optInt("activeSeconds")}s · 触发 ${it.optInt("triggerCount")} 次",
                                fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (out.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(out, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    )
}
