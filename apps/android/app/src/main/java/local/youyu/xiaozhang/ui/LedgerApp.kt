package local.youyu.xiaozhang.ui

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt
import androidx.compose.ui.res.stringResource
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.platform.ProbePanel
import local.youyu.xiaozhang.store.*
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.first

val LocalReduceMotion = staticCompositionLocalOf { false }

private enum class Form {
    ACCOUNT, BOOKS, BOOK_MANAGEMENT, CATEGORY, DRAFT, BILL, TRASH, PROFILE, VAULT, PROBE, BACKUP,
    BUDGET, MOVEMENT, CREDIT_ACCOUNT, CREDIT, PLAN_FORM, PLAN_DETAIL, BILLING,
    IMPORT, CSV, RECOGNITION, OBSERVATIONS, SETTINGS, ABOUT
}

private val FULL_SCREEN_FORMS = setOf(
    Form.RECOGNITION, Form.OBSERVATIONS, Form.SETTINGS,
    Form.BACKUP, Form.TRASH, Form.ABOUT, Form.PROBE,
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable private fun SecureWindowWhileOpen(enabled: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    DisposableEffect(context, enabled) {
        if (!enabled) return@DisposableEffect onDispose {}
        val window = context.findActivity()?.window
        val hadFlag = window != null && (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (window != null && !hadFlag) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (window != null && !hadFlag) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun LedgerApp(
    model: LedgerModel,
    today: LocalDate,
    appearance: Appearance,
    widgetAdd: Boolean = false,
    consumedWidgetAdd: () -> Unit = {},
    intro: Boolean = false,
    openObservations: Boolean = false,
    consumedObservations: () -> Unit = {},
    setAppearance: (Appearance) -> Unit,
) {
    var introFinished by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(Destination.Home) }
    var form by rememberSaveable { mutableStateOf<Form?>(null) }
    var ref by rememberSaveable { mutableStateOf("") }
    var observationVisit by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(widgetAdd) {
        if (widgetAdd) { form = null; tab = Destination.Plans }
    }
    LaunchedEffect(openObservations) {
        if (openObservations) {
            observationVisit++
            form = Form.OBSERVATIONS
            consumedObservations()
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val uiPrefs = remember(context) { UiPreferencesState(context) }
    val capture = (context.applicationContext as local.youyu.xiaozhang.YouyuApplication).recognition
    val changes by capture.changes.collectAsState()
    LaunchedEffect(changes) {
        if (changes > 0) {
            snapshotFlow { model.busy }.first { !it }
            model.run({ Unit })
        }
    }
    val selection = remember { context.getSharedPreferences("ledger-view", Context.MODE_PRIVATE) }
    var bookId by rememberSaveable { mutableStateOf(selection.getString("book", DAILY) ?: DAILY) }
    var viewedBudget by rememberSaveable(bookId) { mutableStateOf<String?>(null) }
    var all by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var creditGroup by rememberSaveable { mutableStateOf(false) }
    var homeSection by rememberSaveable { mutableStateOf(HomeSection.Overview) }
    var walletVisit by rememberSaveable { mutableIntStateOf(0) }
    var billCategory by rememberSaveable { mutableStateOf<String?>(null) }
    var billRange by rememberSaveable { mutableStateOf<Pair<String,String>?>(null) }
    val toasts = remember { PaperToastState() }
    val states = rememberSaveableStateHolder()
    fun open(f: Form, id: String = "") { ref = id; form = f }
    var creditId by rememberSaveable { mutableStateOf("") }
    var movement by rememberSaveable { mutableStateOf(Direction.REFUND) }
    var origin by rememberSaveable { mutableStateOf<String?>(null) }
    fun openMovement(type: Direction, original: String? = null, existing: String? = null) {
        movement = type; origin = original; open(Form.MOVEMENT, existing ?: UUID.randomUUID().toString())
    }

    val preferences = model.data?.preferences ?: PortableSettings()
    PaperTheme(
        dark = preferences.usesDark(isSystemInDarkTheme()),
        white = preferences.lightStyle == LightStyle.White,
        accent = uiPrefs.accent,
    ) {
        val data = model.data
        CompositionLocalProvider(LocalToasts provides toasts, LocalUiPreferences provides uiPrefs) {
            Surface(Modifier.fillMaxSize(), color = colors.background) {
                Box(Modifier.fillMaxSize()) {
                    AuraBackdrop(Modifier.fillMaxSize())
                    if (data == null) Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
                        if (model.busy) LoadingSkeleton() else PaperButton("重新打开账本", { model.run({ model.store.initialize() }) }, tone = ButtonTone.Primary)
                    } else {
                        val book = data.books.find { it.id == bookId } ?: data.books.first()
                        val rows = data.entries.filter { it.deletedAt == null && (all || it.bookId == book.id) }
                        val close = { form = null }
                        val showCategory = { id: String ->
                            states.removeState(Destination.Bills.name)
                            billRange = null; billCategory = id; tab = Destination.Bills
                            toasts.show("已筛选分类：" + data.category(id).name, "点账单顶部的分类标签可清除筛选")
                        }
                        val fullScreenForm = form?.takeIf { it in FULL_SCREEN_FORMS }
                        val sheetForm = form?.takeIf { it !in FULL_SCREEN_FORMS && it != Form.VAULT }

                        if (form == Form.VAULT) {
                            val vaultInstant = reducedMotion()
                            LaunchedEffect(Unit) {
                                close()
                                val intent = android.content.Intent(context, local.youyu.xiaozhang.vault.VaultActivity::class.java)
                                if (vaultInstant) {
                                    context.startActivity(intent)
                                } else {
                                    val opts = ActivityOptions.makeCustomAnimation(
                                        context, R.anim.youyu_push_in, R.anim.youyu_push_out_back,
                                    ).toBundle()
                                    context.startActivity(intent, opts)
                                }
                            }
                        }

                        SecureWindowWhileOpen(fullScreenForm == Form.BACKUP)

                        BackHandler(form == null && (tab != Destination.Home || homeSection != HomeSection.Overview)) {
                            if (tab == Destination.Home) homeSection = HomeSection.Overview else tab = Destination.Home
                        }

                        val density = androidx.compose.ui.platform.LocalDensity.current
                        val pageShiftPx = with(density) { 22.dp.roundToPx() }
                        val slideInSpec = paperTween<IntOffset>(PaperMotion.PAGE, easing = PaperMotion.Ease)
                        val fadeInSpec = paperTween<Float>(PaperMotion.PAGE, easing = PaperMotion.Ease)
                        val fadeOutSpec = paperTween<Float>(85, easing = PaperMotion.Standard)
                        val instant = reducedMotion()
                        var swipeBackProgress by remember(fullScreenForm) { mutableFloatStateOf(0f) }
                        val pushOpenAnim by animateFloatAsState(
                            targetValue = if (fullScreenForm != null) 1f else 0f,
                            animationSpec = paperTween(if (fullScreenForm != null) 300 else 250, easing = PaperMotion.Ease),
                            label = "pushBgDepth",
                        )
                        val bgDepth = if (instant) 0f else (pushOpenAnim * (1f - swipeBackProgress)).coerceIn(0f, 1f)
                        val bgShiftPx = with(density) { (-28).dp.toPx() }

                        Box(
                            Modifier.fillMaxSize()
                                .graphicsLayer {
                                    translationX = bgShiftPx * bgDepth
                                    val sc = 1f - 0.032f * bgDepth
                                    scaleX = sc
                                    scaleY = sc
                                }
                                .safeDrawingPadding()
                                .imePadding(),
                        ) {
                            AnimatedContent(
                                targetState = tab,
                                modifier = Modifier.fillMaxSize(),
                                transitionSpec = {
                                    if (instant) {
                                        (fadeIn(fadeInSpec) togetherWith fadeOut(fadeOutSpec)).using(null)
                                    } else {
                                        val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                                        (slideInHorizontally(slideInSpec) { dir * pageShiftPx } + fadeIn(fadeInSpec)) togetherWith
                                            fadeOut(fadeOutSpec)
                                    }
                                },
                                label = "page",
                            ) { shown ->
                                states.SaveableStateProvider(shown.name) {
                                    when (shown) {
                                        Destination.Home -> LedgerHome(
                                            data, book, today,
                                            section = homeSection, navigate = { homeSection = it }, walletVisit = walletVisit,
                                            currentCredit = { creditGroup }, setCredit = { creditGroup = it },
                                            expanded = expanded, setExpanded = { expanded = it },
                                            account = { id ->
                                                if (data.account(id)?.isCredit == true) { creditId = id; open(Form.CREDIT, id) }
                                                else open(Form.ACCOUNT, id)
                                            },
                                            selectBook = { open(Form.BOOKS) }, categories = { open(Form.CATEGORY) },
                                            viewedBudget = viewedBudget, viewBudget = { viewedBudget = it },
                                            editBudget = { open(Form.BUDGET, it.orEmpty()) },
                                            addCredit = { open(Form.CREDIT_ACCOUNT) }, repay = { openMovement(Direction.REPAYMENT) },
                                            showCategory = showCategory,
                                            openBills = { tab = Destination.Bills },
                                            openPlans = { tab = Destination.Plans },
                                            agenda = remember(model, today) { model.plans.agenda(today) },
                                        )
                                        Destination.Bills -> BillList(
                                            data, rows, all, book, { all = it }, { open(Form.BOOKS) }, { open(Form.BILL, it) },
                                            billCategory?.takeIf { id -> data.categories.any { it.id == id } }, { billCategory = null },
                                            model = model, today = today, initialRange = billRange,
                                        )
                                        Destination.Stats -> LedgerStats(data, rows, all, book.name, { all = it }, { open(Form.BOOKS) }, showCategory, today = today, showPeriodCategory = { id, start, end ->
                                            showCategory(id)
                                            billRange = start.toString() to end.toString()
                                        })
                                        Destination.Plans -> PlanCalendar(model, today, widgetAdd, consumedWidgetAdd) { open(Form.TRASH) }
                                        Destination.Profile -> ProfilePage(
                                            model, data, appearance, setAppearance,
                                            ProfileLinks(
                                                profile = { open(Form.PROFILE) },
                                                accounts = {
                                                    homeSection = HomeSection.Overview; creditGroup = false; expanded = true
                                                    walletVisit++; tab = Destination.Home
                                                },
                                                books = { open(Form.BOOK_MANAGEMENT) },
                                                recognition = { open(Form.RECOGNITION) },
                                                observations = { open(Form.OBSERVATIONS) },
                                                trash = { open(Form.TRASH) },
                                                importFile = { open(Form.IMPORT) },
                                                exportFile = { open(Form.CSV) },
                                                backup = { open(Form.BACKUP) },
                                                settings = { open(Form.SETTINGS) },
                                                about = { open(Form.ABOUT) },
                                                probe = { open(Form.PROBE) },
                                            ),
                                        )
                                    }
                                }
                            }

                            Column(
                                Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val recent = data.entries.find { it.ticketId == data.bookingHint && it.deletedAt == null }
                                if (recent != null && form == null && uiPrefs.ecoBookingBanner && (recent.type != Direction.REFUND || uiPrefs.ecoRefundRemind)) {
                                    key(recent.ticketId) {
                                        Box(Modifier.padding(horizontal = 14.dp)) {
                                            PaperToast(
                                                ToastData(
                                                    -1,
                                                    "已记账 " + Money.display(recent.cents) + " · " + data.category(recent.categoryId).name,
                                                    null,
                                                    listOf(
                                                        ToastAction("修改") {
                                                            if (recent.type == Direction.REFUND) openMovement(Direction.REFUND, existing = recent.ticketId)
                                                            else open(Form.DRAFT, recent.ticketId)
                                                        },
                                                        ToastAction("撤销", enabled = !model.busy) {
                                                            model.run({ model.store.recycle(recent.ticketId, recent.version, false) })
                                                        },
                                                    ),
                                                    false,
                                                    8000L,
                                                ),
                                                onTimeout = {
                                                    snapshotFlow { model.busy }.first { !it }
                                                    model.run({ model.store.dao.dismissHint(recent.ticketId) })
                                                },
                                                dismiss = {},
                                            )
                                        }
                                    }
                                }
                                PaperToastHost(toasts)
                            }

                            Row(
                                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                    .padding(start = 14.dp, end = 14.dp, bottom = PaperSpace.dockBottom),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PaperTabBar(
                                    Destination.entries, tab, { it.title }, { it.icon },
                                    {
                                        if (it == Destination.Home) homeSection = HomeSection.Overview
                                        tab = it
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                PaperFab("新增一笔", { open(Form.DRAFT, UUID.randomUUID().toString()) }, open = sheetForm == Form.DRAFT)
                            }
                        }

                        // 次级页景深遮罩（随推入/返回与边缘左滑实时联动）
                        if (bgDepth > 0.005f) {
                            Box(Modifier.fillMaxSize().background(Color(0xFF020617).copy(alpha = 0.14f * bgDepth)))
                        }

                        // 全屏沉浸推入子页（景深视差推入/返回 + 边缘跟手右滑返回）
                        val pushIn = paperTween<IntOffset>(300, easing = PaperMotion.Ease)
                        val pushOut = paperTween<IntOffset>(250, easing = PaperMotion.Ease)
                        val pushFadeIn = paperTween<Float>(260, easing = PaperMotion.Ease)
                        val pushFadeOut = paperTween<Float>(200, easing = PaperMotion.Standard)
                        AnimatedContent(
                            targetState = fullScreenForm,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = {
                                if (instant) {
                                    (fadeIn(fadeInSpec) togetherWith fadeOut(fadeOutSpec)).using(null)
                                } else if (targetState != null && initialState == null) {
                                    (slideInHorizontally(pushIn) { (it * 0.42f).roundToInt() } + fadeIn(pushFadeIn, initialAlpha = 0.35f)) togetherWith
                                        fadeOut(pushFadeOut)
                                } else if (targetState == null && initialState != null) {
                                    fadeIn(fadeInSpec) togetherWith
                                        (slideOutHorizontally(pushOut) { (it * 0.55f).roundToInt() } + fadeOut(pushFadeOut))
                                } else {
                                    (slideInHorizontally(pushIn) { (it * 0.35f).roundToInt() } + fadeIn(pushFadeIn, initialAlpha = 0.35f)) togetherWith
                                        (slideOutHorizontally(pushOut) { -(it * 0.18f).roundToInt() } + fadeOut(pushFadeOut))
                                }
                            },
                            label = "pushOverlay",
                        ) { pushed ->
                            if (pushed != null) {
                                BackHandler(!model.busy) { close() }
                                val goBack = { if (!model.busy) close() }
                                val onSwipe: (Float) -> Unit = { swipeBackProgress = it }
                                when (pushed) {
                                    Form.RECOGNITION -> RecognitionEcoHub(model, data, onExit = goBack, onSwipeProgress = onSwipe)
                                    Form.OBSERVATIONS -> key(observationVisit) {
                                        RecognitionEcoHub(model, data, initialOpenQueue = true, onExit = goBack, onSwipeProgress = onSwipe)
                                    }
                                    Form.SETTINGS -> FusionPushScreen(
                                        "设置", goBack,
                                        onSwipeProgress = onSwipe,
                                        trailing = { Text("有余灵匣", color = paperColors.ink3, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) },
                                    ) {
                                        SettingsPage(
                                            model = model,
                                            data = data,
                                            appearance = appearance,
                                            setAppearance = setAppearance,
                                            openImport = { open(Form.IMPORT) },
                                            openExport = { open(Form.CSV) },
                                            openAbout = { open(Form.ABOUT) },
                                            openProbe = { open(Form.PROBE) },
                                        )
                                        if (model.busy) PaperProgressLine()
                                    }
                                    Form.BACKUP -> FusionPushScreen(
                                        stringResource(R.string.backup_page_title), goBack,
                                        onSwipeProgress = onSwipe,
                                        trailing = { Text("格式 ${LedgerBackup.CURRENT_FORMAT}", color = paperColors.ink3, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) },
                                    ) {
                                        BackupForm(model)
                                        if (model.busy) PaperProgressLine()
                                    }
                                    Form.TRASH -> FusionPushScreen(
                                        "最近删除", goBack,
                                        onSwipeProgress = onSwipe,
                                        trailing = { Text("30 天", color = paperColors.ink3, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) },
                                    ) {
                                        InlineNote("删除后的 30 天内可以随时恢复，过期将自动清理。")
                                        BillTrash(model, data) { open(Form.BILL, it) }
                                        PlanTrash(model, today)
                                        if (model.busy) PaperProgressLine()
                                    }
                                    Form.ABOUT -> FusionPushScreen(
                                        "关于与开源许可", goBack,
                                        onSwipeProgress = onSwipe,
                                        trailing = { Text("Apache-2.0", color = paperColors.ink3, fontSize = 10.5.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) },
                                    ) {
                                        AboutPage()
                                    }
                                    Form.PROBE -> FusionPushScreen("系统能力自检", goBack, onSwipeProgress = onSwipe) {
                                        ProbePanel()
                                    }
                                    else -> {}
                                }
                            }
                        }

                        // 底部表单抽屉（添加账户与偿还本金默认半屏浮窗，可自由上拉至全屏）
                        sheetForm?.let { f ->
                            if ((f == Form.ACCOUNT || f == Form.CREDIT) && ref.isNotEmpty() && data.account(ref) == null) {
                                LaunchedEffect(f, ref) { close() }
                                return@let
                            }
                            val entry = data.entries.find { it.ticketId == ref }
                            val halfExpandable = f == Form.ACCOUNT || f == Form.CREDIT_ACCOUNT || (f == Form.MOVEMENT && movement == Direction.REPAYMENT)
                            val sheet = key(f, halfExpandable) {
                                rememberPaperSheetState({ model.busy }, close, skipPartiallyExpanded = !halfExpandable)
                            }
                            PaperBottomSheet(
                                onDismissRequest = { if (!model.busy) close() },
                                sheetState = sheet,
                                handlePadding = 6.dp,
                            ) {
                                val fixedFooter = f in listOf(
                                    Form.DRAFT, Form.ACCOUNT, Form.CREDIT_ACCOUNT, Form.BOOKS, Form.BOOK_MANAGEMENT, Form.CATEGORY, Form.PROFILE,
                                    Form.BUDGET, Form.MOVEMENT, Form.CREDIT, Form.PLAN_FORM, Form.PLAN_DETAIL, Form.BILLING, Form.IMPORT, Form.CSV,
                                ) || (f == Form.BILL && entry != null)
                                val body = if (fixedFooter) Modifier else Modifier.verticalScroll(rememberScrollState())
                                    .padding(start = 20.dp, end = 20.dp, bottom = 24.dp)
                                val sizeMod = if (halfExpandable) Modifier.fillMaxWidth().fillMaxHeight(0.94f)
                                    else Modifier.fillMaxWidth().weight(1f, fill = false)
                                Column(
                                    sizeMod.imePadding().then(body),
                                    verticalArrangement = Arrangement.spacedBy(if (fixedFooter) 0.dp else 10.dp),
                                ) {
                                    if (!fixedFooter) Box(Modifier.align(Alignment.End)) { CloseButton(close, !model.busy) }
                                    key(f, ref) {
                                        when (f) {
                                            Form.DRAFT -> EntryForm(model, data, ref, entry, book.id, { openMovement(it) }, close)
                                            Form.MOVEMENT -> MovementForm(model, data, ref, entry, movement, origin, book.id, close = close)
                                            Form.ACCOUNT -> AccountForm(model, data, data.account(ref), data.account(ref)?.isCredit == true, close)
                                            Form.CREDIT -> {
                                                val credit = requireNotNull(data.account(ref))
                                                CreditSheet(credit.name, close, model.busy, { openMovement(Direction.REPAYMENT, creditId) }) {
                                                    CreditDetail(
                                                        data, credit,
                                                        { open(Form.PLAN_FORM, UUID.randomUUID().toString()) },
                                                        { open(Form.PLAN_DETAIL, it) },
                                                        { open(Form.BILLING, creditId) },
                                                        { open(Form.ACCOUNT, creditId) },
                                                    )
                                                    DeleteAccountButton(model, credit.id, close)
                                                }
                                            }
                                            Form.PLAN_FORM -> PlanForm(model, data, ref, entry, creditId, book.id, close) { open(Form.PLAN_DETAIL, ref) }
                                            Form.PLAN_DETAIL -> if (entry != null) CreditSheet(data.billName(entry), close, model.busy) {
                                                PlanDetail(data, entry, { open(Form.PLAN_FORM, ref) }, { openMovement(Direction.REPAYMENT, creditId) }, { open(Form.BILLING, creditId) })
                                            }
                                            Form.BILLING -> BillingForm(model, data, creditId, close) { open(Form.CREDIT, creditId) }
                                            Form.CREDIT_ACCOUNT -> AccountForm(model, data, null, true, close)
                                            Form.BOOKS, Form.BOOK_MANAGEMENT -> BookForm(model, data, book.id, close, manage = f == Form.BOOK_MANAGEMENT) { bookId = it; selection.edit().putString("book", it).apply(); all = false; close() }
                                            Form.BUDGET -> BudgetForm(model, data, book, today, data.budgets.find { it.id == ref }, close) { saved ->
                                                viewedBudget = if (today in saved.start..saved.end) null else saved.id
                                                close()
                                            }
                                            Form.CATEGORY -> CategoryForm(model, data, book.id, close)
                                            Form.BILL -> if (entry != null) BillDetail(
                                                model, data, entry,
                                                {
                                                    if (entry.type in Direction.ordinary) open(Form.DRAFT, ref)
                                                    else openMovement(entry.type, existing = ref)
                                                },
                                                { openMovement(Direction.REFUND, ref) },
                                                {
                                                    creditId = requireNotNull(entry.accountId)
                                                    open(if (data.terms.any { it.ticketId == ref }) Form.PLAN_DETAIL else Form.PLAN_FORM, ref)
                                                },
                                                close,
                                            ) else Note("账单已移除")
                                            Form.PROFILE -> ProfileForm(model, data, close)
                                            Form.CSV -> CsvForm(model, data, book.id, all, today, close)
                                            Form.IMPORT -> ImportForm(model, data, book.id, close)
                                            else -> {}
                                        }
                                    }
                                    if (model.busy) PaperProgressLine()
                                }
                            }
                        }
                    }
                }
            }
        }
        if (intro && !introFinished && !widgetAdd && model.data != null) {
            if (reducedMotion()) SideEffect { introFinished = true }
            else IntroSeal { introFinished = true }
        }
        model.error?.let { message -> PaperDialog("操作未完成", message, "知道了", { model.error = null }, { model.error = null }) }
    }
}
@Composable internal fun Action(text: String, go: () -> Unit) = PaperButton(text, go, Modifier.fillMaxWidth())
