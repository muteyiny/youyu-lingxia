package local.youyu.xiaozhang

import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
import java.time.LocalDate
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class P8TrashMigrationTest {
    @Test fun restoreKeepsPurgedSourceAndDailySuppression(): Unit = onDisk {
        val ctx=RuntimeEnvironment.getApplication() as YouyuApplication
        val date=LocalDate.of(2026,11,20)
        val a=Ledger(Ledger.open(ctx,"from.db"))
        val b=Ledger(Ledger.open(ctx,"to.db"))
        try {
            a.initialize();b.initialize()
            val category=a.dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}.id
            val key="WECHAT:id:"+"c".repeat(64)
            a.save("old",0,Draft(DAILY,Direction.EXPENSE,category,null,300,System.currentTimeMillis(),
                day=date,merchant="虚构原始商家",memo="虚构原始备注"),sourceKey=key)
            a.recycle("old",1,false);a.purgeBills(listOf(DeletedBill(a.dao.latest("old"))),false)
            val p=Plans(a.db,{date}) {System.currentTimeMillis()}
            p.add(date,"虚构每日",true);p.delete(a.db.plans().onDay(date.toEpochDay()).single().id)
            p.purge(a.db.plans().allDeleted(),false)
            val modules=setOf(BackupModule.LEDGER,BackupModule.PLANS)
            val doc=LedgerBackup.export(a,modules)
            assertFalse(doc.toString().contains("虚构原始"))
            val archive=LedgerBackup.open(doc)
            val trial=LedgerBackup.trial(ctx,archive,modules,target=b)
            val testKey=KeyGenerator.getInstance("AES").apply {init(256)}.generateKey()
            val recovery=RecoveryCopy(ctx,b) {testKey}
            assertTrue(LedgerBackup.confirmedRestore(b,trial,recovery))
            assertTrue(b.dao.ticket("old").purged);assertEquals("old",b.dao.byEvidence(key).ticketId)
            assertThrows(IllegalArgumentException::class.java) {b.recycle("old",2,true)}
            val received=Plans(b.db,{date}) {System.currentTimeMillis()}
            received.ensure(date);received.catchUp(date.plusDays(1))
            assertTrue(b.db.plans().onDay(date.toEpochDay()).isEmpty())
            assertEquals(1,b.db.plans().onDay(date.plusDays(1).toEpochDay()).size)
        } finally {a.db.close();b.db.close()}
    }
}
