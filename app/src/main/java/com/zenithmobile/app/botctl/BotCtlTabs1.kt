package com.zenithmobile.app.botctl

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.List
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

/** 状态页（精简版）：血量/饱食/坐标由 Zenith 主页显示，这里只保留 BotCtl 特有的机器人状态 */
@Composable
fun StatusTab(vm: BotCtlViewModel) {
    val d by vm.dash
    var hide by remember { mutableStateOf(BotCtlPrefs.hideSensitive) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ZenithCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape)
                        .background(
                            if (d?.optBoolean("connected") == true) Color(0xFF4CAF50).copy(alpha = 0.15f)
                            else MaterialTheme.colorScheme.surfaceContainerHighest
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (d?.optBoolean("connected") == true) "●" else "○",
                        fontSize = 20.sp,
                        color = if (d?.optBoolean("connected") == true) Color(0xFF4CAF50) else Color.Gray
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            d?.optBoolean("connected") == true -> "机器人在线"
                            d?.optBoolean("inQueue") == true -> "正在排队"
                            d == null -> "还没连上面板"
                            else -> "机器人离线"
                        },
                        fontSize = 16.sp, fontWeight = FontWeight.Medium
                    )
                    Text(
                        d?.optString("username").orEmpty().ifEmpty { "—" },
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { hide = !hide; BotCtlPrefs.hideSensitive = hide }) {
                    Text(if (hide) "显示服务器" else "隐藏服务器", fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(12.dp))
            val dd = d
            if (dd != null) {
                // dashboard 里的 proxyAddress 是代理自己的监听地址，目标服务器要从 status 里拿
                InfoRow("服务器", if (hide) "已隐藏" else BotCtlText.field(vm.statusText.value, "Server").ifEmpty { "—" })
                InfoRow("Via 版本", dd.optString("viaVersion").ifEmpty { "没启用" })
                dd.optJSONObject("latency")?.let { InfoRow("延迟", "${it.optInt("botLatency")} ms") }
                if (dd.optBoolean("inQueue")) {
                    InfoRow("排队", "第 ${dd.optInt("queuePosition")} 位 · ${dd.optInt("queueOnlinePlayers")} 人在线")
                }
            } else {
                Text("未获取到数据（先连接面板）", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // 主机资源
        // Android 不让读整机的 /proc/stat，本机面板这里全是 0，主页已有性能卡；只有连远程面板时才显示
        d?.optJSONObject("system")?.takeIf { !BotCtlApi.isLocal() }?.let { s ->
            ZenithCard {
                SectionHeader(Icons.Outlined.Info, "主机资源")
                Spacer(Modifier.height(12.dp))
                MetricBar("CPU", (s.optDouble("cpuLoad") * 100).toInt(), 100, MaterialTheme.colorScheme.primary)
                MetricBar("内存", s.optInt("memoryPercent"), 100, MaterialTheme.colorScheme.tertiary)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("↓ ${fmtB(s.optDouble("netBytesPerSecIn"))}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    Text("↑ ${fmtB(s.optDouble("netBytesPerSecOut"))}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }

        // 操作
        ZenithCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BotBtn("上线", { vm.run("connect", "上线") }, Modifier.weight(1f))
                BotOutlineBtn("下线", { vm.run("disconnect", "下线") }, Modifier.weight(1f))
                BotOutlineBtn("刷新", vm::refresh, Modifier.weight(1f))
            }
        }

        if (vm.statusText.value.isNotEmpty()) {
            ZenithCard {
                SectionHeader(Icons.Outlined.List, "状态详情")
                Spacer(Modifier.height(10.dp))
                Text(
                    BotCtlText.clean(
                        // 隐藏服务器时，详情里的那几行也要一起去掉，不然等于没藏
                        if (hide) vm.statusText.value.lines()
                            .filterNot { it.startsWith("Server:") || it.startsWith("Proxy IP:") }.joinToString("\n")
                        else vm.statusText.value
                    ).let { com.zenithmobile.app.Privacy.text(it) },
                    fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                    lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun InfoRow(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(k, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(70.dp))
        Text(v, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun MetricBar(label: String, value: Int, max: Int, color: Color) {
    Column(Modifier.padding(vertical = 3.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text("$value%", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(3.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            Box(
                Modifier.fillMaxHeight()
                    .fillMaxWidth((value.coerceIn(0, max).toFloat() / max))
                    .background(color)
            )
        }
    }
}

private fun fmtB(v: Double): String = when {
    v >= 1048576 -> "%.1f MB/s".format(v / 1048576)
    v >= 1024 -> "%.0f KB/s".format(v / 1024)
    else -> "%.0f B/s".format(v)
}

/** 白名单页（云析风格） */
@Composable
fun WhitelistTab(vm: BotCtlViewModel) {
    val wl by vm.whitelist
    var name by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ZenithCard {
            SectionHeader(Icons.Outlined.List, "白名单")
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Stat("状态", if (wl?.optBoolean("enabled") == true) "启用" else "关闭")
                Stat("数量", "${wl?.optJSONArray("whitelist")?.length() ?: 0}")
            }
            if (wl != null && wl?.optBoolean("enabled") != true) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "现在没启用：设置里开了「允许离线客户端」，谁都能连，名单不起作用。",
                    fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            wl?.optString("kickmsg")?.takeIf { it.isNotEmpty() }?.let {
                Spacer(Modifier.height(6.dp))
                Text("踢出提示：$it", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        ZenithCard {
            OutlinedTextField(
                value = name, onValueChange = { name = it }, label = { Text("玩家 ID") },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                shape = MaterialTheme.shapes.medium
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BotBtn("添加", { vm.whitelistAdd(name) { name = "" } }, Modifier.weight(1f))
                BotOutlineBtn("刷新", vm::refresh, Modifier.weight(1f))
            }
        }

        val arr = wl?.optJSONArray("whitelist")
        if (arr == null || arr.length() == 0) {
            Text(
                "白名单是空的。启用后，只有名单里的正版玩家能连进你的代理。",
                fontSize = 12.sp, lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.large)
                    .padding(16.dp)
            )
        } else {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                ZenithCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                o.optString("username").take(1).uppercase(),
                                fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(o.optString("username"), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                o.optString("uuid").take(18),
                                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        TextButton(onClick = { vm.whitelistRemove(o.optString("username")) }) {
                            Text("删除", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
