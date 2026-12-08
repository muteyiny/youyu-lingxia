package local.youyu.xiaozhang.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import local.youyu.xiaozhang.store.AvatarCrop
import java.util.Locale
import kotlin.math.roundToInt

@Composable internal fun ColumnScope.AvatarEditor(model: LedgerModel, image: Bitmap, cancel: () -> Unit, select: (ByteArray) -> Unit) {
    val p = paperColors
    val f = fusionColors
    var crop by remember(image) { mutableStateOf(AvatarCrop.centered(image.width, image.height)) }
    val width = image.width
    val height = image.height
    val baseSpan = minOf(width, height).coerceAtLeast(1).toFloat()
    val pixels = remember(image) { image.asImageBitmap() }
    val area = crop.rect(width, height)
    val currentScale = (baseSpan / area.width().coerceAtLeast(1).toFloat()).coerceIn(1f, 4f)
    fun shift(x: Float, y: Float, zoom: Float): Boolean {
        crop = crop.move(width, height, .5f, .5f, x, y, zoom)
        return true
    }
    BackHandler(!model.busy, cancel)
    EditorSheet("头像 1:1 圆形裁剪", cancel, !model.busy, footer = {
        Save(model, "确认裁剪并应用") { val chosen = crop; model.launchWork({ chosen.encode(image) }, select) }
    }) {
        Note("拖动调整位置，双指捏合或拖动下方滑块缩放。")
        val stageShape = RoundedCornerShape(20.dp)
        val frame = Modifier.align(Alignment.CenterHorizontally)
            .size(224.dp)
            .clip(stageShape)
            .background(Color(0xFF0F172A))
            .semantics {
                contentDescription = "头像裁剪框"
                customActions = listOf(
                    CustomAccessibilityAction("放大") { shift(0f, 0f, 1.25f) },
                    CustomAccessibilityAction("缩小") { shift(0f, 0f, .8f) },
                    CustomAccessibilityAction("向左移动图片") { shift(-.15f, 0f, 1f) },
                    CustomAccessibilityAction("向右移动图片") { shift(.15f, 0f, 1f) },
                    CustomAccessibilityAction("向上移动图片") { shift(0f, -.15f, 1f) },
                    CustomAccessibilityAction("向下移动图片") { shift(0f, .15f, 1f) },
                )
            }
            .pointerInput(image) {
                awaitEachGesture {
                    awaitFirstDown()
                    do {
                        val event = awaitPointerEvent()
                        val anchor = event.calculateCentroid(useCurrent = false)
                        val pan = event.calculatePan()
                        val zoom = event.calculateZoom()
                        if (pan.x != 0f || pan.y != 0f || zoom != 1f) {
                            crop = crop.move(
                                width, height, anchor.x / size.width, anchor.y / size.height,
                                pan.x / size.width, pan.y / size.height, zoom,
                            )
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }

        Box(frame) {
            Canvas(Modifier.fillMaxSize()) {
                drawImage(
                    pixels,
                    IntOffset(area.left, area.top),
                    IntSize(area.width(), area.height()),
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                )
                // 1:1 预览版圆形半透明遮罩 + 亮白取景环（.fn-crop-mask）
                val mask = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(0f, 0f, size.width, size.height))
                    val inset = 2.dp.toPx()
                    addOval(Rect(inset, inset, size.width - inset, size.height - inset))
                }
                drawPath(mask, Color(0x88000000))
                val radius = size.minDimension / 2f - 2.dp.toPx()
                drawCircle(
                    color = Color.White.copy(alpha = 0.90f),
                    radius = radius,
                    center = Offset(size.width / 2f, size.height / 2f),
                    style = Stroke(2.dp.toPx()),
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("缩放", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Slider(
                value = currentScale.coerceIn(1f, 3f),
                onValueChange = { target ->
                    val factor = (target / currentScale.coerceAtLeast(0.01f)).coerceIn(0.5f, 2f)
                    if (kotlin.math.abs(factor - 1f) > 0.005f) {
                        crop = crop.move(width, height, .5f, .5f, 0f, 0f, factor)
                    }
                },
                valueRange = 1f..3f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(thumbColor = f.accent, activeTrackColor = f.accent),
            )
            Text(String.format(Locale.US, "%.2fx", currentScale), color = p.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(
                    Modifier.size(44.dp).clip(CircleShape)
                        .semantics { contentDescription = "圆形头像预览" }
                ) {
                    drawImage(
                        pixels,
                        IntOffset(area.left, area.top),
                        IntSize(area.width(), area.height()),
                        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    )
                }
                Text("圆形头像实时预览", color = p.ink3, fontSize = 11.5.sp)
            }
            PaperButton("取消裁剪", cancel, tone = ButtonTone.Ghost, small = true, enabled = !model.busy)
        }
    }
}
