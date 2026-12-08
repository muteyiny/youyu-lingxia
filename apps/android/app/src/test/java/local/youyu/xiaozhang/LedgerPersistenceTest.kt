package local.youyu.xiaozhang

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.FutureTask
import javax.crypto.AEADBadTagException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import local.youyu.xiaozhang.store.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LedgerPersistenceTest {
    private val context: Context get()=RuntimeEnvironment.getApplication()
    private val filename="fiction-"+UUID.randomUUID()+".db"
    private val time=1_795_000_000_000L
    private lateinit var ledger: Ledger
    private fun open() {ledger=Ledger(Ledger.open(context,filename)){time};ledger.initialize()}
    private fun reopen() {ledger.db.close();open()}
    private fun testDb(block: ()->Unit) {
        val work=FutureTask { open();try {block()} finally {ledger.db.close()} }
        Thread(work).start()
        try {work.get()} catch(e:java.util.concurrent.ExecutionException){throw e.cause!!}
    }
    private fun account(label: String, balance: Long?)=ledger.saveAccount(null,label,"零钱","",balance)
    private fun draft(a: String?,cents: Long=1234,at: Long=time+1000,book: String=DAILY,type: Direction=Direction.EXPENSE)=
        Draft(book,type,ledger.dao.categories().first {it.bookId==book && it.direction==type.name}.id,a,cents,at,merchant="虚构面馆")
    private fun balance(a: String)=ledger.view().balances.getValue(a)
    private fun image(): ByteArray = ByteArrayOutputStream().use { out->
        val b=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
        b.eraseColor(android.graphics.Color.BLUE);assertTrue(b.compress(Bitmap.CompressFormat.JPEG,80,out));b.recycle()
        out.toByteArray()
    }
    @Test fun qa04_diskReopenExpenseAndUndo()=testDb {
        assertTrue(ledger.view().accounts.isEmpty()); assertTrue(ledger.view().entries.isEmpty())
        val a=account("微信零钱",268050)
        ledger.save("meal",0,draft(a,Money.parse("12.34")))
        assertEquals(266816L,balance(a));reopen()
        assertEquals(266816L,balance(a));assertEquals(1234L,ledger.view().entries.single().cents)
        ledger.undo("meal",1);reopen();assertEquals(268050L,balance(a))
        assertNotNull(ledger.view().entries.single().deletedAt);assertTrue(ledger.dao.impacts().isEmpty())
    }
    @Test fun qa05_editMoveDeleteRestoreAndUndo()=testDb {
        val a=account("同名卡",5000);val b=account("同名卡",3000)
        val before=ledger.view()
        assertNotEquals(before.accountCaption(before.account(a)!!),before.accountCaption(before.account(b)!!))
        ledger.save("t",0,draft(a,1000));ledger.save("t",1,draft(a,1500));assertEquals(3500L,balance(a))
        ledger.save("t",2,draft(b,700));assertEquals(5000L,balance(a));assertEquals(2300L,balance(b))
        assertThrows(IllegalArgumentException::class.java){ledger.save("t",2,draft(a,1))}
        ledger.recycle("t",3,false);assertEquals(3000L,balance(b))
        ledger.recycle("t",4,true);assertEquals(2300L,balance(b))
        ledger.undo("t",5);ledger.undo("t",6);ledger.undo("t",7)
        assertEquals(3500L,balance(a));assertEquals(3000L,balance(b))
        assertEquals(1,ledger.dao.impacts().size);assertEquals(8,ledger.dao.latest("t").version)
    }
    @Test fun qa06_pendingUnknownAndZero()=testDb {
        val unknown=account("余额待完善",null);val zero=account("零余额",0)
        assertNull(balance(unknown));assertEquals(0L,balance(zero))
        ledger.save("pending",0,draft(null));assertEquals(1234,ledger.view().entries.single().cents)
        assertEquals(0,ledger.dao.impacts().size)
        ledger.save("pending",1,draft(unknown));assertNull(balance(unknown))
        assertEquals(listOf(0L),ledger.view().balances.values.filterNotNull());assertEquals(1,ledger.view().entries.size)
        ledger.saveAccount(unknown,"完善余额","零钱","",268050)
        ledger.save("pending",2,draft(zero));assertEquals(-1234L,balance(zero));assertEquals(268050L,balance(unknown))
        assertEquals(1,ledger.dao.impacts().size)
    }
    @Test fun qa07_crossBookAndRename()=testDb {
        val a=account("银行卡",10000)
        ledger.save("food",0,draft(a,3500));ledger.save("rail",0,draft(a,2500,book="travel"))
        ledger.save("wage",0,draft(a,8000,type=Direction.INCOME))
        ledger.saveAccount(a,"新卡名","储蓄卡","1234",null)
        val v=ledger.view();assertEquals(1,v.accounts.size);assertEquals(12000L,balance(a))
        assertEquals(listOf(3500L,8000L),v.entries.filter {it.bookId==DAILY}.map {it.cents}.sorted())
        assertEquals(2500L,v.entries.single {it.bookId=="travel"}.cents)
        assertTrue(v.entries.all {v.account(it.accountId)?.name=="新卡名"})
    }
    @Test fun qa08_realFailureRollsBackMediaRevisionAndImpact()=testDb {
        val a=account("虚构账户",10000);ledger.save("t",0,draft(a,1000))
        val sql=ledger.db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER injected BEFORE INSERT ON impacts BEGIN SELECT RAISE(ABORT,'fictional write fault'); END")
        assertThrows(SQLiteException::class.java) {ledger.save("t",1,draft(a,2000),image())}
        assertThrows(SQLiteException::class.java) {ledger.save("new",0,draft(a,2000))}
        reopen();assertEquals(1,ledger.view().entries.size);assertEquals(1,ledger.dao.latest("t").version)
        assertEquals(9000L,balance(a))
        val manifest=LedgerBackup.manifest(ledger)
        assertEquals(0,manifest.getJSONArray("images").length());assertEquals(1,manifest.getJSONArray("transactions").length())
        listOf("0","-1","1e3","1.234","1000000000","1,234","").forEach {
            assertThrows(IllegalArgumentException::class.java){Money.parse(it)}
        }
        assertEquals(MAX_CENTS,Money.parse("999999999.99"))
    }
    @Test fun qa09_beforeAtAfterAnchorAndEditAcrossIt()=testDb {
        val a=account("银行卡",10000)
        ledger.save("old",0,draft(a,5000,time-86400000));assertEquals(10000L,balance(a))
        assertEquals(5000L,ledger.view().entries.single().cents)
        ledger.save("old",1,draft(a,5000,time));assertEquals(5000L,balance(a))
        ledger.save("old",2,draft(a,4000,time-1));assertEquals(10000L,balance(a))
        ledger.undo("old",3);assertEquals(5000L,balance(a))
    }
    @Test fun qa25_backupTrialWrongPasswordDamageInterruptedRestoreAndMedia()=testDb {
        val a=account("微信零钱",268050)
        val picture=image()
        ledger.save("meal",0,draft(a),picture);ledger.profile("虚构昵称",false,picture)
        val id=ledger.dao.latest("meal").mediaId
        val pass="fiction-test-2026".toCharArray()
        val bytes=LedgerBackup.encrypt(LedgerBackup.manifest(ledger),pass)
        ledger.save("meal",1,draft(a,4000).copy(media=id))
        fun unchanged() {
            reopen();assertEquals(264050L,balance(a));assertEquals(2,ledger.dao.latest("meal").version)
            assertEquals(id,ledger.dao.latest("meal").mediaId);assertArrayEquals(picture,ledger.dao.media(id).jpeg)
            assertFalse(ledger.view().profile.attachments)
        }
        assertThrows(AEADBadTagException::class.java){LedgerBackup.decrypt(bytes,"incorrect-pass".toCharArray())};unchanged()
        val damaged=bytes.clone();damaged[damaged.lastIndex]=(damaged.last().toInt() xor 1).toByte()
        assertThrows(AEADBadTagException::class.java){LedgerBackup.decrypt(damaged,pass)};unchanged()
        val doc=LedgerBackup.decrypt(bytes,pass)
        assertTrue(LedgerBackup.trial(context,doc).contains("1 笔有效账单"));unchanged()
        val invalid=JSONObject(doc.toString())
        invalid.getJSONArray("history").getJSONObject(0).put("cents",-1)
        assertThrows(IllegalArgumentException::class.java){LedgerBackup.trial(context,invalid)};unchanged()
        ledger.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER interrupted BEFORE INSERT ON impacts BEGIN SELECT RAISE(ABORT,'stop restore'); END")
        assertThrows(SQLiteException::class.java){LedgerBackup.restore(ledger,doc)};unchanged()
        ledger.db.openHelper.writableDatabase.execSQL("DROP TRIGGER interrupted")
        LedgerBackup.restore(ledger,doc);reopen()
        assertEquals(266816L,balance(a));assertEquals(1,ledger.dao.latest("meal").version)
        assertArrayEquals(picture,ledger.dao.media(ledger.dao.latest("meal").mediaId).jpeg)
        assertArrayEquals(picture,ledger.dao.media(ledger.view().profile.avatarId).jpeg)
        assertFalse(ledger.view().profile.attachments);ledger.undo("meal",1);assertEquals(268050L,balance(a))
    }
    @Test fun reservedRelationsRequireExistingTransactionsAndUniqueEvidence()=testDb {
        val a=account("虚构卡 A",5000);val b=account("虚构卡 B",5000)
        ledger.save("first",0,draft(a));ledger.save("second",0,draft(b))
        val sql=ledger.db.openHelper.writableDatabase
        sql.execSQL("INSERT INTO links(id,ticketId,relation,relatedId,linkedCents) VALUES('l1','first','refund','second',100)")
        sql.execSQL("INSERT INTO links(id,ticketId,relation,evidenceKey) VALUES('l2','first','observation','fixture/123')")
        assertThrows(SQLiteException::class.java){sql.execSQL("INSERT INTO links(id,ticketId,relation,evidenceKey) VALUES('l3','second','observation','fixture/123')")}
        assertThrows(SQLiteException::class.java){sql.execSQL("INSERT INTO links(id,ticketId,relation,relatedId) VALUES('l4','first','refund','missing')")}
        sql.execSQL("INSERT INTO impacts(ticketId,accountId,delta,occurredAt) VALUES('first',?,1234,?)",arrayOf(b,time))
        assertEquals(2,ledger.dao.impacts().count {it.ticketId=="first"})
    }
    @Test fun actualSchemaOneWithAccountAndExpenseMigratesToCurrent()=testDb {
        ledger.db.close()
        val name="migration-"+UUID.randomUUID()+".db"
        val schema=JSONObject(File("../../../apps/android/app/schemas/local.youyu.xiaozhang.store.LedgerDb/1.json").readText()).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name),null).use { old->
            val entities=schema.getJSONArray("entities")
            for(i in 0 until entities.length()) {
                val e=entities.getJSONObject(i);val table=e.getString("tableName")
                fun ddl(s:String)=old.execSQL(s.replace("$"+"{TABLE_NAME}",table))
                ddl(e.getString("createSql"))
                e.optJSONArray("indices")?.let { indices ->
                    for(j in 0 until indices.length()) ddl(indices.getJSONObject(j).getString("createSql"))
                }
            }
            val setup=schema.getJSONArray("setupQueries")
            for(i in 0 until setup.length()) old.execSQL(setup.getString(i))
            old.execSQL("INSERT INTO books VALUES('daily','日常账本')")
            old.execSQL("INSERT INTO accounts(id,name,kind,tail,anchorCents,anchorAt) VALUES('a','虚构卡','零钱','',268050,0)")
            old.execSQL("INSERT INTO categories(id,name,bookId,direction) VALUES('c','餐饮','daily','EXPENSE')")
            old.execSQL("INSERT INTO profile VALUES(1,'虚构',NULL,1)")
            old.execSQL("INSERT INTO tickets(id) VALUES('t')")
            old.execSQL("""INSERT INTO revisions(ticketId,version,parentVersion,bookId,direction,categoryId,accountId,cents,
                occurredAt,day,merchant,memo,modifiedAt) VALUES('t',1,0,'daily','EXPENSE','c','a',1234,1000,'1970-01-01','','',1000)""")
            old.execSQL("INSERT INTO impacts(ticketId,accountId,delta,occurredAt) VALUES('t','a',-1234,1000)")
            old.version=1
        }
        ledger=Ledger(Ledger.open(context,name))
        assertEquals(EXPECTED_LEDGER_VERSION,ledger.db.openHelper.readableDatabase.version)
        assertEquals(266816L,balance("a"))
        assertEquals("ordinary",LedgerBackup.manifest(ledger).getJSONArray("transactions").getJSONObject(0).getString("role"))
        ledger.undo("t",1);assertEquals(268050L,balance("a"))
    }
}
