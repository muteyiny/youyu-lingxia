package local.youyu.xiaozhang.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import local.youyu.xiaozhang.R
import java.io.IOException
import java.time.LocalDate
import local.youyu.xiaozhang.store.*

@Composable internal fun ColumnScope.CsvForm(model:LedgerModel,data:LedgerView,book:String,initialAll:Boolean,today:LocalDate,close:()->Unit) {
    val resolver=LocalContext.current.contentResolver
    var all by rememberSaveable {mutableStateOf(initialAll)}
    var first by rememberSaveable {mutableStateOf(today.withDayOfMonth(1).toString())}
    var last by rememberSaveable {mutableStateOf(today.withDayOfMonth(today.lengthOfMonth()).toString())}
    var status by rememberSaveable {mutableStateOf("")}
    val range=runCatching {ExportRange(if(all) null else book,budgetDay(first),budgetDay(last))}.getOrNull()
    val rows=remember(data,range){range?.let {data.exportRows(it)}.orEmpty()}
    val create=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")){ uri->
        if(uri==null) status="已取消导出" else model.run({
            val scope=requireNotNull(range) {"请重新选择日期范围"}
            val output=resolver.openOutputStream(uri,"wt") ?: throw IOException()
            BillCsv.write(data,scope,output)
        }) {count->status=if(count==0) "已导出空范围，仅含表头" else "已导出 "+count+" 条账单"}
    }
    EditorSheet("导出 CSV", close, !model.busy, footer={
        PrimaryButton({status="";create.launch("有余灵匣-"+first+"-"+last+".csv")},Modifier.fillMaxWidth(),enabled=range!=null && !model.busy){Text("选择保存位置")}
    }) {
        Segments(listOf("当前账本","全部账本"),if(all) 1 else 0){all=it==1;status=""}
        Note(if(all) "全部账本" else data.book(book).name)
        Field("起始日期",first,{first=it;status=""})
        Field("结束日期",last,{last=it;status=""})
        if(range==null) Note("请填写有效起止日期（YYYY-MM-DD），结束日须在起始日或之后。",colors.error)
        else {
            Label("导出预览 · "+rows.size+" 条")
            Panel {Note("日期、类型、商家、金额（元）")
                rows.take(4).forEach {r->Note(r.day+" · "+r.type.title+" · "+data.billName(r)+" · "+Money.decimal((if(r.type==Direction.INCOME) r.cents else 0L)-(r.netSpend()?.cents ?: 0L)))}
                if(rows.isEmpty()) Note("期间无账单，将写出表头。")
            }
        }
        Note("UTF-8 CSV。收入及退款为正，消费及实付费用为负，自有转账和还款本金单列。日期含首尾。")
        Note("CSV 用于阅读和核对。迁移全部数据请到「我的 → ${stringResource(R.string.backup_page_title)}」。")
        if(status.isNotEmpty()) Text(status)
    }
}
