package local.youyu.xiaozhang.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import local.youyu.xiaozhang.platform.ListenerReconnect
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.PaymentSource
import local.youyu.xiaozhang.store.WechatReceiptPage

internal enum class PermissionSection(val title: String, val icon: Int, val reason: String) {
    Notification("通知识别", R.drawable.ic_fn_bell, "读取已选支付应用的新通知，提取交易金额和状态，用于自动记账或待核对。"),
    Accessibility("页面采集", R.drawable.ic_fn_scan, "通知有时缺少完整账单详情。授权后可从已支持的支付或收款详情页面补全交易与到账信息，仅在本机离线解析。"),
    Sms("银行动账短信", R.drawable.ic_fn_inbox, "接收新到的银行动账短信，从中识别金额和账户尾号。应用只在本机解析，不读取历史收件箱。"),
    Overlay("悬浮确认卡", R.drawable.ic_fn_layers, "在支付应用上方显示确认卡，让你当场核对或撤销入账。"),
}

internal data class PermissionCheck(
    val section: PermissionSection,
    val needed: Boolean,
    val granted: Boolean,
    val connected: Boolean? = null,
) {
    val ready get() = granted && connected != false
    val systemStatus get() = when {
        !granted -> "待授权"
        connected == false -> "等待连接"
        connected == true -> "已连接"
        else -> "已授权"
    }
}

internal fun permissionChecks(
    enabled: Boolean, sources: Set<PaymentSource>, receiptPages: Boolean, access: Boolean,
    connected: Boolean, pageAccess: Boolean, pageConnected: Boolean, smsOn: Boolean,
    smsAccess: Boolean, overlayOn: Boolean, overlayAccess: Boolean,
) = listOf(
    PermissionCheck(PermissionSection.Notification, enabled && FORMAL_PAYMENT_SOURCES.any { it in sources }, access, connected),
    PermissionCheck(PermissionSection.Accessibility, enabled && receiptPages && WechatReceiptPage.source in sources, pageAccess, pageConnected),
    PermissionCheck(PermissionSection.Sms, enabled && smsOn, smsAccess),
    PermissionCheck(PermissionSection.Overlay, enabled && overlayOn, overlayAccess),
)

internal fun List<PermissionCheck>.summary(): Pair<String, Boolean> {
    val selected = filter { it.needed }
    if (selected.isEmpty()) return "按需开启" to false
    val total = selected.size
    val granted = selected.count { it.granted }
    val ready = selected.count { it.ready }
    return when {
        granted < total -> "待授权 ($granted/$total)" to false
        ready < total -> "等待连接 ($ready/$total)" to false
        else -> "已就绪 ($ready/$total)" to true
    }
}

@Composable internal fun EcoPermissionsScreen(
    uiPrefs: UiPreferencesState?, checks: List<PermissionCheck>, enabled: Boolean, sources: Set<PaymentSource>,
    expanded: PermissionSection?, select: (PermissionSection?) -> Unit,
    enableRecognition: () -> Unit, reconnectNotification: () -> Unit, reconnect: ListenerReconnect,
    pagesOn: Boolean, smsOn: Boolean, revoked: Long, feedback: Map<PermissionSection, String>,
    smsDenied: Boolean, onTogglePages: (Boolean) -> Unit, onToggleSms: (Boolean) -> Unit,
    onOpenNotifSettings: () -> Unit, onOpenA11ySettings: () -> Unit, onOpenOverlaySettings: () -> Unit,
    onRequestSms: () -> Unit, onOpenSmsSettings: () -> Unit, onPreviewOverlay: () -> Unit,
) {
    val p = paperColors
    val f = fusionColors
    val selected = checks.filter { it.needed }
    val issue = selected.firstOrNull { !it.granted } ?: selected.firstOrNull { !it.ready }
    var reveal by remember { mutableStateOf<PermissionSection?>(null) }
    val title = when {
        !enabled -> "自动记账已关闭"
        issue != null -> issue.section.title + if (issue.granted) "等待系统连接" else "需要授权"
        selected.isEmpty() -> "尚未启用识别功能"
        else -> "已启用的功能均已就绪"
    }
    val detail = when {
        !enabled -> "可以在下方选择功能并开启自动记账。"
        selected.isEmpty() -> "按需启用下方功能。"
        else -> "已就绪 ${selected.count { it.ready }} / ${selected.size} 项"
    }
    val actionable = if (issue == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "查看原因") {
        select(issue.section)
        reveal = issue.section
    }
    FusionCard(modifier = actionable, strong = true) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FusionIconBadge(if (issue != null) R.drawable.ic_fn_alert else R.drawable.ic_fn_shield,
                if (issue != null) f.warn else f.accent, boxSize = 40.dp, iconSize = 21.dp, radius = 14.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = p.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(detail, color = p.ink2, fontSize = 12.sp)
            }
            if (issue != null) Icon(painterResource(R.drawable.ic_fn_chev_right), null, Modifier.size(16.dp), tint = p.ink3)
        }
    }

    FusionCard(strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
        Column {
            checks.forEachIndexed { index, check ->
                val section = check.section
                val open = expanded == section
                val requester = remember(section) { BringIntoViewRequester() }
                LaunchedEffect(reveal, open) {
                    if (reveal == section && open) {
                        requester.bringIntoView()
                        reveal = null
                    }
                }
                val status = when {
                    !enabled -> "总开关已关闭"
                    section == PermissionSection.Accessibility && pagesOn && WechatReceiptPage.source !in sources -> "待选来源"
                    !check.needed -> "未启用"
                    check.connected == null && check.ready -> "已就绪"
                    else -> check.systemStatus
                }
                Row(Modifier.fillMaxWidth().bringIntoViewRequester(requester)
                    .clickable(role = Role.Button) { select(if (open) null else section) }
                    .semantics { stateDescription = if (open) "已展开" else "已收起" }
                    .heightIn(min = 62.dp).padding(vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FusionIconBadge(section.icon, f.accent, boxSize = 34.dp, iconSize = 17.dp, radius = 11.dp)
                    Column(Modifier.weight(1f)) {
                        Text(section.title, color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(status, color = if (!check.needed) p.ink3 else if (check.ready) f.income else f.warn, fontSize = 12.sp)
                    }
                    Icon(painterResource(if (open) R.drawable.ic_fn_chev_up else R.drawable.ic_fn_chev_down),
                        null, Modifier.size(16.dp), tint = p.ink3)
                }
                AnimatedVisibility(visible = open,
                    enter = expandVertically(paperTween(200)) + fadeIn(paperTween(160)),
                    exit = shrinkVertically(paperTween(160)) + fadeOut(paperTween(120))) {
                    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!enabled) PaperButton("开启自动记账", enableRecognition, small = true)
                        else Note("自动记账已开启")
                        when (section) {
                            PermissionSection.Notification -> {
                                val names = FORMAL_PAYMENT_SOURCES.filter { it in sources }.joinToString("、") { it.title }
                                Note("已启用来源 · " + names.ifEmpty { "尚未选择" })
                            }
                            PermissionSection.Accessibility -> {
                                val source = WechatReceiptPage.source
                                Note("支持的页面 · ${source.title}转账收款详情（${if (source in sources) "来源已启用" else "来源未启用"}）")
                                SwitchRow("自动记录支付页面", pagesOn, onTogglePages)
                            }
                            PermissionSection.Sms -> SwitchRow("记录银行动账短信", smsOn, onToggleSms)
                            PermissionSection.Overlay -> SwitchRow("显示悬浮确认卡", uiPrefs?.ecoOverlayEnabled == true,
                                { uiPrefs?.updateEcoOverlayEnabled(it) })
                        }
                        Note("系统授权 · " + if (check.granted) "已授权" else "未授权")
                        if (check.granted && check.connected != null) Note("服务连接 · ${check.systemStatus}")
                        if (section == PermissionSection.Notification && check.needed && check.granted && check.connected == false) {
                            PaperButton("重新连接", reconnectNotification, small = true, enabled = !reconnect.pending)
                            when (reconnect) {
                                ListenerReconnect.Requested -> Note("已请求系统重新连接，等待服务响应。")
                                ListenerReconnect.Refreshing -> Note("正在刷新通知监听服务…")
                                ListenerReconnect.TimedOut -> Note("系统仍未连接。可点「查看系统设置」，将本应用的通知使用权关闭再开启，返回后点「重新连接」。")
                                ListenerReconnect.Refused -> Note("系统未接受重连请求，请查看系统设置。")
                                ListenerReconnect.Idle -> Unit
                            }
                        }
                        if (section == PermissionSection.Accessibility && check.needed && !check.ready) {
                            Note(if (check.granted) "服务已授权，正在等待系统连接。若一直没有连接，可在系统无障碍设置中关闭再开启本服务。"
                                else "请开启「有余灵匣」的无障碍服务。")
                        }
                        val openSystemSettings = when (section) {
                            PermissionSection.Notification -> onOpenNotifSettings
                            PermissionSection.Accessibility -> onOpenA11ySettings
                            PermissionSection.Sms -> onOpenSmsSettings
                            PermissionSection.Overlay -> onOpenOverlaySettings
                        }
                        if (section == PermissionSection.Sms && !check.granted) {
                            if (smsDenied) Note("短信权限未授予，可在系统权限设置中手动开启。")
                            else PaperButton("允许接收新短信", onRequestSms, small = true)
                            PaperButton("打开系统权限设置", onOpenSmsSettings, small = true)
                        } else {
                            PaperButton(if (check.granted) "查看系统设置" else "前往授权", openSystemSettings, small = true)
                        }
                        if (section == PermissionSection.Overlay && check.granted)
                            PaperButton("预览悬浮卡", onPreviewOverlay, small = true)
                        if (section == PermissionSection.Notification) {
                            SwitchRow("自动记录收款 / 动账通知", uiPrefs?.ecoAutoRecordNotice ?: true,
                                { uiPrefs?.updateEcoAutoRecordNotice(it) })
                            if (revoked != 0L) Note("最近撤回通知授权 · " +
                                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(Instant.ofEpochMilli(revoked).atZone(ZoneId.systemDefault())))
                        }
                        feedback[section]?.let { Note(it) }
                        PermissionReason("为什么需要此权限？", section.reason)
                        if (section == PermissionSection.Accessibility) {
                            PermissionReason(
                                "无障碍服务自动关闭怎么办？",
                                "在「应用启动管理」中找到「有余灵匣」，关闭「自动管理」，再打开「允许自启动」「允许关联启动」和「允许后台活动」。",
                            )
                        }
                    }
                }
                if (index < checks.lastIndex) HorizontalDivider(color = p.line)
            }
        }
    }
}

@Composable private fun PermissionReason(title: String, body: String) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    val rot by animateFloatAsState(if (expanded) 90f else 0f, paperTween(220, easing = PaperMotion.Ease), label = "tutChev")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = !expanded }
                .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                .heightIn(min = 48.dp).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_fn_chev_right), null,
                    Modifier.size(14.dp).graphicsLayer { rotationZ = rot },
                    tint = paperColors.ink2,
                )
                Text(title, color = paperColors.ink2, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(if (expanded) "收起" else "展开", color = paperColors.ink3, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(paperTween(220, easing = PaperMotion.Ease)) + fadeIn(paperTween(200, easing = PaperMotion.Standard)),
            exit = shrinkVertically(paperTween(180, easing = PaperMotion.Standard)) + fadeOut(paperTween(140, easing = PaperMotion.Standard)),
        ) {
            Box(Modifier.padding(bottom = 10.dp)) { Note(body) }
        }
    }
}
