package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import java.util.UUID
import javax.crypto.KeyGenerator
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class P310AccountTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication

    private fun click(label: String) {
        val match = hasText(label) and hasClickAction() and isEnabled()
        ui.waitUntil(label,30_000) { ui.onAllNodes(match).fetchSemanticsNodes().size == 1 }
        ui.onNode(match).performScrollTo().performClick()
    }

    private fun field(label: String) = ui.onNode(hasText(label) and hasSetTextAction()).performScrollTo()

    private fun saveForm() {
        val save = hasText("保存") and hasClickAction() and isEnabled()
        ui.waitUntil(30_000) { ui.onAllNodes(save).fetchSemanticsNodes().size == 1 }
        ui.onNode(save).assertIsDisplayed().performClick()
        ui.waitUntil(30_000) { ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun accountFormsSaveEditAndClearBankAndNotes() {
        ActivityScenario.launch(MainActivity::class.java).use {
            click("添加资金账户")
            field("账户名称").performTextReplacement("虚构资金")
            field("机构名称（选填）").performTextReplacement("示例机构甲")
            field("账户备注（选填）").performTextReplacement("首行\n第二行")
            field("当前余额（可留空）").performTextReplacement("12.35")
            saveForm()
            ui.onNodeWithContentDescription("展开资金账户").performScrollTo().assertIsDisplayed().performClick()
            click("虚构资金")
            field("机构名称（选填）").assert(hasText("示例机构甲"))
            field("账户备注（选填）").assert(hasText("首行\n第二行"))
            field("机构名称（选填）").performTextReplacement("示例机构乙")
            field("账户备注（选填）").performTextClearance()
            saveForm()
            ui.selectWalletGroup("信用账户")
            click("添加信用账户")
            field("账户名称").performTextReplacement("虚构信用")
            field("机构名称（选填）").performTextReplacement("示例发卡方")
            field("账户备注（选填）").performTextReplacement("仅供测试")
            saveForm()
            ui.openAccountCards("信用账户")
            click("虚构信用")
            click("编辑账户资料")
            field("机构名称（选填）").assert(hasText("示例发卡方"))
            field("账户备注（选填）").assert(hasText("仅供测试"))
            field("机构名称（选填）").performTextClearance()
            saveForm()
        }
        onDisk {
            val assets = app.ledger.dao.accounts().associateBy { it.name }
            assertEquals("示例机构乙",assets.getValue("虚构资金").institution)
            assertEquals("",assets.getValue("虚构资金").note)
            assertEquals(1235L,app.ledger.view().balances.getValue(assets.getValue("虚构资金").id))
            assertEquals("",assets.getValue("虚构信用").institution)
            assertEquals("仅供测试",assets.getValue("虚构信用").note)
            assertNull(assets.getValue("虚构信用").anchorCents)
        }
    }

    @Test fun omittedFieldsAndBoundsSurviveReopenAndEncryptedLedgerRestore(): Unit = onDisk {
        val filename = "p310-source"
        val source = Ledger(Ledger.open(app,filename))
        val bank = "测".repeat(64)
        val note = "注".repeat(1000)
        val id: String
        try {
            source.initialize()
            id = source.saveAccount(null,"虚构卡","储蓄卡","4321",2500,bank,note)
            source.saveAccount(id,"更名虚构卡","储蓄卡","1234",null)
            assertThrows(IllegalArgumentException::class.java) {
                source.saveAccount(id,"不应写入","储蓄卡","1111",null,bank+"字","")
            }
            assertThrows(IllegalArgumentException::class.java) {
                source.saveAccount(id,"不应写入","储蓄卡","2222",null,"",note+"字")
            }
        } finally { source.db.close() }
        val reopened = Ledger(Ledger.open(app,filename))
        val receiver = Ledger(Ledger.open(app,"p310-receiver"))
        val password = UUID.randomUUID().toString().toCharArray()
        try {
            val stored = reopened.dao.account(id)
            assertEquals("更名虚构卡",stored.name)
            assertEquals("1234",stored.tail)
            assertEquals(bank,stored.institution)
            assertEquals(note,stored.note)
            receiver.initialize()
            val selection = setOf(BackupModule.LEDGER)
            val encrypted = LedgerBackup.encrypt(LedgerBackup.export(reopened,selection),password)
            val archive = LedgerBackup.open(LedgerBackup.decrypt(encrypted,password))
            val trial = LedgerBackup.trial(app,archive,selection,target=receiver)
            val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            assertTrue(LedgerBackup.confirmedRestore(receiver,trial,RecoveryCopy(app,receiver) { key }))
            assertEquals(bank,receiver.dao.account(id).institution)
            assertEquals(note,receiver.dao.account(id).note)
            assertEquals(2500L,receiver.view().balances.getValue(id))

            val invalid = LedgerBackup.export(reopened,selection)
            invalid.getJSONObject("modules").getJSONObject("ledger").getJSONArray("fundingAccounts")
                .getJSONObject(0).put("institution",bank+"字")
            assertThrows(IllegalArgumentException::class.java) {
                LedgerBackup.trial(app,LedgerBackup.open(invalid),selection,target=receiver)
            }
            assertEquals(bank,receiver.dao.account(id).institution)
            assertEquals(note,receiver.dao.account(id).note)
        } finally { password.fill('\u0000'); reopened.db.close(); receiver.db.close() }
    }
}
