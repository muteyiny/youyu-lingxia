package local.youyu.xiaozhang

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import local.youyu.xiaozhang.store.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
import java.io.File
import java.time.LocalDate
import java.util.concurrent.FutureTask

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoneyDiskTest {
    private val context:Context get()=RuntimeEnvironment.getApplication()
    private var clock=1000L
    private lateinit var store:Ledger
    private val nov=LocalDate.parse("2026-11-15")
    private val dec=LocalDate.parse("2026-12-01")
    private fun open() { store=Ledger(Ledger.open(context,"money.db")){clock};store.initialize() }
    private fun reopen() {store.db.close();open()}
    private fun database(legacy:Boolean=false,work:()->Unit) {
        val task=FutureTask {
            if(legacy) {
                val dest=context.getDatabasePath("money.db");dest.parentFile!!.mkdirs()
                File("../../../tests/fixtures/p4-money/batch1.db").copyTo(dest)
                SQLiteDatabase.openDatabase(dest.path,null,SQLiteDatabase.OPEN_READONLY).use {assertEquals(3,it.version)}
            }
            open()
            try {work()} finally {store.db.close()}
        }
        Thread(task).start()
        try {task.get()}catch(e:java.util.concurrent.ExecutionException){throw e.cause!!}
    }
    private fun category(book:String=DAILY)=store.dao.categories().first {it.bookId==book && it.direction=="EXPENSE"}.id
    private fun cash(balance:Long?)=store.saveAccount(null,"同名卡","现金","",balance)
    private fun credit(balance:Long?)=store.saveAccount(null,"同名信用","信用卡","",balance)
    private fun receipt(account:String,amount:Long,original:String?)=
        Draft(DAILY,Direction.REFUND,category(),account,amount,4000,dec,original=original)
    private fun payment(from:String,to:String,amount:Long,fee:Long=0L)=
        Draft(DAILY,Direction.REPAYMENT,if(fee==0L) null else category(),from,amount,4000,dec,otherAccount=to,fee=fee)
    private fun totals(day:LocalDate)=periodTotals(store.view().entries.filter {it.day.startsWith(day.toString().take(7))})
    private fun state()=LedgerBackup.manifest(store).apply {remove("createdAt")}.toString()
    private fun amounts(vararg values:Pair<String,Long?>) {
        val balances=store.view().balances
        values.forEach { (id,expected)->assertEquals(expected,balances[id]) }
    }
    private fun evidence(name:String): File {
        val dir=File(System.getProperty("youyu.money.evidence","build/reports/money-db"))
        dir.mkdirs()
        return File(dir,name)
    }
    private fun oldFile(path:String)=LedgerBackup.decrypt(File("../../../tests/fixtures/"+path).readBytes(),"fiction-only".toCharArray())

    @Test fun qa10RefundLifecycleAcrossMonthsAccountsAndOriginalChanges()=database {
        val a=cash(268050);val b=cash(0)
        val expense=Draft(DAILY,Direction.EXPENSE,category(),a,10000,2000,nov)
        store.save("purchase",0,expense)
        val budget=BudgetPeriod("dec",DAILY,BudgetCycle.MONTH,dec,dec.withDayOfMonth(31),200000,emptyMap())
        store.saveBudget(budget,null)
        val r=receipt(a,3000,"purchase")
        store.save("refund",0,r);reopen()
        assertEquals(10000L,totals(nov).net);assertEquals(-3000L,totals(dec).net)
        assertEquals(3000L,totals(dec).refunded);assertEquals(0L,totals(dec).income)
        assertEquals(-3000L,totals(dec).categories[category()])
        assertEquals(203000L,store.view().budgetAmounts(budget,dec).remaining)
        assertEquals(9452L,store.view().budgetAmounts(budget,dec).daily)
        amounts(a to 261050L,b to 0L)
        assertThrows(IllegalArgumentException::class.java){store.save("refund",0,r)}
        store.save("refund",1,r.copy(cents=4000,account=b,day=nov))
        amounts(a to 258050L,b to 4000L);assertEquals(6000L,totals(nov).net);assertEquals(0L,totals(dec).net)
        store.undo("refund",2);amounts(a to 261050L,b to 0L)
        store.recycle("refund",3,false);assertTrue(store.dao.links().isEmpty());assertEquals(0L,totals(dec).refunded)
        store.recycle("refund",4,true);assertEquals(3000L,store.dao.links().single().linkedCents)
        store.save("pending",0,receipt(b,7000,null))
        assertEquals("待关联",store.view().refundStatus(store.dao.latest("pending")))
        store.save("pending",1,receipt(b,7000,"purchase"));amounts(b to 7000L)
        assertEquals(2,store.view().refundsFor("purchase").size)
        assertEquals(10000L,store.view().refundsFor("purchase").sumOf {it.cents})
        assertThrows(IllegalArgumentException::class.java) { store.save("pending",2,receipt(b,7500,"purchase")) }
        amounts(b to 7000L)
        store.save("pending",2,receipt(b,6500,"purchase"))
        assertEquals("已关联原支出",store.view().refundStatus(store.dao.latest("pending")))
        store.save("purchase",1,expense.copy(cents=9000));assertTrue(store.view().refundStatus(store.dao.latest("refund")).contains("¥5.00"))
        store.recycle("purchase",2,false);reopen()
        assertTrue(store.view().refundStatus(store.dao.latest("refund")).contains("原单已删除"))
        assertEquals(9500L,totals(dec).refunded);assertEquals(2,store.dao.links().size)
        store.undo("purchase",3);store.undo("purchase",4);store.undo("pending",3)
        assertEquals("已关联原支出",store.view().refundStatus(store.dao.latest("refund")))
        assertEquals(10000L,totals(dec).refunded)
        store.recycle("pending",4,false)
        fun remaining()=store.view().refundableCents(store.dao.latest("purchase"))
        assertEquals(7000L,remaining())
        val income=store.dao.categories().first {it.bookId==DAILY && it.direction=="INCOME"}
        store.save("purchase",5,expense.copy(direction=Direction.INCOME,category=income.id))
        assertEquals(0L,remaining());assertEquals(3000L,totals(dec).refunded)
        store.undo("purchase",6);assertEquals(7000L,remaining())
        store.recycle("purchase",7,false);assertEquals(0L,remaining())
        store.undo("purchase",8);assertEquals(7000L,remaining())
    }

    @Test fun qa11OverpaymentUnknownFeesAndIndependentAnchors()=database {
        val a=cash(268050);val c=credit(128000)
        val p=payment(a,c,10000)
        assertEquals(140050L,store.view().funds().net)
        store.save("repay",0,p);reopen()
        amounts(a to 258050L,c to 118000L)
        assertEquals(140050L,store.view().funds().net);assertEquals(0L,totals(dec).net)
        store.undo("repay",1);reopen();amounts(a to 268050L,c to 128000L)
        val small=credit(10000);val unknown=credit(null)
        store.save("over",0,payment(a,small,12000))
        amounts(a to 256050L,small to -2000L,unknown to null)
        assertEquals("欠款 ¥0.00 · 溢缴款 ¥20.00",store.view().creditCaption(store.dao.account(small)))
        assertEquals(130050L,store.view().funds().net)
        store.save("over",1,payment(a,unknown,12000,150))
        amounts(a to 255900L,small to 10000L,unknown to null)
        assertEquals("欠款待完善 · 溢缴待核对",store.view().creditCaption(store.dao.account(unknown)))
        assertEquals(150L,totals(dec).net);assertEquals(150L,totals(dec).categories[category()])
        store.undo("over",2);assertEquals(0L,totals(dec).net)
        clock=3000L
        val late=cash(5000)
        val transfer=Draft(TRAVEL,Direction.TRANSFER,null,a,2000,2000,dec,otherAccount=late)
        store.save("transfer",0,transfer);amounts(a to 254050L,late to 5000L)
        store.save("transfer",1,transfer.copy(at=3000));amounts(a to 254050L,late to 7000L)
        store.undo("transfer",2);amounts(a to 254050L,late to 5000L)
        store.recycle("transfer",3,false);amounts(a to 256050L,late to 5000L)
        store.recycle("transfer",4,true);assertEquals(0L,totals(dec).net)
        assertThrows(IllegalArgumentException::class.java){store.save("same",0,transfer.copy(otherAccount=a))}
    }

    @Test fun onlyKnownDebtIsOneHundredAndPaymentIsOneTwenty()=database {
        val asset=cash(268050)
        val target=credit(10000)
        val before=store.view().funds()
        assertEquals(10000L,before.knownDebt)
        store.save("over",0,payment(asset,target,12000))
        reopen()
        val view=store.view()
        amounts(asset to 256050L,target to -2000L)
        assertEquals("欠款 ¥0.00 · 溢缴款 ¥20.00",view.creditCaption(store.dao.account(target)))
        assertEquals(0L,view.funds().knownDebt)
        assertEquals(before.net,view.funds().net)
        assertEquals(0L,totals(dec).net)
    }

    @Test fun secondLegAbortLeavesHistoryLinksAndBothBalancesIntact()=database {
        val a=cash(30000);val c=credit(10000)
        store.save("purchase",0,Draft(DAILY,Direction.EXPENSE,category(),c,2000,2000,nov))
        store.save("refund",0,receipt(c,500,"purchase"))
        val p=payment(a,c,1000);store.save("repay",0,p)
        val before=state()
        val sql=store.db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER second_leg BEFORE INSERT ON impacts WHEN (SELECT COUNT(*) FROM impacts WHERE ticketId=NEW.ticketId)=1 BEGIN SELECT RAISE(ABORT,'second leg fixture'); END")
        assertThrows(SQLiteException::class.java){store.save("repay",1,p.copy(cents=2000))}
        assertThrows(SQLiteException::class.java){store.save("new",0,p)}
        reopen();assertEquals(before,state());amounts(a to 29000L,c to 10500L)
        assertEquals(2,store.dao.impacts().count {it.ticketId=="repay"});assertNull(store.dao.latest("new"))
        assertEquals("purchase",store.dao.links().single().relatedId)
    }

    @Test fun schemaThreeAndAllBackupGenerationsRestoreAndUndo()=database(legacy=true) {
        val v1=oldFile("p4/p3-fiction.yybook");val v2=oldFile("p4-money/batch1.yybook")
        assertEquals(EXPECTED_LEDGER_VERSION,store.db.openHelper.readableDatabase.version)
        val before=state()
        store.db.close()
        context.getDatabasePath("money.db").copyTo(evidence("migrated-current.db"),overwrite=true)
        open()
        val old=store.dao.latest("old-meal");assertEquals(2,old.version)
        assertEquals(266816L,store.view().balances.values.single());assertNotNull(store.dao.media(old.mediaId))
        assertEquals(30000L,store.view().budgets.single().limits[old.categoryId])
        for(doc in listOf(v1,v2)) {
            LedgerBackup.trial(context,doc);LedgerBackup.restore(store,doc);reopen()
            assertEquals(if(doc===v1) 0 else 1,store.view().budgets.size)
            assertEquals(266816L,store.view().balances.values.single())
        }
        assertEquals(before,state())
        val a=cash(268050);val c=credit(10000)
        store.save("purchase",0,Draft(DAILY,Direction.EXPENSE,category(),c,5000,2000,nov))
        store.save("refund",0,receipt(c,1000,"purchase"))
        store.save("refund",1,receipt(c,2000,"purchase"))
        store.save("repay",0,payment(a,c,15000,125))
        val b=cash(0)
        store.save("transfer",0,Draft(TRAVEL,Direction.TRANSFER,null,a,1000,4000,dec,otherAccount=b))
        val doc=LedgerBackup.manifest(store)
        val file=evidence("current-fiction.yybook")
        file.writeBytes(LedgerBackup.encrypt(doc,"fiction-only".toCharArray()))
        val read=LedgerBackup.decrypt(file.readBytes(),"fiction-only".toCharArray())
        assertEquals(7,read.getInt("format"));val saved=state()
        fun checkSaved() {
            assertEquals(saved,state());amounts(a to 251925L,c to -2000L,b to 1000L)
            assertEquals("欠款 ¥0.00 · 溢缴款 ¥20.00",store.view().creditCaption(store.dao.account(c)))
            assertEquals(2000L,store.dao.links().single().linkedCents)
        }
        fun undoAll() {
            store.undo("refund",2);store.undo("repay",1);store.undo("transfer",1)
            amounts(a to 268050L,c to 14000L,b to 0L);assertEquals(1000L,store.dao.links().single().linkedCents)
        }
        checkSaved();undoAll()
        LedgerBackup.trial(context,read);LedgerBackup.restore(store,read);reopen();checkSaved()
        val bad=JSONObject(read.toString())
        bad.getJSONArray("associations").getJSONObject(0).put("linkedCents",1)
        assertThrows(IllegalArgumentException::class.java){LedgerBackup.trial(context,bad)}
        assertThrows(IllegalArgumentException::class.java){LedgerBackup.restore(store,bad)}
        reopen();checkSaved()
        store.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_restore BEFORE INSERT ON impacts WHEN NEW.ticketId='repay' AND (SELECT COUNT(*) FROM impacts WHERE ticketId='repay')=1 BEGIN SELECT RAISE(ABORT,'second leg'); END")
        assertThrows(SQLiteException::class.java){LedgerBackup.restore(store,read)}
        reopen();checkSaved();undoAll()
    }
}
