package local.youyu.xiaozhang.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.platform.*

internal fun openProjectLink(context: Context, address: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "没有可打开此链接的浏览器。", Toast.LENGTH_SHORT).show()
    }
}

@Composable internal fun ManualUpdateRow(
    installed: InstalledVersion,
    query: suspend (InstalledVersion) -> ReleaseResult = { withContext(Dispatchers.IO) { checkLatestRelease(it) } },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var active by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<ReleaseResult?>(null) }
    fun check() {
        if (active?.isActive == true) return
        result = null
        active = scope.launch { result = query(installed) }
    }
    fun close() {
        active?.cancel()
        active = null
        result = null
    }
    RowButton("检查更新", icon = R.drawable.ic_fn_refresh, iconTint = Color(0xFF2563EB),
        value = installed.name, onClick = ::check)
    if (active != null) {
        val release = result
        FusionDialog(onDismissRequest = ::close, title = release?.title ?: "正在检查更新",
            confirmButton = {
                if (release == null) PaperButton("取消", ::close, small = true)
                else PaperButton("查看发行页", { openProjectLink(context, release.page) }, small = true)
            },
            dismissButton = if (release == null) null else ({ PaperButton("关闭", ::close, small = true) }),
        ) {
            Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("当前版本 ${installed.name}", color = paperColors.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Note(release?.detail ?: "正在向 GitHub 查询有余灵匣的最新正式版。")
                if (release != null && release.notes.isNotEmpty()) {
                    Text("更新说明", color = paperColors.ink, fontWeight = FontWeight.SemiBold)
                    Note(release.notes)
                }
                if (release?.retry == true) PaperButton("重试", ::check, small = true)
            }
        }
    }
}
