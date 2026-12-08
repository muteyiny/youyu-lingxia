package local.youyu.xiaozhang.vault

import android.database.sqlite.SQLiteException
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import java.io.File
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.LedgerBackup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(application = YouyuApplication::class, sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class VaultRecoveryTest {
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private val store get() = VaultStore(app.ledger)
    private fun random() = UUID.randomUUID().toString()
    private fun <T> disk(work: () -> T): T {
        val future = FutureTask(Callable { work() })
        Thread(future).start()
        return future.get()
    }
    private fun tree(root: View): List<View> = if (root is ViewGroup) {
        listOf(root) + (0 until root.childCount).flatMap { tree(root.getChildAt(it)) }
    } else listOf(root)

    private class Page(val controls: () -> List<View>) {
        private fun waitFor(description: String, predicate: () -> Boolean) {
            val end = System.nanoTime() + 30_000_000_000L
            while (System.nanoTime() < end) {
                shadowOf(Looper.getMainLooper()).idle()
                if (predicate()) return
                Thread.sleep(12)
            }
            throw AssertionError("Missing " + description)
        }
        fun shows(text: String) = controls().filterIsInstance<TextView>().any { it.text.toString() == text }
        fun text(label: String) = waitFor(label) { shows(label) }
        fun click(label: String) {
            waitFor(label) { controls().filterIsInstance<Button>().any { it.text.toString() == label } }
            controls().filterIsInstance<Button>().single { it.text.toString() == label }.performClick()
        }
        fun input(label: String, value: String) {
            waitFor(label) { controls().filterIsInstance<EditText>().any { it.contentDescription == label } }
            controls().filterIsInstance<EditText>().single { it.contentDescription == label }.setText(value)
        }
        fun shownCode(): String = controls().filterIsInstance<TextView>().single { it.contentDescription == "新恢复码" }.text.toString()
        fun unlock(master: String) {
            input("主密码",master)
            click("解锁密码库")
        }
        fun enterReset(code: String, newMaster: String) {
            input("恢复码",code)
            input("新主密码",newMaster)
            input("确认新主密码",newMaster)
            click("重设主密码")
        }
    }

    private fun expectVaultFault(operation: () -> Unit) = assertThrows(VaultFault::class.java, operation)
    private fun checkRawStorage(markers: List<String>) {
        val sqlite = app.ledger.db.openHelper.writableDatabase
        val file = File(requireNotNull(sqlite.path))
        val manifest = LedgerBackup.manifest(app.ledger).toString()
        val dbFiles = listOf(file, File(file.path+"-wal"), File(file.path+"-journal")).filter { it.isFile }
        assertTrue(dbFiles.isNotEmpty())
        for (marker in markers) assertFalse("ordinary manifest plaintext", manifest.contains(marker))
        for (f in dbFiles) {
            val bytes = f.readBytes().toString(Charsets.ISO_8859_1)
            for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE)) {
                for (marker in markers) {
                    val encoded = marker.toByteArray(charset).toString(Charsets.ISO_8859_1)
                    assertFalse("database plaintext",bytes.contains(encoded))
                }
            }
        }
    }

    @Test fun formalConfirmationRotationCancelOldAndConsumedRecoveryCode() {
        val master = random()
        val newMaster = random()
        val entry = VaultEntry(random(),random(),random(),random())
        disk {
            app.ledger.initialize()
            store.create(master.toCharArray()).use { store.save(it,listOf(entry)) }
        }
        val control = Robolectric.buildActivity(VaultActivity::class.java).setup()
        val ui = Page { tree(control.get().window.decorView) }
        try {
            ui.click("使用恢复码")
            ui.text("尚未设置恢复码，请使用主密码")
            ui.unlock(master)
            ui.click("生成恢复码")
            val first = ui.shownCode()
            val before = disk { store.snapshot().second }
            ui.input("核对恢复码", random())
            ui.click("确认已保存恢复码")
            ui.text("恢复码核对不一致")
            assertTrue(before.contentEquals(disk { store.snapshot().second }))
            ui.input("核对恢复码",first)
            ui.click("确认已保存恢复码")
            ui.text("恢复码已启用")
            ui.click("更换恢复码")
            val cancelled = ui.shownCode()
            assertFalse(first == cancelled)
            ui.click("取消")
            ui.text("密码库已解锁")
            disk {
                val bytes = store.snapshot().second
                VaultRecovery.verifyPortable(bytes,first.toCharArray(),true)
                expectVaultFault { VaultRecovery.verifyPortable(bytes,cancelled.toCharArray(),true) }
            }
            ui.click("更换恢复码")
            val second = ui.shownCode()
            assertFalse(second == first || second == cancelled)
            ui.input("核对恢复码",second)
            ui.click("确认已保存恢复码")
            ui.text("恢复码已启用")
            ui.click("锁定密码库")
            ui.click("使用恢复码")
            ui.enterReset(first,newMaster)
            ui.text(VaultError.CREDENTIAL.display)
            ui.enterReset(second,newMaster)
            ui.text("主密码已重设，请使用新主密码解锁")
            ui.unlock(master)
            ui.text(VaultError.CREDENTIAL.display)
            ui.unlock(newMaster)
            ui.text("密码库已解锁")
            disk {
                val bytes = store.snapshot().second
                expectVaultFault { VaultRecovery.verifyPortable(bytes,second.toCharArray(),true) }
                store.unlock(newMaster.toCharArray()).use { assertTrue(it.entries == listOf(entry)) }
                checkRawStorage(listOf(master,newMaster,entry.username,entry.password,first,second,first.replace("-",""),second.replace("-","")))
            }
        } finally { control.pause().stop().destroy(); app.ledger.db.close() }
    }

    @Test fun failedWritesKeepPreviousCredentialsAndStaleSessionCannotInstallCode() = disk {
        val master = random().toCharArray()
        val replacement = random().toCharArray()
        val first = VaultRecovery.generate()
        val second = VaultRecovery.generate()
        val entry = VaultEntry(random(),random(),random(),random())
        val sql = app.ledger.db.openHelper.writableDatabase
        try {
            store.create(master).use { open ->
                store.save(open,listOf(entry))
                store.setRecovery(open,first,first.copyOf())
                val hardware = HostCryptoPrompt()
                val alias = BIO_ALIAS_PREFIX + random()
                store.bindDevice(open,alias,open.generation,hardware.encrypt(alias))
                val (revision,original) = store.snapshot()
                val inactive = expectVaultFault { store.resetWithRecovery(first,replacement) { false } }
                assertEquals(VaultError.LOCKED,inactive.reason)
                assertTrue(original.contentEquals(store.snapshot().second))
                sql.execSQL("CREATE TRIGGER deny_recovery BEFORE UPDATE ON vault_state BEGIN SELECT RAISE(ABORT,'injected storage failure'); END")
                try {
                    assertThrows(SQLiteException::class.java) { store.setRecovery(open,second,second.copyOf()) }
                    assertThrows(SQLiteException::class.java) { store.resetWithRecovery(first,replacement) }
                } finally { sql.execSQL("DROP TRIGGER deny_recovery") }
                val (afterRevision,after) = store.snapshot()
                assertTrue(store.deviceAlias() == alias)
                assertEquals(revision,afterRevision)
                assertTrue(original.contentEquals(after))
                VaultRecovery.verifyPortable(after,first,true)
                expectVaultFault { VaultRecovery.verifyPortable(after,second,true) }
                store.unlock(master).use { assertTrue(it.entries == listOf(entry)) }
                store.unlock(master).use { stale ->
                    store.setRecovery(open,second,second.copyOf())
                    val error = expectVaultFault { store.setRecovery(stale,first,first.copyOf()) }
                    assertEquals(VaultError.CONFLICT,error.reason)
                }
            }
            assertNotNull(store.resetWithRecovery(second,replacement))
            assertNull(store.deviceAlias())
            store.unlock(replacement).use { assertTrue(it.entries == listOf(entry)) }
        } finally { master.fill('\u0000'); replacement.fill('\u0000'); first.fill('\u0000'); second.fill('\u0000'); app.ledger.db.close() }
    }

    @Test fun splicedRecoverySlotAndCorruptBodyRejectedThroughBothCredentials() = disk {
        val master = random().toCharArray()
        val one = VaultRecovery.generate()
        val two = VaultRecovery.generate()
        val entry = VaultEntry(random(),random(),random(),random())
        try {
            store.create(master).use { session ->
                store.save(session,listOf(entry))
                store.setRecovery(session,one,one.copyOf())
                val older = store.snapshot().second
                store.setRecovery(session,two,two.copyOf())
                val current = store.snapshot().second
                val prefix = VaultEnvelope.parse(older).prefix.size
                val splice = older.copyOfRange(0,prefix) + current.copyOfRange(prefix,current.size)
                val corrupt = current.copyOf().also { it[it.lastIndex]=(it.last().toInt() xor 1).toByte() }
                for ((bytes,code) in listOf(splice to one, corrupt to two)) {
                    assertEquals(VaultError.INTEGRITY,expectVaultFault { VaultRecovery.verifyPortable(bytes,code,true) }.reason)
                    assertEquals(VaultError.INTEGRITY,expectVaultFault { VaultRecovery.verifyPortable(bytes,master,false) }.reason)
                }
                VaultRecovery.verifyPortable(current,two,true)
                expectVaultFault { VaultRecovery.verifyPortable(current,one,true) }
                assertTrue(current.contentEquals(store.snapshot().second))
                store.unlock(master).use { assertTrue(it.entries.single() == entry) }
            }
        } finally { master.fill('\u0000'); one.fill('\u0000'); two.fill('\u0000'); app.ledger.db.close() }
    }

    @Test fun backgroundBeforeConfirmationClearsDisplayedCodeAndKeepsVaultLocked() {
        val master=random()
        disk { store.create(master.toCharArray()).close() }
        val control=Robolectric.buildActivity(VaultActivity::class.java).setup()
        val ui=Page { tree(control.get().window.decorView) }
        try {
            ui.unlock(master)
            ui.click("生成恢复码")
            val provisional=ui.shownCode()
            ui.input("核对恢复码",provisional)
            val shown=ui.controls().filterIsInstance<TextView>().single { it.contentDescription=="新恢复码" }
            control.pause().stop()
            assertTrue(shown.text.isNullOrEmpty())
            control.restart().start().resume().visible()
            ui.text("解锁密码库")
            assertFalse(ui.shows("密码库已解锁"))
            ui.unlock(master)
            ui.text("密码库已解锁")
            disk {
                val raw=store.snapshot().second
                expectVaultFault { VaultRecovery.verifyPortable(raw,provisional.toCharArray(),true) }
                VaultRecovery.verifyPortable(raw,master.toCharArray(),false)
            }
        } finally { control.pause().stop().destroy(); app.ledger.db.close() }
    }
}
