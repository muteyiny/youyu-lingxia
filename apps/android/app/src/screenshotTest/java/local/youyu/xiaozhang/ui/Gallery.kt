package local.youyu.xiaozhang.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import local.youyu.xiaozhang.R

/**
 * P7.5-02 组件画廊：每个纸页组件的典型与选中/停用/错误状态，用于和原型 css/app.css 逐项对照。
 * 渲染入口见 LayoutPreview.kt 的 GalleryPreview 与 tools/android-qa/RenderLayouts.java。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun ComponentGallery() {
    PaperTheme(isSystemInDarkTheme()) {
        Surface(color = colors.background) {
            Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PageHead("2026 年 11 月 18 日 · 周三", "组件画廊", "P7.5-02 纸页组件", eyebrowEnd = "本地账本")
                SegSwitch(listOf("资产", "预算", "分类"), 0, {})
                SegSwitch(listOf("支出", "收入"), 1, {}, type = true)
                RuleTitle("按钮", note = "btn")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaperButton("取消", {}, Modifier.weight(1f))
                    PaperButton("保存", {}, Modifier.weight(1f), tone = ButtonTone.Primary)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaperButton("账本管理", {}, tone = ButtonTone.Ghost, small = true)
                    PaperButton("记一笔还款", {}, small = true)
                    PaperButton("下一天", {}, tone = ButtonTone.Sage, small = true)
                    PaperButton("删除", {}, tone = ButtonTone.Danger, small = true)
                }
                PaperButton("新建账本", {}, Modifier.fillMaxWidth(), icon = R.drawable.ic_plus, enabled = false)
                RuleTitle("胶囊与标签")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PaperChip("全部", true, {}, small = true); PaperChip("支出", false, {}, small = true)
                    PaperChip("退款", false, {}, small = true); PaperChip("自定义", false, {}, soft = true)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("尾号 1234"); Pill("退款", PillTone.Refund); Pill("账户待确认", PillTone.Pending); Pill("转账", PillTone.Transfer)
                }
                SearchBox("", {}, "搜商家、备注或分类") { PaperIconButton(R.drawable.ic_filter, "筛选", {}, size = 32.dp, iconSize = 18.dp) }
                PaperField("账户名称", "青禾银行储蓄卡", {}, hint = "必填")
                PaperField("当前余额（元）", "", {}, placeholder = "留空则显示余额待完善", error = "金额格式不正确。")
                AmountField("12.34", {})
                Panel {
                    SetRow("账单附件入口", sub = "关闭后不再显示入口，已有附件保留") { PaperSwitch(true, {}) }
                    SetRow("减少动效", divider = false) { PaperSwitch(false, {}) }
                }
                Panel {
                    RowButton("资金账户", icon = R.drawable.ic_bank_card, sub = "3 个 · 已知资产 ¥20,880.50", onClick = {})
                    RowButton("外观", icon = R.drawable.ic_moon, sub = "浅色 / 深色 / 跟随系统", value = "跟随系统", divider = false, onClick = {})
                }
                SectionHead("数据与备份", link = "全部", onLink = {})
                KvList(listOf("已知资产" to "¥20,880.50", "信用欠款" to "− ¥1,600.00", "未知余额" to "1 个账户未计入"))
                NoteBox("净资产 = 已知资产 − 信用欠款。", "信用账户的欠款单独成块管理，不计入资金账户余额。")
                InlineNote("资金账户跨账本共用。汇总不含 1 个余额未知的账户。", attention = true)
                PaperBar(0.62f); PaperBar(1f, over = true); PaperBar(0.4f, kind = BarKind.Thin); PaperBar(0.3f, kind = BarKind.Mini)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    PaperAvatar("有余"); PaperAvatar("禾", size = 44.dp, background = paperColors.sage, glyphColor = paperColors.paper2)
                    PaperFab("新增一笔", {})
                }
                PickGrid(listOf("餐饮" to R.drawable.ic_noodles, "交通" to R.drawable.ic_subway, "购物" to R.drawable.ic_shopping_bag, "住宿" to R.drawable.ic_hotel)) { (name, icon), m ->
                    PickCell(name, icon, name == "交通", {}, m)
                }
                PaperEmpty("本月还没有分类支出", "记一笔之后，这里按金额排序显示。")
                Surface(color = paperColors.paper, shape = PaperShape.sheet) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        SheetGrab(); SheetHeader("偿还本金", {})
                        Box(Modifier.padding(20.dp)) { NoteBox("偿还本金只减少欠款与资金余额，不计入本月支出或收入。") }
                        SheetFooter { PaperButton("取消", {}, Modifier.weight(1f)); PaperButton("确认还款", {}, Modifier.weight(1f), tone = ButtonTone.Primary) }
                    }
                }
                PaperToast(ToastData(0, "已记账 ¥12.34 · 餐饮", "首页、账单与预算已同步", listOf(ToastAction("撤销") {}), false, 3200)) {}
                PaperToast(ToastData(1, "已移入回收站", null, listOf(ToastAction("撤回") {}), true, 3200)) {}
                PaperLoading("正在打开账本")
                PaperTabBar(Destination.entries, Destination.Home, { it.title }, { it.icon }, {}, badge = { if (it == Destination.Bills) 2 else null })
            }
        }
    }
}
