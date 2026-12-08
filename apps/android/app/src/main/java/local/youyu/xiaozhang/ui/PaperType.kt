package local.youyu.xiaozhang.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * 采用系统默认无衬线字体（在华为/荣耀设备上原生呈现 HarmonyOS Sans，更贴合流光模组现代视觉，
 * 同时避免生僻字回退与额外包体负担）；金额与统计数字统一开启等宽数字特性 tnum。
 */
val PaperSans: FontFamily = FontFamily.Default
val PaperSerif: FontFamily = FontFamily.Default

object PaperType {
    private val baseSans = TextStyle(fontFamily = PaperSans)
    private val tnumSans = TextStyle(fontFamily = PaperSans, fontFeatureSettings = "tnum")

    val display = tnumSans.copy(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold)
    val pageTitle = baseSans.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em)
    val budgetNum = tnumSans.copy(fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)
    val quotaNum = tnumSans.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
    val netNum = tnumSans.copy(fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
    val amountInput = tnumSans.copy(fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold)
    val sheetTitle = baseSans.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
    val sheetTitleLarge = baseSans.copy(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold)
    val dayHead = baseSans.copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
    val statNum = tnumSans.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
    val profileName = baseSans.copy(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold)

    val body = baseSans.copy(fontSize = 14.5.sp, lineHeight = 22.sp)
    val row = baseSans.copy(fontSize = 14.sp, lineHeight = 20.sp)
    val amount = tnumSans.copy(fontSize = 15.sp, lineHeight = 21.sp)
    val note = baseSans.copy(fontSize = 13.sp, lineHeight = 19.sp)
    val caption = baseSans.copy(fontSize = 12.sp, lineHeight = 17.sp)
    val eyebrow = baseSans.copy(fontSize = 11.5.sp, lineHeight = 16.sp, letterSpacing = 0.08.em)
    val tab = baseSans.copy(fontSize = 11.sp, lineHeight = 15.sp)
}

private val defaultTypography = Typography()

val PaperTypography = Typography(
    displayLarge = defaultTypography.displayLarge.copy(fontFamily = PaperSans),
    displayMedium = defaultTypography.displayMedium.copy(fontFamily = PaperSans),
    displaySmall = defaultTypography.displaySmall.copy(fontFamily = PaperSans),
    headlineLarge = defaultTypography.headlineLarge.copy(fontFamily = PaperSans),
    headlineMedium = defaultTypography.headlineMedium.copy(fontFamily = PaperSans),
    headlineSmall = defaultTypography.headlineSmall.copy(fontFamily = PaperSans),
    titleLarge = defaultTypography.titleLarge.copy(fontFamily = PaperSans),
    titleMedium = defaultTypography.titleMedium.copy(fontFamily = PaperSans),
    titleSmall = defaultTypography.titleSmall.copy(fontFamily = PaperSans),
    bodyLarge = defaultTypography.bodyLarge.copy(fontFamily = PaperSans),
    bodyMedium = defaultTypography.bodyMedium.copy(fontFamily = PaperSans),
    bodySmall = defaultTypography.bodySmall.copy(fontFamily = PaperSans),
    labelLarge = defaultTypography.labelLarge.copy(fontFamily = PaperSans),
    labelMedium = defaultTypography.labelMedium.copy(fontFamily = PaperSans),
    labelSmall = defaultTypography.labelSmall.copy(fontFamily = PaperSans),
)
