package local.youyu.xiaozhang.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.Direction
import local.youyu.xiaozhang.store.ExpenseIcon
import local.youyu.xiaozhang.store.LedgerDb.Category

internal data class DraftExpenseChoice(val row: Category?, val icon: ExpenseIcon) {
    val name: String get() = row?.name ?: icon.title
}

private val quickIcons = listOf(ExpenseIcon.Dining, ExpenseIcon.Transit, ExpenseIcon.Shopping, ExpenseIcon.Entertainment)

internal class DraftExpenseChoices(rows: List<Category>, book: String, retained: String?) {
    private val scoped = rows.filter { it.bookId == book && it.direction == Direction.EXPENSE.name }
    private val stored = scoped.filter { !it.archived || it.id == retained }
        .map { DraftExpenseChoice(it, it.expenseIcon ?: ExpenseIcon.forName(it.name)) }
    private val presets = ExpenseIcon.entries.filter { icon ->
        icon != ExpenseIcon.Other && scoped.none { it.name == icon.title }
    }.map { DraftExpenseChoice(null, it) }
    val all = stored + presets
    val quick = (quickIcons + ExpenseIcon.entries.filter { it !in quickIcons && it != ExpenseIcon.Other })
        .mapNotNull { icon -> all.firstOrNull { it.name == icon.title && it.row?.archived != true } }
        .take(4)
    val more = all.filterNot { it in quick }.sortedBy { it.name == ExpenseIcon.Other.title }
}

@Composable internal fun ExpenseDraftPicker(
    choices: DraftExpenseChoices, selected: DraftExpenseChoice?, choose: (DraftExpenseChoice) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val p = paperColors
    val f = fusionColors
    fun select(choice: DraftExpenseChoice) { choose(choice); expanded = false }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.quick.forEach { choice -> ExpenseDraftTile(choice, choice == selected, ::select) }
            repeat(4 - choices.quick.size) { Spacer(Modifier.weight(1f)) }
            val shape = RoundedCornerShape(15.dp)
            Column(Modifier.weight(1f).clip(shape).background(if (expanded) f.accentSoft else f.glassSubtle)
                .border(1.dp, if (expanded) f.accent else f.glassBorder, shape)
                .clickable(role = Role.Button) { expanded = !expanded }
                .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                .heightIn(min = 54.dp).padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(painterResource(if (expanded) R.drawable.ic_fn_chev_up else R.drawable.ic_fn_more_vert),
                    null, Modifier.size(21.dp), tint = f.accent)
                Text("更多", color = p.ink2, fontSize = 12.sp)
            }
        }
        if (expanded) {
            choices.more.chunked(4).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    group.forEach { choice -> ExpenseDraftTile(choice, choice == selected, ::select) }
                    repeat(4 - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        } else if (selected != null && selected !in choices.quick) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(painterResource(selected.icon.glyph.drawable), null, Modifier.size(16.dp), tint = selected.icon.glyph.tint)
                Text("已选 · ${selected.name}", color = p.ink2, fontSize = 12.sp)
            }
        }
    }
}

@Composable private fun RowScope.ExpenseDraftTile(choice: DraftExpenseChoice, active: Boolean, choose: (DraftExpenseChoice) -> Unit) {
    val f = fusionColors
    val shape = RoundedCornerShape(15.dp)
    Column(Modifier.weight(1f).clip(shape).background(if (active) f.accentSoft else f.glassSubtle)
        .border(1.dp, if (active) f.accent else f.glassBorder, shape)
        .selectable(active, role = Role.RadioButton) { choose(choice) }
        .heightIn(min = 54.dp).padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(painterResource(choice.icon.glyph.drawable), null, Modifier.size(22.dp), tint = choice.icon.glyph.tint)
        Text(choice.name, color = if (active) f.accent else paperColors.ink2, fontSize = 12.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
