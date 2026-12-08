package local.youyu.xiaozhang.store

import java.io.OutputStream
import java.time.LocalDate

data class ExportRange(val book: String?, val start: LocalDate, val end: LocalDate) {
    init { require(end>=start) { "结束日不能早于起始日" } }
}
fun LedgerView.exportRows(range: ExportRange)=entries.filter { r ->
    r.deletedAt==null && (range.book==null || r.bookId==range.book) &&
        r.day>=range.start.toString() && r.day<=range.end.toString()
}.sortedWith(compareBy({it.day},{it.occurredAt},{it.ticketId}))

object BillCsv {
    val header=listOf("日期","账本","类型","分类","资金账户","对方账户","付款渠道","商家","备注","金额(元)","本金或原额(元)","手续费(元)","净支出(元)","收入(元)")
    private fun quote(value:String)="\""+value.replace("\"","\"\"")+"\""
    private fun textCell(value:String):String {
        val first=value.trimStart {it.isWhitespace() || it=='\uFEFF' || it.isISOControl()}.firstOrNull()
        val protect=first in listOf('=','+','-','@','＝','＋','－','＠') || value.firstOrNull() in listOf('\t','\r','\n')
        return quote(if(protect) "'"+value else value)
    }
    fun write(data: LedgerView,range: ExportRange,output: OutputStream):Int {
        val rows=data.exportRows(range)
        val channels=data.sourceChannels()
        output.bufferedWriter(Charsets.UTF_8).use {w->
            w.write("\uFEFF"+header.joinToString(",")+"\r\n")
            for(r in rows) {
                val net=r.netSpend()?.cents ?: 0L
                val income=if(r.type==Direction.INCOME) r.cents else 0L
                val text=listOf(r.day,data.book(r.bookId).name,r.type.title,r.categoryId?.let {data.category(it).name}.orEmpty(),
                    data.account(r.accountId)?.let(data::accountCaption) ?: "账户待确认",data.account(r.otherAccountId)?.let(data::accountCaption).orEmpty(),
                    channels[r.ticketId].orEmpty(),r.merchant,r.memo)
                w.write(text.joinToString(",") {textCell(it)})
                w.write(","+listOf(income-net,r.cents,r.feeCents,net,income).joinToString(",") {Money.decimal(it)}+"\r\n")
            }
        }
        return rows.size
    }
}
