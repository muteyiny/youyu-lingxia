package local.youyu.xiaozhang

import android.database.sqlite.SQLiteException
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class NoticeReviewDiskTest {
    private val app get()=RuntimeEnvironment.getApplication() as YouyuApplication
    private val file=StatementReader.read(File("../../../tests/fixtures/p5/双单核对.csv").readBytes())
    private val out=File("build/reports/p5-reconciliation").apply { mkdirs() }
    private val now=System.currentTimeMillis()
    private fun <T> disk(name: String, work: (Ledger)->T): T {
        val worker=Executors.newSingleThreadExecutor()
        return try { worker.submit(Callable {
            val store=Ledger(Ledger.open(app,name))
            try { work(store) } finally { store.db.close() }
        }).get() } finally { worker.shutdown() }
    }
    private fun input(n: Int, text: String, dt: Int=0): NoticeDelivery {
        val body=text+"；商家：云禾书店；交易号：BOOK-"+n
        return NoticeDelivery(PaymentSource.WECHAT,"com.tencent.mm","slot-"+n,now+dt,now,
            requireNotNull(PaymentParser.parse(PaymentSource.WECHAT,"微信支付",body)))
    }
    private val payment=input(7101,"支付成功 ¥12.30；付款方式：蓝杉银行 尾号 1234")
    @Test fun fundingConfirmationReusesNicknamedCardWithExplicitInstitution() {
        disk("institution-match") { store ->
            store.initialize()
            val original = store.saveAccount(null,"工资卡","储蓄卡","1234",10000,"蓝杉银行","")
            val owner = store.observeNotice(payment)
            store.confirmFunding(store.dao.receiptOwner(owner),null,"储蓄卡")
            assertEquals(1,store.dao.accounts().size)
            assertEquals(original,store.dao.review(owner,"PAYMENT").accountId)
        }
    }

    @Test fun fundingConfirmationDoesNotReuseAnotherInstitutionByNickname() {
        disk("institution-mismatch") { store ->
            store.initialize()
            val other = store.saveAccount(null,"蓝杉银行","储蓄卡","1234",10000,"山茶银行","")
            val owner = store.observeNotice(payment)
            val chosen = store.confirmFunding(store.dao.receiptOwner(owner),null,"储蓄卡")
            assertEquals(2,store.dao.accounts().size)
            assertNotEquals(other,chosen)
            assertEquals(chosen,store.dao.review(owner,"PAYMENT").accountId)
        }
    }
    private fun import(store: Ledger, id: String) {
        val preview=store.view().previewImport(file,DAILY,emptyMap())
        store.confirmImport(id,file,emptyMap(),preview)
    }
    @Test fun earlierPaymentAndLaterRefundRemainSeparateOnLateFile() {
        val refund=input(7101,"退款到账；退款金额：3.00 CNY；退款到账账户：余额",1000)
        for(reverse in listOf(false,true)) {
            val name="phase-"+reverse+".db"
            val events=if(reverse) listOf(refund,payment) else listOf(payment,refund)
            val id=disk(name) { it.initialize();it.observeNotice(events.first()) }
            disk(name) { assertEquals(id,it.observeNotice(events.last())) }
            disk(name) { import(it,"phases") }
            disk(name) { store ->
                val row=store.recentObservations(10).single()
                assertEquals(300L,row.cents)
                assertEquals("余额",row.fundingHint)
                assertNull(store.dao.review(id,"REFUND")?.ticketId)
                val previous=store.dao.review(id,"PAYMENT")
                assertEquals(1230L,previous.historicalCents)
                assertEquals(file.entries[0].proposedId,previous.ticketId)
                assertEquals(2,store.view().entries.size)
            }
            app.getDatabasePath(name).copyTo(File(out,name),true)
        }
    }
    @Test fun interruptedConfirmationAndImportRollbackThenConcurrentReuse() {
        val name="rollback.db"
        val second=input(7102,"支付成功 ¥12.30；付款方式：蓝杉银行 尾号 1234")
        val owners=disk(name) { store ->
            store.initialize()
            listOf(store.observeNotice(payment),store.observeNotice(second))
        }
        disk(name) { store ->
            val raw=store.db.openHelper.writableDatabase
            raw.execSQL("CREATE TRIGGER fail_card BEFORE INSERT ON notice_reviews BEGIN SELECT RAISE(ABORT,'test'); END")
            assertThrows(SQLiteException::class.java) {
                store.confirmFunding(store.dao.receiptOwner(owners[0]),null,"储蓄卡")
            }
            raw.execSQL("DROP TRIGGER fail_card")
        }
        disk(name) { assertTrue(it.dao.accounts().isEmpty()); assertTrue(it.dao.reviews().isEmpty()) }
        val workers=Executors.newFixedThreadPool(2)
        val card=try {
            val calls=owners.map { id -> Callable { disk(name) { it.confirmFunding(it.dao.receiptOwner(id),null,"储蓄卡") } } }
            workers.invokeAll(calls).map { it.get() }.distinct().single()
        } finally {workers.shutdown()}
        disk(name) { store ->
            assertEquals(1,store.dao.accounts().size)
            assertTrue(store.dao.reviews().all { it.accountId==card && it.ticketId==null })
            val raw=store.db.openHelper.writableDatabase
            raw.execSQL("CREATE TRIGGER fail_match BEFORE UPDATE ON notice_reviews WHEN NEW.ticketId IS NOT NULL BEGIN SELECT RAISE(ABORT,'test'); END")
            assertThrows(SQLiteException::class.java) { import(store,"batch") }
            raw.execSQL("DROP TRIGGER fail_match")
        }
        disk(name) { store ->
            val before=store.view()
            assertTrue(before.entries.isEmpty() && before.links.isEmpty() && before.batches.isEmpty())
            assertTrue(before.reviews.all { it.ticketId==null })
            assertEquals(2,before.notices.size)
            import(store,"batch");import(store,"batch")
            LedgerBackup.restore(store,LedgerBackup.manifest(store))
        }
        disk(name) { store ->
            assertEquals(2,store.view().entries.size)
            assertEquals(1,store.dao.accounts().size)
            assertEquals(2,store.dao.importItems().size)
            owners.forEachIndexed { i,id ->
                val review=store.dao.review(id,"PAYMENT")
                assertEquals(file.entries[i].proposedId,review.ticketId);assertEquals(card,review.accountId)
            }
        }
        app.getDatabasePath(name).copyTo(File(out,name),true)
    }
    @Test fun confirmedAnonymousNoticeAcquiresNumberWithoutReplacingTheManualBill() {
        val name="manual-promotion.db"
        val owner=disk(name) { store ->
            store.initialize()
            val category=store.dao.categories().first { it.bookId==DAILY && it.name=="购物" }
            store.save("manual-7101",0,Draft(DAILY,Direction.EXPENSE,category.id,null,1230,now,merchant="云禾书店",memo="手工原账"))
            val missing=requireNotNull(PaymentParser.parse(PaymentSource.WECHAT,"微信支付","支付成功 ¥12.30；商家：云禾书店"))
            val id=store.observeNotice(payment.copy(payment=missing))
            store.confirmNoticeMatch(store.dao.receiptOwner(id),"manual-7101",1)
            assertTrue(store.dao.links().isEmpty())
            id
        }
        disk(name) { store ->
            assertEquals(owner,store.observeNotice(payment))
            assertEquals("manual-7101",store.dao.byEvidence(file.entries[0].key).ticketId)
            import(store,"file")
        }
        disk(name) { store ->
            assertEquals(2,store.view().entries.size)
            assertEquals("手工原账",store.dao.latest("manual-7101").memo)
            assertEquals(1,store.dao.latest("manual-7101").version)
            assertEquals("manual-7101",store.dao.review(owner,"PAYMENT").ticketId)
            val copy=LedgerBackup.manifest(store)
            LedgerBackup.restore(store,copy)
            assertEquals("manual-7101",store.dao.review(owner,"PAYMENT").ticketId)
        }
    }
    @Test fun migratePopulatedVersion18Ledger() {
        val name="old-ledger.db"
        val dest=app.getDatabasePath(name)
        dest.parentFile!!.mkdirs()
        File("../../../tests/fixtures/qa-unit/android-p5-observations/review-r08/ledger/observed.db").copyTo(dest)
        disk(name) { store ->
            assertEquals(EXPECTED_LEDGER_VERSION,store.db.openHelper.readableDatabase.version)
            val view=store.view()
            assertEquals(3,view.entries.count { it.deletedAt==null })
            assertEquals(92540L,view.balances.values.single())
            assertEquals(7460L,periodTotals(view.entries).net)
            assertEquals("更正后的虚构备注",store.dao.latest("manual-703").memo)
        }
        dest.copyTo(File(out,name),true)
    }
}
