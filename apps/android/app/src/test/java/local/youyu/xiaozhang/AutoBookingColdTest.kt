package local.youyu.xiaozhang

import android.app.Notification
import android.content.ComponentName
import android.os.Process
import android.provider.Settings
import android.service.notification.StatusBarNotification
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import local.youyu.xiaozhang.platform.DemoNotificationListener
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(application=FilePickerApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class AutoBookingColdTest : FileUiActions() {
    private val app get()=RuntimeEnvironment.getApplication() as FilePickerApplication
    private fun <T> io(work:()->T):T {
        val job=FutureTask(Callable(work));Thread(job).start();return job.get()
    }
    @Test fun relaunchThenRedeliverUndoneSystemNotification() {
        val target=app.getDatabasePath("personal-ledger.db")
        target.parentFile!!.mkdirs()
        val fixture=File(System.getProperty("youyu.auto.uiFixture","../../../tests/fixtures/qa-unit/android-p5-auto/db/ui.db"))
        fixture.copyTo(target)
        val row=io {app.ledger.dao.observations(10).single {it.numberTail=="7105"}}
        val pkg="com.tencent.mm"
        val notice=Notification.Builder(app,"fiction").setContentTitle("微信支付")
            .setContentText("支付成功 ¥12.30；商家：云禾书店；交易号：BOOK-7105").setWhen(row.eventTime).build()
        val sbn=StatusBarNotification(pkg,pkg,7105,null,10000,1,0,notice,Process.myUserHandle(),row.firstPost)
        assertEquals(row.slot,fileHash(sbn.key.toByteArray()))
        val service=Robolectric.buildService(DemoNotificationListener::class.java).create()
        try {
            Settings.Secure.putString(app.contentResolver,"enabled_notification_listeners",ComponentName(app,DemoNotificationListener::class.java).flattenToString())
            app.recognition.enable(true);app.recognition.allow(PaymentSource.WECHAT,true)
            service.get().onNotificationPosted(sbn)
            ui.waitUntil(15000) {app.recognition.changes.value==1L}
            ActivityScenario.launch(MainActivity::class.java).use {
                waitFor("我的");tab("我的")
                ui.onNodeWithText("最近删除（30天回收站）").performScrollTo().performClick()
                waitFor("云禾书店")
                File(autoResults,"cold-ui.txt").writeText(ui.onAllNodes(isRoot()).printToString())
            }
            io {
                val v=app.ledger.view()
                assertEquals("旅行账本",v.books.single { it.id == v.profile.defaultBookId }.name)
                val receipt=v.reviewOf(row)!!
                assertEquals(2,app.ledger.dao.latest(receipt.ticketId).version)
                assertNotNull(app.ledger.dao.latest(receipt.ticketId).deletedAt)
                assertEquals(5,v.entries.size);assertEquals(4920L,periodTotals(v.entries).net)
                assertEquals(8770L,v.balances.values.single())
                assertEquals(7540L,v.budgetAmounts(v.budgets.single(),businessDay(row.eventTime)).remaining)
                assertEquals(2,v.merchantRules.size)
            }
        } finally {service.destroy();app.ledger.db.close()}
        target.copyTo(File(autoResults,"cold.db"),true)
    }
}
