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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    val tab = vm.tab
    val tabs = listOf("状态", "白名单", "功能", "喊话", "地图", "设置")
    var overlay by remember { mutableStateOf<String?>(null) }

    // 进入即自动读取插件配置并连接；离开就停，不在后台空转
    DisposableEffect(Unit) {
        vm.open()
        onDispose { vm.raidOpen = false; vm.close() }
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
                            onClick = { vm.selectTab(i) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                // 高度固定，忙碌时内容不会上下跳
                Box(Modifier.fillMaxWidth().height(4.dp)) {
                    if (vm.busy.value.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (vm.error.value.isNotEmpty() && !vm.connected.value) ErrorBanner(vm.error.value) { vm.reconnect() }
            }
        },
        bottomBar = { vm.result.value?.let { ResultBar(it) { vm.result.value = null } } }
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
                    2 -> ToolsTab(vm, onOverlay = { if (it == "raid") vm.openRaid() else vm.loadTargets(); overlay = it })
                    3 -> ChatTab(vm)
                    4 -> MapTab(vm)
                    5 -> PanelTab(vm)
                }
            }
        }
    }

    when (overlay) {
        "killaura" -> KillAuraOverlay(vm) { overlay = null }
        "raid" -> RaidOverlay(vm) { overlay = null; vm.raidOpen = false }
    }
}

/** 连不上时说清楚原因和下一步，不让人对着一堆点了没反应的按钮猜 */
@Composable
private fun ErrorBanner(text: String, onRetry: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text, fontSize = 13.sp, lineHeight = 18.sp,
            color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onRetry) { Text("重试", fontSize = 13.sp) }
    }
}

/** 操作结果固定在底部：以前显示在长页面的最下面，点了按钮看不到任何反应 */
@Composable
internal fun ResultBar(r: BotResult, onClose: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.extraLarge,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().padding(10.dp)
    ) {
        Column(Modifier.padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    r.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    color = if (r.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onClose) { Text("关闭", fontSize = 12.sp) }
            }
            Text(
                com.zenithmobile.app.Privacy.text(r.text),
                fontSize = 13.sp, lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .padding(end = 10.dp)
                    .heightIn(max = 190.dp)
                    .verticalScroll(rememberScrollState())
            )
        }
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
