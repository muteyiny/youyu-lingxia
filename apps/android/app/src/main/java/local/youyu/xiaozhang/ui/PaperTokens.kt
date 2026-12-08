package local.youyu.xiaozhang.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class PaperColors(
    val dark: Boolean,
    val paper: Color, val paper2: Color, val paper3: Color,
    val line: Color, val lineStrong: Color,
    val ink: Color, val ink2: Color, val ink3: Color, val ink4: Color,
    val cocoa: Color, val cocoaDeep: Color, val cocoaWash: Color,
    val sage: Color, val sageDeep: Color, val sageWash: Color,
    val coral: Color, val coralWash: Color,
    val amber: Color,
    val netWash: Color = cocoaWash,
)

@Immutable
data class FusionPalette(
    val dark: Boolean,
    val accent: Color,
    val accent2: Color,
    val accentSoft: Color,
    val glass: Color,
    val glassStrong: Color,
    val glassSubtle: Color,
    val glassBorder: Color,
    val glassHighlight: Color,
    val dockBg: Color,
    val dockBorder: Color,
    val aura1: Color,
    val aura2: Color,
    val aura3: Color,
    val expense: Color,
    val income: Color,
    val warn: Color,
    val warnSoft: Color,
)

fun fusionPalette(dark: Boolean, accent: FusionAccent, creditMode: Boolean = false): FusionPalette {
    val a1 = if (dark) accent.darkAccent else accent.lightAccent
    val a2 = if (dark) accent.darkAccent2 else accent.lightAccent2
    val aura1 = if (creditMode) Color(0x52F59E0B) else accent.aura1
    val aura2 = if (creditMode) Color(0x3DE11D48) else accent.aura2
    val aura3 = if (creditMode) Color(0x38A855F7) else accent.aura3
    return if (dark) FusionPalette(
        dark = true,
        accent = a1, accent2 = a2, accentSoft = a1.copy(alpha = 0.18f),
        glass = Color(0xC2141D30), glassStrong = Color(0xE61A253C), glassSubtle = Color(0x14FFFFFF),
        glassBorder = Color(0x26FFFFFF), glassHighlight = Color(0x24FFFFFF), dockBg = Color(0xEE0F1626), dockBorder = Color(0x2BFFFFFF),
        aura1 = aura1, aura2 = aura2, aura3 = aura3,
        expense = Color(0xFFFB7185), income = Color(0xFF34D399),
        warn = Color(0xFFFBBF24), warnSoft = Color(0x2EFBBF24),
    ) else FusionPalette(
        dark = false,
        accent = a1, accent2 = a2, accentSoft = a1.copy(alpha = 0.12f),
        glass = Color(0xC4FFFFFF), glassStrong = Color(0xE8FFFFFF), glassSubtle = Color(0x6EFFFFFF),
        glassBorder = Color(0x140F172A), glassHighlight = Color(0xC4FFFFFF), dockBg = Color(0xF2FFFFFF), dockBorder = Color(0x1A0F172A),
        aura1 = aura1, aura2 = aura2, aura3 = aura3,
        expense = Color(0xFFE11D48), income = Color(0xFF059669),
        warn = Color(0xFFD97706), warnSoft = Color(0x24D97706),
    )
}

val LightPaper = PaperColors(
    dark = false,
    paper = Color(0xFFECF2F9), paper2 = Color(0xF2FFFFFF), paper3 = Color(0xFFE2EBF6),
    line = Color(0x140F172A), lineStrong = Color(0x260F172A),
    ink = Color(0xFF0B1324), ink2 = Color(0xFF3A4963), ink3 = Color(0xFF64748B), ink4 = Color(0xFF94A3B8),
    cocoa = Color(0xFF2563EB), cocoaDeep = Color(0xFF1D4ED8), cocoaWash = Color(0x1F2563EB),
    sage = Color(0xFF059669), sageDeep = Color(0xFF047857), sageWash = Color(0x22059669),
    coral = Color(0xFFE11D48), coralWash = Color(0x1FE11D48),
    amber = Color(0xFFD97706),
)

val WhitePaper = LightPaper.copy(
    paper = Color.White, paper2 = Color.White, paper3 = Color(0xFFF4F7FB),
    netWash = Color.White,
    line = Color(0xFFDDDDDD), lineStrong = Color(0xFFBDBDBD),
    ink = Color(0xFF0B1324), ink2 = Color(0xFF3A4963), ink3 = Color(0xFF64748B), ink4 = Color(0xFF94A3B8),
)

val DarkPaper = PaperColors(
    dark = true,
    paper = Color(0xFF070B14), paper2 = Color(0xFF141D30), paper3 = Color(0xFF1A253C),
    line = Color(0x1AFFFFFF), lineStrong = Color(0x2EFFFFFF),
    ink = Color(0xFFF1F5F9), ink2 = Color(0xFFCBD5E1), ink3 = Color(0xFF94A3B8), ink4 = Color(0xFF64748B),
    cocoa = Color(0xFF38BDF8), cocoaDeep = Color(0xFF7DD3FC), cocoaWash = Color(0x2E38BDF8),
    sage = Color(0xFF34D399), sageDeep = Color(0xFF6EE7B7), sageWash = Color(0x2434D399),
    coral = Color(0xFFFB7185), coralWash = Color(0x26FB7185),
    amber = Color(0xFFFBBF24),
)

fun paperPaletteFor(dark: Boolean, white: Boolean, accent: FusionAccent): PaperColors {
    val base = if (dark) DarkPaper else if (white) WhitePaper else LightPaper
    val a1 = if (dark) accent.darkAccent else accent.lightAccent
    val a2 = if (dark) accent.darkAccent2 else accent.lightAccent2
    return base.copy(cocoa = a1, cocoaDeep = a2, cocoaWash = a1.copy(alpha = if (dark) 0.18f else 0.12f))
}

val LocalPaperColors = staticCompositionLocalOf { LightPaper }
val LocalFusionPalette = staticCompositionLocalOf { fusionPalette(false, FusionAccent.Ice) }

val paperColors: PaperColors @Composable get() = LocalPaperColors.current
val fusionColors: FusionPalette @Composable get() = LocalFusionPalette.current

object PaperShape {
    val small = RoundedCornerShape(10.dp)
    val field = RoundedCornerShape(14.dp)
    val medium = RoundedCornerShape(18.dp)
    val card = RoundedCornerShape(22.dp)
    val large = RoundedCornerShape(24.dp)
    val sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val pill = RoundedCornerShape(percent = 50)
}

object PaperSpace {
    val pad = 16.dp
    val padNarrow = 12.dp
    val tap = 44.dp
    val dockBottom = 10.dp
    val nav = 62.dp
}
