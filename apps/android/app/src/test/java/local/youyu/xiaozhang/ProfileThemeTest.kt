package local.youyu.xiaozhang

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.LightStyle
import local.youyu.xiaozhang.vault.VaultActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application=P75ScreensApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-notnight-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class ProfileThemeTest : FileUiActions() {
    @Test fun savedStyleWorksWithForcedAndSystemModeAndPrivateWindows() {
        val report=mutableListOf<String>()
        val white=Color.WHITE
        val dark=0xff1d1a16.toInt()
        val paper=0xfff5efe4.toInt()
        val drawnWindows=java.util.Collections.newSetFromMap(java.util.IdentityHashMap<View,Boolean>())
        fun choose(label:String) {
            ui.onNodeWithText(label).performScrollTo().performClick()
            ui.waitUntil(20000){ui.onAllNodes(hasText(label) and isSelected()).fetchSemanticsNodes().isNotEmpty()}
        }
        fun color(scene:ActivityScenario<MainActivity>,expected:Int,tag:String) {
            var background=0
            var match=0
            var bars=0
            var trace=""
            ui.waitUntil("actual surface and window for $tag",20000) {
                ui.waitForIdle()
                scene.onActivity {
                    val decor=it.window.decorView
                    // Direct native Canvas rendering bypasses ViewRootImpl's first draw observer in Robolectric.
                    if(decor.isLaidOut && drawnWindows.add(decor)) decor.viewTreeObserver.dispatchOnDraw()
                    background=(decor.background as? ColorDrawable)?.color ?: 0
                    if(decor.width>0 && decor.height>0) {
                        val image=Bitmap.createBitmap(48,80,Bitmap.Config.ARGB_8888)
                        val canvas=Canvas(image)
                        canvas.scale(48f/decor.width,80f/decor.height);decor.draw(canvas)
                        val px=IntArray(48*80)
                        image.getPixels(px,0,48,0,0,48,80);image.recycle()
                        match=px.count{v->v==expected}
                        bars=it.window.insetsController?.systemBarsAppearance ?: 0
                    }
                }
                val reading="$tag background=%08x area=$match/3840 bars=$bars".format(background)
                if(reading!=trace) {
                    File("build/reports/profile-theme").apply{mkdirs()}.resolve("surface-progress.txt").appendText(reading+"\n")
                    trace=reading
                }
                background==expected && match>600
            }
            val both=android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            assertEquals("status/navigation foreground $tag",if(expected==dark) 0 else both,bars and both)
            report.add("$tag background=%08x area=$match/3840 bars=$bars".format(background))
        }
        fun netCard(scene:ActivityScenario<MainActivity>,tag:String):Int {
            val heading=ui.onNodeWithText("净资产",useUnmergedTree=true)
            ui.waitUntil(20000){ui.onAllNodesWithText("净资产",useUnmergedTree=true).fetchSemanticsNodes().size==1}
            heading.performScrollTo()
            ui.mainClock.advanceTimeBy(800)
            ui.waitForIdle()
            val bounds=heading.fetchSemanticsNode().boundsInWindow
            val y=(bounds.top-5f).toInt()
            var sample=0
            var lower=0
            var inkCount=0
            var previous=""
            ui.waitUntil("painted net card heading $tag",20000) {
              ui.mainClock.advanceTimeByFrame()
              ui.waitForIdle()
              scene.onActivity {
                val decor=it.window.decorView
                val image=Bitmap.createBitmap(decor.width,decor.height,Bitmap.Config.ARGB_8888)
                decor.draw(Canvas(image))
                sample=image.getPixel(decor.width/2,y)
                lower=image.getPixel(decor.width/2,y+92)
                val ink=if(tag=="dark") 0xffd8b18c.toInt() else 0xff6d4a30.toInt()
                inkCount=0
                for(row in bounds.top.toInt() until bounds.bottom.toInt()) for(col in bounds.left.toInt() until bounds.right.toInt()) {
                    val actual=image.getPixel(col,row)
                    if(kotlin.math.abs(Color.red(actual)-Color.red(ink))<24 &&
                        kotlin.math.abs(Color.green(actual)-Color.green(ink))<24 &&
                        kotlin.math.abs(Color.blue(actual)-Color.blue(ink))<24) inkCount++
                }
                image.recycle()
              }
              val reading="$tag upper=%08x lower=%08x ink=$inkCount bounds=$bounds".format(sample,lower)
              if(previous!=reading) {
                  File("build/reports/profile-theme/net-card-progress.txt").appendText(reading+"\n")
                  previous=reading
              }
              inkCount>0
            }
            assertTrue("actual net card heading was drawn",inkCount>0)
            if(tag=="white") assertEquals(white,lower) else assertNotEquals("retained card gradient",sample,lower)
            report.add("$tag netCardUpper=%08x lower=%08x headingInk=$inkCount".format(sample,lower))
            return sample
        }
        fun focusOutline(scene:ActivityScenario<MainActivity>,tag:String,ink:Int) {
            val bills=ui.onNode(hasText("账单") and isSelectable())
            fun pixels():Int {
                val bounds=bills.fetchSemanticsNode().boundsInWindow
                var hits=0
                scene.onActivity {
                    val image=Bitmap.createBitmap(bounds.width.toInt(),bounds.height.toInt(),Bitmap.Config.ARGB_8888)
                    val c=Canvas(image);c.translate(-bounds.left,-bounds.top);it.window.decorView.draw(c)
                    val data=IntArray(image.width*image.height);image.getPixels(data,0,image.width,0,0,image.width,image.height)
                    hits=data.count{color->color==ink};image.recycle()
                }
                return hits
            }
            val instrument=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            instrument.setInTouchMode(false)
            scene.onActivity {it.window.decorView.requestFocusFromTouch()}
            ui.onRoot().performKeyInput { pressKey(Key.Tab) }
            ui.onNode(hasText("首页") and isSelectable()).performSemanticsAction(SemanticsActions.RequestFocus)
            bills.assertIsNotFocused();ui.waitForIdle()
            val before=pixels()
            bills.performSemanticsAction(SemanticsActions.RequestFocus)
            bills.assertIsFocused();ui.waitForIdle()
            val after=pixels()
            File("build/reports/profile-theme/focus-progress.txt").appendText("$tag inkBefore=$before inkAfter=$after\n")
            assertTrue("visible focus outline on $tag",after>before)
            report.add("$tag focusInkBefore=$before focusInkAfter=$after")
            instrument.setInTouchMode(true)
        }
        fun form(expected:Int,tag:String) {
            ui.onNode(hasText("编辑") and hasClickAction()).performScrollTo().performClick()
            waitFor("选择头像")
            ui.mainClock.advanceTimeBy(800);ui.waitForIdle()
            val window=org.robolectric.shadows.ShadowDialog.getShownDialogs().last{it.isShowing}.window!!.decorView
            val image=Bitmap.createBitmap(48,80,Bitmap.Config.ARGB_8888)
            val canvas=Canvas(image);canvas.scale(48f/window.width,80f/window.height);window.draw(canvas)
            val pixels=IntArray(3840);image.getPixels(pixels,0,48,0,0,48,80);image.recycle()
            val matches=pixels.count{it==expected}
            assertTrue("actual form surface $tag",matches>300)
            report.add("$tag form=%08x area=$matches/3840".format(expected))
            button("关闭");waitFor("编辑")
        }
        fun vault(expected:Int) {
            val target=android.content.Intent(RuntimeEnvironment.getApplication(),VaultActivity::class.java)
            val vault=Robolectric.buildActivity(VaultActivity::class.java,target).setup()
            try {
                val activity=vault.get()
                ui.waitUntil(20000) {
                    Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    val inputs=arrayListOf<View>()
                    activity.findViewById<ViewGroup>(android.R.id.content).findViewsWithText(inputs,"主密码",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    inputs.isNotEmpty() && (activity.window.decorView.background as? ColorDrawable)?.color==expected
                }
                assertTrue((activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)!=0)
                assertEquals(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS,activity.window.decorView.importantForContentCapture)
                report.add("vault=%08x secure=true contentCaptureExcluded=true".format(expected))
            } finally {vault.pause().stop().destroy()}
        }
        ActivityScenario.launch(MainActivity::class.java).use {scene ->
            waitFor("你好，");color(scene,paper,"v55-default");val paperTop=netCard(scene,"paper")
            assertNotEquals(white,paperTop)
            tab("我的");waitFor("编辑")
            choose("纯白");color(scene,white,"white-profile")
            form(white,"white")
            choose("深色");color(scene,dark,"dark-profile")
            form(dark,"dark")
            tab("首页");val darkTop=netCard(scene,"dark");assertNotEquals(paperTop,darkTop)
            focusOutline(scene,"dark",0xffc69a72.toInt())
            tab("我的");waitFor("编辑")
            choose("跟随系统");color(scene,white,"system-light")
            tab("首页");color(scene,white,"white-home")
            assertEquals(white,netCard(scene,"white"))
            focusOutline(scene,"white",0xff8a6242.toInt())
            tab("统计");color(scene,white,"white-stats")
            tab("我的");waitFor("编辑")
            vault(white)
            scene.recreate();color(scene,white,"recreate")
        }
        RuntimeEnvironment.setQualifiers("+night")
        ActivityScenario.launch(MainActivity::class.java).use {scene ->
            color(scene,dark,"system-night");vault(dark)
            scene.onActivity {assertEquals(LightStyle.White,onDisk{(it.application as YouyuApplication).ledger.view().preferences.lightStyle})}
        }
        RuntimeEnvironment.setQualifiers("+notnight")
        ActivityScenario.launch(MainActivity::class.java).use {scene -> color(scene,white,"system-light-again")}
        File("build/reports/profile-theme").apply{mkdirs()}.resolve("colors.txt").writeText(report.joinToString("\n")+"\n")
        System.getProperty("profile.legacy")?.let {dir -> onDisk {
            val db=(RuntimeEnvironment.getApplication() as YouyuApplication).ledger.db
            val file=File(requireNotNull(db.openHelper.writableDatabase.path))
            db.close()
            file.copyTo(File(dir,"ui-white-room25.db"),overwrite=true)
        } }
    }
}
