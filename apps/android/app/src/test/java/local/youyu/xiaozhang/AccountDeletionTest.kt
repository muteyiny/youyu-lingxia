package local.youyu.xiaozhang

import android.database.sqlite.SQLiteException
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.ui.LedgerModel
import java.time.YearMonth
import javax.crypto.KeyGenerator
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class AccountDeletionTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication

    private fun database(test: Ledger.() -> Unit): Unit = onDisk {
        val store = Ledger(Ledger.open(app, "account-removal.db")) { 10_000L }
        try {
            store.initialize()
            store.test()
        } finally {
            store.db.close()
        }
    }

    private fun Ledger.roundTrip(test: Ledger.() -> Unit) {
        val selected = setOf(BackupModule.LEDGER)
        val doc = LedgerBackup.export(this, selected)
        assertEquals(14, doc.getInt("format"))
        assertFalse(doc.toString().contains("删除对象"))
        val target = Ledger(Ledger.open(app, "account-restored.db")) { 10_000L }
        try {
            target.initialize()
            val trial = LedgerBackup.trial(app, LedgerBackup.open(doc), selected, target = target)
            val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            assertTrue(LedgerBackup.confirmedRestore(target, trial, RecoveryCopy(app, target) { key }))
            target.test()
        } finally {
            target.db.close()
        }
    }

    @Test fun keepingBillsAcrossBooksAndTrashPreservesTotalsAndSource() = database {
        val id = saveAccount(null, "删除对象", "现金", "", 25_000)
        val other = saveAccount(null, "备用现金", "现金", "", 5_000)
        val expense = view().categoryChoices(DAILY, Direction.EXPENSE).first().id
        val income = view().categoryChoices(TRAVEL, Direction.INCOME).first().id
        val key = "WECHAT:id:" + "a".repeat(64)
        save("one", 0, Draft(DAILY, Direction.EXPENSE, expense, id, 345, 10_001, merchant = "小吃"), sourceKey = key)
        save("two", 0, Draft(TRAVEL, Direction.INCOME, income, id, 700, 10_001))
        save("three", 0, Draft(DAILY, Direction.EXPENSE, expense, id, 90, 10_001))
        recycle("three", 1, false)
        val before = periodTotals(view().entries)
        val shown = previewAccountDeletion(id)
        assertEquals(3, shown.bills.size)
        deleteAccount(shown, keepBills = true)
        assertNull(dao.account(id))
        assertEquals(before, periodTotals(view().entries))
        assertEquals("小吃", dao.latest("one").merchant)
        assertTrue(view().entries.all { it.accountId == null })
        assertEquals("one", dao.byEvidence(key).ticketId)
        roundTrip {
            assertNull(dao.account(id))
            assertEquals(before, periodTotals(view().entries))
            recycle("three", dao.latest("three").version, true)
            undo("one", dao.latest("one").version)
            assertNull(dao.latest("one").accountId)
            val pending = dao.latest("one")
            save("one", pending.version, pending.draft().copy(account = other))
            assertEquals(4655L, view().balances[other])
        }
    }

    @Test fun purgeIncludesRefundAndRepaymentAndRecalculatesOtherAccount() = database {
        val credit = saveAccount(null, "删除对象", "信用卡", "", 0)
        val cash = saveAccount(null, "还款现金", "现金", "", 30_000)
        val cat = view().categoryChoices(DAILY, Direction.EXPENSE).first().id
        val schedule = scheduleTerms(8_000, 2, 0, YearMonth.of(2026, 12), defaultBilling(credit))
        save("purchase", 0, Draft(DAILY, Direction.EXPENSE, cat, credit, 8_000, 10_001), schedule = schedule)
        save("refund", 0, Draft(DAILY, Direction.REFUND, cat, cash, 500, 10_002, original = "purchase"))
        save("repay", 0, Draft(DAILY, Direction.REPAYMENT, cat, cash, 1_000, 10_003, otherAccount = credit, fee = 50),
            shares = distribute(view().dues(), 1_000, 0))
        val preview = previewAccountDeletion(credit)
        assertEquals(setOf("purchase", "refund", "repay"), preview.bills.map { it.id }.toSet())
        assertEquals(29_450L, preview.otherBalances.getValue(cash).before)
        assertEquals(30_000L, preview.otherBalances.getValue(cash).after)
        assertThrows(IllegalArgumentException::class.java) { deleteAccount(preview, true) }
        assertNotNull(dao.account(credit))
        deleteAccount(preview, false)
        assertNull(dao.account(credit))
        assertEquals(30_000L, view().balances[cash])
        assertTrue(view().dues().isEmpty())
        assertTrue(view().entries.all { it.ticketId in view().purgedTickets })
        roundTrip {
            assertNull(dao.account(credit))
            assertEquals(30_000L, view().balances[cash])
            assertEquals(0, periodTotals(view().entries).net)
        }
    }

    @Test fun stalePreviewAndMidTransactionFailureLeaveBillsAndBalanceIntact() = database {
        val id = saveAccount(null, "现金", "现金", "", 50_000)
        val other = saveAccount(null, "转入卡", "储蓄卡", "", 100)
        val stale = previewAccountDeletion(id)
        save("transfer", 0, Draft(DAILY, Direction.TRANSFER, null, id, 250, 10_002, otherAccount = other))
        assertThrows(IllegalArgumentException::class.java) { deleteAccount(stale, false) }
        val current = previewAccountDeletion(id)
        assertTrue(current.bills.single().blocksKeeping)
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_remove BEFORE DELETE ON accounts BEGIN SELECT RAISE(ABORT,'test rollback'); END")
        assertThrows(SQLiteException::class.java) { deleteAccount(current, false) }
        assertEquals(current, previewAccountDeletion(id))
        assertNull(dao.latest("transfer").deletedAt)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_remove")
        deleteAccount(current, false)
        assertEquals(100L, view().balances[other])
        assertNull(dao.latest("transfer"))
    }

    @Test fun actualSchema28AccountsMigrateAsVisible() = onDisk {
        val schema = org.json.JSONObject(java.io.File(
            "schemas/local.youyu.xiaozhang.store.LedgerDb/28.json"
        ).readText()).getJSONObject("database")
        val file = app.getDatabasePath("old-account.db")
        file.parentFile!!.mkdirs()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                fun create(sql: String) = old.execSQL(sql.replace("$" + "{TABLE_NAME}", entity.getString("tableName")))
                create(entity.getString("createSql"))
                entity.optJSONArray("indices")?.let { indices ->
                    for (j in 0 until indices.length()) create(indices.getJSONObject(j).getString("createSql"))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
            old.execSQL("INSERT INTO accounts(id,name,kind,tail,anchorCents,anchorAt) VALUES ('old','旧储蓄卡','储蓄卡','4321',3200,10)")
            old.version = 28
        }
        val opened = Ledger(Ledger.open(app, file.name))
        try {
            opened.initialize()
            assertEquals(29, opened.db.openHelper.readableDatabase.version)
            assertEquals(3200L, opened.view().balances["old"])
            assertEquals("4321", opened.dao.account("old").tail)
            opened.deleteAccount(opened.previewAccountDeletion("old"), false)
            assertFalse(opened.dao.hasRemovedAccounts())
            assertNull(opened.dao.historicalAccount("old"))
        } finally {
            opened.db.close()
        }
    }

    private fun openWalletAccount(group: String, name: String) {
        val toggle = hasText("⇄") and hasClickAction()
        ui.waitUntil(20_000) { ui.onAllNodes(toggle).fetchSemanticsNodes().size == 1 }
        if (ui.onAllNodes(toggle and hasText(group)).fetchSemanticsNodes().isNotEmpty()) {
            ui.onNode(toggle).performClick()
        }
        ui.waitUntil(20_000) {
            ui.onAllNodes(toggle and hasText("$group ", substring = true)).fetchSemanticsNodes().size == 1
        }
        val expand = SemanticsMatcher.keyIsDefined(SemanticsActions.Expand)
        if (ui.onAllNodes(expand).fetchSemanticsNodes().isNotEmpty()) {
            ui.onNode(expand).performSemanticsAction(SemanticsActions.Expand)
        }
        val expanded = SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse)
        ui.waitUntil(20_000) { ui.onAllNodes(expanded).fetchSemanticsNodes().size == 1 }
        val card = hasText(name) and hasClickAction() and hasAnyAncestor(expanded)
        assertEquals(ui.onNode(expanded).printToString(), 1, ui.onAllNodes(card).fetchSemanticsNodes().size)
        ui.onNode(card).performScrollTo().performClick()
    }

    @Test fun creditDetailDisplaysBlockerAndCanPermanentlyDelete() {
        val credit = onDisk {
            val store = app.ledger
            store.initialize()
            val id = store.saveAccount(null, "信用删除样本", "信用卡", "", 3000)
            val cash = store.saveAccount(null, "还款用现金", "现金", "", 50_000)
            store.save("ui-pay", 0, Draft(DAILY, Direction.REPAYMENT, null, cash, 500,
                System.currentTimeMillis(), otherAccount = id))
            id
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            openWalletAccount("信用", "信用删除样本")
            ui.onNodeWithText("删除账户").performScrollTo().performClick()
            ui.waitUntil(20_000) { ui.onAllNodesWithText("继续").fetchSemanticsNodes().size == 1 }
            ui.onNodeWithText("继续").performClick()
            ui.onNodeWithText("保留账单并删除账户").assertIsNotEnabled()
            ui.onNodeWithText("同时永久删除 1 笔账单").performClick()
            ui.waitUntil(20_000) { onDisk { app.ledger.dao.account(credit) == null } }
            assertNull(onDisk { app.ledger.dao.latest("ui-pay") })
            ui.onNodeWithText("如何处理关联账单？").assertDoesNotExist()
        }
    }

    @Test fun twoConfirmationsCanCancelAndThenKeepFromActualWallet() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            lateinit var model: LedgerModel
            scene.onActivity { model = ViewModelProvider(it)[LedgerModel::class.java] }
            ui.waitUntil(20_000) { ui.waitForIdle(); model.data != null && !model.busy }
            var id = ""
            scene.onActivity {
                model.run({
                    val store = model.store
                    val account = store.saveAccount(null, "界面删除样本", "现金", "", 2000)
                    val cat = store.view().categoryChoices(DAILY, Direction.EXPENSE).first().id
                    store.save("ui-kept", 0, Draft(DAILY, Direction.EXPENSE, cat, account, 200, System.currentTimeMillis()))
                    account
                }) { id = it }
            }
            ui.waitUntil(20_000) { ui.waitForIdle(); id.isNotEmpty() && model.data?.account(id) != null }
            assertNotNull(onDisk { model.store.dao.account(id) })
            openWalletAccount("资金", "界面删除样本")
            fun open() {
                ui.onNodeWithText("删除账户").performScrollTo().performClick()
                ui.waitUntil(20_000) { ui.onAllNodesWithText("继续").fetchSemanticsNodes().size == 1 }
            }
            open()
            ui.onNodeWithText("取消").performClick()
            open()
            ui.onNodeWithText("继续").performClick()
            ui.onNodeWithText("取消").performClick()
            assertNotNull("取消后账单及其账户仍在", onDisk { model.store.dao.account(id) })
            assertEquals(id, onDisk { model.store.dao.latest("ui-kept").accountId })
            open()
            ui.onNodeWithText("继续").performClick()
            ui.onNodeWithText("保留账单并删除账户").performClick()
            ui.waitUntil(20_000) { onDisk { model.store.dao.account(id) == null } }
            assertNull(onDisk { model.store.dao.latest("ui-kept").accountId })
        }
    }
}
