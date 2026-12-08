package local.youyu.xiaozhang.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.platform.LocalBackupJob
import local.youyu.xiaozhang.platform.WeeklyExportReminder
import local.youyu.xiaozhang.store.BackupArchive
import local.youyu.xiaozhang.store.LocalBackupItem
import java.time.Instant
import java.time.format.DateTimeFormatter

@Composable
internal fun LocalBackupPanel(
    model: LedgerModel,
    autoExpand: Boolean = false,
    onOpen: (() -> BackupArchive) -> Unit,
) {
    val p = paperColors
    val f = fusionColors
    val context = LocalContext.current
    val app = context.applicationContext as YouyuApplication
    val history = app.backupHistory
    var expanded by remember { mutableStateOf(autoExpand) }
    var copies by remember { mutableStateOf(emptyList<LocalBackupItem>()) }
    var loaded by remember { mutableStateOf(false) }
    var notifyAllowed by remember { mutableStateOf(WeeklyExportReminder.allowed(context)) }

    LaunchedEffect(autoExpand) {
        if (autoExpand && !loaded) {
            model.launchWork(history::list) { copies = it; loaded = true; expanded = true }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notifyAllowed = WeeklyExportReminder.allowed(context)
        if (notifyAllowed) WeeklyExportReminder.check(context)
    }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        notifyAllowed = WeeklyExportReminder.allowed(context)
        if (notifyAllowed) WeeklyExportReminder.check(context)
    }

    FusionCard(strong = true) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FusionIconBadge(R.drawable.ic_fn_layers, f.accent, boxSize = 36.dp, iconSize = 18.dp, radius = 11.dp)
            Column(Modifier.weight(1f)) {
                Text("本机自动轮换快照", color = p.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                Text("每日自动保留最近 7 份 · 手动保留副本独立存放", color = p.ink3, fontSize = 11.5.sp)
            }
        }
        Note("设备丢失或清除应用数据后，本机副本会随之清除；重要节点建议导出加密文件到设备之外。")

        if (!LocalBackupJob.scheduled(context)) InlineNote("系统尚未登记每日备份任务。", attention = true)
        LocalBackupJob.failure(context)?.let { InlineNote("上次自动备份未完成：$it", attention = true) }
        if (WeeklyExportReminder.due(context)) InlineNote("已到每周备份时间，建议将加密文件保存到设备以外的位置。", attention = true)

        if (!notifyAllowed) {
            InlineNote("系统通知已关闭，每周导出提醒将在此页显示。")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    PaperButton("允许备份提醒通知", { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }, Modifier.weight(1f), small = true)
                }
                PaperButton("系统通知设置", {
                    settings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }, Modifier.weight(1f), tone = ButtonTone.Ghost, small = true)
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PaperButton(
                text = "立即备份并保留",
                onClick = {
                    model.launchWork({ history.createPinned(); history.list() }) { copies = it; loaded = true; expanded = true }
                },
                modifier = Modifier.weight(1f),
                enabled = !model.busy,
                tone = ButtonTone.Primary,
                small = true,
                icon = R.drawable.ic_fn_plus,
            )
            PaperButton(
                text = if (expanded) "刷新列表" else "查看本机副本",
                onClick = {
                    model.launchWork(history::list) { copies = it; loaded = true; expanded = true }
                },
                enabled = !model.busy,
                small = true,
                icon = R.drawable.ic_fn_refresh,
            )
        }
    }

    if (!expanded) return

    Column(
        Modifier.fillMaxWidth().animateContentSize(paperTween(PaperMotion.ENTER)),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (copies.isEmpty()) {
            FusionCard {
                PaperEmpty("尚无本机快照副本", "点击上方「立即备份并保留」可立即创建一份本机固定快照。")
            }
        } else {
            Note("取消保留后，超出最近 7 份的自动轮换副本会立即清理。")
            val formatter = remember(app.clock.zone) { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(app.clock.zone) }
            copies.forEach { item ->
                key(item.id) {
                    FusionCard(strong = item.pinned, padding = PaddingValues(13.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(formatter.format(Instant.ofEpochMilli(item.created)), color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text(if (item.pinned) "已手动固定，不参与 7 份自动轮换淘汰" else "每日自动轮换副本", color = p.ink3, fontSize = 11.sp)
                            }
                            val pillBg by animateColorAsState(if (item.pinned) f.income.copy(alpha = 0.14f) else f.glassSubtle, paperTween(PaperMotion.TOGGLE), label = "snapBg")
                            val pillFg by animateColorAsState(if (item.pinned) f.income else p.ink3, paperTween(PaperMotion.TOGGLE), label = "snapFg")
                            Box(Modifier.clip(PaperShape.pill).background(pillBg).padding(horizontal = 8.dp, vertical = 3.dp)) {
                                Text(if (item.pinned) "已手动保留" else "自动轮换", color = pillFg, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PaperButton(
                                "打开此副本",
                                { onOpen { BackupArchive.localSnapshot(history, item.id) } },
                                Modifier.weight(1f),
                                enabled = !model.busy,
                                tone = ButtonTone.Primary,
                                small = true,
                            )
                            PaperButton(
                                if (item.pinned) "取消保留并参与轮换" else "手动保留",
                                { model.launchWork({ history.pin(item.id, !item.pinned); history.list() }) { copies = it } },
                                Modifier.weight(1f),
                                enabled = !model.busy,
                                tone = ButtonTone.Ghost,
                                small = true,
                            )
                        }
                    }
                }
            }
        }
    }
}
