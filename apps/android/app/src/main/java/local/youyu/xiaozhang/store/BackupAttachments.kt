package local.youyu.xiaozhang.store

import android.database.Cursor
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest

private val persistentId = Regex("[A-Za-z0-9_-]{1,80}")
private val encodedSha256 = Regex("[A-Za-z0-9+/]{43}=")
private data class ImageBinding(val ticket: String,val version: Int,val media: String,val revisionDigest: String)

// Stable format-9 ordering. Local write time and the picture itself can differ on two copies of an otherwise identical revision.
private const val revisionQuery = """SELECT r.ticketId,r.version,r.mediaId,
    r.parentVersion,r.bookId,r.direction,r.categoryId,r.accountId,r.cents,r.occurredAt,r.day,
    r.merchant,r.memo,r.deletedAt,r.originalId,r.otherAccountId,r.feeCents
    FROM revisions r JOIN tickets t ON t.id=r.ticketId WHERE t.purged=0"""

private fun Cursor.receiptRevision(): String {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { output ->
        for (index in 3 until columnCount) {
            val type = getType(index)
            output.writeByte(type)
            when(type) {
                Cursor.FIELD_TYPE_NULL -> Unit
                Cursor.FIELD_TYPE_INTEGER -> output.writeLong(getLong(index))
                Cursor.FIELD_TYPE_STRING -> {
                    val text = getString(index).toByteArray(Charsets.UTF_8)
                    output.writeInt(text.size)
                    output.write(text)
                }
                else -> error("账单修订字段类型无效")
            }
        }
    }
    return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()),Base64.NO_WRAP)
}

internal class AttachmentLinks private constructor(private val avatar: String?,private val links: List<ImageBinding>) {
    val count get() = links.size
    val imageIds get() = links.mapTo(mutableSetOf()) { it.media }.also { if (avatar != null) it.add(avatar) }

    fun write(doc: JSONObject) {
        val entries = JSONArray()
        links.forEach { entries.put(JSONObject().put("ticketId",it.ticket).put("version",it.version)
            .put("mediaId",it.media).put("revisionSha256",it.revisionDigest)) }
        doc.put("avatarId",avatar ?: JSONObject.NULL).put("links",entries)
    }

    fun requireTargets(store: Ledger) {
        if (links.isEmpty()) return
        val db = store.db.openHelper.readableDatabase
        val expected = links.associateBy { it.ticket to it.version }.toMutableMap()
        db.query(revisionQuery).use { cursor ->
            while (cursor.moveToNext()) {
                val match = expected.remove(cursor.getString(0) to cursor.getInt(1)) ?: continue
                require(match.revisionDigest == cursor.receiptRevision()) {
                    "同版本账单的内容与附件归属不符。请同时选择同一份备份的账本和附件。"
                }
            }
        }
        require(expected.isEmpty()) { "缺少附件所属的账单版本。请同时选择同一份备份的账本和附件。" }
    }

    fun install(store: Ledger) {
        val db = store.db.openHelper.writableDatabase
        db.execSQL("UPDATE profile SET avatarId=? WHERE id=1",arrayOf(avatar))
        for (item in links) db.execSQL("UPDATE revisions SET mediaId=? WHERE ticketId=? AND version=?",
            arrayOf<Any>(item.media,item.ticket,item.version))
    }

    companion object {
        fun capture(store: Ledger): AttachmentLinks {
            val rows = store.db.openHelper.readableDatabase.query("$revisionQuery AND r.mediaId IS NOT NULL ORDER BY r.ticketId,r.version").use {
                buildList { while (it.moveToNext()) add(ImageBinding(it.getString(0),it.getInt(1),it.getString(2),it.receiptRevision())) }
            }
            return AttachmentLinks(store.dao.profile()?.avatarId,rows)
        }

        fun decode(doc: JSONObject): AttachmentLinks {
            require(doc.keys().asSequence().toSet() == setOf("images","links","avatarId")) { "附件清单不完整" }
            val owner = doc.get("avatarId")
            require(owner === JSONObject.NULL || owner is String && persistentId.matches(owner)) { "头像标识无效" }
            val links = doc.getJSONArray("links")
            val owners = mutableSetOf<Pair<String,Int>>()
            require(links.length() <= 40_000) { "附件关联过多" }
            val rows = List(links.length()) { i ->
                val row = links.getJSONObject(i)
                val ticket = row.get("ticketId")
                val image = row.get("mediaId")
                val version = row.get("version")
                val checksum = row.get("revisionSha256")
                require(row.length() == 4 && checksum is String && encodedSha256.matches(checksum) &&
                    ticket is String && persistentId.matches(ticket) &&
                    image is String && persistentId.matches(image) && version is Int && version in 1..40_000 &&
                    owners.add(ticket to version)) { "附件关联无效或重复" }
                ImageBinding(ticket,version,image,checksum)
            }
            return AttachmentLinks(owner as? String,rows)
        }
    }
}

internal class BackupAttachments(doc: JSONObject) {
    val links = AttachmentLinks.decode(doc)
    private val images: List<LedgerDb.Media>
    init {
        val entries = doc.getJSONArray("images")
        require(entries.length() <= 40_000) { "附件数量超过上限" }
        val ids = mutableSetOf<String>()
        images = List(entries.length()) { i ->
            val row = entries.getJSONObject(i)
            val id = row.get("id")
            require(row.length()==4 && id is String && persistentId.matches(id) && ids.add(id)) { "附件标识无效或重复" }
            LedgerDb.Media().also { it.id=id; it.jpeg=LedgerBackup.decodeImage(row) }
        }
        require(ids.containsAll(links.imageIds)) { "备份缺少头像或账单所引用的附件" }
    }
    val count get() = images.size
    fun install(store: Ledger) {
        links.requireTargets(store)
        val db = store.db.openHelper.writableDatabase
        db.execSQL("UPDATE revisions SET mediaId=NULL WHERE mediaId IS NOT NULL")
        db.execSQL("UPDATE profile SET avatarId=NULL WHERE avatarId IS NOT NULL")
        db.execSQL("DELETE FROM media")
        images.forEach(store.dao::insertMedia)
        links.install(store)
    }
}
