package local.youyu.xiaozhang

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File

/**
 * P7.5-05 动效取证：暂停测试时钟，验证资金牌堆展开确有中间过程（逐张错峰下落），
 * 以及打开「减少动效」后同一操作在第一帧即到达终点。中间帧与终点各截一张图。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application=P75ScreensApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class P75MotionTest:FileUiActions() {
    @Test fun stackStaggersAndReduceMotionSnaps() {
        onDisk {
            val l=(RuntimeEnvironment.getApplication() as YouyuApplication).ledger
            l.initialize()
            l.saveAccount(null,"微信零钱","零钱","",268050)
            l.saveAccount(null,"青禾银行储蓄卡","储蓄卡","1234",1820000)
            l.saveAccount(null,"远山银行生活卡","储蓄卡","5678",null)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            fun shot(name:String) = scene.onActivity { a ->
                val root=a.window.decorView
                val image=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
                root.draw(Canvas(image))
                val out=File("build/reports/p75-screens").apply {mkdirs()}
                File(out,"390-100-light-$name.png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
                image.recycle()
            }
            fun lastCardOffset():Float? {
                val last=ui.onAllNodesWithText("远山银行生活卡",useUnmergedTree=true).fetchSemanticsNodes().singleOrNull()
                    ?: return null
                val cover=ui.onNodeWithText("净资产",useUnmergedTree=true).fetchSemanticsNode()
                return last.positionInRoot.y-cover.positionInRoot.y
            }
            /** 点击后逐帧推进，返回第三张账户卡位置连续 20 帧不变时所用的帧数与终点位置；中途在第 frameShot 帧截图。 */
            fun settle(label:String,frameShot:Int?):Pair<Int,Float> {
                val handle=ui.onNodeWithContentDescription(label).performScrollTo().assertIsDisplayed()
                ui.mainClock.autoAdvance=false
                handle.performClick()
                var frames=0; var still=0; var last:Float?=null; var arrived=0
                while (still<20 && frames<400) {
                    ui.mainClock.advanceTimeByFrame(); frames++
                    val now=lastCardOffset()
                    if (now!=null && last!=null && kotlin.math.abs(now-last)<0.5f) still++ else { still=0; arrived=frames }
                    last=now
                    if (frames==frameShot) shot("motion-stack-frame$frameShot")
                }
                ui.mainClock.autoAdvance=true
                return arrived to requireNotNull(last)
            }
            waitFor("净资产")
            val (normal,end)=settle("展开资金账户",12)
            shot("motion-stack-end")
            ui.onNodeWithContentDescription("收起资金账户").performScrollTo().assertIsDisplayed().performClick()
            ui.onNodeWithContentDescription("展开资金账户").assertExists()
            tab("我的"); ui.onNode(hasText("减少动效") and isToggleable()).performScrollTo().performClick()
            ui.waitUntil(15000) { ui.onAllNodes(hasText("减少动效") and isToggleable() and isOn()).fetchSemanticsNodes().isNotEmpty() }
            tab("首页"); waitFor("净资产")
            val (reduced,snapped)=settle("展开资金账户",null)
            File("build/reports/p75-screens/motion-frames.txt").writeText("normal=$normal reduced=$reduced end=$end snapped=$snapped")
            assertEquals("两种情况终点一致",end,snapped,1f)
            assertTrue("展开后第三张账户卡与封面至少相隔三张卡高",end>=3*160f)
            assertTrue("正常动效应有可见过程（帧数 $normal）",normal>=20)
            assertTrue("减少动效应明显更快（正常 $normal 帧，减少 $reduced 帧）",reduced+10<normal)
            ui.mainClock.autoAdvance=true
        }
    }
}
