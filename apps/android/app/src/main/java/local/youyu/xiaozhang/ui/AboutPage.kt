package local.youyu.xiaozhang.ui

import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import local.youyu.xiaozhang.platform.InstalledVersion
import local.youyu.xiaozhang.platform.PROJECT_HOME
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun AboutPage() {
    val context = LocalContext.current
    val version = remember(context) { InstalledVersion.read(context).name }
    var details by rememberSaveable { mutableStateOf<String?>(null) }

    FusionCard(Modifier.fusionStagger(0), strong = true) {
        DetailRow("应用名称", "有余灵匣")
        DetailRow("应用版本", version)
        DetailRow("开源协议", "Apache License 2.0")
        Box(Modifier.clickable(role = Role.Button, onClickLabel = "访问项目仓库") { openProjectLink(context, PROJECT_HOME) }) {
            DetailRow("项目仓库", "muteyiny/youyu-lingxia ↗")
        }
        Box(Modifier.clickable(role = Role.Button, onClickLabel = "访问作者主页") { openProjectLink(context, "https://github.com/muteyiny") }) {
            DetailRow("作者主页", "GitHub · muteyiny ↗")
        }
    }

    FusionCard(Modifier.fusionStagger(1)) {
        Text("关于有余灵匣与数据隐私", color = paperColors.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Note("有余灵匣帮助你记账、安排每日计划，并在独立的加密密码库中保存登录信息。这些功能都可离线使用。")
        Note("账本、计划和密码库保存在设备上。只有你点击「检查更新」或「重试」时，应用才会向 GitHub 查询公开发行信息。查询不包含账单、密码或设备标识；打开项目链接时会交给系统浏览器。")
    }

    FusionCard(Modifier.fusionStagger(2)) {
        Text("开源许可与致谢", color = paperColors.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Note("项目源码采用 Apache License 2.0。你可以使用、修改、商用和分发代码。再分发时应附上协议，保留适用的版权、署名及 NOTICE 声明，并在修改过的文件中标明改动。")
        AssetDisclosure("项目许可证全文", "LICENSE-project.txt", details) { details = it }
        Note("界面使用 AndroidX Compose 与 Material 3，账本通过 Room 与 SQLite 存储。Kotlin 标准库和协程提供运行支持，字体由 Android 系统提供。")
        Note("自动记账功能由本项目独立设计与开发。桌面和界面图标由本项目绘制。历史版本使用过 IconPark 1.4.2，许可全文保存在下方。")
        AssetDisclosure("运行时组件与版本", "runtime-components.txt", details) { details = it }
        Note("农历与节气日期表使用 6tail 的 lunar-javascript 1.7.7 离线生成。")
        AssetDisclosure("历法数据工具许可证", "LICENSE-lunar-javascript.txt", details) { details = it }
        AssetDisclosure("IconPark 图标许可证", "LICENSE-IconPark.txt", details) { details = it }
    }
}

@Composable private fun AssetDisclosure(title: String, file: String, active: String?, setActive: (String?) -> Unit) {
    val context = LocalContext.current
    val expanded = active == file
    PaperButton(if (expanded) "收起$title" else title, { setActive(if (expanded) null else file) }, Modifier.fillMaxWidth(), small = true)
    if (expanded) {
        val body = remember(context, file) { context.assets.open(file).bufferedReader(Charsets.UTF_8).use { it.readText() } }
        SelectionContainer { Text(body, color = paperColors.ink2, fontSize = 11.5.sp, lineHeight = 17.sp) }
    }
}
