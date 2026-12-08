package local.youyu.xiaozhang.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.time.LocalDate
import java.util.concurrent.Executors
import local.youyu.xiaozhang.MainActivity
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.PlanDao

object PlanWidgets {
    const val ADD = "local.youyu.xiaozhang.PLAN_WIDGET_ADD"
    const val COMPLETE = "local.youyu.xiaozhang.PLAN_WIDGET_COMPLETE"
    const val REFRESH = "local.youyu.xiaozhang.PLAN_WIDGET_REFRESH"
    const val PAGE = "local.youyu.xiaozhang.PLAN_WIDGET_PAGE"
    const val ID = "item_id"
    const val DAY = "item_day"
    const val REVISION = "item_revision"
    const val GENERATION = "item_generation"
    private const val SIZE = 25
    private val worker = Executors.newSingleThreadExecutor()
    private fun ids(ctx: Context) = AppWidgetManager.getInstance(ctx)
        .getAppWidgetIds(ComponentName(ctx,PlanWidgetProvider::class.java))
    private fun broadcast(ctx: Context, action: String) = Intent(ctx,PlanWidgetProvider::class.java).setAction(action)
    private fun pages(ctx: Context) = ctx.getSharedPreferences("plan-widget-pages",Context.MODE_PRIVATE)
    private fun add(ctx: Context): PendingIntent = PendingIntent.getActivity(ctx,0,
        Intent(ctx,MainActivity::class.java).setAction(ADD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
    private fun alarm(ctx: Context) = PendingIntent.getBroadcast(ctx,0,broadcast(ctx,REFRESH),PendingIntent.FLAG_IMMUTABLE)

    fun afterChange(app: YouyuApplication) {
        if (ids(app).isNotEmpty()) app.sendBroadcast(broadcast(app,REFRESH))
    }

    internal fun receive(ctx: Context, intent: Intent, finish: () -> Unit) {
        val app = ctx.applicationContext as YouyuApplication
        worker.execute {
            try {
                val active = ids(app)
                val alarms = app.getSystemService(AlarmManager::class.java)
                val prefs = pages(app)
                if (intent.action == AppWidgetManager.ACTION_APPWIDGET_DELETED) {
                    val edit = prefs.edit()
                    intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS)?.forEach { edit.remove(it.toString()) }
                    edit.apply()
                }
                if (active.isEmpty()) {
                    alarms.cancel(alarm(app))
                    return@execute
                }
                val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,AppWidgetManager.INVALID_APPWIDGET_ID)
                when (intent.action) {
                    COMPLETE -> if (widgetId in active) app.plans.completeFromWidget(
                        intent.getLongExtra(ID,-1),intent.getLongExtra(DAY,Long.MIN_VALUE),intent.getLongExtra(REVISION,-1),
                        intent.getLongExtra(GENERATION,0))
                    PAGE -> if (widgetId in active) prefs.edit().putInt(widgetId.toString(),intent.getIntExtra("page",0)).apply()
                }
                val today = LocalDate.now(app.clock)
                val midnight = today.plusDays(1).atStartOfDay(app.clock.zone).toInstant().toEpochMilli()
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,midnight,alarm(app))
                val items = pending(app,today)
                val manager = AppWidgetManager.getInstance(app)
                for (id in active) {
                    val page = pageFor(app,id,items.size)
                    if (page != prefs.getInt(id.toString(),0)) prefs.edit().putInt(id.toString(),page).apply()
                    manager.updateAppWidget(id,views(app,id,items,today,page))
                }
                if (Build.VERSION.SDK_INT < 31) {
                    @Suppress("DEPRECATION")
                    manager.notifyAppWidgetViewDataChanged(active,R.id.plan_widget_list)
                }
            } catch (e: SQLiteException) {
                val error = RemoteViews(app.packageName,R.layout.plan_widget).apply {
                    setViewVisibility(R.id.plan_widget_list,View.GONE)
                    setViewVisibility(R.id.plan_widget_empty,View.VISIBLE)
                    setTextViewText(R.id.plan_widget_empty,"计划未同步，轻点重试")
                    setOnClickPendingIntent(R.id.plan_widget_empty,alarm(app))
                    setOnClickPendingIntent(R.id.plan_widget_add,add(app))
                }
                AppWidgetManager.getInstance(app).updateAppWidget(ids(app),error)
            } finally { finish() }
        }
    }

    internal fun pending(app: YouyuApplication, today: LocalDate): List<PlanDao.WidgetItem> {
        app.plans.catchUp(today)
        return app.ledger.db.plans().widgetItems(today.toEpochDay())
    }
    private fun lastPage(count: Int) = (count-1).coerceAtLeast(0)/SIZE
    internal fun pageFor(ctx: Context,id: Int,count: Int) =
        pages(ctx).getInt(id.toString(),0).coerceIn(0,lastPage(count))
    internal fun slice(items: List<PlanDao.WidgetItem>,page: Int): List<PlanDao.WidgetItem> = items.drop(page*SIZE).take(SIZE)

    internal fun row(ctx: Context,item: PlanDao.WidgetItem,today: LocalDate) = RemoteViews(ctx.packageName,R.layout.plan_widget_item).apply {
        val title = item.title.take(160)
        val date = (if (item.day == today.toEpochDay()) "今天 · " else "过去未完成 · ") + LocalDate.ofEpochDay(item.day)
        setTextViewText(R.id.plan_widget_title,title)
        setTextViewText(R.id.plan_widget_date,date)
        setContentDescription(R.id.plan_widget_row,"完成：$title，$date")
        setOnClickFillInIntent(R.id.plan_widget_row,Intent().putExtra(ID,item.id).putExtra(DAY,item.day)
            .putExtra(REVISION,item.revision).putExtra(GENERATION,item.generation))
    }

    private fun pageLink(ctx: Context,id: Int,page: Int) = PendingIntent.getBroadcast(ctx,0,broadcast(ctx,PAGE)
        .setData(Uri.parse("youyu://plans/widget/$id/page/$page")).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id)
        .putExtra("page",page),PendingIntent.FLAG_IMMUTABLE)

    internal fun views(ctx: Context,id: Int,items: List<PlanDao.WidgetItem>,today: LocalDate,page: Int) =
        RemoteViews(ctx.packageName,R.layout.plan_widget).apply {
            setOnClickPendingIntent(R.id.plan_widget_add,add(ctx))
            val template = broadcast(ctx,COMPLETE).setData(Uri.parse("youyu://plans/widget/$id"))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id)
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            setPendingIntentTemplate(R.id.plan_widget_list,PendingIntent.getBroadcast(ctx,0,template,mutable))
            setEmptyView(R.id.plan_widget_list,R.id.plan_widget_empty)
            if (Build.VERSION.SDK_INT >= 31) {
                val collection = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
                for (item in slice(items,page)) collection.addItem(item.id,row(ctx,item,today))
                setRemoteAdapter(R.id.plan_widget_list,collection.build())
            } else {
                val service = Intent(ctx,PlanWidgetService::class.java).setData(Uri.parse("youyu://plans/widget/$id"))
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id)
                @Suppress("DEPRECATION")
                setRemoteAdapter(R.id.plan_widget_list,service)
            }
            val last = lastPage(items.size)
            setViewVisibility(R.id.plan_widget_pages,if (last>0) View.VISIBLE else View.GONE)
            if (last>0) {
                setTextViewText(R.id.plan_widget_page,"${page+1} / ${last+1}")
                setViewVisibility(R.id.plan_widget_previous,if (page>0) View.VISIBLE else View.INVISIBLE)
                setViewVisibility(R.id.plan_widget_next,if (page<last) View.VISIBLE else View.INVISIBLE)
                if (page>0) setOnClickPendingIntent(R.id.plan_widget_previous,pageLink(ctx,id,page-1))
                if (page<last) setOnClickPendingIntent(R.id.plan_widget_next,pageLink(ctx,id,page+1))
            }
        }
}

class PlanWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context,intent: Intent) {
        // The async result keeps a cold provider process alive through the Room write and launcher update.
        val result = goAsync()
        PlanWidgets.receive(context,intent,result::finish)
    }
}

/** API 26–30 collection hosts pull rows through the system-bound service. */
class PlanWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val app = applicationContext as YouyuApplication
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,AppWidgetManager.INVALID_APPWIDGET_ID)
        return object : RemoteViewsFactory {
            private var today = LocalDate.now(app.clock)
            private var rows = emptyList<PlanDao.WidgetItem>()
            override fun onCreate() {}
            override fun onDestroy() { rows=emptyList() }
            override fun onDataSetChanged() {
                today=LocalDate.now(app.clock)
                val items=PlanWidgets.pending(app,today)
                rows=PlanWidgets.slice(items,PlanWidgets.pageFor(app,id,items.size))
            }
            override fun getCount()=rows.size
            override fun getViewAt(position: Int)=rows.getOrNull(position)?.let {PlanWidgets.row(app,it,today)}
            override fun getItemId(position: Int)=rows.getOrNull(position)?.id ?: android.widget.AdapterView.INVALID_ROW_ID
            override fun getLoadingView(): RemoteViews?=null
            override fun getViewTypeCount()=1
            override fun hasStableIds()=true
        }
    }
}