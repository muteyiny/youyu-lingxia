package local.youyu.xiaozhang

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.LedgerModel
import local.youyu.xiaozhang.ui.DarkPaper
import local.youyu.xiaozhang.ui.LightPaper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.*
import java.util.concurrent.CountDownLatch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

open class P75ScreensApplication:YouyuApplication() {
    override fun getDatabasePath(name:String)=File(filesDir,"p75-"+name)
}

class FixedDateScreensApplication : P75ScreensApplication() {
    // 统计页默认打开设备本月。固定该月 21 日晚间为截图时间，让所有演示账单都先于余额基准。
    private val zone = ZoneId.systemDefault()
    override val clock = Clock.fixed(YearMonth.now(zone).atDay(21).atTime(20,0).atZone(zone).toInstant(),zone)
}

/**
 * P7.5 正式页面取证：用虚构账本在主机原生图形下截取五个主入口，供与选定原型逐页对照。
 * 截取纸页前，在实际窗口的问候文字区等待标题墨色出现，避免把启动遮罩存成首页。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application=FixedDateScreensApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class P75ScreensTest:FileUiActions() {
    private fun ledger(scene:ActivityScenario<MainActivity>,write:(LedgerModel,Ledger)->Unit) {
        lateinit var model:LedgerModel
        val done=CountDownLatch(1)
        scene.onActivity {a-> model=ViewModelProvider(a)[LedgerModel::class.java]}
        ui.waitUntil(20000){ui.waitForIdle();model.data != null && !model.busy}
        scene.onActivity {model.run({write(model,model.store)}) {done.countDown()} }
        ui.waitUntil(20000){ui.waitForIdle();assertNull(model.error);done.count==0L}
    }
    private fun seed(model:LedgerModel,store:Ledger) {
        val clock=model.getApplication<YouyuApplication>().clock
        val l=Ledger(store.db,clock::millis)
        l.saveAccount(null,"微信零钱","零钱","",268050)
        l.saveAccount(null,"青禾银行储蓄卡","储蓄卡","1234",1820000)
        l.saveAccount(null,"远山银行生活卡","储蓄卡","5678",null)
        l.saveAccount(null,"虚构白条","白条","",108000)
        val view=l.view()
        val wallet=view.accounts.first {it.name=="微信零钱"}.id
        val card=view.accounts.first {it.name=="青禾银行储蓄卡"}.id
        fun cat(name:String,type:Direction=Direction.EXPENSE)=view.categories.first {it.bookId==DAILY && it.name==name && it.direction==type.name}.id
        val today=LocalDate.now(clock)
        fun at(day:LocalDate,h:Int)=day.atTime(h,0).atZone(clock.zone).toInstant().toEpochMilli()
        val d1=today.withDayOfMonth(1).coerceAtLeast(today.minusDays(2))
        l.save("p75-coffee",0,Draft(DAILY,Direction.EXPENSE,cat("餐饮"),wallet,2200,at(today,9),today,"巷口咖啡"))
        l.save("p75-metro",0,Draft(DAILY,Direction.EXPENSE,cat("交通"),card,400,at(today,8),today,"地铁"))
        l.save("p75-book",0,Draft(DAILY,Direction.EXPENSE,cat("购物"),card,6800,at(d1,20),d1,"云禾书店"))
        l.save("p75-salary",0,Draft(DAILY,Direction.INCOME,cat("工资",Direction.INCOME),card,860000,at(d1,10),d1,"工资"))
        l.save("p75-pending",0,Draft(DAILY,Direction.EXPENSE,cat("餐饮"),null,1580,at(d1,12),d1,"面馆"))
        model.plans.add(today,"核对本月订阅",false,null)
        model.plans.add(today,"晨读二十分钟",true,LocalTime.of(7,30))
    }

    private fun awaitPaintedHome(scene:ActivityScenario<MainActivity>, ink:Int) {
        val heading=ui.onNodeWithText("你好，有余")
        heading.assertIsDisplayed()
        val bounds=heading.fetchSemanticsNode().boundsInWindow
        val title=Bitmap.createBitmap(bounds.width.toInt(),bounds.height.toInt(),Bitmap.Config.ARGB_8888)
        val pixels=IntArray(title.width*title.height)
        try {
            ui.waitUntil(15000) {
                ui.mainClock.advanceTimeByFrame()
                ui.waitForIdle()
                scene.onActivity { a ->
                    val canvas=Canvas(title)
                    canvas.translate(-bounds.left,-bounds.top)
                    a.window.decorView.draw(canvas)
                    title.getPixels(pixels,0,title.width,0,0,title.width,title.height)
                }
                ink in pixels
            }
        } finally { title.recycle() }
    }

    private fun verifyCreditLineInNetCover(shot: File, ink: Int) {
        val text = "信用 − ¥1,080.00"
        val card = ui.onNode(hasText("净资产") and hasClickAction()).fetchSemanticsNode().boundsInWindow
        val line = ui.onNodeWithText(text, useUnmergedTree = true)
        line.assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        line.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val bounds = line.fetchSemanticsNode().boundsInWindow
        val detail = "${shot.name} text=$text layout=${layout.size} visible=$bounds card=$card"
        assertEquals(detail, text, layout.layoutInput.text.text)
        assertEquals(detail, text.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
        assertFalse(detail, layout.hasVisualOverflow)
        assertTrue(detail, bounds.width >= layout.size.width - 1 && bounds.height >= layout.size.height - 1)
        assertTrue(detail, bounds.left >= card.left && bounds.right <= card.right &&
            bounds.top >= card.top && bounds.bottom <= card.bottom)

        val image = requireNotNull(BitmapFactory.decodeFile(shot.absolutePath))
        try {
            assertTrue(detail, bounds.left >= 0 && bounds.top >= 0 &&
                bounds.right <= image.width && bounds.bottom <= image.height)
            // Probe both the label and the final amount digits in the actual archived PNG.
            // Small glyphs are antialiased, so accept pixels within 24 RGB levels of their text color.
            for (range in listOf(0..1, text.lastIndex - 1..text.lastIndex)) {
                var marked = 0
                for (i in range) {
                    val glyph = layout.getBoundingBox(i)
                    val left = floor(bounds.left + glyph.left).toInt().coerceAtLeast(0)
                    val right = ceil(bounds.left + glyph.right).toInt().coerceAtMost(image.width)
                    val top = floor(bounds.top + glyph.top).toInt().coerceAtLeast(0)
                    val bottom = ceil(bounds.top + glyph.bottom).toInt().coerceAtMost(image.height)
                    for (y in top until bottom) for (x in left until right) {
                        val pixel = image.getPixel(x, y)
                        if (abs(Color.red(pixel) - Color.red(ink)) <= 24 &&
                            abs(Color.green(pixel) - Color.green(ink)) <= 24 &&
                            abs(Color.blue(pixel) - Color.blue(ink)) <= 24) marked++
                    }
                }
                assertTrue("$detail glyphs=$range inkPixels=$marked", marked > 0)
                println("$detail glyphs=$range inkPixels=$marked")
            }
        } finally { image.recycle() }
    }
    private fun checkHomeTitles(tag: String, page: String) {
        val title = ui.onNodeWithText("你好，有余", useUnmergedTree = true)
        val switch = ui.onNodeWithText("月 / $page", substring = true, useUnmergedTree = true)
        fun layout(node: SemanticsNodeInteraction): TextLayoutResult {
            val measured = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(measured) }
            return measured.single()
        }
        val left = layout(title)
        val right = layout(switch)
        assertEquals(left.layoutInput.style.fontSize, right.layoutInput.style.fontSize)
        assertEquals(left.layoutInput.style.fontWeight, right.layoutInput.style.fontWeight)
        assertEquals(left.layoutInput.style.fontFamily, right.layoutInput.style.fontFamily)
        assertEquals("default greeting should fit beside the section name at $tag", 1, left.lineCount)
        assertEquals(1, right.lineCount)
        assertFalse("$tag $page width=${right.didOverflowWidth} height=${right.didOverflowHeight} size=${right.size} intrinsic=${right.multiParagraph.maxIntrinsicWidth}", right.hasVisualOverflow)
        val leftBox = title.fetchSemanticsNode().boundsInWindow
        val rightBox = switch.fetchSemanticsNode().boundsInWindow
        assertTrue("$tag $page title bounds $leftBox / $rightBox", leftBox.right <= rightBox.left && rightBox.top < 60f)
        println("home-title $tag $page left=${left.layoutInput.style.fontSize} right=${right.layoutInput.style.fontSize} lines=${right.lineCount} bounds=$rightBox")
    }
    @Test fun mainEntriesThreeVariants() {
        val originalScale=RuntimeEnvironment.getApplication().resources.configuration.fontScale
        try {
            for ((qualifiers,scale,tag) in listOf(Triple("zh-rCN-w390dp-h844dp-mdpi",1f,"390-100-light"),
                Triple("zh-rCN-w390dp-h844dp-night-mdpi",1f,"390-100-dark"),Triple("zh-rCN-w320dp-h844dp-mdpi",1.35f,"320-135-light"))) {
                RuntimeEnvironment.setQualifiers(qualifiers); RuntimeEnvironment.setFontScale(scale)
                ActivityScenario.launch(MainActivity::class.java).use {scene->
                    fun shot(name:String) {
                        ui.waitForIdle()
                        when (name) {
                            "home-assets" -> checkHomeTitles(tag, "资金")
                            "home-categories" -> checkHomeTitles(tag, "分类")
                            "home-budget" -> checkHomeTitles(tag, "预算")
                        }
                        scene.onActivity {a->
                            val root=a.window.decorView
                            val image=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
                            val canvas=Canvas(image); root.draw(canvas)
                            ShadowDialog.getShownDialogs().lastOrNull {it.isShowing}?.window?.decorView?.draw(canvas)
                            val out=File("build/reports/p75-screens").apply {mkdirs()}
                            File(out,"$tag-$name.png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
                            image.recycle()
                        }
                        if (!tag.endsWith("dark") && name in setOf("home-assets", "home-expanded")) {
                            verifyCreditLineInNetCover(File("build/reports/p75-screens", "$tag-$name.png"), LightPaper.coral.toArgb())
                        }
                    }
                    waitFor("你好，")
                    if (tag.startsWith("390-100-light")) ledger(scene) {m,l -> seed(m,l)}
                    waitFor("净资产")
                    awaitPaintedHome(scene, (if (tag.endsWith("dark")) DarkPaper else LightPaper).ink.toArgb())
                    shot("home-assets")
                    ui.onNodeWithContentDescription("展开资金账户").performScrollTo().performClick(); waitFor("¥18,200.00"); shot("home-expanded")
                    ui.selectWalletGroup("信用账户"); waitFor("总欠款"); shot("home-credit")
                    ui.onNodeWithText("收入").performScrollTo().assertIsDisplayed()
                    ui.onNodeWithText("本月快照").assertIsDisplayed(); shot("home-receipt")
                    ui.openHomePage("预算"); waitFor("尚未设置预算"); shot("home-budget")
                    ui.openHomePage("资金")
                    ui.openHomePage("分类"); waitFor("本月分类支出"); shot("home-categories")
                    tab("账单"); waitFor("巷口咖啡"); shot("bills")
                    ui.onNodeWithContentDescription("新增一笔").performClick(); waitFor("金额（元）"); shot("sheet-entry")
                    ui.onNode(hasText("关闭") and hasClickAction()).performClick(); ui.waitUntil(15000) {ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()}
                    ui.onNode(hasText("巷口咖啡",substring=true) and hasClickAction()).performScrollTo().performClick(); waitFor("更正账单"); shot("sheet-bill")
                    ui.onNode(hasText("关闭") and hasClickAction()).performClick(); ui.waitUntil(15000) {ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()}
                    tab("统计"); waitFor("分类排行"); shot("stats")
                    tab("计划"); waitFor("核对本月订阅"); shot("plans")
                    tab("我的"); waitFor("资产与账本"); shot("me")
                }
            }
        } finally { RuntimeEnvironment.setFontScale(originalScale) }
    }

    /** 密码库首次进入页（建立主密码），检查 Theme.Youyu.Vault 的按钮、输入框与宋体标题。 */
    @Test fun vaultGate() {
        ActivityScenario.launch(local.youyu.xiaozhang.vault.VaultActivity::class.java).use { scene ->
            ui.waitForIdle(); Thread.sleep(500); ui.waitForIdle()
            scene.onActivity { a ->
                val root=a.window.decorView
                val image=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
                root.draw(Canvas(image))
                val out=File("build/reports/p75-screens").apply {mkdirs()}
                File(out,"390-100-light-vault-gate.png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
                image.recycle()
            }
        }
    }
}
