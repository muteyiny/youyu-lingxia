package local.youyu.xiaozhang

import android.content.Context
import android.net.ConnectivityManager
import android.provider.Settings
import local.youyu.xiaozhang.store.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.time.LocalDate
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class P8EnduranceTest {
    @Test fun disconnectedLargeLedgerAndPlanArchiveSurvivesColdOpen() = onDisk {
        val app: Context = RuntimeEnvironment.getApplication()
        val network = app.getSystemService(ConnectivityManager::class.java)
        Settings.Global.putInt(app.contentResolver,Settings.Global.AIRPLANE_MODE_ON,1)
        shadowOf(network).setActiveNetworkInfo(null)
        assertNull(network.activeNetworkInfo)
        val wall = System.currentTimeMillis()
        val day = LocalDate.of(2026,11,20)
        val billCount = 2_400
        val planCount = 1_800
        val stats = JSONObject()
        val account: String
        val packed: ByteArray
        val password = UUID.randomUUID().toString().toCharArray()
        val source = Ledger(Ledger.open(app,"endurance-source.db")) { wall }
        try {
            source.initialize()
            account = source.saveAccount(null,"容量测试钱包","现金","",100_000)
            val category = source.dao.categories().first { it.bookId == DAILY && it.direction == "EXPENSE" }.id
            val draft = Draft(DAILY,Direction.EXPENSE,category,account,17,wall,day)
            val plan = Plans(source.db,{ day }) { wall }
            val from = System.nanoTime()
            source.atomic {
                repeat(billCount) { i -> source.save("large-bill-$i",0,draft) }
                repeat(planCount) { i -> plan.add(day.minusDays((i % 365).toLong()),"容量计划 $i",false) }
            }
            stats.put("writeMs",(System.nanoTime()-from)/1_000_000)
            val start = System.nanoTime()
            packed = LedgerBackup.encrypt(LedgerBackup.export(source,BackupModule.entries.toSet()),password)
            stats.put("exportMs",(System.nanoTime()-start)/1_000_000)
        } finally { source.db.close() }
        val target = Ledger(Ledger.open(app,"endurance-receiver.db")) { wall }
        try {
            target.initialize()
            val start = System.nanoTime()
            val archive = LedgerBackup.open(LedgerBackup.decrypt(packed,password))
            val trial = LedgerBackup.trial(app,archive,archive.modules)
            val deviceKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            assertTrue(LedgerBackup.confirmedRestore(target,trial,RecoveryCopy(app,target) { deviceKey }))
            stats.put("verifyRestoreMs",(System.nanoTime()-start)/1_000_000)
        } finally { password.fill('\u0000'); target.db.close() }
        val restored = Ledger(Ledger.open(app,"endurance-receiver.db"))
        try {
            val start = System.nanoTime()
            val view = restored.view()
            assertEquals(billCount,view.entries.size)
            assertEquals(billCount,view.entries.distinctBy { it.ticketId }.size)
            assertEquals(100_000L-17L*billCount,view.balances.getValue(account))
            val actualPlans = restored.db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM plan_items").use { it.moveToFirst(); it.getInt(0) }
            assertEquals(planCount,actualPlans)
            stats.put("coldReadMs",(System.nanoTime()-start)/1_000_000)
            stats.put("bills",billCount).put("plans",actualPlans).put("balanceCents",view.balances.getValue(account))
            stats.put("encryptedBytes",packed.size).put("activeNetwork",false)
            val summary = File(System.getProperty("youyu.p8.loadSummary","build/reports/p8-endurance/summary.json"))
            summary.parentFile.mkdirs()
            summary.writeText(stats.toString(2))
        } finally { restored.db.close() }
    }
}
