package local.youyu.xiaozhang.vault

import android.app.Activity
import android.database.sqlite.SQLiteException
import android.os.Looper
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import local.youyu.xiaozhang.YouyuApplication
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

class AuthTestApplication : YouyuApplication() {
    val hardware = HostCryptoPrompt()
    override fun vaultBiometrics(activity: Activity): VaultBiometrics = hardware
}

/** Only the hardware keystore and OS consent dialog are replaced. The store uses real cipher output. */
class HostCryptoPrompt : VaultBiometrics {
    private val keys = mutableMapOf<String, SecretKey>()
    data class Request(val cipher: Cipher, val answer: (BioResult) -> Unit)
    @Volatile var pending: Request? = null
    @Volatile var invalidated = false
    @Volatile var cancelledRequests = 0
    override fun encrypt(alias: String): Cipher {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        keys[alias] = key
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
    }
    override fun decrypt(alias: String, iv: ByteArray): Cipher {
        if (invalidated) throw KeyPermanentlyInvalidatedException()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, keys.getValue(alias), GCMParameterSpec(128, iv)) }
    }
    override fun authenticate(cipher: Cipher, onResult: (BioResult) -> Unit): () -> Unit {
        val request = Request(cipher, onResult)
        pending = request
        return {
            if (pending === request) pending = null
            cancelledRequests++
        }
    }
    fun take(): Request {
        val captured = checkNotNull(pending)
        pending = null
        return captured
    }
    override fun delete(alias: String) { keys.remove(alias) }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = AuthTestApplication::class, sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class VaultAuthTest {
    private val app get() = RuntimeEnvironment.getApplication() as AuthTestApplication
    private val store get() = VaultStore(app.ledger)
    private fun value() = UUID.randomUUID().toString()
    private fun sample() = VaultEntry(value(), "虚构项目", value(), value())
    private fun <T> disk(action: () -> T): T {
        val task = FutureTask(Callable { action() })
        Thread(task).start()
        return task.get()
    }
    private fun seed(master: String): VaultEntry = disk {
        val entry = sample()
        store.create(master.toCharArray()).use { store.save(it, listOf(entry)) }
        entry
    }
    private fun waitFor(label: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 20_000_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        fail("Missing expected state: " + label)
    }
    private fun descendants(v: View): List<View> {
        if (v !is ViewGroup) return listOf(v)
        return listOf(v) + (0 until v.childCount).flatMap { descendants(v.getChildAt(it)) }
    }
    private fun activityCase(block: Page.() -> Unit) {
        val control = Robolectric.buildActivity(VaultActivity::class.java).setup()
        try {
            Page(control.get(), { control.pause().stop(); control.restart().start().resume().visible() }).block()
        } finally { control.pause().stop().destroy() }
    }
    private inner class Page(val activity: VaultActivity, val backgroundAndReturn: () -> Unit) {
        fun nodes() = descendants(activity.window.decorView)
        fun shows(label: String) = nodes().filterIsInstance<TextView>().any { it.text.toString() == label }
        fun expect(label: String) = waitFor(label) { shows(label) }
        fun click(label: String) {
            expect(label)
            nodes().filterIsInstance<Button>().single { it.text.toString() == label }.performClick()
        }
        fun field(label: String, input: String) {
            nodes().filterIsInstance<EditText>().single { it.contentDescription == label }.setText(input)
        }
        fun unlock(master: String) {
            expect("解锁密码库")
            field("主密码", master)
            click("解锁密码库")
        }
        fun startBinding(label: String): HostCryptoPrompt.Request {
            click(label)
            waitFor("system prompt") { app.hardware.pending != null }
            return app.hardware.take()
        }
        fun bind() {
            val request = startBinding("启用生物识别")
            request.answer(BioResult.Success(request.cipher))
            expect("重新绑定生物识别")
        }
    }
    private fun bindingAlias(): String? = disk {
        app.ledger.db.openHelper.writableDatabase.query("SELECT bioAlias FROM vault_state WHERE id=1").use {
            assertTrue(it.moveToFirst())
            it.getString(0)
        }
    }

    @Test fun nonemptyVaultChangesMasterFromOfficialScreenAndReopensWithNewCredential() {
        val old = value()
        val replacement = value()
        val entry = seed(old)
        try {
            activityCase {
                unlock(old)
                bind()
                assertNotNull(bindingAlias())
                click("更改主密码")
                field("当前主密码", value())
                field("新主密码", replacement)
                field("确认新主密码", replacement)
                click("保存新主密码")
                expect(VaultError.CREDENTIAL.display)
                field("当前主密码", old)
                field("新主密码", replacement)
                field("确认新主密码", replacement)
                click("保存新主密码")
                expect("启用生物识别")
                assertNull(bindingAlias())
                click("锁定密码库")
                unlock(old)
                expect(VaultError.CREDENTIAL.display)
                unlock(replacement)
                expect("密码库已解锁")
            }
            disk {
                store.unlock(replacement.toCharArray()).use { assertTrue(it.entries == listOf(entry)) }
            }
        } finally { app.ledger.db.close() }
    }

    @Test fun cancelledRebindPreservesOriginalBindingAndInvalidationReturnsToMaster() {
        val master = value()
        val entry = seed(master)
        try {
            activityCase {
                unlock(master)
                bind()
                val first = bindingAlias()
                assertNotNull(first)
                val second = startBinding("重新绑定生物识别")
                second.answer(BioResult.Cancelled)
                expect("已取消生物识别，可使用主密码")
                assertTrue(first == bindingAlias())
                click("锁定密码库")
                val failed = startBinding("生物识别解锁")
                failed.answer(BioResult.Cancelled)
                expect("已取消生物识别，可使用主密码")
                assertFalse(shows("密码库已解锁"))
                val accepted = startBinding("生物识别解锁")
                accepted.answer(BioResult.Success(accepted.cipher))
                expect("密码库已解锁")
                click("锁定密码库")
                expect("生物识别解锁")
                app.hardware.invalidated = true
                click("生物识别解锁")
                expect("生物识别绑定已失效，请使用主密码")
                assertNull(bindingAlias())
                unlock(master)
                expect("密码库已解锁")
            }
            disk { store.unlock(master.toCharArray()).use { assertTrue(it.entries == listOf(entry)) } }
        } finally { app.ledger.db.close() }
    }

    @Test fun lateBiometricSuccessAfterBackgroundDoesNotUnlockOrReplaceBinding() {
        val master = value()
        seed(master)
        try {
            activityCase {
                unlock(master)
                bind()
                val first = bindingAlias()
                click("锁定密码库")
                val delayed = startBinding("生物识别解锁")
                backgroundAndReturn()
                expect("解锁密码库")
                delayed.answer(BioResult.Success(delayed.cipher))
                shadowOf(Looper.getMainLooper()).idle()
                assertFalse(shows("密码库已解锁"))
                assertTrue(app.hardware.cancelledRequests > 0)
                assertTrue(first == bindingAlias())
                unlock(value())
                expect(VaultError.CREDENTIAL.display)
                unlock(master)
                expect("密码库已解锁")
            }
        } finally { app.ledger.db.close() }
    }

    @Test fun failedRotationKeepsSameBytesAndOldCredentialThenStaleSessionCannotOverwrite() = disk {
        val old = value().toCharArray()
        val replacement = value().toCharArray()
        val entry = sample()
        try {
            store.create(old).use { store.save(it, listOf(entry)) }
            val (beforeGeneration, before) = store.snapshot()
            val sql = app.ledger.db.openHelper.writableDatabase
            store.unlock(old).use { open ->
                sql.execSQL("CREATE TRIGGER fail_rotation BEFORE UPDATE ON vault_state BEGIN SELECT RAISE(ABORT,'fixture write failure'); END")
                try { assertThrows(SQLiteException::class.java) { store.changePassword(open, old, replacement) } }
                finally { sql.execSQL("DROP TRIGGER fail_rotation") }
                val (afterGeneration, after) = store.snapshot()
                assertEquals(beforeGeneration, afterGeneration)
                assertTrue(before.contentEquals(after))
                assertTrue(open.entries == listOf(entry))
                store.unlock(old).use { stale ->
                    store.changePassword(open, old, replacement)
                    val conflict = assertThrows(VaultFault::class.java) { store.save(stale, emptyList()) }
                    assertEquals(VaultError.CONFLICT, conflict.reason)
                }
            }
            val wrong = assertThrows(VaultFault::class.java) { store.unlock(old) }
            assertEquals(VaultError.CREDENTIAL, wrong.reason)
            store.unlock(replacement).use { assertTrue(it.entries == listOf(entry)) }
        } finally {
            old.fill('\u0000')
            replacement.fill('\u0000')
            app.ledger.db.close()
        }
    }
}
