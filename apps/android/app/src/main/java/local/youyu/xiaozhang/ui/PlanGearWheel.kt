package local.youyu.xiaozhang.ui

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.Shader
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import local.youyu.xiaozhang.store.Plans
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 纯离线内存合成机械齿轮棘轮滴答音效：
 * - 11ms 极短阻尼金属棘轮脉冲（零外部音频文件、零网络与存储权限）；
 * - 严格尊重系统响铃模式，静音/勿扰/震动模式下自动静默不扰民。
 */
private class GearTickAudio(context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var track: AudioTrack? = null
    private var lastTickMs = 0L

    init {
        track = buildTrack()
    }

    private fun buildTrack(): AudioTrack? = try {
        val sampleRate = 44100
        val count = 480 // ~10.9ms
        val pcm = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate
            val env = exp(-t * 420.0)
            val click = sin(2.0 * PI * 1850.0 * t) * 0.62 +
                sin(2.0 * PI * 680.0 * t) * 0.38
            val sample = (click * env * 0.34 * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            pcm[i] = sample.toShort()
        }
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        AudioTrack(attrs, format, pcm.size * 2, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE).apply {
            write(pcm, 0, pcm.size)
        }
    } catch (_: RuntimeException) {
        null
    }

    fun tick() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastTickMs < 24L) return
        lastTickMs = now
        if (audioManager?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val t = track ?: return
        try {
            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop()
            t.reloadStaticData()
            t.play()
        } catch (_: IllegalStateException) {
            // 音频焦点或设备状态短暂不可用时静默忽略，不打断交互
        }
    }

    fun release() {
        try {
            track?.stop()
            track?.release()
        } catch (_: IllegalStateException) {
            // ignore
        } finally {
            track = null
        }
    }
}

/**
 * 计划简约模式 3D 机械齿轮日期滚轮：
 * - 左右自由连续拖拉 + 惯性滑行 + 磁吸停靠；
 * - 两侧边缘实时缩小、3D 圆柱透视偏转、虚化淡出（Android 12+ 启用 GPU Blur），向中间滚动放大渐显；
 * - 每过一齿触发 CLOCK_TICK 微震与轻脆齿轮滴答声。
 */
@Composable internal fun PlanGearDateWheel(
    today: LocalDate,
    day: LocalDate,
    marks: Map<String, DayMark>,
    plans: Plans,
    select: (LocalDate) -> Unit,
) {
    val p = paperColors
    val f = fusionColors
    val reduced = reducedMotion()
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val gearAudio = remember(context) { GearTickAudio(context.applicationContext) }
    DisposableEffect(gearAudio) { onDispose { gearAudio.release() } }

    val anchorDay = remember { today }
    val targetOffset = (day.toEpochDay() - anchorDay.toEpochDay()).toFloat()
    val wheelPos = remember { Animatable(targetOffset) }
    var dragging by remember { mutableStateOf(false) }
    var animJob by remember { mutableStateOf<Job?>(null) }

    val snapSpring = paperSpring<Float>(0.82f, 440f)
    val jumpSpec = paperTween<Float>(260, easing = PaperMotion.Ease)
    val decaySpec = remember { exponentialDecay<Float>(frictionMultiplier = 2.8f) }

    var gestureReset by remember { mutableIntStateOf(0) }
    fun settleOn(date: LocalDate) {
        animJob?.cancel()
        dragging = false
        val offset = (date.toEpochDay() - anchorDay.toEpochDay()).toFloat()
        animJob = scope.launch {
            if (reduced) wheelPos.snapTo(offset) else wheelPos.animateTo(offset, snapSpring)
            select(date)
        }
    }

    // 外部日期变化时平滑滚转居中
    LaunchedEffect(targetOffset, reduced) {
        if (!dragging && abs(wheelPos.value - targetOffset) > 0.01f) {
            if (reduced) wheelPos.snapTo(targetOffset)
            else wheelPos.animateTo(targetOffset, jumpSpec)
        }
    }

    // 每经过一个整数日期齿位，触发机械触感微震 + 清脆齿轮棘轮滴答声
    LaunchedEffect(wheelPos) {
        snapshotFlow { wheelPos.value.roundToInt() }
            .distinctUntilChanged()
            .drop(1)
            .collect {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                gearAudio.tick()
            }
    }

    val centeredSlot = wheelPos.value.roundToInt()
    val centeredDate = remember(centeredSlot, anchorDay) { anchorDay.plusDays(centeredSlot.toLong()) }
    val weeks = remember { arrayOf("一", "二", "三", "四", "五", "六", "日") }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val planDays = calendarPlanDays(plans, YearMonth.from(centeredDate))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${centeredDate.year}年${centeredDate.monthValue}月",
                modifier = Modifier.padding(vertical = 3.dp),
                color = p.ink2,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            AnimatedVisibility(
                visible = centeredDate != today,
                enter = fadeIn(paperTween(160)),
                exit = fadeOut(paperTween(140)),
            ) {
                val todayPress = remember { MutableInteractionSource() }
                Box(
                    Modifier.fusionPressScale(todayPress, 0.94f)
                        .clip(PaperShape.pill)
                        .background(f.accentSoft)
                        .clickable(todayPress, null, role = Role.Button) {
                            gestureReset++
                            settleOn(today)
                        }
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) {
                    Text("回今日", color = f.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(f.glass)
                .border(1.dp, f.glassBorder, RoundedCornerShape(22.dp))
                .padding(top = 10.dp, bottom = 8.dp)
                .semantics { contentDescription = "齿轮日期滚轮，当前 ${centeredDate}" },
        ) {
            val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val slotWidthDp = maxWidth / 5.35f
            val slotWidthPx = widthPx / 5.35f
            val cardWidthDp = (slotWidthDp - 4.dp).coerceAtLeast(48.dp)
            val cardHeightDp = 86.dp
            val camDist = 12f * density.density

            Box(
                Modifier.fillMaxWidth().height(cardHeightDp + 6.dp)
                    .pointerInput(slotWidthPx, reduced, gestureReset) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val tracker = VelocityTracker()
                            tracker.addPosition(down.uptimeMillis, down.position)
                            var prevX = down.position.x
                            var moved = false
                            var canceledByVert = false

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    val totalDx = change.position.x - down.position.x
                                    val totalDy = change.position.y - down.position.y
                                    if (!moved) {
                                        if (maxOf(abs(totalDx), abs(totalDy)) <= viewConfiguration.touchSlop) continue
                                        if (abs(totalDy) > abs(totalDx) * 1.15f) {
                                            canceledByVert = true
                                            break
                                        }
                                        moved = true
                                        dragging = true
                                        animJob?.cancel()
                                    }
                                    val stepDx = change.position.x - prevX
                                    prevX = change.position.x
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    change.consume()
                                    val nextPos = wheelPos.value - (stepDx / slotWidthPx)
                                    scope.launch { wheelPos.snapTo(nextPos) }
                                }
                            } finally {
                                if (moved && dragging && !canceledByVert) {
                                    val velX = tracker.calculateVelocity().x
                                    val velDays = -velX / slotWidthPx
                                    val rawTarget = if (reduced) {
                                        wheelPos.value.roundToInt().toFloat()
                                    } else {
                                        val projected = decaySpec.calculateTargetValue(wheelPos.value, velDays)
                                        val clamped = projected.coerceIn(wheelPos.value - 14f, wheelPos.value + 14f)
                                        clamped.roundToInt().toFloat()
                                    }
                                    val snappedDate = anchorDay.plusDays(rawTarget.roundToInt().toLong())
                                    settleOn(snappedDate)
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val pos = wheelPos.value
                val baseSlot = floor(pos).toInt()
                for (delta in -4..4) {
                    val slot = baseSlot + delta
                    val signedDist = slot - pos
                    val absDist = abs(signedDist)
                    if (absDist > 3.35f) continue

                    val d = anchorDay.plusDays(slot.toLong())
                    val active = absDist < 0.48f
                    val mark = marks[d.toString()]
                    val hasPlan = d.toEpochDay() in planDays

                    // 中心放大清晰，向左右两侧平滑缩小、3D 圆柱偏转并虚化消失
                    val sc = (1.04f - 0.10f * absDist - 0.028f * absDist * absDist).coerceIn(0.46f, 1.04f)
                    val al = (1f - (absDist / 3.15f) * (absDist / 3.15f)).coerceIn(0f, 1f)
                    val rotY = if (reduced) 0f else (-signedDist * 16f).coerceIn(-48f, 48f)
                    // 圆柱弧度水平压缩，使边缘卡片像缠绕在齿轮表面一样自然收拢
                    val xPx = signedDist * slotWidthPx * (1f - 0.045f * absDist).coerceAtLeast(0.76f)
                    val yArcPx = if (reduced) 0f else (absDist * absDist) * 1.15f * density.density

                    val blurRadiusPx = if (!reduced && Build.VERSION.SDK_INT >= 31 && absDist > 1.55f) {
                        (((absDist - 1.55f) / 1.55f).coerceIn(0f, 1f) * 4.5f) * density.density
                    } else 0f

                    key(slot) {
                        Column(
                            Modifier.width(cardWidthDp).height(cardHeightDp)
                                .graphicsLayer {
                                    translationX = xPx
                                    translationY = yArcPx
                                    scaleX = sc
                                    scaleY = sc
                                    rotationY = rotY
                                    cameraDistance = camDist
                                    alpha = al
                                    renderEffect = if (Build.VERSION.SDK_INT >= 31 && blurRadiusPx > 0.4f) {
                                        RenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
                                            .asComposeRenderEffect()
                                    } else {
                                        null
                                    }
                                }
                                .clip(RoundedCornerShape(18.dp))
                                .background(
                                    if (active) Brush.verticalGradient(listOf(f.accent, f.accent2))
                                    else Brush.verticalGradient(listOf(f.glassStrong, f.glassSubtle))
                                )
                                .border(1.dp, if (active) Color.Transparent else f.glassBorder, RoundedCornerShape(18.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                ) {
                                    settleOn(d)
                                }
                                .semantics { contentDescription = d.toString() }
                                .padding(vertical = 6.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "周${weeks[d.dayOfWeek.value - 1]}",
                                color = if (active) Color.White.copy(alpha = 0.88f) else p.ink3,
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            )
                            Text(
                                "${d.dayOfMonth}",
                                color = if (active) Color.White else if (d == today) f.accent else p.ink,
                                fontSize = 16.sp,
                                lineHeight = 19.sp,
                                fontWeight = FontWeight.ExtraBold,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            )
                            Box(Modifier.heightIn(min = 16.dp), contentAlignment = Alignment.Center) {
                                if (mark != null) {
                                    Icon(
                                        painterResource(mark.icon.iconRes),
                                        null,
                                        Modifier.size(12.dp),
                                        tint = if (active) Color.White else mark.icon.color,
                                    )
                                } else if (hasPlan) {
                                    Box(
                                        Modifier.size(4.5.dp).clip(CircleShape)
                                            .background(if (active) Color.White.copy(alpha = 0.92f) else f.accent)
                                    )
                                } else {
                                    Text(
                                        LunarCalendar.labelOf(d).text,
                                        color = if (active) Color.White.copy(alpha = 0.88f) else p.ink3,
                                        fontSize = 9.5.sp,
                                        lineHeight = 13.sp,
                                        maxLines = 1,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
