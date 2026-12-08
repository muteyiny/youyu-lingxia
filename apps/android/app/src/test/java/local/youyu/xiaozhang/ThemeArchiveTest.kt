package local.youyu.xiaozhang

import local.youyu.xiaozhang.store.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class) @Config(sdk=[35],application=YouyuApplication::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ThemeArchiveTest {
    @Test fun independentStyleSurvivesSelectionCancellationAndRoundTrip() = onDisk {
        val app=RuntimeEnvironment.getApplication() as YouyuApplication
        val source=Ledger(Ledger.open(app,"theme-source.db"))
        val receiver=Ledger(Ledger.open(app,"theme-receiver.db"))
        try {
            source.initialize();receiver.initialize()
            val settings=setOf(BackupModule.SETTINGS)
            val ledger=setOf(BackupModule.LEDGER)
            val old=PortableSettings("Light",false)
            val white=PortableSettings("System",true,LightStyle.White)
            white.save(source);old.save(receiver)
            val doc=LedgerBackup.export(source,settings+ledger)
            val archive=LedgerBackup.open(doc)
            assertEquals(11,archive.format)
            assertEquals(10,LedgerBackup.export(source,ledger).getInt("format"))
            val key=KeyGenerator.getInstance("AES").apply{init(256)}.generateKey()
            val point=RecoveryCopy(app,receiver){key}
            val preview=LedgerBackup.trial(app,archive,settings,target=receiver)
            assertEquals(old,PortableSettings.read(receiver));assertFalse(point.exists())
            val rows=LedgerBackup.trial(app,archive,ledger,target=receiver)
            assertTrue(LedgerBackup.confirmedRestore(receiver,rows,point))
            assertEquals(old,PortableSettings.read(receiver))
            assertTrue(LedgerBackup.confirmedRestore(receiver,preview,point))
            assertEquals(white,PortableSettings.read(receiver))
            val revert=LedgerBackup.trial(app,LedgerBackup.openLocal(point),settings,target=receiver)
            assertTrue(LedgerBackup.confirmedRestore(receiver,revert,point))
            assertEquals(old,PortableSettings.read(receiver))
            val damaged=JSONObject(doc.toString())
            damaged.getJSONObject("modules").getJSONObject("settings").put("lightStyle","Unknown")
            assertThrows(IllegalArgumentException::class.java){LedgerBackup.open(damaged)}
            assertEquals(old,PortableSettings.read(receiver))
        } finally {source.db.close();receiver.db.close()}
    }
}
