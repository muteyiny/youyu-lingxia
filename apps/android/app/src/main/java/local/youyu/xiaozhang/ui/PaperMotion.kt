package local.youyu.xiaozhang.ui

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.KeyframesSpec
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * 全站动效出口：统一收口 tween / spring / keyframes，确保「减弱动画」或系统关闭动效时一律瞬达终态。
 */
object PaperMotion {
    val Ease: Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val Overshoot: Easing = CubicBezierEasing(0.22f, 1.24f, 0.36f, 1f)
    val SwitchEase: Easing = CubicBezierEasing(0.22f, 1.32f, 0.36f, 1f)
    val Pop: Easing = CubicBezierEasing(0.22f, 1.45f, 0.36f, 1f)
    val Standard: Easing = FastOutSlowInEasing

    const val QUICK = 160
    const val TOGGLE = 200
    const val ENTER = 240
    const val PAGE = 260
    const val PUSH = 280
    const val STAGGER_ITEM = 300
    const val ROTATE = 320
    const val DOCK = 340
    const val STACK = 420
    const val STAGGER = 32
}

internal val LocalPaperMotionReduced = staticCompositionLocalOf<Boolean?> { null }

@Composable internal fun observeReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    val setting = Settings.Global.ANIMATOR_DURATION_SCALE
    fun systemOff() = Settings.Global.getFloat(resolver, setting, 1f) == 0f
    var disabled by remember(resolver) { mutableStateOf(systemOff()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { disabled = systemOff() }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(setting), false, observer)
        disabled = systemOff()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return LocalReduceMotion.current || disabled
}

@Composable fun reducedMotion(): Boolean = LocalPaperMotionReduced.current ?: observeReducedMotion()

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun rememberPaperSheetState(
    isBusy: () -> Boolean,
    dismiss: () -> Unit,
    skipPartiallyExpanded: Boolean = true,
): SheetState {
    val reduced = reducedMotion()
    val instant by rememberUpdatedState(reduced)
    val currentBusy by rememberUpdatedState(isBusy)
    val close by rememberUpdatedState(dismiss)
    val density = LocalDensity.current
    val distance = remember(density) { { with(density) { 56.dp.toPx() } } }
    val velocity = remember(density) { { with(density) { 125.dp.toPx() } } }
    val confirm = remember { { target: SheetValue ->
        when {
            target != SheetValue.Hidden -> true
            currentBusy() -> false
            instant -> { close(); false }
            else -> true
        }
    } }
    return rememberSaveable(density, skipPartiallyExpanded, saver = SheetState.Saver(skipPartiallyExpanded, distance, velocity, confirm, false)) {
        SheetState(
            skipPartiallyExpanded = skipPartiallyExpanded,
            positionalThreshold = distance,
            velocityThreshold = velocity,
            initialValue = when {
                !reduced -> SheetValue.Hidden
                skipPartiallyExpanded -> SheetValue.Expanded
                else -> SheetValue.PartiallyExpanded
            },
            confirmValueChange = confirm,
        )
    }
}

@Composable fun <T> paperTween(durationMillis: Int, delayMillis: Int = 0, easing: Easing = PaperMotion.Ease): FiniteAnimationSpec<T> =
    if (reducedMotion()) snap() else tween(durationMillis, delayMillis, easing)

@Composable fun <T> paperSpring(
    dampingRatio: Float = 0.72f,
    stiffness: Float = Spring.StiffnessMediumLow,
    visibilityThreshold: T? = null,
): FiniteAnimationSpec<T> =
    if (reducedMotion()) snap() else spring(dampingRatio, stiffness, visibilityThreshold)

@Composable fun <T> paperKeyframes(init: KeyframesSpec.KeyframesSpecConfig<T>.() -> Unit): FiniteAnimationSpec<T> =
    if (reducedMotion()) snap() else keyframes(init)

fun <T> paperLoop(durationMillis: Int, easing: Easing = PaperMotion.Standard, reverse: Boolean = false): InfiniteRepeatableSpec<T> =
    infiniteRepeatable(tween(durationMillis, easing = easing), if (reverse) RepeatMode.Reverse else RepeatMode.Restart)
