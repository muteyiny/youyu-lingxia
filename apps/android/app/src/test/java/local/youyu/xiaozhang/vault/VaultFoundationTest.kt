package local.youyu.xiaozhang.vault

import local.youyu.xiaozhang.EXPECTED_LEDGER_VERSION

import android.database.sqlite.SQLiteException
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.room.Room
import java.io.File
import java.util.UUID
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(application=YouyuApplication::class, sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class VaultFoundationTest {
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private fun <T> LedgerDb.withDb(run: (LedgerDb) -> T): T = try { run(this) } finally { close() }
    private fun secret() = UUID.randomUUID().toString()
    private fun expect(reason: VaultError, action: () -> Unit) {
        val fault = assertThrows(VaultFault::class.java, action)
        assertEquals(reason,fault.reason)
    }

    @Test fun existingEntryRejectsWrongCredentialsTamperingAndWriteFailure() {
        val db = Room.inMemoryDatabaseBuilder(app,LedgerDb::class.java).allowMainThreadQueries().build()
        val ledger = Ledger(db)
        val store = VaultStore(ledger)
        val pass = secret().toCharArray()
        val e = VaultEntry(secret(),"虚构账户",secret(),secret())
        try {
            store.create(pass).use { store.save(it,listOf(e)) }
            val (generation,original) = store.snapshot()
            val connection = db.openHelper.writableDatabase
            fun put(bytes: ByteArray) = connection.execSQL("UPDATE vault_state SET envelope=? WHERE id=1",arrayOf(bytes))
            expect(VaultError.CREDENTIAL) { store.unlock(secret().toCharArray()) }
            expect(VaultError.CONFLICT) { store.create(pass) }
            val bitFlip = original.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
            for ((changed,reason) in listOf(bitFlip to VaultError.INTEGRITY,original.copyOf(32) to VaultError.FORMAT)) {
                put(changed)
                expect(reason) { store.unlock(pass) }
                assertTrue(changed.contentEquals(store.snapshot().second))
            }
            put(original)
            store.unlock(pass).use { open ->
                assertTrue(open.entries == listOf(e))
                connection.execSQL("CREATE TRIGGER vault_io BEFORE UPDATE ON vault_state BEGIN SELECT RAISE(ABORT,'simulated write failure'); END")
                assertThrows(SQLiteException::class.java) { store.save(open,emptyList()) }
                assertTrue(open.entries == listOf(e))
                val after = store.snapshot()
                assertEquals(generation,after.first)
                assertTrue(original.contentEquals(after.second))
            }
            store.unlock(pass).use { assertTrue(it.entries == listOf(e)) }
            val clear = original.toString(Charsets.ISO_8859_1)
            assertFalse(listOf(e.title,e.username,e.password,String(pass)).any(clear::contains))
        } finally { pass.fill('\u0000'); db.close() }
    }

    @Test fun migrationAndSameIdStaleWriterKeepCommittedEntry() = runBlocking(Dispatchers.IO) {
        val src = File("../../../tests/fixtures/qa-unit/android-p6-final/regression/calendar/create.db").canonicalFile
        assertTrue(src.isFile)
        val file = app.getDatabasePath("p7-impl-migration.db")
        file.parentFile!!.mkdirs()
        src.copyTo(file,overwrite=true)
        val pass = secret().toCharArray()
        val sample = VaultEntry(secret(),"虚构",secret(),secret())
        try {
            Ledger.open(app,file.name).withDb { database ->
                val store = VaultStore(Ledger(database))
                val sqlite = database.openHelper.writableDatabase
                assertEquals(EXPECTED_LEDGER_VERSION,sqlite.version)
                sqlite.query("SELECT count(*) FROM plan_items").use { it.moveToFirst(); assertEquals(3,it.getInt(0)) }
                store.create(pass).use { first ->
                    store.unlock(pass).use { stale ->
                        store.save(first,listOf(sample))
                        expect(VaultError.CONFLICT) { store.save(stale,listOf(sample.copy(title="另一个编辑"))) }
                    }
                }
            }
            Ledger.open(app,file.name).withDb { reopened ->
                VaultStore(Ledger(reopened)).unlock(pass).use { assertTrue(it.entries == listOf(sample)) }
            }
        } finally { pass.fill('\u0000') }
    }

    @Test fun vaultActivityCreatesLocksAndAuthenticatesAgain() {
        val controller = Robolectric.buildActivity(VaultActivity::class.java).setup()
        val activity = controller.get()
        val main = Shadows.shadowOf(Looper.getMainLooper())
        fun tree(view: View): List<View> = if (view is ViewGroup)
            listOf(view) + (0 until view.childCount).flatMap { tree(view.getChildAt(it)) } else listOf(view)
        fun views() = tree(activity.window.decorView)
        fun waitForText(title: String) {
            val until = System.nanoTime() + 30_000_000_000L
            while (System.nanoTime() < until) {
                main.idle()
                if (views().filterIsInstance<TextView>().any { it.text.toString() == title }) return
                Thread.sleep(10)
            }
            fail("等待状态超时 · $title")
        }
        fun click(title: String) {
            waitForText(title)
            views().filterIsInstance<Button>().single { it.text == title }.performClick()
        }
        fun input(title: String, text: String) {
            views().filterIsInstance<EditText>().single { it.contentDescription == title }.setText(text)
        }
        val credential = secret()
        try {
            waitForText("创建密码库")
            input("主密码",credential)
            input("确认主密码",credential)
            click("创建密码库")
            waitForText("密码库已解锁")
            views().single { it.contentDescription == "设置" && it.isClickable }.performClick()
            click("锁定密码库")
            waitForText("解锁密码库")
            input("主密码",secret())
            click("解锁密码库")
            waitForText(VaultError.CREDENTIAL.display)
            input("主密码",credential)
            click("解锁密码库")
            waitForText("密码库已解锁")
        } finally { controller.pause().stop().destroy(); app.ledger.db.close() }
    }
}
