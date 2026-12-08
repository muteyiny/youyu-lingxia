package local.youyu.xiaozhang.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import local.youyu.xiaozhang.R

/** 冷启动过场：停留 120ms 后 450ms 淡出并轻微缩小，减少动效时直接结束。 */
@Composable internal fun IntroSeal(done: () -> Unit) {
    val fade = remember { Animatable(1f) }
    val spec = paperTween<Float>(450, easing = PaperMotion.Standard)
    LaunchedEffect(Unit) {
        delay(120)
        fade.animateTo(0f, spec)
        done()
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }.background(paperColors.paper), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.brand_mark), null, Modifier.size(96.dp).graphicsLayer {
            val s = 0.92f + 0.08f * fade.value; scaleX = s; scaleY = s
        })
    }
}

/** 首次打开账本时的纸色骨架：页头、分段与牌堆轮廓，1.2s 呼吸；减少动效时静止。 */
@Composable internal fun LoadingSkeleton() {
    val p = paperColors
    val alpha = if (reducedMotion()) 0.8f else rememberInfiniteTransition(label = "skeleton")
        .animateFloat(0.55f, 1f, paperLoop(1200, reverse = true), label = "breath").value
    @Composable fun block(width: Dp?, height: Dp, round: Dp = 6.dp) =
        Box((if (width == null) Modifier.fillMaxWidth() else Modifier.width(width)).height(height).clip(androidx.compose.foundation.shape.RoundedCornerShape(round))
            .background(p.paper3))
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp).graphicsLayer { this.alpha = alpha },
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        block(150.dp, 10.dp); block(170.dp, 28.dp); block(120.dp, 11.dp)
        Spacer(Modifier.height(4.dp)); block(null, 40.dp, 20.dp)
        Spacer(Modifier.height(10.dp)); block(null, 96.dp, 16.dp)
        block(null, 9.dp, 8.dp); block(null, 9.dp, 8.dp)
        Spacer(Modifier.height(10.dp)); block(null, 120.dp, 14.dp)
    }
}
