package local.youyu.xiaozhang.platform

import android.content.Context
import android.os.Build
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal const val PROJECT_HOME = "https://github.com/muteyiny/youyu-lingxia"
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
    val retry: Boolean = false,
    val update: ReleaseApk? = null,
) : java.io.Serializable

internal data class ReleaseApk(val tag: String, val code: Long?, val bytes: Long) : java.io.Serializable {
    val version get() = tag.removePrefix("v")
    val fileName get() = "youyu-lingxia-v$version.apk"
    val baseUrl get() = "$PROJECT_HOME/releases/download/$tag/"
}

// Build attachment URLs from our repository and the validated release tag.
private fun releaseApk(release: JSONObject, tag: String, code: Long?): ReleaseApk? {
    if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
    val assets = release.optJSONArray("assets") ?: return null
    val files = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
        .filter { it.optString("state") == "uploaded" }
    val apk = files.singleOrNull { it.optString("name") == "youyu-lingxia-v${tag.removePrefix("v")}.apk" } ?: return null
    val sums = files.singleOrNull { it.optString("name") == "SHA256SUMS.txt" } ?: return null
    if (sums.optLong("size") !in 1L..MAX_CHECKSUM_BYTES) return null
    val size = apk.optLong("size")
    if (size !in 1L..(128L * 1024 * 1024)) return null
    return ReleaseApk(tag, code, size)
}

private val semver = Regex("""v?(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?""")
private val buildLine = Regex("""(?im)^[ \t]*(?:Android[ \t]+)?versionCode[ \t]*[:=][ \t]*(\d+)[ \t]*\r?$""")

// GitHub's latest endpoint selects a published, non-prerelease release.
internal fun compareRelease(local: InstalledVersion, release: JSONObject): ReleaseResult {
    val tag = release.getString("tag_name")
    val body = if (release.isNull("body")) "" else release.getString("body")
    val remote = tag.takeIf { it.length <= 128 }?.let(semver::matchEntire)
    val installed = semver.matchEntire(local.name)
    if (remote == null || installed == null || remote.groupValues[4].isNotEmpty()) {
        return ReleaseResult("无法自动比较版本", "无法识别版本标签「${tag.take(80)}」。")
    }
    val code = buildLine.find(body)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
    val numericOrder = (1..3).map { remote.groupValues[it].toBigInteger().compareTo(installed.groupValues[it].toBigInteger()) }
        .firstOrNull { it != 0 } ?: 0
    val order = if (code != null) code.compareTo(local.code)
        else if (numericOrder == 0 && installed.groupValues[4].isNotEmpty()) 1 else numericOrder
    val description = "正式发布版 $tag"
    return when {
        order > 0 -> ReleaseResult("发现新版本", description,
            buildLine.replace(body, "").trim().take(1800).ifEmpty { "发布者未填写更新说明。" },
            update = releaseApk(release, tag, code))
        order < 0 -> ReleaseResult("当前安装版本较新", description)
        code == null -> ReleaseResult("与正式版版本号相同", "$description。发布说明未提供构建号，无法区分同版本的覆盖包。")
        else -> ReleaseResult("已是最新正式版", description)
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
                        if (text.length + count > 2_000_000) return ReleaseResult("无法读取发布信息", "版本信息过大，请稍后再检查。")
                        text.append(buffer, 0, count)
                        count = reader.read(buffer)
                    }
                    compareRelease(local, JSONObject(text.toString()))
                }
                404 -> ReleaseResult("未找到公开正式版", "暂时没有可用的正式版本。")
                429, 403 -> {
                    val limited = status == 429 || connection.getHeaderField("X-RateLimit-Remaining") == "0" ||
                        connection.getHeaderField("Retry-After") != null
                    val reason = if (limited) "GitHub 已限制查询频率，请稍后重试。" else "GitHub 暂时拒绝了这次查询（403）。"
                    ReleaseResult("暂时无法检查", reason, retry = true)
                }
                else -> ReleaseResult("暂时无法检查", "发布源返回 HTTP $status，请稍后重试。", retry = true)
            }
        } finally {
            connection.disconnect()
        }
    } catch (_: IOException) {
        return ReleaseResult("未能连接发布源", "请检查网络，或稍后再试。", retry = true)
    } catch (_: JSONException) {
        return ReleaseResult("无法读取发布信息", "暂时无法识别版本信息，请稍后重试。", retry = true)
    }
}
