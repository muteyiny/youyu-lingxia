package local.youyu.xiaozhang.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.platform.PlanReminders
import local.youyu.xiaozhang.platform.PlanWidgets
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.vault.VaultStore
import java.io.IOException
import java.time.LocalDate

private data class ModuleVisual(val label: String, val sub: String, val icon: Int, val tint: Color)

private val moduleVisuals = linkedMapOf(
    BackupModule.LEDGER to ModuleVisual("普通账本", "账本、账户、收支流水、分类与预算", R.drawable.ic_fn_wallet, Color(0xFF2563EB)),
    BackupModule.PLANS to ModuleVisual("计划", "每日与单日计划、完成历史及提醒规则", R.drawable.ic_fn_calendar, Color(0xFF10B981)),
    BackupModule.VAULT to ModuleVisual("密码库", "保持原密文封装，恢复仍需原主密码或恢复码", R.drawable.ic_fn_shield, Color(0xFF8B5CF6)),
    BackupModule.ATTACHMENTS to ModuleVisual("头像和账单附件", "头像图片与各版本账单凭证图片", R.drawable.ic_fn_file, Color(0xFFF59E0B)),
    BackupModule.SETTINGS to ModuleVisual("外观与附件设置", "深浅色、减弱动画及本地偏好配置", R.drawable.ic_fn_sliders, Color(0xFF06B6D4)),
)

private val moduleNames = moduleVisuals.mapValues { it.value.label }

internal class BackupExportFailure(cause: IOException) : IOException(cause)

private class PickerState {
    var encrypted: ByteArray? = null
    var password: CharArray? = null
    var active = true
    var credentialEpoch = 0L
    fun clear() {
        password?.fill('\u0000')
        password = null
        encrypted?.fill(0)
        encrypted = null
    }
}

private fun TextFieldState.clearInput() = edit { replace(0, length, "") }
private fun TextFieldState.takeInput() = CharArray(text.length) { text[it] }.also { clearInput() }

@Composable
private fun BackupPrivacy(picker: PickerState, outer: TextFieldState, inner: TextFieldState, leave: () -> Unit) {
    val activity = LocalActivity.current
    val root = LocalView.current.rootView
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentLeave by rememberUpdatedState(leave)
    DisposableEffect(activity, root, lifecycle) {
        picker.active = true
        val window = activity?.window
        val wasSecure = (window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE != 0
        val autofill = root.importantForAutofill
        val restoreCapture: (() -> Unit)? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val previous = root.importantForContentCapture
            root.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
            { root.importantForContentCapture = previous }
        } else null
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        fun invalidateCredential() {
            picker.credentialEpoch++
            outer.clearInput()
            inner.clearInput()
            currentLeave()
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) invalidateCredential()
        }
        val context = root.context
        val screen = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) invalidateCredential()
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED)
        else context.registerReceiver(screen, filter)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            context.unregisterReceiver(screen)
            outer.clearInput()
            inner.clearInput()
            picker.active = false
            picker.clear()
            root.importantForAutofill = autofill
            restoreCapture?.invoke()
            if (!wasSecure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

@Composable
private fun BackupHeroBanner(
    formatBadge: String = "格式 11",
    tabs: (@Composable () -> Unit)? = null,
) {
    val f = fusionColors
    val p = paperColors
    Column(
        Modifier.fillMaxWidth().fusionStagger(0)
            .clip(PaperShape.large)
            .background(Brush.linearGradient(listOf(f.accent.copy(alpha = 0.14f), f.accent2.copy(alpha = 0.14f))))
            .border(1.dp, f.accent.copy(alpha = 0.24f), PaperShape.large)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FusionIconBadge(R.drawable.ic_fn_shield, f.income, boxSize = 38.dp, iconSize = 19.dp, radius = 12.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("AES-256-GCM 独立口令本地加密", color = p.ink, fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold)
                Text("零联网传输 · 导出 .yybook 密文文件 · 恢复前强制试恢复预览", color = p.ink3, fontSize = 11.5.sp)
            }
            if (tabs == null) {
                Box(Modifier.clip(PaperShape.pill).background(f.accentSoft).padding(horizontal = 8.dp, vertical = 3.dp)) {
                    Text(formatBadge, color = f.accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        tabs?.invoke()
    }
}

@Composable
private fun ModuleOptions(
    available: Set<BackupModule>,
    selected: Set<BackupModule>,
    enabled: Boolean,
    clearVault: Boolean = false,
    ledgerSummary: String? = null,
    onSelect: (Set<BackupModule>) -> Unit,
) {
    val p = paperColors
    val f = fusionColors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((module, visual) in moduleVisuals) {
            if (module !in available) continue
            val checked = module in selected
            val title = if (clearVault && module == BackupModule.VAULT) "恢复到无密码库" else visual.label
            val sub = when {
                clearVault && module == BackupModule.VAULT -> "勾选后将在核验凭证后移除本机现有密码库"
                module == BackupModule.LEDGER && ledgerSummary != null -> ledgerSummary
                else -> visual.sub
            }
            val press = remember { MutableInteractionSource() }
            val cardBg by animateColorAsState(if (checked) f.glassStrong else f.glass, paperTween(PaperMotion.TOGGLE), label = "modBg")
            val cardBorder by animateColorAsState(if (checked) f.accent.copy(alpha = 0.55f) else f.glassBorder, paperTween(PaperMotion.TOGGLE), label = "modBorder")
            val checkFill by animateColorAsState(if (checked) f.accent else Color.Transparent, paperTween(PaperMotion.TOGGLE), label = "modCheckFill")
            val checkEdge by animateColorAsState(if (checked) f.accent else p.lineStrong, paperTween(PaperMotion.TOGGLE), label = "modCheckEdge")
            val checkScale by animateFloatAsState(if (checked) 1.06f else 1f, paperSpring(0.55f, 520f), label = "modCheckScale")
            Row(
                Modifier.fillMaxWidth()
                    .fusionPressScale(press, 0.98f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(cardBg)
                    .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
                    .toggleable(
                        value = checked,
                        interactionSource = press,
                        indication = null,
                        enabled = enabled,
                        role = Role.Checkbox,
                    ) { on ->
                        onSelect(if (on) selected + module else selected - module)
                    }
                    .padding(horizontal = 13.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                FusionIconBadge(visual.icon, visual.tint, boxSize = 36.dp, iconSize = 18.dp, radius = 11.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                    Text(sub, color = p.ink3, fontSize = 11.sp, lineHeight = 15.sp)
                }
                Box(
                    Modifier.size(22.dp)
                        .graphicsLayer { scaleX = checkScale; scaleY = checkScale }
                        .clip(CircleShape)
                        .background(checkFill)
                        .border(1.8.dp, checkEdge, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (checked) Icon(painterResource(R.drawable.ic_fn_check), null, Modifier.size(13.dp), tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun PasswordStrengthChip(len: Int) {
    val f = fusionColors
    val p = paperColors
    val ok = len in 8..256
    val (label, targetFg, targetBg) = when {
        len == 0 -> Triple("需 8~256 位独立口令", p.ink3, f.glassSubtle)
        len < 8 -> Triple("已输入 $len 位 · 还差 ${8 - len} 位", f.warn, f.warnSoft)
        len < 12 -> Triple("已输入 $len 位 · 可用", f.accent, f.accentSoft)
        else -> Triple("已输入 $len 位 · 强口令", f.income, f.income.copy(alpha = 0.14f))
    }
    val fg by animateColorAsState(targetFg, paperTween(PaperMotion.TOGGLE), label = "pwChipFg")
    val bg by animateColorAsState(targetBg, paperTween(PaperMotion.TOGGLE), label = "pwChipBg")
    Box(Modifier.clip(PaperShape.pill).background(bg).padding(horizontal = 9.dp, vertical = 3.dp)) {
        Text(label, color = fg, fontSize = 10.5.sp, fontWeight = if (ok) FontWeight.Bold else FontWeight.SemiBold)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackupForm(model: LedgerModel) {
    val p = paperColors
    val f = fusionColors
    val context = LocalContext.current
    val resolver = context.contentResolver
    val recovery = remember { RecoveryCopy(context, model.store) }
    var hasRecovery by remember { mutableStateOf(false) }
    LaunchedEffect(recovery) { hasRecovery = withContext(Dispatchers.IO) { recovery.exists() } }
    val picker = remember { PickerState() }
    val outer = remember { TextFieldState() }
    val inner = remember { TextFieldState() }
    val all = moduleNames.keys
    var selected by remember { mutableStateOf(all.toSet()) }
    var archive by remember { mutableStateOf<BackupArchive?>(null) }
    var trial by remember { mutableStateOf<BackupTrial?>(null) }
    var status by remember { mutableStateOf("") }
    var useRecovery by remember { mutableStateOf(false) }
    var targetHasVault by remember { mutableStateOf(false) }
    var allowClear by remember { mutableStateOf(false) }
    var activeTab by rememberSaveable { mutableIntStateOf(0) }

    BackupPrivacy(picker, outer, inner) {
        if (BackupModule.VAULT in selected) { trial = null; allowClear = false }
    }
    fun reset() {
        archive = null
        trial = null
        selected = all.toSet()
        inner.clearInput()
        useRecovery = false
        allowClear = false
    }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = picker.encrypted
        picker.encrypted = null
        when {
            uri == null -> { bytes?.fill(0); status = "已取消导出" }
            bytes == null -> status = "备份页面已重新打开，请重新导出。"
            else -> model.launchWork({
                try {
                    val output = resolver.openOutputStream(uri, "wt") ?: throw IOException()
                    output.use { it.write(bytes); it.flush() }
                    val saved = resolver.openInputStream(uri)?.use { Images.readLimited(it, LedgerBackup.MAX_FILE) }
                    if (saved == null || !saved.contentEquals(bytes)) throw IOException()
                    local.youyu.xiaozhang.platform.WeeklyExportReminder.exported(context)
                } catch (e: IOException) { throw BackupExportFailure(e) }
                finally { bytes.fill(0) }
            }) { status = "加密备份已导出" }
        }
    }
    fun showArchive(result: Triple<BackupArchive, BackupTrial?, Boolean>) {
        val (source, initialTrial, existing) = result
        selected = if (source.local && source.vaultAbsent) source.modules - BackupModule.VAULT else source.modules
        archive = source
        trial = initialTrial
        targetHasVault = existing
        useRecovery = false
        allowClear = false
        status = ""
    }
    fun inspect(source: BackupArchive): Triple<BackupArchive, BackupTrial?, Boolean> {
        val choices = if (source.local && source.vaultAbsent) source.modules - BackupModule.VAULT else source.modules
        val independent = source.format < 9 || (BackupModule.ATTACHMENTS in choices) == (BackupModule.LEDGER in choices)
        val initial = if (independent && choices.isNotEmpty() && BackupModule.VAULT !in choices)
            LedgerBackup.trial(context, source, choices, target = model.store) else null
        return Triple(source, initial, source.local && source.vaultAbsent && VaultStore(model.store).exists())
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val password = picker.password
        picker.password = null
        when {
            uri == null -> { password?.fill('\u0000'); status = "已取消选择备份" }
            password == null -> status = "备份页面已重新打开，请重新输入备份密码并选择文件。"
            else -> model.launchWork({
                try {
                    val bytes = resolver.openInputStream(uri)?.use { Images.readLimited(it, LedgerBackup.MAX_FILE) } ?: throw IOException()
                    inspect(LedgerBackup.open(LedgerBackup.decrypt(bytes, password)))
                } finally { password.fill('\u0000') }
            }, ::showArchive)
        }
    }

    val source = archive
    if (source == null) {
        val ledgerSummary = model.data?.let { d ->
            "${d.entries.count { it.deletedAt == null }} 条记录 · ${d.accounts.size} 个账户 · ${d.books.size} 个账本"
        }
        BackupHeroBanner {
            SegSwitch(listOf("加密导出", "恢复与迁移", "本机快照"), activeTab, { activeTab = it })
        }

        if (status.isNotEmpty()) {
            FusionCard(strong = true, padding = PaddingValues(13.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(painterResource(R.drawable.ic_fn_check), null, Modifier.size(16.dp), tint = f.income)
                    Text(status, color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        val density = LocalDensity.current
        val shiftPx = with(density) { 24.dp.roundToPx() }
        val slideSpec = paperTween<IntOffset>(PaperMotion.PAGE, easing = PaperMotion.Ease)
        val fadeInSpec = paperTween<Float>(PaperMotion.PAGE, easing = PaperMotion.Ease)
        val fadeOutSpec = paperTween<Float>(90, easing = PaperMotion.Standard)
        val instant = reducedMotion()
        AnimatedContent(
            targetState = activeTab,
            transitionSpec = {
                val dir = if (targetState >= initialState) 1 else -1
                if (instant) (fadeIn(fadeInSpec) togetherWith fadeOut(fadeOutSpec)).using(null)
                else (slideInHorizontally(slideSpec) { shiftPx * dir } + fadeIn(fadeInSpec, initialAlpha = 0.25f)) togetherWith
                    (slideOutHorizontally(slideSpec) { -shiftPx * dir / 2 } + fadeOut(fadeOutSpec))
            },
            label = "backupTab",
        ) { tabIdx ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val ready = !model.busy && outer.text.length in 8..256
                when (tabIdx) {
                    0 -> {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("选择导出模块", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("已选 ${selected.size} / ${all.size}", color = f.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                        ModuleOptions(all, selected, !model.busy, ledgerSummary = ledgerSummary, onSelect = { selected = it })

                        FusionCard(strong = true) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("设置独立备份密码", color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                PasswordStrengthChip(outer.text.length)
                            }
                            OutlinedSecureTextField(
                                outer,
                                Modifier.fillMaxWidth(),
                                enabled = !model.busy,
                                shape = RoundedCornerShape(14.dp),
                                label = { Text("独立备份密码（至少 8 位）") },
                                textObfuscationMode = TextObfuscationMode.Hidden,
                            )
                            Note("备份文件使用该独立口令单独加密，与密码库主密码互相隔离。请妥善记住此口令，忘记将无法解密备份。")
                            PaperButton(
                                text = "导出加密备份",
                                onClick = {
                                    val password = outer.takeInput()
                                    val modules = selected
                                    status = ""
                                    model.launchWork({
                                        try { LedgerBackup.encrypt(LedgerBackup.export(model.store, modules), password) }
                                        finally { password.fill('\u0000') }
                                    }) { bytes ->
                                        if (picker.active) {
                                            picker.encrypted = bytes
                                            create.launch("有余灵匣-" + LocalDate.now() + ".yybook")
                                        } else bytes.fill(0)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = ready && selected.isNotEmpty(),
                                tone = ButtonTone.Primary,
                                icon = R.drawable.ic_fn_backup,
                            )
                        }
                    }

                    1 -> {
                        FusionCard(strong = true) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("导入 .yybook 加密备份", color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                PasswordStrengthChip(outer.text.length)
                            }
                            Note("恢复采用「先试恢复校验 → 再原子替换」两步保护：校验失败绝不改动本机数据，替换前会自动保留本机还原点。")
                            OutlinedSecureTextField(
                                outer,
                                Modifier.fillMaxWidth(),
                                enabled = !model.busy,
                                shape = RoundedCornerShape(14.dp),
                                label = { Text("输入该备份的独立密码（至少 8 位）") },
                                textObfuscationMode = TextObfuscationMode.Hidden,
                            )
                            PaperButton(
                                text = "选择备份并试恢复",
                                onClick = {
                                    picker.password = outer.takeInput()
                                    status = ""
                                    open.launch(arrayOf("*/*"))
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = ready,
                                tone = ButtonTone.Primary,
                                icon = R.drawable.ic_fn_file,
                            )
                        }

                        if (hasRecovery) {
                            RecoveryPointCard(!model.busy) {
                                outer.clearInput()
                                model.launchWork({ inspect(LedgerBackup.openLocal(recovery)) }, ::showArchive)
                            }
                        }
                    }

                    else -> {
                        if (hasRecovery) {
                            RecoveryPointCard(!model.busy) {
                                outer.clearInput()
                                model.launchWork({ inspect(LedgerBackup.openLocal(recovery)) }, ::showArchive)
                            }
                        }
                        LocalBackupPanel(model, autoExpand = true) { load ->
                            outer.clearInput()
                            model.launchWork({ inspect(load()) }, ::showArchive)
                        }
                    }
                }
            }
        }
        return
    }

    // 第二阶段：试恢复预览与确认替换
    val accepted = trial
    BackupHeroBanner("已解封 · 格式 ${source.format}")

    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("选择要恢复的模块", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text("仅替换勾选模块", color = f.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
    }
    ModuleOptions(source.modules, selected, !model.busy, source.local && source.vaultAbsent) {
        selected = it
        trial = null
        inner.clearInput()
        allowClear = false
    }

    val includesVault = BackupModule.VAULT in selected
    val removing = includesVault && source.local && source.vaultAbsent && targetHasVault
    val needIncoming = includesVault && !source.vaultAbsent && accepted == null

    if (removing) {
        FusionCard(strong = true) {
            InlineNote("这个本机还原点创建时没有密码库。选中后将移除当前密码库。", attention = true)
            if (accepted != null) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .toggleable(allowClear, !model.busy, Role.Checkbox) { allowClear = it }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(allowClear, null)
                    Text("确认移除本机现有密码库", color = f.expense, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (needIncoming || (removing && accepted != null)) {
        FusionCard(strong = true) {
            Text(
                if (needIncoming) "验证备份中密码库的原凭证" else "验证本机现有密码库的凭证",
                color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((value, label) in listOf(false to "主密码", true to "恢复码")) {
                    PaperChip(label, useRecovery == value, {
                        if (useRecovery != value) { useRecovery = value; inner.clearInput() }
                    }, small = true)
                }
            }
            OutlinedSecureTextField(
                inner,
                Modifier.fillMaxWidth(),
                enabled = !model.busy,
                shape = RoundedCornerShape(14.dp),
                label = { Text(if (useRecovery) "密码库恢复码" else "密码库主密码") },
                textObfuscationMode = TextObfuscationMode.Hidden,
            )
        }
    }

    if (accepted == null) {
        PaperButton(
            text = "试恢复所选模块",
            onClick = {
                val modules = selected
                val chars = if (needIncoming) inner.takeInput() else null
                val byCode = useRecovery
                val epoch = picker.credentialEpoch
                model.launchWork({
                    try { LedgerBackup.trial(context, source, modules, chars, byCode, model.store) }
                    finally { chars?.fill('\u0000') }
                }) { result ->
                    if (picker.active && (BackupModule.VAULT !in modules || picker.credentialEpoch == epoch)) trial = result
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !model.busy && selected.isNotEmpty() && (!needIncoming || inner.text.isNotEmpty()),
            tone = ButtonTone.Primary,
            icon = R.drawable.ic_fn_shield,
        )
    } else {
        val instant = reducedMotion()
        val entrance = remember(accepted) { Animatable(if (instant) 1f else 0f) }
        val entranceSpec = paperTween<Float>(PaperMotion.ENTER, easing = LinearEasing)
        LaunchedEffect(accepted, instant) {
            if (instant) entrance.snapTo(1f) else entrance.animateTo(1f, entranceSpec)
        }
        Column(
            Modifier.fillMaxWidth()
                .graphicsLayer {
                    val progress = if (instant) 1f else entrance.value
                    scaleX = 0.95f + 0.05f * PaperMotion.Pop.transform(progress)
                    scaleY = scaleX
                    alpha = PaperMotion.Standard.transform(progress)
                }
                .clip(PaperShape.large)
                .background(f.glassStrong)
                .border(1.5.dp, f.income.copy(alpha = 0.65f), PaperShape.large)
                .padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FusionIconBadge(R.drawable.ic_fn_check, f.income, boxSize = 30.dp, iconSize = 16.dp, radius = 10.dp)
                Text("试恢复通过", color = f.income, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Text(accepted.summary, color = p.ink, fontSize = 13.sp, lineHeight = 19.sp)
            Note("确认后替换所选模块，替换前的本机数据将自动保存为还原点。")
            val confirmText = when {
                selected == setOf(BackupModule.LEDGER) -> "确认替换本机账本"
                selected == setOf(BackupModule.PLANS) -> "确认替换本机计划"
                else -> "确认恢复所选模块"
            }
            PaperButton(
                text = confirmText,
                onClick = {
                    val chars = if (removing) inner.takeInput() else null
                    val confirmedClear = removing && allowClear
                    val byCode = useRecovery
                    model.run({
                        val replaced = try { LedgerBackup.confirmedRestore(model.store, accepted, recovery, confirmedClear, chars, byCode) }
                        finally { chars?.fill('\u0000') }
                        if (replaced && BackupModule.PLANS in accepted.modules) {
                            val app = context.applicationContext as YouyuApplication
                            PlanReminders.afterRestore(app)
                            PlanWidgets.afterChange(app)
                        }
                        replaced
                    }) { replaced ->
                        if (replaced) hasRecovery = true
                        reset()
                        status = if (replaced) "恢复完成" else "恢复完成，本机原已无密码库，已保留原还原点。"
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !model.busy && (!removing || (allowClear && inner.text.isNotEmpty())),
                tone = ButtonTone.Primary,
            )
        }
    }

    PaperButton(
        text = "取消恢复",
        onClick = { reset(); status = "已取消恢复" },
        modifier = Modifier.fillMaxWidth(),
        enabled = !model.busy,
        tone = ButtonTone.Ghost,
    )
}

@Composable
private fun RecoveryPointCard(enabled: Boolean, onOpen: () -> Unit) {
    val p = paperColors
    val f = fusionColors
    Column(
        Modifier.fillMaxWidth()
            .clip(PaperShape.large)
            .background(f.glassStrong)
            .border(1.dp, f.warn.copy(alpha = 0.5f), PaperShape.large)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FusionIconBadge(R.drawable.ic_fn_refresh, f.warn, boxSize = 36.dp, iconSize = 18.dp, radius = 11.dp)
            Column(Modifier.weight(1f)) {
                Text("替换前本机还原点", color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text("上次执行恢复前自动保存的整库应急回退快照", color = p.ink3, fontSize = 11.5.sp)
            }
        }
        PaperButton("打开本机还原点", onOpen, Modifier.fillMaxWidth(), enabled = enabled, small = true)
    }
}
