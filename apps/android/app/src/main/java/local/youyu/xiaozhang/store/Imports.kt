package local.youyu.xiaozhang.store

import java.time.ZoneId
import java.util.UUID
import local.youyu.xiaozhang.store.LedgerDb.*

internal val sourceKeyPattern=Regex("(?:(?:WECHAT|ALIPAY|BAITIAO|DOUYIN|BANK_SMS|SAMPLE):(?:id|refund):[0-9a-f]{64}|(?:WECHAT|ALIPAY):row:[0-9a-f]{64}:[1-9][0-9]{0,7})")

// An observation with a reliable source ID may attach to an existing ticket without writing a new revision.
fun Ledger.attachSource(ticketId: String, key: String) = atomic {
    require(sourceKeyPattern.matches(key)) { "来源标识无效" }
    val existing=dao.byEvidence(key)
    require(existing==null || existing.ticketId==ticketId) { "此来源已对应另一笔账单" }
    if(existing==null) {
        if(":id:" in key) {
            val source=key.substringBefore(':')
            require(!dao.hasSourceNumber(ticketId,source+":id:*")) { "此账单已匹配该来源的另一交易号，请重新核对" }
        }
        dao.insertLink(Link().apply {
            id=UUID.randomUUID().toString(); this.ticketId=ticketId; relation="source"; evidenceKey=key
        })
    }
}

fun LedgerView.sourceChannels(): Map<String,String> {
    val linked=links.filter {it.relation=="source"}.associate {it.evidenceKey to it.ticketId}
    return buildMap {
        for(item in importItems.sortedByDescending {it.added}) {
            if(linked[item.evidenceKey]==item.ticketId && item.channel.isNotBlank()) putIfAbsent(item.ticketId,item.channel)
        }
    }
}

enum class ImportDisposition { NEW, MATCH, REVIEW, SKIP, INVALID }
data class ImportChoice(val account: String?=null, val other: String?=null, val category: String?=null,
    val decision: ImportDisposition?=null, val match: String?=null, val accountChosen: Boolean=false,
    val acceptDifference: Boolean=false)
data class PlannedLine(val entry: FileEntry,val action: ImportDisposition,val ticket: String,val candidates: List<String>,
    val draft: Draft?,val impact: String,val occupied: Map<String,List<Int>> = emptyMap(),
    val observations: List<String> = emptyList(), val observationNote: String = "", val needsAcceptance: Boolean = false)
data class ImportPreview(val book: String,val rows: List<PlannedLine>) {
    fun count(action: ImportDisposition)=rows.count { it.action==action }
}
internal fun pendingCategory(book: String, kind: Direction)="ic-"+fileHash((book+"|"+kind.name).toByteArray())
internal fun Ledger.ensurePendingCategory(book: String, kind: Direction, id: String) {
    if (id == pendingCategory(book,kind) && dao.category(id) == null) dao.insertCategory(Category().apply {
        this.id=id; bookId=book; direction=kind.name; name="待分类"
    })
}

fun FileEntry.categoryType()=when(direction) {
    Direction.INCOME -> Direction.INCOME
    Direction.TRANSFER -> null
    Direction.REPAYMENT -> if(fee==0L) null else Direction.EXPENSE
    else -> Direction.EXPENSE
}
internal fun LedgerView.impactLabel(draft: Draft): String {
    if(draft.account==null) return "账户待确认 · 当前余额不变"
    fun leg(id: String, cash: Long): String {
        val a=requireNotNull(account(id))
        val delta=if(a.isCredit) -cash else cash
        val check = latestChecks[id]
        val text=when {
            a.anchorCents==null -> "余额待完善"
            check != null && draft.at <= check.effectiveAt -> "已计入校准时点 · 当前余额不变"
            draft.at<a.anchorAt -> "早于余额基准 · 当前余额不变"
            else -> (if(a.isCredit) "欠款 " else "余额 ")+(if(delta>=0) "+" else "−")+Money.display(kotlin.math.abs(delta))
        }
        return accountCaption(a)+" · "+text
    }
    return when(draft.direction) {
        Direction.EXPENSE -> leg(draft.account,-draft.cents)
        Direction.INCOME,Direction.REFUND -> leg(draft.account,draft.cents)
        else -> leg(draft.account,-draft.cents-draft.fee)+" / "+leg(requireNotNull(draft.otherAccount),draft.cents)
    }
}

fun LedgerView.previewImport(file: StatementFile,book: String,choices: Map<Int,ImportChoice>,zone: ZoneId=ZoneId.systemDefault()): ImportPreview {
    require(books.any {it.id==book}) { "请选择有效账本" }
    val known=links.filter {it.relation=="source"}
    val exact=known.associate { requireNotNull(it.evidenceKey) to it.ticketId }.toMutableMap()
    val existingTickets=entries.associateBy {it.ticketId}
    val sources=known.groupBy { it.ticketId }
    val candidates=entries.filter {it.deletedAt==null}.groupBy {Triple(it.type,it.cents,it.day)}
    val pendingCats=Direction.ordinary.associateWith {pendingCategory(book,it)}
    val observationsByKey=notices.filter { it.businessKey != null }.groupBy { it.businessKey }
    val observationsByAmount=notices.groupBy { Triple(it.direction,it.cents,
        java.time.Instant.ofEpochMilli(it.paymentAt).atZone(zone).toLocalDate()) }
    val batchesById=batches.associateBy { it.id }
    val priorFileMatches = importItems.mapTo(hashSetOf()) { it.evidenceKey to it.ticketId }
    val seenLines=importItems.filter { batchesById[it.batchId]?.fileHash==file.hash }
        .mapTo(hashSetOf()) { it.evidenceKey to it.lineNumber }
    val reviewByStage=reviews.associateBy { it.observationId to it.stage }
    val conflicts=file.conflicts
    val reliablePrefix=file.source.name+":id:"
    fun targets(e: FileEntry): List<String> {
        val at=e.date.atZone(zone).toInstant().toEpochMilli()
        return candidates[Triple(e.direction,e.cents,e.date.toLocalDate().toString())].orEmpty().filter { bill ->
            (plausibleBill(bill,e.direction,e.cents,at,e.merchant,e.date.toLocalDate().toString()) ||
                file.source == StatementSource.WECHAT && bill.ticketId.startsWith(PAGE_TICKET_PREFIX)) &&
                !(e.key.startsWith(reliablePrefix) && sources[bill.ticketId].orEmpty().any {
                    it.evidenceKey?.startsWith(reliablePrefix)==true })
        }.map {it.ticketId}
    }
    // Collect all current selections before planning any row, regardless of the order of taps.
    val claims=file.entries.filter { e ->
        val choice=choices[e.line]
        e.key.startsWith(reliablePrefix) && e.key !in exact && e.key !in conflicts &&
            choice?.decision==ImportDisposition.MATCH && choice.match in targets(e)
    }.groupBy {choices.getValue(it.line).match}
    val output=file.entries.map { raw ->
        val phaseKey = raw.key.refundKey()
        val e = if (raw.direction == Direction.REFUND && phaseKey in exact) raw.copy(key=phaseKey) else raw
        val choice=choices[e.line] ?: ImportChoice()
        val observed=observationsByKey[raw.key].orEmpty()
        val weak = if (observed.isNotEmpty()) emptyList() else {
            val at = e.date.atZone(zone).toInstant().toEpochMilli()
            observationsByAmount[Triple(e.direction,e.cents,e.date.toLocalDate())].orEmpty().filter {
                (it.businessKey == null || !e.key.startsWith(reliablePrefix) || it.source != file.source.name) &&
                    matchingTimeOrMerchant(it.paymentAt,it.merchant,at,e.merchant)
            }
        }
        val phase = e.direction.reviewStage()
        val decisions = observed.mapNotNull { o -> reviewByStage[o.id to phase] }
        val differences=observed.mapNotNull { o ->
            val historical = reviewByStage[o.id to phase]?.takeIf { it.historicalCents != null && o.reviewStage != phase }
            when {
                historical == null -> o.difference(e.direction,e.cents,e.merchant)
                historical.historicalCents != e.cents || historical.historicalMerchant != null &&
                    e.merchant.isNotBlank() && historical.historicalMerchant != e.merchant -> "历史通知与文件的金额或商家不同"
                else -> null
            }
        }.distinct()
        val existing=exact[e.key]
        // A confirmed account belongs to its manually chosen bill, including while a number is disputed.
        val confirmed=decisions.filter { it.ticketId == null || it.ticketId == existing }
            .mapNotNull { it.accountId }.distinct().singleOrNull()
        val otherBill=decisions.any { it.manualMatch && it.ticketId != null && it.ticketId != existing }
        val noticeText=when {
            weak.isNotEmpty() -> "有相近支付观察，缺少相同交易号；可在观察详情核对"
            observed.isEmpty() -> ""
            differences.isNotEmpty() -> "同号通知待核对 · "+differences.joinToString("、")
            otherBill -> "通知的人工归属指向另一账单，可在观察详情查看"
            else -> "交易号与支付观察一致"
        }
        val conflict=conflicts[raw.key]
        val target=e.proposedId
        fun plan(action: ImportDisposition,why: String,id: String=target,possible: List<String> = emptyList(),draft: Draft?=null)=
            PlannedLine(e,action,id,possible,draft,why)
        val linkedBill = existingTickets[existing]
        val receiptSeen = (e.key to e.line) in seenLines
        val changedFields = buildList {
            if (linkedBill != null && !receiptSeen) {
                if (linkedBill.type != e.direction) add("资金用途（已有 ${linkedBill.type.title}，文件 ${e.direction.title}）")
                if (linkedBill.cents != e.cents) add("金额（已有 ${Money.display(linkedBill.cents)}，文件 ${Money.display(e.cents)}）")
                // Notifications can arrive on another day and need not include fees.
                if ((e.key to linkedBill.ticketId) in priorFileMatches) {
                    if (linkedBill.feeCents != e.fee) add("手续费（已有 ${Money.display(linkedBill.feeCents)}，文件 ${Money.display(e.fee)}）")
                    val fileDay = e.date.toLocalDate().toString()
                    if (linkedBill.day != fileDay) add("账务日期（已有 ${linkedBill.day}，文件 $fileDay）")
                }
            }
        }
        val needsAcceptance = differences.isNotEmpty() || changedFields.isNotEmpty()
        val warning = listOfNotNull(noticeText.takeIf { it.isNotEmpty() },
            changedFields.takeIf { it.isNotEmpty() }?.joinToString("、", prefix = "同号账单存在差异 · ")).joinToString("；")
        val planned = if(conflict!=null) {
            plan(ImportDisposition.INVALID,conflict)
        } else if (linkedBill != null && !receiptSeen && linkedBill.type != e.direction) {
            plan(ImportDisposition.INVALID,"同号账单资金用途不同，请核实该明细的独立交易号")
        } else if (needsAcceptance && choice.decision==ImportDisposition.SKIP) {
            plan(ImportDisposition.SKIP,"已跳过有分歧的明细")
        } else if (needsAcceptance && !choice.acceptDifference) {
            val why = if (linkedBill != null) "请核对差异。确认匹配后保留已有账单的金额和日期" else "请核对文件明细与其他来源"
            plan(ImportDisposition.REVIEW,why)
        } else if(existing!=null) {
            val ticket=existingTickets[existing]
            val origin=ticket?.let { book(it.bookId).name+" · "+billName(it)+" · " }.orEmpty()
            val state=when {
                existing in purgedTickets -> "已彻底删除，保留来源匹配"
                ticket?.deletedAt!=null -> "已删除，恢复期限可在最近删除查看"
                else -> "当前余额不变"
            }
            if(choice.decision==ImportDisposition.MATCH && choice.match!=existing)
                plan(ImportDisposition.REVIEW,"同一交易号的匹配目标不一致，请取消选择后重新核对")
            else plan(ImportDisposition.MATCH,origin+state,existing)
        } else {
            val at=e.date.atZone(zone).toInstant().toEpochMilli()
            val matches=targets(e)
            val occupied=buildMap {
                if(e.key.startsWith(reliablePrefix)) for(id in matches) {
                    val owners=claims[id].orEmpty().filter {it.key!=e.key}
                    if(owners.isNotEmpty()) put(id,owners.map {it.line})
                }
            }
            val possible=matches.filterNot {it in occupied}
            val kind=e.categoryType()
            val selectedCategory=choice.category
            when {
                choice.decision==ImportDisposition.SKIP -> plan(ImportDisposition.SKIP,"跳过 · 当前余额不变",possible=possible)
                choice.decision==ImportDisposition.MATCH && choice.match in possible -> {
                    val id=requireNotNull(choice.match);exact[e.key]=id
                    plan(ImportDisposition.MATCH,"关联已有账单 · 当前余额不变",id,possible)
                }
                choice.decision==ImportDisposition.MATCH ->
                    plan(ImportDisposition.REVIEW,"所选账单已不可匹配，请重新选择",possible=possible)
                matches.isNotEmpty() && choice.decision!=ImportDisposition.NEW ->
                    plan(ImportDisposition.REVIEW,"疑似重复 · 待核对，确认前不入账",possible=possible)
                kind != null && selectedCategory != null && selectedCategory != pendingCats.getValue(kind) &&
                    categories.none { it.id==selectedCategory && it.bookId==book && it.direction==kind.name && !it.archived } ->
                    plan(ImportDisposition.REVIEW,"所选分类已不可用，请重新选择",possible=possible)
                else -> {
                    val dual=e.direction in listOf(Direction.REPAYMENT,Direction.TRANSFER)
                    val fromNotice = confirmed.takeIf { differences.isEmpty() && !dual && !choice.accountChosen }
                    val a=account(choice.account ?: fromNotice);val b=account(choice.other)
                    val invalid=when {
                        (choice.account != null && a == null) || (choice.other != null && b == null) -> "所选账户已不存在，请重新选择或留作待确认"
                        dual && (a==null)!=(b==null) -> "请选择两端账户，或都留作待确认"
                        dual && a!=null && (a.id==b?.id || a.isCredit || b?.isCredit!=(e.direction==Direction.REPAYMENT)) -> "两端账户不符合交易类型"
                        e.direction==Direction.INCOME && a?.isCredit==true -> "收入请选择资产账户"
                        else -> null
                    }
                    if(invalid!=null) plan(ImportDisposition.INVALID,invalid,possible=possible)
                    else {
                        val cat=kind?.let {selectedCategory ?: merchantCategory(book,e.merchant).takeIf { e.direction == Direction.EXPENSE } ?: pendingCats.getValue(it)}
                        val draft=Draft(book,e.direction,cat,a?.id,e.cents,at,e.date.toLocalDate(),e.merchant,e.memo,
                            otherAccount=if(dual) b?.id else null,fee=e.fee)
                        exact[e.key]=target
                        plan(ImportDisposition.NEW,impactLabel(draft),possible=possible,draft=draft)
                    }
                }
            }.copy(occupied=occupied)
        }
        planned.copy(observations=observed.map { it.id }.sorted(),observationNote=warning,needsAcceptance=needsAcceptance)
    }
    return ImportPreview(book,output)
}

fun Ledger.confirmImport(id: String,file: StatementFile,choices: Map<Int,ImportChoice>,shown: ImportPreview): String=atomic {
    val existing=dao.batches().find {it.id==id}
    if(existing!=null) {
        require(existing.fileHash==file.hash && existing.bookId==shown.book) { "批次标识冲突" }
        return@atomic id
    }
    val plan=view().previewImport(file,shown.book,choices)
    require(plan==shown) { "账本已变化，请重新核对预览" }
    require(plan.count(ImportDisposition.REVIEW)==0) { "请先核对有分歧或疑似重复的明细" }
    val items=plan.rows.filter {it.action==ImportDisposition.NEW || it.action==ImportDisposition.MATCH}
    require(items.isNotEmpty()) { "没有可确认的明细" }
    dao.insertBatch(ImportBatch().apply {
        this.id=id;bookId=shown.book;source=file.source.name;fileHash=file.hash;createdAt=System.currentTimeMillis()
        skipped=file.issues.size+plan.rows.size-items.size
    })
    for(item in items) {
        val e=item.entry
        val binding=item.action==ImportDisposition.MATCH && dao.byEvidence(e.key)==null
        if(item.action==ImportDisposition.NEW) {
            val draft=requireNotNull(item.draft)
            e.categoryType()?.let { kind ->
                val category=requireNotNull(draft.category)
                ensurePendingCategory(draft.book,kind,category)
            }
            save(item.ticket,0,draft,sourceKey=e.key)
        } else attachSource(item.ticket,e.key)
        dao.insertItem(ImportItem().apply {
            batchId=id;lineNumber=e.line;ticketId=item.ticket;evidenceKey=e.key;channel=e.channel;added=item.action==ImportDisposition.NEW;bound=binding
        })
    }
    items.filter { it.observations.isNotEmpty() }.map { it.entry.key }.distinct().forEach(::syncNumber)
    id
}

internal fun Ledger.validateImportHistory(sources: List<Link>) {
    val batches=dao.batches().associateBy { it.id }
    require(batches.values.all { b -> b.source in StatementSource.entries.map {it.name} &&
        b.fileHash.matches(Regex("[0-9a-f]{64}")) && b.skipped in 0..5000 && b.createdAt>=0 &&
        (b.undoneAt==null || b.undoneAt>=0) }) { "导入批次无效" }
    val keys=sources.associate { it.evidenceKey to it.ticketId }
    val owners=mutableSetOf<String>()
    val items=dao.importItems()
    require(items.groupBy {it.batchId}.keys==batches.keys) { "批次缺少导入行" }
    val released=items.filter {it.bound && batches.getValue(it.batchId).undoneAt!=null}.mapTo(hashSetOf()){it.evidenceKey to it.ticketId}
    for (i in items) {
        val b=batches.getValue(i.batchId)
        require(i.lineNumber in 1..99999999 && i.channel.length<=128 && (!i.added || !i.bound) && (keys[i.evidenceKey]==i.ticketId || !i.added && (i.evidenceKey to i.ticketId) in released) &&
            i.evidenceKey.startsWith(b.source+":") && (":row:" !in i.evidenceKey ||
            i.evidenceKey==b.source+":row:"+b.fileHash+":"+i.lineNumber)) { "导入行与来源证据不符" }
        if(i.added) require(owners.add(i.ticketId) && i.ticketId=="im-"+fileHash(i.evidenceKey.toByteArray()) &&
            dao.revision(i.ticketId,1).bookId==b.bookId) { "批次新增归属不符" }
    }
}

data class UndoLine(val line: Int,val ticket: String,val remove: Boolean,val reason: String,val release: String?=null)
fun LedgerView.undoScope(batch: String): List<UndoLine> {
    val current=entries.associateBy { it.ticketId }
    val byTarget=links.groupBy { it.relatedId }
    val attached=links.groupBy { it.ticketId }
    return importItems.filter { it.batchId==batch }.map { item ->
        val ticket=current.getValue(item.ticketId)
        val confirmedElsewhere = item.bound && reviews.any { review ->
            review.manualMatch && review.ticketId == item.ticketId &&
                notices.any { it.id == review.observationId && it.businessKey == item.evidenceKey }
        }
        val reason=when {
            item.ticketId in purgedTickets -> "已彻底删除 · 保留来源以防重记"
            confirmedElsewhere -> "通知已独立确认此来源 · 保留关联与原账单"
            item.bound -> "解除本批手动匹配 · 保留原账单"
            !item.added -> "此前已有或同批匹配 · 保留"
            ticket.deletedAt!=null -> "已删除 · 保留历史"
            ticket.version!=1 -> "导入后已更正 · 保留"
            reviews.any { it.ticketId==item.ticketId } || byTarget[item.ticketId].orEmpty().isNotEmpty() || attached[item.ticketId].orEmpty().any {it.evidenceKey!=item.evidenceKey} ||
                allocations.any {it.purchaseId==item.ticketId} -> "已有新增关联 · 保留"
            else -> null
        }
        UndoLine(item.lineNumber,item.ticketId,reason==null,reason ?: "本批新增 · 移入回收站",if(item.bound && !confirmedElsewhere && item.ticketId !in purgedTickets) item.evidenceKey else null)
    }
}
fun Ledger.undoBatch(id: String,shown: List<UndoLine>)=atomic {
    val batch=requireNotNull(dao.batches().find {it.id==id}) { "批次不存在" }
    if(batch.undoneAt!=null) return@atomic
    val current=view().undoScope(id)
    require(current==shown) { "影响范围已变化，请重新查看撤销预览" }
    current.forEach { line -> line.release?.let {dao.detachSource(line.ticket,it);syncNumber(it)} }
    current.filter {it.remove}.forEach {recycle(it.ticket,1,false)}
    batch.undoneAt=System.currentTimeMillis();dao.updateBatch(batch)
}
