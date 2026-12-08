package local.youyu.xiaozhang

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.LedgerModel
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** 从底栏和设置入口验证主要页面、手动更新及支付观察权限导航。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FusionV60UiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun waitFor(matcher: SemanticsMatcher) = ui.waitUntil(20_000) {
        ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun bookManagementShowsOnlyTheExpandedBooksRules() {
        android.provider.Settings.Global.putFloat(ui.activity.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val model = ui.runOnIdle { ViewModelProvider(ui.activity)[LedgerModel::class.java] }
        ui.waitUntil(20_000) { model.data != null && !model.busy }
        var seeded = false
        ui.runOnIdle {
            model.run({
                model.store.createBook("空账本")
                val snapshot = model.store.view()
                fun seed(book: String, name: String) {
                    val id = snapshot.categoryChoices(book, Direction.EXPENSE).single { it.name == name }.id
                    model.store.dao.saveMerchantRule(LedgerDb.MerchantRule().apply {
                        bookId = book; merchant = "同名商家"; categoryId = id
                    })
                }
                seed(DAILY, "餐饮")
                seed(TRAVEL, "交通")
            }) { seeded = true }
        }
        ui.waitUntil(20_000) { ui.waitForIdle(); seeded }
        ui.onNode(hasText("我的") and isSelectable()).performClick()
        ui.onNodeWithText("账本管理").performScrollTo().performClick()
        fun toggle(book: String) = ui.onNodeWithContentDescription("${book}的商户归类").performScrollTo().performClick()
        toggle("日常账本")
        ui.onNodeWithText("同名商家").assertIsDisplayed()
        ui.onNodeWithText("餐饮").assertIsDisplayed()
        ui.onNodeWithText("交通").assertDoesNotExist()
        toggle("旅行账本")
        ui.onNodeWithText("同名商家").assertIsDisplayed()
        ui.onNodeWithText("交通").assertIsDisplayed()
        ui.onNodeWithText("餐饮").assertDoesNotExist()
        toggle("空账本")
        ui.onNodeWithText("暂无规则。", substring = true).assertExists()
        ui.onNodeWithText("同名商家").assertDoesNotExist()
        toggle("空账本")
        ui.onNodeWithText("暂无规则。", substring = true).assertDoesNotExist()

        val selection = ui.activity.getSharedPreferences("ledger-view", android.content.Context.MODE_PRIVATE)
        assertEquals(DAILY, selection.getString("book", DAILY))
        ui.onNode(hasText("旅行账本") and hasClickAction()).performScrollTo().performClick()
        ui.waitUntil(20_000) { selection.getString("book", DAILY) == TRAVEL }
        ui.onNode(hasText("统计") and isSelectable()).performClick()
        ui.onNode(hasText("旅行账本") and hasClickAction()).performSemanticsAction(SemanticsActions.OnLongClick)
        ui.onNodeWithText("切换账本").assertExists()
        ui.onNodeWithContentDescription("旅行账本的商户归类").assertDoesNotExist()
        ui.onNode(hasText("日常账本") and hasClickAction()).performScrollTo().performClick()
        ui.waitUntil(20_000) { selection.getString("book", DAILY) == DAILY }
        val snapshot = requireNotNull(model.data)
        assertEquals("餐饮", snapshot.category(requireNotNull(snapshot.merchantCategory(DAILY, "同名商家"))).name)
        assertEquals("交通", snapshot.category(requireNotNull(snapshot.merchantCategory(TRAVEL, "同名商家"))).name)
    }

    @Test fun fiveTabsSettingsSystemModuleAndEcoRecognitionFlow() {
        // 1. 首页流光布局加载完成
        waitFor(hasText("已知净资产"))
        ui.onNodeWithText("已知资金", useUnmergedTree = true).assertIsDisplayed()
        ui.onNodeWithText("信用欠款", useUnmergedTree = true).assertIsDisplayed()

        // 2. 账单 / 统计 / 计划 切换正常
        ui.onNode(hasText("账单") and isSelectable()).performClick()
        waitFor(hasText("全部"))

        ui.onNode(hasText("统计") and isSelectable()).performClick()
        waitFor(hasContentDescription("上一周期"))
        ui.onNode(hasText("统计") and isSelectable()).assertIsSelected()

        ui.onNode(hasText("计划") and isSelectable()).performClick()
        waitFor(hasText("管理每日计划"))

        // 3. 我的 -> 独立设置页【系统】模块（减弱动画 / 手动检查更新）
        ui.onNode(hasText("我的") and isSelectable()).performClick()
        waitFor(hasText("自动记账与支付观察"))
        // 确认旧顶层独立「待核实」入口已移除并收口进自动记账与支付观察
        ui.onNodeWithText("待核实").assertDoesNotExist()
        ui.onNodeWithText("GitHub 开源仓库").assertDoesNotExist()

        ui.onNodeWithText("设置").performScrollTo().performClick()
        waitFor(hasText("减弱动画"))
        ui.onNodeWithText("GitHub 开源仓库").performScrollTo().performClick()
        ui.onNodeWithText("有余灵匣 · GitHub 开源主页").assertIsDisplayed()
        ui.onNodeWithText("关闭").performClick()
        ui.onNodeWithText("GitHub 开源仓库").assertExists()
        ui.onNodeWithText("自动更新").assertDoesNotExist()
        ui.onNodeWithText("检查更新").performScrollTo().assertIsDisplayed()

        // 从「我的」进入自动记账与支付观察。
        ui.onNodeWithContentDescription("返回").performClick()
        waitFor(hasText("自动记账与支付观察"))
        ui.onNodeWithText("自动记账与支付观察").performScrollTo().performClick()
        waitFor(hasText("启用支付识别"))
        ui.onNodeWithText("待核对").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("监听来源").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("商户归类").assertDoesNotExist()
        ui.onNodeWithText("权限").performScrollTo().performClick()

        // 4. 权限子页显示四类可展开的能力
        waitFor(hasText("通知识别"))
        for (label in listOf("页面采集", "银行动账短信", "悬浮确认卡")) ui.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("微信页面读取备用手段", substring = true).assertDoesNotExist()
    }
}
