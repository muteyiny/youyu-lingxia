package local.youyu.xiaozhang.vault

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import local.youyu.xiaozhang.store.Ledger

val MIGRATION_20_21 = object : Migration(20,21) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS vault_state (id INTEGER NOT NULL PRIMARY KEY, generation INTEGER NOT NULL, envelope BLOB NOT NULL, bioAlias TEXT, bioWrap BLOB)")
    }
}

internal class VaultAccess {
    private val sessions = java.util.WeakHashMap<VaultSession,Unit>()
    val onReplacement = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()

    @Synchronized fun track(session: VaultSession): VaultSession { sessions[session] = Unit; return session }
    fun replaced() {
        val previous = synchronized(this) { sessions.keys.toList().also { sessions.clear() } }
        previous.forEach { it.revoke() }
        onReplacement.forEach { it() }
    }
}

class VaultSession internal constructor(
    internal var generation: Long,
    internal var envelope: ByteArray,
    internal val key: ByteArray,
    entries: List<VaultEntry>
) : AutoCloseable {
    @Volatile internal var closed = false
    private var closeReason = VaultError.LOCKED
    private var contents = entries.toList()
    val entries: List<VaultEntry> get() = synchronized(this) {
        requireOpen()
        contents.toList()
    }
    internal fun requireOpen() { if (closed) throw VaultFault(closeReason) }
    internal fun updated(bytes: ByteArray, records: List<VaultEntry>) {
        generation++
        envelope = bytes
        contents = records.toList()
    }
    internal fun revoke() = synchronized(this) { closeReason = VaultError.CONFLICT; close() }
    override fun close() = synchronized(this) {
        closed = true
        key.fill(0)
        contents = emptyList()
    }
}

class VaultStore(internal val ledger: Ledger) {
    private val db get() = ledger.db.openHelper.writableDatabase

    fun changePassword(session: VaultSession,current: CharArray,replacement: CharArray): String? = replacePassword(session,current,replacement)

    // A local rollback to "no vault" keeps the monotonically advancing storage revision.
    // A positive revision with damaged / zero-length ciphertext is still an existing vault.
    private val occupied = "id=1 AND NOT(generation<0 AND length(envelope)=0 AND bioAlias IS NULL AND bioWrap IS NULL)"
    fun exists() = db.query("SELECT 1 FROM vault_state WHERE " + occupied).use { it.moveToFirst() }

    // Caller holds the ledger transaction. Device keys and their wrapping records never cross devices.
    internal fun installPortable(bytes: ByteArray?): Long {
        val previous = db.query("SELECT generation FROM vault_state WHERE id=1").use { if (it.moveToFirst()) it.getLong(0) else null }
        if (bytes == null && !exists()) return previous ?: 0L
        val prior = previous ?: 0L
        val next = Math.addExact(if (prior < 0) Math.negateExact(prior) else prior,1L)
        val revision = if (bytes == null) -next else next
        val values = arrayOf(revision,bytes ?: ByteArray(0))
        if (previous == null) db.execSQL("INSERT INTO vault_state(id,generation,envelope) VALUES(1,?,?)",values)
        else db.execSQL("UPDATE vault_state SET generation=?,envelope=?,bioAlias=NULL,bioWrap=NULL WHERE id=1",values)
        return revision
    }

    internal fun snapshot(): Pair<Long,ByteArray> = db.query("SELECT generation, envelope FROM vault_state WHERE " + occupied).use {
        if (!it.moveToFirst()) throw VaultFault(VaultError.CONFLICT)
        it.getLong(0) to it.getBlob(1)
    }

    fun create(password: CharArray): VaultSession {
        VaultEnvelope.checkNewPassword(password)
        val dek = VaultEnvelope.randomBytes(32)
        try {
            val prefix = VaultEnvelope.initialPrefix(password,dek)
            val bytes = VaultEnvelope.seal(prefix,dek,emptyList())
            return ledger.atomic {
                if (exists()) throw VaultFault(VaultError.CONFLICT)
                ledger.vaultAccess.track(VaultSession(installPortable(bytes),bytes,dek.copyOf(),emptyList()))
            }
        } finally { dek.fill(0) }
    }

    fun unlock(password: CharArray): VaultSession {
        val (generation,bytes) = snapshot()
        val parsed = VaultEnvelope.parse(bytes)
        val dek = VaultEnvelope.unwrap(parsed,password)
        try {
            val entries = VaultEnvelope.read(parsed,dek)
            return ledger.atomic {
                requireCurrent(generation,bytes)
                ledger.vaultAccess.track(VaultSession(generation,bytes,dek.copyOf(),entries))
            }
        } finally { dek.fill(0) }
    }

    fun save(session: VaultSession, entries: List<VaultEntry>) {
        saveWhen(session,entries) { true }
    }

    internal fun saveWhen(session: VaultSession,entries: List<VaultEntry>,eligible: () -> Boolean): Boolean = synchronized(session) {
        session.requireOpen()
        val prefix = VaultEnvelope.parse(session.envelope).prefix
        val bytes = VaultEnvelope.seal(prefix,session.key,entries)
        val written = ledger.atomic {
            requireCurrent(session.generation,session.envelope)
            if (!eligible()) return@atomic false
            db.execSQL("UPDATE vault_state SET generation=generation+1,envelope=? WHERE id=1",arrayOf(bytes))
            true
        }
        if (written) session.updated(bytes,entries)
        written
    }
}

internal fun VaultStore.saveEntry(current: VaultSession,original: VaultEntry?,draft: VaultEntry) = synchronized(current) {
    val entries = current.entries
    val existing = entries.singleOrNull { it.id == draft.id }
    if (existing != original || existing?.deletedAt != null) throw VaultFault(VaultError.CONFLICT)
    val updated = if (existing == null) entries + draft else entries.map { if (it.id == draft.id) draft else it }
    save(current,updated)
}
