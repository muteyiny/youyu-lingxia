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
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ImportMatchDiskTest {
    private val manual="manual-703"
    private val file=StatementReader.read(File("../../../tests/fixtures/p4-files/微信虚构账单.csv").readBytes())
    private val app get()=RuntimeEnvironment.getApplication()
    private val reports=File("../../../tests/fixtures/qa-unit/android-p4-files")
    private val output=File("build/reports/match-repair")
    private fun disk(name:String,work:(Ledger)->Unit) {
        val job=FutureTask {
            val store=Ledger(Ledger.open(app,name)){1L}
            try {store.initialize();work(store)} finally {store.db.close()}
        }
        Thread(job).start()
        try {job.get()} catch(e:ExecutionException){throw e.cause!!}
    }
    private fun manualExpense(store:Ledger):String {
        val wallet=store.saveAccount(null,"虚构钱包","现金","",100000)
        val category=store.dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}
        val row=file.entries.first {it.line==5}
        store.save(manual,0,Draft(DAILY,Direction.EXPENSE,category.id,wallet,1230,1000,row.date.toLocalDate(),row.merchant,"人工记账"))
        return wallet
    }
    private fun importChoices(wallet:String)=mapOf(
        4 to ImportChoice(account=wallet),5 to ImportChoice(decision=ImportDisposition.MATCH,match=manual),
        6 to ImportChoice(account=wallet,decision=ImportDisposition.NEW))
    private fun snapshot(name:String,dest:String) {
        output.mkdirs()
        app.getDatabasePath(name).copyTo(File(output,dest),overwrite=true)
    }
    @Test fun staleAndContradictorySelectionsDoNotWrite()=disk("rejection.db"){store->
        val wallet=manualExpense(store)
        val choices=importChoices(wallet)
        val shown=store.view().previewImport(file,DAILY,choices)
        val both=choices+(6 to choices.getValue(5))
        val conflict=store.view().previewImport(file,DAILY,both)
        assertEquals(listOf(5,6),conflict.rows.filter {it.action==ImportDisposition.REVIEW}.map {it.entry.line})
        assertThrows(IllegalArgumentException::class.java){store.confirmImport("forged",file,both,shown)}
        assertThrows(IllegalArgumentException::class.java){store.confirmImport("both",file,both,conflict)}
        assertTrue(store.view().links.isEmpty())
        val other=externalKey(StatementSource.WECHAT,"committed-while-open")
        store.attachSource(manual,other)
        assertThrows(IllegalArgumentException::class.java){store.confirmImport("stale",file,choices,shown)}
        assertThrows(IllegalArgumentException::class.java){store.attachSource(manual,file.entries[1].key)}
        val after=store.view()
        assertEquals(98770L,after.balances[wallet]);assertEquals(1,store.dao.impacts().size)
        assertEquals(1,store.dao.history().size);assertEquals(other,after.links.single().evidenceKey)
        assertTrue(after.batches.isEmpty());assertTrue(after.importItems.isEmpty())
    }
    @Test fun correctBindingReopensAndUndoOnlyReleasesNewManualLink() {
        val name="correct-and-undo.db"
        val alipay=externalKey(StatementSource.ALIPAY,"other-platform-id")
        disk(name){store->
            val wallet=manualExpense(store)
            store.attachSource(manual,alipay)
            val choices=importChoices(wallet)
            store.confirmImport("batch",file,choices,store.view().previewImport(file,DAILY,choices))
        }
        snapshot(name,"before-undo.db")
        disk(name){store->
            val v=store.view()
            assertEquals(92540L,v.balances.values.single());assertEquals(7460L,periodTotals(v.entries).net)
            assertEquals(3,v.previewImport(file,DAILY,emptyMap()).count(ImportDisposition.MATCH))
            assertEquals(setOf(alipay,file.entries[1].key),v.links.filter {it.ticketId==manual}.map {it.evidenceKey}.toSet())
            assertEquals("人工记账",store.dao.latest(manual).memo)
            val repeated=file.copy(entries=listOf(file.entries[1],file.entries[1].copy(line=10)))
            assertEquals(2,v.previewImport(repeated,DAILY,emptyMap()).count(ImportDisposition.MATCH))
            store.undoBatch("batch",v.undoScope("batch"))
        }
        disk(name){store->
            val v=store.view()
            assertEquals(98770L,v.balances.values.single())
            assertEquals(manual,v.entries.single {it.deletedAt==null}.ticketId)
            assertEquals(alipay,v.links.single {it.ticketId==manual}.evidenceKey)
            assertEquals(3,v.importItems.size);assertNotNull(v.batches.single().undoneAt)
        }
        snapshot(name,"after-undo.db")
    }
    @Test fun archivedVersionEightRecordsKeepEvidenceAndRevisionHistory() {
        fun copy(from:String,to:String) {
            val dest=app.getDatabasePath(to)
            dest.parentFile!!.mkdirs()
            File(reports,from).copyTo(dest)
        }
        copy("review-r02/match-reopened.db","legacy-collision.db")
        disk("legacy-collision.db"){store->
            val v=store.view()
            assertEquals(6230L,periodTotals(v.entries).net)
            assertEquals(2,v.links.count {it.ticketId=="manual-review-123456"})
            assertEquals(3,v.previewImport(file,DAILY,emptyMap()).count(ImportDisposition.MATCH))
            assertEquals("人工记账",store.dao.latest("manual-review-123456").memo)
        }
        copy("repair-r01/r07-duplicates.db","legacy-correction.db")
        disk("legacy-correction.db"){store->
            val edited=store.view().entries.single {it.version==2}
            assertEquals(4500L,edited.cents);assertEquals("人工核对",edited.memo)
            assertEquals(3000L,store.dao.revision(edited.ticketId,1).cents)
            assertEquals(2,store.view().links.size)
        }
    }
}
