package local.youyu.xiaozhang.platform

import android.content.Context
import android.os.Build
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal const val PROJECT_HOME = "https://github.com/muteyiny/youyu-lingxia"
internal const val RELEASES_PAGE = "$PROJECT_HOME/releases"
private const val LATEST_API = "https://api.github.com/repos/muteyiny/youyu-lingxia/releases/latest"

internal data class InstalledVersion(val name: String, val code: Long) {
    companion object {
        @Suppress("DEPRECATION")
        fun read(context: Context): InstalledVersion {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            return InstalledVersion(requireNotNull(info.versionName), code)
        }
    }
}

internal data class ReleaseResult(
    val title: String,
    val detail: String,
    val notes: String = "",
    val page: String = RELEASES_PAGE,
    val retry: Boolean = false,
)

private val semver = Regex("""v?(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?""")
private val buildLine = Regex("""(?im)^[ \t]*(?:Android[ \t]+)?versionCode[ \t]*[:=][ \t]*(\d+)[ \t]*\r?$""")

// GitHub's latest endpoint selects a published, non-prerelease release.
internal fun compareRelease(local: InstalledVersion, release: JSONObject): ReleaseResult {
    val tag = release.getString("tag_name")
    val body = if (release.isNull("body")) "" else release.getString("body")
    val remote = tag.takeIf { it.length <= 128 }?.let(semver::matchEntire)
    val installed = semver.matchEntire(local.name)
    if (remote == null || installed == null || remote.groupValues[4].isNotEmpty()) {
        return ReleaseResult("无法自动比较版本", "发布标签为「${tag.take(80)}」，可前往发行页核对。")
    }
    val code = buildLine.find(body)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
    val numericOrder = (1..3).map { remote.groupValues[it].toBigInteger().compareTo(installed.groupValues[it].toBigInteger()) }
        .firstOrNull { it != 0 } ?: 0
    val order = if (code != null) code.compareTo(local.code)
        else if (numericOrder == 0 && installed.groupValues[4].isNotEmpty()) 1 else numericOrder
    val page = "$RELEASES_PAGE/tag/$tag"
    val description = "正式发布版 $tag"
    return when {
        order > 0 -> ReleaseResult("发现新版本", description,
            buildLine.replace(body, "").trim().take(1800).ifEmpty { "发布者未填写更新说明。" }, page)
        order < 0 -> ReleaseResult("当前安装版本较新", description, page = page)
        code == null -> ReleaseResult("与正式版版本号相同", "$description。发布说明未提供构建号，无法区分同版本的覆盖包。", page = page)
        else -> ReleaseResult("已是最新正式版", description, page = page)
    }
}

internal fun checkLatestRelease(
    local: InstalledVersion,
    open: () -> HttpURLConnection = { URL(LATEST_API).openConnection() as HttpURLConnection },
): ReleaseResult {
    try {
        val connection = open()
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 10_000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "Youyu-Lingxia-Update")
            return when (val status = connection.responseCode) {
                200 -> connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val text = StringBuilder()
                    val buffer = CharArray(8192)
                    var count = reader.read(buffer)
                    while (count != -1) {
                        if (text.length + count > 2_000_000) return ReleaseResult("无法读取发布信息", "响应过大，可前往发行页查看。")
                        text.append(buffer, 0, count)
                        count = reader.read(buffer)
                    }
                    compareRelease(local, JSONObject(text.toString()))
                }
                404 -> ReleaseResult("未找到公开正式版", "GitHub 没有返回公开的正式发布。可前往项目发行页查看。")
                429, 403 -> {
                    val limited = status == 429 || connection.getHeaderField("X-RateLimit-Remaining") == "0" ||
                        connection.getHeaderField("Retry-After") != null
                    val reason = if (limited) "GitHub 已限制查询频率，请稍后重试。" else "GitHub 暂时拒绝了这次查询（403）。"
                    ReleaseResult("暂时无法检查", reason, retry = true)
                }
                else -> ReleaseResult("暂时无法检查", "发布源返回 HTTP $status，可稍后重试或打开发行页。", retry = true)
            }
        } finally {
            connection.disconnect()
        }
    } catch (_: IOException) {
        return ReleaseResult("未能连接发布源", "请检查网络，或稍后再试。", retry = true)
    } catch (_: JSONException) {
        return ReleaseResult("无法读取发布信息", "发布源返回的内容无法识别，可前往发行页查看。", retry = true)
    }
}
