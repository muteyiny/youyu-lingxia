package local.youyu.xiaozhang

import android.app.Notification
import android.content.ComponentName
import android.os.Process
import android.provider.Settings
import android.service.notification.StatusBarNotification
import local.youyu.xiaozhang.platform.*
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import java.time.LocalDate
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ObservationTest {
    private val app get()=RuntimeEnvironment.getApplication() as YouyuApplication
    private val time=System.currentTimeMillis()
    private fun body(id:String)="支付成功 ¥28.00；支付渠道：微信支付；商户：虚构面馆；付款方式：虚构银行 尾号 1234；交易号："+id
    private fun parsed(text:String)=requireNotNull(PaymentParser.parse(PaymentSource.WECHAT,"微信支付",text))
    private fun delivery(text:String,posted:Long=time,event:Long=time,slot:String="synthetic-slot")=
        NoticeDelivery(PaymentSource.WECHAT,"com.tencent.mm",slot,posted,event,parsed(text))
    private fun <T> io(work:()->T):T {
        val task=FutureTask(work)
        Thread(task).start()
        try {return task.get()} catch(e:ExecutionException){throw e.cause!!}
    }
    @Test fun minimumFieldsAndSourceSpecificPaymentMessages() {
        for(source in PaymentSource.entries) {
            val title=source.titles.first()
            fun read(text:String)=requireNotNull(PaymentParser.parse(source,title,text))
            assertNull(PaymentParser.parse(source,"个人聊天",body("fiction-101")))
            assertNull(PaymentParser.parse(source,title,"周末天气晴"))
            val sample=read(body("fiction-101"))
            assertEquals(PaymentState.PAID,sample.state);assertEquals(2800L,sample.cents)
            assertEquals("微信支付",sample.channel);assertEquals("虚构面馆",sample.merchant);assertEquals("虚构银行 尾号 1234",sample.fundingHint)
            assertNotNull(sample.businessKey);assertFalse(sample.businessKey!!.contains("fiction"))
            val refund=read("退款已到账；退款金额：12.34元")
            assertEquals(PaymentState.REFUNDED,refund.state);assertEquals(1234L,refund.cents);assertNull(refund.fundingHint)
            assertEquals(PaymentState.FAILED,read("支付失败；金额：3.00").state)
            assertEquals(PaymentState.CLOSED,read("交易关闭").state)
            assertNull(read("支付成功；商户：虚构商家").cents)
            assertEquals(PaymentState.UNKNOWN,read("退款申请已提交").state)
            assertNull(read("支付成功；付款金额：19；金额：20").cents)
            assertEquals(PaymentState.REPAID,read("还款成功；还款金额：50.00").state)
        }
        assertEquals(externalKey(StatementSource.WECHAT,"fiction-101"),parsed(body("fiction-101")).businessKey)
    }
    @Test fun migrationReopenReplaysUpdatesReuseBackupAndLedgerIsolation():Unit=io {
        val original=File("../../../tests/fixtures/p5/version9-fiction.db")
        val dbPath=app.getDatabasePath("p5-upgrade-test.db")
        dbPath.parentFile!!.mkdirs();original.copyTo(dbPath)
        val archive=File("build/reports/p5-observations").apply {mkdirs()}
        fun disk(work:(Ledger)->Unit) {
            val store=Ledger(Ledger.open(app,dbPath.name))
            try {work(store)} finally {store.db.close()}
        }
        fun manifest(s:Ledger)=LedgerBackup.manifest(s).apply {remove("createdAt")}.toString()
        lateinit var start:String
        lateinit var first:String
        val p=delivery(body("fiction-1001"))
        disk {s->
            assertEquals(EXPECTED_LEDGER_VERSION,s.db.openHelper.readableDatabase.version)
            assertEquals("更正后的虚构备注",s.dao.latest("manual-703").memo)
            assertEquals(2,s.dao.latest("manual-703").version)
            assertEquals(2,s.view().links.count {it.ticketId=="manual-703"})
            assertEquals(3,s.view().importItems.size)
            start=manifest(s);assertTrue(s.recentObservations(20).isEmpty())
        }
        dbPath.copyTo(File(archive,"migrated.db"),true)
        disk {s->first=s.observeNotice(p);assertEquals(first,s.observeNotice(p))}
        disk {s->
            assertEquals(first,s.observeNotice(p));assertEquals(1,s.recentObservations(20).single().revision)
            val update=p.copy(posted=time+1,payment=parsed("退款到账；退款金额：3.00；交易号：fiction-1001"))
            assertEquals(first,s.observeNotice(update))
            assertEquals(first,s.observeNotice(p))
            val seen=s.recentObservations(20).single()
            assertEquals(2,seen.revision);assertEquals(300L,seen.cents);assertEquals("REFUNDED",seen.status)
            val other=s.observeNotice(delivery(body("fiction-1002")))
            assertNotEquals(first,other)
            val a=s.observeNotice(delivery(body("same-time-a"),time+2,time+2,"slot-A"))
            val b=s.observeNotice(delivery(body("same-time-b"),time+2,time+2,"slot-A"))
            assertNotEquals(a,b)
            val missing=delivery("支付成功 ¥5.00",time+3,time+3,"reused")
            val initial=s.observeNotice(missing)
            s.dao.closeNotices("reused",time+3)
            val replaced=s.observeNotice(missing.copy(posted=time+4))
            assertNotEquals(initial,replaced)
            assertEquals(initial,s.observeNotice(missing))
            assertEquals(6,s.recentObservations(20).size)
            assertEquals(start,manifest(s))
            val v=s.view()
            assertEquals(92540L,v.balances.values.single());assertEquals(7460L,periodTotals(v.entries).net)
            assertEquals(12540L,v.budgetAmounts(v.budgets.single(),LocalDate.of(2026,11,19)).remaining)
        }
        dbPath.copyTo(File(archive,"observed.db"),true)
        disk {s->
            val pw="fiction-only".toCharArray()
            val bytes=LedgerBackup.encrypt(LedgerBackup.manifest(s),pw)
            File(archive,"format7-fiction.yybook").writeBytes(bytes)
            val doc=LedgerBackup.decrypt(bytes,pw)
            assertFalse(doc.has("observations"));assertEquals(7,doc.getInt("format"))
            val restored=Ledger(Ledger.open(app,"clean-p5-restore.db"))
            try {
                LedgerBackup.trial(app,doc);LedgerBackup.restore(restored,doc)
                assertEquals(start,manifest(restored));assertTrue(restored.recentObservations(20).isEmpty())
            } finally {restored.db.close()}
            app.getDatabasePath("clean-p5-restore.db").copyTo(File(archive,"fresh-restored.db"),true)
            LedgerBackup.restore(s,doc);assertEquals(start,manifest(s));assertEquals(6,s.recentObservations(20).size)
        }
        disk {s->assertEquals(start,manifest(s));assertEquals(6,s.recentObservations(20).size)}
        dbPath.copyTo(File(archive,"restored.db"),true)
        disk {s->
            assertTrue(s.recentObservations(20,time+31L*24*60*60*1000).isEmpty())
            s.db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM observation_receipts").use { rows ->
                assertTrue(rows.moveToFirst());assertEquals(0,rows.getInt(0))
            }
            assertEquals(start,manifest(s))
        }
    }
    @Test fun listenerGatesPackageAccessMasterAndIndividualSources() {
        val controller=Robolectric.buildService(DemoNotificationListener::class.java).create()
        val service=controller.get()
        val capture=app.recognition
        assertFalse(capture.options.value.enabled)
        assertTrue(capture.options.value.sources.isEmpty())
        fun grant(value:Boolean){
            val component=ComponentName(app,DemoNotificationListener::class.java).flattenToString()
            Settings.Secure.putString(app.contentResolver,"enabled_notification_listeners",if(value) component else "")
            capture.refreshAccess()
        }
        fun post(pkg:String,n:Int){
            val notif=Notification.Builder(app,"fiction").setContentTitle("微信支付").setContentText(body("mock-id-"+n)).build()
            service.onNotificationPosted(StatusBarNotification(pkg,pkg,n,null,10000,1,0,notif,Process.myUserHandle(),time+n))
        }
        try {
            grant(false);capture.allow(PaymentSource.WECHAT,true);capture.enable(true);post("com.tencent.mm",1)
            assertTrue(capture.callbacks.value.isEmpty())
            grant(true);post("other.package",2);post("com.eg.android.AlipayGphone",2)
            assertTrue(capture.callbacks.value.isEmpty())
            post("com.tencent.mm",3)
            val until=System.nanoTime()+10_000_000_000L
            while(capture.changes.value==0L && System.nanoTime()<until) Thread.sleep(15)
            assertEquals(1L,capture.changes.value)
            capture.allow(PaymentSource.WECHAT,false);post("com.tencent.mm",4)
            capture.allow(PaymentSource.WECHAT,true);capture.enable(false);post("com.tencent.mm",5)
            capture.enable(true);grant(false);post("com.tencent.mm",6)
            assertEquals(1,capture.callbacks.value[PaymentSource.WECHAT])
            assertEquals(1,io {app.ledger.recentObservations(10).size})
        } finally {controller.destroy()}
    }
}
