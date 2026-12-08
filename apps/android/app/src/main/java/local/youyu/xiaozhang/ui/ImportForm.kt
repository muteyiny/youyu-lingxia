package local.youyu.xiaozhang.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import java.io.IOException
import java.util.UUID
import local.youyu.xiaozhang.store.*


@Composable internal fun ColumnScope.ImportForm(model: LedgerModel,data: LedgerView,initialBook: String,close: ()->Unit) {
    val resolver=LocalContext.current.contentResolver
    var book by rememberSaveable {mutableStateOf(initialBook)}
    var batchId by rememberSaveable {mutableStateOf("")}
    var selectedBatch by rememberSaveable {mutableStateOf<String?>(null)}
    var file by remember {mutableStateOf<StatementFile?>(null)}
    var choices by remember {mutableStateOf(mapOf<Int,ImportChoice>())}
    var status by remember {mutableStateOf("")}
    var page by remember {mutableIntStateOf(0)}
    var detail by remember {mutableStateOf<Int?>(null)}
    var showUndo by remember {mutableStateOf(false)}
    var showMapping by remember {mutableStateOf(false)}
    val launch=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri==null) status="已取消选择文件" else model.run({
            val bytes=resolver.openInputStream(uri)?.use {Images.readLimited(it,StatementReader.MAX_BYTES)} ?: throw IOException()
            StatementReader.read(bytes)
        }) { parsed->file=parsed;choices=emptyMap();page=0;detail=null;status="";selectedBatch=null
            batchId=UUID.randomUUID().toString() }
    }
    val parsed=file
    val plan=remember(data,parsed,book,choices){parsed?.let {data.previewImport(it,book,choices)}}
    val batch=data.batches.find {it.id==selectedBatch}
    val scope=remember(data,batch){batch?.let {data.undoScope(it.id)}.orEmpty()}
    EditorSheet(if(batch==null) "导入账单文件" else "导入批次", close, !model.busy, footer={
        when {
            batch!=null && showUndo && batch.undoneAt==null -> Save(model,"确认撤销批次"){model.run({
                model.store.undoBatch(batch.id,scope)
            }){showUndo=false;status="批次已撤销"}}
            batch!=null -> Action("返回导入"){selectedBatch=null;file=null;showUndo=false;status=""}
            parsed!=null && plan!=null -> PrimaryButton({
                model.run({model.store.confirmImport(batchId,parsed,choices,plan)}) {selectedBatch=it;file=null;status="已确认导入"}
            },Modifier.fillMaxWidth(),enabled=!model.busy && plan.count(ImportDisposition.REVIEW)==0 &&
                plan.rows.any {it.action==ImportDisposition.NEW || it.action==ImportDisposition.MATCH}){Text("确认导入")}
            else -> PrimaryButton({launch.launch(arrayOf("*/*"))},Modifier.fillMaxWidth(),enabled=!model.busy){Text("选择账单文件")}
        }
    }) {
        if(status.isNotEmpty()) Note(status)
        if(batch!=null) {
            val items=data.importItems.filter {it.batchId==batch.id}
            Note(StatementSource.valueOf(batch.source).title+" · "+data.book(batch.bookId).name)
            AmountLine("新增 / 已匹配 / 跳过",items.count {it.added}.toString()+" / "+items.count {!it.added}+" / "+batch.skipped)
            if(batch.undoneAt!=null) Note("批次已撤销。保留的来源仍匹配历史，可恢复的账单在最近删除中显示。已解除的手动匹配须重新核对。")
            else if(showUndo) {
                Label("撤销影响范围")
                Note("将移入回收站 "+scope.count {it.remove}+" 笔；已更正、已关联及此前已有的账单保留。")
                scope.take((page+1)*20).forEach {Note("第 "+it.line+" 行 · "+it.reason)}
                if(scope.size>(page+1)*20) Action("查看更多"){page++}
                Note("撤销后再导入仍识别本批新增账单；解除的手动匹配会重新核对。")
            } else Action("查看撤销范围"){showUndo=true;page=0}
        } else if(parsed==null || plan==null) {
            Note("选择微信 CSV／XLSX 或支付宝 CSV 交易明细。先核对新增账单与余额影响，再确认入账。")
            if(data.batches.isNotEmpty()) {
                Label("导入历史")
                data.batches.take((page+1)*20).forEach { b ->
                    val date=java.time.Instant.ofEpochMilli(b.createdAt).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
                    Action(StatementSource.valueOf(b.source).title+" · "+data.book(b.bookId).name+" · "+date.toString().take(16)+(if(b.undoneAt!=null) " · 已撤销" else "")) {
                        selectedBatch=b.id;showUndo=false;page=0;status=""
                    }
                }
                if(data.batches.size>(page+1)*20) Action("更多批次"){page++}
            }
        } else {
            Note(parsed.source.title+" · "+parsed.format)
            Pick("入账账本",data.books.map {it.id to it.name},book){book=it;choices=emptyMap()}
            val dates=parsed.entries.map {it.date.toLocalDate()}
            if(dates.isNotEmpty()) Note(dates.minOrNull().toString()+" 至 "+dates.maxOrNull())
            Label("导入预览")
            Note("新增 "+plan.count(ImportDisposition.NEW)+" · 已匹配 "+plan.count(ImportDisposition.MATCH)+
                " · 疑似重复 "+plan.count(ImportDisposition.REVIEW)+" · 异常 "+(parsed.issues.size+plan.count(ImportDisposition.INVALID)))
            GhostButton({showMapping=!showMapping}){Text("查看字段映射")}
            if(showMapping) Note(parsed.mapping)
            Note("点明细可选择分类和实际资金账户。待确认账户不改变余额；早于余额基准的账只计历史统计。异常行跳过。")
            val lines=(parsed.issues.map {it.line}+plan.rows.map {it.entry.line}).sorted()
            val rows=remember(plan){plan.rows.associateBy {it.entry.line}}
            val errors=remember(parsed){parsed.issues.associateBy {it.line}}
            for(n in lines.drop(page*20).take(20)) {
                val row=rows[n]
                if(row==null) {Note("第 "+n+" 行 · "+errors.getValue(n).reason,colors.error);continue}
                val e=row.entry;val c=choices[n] ?: ImportChoice()
                fun change(v: ImportChoice){choices=choices+(n to v)}
                Panel(Modifier.clickable {detail=if(detail==n) null else n}) {
                    AmountLine("第 "+n+" 行 · "+e.merchant,e.direction.title+" "+Money.display(e.cents))
                    Note(e.date.toString().replace('T',' ')+" · "+e.status+" · 文件所列付款方式 "+e.channel.ifBlank {"未提供"})
                    Note(when(row.action){ImportDisposition.NEW->"新增";ImportDisposition.MATCH->"已匹配";ImportDisposition.REVIEW->"疑似重复";ImportDisposition.INVALID->"异常";else->"跳过"}+" · "+row.impact)
                    row.occupied.forEach { (id,lines) ->
                        val target=data.entries.first {it.ticketId==id}
                        Note(data.billName(target)+" · "+id.takeLast(6)+" 已由第 "+lines.joinToString("、")+" 行匹配")
                    }
                    if(row.observationNote.isNotEmpty()) Note(row.observationNote)
                    if(e.fee>0) Note("另计实际手续费 "+Money.display(e.fee))
                }
                if(detail==n && e.key !in parsed.conflicts) {
                    if (row.needsAcceptance) {
                        if (!c.acceptDifference) Action("已核对分歧，按文件预览"){change(c.copy(acceptDifference=true))}
                        else Action("撤回分歧确认"){change(c.copy(acceptDifference=false))}
                    }
                    val dual=e.direction==Direction.REPAYMENT || e.direction==Direction.TRANSFER
                    if(row.action!=ImportDisposition.MATCH || row.candidates.isNotEmpty()) {
                        val options=data.accounts.filter {!(dual || e.direction==Direction.INCOME) || !it.isCredit}
                        Pick(if(dual) "转出或付款账户" else "实际资金账户",listOf(null to "待确认")+options.map {it.id to data.accountCaption(it)},row.draft?.account ?: c.account){change(c.copy(account=it,accountChosen=true))}
                        if(dual) Pick("转入或待还账户",listOf(null to "待确认")+data.accounts.filter {it.isCredit==(e.direction==Direction.REPAYMENT)}.map {it.id to data.accountCaption(it)},c.other){change(c.copy(other=it))}
                        e.categoryType()?.let { kind ->
                            val pending = pendingCategory(book,kind)
                            val categories = data.categoryChoices(book,kind)
                            val options = listOf(pending to (categories.find { it.id==pending }?.name ?: "待分类")) +
                                categories.filter { it.id!=pending }.map { it.id to it.name }
                            Pick("分类",options,row.draft?.category ?: c.category ?: pending) { change(c.copy(category=it)) }
                        }
                        if(row.candidates.isNotEmpty() || row.occupied.isNotEmpty() || row.action==ImportDisposition.REVIEW) {
                            row.candidates.forEach {id -> val r=data.entries.first {it.ticketId==id}
                                Action("匹配 "+data.billName(r)+" · "+data.book(r.bookId).name+" · "+id.takeLast(6)){change(c.copy(decision=ImportDisposition.MATCH,match=id))} }
                            Action("确认为另一笔新增"){change(c.copy(decision=ImportDisposition.NEW,match=null))}
                        }
                        if(c.decision==ImportDisposition.MATCH || c.decision==ImportDisposition.NEW)
                            Action("取消选择"){change(c.copy(decision=null,match=null))}
                        Action(if(c.decision==ImportDisposition.SKIP) "恢复此行" else "跳过此行"){change(c.copy(decision=if(c.decision==ImportDisposition.SKIP) null else ImportDisposition.SKIP,match=null))}
                    } else Note("保留已有账单及手动更正。")
                }
            }
            if(page>0) Action("上一页"){page--}
            if((page+1)*20<lines.size) Action("下一页"){page++}
            Action("取消预览"){file=null;status="已取消预览，账本未写入";page=0}
        }
    }
}
