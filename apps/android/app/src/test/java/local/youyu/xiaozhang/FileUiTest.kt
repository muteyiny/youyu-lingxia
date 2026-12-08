package local.youyu.xiaozhang

import android.app.Activity
import android.content.*
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.ui.LedgerModel
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import java.io.FileNotFoundException

class FictionalDocuments: ContentProvider() {
    override fun onCreate()=true
    override fun getType(uri: Uri)="text/csv"
    override fun query(uri: Uri,projection: Array<out String>?,selection: String?,args: Array<out String>?,order: String?): Cursor?=null
    override fun insert(uri: Uri,values: ContentValues?): Uri?=null
    override fun update(uri: Uri,values: ContentValues?,selection: String?,args: Array<out String>?)=0
    override fun delete(uri: Uri,selection: String?,args: Array<out String>?)=0
    override fun openFile(uri: Uri,mode: String): ParcelFileDescriptor {
        val out=File("build/reports/file-ui").apply {mkdirs()}
        val file=when(uri.lastPathSegment) {
            "wx" -> File("../../../tests/fixtures/p4-files/微信虚构账单.csv")
            "two-orders" -> File("../../../tests/fixtures/p5/双单核对.csv")
            "visual" -> File("../../../tests/fixtures/p4-files/界面对照.csv")
            "ali" -> File("../../../tests/fixtures/p4-files/支付宝虚构账单.csv")
            "out","empty","all" -> File(out,uri.lastPathSegment+".csv")
            "read-only" -> File(out,"read-only.csv").apply {writeText("原目标仍可读")}
            "flow" -> File(requireNotNull(System.getProperty("youyu.files.dir")),"flow.csv")
            else -> throw FileNotFoundException("fixture unavailable")
        }
        val flags=if(uri.lastPathSegment=="read-only") ParcelFileDescriptor.MODE_READ_ONLY else ParcelFileDescriptor.parseMode(mode)
        return ParcelFileDescriptor.open(file,flags)
    }
}
open class FileUiActions {
    @get:Rule val ui=createEmptyComposeRule()
    protected fun waitFor(label:String) {
        try {ui.waitUntil(14000){ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()}}
        catch(e:ComposeTimeoutException){throw AssertionError(label+"\n"+ui.onAllNodes(isRoot()).printToString(),e)}
    }
    protected fun btn(label:String)=ui.onNode(hasText(label) and hasClickAction() and !isSelectable())
    protected fun tab(label:String)=ui.onNode(hasText(label) and isSelectable()).performClick()
    protected fun button(label:String){waitFor(label);btn(label).performClick()}
    protected fun selectDocument(scene: ActivityScenario<MainActivity>,action:String,name:String?) {
        scene.onActivity {
            val activity=Shadows.shadowOf(it)
            val intent=activity.nextStartedActivityForResult.intent
            assertEquals(action,intent.action)
            activity.receiveResult(intent,if(name==null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                Intent().setData(name?.let {n->Uri.parse("content://test.documents/"+n)}))
        }
    }
    protected fun importMenu() {
        tab("我的");ui.onNodeWithText("导入账单文件").performScrollTo().performClick();waitFor("选择账单文件")
    }
    protected fun readWechat(scene:ActivityScenario<MainActivity>) {
        button("选择账单文件");selectDocument(scene,Intent.ACTION_OPEN_DOCUMENT,"wx");waitFor("新增 3 · 已匹配 0")
    }
    protected fun input(label:String,value:String)=ui.onNode(hasText(label) and hasSetTextAction()).performScrollTo().performTextReplacement(value)
}

class FilePickerApplication:YouyuApplication() {
    override fun getDatabasePath(name:String)=File(filesDir,"picker-"+name)
}

@RunWith(RobolectricTestRunner::class)
@Config(application=FilePickerApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileUiTest:FileUiActions() {
    @org.junit.After fun closeLedger() { (RuntimeEnvironment.getApplication() as FilePickerApplication).ledger.db.close() }

    private fun emptySample(scene:ActivityScenario<MainActivity>) {
        val ready=java.util.concurrent.CountDownLatch(1)
        lateinit var model:LedgerModel
        scene.onActivity {a->model=ViewModelProvider(a)[LedgerModel::class.java]}
        ui.waitUntil(15000){ui.waitForIdle();model.data!=null && !model.busy}
        scene.onActivity {a->model.run({
            val blank=androidx.room.Room.inMemoryDatabaseBuilder(a,LedgerDb::class.java).build()
            try {
                val empty=Ledger(blank);empty.initialize()
                LedgerBackup.restore(model.store,LedgerBackup.manifest(empty))
                check(model.store.view().entries.isEmpty())
            } finally {blank.close()}
        }){ready.countDown()}}
        ui.waitUntil(15000){ui.waitForIdle();assertNull(model.error);ready.count==0L}
    }

    @Test fun alipayPreviewThenCreateDocument() {
        Robolectric.setupContentProvider(FictionalDocuments::class.java,"test.documents")
        ActivityScenario.launch(MainActivity::class.java).use {scene->
            waitFor("你好，");emptySample(scene);importMenu()
            button("选择账单文件");selectDocument(scene,Intent.ACTION_OPEN_DOCUMENT,"ali")
            waitFor("新增 6 · 已匹配 0");waitFor("GB18030");button("确认导入");waitFor("已确认导入")
            button("关闭")
            ui.onNodeWithText("导出 CSV").performScrollTo().performClick()
            input("起始日期","2026-10-01");input("结束日期","2026-11-30")
            button("选择保存位置");selectDocument(scene,Intent.ACTION_CREATE_DOCUMENT,null);waitFor("已取消导出")
            button("选择保存位置");selectDocument(scene,Intent.ACTION_CREATE_DOCUMENT,"fail")
            waitFor("操作未完成");button("知道了")
            button("选择保存位置");selectDocument(scene,Intent.ACTION_CREATE_DOCUMENT,"read-only")
            waitFor("操作未完成")
            assertEquals("原目标仍可读",File("build/reports/file-ui/read-only.csv").readText())
            ui.onAllNodesWithText("已导出 6 条账单").assertCountEquals(0)
            button("知道了")
            button("选择保存位置");selectDocument(scene,Intent.ACTION_CREATE_DOCUMENT,"out");waitFor("已导出 6 条账单")
            val gate=java.util.concurrent.CountDownLatch(1)
            scene.onActivity {act->val model=ViewModelProvider(act)[LedgerModel::class.java]
                model.run({
                    val cat=model.store.dao.categories().first {it.bookId==TRAVEL && it.direction=="INCOME"}
                    model.store.save("trip-export",0,Draft(TRAVEL,Direction.INCOME,cat.id,null,700,2000,
                        java.time.LocalDate.of(2026,11,19),"旅行收入","=样例公式"))
                }){gate.countDown()}
            }
            ui.waitUntil(15000){ui.waitForIdle();gate.count==0L}
            tab("全部账本");button("选择保存位置");selectDocument(scene,Intent.ACTION_CREATE_DOCUMENT,"all");waitFor("已导出 7 条账单")
            input("起始日期","2027-01-01");input("结束日期","2027-01-02")
            button("选择保存位置");selectDocument(scene,Intent.ACTION_CREATE_DOCUMENT,"empty");waitFor("仅含表头")
        }
    }

    @Test fun wechatFromDocumentThroughPreviewAndUndo() {
        Robolectric.setupContentProvider(FictionalDocuments::class.java,"test.documents")
        ActivityScenario.launch(MainActivity::class.java).use {scene->
            waitFor("你好，");emptySample(scene);importMenu()
            button("选择账单文件");selectDocument(scene,Intent.ACTION_OPEN_DOCUMENT,null);waitFor("已取消选择文件")
            readWechat(scene);ui.onNodeWithText("取消预览").performScrollTo().performClick()
            waitFor("账本未写入");readWechat(scene)
            waitFor("异常 1");button("确认导入");waitFor("已确认导入")
            ui.onNodeWithText("查看撤销范围").performScrollTo().performClick();waitFor("将移入回收站 3 笔")
            button("确认撤销批次");waitFor("批次已撤销。")
        }
    }
}
