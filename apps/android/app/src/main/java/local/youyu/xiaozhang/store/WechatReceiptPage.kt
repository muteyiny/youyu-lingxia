package local.youyu.xiaozhang.store

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

internal data class ReceivedTransfer(val cents: Long, val at: Long?, val businessKey: String?, val explicitYuan: Boolean = true)

internal object WechatReceiptPage {
    val source = PaymentSource.WECHAT
    private val complete = Regex("^(?:你已(?:收款|收钱|收取)|已收款|已收钱|收款到账|收款成功|已到账|已成功收款|已存入零钱|已转入零钱)(?:$|[，,。\\s])")
    private val excluded = Regex("对方已收|对方已领|等待对方|待收款|待领取|已退还|已退回|已过期|尚未到账|待确认收款|对方已确认|已退款|收款方已收|已被领取|美元|港币|港元|日元|欧元|USD|JPY|HKD|[€$]")
    private val amountLabels = setOf("转账金额","收款金额","到账金额","实收金额")
    private val times = setOf("收款时间","到账时间")
    private val numbers = setOf("交易单号","微信支付交易单号","交易号")
    private val order = Regex("[A-Za-z0-9][A-Za-z0-9_-]{3,95}")
    private val numeric = """(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,9})(?:\.[0-9]{1,2})?"""
    private val cash = Regex("""(?:[¥￥]\s*($numeric)|($numeric)\s*元)""")
    private val simple = Regex("""[+＋]?($numeric)""")
    private val dateTime = DateTimeFormatter.ofPattern("uuuu-M-d HH:mm:ss").withResolverStyle(ResolverStyle.STRICT)

    fun time(text: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val clean = text.trim().replace('年','-').replace('月','-').replace("日","").replace('/','-')
        return try {
            val local = LocalDateTime.parse(clean,dateTime)
            val offset = zone.rules.getValidOffsets(local).singleOrNull() ?: return null
            local.takeIf { it.year in 1900..9999 }?.toInstant(offset)?.toEpochMilli()
        } catch (_: DateTimeParseException) { null }
    }

    // Called only on one bounded, verified detail-window snapshot. Values are never logged.
    fun parse(lines: List<String>, zone: ZoneId = ZoneId.systemDefault()): ReceivedTransfer? {
        if (lines.none(complete::containsMatchIn) || lines.any(excluded::containsMatchIn)) return null
        if (lines.none { it.contains("转账") || it.contains("零钱") || it in times }) return null
        val amounts = mutableSetOf<Long>()
        val orders = mutableSetOf<String>()
        val dates = mutableSetOf<Long>()
        var explicitYuan = false
        var anchored = false
        var invalidDate = false
        var invalidOrder = false
        fun readMoney(raw: String, bare: Boolean): Boolean {
            val value = raw.trim()
            val groups = cash.matchEntire(value)?.groupValues
            val number = groups?.drop(1)?.firstOrNull { it.isNotEmpty() }
                ?: simple.matchEntire(value)?.takeIf { bare }?.groupValues?.get(1)
            val cents = number?.replace(",","")?.let(Money::preview)?.takeIf { it in 1..MAX_CENTS } ?: return false
            if (groups != null) explicitYuan = true
            amounts += cents
            return true
        }
        for ((i, line) in lines.withIndex()) {
            val label = line.substringBefore('：').substringBefore(':').trim()
            val inline = line.drop(label.length).trimStart('：',':',' ')
            val next = lines.getOrNull(i+1).orEmpty()
            val value = inline.ifEmpty { next }
            when (label) {
                in times -> time(value,zone)?.let(dates::add) ?: run { invalidDate = true }
                in numbers -> if (order.matches(value)) orders += value else invalidOrder = true
                in amountLabels -> {
                    if (!readMoney(if (value in setOf("¥","￥")) value+lines.getOrNull(i+2).orEmpty() else value,true)) return null
                    anchored = true
                }
            }
            val nearStatus = listOfNotNull(lines.getOrNull(i-1),next).any(complete::containsMatchIn)
            if (nearStatus && (cash.matches(line) || simple.matches(line) && '.' in line || line in setOf("¥","￥"))) anchored = true
            val standalone = line in setOf("¥","￥")
            if (standalone && !readMoney(line+next,false)) return null
            if (!standalone && (line.startsWith("¥") || line.startsWith("￥") || cash.matches(line))) {
                if (!readMoney(line,false)) return null
            } else if (nearStatus && simple.matches(line) && '.' in line) readMoney(line,true)
        }
        if (!anchored) return null
        val cents = amounts.singleOrNull() ?: return null
        val key = orders.singleOrNull()?.takeUnless { invalidOrder }?.let { externalKey(StatementSource.WECHAT,it) }
        return ReceivedTransfer(cents,dates.singleOrNull()?.takeUnless { invalidDate },key,explicitYuan)
    }
}
