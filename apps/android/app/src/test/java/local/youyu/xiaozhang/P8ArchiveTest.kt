package local.youyu.xiaozhang

import android.graphics.Bitmap
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.vault.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(application=YouyuApplication::class,sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class P8ArchiveTest {
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private val day = LocalDate.of(2026,11,20)
    private fun name()=UUID.randomUUID().toString()
    private fun database() = Ledger(Ledger.open(app,name()+".db")).also { it.initialize() }
    private fun point(store: Ledger): RecoveryCopy {
        val key = KeyGenerator.getInstance("AES").run { init(256); generateKey() }
        return RecoveryCopy(app,store) { key }
    }
    private fun jpeg(color: Int): ByteArray {
        val bitmap=Bitmap.createBitmap(10,10,Bitmap.Config.ARGB_8888)
        try { bitmap.eraseColor(color);return ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.JPEG,90,it));it.toByteArray()
        } } finally { bitmap.recycle() }
    }
    private fun bill(store: Ledger,id: String,amount: Long,picture: ByteArray?,current: Int=0) {
        val category=store.dao.categories().first { it.bookId==DAILY && it.direction=="EXPENSE" }
        store.save(id,current,Draft(DAILY,Direction.EXPENSE,category.id,null,amount,1200,day),picture)
    }
    private fun image(store: Ledger,avatar: Boolean=false): ByteArray {
        val id=if (avatar) store.dao.profile().avatarId else store.dao.latest("same-bill").mediaId
        return store.dao.media(id).jpeg
    }
    private fun confirm(target: Ledger,doc: JSONObject,selected: Set<BackupModule>,checkpoint: RecoveryCopy) {
        val trial=LedgerBackup.trial(app,LedgerBackup.open(doc),selected,target=target)
        assertTrue(LedgerBackup.confirmedRestore(target,trial,checkpoint))
    }

    @Test fun selectedLedgerPreservesReceiverPhotosAndSettingsThenIndependentModulesRestoreSource(): Unit = onDisk {
        val source=database(); val target=database(); val checkpoint=point(target)
        try {
            val first=jpeg(0xFFFF0000.toInt()); val second=jpeg(0xFF0000FF.toInt())
            val ledgerOnly=setOf(BackupModule.LEDGER)
            confirm(target,LedgerBackup.export(source,ledgerOnly),ledgerOnly,checkpoint)
            bill(source,"same-bill",11,first); bill(source,"same-bill",25,second,1)
            source.profile("来源",false,second)
            PortableSettings("Dark",true).save(source)
            bill(target,"same-bill",11,second);bill(target,"same-bill",25,first,1)
            target.profile("接收",true,first)
            Plans(target.db,{day}){0L}.add(day,"接收计划",false)
            val plain=LedgerBackup.export(source,ledgerOnly)
            assertEquals(10,plain.getInt("format"))
            assertFalse(plain.toString().contains("jpeg"))
            assertFalse(plain.toString().contains("mediaId"))
            assertFalse(plain.toString().contains("avatarId"))
            confirm(target,plain,ledgerOnly,checkpoint)
            assertEquals("来源",target.dao.profile().nickname)
            assertEquals(25,target.dao.latest("same-bill").cents)
            assertArrayEquals(first,image(target));assertArrayEquals(first,image(target,true))
            assertEquals(PortableSettings(),PortableSettings.read(target));assertTrue(target.dao.profile().attachments)
            assertEquals("接收计划",target.db.plans().onDay(day.toEpochDay()).single().title)
            val media=setOf(BackupModule.ATTACHMENTS)
            confirm(target,LedgerBackup.export(source,media),media,checkpoint)
            assertArrayEquals(second,image(target));assertArrayEquals(second,image(target,true))
            val original=target.dao.history().first { it.ticketId=="same-bill" && it.version==1 }
            assertArrayEquals(first,target.dao.media(original.mediaId).jpeg)
            val prefs=setOf(BackupModule.SETTINGS)
            confirm(target,LedgerBackup.export(source,prefs),prefs,checkpoint)
            assertEquals(PortableSettings("Dark",true),PortableSettings.read(target))
            assertFalse(target.dao.profile().attachments)
            val undo=LedgerBackup.openLocal(checkpoint)
            val revert=LedgerBackup.trial(app,undo,prefs,target=target)
            assertTrue(LedgerBackup.confirmedRestore(target,revert,checkpoint))
            assertEquals(PortableSettings(),PortableSettings.read(target));assertTrue(target.dao.profile().attachments)
            assertArrayEquals(second,image(target));assertEquals(25,target.dao.latest("same-bill").cents)
        } finally { source.db.close();target.db.close() }
    }

    @Test fun attachmentOnlyRejectsForkAtPreviewAndAfterInterveningLedgerRestore(): Unit = onDisk {
        val source=database(); val target=database(); val branch=database()
        val checkpoint=point(target);val ledger=setOf(BackupModule.LEDGER)
        val pictures=setOf(BackupModule.ATTACHMENTS);val both=ledger+pictures
        try {
            val shared=LedgerBackup.export(source,both)
            confirm(target,shared,both,checkpoint);confirm(branch,shared,both,point(branch))
            val red=jpeg(0xFFFF0000.toInt());val blue=jpeg(0xFF0000FF.toInt())
            bill(source,"same-bill",1200,red);bill(target,"same-bill",1200,blue)
            val category=branch.dao.categories().first { it.bookId==DAILY && it.direction=="EXPENSE" }
            branch.save("same-bill",0,Draft(DAILY,Direction.EXPENSE,category.id,null,1200,1200,day,"不同商家"),blue)
            val sourcePhotos=LedgerBackup.open(LedgerBackup.export(source,pictures))
            val accepted=LedgerBackup.trial(app,sourcePhotos,pictures,target=target)
            val sourceLedger=LedgerBackup.open(LedgerBackup.export(source,ledger))
            val acceptedLedger=LedgerBackup.trial(app,sourceLedger,ledger,target=target)
            // An independently confirmed joint restore keeps the same key and amount, but changes the merchant between preview and confirm.
            confirm(target,LedgerBackup.export(branch,both),both,checkpoint)
            val previous=checkpoint.read().toString()
            assertThrows(IllegalArgumentException::class.java) { LedgerBackup.confirmedRestore(target,accepted,checkpoint) }
            assertThrows(IllegalArgumentException::class.java) { LedgerBackup.confirmedRestore(target,acceptedLedger,checkpoint) }
            assertThrows(IllegalArgumentException::class.java) { LedgerBackup.trial(app,sourcePhotos,pictures,target=target) }
            assertThrows(IllegalArgumentException::class.java) {
                LedgerBackup.trial(app,sourceLedger,ledger,target=target)
            }
            assertEquals("不同商家",target.dao.latest("same-bill").merchant)
            assertArrayEquals(blue,image(target));assertEquals(previous,checkpoint.read().toString())
            confirm(target,LedgerBackup.export(source,both),both,checkpoint)
            assertArrayEquals(red,image(target));assertEquals("",target.dao.latest("same-bill").merchant)
        } finally {source.db.close();target.db.close();branch.db.close()}
    }

    @Test fun incompatiblePhotoBindingsMissingPayloadAndLateFailureLeavePriorStateAndCheckpoint(): Unit = onDisk {
        val source=database();val target=database();val checkpoint=point(target)
        try {
            val picture=jpeg(0xFF008000.toInt());bill(source,"same-bill",12,picture)
            val all=LedgerBackup.export(source,BackupModule.entries.toSet())
            val missing=JSONObject(all.toString())
            missing.getJSONObject("modules").getJSONObject("attachments").getJSONArray("images").remove(0)
            assertThrows(IllegalArgumentException::class.java) {LedgerBackup.open(missing)}
            val media=setOf(BackupModule.ATTACHMENTS)
            assertThrows(IllegalArgumentException::class.java) {
                LedgerBackup.trial(app,LedgerBackup.open(all),media,target=target)
            }
            PortableSettings("Light",true).save(target)
            val selected=setOf(BackupModule.LEDGER)
            val accepted=LedgerBackup.trial(app,LedgerBackup.open(all),selected,target=target)
            checkpoint.write(LedgerBackup.export(target,setOf(BackupModule.SETTINGS)))
            val original=checkpoint.read().toString()
            // New photo after preview must not be orphaned at commit.
            bill(target,"target-added-later",77,picture)
            assertThrows(IllegalArgumentException::class.java){LedgerBackup.confirmedRestore(target,accepted,checkpoint)}
            assertEquals(original,checkpoint.read().toString())
            assertArrayEquals(picture,target.dao.media(target.dao.latest("target-added-later").mediaId).jpeg)
            assertEquals(77,target.dao.latest("target-added-later").cents)
            assertNull(target.dao.latest("same-bill"))
            assertEquals(PortableSettings("Light",true),PortableSettings.read(target))
            val archive=LedgerBackup.open(all)
            val full=LedgerBackup.trial(app,archive,archive.modules,target=target)
            target.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER p8_late BEFORE INSERT ON local_recovery_point BEGIN SELECT RAISE(ABORT,'fixture'); END")
            assertThrows(android.database.sqlite.SQLiteException::class.java){LedgerBackup.confirmedRestore(target,full,checkpoint)}
            assertEquals(original,checkpoint.read().toString())
            assertEquals(77,target.dao.latest("target-added-later").cents)
            assertArrayEquals(picture,target.dao.media(target.dao.latest("target-added-later").mediaId).jpeg)
            assertEquals(PortableSettings("Light",true),PortableSettings.read(target))
        } finally {source.db.close();target.db.close()}
    }

    @Test fun cleanFileDatabaseMigrationAuthenticatesBothLayersAndReopensAfterCommit(): Unit = onDisk {
        val source=database(); val file=name()+".db"; val master=name().toCharArray();val outer=name().toCharArray()
        val entry=VaultEntry(name(),"虚构条目",name(),name())
        try {
            val sourceImage=jpeg(0xFF00FFFF.toInt())
            bill(source,"same-bill",73,sourceImage)
            PortableSettings("Dark",true).save(source)
            Plans(source.db,{day}){0L}.add(day,"迁移计划",false)
            VaultStore(source).let { vault -> vault.create(master).use { vault.save(it,listOf(entry)) } }
            val sealed=LedgerBackup.encrypt(LedgerBackup.export(source,BackupModule.entries.toSet()),outer)
            val damaged=sealed.clone().also { it[it.lastIndex]=(it.last().toInt() xor 1).toByte() }
            assertThrows(javax.crypto.AEADBadTagException::class.java) { LedgerBackup.decrypt(damaged,outer) }
            assertThrows(javax.crypto.AEADBadTagException::class.java) { LedgerBackup.decrypt(sealed,master) }
            val archive=LedgerBackup.open(LedgerBackup.decrypt(sealed,outer))
            val receiver=Ledger(Ledger.open(app,file))
            try {
                receiver.initialize();val checkpoint=point(receiver)
                assertFalse(VaultStore(receiver).exists())
                assertThrows(VaultFault::class.java){LedgerBackup.trial(app,archive,archive.modules,outer,target=receiver)}
                val trial=LedgerBackup.trial(app,archive,archive.modules,master,target=receiver)
                assertTrue(LedgerBackup.confirmedRestore(receiver,trial,checkpoint))
            } finally { receiver.db.close() }
            val reopened=Ledger(Ledger.open(app,file))
            try {
                assertEquals(73,reopened.dao.latest("same-bill").cents)
                assertArrayEquals(sourceImage,image(reopened))
                assertEquals(PortableSettings("Dark",true),PortableSettings.read(reopened))
                assertEquals(1,reopened.db.plans().onDay(day.toEpochDay()).size)
                val vault=VaultStore(reopened)
                assertNull(vault.deviceAlias())
                assertTrue(vault.unlock(master).use { it.entries.single()==entry })
                assertThrows(VaultFault::class.java){vault.unlock(outer)}
            } finally {reopened.db.close()}
        } finally { source.db.close();master.fill('\u0000');outer.fill('\u0000') }
    }

    @Test fun oldEncryptedFormatsRestoreWithoutReplacingUnlistedModules(): Unit = onDisk {
        val root=File("../../..").canonicalFile
        val fixtureOwner=File(root,"apps/android/app/src/test/java/local/youyu/xiaozhang/PlanBackupTest.kt")
        val password=fixtureOwner.readLines().single { it.trimStart().startsWith("val pass=") }
            .substringAfter('"').substringBefore('"').toCharArray()
        val paths=mapOf(1 to "tests/fixtures/p4/p3-fiction.yybook",2 to "tests/fixtures/p4-money/batch1.yybook",
            3 to "tests/fixtures/qa-unit/android-p4-money/format3-fiction.yybook",4 to "tests/fixtures/qa-unit/android-p4-installments/format4-fiction.yybook",
            5 to "tests/fixtures/qa-unit/android-p4-files/format5-fiction.yybook",7 to "tests/fixtures/qa-unit/android-p6-backup/plans-fiction.yybook")
        val receiver=database(); val checkpoint=point(receiver)
        val inner=name().toCharArray()
        val plans=listOf("planRules","planItems","planReminderReceipts")
        try {
            VaultStore(receiver).create(inner).close()
            PortableSettings("Dark",true).save(receiver)
            Plans(receiver.db,{day}){0L}.add(day,"保留计划",false)
            for (version in 1..8) {
                val old=LedgerBackup.decrypt(File(root,paths[version] ?: paths.getValue(7)).readBytes(),password)
                val doc=when(version) {
                    6 -> old.apply { put("format",6);plans.forEach(::remove) }
                    8 -> {
                        val ledger=JSONObject(old.toString()).apply {
                            listOf("format","module","createdAt").plus(plans).forEach(::remove)
                        }
                        val catalog=JSONObject().put("ledger",ledger).put("plans",JSONObject().also { p ->
                            plans.forEach { p.put(it,old.getJSONArray(it)) }
                        })
                        JSONObject().put("format",8).put("createdAt",0L).put("modules",catalog)
                    }
                    else -> old
                }
                val archive=LedgerBackup.open(LedgerBackup.decrypt(LedgerBackup.encrypt(doc,password),password))
                assertEquals(version,archive.format)
                val trial=LedgerBackup.trial(app,archive,setOf(BackupModule.LEDGER),target=receiver)
                assertTrue(LedgerBackup.confirmedRestore(receiver,trial,checkpoint))
                assertTrue(receiver.dao.books().isNotEmpty())
                assertEquals("保留计划",receiver.db.plans().onDay(day.toEpochDay()).single().title)
                assertEquals(PortableSettings("Dark",true),PortableSettings.read(receiver))
                assertTrue(VaultStore(receiver).unlock(inner).use { it.entries.isEmpty() })
            }
        } finally {receiver.db.close();inner.fill('\u0000');password.fill('\u0000')}
    }
}
