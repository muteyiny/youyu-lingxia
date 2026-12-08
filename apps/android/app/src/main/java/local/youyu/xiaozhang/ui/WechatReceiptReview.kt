package local.youyu.xiaozhang.ui

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.WechatReceipt
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val receiptTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private fun receiptTimeLabel(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(receiptTime)

@Composable internal fun WechatReceiptReview(model: LedgerModel, data: LedgerView, page: WechatReceipt) {
    var expanded by rememberSaveable(page.id,page.state) { mutableStateOf(false) }
    Panel {
        AmountLine("转账收款",Money.display(page.cents))
        val linked = data.entries.find { it.ticketId == page.ticketId }
        when (page.state) {
            "LINKED" -> {
                Note(if (linked == null || linked.deletedAt != null) "关联账单已删除" else
                    "已关联收入 · "+data.book(linked.bookId).name+" · "+linked.day)
                if (linked != null && linked.deletedAt == null && linked.accountId == null)
                    Note("账户待确认，可到账单详情补选收款账户。")
            }
            "DISMISSED" -> Note("已忽略这次查看")
            else -> {
                Note("查看时间 · "+receiptTimeLabel(page.seenAt))
                page.receivedAt?.let { Note("页面到账时间 · "+receiptTimeLabel(it)) }
                if (page.state == "CONFLICT") Note("同一交易号的信息有分歧，请核对已有账单。")
                else {
                    if (page.businessKey == null) Note("页面没有提供可核对的交易号。每次打开都可能是同一笔，请先核对已有收入。")
                    Action(if (expanded) "收起收款核对" else "核对这笔收款") { expanded = !expanded }
                    if (expanded) ReceiptConfirmation(model,data,page)
                }
                Action("忽略这次查看") { model.run({ model.store.dismissWechatReceipt(page.id) }) }
            }
        }
    }
}

@Composable private fun ReceiptConfirmation(model: LedgerModel, data: LedgerView, page: WechatReceipt) {
    val known = page.receivedAt?.takeIf { it <= page.seenAt }
    var entered by rememberSaveable(page.id) { mutableStateOf("") }
    val at = known ?: WechatReceiptPage.time(entered)
    if (known == null) Field("实际到账时间（年-月-日 时:分:秒）",entered,{ entered=it })
    if (at == null) { Note("按页面凭证填写，例如 2026-12-04 09:30:00。"); return }
    val matches = data.receiptCandidates(page,at)
    var separate by rememberSaveable(page.id,at,matches.map { it.ticketId }) { mutableStateOf(false) }
    if (matches.isNotEmpty()) {
        Label("同日同额的已有收入")
        matches.forEach { bill ->
            Action("关联已有收入 · "+data.book(bill.bookId).name+" · "+receiptTimeLabel(bill.occurredAt)+" · "+data.billName(bill)+" · "+bill.ticketId.takeLast(6)) {
                model.run({ model.store.confirmWechatReceipt(page.id,at,bill.bookId,null,bill.ticketId,emptySet()) })
            }
        }
        ToggleRow("已核对，这是另一笔收入",separate) { separate=it }
        if (!separate) return
    }
    var book by rememberSaveable { mutableStateOf(data.profile.defaultBookId) }
    var account by rememberSaveable { mutableStateOf<String?>(null) }
    Pick("计入账本",data.books.map { it.id to it.name },book) { book=it }
    val accounts = data.accounts.filterNot { it.isCredit }.map { it.id to data.accountCaption(it) }
    Pick("收款账户",listOf(null to "账户待确认")+accounts,account) { account=it }
    Save(model,"确认记为收入") {
        model.run({ model.store.confirmWechatReceipt(page.id,at,book,account,null,matches.mapTo(mutableSetOf()){it.ticketId}) })
    }
}
