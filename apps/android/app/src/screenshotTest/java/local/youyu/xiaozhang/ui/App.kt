package local.youyu.xiaozhang.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.demo.*
import local.youyu.xiaozhang.platform.ProbePanel

private enum class Sheet { Account, Repay, Ledger, Bill, Draft, Vault, Probe }
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun YouyuApp(book: DemoBook, appearance: Appearance, setAppearance: (Appearance) -> Unit,
                         initialTab: Destination = Destination.Home, initiallyExpanded: Boolean = false) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    var account by rememberSaveable { mutableStateOf("") }
    var entryIndex by rememberSaveable { mutableIntStateOf(0) }
    var ledger by rememberSaveable { mutableStateOf("日常账本") }
    val state = rememberSaveableStateHolder()
    BackHandler(sheet == null && tab != Destination.Home) { tab = Destination.Home }
    val dark = when (appearance) { Appearance.System -> isSystemInDarkTheme(); Appearance.Light -> false; Appearance.Dark -> true }
    PaperTheme(dark) {
        Surface(Modifier.fillMaxSize(), color=colors.background) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    state.SaveableStateProvider(tab.name) {
                        when (tab) {
                            Destination.Home -> Home(book,expanded,{ expanded=it },{ account=it; sheet=Sheet.Account },
                                { sheet=Sheet.Repay },ledger,{ sheet=Sheet.Ledger })
                            Destination.Bills -> Bills(book,ledger) { entryIndex=book.entries.indexOf(it); sheet=Sheet.Bill }
                            Destination.Stats -> Stats(book,ledger)
                            Destination.Plans -> Plans(book)
                            Destination.Profile -> Page {
                                Heading("本地资料   ·   虚构数据","我的","有余 · 仅此设备")
                                Label("我的工具")
                                Panel(Modifier.clickable { sheet=Sheet.Vault }) {
                                    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) { Glyph(R.drawable.ic_shield); Text("密码管理器") }
                                    Note("测试版可验证跨应用填充。")
                                }
                                Label("外观"); Segments(Appearance.entries.map { it.title },appearance.ordinal) { setAppearance(Appearance.entries[it]) }
                                Label("测试版"); Panel(Modifier.clickable { sheet=Sheet.Probe }) { Text("系统能力验证"); Note("虚构通知与测试表单") }
                                Note("有余小账 0.2.0-p2 · 账本为虚构样例，预览期间不保存财务记录。图标来自 IconPark。")
                            }
                        }
                    }
                    if (tab == Destination.Home || tab == Destination.Bills) {
                        FloatingActionButton(onClick={ sheet=Sheet.Draft },modifier=Modifier.align(Alignment.BottomEnd).padding(16.dp),
                            shape=CircleShape, containerColor=colors.onSurface, contentColor=colors.surface) { Glyph(R.drawable.ic_plus,"预览记账") }
                    }
                }
                HorizontalDivider(color=colors.outlineVariant)
                Row(Modifier.fillMaxWidth().selectableGroup()) {
                    Destination.entries.forEach { item ->
                        val active=tab==item
                        Column(Modifier.weight(1f).selectable(active,role=Role.Tab) { tab=item }
                            .heightIn(min=60.dp).padding(vertical=7.dp), horizontalAlignment=Alignment.CenterHorizontally,
                            verticalArrangement=Arrangement.Center) {
                            CompositionLocalProvider(LocalContentColor provides if(active) colors.onSurface else colors.onSurfaceVariant) {
                                Glyph(item.icon); Text(item.title,fontSize=12.sp,lineHeight=17.sp)
                            }
                        }
                    }
                }
            }
        }
        sheet?.let { current ->
            val modal = rememberModalBottomSheetState(skipPartiallyExpanded=true)
            ModalBottomSheet(onDismissRequest={sheet=null},sheetState=modal,containerColor=colors.surface) {
                Column(Modifier.fillMaxWidth().weight(1f,fill=false).verticalScroll(rememberScrollState())
                    .imePadding().padding(start=20.dp,end=20.dp,bottom=24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick={sheet=null},modifier=Modifier.align(Alignment.End)) { Text("关闭") }
                    when (current) {
                        Sheet.Account -> {
                            Title(account)
                            book.accounts.find { it.name==account }?.let {
                                Note(listOfNotNull(it.kind,it.tail?.let { tail -> "尾号 $tail" }).joinToString(" · "))
                                Text(it.cents?.let(::yuan) ?: "余额待完善"); Note("全局资金账户 · 虚构数据")
                            }
                            book.credits.find { it.name==account }?.let {
                                Note(it.kind + " · 虚构信用账户"); MoneyRow("待还",it.owed); MoneyRow("额度",it.limit)
                            }
                        }
                        Sheet.Ledger -> {
                            Title("查看账本")
                            listOf("日常账本","旅行账本").forEach { name -> OutlinedButton(onClick={ledger=name; sheet=null}) { Text(name) } }
                        }
                        Sheet.Bill -> {
                            val e=book.entries[entryIndex]
                            Title(e.merchant); MoneyRow(e.type.title,e.cents)
                            Note("${e.date} · ${e.book} · ${e.category}"); Text(e.account)
                        }
                        Sheet.Repay,Sheet.Draft -> DraftForm(book,current==Sheet.Repay,ledger) { sheet=null }
                        Sheet.Vault -> { Title("密码管理器"); Note("本版仅提供虚构凭证的系统填充验证，真实密码库尚未开放。")
                            Button(onClick={sheet=Sheet.Probe}) { Text("打开系统能力验证") } }
                        Sheet.Probe -> ProbePanel()
                    }
                }
            }
        }
    }
}
@Composable internal fun DraftForm(book: DemoBook, repay: Boolean, ledger: String, close: () -> Unit) {
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var payer by rememberSaveable { mutableStateOf<String?>(null) }
    var amount by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf(false) }
    var reviewed by rememberSaveable { mutableStateOf(false) }
    val cents = parseAmount(amount)
    Title(if (repay) "还款预览" else "支出预览")
    Note("$ledger · 虚构数据")
    if (reviewed) {
        Panel {
            if (repay) Text("待还账户 · $target")
            Text("付款账户 · $payer")
            MoneyRow("金额",requireNotNull(cents))
            Note("表单预览完成，尚未写入账本。")
        }
        Button(onClick=close) { Text("完成预览") }
    } else {
        if (repay) {
            Label("选择待还账户")
            ChoiceList(book.credits.map { it.name },target) { target=it }
        }
        Label("选择付款账户")
        ChoiceList(book.accounts.map { it.name },payer) { payer=it }
        OutlinedTextField(amount,{amount=it}, Modifier.fillMaxWidth(),label={Text("金额（元）")},singleLine=true,
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),isError=submitted && cents==null)
        if (submitted && (cents==null || payer==null || repay && target==null))
            Note("请选全账户，并输入大于零、最多两位小数的金额。",colors.error)
        Button(onClick={ submitted=true; if (cents!=null && payer!=null && (!repay || target!=null)) reviewed=true },
            modifier=Modifier.fillMaxWidth()) { Text("查看预览") }
    }
}
@Composable private fun ChoiceList(names: List<String>, selected: String?, choose: (String) -> Unit) {
    Column(Modifier.selectableGroup()) {
        names.forEach { name ->
            Row(Modifier.fillMaxWidth().selectable(selected==name,role=Role.RadioButton) { choose(name) }
                .heightIn(min=44.dp), verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                RadioButton(selected==name,onClick=null); Text(name)
            }
        }
    }
}
