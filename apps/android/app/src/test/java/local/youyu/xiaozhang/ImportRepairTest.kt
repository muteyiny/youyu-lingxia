package local.youyu.xiaozhang

import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.FutureTask

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ImportRepairTest {
    private val samples=File("../../../tests/fixtures/qa-unit/android-p4-files/repair-r01/samples")
    private val archive=File("build/reports/import-repair").apply {mkdirs()}
    private val start=LocalDate.of(2026,11,1)
    private val header=File(samples,"r07-refund.csv").useLines {it.first()}+"\n"
    private val time="2026-11-18 12:00:00"
    private fun sample(name:String)=StatementReader.read(File(samples,name+".csv").readBytes())
    private fun parse(vararg rows:String)=StatementReader.read((header+rows.joinToString("\n")).toByteArray())
    private fun row(id:String, amount:Int=30, flow:String="收入", status:String="交易成功", kind:String="餐饮美食",
                    date:String=time, goods:String="普通商品")="$date,$kind,虚构商家,$goods,$flow,$amount,余额,$status,$id,备注提到退款"
    private fun disk(name:String, work:(Ledger)->Unit) {
        val job=FutureTask {
            val ctx=RuntimeEnvironment.getApplication()
            val db=Ledger.open(ctx,name+".db")
            try {
                val store=Ledger(db){start.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()}
                store.initialize();work(store)
            } finally {db.close()}
            ctx.getDatabasePath(name+".db").copyTo(File(archive,name+".db"),overwrite=true)
        }
        Thread(job).start()
        try {job.get()} catch(e:java.util.concurrent.ExecutionException){throw e.cause!!}
    }
    @Test fun bothOrdersPersistOnlyIndependentEvidence() {
        for (name in listOf("r07-order-a","r07-order-b")) {
            disk(name){s->
                val wallet=s.saveAccount(null,"虚构钱包","现金","",100000)
                val file=sample(name)
                val choices=file.entries.associate {it.line to ImportChoice(account=wallet,decision=ImportDisposition.NEW)}
                val plan=s.view().previewImport(file,DAILY,choices)
                assertEquals(listOf(2,3),plan.rows.filter {it.action==ImportDisposition.INVALID}.map {it.entry.line})
                assertTrue(plan.rows.take(2).all {it.impact.contains("2、3") && it.impact.contains("金额")})
                val forged=plan.copy(rows=plan.rows.drop(2))
                assertThrows(IllegalArgumentException::class.java){s.confirmImport("batch",file,choices,forged)}
                s.confirmImport("batch",file,choices,plan)
            }
            disk(name){s->
                val v=s.view();assertEquals(99300L,v.balances.values.single())
                assertEquals(700L,v.entries.single().cents);assertEquals(4,v.importItems.single().lineNumber)
                assertEquals(externalKey(StatementSource.ALIPAY,"R07-independent"),v.links.single().evidenceKey)
                assertEquals(2,v.batches.single().skipped)
            }
        }
    }
    @Test fun allConflictFieldsIdenticalRowsAndEditedMatches()=disk("r07-duplicates"){s->
        val common=row("same")
        val cases=listOf("方向" to row("same",flow="支出"),"交易时间" to row("same",date="2026-11-19 12:00:00"),
            "金额" to row("same",41),"待核对" to row("same",flow="不计收支",status="退款成功"))
        for((field,other) in cases){
            val file=parse(common,other)
            val plan=s.view().previewImport(file,DAILY,emptyMap())
            assertTrue(plan.rows.isNotEmpty() && plan.rows.all {it.action==ImportDisposition.INVALID && it.impact.contains(field)})
        }
        val feeHeader=header.trimEnd()+",手续费(元)\n"
        val repayment=row("fee",kind="信用卡还款",flow="不计收支",status="还款成功")
        val fees=StatementReader.read((feeHeader+repayment+",1.00\n"+repayment+",2.00").toByteArray())
        assertTrue(s.view().previewImport(fees,DAILY,emptyMap()).rows.all {it.action==ImportDisposition.INVALID && it.impact.contains("手续费")})
        val file=parse(common,common,row("different"))
        val plan=s.view().previewImport(file,DAILY,emptyMap())
        assertEquals(listOf(ImportDisposition.NEW,ImportDisposition.MATCH,ImportDisposition.NEW),plan.rows.map {it.action})
        s.confirmImport("same",file,emptyMap(),plan)
        val id=plan.rows.first().ticket
        val corrected=s.dao.latest(id).draft().copy(cents=4500,memo="人工核对")
        s.save(id,1,corrected)
        val repeat=s.view().previewImport(file,DAILY,emptyMap())
        assertEquals(3,repeat.count(ImportDisposition.MATCH))
        s.confirmImport("repeat",file,emptyMap(),repeat)
        assertEquals(4500L,s.dao.latest(id).cents);assertEquals("人工核对",s.dao.latest(id).memo)
        assertEquals(2,s.view().links.size);assertEquals(2,s.view().entries.size)
    }
    @Test fun refundReceiptCrossMonthAndBudgetSurviveReopen() {
        val name="r07-refund"
        val file=sample(name)
        disk(name){s->
            val wallet=s.saveAccount(null,"虚构钱包","现金","",100000)
            val original=parse(row("purchase",100,"支出","已部分退款",date="2026-10-31 12:00:00"))
            val choices=mapOf(2 to ImportChoice(account=wallet))
            s.confirmImport("oct",original,choices,s.view().previewImport(original,DAILY,choices))
            s.saveBudget(BudgetPeriod("nov",DAILY,BudgetCycle.MONTH,start,start.withDayOfMonth(30),20000,emptyMap()),null)
            assertTrue(file.issues.single().reason.contains("方向待核对"))
            assertEquals(Direction.REFUND,file.entries.single().direction)
            s.confirmImport("nov",file,choices,s.view().previewImport(file,DAILY,choices))
        }
        disk(name){s->
            val plan=s.view().previewImport(file,DAILY,emptyMap())
            assertEquals(1,plan.count(ImportDisposition.MATCH))
            s.confirmImport("repeat",file,emptyMap(),plan)
            val v=s.view()
            assertEquals(103000L,v.balances.values.single())
            assertEquals(10000L,periodTotals(v.entries.filter {it.day.startsWith("2026-10")}).net)
            val nov=periodTotals(v.entries.filter {it.day.startsWith("2026-11")})
            assertEquals(-3000L,nov.net);assertEquals(3000L,nov.refunded);assertEquals(0L,nov.income)
            assertEquals(23000L,v.budgetAmounts(v.budgets.single(),start.plusDays(17)).remaining)
            assertEquals(2,v.entries.size);assertEquals(2,v.links.size)
            BillCsv.write(v,ExportRange(DAILY,start,start.withDayOfMonth(30)),File(archive,"refund.csv").outputStream())
        }
    }
    @Test fun statusFlowAndTypeSeparateOriginalPartialAndIncome()=disk("r07-types"){s->
        val file=parse(row("ordinary",goods="原餐费退款到账"),row("partial",12,status="部分退款成功"),
            row("original",100,"支出","已退款"),row("unknown",12,"不计收支","退款成功"),
            row("ambiguous",12,"收入","已部分退款"),row("closed",30,status="交易关闭"))
        assertEquals(listOf(Direction.INCOME,Direction.REFUND,Direction.EXPENSE),file.entries.map {it.direction})
        assertEquals(listOf(5,6,7),file.issues.map {it.line})
        val wx=StatementReader.read((header.replace("交易分类","交易类型").replace("交易状态","当前状态").replace("交易订单号","交易单号")+
            row("w1",100,"支出","已退款(￥30.00)",kind="商户消费")+"\n"+row("w2",30,"收入","退款成功",kind="商户消费-退款")).toByteArray())
        assertEquals(listOf(Direction.EXPENSE,Direction.REFUND),wx.entries.map {it.direction})
        val wallet=s.saveAccount(null,"虚构钱包","现金","",100000)
        val plan=s.view().previewImport(file,DAILY,emptyMap())
        s.confirmImport("types",file,emptyMap(),plan)
        val v=s.view();assertTrue(v.entries.all {it.accountId==null});assertEquals(100000L,v.balances[wallet])
        val totals=periodTotals(v.entries);assertEquals(3000L,totals.income);assertEquals(1200L,totals.refunded)
    }
}
