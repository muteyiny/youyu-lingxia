package local.youyu.xiaozhang.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.platform.InstalledVersion
import local.youyu.xiaozhang.platform.PaymentCapture
import local.youyu.xiaozhang.platform.sendSample
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.Observation
import local.youyu.xiaozhang.store.LedgerDb.WechatReceipt
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val FORMAL_PAYMENT_SOURCES = listOf(
    PaymentSource.WECHAT,
    PaymentSource.ALIPAY,
    PaymentSource.BAITIAO,
    PaymentSource.DOUYIN,
)

internal enum class ChannelCode { OFF, NO_SOURCE, NO_PERM, WAIT_CONN, CONNECTED }

internal data class ChannelStatus(val code: ChannelCode, val label: String, val hint: String) {
    val ok get() = code == ChannelCode.CONNECTED
}

internal data class HeroStatus(val tone: String, val title: String, val sub: String, val short: String, val needFix: Boolean)

internal fun computeNotifChannel(
    enabled: Boolean,
    sources: Set<PaymentSource>,
    access: Boolean,
    connected: Boolean,
): ChannelStatus {
    val formalCount = FORMAL_PAYMENT_SOURCES.count { it in sources }
    return when {
        !enabled -> ChannelStatus(ChannelCode.OFF, "已关闭", "识别总开关未开启")
        formalCount == 0 -> ChannelStatus(ChannelCode.NO_SOURCE, "来源未启用", "四类正式来源均未开启")
        !access -> ChannelStatus(ChannelCode.NO_PERM, "待授权", "未开启支付通知使用权")
        !connected -> ChannelStatus(ChannelCode.WAIT_CONN, "已授权 · 未连接", "等待系统监听服务连接")
        else -> ChannelStatus(ChannelCode.CONNECTED, "已连接", "正在监听 $formalCount 类支付来源")
    }
}

internal fun computeWechatPageChannel(
    enabled: Boolean,
    sources: Set<PaymentSource>,
    receiptPages: Boolean,
    pageAccess: Boolean,
    pageConnected: Boolean,
): ChannelStatus = when {
    !enabled -> ChannelStatus(ChannelCode.OFF, "已关闭", "识别总开关未开启")
    !receiptPages -> ChannelStatus(ChannelCode.OFF, "已关闭", "无障碍页面采集未开启")
    WechatReceiptPage.source !in sources -> ChannelStatus(ChannelCode.NO_SOURCE, "来源未启用", "请先启用${WechatReceiptPage.source.title}来源")
    !pageAccess -> ChannelStatus(ChannelCode.NO_PERM, "待授权", "未开启无障碍页面采集服务")
    !pageConnected -> ChannelStatus(ChannelCode.WAIT_CONN, "已授权 · 未连接", "等待无障碍服务连接")
    else -> ChannelStatus(ChannelCode.CONNECTED, "已连接", "可辅助读取支付与收款详情页")
}

internal fun computeSmsChannel(
    enabled: Boolean,
    smsOn: Boolean,
    smsAccess: Boolean,
): ChannelStatus = when {
    !enabled -> ChannelStatus(ChannelCode.OFF, "已关闭", "识别总开关未开启")
    !smsOn -> ChannelStatus(ChannelCode.OFF, "已关闭", "银行动账短信开关未开启")
    !smsAccess -> ChannelStatus(ChannelCode.NO_PERM, "待授权", "未授予系统收短信权限")
    else -> ChannelStatus(ChannelCode.CONNECTED, "已就绪", "离线监听主流银行消费/入账/退款短信")
}

internal fun computeHeroSummary(
    enabled: Boolean,
    notif: ChannelStatus,
    wxPage: ChannelStatus,
    sms: ChannelStatus? = null,
): HeroStatus {
    val smsOk = sms?.ok == true
    val smsPermIssue = sms?.code == ChannelCode.NO_PERM
    return when {
        !enabled -> HeroStatus("off", "支付识别已关闭", "已停止接收新观察，手动记账不受影响", "已关闭", false)
        notif.ok && wxPage.ok && smsOk -> HeroStatus("ok", "三通道运行中", "支付通知、无障碍页面采集与银行动账短信均已就绪", "三通道运行中", false)
        notif.ok && wxPage.ok -> HeroStatus("ok", "双通道运行中", "支付通知与无障碍页面采集均已授权并连接", "双通道运行中", smsPermIssue)
        !notif.ok && !wxPage.ok && smsOk -> HeroStatus(
            "part", "仅「银行动账短信」运行中",
            "银行动账短信离线监听中；支付通知${notif.label}", "仅短信运行",
            notif.code == ChannelCode.NO_PERM || notif.code == ChannelCode.WAIT_CONN,
        )
        !notif.ok && wxPage.ok -> HeroStatus(
            "part", if (smsOk) "「页面采集 + 银行短信」运行中" else "仅「页面采集」运行中",
            "支付通知${notif.label}；页面采集通道独立工作中", if (smsOk) "页面采集与短信运行" else "仅页面采集运行",
            notif.code == ChannelCode.NO_PERM || notif.code == ChannelCode.WAIT_CONN || smsPermIssue,
        )
        notif.ok && !wxPage.ok -> HeroStatus(
            "part", if (smsOk) "「支付通知 + 银行短信」运行中" else "仅「支付通知」运行中",
            "页面采集${wxPage.label}；支付通知通道正常监听", if (smsOk) "支付通知与短信运行" else "仅支付通知运行",
            wxPage.code == ChannelCode.NO_PERM || wxPage.code == ChannelCode.WAIT_CONN || smsPermIssue,
        )
        else -> {
            val permIssue = notif.code in setOf(ChannelCode.NO_PERM, ChannelCode.WAIT_CONN) ||
                wxPage.code in setOf(ChannelCode.NO_PERM, ChannelCode.WAIT_CONN) || smsPermIssue
            HeroStatus(
                "warn",
                if (permIssue) "通道待授权或未连接" else "未启用有效识别来源",
                if (permIssue) "请前往「权限」开启系统授权或等待服务连接" else "请前往「监听来源」或「权限」启用识别通道",
                if (permIssue) "待授权/连接" else "来源未启用",
                permIssue,
            )
        }
    }
}

/** 计算真正未处理的待核对笔数：不含已关联、已忽略记录，也不受列表分页截断影响。 */
internal fun pendingObservationItems(data: LedgerView, rows: List<Observation>): List<Observation> =
    rows.filter { o ->
        val decision = data.reviewOf(o)
        data.numberConflict(o, decision) != null || decision?.ticketId == null
    }

internal fun pendingWechatReceipts(pages: List<WechatReceipt>): List<WechatReceipt> =
    pages.filter { it.state == "PENDING" || it.state == "CONFLICT" }

internal data class ObservationSummary(val pending: Int, val total: Int, val lastCapture: String?)

internal fun Ledger.observationSummary(data: LedgerView): ObservationSummary = atomic {
    val cutoff = System.currentTimeMillis() - OBSERVATION_AGE
    val obs = data.notices.filter { it.source != PaymentSource.SAMPLE.name && it.lastPost >= cutoff }
    val pages = dao.retainedWechatReceipts(cutoff)
    ObservationSummary(
        pendingObservationItems(data, obs).size + pendingWechatReceipts(pages).size,
        obs.size + pages.size,
        latestCaptureLabel(obs, pages),
    )
}

/** 最近捕获时间严格取真实观察接收时间(lastPost)或页面采集查看时间(seenAt)，不取历史到账时间(receivedAt)。 */
internal fun latestCaptureLabel(rows: List<Observation>, pages: List<WechatReceipt>): String? {
    val obsAt = rows.maxOfOrNull { it.lastPost }
    val latestObs = rows.maxByOrNull { it.lastPost }
    val obsLabel = if (latestObs?.source == PaymentSource.BANK_SMS.name) "银行短信接收" else "支付通知接收"
    val pageAt = pages.maxOfOrNull { it.seenAt }
    val fmt = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    fun f(ms: Long) = fmt.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    return when {
        obsAt == null && pageAt == null -> null
        pageAt == null -> "${f(obsAt!!)} · $obsLabel"
        obsAt == null -> "${f(pageAt)} · 详情页面采集"
        pageAt >= obsAt -> "${f(pageAt)} · 详情页面采集"
        else -> "${f(obsAt)} · $obsLabel"
    }
}

internal fun computePermissionSummary(
    enabled: Boolean,
    sources: Set<PaymentSource>,
    receiptPages: Boolean,
    access: Boolean,
    connected: Boolean,
    pageAccess: Boolean,
    pageConnected: Boolean,
    smsOn: Boolean = false,
    smsAccess: Boolean = false,
    overlayOn: Boolean = false,
    overlayAccess: Boolean = false,
): Pair<String, Boolean> {
    return permissionChecks(enabled, sources, receiptPages, access, connected, pageAccess, pageConnected,
        smsOn, smsAccess, overlayOn, overlayAccess).summary()
}

private enum class EcoRoute { Main, Queue, Sources, Permissions, Diagnostics }

/** 自动记账与支付观察的分层设置入口。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun RecognitionEcoHub(
    model: LedgerModel,
    data: LedgerView,
    initialOpenQueue: Boolean = false,
    onExit: () -> Unit = {},
    onSwipeProgress: (Float) -> Unit = {},
) {
    val context = LocalContext.current
    val app = context.applicationContext as YouyuApplication
    val capture = app.recognition
    val versionName = remember(context) { InstalledVersion.read(context).name }
    val uiPrefs = LocalUiPreferences.current
    val options by capture.options.collectAsState()
    val access by capture.access.collectAsState()
    val connected by capture.connected.collectAsState()
    val pagesOn by capture.receiptPages.collectAsState()
    val pageAccess by capture.pageAccess.collectAsState()
    val pageConnected by capture.pageConnected.collectAsState()
    val callbacks by capture.callbacks.collectAsState()
    val error by capture.error.collectAsState()
    val revoked by capture.lastRevoked.collectAsState()
    val changes by capture.changes.collectAsState()

    var overlayAccess by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val smsAccess by capture.smsAccess.collectAsState()
    var smsDenied by rememberSaveable { mutableStateOf(false) }
    fun refreshAllPermissions() {
        capture.refreshAccess()
        overlayAccess = Settings.canDrawOverlays(context)
        if (capture.smsAccess.value) smsDenied = false
    }

    // 从系统设置返回时自动刷新全部系统权限与连接状态
    LifecycleResumeEffect(capture) {
        refreshAllPermissions()
        onPauseOrDispose {}
    }

    var route by rememberSaveable(initialOpenQueue) { mutableStateOf(if (initialOpenQueue) EcoRoute.Queue else EcoRoute.Main) }
    var queuePendingOnly by rememberSaveable { mutableStateOf(true) }
    var snapshot by remember { mutableStateOf<ObservationSummary?>(null) }
    var readFailed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val permissionFeedback = remember(route) { mutableStateMapOf<PermissionSection, String>() }

    // 读取全量最近 30 天观察与页面采集记录（不分页截断），确保角标计数与待核对列表严格 1:1 一致
    LaunchedEffect(changes, data, retry) {
        readFailed = false
        try {
            snapshot = withContext(Dispatchers.IO) { app.ledger.observationSummary(data) }
        } catch (_: SQLiteException) {
            snapshot = null
            readFailed = true
        }
    }

    var expandedPermission by rememberSaveable { mutableStateOf<PermissionSection?>(null) }
    var permissionsFromSources by rememberSaveable { mutableStateOf(false) }
    fun back() {
        if (route == EcoRoute.Main) onExit()
        else {
            val returnToSources = route == EcoRoute.Permissions && permissionsFromSources
            permissionsFromSources = false
            expandedPermission = null
            route = if (returnToSources) EcoRoute.Sources else EcoRoute.Main
        }
    }
    BackHandler(route != EcoRoute.Main) { back() }

    val smsOn by capture.smsEnabled.collectAsState()
    val notifState = computeNotifChannel(options.enabled, options.sources, access, connected)
    val wxPageState = computeWechatPageChannel(options.enabled, options.sources, pagesOn, pageAccess, pageConnected)
    val smsState = computeSmsChannel(options.enabled, smsOn, smsAccess)
    val hero = computeHeroSummary(options.enabled, notifState, wxPageState, smsState)
    val pendingTotal = snapshot?.pending
    val allObsCount = snapshot?.total
    val readStatus = if (readFailed) "读取失败" else "读取中"
    val lastCapture = snapshot?.let { it.lastCapture ?: "暂无捕获记录" } ?: readStatus
    val formalEnabledCount = FORMAL_PAYMENT_SOURCES.count { it in options.sources }
    val checks = permissionChecks(
        options.enabled, options.sources, pagesOn, access, connected, pageAccess, pageConnected,
        smsOn, smsAccess, uiPrefs?.ecoOverlayEnabled == true, overlayAccess,
    )

    val (permText, permOk) = checks.summary()
    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        refreshAllPermissions()
    }
    fun openSettings(section: PermissionSection, intent: Intent, help: String) {
        permissionFeedback.remove(section)
        try {
            settingsLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            permissionFeedback[section] = help
        } catch (_: SecurityException) {
            permissionFeedback[section] = help
        }
    }
    val smsPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refreshAllPermissions()
        smsDenied = !granted && !capture.smsAccess.value
    }

    val slideIn = paperTween<IntOffset>(PaperMotion.PUSH, easing = PaperMotion.Ease)
    val slideOut = paperTween<IntOffset>(240, easing = PaperMotion.Ease)
    val fade = paperTween<Float>(PaperMotion.ENTER, easing = PaperMotion.Ease)
    val instant = reducedMotion()

    val routeTitle = when (route) {
        EcoRoute.Main -> "自动记账与支付观察"
        EcoRoute.Queue -> if (queuePendingOnly) "待核对" else "支付观察"
        EcoRoute.Sources -> "监听来源"
        EcoRoute.Permissions -> "权限"
        EcoRoute.Diagnostics -> "开发者选项"
    }

    val ecoFadeOut = paperTween<Float>(180, easing = PaperMotion.Standard)
    FusionPushScreen(
        title = routeTitle,
        scroll = key(route) { rememberScrollState() },
        onBack = ::back,
        onSwipeProgress = { frac -> if (route == EcoRoute.Main) onSwipeProgress(frac) else onSwipeProgress(0f) },
        trailing = {
            when (route) {
                EcoRoute.Main -> Text("v$versionName", color = paperColors.ink3, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                EcoRoute.Queue -> Text(
                    if (queuePendingOnly) pendingTotal?.let { "$it 笔" } ?: readStatus else allObsCount?.let { "$it 条" } ?: readStatus,
                    color = fusionColors.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                )
                EcoRoute.Sources -> Text("$formalEnabledCount / 4", color = fusionColors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                EcoRoute.Diagnostics -> Icon(painterResource(R.drawable.ic_fn_developer_options), null, Modifier.size(22.dp), tint = fusionColors.accent)
                EcoRoute.Permissions -> {}
            }
        },
    ) {
        AnimatedContent(
            targetState = route,
            transitionSpec = {
                val forward = targetState != EcoRoute.Main
                val anim = if (forward) {
                    (slideInHorizontally(slideIn) { (it * 0.32f).toInt() } + fadeIn(fade, initialAlpha = 0.35f)) togetherWith
                        (slideOutHorizontally(slideOut) { -(it * 0.16f).toInt() } + fadeOut(ecoFadeOut))
                } else {
                    (slideInHorizontally(slideIn) { -(it * 0.16f).toInt() } + fadeIn(fade, initialAlpha = 0.55f)) togetherWith
                        (slideOutHorizontally(slideOut) { (it * 0.42f).toInt() } + fadeOut(ecoFadeOut))
                }
                if (instant) anim.using(null) else anim
            },
            label = "ecoRoute",
        ) { shown ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (shown) {
                    EcoRoute.Main -> {
                        EcoStatusHeroCard(hero, notifState, wxPageState, smsState, lastCapture) { route = EcoRoute.Permissions }
                        if (readFailed) Action("观察汇总读取失败，重试") { retry++ }

                        EcoGroupTitle("识别总控")
                        FusionCard(strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                            SwitchRow(
                                title = "启用支付识别",
                                checked = options.enabled,
                                onCheckedChange = { capture.enable(it) },
                                sub = "本地识别总入口，控制支付通知、无障碍页面采集与银行动账短信；关闭即停，不影响手动记账",
                                icon = R.drawable.ic_fn_bolt,
                                iconTint = fusionColors.accent,
                                divider = false,
                            )
                        }

                        EcoGroupTitle("观察与规则")
                        FusionCard(strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                            RowButton(
                                "待核对",
                                icon = R.drawable.ic_fn_inbox,
                                iconTint = fusionColors.warn,
                                sub = "核对通知账单与页面采集记录，可切 30 天观察",
                                trailing = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        if (pendingTotal == null) {
                                            Text(readStatus, color = paperColors.ink3, fontSize = 12.sp)
                                        } else if (pendingTotal > 0) {
                                            Box(Modifier.clip(PaperShape.pill).background(fusionColors.expense).padding(horizontal = 8.dp, vertical = 2.dp)) {
                                                Text("$pendingTotal 笔", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                        } else {
                                            Text("0 笔", color = fusionColors.income, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Icon(painterResource(R.drawable.ic_fn_chev_right), null, Modifier.size(16.dp), tint = paperColors.ink4)
                                    }
                                },
                                onClick = { queuePendingOnly = true; route = EcoRoute.Queue },
                            )
                            RowButton(
                                "监听来源",
                                icon = R.drawable.ic_fn_layers,
                                iconTint = fusionColors.accent,
                                sub = "配置 4 类正式支付来源与无障碍页面采集",
                                value = "$formalEnabledCount / 4",
                                divider = false,
                                onClick = { route = EcoRoute.Sources },
                            )
                        }

                        EcoGroupTitle("权限与开发者选项")
                        FusionCard(strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                            RowButton(
                                "权限",
                                icon = R.drawable.ic_fn_key,
                                iconTint = fusionColors.accent,
                                sub = "通知监听 · 无障碍 · 悬浮窗 · 银行动账短信",
                                trailing = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(permText, color = if (permOk) fusionColors.income else fusionColors.warn, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        Icon(painterResource(R.drawable.ic_fn_chev_right), null, Modifier.size(16.dp), tint = paperColors.ink4)
                                    }
                                },
                                onClick = { route = EcoRoute.Permissions },
                            )
                            RowButton(
                                "开发者选项",
                                icon = R.drawable.ic_fn_developer_options,
                                iconTint = paperColors.ink2,
                                sub = "服务连接记录、虚构通知与短信解析自检",
                                value = "查看",
                                divider = false,
                                onClick = { route = EcoRoute.Diagnostics },
                            )
                        }

                        FusionCard(strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                            Pick("自动记账默认账本", data.books.map { it.id to it.name }, data.profile.defaultBookId) { id ->
                                model.run({ model.store.defaultBook(id) })
                            }
                        }

                        if (error.isNotEmpty()) Note(error, fusionColors.expense)
                        Text(
                            "仅在本机保存识别状态、时间与通知/页面明确给出的金额、商家和付款线索，业务交易号只保留摘要与尾号，临时观察保留 30 天。",
                            color = paperColors.ink3, fontSize = 11.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }

                    EcoRoute.Queue -> {
                        if (readFailed) Action("观察汇总读取失败，重试") { retry++ }
                        SegSwitch(
                            listOf("待核对（${pendingTotal ?: readStatus}）", "全部观察 · 30天（${allObsCount ?: readStatus}）"),
                            if (queuePendingOnly) 0 else 1,
                            { queuePendingOnly = it == 0 },
                        )
                        ObservationList(
                            model = model,
                            data = data,
                            settings = { route = EcoRoute.Main },
                            pendingOnly = queuePendingOnly,
                        )
                    }

                    EcoRoute.Sources -> {
                        Text(
                            "已启用 $formalEnabledCount / 4 类正式支付来源（虚构测试来源已收纳在「开发者选项」，不计入此处）",
                            color = paperColors.ink3, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        FusionCard(strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                            FORMAL_PAYMENT_SOURCES.forEachIndexed { idx, src ->
                                val enabled = src in options.sources
                                val (srcIcon, srcTint) = when (src) {
                                    PaymentSource.WECHAT -> R.drawable.ic_fn_wechat to Color(0xFF07C160)
                                    PaymentSource.ALIPAY -> R.drawable.ic_fn_alipay to Color(0xFF1677FF)
                                    PaymentSource.BAITIAO -> R.drawable.ic_fn_jd to Color(0xFFE1251B)
                                    PaymentSource.DOUYIN -> R.drawable.ic_fn_douyin to Color(0xFF8B5CF6)
                                    else -> R.drawable.ic_fn_bell to fusionColors.accent
                                }
                                SwitchRow(
                                    title = src.title,
                                    checked = enabled,
                                    onCheckedChange = { capture.allow(src, it) },
                                    sub = src.packages.joinToString(" / "),
                                    icon = srcIcon,
                                    iconTint = srcTint,
                                    divider = idx < FORMAL_PAYMENT_SOURCES.lastIndex,
                                )
                            }
                        }
                        EcoGroupTitle("页面辅助采集")
                        val pagePress = remember { MutableInteractionSource() }
                        FusionCard(strong = true, padding = PaddingValues(14.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    Modifier.fillMaxWidth().clickable(pagePress, null, role = Role.Switch) { capture.enableReceiptPages(!pagesOn) },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    FusionIconBadge(R.drawable.ic_fn_scan, Color(0xFF059669), boxSize = 32.dp, iconSize = 16.dp, radius = 10.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text("支付与收款页面（无障碍采集）", color = paperColors.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        Text("打开已支持的支付或收款详情页面时，本机补全金额、时间与交易号摘要", color = paperColors.ink3, fontSize = 11.sp)
                                    }
                                    PaperSwitch(pagesOn, null, interactionSource = pagePress)
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    DepChip(if (options.enabled) "总开关已开" else "需开总开关", options.enabled)
                                    val sourceEnabled = WechatReceiptPage.source in options.sources
                                    DepChip(if (sourceEnabled) "支持的来源已开" else "需开启${WechatReceiptPage.source.title}", sourceEnabled)
                                    DepChip(
                                        when {
                                            pageAccess && pageConnected -> "无障碍已连接"
                                            pageAccess -> "无障碍等待连接"
                                            else -> "需授无障碍权限 →"
                                        },
                                        pageAccess && pageConnected,
                                        onClick = {
                                            expandedPermission = PermissionSection.Accessibility
                                            permissionsFromSources = true
                                            route = EcoRoute.Permissions
                                        },
                                    )
                                }
                            }
                        }
                        Text(
                            "关闭单个来源后即刻停止接收该范围的新观察；无障碍页面采集独立于通知使用权，通知未授权时只要满足上述依赖仍可工作。",
                            color = paperColors.ink3, fontSize = 11.5.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }

                    EcoRoute.Permissions -> {
                        EcoPermissionsScreen(
                            uiPrefs = uiPrefs,
                            checks = checks,
                            enabled = options.enabled,
                            sources = options.sources,
                            expanded = expandedPermission,
                            select = { expandedPermission = it },
                            enableRecognition = { capture.enable(true) },
                            reconnectNotification = { capture.requestNotificationReconnect() },
                            reconnect = capture.reconnectState.collectAsState().value,
                            pagesOn = pagesOn,
                            smsOn = smsOn,
                            revoked = revoked,
                            feedback = permissionFeedback,
                            smsDenied = smsDenied && !smsAccess,
                            onTogglePages = capture::enableReceiptPages,
                            onToggleSms = capture::enableSms,
                            onOpenNotifSettings = {
                                openSettings(PermissionSection.Notification, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                                    "请在系统设置中查找「通知使用权」。")
                            },
                            onOpenA11ySettings = {
                                openSettings(PermissionSection.Accessibility, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                                    "请在系统设置中查找「无障碍服务」。")
                            },
                            onOpenOverlaySettings = {
                                openSettings(PermissionSection.Overlay, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
                                    "请在系统设置中查找「显示在其他应用上层」。")
                            },
                            onRequestSms = { smsPermLauncher.launch(Manifest.permission.RECEIVE_SMS) },
                            onOpenSmsSettings = {
                                openSettings(PermissionSection.Sms, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
                                    "请在系统「应用管理 → 有余灵匣 → 权限」中查看短信权限。")
                            },
                            onPreviewOverlay = {
                                app.overlayPopup.showPreview { shown ->
                                    if (shown) permissionFeedback.remove(PermissionSection.Overlay)
                                    else {
                                        refreshAllPermissions()
                                        permissionFeedback[PermissionSection.Overlay] = if (overlayAccess)
                                            "系统未能显示悬浮卡片，请检查系统悬浮窗限制后重试。"
                                        else "请先授予悬浮窗权限。"
                                    }
                                }
                            },
                        )
                    }

                    EcoRoute.Diagnostics -> {
                        EcoDiagnosticsScreen(
                            capture = capture,
                            options = options,
                            callbacks = callbacks,
                        )
                    }
                }
            }
        }
    }
}

@Composable private fun EcoGroupTitle(text: String) {
    Text(text, color = paperColors.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
}

@Composable private fun DepChip(label: String, met: Boolean, onClick: (() -> Unit)? = null) {
    val bg = if (met) fusionColors.income.copy(alpha = 0.14f) else fusionColors.warnSoft
    val fg = if (met) fusionColors.income else fusionColors.warn
    Box(
        Modifier.clip(PaperShape.pill).background(bg)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text((if (met) "✓ " else "! ") + label, color = fg, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable private fun EcoStatusHeroCard(
    hero: HeroStatus,
    notif: ChannelStatus,
    wxPage: ChannelStatus,
    sms: ChannelStatus,
    lastCapture: String,
    onGoPermissions: () -> Unit,
) {
    val f = fusionColors
    val p = paperColors
    val reduced = reducedMotion()
    val dotColor = when (hero.tone) {
        "ok" -> f.income
        "part" -> f.accent
        "warn" -> f.warn
        else -> p.ink3
    }
    val pulsing = !reduced && (hero.tone == "ok" || hero.tone == "part")
    val wave = if (pulsing) rememberInfiniteTransition(label = "ecoPulse")
        .animateFloat(0f, 1f, paperLoop(2000, PaperMotion.Ease, reverse = false), label = "ecoWave").value else 0f
    val (heroBg, heroBorder) = when (hero.tone) {
        "ok" -> Brush.linearGradient(listOf(f.income.copy(alpha = 0.14f), f.glassStrong)) to f.income.copy(alpha = 0.36f)
        "part" -> Brush.linearGradient(listOf(f.accentSoft, f.glassStrong)) to f.accent.copy(alpha = 0.36f)
        "warn" -> Brush.linearGradient(listOf(f.warnSoft, f.glassStrong)) to f.warn.copy(alpha = 0.38f)
        else -> Brush.linearGradient(listOf(f.glass, f.glass)) to f.glassBorder
    }
    Column(
        Modifier.fillMaxWidth()
            .clip(PaperShape.large)
            .background(heroBg)
            .border(1.dp, heroBorder, PaperShape.large)
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                if (pulsing) {
                    Box(
                        Modifier.size(10.dp).graphicsLayer {
                            val s = 0.85f + wave * 1.15f
                            scaleX = s; scaleY = s
                            alpha = (1f - wave) * 0.75f
                        }.border(1.8.dp, dotColor, CircleShape)
                    )
                }
                Box(Modifier.size(10.dp).clip(CircleShape).background(dotColor))
            }
            Column(Modifier.weight(1f)) {
                Text(hero.title, color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(hero.sub, color = p.ink2, fontSize = 11.5.sp)
            }
            if (hero.needFix) {
                PaperButton("去处理", onGoPermissions, tone = ButtonTone.Primary, small = true)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChannelTile("支付通知", R.drawable.ic_fn_bell, notif, Modifier.weight(1f))
            ChannelTile("页面采集", R.drawable.ic_fn_scan, wxPage, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChannelTile("银行动账短信", R.drawable.ic_fn_inbox, sms, Modifier.fillMaxWidth())
        }
        HorizontalDivider(color = p.line)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("最近捕获时间", color = p.ink3, fontSize = 11.sp)
            Text(lastCapture, color = p.ink2, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable private fun ChannelTile(name: String, iconRes: Int, st: ChannelStatus, modifier: Modifier) {
    val f = fusionColors
    val p = paperColors
    val (bg, fg) = when (st.code) {
        ChannelCode.CONNECTED -> f.income.copy(alpha = 0.15f) to f.income
        ChannelCode.WAIT_CONN -> f.warnSoft to f.warn
        ChannelCode.NO_PERM -> f.expense.copy(alpha = 0.14f) to f.expense
        else -> f.glassSubtle to p.ink3
    }
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(f.glassSubtle)
            .border(1.dp, p.line, RoundedCornerShape(16.dp)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(iconRes), null, Modifier.size(14.dp), tint = p.ink2)
            Text(name, color = p.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.clip(PaperShape.pill).background(bg).padding(horizontal = 8.dp, vertical = 2.dp)) {
            Text(st.label, color = fg, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
        }
        Text(st.hint, color = p.ink3, fontSize = 10.5.sp, lineHeight = 14.sp, maxLines = 2)
    }
}

@Composable private fun EcoDiagnosticsScreen(
    capture: PaymentCapture,
    options: local.youyu.xiaozhang.platform.RecognitionOptions,
    callbacks: Map<PaymentSource, Int>,
) {
    val context = LocalContext.current
    val app = context.applicationContext as YouyuApplication
    val access by capture.access.collectAsState()
    val connected by capture.connected.collectAsState()
    val pageAccess by capture.pageAccess.collectAsState()
    val pageConnected by capture.pageConnected.collectAsState()
    val events by capture.diagnostics.events.collectAsState()
    val attempts by capture.diagnostics.samples.collectAsState()
    val counts by capture.diagnostics.sampleCallbacks.collectAsState()
    val changes by capture.changes.collectAsState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    val eventTime = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()) }
    fun status(granted: Boolean, bound: Boolean) = when {
        !granted -> "未授权"
        bound -> "已授权 · 已连接"
        else -> "已授权 · 等待连接"
    }
    EcoGroupTitle("系统服务")
    FusionCard(strong = true) {
        DetailRow("通知监听", status(access, connected))
        DetailRow("无障碍页面采集", status(pageAccess, pageConnected))
        Note("以下是应用在本机观察到的最近 24 条事件。系统未提供断开原因时，只记录连接状态变化。")
        events.take(if (expanded) 24 else 3).forEach { event ->
            Note(eventTime.format(Instant.ofEpochMilli(event.at)) + "　" + event.description)
        }
        if (events.isEmpty()) Note("尚无服务事件")
        if (events.size > 3) PaperButton(if (expanded) "收起记录" else "查看全部 ${events.size} 条记录", { expanded = !expanded }, small = true)
    }

    EcoGroupTitle("虚构通知投递自检")
    val sampleOn = PaymentSource.SAMPLE in options.sources
    val prerequisite = when {
        !options.enabled -> "请先在「自动记账与支付观察」启用识别总开关。"
        !sampleOn -> "开启虚构测试来源后可发送样本。"
        !access -> "请先在「权限」授予通知使用权。"
        !connected -> "等待通知监听连接，可在「权限」请求重新连接。"
        else -> null
    }
    var second by rememberSaveable { mutableStateOf(false) }
    var feedback by rememberSaveable { mutableStateOf("") }
    fun send() {
        feedback = if (sendSample(context, second)) "" else "系统未允许投递。请检查应用通知权限和虚构支付样本通知渠道。"
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) send() else feedback = "发送通知权限未授予，本次样本未投递。"
    }
    var showAllSamples by rememberSaveable { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf<SampleSnapshot?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempts, changes, retry) {
        try {
            snapshot = withContext(Dispatchers.IO) { app.ledger.sampleSnapshot(attempts) }
            failed = false
        } catch (_: SQLiteException) { failed = true }
    }
    FusionCard(strong = true) {
        SwitchRow("启用虚构测试来源", sampleOn, { capture.allow(PaymentSource.SAMPLE, it) },
            sub = "样本只在这里查看，不计入待核对或账单。", divider = false)
        Note("两份样本都是 ¥28.00。重复发送样本 1 可核对去重，发送样本 2 可核对同金额、不同单号的处理。")
        if (prerequisite != null) Note(prerequisite)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in 1..2) PaperButton("发送虚构样本 $i", {
                second = i == 2
                if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS) else send()
            }, Modifier.weight(1f), tone = ButtonTone.Primary, small = true, enabled = prerequisite == null)
        }
        if (feedback.isNotEmpty()) Note(feedback)
        for (i in 1..2) {
            val attempt = attempts[i]
            val outcome = attempt?.let { sampleOutcome(it, snapshot?.work?.get(it.workId)) } ?: "尚未投递"
            Note("样本 $i · 本次运行回调 ${counts[i] ?: 0} 次 · $outcome")
        }
        if (failed) {
            Note("测试观察读取失败。")
            PaperButton("重新读取", { retry++ }, small = true)
        } else snapshot?.let { result ->
            Note("近 30 天测试观察 · ${result.rows.size} 条")
            (if (showAllSamples) result.rows else result.rows.take(5)).forEach { row ->
                Note(listOfNotNull(row.numberTail?.let { "单号尾号 $it" }, row.cents?.let(Money::display),
                    eventTime.format(Instant.ofEpochMilli(row.lastPost))).joinToString(" · "))
            }
            if (result.rows.size > 5) PaperButton(if (showAllSamples) "收起测试观察" else "查看全部测试观察", { showAllSamples = !showAllSamples }, small = true)
        }
    }

    EcoGroupTitle("银行短信解析自检")
    var smsFeedback by rememberSaveable { mutableStateOf("") }
    FusionCard(strong = true) {
        Note("用内置示例检查本地解析，无需短信权限。真实银行短信的接收情况请看下方识别计数。")
        PaperButton("测试短信解析", {
            val sample = "【招商银行】您尾号8842的储蓄卡于12月04日18:30在星巴克消费人民币38.50元，余额1234.50元。"
            val res = SmsReceiptParser.inspect("95555", sample, System.currentTimeMillis())
            smsFeedback = if (res == null) "示例短信解析失败。" else "示例解析通过 · ${res.bank} · ${res.directionLabel} ${Money.display(res.cents)}"
        }, small = true)
        if (smsFeedback.isNotEmpty()) Note(smsFeedback)
    }

    EcoGroupTitle("本次运行的识别计数")
    FusionCard(strong = true) {
        PaymentSource.entries.filter { it != PaymentSource.BANK_SMS }.forEach { src ->
            DetailRow(src.title + " · 通知回调", "${callbacks[src] ?: 0} 次")
        }
        DetailRow("银行短信 · 识别成功", "${callbacks[PaymentSource.BANK_SMS] ?: 0} 次")
        Note("进程重启后计数归零。上方的内置短信解析不会增加此计数。")
    }
}

internal data class SampleSnapshot(val rows: List<Observation>, val work: Map<String, LedgerDb.NoticeWork>)

internal fun Ledger.sampleSnapshot(attempts: Map<Int, local.youyu.xiaozhang.platform.SampleAttempt>): SampleSnapshot = atomic {
    val rows = dao.diagnosticObservations(System.currentTimeMillis() - OBSERVATION_AGE)
    val work = attempts.values.mapNotNull { it.workId }.distinct().mapNotNull { dao.work(it) }.associateBy { it.id }
    SampleSnapshot(rows, work)
}

internal fun sampleOutcome(attempt: local.youyu.xiaozhang.platform.SampleAttempt, work: LedgerDb.NoticeWork?): String = when {
    attempt.problem != null -> attempt.problem
    !attempt.received -> "已请求投递，等待系统回调"
    work == null -> "已收到回调，等待读取处理结果"
    work.owner != null && work.owner in attempt.previousOwners -> "已去重，沿用原测试观察"
    work.owner != null -> "已生成测试观察"
    else -> WorkState.valueOf(work.state).caption
}
