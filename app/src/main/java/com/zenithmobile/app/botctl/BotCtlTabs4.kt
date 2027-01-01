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

/** 开关行（浮层内共用）。checked 为 null = 还没读到状态 */
@Composable
private fun OverlaySwitch(label: String, checked: Boolean?, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked == true, onCheckedChange = onChange, enabled = checked != null)
    }
}

/** 弹窗会盖住页面底部的结果栏，所以弹窗里自己再显示一份 */
@Composable
private fun InlineResult(vm: BotCtlViewModel) {
    val r = vm.result.value ?: return
    Text(
        "${r.title}：${r.text}", fontSize = 12.sp, lineHeight = 17.sp,
        color = if (r.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(top = 10.dp)
    )
}

private val TARGET_GROUPS = linkedMapOf(
    "下界" to listOf("blaze", "ghast", "magma_cube", "piglin_brute", "wither_skeleton"),
    "主世界敌对" to listOf("zombie", "skeleton", "spider", "creeper", "witch"),
    "主世界中立" to listOf("wolf", "polar_bear", "iron_golem", "bee"),
    "主世界被动" to listOf("cow", "pig", "sheep", "chicken"),
    "末地" to listOf("enderman", "shulker", "endermite"),
    "Boss" to listOf("wither", "ender_dragon", "warden"),
    "其他" to listOf("player", "armor_stand", "minecart")
)

/** killAura 自定义目标。勾选 = 会去打它（以前标题写成「白名单」，意思正好反了） */
@Composable
fun KillAuraOverlay(vm: BotCtlViewModel, onClose: () -> Unit) {
    val selected by vm.targets
    val mods by vm.modules
    var custom by remember { mutableStateOf("") }
    val known = remember { TARGET_GROUPS.values.flatten().toSet() }

    @Composable
    fun TargetRow(id: String) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = selected?.contains(id) == true,
                enabled = selected != null,
                onCheckedChange = { on -> vm.setTarget(id, on) }
            )
            Text(id, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
        }
    }

    @Composable
    fun Group(name: String) = Text(
        name, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
    )

    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("完成") } },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("自动攻击目标", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(
                    selected?.let { "已选 ${it.size}" } ?: "读取中",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                OverlaySwitch("自动攻击", mods["killAura"]) { vm.setModule("killAura", "自动攻击", it) }
                Text(
                    "勾选的生物会被主动攻击。敌对生物默认就会打，不用再勾。",
                    fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                InlineResult(vm)
                val extra = selected.orEmpty() - known
                if (extra.isNotEmpty()) {
                    Group("自己加的")
                    extra.sorted().forEach { TargetRow(it) }
                }
                TARGET_GROUPS.forEach { (g, ids) ->
                    Group(g)
                    ids.forEach { TargetRow(it) }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = custom, onValueChange = { custom = it },
                    label = { Text("其他生物的英文 id") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )
                Spacer(Modifier.height(6.dp))
                BotOutlineBtn("添加", {
                    val id = BotCtlText.id(custom)
                    if (id == null) vm.fail("自动攻击目标", "填英文 id，例如 phantom")
                    else { vm.setTarget(id, true); custom = "" }
                }, Modifier.fillMaxWidth())
            }
        }
    )
}

/** 袭击助手。开关直接显示面板里的真实状态，拨一下就生效，不用再点保存 */
@Composable
fun RaidOverlay(vm: BotCtlViewModel, onClose: () -> Unit) {
    val st by vm.raidState
    val drink by vm.drinkState
    var sec by remember { mutableStateOf<String?>(null) }   // null = 用户还没改过，跟着面板走
    val shownSec = sec ?: drink?.optInt("seconds")?.toString().orEmpty()

    fun set(key: String, title: String): (Boolean) -> Unit = { on ->
        vm.raid(title) { BotCtlApi.raidSet { put(key, on) } }
    }

    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("完成") } },
        title = { Text("袭击助手", fontSize = 17.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                st?.let {
                    Column(
                        Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(8.dp))
                            .padding(10.dp)
                    ) {
                        Text(
                            if (it.optBoolean("active")) "袭击进行中 · ${it.optInt("activeSeconds")} 秒" else "现在没有袭击",
                            fontSize = 13.sp
                        )
                        Text(
                            "${it.optString("raidTitle").ifEmpty { "—" }} · 触发过 ${it.optInt("triggerCount")} 次",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
                OverlaySwitch("启用助手", st?.optBoolean("enabled"), set("enabled", "启用助手"))
                OverlaySwitch("自动打袭击怪", st?.optBoolean("autoFight"), set("autoFight", "自动打袭击怪"))
                OverlaySwitch("期间开启自动进食", st?.optBoolean("autoEat"), set("autoEat", "自动进食"))
                OverlaySwitch("期间开启防挂机", st?.optBoolean("antiAfk"), set("antiAfk", "防挂机"))
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BotOutlineBtn("检测", { vm.raid("检测袭击") { BotCtlApi.raidCheck() } }, Modifier.weight(1f))
                    BotOutlineBtn("模拟", { vm.raid("模拟袭击") { BotCtlApi.raidSimulate() } }, Modifier.weight(1f))
                    BotOutlineBtn("结束", { vm.raid("结束袭击") { BotCtlApi.raidReset() } }, Modifier.weight(1f))
                }
                Text(
                    "模拟会真的打开自动攻击，试完记得点「结束」还原。",
                    fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                HorizontalDivider(Modifier.padding(vertical = 12.dp))

                Text("自动喝不祥之瓶", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary)
                OverlaySwitch("启用自动喝", drink?.optBoolean("enabled")) { on ->
                    vm.drink("自动喝") { BotCtlApi.drinkSet { put("enabled", on) } }
                }
                OutlinedTextField(
                    value = shownSec, onValueChange = { sec = it },
                    label = { Text("间隔秒（≥10）") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BotBtn("保存间隔", {
                        val n = shownSec.trim().toIntOrNull()
                        if (n == null || n < 10) vm.fail("喝瓶间隔", "最少 10 秒")
                        else vm.drink("喝瓶间隔") { BotCtlApi.drinkSet { put("seconds", n) }.onSuccess { sec = null } }
                    }, Modifier.weight(1f))
                    BotOutlineBtn("立即喝", { vm.drink("立即喝") { BotCtlApi.drinkNow() } }, Modifier.weight(1f))
                }
                InlineResult(vm)
            }
        }
    )
}
