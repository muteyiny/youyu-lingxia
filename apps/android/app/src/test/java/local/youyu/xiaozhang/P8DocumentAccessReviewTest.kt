package local.youyu.xiaozhang

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import java.util.UUID
import local.youyu.xiaozhang.store.RecoveryCopy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

class RevokedBackupDocument : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "application/octet-stream"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = throw SecurityException("Access revoked")
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h640dp-night-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class P8DocumentAccessReviewTest {
    @get:Rule val ui = createEmptyComposeRule()
    private fun waitText(value: String) = ui.waitUntil(30_000) {
        ui.onAllNodesWithText(value, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun revokedDocumentCannotOverwriteLedgerOrProduceSuccessAtLargeFont() {
        RuntimeEnvironment.setFontScale(1.5f)
        val app = RuntimeEnvironment.getApplication() as YouyuApplication
        assertEquals(1.5f, app.resources.configuration.fontScale, 0.01f)
        assertEquals(android.content.res.Configuration.UI_MODE_NIGHT_YES,
            app.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)
        Robolectric.setupContentProvider(RevokedBackupDocument::class.java, "p8.revoked")
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            waitText("我的")
            val id = onDisk { app.ledger.saveAccount(null, "测试接收端", "现金", "", 12_345) }
            ui.onNode(hasText("我的") and isSelectable()).performClick()
            ui.onNodeWithText("加密备份迁移").performScrollTo().performClick()
            waitText("导出加密备份")
            for ((label, action) in listOf("选择备份并试恢复" to Intent.ACTION_OPEN_DOCUMENT, "导出加密备份" to Intent.ACTION_CREATE_DOCUMENT)) {
                val restoring = action == Intent.ACTION_OPEN_DOCUMENT
                ui.onNodeWithText(if (restoring) "恢复与迁移" else "加密导出").performScrollTo().performClick()
                val field = if (restoring) "输入该备份的独立密码（至少 8 位）" else "独立备份密码（至少 8 位）"
                ui.onNode(hasText(field) and hasSetTextAction())
                    .performScrollTo().performTextReplacement(UUID.randomUUID().toString())
                ui.onNodeWithText(label).performScrollTo().performClick()
                ui.waitUntil(30_000) {
                    var ready = false
                    scene.onActivity { ready = Shadows.shadowOf(it).peekNextStartedActivityForResult() != null }
                    ready
                }
                scene.onActivity {
                    val shadow = Shadows.shadowOf(it)
                    val picker = shadow.nextStartedActivityForResult.intent
                    assertEquals(action, picker.action)
                    shadow.receiveResult(picker, Activity.RESULT_OK, Intent().setData(Uri.parse("content://p8.revoked/record")))
                }
                waitText("文件访问被拒绝")
                ui.onNodeWithText("知道了").performClick()
                ui.onNodeWithText("加密备份已导出").assertDoesNotExist()
                ui.onNodeWithText("试恢复通过").assertDoesNotExist()
                onDisk {
                    assertEquals(12_345L, app.ledger.view().balances.getValue(id))
                    assertFalse(RecoveryCopy(app, app.ledger).exists())
                }
            }
        }
    }
}
