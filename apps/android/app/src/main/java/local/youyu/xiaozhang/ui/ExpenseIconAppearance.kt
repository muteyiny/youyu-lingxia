package local.youyu.xiaozhang.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.ExpenseIcon

internal data class CategoryGlyph(val drawable: Int, val color: Color)

internal val CategoryGlyph.tint: Color
    @Composable get() = if (paperColors.dark) lerp(color, Color.White, 0.65f) else color

internal val ExpenseIcon.glyph: CategoryGlyph
    get() = expenseGlyphs.getValue(this)

private val expenseGlyphs = mapOf(
    ExpenseIcon.Dining to CategoryGlyph(R.drawable.ic_fn_expense_dining, Color(0xFFA14C0E)),
    ExpenseIcon.Transit to CategoryGlyph(R.drawable.ic_fn_expense_transit, Color(0xFF286594)),
    ExpenseIcon.Shopping to CategoryGlyph(R.drawable.ic_fn_expense_shopping, Color(0xFF9C4468)),
    ExpenseIcon.Other to CategoryGlyph(R.drawable.ic_fn_expense_other, Color(0xFF506477)),
    ExpenseIcon.Drinks to CategoryGlyph(R.drawable.ic_fn_expense_drinks, Color(0xFF895636)),
    ExpenseIcon.Housing to CategoryGlyph(R.drawable.ic_fn_expense_housing, Color(0xFF62609D)),
    ExpenseIcon.Entertainment to CategoryGlyph(R.drawable.ic_fn_expense_entertainment, Color(0xFF7551A4)),
    ExpenseIcon.Medical to CategoryGlyph(R.drawable.ic_fn_expense_medical, Color(0xFFAC4255)),
    ExpenseIcon.Learning to CategoryGlyph(R.drawable.ic_fn_expense_learning, Color(0xFF3B6495)),
    ExpenseIcon.Telecom to CategoryGlyph(R.drawable.ic_fn_expense_telecom, Color(0xFF317A8A)),
    ExpenseIcon.Gifts to CategoryGlyph(R.drawable.ic_fn_expense_gifts, Color(0xFF97446C)),
    ExpenseIcon.Travel to CategoryGlyph(R.drawable.ic_fn_expense_travel, Color(0xFF337E75)),
    ExpenseIcon.Pets to CategoryGlyph(R.drawable.ic_fn_expense_pets, Color(0xFF946132)),
    ExpenseIcon.RedPacket to CategoryGlyph(R.drawable.ic_fn_expense_red_packet, Color(0xFFA43843)),
    ExpenseIcon.Groceries to CategoryGlyph(R.drawable.ic_fn_expense_groceries, Color(0xFF508053)),
    ExpenseIcon.Household to CategoryGlyph(R.drawable.ic_fn_expense_household, Color(0xFF657B86)),
    ExpenseIcon.Sports to CategoryGlyph(R.drawable.ic_fn_expense_sports, Color(0xFF417E68)),
    ExpenseIcon.Clothing to CategoryGlyph(R.drawable.ic_fn_expense_clothing, Color(0xFF92547C)),
    ExpenseIcon.Utilities to CategoryGlyph(R.drawable.ic_fn_expense_utilities, Color(0xFF317993)),
    ExpenseIcon.Subscription to CategoryGlyph(R.drawable.ic_fn_expense_subscription, Color(0xFF63699C)),
)
