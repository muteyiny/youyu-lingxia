package local.youyu.xiaozhang.ui

import android.content.pm.ApplicationInfo
import androidx.compose.runtime.saveable.rememberSaveable
import local.youyu.xiaozhang.platform.PROJECT_HOME
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import local.youyu.xiaozhang.platform.InstalledVersion
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.LedgerView
import local.youyu.xiaozhang.store.LightStyle
import local.youyu.xiaozhang.store.PortableSettings

@Composable internal fun SettingsPage(
    model: LedgerModel,
    data: LedgerView,
    appearance: Appearance,
    setAppearance: (Appearance) -> Unit,
    openImport: () -> Unit,
    openExport: () -> Unit,
    openAbout: () -> Unit,
    openProbe: () -> Unit,
) {
    val p = paperColors
    val f = fusionColors
    val context = LocalContext.current
    val uiPrefs = LocalUiPreferences.current
    val reduced = LocalReduceMotion.current
    val isDebug = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    val installed = remember(context) { InstalledVersion.read(context) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSectionLabel("数据文件")
        FusionCard(Modifier.fusionStagger(0), strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            RowButton("导入账单文件", icon = R.drawable.ic_fn_file, iconTint = Color(0xFF0EA5E9), onClick = openImport)
            RowButton("导出 CSV", icon = R.drawable.ic_fn_backup, iconTint = Color(0xFF10B981), onClick = openExport, divider = false)
        }

        SettingsSectionLabel("计划与日历")
        FusionCard(Modifier.fusionStagger(1), strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
            val planMode = uiPrefs?.planViewMode ?: PlanViewMode.Calendar
            val upIsPrev = uiPrefs?.calendarUpIsPrev ?: true
            InlineSegRow(
                title = "计划日期视图",
                options = listOf("日历", "简约"),
                selected = planMode.ordinal,
                onSelect = { uiPrefs?.selectPlanViewMode(PlanViewMode.entries[it]) },
            )
            HorizontalDivider(color = p.line)
            InlineSegRow(
                title = "日历翻月手势方向",
                options = listOf("上翻上月", "自然"),
                selected = if (upIsPrev) 0 else 1,
                onSelect = { uiPrefs?.selectCalendarUpIsPrev(it == 0) },
            )
        }

        SettingsSectionLabel("外观与卡牌")
        FusionCard(Modifier.fusionStagger(2), strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
            val cardMaterial = uiPrefs?.cardMaterial ?: CardMaterial.Glass
            val defaultColor = uiPrefs?.defaultCardColor ?: CardColorPreset.Auto
            val generalColors = remember { CardColorPreset.entries.filter { it.general } }

            InlineSegRow(
                title = "深浅色模式",
                options = Appearance.entries.map { it.title },
                selected = appearance.ordinal,
                segWeight = 1.15f,
                onSelect = { setAppearance(Appearance.entries[it]) },
            )
            HorizontalDivider(color = p.line)
            InlineSegRow(
                title = "浅色风格",
                options = listOf("流光", "纯白"),
                selected = data.preferences.lightStyle.ordinal,
                onSelect = { idx ->
                    model.run({
                        model.store.atomic {
                            PortableSettings.read(model.store).copy(lightStyle = LightStyle.entries[idx]).save(model.store)
                        }
                    })
                },
            )
            HorizontalDivider(color = p.line)
            InlineSegRow(
                title = "卡牌材质",
                options = CardMaterial.entries.map { it.title },
                selected = cardMaterial.ordinal,
                onSelect = { uiPrefs?.selectCardMaterial(CardMaterial.entries[it]) },
            )
            HorizontalDivider(color = p.line)
            Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("默认卡牌颜色", color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(defaultColor.title, color = f.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    generalColors.forEach { opt ->
                        val active = defaultColor == opt
                        val press = remember(opt) { MutableInteractionSource() }
                        Column(
                            Modifier.fusionPressScale(press, 0.92f)
                                .clip(RoundedCornerShape(13.dp))
                                .background(if (active) f.accentSoft else Color.Transparent)
                                .border(1.dp, if (active) f.accent else Color.Transparent, RoundedCornerShape(13.dp))
                                .clickable(press, null, role = Role.Button) { uiPrefs?.selectDefaultCardColor(opt) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                Modifier.size(26.dp).clip(CircleShape)
                                    .background(Brush.linearGradient(opt.solidColors))
                                    .border(if (active) 2.dp else 1.dp, if (active) Color.White else f.glassBorder, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (active) Icon(painterResource(R.drawable.ic_fn_check), null, Modifier.size(13.dp), tint = Color.White)
                            }
                            Text(opt.title, color = if (active) f.accent else p.ink3, fontSize = 10.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                        }
                    }
                }
            }
        }

        SettingsSectionLabel("入账提醒")
        FusionCard(strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            SwitchRow("入账提醒", uiPrefs?.ecoBookingBanner ?: true, { uiPrefs?.updateEcoBookingBanner(it) })
            SwitchRow("退款到账提醒", uiPrefs?.ecoRefundRemind ?: true, { uiPrefs?.updateEcoRefundRemind(it) }, divider = false)
        }

        SettingsSectionLabel("系统")
        FusionCard(Modifier.fusionStagger(3), strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            SwitchRow(
                title = "减弱动画",
                checked = reduced,
                onCheckedChange = { enabled ->
                    model.run({
                        model.store.atomic {
                            PortableSettings.read(model.store).copy(reduceMotion = enabled).save(model.store)
                        }
                    })
                },
                enabled = !model.busy,
            )

            ManualUpdateRow(installed)

            RowButton(
                "关于与开源许可",
                icon = R.drawable.ic_fn_shield,
                iconTint = Color(0xFF8B5CF6),
                onClick = openAbout,
                divider = isDebug,
            )

            if (isDebug) {
                RowButton(
                    "系统能力验证",
                    icon = R.drawable.ic_fn_wrench,
                    iconTint = Color(0xFFF59E0B),
                    onClick = openProbe,
                    divider = false,
                )
            }
        }
        GithubRepositoryCard()
    }
}

@Composable private fun GithubRepositoryCard() {
    val p = paperColors
    var showGithubDialog by rememberSaveable { mutableStateOf(false) }
    val ghPress = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().fusionPressScale(ghPress)
            .clip(PaperShape.large)
            .background(Brush.linearGradient(listOf(Color(0xFF0D1117), Color(0xFF1F2937))))
            .border(1.dp, Color.White.copy(alpha = 0.14f), PaperShape.large)
            .clickable(ghPress, null, role = Role.Button) { showGithubDialog = true }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(Color.White.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_fn_github), null, Modifier.size(20.dp), tint = Color(0xFFF0F6FC))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("GitHub 开源仓库", color = Color(0xFFF0F6FC), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Box(Modifier.clip(PaperShape.pill).background(Color(0x3838BDF8)).padding(horizontal = 7.dp, vertical = 1.dp)) {
                    Text("Apache-2.0", color = Color(0xFF7DD3FC), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text("有余灵匣 · 本地存储 · 零云端追踪", color = Color(0xFF94A3B8), fontSize = 11.5.sp)
        }
        Icon(painterResource(R.drawable.ic_fn_chev_right), null, Modifier.size(18.dp), tint = Color(0xFF94A3B8))
    }

    if (showGithubDialog) {
        val ctx = LocalContext.current
        FusionDialog(
            onDismissRequest = { showGithubDialog = false },
            title = "有余灵匣 · GitHub 开源主页",
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaperButton("打开主页", {
                        showGithubDialog = false
                        openProjectLink(ctx, PROJECT_HOME)
                    }, tone = ButtonTone.Primary, small = true)
                    PaperButton("关闭", { showGithubDialog = false }, small = true)
                }
            },
        ) {
            Text(
                "有余灵匣采用 Apache License 2.0。项目仓库收录源码、发行记录和第三方许可说明。\n\n项目仓库：$PROJECT_HOME",
                color = p.ink2, fontSize = 13.sp, lineHeight = 20.sp,
            )
        }
    }
}

@Composable private fun InlineSegRow(
    title: String,
    options: List<String>,
    selected: Int,
    segWeight: Float = 0.92f,
    onSelect: (Int) -> Unit,
) {
    val p = paperColors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, Modifier.weight(1f), color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Box(Modifier.weight(segWeight)) {
            SegSwitch(options, selected, onSelect, prominent = true)
        }
    }
}

@Composable private fun SettingsSectionLabel(title: String) {
    Text(title, color = paperColors.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
}
