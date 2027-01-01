package com.zenithmobile.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenithmobile.app.Accounts
import com.zenithmobile.app.Prefs
import com.zenithmobile.app.Privacy
import com.zenithmobile.app.ui.MainViewModel
import com.zenithmobile.app.ui.PillKind
import com.zenithmobile.app.ui.components.CardTitle
import com.zenithmobile.app.ui.components.Dim
import com.zenithmobile.app.ui.components.PageTitle
import com.zenithmobile.app.ui.components.ZenithCard

/**
 * 主页：四张卡片（角色状态 / 连接 / 目标服务器 / 性能）。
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
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HomeHeader(vm)
            PlayerCard(vm)
            ConnectionCard(vm)
            ServerCard(vm)
            PerfCard(vm)
            Spacer(Modifier.height(20.dp))
        }
    }

}

/** 顶部标题 + 状态胶囊 */
@Composable
private fun HomeHeader(vm: MainViewModel) {
    val pill = vm.ui.pill
    // 多开时要说清楚现在看的是哪个号，不然几个号的数据长得一样，分不出来
    val rev = Accounts.rev
    val who = remember(rev) { if (Accounts.list().size > 1) "正在查看：${Accounts.activeItem().label}" else "MC 代理 · 手机上跑" }
    PageTitle("Zenith Mobile", who) { PillView(pill) }
}

/** 角色状态卡：血量 / 饥饿 / 坐标 / 等级 */
@Composable
private fun PlayerCard(vm: MainViewModel) {
    val player = vm.ui.player
    ZenithCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardTitle("角色状态", Modifier.weight(1f))
            Text(player.state, fontSize = 12.sp, color = pillColor(player.stateKind))
        }
        Spacer(Modifier.height(12.dp))
        StatBar("血量", player.hp, 20f, player.hpText, barColor = if (player.hpColor == PillKind.Text) MaterialTheme.colorScheme.primary else pillColor(player.hpColor))
        Spacer(Modifier.height(8.dp))
        StatBar("饥饿", player.food, 20f, player.foodText, barColor = MaterialTheme.colorScheme.tertiary)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (Privacy.hideCoords) "坐标已隐藏" else player.coords,
                fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { vm.copyCoords() }
                    .padding(vertical = 4.dp)
            )
            TextButton(
                onClick = { Privacy.changeHideCoords(!Privacy.hideCoords) },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                modifier = Modifier.height(32.dp)
            ) { Text(if (Privacy.hideCoords) "显示坐标" else "隐藏", fontSize = 12.sp) }
            Spacer(Modifier.width(4.dp))
            Text(
                player.level, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Dim(player.hint, Modifier.padding(top = 2.dp))
    }
}

/** 连接卡：地址 / 启动按钮 / 运行环境 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConnectionCard(vm: MainViewModel) {
    val s = vm.ui
    ZenithCard {
        CardTitle("连接")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    s.address, fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold, fontSize = 19.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { vm.copyText("localhost:${Prefs.bindPort}") }
                        .padding(vertical = 2.dp)
                )
                Dim(s.route)
            }
            TextButton(onClick = { vm.copyAddress() }) { Text("复制地址", fontSize = 13.sp) }
        }
        Spacer(Modifier.height(8.dp))
        Dim(s.lanLabel)
        if (s.lanAddress.isNotEmpty()) {
            Text(
                s.lanAddress, fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold, fontSize = 15.sp,
                color = if (s.lanAddress.startsWith("暂时")) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { vm.copyAddress() }
                    .padding(vertical = 2.dp)
            )
        }
        if (s.lanKind.isNotEmpty()) Dim(s.lanKind)
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { vm.onRunPressed() },
            enabled = s.btnRunEnabled,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = MaterialTheme.shapes.large,
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = if (s.btnRunDanger) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary,
                contentColor = if (s.btnRunDanger) MaterialTheme.colorScheme.onError
                else MaterialTheme.colorScheme.onPrimary
            )
        ) { Text(s.btnRunText, fontSize = 15.sp) }
        AnimatedVisibility(visible = s.installing) {
            LinearProgressIndicator(
                progress = { (s.installProgress ?: 0) / 100f },
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(5.dp),
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        }
        Dim(
            s.envDetail,
            Modifier
                .padding(top = 8.dp)
                .combinedClickable(onClick = {}, onLongClick = { vm.confirmInstall() })
        )
        AnimatedVisibility(visible = s.btnInstallVisible && !s.installing) {
            OutlinedButton(
                onClick = { vm.confirmInstall() },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(44.dp),
                shape = MaterialTheme.shapes.large
            ) { Text(s.btnInstallText, fontSize = 13.sp) }
        }
        if (s.footer.isNotEmpty()) Dim(s.footer, Modifier.padding(top = 6.dp))
    }
}

/** 目标服务器卡：排队位置 / 在线人数 / MOTD */
@Composable
private fun ServerCard(vm: MainViewModel) {
    val s = vm.ui
    ZenithCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardTitle("目标服务器", Modifier.weight(1f))
            TextButton(
                onClick = { vm.maybeQueryStatus(force = true) },
                enabled = !s.querying,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                modifier = Modifier.height(32.dp)
            ) { Text(if (s.querying) "查询中…" else "刷新", fontSize = 13.sp) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.queue.big, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = pillColor(s.queue.kind))
            Spacer(Modifier.width(10.dp))
            Dim(s.queue.sub, Modifier.weight(1f))
        }
        if (s.serverLine.isNotEmpty()) {
            Text(
                s.serverLine, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 6.dp)
            )
        }
        s.serverMotd?.takeIf { it.isNotBlank() }?.let { Dim(it, Modifier.padding(top = 2.dp)) }
        Dim(s.statusHint, Modifier.padding(top = 2.dp))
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
    ZenithCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardTitle("性能占用", Modifier.weight(1f))
            Text(
                s.threads, fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp)
            )
            Text(
                s.uptime, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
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
            Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.tertiary)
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
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(36.dp))
        LinearProgressIndicator(
            progress = { (value / max).coerceIn(0f, 1f) },
            modifier = Modifier
                .weight(1f)
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = barColor,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
        Text(
            text, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
            modifier = Modifier.width(72.dp),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = androidx.compose.ui.text.style.TextAlign.End
        )
    }
}

@Composable
private fun StatCol(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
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

/** 绿 / 黄不在 Material 色板里，要自己分深浅：深色底上还用深绿字，根本看不清 */
@Composable
private fun darkNow(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable
internal fun pillColor(k: PillKind): Color = when (k) {
    PillKind.Ok -> if (darkNow()) Color(0xFF7EDB95) else Color(0xFF146C2E)
    PillKind.Warn -> if (darkNow()) Color(0xFFF2C14E) else Color(0xFF7A5900)
    PillKind.Err -> MaterialTheme.colorScheme.error
    PillKind.Accent -> MaterialTheme.colorScheme.primary
    PillKind.Dim -> MaterialTheme.colorScheme.onSurfaceVariant
    PillKind.Text -> MaterialTheme.colorScheme.onSurface
}

@Composable
internal fun pillBg(k: PillKind): Color = when (k) {
    PillKind.Ok -> if (darkNow()) Color(0xFF12391F) else Color(0xFFD6F5DE)
    PillKind.Warn -> if (darkNow()) Color(0xFF3D3008) else Color(0xFFFFF0C2)
    PillKind.Err -> MaterialTheme.colorScheme.errorContainer
    PillKind.Accent -> MaterialTheme.colorScheme.primaryContainer
    PillKind.Dim -> MaterialTheme.colorScheme.surfaceVariant
    PillKind.Text -> MaterialTheme.colorScheme.surfaceVariant
}
