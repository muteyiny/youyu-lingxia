package local.youyu.xiaozhang

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.lifecycle.ViewModelProvider
import java.util.concurrent.CountDownLatch
import java.time.LocalDate
import java.time.ZoneId
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w430dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class P75CategoryChartTest : FileUiActions() {
    @Test fun statisticsEntrySelectsActualCategoryAndDay() {
        android.provider.Settings.Global.putFloat(org.robolectric.RuntimeEnvironment.getApplication().contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val first=LocalDate.now().withDayOfMonth(1)
        fun seed(store:Ledger) {
            store.saveAccount(null,"统计验收","现金","",null)
            val data=store.view()
            val wallet=data.accounts.single { it.name=="统计验收" }.id
            fun category(name:String)=data.categories.single { it.name==name && it.bookId==DAILY }.id
            fun save(id:String,d:Int,type:Direction,c:String,amount:Long) {
                val date=first.withDayOfMonth(d)
                store.save(id,0,Draft(DAILY,type,category(c),wallet,amount,date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                    date,"统计验收$id",original=if(type==Direction.REFUND) "expense" else null))
            }
            save("expense",1,Direction.EXPENSE,"餐饮",10000)
            save("refund-a",1,Direction.REFUND,"餐饮",3000)
            save("salary",1,Direction.INCOME,"工资",2000)
            save("refund-b",2,Direction.REFUND,"餐饮",1000)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            lateinit var model:LedgerModel
            val done=CountDownLatch(1)
            scene.onActivity { a -> model=ViewModelProvider(a)[LedgerModel::class.java] }
            ui.waitUntil(20000) { ui.waitForIdle();model.data!=null && !model.busy }
            scene.onActivity { model.run({ seed(model.store) }) { done.countDown() } }
            ui.waitUntil(20000) { ui.waitForIdle();assertNull(model.error);done.count==0L }
            tab("统计")
            try { waitFor("分类占比") } catch(e:AssertionError) { throw AssertionError(ui.onRoot().printToString(8),e) }
            ui.onNode(hasText("餐饮") and hasClickAction()).performScrollTo().performClick()
            ui.onNode(hasText("查看「餐饮」账单明细",substring=true) and hasClickAction()).performScrollTo().performClick()
            waitFor("筛选净支出 · 3 笔")
            ui.onNodeWithText("分类：餐饮 ×").performScrollTo().performClick()
            waitFor("筛选净支出 · 4 笔")
            tab("统计");waitFor("收支趋势（点）折线图")
            val graph=ui.onNodeWithContentDescription("收支折线图，支持点按与左右滑动查看",useUnmergedTree=true).performScrollTo()
            graph.performTouchInput { click(Offset(7f + (width-14f)/(first.lengthOfMonth()-1),centerY)) }
            ui.onNodeWithText("${first.monthValue}月2日").assertExists()
            graph.assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "${first.monthValue}月2日，净支出 ¥-10.00，收入 ¥0.00"))
            ui.onNodeWithText("年", useUnmergedTree=true).performScrollTo().performClick()
            val annual = ui.onNodeWithContentDescription("收支折线图，支持点按与左右滑动查看", useUnmergedTree=true).performScrollTo()
            annual.assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
                "${first.year}年${first.monthValue}月，净支出 ¥60.00，收入 ¥20.00"))
            ui.onNodeWithText("月", useUnmergedTree=true).performScrollTo().performClick()
            graph.performScrollTo().assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
                "${first.monthValue}月2日，净支出 ¥-10.00，收入 ¥0.00"))
            ui.onNodeWithText("区间", useUnmergedTree=true).performScrollTo().performClick()
            ui.onNodeWithText("收支趋势（点）柱形图").assertExists()
            ui.onNodeWithText("日", useUnmergedTree=true).performScrollTo().performClick()
            ui.onNodeWithText("当日收支").assertExists()
            ui.onNodeWithText("收支趋势（点）柱形图").assertDoesNotExist()
            ui.onNodeWithText("收支趋势（点）折线图").assertDoesNotExist()
            val actual=onDisk { periodTotals(model.store.view().entries) }
            assertEquals(6000L,actual.net);assertEquals(2000L,actual.income)
            println("MainActivity stats -> filteredBills=3 -> allBills=4 -> refundDay=-10/0; repository month net=60 income=20")
        }
    }

    @Test fun nextChartKeepsItsPositionWhileSectorReturns() {
        val book = LedgerDb.Book().apply { id = DAILY; name = "日常账本" }
        val cats = listOf("餐饮", "交通").map { LedgerDb.Category().apply { id = it; name = it; bookId = DAILY } }
        val data = LedgerView(listOf(book), emptyList(), cats, emptyList(), emptyMap(), LedgerDb.Profile(), emptyList())
        val totals = PeriodTotals(10000, 0, 0, mapOf("餐饮" to 6000L, "交通" to 4000L))
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { a -> a.setContent { PaperTheme(false) {
                androidx.compose.foundation.layout.Column {
                    CategoryChart(data, totals, {})
                    androidx.compose.material3.Text("后续图表")
                }
            } } }
            val next = ui.onNodeWithText("后续图表", useUnmergedTree = true)
            val ring = ui.onNodeWithContentDescription("分类净支出占比", useUnmergedTree = true)
            val initial = next.fetchSemanticsNode().boundsInRoot.top
            val bounds = ring.fetchSemanticsNode().boundsInWindow
            fun outerMarginPixels(): List<Int> {
                val pixels = mutableListOf<Int>()
                scene.onActivity { a ->
                    val root = a.window.decorView
                    val bitmap = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
                    try {
                        root.draw(android.graphics.Canvas(bitmap))
                        val safeRadius = bounds.width / 2f - 4f
                        for (degrees in 0 until 360 step 3) {
                            val angle = Math.toRadians(degrees.toDouble())
                            pixels += bitmap.getPixel((bounds.center.x + safeRadius * kotlin.math.cos(angle)).toInt(),
                                (bounds.center.y + safeRadius * kotlin.math.sin(angle)).toInt())
                        }
                    } finally { bitmap.recycle() }
                }
                return pixels
            }
            val resting = outerMarginPixels()
            fun tapSlice() = ring.performTouchInput { click(Offset(width * 0.86f, centerY)) }
            tapSlice()
            ui.onNode(hasText("查看「餐饮」账单明细", substring = true) and hasClickAction()).assertExists()
            assertEquals("vertical-lift 3D sector stays inside safe canvas bounds", resting, outerMarginPixels())
            assertEquals(initial, next.fetchSemanticsNode().boundsInRoot.top, 1f)
            ui.mainClock.autoAdvance = false
            try {
                tapSlice()
                repeat(16) {
                    ui.mainClock.advanceTimeByFrame()
                    assertEquals(initial, next.fetchSemanticsNode().boundsInRoot.top, 1f)
                    assertEquals("return frame stays inside safe canvas bounds", resting, outerMarginPixels())
                }
            } finally { ui.mainClock.autoAdvance = true }
            ui.onNodeWithText("期间净支出", useUnmergedTree = true).assertExists()
        }
    }

    @Test fun centeredGroupFullLongAmountLegendAndRefunds() {
        val book = LedgerDb.Book().apply { id=DAILY; name="日常账本" }
        val categories = listOf("餐饮","交通").map { label -> LedgerDb.Category().apply { id=label; name=label; bookId=DAILY } }
        val data = LedgerView(listOf(book), emptyList(), categories, emptyList(), emptyMap(), LedgerDb.Profile(), emptyList())
        val width = mutableIntStateOf(320)
        val scale = mutableFloatStateOf(1f)
        val totals = mutableStateOf(PeriodTotals(5000,0,0,mapOf("餐饮" to 5000L)))
        var chosen = ""
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { a -> a.setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f,scale.floatValue)) {
                    PaperTheme(false) { Box(Modifier.fillMaxSize()) { Box(Modifier.width(width.intValue.dp)) { Page { CategoryChart(data,totals.value, showCategory = { chosen=it }) } } } }
                }
            } }
            for (w in listOf(320,390,430)) for (font in listOf(1f,1.35f)) {
                for (long in listOf(false,true)) {
                    val sum = if (long) MAX_CENTS else 5000L
                    ui.runOnIdle {
                        width.intValue=w; scale.floatValue=font
                        totals.value=PeriodTotals(sum,0,0,if(long) mapOf("餐饮" to sum-100,"交通" to 100L) else mapOf("餐饮" to sum))
                    }
                    val ring=ui.onNodeWithContentDescription("分类净支出占比",useUnmergedTree=true).fetchSemanticsNode().boundsInWindow
                    val label=ui.onNodeWithText("期间净支出",useUnmergedTree=true).fetchSemanticsNode().boundsInWindow
                    val amount=ui.onAllNodesWithText(Money.display(sum),useUnmergedTree=true).onFirst()
                    val value=amount.fetchSemanticsNode().boundsInWindow
                    val text=mutableListOf<TextLayoutResult>()
                    amount.performSemanticsAction(SemanticsActions.GetTextLayoutResult){ it(text) }
                    val layout=text.single()
                    assertFalse("width=$w scale=$font amount=${Money.display(sum)} bounds=$value size=${layout.size} lines=${layout.lineCount} widthOverflow=${layout.didOverflowWidth} heightOverflow=${layout.didOverflowHeight}",layout.hasVisualOverflow)
                    val ink=horizontalInkMargins(scene,value,LightPaper.ink.toArgb())
                    assertTrue("actual amount ink should have space inside both edges: $ink",ink.first>0 && ink.second>0)
                    assertEquals(234f,ring.width,1f)
                    assertEquals(w/2f,ring.center.x,1f)
                    if (!long) assertTrue(value.top < ring.bottom)
                    if (long && font == 1.35f) assertTrue(value.top >= ring.bottom)
                    if (value.top < ring.bottom) {
                        assertTrue(value.top>=label.bottom && value.bottom<ring.bottom)
                        assertTrue(abs((label.top+value.bottom)/2-ring.center.y)<=1.5f)
                    }
                    val legend=ui.onNode(hasText("餐饮") and hasClickAction())
                    assertTrue(legend.fetchSemanticsNode().boundsInWindow.top >= ring.bottom)
                    if(w==320 && font==1.35f) writeStatsImage(scene,"category-320-135-"+if(long) "long" else "single")
                    legend.performClick()
                    ui.onNode(hasText("查看「餐饮」账单明细",substring=true) and hasClickAction()).performScrollTo().performClick()
                    assertEquals("餐饮",chosen)
                    legend.performClick()
                    println("width=$w scale=$font long=$long ring=${ring.width} center=${ring.center.x} below=${value.top>=ring.bottom} overflow=${text.single().hasVisualOverflow} inkMargins=$ink")
                }
            }
            for (dataset in listOf(mapOf("餐饮" to 0L),mapOf("餐饮" to 5000L,"交通" to -1000L))) {
                ui.runOnIdle { totals.value=PeriodTotals(dataset.values.sum(),1000,0,dataset) }
                ui.onNodeWithContentDescription("分类净支出占比").assertDoesNotExist()
                for(cents in dataset.values) ui.onNodeWithText(Money.display(cents)).assertExists()
            }
        }
    }
}
