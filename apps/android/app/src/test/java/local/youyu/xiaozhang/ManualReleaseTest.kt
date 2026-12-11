package local.youyu.xiaozhang

import android.content.Context
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import kotlinx.coroutines.CompletableDeferred
import local.youyu.xiaozhang.platform.*
import local.youyu.xiaozhang.ui.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManualReleaseTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val installed = InstalledVersion("1.0.0", 63)
    private fun compare(tag: String, body: String = "", local: InstalledVersion = installed) =
        compareRelease(local, JSONObject().put("tag_name", tag).put("body", body))

    @Test fun releaseComparisonUsesNumericVersionsAndExplicitAndroidBuilds() {
        assertEquals("发现新版本", compare("v1.10.0", local = InstalledVersion("1.9.9", 70)).title)
        assertEquals("当前安装版本较新", compare("v0.9.9").title)
        assertEquals("与正式版版本号相同", compare("v1.0.0").title)
        assertEquals("修复提醒", compare("v1.0.0", "Android versionCode: 64\n修复提醒").notes)
        assertEquals("已是最新正式版", compare("v1.0.0", "versionCode: 63").title)
        assertEquals("正式发布版 v1.0.0", compare("v1.0.0", "versionCode: 63").detail)
        assertEquals("当前安装版本较新", compare("v1.0.0", "versionCode: 62").title)
        assertEquals("发现新版本", compare("v1.0.0", local = InstalledVersion("1.0.0-beta.2", 62)).title)
        assertEquals("无法自动比较版本", compare("nightly").title)
    }

    @Test fun httpResponsesDistinguishUnpublishedRateLimitedAndMalformed() {
        fun request(code: Int, json: String = "", rate: String? = null): ReleaseResult {
            val connection = object : HttpURLConnection(URL("https://example.invalid/")) {
                var closed = false
                override fun getResponseCode() = code
                override fun getHeaderField(name: String): String? = if (name == "X-RateLimit-Remaining") rate else null
                override fun getInputStream() = ByteArrayInputStream(json.toByteArray())
                override fun connect() {}
                override fun usingProxy() = false
                override fun disconnect() { closed = true }
            }
            val result = checkLatestRelease(installed) { connection }
            assertTrue(connection.closed)
            assertEquals("GET", connection.requestMethod)
            return result
        }
        val newer = request(200, """{"tag_name":"v1.0.1","body":"修复提醒","html_url":"https://example.invalid"}""")
        assertEquals("发现新版本", newer.title)
        assertNull(newer.update)
        assertEquals("未找到公开正式版", request(404).title)
        assertTrue(request(403, rate = "0").detail.contains("频率"))
        assertTrue(request(500).retry)
        assertTrue(request(200, "invalid").retry)
        assertTrue(checkLatestRelease(installed) { throw IOException("offline") }.retry)
    }

    @Test fun oldPreferenceCannotTriggerRequestAndRetryRequiresAnotherTap() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("youyu-ui-prefs", Context.MODE_PRIVATE).edit().putBoolean("autoUpdateEnabled", true).commit()
        var calls = 0
        val first = CompletableDeferred<ReleaseResult>()
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { a -> a.setContent { PaperTheme(false) {
                ManualUpdateRow(installed) {
                    when (++calls) {
                        1 -> first.await()
                        2 -> compare("v1.0.1", "修复提醒")
                        else -> compare("v1.0.0", "versionCode: 63")
                    }
                }
            } } }
            ui.waitForIdle()
            assertEquals(0, calls)
            ui.onNodeWithText("检查更新").performClick()
            ui.onNodeWithText("正在检查更新").assertExists()
            ui.onNodeWithText("当前版本 1.0.0").assertExists()
            ui.onNodeWithText("（63）", substring = true).assertDoesNotExist()
            assertEquals(1, calls)
            first.complete(ReleaseResult("暂时无法检查", "请稍后再试。", retry = true))
            ui.onNodeWithText("暂时无法检查").assertExists()
            ui.onNodeWithText("发行页", substring = true).assertDoesNotExist()
            ui.onNodeWithText("重试").performClick()
            ui.onNodeWithText("发现新版本").assertExists()
            ui.onNodeWithText("修复提醒").assertExists()
            ui.onNodeWithText("发行页", substring = true).assertDoesNotExist()
            ui.onNodeWithText("下载更新").assertDoesNotExist()
            assertEquals(2, calls)
            ui.onNodeWithText("关闭").performClick()
            ui.onNodeWithText("发现新版本").assertDoesNotExist()
            ui.onNodeWithText("检查更新").performClick()
            ui.onNodeWithText("已是最新正式版").assertExists()
            ui.onNodeWithText("发行页", substring = true).assertDoesNotExist()
            ui.onNodeWithText("重试").assertDoesNotExist()
            ui.onNodeWithText("关闭").performClick()
            ui.onNodeWithText("已是最新正式版").assertDoesNotExist()
        }
    }
}
