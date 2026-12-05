package com.zenithmobile.app.botctl

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * BotCtl 控制台 —— 云析风格。
 *
 * 去重：版本控制（Zenith 设置页已有）、日志（Zenith 日志页已有）已移除。
 * 保留 BotCtl 独有能力：白名单、自动化模块、Baritone、喊话、地图、面板连接。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BotCtlScreen(vm: BotCtlViewModel = viewModel(), onBack: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("状态", "白名单", "功能", "喊话", "地图", "设置")
    var overlay by remember { mutableStateOf<String?>(null) }

    // 进入即自动读取插件配置并连接，无需手动填
    LaunchedEffect(Unit) {
        if (!vm.connected.value) vm.autoConnect()
    }
    LaunchedEffect(tab) {
        if (vm.connected.value) {
            when (tab) {
                0 -> vm.refreshAll()
                1 -> vm.refreshWhitelist()
                4 -> vm.loadMapIndex()
            }
        }
    }

    val slideSpec = spring<IntOffset>(dampingRatio = 0.82f, stiffness = 320f)
    val fadeSpec = spring<Float>(dampingRatio = 0.9f, stiffness = 380f)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onBack) { Text("返回", fontSize = 14.sp) }
                    Text(
                        "BotCtl 控制台",
                        fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    StatusDot(vm.connected.value)
                }
                // 极简 Tab 栏：无胶囊背景，选中文字加深 + 底部 3px 圆角指示线
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tabs.forEachIndexed { i, t ->
                        MinimalTab(
                            text = t,
                            selected = tab == i,
                            onClick = { tab = i },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (vm.busy.value.isNotEmpty()) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }
            }
        }
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val forward = targetState > initialState
                    if (forward) {
                        (fadeIn(fadeSpec) + slideInHorizontally(slideSpec) { it / 5 })
                            .togetherWith(fadeOut(fadeSpec) + slideOutHorizontally(slideSpec) { -it / 5 })
                    } else {
                        (fadeIn(fadeSpec) + slideInHorizontally(slideSpec) { -it / 5 })
                            .togetherWith(fadeOut(fadeSpec) + slideOutHorizontally(slideSpec) { it / 5 })
                    }
                },
                label = "botctlTab"
            ) { t ->
                when (t) {
                    0 -> StatusTab(vm)
                    1 -> WhitelistTab(vm)
                    2 -> ToolsTab(vm, onOverlay = { overlay = it })
                    3 -> ChatTab(vm)
                    4 -> MapTab(vm)
                    5 -> PanelTab(vm, onConnect = { vm.connect() })
                }
            }
        }
    }

    when (overlay) {
        "killaura" -> KillAuraOverlay(vm) { overlay = null }
        "raid" -> RaidOverlay(vm) { overlay = null }
    }
}

@Composable
private fun StatusDot(connected: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
        Box(
            Modifier.size(8.dp).clip(RoundedCornerShape(4.dp))
                .background(if (connected) Color(0xFF4CAF50) else Color(0xFFBDBDBD))
        )
        Spacer(Modifier.width(5.dp))
        Text(
            if (connected) "已连接" else "未连接",
            fontSize = 11.sp,
            color = if (connected) Color(0xFF4CAF50) else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 极简 Tab：无背景，未选中浅灰 (#888888)，选中深蓝主色 + 下方 3dp 圆角指示线（宽度=文字宽度）。
 */
@Composable
private fun MinimalTab(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val unselected = Color(0xFF888888)
    val color by androidx.compose.animation.animateColorAsState(
        targetValue = if (selected) primary else unselected,
        animationSpec = androidx.compose.animation.core.tween(200),
        label = "tabColor"
    )
    var textWidth by remember { mutableStateOf(0.dp) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val indicatorWidth by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (selected) textWidth else 0.dp,
        animationSpec = androidx.compose.animation.core.spring(
            dampingRatio = 0.82f, stiffness = 420f
        ),
        label = "indicator"
    )

    Column(
        modifier
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = color,
            maxLines = 1,
            onTextLayout = { result ->
                if (result.size.width > 0) {
                    textWidth = with(density) { result.size.width.toDp() }
                }
            }
        )
        Spacer(Modifier.height(5.dp))
        Box(
            Modifier
                .width(indicatorWidth)
                .height(3.dp)
                .clip(RoundedCornerShape(1.5.dp))
                .background(if (selected) primary else Color.Transparent)
        )
    }
}

@Composable
fun BotBtn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, danger: Boolean = false) {
    Button(
        onClick = onClick, modifier = modifier.height(40.dp),
        shape = RoundedCornerShape(12.dp),
        colors = if (danger) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
        else ButtonDefaults.buttonColors()
    ) { Text(text, fontSize = 12.sp, maxLines = 1) }
}

@Composable
fun BotOutlineBtn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(onClick = onClick, modifier = modifier.height(40.dp), shape = RoundedCornerShape(12.dp)) {
        Text(text, fontSize = 12.sp, maxLines = 1)
    }
}
