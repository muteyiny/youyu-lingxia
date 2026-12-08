package local.youyu.xiaozhang.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*
import java.time.LocalDate
import java.time.YearMonth
import local.youyu.xiaozhang.R


@Composable internal fun PlanPreview(today: LocalDate) {
    val plans = listOf(today.minusDays(2) to "整理上周的小票", today to "核对本月订阅", today.plusDays(1) to "准备出行清单")
    var selectedDay by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val day = LocalDate.ofEpochDay(selectedDay)
    val month = YearMonth.from(day)
    var completed by rememberSaveable { mutableStateOf(longArrayOf()) }
    Page {
        Heading("本地计划   ·   虚构数据","计划")
        Panel {
            Text("${month.year} 年 ${month.monthValue} 月", fontFamily=PaperSerif, fontSize=23.sp)
            Row(horizontalArrangement=Arrangement.SpaceBetween, modifier=Modifier.fillMaxWidth()) {
                IconButton(onClick={selectedDay=day.minusMonths(1).toEpochDay()}) { Glyph(R.drawable.ic_arrow_left,"上个月") }
                TextButton(onClick={selectedDay=today.toEpochDay()}) { Text("今天") }
                IconButton(onClick={selectedDay=day.plusMonths(1).toEpochDay()}) { Glyph(R.drawable.ic_arrow_right,"下个月") }
            }
            Row { "一二三四五六日".forEach { Box(Modifier.weight(1f),contentAlignment=Alignment.Center) { Note(it.toString()) } } }
            val offset = month.atDay(1).dayOfWeek.value - 1
            repeat((offset+month.lengthOfMonth()+6)/7) { week ->
                Row { repeat(7) { col ->
                    val n = week*7+col-offset+1
                    if (n !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f)) else {
                        val date = month.atDay(n)
                        Box(Modifier.weight(1f).clip(CircleShape).background(if (date==day) colors.primaryContainer else Color.Transparent)
                            .clickable { selectedDay=date.toEpochDay() }.semantics { contentDescription=date.toString(); selected=date==day }
                            .heightIn(min=36.dp),contentAlignment=Alignment.Center) {
                            Text(n.toString(),fontSize=14.sp,color=if (date==today) colors.primary else colors.onSurface)
                        }
                    }
                } }
            }
        }
        val overdue = plans.filter { it.first < today && it.first != day && it.first.toEpochDay() !in completed }
        val chosen = plans.filter { it.first == day }
        for ((title, rows) in listOf("过去未完成" to overdue, "${day.monthValue} 月 ${day.dayOfMonth} 日" to chosen)) {
            if (rows.isNotEmpty() || title != "过去未完成") {
                Label(title)
                if (rows.isEmpty()) EmptyState("当天没有计划","选择其他日期查看。")
                rows.forEach { (date, name) ->
                    val key = date.toEpochDay()
                    Panel {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(key in completed, { done -> completed=if(done) completed+key else completed.filter { it!=key }.toLongArray() })
                            Column { Text(name); Note("${date.monthValue} 月 ${date.dayOfMonth} 日 · 不提醒") }
                        }
                    }
                }
            }
        }
    }
}
