package local.youyu.xiaozhang.ui

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import local.youyu.xiaozhang.R
import org.json.JSONObject

/** 五套实时可切换流光主题色（与 fusion-next 预览定稿对齐）。 */
enum class FusionAccent(
    val title: String,
    val lightAccent: Color,
    val lightAccent2: Color,
    val darkAccent: Color,
    val darkAccent2: Color,
    val aura1: Color,
    val aura2: Color,
    val aura3: Color,
) {
    Ice(
        "冰川蓝",
        Color(0xFF2563EB), Color(0xFF06B6D4),
        Color(0xFF38BDF8), Color(0xFF818CF8),
        Color(0x5C38BDF8), Color(0x476366F1), Color(0x3810B981),
    ),
    Jade(
        "极光翠",
        Color(0xFF0D9488), Color(0xFF10B981),
        Color(0xFF2DD4BF), Color(0xFF34D399),
        Color(0x5714B8A6), Color(0x4210B981), Color(0x3338BDF8),
    ),
    Violet(
        "星云紫",
        Color(0xFF7C3AED), Color(0xFFA855F7),
        Color(0xFFA78BFA), Color(0xFFE879F9),
        Color(0x57A78BFA), Color(0x47C084FC), Color(0x3338BDF8),
    ),
    Amber(
        "琥珀金",
        Color(0xFFD97706), Color(0xFFF59E0B),
        Color(0xFFFBBF24), Color(0xFFFB923C),
        Color(0x57FBBF24), Color(0x38F97316), Color(0x2938BDF8),
    ),
    Coral(
        "珊瑚樱",
        Color(0xFFE11D48), Color(0xFFFB7185),
        Color(0xFFFB7185), Color(0xFFF472B6),
        Color(0x52FB7185), Color(0x3DF472B6), Color(0x33818CF8),
    ),
}

enum class PlanViewMode(val title: String) {
    Calendar("日历模式"),
    Simple("简约模式"),
}

/** 日历外部纪念日矢量图标选项（1:1 同步自 preview/core/icons.js 细线性图标）。 */
enum class DayMarkIcon(val title: String, val iconRes: Int, val color: Color) {
    Cake("生日蛋糕", R.drawable.ic_fn_cake, Color(0xFFE11D48)),
    Gift("纪念礼盒", R.drawable.ic_fn_gift, Color(0xFF8B5CF6)),
    Card("还款提醒", R.drawable.ic_fn_card, Color(0xFFD97706)),
    Coin("发薪日", R.drawable.ic_fn_coin, Color(0xFF059669)),
    Plane("出行航班", R.drawable.ic_fn_plane, Color(0xFF2563EB)),
    Health("特别纪念", R.drawable.ic_fn_health, Color(0xFFEC4899)),
    Star("重要星标", R.drawable.ic_fn_star, Color(0xFF06B6D4)),
}

data class DayMark(val title: String, val icon: DayMarkIcon)

enum class CardMaterial(val title: String) {
    Glass("玻璃质感"),
    Solid("纯色质感"),
}

enum class CardColorPreset(
    val title: String,
    val glassColors: List<Color>,
    val solidColors: List<Color>,
    val swatch: Color,
    val general: Boolean = true,
) {
    Auto(
        "自动",
        listOf(Color(0xFF0F172A), Color(0xFF1E3A8A), Color(0xFF0284C7)),
        listOf(Color(0xFF1E3A8A), Color(0xFF1D4ED8)),
        Color(0xFF2563EB),
    ),
    Glacier(
        "冰川蓝",
        listOf(Color(0xFF0F172A), Color(0xFF1E3A8A), Color(0xFF0284C7)),
        listOf(Color(0xFF1E3A8A), Color(0xFF2563EB)),
        Color(0xFF2563EB),
    ),
    Cobalt(
        "深海靛",
        listOf(Color(0xFF1E1B4B), Color(0xFF3730A3), Color(0xFF3B82F6)),
        listOf(Color(0xFF312E81), Color(0xFF4338CA)),
        Color(0xFF4F46E5),
    ),
    Emerald(
        "翡翠绿",
        listOf(Color(0xFF064E3B), Color(0xFF047857), Color(0xFF10B981)),
        listOf(Color(0xFF065F46), Color(0xFF059669)),
        Color(0xFF10B981),
    ),
    Sky(
        "晴空青",
        listOf(Color(0xFF0C4A6E), Color(0xFF0284C7), Color(0xFF38BDF8)),
        listOf(Color(0xFF0369A1), Color(0xFF0EA5E9)),
        Color(0xFF06B6D4),
    ),
    Violet(
        "星云紫",
        listOf(Color(0xFF3B0764), Color(0xFF6D28D9), Color(0xFFA855F7)),
        listOf(Color(0xFF5B21B6), Color(0xFF7C3AED)),
        Color(0xFF8B5CF6),
    ),
    Amber(
        "琥珀金",
        listOf(Color(0xFF451A03), Color(0xFFB45309), Color(0xFFF59E0B)),
        listOf(Color(0xFFB45309), Color(0xFFD97706)),
        Color(0xFFF59E0B),
    ),
    Crimson(
        "绯红玫",
        listOf(Color(0xFF4C0519), Color(0xFFBE123C), Color(0xFFFB7185)),
        listOf(Color(0xFF9F1239), Color(0xFFE11D48)),
        Color(0xFFE11D48),
    ),
    Obsidian(
        "曜石黑",
        listOf(Color(0xFF090D16), Color(0xFF1E293B), Color(0xFF475569)),
        listOf(Color(0xFF0F172A), Color(0xFF1E293B)),
        Color(0xFF334155),
    ),
    Wechat(
        "微信绿",
        listOf(Color(0xFF044E36), Color(0xFF07C160), Color(0xFF34D399)),
        listOf(Color(0xFF059669), Color(0xFF07C160)),
        Color(0xFF07C160),
        general = false,
    ),
    Alipay(
        "支付宝蓝",
        listOf(Color(0xFF0A3973), Color(0xFF1677FF), Color(0xFF38BDF8)),
        listOf(Color(0xFF125BD3), Color(0xFF1677FF)),
        Color(0xFF1677FF),
        general = false,
    ),
    JdBaitiao(
        "京东赤红",
        listOf(Color(0xFF7F1D1D), Color(0xFFE1251B), Color(0xFFF97316)),
        listOf(Color(0xFFB91C1C), Color(0xFFE1251B)),
        Color(0xFFE1251B),
        general = false,
    ),
    DouyinPay(
        "抖音暗彩",
        listOf(Color(0xFF0F172A), Color(0xFF1E1B4B), Color(0xFFFE2C55)),
        listOf(Color(0xFF161823), Color(0xFF2B1B3D)),
        Color(0xFFFE2C55),
        general = false,
    ),
}

enum class AccountBrandPreset(
    val label: String,
    val defaultKind: String,
    val defaultInstitution: String,
    val isCredit: Boolean,
    val iconRes: Int,
    val colorPreset: CardColorPreset,
) {
    Wechat("微信", "零钱", "微信支付", false, R.drawable.ic_fn_wechat, CardColorPreset.Wechat),
    Alipay("支付宝", "零钱", "支付宝", false, R.drawable.ic_fn_alipay, CardColorPreset.Alipay),
    JdBaitiao("京东白条", "白条", "京东金融", true, R.drawable.ic_fn_jd, CardColorPreset.JdBaitiao),
    DouyinPay("抖音月付", "月付", "抖音支付", true, R.drawable.ic_fn_douyin, CardColorPreset.DouyinPay),
}

internal fun detectAccountBrand(name: String, institution: String?, kind: String?): AccountBrandPreset? {
    val combined = listOfNotNull(name, institution, kind).joinToString(" ").lowercase()
    return when {
        "微信" in combined || "wechat" in combined -> AccountBrandPreset.Wechat
        "支付宝" in combined || "alipay" in combined || "余额宝" in combined -> AccountBrandPreset.Alipay
        "白条" in combined || "京东" in combined -> AccountBrandPreset.JdBaitiao
        "抖音" in combined || "月付" in combined -> AccountBrandPreset.DouyinPay
        else -> null
    }
}

/**
 * 读取主应用和密码库共用的主题色。
 */
internal fun readFusionAccent(context: Context): FusionAccent {
    val selected = context.getSharedPreferences("youyu-ui-prefs", Context.MODE_PRIVATE).getString("accent", FusionAccent.Ice.name)
    return FusionAccent.entries.firstOrNull { it.name == selected } ?: FusionAccent.Ice
}

class UiPreferencesState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("youyu-ui-prefs", Context.MODE_PRIVATE)

    var accent by mutableStateOf(
        readFusionAccent(context)
    )
        private set

    var planViewMode by mutableStateOf(
        PlanViewMode.entries.firstOrNull { it.name == prefs.getString("planViewMode", PlanViewMode.Calendar.name) } ?: PlanViewMode.Calendar
    )
        private set

    var calendarUpIsPrev by mutableStateOf(prefs.getBoolean("calendarUpIsPrev", true))
        private set

    var cardMaterial by mutableStateOf(
        CardMaterial.entries.firstOrNull { it.name == prefs.getString("cardMaterial", CardMaterial.Glass.name) } ?: CardMaterial.Glass
    )
        private set

    var defaultCardColor by mutableStateOf(
        CardColorPreset.entries.firstOrNull { it.name == prefs.getString("defaultCardColor", CardColorPreset.Auto.name) } ?: CardColorPreset.Auto
    )
        private set

    var accountCardColors by mutableStateOf(loadAccountColors())
        private set

    var accountCardMaterials by mutableStateOf(loadAccountMaterials())
        private set

    var ecoAutoRecordNotice by mutableStateOf(prefs.getBoolean("ecoAutoRecordNotice", true))
        private set
    var ecoBookingBanner by mutableStateOf(prefs.getBoolean("ecoBookingBanner", true))
        private set
    var ecoRefundRemind by mutableStateOf(prefs.getBoolean("ecoRefundRemind", true))
        private set
    var ecoOverlayEnabled by mutableStateOf(prefs.getBoolean("ecoOverlayEnabled", false))
        private set

    fun updateEcoAutoRecordNotice(v: Boolean) { ecoAutoRecordNotice = v; prefs.edit().putBoolean("ecoAutoRecordNotice", v).apply() }
    fun updateEcoBookingBanner(v: Boolean) { ecoBookingBanner = v; prefs.edit().putBoolean("ecoBookingBanner", v).apply() }
    fun updateEcoRefundRemind(v: Boolean) { ecoRefundRemind = v; prefs.edit().putBoolean("ecoRefundRemind", v).apply() }
    fun updateEcoOverlayEnabled(v: Boolean) { ecoOverlayEnabled = v; prefs.edit().putBoolean("ecoOverlayEnabled", v).apply() }

    fun selectAccent(next: FusionAccent) {
        accent = next
        prefs.edit().putString("accent", next.name).apply()
    }

    fun selectCardMaterial(next: CardMaterial) {
        cardMaterial = next
        prefs.edit().putString("cardMaterial", next.name).apply()
    }

    fun selectDefaultCardColor(next: CardColorPreset) {
        defaultCardColor = next
        prefs.edit().putString("defaultCardColor", next.name).apply()
    }

    fun saveAccountCardColor(accountId: String, color: CardColorPreset?) {
        val next = LinkedHashMap(accountCardColors)
        if (color == null || color == CardColorPreset.Auto) next.remove(accountId)
        else next[accountId] = color
        accountCardColors = next
        val doc = JSONObject()
        next.forEach { (id, preset) -> doc.put(id, preset.name) }
        prefs.edit().putString("accountCardColors", doc.toString()).apply()
    }

    private fun loadAccountColors(): Map<String, CardColorPreset> {
        val raw = prefs.getString("accountCardColors", null) ?: return emptyMap()
        return runCatching {
            val doc = JSONObject(raw)
            val out = LinkedHashMap<String, CardColorPreset>()
            val keys = doc.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val preset = CardColorPreset.entries.firstOrNull { it.name == doc.optString(id) } ?: continue
                out[id] = preset
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun saveAccountCardMaterial(accountId: String, material: CardMaterial?) {
        val next = LinkedHashMap(accountCardMaterials)
        if (material == null) next.remove(accountId)
        else next[accountId] = material
        accountCardMaterials = next
        val doc = JSONObject()
        next.forEach { (id, mat) -> doc.put(id, mat.name) }
        prefs.edit().putString("accountCardMaterials", doc.toString()).apply()
    }

    private fun loadAccountMaterials(): Map<String, CardMaterial> {
        val raw = prefs.getString("accountCardMaterials", null) ?: return emptyMap()
        return runCatching {
            val doc = JSONObject(raw)
            val out = LinkedHashMap<String, CardMaterial>()
            val keys = doc.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val mat = CardMaterial.entries.firstOrNull { it.name == doc.optString(id) } ?: continue
                out[id] = mat
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun selectPlanViewMode(next: PlanViewMode) {
        planViewMode = next
        prefs.edit().putString("planViewMode", next.name).apply()
    }

    fun selectCalendarUpIsPrev(upIsPrev: Boolean) {
        calendarUpIsPrev = upIsPrev
        prefs.edit().putBoolean("calendarUpIsPrev", upIsPrev).apply()
    }


}

val LocalUiPreferences = staticCompositionLocalOf<UiPreferencesState?> { null }
