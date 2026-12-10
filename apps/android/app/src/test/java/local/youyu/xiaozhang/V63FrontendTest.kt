package local.youyu.xiaozhang

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.lifecycle.ViewModelProvider
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import local.youyu.xiaozhang.platform.PaymentOverlayPopup
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w430dp-h1100dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class V63FrontendTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private fun awaitText(text: String) = ui.waitUntil(20000) {
        ui.waitForIdle()
        ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun monthBrowsingKeepsAgendaUntilDateSelection() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            awaitText("已知净资产")
            ui.onNode(hasText("计划") and isSelectable()).performClick()
            val today = LocalDate.now(app.clock)
            fun title(date: LocalDate) = "${date.year}年 ${date.monthValue}月"
            fun arrow(label: String) = ui.onNodeWithContentDescription(label)
            val next = arrow("下个月")
            val prev = arrow("上个月")
            awaitText(title(today))
            ui.onNodeWithText("标注此日").performClick()
            ui.onNodeWithText("保存日子标注").assertIsNotEnabled()
            ui.onNode(hasSetTextAction()).performTextInput("还书日")
            ui.onNodeWithText("保存日子标注").assertIsEnabled().performClick()
            ui.waitUntil(20_000) { ui.onAllNodesWithText("保存日子标注").fetchSemanticsNodes().isEmpty() }
            val initial = ui.onNodeWithText("今日任务栏").fetchSemanticsNode().boundsInRoot.top
            next.performClick()
            awaitText(title(today.plusMonths(1)))
            assertEquals(initial, ui.onNodeWithText("今日任务栏").fetchSemanticsNode().boundsInRoot.top, 1f)
            prev.performClick()
            awaitText(title(today))
            val dateCell = ui.onNodeWithContentDescription(today.withDayOfMonth(15).toString()).fetchSemanticsNode().boundsInRoot
            ui.onRoot().performTouchInput { swipe(dateCell.center, dateCell.center.copy(y=dateCell.center.y-116f),240) }
            awaitText(title(today.minusMonths(1)))
            ui.onNodeWithText("今日任务栏").assertExists()
            val picked = today.minusMonths(1).withDayOfMonth(16)
            ui.onNodeWithContentDescription(picked.toString()).performClick()
            try { awaitText("$picked 任务") } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                throw AssertionError(ui.onRoot().printToString(16), failure)
            }
            ui.mainClock.autoAdvance = false
            try {
                next.performClick()
                repeat(3) { ui.mainClock.advanceTimeByFrame() }
                prev.performClick()
                repeat(20) { ui.mainClock.advanceTimeByFrame() }
                ui.onNodeWithText(title(picked)).assertExists()
                ui.onNodeWithText("$picked 任务").assertExists()
            } finally { ui.mainClock.autoAdvance = true }
            ui.onNodeWithText(title(picked)).performClick()
            awaitText("今日任务栏")
            writeStatsImage(scene,"plan-calendar")
        }
    }

    @Test fun reversingCardTurnClearsLiftBeforeExpansion() {
        val view = runBlocking(Dispatchers.IO) {
            app.ledger.initialize()
            val id = app.ledger.saveAccount(null, "反向手势", "现金", "", 10000)
            app.ledger.view().let { it.copy(accounts = it.accounts.filter { a -> a.id == id }) }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { a -> a.setContent { PaperTheme(false) {
                var expanded by remember { mutableStateOf(false) }
                HomeWalletDeck(view, false, {}, expanded, { expanded = it }, {}, {}, {})
            } } }
            val cover = ui.onNodeWithText("已知净资产", useUnmergedTree = true)
            val rest = cover.fetchSemanticsNode().boundsInRoot.top
            val pos = androidx.compose.ui.geometry.Offset(170f, 100f)
            ui.mainClock.autoAdvance = false
            try {
                ui.onRoot().performTouchInput { down(pos); moveTo(pos.copy(y=32f), 64); up() }
                repeat(3) { ui.mainClock.advanceTimeByFrame() }
                assertTrue("old cover is lifting", cover.fetchSemanticsNode().boundsInRoot.top < rest - 4f)
                ui.onRoot().performTouchInput { down(pos); moveTo(pos.copy(y=152f), 48) }
                ui.mainClock.advanceTimeByFrame()
                assertEquals("reverse drag restores resting cover", rest, cover.fetchSemanticsNode().boundsInRoot.top, 1f)
                ui.onRoot().performTouchInput { up() }
                repeat(32) { ui.mainClock.advanceTimeByFrame() }
                ui.onNodeWithText("反向手势", useUnmergedTree = true).assertIsDisplayed()
                assertEquals(rest, cover.fetchSemanticsNode().boundsInRoot.top, 1f)
            } finally { ui.mainClock.autoAdvance = true }
        }
    }

    @Test fun sameNamedCategoriesAndBatchSelectionFollowVisibleBills() {
        val day = LocalDate.of(2026, 12, 7)
        val view = runBlocking(Dispatchers.IO) {
            val store = app.ledger
            store.initialize()
            val categories = store.view()
            for ((id, date) in listOf("本月餐费" to day, "上月餐费" to day.minusMonths(1))) {
                val food = categories.categoryChoices(TRAVEL, Direction.EXPENSE).single { it.name == "餐饮" }
                store.save(id, 0, Draft(TRAVEL, Direction.EXPENSE, food.id, null, 100, date.toEpochDay(), date, id))
            }
            store.view()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { it.setContent { PaperTheme(false) {
                var all by remember { mutableStateOf(false) }
                CompositionLocalProvider(LocalToasts provides remember { PaperToastState() }) {
                    BillList(view, view.entries.filter { all || it.bookId == TRAVEL }, all, view.book(TRAVEL),
                        { all = it }, {}, {}, null, {}, today = day)
                }
            } } }
            ui.onNodeWithContentDescription("高级筛选").performClick()
            ui.onNodeWithText("餐饮").performClick()
            ui.onNodeWithText("应用筛选").performClick()
            ui.onNodeWithText("本月餐费").assertExists()
            ui.onNodeWithContentDescription("高级筛选").performClick()
            ui.onNodeWithText("全部账本").performClick()
            ui.onNodeWithText("餐饮 · 日常账本 · 支出").assertExists()
            ui.onNodeWithText("餐饮 · 旅行账本 · 支出").performClick()
            ui.onNodeWithText("应用筛选").performClick()
            ui.onNodeWithContentDescription("批量管理与更多").performClick()
            ui.onNodeWithText("批量管理账单").performClick()
            ui.onNodeWithText("全选").performClick()
            ui.onNodeWithText("已选 1 笔").assertExists()
            ui.onNodeWithContentDescription("上个月").performClick()
            ui.onNodeWithText("上月餐费").assertExists()
            ui.onNodeWithText("已选 0 笔").assertExists()
            ui.onNodeWithText("全选").performClick()
            ui.onNodeWithText("已选 1 笔").assertExists()
        }
    }

    @Test fun sameNamedAccountsCanBeDistinguishedAndMissingAccountDoesNotHideBills() {
        val day = LocalDate.of(2026, 12, 7)
        val view = runBlocking(Dispatchers.IO) {
            val store = app.ledger
            store.initialize()
            val food = store.view().categoryChoices(DAILY, Direction.EXPENSE).single { it.name == "餐饮" }
            for (index in 1..2) {
                val accountId = store.saveAccount(null, "筛选同名卡", "现金", "", 10000)
                val merchant = "账户测试商家 $index"
                store.save(merchant, 0, Draft(DAILY, Direction.EXPENSE, food.id, accountId, 100,
                    day.toEpochDay(), day, merchant))
            }
            store.view()
        }
        val target = view.entries.single { it.merchant == "账户测试商家 2" }
        val caption = view.accountCaption(requireNotNull(view.account(target.accountId)))
        val current = mutableStateOf(view)
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { it.setContent { PaperTheme(false) {
                val data = current.value
                CompositionLocalProvider(LocalToasts provides remember { PaperToastState() }) {
                    BillList(data, data.entries, false, data.book(DAILY), {}, {}, {}, null, {}, today = day)
                }
            } } }
            ui.onNodeWithContentDescription("高级筛选").performClick()
            ui.onNodeWithText(caption).performScrollTo().performClick()
            ui.onNodeWithText("应用筛选").performScrollTo().performClick()
            ui.onNodeWithText("账户：$caption ×").assertExists()
            ui.onNodeWithText("账户测试商家 2").assertExists()
            ui.onNodeWithText("账户测试商家 1").assertDoesNotExist()
            ui.runOnIdle {
                current.value = view.copy(accounts = view.accounts.filterNot { it.id == target.accountId },
                    entries = view.entries.filterNot { it.accountId == target.accountId })
            }
            ui.onNodeWithText("账户测试商家 1").assertExists()
            ui.onNodeWithText("账户：$caption ×").assertDoesNotExist()
        }
    }

    @Test fun confirmingFilteredDeletionKeepsBillsThatArrivedAfterOpeningDialog() {
        val day = LocalDate.of(2026, 12, 7)
        val bookId = java.util.UUID.randomUUID().toString()
        fun writeBill(store: Ledger, id: String) = runBlocking(Dispatchers.IO) {
            val food = store.view().categoryChoices(bookId, Direction.EXPENSE).single { it.name == "餐饮" }
            store.save(id, 0, Draft(bookId, Direction.EXPENSE, food.id, null, 100, day.toEpochDay(), day, id))
            store.view()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            awaitText("已知净资产")
            lateinit var model: LedgerModel
            scene.onActivity { model = ViewModelProvider(it)[LedgerModel::class.java] }
            ui.waitUntil(20000) { !model.busy && model.data != null }
            runBlocking(Dispatchers.IO) { model.store.createBook("确认范围", bookId) }
            val current = mutableStateOf(writeBill(model.store, "确认前"))
            scene.onActivity { a ->
                a.setContent { PaperTheme(false) {
                    CompositionLocalProvider(LocalToasts provides remember { PaperToastState() }) {
                        val view = current.value
                        BillList(view, view.entries.filter { it.bookId == bookId }, false, view.book(bookId), {}, {}, {}, null, {}, model, day)
                    }
                } }
            }
            ui.onNodeWithContentDescription("批量管理与更多").performClick()
            ui.onNodeWithText("删除当前筛选记录").performClick()
            awaitText("将把选定的 1 条记录移入「最近删除」，30 天内可随时恢复。")
            val refreshed = writeBill(model.store, "确认后")
            ui.runOnIdle { current.value = refreshed }
            ui.onNodeWithText("选定的 1 条记录", substring = true).assertExists()
            ui.onNodeWithText("确认移入回收站").performClick()
            ui.waitUntil(20000) {
                ui.waitForIdle()
                ui.onAllNodesWithText("确认移入回收站").fetchSemanticsNodes().isEmpty()
            }
            runBlocking(Dispatchers.IO) {
                assertNotNull(model.store.dao.latest("确认前").deletedAt)
                assertNull(model.store.dao.latest("确认后").deletedAt)
            }
        }
    }

    @Test fun dismissedColdOverlayActionStaysDismissedOnRecreation() {
        val intent = Intent(app, MainActivity::class.java).setAction(PaymentOverlayPopup.ACTION_OPEN_OBSERVATIONS)
        ActivityScenario.launch<MainActivity>(intent).use { scene ->
            awaitText("待核对（0）")
            scene.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            awaitText("启用支付识别")
            scene.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            ui.waitForIdle()
            scene.recreate()
            awaitText("已知净资产")
            ui.onNodeWithText("待核对（0）").assertDoesNotExist()
        }
    }

    @Test fun smsOnlyPermissionSummaryAndCombinedStatusAreConsistent() {
        fun summary(granted: Boolean) = computePermissionSummary(
            true, emptySet(), false, false, false, false, false, smsOn = true, smsAccess = granted,
        )
        assertEquals("待授权 (0/1)" to false, summary(false))
        assertEquals("已就绪 (1/1)" to true, summary(true))
        val notif = computeNotifChannel(true, setOf(PaymentSource.ALIPAY), true, true)
        val wx = computeWechatPageChannel(true, emptySet(), false, false, false)
        val sms = computeSmsChannel(true, true, true)
        assertEquals("支付通知与短信运行", computeHeroSummary(true, notif, wx, sms).short)
    }

    @Test fun smsObservationShowsCardTailAndDeniedPermissionCanOpenSettings() {
        val view = runBlocking(Dispatchers.IO) {
            val store = app.ledger
            store.initialize()
            store.observeNotice(requireNotNull(SmsReceiptParser.parseToDelivery(
                "95555", "您尾号1234的储蓄卡消费88.50元。", System.currentTimeMillis(),
            )))
            store.view()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { a ->
                val model = ViewModelProvider(a)[LedgerModel::class.java]
                a.setContent { PaperTheme(true) { RecognitionEcoHub(model, view, initialOpenQueue = true) } }
            }
            awaitText("银行卡尾号 1234")
            ui.onNodeWithText("银行卡尾号 1234").performScrollTo().performClick()
            awaitText("来源 · 银行动账短信")
            ui.onNodeWithText("业务交易号 · 尾号 1234").assertDoesNotExist()
            scene.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            ui.onNodeWithText("权限").performScrollTo().performClick()
            ui.onNode(hasText("银行动账短信") and hasClickAction()).performScrollTo().performClick()
            ui.onNodeWithText("打开系统权限设置").performScrollTo().performClick()
            scene.onActivity {
                val intent = shadowOf(it).nextStartedActivityForResult.intent
                assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
                assertEquals("package:" + it.packageName, intent.dataString)
            }
        }
    }

    @Test fun observationReadErrorCanRetryWithoutShowingZero() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            awaitText("已知净资产")
            val store = app.ledger
            val view = runBlocking(Dispatchers.IO) { store.initialize(); store.view() }
            fun rename(from: String, to: String) = runBlocking(Dispatchers.IO) {
                store.db.openHelper.writableDatabase.execSQL("ALTER TABLE $from RENAME TO $to")
            }
            rename("wechat_receipts", "unavailable_receipts")
            try {
                scene.onActivity { a ->
                    val model = ViewModelProvider(a)[LedgerModel::class.java]
                    a.setContent { PaperTheme(false) { RecognitionEcoHub(model, view) } }
                }
                awaitText("观察汇总读取失败，重试")
                ui.onNodeWithText("0 笔").assertDoesNotExist()
            } finally {
                rename("unavailable_receipts", "wechat_receipts")
            }
            ui.onNodeWithText("观察汇总读取失败，重试").performScrollTo().performClick()
            awaitText("0 笔")
        }
    }
}
