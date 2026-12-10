package local.youyu.xiaozhang.ui

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.*

internal class ProfileLinks(
    val profile: () -> Unit,
    val accounts: () -> Unit,
    val books: () -> Unit,
    val recognition: () -> Unit,
    val observations: () -> Unit,
    val trash: () -> Unit,
    val settings: () -> Unit,
    val importFile: () -> Unit,
    val exportFile: () -> Unit,
    val backup: () -> Unit,
    val about: () -> Unit,
    val probe: () -> Unit,
)

@Composable internal fun ProfilePage(
    model: LedgerModel,
    data: LedgerView,
    appearance: Appearance,
    setAppearance: (Appearance) -> Unit,
    links: ProfileLinks,
) {
    val p = paperColors
    val f = fusionColors
    val context = LocalContext.current
    val app = context.applicationContext as YouyuApplication
    val capture = app.recognition
    val uiPrefs = LocalUiPreferences.current
    val activeAccent = uiPrefs?.accent ?: FusionAccent.Ice

    val options by capture.options.collectAsState()
    val access by capture.access.collectAsState()
    val connected by capture.connected.collectAsState()
    val pagesOn by capture.receiptPages.collectAsState()
    val pageAccess by capture.pageAccess.collectAsState()
    val pageConnected by capture.pageConnected.collectAsState()
    val changes by capture.changes.collectAsState()

    val notifState = computeNotifChannel(options.enabled, options.sources, access, connected)
    val wxPageState = computeWechatPageChannel(options.enabled, options.sources, pagesOn, pageAccess, pageConnected)
    val smsOn by capture.smsEnabled.collectAsState()
    val smsAccess by capture.smsAccess.collectAsState()
    val hero = computeHeroSummary(options.enabled, notifState, wxPageState, computeSmsChannel(options.enabled, smsOn, smsAccess))

    var pendingCount by remember { mutableStateOf<Int?>(null) }
    var pendingReadFailed by remember { mutableStateOf(false) }
    var backupCountLabel by remember { mutableStateOf("读取中") }
    LaunchedEffect(changes, data) {
        pendingReadFailed = false
        pendingCount = try {
            withContext(Dispatchers.IO) { app.ledger.observationSummary(data).pending }
        } catch (_: android.database.sqlite.SQLiteException) {
            pendingReadFailed = true
            null
        }
        backupCountLabel = withContext(Dispatchers.IO) {
            try {
                "${app.backupHistory.list().size} 份副本"
            } catch (_: android.database.sqlite.SQLiteException) {
                "副本读取失败"
            } catch (_: IllegalStateException) {
                "副本目录不可用"
            }
        }
    }

    val activeEntriesCount = remember(data.entries) { data.entries.count { it.deletedAt == null } }
    val trashEntriesCount = remember(data.entries) { data.entries.count { it.deletedAt != null } }

    Page(dockClearance = PaperSpace.nav + PaperSpace.dockBottom) {
        FusionPageHeader("我的") {
            Box(Modifier.clip(PaperShape.pill).background(f.glass).border(1.dp, f.glassBorder, PaperShape.pill).padding(horizontal = 10.dp, vertical = 5.dp)) {
                Text("有余灵匣 · 本地存储", color = p.ink2, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        val heroPress = remember { MutableInteractionSource() }
        Row(
            Modifier.fillMaxWidth().fusionStagger(0).fusionPressScale(heroPress, 0.985f)
                .clip(RoundedCornerShape(26.dp))
                .background(Brush.linearGradient(listOf(f.accentSoft, f.glassStrong)))
                .border(1.dp, f.glassBorder, RoundedCornerShape(26.dp))
                .clickable(heroPress, null, role = Role.Button, onClick = links.profile)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val image = rememberLocalImage(model, data.profile.avatarId)
            Box(Modifier.size(58.dp)) {
                PaperAvatar(data.profile.nickname.ifBlank { "有" }, size = 58.dp, image = image?.let { BitmapPainter(it) })
                Box(
                    Modifier.align(Alignment.BottomEnd).size(20.dp).clip(CircleShape)
                        .background(Color(0xFF0F172A)).border(1.5.dp, Color.White, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_fn_crop), null, Modifier.size(11.dp), tint = Color.White)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(data.profile.nickname.ifBlank { "有余" }, color = p.ink, style = PaperType.profileName)
                    Icon(painterResource(R.drawable.ic_fn_edit), null, Modifier.size(14.dp), tint = f.accent)
                }
                Text("纯本地资料 · 头像可 1:1 裁剪", color = p.ink3, fontSize = 11.5.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(activeEntriesCount.toString(), color = f.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("累计记账", color = p.ink3, fontSize = 10.5.sp)
            }
        }

        // 双核心大磁贴：满铺渐变等高卡片（无外层 Surface 白边夹层）
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max).fusionStagger(1), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val vaultPress = remember { MutableInteractionSource() }
            Column(
                Modifier.weight(1f).fillMaxHeight().heightIn(min = 118.dp)
                    .fusionPressScale(vaultPress)
                    .clip(PaperShape.large)
                    .background(Brush.linearGradient(listOf(Color(0xFF0F172A), Color(0xFF1E293B))))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), PaperShape.large)
                    .clickable(vaultPress, null, role = Role.Button) {
                        context.startActivity(Intent(context, local.youyu.xiaozhang.vault.VaultActivity::class.java))
                    }
                    .padding(15.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_fn_shield), null, Modifier.size(22.dp), tint = Color.White)
                    Box(Modifier.clip(PaperShape.pill).background(Color.White.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("离开即锁", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Column {
                    Text("密码管理器", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("独立加密 · 跨应用填充", color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp)
                }
            }

            val backupPress = remember { MutableInteractionSource() }
            Column(
                Modifier.weight(1f).fillMaxHeight().heightIn(min = 118.dp)
                    .fusionPressScale(backupPress)
                    .clip(PaperShape.large)
                    .background(Brush.linearGradient(listOf(f.accent, f.accent2)))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), PaperShape.large)
                    .clickable(backupPress, null, role = Role.Button, onClick = links.backup)
                    .padding(15.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_fn_backup), null, Modifier.size(22.dp), tint = Color.White)
                    Box(Modifier.clip(PaperShape.pill).background(Color.White.copy(alpha = 0.22f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                        Text(backupCountLabel, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Column {
                    Text(stringResource(R.string.backup_page_title), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("独立口令 · 安全还原点", color = Color.White.copy(alpha = 0.86f), fontSize = 11.sp)
                }
            }
        }

        FusionCard(Modifier.fusionStagger(2), strong = true, padding = PaddingValues(horizontal = 15.dp, vertical = 4.dp)) {
            RowButton(
                "自动记账与支付观察",
                icon = R.drawable.ic_fn_bolt,
                iconTint = Color(0xFFF59E0B),
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (pendingReadFailed) Text("数量读取失败", color = f.warn, fontSize = 11.sp)
                        if (pendingCount?.let { it > 0 } == true) {
                            Box(Modifier.clip(PaperShape.pill).background(f.expense).padding(horizontal = 7.dp, vertical = 2.dp)) {
                                Text("$pendingCount", color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        val statusColor = when (hero.tone) {
                            "ok" -> f.income
                            "part" -> f.accent
                            "warn" -> f.warn
                            else -> p.ink3
                        }
                        Text(hero.short, color = statusColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Icon(painterResource(R.drawable.ic_fn_chev_right), null, Modifier.size(16.dp), tint = p.ink4)
                    }
                },
                onClick = links.recognition,
            )
            RowButton("账本管理", icon = R.drawable.ic_fn_book, iconTint = Color(0xFF0EA5E9), value = "${data.books.size} 本", onClick = links.books)
            RowButton(
                "最近删除（30天回收站）",
                icon = R.drawable.ic_fn_trash,
                iconTint = Color(0xFFF43F5E),
                value = "$trashEntriesCount 条",
                onClick = links.trash,
            )
            RowButton(
                "设置",
                icon = R.drawable.ic_fn_sliders,
                iconTint = Color(0xFF8B5CF6),
                value = "外观、系统与导入导出",
                divider = false,
                onClick = links.settings,
            )
        }

        FusionCard(Modifier.fusionStagger(3), strong = false, padding = PaddingValues(14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_fn_palette), null, Modifier.size(15.dp), tint = f.accent)
                    Text("流光主题色", color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Text(activeAccent.title, color = f.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            }
            val reduced = reducedMotion()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FusionAccent.entries.forEach { opt ->
                    val selected = opt == activeAccent
                    val orbPress = remember(opt) { MutableInteractionSource() }
                    val orbScale = remember(opt) { Animatable(1f) }
                    val orbRing = remember(opt) { Animatable(0f) }
                    val orbKeys = paperKeyframes<Float> {
                        durationMillis = 380
                        0.84f at 0 using PaperMotion.Pop
                        1.14f at 220 using PaperMotion.Ease
                        1.0f at 380
                    }
                    val ringSpec = paperTween<Float>(380, easing = PaperMotion.Ease)
                    var wasSel by remember(opt) { mutableStateOf(selected) }
                    LaunchedEffect(selected) {
                        if (selected && !wasSel && !reduced) {
                            orbScale.snapTo(0.84f)
                            launch { orbScale.animateTo(1f, orbKeys) }
                            launch { orbRing.snapTo(0.01f); orbRing.animateTo(1f, ringSpec); orbRing.snapTo(0f) }
                        }
                        wasSel = selected
                    }
                    Column(
                        Modifier.weight(1f).fusionPressScale(orbPress, 0.94f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (selected) f.accentSoft else f.glassSubtle)
                            .border(1.5.dp, if (selected) f.accent else Color.Transparent, RoundedCornerShape(16.dp))
                            .clickable(orbPress, null, role = Role.Button) { uiPrefs?.selectAccent(opt) }
                            .padding(vertical = 9.dp, horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                            val rv = orbRing.value
                            if (rv > 0f && rv < 1f) {
                                Box(
                                    Modifier.size(24.dp).graphicsLayer {
                                        val s = 1f + rv * 0.65f
                                        scaleX = s; scaleY = s
                                        alpha = (1f - rv) * 0.75f
                                    }.border(2.dp, opt.lightAccent, CircleShape)
                                )
                            }
                            Box(
                                Modifier.size(24.dp).graphicsLayer { scaleX = orbScale.value; scaleY = orbScale.value }
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(opt.lightAccent, opt.lightAccent2)))
                            )
                        }
                        Text(opt.title, color = if (selected) p.ink else p.ink2, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }

    }
}

@Composable private fun rememberLocalImage(model: LedgerModel, id: String?): ImageBitmap? {
    val image by produceState<ImageBitmap?>(null, id, model.data) {
        value = if (id == null) null else withContext(Dispatchers.IO) {
            model.store.dao.media(id)?.jpeg?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
        }
    }
    return image
}
