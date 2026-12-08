package local.youyu.xiaozhang

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.UUID
import java.util.zip.GZIPInputStream
import javax.crypto.KeyGenerator
import local.youyu.xiaozhang.store.*
import org.json.JSONObject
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
class LedgerCompletionReviewTest {
    @Test fun upgradeNonemptyV44ThenRoundTripAllThreeChangesAndRefuseCorruptArchives(): Unit = onDisk {
        val app=RuntimeEnvironment.getApplication() as YouyuApplication
        val file=app.getDatabasePath("lead-room23")
        file.parentFile!!.mkdirs()
        GZIPInputStream(File("../../../tests/fixtures/p3-completion/room23-ledger.db.gz").inputStream()).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READONLY).use { old ->
            assertEquals(23,old.version)
            old.rawQuery("SELECT count(*) FROM plan_items",null).use { assertTrue(it.moveToFirst()); assertEquals(1,it.getInt(0)) }
        }
        var time=1_805_000_000_000L
        val store=Ledger(Ledger.open(app,file.name)) { time }
        val remote=Ledger(Ledger.open(app,"lead-receiver")) { time }
        val selection=setOf(BackupModule.LEDGER)
        val key=KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val point=RecoveryCopy(app,remote){key}
        val secret=UUID.randomUUID().toString().toCharArray()
        try {
            val before=store.view()
            assertEquals(EXPECTED_LEDGER_VERSION,store.db.openHelper.readableDatabase.version)
            val account=before.accounts.single()
            val initialBill=before.entries.single()
            val originalCategory=initialBill.categoryId!!
            assertTrue(before.balanceChecks.isEmpty())
            assertEquals("",account.institution)
            assertEquals("",account.note)
            assertFalse(before.category(originalCategory).archived)
            assertEquals(9900L,before.balances.getValue(account.id))

            store.saveAccount(account.id,account.name,account.kind,account.tail,null,"独立验收机构","账户附注")
            val day=businessDay(time)
            store.calibrateBalance("observed",account.id,day,8700)
            store.archiveCategory(originalCategory)
            val next=store.createCategory(initialBill.bookId,Direction.EXPENSE,"新分类")
            store.save("after",0,Draft(initialBill.bookId,Direction.EXPENSE,next,account.id,300,++time))
            assertEquals(8400L,store.view().balances.getValue(account.id))
            assertEquals(400L,periodTotals(store.view().entries).net)

            remote.initialize()
            Plans(remote.db,{day}){time}.add(day,"接收端计划",false)
            val packed=LedgerBackup.encrypt(LedgerBackup.export(store,selection),secret)
            val doc=LedgerBackup.decrypt(packed,secret)
            assertEquals(10,doc.getInt("format"))
            val trial=LedgerBackup.trial(app,LedgerBackup.open(doc),selection,target=remote)
            assertTrue(LedgerBackup.confirmedRestore(remote,trial,point))
            val previousPoint=point.read().toString()
            fun assertReceiver() {
                val view=remote.view()
                assertEquals("独立验收机构",view.account(account.id)!!.institution)
                assertEquals("账户附注",view.account(account.id)!!.note)
                assertEquals(9900L,view.balanceChecks.single().beforeCents)
                assertEquals(8700L,view.balanceChecks.single().actualCents)
                assertEquals(8400L,view.balances.getValue(account.id))
                assertEquals(400L,periodTotals(view.entries).net)
                assertTrue(view.category(originalCategory).archived)
                assertEquals(originalCategory,remote.dao.latest(initialBill.ticketId).categoryId)
                assertEquals(1,remote.db.plans().onDay(day.toEpochDay()).size)
                assertEquals(previousPoint,point.read().toString())
            }
            assertReceiver()
            val mutations=listOf<(JSONObject)->Unit>(
                { it.getJSONArray("balanceChecks").getJSONObject(0).put("actualCents",MAX_CENTS+1) },
                { it.getJSONArray("balanceChecks").getJSONObject(0).put("effectiveAt",0) },
                { it.getJSONArray("categories").getJSONObject(0).put("archived",2) },
                { it.getJSONArray("fundingAccounts").getJSONObject(0).put("institution","测".repeat(65)) }
            )
            for (mutate in mutations) {
                val bad=JSONObject(doc.toString())
                mutate(bad.getJSONObject("modules").getJSONObject("ledger"))
                assertThrows(IllegalArgumentException::class.java) {
                    LedgerBackup.trial(app,LedgerBackup.open(bad),selection,target=remote)
                }
                assertReceiver()
            }
        } finally { store.db.close(); remote.db.close(); secret.fill('\u0000') }
    }
}
