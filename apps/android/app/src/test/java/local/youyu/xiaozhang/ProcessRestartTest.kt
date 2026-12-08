package local.youyu.xiaozhang

import android.content.Context
import android.content.ContextWrapper
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.util.concurrent.FutureTask

// The driver launches two test-worker JVMs against the same file, without copying the database.
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ProcessRestartTest {
    @Test fun sameDiskAcrossWorkers() {
        val directory=File(requireNotNull(System.getProperty("youyu.restart.dir")))
        val phase=System.getProperty("youyu.restart.phase")
        require(phase in listOf("create","reopen"))
        val app:Context=RuntimeEnvironment.getApplication()
        val isolated=object:ContextWrapper(app) {
            override fun getApplicationContext():Context=this
            override fun getDatabasePath(name:String)=File(directory,name)
        }
        val file=isolated.getDatabasePath("personal-ledger.db")
        val pid=java.lang.management.ManagementFactory.getRuntimeMXBean().name
        val work=FutureTask {
            if(phase=="create") {assertTrue(directory.mkdirs());assertFalse(file.exists())}
            else assertTrue(file.exists())
            val store=Ledger(Ledger.open(isolated))
            try {
                store.initialize()
                if(phase=="create") {
                    assertTrue(store.view().entries.isEmpty())
                    val a=store.saveAccount(null,"微信零钱","零钱","",268050)
                    store.save("fiction",0,Draft(DAILY,Direction.EXPENSE,store.dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}.id,
                        a,1234,System.currentTimeMillis(),merchant="虚构面馆"))
                    assertEquals(266816L,store.view().balances.getValue(a))
                    File(directory,"writer.txt").writeText(pid)
                } else {
                    assertNotEquals(File(directory,"writer.txt").readText(),pid)
                    val r=store.view().entries.single()
                    assertEquals("虚构面馆",r.merchant);assertEquals(1234L,r.cents)
                    assertEquals(266816L,store.view().balances.getValue(r.accountId))
                    store.undo(r.ticketId,r.version)
                    assertEquals(268050L,store.view().balances.getValue(r.accountId))
                    assertNotNull(store.view().entries.single().deletedAt)
                }
            } finally {store.db.close()}
            assertTrue(file.length()>0)
        }
        Thread(work).start()
        try {work.get()}catch(e:java.util.concurrent.ExecutionException){throw e.cause!!}
    }
}
