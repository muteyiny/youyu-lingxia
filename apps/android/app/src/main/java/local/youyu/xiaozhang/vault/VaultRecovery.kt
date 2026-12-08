package local.youyu.xiaozhang.vault

import java.security.MessageDigest
import javax.crypto.BadPaddingException
import javax.crypto.Cipher

object VaultRecovery {
    private const val KEY_SIZE = 32
    private const val DIGITS = "0123456789ABCDEF"

    fun generate(): CharArray {
        val key = VaultEnvelope.randomBytes(KEY_SIZE)
        try {
            val code = CharArray(71)
            var dest = 0
            key.forEachIndexed { i, b ->
                if (i != 0 && i % 4 == 0) code[dest++] = '-'
                val n = b.toInt() and 255
                code[dest++] = DIGITS[n ushr 4]
                code[dest++] = DIGITS[n and 15]
            }
            return code
        } finally { key.fill(0) }
    }

    // Accept the printed groups or the same 64 ASCII hexadecimal digits without separators.
    private fun decode(code: CharArray): ByteArray {
        if (code.size != 64 && code.size != 71) throw VaultFault(VaultError.RECOVERY_INPUT)
        val key = ByteArray(KEY_SIZE)
        var cursor = 0
        var complete = false
        fun nibble(): Int {
            return when (val c = code[cursor++]) {
                in '0'..'9' -> c - '0'
                in 'A'..'F' -> c - 'A' + 10
                in 'a'..'f' -> c - 'a' + 10
                else -> throw VaultFault(VaultError.RECOVERY_INPUT)
            }
        }
        try {
            for (i in key.indices) {
                if (code.size == 71 && i != 0 && i % 4 == 0 && code[cursor++] != '-')
                    throw VaultFault(VaultError.RECOVERY_INPUT)
                key[i] = ((nibble() shl 4) or nibble()).toByte()
            }
            complete = true
            return key
        } finally { if (!complete) key.fill(0) }
    }

    internal fun prefix(parsed: VaultEnvelope.Parsed,generated: CharArray,confirmation: CharArray,dek: ByteArray): ByteArray {
        val key = decode(generated)
        try {
            val confirmed = try { decode(confirmation) } catch (e: VaultFault) { throw VaultFault(VaultError.RECOVERY_CONFIRM) }
            try {
                if (!MessageDigest.isEqual(key,confirmed)) throw VaultFault(VaultError.RECOVERY_CONFIRM)
            } finally { confirmed.fill(0) }
            val iv = VaultEnvelope.randomBytes(12)
            val slot = VaultEnvelope.crypt(Cipher.ENCRYPT_MODE,key,iv,parsed.identity + byteArrayOf(2) + iv,dek)
            return parsed.masterSlot + byteArrayOf(1) + iv + slot
        } finally { key.fill(0) }
    }

    internal fun unwrap(parsed: VaultEnvelope.Parsed,code: CharArray): ByteArray {
        if (!parsed.hasRecovery) throw VaultFault(VaultError.NO_RECOVERY)
        val key = decode(code)
        try {
            val slot = parsed.recoverySlot
            val iv = slot.copyOfRange(1,13)
            return VaultEnvelope.crypt(Cipher.DECRYPT_MODE,key,iv,parsed.identity + byteArrayOf(2) + iv,
                slot.copyOfRange(13,slot.size))
        } catch (e: BadPaddingException) { throw VaultFault(VaultError.CREDENTIAL) }
        finally { key.fill(0) }
    }

    fun verifyPortable(bytes: ByteArray,credential: CharArray,useRecovery: Boolean) {
        val parsed = VaultEnvelope.parse(bytes)
        val key = if (useRecovery) unwrap(parsed,credential) else VaultEnvelope.unwrap(parsed,credential)
        try { VaultEnvelope.read(parsed,key) } finally { key.fill(0) }
    }
}

fun VaultStore.setRecovery(session: VaultSession,generated: CharArray,confirmation: CharArray) = synchronized(session) {
    session.requireOpen()
    val parsed = VaultEnvelope.parse(session.envelope)
    val prefix = VaultRecovery.prefix(parsed,generated,confirmation,session.key)
    val entries = session.entries
    val bytes = VaultEnvelope.seal(prefix,session.key,entries)
    ledger.atomic {
        requireCurrent(session.generation,session.envelope)
        ledger.db.openHelper.writableDatabase.execSQL("UPDATE vault_state SET generation=generation+1,envelope=? WHERE id=1",arrayOf(bytes))
    }
    session.updated(bytes,entries)
}

// Consumption of the recovery slot and revocation of device authentication share the password-change transaction.
fun VaultStore.resetWithRecovery(code: CharArray,newPassword: CharArray,active: () -> Boolean = { true }): String? {
    val (generation,bytes) = snapshot()
    val parsed = VaultEnvelope.parse(bytes)
    val dek = VaultRecovery.unwrap(parsed,code)
    try {
        val entries = VaultEnvelope.read(parsed,dek)
        VaultEnvelope.checkNewPassword(newPassword)
        val master = VaultEnvelope.passwordPrefix(parsed.identity,newPassword,dek)
        val updated = VaultEnvelope.seal(master + byteArrayOf(0),dek,entries)
        return ledger.atomic {
            if (!active()) throw VaultFault(VaultError.LOCKED)
            replaceCredentials(generation,bytes,updated)
        }
    } finally { dek.fill(0) }
}
