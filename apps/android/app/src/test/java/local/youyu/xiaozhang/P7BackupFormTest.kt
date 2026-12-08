package local.youyu.xiaozhang

import android.app.Activity
import android.content.*
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.LedgerBackup
import local.youyu.xiaozhang.vault.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import java.util.UUID

class P7UiDocuments : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "application/octet-stream"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        require(uri.lastPathSegment in listOf("archive", "short"))
        val folder = requireNotNull(context).cacheDir
        val file = File(folder, requireNotNull(uri.lastPathSegment))
        // A provider that acknowledges the write but returns truncated content on verification.
        if (mode == "r" && uri.lastPathSegment == "short") file.outputStream().use { it.write(0) }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class P7BackupFormTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private fun waitText(label: String) {
        ui.waitUntil(label, 30_000) { ui.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun click(label: String) {
        waitText(label)
        ui.onNodeWithText(label).performScrollTo().performClick()
    }
    private fun enter(label: String, value: String) {
        val field = hasText(label) and hasSetTextAction()
        ui.waitUntil(30_000) { ui.onAllNodes(field).fetchSemanticsNodes().size == 1 }
        ui.onNode(field).performScrollTo().performTextReplacement(value)
    }
    private fun choose(scene: ActivityScenario<MainActivity>, action: String, name: String?) {
        ui.waitUntil(30_000) {
            var ready = false
            scene.onActivity {
                Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                ready = Shadows.shadowOf(it).peekNextStartedActivityForResult() != null
            }
            ready
        }
        scene.onActivity {
            val activity = Shadows.shadowOf(it)
            val request = requireNotNull(activity.nextStartedActivityForResult).intent
            assertEquals(action, request.action)
            val result = Intent()
            if (name != null) result.data = Uri.parse("content://p7.documents/" + name)
            activity.receiveResult(request, if (name == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, result)
        }
    }
    @Test fun secureSourceValidationRechecksAfterScreenOffAndProviderFailureKeepsDomainState() {
        val outer = UUID.randomUUID().toString()
        val master = UUID.randomUUID().toString()
        val entry = VaultEntry(UUID.randomUUID().toString(), "验收条目", UUID.randomUUID().toString(), UUID.randomUUID().toString())
        val code = VaultRecovery.generate()
        try {
            Robolectric.setupContentProvider(P7UiDocuments::class.java, "p7.documents")
            ActivityScenario.launch(MainActivity::class.java).use { scene ->
                waitText("我的")
                val store = VaultStore(app.ledger)
                onDisk {
                    store.create(master.toCharArray()).use {
                        store.save(it, listOf(entry))
                        store.setRecovery(it, code, code)
                    }
                }
                val original = onDisk { store.snapshot().second }
                ui.onNode(hasText("我的") and isSelectable()).performClick()
                click("加密备份迁移")
                fun pack() = enter("独立备份密码（至少 8 位）", outer)
                pack(); click("导出加密备份"); choose(scene, Intent.ACTION_CREATE_DOCUMENT, "short")
                waitText("备份未完整写入"); ui.onNodeWithText("知道了").performClick()
                assertTrue(onDisk { original.contentEquals(store.snapshot().second) })
                pack(); click("导出加密备份"); choose(scene, Intent.ACTION_CREATE_DOCUMENT, null)
                waitText("已取消导出")
                pack(); click("导出加密备份"); choose(scene, Intent.ACTION_CREATE_DOCUMENT, "archive")
                waitText("加密备份已导出")
                val doc = LedgerBackup.decrypt(File(app.cacheDir, "archive").readBytes(), outer.toCharArray())
                assertEquals(12, doc.getInt("format"))
                assertEquals(setOf("ledger","plans","vault","settings","attachments"),
                    doc.getJSONObject("modules").keys().asSequence().toSet())
                assertFalse(doc.toString().contains(entry.password))
                scene.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                click("设置")
                click("纯白")
                ui.waitUntil(30_000){ ui.onAllNodes(hasText("纯白") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
                scene.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                click("加密备份迁移")
                click("恢复与迁移")
                enter("输入该备份的独立密码（至少 8 位）", outer); click("选择备份并试恢复"); choose(scene, Intent.ACTION_OPEN_DOCUMENT, "archive")
                waitText("试恢复所选模块")
                enter("密码库主密码", outer); click("试恢复所选模块")
                waitText("凭证未通过"); ui.onNodeWithText("知道了").performClick()
                click("恢复码"); enter("密码库恢复码", String(code)); click("试恢复所选模块")
                waitText("确认恢复所选模块")
                scene.onActivity { it.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF)) }
                waitText("试恢复所选模块")
                ui.onNodeWithText("确认恢复所选模块").assertDoesNotExist()
                // Selecting only plans must discard the vault proof and accurately name its replacement.
                ui.onNode(hasText("密码库") and isToggleable()).performScrollTo().performClick()
                ui.onNode(hasText("普通账本") and isToggleable()).performScrollTo().performClick()
                ui.onNode(hasText("外观与附件设置") and isToggleable()).performScrollTo().performClick()
                ui.onNode(hasText("头像和账单附件") and isToggleable()).performScrollTo().performClick()
                click("试恢复所选模块"); waitText("确认替换本机计划")
                click("取消恢复"); waitText("已取消恢复")
                assertEquals(local.youyu.xiaozhang.store.LightStyle.White,
                    onDisk { local.youyu.xiaozhang.store.PortableSettings.read(app.ledger).lightStyle })
                assertTrue(onDisk { original.contentEquals(store.snapshot().second) })
                assertTrue(onDisk { store.unlock(master.toCharArray()).use { it.entries.single() == entry } })
            }
        } finally { code.fill('\u0000') }
    }
}
