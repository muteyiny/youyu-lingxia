package local.youyu.xiaozhang

import android.content.Context
import android.database.sqlite.SQLiteException
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import java.time.*
import java.util.concurrent.FutureTask

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InstallmentDiskTest {
    private val ctx:Context get()=RuntimeEnvironment.getApplication()
    private val month=YearMonth.of(2026,11)
    private lateinit var store:Ledger
    private lateinit var card:String
    private lateinit var wallet:String
    private fun open() {store=Ledger(Ledger.open(ctx,"terms.db")){1000L};store.initialize()}
    private fun reopen(){store.db.close();open()}
    private fun database(old:Boolean=false,work:()->Unit) {
        val task=FutureTask {
            if(old) {val path=ctx.getDatabasePath("terms.db");path.parentFile!!.mkdirs()
                File("../../../tests/fixtures/p4-installments/batch2.db").copyTo(path)}
            open()
            try {work()}finally {store.db.close()}
        };Thread(task).start()
        try {task.get()}catch(e:java.util.concurrent.ExecutionException){throw e.cause!!}
    }
    private fun seed() {
        card=store.saveAccount(null,"测试信用","信用卡","",0)
        wallet=store.saveAccount(null,"测试现金","现金","",400000)
        store.saveBilling(defaultBilling(card).apply {statementNumber=1;dueNumber=20;monthOffset=0})
    }
    private fun category()=store.dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}.id
    private fun buy(id:String="purchase",amount:Long=120000,count:Int=12,fees:Long=0) {
        val draft=Draft(DAILY,Direction.EXPENSE,category(),card,amount,2000,month.atDay(1),"分期商品")
        store.save(id,0,draft)
        store.save(id,1,draft,schedule=scheduleTerms(amount,count,fees,month,store.view().billing(card)))
    }
    private fun pay(id:String,n:Long,fee:Long=0) {
        val rows=store.view().dues().filter {it.purchase.accountId==card}
        store.save(id,0,Draft(DAILY,Direction.REPAYMENT,if(fee>0) category() else null,wallet,n,3000,month.atDay(2),otherAccount=card,fee=fee),
            shares=distribute(rows,n,fee))
    }
    private fun total()=store.view().dues().sumOf {it.principalLeft}
    private fun effects()=store.dao.impacts().associate {(it.ticketId to it.accountId) to (it.delta to it.occurredAt)}
    private fun snapshot()=LedgerBackup.manifest(store).apply {remove("createdAt")}.toString()

    @Test fun paymentRefundEditsActualAccountRollbackAndUndo()=database {
        seed();buy();assertEquals(120000L,total())
        assertEquals(120000L,store.view().balances[card]);assertEquals(120000L,periodTotals(store.view().entries).net)
        pay("paid",20000)
        val refund=Draft(DAILY,Direction.REFUND,category(),card,30000,4000,month.atDay(3),original="purchase")
        store.save("refund",0,refund,shares=emptyList());assertEquals(100000L,total())
        val rows=distribute(store.view().dues(),30000,0)
        store.save("refund",1,refund,shares=rows);reopen()
        assertEquals(70000L,total());assertEquals(70000L,store.view().balances[card])
        assertEquals(1,store.dao.links().size);assertEquals(30000L,periodTotals(store.view().entries).refunded)
        assertThrows(IllegalArgumentException::class.java){store.save("refund",1,refund,shares=rows)}
        store.save("refund",2,refund.copy(account=wallet,cents=25000),shares=emptyList())
        assertEquals(100000L,total());assertEquals(405000L,store.view().balances[wallet])
        store.undo("refund",3);assertEquals(70000L,total())
        store.recycle("refund",4,false);assertEquals(100000L,total())
        store.recycle("refund",5,true);assertEquals(70000L,total())
        val before=snapshot()
        val beforeEffects=effects()
        val beforeBalances=store.view().balances.toMap()
        val correction=store.dao.latest("paid").draft().copy(cents=30000)
        val correctedShares=distribute(store.view().dues(excluding="paid"),30000,0)
        store.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER stop_split BEFORE INSERT ON term_allocations WHEN NEW.number=2 BEGIN SELECT RAISE(ABORT,'fictional second allocation'); END")
        assertThrows(SQLiteException::class.java){store.save("paid",1,correction,shares=correctedShares)}
        reopen();assertEquals(before,snapshot())
        assertEquals(beforeEffects,effects());assertEquals(beforeBalances,store.view().balances)
    }
    @Test fun partialFeeOnlyReconcileAndChangeDueDate()=database {
        seed();buy(amount=20000,count=2,fees=100)
        val combined=distributePayment(store.view().dues(),12000)
        assertEquals(listOf(10000L,1950L),combined.map {it.principal});assertEquals(listOf(50L,0L),combined.map {it.fee})
        pay("partial",12000)
        assertEquals(listOf(10000L,2000L),store.view().dues().map {it.paid})
        assertEquals(8000L,store.view().dues().last().principalLeft)
        pay("fee",0,50);assertEquals(20050L,periodTotals(store.view().entries).net)
        val old=store.view().dues().first().term.dueDate
        store.saveBilling(defaultBilling(card).apply {statementNumber=1;dueNumber=24;monthOffset=0})
        assertEquals(old,store.view().dues().first().term.dueDate)
        assertEquals("2026-12-24",store.view().dues().last().term.dueDate)
        store.save("partial",1,store.dao.latest("partial").draft(),shares=listOf(share(TermId("purchase",1),2000,0),share(TermId("purchase",2),10000,0)))
        assertEquals(listOf(2000L,10000L),store.view().dues().map {it.paid})
        store.undo("partial",2);assertEquals(8000L,store.view().dues().last().principalLeft)
    }
    @Test fun migratePreviousFileRestoreAllFormatsAndUndo()=database(true) {
        assertEquals(EXPECTED_LEDGER_VERSION,store.db.openHelper.readableDatabase.version)
        val dir=File("build/reports/installments").apply {mkdirs()}
        val migrated=snapshot()
        store.db.close();ctx.getDatabasePath("terms.db").copyTo(File(dir,"migrated.db"),true);open()
        val base=File("../../../")
        for(name in listOf("tests/fixtures/p4/p3-fiction.yybook","tests/fixtures/p4-money/batch1.yybook","tests/fixtures/qa-unit/android-p4-money/format3-fiction.yybook")) {
            val doc=LedgerBackup.decrypt(File(base,name).readBytes(),"fiction-only".toCharArray())
            LedgerBackup.trial(ctx,doc);LedgerBackup.restore(store,doc);reopen()
            assertNotNull(store.dao.media(store.dao.latest("old-meal").mediaId))
        }
        assertEquals(migrated,snapshot())
        seed();buy("term-buy",20000,2,100);pay("term-pay",12000,100)
        store.save("term-refund",0,Draft(DAILY,Direction.REFUND,category(),card,1000,4000,month.atDay(3),original="term-buy"),
            shares=distribute(store.view().dues(),1000,0))
        assertEquals(7000L,total())
        val receipt=ReminderSlot(card,month.toString(),3,Instant.EPOCH).receipt()
        assertTrue(store.dao.markSent(receipt)>0)
        val state=snapshot()
        val file=File(dir,"installments-fiction.yybook")
        file.writeBytes(LedgerBackup.encrypt(LedgerBackup.manifest(store),"fiction-only".toCharArray()))
        val read=LedgerBackup.decrypt(file.readBytes(),"fiction-only".toCharArray())
        assertEquals(7,read.getInt("format"));LedgerBackup.trial(ctx,read)
        store.undo("term-pay",1);val undone=snapshot()
        LedgerBackup.restore(store,read);reopen();assertEquals(state,snapshot())
        assertTrue(store.dao.sentReminders().any {it.accountId==card && it.cycle==month.toString() && it.lead==3})
        val invalid=org.json.JSONObject(read.toString())
        val malformed=invalid.getJSONArray("allocations").getJSONObject(0)
        malformed.put("purchaseId","missing-purchase")
        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java){LedgerBackup.trial(ctx,invalid)}
        malformed.put("purchaseId","term-pay")
        assertThrows(IllegalArgumentException::class.java){LedgerBackup.trial(ctx,invalid)}
        assertThrows(IllegalArgumentException::class.java){LedgerBackup.restore(store,invalid)}
        reopen();assertEquals(state,snapshot())
        store.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER restore_abort BEFORE INSERT ON term_allocations BEGIN SELECT RAISE(ABORT,'fixture'); END")
        assertThrows(SQLiteException::class.java){LedgerBackup.restore(store,read)}
        reopen();assertEquals(state,snapshot())
        store.db.openHelper.writableDatabase.execSQL("DROP TRIGGER restore_abort")
        store.undo("term-pay",1)
        // The financial rows, allocations and balances agree after either undo.
        assertEquals(19000L,total());assertEquals(400000L,store.view().balances[wallet]);assertEquals(undone,snapshot())
    }
}
