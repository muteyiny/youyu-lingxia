package local.youyu.xiaozhang.store

import androidx.sqlite.db.SupportSQLiteDatabase

data class DeletedBill(val id: String, val version: Int, val deletedAt: Long) {
    constructor(row: LedgerDb.Revision) : this(row.ticketId, row.version, requireNotNull(row.deletedAt))
}

internal object P8Trash {
    fun validate(store: Ledger) {
        val db = store.db.openHelper.readableDatabase
        val invalid = db.query("""
            SELECT 1 FROM tickets t JOIN revisions r ON r.ticketId=t.id
            WHERE t.purged=1 AND (r.merchant!='' OR r.memo!='' OR r.mediaId IS NOT NULL OR
                (r.deletedAt IS NULL AND r.version=(SELECT MAX(v.version) FROM revisions v WHERE v.ticketId=t.id))) LIMIT 1
        """.trimIndent()).use { it.moveToFirst() }
        require(!invalid) { "已彻底删除的账单含有可恢复内容" }
    }
}

// Source/import history, refunds and installment allocations may still refer to a deleted ticket.
private fun SupportSQLiteDatabase.hasAuditReference(id: String): Boolean {
    val sql = """
        SELECT EXISTS(SELECT 1 FROM links WHERE ticketId=? OR relatedId=?)
            OR EXISTS(SELECT 1 FROM revisions WHERE originalId=?)
            OR EXISTS(SELECT 1 FROM installment_terms WHERE ticketId=?)
            OR EXISTS(SELECT 1 FROM term_allocations WHERE purchaseId=?)
            OR EXISTS(SELECT 1 FROM import_items WHERE ticketId=?)
            OR EXISTS(SELECT 1 FROM notice_reviews WHERE ticketId=? OR decisionOriginalTicket=? OR decisionNumberTicket=?)
    """.trimIndent()
    return query(sql, Array(9) { id }).use { it.moveToFirst(); it.getInt(0) != 0 }
}

fun Ledger.purgeBills(selection: List<DeletedBill>, expiredOnly: Boolean) = atomic {
    val sql = db.openHelper.writableDatabase
    val cutoff = now() - RECYCLE_MS
    for (expected in selection) {
        val row = dao.latest(expected.id)
        require(row != null && row.version == expected.version && row.deletedAt == expected.deletedAt &&
            !dao.ticket(expected.id).purged) { "账单状态已变化，请重新核对" }
        require(!expiredOnly || expected.deletedAt < cutoff) { "此账单仍在恢复期内" }
        val arg = arrayOf(expected.id)
        val media = sql.query("SELECT DISTINCT mediaId FROM revisions WHERE ticketId=? AND mediaId IS NOT NULL", arg).use {
            buildList { while (it.moveToNext()) add(it.getString(0)) }
        }
        if (sql.hasAuditReference(expected.id)) {
            sql.execSQL("UPDATE revisions SET merchant='',memo='',mediaId=NULL WHERE ticketId=?", arg)
            sql.execSQL("UPDATE tickets SET purged=1 WHERE id=?", arg)
        } else {
            sql.execSQL("DELETE FROM term_allocations WHERE ticketId=?", arg)
            sql.execSQL("DELETE FROM revisions WHERE ticketId=?", arg)
            sql.execSQL("DELETE FROM tickets WHERE id=?", arg)
        }
        for (id in media) sql.execSQL("""
            DELETE FROM media WHERE id=? AND NOT EXISTS(SELECT 1 FROM revisions WHERE mediaId=media.id)
                AND NOT EXISTS(SELECT 1 FROM profile WHERE avatarId=media.id)
        """.trimIndent(), arrayOf(id))
    }
}
