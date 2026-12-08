package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import local.youyu.xiaozhang.store.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ObservationCurrencyUiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private data class Case(val shop:String, val body:String, val display:String, val reason:String?, val delimiter:String="；")
    @Test fun listAndDetailsShowOnlyConfirmedYuan() {
        val cases=listOf(
            Case("虚构甲店","支付成功 ￥28；币种：人民币","¥28.00",null),
            Case("虚构乙店","支付成功；支付金额：28；币种：美元","金额待确认",AmountIssue.NON_CNY.title),
            Case("虚构丙店","支付成功 USD 28.00","金额待确认",AmountIssue.NON_CNY.title),
            Case("虚构丁店","支付成功 ￥28；币种：USD","金额待确认",AmountIssue.CURRENCY_CONFLICT.title))
        checkCases(cases, "p5-evidence-r02")
    }

    @Test fun currencyLabelsAndCommaListsKeepTheirMeaningOnScreen() {
        val foreign = AmountIssue.NON_CNY.title
        val conflict = AmountIssue.CURRENCY_CONFLICT.title
        val body = "支付成功；支付金额：28.00；"
        checkCases(listOf(
            Case("正例商店", body+"币种：人民币", "¥28.00", null, "，"),
            Case("英文商店", body+"Currency: USD", "金额待确认", foreign),
            Case("大写商店", body+"CURRENCY: USD", "金额待确认", foreign),
            Case("两种币种", body+"币种：人民币，美元", "金额待确认", conflict, "，"),
            Case("反序币种", body+"币种：美元，人民币", "金额待确认", conflict),
            Case("英文逗号", body+"Currency: CNY,USD", "金额待确认", conflict, ","),
            Case("同币别名", body+"currency: 人民币，CNY", "¥28.00", null, "，")
        ), "p5-repair-r03")
    }

    @Test fun standaloneCurrencyPrefixAndSuffixStayVisibleAsConflicts() {
        val head = "交易状态：支付成功 ￥28；"
        val reason = AmountIssue.CURRENCY_CONFLICT.title
        checkCases(listOf(
            Case("虚构后缀商店", head + "28\nUSD", "金额待确认", reason),
            Case("虚构前缀商店", head + "USD\n28", "金额待确认", reason),
            Case("虚构人民币商店", head + "28\nCNY", "¥28.00", null)
        ), "p5-bare-r06")
    }

    private fun checkCases(cases: List<Case>, folder: String) {
        val app=ui.activity.application as YouyuApplication
        val output=File("build/reports/"+folder).apply { mkdirs() }
        val base=System.currentTimeMillis()
        val fmt=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
        ui.waitUntil(20000) { ui.onAllNodesWithText("资金账户").fetchSemanticsNodes().isNotEmpty() }
        val seed=FutureTask(Callable {
            val source=PaymentSource.ALIPAY
            for((i,c) in cases.withIndex()) {
                val parsed=requireNotNull(PaymentParser.parse(source,"支付宝",c.body+c.delimiter+"商家："+c.shop+"；交易号：UI-CURRENCY-200"+i))
                val at=base+i*1000
                app.ledger.observeNotice(NoticeDelivery(source,"com.eg.android.AlipayGphone","slot-"+i,at,at,parsed))
            }
            val db=app.ledger.db.openHelper.writableDatabase
            db.query("PRAGMA wal_checkpoint(FULL)").use { check(it.moveToFirst() && it.getInt(0)==0) }
            app.getDatabasePath("personal-ledger.db").copyTo(File(output,"currency-ui.db"),true)
        })
        Thread(seed).start()
        seed.get()
        ui.onNode(hasText("我的") and isSelectable()).performClick()
        ui.onNodeWithText("支付观察").performScrollTo().performClick()
        val text=StringBuilder()
        for((i,c) in cases.withIndex()) {
            val line=fmt.format(Instant.ofEpochMilli(base+i*1000))+" · 支付成功"
            ui.waitUntil(20000) { ui.onAllNodesWithText(line).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(hasText(line) and hasText(c.display)).performScrollTo().assertIsDisplayed().performClick()
            ui.onNodeWithText("观察详情").assertExists()
            ui.onNodeWithText("商家 · "+c.shop).assertExists()
            ui.onNodeWithText(c.display).performScrollTo().assertIsDisplayed()
            c.reason?.let {
                ui.onNodeWithText(it,substring=true).performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("¥28.00").assertDoesNotExist()
            }
            text.appendLine(ui.onNodeWithText("商家 · "+c.shop).printToString())
            text.appendLine(ui.onNodeWithText(c.display).printToString())
            c.reason?.let { text.appendLine(ui.onNodeWithText(it,substring=true).printToString()) }
            ui.onNodeWithText("返回观察列表").performScrollTo().performClick()
        }
        File(output,"currency-ui.txt").writeText(text.toString())
    }
}
