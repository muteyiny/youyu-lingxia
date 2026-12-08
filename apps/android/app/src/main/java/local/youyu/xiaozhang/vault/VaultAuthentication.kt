package local.youyu.xiaozhang.vault

import java.security.MessageDigest
import javax.crypto.BadPaddingException
import javax.crypto.Cipher

internal data class DeviceBinding(val alias: String,val wrapped: ByteArray,val generation: Long,val envelope: ByteArray) {
    val iv get() = wrapped.copyOfRange(0,12)
}

internal fun VaultStore.deviceAlias(): String? =
    ledger.db.openHelper.readableDatabase.query("SELECT bioAlias FROM vault_state WHERE id=1").use {
        if (it.moveToFirst()) it.getString(0) else null
    }

internal fun VaultStore.deviceBinding(): DeviceBinding? {
    return ledger.db.openHelper.readableDatabase.query("SELECT bioAlias,bioWrap,generation,envelope FROM vault_state WHERE id=1 AND bioAlias IS NOT NULL").use {
        if (!it.moveToFirst()) return@use null
        val bytes = it.getBlob(1) ?: throw VaultFault(VaultError.FORMAT)
        if (bytes.size != 12 + 32 + 16) throw VaultFault(VaultError.FORMAT)
        DeviceBinding(it.getString(0),bytes,it.getLong(2),it.getBlob(3))
    }
}

internal fun VaultStore.requireCurrent(generation: Long, bytes: ByteArray) {
    val (version,current) = snapshot()
    if (generation != version || !bytes.contentEquals(current)) throw VaultFault(VaultError.CONFLICT)
}

// The caller holds a Room transaction and has authenticated and validated the replacement envelope.
internal fun VaultStore.replaceCredentials(generation: Long,bytes: ByteArray,replacement: ByteArray): String? {
    requireCurrent(generation,bytes)
    val previous = deviceAlias()
    ledger.db.openHelper.writableDatabase.execSQL(
        "UPDATE vault_state SET generation=generation+1,envelope=?,bioAlias=NULL,bioWrap=NULL WHERE id=1",
        arrayOf(replacement))
    return previous
}

internal fun VaultStore.replacePassword(session: VaultSession,old: CharArray,new: CharArray): String? {
    val (generation,bytes) = synchronized(session) {
        session.requireOpen()
        session.generation to session.envelope
    }
    val parsed = VaultEnvelope.parse(bytes)
    val dek = VaultEnvelope.unwrap(parsed,old)
    try {
        if (old.contentEquals(new)) throw VaultFault(VaultError.SAME_PASSWORD)
        val entries = VaultEnvelope.read(parsed,dek)
        val prefix = VaultEnvelope.rewrapMaster(parsed,new,dek)
        val replacement = VaultEnvelope.seal(prefix,dek,entries)
        return synchronized(session) {
            session.requireOpen()
            val alias = ledger.atomic { replaceCredentials(generation,bytes,replacement) }
            session.updated(replacement,entries)
            alias
        }
    } finally { dek.fill(0) }
}

private fun bioAad(envelope: ByteArray,alias: String): ByteArray =
    "YY-BIO-1".toByteArray(Charsets.US_ASCII) + VaultEnvelope.parse(envelope).masterSlot + alias.toByteArray(Charsets.UTF_8)

internal fun VaultStore.bindDevice(session: VaultSession,alias: String,generation: Long,cipher: Cipher): String? = synchronized(session) {
    session.requireOpen()
    if (session.generation != generation) throw VaultFault(VaultError.CONFLICT)
    cipher.updateAAD(bioAad(session.envelope,alias))
    val wrapped = cipher.iv + cipher.doFinal(session.key)
    val previous = ledger.atomic {
        requireCurrent(generation,session.envelope)
        val previousAlias = deviceAlias()
        ledger.db.openHelper.writableDatabase.execSQL("UPDATE vault_state SET bioAlias=?,bioWrap=?,generation=generation+1 WHERE id=1",arrayOf(alias,wrapped))
        previousAlias
    }
    session.generation++
    previous
}

internal fun VaultStore.unlockDevice(binding: DeviceBinding, cipher: Cipher): VaultSession {
    cipher.updateAAD(bioAad(binding.envelope,binding.alias))
    val key = try { cipher.doFinal(binding.wrapped,12,binding.wrapped.size-12) }
        catch (e: BadPaddingException) { throw VaultFault(VaultError.INTEGRITY) }
    try {
        if (key.size != 32) throw VaultFault(VaultError.INTEGRITY)
        val entries = VaultEnvelope.read(VaultEnvelope.parse(binding.envelope),key)
        return ledger.atomic {
            requireCurrent(binding.generation,binding.envelope)
            val live = deviceBinding() ?: throw VaultFault(VaultError.CONFLICT)
            if (binding.alias != live.alias || !MessageDigest.isEqual(binding.wrapped,live.wrapped))
                throw VaultFault(VaultError.CONFLICT)
            ledger.vaultAccess.track(VaultSession(binding.generation,binding.envelope,key.copyOf(),entries))
        }
    } finally { key.fill(0) }
}

internal fun VaultStore.removeInvalidBinding(binding: DeviceBinding): Boolean {
    val sql = "UPDATE vault_state SET bioAlias=NULL,bioWrap=NULL,generation=generation+1 " +
        "WHERE id=1 AND bioAlias=? AND bioWrap=? AND generation=?"
    return ledger.db.openHelper.writableDatabase.compileStatement(sql).use {
        it.bindString(1,binding.alias)
        it.bindBlob(2,binding.wrapped)
        it.bindLong(3,binding.generation)
        it.executeUpdateDelete() == 1
    }
}
