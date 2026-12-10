package local.youyu.xiaozhang

import android.Manifest
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.platform.LocalBackupJob
import local.youyu.xiaozhang.platform.WeeklyExportReminder
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CancellationException
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator

class P8RotationApp : YouyuApplication() {
    var instant = Instant.parse("2026-11-01T02:00:00Z")
    override val clock: Clock get() = Clock.fixed(instant,ZoneOffset.UTC)
    val historyKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    var keyAvailable = true
    override val backupHistory by lazy { LocalBackupHistory(this,ledger,{ clock }) { historyKey.takeIf { keyAvailable } } }
    fun tomorrow() { instant = instant.plusSeconds(86_400) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=P8RotationApp::class,qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class P8RotationTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as P8RotationApp
    private fun rawHistory() = SQLiteDatabase.openDatabase(File(app.noBackupFilesDir,"backup-history.db").path,null,SQLiteDatabase.OPEN_READWRITE)

    @Test fun eighthPrunesOnlyTheOldestUnpinnedAndReopenRestoresTheSelectedDay() = onDisk {
        val store = app.ledger
        store.initialize()
        val history = app.backupHistory
        val fixed = history.createPinned()
        var first = ""
        repeat(8) { day ->
            store.profile("第${day+1}日本地资料",true)
            assertTrue(history.createAutomatic())
            if (day == 0) first = history.list().first().id
            assertFalse(history.createAutomatic())
            if (day < 7) app.tomorrow()
        }
        val before = history.list()
        assertEquals(8,before.size)
        assertEquals(listOf(fixed),before.filter { it.pinned }.map { it.id })
        assertFalse(before.any { it.id == first })
        history.close()
        LocalBackupHistory(app,store,{ app.clock }) { app.historyKey }.use { reopened ->
            assertEquals(before,reopened.list())
            assertFalse(reopened.createAutomatic())
            val selected = before[2]
            val archive = BackupArchive.localSnapshot(reopened,selected.id)
            val trial = LedgerBackup.trial(app,archive,setOf(BackupModule.LEDGER))
            val point = RecoveryCopy(app,store) { app.historyKey }
            assertTrue(LedgerBackup.confirmedRestore(store,trial,point))
            assertEquals("第6日本地资料",store.dao.profile().nickname)
            assertEquals(before,reopened.list())
            reopened.pin(selected.id,true)
            app.tomorrow()
            reopened.createAutomatic()
            reopened.pin(fixed,false)
            assertTrue(reopened.list().any { it.id == selected.id && it.pinned })
            assertFalse(reopened.list().any { it.id == fixed })
        }
    }

    @Test fun failedRotationCancelledJobAndModifiedCiphertextPreservePriorRows() = onDisk {
        app.ledger.initialize()
        val history = app.backupHistory
        repeat(7) { history.createAutomatic(); app.tomorrow() }
        val before = history.list()
        rawHistory().use { db ->
            db.execSQL("CREATE TRIGGER refuse_delete BEFORE DELETE ON copies BEGIN SELECT RAISE(ABORT,'test'); END")
            assertThrows(SQLiteException::class.java) { history.createAutomatic() }
            assertEquals(before,history.list())
            db.execSQL("DROP TRIGGER refuse_delete")
            var calls = 0
            assertThrows(CancellationException::class.java) { history.createAutomatic { ++calls > 1 } }
            assertEquals(before,history.list())
            app.keyAvailable = false
            LocalBackupJob.runDaily(app)
            assertNotNull(LocalBackupJob.failure(app))
            assertEquals(before,history.list())
            app.keyAvailable = true
            LocalBackupJob.runDaily(app)
            assertNull(LocalBackupJob.failure(app))
            assertEquals(7,history.list().size)
            val damaged = history.list().first().id
            db.execSQL("UPDATE pieces SET data=zeroblob(length(data)) WHERE copyId=?",arrayOf(damaged))
            val rejected = assertThrows(IllegalArgumentException::class.java) { history.read(damaged) }
            assertTrue(rejected.cause is AEADBadTagException)
            assertTrue(history.read(history.list()[1].id).has("modules"))
        }
    }

    @Test fun weeklyDuePermissionWeeklyCadenceAndVerifiedExternalExport() = onDisk {
        val job = app.getSystemService(JobScheduler::class.java).getPendingJob(LocalBackupJob.ID)
        assertNotNull(job)
        assertTrue(job!!.isPersisted && job.isPeriodic)
        val notices = app.getSystemService(NotificationManager::class.java)
        assertFalse(WeeklyExportReminder.due(app))
        repeat(7) { app.tomorrow() }
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        WeeklyExportReminder.check(app)
        assertTrue(WeeklyExportReminder.due(app))
        assertEquals(0,notices.activeNotifications.size)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        WeeklyExportReminder.check(app)
        val message = notices.activeNotifications.single().notification.extras
        assertEquals("每周备份提醒",message.getString("android.title"))
        assertTrue(message.getCharSequence("android.text").toString().contains("我的 → 加密备份迁移"))
        notices.cancelAll()
        app.tomorrow()
        WeeklyExportReminder.check(app)
        assertEquals(0,notices.activeNotifications.size)
        repeat(6) { app.tomorrow() }
        WeeklyExportReminder.check(app)
        assertEquals(1,notices.activeNotifications.size)
        WeeklyExportReminder.exported(app)
        assertFalse(WeeklyExportReminder.due(app))
        assertEquals(0,notices.activeNotifications.size)
    }

    @Test fun officialBackupPageCreatesPinsOpensAndCancelsLocalCopy() {
        fun click(text: String) {
            val button = hasText(text) and isEnabled() and hasClickAction()
            ui.waitUntil("可操作控件 $text",30_000) { ui.onAllNodes(button).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(button).performScrollTo().performClick()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.waitUntil(30_000) { ui.onAllNodes(hasText("我的") and isSelectable()).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(hasText("我的") and isSelectable()).performClick()
            click("加密备份迁移")
            click("本机快照")
            click("立即备份并保留")
            click("取消保留并参与轮换")
            click("手动保留")
            click("打开此副本")
            ui.waitUntil("本机副本试恢复结果",30_000) { ui.onAllNodesWithText("试恢复通过").fetchSemanticsNodes().isNotEmpty() }
            click("取消恢复")
            ui.onNodeWithText("已取消恢复").assertExists()
            assertEquals(1,onDisk { app.backupHistory.list().count { row -> row.pinned } })
        }
    }
}
