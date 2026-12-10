package local.youyu.xiaozhang

import android.app.Activity
import android.content.*
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import java.io.File
import java.io.IOException
import java.time.*
import local.youyu.xiaozhang.store.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

private val out get()=File(System.getProperty("youyu.plan.backupEvidence", "build/reports/p6-backup")).apply {mkdirs()}
private val day=LocalDate.of(2026,11,16)
private val planKeys=listOf("planRules","planItems","planReminderReceipts")
private fun snapshot(doc:JSONObject)=planKeys.map {doc.getJSONArray(it).toString()}
private fun copy(db:Ledger,name:String) {
    val file=File(requireNotNull(db.db.openHelper.writableDatabase.path))
    db.db.close();file.copyTo(File(out,name),true)
}
private fun old6(doc:JSONObject)=JSONObject(doc.toString()).also {d->d.put("format",6);planKeys.forEach(d::remove)}

@RunWith(RobolectricTestRunner::class)
@Config(application=PlanReminderApp::class,sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlanBackupTest {
    @Test fun exportLegacyPreservationConfirmedRestoreAndSpentWidgetGenerations()=onDisk {
        val app=RuntimeEnvironment.getApplication() as PlanReminderApp
        val source=Ledger(Ledger.open(app,"source.db"))
        source.initialize();val p=Plans(source.db,{day}){app.clock.millis()}
        p.add(day,"每日阅读",true,LocalTime.of(9,10))
        p.ensure(day.plusDays(1));p.complete(2,true)
        p.ensure(day.plusDays(2));p.cancel(3)
        p.add(day,"取书",false);p.complete(4,true);p.delete(4)
        p.add(day,"已停用",true);p.stop(2)
        source.db.plans().claimReminder(PlanDao.ReminderReceipt().apply {itemId=1;minute=550})
        val pass="fiction-only".toCharArray()
        val original=LedgerBackup.manifest(source)
        val bytes=LedgerBackup.encrypt(original,pass)
        val archive=LedgerBackup.decrypt(bytes,pass)
        assertEquals(7,archive.getInt("format"));assertEquals(snapshot(original),snapshot(archive))
        assertTrue(LedgerBackup.trial(app,archive).contains("2 条每日规则、5 条日期计划"))
        File(out,"plans-fiction.yybook").writeBytes(bytes);copy(source,"source.db")

        val receiving=app.ledger;receiving.initialize()
        app.plans.add(day,"本机同键",false)
        app.plans.add(day,"原库第二项",false)
        receiving.db.plans().claimReminder(PlanDao.ReminderReceipt().apply {itemId=1;minute=501})
        val before=LedgerBackup.manifest(receiving)
        val history=linkedMapOf(
            1 to "tests/fixtures/p4/p3-fiction.yybook",
            2 to "tests/fixtures/p4-money/batch1.yybook",
            3 to "tests/fixtures/qa-unit/android-p4-money/format3-fiction.yybook",
            4 to "tests/fixtures/qa-unit/android-p4-installments/format4-fiction.yybook",
            5 to "tests/fixtures/qa-unit/android-p4-files/format5-fiction.yybook"
        )
        for((format,path) in history) {
            val doc=LedgerBackup.decrypt(File("../../../"+path).readBytes(),pass)
            assertEquals(format,doc.getInt("format"))
            assertTrue(LedgerBackup.trial(app,doc).contains("保留本机计划"))
            LedgerBackup.restore(receiving,doc)
            assertEquals(snapshot(before),snapshot(LedgerBackup.manifest(receiving)))
            assertEquals(0,receiving.db.plans().generation())
        }
        LedgerBackup.restore(receiving,old6(before))
        assertEquals(snapshot(before),snapshot(LedgerBackup.manifest(receiving)))
        var recovery=ByteArray(0)
        LedgerBackup.confirmedRestore(receiving,archive) {doc->recovery=LedgerBackup.encrypt(doc,pass)}
        assertEquals(1,receiving.db.plans().generation())
        assertEquals(snapshot(before),snapshot(LedgerBackup.decrypt(recovery,pass)))
        assertEquals(snapshot(archive),snapshot(LedgerBackup.manifest(receiving)))
        // The v30 callback had no generation. Same ID/day/revision in the restored book.
        app.plans.completeFromWidget(1,day.toEpochDay(),0,0)
        assertEquals("PENDING",receiving.db.plans().onDay(day.toEpochDay()).first().state.name)
        File(out,"local-recovery-test-double.yybook").writeBytes(recovery)
        LedgerBackup.confirmedRestore(receiving,LedgerBackup.decrypt(recovery,pass)) { }
        assertEquals(2,receiving.db.plans().generation());assertEquals(snapshot(before),snapshot(LedgerBackup.manifest(receiving)))
        app.plans.completeFromWidget(1,day.toEpochDay(),0,1)
        assertEquals("PENDING",receiving.db.plans().onDay(day.toEpochDay()).first().state.name)
        val empty=JSONObject(archive.toString()).also { d->planKeys.forEach {d.put(it,org.json.JSONArray())} }
        LedgerBackup.restore(receiving,empty)
        assertEquals(3,receiving.db.plans().generation())
        assertTrue(planKeys.all {LedgerBackup.manifest(receiving).getJSONArray(it).length()==0})
        LedgerBackup.restore(receiving,archive)
        assertEquals(4,receiving.db.plans().generation())
        for(g in 0L..3L)app.plans.completeFromWidget(1,day.toEpochDay(),0,g)
        assertEquals(snapshot(archive),snapshot(LedgerBackup.manifest(receiving)))
        app.plans.catchUp(day.plusDays(3))
        val new=receiving.db.plans().onDay(day.plusDays(3).toEpochDay()).single()
        assertEquals(1L,new.ruleId);assertEquals("每日阅读",new.title)
        assertEquals(listOf(4L),receiving.db.plans().trash(0).map{it.id})
        app.plans.restore(4)
        val recovered=receiving.db.plans().onDay(day.toEpochDay()).single {it.id==4L}
        assertEquals("DONE",recovered.state.name);assertEquals(app.clock.millis(),recovered.completedAt)
        copy(receiving,"restored.db")
    }

    @Test fun historicalDatesAndSignedDeviceTimesRoundTrip()=onDisk {
        val app=RuntimeEnvironment.getApplication() as PlanReminderApp
        val s=app.ledger;s.initialize();val past=LocalDate.of(1899,12,31)
        val plans=Plans(s.db,{past}){-1L}
        plans.add(past,"早期日期",false);plans.complete(1,true);plans.delete(1)
        val doc=LedgerBackup.manifest(s)
        LedgerBackup.trial(app,doc);LedgerBackup.restore(s,doc)
        val item=s.db.plans().trash(Long.MIN_VALUE).single()
        assertEquals(past.toEpochDay(),item.day);assertEquals(-1L,item.completedAt);assertEquals(-1L,item.deletedAt)
    }

    @Test fun invalidRowsAndFailedRecoveryPointRollBack()=onDisk {
        val app=RuntimeEnvironment.getApplication() as PlanReminderApp
        val s=app.ledger;s.initialize();app.plans.add(day,"原记录",true,LocalTime.NOON)
        val good=LedgerBackup.manifest(s)
        val expected=snapshot(good)
        fun stable(){assertEquals(expected,snapshot(LedgerBackup.manifest(s)));assertEquals(0,s.db.plans().generation())}
        val corruptions=listOf<(JSONObject)->Unit>(
            {it.getJSONArray("planItems").getJSONObject(0).put("reminderMinute","720")},
            {it.getJSONArray("planItems").getJSONObject(0).put("reminderMinute",1440)},
            {it.getJSONArray("planItems").getJSONObject(0).put("day",Long.MAX_VALUE)},
            {it.getJSONArray("planItems").getJSONObject(0).put("revision",-1)},
            {it.getJSONArray("planItems").getJSONObject(0).put("state","DONE")},
            {it.getJSONArray("planItems").getJSONObject(0).put("state","OPEN")},
            {it.getJSONArray("planItems").getJSONObject(0).put("title",true)},
            {it.getJSONArray("planItems").getJSONObject(0).put("deletedAt",false)},
            {it.getJSONArray("planRules").getJSONObject(0).put("active",2)},
            {it.getJSONArray("planRules").getJSONObject(0).put("startDay",day.plusDays(1).toEpochDay())},
            {it.getJSONArray("planItems").getJSONObject(0).put("ruleId",400)},
            {it.getJSONArray("planReminderReceipts").put(JSONObject().put("itemId",999).put("minute",0))},
            {it.getJSONArray("planItems").put(it.getJSONArray("planItems").getJSONObject(0))},
            {it.getJSONArray("planItems").getJSONObject(0).remove("completedAt")},
            {it.put("format",6)},
            {it.remove("planItems")}
        )
        for(corrupt in corruptions) {
            val doc=JSONObject(good.toString());corrupt(doc)
            assertNotNull(runCatching {LedgerBackup.trial(app,doc)}.exceptionOrNull())
            assertNotNull(runCatching {LedgerBackup.restore(s,doc)}.exceptionOrNull());stable()
        }
        assertThrows(IOException::class.java){LedgerBackup.confirmedRestore(s,good){throw IOException("还原点写入失败")}}
        stable()
        s.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER block_generation BEFORE INSERT ON plan_store_generation BEGIN SELECT RAISE(ABORT,'fixture'); END")
        assertThrows(SQLiteException::class.java){LedgerBackup.confirmedRestore(s,good){assertEquals(expected,snapshot(it))}}
        stable();copy(s,"rollback.db")
    }
}

class PlanBackupDocuments:ContentProvider(){
    override fun onCreate()=true
    override fun getType(uri:Uri)="application/octet-stream"
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor?=null
    override fun insert(uri:Uri,values:ContentValues?):Uri?=null
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=0
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=0
    override fun openFile(uri:Uri,mode:String)=ParcelFileDescriptor.open(File(out,"compose-export.yybook"),ParcelFileDescriptor.parseMode(mode))
}

@RunWith(RobolectricTestRunner::class)
@Config(application=PlanReminderApp::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlanBackupFormTest:FileUiActions() {
    @Test fun exportPreviewAndCancelInCompose() {
        val app=RuntimeEnvironment.getApplication() as PlanReminderApp
        Robolectric.setupContentProvider(PlanBackupDocuments::class.java,"fixture.planbackup")
        val password=java.util.UUID.randomUUID().toString()
        val trace=StringBuilder()
        fun mark(label:String){trace.appendLine(label)}
        fun awaitLabel(label:String){ui.waitUntil(30_000){ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()}}
        ActivityScenario.launch(MainActivity::class.java).use {scene ->
            awaitLabel("我的");onDisk {app.plans.add(day,"导出时的计划",false)}
            tab("我的");ui.onNodeWithText("加密备份迁移").performScrollTo().performClick();awaitLabel("导出加密备份")
            fun choose(label:String,action:String) {
                val restoring = action == Intent.ACTION_OPEN_DOCUMENT
                ui.onNodeWithText(if (restoring) "恢复与迁移" else "加密导出").performScrollTo().performClick()
                input(if (restoring) "输入该备份的独立密码（至少 8 位）" else "独立备份密码（至少 8 位）",password)
                ui.onNodeWithText(label).performScrollTo().performClick()
                ui.waitUntil(30_000) {
                    var ready = false
                    scene.onActivity {
                        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                        ready = Shadows.shadowOf(it).peekNextStartedActivityForResult() != null
                    }
                    ready
                }
                scene.onActivity {activity->
                    val shadow=Shadows.shadowOf(activity);val request=shadow.nextStartedActivityForResult.intent
                    assertEquals(action,request.action)
                    shadow.receiveResult(request,Activity.RESULT_OK,Intent().setData(Uri.parse("content://fixture.planbackup/document")))
                }
            }
            choose("导出加密备份",Intent.ACTION_CREATE_DOCUMENT);awaitLabel("加密备份已导出")
            onDisk {app.plans.editItem(1,"保存后的本机计划",null)}
            choose("选择备份并试恢复",Intent.ACTION_OPEN_DOCUMENT)
            awaitLabel("试恢复通过");awaitLabel("将替换本机计划");mark("计划替换范围与二次确认")
            assertEquals("保存后的本机计划",onDisk {app.ledger.db.plans().onDay(day.toEpochDay()).single().title})
            ui.onNodeWithText("取消恢复").performScrollTo().performClick();awaitLabel("已取消恢复")
            choose("选择备份并试恢复",Intent.ACTION_OPEN_DOCUMENT)
            awaitLabel("试恢复通过")
            ui.onNodeWithText("确认恢复所选模块").performScrollTo().performClick()
            // Host has no platform AndroidKeyStore. The operation must stop before replacing local rows.
            awaitLabel("操作未完成");mark("主机无系统还原密钥，确认仍未覆盖")
            assertEquals("保存后的本机计划",onDisk {app.ledger.db.plans().onDay(day.toEpochDay()).single().title})
            assertEquals(0,onDisk {app.ledger.db.plans().generation()})
            assertEquals("导出时的计划",LedgerBackup.decrypt(File(out,"compose-export.yybook").readBytes(),password.toCharArray())
                .getJSONObject("modules").getJSONObject("plans").getJSONArray("planItems").getJSONObject(0).getString("title"))
        }
        onDisk {copy(app.ledger,"compose.db")}
        File(out,"compose.txt").writeText(trace.toString())
    }
}
