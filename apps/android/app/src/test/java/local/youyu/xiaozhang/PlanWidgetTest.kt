package local.youyu.xiaozhang

import android.app.AlarmManager
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import android.os.Parcel
import android.view.View
import android.widget.ListView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import local.youyu.xiaozhang.platform.*
import local.youyu.xiaozhang.store.Ledger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowAppWidgetManager

/** A launcher receives the parcel on a different main thread from the provider worker. */
@Implements(AppWidgetManager::class)
class WidgetHostCapture : ShadowAppWidgetManager() {
    companion object { val parcels=ConcurrentHashMap<Int,RemoteViews>() }
    @Implementation override fun updateAppWidget(id:Int, views:RemoteViews) {
        val p=Parcel.obtain()
        try { views.writeToParcel(p,0);p.setDataPosition(0);parcels[id]=RemoteViews.CREATOR.createFromParcel(p) }
        finally { p.recycle() }
    }
}

private val widgetOutput get() = File("build/reports/p6-widget-implementation").apply {mkdirs()}

private class WidgetHost(val app:PlanReminderApp) {
    val id=47
    private val provider=ComponentName(app,PlanWidgetProvider::class.java)
    init {
        val info=AppWidgetProviderInfo().also {it.provider=provider;it.initialLayout=R.layout.plan_widget}
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(id,info)
    }
    fun send(intent: Intent) {
        val done=CountDownLatch(1)
        PlanWidgets.receive(app,intent,done::countDown)
        assertTrue(done.await(15,TimeUnit.SECONDS))
    }
    fun inflate():View {
        val parent=AppWidgetHostView(app)
        val root=requireNotNull(WidgetHostCapture.parcels[id]).apply(app,parent)
        parent.addView(root)
        return root
    }
    fun list()=inflate().findViewById<ListView>(R.id.plan_widget_list)
    fun ids():List<Long> {
        val a=list().adapter
        return (0 until a.count).map {a.getItemId(it)}
    }
    fun addIntent():Intent {
        assertTrue(inflate().findViewById<View>(R.id.plan_widget_add).performClick())
        return requireNotNull(shadowOf(app).nextStartedActivity).also {
            assertEquals(MainActivity::class.java.name,it.component?.className);assertEquals(PlanWidgets.ADD,it.action)
            assertTrue(it.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        }
    }
    fun click(position:Int):Intent {
        val list=list()
        val adapter=list.adapter
        // Android's ListView supplies its RemoteViewsFrameLayout as the clicked child.
        val child=adapter.getView(position,null,list)
        list.layout(0,0,600,700)
        list.performItemClick(list.getChildAt(position) ?: child,position,adapter.getItemId(position))
        return shadowOf(app).broadcastIntents.last {it.action==PlanWidgets.COMPLETE}
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=PlanReminderApp::class,shadows=[WidgetHostCapture::class])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class PlanWidgetSystemTest {
    @Test fun fullLauncherListSharesDatesAndRejectsSpentRows() {
        val app=RuntimeEnvironment.getApplication() as PlanReminderApp
        val day=LocalDate.now(app.clock)
        onDisk {
            app.plans.add(day.minusDays(2),"同名",true)
            app.plans.add(day,"同名",false)
            app.plans.add(day.plusDays(1),"明日单日",false)
        }
        val host=WidgetHost(app)
        host.send(Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE))
        assertEquals(listOf(1L,4L,2L,5L),host.ids())
        val list=host.list()
        val lines=(0 until list.count).map {n ->
            val row=list.adapter.getView(n,null,list)
            row.findViewById<TextView>(R.id.plan_widget_title).text.toString()+" · "+row.findViewById<TextView>(R.id.plan_widget_date).text
        }
        assertTrue(lines.first().contains("过去未完成 · 2026-11-14"));assertTrue(lines.last().contains("今天 · 2026-11-16"))
        val click=host.click(1)
        assertEquals(4,click.getLongExtra(PlanWidgets.ID,-1));assertEquals(day.minusDays(1).toEpochDay(),click.getLongExtra(PlanWidgets.DAY,-1))
        host.send(click)
        val dao=app.ledger.db.plans()
        val row=onDisk {dao.onDay(day.minusDays(1).toEpochDay()).single()}
        assertEquals("DONE",row.state.name);assertEquals(1,row.revision)
        app.instant=app.instant.plusSeconds(1)
        host.send(click)
        assertEquals(row.completedAt,onDisk {dao.onDay(row.day).single().completedAt})
        onDisk {app.plans.complete(row.id,false)}
        host.send(click)
        assertEquals("PENDING",onDisk {dao.onDay(row.day).single().state.name})
        assertEquals(2,onDisk {dao.onDay(row.day).single().revision})
        val stale=host.click(1)
        onDisk {app.plans.delete(4);app.plans.restore(4)}
        host.send(stale)
        assertEquals("PENDING",onDisk {dao.onDay(row.day).single().state.name})
        val alarms=shadowOf(app.getSystemService(AlarmManager::class.java))
        fun alarm()=alarms.scheduledAlarms.single {shadowOf(it.operation).savedIntent.action==PlanWidgets.REFRESH}.triggerAtTime
        assertEquals(Instant.parse("2026-11-16T16:00:00Z").toEpochMilli(),alarm())
        app.zone=ZoneId.of("Asia/Tokyo")
        host.send(Intent(Intent.ACTION_TIMEZONE_CHANGED))
        assertEquals(Instant.parse("2026-11-16T15:00:00Z").toEpochMilli(),alarm())
        app.instant=Instant.parse("2026-11-16T15:02:00Z")
        host.send(Intent(PlanWidgets.REFRESH))
        assertEquals(listOf(1L,4L,2L,5L,3L,6L),host.ids())
        host.send(Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(listOf(1L,4L,2L,5L,3L,6L),host.ids())
        val legacy=Robolectric.buildService(PlanWidgetService::class.java).create().get().onGetViewFactory(
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,host.id))
        onDisk {legacy.onDataSetChanged()}
        assertEquals(host.ids(),(0 until legacy.count).map(legacy::getItemId))
        File(widgetOutput,"rows.txt").writeText(lines.joinToString("\n")+"\n东京跨日后 ID "+host.ids())
        onDisk {
            val db=app.ledger.db;val path=File(requireNotNull(db.openHelper.writableDatabase.path));db.close()
            path.copyTo(File(widgetOutput,"system.db"),true)
        }
    }

    @Test fun allPagesReachableWithoutHugeRemoteViews() {
        val app=RuntimeEnvironment.getApplication() as PlanReminderApp
        val day=LocalDate.now(app.clock)
        onDisk {repeat(29){app.plans.add(day,"第${it+1}项",false)}}
        val host=WidgetHost(app);host.send(Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE))
        assertEquals((1L..25L).toList(),host.ids())
        assertTrue(host.inflate().findViewById<View>(R.id.plan_widget_next).performClick())
        host.send(shadowOf(app).broadcastIntents.last {it.action==PlanWidgets.PAGE})
        assertEquals((26L..29L).toList(),host.ids())
        onDisk {for(id in 26L..29L) app.plans.complete(id,true)}
        host.send(Intent(PlanWidgets.REFRESH))
        assertEquals((1L..25L).toList(),host.ids())
    }

    @Test fun migrateArchivedV29AndReadRevisionZero() {
        val app=RuntimeEnvironment.getApplication() as PlanReminderApp
        val old=File("../../../tests/fixtures/qa-unit/android-p6-final/P6-06-R01/system.db")
        val migrated=app.getDatabasePath("widget-upgrade.db")
        old.copyTo(migrated,true)
        onDisk {
            val db=Ledger.open(app,"widget-upgrade.db")
            assertEquals(EXPECTED_LEDGER_VERSION,db.openHelper.readableDatabase.version)
            db.openHelper.readableDatabase.query("SELECT count(*),max(revision),min(revision) FROM plan_items").use {c->
                assertTrue(c.moveToFirst());assertTrue(c.getLong(0)>0);assertEquals(0L,c.getLong(1));assertEquals(0L,c.getLong(2))
            }
            db.close();migrated.copyTo(File(widgetOutput,"upgrade.db"),true)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=PlanReminderApp::class,shadows=[WidgetHostCapture::class],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlanWidgetPageTest : FileUiActions() {
    @Test fun coldAndWarmWidgetAddUseRealFormAndUpdatesFlowBothWays() {
        val app=RuntimeEnvironment.getApplication() as PlanReminderApp
        val host=WidgetHost(app);host.send(Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE))
        val trace=StringBuilder()
        fun mark(label:String) {trace.appendLine(label);trace.appendLine(ui.onAllNodes(isRoot()).printToString(maxDepth=50))}
        fun tap(label:String){waitFor(label);ui.onNodeWithText(label).performScrollTo().performClick()}
        ActivityScenario.launch<MainActivity>(host.addIntent()).use {scene ->
            waitFor("计划标题");mark("冷启新增");input("计划标题","未保存");tap("返回");waitFor("当天没有计划")
            assertTrue(host.ids().isEmpty());tab("我的");waitFor("账本管理")
            scene.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it,host.addIntent()) }
            waitFor("计划标题");input("计划标题","卡片取书");scene.recreate();waitFor("卡片取书");tap("保存计划")
            waitFor("卡片取书");waitFor("单日 · 不提醒 · 待办")
            ui.waitUntil(15000){shadowOf(Looper.getMainLooper()).idle();host.ids()==listOf(1L)}
            host.send(host.click(0));waitFor("单日 · 不提醒 · 已完成");mark("卡片勾选后页面更新")
            assertTrue(host.ids().isEmpty())
            ui.onNodeWithContentDescription("撤回完成：卡片取书").performScrollTo().performClick()
            waitFor("单日 · 不提醒 · 待办")
            ui.waitUntil(15000){shadowOf(Looper.getMainLooper()).idle();host.ids()==listOf(1L)}
            mark("应用撤回完成后卡片再次出现原 ID")
        }
        File(widgetOutput,"compose.txt").writeText(trace.toString())
        onDisk {
            val db=app.ledger.db;val f=File(requireNotNull(db.openHelper.writableDatabase.path));db.close()
            f.copyTo(File(widgetOutput,"page.db"),true)
        }
    }
}