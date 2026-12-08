package local.youyu.xiaozhang

import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import java.io.File
import java.util.concurrent.CountDownLatch
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.LedgerModel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(application=P75ScreensApplication::class,sdk=[35],qualifiers="zh-rCN-w320dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class HomeCardGesturesTest:FileUiActions() {
    @Test fun walletCardsFollowTheFingerAndRememberEachGroupsFront() {
        val app=RuntimeEnvironment.getApplication() as YouyuApplication
        val previous=app.resources.configuration.fontScale
        val scaleSetting=Settings.Global.ANIMATOR_DURATION_SCALE
        val originalScale=Settings.Global.getString(app.contentResolver,scaleSetting)
        try {
            RuntimeEnvironment.setFontScale(1.35f)
            Settings.Global.putFloat(app.contentResolver,scaleSetting,1f)
            ActivityScenario.launch(MainActivity::class.java).use {scene ->
                lateinit var model:LedgerModel
                scene.onActivity {model=ViewModelProvider(it)[LedgerModel::class.java]}
                fun write(work:Ledger.()->Unit) {
                    ui.waitUntil(20000) {ui.waitForIdle();model.data!=null && !model.busy}
                    val done=CountDownLatch(1)
                    scene.onActivity {model.run({model.store.work()}) {done.countDown()}}
                    ui.waitUntil(20000) {ui.waitForIdle();assertNull(model.error);done.count==0L}
                }
                fun front(label:String)=ui.onNode(hasText(label) and hasClickAction())
                fun handle(expanded:Boolean=false)=ui.onNodeWithContentDescription(if(expanded) "收起资金账户" else "展开资金账户")
                fun swipeCard(node:SemanticsNodeInteraction,dy:Float) = node.performTouchInput {
                    down(center)
                    moveTo(center + Offset(0f,dy),120L)
                    up()
                }
                fun nextByReader(group:String="资金账户") {
                    val action=ui.onNodeWithContentDescription("展开"+group).fetchSemanticsNode().config[SemanticsActions.CustomActions].single {it.label=="下一张卡片"}
                    ui.runOnIdle { assertTrue(action.action()) }
                }
                write {
                    val empty=androidx.room.Room.inMemoryDatabaseBuilder(app,LedgerDb::class.java).build()
                    try { val fresh=Ledger(empty);fresh.initialize();LedgerBackup.restore(this,LedgerBackup.manifest(fresh)) }
                    finally { empty.close() }
                }
                val net=ui.onNodeWithText("净资产")
                net.assert(hasText("暂无已知余额"))
                handle().assertDoesNotExist()
                swipeCard(net,-100f)
                net.performScrollTo().assert(hasText("暂无已知余额"))
                handle().assertDoesNotExist()
                ui.selectWalletGroup("信用账户")
                ui.onNodeWithText("总欠款").assert(hasText("暂无信用账户"))
                ui.onNodeWithContentDescription("展开信用账户").assertDoesNotExist()
                ui.selectWalletGroup("资金账户")
                var first=""
                write {
                    first=saveAccount(null,"虚构钱包","现金","1111",null)
                    saveAccount(null,"虚构钱包","现金","2222",null)
                }
                net.assert(hasText("暂无已知余额")).assert(hasText("不含 2 个余额未知的资金账户"))
                write {saveAccount(first,"虚构钱包","现金","1111",0)}
                net.assert(hasText("¥0.00")).assert(hasText("仅含已知部分"))
                var creditAccount=""
                write {creditAccount=saveAccount(null,"虚构信用","信用卡","3300",null)}
                ui.selectWalletGroup("信用账户")
                ui.onNodeWithText("总欠款").assert(hasText("暂无已知欠款"))
                ui.selectWalletGroup("资金账户")
                write {saveAccount(creditAccount,"虚构信用","信用卡","3300",3000)}
                net.assert(hasText("¥-30.00")).assert(hasText("负"))
                val netHeight=net.fetchSemanticsNode().boundsInWindow.height
                assertTrue("large cards are at least 160dp at mdpi",netHeight>=160)
                val trace=File("build/reports/p75-home").apply {mkdirs()}.resolve("card-input.txt")
                trace.writeText("")
                fun stage(name:String) {
                    val button=ui.onNode(hasContentDescription("展开资金账户") or hasContentDescription("收起资金账户"))
                    trace.appendText("$name: "+button.fetchSemanticsNode().config[SemanticsProperties.StateDescription]+"\n")
                }
                stage("initial")
                swipeCard(net,-24f)
                stage("short");handle().assertExists();net.assertExists()
                net.performTouchInput { swipe(center,center-Offset(0f,netHeight*.26f),400L) }
                net.assertIsDisplayed()
                net.performTouchInput {
                    down(center);moveTo(center+Offset(0f,-20f),50L)
                    moveTo(center+Offset(140f,-40f),70L);up()
                }
                stage("diagonal exit");handle().assertExists();net.assertExists()
                val restBottom=net.fetchSemanticsNode().boundsInRoot.bottom
                net.performTouchInput {
                    down(center)
                    moveTo(center+Offset(0f,-12f),50L)
                    moveTo(center+Offset(0f,-44f),160L)
                }
                ui.mainClock.advanceTimeByFrame()
                val draggedBottom=net.fetchSemanticsNode().boundsInRoot.bottom
                net.performTouchInput {cancel()}
                assertTrue("card lifts while finger is still down", restBottom-draggedBottom>8f)
                assertEquals("cancel restores exact height",restBottom,net.fetchSemanticsNode().boundsInRoot.bottom,1f)
                stage("cancel");handle().assertExists();net.assertExists()
                swipeCard(net,-120f)
                stage("turn outside")
                val a=front("尾号 1111")
                val b=front("尾号 2222")
                a.assertIsDisplayed();b.assertDoesNotExist()
                assertEquals(netHeight,a.fetchSemanticsNode().boundsInWindow.height,1f)
                swipeCard(a,-netHeight*.5f);b.assertIsDisplayed()
                assertEquals(netHeight,b.fetchSemanticsNode().boundsInWindow.height,1f)
                swipeCard(b,-netHeight*.5f);net.assertIsDisplayed()
                net.performTouchInput { swipe(center,center-Offset(0f,netHeight*.26f),36L) }
                a.assertIsDisplayed()
                a.performTouchInput {swipeLeft()}
                ui.onNode(hasText("资金账户") and isSelectable()).assertIsSelected()
                a.assertIsDisplayed()
                ui.selectWalletGroup("信用账户")
                val debt=ui.onNodeWithText("总欠款")
                debt.assert(hasText("¥30.00"))
                a.assertDoesNotExist()
                nextByReader("信用账户")
                front("虚构信用").assert(hasText("欠款 ¥30.00"))
                ui.selectWalletGroup("资金账户")
                a.assertIsDisplayed()
                ui.selectWalletGroup("信用账户")
                front("虚构信用").assertIsDisplayed()
                ui.selectWalletGroup("资金账户")
                a.assertIsDisplayed()
                swipeCard(a,110f)
                b.performScrollTo().assertIsDisplayed().performClick()
                waitFor("四位尾号（选填）")
                ui.onNode(hasText("四位尾号（选填）") and hasSetTextAction()).assert(hasText("2222"))
                btn("关闭").performClick()
                handle(true).performScrollTo().performClick()
                handle().assertExists()
                val scroll=ui.onNode(hasText("资金账户跨账本共用。"))
                scroll.performScrollTo()
                val anchor=scroll.fetchSemanticsNode().boundsInWindow.top
                scroll.performTouchInput {down(center);moveTo(center+Offset(0f,-160f),120L);up()}
                val after=scroll.fetchSemanticsNode().boundsInWindow.top
                assertTrue("outside drag scrolls the asset page",anchor-after>20f)
                handle().performScrollTo().performSemanticsAction(SemanticsActions.Expand)
                handle(true).performScrollTo().assertIsDisplayed().performSemanticsAction(SemanticsActions.Collapse)

                fun turnFrames():Int {
                    val state=handle().fetchSemanticsNode().config[SemanticsProperties.StateDescription]
                    val label=if ("第 1 张" in state) "尾号 1111" else if ("第 2 张" in state) "尾号 2222" else "净资产"
                    handle().performScrollTo()
                    ui.mainClock.autoAdvance=false
                    try {
                        nextByReader()
                        val positions=mutableSetOf<Int>()
                        repeat(24) { frame ->
                            ui.mainClock.advanceTimeByFrame()
                            val nodes=ui.onAllNodes(hasText(label)).fetchSemanticsNodes()
                            if (nodes.isNotEmpty()) positions+=nodes.single().boundsInRoot.top.toInt()
                            else assertTrue("selected card enters composition",frame < 2)
                        }
                        check(positions.isNotEmpty())
                        trace.appendText("turn frames: "+positions.joinToString(",")+"\n")
                        return positions.size
                    } finally {ui.mainClock.autoAdvance=true}
                }
                // Compare the same transition in all modes. Each round starts at the summary card.
                fun summaryFirst() {
                    repeat(2) {
                        if(!handle().fetchSemanticsNode().config[SemanticsProperties.StateDescription].startsWith("第 1 张")) nextByReader()
                    }
                    ui.onNodeWithText("净资产").performScrollTo()
                }
                summaryFirst();val regular=turnFrames()
                tab("我的");ui.onNode(hasText("减少动效") and isToggleable()).performScrollTo().performClick()
                tab("首页");summaryFirst();val reduced=turnFrames()
                tab("我的");ui.onNode(hasText("减少动效") and isToggleable()).performScrollTo().performClick()
                Settings.Global.putFloat(app.contentResolver,scaleSetting,0f)
                tab("首页");summaryFirst();val disabled=turnFrames()
                assertTrue("normal card turn shows intermediate positions",regular>1)
                assertEquals(1,reduced);assertEquals(1,disabled)
                val bills=ui.onNode(hasText("账单") and isSelectable())
                val box=bills.fetchSemanticsNode().boundsInWindow
                fun bottomCellPixels(): IntArray {
                    val w=box.width.toInt()
                    val h=box.height.toInt()
                    val cell=IntArray(w*h)
                    scene.onActivity { a ->
                        val v=a.window.decorView
                        val image=Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888)
                        v.draw(Canvas(image))
                        image.getPixels(cell,0,w,box.left.toInt(),box.top.toInt(),w,h)
                        image.recycle()
                    }
                    return cell
                }
                val resting=bottomCellPixels()
                bills.performTouchInput {down(center)}
                ui.mainClock.advanceTimeBy(500)
                assertArrayEquals(resting,bottomCellPixels())
                bills.performTouchInput {moveTo(Offset(centerX,-100f));up()}
                ui.onNode(hasText("首页") and isSelectable()).assertIsSelected()
                File("build/reports/p75-home").apply {mkdirs()}.resolve("card-gestures.txt").writeText(
                    "widthDp=320 fontScale=1.35 netCardHeightPx=$netHeight\nfrontOrder=summary,1111,2222,summary\n"+
                    "duringDragLiftPx=${restBottom-draggedBottom} creditFrontRetained=true\nshortAndCancelledKeptFront=true\nselectedDetailTail=2222\noutsideScrollDeltaPx=${anchor-after}\n"+
                    "framePositionsNormal=$regular reduced=$reduced systemOff=$disabled\nnetCents=unknown,0,-3000\n"+
                    "bottomBillsHeldPixels=${resting.size} changed=0 releaseOutsideKeptHome=true")
            }
        } finally {
            Settings.Global.putString(app.contentResolver,scaleSetting,originalScale)
            RuntimeEnvironment.setFontScale(previous)
        }
    }
}
