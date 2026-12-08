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
class BudgetDiskTest {
    private val context: Context get()=RuntimeEnvironment.getApplication()
    private val fixtures=File("../../../tests/fixtures/p4")
    private val date=LocalDate.parse("2026-11-16")
    private val custom="custom-lookalike"
    private lateinit var store: Ledger
    private fun open() { store=Ledger(Ledger.open(context,"budget-test.db")); store.initialize() }
    private fun reopen() { store.db.close(); open() }
    private fun onLegacy(block: ()->Unit) {
        val work=FutureTask {
            val file=context.getDatabasePath("budget-test.db")
            file.parentFile!!.mkdirs()
            File(fixtures,"p3-fiction.db").copyTo(file)
            SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READONLY).use {assertEquals(2,it.version)}
            open()
            try {block()} finally {store.db.close()}
        }
        Thread(work).start()
        try {work.get()} catch(e:java.util.concurrent.ExecutionException){throw e.cause!!}
    }

    private fun p3Doc()=LedgerBackup.decrypt(File(fixtures,"p3-fiction.yybook").readBytes(),"fiction-only".toCharArray())
    private fun originalRows(doc: JSONObject) {
        val actual=LedgerBackup.manifest(store)
        val history=actual.getJSONArray("history")
        for(i in 0 until history.length()) {
            val r=history.getJSONObject(i)
            assertTrue(r.isNull("originalId")); assertTrue(r.isNull("otherAccountId")); assertEquals(0L,r.getLong("feeCents"))
            for(field in listOf("originalId","otherAccountId","feeCents")) r.remove(field)
        }
        val profile=actual.getJSONArray("localProfile").getJSONObject(0)
        assertEquals(DAILY,profile.getString("defaultBookId"))
        profile.remove("defaultBookId")
        for(key in listOf("ledgers","fundingAccounts","categories","images","localProfile","transactions","history","associations"))
            assertEquals(key,doc.getJSONArray(key).toString(),actual.getJSONArray(key).toString())
        assertEquals(266816L,store.view().balances.values.single())
        val r=store.dao.latest("old-meal")
        assertEquals(2,r.version); assertEquals(store.dao.revision("old-meal",1).mediaId,r.mediaId)
        assertNotNull(store.dao.media(r.mediaId))
    }
    private fun november()=BudgetPeriod("nov",custom,BudgetCycle.MONTH,date.withDayOfMonth(1),date.withDayOfMonth(30),
        300000,mapOf(store.dao.latest("old-meal").categoryId to 90000L))

    @Test fun migrateOriginalFileAndRecomputeAfterChangingEffectiveVersion()=onLegacy {
        assertEquals(EXPECTED_LEDGER_VERSION,store.db.openHelper.readableDatabase.version)
        assertTrue(store.view().budgets.isEmpty())
        originalRows(p3Doc())
        val p=november()
        assertEquals("旅行账本",store.view().book(custom).name)
        store.saveBudget(p,null); reopen()
        assertEquals(p,store.view().budgets.single())
        fun read(day: LocalDate=date)=store.view().budgetAmounts(p,day)
        assertEquals(298766L,read().remaining); assertEquals(18766L,read().daily)
        val r=store.dao.latest("old-meal")
        val draft=Draft(custom,Direction.EXPENSE,r.categoryId,r.accountId,2000,r.occurredAt,date.minusDays(1),media=r.mediaId)
        store.save(r.ticketId,2,draft)
        assertEquals(298000L,read().remaining); assertEquals(19867L,read().daily)
        store.save(r.ticketId,3,draft.copy(day=p.start.minusDays(1)))
        assertEquals(300000L,read().remaining); assertEquals(20000L,read().daily)
        store.undo(r.ticketId,4)
        assertEquals(19867L,read().daily)
        store.recycle(r.ticketId,5,false); assertEquals(300000L,read().remaining)
        store.recycle(r.ticketId,6,true); reopen()
        assertEquals(298000L,read().remaining); assertEquals(19867L,read().daily)
        assertEquals(2000L,read().categoryNet[r.categoryId])
    }

    @Test fun limitsStayInsideTotalAndMonthsRemainIndependent()=onLegacy {
        val nov=november()
        store.saveBudget(nov,null)
        val dec=nov.copy(id="dec",start=LocalDate.parse("2026-12-01"),end=LocalDate.parse("2026-12-31"),total=100000)
        store.saveBudget(dec,null)
        val old=store.view().budgetAmounts(nov,dec.start)
        assertNull(old.daily); assertEquals(298766L,old.remaining)
        val current=store.view().budgetAmounts(dec,dec.start)
        assertEquals(100000L,current.remaining); assertEquals(3226L,current.daily)
        assertThrows(IllegalArgumentException::class.java){store.saveBudget(nov.copy(total=89999),nov)}
        assertThrows(IllegalArgumentException::class.java){store.saveBudget(nov.copy(id="overlap"),null)}
        val other=store.dao.categories().first {it.bookId==DAILY}
        assertThrows(IllegalArgumentException::class.java){store.saveBudget(nov.copy(limits=mapOf(other.id to 100)),nov)}
        val edited=dec.copy(total=95000,limits=emptyMap())
        store.saveBudget(edited,dec)
        reopen(); assertEquals(listOf(nov,edited),store.view().budgets)
    }

    @Test fun encryptedOldAndNewFilesTrialReplaceRollbackAndReopen()=onLegacy {
        val old=p3Doc()
        assertEquals(1,old.getInt("format"))
        val nov=november()
        val history=nov.copy(id="oct",start=nov.start.minusMonths(1),end=nov.start.minusDays(1))
        store.saveBudget(history,null); store.saveBudget(nov,null)
        val bytes=LedgerBackup.encrypt(LedgerBackup.manifest(store),"fiction-only".toCharArray())
        val archive=File(context.filesDir,"budget-test.yybook")
        archive.writeBytes(bytes)
        val newer=LedgerBackup.decrypt(archive.readBytes(),"fiction-only".toCharArray())
        assertEquals(7,newer.getInt("format"))
        assertTrue(LedgerBackup.trial(context,old).contains("0 个预算期间"))
        LedgerBackup.restore(store,old); reopen()
        originalRows(old); assertTrue(store.view().budgets.isEmpty())
        store.createBook("仅存在于目标库","target-only")
        assertTrue(LedgerBackup.trial(context,newer).contains("2 个预算期间"))
        assertTrue(store.view().books.any {it.id=="target-only"})
        LedgerBackup.restore(store,newer); reopen()
        fun intact() {
            originalRows(old)
            assertEquals(listOf(history,nov),store.view().budgets)
            assertEquals(298766L,store.view().budgetAmounts(nov,date).remaining)
        }
        intact()
        val bad=JSONObject(newer.toString())
        bad.getJSONArray("categoryLimits").getJSONObject(0).put("cents",nov.total+1)
        assertThrows(IllegalArgumentException::class.java){LedgerBackup.trial(context,bad)}
        assertThrows(IllegalArgumentException::class.java){LedgerBackup.restore(store,bad)}
        reopen(); intact()
        store.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_limit BEFORE INSERT ON budget_limits BEGIN SELECT RAISE(ABORT,'fixture'); END")
        assertThrows(SQLiteException::class.java){LedgerBackup.restore(store,newer)}
        reopen(); intact()
    }
}
