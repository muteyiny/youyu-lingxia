package local.youyu.xiaozhang

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.sqlite.db.SupportSQLiteDatabase
import java.time.LocalDate
import java.util.UUID
import javax.crypto.KeyGenerator
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class P8RestoreCapacityReviewTest {
    private val day = LocalDate.of(2026, 11, 20)
    private val at = 1_795_132_800_000L
    private val modules = setOf(BackupModule.LEDGER, BackupModule.PLANS)

    private fun open(context: Context, name: String) = Ledger(Ledger.open(context, name)) { at }
    private fun SupportSQLiteDatabase.scalar(query: String): Long =
        query(query).use { assertTrue(it.moveToFirst()); it.getLong(0) }

    @Test fun fullDatabaseDuringConfirmedReplacementKeepsReceiverAndPriorCheckpoint() = onDisk {
        val app: Context = RuntimeEnvironment.getApplication()
        val source = open(app, "capacity-source.db")
        val destination = open(app, "capacity-target.db")
        val checkpointKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val pass = UUID.randomUUID().toString().toCharArray()
        fun checkpoint(ledger: Ledger) = RecoveryCopy(app, ledger) { checkpointKey }
        try {
            source.initialize()
            val account = source.saveAccount(null, "压力样本", "现金", "", 1_000_000)
            val category = source.dao.categories().first { it.bookId == DAILY && it.direction == "EXPENSE" }
            val plans = Plans(source.db, { day }) { at }
            source.atomic {
                repeat(1_200) { index ->
                    source.save("capacity-$index", 0, Draft(DAILY, Direction.EXPENSE,
                        category.id, account, 125, at + 1000, day, "测试商家", "虚构账单 $index"))
                }
                repeat(800) { index -> plans.add(day, "测试计划 $index", false) }
            }
            val bytes = LedgerBackup.encrypt(LedgerBackup.export(source, modules), pass)
            val archive = LedgerBackup.open(LedgerBackup.decrypt(bytes, pass))
            val trial = LedgerBackup.trial(app, archive, modules)

            destination.initialize()
            val original = destination.saveAccount(null, "接收账户", "现金", "", 7_300)
            Plans(destination.db, { day }) { at }.add(day, "安全快照中的计划", false)
            val saved = LedgerBackup.export(destination, modules)
            checkpoint(destination).write(saved)
            Plans(destination.db, { day }) { at }.add(day, "接收端新增计划", false)
            val sql = destination.db.openHelper.writableDatabase
            val pages = sql.scalar("PRAGMA page_count")
            // Use SQLite's real write ceiling on the transaction's connection. The disk itself stays untouched.
            var failed = false
            try {
                destination.atomic {
                    assertEquals(pages, sql.scalar("PRAGMA max_page_count=$pages"))
                    LedgerBackup.confirmedRestore(destination, trial, checkpoint(destination))
                }
            } catch (expected: SQLiteException) {
                failed = true
            }
            assertTrue("Replacement unexpectedly fit in the receiver's original page count", failed)
            assertEquals(7_300L, destination.view().balances.getValue(original))
            assertEquals(2L, sql.scalar("SELECT COUNT(*) FROM plan_items"))
            assertEquals(saved.toString(), checkpoint(destination).read().toString())
            destination.db.close()

            val reopened = open(app, "capacity-target.db")
            try {
                val receiverSql = reopened.db.openHelper.writableDatabase
                assertEquals(7_300L, reopened.view().balances.getValue(original))
                assertEquals(0L, receiverSql.scalar("SELECT COUNT(*) FROM tickets"))
                assertEquals(2L, receiverSql.scalar("SELECT COUNT(*) FROM plan_items"))
                assertEquals(saved.toString(), checkpoint(reopened).read().toString())
                // Repeat the approved replacement after releasing the limit.
                reopened.atomic { receiverSql.scalar("PRAGMA max_page_count=1000000") }
                assertTrue(LedgerBackup.confirmedRestore(reopened, trial, checkpoint(reopened)))
                assertEquals(850_000L, reopened.view().balances.getValue(account))
                assertEquals(1_200L, receiverSql.scalar("SELECT COUNT(*) FROM tickets"))
                assertEquals(800L, receiverSql.scalar("SELECT COUNT(*) FROM plan_items"))
                assertEquals(0L, receiverSql.scalar("SELECT COUNT(*) FROM pragma_foreign_key_check"))
            } finally { reopened.db.close() }
        } finally {
            pass.fill('\u0000')
            source.db.close()
            if (destination.db.isOpen) destination.db.close()
        }
    }
}
