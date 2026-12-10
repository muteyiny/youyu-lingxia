package local.youyu.xiaozhang

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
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
@Config(sdk=[35],qualifiers="zh-rCN-w430dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class P75MonthlySummaryTest : FileUiActions() {
    private fun readCell(scene:ActivityScenario<MainActivity>, label:String, value:Long):Float {
        val amount=ui.onNode(hasText(Money.display(value)) and hasAnySibling(hasText(label)),useUnmergedTree=true)
        val bounds=amount.fetchSemanticsNode().boundsInWindow
        val values=mutableListOf<TextLayoutResult>()
        amount.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(values) }
        val layout=values.single()
        assertFalse("monthly $label $value clipped, layout=${layout.size}",layout.hasVisualOverflow)
        assertEquals("fixture amounts fit one complete line",1,layout.lineCount)
        assertEquals(layout.layoutInput.text.length,layout.getLineEnd(0,visibleEnd=true))
        val ink=horizontalInkMargins(scene,bounds,(if(label=="本期收入") LightPaper.sageDeep else LightPaper.ink).toArgb())
        assertTrue("missing or clipped amount ink: $label $value margins=$ink",ink.first>=0 && ink.second>0)
        println("cell=$label value=${Money.display(value)} layout=${layout.size} inkMargins=$ink")
        // Select the period label next to the measured value, independent of the trend chart.
        return ui.onNode(hasText(label) and hasAnySibling(hasText(Money.display(value))),useUnmergedTree=true).fetchSemanticsNode().positionInRoot.y
    }

    @Config(qualifiers="zh-rCN-w320dp-h680dp-mdpi")
    @Test fun originalReviewAmountIsPaintedInTheActualMonthlyHeader() {
        val originalScale=RuntimeEnvironment.getApplication().resources.configuration.fontScale
        RuntimeEnvironment.setFontScale(1.35f)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scene ->
                lateinit var model:LedgerModel
                scene.onActivity { model=ViewModelProvider(it)[LedgerModel::class.java] }
                ui.waitUntil(20000){ui.waitForIdle();model.data!=null && !model.busy}
                val day=LocalDate.now().withDayOfMonth(1)
                val done=CountDownLatch(1)
                scene.onActivity { model.run({
                    val store=model.store
                    val categories=store.view().categories
                    for((label,cents) in listOf("餐饮" to MAX_CENTS-10000,"交通" to 10000L)) {
                        val id=categories.single{it.name==label && it.bookId==DAILY && it.direction=="EXPENSE"}.id
                        store.save("r08-"+label,0,Draft(DAILY,Direction.EXPENSE,id,null,cents,day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),day,"月度验收"+label))
                    }
                    assertEquals(MAX_CENTS,periodTotals(store.view().entries).net)
                }) {done.countDown()} }
                ui.waitUntil(20000){ui.waitForIdle();assertNull(model.error);done.count==0L}
                tab("统计");waitFor("本期净支出")
                val netY=readCell(scene,"本期净支出",MAX_CENTS)
                val incomeY=readCell(scene,"本期收入",0)
                assertTrue(incomeY>netY)
                writeStatsImage(scene,"monthly-320-135-fixed")
                println("real 320/1.35 rows=$netY,$incomeY actual=${Money.display(MAX_CENTS)}")
            }
        } finally { RuntimeEnvironment.setFontScale(originalScale) }
    }

    @Test fun ordinaryLongIncomeLongNetAndNegativeAcrossAllSixSizes() {
        val size=mutableIntStateOf(320)
        val scale=mutableFloatStateOf(1f)
        val amounts=mutableStateOf(5000L to 2000L)
        val book=LedgerDb.Book().apply{id=DAILY;name="日常账本"}
        val category=LedgerDb.Category().apply{id="测试";name="测试";bookId=DAILY}
        val data=LedgerView(listOf(book),emptyList(),listOf(category),emptyList(),emptyMap(),LedgerDb.Profile(),emptyList())
        val day=LocalDate.now().withDayOfMonth(1).toString()
        fun row(type:Direction,cents:Long)=LedgerDb.Revision().apply { direction=type.name;this.cents=cents;this.day=day;categoryId=category.id;bookId=DAILY }
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { a -> a.setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f,scale.floatValue), LocalReduceMotion provides true) {
                    PaperTheme(false) { Box(Modifier.fillMaxSize()) { Box(Modifier.width(size.intValue.dp)) {
                        val (net,income)=amounts.value
                        val rows=buildList {
                            if (net != 0L) add(row(if(net<0)Direction.REFUND else Direction.EXPENSE,kotlin.math.abs(net)))
                            if(income>0) add(row(Direction.INCOME,income))
                        }
                        LedgerStats(data,rows,false,book.name,{},{},{})
                    } } }
                }
            } }
            for(w in listOf(320,390,430)) for(font in listOf(1f,1.35f)) {
                for((net,income) in listOf(5000L to 2000L,MAX_CENTS to 0L,5000L to MAX_CENTS,-MAX_CENTS to 2000L,0L to 12345L)) {
                    ui.runOnIdle {size.intValue=w;scale.floatValue=font;amounts.value=net to income}
                    val netY=readCell(scene,"本期净支出",net)
                    val incomeY=readCell(scene,"本期收入",income)
                    if(net==5000L && income==2000L) assertEquals(netY,incomeY,1f)
                    println("width=$w scale=$font net=$net income=$income row=${if(netY==incomeY) "horizontal" else "stacked"}")
                }
            }
        }
    }
}
