package com.zenithmobile.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenithmobile.app.Prefs
import com.zenithmobile.app.ui.MainUiState
import com.zenithmobile.app.ui.MainViewModel
import com.zenithmobile.app.ui.PillKind
import com.zenithmobile.app.ui.QueueUi
import kotlinx.coroutines.delay

/**
 * 主页：四张卡片（角色状态 / 连接 / 排队 / 性能）。
 * 对应原 activity_main.xml 的 pageHome。
 *
 * ★ 性能：整页读 vm.ui 会让「任何一个字段变了」都重组整页。
 *   而性能卡片每 2.5 秒就变一次（cpu/rss/net/uptime…），
 *   拖着角色状态卡、连接卡一起重组 —— 白白重排一遍。
 *   现在按卡片拆开，每个卡片各自读自己关心的字段，
 *   CPU 变只重排性能卡，其他三张原地不动。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(vm: MainViewModel, onNavigate: (String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(Unit) { vm.setNavigateSettings { onNavigate("settings") } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HomeHeader(vm)
            PlayerCard(vm)
            ConnectionCard(vm)
            PerfCard(vm)
            Spacer(Modifier.height(20.dp))
        }
    }

}

/** 顶部标题 + 状态胶囊 */
@Composable
private fun HomeHeader(vm: MainViewModel) {
    val pill = vm.ui.pill
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "ZENITH MOBILE",
                fontSize = 16.sp, fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                "MC 代理 · 手机上跑",
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        PillView(pill)
    }
}

/** 角色状态卡：血量 / 饥饿 / 坐标 / 等级 */
@Composable
private fun PlayerCard(vm: MainViewModel) {
    val player = vm.ui.player
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "角色状态", fontSize = 13.sp, letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    player.state, fontSize = 11.sp,
                    color = pillColor(player.stateKind)
                )
            }
            Spacer(Modifier.height(7.dp))
            StatBar(
                "❤ 血量", player.hp, 20f, player.hpText,
                barColor = pillColor(player.hpColor)
            )
            Spacer(Modifier.height(5.dp))
            StatBar(
                "🍗 饥饿", player.food, 20f, player.foodText,
                barColor = MaterialTheme.colorScheme.tertiary
            )
            Spacer(Modifier.height(7.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    player.coords,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { vm.copyCoords() }
                        .padding(vertical = 4.dp)
                )
                Text(
                            player.level, fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        player.hint, fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
}

/** 连接卡：地址 / 启动按钮 / 排队 / 服务器状态 */
@Composable
private fun ConnectionCard(vm: MainViewModel) {
    val s = vm.ui
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    s.address, fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold, fontSize = 18.5.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .weight(1f)
                        .combinedClickable(
                            onClick = {},
                            onLongClick = { vm.copyText("localhost:${Prefs.bindPort}") }
                        )
                )
                TextButton(onClick = { vm.copyAddress() }) {
                    Text("复制地址", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary)
                }
            }
            Text(
                s.lanLabel, fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                s.lanAddress, fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold, fontSize = 15.sp,
                color = if (s.lanAddress.startsWith("暂时")) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.primary,
                modifier = Modifier.combinedClickable(
                    onClick = { vm.copyAddress() },
                    onLongClick = { vm.copyAddress() }
                        )
                    )
                    Text(
                        s.lanKind, fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        s.route, fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { vm.onRunPressed() },
                        enabled = s.btnRunEnabled,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = if (s.btnRunDanger) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Text(s.btnRunText, fontSize = 15.sp)
                    }
                    Text(
                        s.envDetail, fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(top = 5.dp)
                            .combinedClickable(onClick = {}, onLongClick = { vm.confirmInstall() })
                    )
                    AnimatedVisibility(visible = s.installing) {
                        Column {
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { (s.installProgress ?: 0) / 100f },
                                modifier = Modifier.fillMaxWidth().height(5.dp),
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        }
                    }
                    AnimatedVisibility(visible = s.btnInstallVisible) {
                        OutlinedButton(
                            onClick = { vm.confirmInstall() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 5.dp)
                                .height(36.dp),
                            shape = RoundedCornerShape(9.dp)
                        ) {
                            Text(s.btnInstallText, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(9.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(6.dp))
                    // 排队
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AnimatedQueueBig(s.queue)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            s.queue.sub, fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { vm.maybeQueryStatus(force = true) }) {
                            Text("刷新", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Text(
                        s.statusHint, fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (s.serverLine.isNotEmpty()) {
                        Text(
                            s.serverLine, fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    s.serverMotd?.let {
                        Text(it, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        s.footer, fontSize = 9.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2
                    )
                }
            }
}

/**
 * 性能卡：CPU 曲线 / 内存 / 网络 / 电池。
 *
 * ★ 这张卡的数据每 2.5 秒变一次，是整页变动最频繁的地方，
 *   所以单独拆出来 —— 它变的时候不会带着别的卡一起重组。
 */
@Composable
private fun PerfCard(vm: MainViewModel) {
    // ★ 只订阅 perf，不读整个 ui：
    //   perf 每 2.5 秒变一次，读它只会重组这张卡；
    //   若读 vm.ui 就会把角色卡、连接卡一起拖下水。
    val s = vm.perf
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "性能占用", fontSize = 13.sp, letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    s.threads, fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(
                    s.uptime, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))
            Sparkline(
                data = s.cpuHistory,
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
            )
            s.cpuNote?.let {
                Text(it, fontSize = 10.sp, color = MaterialTheme.colorScheme.tertiary)
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth()) {
                StatCol("CPU", s.cpu, Modifier.weight(1f))
                StatCol("代理内存", s.rss, Modifier.weight(1f))
                StatCol("网络 ↓/↑", s.net, Modifier.weight(1f))
                StatCol("电池 / 温度", s.batt, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PillView(pill: com.zenithmobile.app.ui.Pill) {
    Surface(
        shape = RoundedCornerShape(50),
        color = pillBg(pill.kind)
    ) {
        Text(
            pill.text,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
            fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
            color = pillColor(pill.kind)
        )
    }
}

@Composable
private fun StatBar(label: String, value: Float, max: Float, text: String, barColor: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(40.dp))
        LinearProgressIndicator(
            progress = { (value / max).coerceIn(0f, 1f) },
            modifier = Modifier
                .weight(1f)
                .height(7.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = barColor,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
        Text(
            text, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
            modifier = Modifier.width(62.dp),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = androidx.compose.ui.text.style.TextAlign.End
        )
    }
}

@Composable
private fun AnimatedQueueBig(q: QueueUi) {
    val scale by animateFloatAsState(
        targetValue = 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 600f),
        label = "queue"
    )
    Text(
        q.big, fontSize = 17.sp, fontWeight = FontWeight.Bold,
        color = pillColor(q.kind),
        modifier = Modifier.graphicsScale(scale)
    )
}

@Composable
private fun StatCol(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value, fontFamily = FontFamily.Monospace, fontSize = 13.5.sp,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HorizontalDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant)
    )
}

/** CPU 迷你折线：对应原 SparklineView */
@Composable
private fun Sparkline(data: List<Float>, color: Color, trackColor: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        // 3 条网格线
        for (i in 1..3) {
            val y = h * i / 4
            drawLine(trackColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
        }
        if (data.size < 2) return@Canvas
        val step = w / 59
        val offset = (60 - data.size) * step
        val path = Path()
        data.forEachIndexed { i, v ->
            val x = offset + i * step
            val y = h - (v / 100f) * h
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        // 填充
        val fill = Path().apply {
            addPath(path)
            lineTo(offset + (data.size - 1) * step, h)
            lineTo(offset, h)
            close()
        }
        drawPath(
            fill,
            Brush.linearGradient(listOf(color.copy(alpha = 0.33f), color.copy(alpha = 0f)), start = Offset(0f, 0f), end = Offset(0f, h))
        )
        drawPath(path, color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
internal fun pillColor(k: PillKind): Color = when (k) {
    PillKind.Ok -> Color(0xFF146C2E)
    PillKind.Warn -> Color(0xFF7A5900)
    PillKind.Err -> MaterialTheme.colorScheme.error
    PillKind.Accent -> MaterialTheme.colorScheme.primary
    PillKind.Dim -> MaterialTheme.colorScheme.onSurfaceVariant
    PillKind.Text -> MaterialTheme.colorScheme.onSurface
}

@Composable
internal fun pillBg(k: PillKind): Color = when (k) {
    PillKind.Ok -> Color(0xFFD6F5DE)
    PillKind.Warn -> Color(0xFFFFF0C2)
    PillKind.Err -> MaterialTheme.colorScheme.errorContainer
    PillKind.Accent -> MaterialTheme.colorScheme.primaryContainer
    PillKind.Dim -> MaterialTheme.colorScheme.surfaceVariant
    PillKind.Text -> MaterialTheme.colorScheme.surfaceVariant
}

private fun Modifier.graphicsScale(scale: Float) =
    this.then(Modifier.graphicsLayer { scaleX = scale; scaleY = scale })
