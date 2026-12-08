package local.youyu.xiaozhang.store

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import local.youyu.xiaozhang.YouyuApplication

internal val MIGRATION_21_22 = object : Migration(21,22) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS local_recovery_point (id INTEGER NOT NULL PRIMARY KEY, sealed BLOB NOT NULL)")
    }
}
private const val CHECKPOINT_ALIAS = "youyu-ledger-recovery-v1"

@Synchronized
internal fun deviceBackupKey(alias: String,create: Boolean): SecretKey? {
    val existing = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias,null) as SecretKey?
    if (existing != null || !create) return existing
    return KeyGenerator.getInstance("AES","AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        generateKey()
    }
}

class RecoveryCopy internal constructor(context: Context,internal val store: Ledger,private val keyFor: (Boolean) -> SecretKey?) {
    constructor(context: Context,store: Ledger) : this(context,store,{ create -> deviceBackupKey(CHECKPOINT_ALIAS,create) })
    constructor(context: Context) : this(context,(context.applicationContext as YouyuApplication).ledger)
    private val legacy = AtomicFile(File(context.noBackupFilesDir,"ledger-before-restore.gcm"))
    private val db get() = store.db.openHelper.writableDatabase

    fun exists() = db.query("SELECT 1 FROM local_recovery_point WHERE id=1").use { it.moveToFirst() } || legacy.baseFile.exists() || File(legacy.baseFile.path + ".bak").exists()

    private fun <T> withDeviceKey(work: () -> T): T = try { work() }
        catch (e: GeneralSecurityException) { throw IllegalArgumentException("本机还原点未通过设备密钥或完整性校验",e) }
        catch (e: ProviderException) { throw IllegalArgumentException("本机还原点密钥服务暂不可用",e) }

    fun write(doc: JSONObject) = store.atomic {
        val bytes = withDeviceKey { encode(doc) }
        require(bytes.size <= LedgerBackup.MAX_FILE) { "还原点超过大小限制" }
        db.execSQL("INSERT OR REPLACE INTO local_recovery_point(id,sealed) VALUES(1,?)", arrayOf(bytes))
        if (readRow()?.contentEquals(bytes) != true) throw IOException("还原点写入不完整")
    }

    private fun encode(doc: JSONObject): ByteArray {
        val key = requireNotNull(keyFor(true)) { "本机还原密钥不可用" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key)
        return cipher.iv + cipher.doFinal(doc.toString().toByteArray(Charsets.UTF_8))
    }

    // Android CursorWindow is smaller than a supported 12 MiB archive. Read bounded slices inside one transaction.
    private fun readRow(): ByteArray? {
        val n = db.query("SELECT length(sealed) FROM local_recovery_point WHERE id=1").use {
            if (!it.moveToFirst()) return null
            it.getLong(0)
        }
        require(n in 28L..LedgerBackup.MAX_FILE.toLong()) { "本机还原点大小无效" }
        val bytes = ByteArray(n.toInt())
        var offset = 0
        while (offset < bytes.size) {
            val length = minOf(256*1024,bytes.size-offset)
            val piece = db.query("SELECT substr(sealed,?,?) FROM local_recovery_point WHERE id=1",arrayOf(offset+1,length)).use {
                if (!it.moveToFirst()) throw IOException("还原点读取中断")
                it.getBlob(0)
            }
            require(piece.size == length) { "本机还原点不完整" }
            piece.copyInto(bytes,offset)
            offset += length
        }
        return bytes
    }

    fun read(): JSONObject {
        val bytes = store.atomic { readRow() } ?: legacy.openRead().use { Images.readLimited(it,LedgerBackup.MAX_FILE) }
        require(bytes.size >= 28) { "本机还原点不完整" }
        return withDeviceKey {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,requireNotNull(keyFor(false)) { "本机还原密钥不可用" },GCMParameterSpec(128,bytes,0,12))
            JSONObject(String(cipher.doFinal(bytes,12,bytes.size-12),Charsets.UTF_8))
        }
    }
}
