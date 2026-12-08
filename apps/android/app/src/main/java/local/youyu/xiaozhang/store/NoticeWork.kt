package local.youyu.xiaozhang.store

import android.database.sqlite.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import local.youyu.xiaozhang.store.LedgerDb.NoticeWork
import org.json.JSONArray

internal enum class WorkState(val caption: String) {
    READY("等待处理"), RUNNING("正在处理或等待中断恢复"), RETRY("存储写入未完成，等待重试"), BOOKED("已关联账单"), REVIEW("需人工核对，不自动重试"),
    CANCELLED("已取消处理"), REVOKED("来源权限已撤回，已停止处理"), EXHAUSTED("已达尝试上限，请核对后手工补记"),
    STOPPED("存储错误，不自动重试，请核对后手工补记")
}

private fun ParsedPayment.fields() = JSONArray(listOf(state.name,cents,merchant,fundingHint,businessKey,numberTail,
    channel,amountIssue?.name,hasState,stage.name))
private fun JSONArray.stringOrNull(index: Int) = if (isNull(index)) null else getString(index)
private fun JSONArray.longOrNull(index: Int) = if (isNull(index)) null else getLong(index)
private fun JSONArray.readPayment() = ParsedPayment(PaymentState.valueOf(getString(0)),longOrNull(1),stringOrNull(2),
    stringOrNull(3),stringOrNull(4),stringOrNull(5),stringOrNull(6),stringOrNull(7)?.let(AmountIssue::valueOf),
    getBoolean(8),NoticeStage.valueOf(getString(9)))

private fun compatibleAmounts(current: ParsedPayment, readings: List<ParsedPayment>) =
    readings.filter { it.amountIssue==null && it.copy(cents=current.cents,amountIssue=current.amountIssue)==current }
        .mapNotNull { it.cents }.distinct()

private fun NoticeDelivery.pendingPayload(): String {
    val content = requireNotNull(payment.content)
    return JSONArray(listOf(packageName,slot,eventTime,content.hash,content.explicitCny,content.previousAmount,
        evidence.fields(),JSONArray(compatibleAmounts(evidence,content.legacyReadings())),verifiedSmsSender)).toString()
}

private fun NoticeWork.delivery(): NoticeDelivery {
    val fields = JSONArray(requireNotNull(payload))
    val current = fields.getJSONArray(6).readPayment()
    val content = NoticeContent(fields.getString(3),fields.getBoolean(4),fields.longOrNull(5)) {
        val legacy = fields.getJSONArray(7)
        List(legacy.length()) { current.copy(cents=legacy.getLong(it),amountIssue=null) }
    }
    return NoticeDelivery(PaymentSource.valueOf(source),fields.getString(0),fields.getString(1),posted,
        fields.getLong(2),current.copy(content=content),verifiedSmsSender=fields.optBoolean(8,false))
}

internal fun NoticeDelivery.inputDigest() = fileHash(encodeReceipt(listOf(source.name,packageName,slot,posted.toString(),
    eventTime.toString(),requireNotNull(payment.content).hash)).toByteArray())

private fun retryKey(scope: String, pkg: String, slot: String, eventTime: Long, bodyDigest: String) =
    fileHash(encodeReceipt(listOf(scope,pkg,slot,eventTime.toString(),bodyDigest)).toByteArray())

internal val MIGRATION_15_16 = object : Migration(15,16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notice_work ADD COLUMN replayKey TEXT")
        db.execSQL("CREATE INDEX index_notice_work_replayKey ON notice_work(replayKey)")
        db.execSQL("""CREATE TABLE notice_reposts (id TEXT NOT NULL PRIMARY KEY,workId TEXT NOT NULL,posted INTEGER NOT NULL,
            FOREIGN KEY(workId) REFERENCES notice_work(id) ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX index_notice_reposts_workId ON notice_reposts(workId)")
        db.query("SELECT id,scope,payload FROM notice_work WHERE payload IS NOT NULL ORDER BY rowid").use { rows ->
            while(rows.moveToNext()) {
                val fields=JSONArray(rows.getString(2))
                val prior=fields.getJSONArray(6).readPayment()
                val current=prior.copy(merchant=PaymentParser.merchantWithoutNumberLabel(prior.merchant),
                    fundingHint=prior.fundingHint?.takeUnless { hint ->
                        val tail=hint.takeLast(4)
                        tail.length==4 && tail.all(Char::isDigit) && prior.businessKey?.substringAfterLast(':')==fileHash(tail.toByteArray())
                    })
                fields.put(6,current.fields())
                val old=fields.getJSONArray(7)
                val amounts=compatibleAmounts(current,List(old.length()) { old.getJSONArray(it).readPayment() })
                fields.put(7,JSONArray(amounts))
                val key=rows.getString(1)?.let { retryKey(it,fields.getString(0),fields.getString(1),fields.getLong(2),fields.getString(3)) }
                db.execSQL("UPDATE notice_work SET payload=?, replayKey=? WHERE id=?",arrayOf(fields.toString(),key,rows.getString(0)))
            }
        }
        data class Group(val parent:String,val key:String,val attempts:Long,val due:Long)
        val groups=db.query("""SELECT (SELECT id FROM notice_work p WHERE p.replayKey=w.replayKey AND p.due IS NOT NULL
                ORDER BY p.posted,p.rowid LIMIT 1),w.replayKey,SUM(attempts),
                CASE WHEN SUM(attempts)=0 THEN MIN(due) WHEN SUM(attempts)=1 THEN MAX(CASE WHEN attempts=1 THEN due END)
                ELSE MAX(CASE WHEN attempts=1 THEN due+25000 WHEN attempts>1 THEN due END) END
            FROM notice_work w WHERE w.replayKey IS NOT NULL AND w.due IS NOT NULL GROUP BY w.replayKey HAVING COUNT(*)>1""").use { rows ->
            buildList { while(rows.moveToNext()) add(Group(rows.getString(0),rows.getString(1),rows.getLong(2),rows.getLong(3))) }
        }
        for(group in groups) {
            val args=arrayOf(group.parent,group.key,group.parent)
            db.execSQL("INSERT INTO notice_reposts SELECT id,?,posted FROM notice_work WHERE replayKey=? AND id!=?",args)
            db.execSQL("DELETE FROM notice_work WHERE replayKey=? AND id!=?",arrayOf(group.key,group.parent))
            if(group.attempts>=3) db.execSQL("UPDATE notice_work SET state='EXHAUSTED',attempts=?,due=NULL,payload=NULL WHERE id=?",
                arrayOf<Any>(group.attempts,group.parent))
            else db.execSQL("UPDATE notice_work SET state=?,attempts=?,due=? WHERE id=?",
                arrayOf<Any>(if(group.attempts==0L) "READY" else "RETRY",group.attempts,group.due,group.parent))
        }
    }
}

internal fun Ledger.acceptNotice(input: NoticeDelivery, now: Long): String? = atomic {
    cleanNoticeHistory(now)
    if (input.posted < now-OBSERVATION_AGE) return@atomic null
    val id = input.inputDigest()
    dao.work(id)?.let { return@atomic it.id }
    dao.repostOwner(id)?.let { return@atomic it }
    val scope = input.evidence.businessKey?.let { it+":"+input.evidence.stage.name }
    val key=scope?.let { retryKey(it,input.packageName,input.slot,input.eventTime,requireNotNull(input.payment.content).hash) }
    val blocked=scope?.let(dao::blockedScope)
    (blocked ?: key?.let(dao::equivalentWork))?.let { parent ->
        if(key!=null && parent.replayKey==key) {
            dao.addRepost(LedgerDb.NoticeRepost().apply { this.id=id; workId=parent.id; posted=input.posted })
            if(blocked==null && parent.due==null) observeNotice(input)
        }
        return@atomic parent.id
    }
    dao.addWork(NoticeWork().apply {
        this.id=id; this.scope=scope; replayKey=key; source=input.source.name; stage=input.evidence.stage.name
        state=WorkState.READY.name; posted=input.posted; due=now; payload=input.pendingPayload()
    })
    id
}

private fun Ledger.finish(work: NoticeWork, state: WorkState) {
    work.state=state.name; work.payload=null; work.due=null; dao.updateWork(work)
}

internal fun Ledger.attemptNotice(id: String, now: Long, book: Ledger.(NoticeDelivery)->BookingResult = Ledger::receivePayment): String? {
    val reserved = atomic {
        val work = dao.work(id) ?: return@atomic null
        if ((work.due ?: return@atomic null)>now) return@atomic null
        if (work.posted<now-OBSERVATION_AGE) { cleanNoticeHistory(now); return@atomic null }
        val blocked = work.scope?.let(dao::blockedScope)
        if (blocked!=null) { finish(work,WorkState.valueOf(blocked.state)); return@atomic null }
        if (work.attempts>=3) { finish(work,WorkState.EXHAUSTED); return@atomic null }
        work.attempts++
        work.due=now+if(work.attempts==1) 5_000L else 30_000L
        work.state=WorkState.RUNNING.name; dao.updateWork(work); work.attempts
    } ?: return null
    return try {
        atomic {
            val work=dao.work(id) ?: return@atomic null
            if(work.due==null || work.attempts!=reserved) return@atomic null
            val input=work.delivery(); val result=book(input); work.owner=result.observationId
            for (posted in dao.repostTimes(id)) observeNotice(input.copy(posted=posted))
            val review=dao.review(result.observationId,work.stage.removeSuffix("_PENDING"))
            val row=dao.receiptOwner(result.observationId)
            val linked=review?.ticketId!=null && input.evidence.amountIssue==null && !row.conflictingEvidence && view().numberConflict(row,review)==null
            finish(work,if(linked) WorkState.BOOKED else WorkState.REVIEW)
            result.newTicket
        }
    } catch (failure: SQLiteException) {
        val retryable=failure is SQLiteDatabaseLockedException || failure is SQLiteTableLockedException || failure is SQLiteFullException
        atomic {
            val work=dao.work(id) ?: return@atomic
            if(work.due==null || work.attempts!=reserved) return@atomic
            if(retryable && reserved<3) { work.state=WorkState.RETRY.name; dao.updateWork(work) }
            else finish(work,if(retryable) WorkState.EXHAUSTED else WorkState.STOPPED)
        }
        null
    }
}
