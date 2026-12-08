package local.youyu.xiaozhang

import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class WechatReceiptTest {
    private val time = "2026-03-18 09:11:12"
    private val at = requireNotNull(WechatReceiptPage.time(time))
    private val now = at + 60 * 86400000L
    private val layout = listOf("微信转账","你已收款，资金已存入零钱","￥1,234.56")
    private val page = requireNotNull(WechatReceiptPage.parse(layout + listOf("收款时间",time,"交易单号：TEST-0010")))
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication

    @Test fun onlyCompletedUnambiguousAmountsAndLabelledEvidence() {
        assertEquals(123456L,page.cents)
        assertEquals(at,page.at)
        assertEquals(externalKey(StatementSource.WECHAT,"TEST-0010"),page.businessKey)
        for (word in listOf("对方已收款","待领取","已退还","HKD"))
            assertNull(WechatReceiptPage.parse(layout + word))
        for (value in listOf("¥1.234","¥0.00","¥1,23","¥-1.00"))
            assertNull(WechatReceiptPage.parse(layout.dropLast(1) + value))
        assertNull(WechatReceiptPage.parse(layout + listOf("收款金额","¥9.88")))
        assertNull(WechatReceiptPage.parse(listOf("微信转账","你已收款","帮助","零钱余额","¥1.23")))
        assertNull(WechatReceiptPage.parse(listOf("微信转账","¥1.23")))
        assertNull(WechatReceiptPage.parse(layout + listOf("转账时间",time))!!.at)
        assertNull(WechatReceiptPage.time("2026-02-30 09:11:12"))
        assertEquals(at,WechatReceiptPage.time("2026年3月18日 09:11:12"))
        assertFalse(WechatReceiptPage.parse(layout.dropLast(1)+"1.23")!!.explicitYuan)
        assertEquals(123L,WechatReceiptPage.parse(layout.dropLast(1)+listOf("￥","1.23"))!!.cents)
    }

    private fun disk(name: String, run: (Ledger)->Unit) {
        val job = FutureTask(Callable {
            val ledger = Ledger(Ledger.open(app,name)) { now }
            try { ledger.initialize(); run(ledger) } finally { ledger.db.close() }
        })
        Thread(job).start()
        try { job.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause!! }
    }

    private fun statement(key: String, amount: Long, stamp: Long) = StatementFile(StatementSource.WECHAT,
        fileHash(key.toByteArray()),"csv","fixture",listOf(FileEntry(2,key,Direction.INCOME,
            Instant.ofEpochMilli(stamp).atZone(ZoneId.systemDefault()).toLocalDateTime(),amount,"","","微信",0,"成功","收入")),emptyList())

    @Test fun historicalIncomeReopenImportAndLaterUserEdits() {
        val key = requireNotNull(page.businessKey)
        val file = statement(key,page.cents,at)
        disk("numbered") { s ->
            s.receiveWechatReceipt("first",page,now)
            s.receiveWechatReceipt("second",page,now+1)
            val bill = s.view().entries.single()
            assertEquals(Direction.INCOME,bill.type)
            assertEquals(at,bill.occurredAt)
            assertNull(bill.accountId)
            assertEquals(0,s.dao.impacts().size)
            val p = s.view().previewImport(file,DAILY,emptyMap())
            assertEquals(1,p.count(ImportDisposition.MATCH))
            s.confirmImport("page-then-file",file,emptyMap(),p)
            s.save(bill.ticketId,1,bill.draft().copy(memo="手工备注"))
        }
        disk("numbered") { s ->
            s.receiveWechatReceipt("third",page,now+2)
            val bill = s.view().entries.single()
            assertEquals(2,bill.version)
            assertEquals("手工备注",bill.memo)
            s.recycle(bill.ticketId,bill.version,false)
            s.dao.expireWechatReceipts(Long.MAX_VALUE)
            s.receiveWechatReceipt("after-removal",page,now+3)
            assertNotNull(s.view().entries.single().deletedAt)
        }
        disk("file-first") { s ->
            s.confirmImport("import",file,emptyMap(),s.view().previewImport(file,DAILY,emptyMap()))
            s.receiveWechatReceipt("later",page,now)
            assertEquals(s.view().entries.single().ticketId,s.dao.wechatReceipt(key).ticketId)
            val other = page.copy(businessKey=externalKey(StatementSource.WECHAT,"TEST-0020"))
            s.receiveWechatReceipt("different",other,now)
            assertEquals(2,s.view().entries.size)
        }
    }

    @Test fun weakEvidenceRequiresDateAndNeverBooksOnReopen() {
        disk("weak") { s ->
            val account = s.saveAccount(null,"虚构零钱","零钱","",null)
            val weak = page.copy(at=null,businessKey=null)
            s.receiveWechatReceipt("a",weak,now)
            s.receiveWechatReceipt("b",weak,now+1)
            assertTrue(s.view().entries.isEmpty())
            s.confirmWechatReceipt("a",at,DAILY,account,null,emptySet())
            s.confirmWechatReceipt("a",at,DAILY,account,null,emptySet())
            val bill = s.view().entries.single()
            assertEquals(page.cents,s.dao.impacts().single().delta)
            assertEquals(at,bill.occurredAt)
            assertThrows(IllegalArgumentException::class.java) { s.confirmWechatReceipt("b",at,DAILY,account,null,emptySet()) }
            s.confirmWechatReceipt("b",at,DAILY,null,bill.ticketId,emptySet())
            assertEquals(1,s.view().entries.size)
            val file = statement(requireNotNull(page.businessKey),page.cents,at+120000L)
            assertEquals(1,s.view().previewImport(file,DAILY,emptyMap()).count(ImportDisposition.REVIEW))
            s.receiveWechatReceipt("no currency",page.copy(explicitYuan=false),now)
            assertEquals("PENDING",s.dao.wechatReceipt(page.businessKey).state)
        }
    }
}
