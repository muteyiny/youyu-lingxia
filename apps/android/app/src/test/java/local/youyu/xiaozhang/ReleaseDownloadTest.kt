package local.youyu.xiaozhang

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import local.youyu.xiaozhang.platform.*
import local.youyu.xiaozhang.ui.ManualUpdateRow
import local.youyu.xiaozhang.ui.PaperTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReleaseDownloadTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val installed = InstalledVersion("1.0.0", 63)
    private val update = ReleaseApk("v1.0.1", 64, 3)

    private fun release(): JSONObject {
        fun asset(name: String, size: Long) = JSONObject().put("name", name).put("state", "uploaded").put("size", size)
        return JSONObject().put("tag_name", update.tag).put("body", "versionCode: 64\n更新说明正文")
            .put("assets", JSONArray().put(asset(update.fileName, update.bytes)).put(asset("SHA256SUMS.txt", 91)))
    }

    @Test fun onlyNewPublishedVersionsWithBothAttachmentsOfferAnUpdate() {
        assertEquals(update, compareRelease(installed, release()).update)
        assertNull(compareRelease(InstalledVersion("1.0.1", 64), release()).update)
        assertNull(compareRelease(installed, release().put("draft", true)).update)
        val missing = release()
        missing.getJSONArray("assets").remove(1)
        assertNull(compareRelease(installed, missing).update)
        val unrelated = release()
        unrelated.getJSONArray("assets").getJSONObject(0).put("name", "other.apk")
        assertNull(compareRelease(installed, unrelated).update)
    }

    private class Response(url: URL, val bytes: ByteArray, val redirect: String? = null) : HttpURLConnection(url) {
        var closed = false
        override fun getResponseCode() = if (redirect != null) 302 else 200
        override fun getHeaderField(name: String) = if (name == "Location") redirect else null
        override fun getInputStream() = ByteArrayInputStream(bytes)
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun connect() = Unit
    }

    @Test fun checksDigestLengthAndRedirectsBeforeAcceptingTheFile() {
        val target = File(RuntimeEnvironment.getApplication().cacheDir, "sample.apk")
        val bytes = "apk".toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        val cdn = "https://release-assets.githubusercontent.com/attachment"
        val calls = mutableListOf<Response>()
        val progress = mutableListOf<Int>()
        fun fetch(content: ByteArray, redirect: String = cdn, name: String = update.fileName) = runBlocking {
            fetchUpdate(update, target, { progress += it }) { url ->
                val response = when (url.toString()) {
                    update.baseUrl + "SHA256SUMS.txt" -> Response(url, "$hash  $name\r\n".toByteArray())
                    update.baseUrl + update.fileName -> Response(url, byteArrayOf(), redirect)
                    cdn -> Response(url, content)
                    else -> throw AssertionError("Unexpected download host")
                }
                calls += response
                response
            }
        }
        fetch(bytes)
        assertArrayEquals(bytes, target.readBytes())
        assertEquals(100, progress.last())
        assertThrows(UpdateFailure::class.java) { fetch("bad".toByteArray()) }
        assertThrows(UpdateFailure::class.java) { fetch("ap".toByteArray()) }
        assertThrows(UpdateFailure::class.java) { fetch("apk!".toByteArray()) }
        assertThrows(UpdateFailure::class.java) { fetch(bytes, name = "unrelated.apk") }
        assertThrows(UpdateFailure::class.java) { fetch(bytes, "https://github.com.example.invalid/attachment") }
        assertThrows(UpdateFailure::class.java) { fetch(bytes, "http://github.com/attachment") }
        assertTrue(calls.all { it.closed })
    }

    @Test fun requiresTheInstalledSignerPackageAndIncreasingBuildNumber() {
        fun info(code: Long, signer: String = "1234") = PackageInfo().apply {
            packageName = "youyu.lingxia"
            versionName = "1.0.1"
            longVersionCode = code
            signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(Signature(signer))) }
        }
        val current = info(63)
        verifyUpdatePackage(current, info(64), update)
        for (bad in listOf(info(63), info(65), info(64, "ab12"), info(64).apply { signingInfo = null },
            info(64).apply { packageName = "other.app" }, info(64).apply { versionName = "1.0.2" })) {
            assertThrows(UpdateFailure::class.java) { verifyUpdatePackage(current, bad, update) }
        }
        assertThrows(UpdateFailure::class.java) { verifyUpdatePackage(current, info(62), update.copy(code = null)) }
    }

    @Test fun downloadIsOptionalAndCanBeCancelledOrRetried() {
        var calls = 0
        val wait = CompletableDeferred<File>()
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { activity ->
                activity.setContent { PaperTheme(false) {
                    ManualUpdateRow(installed, download = { _, _, progress ->
                        calls++
                        if (calls == 1) throw UpdateFailure("校验失败")
                        progress(35)
                        wait.await()
                    }) { compareRelease(installed, release()) }
                } }
            }
            ui.onNodeWithText("检查更新").performClick()
            ui.onNodeWithText("查看发行页").assertDoesNotExist()
            ui.onNodeWithText("关闭").assertExists()
            assertEquals(0, calls)
            ui.onNodeWithText("下载更新").performClick()
            ui.onNodeWithText("校验失败").assertExists()
            ui.onNodeWithText("重新下载").performClick()
            ui.onNodeWithText("已下载 35%").assertExists()
            ui.onNodeWithText("取消下载").performClick()
            ui.onNodeWithText("检查更新").performClick()
            ui.onNodeWithText("下载更新").assertExists()
            assertEquals(2, calls)
        }
    }

    @Test fun returningFromPermissionSettingsRequiresGrantAndUsesReadOnlyInstallerUri() {
        var calls = 0
        // AndroidX checks the separator after the canonical root using Android's '/' even on Windows.
        fun androidFile(dir: File, name: String) = object : File(dir, name) {
            override fun getCanonicalPath(): String = parentFile.canonicalPath + "/" + this.name
        }
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { activity ->
                shadowOf(activity.packageManager).setCanRequestPackageInstalls(false)
                activity.setContent { PaperTheme(false) {
                    ManualUpdateRow(installed, download = { context, _, _ ->
                        calls++
                        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                        androidFile(dir, "verified.apk").apply { writeText("apk") }
                    }) { compareRelease(installed, release()) }
                } }
            }
            ui.onNodeWithText("检查更新").performClick()
            ui.onNodeWithText("下载更新").performClick()
            fun authorize(granted: Boolean) {
                ui.onNodeWithText("去授权").performClick()
                scene.onActivity { activity ->
                    val screen = shadowOf(activity)
                    val request = screen.nextStartedActivityForResult.intent
                    assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, request.action)
                    assertEquals("package:${activity.packageName}", request.dataString)
                    shadowOf(activity.packageManager).setCanRequestPackageInstalls(granted)
                    screen.receiveResult(request, Activity.RESULT_CANCELED, null)
                }
            }
            authorize(false)
            ui.onNodeWithText("尚未允许安装", substring = true).assertExists()
            authorize(true)
            ui.waitForIdle()
            scene.onActivity { activity ->
                val request = shadowOf(activity).nextStartedActivityForResult.intent
                val uri = requireNotNull(request.data)
                assertEquals(Intent.ACTION_VIEW, request.action)
                assertEquals("application/vnd.android.package-archive", request.type)
                assertEquals("content", uri.scheme)
                assertEquals("${activity.packageName}.updates", uri.authority)
                assertTrue(request.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
                assertEquals(0, request.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                assertEquals("/updates/verified.apk", uri.path)
                if (File.separatorChar == '/') {
                    assertEquals("apk", activity.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
                }
                assertThrows(IllegalArgumentException::class.java) {
                    updateInstallIntent(activity, androidFile(activity.cacheDir, "outside.apk"))
                }
            }
            assertEquals(1, calls)
        }
    }
}
