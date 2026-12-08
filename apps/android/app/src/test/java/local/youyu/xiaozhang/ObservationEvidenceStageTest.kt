package local.youyu.xiaozhang

import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ObservationEvidenceStageTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val start = System.currentTimeMillis()
    private val output = File("build/reports/p5-evidence-r02").apply { mkdirs() }
    private fun notice(text: String, offset: Long, slot: String, order: String="TEST-9300"): NoticeDelivery {
        val source=PaymentSource.ALIPAY
        val p=requireNotNull(PaymentParser.parse(source,"支付宝",text+"；交易号："+order))
        return NoticeDelivery(source,"com.eg.android.AlipayGphone",slot,start+offset,start,p)
    }
    private fun <T> disk(name: String, copy: String? = null, action: (Ledger) -> T): T {
        val work = FutureTask(Callable {
            val db=Ledger(Ledger.open(app,name))
            try { action(db) } finally {
                db.db.close()
                if(copy!=null) app.getDatabasePath(name).copyTo(File(output,copy),true)
            }
        })
        Thread(work).start()
        return try { work.get() } catch(e: ExecutionException){ throw e.cause!! }
    }

    @Test fun partialRefundUsesOnlyRefundEvidenceDespiteOldOrMixedPaymentFields() {
        val name="scoped-values.db"
        val purchase=notice("支付处理中 ¥100；付款方式：零钱；商家：虚构书店",0,"p")
        val pending=notice("退款待到账；退款金额：45；退款账户：余额宝",10,"rp")
        val received=notice("退款到账；支付金额：100；付款方式：零钱",20,"r")
        val id=disk(name){it.observeNotice(purchase)}
        disk(name,"refund-request.db"){db->
            assertEquals(id,db.observeNotice(pending))
            val row=db.dao.observations(10).single()
            assertEquals(listOf("REFUND_PENDING","UNKNOWN",4500L,"余额宝"),listOf(row.stage,row.status,row.cents,row.fundingHint))
        }
        disk(name,"refund-unspecified.db"){db->
            assertEquals(id,db.observeNotice(received))
            db.observeNotice(purchase.copy(posted=start+1))
            db.observeNotice(pending)
            val row=db.dao.observations(10).single()
            assertEquals(listOf("REFUND","REFUNDED",null,null),listOf(row.stage,row.status,row.cents,row.fundingHint))
        }
        val partial=notice("退款金额：30.00元；付款方式：零钱",21,"r")
        disk(name,"refund-partial.db"){db->
            assertEquals(id,db.observeNotice(partial))
            val row=db.dao.observations(10).single()
            assertEquals(3000L,row.cents);assertNull(row.fundingHint)
        }
        val account=notice("退款到账账户：余额",22,"r-detail")
        disk(name){db-> assertEquals(id,db.observeNotice(account)); db.observeNotice(partial);db.observeNotice(received) }
        disk(name,"refund-complete.db"){db->
            val row=db.dao.observations(10).single()
            assertEquals(listOf("REFUNDED",3000L,"余额"),listOf(row.status,row.cents,row.fundingHint))
            db.db.openHelper.readableDatabase.query("SELECT count(*) FROM tickets").use { rows ->
                assertTrue(rows.moveToFirst())
                assertEquals(0,rows.getInt(0))
            }
        }
    }

    @Test fun lateContradictionKeepsItsOwnObservationAndLatestTime() {
        val name="late-conflict.db"
        val recent=notice("支付成功 ￥28；商家：虚构甲店",20,"new")
        val old=notice("支付成功 ￥66；商家：虚构乙店",10,"old")
        val different=notice("支付成功 ￥28；商家：虚构甲店",20,"new","TEST-9400")
        val id=disk(name){it.observeNotice(recent)}
        disk(name){db->assertNotEquals(id,db.observeNotice(old));assertNotEquals(id,db.observeNotice(different))}
        disk(name,"late-conflict.db"){db->
            db.observeNotice(recent);db.observeNotice(old);db.observeNotice(different)
            val rows=db.dao.observations(10)
            assertEquals(3,rows.size)
            val row=rows.single{it.id==id}
            assertEquals(listOf(2800L,"虚构甲店",start+20),listOf(row.cents,row.merchant,row.lastPost))
            assertEquals(setOf(2800L,6600L),rows.filter{it.numberTail=="9300" && it.conflictingEvidence}.map{it.cents}.toSet())
            assertFalse(rows.single{it.numberTail=="9400"}.conflictingEvidence)
        }
    }

    @Test fun version12ObservationFilesRetainOriginalColumnsAndStayUnverified() {
        val qa=File("../../../tests/fixtures/qa-unit/android-p5-observations")
        val inputs=listOf("currency","forward","reverse","pending-refund")
            .associateWith { File(qa,"review-r02/"+it+".db") } +
            ("ledger" to File(qa,"repair-r01/observed.db"))
        for((key,source) in inputs) {
            val name="upgrade-"+key+".db"
            val path=app.getDatabasePath(name)
            path.parentFile!!.mkdirs()
            source.copyTo(path)
            disk(name,name){db->
                assertEquals(EXPECTED_LEDGER_VERSION,db.db.openHelper.readableDatabase.version)
                val rows=db.dao.observations(20)
                assertTrue(rows.isNotEmpty())
                assertTrue(rows.all { it.stage==null })
                if(key=="ledger") assertEquals(7460L,periodTotals(db.view().entries).net)
            }
        }
    }
}
