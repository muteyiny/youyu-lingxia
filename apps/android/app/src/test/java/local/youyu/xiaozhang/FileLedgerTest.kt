package local.youyu.xiaozhang

import android.database.sqlite.SQLiteException
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.Link
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import java.time.*
import java.util.concurrent.FutureTask
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileLedgerTest {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val folder=File("../../../tests/fixtures/p4-files")
    private val archive=File("build/reports/p4-files").apply {mkdirs()}
    private lateinit var db:Ledger
    private fun reopen(){db.db.close();open()}
    private fun open(){db=Ledger(Ledger.open(ctx,"file-qa.db")){1000L};db.initialize()}
    private fun disk(old:Boolean=false, work:()->Unit) {
        val task=FutureTask {
            if(old) {
                val path=ctx.getDatabasePath("file-qa.db")
                path.parentFile!!.mkdirs();File(folder,"batch3.db").copyTo(path)
            }
            open()
            try {work()}finally {db.db.close()}
        }
        Thread(task).start()
        try {task.get()}catch(e:java.util.concurrent.ExecutionException){throw e.cause!!}
    }
    private fun file(name:String)=StatementReader.read(File(folder,name).readBytes())
    private fun apply(f:StatementFile,id:String,choices:Map<Int,ImportChoice> = emptyMap(),book:String=DAILY):ImportPreview {
        val p=db.view().previewImport(f,book,choices)
        db.confirmImport(id,f,choices,p);return p
    }
    private fun state()=LedgerBackup.manifest(db).apply {remove("createdAt")}.toString()
    @Test fun ambiguousOptionalColumnsCannotHideASecondFee() {
        val required = "交易时间,交易类型,交易对方,收/支,金额(元),支付方式,当前状态,交易单号"
        for (columns in listOf("手续费（元）,手续费(元)", "商品,商品说明", "备注,备注")) {
            val input = "$required,$columns\n2026-12-01 12:00:00,信用卡还款,银行,支出,120,现金,还款成功,TEST-1234,0,3"
            val error = assertThrows(IllegalArgumentException::class.java) { StatementReader.read(input.toByteArray()) }
            assertTrue(error.message.orEmpty().contains("重复"))
        }
    }

    @Test fun sourcesPreciseAmountsMalformedAndXlsx() {
        val wx=file("微信虚构账单.csv")
        assertEquals(listOf(5000L,1230L,1230L),wx.entries.map {it.cents})
        assertEquals(7,wx.issues.single().line)
        val excel=file("微信虚构账单.xlsx")
        assertEquals(420L,excel.entries.single().cents)
        assertEquals(externalKey(StatementSource.WECHAT,"99000000000000001234"),excel.entries.single().key)
        assertEquals(LocalDateTime.of(1899,12,30,12,0).plusDays(46344),excel.entries.single().date)
        val ali=file("支付宝虚构账单.csv")
        assertEquals(StatementSource.ALIPAY,ali.source);assertTrue(ali.format.contains("GB18030"))
        assertEquals(6,ali.entries.size);assertEquals(11,ali.issues.single().line)
        assertTrue(ali.entries.last().memo.contains("第二行"))
        assertThrows(IllegalArgumentException::class.java){StatementReader.read("日期,金额\n今天,1".toByteArray())}
    }
    @Test fun exactWeakExistingSourceUndoAndFault()=disk {
        val wx=file("微信虚构账单.csv")
        val account=db.saveAccount(null,"测试现金","现金","",20000)
        val cat=db.dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}.id
        val first=wx.entries.first()
        db.save("observed",0,Draft(DAILY,Direction.EXPENSE,cat,null,first.cents,900,merchant="原始"))
        db.attachSource("observed",first.key)
        val correctedCategory=db.dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE" && it.id!=cat}.id
        db.save("observed",1,db.dao.latest("observed").draft().copy(memo="用户已核对",account=account,merchant="手动更正",category=correctedCategory))
        val p=apply(wx,"batch")
        assertEquals(2,p.count(ImportDisposition.NEW));assertEquals(1,p.count(ImportDisposition.MATCH))
        db.confirmImport("batch",wx,emptyMap(),p)
        assertEquals(1,db.dao.batches().size)
        val preserved=db.dao.latest("observed")
        assertEquals("用户已核对",preserved.memo);assertEquals(correctedCategory,preserved.categoryId)
        assertEquals(account,preserved.accountId);assertEquals("手动更正",preserved.merchant);assertEquals(2,preserved.version)
        val changed=p.rows[1].ticket
        db.save(changed,1,db.dao.latest(changed).draft().copy(account=account,category=cat))
        reopen()
        assertEquals(18770L,db.view().balances[account])
        val again=apply(wx,"again")
        assertEquals(3,again.count(ImportDisposition.MATCH))
        val before=db.view().undoScope("batch");assertEquals(1,before.count {it.remove})
        db.undoBatch("batch",before);reopen()
        assertEquals(3,db.view().previewImport(wx,DAILY,emptyMap()).count(ImportDisposition.MATCH))
        assertEquals(2,db.view().entries.count {it.deletedAt==null});assertEquals(18770L,db.view().balances[account])
        val raw=File(folder,"微信虚构账单.csv").readText()
        val head=raw.lines().take(3).joinToString("\n")+"\n"
        fun weak(prefix:String)=StatementReader.read((prefix+head+"2026-11-15 12:00:00,商户消费,书摊,书,支出,3.33,零钱,支付成功,,,\n").toByteArray())
        val f=weak("");val saved=apply(f,"weak")
        assertEquals(1,db.view().previewImport(f,DAILY,emptyMap()).count(ImportDisposition.MATCH))
        val g=weak("虚构说明\n")
        val pending=db.view().previewImport(g,DAILY,emptyMap());assertEquals(1,pending.count(ImportDisposition.REVIEW))
        val candidate=pending.rows.single()
        apply(g,"cross",mapOf(candidate.entry.line to ImportChoice(decision=ImportDisposition.MATCH,match=candidate.candidates.single())))
        assertFalse(db.view().undoScope("weak").single().remove)
        val target=saved.rows.single().ticket
        assertEquals(1,db.dao.latest(target).version)
        db.undoBatch("cross",db.view().undoScope("cross"));reopen()
        assertEquals(1,db.view().previewImport(g,DAILY,emptyMap()).count(ImportDisposition.REVIEW))
        LedgerBackup.trial(ctx,LedgerBackup.manifest(db))
        val ali=file("支付宝虚构账单.csv")
        val choices=ali.entries.filter {it.direction in listOf(Direction.EXPENSE,Direction.INCOME,Direction.REFUND)}.associate {it.line to ImportChoice(account=account)}
        val pre=state(); val balances=db.view().balances
        db.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER abort_import BEFORE INSERT ON import_items WHEN NEW.lineNumber=5 BEGIN SELECT RAISE(ABORT,'fiction'); END")
        assertThrows(SQLiteException::class.java){apply(ali,"crash",choices)}
        reopen();assertEquals(pre,state());assertEquals(balances,db.view().balances)
    }
    @Test fun mappedMovementsAnchorsAndNewRefundLink()=disk {
        val f=file("支付宝虚构账单.csv")
        val cash=db.saveAccount(null,"付款","现金","",100000)
        val savings=db.saveAccount(null,"转入","储蓄卡","",50000)
        val credit=db.saveAccount(null,"待还","信用卡","",50000)
        fun anchor(id:String,day:String) {
            val a=db.dao.account(id)
            a.anchorAt=LocalDate.parse(day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            db.dao.updateAccount(a)
        }
        anchor(cash,"2026-11-01");anchor(savings,"2026-11-19")
        val choices=f.entries.associate {e->e.line to ImportChoice(cash,when(e.direction){
            Direction.TRANSFER->savings;Direction.REPAYMENT->credit;else->null
        })}
        val trip=BudgetPeriod("import-trip",TRAVEL,BudgetCycle.DATES,LocalDate.parse("2026-10-31"),LocalDate.parse("2026-11-18"),20000,emptyMap())
        db.saveBudget(trip,null)
        val preview=apply(f,"movements",choices,TRAVEL)
        assertTrue(preview.rows.first().impact.contains("早于余额基准"))
        assertTrue(preview.rows.single {it.entry.direction==Direction.TRANSFER}.impact.contains("转入"))
        reopen();val v=db.view()
        assertEquals(94730L,v.balances[cash]);assertEquals(50000L,v.balances[savings]);assertEquals(40000L,v.balances[credit])
        assertEquals(0L,periodTotals(v.entries.filter {it.bookId==DAILY}).net)
        assertEquals(10000L,periodTotals(v.entries.filter {it.day.startsWith("2026-10")}).net)
        val last=v.budgetAmounts(v.budgets.single(),trip.end)
        assertEquals(7150L,last.net);assertEquals(12850L,last.remaining);assertEquals(12850L,last.daily)
        val after=v.budgetAmounts(trip,trip.end.plusDays(1))
        assertEquals(BudgetStatus.ENDED,after.status);assertEquals(last.remaining,after.remaining);assertNull(after.daily)
        val nov=periodTotals(v.entries.filter {it.day.startsWith("2026-11")})
        assertEquals(-2850L,nov.net);assertEquals(3000L,nov.refunded);assertEquals(8880L,nov.income)
        val refund=preview.rows.single {it.entry.direction==Direction.REFUND}.ticket
        val purchase=preview.rows.first().ticket
        db.save(refund,1,db.dao.latest(refund).draft().copy(original=purchase))
        val scope=db.view().undoScope("movements")
        assertTrue(scope.single {it.ticket==purchase}.reason.contains("新增关联"))
        assertFalse(scope.single {it.ticket==refund}.remove)
        db.undoBatch("movements",scope);reopen()
        assertEquals(2,db.view().entries.count {it.deletedAt==null})
        assertEquals(103000L,db.view().balances[cash]);assertEquals(50000L,db.view().balances[credit])
    }
    @Test fun migrateExistingRecoverAndDedupe()=disk(true) {
        assertEquals(EXPECTED_LEDGER_VERSION,db.db.openHelper.readableDatabase.version)
        db.db.close();ctx.getDatabasePath("file-qa.db").copyTo(File(archive,"migrated.db"),true);open()
        val oldState=state()
        for(path in listOf("tests/fixtures/p4/p3-fiction.yybook","tests/fixtures/p4-money/batch1.yybook",
            "tests/fixtures/qa-unit/android-p4-money/format3-fiction.yybook","tests/fixtures/qa-unit/android-p4-installments/format4-fiction.yybook")) {
            val doc=LedgerBackup.decrypt(File("../../../"+path).readBytes(),"fiction-only".toCharArray())
            LedgerBackup.trial(ctx,doc);LedgerBackup.restore(db,doc);reopen()
        }
        assertEquals(oldState,state());assertNotNull(db.dao.media(db.dao.latest("old-meal").mediaId))
        assertEquals(1,db.dao.sentReminders().size)
        val ali=file("支付宝虚构账单.csv")
        val plan=apply(ali,"ali")
        val doc=LedgerBackup.manifest(db);assertEquals(7,doc.getInt("format"))
        val encrypted=File(archive,"format7-fiction.yybook").apply {writeBytes(LedgerBackup.encrypt(doc,"fiction-only".toCharArray()))}
        val read=LedgerBackup.decrypt(encrypted.readBytes(),"fiction-only".toCharArray())
        LedgerBackup.trial(ctx,read)
        val saved=state()
        db.undoBatch("ali",db.view().undoScope("ali"));LedgerBackup.restore(db,read);reopen()
        assertEquals(saved,state());assertEquals(6,db.view().previewImport(ali,DAILY,emptyMap()).count(ImportDisposition.MATCH))
        val bad=JSONObject(read.toString());bad.getJSONArray("importItems").getJSONObject(0).put("evidenceKey","wrong")
        assertThrows(IllegalArgumentException::class.java){LedgerBackup.trial(ctx,bad)}
        db.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER abort_restore BEFORE INSERT ON import_items BEGIN SELECT RAISE(ABORT,'fixture'); END")
        assertThrows(SQLiteException::class.java){LedgerBackup.restore(db,read)}
        reopen();assertEquals(saved,state())
        val current=plan.rows.first {it.entry.direction==Direction.EXPENSE}
        val wallet=db.saveAccount(null,"新锚点","现金","",50000)
        val latest=db.dao.latest(current.ticket)
        db.save(current.ticket,latest.version,latest.draft().copy(account=wallet,at=900))
        assertEquals(50000L,db.view().balances[wallet])
    }
}
