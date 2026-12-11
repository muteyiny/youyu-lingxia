package local.youyu.xiaozhang.platform

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class UpdateFileProvider : FileProvider()

internal const val MAX_CHECKSUM_BYTES = 64L * 1024
private const val MAX_REDIRECTS = 3
private val downloadHosts = setOf("github.com", "release-assets.githubusercontent.com",
    "objects.githubusercontent.com", "github-releases.githubusercontent.com")

internal class UpdateFailure(val reason: String) : IOException(reason)

private suspend fun transfer(
    source: URL,
    limit: Long,
    output: OutputStream,
    open: (URL) -> HttpURLConnection,
    progress: suspend (Int) -> Unit = {},
) {
    var url = source
    repeat(MAX_REDIRECTS + 1) {
        currentCoroutineContext().ensureActive()
        if (url.protocol != "https" || url.host !in downloadHosts || url.port !in listOf(-1, 443) || url.userInfo != null) {
            throw UpdateFailure("下载地址异常，已停止下载。")
        }
        val connection = open(url)
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "Youyu-Lingxia-Update")
            connection.setRequestProperty("Accept-Encoding", "identity")
            when (val status = connection.responseCode) {
                301, 302, 303, 307, 308 -> {
                    val location = connection.getHeaderField("Location") ?: throw UpdateFailure("下载链接失效，请重新检查更新。")
                    url = URL(url, location)
                    return@repeat
                }
                200 -> Unit
                else -> throw UpdateFailure("下载失败（HTTP $status），请稍后重试。")
            }
            if (connection.contentLengthLong > limit) throw UpdateFailure("文件大小与发布信息不符。")
            connection.inputStream.use { input ->
                val buffer = ByteArray(32 * 1024)
                var received = 0L
                var percent = 0
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    received += count
                    if (received > limit) throw UpdateFailure("文件大小与发布信息不符。")
                    output.write(buffer, 0, count)
                    val next = (received * 100 / limit).toInt()
                    if (next != percent) {
                        percent = next
                        progress(percent)
                    }
                }
            }
            return
        } finally {
            connection.disconnect()
        }
    }
    throw UpdateFailure("下载链接重定向次数过多，请稍后重试。")
}

internal suspend fun fetchUpdate(
    update: ReleaseApk,
    file: File,
    progress: suspend (Int) -> Unit,
    open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    val checksums = ByteArrayOutputStream()
    transfer(URL(update.baseUrl + "SHA256SUMS.txt"), MAX_CHECKSUM_BYTES, checksums, open)
    val entry = Regex("""([a-fA-F0-9]{64})[ \t]+\*?${Regex.escape(update.fileName)}""")
    val expected = checksums.toString("UTF-8").lineSequence()
        .mapNotNull { entry.matchEntire(it.trim())?.groupValues?.get(1) }.singleOrNull()
        ?: throw UpdateFailure("无法确认安装包的校验值，请稍后重试。")
    val hash = MessageDigest.getInstance("SHA-256")
    java.security.DigestOutputStream(file.outputStream().buffered(), hash).use { output ->
        transfer(URL(update.baseUrl + update.fileName), update.bytes, output, open, progress)
    }
    if (file.length() != update.bytes) throw UpdateFailure("安装包下载不完整，请重新下载。")
    if (!expected.equals(hash.digest().toHexString(), ignoreCase = true)) {
        throw UpdateFailure("安装包校验失败，文件已丢弃，请重新下载。")
    }
}

@Suppress("DEPRECATION")
internal fun verifyUpdatePackage(installed: PackageInfo, archive: PackageInfo, update: ReleaseApk) {
    fun PackageInfo.code() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
    fun PackageInfo.signers() =
        (if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures)?.toSet().orEmpty()
    if (archive.packageName != installed.packageName || archive.versionName != update.version ||
        archive.code() <= installed.code() || (update.code != null && archive.code() != update.code)) {
        throw UpdateFailure("安装包与新版本信息不符，请重新检查更新。")
    }
    val trusted = installed.signers()
    if (trusted.isEmpty() || archive.signers() != trusted) {
        throw UpdateFailure("安装包与当前应用签名不同，无法覆盖安装。请核对安装来源。")
    }
}

@Suppress("DEPRECATION")
internal suspend fun downloadUpdate(context: Context, update: ReleaseApk, progress: (Int) -> Unit): File {
    var pending: File? = null
    try {
        val verified = withContext(Dispatchers.IO) {
            val directory = File(context.cacheDir, "updates")
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Update cache unavailable")
            val file = File.createTempFile("update-", ".apk", directory)
            pending = file
            fetchUpdate(update, file, { percent -> withContext(Dispatchers.Main.immediate) { progress(percent) } })
            currentCoroutineContext().ensureActive()
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val pm = context.packageManager
            val archive = pm.getPackageArchiveInfo(file.absolutePath, flags)
                ?: throw UpdateFailure("系统无法读取安装包，请重新下载。")
            verifyUpdatePackage(pm.getPackageInfo(context.packageName, flags), archive, update)
            file
        }
        pending = null
        return verified
    } finally {
        pending?.delete()
    }
}

internal fun updateInstallIntent(context: Context, apk: File): Intent {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
    return Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}
