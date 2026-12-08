package local.youyu.xiaozhang

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.LedgerModel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.*
import java.util.concurrent.CountDownLatch

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InstallmentScreensTest {
    @get:Rule val ui=createEmptyComposeRule()
    private fun wait(s:String)=ui.waitUntil(16000){ui.onAllNodesWithText(s).fetchSemanticsNodes().isNotEmpty()}
    private fun openHome(s:String) {
        ui.openAccountCards("信用账户")
        wait(s)
        ui.onNode(hasText(s) and !hasAnyAncestor(isDialog())).performScrollTo().performClick()
    }
    private fun button(s:String,fixed:Boolean=false) {
        val node=ui.onNode(hasText(s) and hasAnyAncestor(isDialog()) and hasClickAction())
        if(!fixed) node.performScrollTo()
        node.performClick();ui.waitForIdle()
    }
    private fun close() {button("关闭",true);ui.waitUntil(12000){ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()}}
    private fun seed(scene:ActivityScenario<MainActivity>) {
        lateinit var model:LedgerModel
        scene.onActivity {model=ViewModelProvider(it)[LedgerModel::class.java]}
        ui.waitUntil(18000){ui.waitForIdle();model.data!=null && !model.busy}
        val latch=CountDownLatch(1)
        scene.onActivity {act->model.run({
            val store=model.store
            val db=androidx.room.Room.inMemoryDatabaseBuilder(act.application,LedgerDb::class.java).build()
            try {val empty=Ledger(db);empty.initialize();LedgerBackup.restore(store,LedgerBackup.manifest(empty))} finally {db.close()}
            val wallet=store.saveAccount(null,"测试钱包","现金","",100000)
            val card=store.saveAccount(null,"测试分期卡","信用卡","",0)
            store.saveAccount(null,"零欠款卡","信用卡","",0);store.saveAccount(null,"待完善卡","白条","",null)
            val rule=defaultBilling(card).apply {statementNumber=1;dueNumber=20;monthOffset=0}
            store.saveBilling(rule)
            val cat=store.dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}.id
            val at=System.currentTimeMillis()
            store.save("visual-purchase",0,Draft(DAILY,Direction.EXPENSE,cat,card,20000,at,LocalDate.of(2026,11,1),"样品相机"),
                schedule=scheduleTerms(20000,2,0,YearMonth.of(2026,11),rule))
            store.save("visual-pay",0,Draft(DAILY,Direction.REPAYMENT,null,wallet,12000,at,LocalDate.of(2026,11,2),otherAccount=card),
                shares=distribute(store.view().dues(),12000,0))
        }){latch.countDown()}}
        ui.waitUntil(20000){ui.waitForIdle();assertNull(model.error);latch.count==0L}
    }
    @Test fun captureThreeWidthsAtTwoTextSizes() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication() as Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        for(width in listOf(320,390,430)) for(scale in listOf(1f,1.35f)) {
            RuntimeEnvironment.setQualifiers("zh-rCN-w${width}dp-h844dp-mdpi")
            RuntimeEnvironment.setFontScale(scale)
            ActivityScenario.launch(MainActivity::class.java).use {scene->
                seed(scene)
                fun shot(name:String) {
                    ui.waitForIdle()
                    scene.onActivity {activity->
                        val root=activity.window.decorView
                        assertEquals(width,root.width)
                        assertEquals(scale,activity.resources.configuration.fontScale,0.01f)
                        val image=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
                        val canvas=Canvas(image);root.draw(canvas)
                        requireNotNull(ShadowDialog.getShownDialogs().last {it.isShowing}.window).decorView.draw(canvas)
                        val out=File("build/reports/installments/screens").apply {mkdirs()}
                        val size=if(scale==1f) "100" else "135"
                        File(out,"native-$width-$size-$name.png").outputStream().use {assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))}
                        image.recycle()
                    }
                }
                openHome("测试分期卡");wait("账期与还款提醒");shot("credit")
                button("样品相机 · 2 期 · 剩余 ¥80.00");wait("未还本金");shot("terms");close()
                openHome("测试分期卡");button("账期与还款提醒");wait("保存账期与提醒");shot("settings")
                ui.onNodeWithText("保存账期与提醒").assertIsDisplayed();shot("reminders");close()
                openHome("测试分期卡");button("记一笔还款",true)
                ui.onNodeWithContentDescription("实际支付（元）").performScrollTo().performTextReplacement("50")
                button("付款账户 · 请选择");ui.onNodeWithText("测试钱包 · 现金").performClick()
                wait("本金 ¥50.00 · 费用 ¥0.00")
                ui.onNodeWithText("本金 ¥50.00 · 费用 ¥0.00").performScrollTo();shot("repayment");close()
                openHome("零欠款卡");wait("账期与还款提醒");shot("zero");close()
                openHome("待完善卡");wait("账期与还款提醒");shot("unknown");close()
            }
        }
    }
}
