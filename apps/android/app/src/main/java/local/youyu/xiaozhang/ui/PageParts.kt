package local.youyu.xiaozhang.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.Direction
import local.youyu.xiaozhang.store.ExpenseIcon
import local.youyu.xiaozhang.store.LedgerDb.Category
import local.youyu.xiaozhang.store.LedgerDb.Account
import local.youyu.xiaozhang.store.Money
import local.youyu.xiaozhang.store.isCredit

private val Category.resolvedExpenseIcon get() = expenseIcon ?: ExpenseIcon.forName(name)

internal fun categoryIcon(category: Category): Int =
    if (category.direction == Direction.EXPENSE.name) category.resolvedExpenseIcon.glyph.drawable else incomeIcon(category.name)

@Composable internal fun categoryColor(category: Category): Color =
    if (category.direction == Direction.EXPENSE.name) category.resolvedExpenseIcon.glyph.tint else incomeColor(category.name)

private fun incomeIcon(name: String): Int = when (name) {
    "餐饮", "美食", "外卖" -> R.drawable.ic_fn_food
    "饮品", "咖啡", "奶茶" -> R.drawable.ic_fn_coffee
    "交通", "出行", "打车", "地铁" -> R.drawable.ic_fn_transit
    "购物", "日用", "服饰", "网购" -> R.drawable.ic_fn_shop
    "住宿", "住房", "房租", "家居", "水电" -> R.drawable.ic_fn_home_cat
    "娱乐", "游戏", "影音" -> R.drawable.ic_fn_game
    "医疗", "健康", "药品" -> R.drawable.ic_fn_health
    "学习", "教育", "书籍" -> R.drawable.ic_fn_book
    "通讯", "数码", "电子" -> R.drawable.ic_fn_bolt
    "人情", "礼物", "社交" -> R.drawable.ic_fn_gift
    "旅行", "门票", "旅游" -> R.drawable.ic_fn_plane
    "宠物" -> R.drawable.ic_fn_pet
    "工资", "薪酬", "奖金", "其他收入", "理财" -> R.drawable.ic_fn_salary
    else -> R.drawable.ic_fn_tag
}

/** 分类专属流光主题色（与 HTML 预览版配色对齐）。 */
private fun incomeColor(name: String): Color = when (name) {
    "餐饮", "美食", "外卖" -> Color(0xFFF59E0B)
    "饮品", "咖啡", "奶茶" -> Color(0xFFD97706)
    "交通", "出行", "打车", "地铁" -> Color(0xFF0EA5E9)
    "购物", "日用", "服饰", "网购" -> Color(0xFFEC4899)
    "住宿", "住房", "房租", "家居", "水电" -> Color(0xFF6366F1)
    "娱乐", "游戏", "影音" -> Color(0xFF8B5CF6)
    "医疗", "健康", "药品" -> Color(0xFFE11D48)
    "学习", "教育", "书籍" -> Color(0xFF2563EB)
    "通讯", "数码", "电子" -> Color(0xFF06B6D4)
    "人情", "礼物", "社交" -> Color(0xFFF43F5E)
    "旅行", "门票", "旅游" -> Color(0xFF14B8A6)
    "宠物" -> Color(0xFFF97316)
    "工资", "薪酬", "奖金", "其他收入", "理财" -> Color(0xFF10B981)
    else -> Color(0xFF3B82F6)
}

/** 没有分类的账单（转账、还本金、退款）按类型取图标。 */
internal fun directionIcon(type: Direction): Int = when (type) {
    Direction.TRANSFER -> R.drawable.ic_fn_transfer
    Direction.REPAYMENT -> R.drawable.ic_fn_card
    Direction.REFUND -> R.drawable.ic_fn_refresh
    else -> R.drawable.ic_fn_tag
}

/** 账户图标：信用账户为卡片，带尾号的为银行卡，其余为钱包。 */
internal fun accountIcon(account: Account): Int = when {
    account.isCredit -> R.drawable.ic_fn_card
    account.tail.isNotEmpty() -> R.drawable.ic_fn_chip
    else -> R.drawable.ic_fn_wallet
}

internal fun LocalDate.weekCn() = "周" + "一二三四五六日"[dayOfWeek.value - 1]
internal fun LocalDate.cnDate() = "$year 年 $monthValue 月 $dayOfMonth 日"
internal fun LocalDate.cnMonthDay() = "$monthValue 月 $dayOfMonth 日"
internal fun YearMonth.cnMonth() = "$year 年 $monthValue 月"

/**
 * 金额高亮排版：¥ 与小数位适度缩小，整数位粗体等宽数字。
 * 语义文本与 Money.display 完全相同，读屏与页面测试不受分段样式影响。
 */
@Composable internal fun HeroAmount(cents: Long, style: TextStyle, modifier: Modifier = Modifier,
                                    currencySize: TextUnit = 15.sp, fractionSize: TextUnit = 18.sp, color: Color = paperColors.ink) {
    val text = Money.display(cents)
    val dot = text.lastIndexOf('.')
    val soft = paperColors.ink2
    Text(buildAnnotatedString {
        withStyle(SpanStyle(fontFamily = PaperSans, fontSize = currencySize, color = soft)) { append(text.substring(0, 1)) }
        append(if (dot > 0) text.substring(1, dot) else text.substring(1))
        if (dot > 0) withStyle(SpanStyle(fontSize = fractionSize, color = soft)) { append(text.substring(dot)) }
    }, modifier, color = color, style = style, maxLines = 1)
}

/** 页面级轻提示入口，由 LedgerApp 提供。 */
internal val LocalToasts = staticCompositionLocalOf<PaperToastState> { error("PaperToastState 未提供") }
