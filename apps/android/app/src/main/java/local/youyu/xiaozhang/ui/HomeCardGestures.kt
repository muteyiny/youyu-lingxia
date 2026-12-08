package local.youyu.xiaozhang.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal enum class DeckGestureEnd {
    NextCard,
    Expand,
    Collapse,
    SwitchLeft,
    SwitchRight,
    Cancel,
}

/**
 * 常驻单指针卡堆手势处理器（折叠态与展开态无缝共用，避免状态切换时拆装 pointerInput 引起卡顿）：
 * - 折叠态：上滑切下一张卡、下滑直接连续推进展开进度、左右横拖切换资金/信用；
 * - 展开态：仅拦截上拖实时叠拢回收，下滑完全交还外层页面自然滚动。
 */
@Composable internal fun Modifier.walletDeckGestures(
    expanded: () -> Boolean,
    canCycle: () -> Boolean,
    onGestureStart: (downY: Float, expandingOrCollapsing: Boolean) -> Unit,
    onDragX: (Float) -> Unit,
    onLiftY: (Float) -> Unit,
    onExpandDrag: (Float) -> Unit,
    onGestureEnd: (DeckGestureEnd) -> Unit,
): Modifier {
    val isExpanded by rememberUpdatedState(expanded)
    val allowCycle by rememberUpdatedState(canCycle)
    val startCb by rememberUpdatedState(onGestureStart)
    val dragXCb by rememberUpdatedState(onDragX)
    val liftYCb by rememberUpdatedState(onLiftY)
    val expandCb by rememberUpdatedState(onExpandDrag)
    val endCb by rememberUpdatedState(onGestureEnd)

    return pointerInput(Unit) {
        val flingSpeed = 640.dp.toPx()
        val switchDist = 46.dp.toPx()
        val expandThreshold = 36.dp.toPx()
        val collapseThreshold = 48.dp.toPx()

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val velocity = VelocityTracker()
            velocity.addPosition(down.uptimeMillis, down.position)
            var startedExpanded = false
            var mode: Char? = null // 'x' 横切组 | 'u' 折叠上滑 | 'd' 折叠下滑展开 | 'c' 展开上拖回收
            var outcome = DeckGestureEnd.Cancel

            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed) break
                    val delta = change.position - down.position
                    val height = size.height.coerceAtLeast(1)
                    val width = size.width.coerceAtLeast(1)

                    if (mode == null) {
                        if (maxOf(abs(delta.x), abs(delta.y)) <= viewConfiguration.touchSlop) {
                            if (!change.pressed) break
                            continue
                        }
                        // 以手指越过触摸阈值时的卡组状态判定，允许顶栏切组后立即开始下拉。
                        startedExpanded = isExpanded()
                        mode = if (startedExpanded) {
                            if (allowCycle() && delta.y < 0f && abs(delta.y) > abs(delta.x) * 1.15f) 'c'
                            else break
                        } else {
                            if (abs(delta.x) > abs(delta.y) * 1.05f) 'x'
                            else if (delta.y < 0f) 'u'
                            else if (allowCycle()) 'd'
                            else break
                        }
                        startCb(down.position.y, mode == 'd' || mode == 'c')
                    }

                    if (!startedExpanded && allowCycle()) {
                        if (mode == 'u' && delta.y > viewConfiguration.touchSlop) {
                            mode = 'd'
                            startCb(down.position.y, true)
                        } else if (mode == 'd' && delta.y < -viewConfiguration.touchSlop) {
                            expandCb(0f)
                            mode = 'u'
                            startCb(down.position.y, false)
                        }
                    }

                    velocity.addPosition(change.uptimeMillis, change.position)
                    change.consume()

                    when (mode) {
                        'x' -> dragXCb((delta.x / width).coerceIn(-1f, 1f))
                        'u' -> liftYCb((-delta.y / height).coerceIn(0f, 1f))
                        'd', 'c' -> expandCb(delta.y)
                    }

                    if (!change.pressed) {
                        val vel = velocity.calculateVelocity()
                        outcome = when (mode) {
                            'x' -> {
                                val flick = abs(delta.x) > 18.dp.toPx() && abs(vel.x) > flingSpeed * 0.65f
                                when {
                                    delta.x <= -switchDist || (delta.x < 0 && flick) -> DeckGestureEnd.SwitchLeft
                                    delta.x >= switchDist || (delta.x > 0 && flick) -> DeckGestureEnd.SwitchRight
                                    else -> DeckGestureEnd.Cancel
                                }
                            }
                            'u' -> {
                                val flickUp = delta.y < -20.dp.toPx() && vel.y < -flingSpeed
                                if (allowCycle() && (delta.y <= -height * 0.25f || flickUp)) DeckGestureEnd.NextCard
                                else DeckGestureEnd.Cancel
                            }
                            'd' -> {
                                val flickDown = delta.y > 20.dp.toPx() && vel.y > flingSpeed * 0.65f
                                if (allowCycle() && (delta.y >= expandThreshold || flickDown)) DeckGestureEnd.Expand
                                else DeckGestureEnd.Cancel
                            }
                            'c' -> {
                                val flickUp = delta.y < -20.dp.toPx() && vel.y < -flingSpeed * 0.65f
                                if (delta.y <= -collapseThreshold || flickUp) DeckGestureEnd.Collapse
                                else DeckGestureEnd.Cancel
                            }
                            else -> DeckGestureEnd.Cancel
                        }
                        break
                    }
                }
            } finally {
                if (mode != null) endCb(outcome)
            }
        }
    }
}
