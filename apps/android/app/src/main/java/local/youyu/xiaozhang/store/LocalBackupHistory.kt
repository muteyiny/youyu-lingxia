package local.youyu.xiaozhang.store

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CancellationException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class LocalBackupItem(val id: String,val created: Long,val pinned: Boolean)

// Separate from the ledger and its restore checkpoint: restoring either cannot roll back the catalogue.
private class HistoryDb(context: Context) : SQLiteOpenHelper(context,
    File(context.noBackupFilesDir,"backup-history.db").absolutePath,null,1) {
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE copies(id TEXT PRIMARY KEY NOT NULL, created INTEGER NOT NULL, pinned INTEGER NOT NULL, size INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE pieces(copyId TEXT NOT NULL REFERENCES copies(id) ON DELETE CASCADE, n INTEGER NOT NULL, data BLOB NOT NULL, PRIMARY KEY(copyId,n))")
        db.execSQL("CREATE TABLE schedule(id INTEGER PRIMARY KEY, lastDay INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase,oldVersion: Int,newVersion: Int) {
        throw IllegalStateException("无法识别本机备份目录版本")
    }
}

internal class LocalBackupHistory(
    context: Context,
    private val store: Ledger,
    private val clock: () -> Clock,
    private val keyFor: (Boolean) -> SecretKey? = { create -> deviceBackupKey("youyu-auto-backup-v1",create) }
) : Closeable {
    private val helper = HistoryDb(context.applicationContext)
    override fun close() = helper.close()

    private fun <T> transaction(body: (SQLiteDatabase) -> T): T {
        val db = helper.writableDatabase
        db.beginTransaction()
        return try { body(db).also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }

    fun list(): List<LocalBackupItem> = helper.readableDatabase.rawQuery(
        "SELECT id,created,pinned FROM copies ORDER BY rowid DESC",null).use { rows ->
        buildList { while (rows.moveToNext()) add(LocalBackupItem(rows.getString(0),rows.getLong(1),rows.getInt(2) == 1)) }
    }

    fun createAutomatic(stopped: () -> Boolean = { false }): Boolean = transaction { db ->
        if (stopped()) throw CancellationException()
        val day = LocalDate.now(clock()).toEpochDay()
        val previous = db.rawQuery("SELECT lastDay FROM schedule WHERE id=1",null).use { if (it.moveToFirst()) it.getLong(0) else null }
        if (previous != null && day <= previous) return@transaction false
        capture(db,false)
        if (stopped()) throw CancellationException()
        db.execSQL("INSERT OR REPLACE INTO schedule(id,lastDay) VALUES(1,?)",arrayOf(day))
        true
    }

    fun createPinned(): String = transaction { capture(it,true) }

    fun pin(id: String,pinned: Boolean) = transaction { db ->
        require(db.update("copies",ContentValues().apply { put("pinned",if (pinned) 1 else 0) },"id=?",arrayOf(id)) == 1) {
            "该副本已轮换，请刷新列表"
        }
        trim(db)
    }

    private fun trim(db: SQLiteDatabase) {
        db.execSQL("DELETE FROM copies WHERE pinned=0 AND id NOT IN (SELECT id FROM copies WHERE pinned=0 ORDER BY rowid DESC LIMIT 7)")
    }

    private fun capture(db: SQLiteDatabase,pinned: Boolean): String {
        val id = UUID.randomUUID().toString()
        val first = db.rawQuery("SELECT 1 FROM copies LIMIT 1",null).use { !it.moveToFirst() }
        val key = requireNotNull(keyFor(first)) { "本机备份密钥不可用，原副本已保留" }
        val manifest = store.atomic { LedgerBackup.modulesManifest(store,BackupModule.entries.toSet(),true) }
        val plain = manifest.toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key)
        cipher.updateAAD(id.toByteArray(Charsets.US_ASCII))
        val sealed = try { cipher.iv + cipher.doFinal(plain) } finally { plain.fill(0) }
        require(sealed.size <= LedgerBackup.MAX_FILE) { "本机备份超过容量限制" }
        db.execSQL("INSERT INTO copies(id,created,pinned,size) VALUES(?,?,?,?)",
            arrayOf<Any>(id,clock().millis(),if (pinned) 1 else 0,sealed.size))
        // Keep every cursor row below the Android CursorWindow limit, including on the X10.
        val block = 256 * 1024
        for (start in sealed.indices step block) {
            db.execSQL("INSERT INTO pieces(copyId,n,data) VALUES(?,?,?)",
                arrayOf<Any>(id,start / block,sealed.copyOfRange(start,minOf(start+block,sealed.size))))
        }
        if (!readBytes(db,id).contentEquals(sealed)) throw IOException("本机备份写入不完整")
        trim(db)
        return id
    }

    private fun readBytes(db: SQLiteDatabase,id: String): ByteArray {
        val size = db.rawQuery("SELECT size FROM copies WHERE id=?",arrayOf(id)).use {
            require(it.moveToFirst()) { "该副本已轮换，请刷新列表" }
            it.getLong(0)
        }
        require(size in 28L..LedgerBackup.MAX_FILE.toLong()) { "本机备份大小无效" }
        val bytes = ByteArray(size.toInt())
        var offset = 0
        db.rawQuery("SELECT data FROM pieces WHERE copyId=? ORDER BY n",arrayOf(id)).use { rows ->
            while (rows.moveToNext()) {
                val piece = rows.getBlob(0)
                require(piece.size <= bytes.size-offset) { "本机备份分段无效" }
                piece.copyInto(bytes,offset)
                offset += piece.size
            }
        }
        require(offset == bytes.size) { "本机备份不完整" }
        return bytes
    }

    fun read(id: String): JSONObject {
        val bytes = transaction { readBytes(it,id) }
        val plain = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,requireNotNull(keyFor(false)) { "本机备份密钥不可用" },GCMParameterSpec(128,bytes,0,12))
            cipher.updateAAD(id.toByteArray(Charsets.US_ASCII))
            cipher.doFinal(bytes,12,bytes.size-12)
        } catch (e: GeneralSecurityException) {
            throw IllegalArgumentException("本机副本未通过设备密钥或完整性校验",e)
        }
        return try { JSONObject(String(plain,Charsets.UTF_8)) } finally { plain.fill(0) }
    }
}
