package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import android.content.Intent
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.LedgerModel
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.time.LocalDate
import java.util.concurrent.CountDownLatch

@RunWith(RobolectricTestRunner::class)
@Config(application=FilePickerApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportMatchChoicesUiTest:FileUiActions() {
    private fun pick(text:String)=ui.onNodeWithText(text).performScrollTo().performClick()
    @Test fun laterRowFirstAndChangingOrReleasingEitherCandidate() {
        Robolectric.setupContentProvider(FictionalDocuments::class.java,"test.documents")
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            waitFor("你好，")
            val ready=CountDownLatch(1)
            lateinit var model:LedgerModel
            scene.onActivity {
                model=ViewModelProvider(it)[LedgerModel::class.java]
                model.run({
                    val store=model.store
                    val cat=store.dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}
                    for(id in listOf("manual-123456","manual-654321")) {
                        store.save(id,0,Draft(DAILY,Direction.EXPENSE,cat.id,null,1230,1,
                            LocalDate.of(2026,11,18),"青禾茶铺",id))
                    }
                }){ready.countDown()}
            }
            ui.waitUntil(15000){ui.waitForIdle();assertNull(model.error);ready.count==0L}
            importMenu();button("选择账单文件");selectDocument(scene,Intent.ACTION_OPEN_DOCUMENT,"wx")
            waitFor("疑似重复 2")
            val fifth="第 5 行 · 青禾茶铺"
            val sixth="第 6 行 · 青禾茶铺"
            val first="匹配 青禾茶铺 · 日常账本 · 123456"
            val second="匹配 青禾茶铺 · 日常账本 · 654321"
            pick(sixth);pick(first);pick(fifth)
            ui.onNodeWithText(first).assertDoesNotExist()
            ui.onNodeWithText(second).assertExists()
            waitFor("123456 已由第 6 行匹配")
            pick(sixth);pick("取消选择");pick(fifth)
            ui.onNodeWithText(first).assertExists();ui.onNodeWithText(second).assertExists()
            pick(first);pick(second);pick(sixth)
            ui.onNodeWithText(second).assertDoesNotExist();pick(first);pick("跳过此行");pick(fifth)
            ui.onNodeWithText(first).assertExists();pick(first);pick(sixth);pick("恢复此行")
            btn("确认导入").assertIsNotEnabled()
            pick("确认为另一笔新增");btn("确认导入").assertIsEnabled()
        }
        (RuntimeEnvironment.getApplication() as FilePickerApplication).ledger.db.close()
    }
}
