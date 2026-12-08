package local.youyu.xiaozhang.store

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import local.youyu.xiaozhang.store.PlanDao.State

val MIGRATION_16_17 = object : Migration(16,17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE plan_rules (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, startDay INTEGER NOT NULL, title TEXT NOT NULL, reminderMinute INTEGER, active INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE plan_items (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, ruleId INTEGER, day INTEGER NOT NULL, title TEXT NOT NULL, reminderMinute INTEGER, state TEXT NOT NULL, completedAt INTEGER, deletedAt INTEGER, FOREIGN KEY(ruleId) REFERENCES plan_rules(id) ON UPDATE NO ACTION ON DELETE NO ACTION)")
        db.execSQL("CREATE UNIQUE INDEX index_plan_items_ruleId_day ON plan_items(ruleId,day)")
        db.execSQL("CREATE INDEX index_plan_items_day ON plan_items(day)")
    }
}

val MIGRATION_17_18 = object : Migration(17,18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE plan_reminder_receipts (itemId INTEGER NOT NULL, minute INTEGER NOT NULL, PRIMARY KEY(itemId,minute), FOREIGN KEY(itemId) REFERENCES plan_items(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
    }
}

val MIGRATION_18_19 = object : Migration(18,19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE plan_items ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_19_20 = object : Migration(19,20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE plan_store_generation (id INTEGER NOT NULL, generation INTEGER NOT NULL, PRIMARY KEY(id))")
    }
}

class Plans(private val db: LedgerDb, private val localDay: () -> LocalDate,
            private val afterChange: () -> Unit = {}, private val now: () -> Long) {
    private val dao = db.plans()
    private val trashRefresh = MutableStateFlow(0L)

    fun add(date: LocalDate, text: String, daily: Boolean, reminder: LocalTime? = null) {
        val title=planTitle(text)
        val day=date.toEpochDay()
        val minute=reminder?.let { it.hour*60+it.minute }
        db.runInTransaction {
            val rule = if (daily) dao.addRule(PlanDao.Rule().also { it.startDay=day; it.title=title; it.reminderMinute=minute }) else null
            dao.addItem(PlanDao.Item().also { it.ruleId=rule; it.day=day; it.title=title; it.reminderMinute=minute })
        }
        afterChange()
    }

    fun ensure(date: LocalDate) = dao.ensureDay(date.toEpochDay())
    private fun planTitle(text:String) = text.trim().also { require(it.isNotEmpty()) { "请填写计划标题" } }

    private fun fillMissing(today:Long) {
        for (gap in dao.gaps(today)) for (day in gap.firstDay..gap.lastDay) {
            dao.addItem(PlanDao.Item().also {
                it.day=day; it.ruleId=gap.ruleId; it.title=gap.title; it.reminderMinute=gap.reminderMinute
            })
        }
    }
    fun catchUp(today:LocalDate) = db.runInTransaction { fillMissing(today.toEpochDay()) }
    fun agenda(today:LocalDate) = db.invalidationTracker.createFlow("plan_items").map { dao.agenda(today.toEpochDay()) }.flowOn(Dispatchers.IO)
    fun activeRule(id:Long) = requireNotNull(dao.activeRule(id)) { "这项每日规则已经停止" }
    fun editItem(id:Long,text:String,reminder:LocalTime?) {
        require(dao.editItem(id,planTitle(text),reminder?.toSecondOfDay()?.div(60))==1) { "这项计划已取消或删除" }
        afterChange()
    }
    fun editRule(id:Long,today:LocalDate,text:String,reminder:LocalTime?) {
        val title=planTitle(text)
        val minute=reminder?.toSecondOfDay()?.div(60)
        db.runInTransaction {
            fillMissing(today.toEpochDay())
            require(dao.editRule(id,title,minute)==1) { "这项每日规则已经停止" }
            dao.editPending(id,today.toEpochDay(),title,minute)
        }
        afterChange()
    }
    fun items(date: LocalDate) = db.invalidationTracker.createFlow("plan_items").map { dao.onDay(date.toEpochDay()) }.flowOn(Dispatchers.IO)
    fun markedDays(month: YearMonth) = db.invalidationTracker.createFlow("plan_items","plan_rules").map {
        // Include the adjacent week shown by both the month grid and the date wheel.
        dao.markedDays(month.atDay(1).minusDays(6).toEpochDay(),month.atEndOfMonth().plusDays(6).toEpochDay()).toSet()
    }.flowOn(Dispatchers.IO)
    fun trash() = db.invalidationTracker.createFlow("plan_items").combine(trashRefresh) { _, _ ->
        dao.trash(now()-RECYCLE_MS)
    }.flowOn(Dispatchers.IO)
    fun deletedPlans() = db.invalidationTracker.createFlow("plan_items","plan_store_generation").combine(trashRefresh) { _, _ ->
        dao.allDeleted()
    }.flowOn(Dispatchers.IO)
    fun purge(selection: List<PlanDao.WidgetItem>, expiredOnly: Boolean) {
        db.runInTransaction {
            val generation=dao.generation()
            val cutoff=now()-RECYCLE_MS
            for(item in selection) {
                require(item.generation==generation) { "计划已被恢复替换，请重新核对" }
                val at=requireNotNull(item.deletedAt)
                require(!expiredOnly || at<cutoff) { "这项计划仍在恢复期内" }
                val count=if(item.ruleId==null) dao.purgeSingle(item.id,item.revision,at)
                    else dao.clearDailyOccurrence(item.id,item.revision,at)
                require(count==1) { "计划状态已变化，请重新核对" }
                if(item.ruleId!=null) dao.clearReceipts(item.id)
            }
        }
        afterChange()
    }
    fun rules() = db.invalidationTracker.createFlow("plan_rules").map { dao.activeRules() }.flowOn(Dispatchers.IO)
    fun stop(id: Long) {
        db.runInTransaction {
            fillMissing(localDay().toEpochDay())
            dao.stop(id)
        }
        afterChange()
    }

    fun complete(id: Long, done: Boolean) {
        val from=if (done) State.PENDING else State.DONE
        val to=if (done) State.DONE else State.PENDING
        if (dao.transition(id,from,to,if (done) now() else null)>0) afterChange()
    }
    fun completeFromWidget(id: Long, day: Long, revision: Long, generation: Long) {
        if (dao.completeFromWidget(id,day,revision,generation,localDay().toEpochDay(),now())>0) afterChange()
    }
    fun cancel(id: Long) { if(dao.transition(id,State.PENDING,State.CANCELLED,null)>0) afterChange() }
    fun delete(id: Long) { if(dao.recycle(id,now())>0) afterChange() }
    fun restore(id: Long) = restored(dao.restore(id,now()-RECYCLE_MS))
    fun restore(item: PlanDao.WidgetItem) = restored(dao.restoreSeen(item.id,item.revision,requireNotNull(item.deletedAt),now()-RECYCLE_MS,item.generation))
    private fun restored(count: Int) {
        if (count==0) {
            trashRefresh.update { it+1 }
            throw IllegalArgumentException("计划已恢复或已超过 30 天恢复期")
        }
        afterChange()
    }
}
