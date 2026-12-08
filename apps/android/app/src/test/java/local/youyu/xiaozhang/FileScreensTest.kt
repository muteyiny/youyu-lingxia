package local.youyu.xiaozhang

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.LedgerModel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.*
import java.util.concurrent.CountDownLatch

class FileScreensApplication:YouyuApplication() {
    override fun getDatabasePath(name:String)=File(filesDir,"screen-"+name)
}

@RunWith(RobolectricTestRunner::class)
@Config(application=FileScreensApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileScreensTest:FileUiActions() {
    private fun ledger(scene:ActivityScenario<MainActivity>,write:(MainActivity,Ledger)->Unit) {
        lateinit var model:LedgerModel
        val done=CountDownLatch(1)
        scene.onActivity {a->
            model=ViewModelProvider(a)[LedgerModel::class.java]
            model.run({write(a,model.store)}) {done.countDown()}
        }
        ui.waitUntil(20000){ui.waitForIdle();assertNull(model.error);done.count==0L}
    }
    @Test fun threeWidthsTwoFontSizes() {
        Robolectric.setupContentProvider(FictionalDocuments::class.java,"test.documents")
        val initial=RuntimeEnvironment.getQualifiers()
        val originalScale=RuntimeEnvironment.getApplication().resources.configuration.fontScale
        try {for(width in listOf(320,390,430)) for(scale in listOf(1f,1.35f)) {
            RuntimeEnvironment.setQualifiers("zh-rCN-w${width}dp-h844dp-mdpi")
            RuntimeEnvironment.setFontScale(scale)
            ActivityScenario.launch(MainActivity::class.java).use {scene->
                fun shot(name:String) {
                    ui.waitForIdle()
                    scene.onActivity {a->
                        val root=a.window.decorView
                        assertEquals(width,root.width);assertEquals(scale,a.resources.configuration.fontScale,0.01f)
                        val image=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
                        val canvas=Canvas(image);root.draw(canvas)
                        ShadowDialog.getShownDialogs().lastOrNull {it.isShowing}?.window?.decorView?.draw(canvas)
                        val out=File("build/reports/file-ui/screens").apply {mkdirs()}
                        val size=if(scale==1f) 100 else 135
                        File(out,"native-$width-$size-$name.png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
                        image.recycle()
                    }
                }
                waitFor("你好，")
                ledger(scene){a,l->
                    val blank=androidx.room.Room.inMemoryDatabaseBuilder(a.application,LedgerDb::class.java).build()
                    try {val fresh=Ledger(blank);fresh.initialize();LedgerBackup.restore(l,LedgerBackup.manifest(fresh))}finally {blank.close()}
                }
                tab("统计")
                val offset=java.time.temporal.ChronoUnit.MONTHS.between(YearMonth.now(),YearMonth.of(2026,11)).toInt()
                repeat(kotlin.math.abs(offset)){ui.onNodeWithContentDescription(if(offset<0) "上个月" else "下个月").performClick()}
                waitFor("这个月还没有支出");shot("empty")
                ledger(scene){_,l->
                    val cat=l.dao.categories().first {it.bookId==DAILY && it.name=="餐饮"}.id
                    val date=LocalDate.of(2026,11,11)
                    l.save("visual-coffee",0,Draft(DAILY,Direction.EXPENSE,cat,null,2200,date.atTime(9,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),date,"咖啡"))
                    l.attachSource("visual-coffee",externalKey(StatementSource.WECHAT,"PHOTO-C"))
                }
                fun fileButton(label:String) {
                    tab("我的")
                    ui.onNodeWithText(label).performScrollTo().performClick()
                }
                fileButton("导入账单文件");button("选择账单文件");selectDocument(scene,Intent.ACTION_OPEN_DOCUMENT,"visual")
                waitFor("新增 2 · 已匹配 1");shot("import")
                button("确认导入");waitFor("已确认导入");button("关闭")
                tab("账单")
                val bills=ui.onNode(hasScrollToIndexAction())
                bills.performScrollToNode(hasText("筛选合计 · 3 笔"))
                ui.onAllNodesWithText("导入账单文件").assertCountEquals(0)
                ui.onAllNodesWithText("导出 CSV").assertCountEquals(0)
                bills.performScrollToIndex(0);shot("bills")
                fileButton("导出 CSV");if(offset!=0){input("起始日期","2026-11-01");input("结束日期","2026-11-30")};waitFor("导出预览 · 3 条");shot("export");button("关闭")
                tab("统计");waitFor("分类排行");shot("stats")
            }
        }} finally {
            val app=RuntimeEnvironment.getApplication() as FileScreensApplication
            app.ledger.db.close()
            RuntimeEnvironment.setQualifiers(initial)
            RuntimeEnvironment.setFontScale(originalScale)
        }
    }
}
