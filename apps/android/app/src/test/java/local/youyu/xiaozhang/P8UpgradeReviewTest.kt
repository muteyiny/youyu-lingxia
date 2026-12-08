package local.youyu.xiaozhang

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.UUID
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.vault.VaultEntry
import local.youyu.xiaozhang.vault.VaultEnvelope
import local.youyu.xiaozhang.vault.VaultStore
import org.json.JSONObject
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
class P8UpgradeReviewTest {
    @Test fun room22UpgradePreservesExistingAccountPlanVaultAndCheckpoint() = onDisk {
        val ctx: Context = RuntimeEnvironment.getApplication()
        val name = "existing-v43.db"
        val target = ctx.getDatabasePath(name)
        target.parentFile!!.mkdirs()
        val fixture = File("../../../tests/fixtures/p8/room22-host.db.gz")
        GZIPInputStream(fixture.inputStream()).use { input -> target.outputStream().use { input.copyTo(it) } }
        val password = UUID.randomUUID().toString().toCharArray()
        val entry = VaultEntry(UUID.randomUUID().toString(), "升级测试", UUID.randomUUID().toString(), UUID.randomUUID().toString())
        val dataKey = VaultEnvelope.randomBytes(32)
        val envelope = try { VaultEnvelope.seal(VaultEnvelope.initialPrefix(password, dataKey), dataKey, listOf(entry)) }
            finally { dataKey.fill(0) }
        val deviceKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val expectedPoint = JSONObject().put("checkpoint", UUID.randomUUID().toString())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, deviceKey) }
        val sealedPoint = cipher.iv + cipher.doFinal(expectedPoint.toString().toByteArray(Charsets.UTF_8))
        try {
            SQLiteDatabase.openDatabase(target.path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
                assertEquals(22, old.version)
                old.execSQL("INSERT INTO accounts(id,name,kind,tail,anchorCents,anchorAt) VALUES('cash','测试账户','现金','',10000,0)")
                old.execSQL("INSERT INTO tickets(id) VALUES('bill')")
                old.execSQL("""INSERT INTO revisions(ticketId,version,parentVersion,bookId,direction,categoryId,accountId,cents,occurredAt,day,merchant,memo,modifiedAt)
                    SELECT 'bill',1,0,'daily','EXPENSE',id,'cash',300,1,'2026-11-20','测试','',1
                    FROM categories WHERE bookId='daily' AND direction='EXPENSE' ORDER BY id LIMIT 1""")
                old.execSQL("INSERT INTO impacts(ticketId,accountId,delta,occurredAt) VALUES('bill','cash',-300,1)")
                old.execSQL("INSERT INTO vault_state(id,generation,envelope) VALUES(1,2,?)", arrayOf(envelope))
                old.execSQL("INSERT INTO local_recovery_point(id,sealed) VALUES(1,?)", arrayOf(sealedPoint))
            }
            val priorPreference = ctx.getSharedPreferences("appearance", Context.MODE_PRIVATE)
            assertTrue(priorPreference.edit().putString("mode", "Dark").commit())
            repeat(2) { opening ->
                val store = Ledger(Ledger.open(ctx, name))
                try {
                    val view = store.view()
                    assertEquals(EXPECTED_LEDGER_VERSION, store.db.openHelper.writableDatabase.version)
                    assertEquals(9_700L, view.balances.getValue("cash"))
                    assertEquals(300L, view.entries.single().cents)
                    assertFalse(store.dao.ticket("bill").purged)
                    assertEquals(if (opening == 0) "Dark" else "Light", view.preferences.appearance)
                    assertEquals(opening != 0, view.preferences.reduceMotion)
                    store.db.openHelper.readableDatabase.query("SELECT count(*) FROM plan_items").use {
                        assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0))
                    }
                    VaultStore(store).unlock(password).use { assertTrue(it.entries.single() == entry) }
                    val point = RecoveryCopy(ctx, store) { deviceKey }
                    assertEquals(expectedPoint.toString(), point.read().toString())
                    if (opening == 0) store.atomic { PortableSettings("Light", true).save(store) }
                } finally { store.db.close() }
            }
        } finally { password.fill('\u0000') }
    }
}
