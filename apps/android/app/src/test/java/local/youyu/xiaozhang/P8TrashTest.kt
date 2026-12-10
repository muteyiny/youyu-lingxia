package local.youyu.xiaozhang

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class P8TrashTest {
    @get:Rule val ui=createEmptyComposeRule()
    private val app get()=RuntimeEnvironment.getApplication() as YouyuApplication
    private val day=LocalDate.of(2026,11,20)
    private var time=1_795_000_000_000L
    private fun Ledger.draft(account:String?, label:String, amount:Long=500) =
        Draft(DAILY,Direction.EXPENSE,dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}.id,
            account,amount,time,day,merchant=label,memo="虚构备注")

    @Test fun billBoundaryStaleSelectionRollbackAndPhysicalMediaDeletion(): Unit = onDisk {
        val s=Ledger(Ledger.open(app,"bill-trash.db")) {time}
        try {
            s.initialize()
            val wallet=s.saveAccount(null,"虚构现金","现金","",10000)
            val image=ByteArrayOutputStream().use { out ->
                val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
                try { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG,80,out)); out.toByteArray() }
                finally {bitmap.recycle()}
            }
            s.save("one",0,s.draft(wallet,"虚构一"),picture=image)
            s.save("two",0,s.draft(wallet,"虚构二"))
            val media=s.dao.latest("one").mediaId
            s.recycle("one",1,false); s.recycle("two",1,false)
            val one=DeletedBill(s.dao.latest("one"));val two=DeletedBill(s.dao.latest("two"))
            time+=RECYCLE_MS
            assertThrows(IllegalArgumentException::class.java) {s.purgeBills(listOf(one),true)}
            s.recycle("two",2,true)
            assertEquals(9500L,s.view().balances[wallet])
            time++
            assertThrows(IllegalArgumentException::class.java) {s.recycle("one",2,true)}
            assertThrows(IllegalArgumentException::class.java) {s.purgeBills(listOf(one,two),true)}
            assertNotNull(s.dao.latest("one"))
            s.purgeBills(listOf(one),true)
            assertNull(s.dao.latest("one")); assertNull(s.dao.ticket("one"))
            assertNull(s.dao.media(media)); assertEquals(9500L,s.view().balances[wallet])
        } finally {s.db.close()}
    }

    @Test fun importedPurchaseRetainsRefundScheduleAndIdentityAfterPurgeAndReplay(): Unit = onDisk {
        val s=Ledger(Ledger.open(app,"linked-trash.db")) {time}
        try {
            s.initialize()
            val credit=s.saveAccount(null,"虚构信用","信用卡","",0)
            val wallet=s.saveAccount(null,"虚构资金","现金","",10000)
            val key="WECHAT:id:"+"a".repeat(64)
            val entry=FileEntry(1,key,Direction.EXPENSE,day.atTime(12,0),500,"虚构原单","虚构备注","虚构渠道",0,"支付成功","支出")
            val file=StatementFile(StatementSource.WECHAT,"b".repeat(64),"CSV","测试",listOf(entry),emptyList())
            val choices=mapOf(1 to ImportChoice(account=credit))
            s.confirmImport("test-batch",file,choices,s.view().previewImport(file,DAILY,choices))
            val id=entry.proposedId
            val old=s.dao.latest(id)
            s.save(id,old.version,old.draft(),schedule=scheduleTerms(old.cents,2,0,YearMonth.from(day),defaultBilling(credit)))
            s.save("refund",0,Draft(DAILY,Direction.REFUND,old.categoryId,wallet,100,time,day,merchant="虚构退款",original=id))
            s.recycle(id,2,false)
            val balances=s.view().balances
            s.purgeBills(listOf(DeletedBill(s.dao.latest(id))),false)
            assertTrue(s.dao.ticket(id).purged)
            assertTrue(s.dao.history().filter {it.ticketId==id}.all {it.memo.isEmpty() && it.merchant.isEmpty() && it.mediaId==null})
            assertEquals(id,s.dao.latest("refund").originalId)
            assertEquals(2,s.dao.terms(id,3).size)
            assertThrows(IllegalArgumentException::class.java) {s.undo(id,3)}
            assertThrows(IllegalArgumentException::class.java) {s.recycle(id,3,true)}
            val replay=s.view().previewImport(file,DAILY,choices)
            assertEquals(ImportDisposition.MATCH,replay.rows.single().action)
            assertTrue(replay.rows.single().impact.contains("已彻底删除"))
            s.undoBatch("test-batch",s.view().undoScope("test-batch"))
            assertEquals(id,s.dao.byEvidence(key).ticketId);assertEquals(balances,s.view().balances)
            P8Trash.validate(s)
            s.db.openHelper.writableDatabase.execSQL("UPDATE revisions SET memo='被篡改的测试值' WHERE ticketId=? AND version=1",arrayOf(id))
            assertThrows(IllegalArgumentException::class.java) {P8Trash.validate(s)}
        } finally {s.db.close()}
    }

    @Test fun planBoundaryAndTombstoneSurviveCatchupAndRejectStaleGeneration(): Unit = onDisk {
        val s=Ledger(Ledger.open(app,"plan-trash.db"));s.initialize()
        val p=Plans(s.db,{day}) {time};val dao=s.db.plans()
        try {
            p.add(day,"每日虚构",true);p.add(day,"单日虚构",false)
            val (daily,single)=dao.onDay(day.toEpochDay())
            p.editItem(daily.id,"仅当天虚构",null)
            p.complete(daily.id,true);p.delete(daily.id);p.delete(single.id)
            val old=dao.allDeleted().first {it.id==daily.id}
            time+=RECYCLE_MS;p.restore(old)
            assertEquals(PlanDao.State.DONE,dao.onDay(day.toEpochDay()).single().state)
            p.delete(daily.id)
            assertThrows(IllegalArgumentException::class.java) {p.purge(listOf(old),false)}
            val selected=dao.allDeleted()
            assertThrows(IllegalArgumentException::class.java) {p.purge(selected,true)}
            time+=RECYCLE_MS+1
            assertThrows(IllegalArgumentException::class.java) {p.restore(selected.first())}
            s.db.openHelper.writableDatabase.execSQL("INSERT INTO plan_store_generation(id,generation) VALUES(1,1)")
            assertThrows(IllegalArgumentException::class.java) {p.purge(selected,true)}
            p.purge(dao.allDeleted(),true); p.ensure(day);p.catchUp(day.plusDays(2))
            assertTrue(dao.allDeleted().isEmpty());assertTrue(dao.onDay(day.toEpochDay()).isEmpty())
            assertEquals(1,dao.onDay(day.plusDays(1).toEpochDay()).size)
            val db=s.db.openHelper.readableDatabase
            db.query("SELECT id,title,state FROM plan_items WHERE day=?",arrayOf(day.toEpochDay())).use {
                assertTrue(it.moveToFirst());assertEquals(daily.id,it.getLong(0))
                assertNotEquals("仅当天虚构",it.getString(1));assertEquals("CANCELLED",it.getString(2));assertFalse(it.moveToNext())
            }
        } finally {s.db.close()}
    }

    @Test fun officialTrashScreenCancellationAndConfirmationReachSameDeletedRows() {
        onDisk {
            val s=app.ledger;s.initialize()
            s.save("ui-row",0,s.draft(null,"虚构测试餐"));s.recycle("ui-row",1,false)
            val p=app.plans;p.add(day,"单日虚构",false);p.delete(s.db.plans().onDay(day.toEpochDay()).single().id)
        }
        fun click(label:String) {
            ui.waitUntil(30_000) {ui.onAllNodesWithText(label).fetchSemanticsNodes().size==1}
            val node=ui.onNodeWithText(label)
            if(label!="确认删除" && label!="取消") node.performScrollTo()
            node.performClick()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.waitUntil(30_000){ ui.onAllNodes(hasText("我的") and isSelectable()).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(hasText("我的") and isSelectable()).performClick()
            click("最近删除（30天回收站）")
            val billDelete = hasText("彻底删除") and hasAnyAncestor(hasAnyDescendant(hasText("恢复账单")) and
                !hasAnyDescendant(hasText("恢复计划")))
            fun deleteBill() = ui.onNode(billDelete).performScrollTo().performClick()
            deleteBill(); click("取消")
            assertNotNull(onDisk {app.ledger.dao.latest("ui-row")})
            deleteBill(); click("确认删除")
            ui.waitUntil(30_000) {ui.onAllNodesWithText("没有最近删除的账单").fetchSemanticsNodes().isNotEmpty()}
            assertNull(onDisk {app.ledger.dao.latest("ui-row")})
            click("彻底删除");click("确认删除")
            ui.waitUntil(30_000) {ui.onAllNodesWithText("没有可恢复的计划").fetchSemanticsNodes().isNotEmpty()}
            assertTrue(onDisk {app.ledger.db.plans().allDeleted().isEmpty()})
        }
    }
}
