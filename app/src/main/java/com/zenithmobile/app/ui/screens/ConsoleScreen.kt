package com.zenithmobile.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenithmobile.app.LogBus
import com.zenithmobile.app.LogExport
import com.zenithmobile.app.Prefs
import com.zenithmobile.app.Privacy
import com.zenithmobile.app.ProxyRunner
import com.zenithmobile.app.ServerChat
import com.zenithmobile.app.ui.MainViewModel
import com.zenithmobile.app.ui.components.PageTitle
import com.zenithmobile.app.ui.components.ScrollToBottomBall
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 日志 / 控制台 Tab。
 * 逻辑与原 ConsoleFragment 完全一致：LogBus 监听、终端/游戏内切换、快捷 Chip、发送。
 */
@Composable
fun ConsoleScreen(vm: MainViewModel) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // ★ 首次组合不要同步取日志快照。
    //   LogBus.snapshot() 是 @Synchronized 的 —— 它会跟代理 stdout 读取线程
    //   抢同一把锁。代理正刷日志时，主线程就在这儿等着，
    //   而且它还要复制 1500 个字符串引用。
    //   切到「日志」Tab 那一帧因此可能卡住几十到几百毫秒。
    //   改成先显示空列表，进页面后再到后台取。
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    var toServer by remember { mutableStateOf(Prefs.consoleSendToServer) }
    var cmd by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val ctx = androidx.compose.ui.platform.LocalContext.current

    /** 每 +1 就滚到最底部一次 */
    val followTick = remember { mutableIntStateOf(0) }

    // 首次进入：后台取一次历史日志
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val snapshot = withContext(kotlinx.coroutines.Dispatchers.IO) {
            LogBus.snapshot()
        }
        lines = snapshot
        followTick.value++      // 进来先看最新的，不是停在最旧那行
    }

    // 导出日志：SAF 选保存位置后写入
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri -> if (uri != null) LogExport.write(ctx, uri) }

    // ★ LogBus 监听：进入时注册，离开时注销
    //
    // ★ 性能：这里原来写的是 lines = (lines + line).takeLast(2000)，
    //   那是 O(n²) —— 每来一行就把整个 2000 行数组复制一遍。
    //   代理刷日志时一秒能来几十行，等于每秒复制几百 KB 字符串，
    //   直接把主线程打满，表现为「打开日志页就卡」。
    //
    //   现在改成：先进环形缓冲（O(1) 追加），再节流刷到 UI。
    //   日志再快，最多也就 100ms 刷一次。
    //
    // ★ 线程安全：LogBus 的 listener 是在「代理 stdout 读取线程」上被调用的
    //   （ProxyRunner.pumpOutput），不是主线程。而下面刷新循环在主线程。
    //   所以 pending 必须用并发容器，不能用普通 ArrayDeque。
    //   （原代码直接写 Compose 的 mutableStateOf，也是跨线程写，同样不安全。）
    //
    //   计数单独用 AtomicInteger：ConcurrentLinkedQueue.size() 是 O(n)，
    //   每来一行都查一次会白费工夫。
    val pending = remember { java.util.concurrent.ConcurrentLinkedQueue<String>() }
    val pendingCount = remember { java.util.concurrent.atomic.AtomicInteger(0) }

    DisposableEffect(Unit) {
        val listener: (String) -> Unit = { line ->
            pending.add(line)
            pendingCount.incrementAndGet()
            // 环形缓冲上限 2000，超了就丢最旧的（跟原来 takeLast(2000) 语义一致）
            while (pendingCount.get() > 2000) {
                pending.poll()
                pendingCount.decrementAndGet()
            }
        }
        LogBus.addListener(listener)
        onDispose { LogBus.removeListener(listener) }
    }

    // 节流刷新：100ms 最多重绘一次。日志视图不需要 60fps，
    // 10Hz 完全够看，而且把每帧的 diff 成本压到 1/6。
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(100)
            // ★ 手指还在滑（含惯性滑动）时不要往列表里塞新行。
            //   LazyColumn 一边滚动一边插行，每插一批都要重新测量可见项，
            //   滚动就跟不上手指。先把新行攒在 pending 里，停手后一次性补上。
            if (listState.isScrollInProgress) continue
            if (pendingCount.get() > 0) {
                val batch = ArrayList<String>(pendingCount.get())
                while (true) {
                    val line = pending.poll() ?: break
                    batch.add(line)
                    pendingCount.decrementAndGet()
                }
                if (batch.isNotEmpty()) {
                    // ★ 「是不是在底部」必须在塞新行之前判断。
                    //   以前是塞完再比最后可见行号，新行一进来永远差一截，结果从不跟随。
                    val wasAtBottom = !listState.canScrollForward
                    lines = if (lines.size + batch.size > 2000) {
                        // 超上限：丢掉最旧的，只保留尾部 2000 行
                        val keep = (2000 - batch.size).coerceIn(0, lines.size)
                        lines.subList(lines.size - keep, lines.size) + batch
                    } else {
                        lines + batch
                    }
                    if (wasAtBottom) followTick.value++
                }
            }
        }
    }

    // ★ 自动滚到底
    //
    //   两个坑：
    //   1) 原来用 animateScrollToItem —— 每次新日志都启动一段滚动动画，
    //      日志快时动画被不断打断重启，本身就是卡顿源。改成瞬时 scrollToItem。
    //   2) 用户手动往上翻看历史时不该被强行拽回底部。
    //      只有「本来就在底部附近」才跟随。
    LaunchedEffect(followTick.value) {
        if (lines.isEmpty()) return@LaunchedEffect
        // ★ 用户正在滑就绝不跟随。原来只用「距底部 3 行内」判断，
        //   往上轻轻一滑仍在容差内，立刻被 scrollToItem 拽回底部，
        //   手感就是「怎么都滑不上去」。
        if (listState.isScrollInProgress) return@LaunchedEffect
        listState.scrollToItem(lines.lastIndex)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp)
    ) {
        val hideCoords = Privacy.hideCoords
        PageTitle("日志") {
            TextButton(onClick = { Privacy.changeHideCoords(!hideCoords) }) {
                Text(if (hideCoords) "显示坐标" else "隐藏坐标", fontSize = 13.sp)
            }
            TextButton(onClick = { exportLauncher.launch(LogExport.fileName()) }) {
                Text("导出", fontSize = 13.sp)
            }
            TextButton(onClick = { lines = emptyList(); LogBus.clear() }) { Text("清空", fontSize = 13.sp) }
        }

        // 日志区
        var logsBoxWidth by remember { mutableIntStateOf(0) }
        // 悬浮球展开/收起，提升到这里：点日志空白处也要能收起来
        var ballExpanded by remember { mutableStateOf(true) }
        val hasMoreBelow by remember { androidx.compose.runtime.derivedStateOf { listState.canScrollForward } }
        androidx.compose.foundation.layout.Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .onSizeChanged { logsBoxWidth = it.width }
                // 点日志区域的空白处 → 立刻把球收起来
                .pointerInput(Unit) {
                    detectTapGestures {
                        ballExpanded = false
                    }
                }
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 6.dp)
                .background(
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    RoundedCornerShape(12.dp)
                )
                .padding(10.dp)
        ) {
            // ★ 给每行加 key：没有 key 的话 LazyColumn 按位置复用节点，
            //   头部一旦被裁掉，后面所有行的内容都要重新绑定并重绘；
            //   有 key 就只动真正变了的行。
            //   key 只用行号，别混 hashCode —— 堆栈行几百字符，每帧算哈希很浪费。
            itemsIndexed(
                lines,
                key = { i, _ -> i.toLong() },
                contentType = { _, _ -> "log" }
            ) { _, line ->
                Text(
                    // 只处理看得见的行，正则的开销可以忽略
                    remember(line, hideCoords) { Privacy.text(line) },
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = when {
                        line.contains("ERROR") || line.contains("失败") -> MaterialTheme.colorScheme.error
                        line.contains("WARN") -> pillColor(com.zenithmobile.app.ui.PillKind.Warn)
                        line.contains("[系统]") || line.contains("] > ") -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                )
            }

            }

            // 悬浮球：还有内容在下面时才显示；静置几秒自动缩成小竖条，
            // 点一下重新展开，按住可拖动，缩回时吸附到最近的一侧。
            if (hasMoreBelow) ScrollToBottomBall(
                expanded = ballExpanded,
                onExpandedChange = { ballExpanded = it },
                parentWidth = logsBoxWidth,
                onClick = {
                    if (lines.isNotEmpty()) {
                        scope.launch { listState.animateScrollToItem(lines.lastIndex) }
                    }
                }
            )
        }

        // 目标切换
        Row(
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            modifier = Modifier.padding(top = 6.dp)
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                SegmentedButton(
                    selected = !toServer,
                    onClick = {
                        toServer = false
                        Prefs.consoleSendToServer = false
                    },
                    shape = SegmentedButtonDefaults.itemShape(0, 2)
                ) { Text("终端", fontSize = 12.sp) }
                SegmentedButton(
                    selected = toServer,
                    onClick = {
                        toServer = true
                        Prefs.consoleSendToServer = true
                    },
                    shape = SegmentedButtonDefaults.itemShape(1, 2)
                ) { Text("游戏内", fontSize = 12.sp) }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                if (toServer) "给游戏内发聊天" else "给代理下命令",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 快捷 Chip
        val chips = if (toServer) listOf("/register " to "/register", "/home" to "/home", "/spawn" to "/spawn", "/tpa " to "/tpa")
        else listOf("connect" to "connect", "disconnect" to "disconnect", "status" to "status", "help" to "help")
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .horizontalScroll(rememberScrollState())
        ) {
            chips.forEach { (label, c) ->
                FilterChip(
                    selected = false,
                    onClick = { cmd = c },
                    label = { Text(label, fontSize = 12.sp) }
                )
            }
        }

        // 输入行
        Row(
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            modifier = Modifier.padding(top = 4.dp)
        ) {
            OutlinedTextField(
                value = cmd,
                onValueChange = { cmd = it },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp),
                placeholder = {
                    Text(
                        if (toServer) "输入要发到游戏内的聊天" else "输入代理命令，例如 connect",
                        fontSize = 13.sp
                    )
                },
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    send(vm, cmd, toServer) { cmd = "" }
                }),
                shape = RoundedCornerShape(12.dp)
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = { send(vm, cmd, toServer) { cmd = "" } },
                modifier = Modifier
                    .height(52.dp)
                    .width(52.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
            ) {
                Icon(Icons.Filled.Send, contentDescription = "发送", tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

private fun send(vm: MainViewModel, raw: String, toServer: Boolean, onOk: () -> Unit) {
    val text = raw.trim()
    if (text.isEmpty()) return
    if (!ProxyRunner.isAlive) {
        vm.toast("代理没在运行")
        return
    }
    if (toServer) {
        if (!ServerChat.send(text)) {
            vm.toast("发送失败，看下面的日志")
            return
        }
        vm.toast("已发到游戏内")
    } else {
        ProxyRunner.command(text)
    }
    onOk()
}
