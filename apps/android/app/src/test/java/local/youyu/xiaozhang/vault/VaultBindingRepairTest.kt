package local.youyu.xiaozhang.vault

import java.util.UUID
import java.util.concurrent.FutureTask
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(application = AuthTestApplication::class, sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class VaultBindingRepairTest {
    @Test fun oldInvalidationCannotRemoveCurrentBindingAndLiveCipherStillOpensEntry() {
        val app = RuntimeEnvironment.getApplication() as AuthTestApplication
        val test = FutureTask {
            val store = VaultStore(app.ledger)
            val master = UUID.randomUUID().toString().toCharArray()
            val entry = VaultEntry(UUID.randomUUID().toString(), "虚构", "核对", UUID.randomUUID().toString())
            try {
                store.create(master).use { session ->
                    store.save(session,listOf(entry))
                    val firstAlias = BIO_ALIAS_PREFIX + UUID.randomUUID()
                    store.bindDevice(session,firstAlias,session.generation,app.hardware.encrypt(firstAlias))
                    val first = requireNotNull(store.deviceBinding())
                    // Saving a new entry advances the generation while keeping the exact same alias and wrapper.
                    val added = entry.copy(id=UUID.randomUUID().toString(), title="第二项")
                    val entries = listOf(entry,added)
                    store.save(session,entries)
                    assertFalse(store.removeInvalidBinding(first))
                    val sameAlias = requireNotNull(store.deviceBinding())
                    assertTrue(sameAlias.alias == firstAlias && sameAlias.wrapped.contentEquals(first.wrapped))
                    assertTrue(sameAlias.generation > first.generation)
                    val secondAlias = BIO_ALIAS_PREFIX + UUID.randomUUID()
                    store.bindDevice(session,secondAlias,session.generation,app.hardware.encrypt(secondAlias))
                    val live = requireNotNull(store.deviceBinding())
                    assertFalse(store.removeInvalidBinding(first))
                    val reread = requireNotNull(store.deviceBinding())
                    assertTrue(live.generation == reread.generation && secondAlias == reread.alias)
                    assertTrue(live.wrapped.contentEquals(reread.wrapped))
                    store.unlockDevice(reread,app.hardware.decrypt(reread.alias,reread.iv)).use { assertTrue(it.entries == entries) }
                    assertTrue(store.removeInvalidBinding(live))
                    assertNull(store.deviceBinding())
                    store.unlock(master).use { assertTrue(it.entries == entries) }
                }
            } finally { master.fill('\u0000'); app.ledger.db.close() }
        }
        Thread(test).start()
        test.get()
    }
}
