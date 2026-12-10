package local.youyu.xiaozhang.store

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

enum class StatementSource(val title: String) { WECHAT("微信"), ALIPAY("支付宝") }
data class TableLine(val number: Int, val cells: List<String>, val numeric: Set<Int> = emptySet(), val formula: Boolean=false)
data class FileEntry(val line: Int, val key: String, val direction: Direction, val date: LocalDateTime,
    val cents: Long, val merchant: String, val memo: String, val channel: String, val fee: Long, val status: String,
    val flow: String) {
    val proposedId by lazy { "im-"+fileHash(key.toByteArray()) }
}
data class LineIssue(val line: Int, val reason: String, val sourceKey: String? = null)
data class StatementFile(val source: StatementSource, val hash: String, val format: String,
    val mapping: String, val entries: List<FileEntry>, val issues: List<LineIssue>) {
    // Check the whole file before a row can claim a source key, including rows rejected by the parser.
    val conflicts: Map<String,String> by lazy {
        val rejected=issues.filter {it.sourceKey!=null}.groupBy {it.sourceKey}
        val groups=entries.filter {it.key.startsWith(source.name+":id:")}.groupBy {it.key}
        buildMap {
            for ((key, group) in groups) {
                val invalid=rejected[key].orEmpty()
                if(group.size==1 && invalid.isEmpty()) continue
                val first=group.first()
                val fields=buildList {
                    if(group.any {it.cents!=first.cents}) add("金额")
                    if(group.any {it.direction!=first.direction || it.flow!=first.flow}) add("方向")
                    if(group.any {it.date!=first.date}) add("交易时间")
                    if(group.any {it.fee!=first.fee}) add("手续费")
                }
                if(fields.isEmpty() && invalid.isEmpty()) continue
                val lines=(group.map {it.line}+invalid.map {it.line}).sorted().joinToString("、")
                val reasons=buildList {
                    if(fields.isNotEmpty()) add(fields.joinToString("、")+"不一致")
                    invalid.forEach {add("第 "+it.line+" 行"+it.reason)}
                }
                put(key,"同一交易号第 "+lines+" 行"+reasons.joinToString("；")+"。整组跳过，请核对源文件。")
            }
        }
    }
}

internal fun fileHash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes).joinToString("") { "%02x".format(java.util.Locale.ROOT,it) }
fun externalKey(source: StatementSource, external: String): String {
    require(external.isNotBlank() && external.length<=160) { "交易号无效" }
    return source.name + ":id:" + fileHash(external.trim().toByteArray())
}

// Physical record start lines survive quoted fields containing line breaks.
internal fun csvLines(text: String): List<TableLine> {
    val records = mutableListOf<TableLine>()
    val cells = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    var closed = false
    var line = 1
    var start = 1
    var i = 0
    fun finishField() {
        require(cells.size<100) { "第 "+start+" 行列数过多" }
        cells.add(field.toString())
        field.setLength(0)
        closed=false
    }
    fun finishRow() {
        finishField()
        if(cells.any { it.isNotBlank() }) records.add(TableLine(start,cells.toList()))
        require(records.size<=5100) { "每次最多读取 5000 笔明细，请分期间导出" }
        cells.clear()
    }
    while(i<text.length) {
        val c=text[i++]
        if(c=='\r' || c=='\n') {
            if(c=='\r' && text.getOrNull(i)=='\n') i++
            if(quoted) field.append('\n') else finishRow()
            line++
            if(!quoted) start=line
        } else if(quoted) {
            if(c=='"') {
                if(text.getOrNull(i)=='"') { field.append('"'); i++ }
                else { quoted=false; closed=true }
            } else field.append(c)
        } else when {
            c==',' -> finishField()
            c=='"' && field.isEmpty() && !closed -> quoted=true
            else -> {
                require(!closed && c!='"') { "第 "+start+" 行引号格式有误" }
                field.append(c)
            }
        }
    }
    require(!quoted) { "第 "+start+" 行引号未闭合" }
    finishRow()
    return records
}

object StatementReader {
    const val MAX_BYTES = 4*1024*1024
    private val clock = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(java.time.format.ResolverStyle.STRICT)

    private val completed=setOf("支付成功","交易成功","已收钱","已转账","对方已收钱","已到账","还款成功","转账成功","到账成功")
    private val refundCompleted=setOf("退款成功","部分退款成功","全额退款成功","退款到账")
    private val refundedPurchase=setOf("已退款","已全额退款","已部分退款","部分退款","全额退款")
    private val wechatRefundedAmount=Regex("""已(?:部分|全额)?退款[(（][¥￥]?[0-9]+(?:\.[0-9]{1,2})?[)）]""")

    private fun direction(source: StatementSource, type: String, state: String, flow: String, goods: String): Direction {
        val refundType=type in setOf("退款","部分退款","全额退款","退款到账","消费退款") || when(source) {
            StatementSource.WECHAT -> type in setOf("商户消费-退款","商户退款","转账退款")
            StatementSource.ALIPAY -> type in setOf("交易退款","售后退款")
        }
        val purchaseMark=state in refundedPurchase ||
            source==StatementSource.WECHAT && wechatRefundedAmount.matches(state)
        require(state in completed || state in refundCompleted || purchaseMark) {
            "交易状态待核对："+state.ifEmpty {"空"}
        }
        val movement=when {
            type in setOf("信用卡还款","信用还款","花呗还款") || type=="信用借还" && goods in setOf("信用卡还款","花呗还款") -> Direction.REPAYMENT
            type in setOf("自有账户转账","零钱提现","零钱充值","余额提现","余额充值") -> Direction.TRANSFER
            else -> null
        }
        if(refundType || type.contains("退款") || state in refundCompleted || purchaseMark) {
            val unknownRefundType=type.contains("退款") && !refundType
            if(movement==null && !unknownRefundType) {
                if(flow=="收入" && (refundType || state in refundCompleted)) return Direction.REFUND
                if(flow=="支出" && purchaseMark && !refundType) return Direction.EXPENSE
            }
            throw IllegalArgumentException("退款方向待核对（"+type+" / "+state+" / "+flow+"），请核实原消费与实际到账明细")
        }
        return movement ?: when(flow) {
            "支出" -> Direction.EXPENSE
            "收入" -> Direction.INCOME
            else -> throw IllegalArgumentException("收支方向或交易类型待核对："+type+" / "+flow)
        }
    }

    fun read(bytes: ByteArray): StatementFile {
        require(bytes.size in 1..MAX_BYTES) { "账单文件为空或超过 4 MiB" }
        val hash=fileHash(bytes)
        if(bytes.size>=4 && bytes[0]==0x50.toByte() && bytes[1]==0x4b.toByte())
            return fromTable(StatementXlsx.read(bytes),hash,"XLSX")
        fun decode(charset:java.nio.charset.Charset)=charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        var encoding="UTF-8"
        val text=try {decode(Charsets.UTF_8)} catch(e:CharacterCodingException) {
            encoding="GB18030"
            try {decode(java.nio.charset.Charset.forName(encoding))}
            catch(bad:CharacterCodingException){throw IllegalArgumentException("CSV 编码不受支持，请使用 UTF-8 或 GB18030")}
        }
        return fromTable(csvLines(text.removePrefix("\uFEFF")),hash,"CSV · "+encoding)
    }

    internal fun fromTable(table: List<TableLine>, hash: String, format: String): StatementFile {
        val header=table.indexOfFirst { row -> row.cells.any { it.trim()=="交易时间" } }
        require(header>=0) { "未找到交易时间表头，请选择微信或支付宝的交易明细" }
        val names=table[header].cells.map { it.trim().replace('（','(').replace('）',')') }
        val source=when {
            "当前状态" in names || "交易单号" in names -> StatementSource.WECHAT
            "交易状态" in names && "交易订单号" in names -> StatementSource.ALIPAY
            else -> throw IllegalArgumentException("无法识别来源：请核对微信或支付宝交易明细表头")
        }
        fun column(vararg aliases: String): Int {
            val result=names.withIndex().filter { it.value in aliases }
            require(result.size==1) { "表头缺失或重复："+aliases.joinToString(" / ") }
            return result.single().index
        }
        val date=column("交易时间"); val kind=column("交易类型","交易分类"); val merchant=column("交易对方")
        val flow=column("收/支"); val amount=column("金额(元)","金额"); val channel=column("支付方式","收/付款方式")
        val status=column("当前状态","交易状态"); val order=column("交易单号","交易订单号")
        fun optionalColumn(vararg aliases: String): Int =
            if (aliases.none { it in names }) -1 else column(*aliases)
        val memo = optionalColumn("备注")
        val goods = optionalColumn("商品", "商品说明")
        val fee = optionalColumn("手续费(元)")
        val mapped=listOf(date to "业务日期",kind to "交易类型",merchant to "商家",flow to "收支方向",amount to "交易金额",channel to "原付款渠道",status to "有效状态",order to "来源交易号").joinToString("；") { (i,label)->names[i]+" → "+label }
        val rows=mutableListOf<FileEntry>(); val issues=mutableListOf<LineIssue>()
        for (row in table.drop(header+1)) {
            fun cell(n: Int)=row.cells.getOrNull(n).orEmpty().trim()
            var reliableKey: String?=null
            try {
                require(order !in row.numeric || cell(order).matches(Regex("[0-9]{1,15}"))) {"长交易号须为文本，无法确认电子表格中的精度"}
                val external=cell(order)
                if(external !in setOf("","/","-","--","无","未知","N/A","NULL")) reliableKey=externalKey(source,external)
                val key=reliableKey ?: source.name+":row:"+hash+":"+row.number
                require(row.cells.drop(names.size).none {it.isNotBlank()} && row.cells.size>maxOf(date,kind,merchant,flow,amount,status)) {"字段数量与表头不符"}
                require(!row.formula) {"明细含公式，请核对原始值"}
                fun money(n: Int, zeroAllowed: Boolean = false) =
                    Money.parse(cell(n).removePrefix("¥").removePrefix("￥").trim(), zeroAllowed)
                val state=cell(status)
                val direction=direction(source,cell(kind),state,cell(flow),cell(goods))
                val whenPaid=try {
                    if(date in row.numeric) {
                        val serial=cell(date).toBigDecimalOrNull()
                        require(serial!=null && serial>=java.math.BigDecimal("61") && serial<java.math.BigDecimal("2958466")) {"工作表日期序列无效"}
                        LocalDateTime.of(1899,12,30,0,0).plusSeconds(serial.multiply(java.math.BigDecimal("86400")).setScale(0,java.math.RoundingMode.HALF_UP).longValueExact())
                    } else LocalDateTime.parse(cell(date),clock)
                }
                    catch(e: DateTimeParseException) { throw IllegalArgumentException("交易时间应为 YYYY-MM-DD HH:mm:ss") }
                require(whenPaid.year in 1900..9999) { "日期超出范围" }
                val note=listOf(cell(goods),cell(memo)).filter { it.isNotEmpty() && it!="/" }.distinct().joinToString("\n")
                require(cell(merchant).length<=128 && note.length<=1000 && cell(channel).length<=128) { "商家、备注或付款渠道过长" }
                val extra=if(cell(fee) in setOf("","/","-","0","0.00")) 0L else money(fee)
                require(extra==0L || direction==Direction.REPAYMENT) { "请单列实际手续费后核对" }
                val principal = money(amount, zeroAllowed = direction == Direction.REPAYMENT && extra > 0)
                rows.add(FileEntry(row.number,key,direction,whenPaid,principal,cell(merchant),note,cell(channel),extra,state,cell(flow)))
            } catch(e: IllegalArgumentException) { issues.add(LineIssue(row.number,requireNotNull(e.message),reliableKey)) }
        }
        require(rows.size+issues.size<=5000) { "每次最多导入 5000 笔" }
        require(rows.isNotEmpty() || issues.isNotEmpty()) { "表头之后没有交易明细" }
        return StatementFile(source,hash,format,mapped,rows,issues)
    }
}
