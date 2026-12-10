package local.youyu.xiaozhang

import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import java.time.YearMonth
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="zh-rCN-w430dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class P75DailyChartTest : FileUiActions() {
    private val graph get() = ui.onNodeWithContentDescription("收支折线图，支持点按与左右滑动查看", useUnmergedTree = true)
    private fun points(month: YearMonth): List<TrendPoint> {
        fun row(d: Int, type: Direction, amount: Long) = LedgerDb.Revision().apply {
            day = month.atDay(d).toString(); direction = type.name; categoryId = "测试分类"; cents = amount
        }
        return monthTrend(month, listOf(row(1,Direction.EXPENSE,10000),row(1,Direction.REFUND,3000),
            row(1,Direction.INCOME,2000),row(2,Direction.REFUND,1000),row(month.lengthOfMonth(),Direction.EXPENSE,1200)))
    }

    @Composable private fun Chart(month: YearMonth) = key(month) {
        var selected by remember { mutableIntStateOf(-1) }
        TrendLines(remember(month) { points(month) }, selected, { selected = it })
    }

    @Test fun crossYearRangeRetainsOffsettingExpenseAndRefund() {
        val end = java.time.LocalDate.of(2027, 1, 1)
        val start = end.minusDays(1)
        assertEquals("12.31–1.1", statRangeLabel(start, end))
        assertEquals("1.1–5", statRangeLabel(end, end.plusDays(4)))
        assertEquals("1.1–2.1", statRangeLabel(end, end.plusMonths(1)))
        fun row(type: Direction) = LedgerDb.Revision().apply {
            day = end.toString(); direction = type.name; categoryId = "测试"; cents = 1200
        }
        val points = rangeTrend(listOf(row(Direction.EXPENSE), row(Direction.REFUND)), start, end)
        assertEquals(0L, points.last().net)
        assertEquals(1200L, points.last().refunded)
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { activity -> activity.setContent { PaperTheme(false) { TrendBars("跨年", points) } } }
            ui.onNodeWithText("支出 ¥12.00 · 退款 ¥12.00").assertIsDisplayed()
            ui.onNodeWithText("该期间暂无趋势数据").assertDoesNotExist()
        }
    }

    @Test fun allMonthLengthsAndAccessibleDailyAmounts() {
        val date = mutableStateOf(YearMonth.of(2025,2))
        val width = mutableIntStateOf(320)
        val font = mutableFloatStateOf(1f)
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { a -> a.setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f,font.floatValue), LocalReduceMotion provides true) {
                    PaperTheme(false) { Box(Modifier.width(width.intValue.dp)) { Chart(date.value) } }
                }
            } }
            for (w in listOf(320,390,430)) for (scale in listOf(1f,1.35f)) {
                for (month in listOf(YearMonth.of(2025,2),YearMonth.of(2024,2),YearMonth.of(2026,4),YearMonth.of(2026,10))) {
                    ui.runOnIdle { date.value = month; width.intValue = w; font.floatValue = scale }
                    val days = month.lengthOfMonth()
                    fun tap(d: Int) = graph.performTouchInput { click(Offset(7f + (this.width - 14f)*(d-1)/(days-1),centerY)) }
                    fun check(d: Int, net: String, income: String) {
                        graph.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
                            "${month.monthValue}月${d}日，净支出 $net，收入 $income"))
                        ui.onNodeWithText("${month.monthValue}月${d}日").assertIsDisplayed()
                    }
                    tap(1); check(1,"¥70.00","¥20.00")
                    ui.onNodeWithText("支出 ¥100.00　·　退款 ¥30.00").assertIsDisplayed()
                    tap(2); check(2,"¥-10.00","¥0.00")
                    ui.onNodeWithText("支出 ¥0.00　·　退款 ¥10.00").assertIsDisplayed()
                    if (w == 390 && scale == 1f && days == 30) writeStatsImage(scene,"monthly-refund")
                    val y = ui.onNodeWithText("${month.monthValue}月2日").fetchSemanticsNode().boundsInWindow.top
                    graph.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(2f)) }
                    check(3,"¥0.00","¥0.00")
                    assertEquals(y, ui.onNodeWithText("${month.monthValue}月3日").fetchSemanticsNode().boundsInWindow.top, 1f)
                    tap(days); check(days,"¥12.00","¥0.00")
                    ui.onNodeWithContentDescription("下一个数据点").assertIsNotEnabled()
                    if (w == 320 && scale == 1.35f && days == 31) writeStatsImage(scene,"monthly-320-font135")
                }
            }
        }
    }

    @Test fun drawnLinesProgressAndSnapForBothMotionSettings() {
        var scope by mutableIntStateOf(0)
        var appReduced by mutableStateOf(false)
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        val setting = Settings.Global.ANIMATOR_DURATION_SCALE
        val saved = Settings.Global.getFloat(resolver,setting,1f)
        try {
            Settings.Global.putFloat(resolver,setting,1f)
            ActivityScenario.launch(MainActivity::class.java).use { scene ->
                scene.onActivity { a -> a.setContent {
                    CompositionLocalProvider(LocalReduceMotion provides appReduced) {
                        PaperTheme(false) { if (scope > 0) key(scope) { Chart(YearMonth.of(2026,11)) } }
                    }
                } }
                ui.waitForIdle()
                ui.mainClock.autoAdvance = false
                fun frame() { ui.mainClock.advanceTimeByFrame(); ui.waitForIdle() }
                fun ink(): Pair<Int,Int> {
                    val r = graph.fetchSemanticsNode().boundsInWindow
                    var blue = 0; var green = 0
                    scene.onActivity { a ->
                        val root = a.window.decorView
                        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                        try {
                            root.draw(Canvas(bmp))
                            for (y in r.top.toInt() until r.bottom.toInt()) for (x in r.left.toInt() until r.right.toInt()) {
                                when (bmp.getPixel(x,y)) {
                                    android.graphics.Color.rgb(36,93,213) -> blue++
                                    android.graphics.Color.rgb(8,124,93) -> green++
                                }
                            }
                        } finally { bmp.recycle() }
                    }
                    return blue to green
                }
                try {
                    ui.runOnIdle { scope++ }
                    frame()
                    val samples = List(36) { frame(); ink() }
                    val full = samples.last()
                    assertTrue("two drawn strokes $samples", full.first > 0 && full.second > 0)
                    assertTrue("distinct real frames $samples", samples.distinct().size > 4 && samples.first().first < full.first / 2)
                    ui.runOnIdle { scope++; appReduced = true }; repeat(3) { frame() }
                    assertEquals(listOf(full,full,full),List(3) { frame();ink() })
                    Settings.Global.putFloat(resolver,setting,0f)
                    ui.runOnIdle { scope++; appReduced = false }; repeat(3) { frame() }
                    assertEquals(listOf(full,full,full),List(3) { frame();ink() })
                    println("line reveal pixels by frame: $samples; app-reduced and system-zero: $full")
                } finally { ui.mainClock.autoAdvance = true }
            }
        } finally { Settings.Global.putFloat(resolver,setting,saved) }
    }

    @Test fun fullyRefundedPeriodAndDragRemainReadable() {
        val refunded = mutableLongStateOf(3200L)
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { a -> a.setContent {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    PaperTheme(true) {
                        var selected by remember { mutableIntStateOf(-1) }
                        val series = (1..12).map { TrendPoint("${it}月", "${it}月", 0, 0, if (it==11) refunded.longValue else 0L) }
                        TrendLines(series, selected, { selected=it })
                    }
                }
            } }
            graph.assertIsDisplayed()
            ui.onNodeWithText("支出 ¥32.00　·　退款 ¥32.00").assertIsDisplayed()
            graph.performTouchInput { swipe(Offset(7f,centerY),Offset(width-7f,centerY),250) }
            graph.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"12月，净支出 ¥0.00，收入 ¥0.00"))
            ui.onNodeWithContentDescription("上一个数据点").performClick()
            ui.onNodeWithText("支出 ¥32.00　·　退款 ¥32.00").assertIsDisplayed()
            ui.runOnIdle { refunded.longValue=0 }
            ui.onNodeWithText("该期间暂无趋势数据").assertIsDisplayed()
        }
    }
}
