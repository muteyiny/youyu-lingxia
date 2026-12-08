package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import kotlinx.coroutines.*
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import java.time.*

class CalendarTestApplication : YouyuApplication() {
    val phase=System.getProperty("youyu.plan.phase")
    override val clock: Clock = Clock.fixed(Instant.parse(if (phase=="create") "2026-11-16T04:00:00Z" else "2026-11-17T04:00:00Z"),ZoneId.of("Asia/Shanghai"))
    override fun getDatabasePath(name:String)=File(filesDir,name)
}

@RunWith(RobolectricTestRunner::class)
@Config(application=CalendarTestApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlanJourneyTest : FileUiActions() {
    private val app get()=RuntimeEnvironment.getApplication() as CalendarTestApplication
    private val out=File(requireNotNull(System.getProperty("youyu.plan.dir")))
    private val trace=StringBuilder()
    private fun <T> LedgerDb.useDb(block:(LedgerDb)->T):T = try {block(this)} finally {close()}
    private fun mark(label:String) {
        trace.appendLine(label)
        val roots=ui.onAllNodes(isRoot())
        roots.fetchSemanticsNodes().indices.forEach { trace.appendLine(roots[it].printToString(maxDepth=60)) }
    }
    private fun tap(label:String) { waitFor(label); ui.onNodeWithText(label).performScrollTo().performClick() }
    private fun pick(day:Int) { ui.onNodeWithContentDescription("2026-11-%02d".format(day)).performScrollTo().performClick(); waitFor("11 月 $day 日 · 当日计划") }
    private fun toggle(title:String,done:Boolean) {
        val before=(if(done) "完成：" else "撤回完成：")+title
        val after=(if(done) "撤回完成：" else "完成：")+title
        ui.waitUntil(15000){ui.onAllNodesWithContentDescription(before).fetchSemanticsNodes().size==1}
        ui.onNodeWithContentDescription(before).performScrollTo().performClick()
        ui.waitUntil(15000){ui.onAllNodesWithContentDescription(after).fetchSemanticsNodes().size==1}
    }
    private fun add(title:String,daily:Boolean) {
        tap("在这一天新增计划"); waitFor("计划标题"); if(daily) tab("每日")
        tap("提醒 · 不提醒"); tap("不提醒"); input("计划标题",title); tap("保存计划"); waitFor("在这一天新增计划"); waitFor(title)
    }
    private fun create() {
        waitFor("今天是 11 月 16 日"); pick(18); add("到馆还书",false)
        ui.onNodeWithText("今天是 11 月 16 日").assertExists(); mark("今天 16 日，在选中的 18 日新增单日计划")
        pick(16)
        add("阅读",true); add("取书",false); toggle("阅读",true); toggle("取书",true)
        mark("16 日两个独立条目均完成")
        pick(1); waitFor("当天没有计划"); ui.onNodeWithText("今天是 11 月 16 日").assertExists(); mark("1 日空，真实今天仍是 16 日")
        ui.onNodeWithContentDescription("上个月").performScrollTo().performClick(); waitFor("2026 年 10 月")
        ui.onNodeWithContentDescription("下个月").performScrollTo().performClick(); waitFor("11 月 1 日 · 当日计划")
        tap("今天"); waitFor("阅读")
    }
    private fun deleteDay() {
        waitFor("今天是 11 月 17 日"); waitFor("阅读"); ui.onNodeWithText("每日 · 不提醒 · 待办").assertExists()
        toggle("阅读",true); toggle("阅读",false); tap("取消当天待办"); tap("确认"); waitFor("当天没有计划")
        pick(16); waitFor("取书"); ui.onNodeWithContentDescription("撤回完成：取书").assertExists(); mark("隔天回看 16 日，原完成保留")
        ui.onNodeWithContentDescription("删除：取书").performScrollTo().performClick()
        tap("确认"); ui.waitUntil(15000){ui.onAllNodesWithText("取书").fetchSemanticsNodes().isEmpty()}
        pick(17); waitFor("当天没有计划"); mark("取消后再次进入 17 日仍空")
    }
    private fun restore() {
        waitFor("当天没有计划"); tab("我的"); tap("最近删除"); waitFor("取书"); mark("重开后回收站保留原标题、日期和完成状态")
        tap("恢复计划"); waitFor("没有可恢复的计划"); button("关闭"); tab("计划"); waitFor("当天没有计划")
        pick(16); waitFor("取书"); ui.onNodeWithContentDescription("撤回完成：取书").assertExists(); mark("取书原日期恢复")
        pick(17); waitFor("当天没有计划"); mark("恢复其他计划后，17 日仍空")
    }
    @Test fun fromBottomTabToClosedDatabase() {
        val file=app.getDatabasePath("personal-ledger.db")
        val phase=app.phase
        when(phase) {
            "create" -> migrationAndWindow()
            "delete" -> File(out,"create.db").copyTo(file)
            "restore" -> File(out,"delete.db").copyTo(file)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("你好，"); tab("计划")
            when(phase) { "create" -> create(); "delete" -> deleteDay(); "restore" -> restore() }
        }
        runBlocking(Dispatchers.IO) {
            app.ledger.db.close()
            Ledger.open(app).useDb { reopened -> assertEquals(EXPECTED_LEDGER_VERSION,reopened.openHelper.readableDatabase.version) }
            file.copyTo(File(out,"$phase.db"))
        }
        File(out,"$phase-ui.txt").writeText(trace.toString())
    }

    private fun migrationAndWindow() = runBlocking(Dispatchers.IO) {
        val old=File("../../../tests/fixtures/qa-unit/android-p5-diagnostics/review-r02/primary/ui.db")
        old.copyTo(app.getDatabasePath("upgrade.db"))
        Ledger.open(app,"upgrade.db").useDb { db ->
            assertEquals(EXPECTED_LEDGER_VERSION,db.openHelper.readableDatabase.version)
            val view=Ledger(db).view()
            assertEquals(5,view.entries.size); assertEquals(8770L,view.balances.values.single())
        }
        app.getDatabasePath("upgrade.db").copyTo(File(out,"upgrade.db"))
        Ledger.open(app,"boundary.db").useDb { db ->
            val day=LocalDate.of(2026,11,16); var at=app.clock.millis(); val plans=Plans(db,{day}){at}; val dao=db.plans()
            plans.add(day,"每日窗口",true); val original=dao.onDay(day.toEpochDay()).single(); plans.complete(original.id,true); plans.delete(original.id)
            plans.ensure(day); assertTrue(dao.onDay(day.toEpochDay()).isEmpty()); at+=RECYCLE_MS
            plans.restore(original.id); assertEquals(PlanDao.State.DONE,dao.onDay(day.toEpochDay()).single().state)
            plans.delete(original.id); at+=RECYCLE_MS+1; assertThrows(IllegalArgumentException::class.java){plans.restore(original.id)}
            plans.ensure(day); assertTrue(dao.onDay(day.toEpochDay()).isEmpty()); assertTrue(dao.trash(at-RECYCLE_MS).isEmpty())
            val rule=requireNotNull(original.ruleId); plans.stop(rule); plans.ensure(day.plusDays(1)); assertTrue(dao.onDay(day.plusDays(1).toEpochDay()).isEmpty())
        }
        app.getDatabasePath("boundary.db").copyTo(File(out,"boundary.db"))
    }
}
