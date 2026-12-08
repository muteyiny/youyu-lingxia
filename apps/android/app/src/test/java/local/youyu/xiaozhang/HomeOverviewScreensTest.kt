package local.youyu.xiaozhang

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.LedgerModel
import local.youyu.xiaozhang.ui.LightPaper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.time.LocalDate
import java.util.concurrent.CountDownLatch

@RunWith(RobolectricTestRunner::class)
@Config(application = FixedDateScreensApplication::class, sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeOverviewScreensTest : FileUiActions() {
    private fun seed(scene: ActivityScenario<MainActivity>, purchase: Long) {
        lateinit var model: LedgerModel
        scene.onActivity { model = ViewModelProvider(it)[LedgerModel::class.java] }
        ui.waitUntil(20000) { ui.waitForIdle(); model.data != null && !model.busy }
        val seeded = CountDownLatch(1)
        scene.onActivity {
            model.run({
                val app = model.getApplication<YouyuApplication>()
                val clock = app.clock
                val today = LocalDate.now(clock)
                val first = today.withDayOfMonth(1)
                var now = first.atStartOfDay(clock.zone).toInstant().toEpochMilli()
                val store = Ledger(model.store.db) { now }
                val empty = Room.inMemoryDatabaseBuilder(app, LedgerDb::class.java).build()
                try {
                    val fresh = Ledger(empty)
                    fresh.initialize()
                    LedgerBackup.restore(store, LedgerBackup.manifest(fresh))
                } finally { empty.close() }
                val baseline = store.view()
                assertEquals(0, baseline.entries.size)
                assertEquals(0, baseline.accounts.size)
                assertEquals(0, baseline.budgets.size)
                val opening = maxOf(1250000L, purchase - 680000L)
                val account = store.saveAccount(null, "青禾储蓄卡", "储蓄卡", "4312", opening)
                store.saveAccount(null, "随身钱包", "现金", "", 91560)
                store.saveAccount(null, "远山信用卡", "信用卡", "7803", 43200)
                fun category(name: String) = baseline.categories.single { it.bookId == DAILY && it.name == name }.id
                fun write(id: String, kind: Direction, type: String, cents: Long, hour: Int, original: String? = null) {
                    now = today.atTime(hour, 0).atZone(clock.zone).toInstant().toEpochMilli()
                    store.save(id, 0, Draft(DAILY, kind, category(type), account, cents, now, today,
                        merchant = type, original = original))
                }
                write("overview-income", Direction.INCOME, "工资", 680000, 8)
                write("overview-purchase", Direction.EXPENSE, "购物", purchase, 9)
                write("overview-refund", Direction.REFUND, "购物", 8000, 10, "overview-purchase")
                write("overview-fare", Direction.EXPENSE, "交通", 4260, 11)
                store.saveBudget(BudgetPeriod("overview-budget", DAILY, BudgetCycle.MONTH, first,
                    first.withDayOfMonth(first.lengthOfMonth()), 200000, emptyMap()), null)
            }) { seeded.countDown() }
        }
        ui.waitUntil(20000) { ui.waitForIdle(); assertNull(model.error); seeded.count == 0L }
    }

    private fun png(scene: ActivityScenario<MainActivity>, name: String, width: Int) {
        ui.waitForIdle()
        scene.onActivity { a ->
            val root = a.window.decorView
            assertEquals(width, root.width)
            val image = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            try {
                root.draw(Canvas(image))
                val dir = File("build/reports/p75-home-overview").apply { mkdirs() }
                File(dir, "$name.png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { image.recycle() }
        }
    }

    private fun awaitInk(scene: ActivityScenario<MainActivity>, text: String, color: Int) {
        val node = ui.onNodeWithText(text, useUnmergedTree = true)
        node.assertIsDisplayed()
        ui.waitUntil(15000) {
            ui.mainClock.advanceTimeByFrame()
            ui.waitForIdle()
            horizontalInkMargins(scene, node.fetchSemanticsNode().boundsInWindow, color).first >= 0
        }
    }

    private fun verifyAmount(label: String, amount: String, width: Int) {
        val node = ui.onNode(hasText(amount) and hasAnySibling(hasText(label)), useUnmergedTree = true)
        node.assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        val bounds = node.fetchSemanticsNode().boundsInWindow
        val fab = ui.onNodeWithContentDescription("新增一笔").fetchSemanticsNode().boundsInWindow
        assertEquals(amount, layout.layoutInput.text.text)
        assertFalse("$label $amount width=$width bounds=$bounds size=${layout.size} lines=${layout.lineCount} " +
            "widthOverflow=${layout.didOverflowWidth} heightOverflow=${layout.didOverflowHeight}", layout.hasVisualOverflow)
        assertEquals(amount.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
        assertTrue("partially scrolled out: $label $bounds", bounds.height >= layout.size.height - 1)
        for (line in 0 until layout.lineCount) {
            val ink = Rect(bounds.left + layout.getLineLeft(line), bounds.top + layout.getLineTop(line),
                bounds.left + layout.getLineRight(line), bounds.top + layout.getLineBottom(line))
            assertFalse("floating add button overlaps $label $amount: $ink / $fab", ink.overlaps(fab))
        }
    }

    private fun receipt(scene: ActivityScenario<MainActivity>, purchase: Long, tag: String, width: Int) {
        ui.onNodeWithText("收入", useUnmergedTree = true).performScrollTo()
        ui.onNode(hasScrollAction() and hasAnyDescendant(hasText("本月快照")))
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 844f) }
        ui.waitForIdle()
        val net = Money.display(purchase - 8000 + 4260)
        verifyAmount("本月净支出", net, width)
        verifyAmount("支出", Money.display(purchase + 4260), width)
        verifyAmount("退款", "− " + Money.display(8000), width)
        verifyAmount("收入", Money.display(680000), width)
        awaitInk(scene, net, LightPaper.ink.toArgb())
        png(scene, "$tag-receipt", width)
    }

    @Test fun fundedAndCreditCoversBudgetAndReceipt() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            seed(scene, 32000)
            ui.openHomePage("预算")
            waitFor("¥1,717.40")
            ui.openHomePage("分类")
            waitFor("购物，日常账本，¥240.00")
            ui.openHomePage("资金")
            awaitInk(scene, "¥19,501.00", LightPaper.ink.toArgb())
            verifyAmount("收入", Money.display(680000), 390)
            png(scene, "390-100-funds", 390)
            tab("信用账户")
            waitFor("总欠款")
            awaitInk(scene, "总欠款", LightPaper.coral.toArgb())
            waitFor("¥432.00")
            verifyAmount("收入", Money.display(680000), 390)
            png(scene, "390-100-credit", 390)
            receipt(scene, 32000, "390-100", 390)
        }
    }

    @Config(qualifiers = "zh-rCN-w320dp-h844dp-mdpi")
    @Test fun narrowLargeTextKeepsEveryReceiptAmount() {
        val initialScale = RuntimeEnvironment.getApplication().resources.configuration.fontScale
        RuntimeEnvironment.setFontScale(1.35f)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scene ->
                seed(scene, MAX_CENTS)
                ui.openHomePage("预算")
                waitFor(Money.display(200000 - (MAX_CENTS - 8000 + 4260)))
                ui.openHomePage("资金")
                receipt(scene, MAX_CENTS, "320-135", 320)
            }
        } finally { RuntimeEnvironment.setFontScale(initialScale) }
    }
}
