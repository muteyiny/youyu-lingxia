package local.youyu.xiaozhang.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.saveable.rememberSaveable
import java.io.File
import java.io.IOException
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
import kotlinx.coroutines.isActive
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
    download: suspend (Context, ReleaseApk, (Int) -> Unit) -> File = ::downloadUpdate,
    query: suspend (InstalledVersion) -> ReleaseResult = { withContext(Dispatchers.IO) { checkLatestRelease(it) } },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var active by remember { mutableStateOf<Job?>(null) }
    var result by rememberSaveable { mutableStateOf<ReleaseResult?>(null) }
    var verified by rememberSaveable { mutableStateOf<File?>(null) }
    var percent by remember { mutableStateOf<Int?>(null) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var allowed by rememberSaveable { mutableStateOf(false) }
    var waiting by rememberSaveable { mutableStateOf(false) }

    fun check() {
        if (active?.isActive == true) return
        result = null
        message = null
        active = scope.launch { result = query(installed) }
    }
    fun close() {
        if (waiting) return
        active?.cancel()
        active = null
        percent = null
        verified?.delete()
        verified = null
        result = null
        message = null
    }
    fun startDownload(update: ReleaseApk) {
        if (active?.isActive == true || verified != null) return
        percent = 0
        message = null
        active = scope.launch {
            try {
                verified = download(context, update) { percent = it }
                allowed = context.packageManager.canRequestPackageInstalls()
            } catch (e: UpdateFailure) {
                if (isActive) message = e.reason
            } catch (_: IOException) {
                if (isActive) message = "下载中断，请检查网络和可用存储空间后重试。"
            } catch (_: SecurityException) {
                if (isActive) message = "系统限制了应用更新，请检查安装权限。"
            } finally {
                if (isActive) percent = null
            }
        }
    }
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        waiting = false
    }
    fun install() {
        val file = verified ?: return
        if (!file.isFile) {
            verified = null
            message = "安装包已被系统清理，请重新下载。"
            return
        }
        try {
            waiting = true
            installer.launch(updateInstallIntent(context, file))
        } catch (_: ActivityNotFoundException) {
            waiting = false
            message = "未找到安装程序，请检查安装程序是否已启用。"
        } catch (_: SecurityException) {
            waiting = false
            message = "系统阻止了安装，请检查安装权限。"
        }
    }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        waiting = false
        allowed = context.packageManager.canRequestPackageInstalls()
        if (allowed) install() else message = "尚未允许安装。可再次授权，或关闭并稍后更新。"
    }
    fun requestInstall() {
        if (waiting) return
        message = null
        allowed = context.packageManager.canRequestPackageInstalls()
        if (allowed) {
            install()
            return
        }
        try {
            waiting = true
            settings.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
        } catch (_: ActivityNotFoundException) {
            waiting = false
            message = "请在系统设置中搜索「安装未知应用」，为有余灵匣开启权限。"
        } catch (_: SecurityException) {
            waiting = false
            message = "请在设置中允许「有余灵匣」安装未知应用。"
        }
    }

    RowButton("检查更新", icon = R.drawable.ic_fn_refresh, iconTint = Color(0xFF2563EB),
        value = installed.name, onClick = ::check)
    val release = result
    if (active == null && release == null) return
    val update = release?.update
    val progress = percent
    val busy = release == null || progress != null
    val title = when {
        progress == 100 -> "正在校验安装包"
        progress != null -> "正在下载更新"
        verified != null -> "安装包已校验"
        else -> release?.title ?: "正在检查更新"
    }
    FusionDialog(onDismissRequest = ::close, title = title,
        confirmButton = {
            when {
                busy -> PaperButton(if (progress == null) "取消" else "取消下载", ::close, small = true)
                verified != null -> PaperButton(if (allowed) "安装更新" else "去授权", ::requestInstall,
                    small = true, enabled = !waiting, tone = ButtonTone.Primary)
                update != null -> PaperButton(if (message == null) "下载更新" else "重新下载",
                    { startDownload(update) }, small = true, tone = ButtonTone.Primary)
                release.retry -> PaperButton("重试", ::check, small = true)
                else -> PaperButton("关闭", ::close, small = true)
            }
        },
        dismissButton = if (!busy && (update != null || release.retry)) {
            { PaperButton("关闭", ::close, small = true) }
        } else null,
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("当前版本 ${installed.name}", color = paperColors.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Note(release?.detail ?: "正在向 GitHub 查询有余灵匣的最新正式版。")
            if (progress != null) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                Note(if (progress == 100) "正在核对文件、版本和应用签名。" else "已下载 $progress%")
            }
            message?.let { Note(it, paperColors.coral) }
            if (verified != null) {
                Note(if (allowed) "请在系统安装界面确认更新。"
                    else "首次安装更新，请在系统设置中允许「有余灵匣」安装未知应用。返回后由你确认安装。")
            }
            if (release != null && !busy) {
                if (release.notes.isNotEmpty()) {
                    if (update == null) Note("此版本暂时没有可校验的安装包，请稍后再检查。")
                    Text("更新说明", color = paperColors.ink, fontWeight = FontWeight.SemiBold)
                    Note(release.notes)
                }
            }
        }
    }
}
