package com.zenithmobile.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 日志页「滑到最底部」按钮。
 *
 * 外观：
 * - 展开：44dp 的圆，里面有向下箭头，点一下滚到最底部
 * - 缩回：20 × 44 的竖直小条，半圆那一头朝屏幕内侧、平边贴着边缘
 *
 * 位置：
 * - 可以拖到任意地方
 * - 静置 [AUTO_COLLAPSE_MS] 毫秒自动缩回，并吸附到**离它最近的那一侧**
 * - 点按钮或点日志空白处，立刻收边
 */
private const val AUTO_COLLAPSE_MS = 2200L

/** 展开态：圆 */
private val EXPANDED_SIZE = 44.dp

/** 缩回态：竖直小条 */
private val COLLAPSED_W = 20.dp
private val COLLAPSED_H = 44.dp

private val EDGE_PAD = 3.dp
private val BOTTOM_PAD = 12.dp

@Composable
fun BoxScope.ScrollToBottomBall(
    /** 是否展开。状态提升到外面，这样点日志空白处也能让它收起来 */
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    /** 父容器宽度（px），用来判断离哪边近、以及吸附定位 */
    parentWidth: Int,
    /** 点按钮：滚到最底部 */
    onClick: () -> Unit,
) {
    val density = LocalDensity.current

    // 按钮左边缘的绝对 x（px）。NaN = 还没定位
    var posLeft by remember { mutableFloatStateOf(Float.NaN) }
    // 纵向拖动量（相对默认贴底位置）
    var dragY by remember { mutableFloatStateOf(0f) }
    // 当前吸附在哪一侧：true = 右边，false = 左边。
    // 决定缩回时半圆朝哪边——必须朝屏幕内侧、平边贴边，
    // 否则会变成「开口朝里」，看着很别扭。
    var anchorRight by remember { mutableStateOf(true) }
    var interactTick by remember { mutableStateOf(0) }

    val expandedNow by rememberUpdatedState(expanded)
    val onClickNow by rememberUpdatedState(onClick)
    val onExpandedChangeNow by rememberUpdatedState(onExpandedChange)
    val collapseNow by rememberUpdatedState { onExpandedChange(false) }

    val edgePx = with(density) { EDGE_PAD.toPx() }

    // 尺寸做补间：展开 44×44 的圆，缩回 20×44 的小条
    val w by animateDpAsState(
        if (expanded) EXPANDED_SIZE else COLLAPSED_W,
        tween(220), label = "ballW"
    )
    val h by animateDpAsState(
        if (expanded) EXPANDED_SIZE else COLLAPSED_H,
        tween(220), label = "ballH"
    )
    val wPx = with(density) { w.toPx() }

    // 第一次拿到父宽度：默认贴右边
    LaunchedEffect(parentWidth) {
        if (parentWidth > 0 && posLeft.isNaN()) {
            posLeft = parentWidth - with(density) { EXPANDED_SIZE.toPx() } - edgePx
        }
    }

    // 自动缩回
    LaunchedEffect(expanded, interactTick) {
        if (!expanded) return@LaunchedEffect
        delay(AUTO_COLLAPSE_MS)
        collapseNow()
    }

    // ★ 吸附到最近的一侧：缩回时贴边，展开时留出边距
    LaunchedEffect(expanded, parentWidth, wPx) {
        if (parentWidth <= 0 || posLeft.isNaN()) return@LaunchedEffect
        val pad = if (expanded) edgePx else 0f
        val leftTarget = pad
        val rightTarget = parentWidth - wPx - pad
        // 用「当前位置的中心」判断离哪边近
        val center = posLeft + wPx / 2f
        val goRight = center >= parentWidth / 2f
        anchorRight = goRight
        val target = if (goRight) rightTarget else leftTarget
        if (abs(target - posLeft) > 0.5f) {
            Animatable(posLeft).animateTo(
                target,
                spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
            ) { posLeft = value }
        }
    }

    if (posLeft.isNaN()) return

    // 展开是圆；缩回是小竖条，半圆那一头朝向屏幕内部、平边贴着边缘。
    // 贴右边 → 左边圆角；贴左边 → 右边圆角。
    val shape = when {
        expanded -> CircleShape
        anchorRight -> RoundedCornerShape(topStart = 50.dp, bottomStart = 50.dp)
        else -> RoundedCornerShape(topEnd = 50.dp, bottomEnd = 50.dp)
    }

    Box(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .offset {
                IntOffset(
                    x = posLeft.roundToInt(),
                    y = -with(density) { BOTTOM_PAD.roundToPx() } + dragY.roundToInt()
                )
            }
            .size(w, h)
            .clip(shape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.9f))
            .pointerInput(Unit) {
                // ★ 不能用 detectDragGestures 兼做点击：位移没超过 touchSlop 时
                //   它把手势判为取消，onDragEnd 不回调，轻点就完全没反应。
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var total = 0f
                    var dragging = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val ptr = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ptr.pressed) {
                            if (!dragging) {
                                // 消费掉这次点击，避免冒泡到外层被当成「点空白」
                                ptr.consume()
                                if (expandedNow) {
                                    onClickNow()
                                    // 点一下就收边，不用等自动收
                                    collapseNow()
                                } else {
                                    onExpandedChangeNow(true)
                                }
                            }
                            interactTick++
                            break
                        }
                        val d = ptr.positionChange()
                        total += abs(d.x) + abs(d.y)
                        if (!dragging && total > viewConfiguration.touchSlop) {
                            dragging = true
                            onExpandedChangeNow(true)
                        }
                        if (dragging) {
                            posLeft = (posLeft + d.x)
                                .coerceIn(0f, parentWidth - wPx)
                            dragY += d.y
                            interactTick++
                            ptr.consume()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Filled.KeyboardArrowDown,
            contentDescription = if (expanded) "滑到最底部" else "展开",
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(if (expanded) 26.dp else 18.dp)
        )
    }
}
