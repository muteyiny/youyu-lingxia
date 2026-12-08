package local.youyu.xiaozhang

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application=P75ScreensApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE) @GraphicsMode(GraphicsMode.Mode.NATIVE)
class AvatarFlowTest : FileUiActions() {
    @Test fun pickCropCancelReselectCommitAndReopen() {
        val app=RuntimeEnvironment.getApplication() as YouyuApplication
        val store=app.ledger
        val file=File(app.cacheDir,"directional-avatar.png").apply {writeBytes(markedPhoto(300,100))}
        fun media()=onDisk { store.db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM media").use {it.moveToFirst();it.getInt(0)} }
        val old=onDisk {store.initialize();store.profile("旧资料",false,file.inputStream().use(Images::import));store.dao.profile().avatarId}
        fun pick(scene:ActivityScenario<MainActivity>, result: File?) {
            scene.onActivity {activity ->
                val shadow=Shadows.shadowOf(activity)
                val picker=shadow.nextStartedActivityForResult.intent
                assertEquals(Intent.ACTION_GET_CONTENT,picker.action);assertEquals("image/*",picker.type)
                shadow.receiveResult(picker,if(result==null)Activity.RESULT_CANCELED else Activity.RESULT_OK,Intent().setData(result?.let(Uri::fromFile)))
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            waitFor("你好，");tab("我的");button("编辑")
            button("选择头像");pick(scene,null);waitFor("本地资料");assertEquals(1,media())
            button("选择头像");pick(scene,file);waitFor("裁剪头像")
            ui.onNodeWithText("取消裁剪").performScrollTo().performClick();waitFor("本地资料")
            button("选择头像");pick(scene,file);button("确认裁剪");waitFor("重新选择头像")
            button("重新选择头像");pick(scene,null);waitFor("重新选择头像")
            button("重新选择头像");pick(scene,file);waitFor("裁剪头像")
            ui.onNodeWithText("取消裁剪").performScrollTo().performClick();waitFor("重新选择头像")
            button("关闭");assertEquals(old,onDisk {store.dao.profile().avatarId});assertEquals(1,media())
            button("编辑");button("选择头像");pick(scene,file);waitFor("裁剪头像")
            val frame=ui.onNodeWithContentDescription("头像裁剪框").performScrollTo()
            frame.performTouchInput { swipeLeft() }
            frame.performTouchInput {
                val start=Offset(width*.1f,0f);val end=Offset(width*.2f,0f)
                down(0,center-start);down(1,center+start)
                updatePointerTo(0,center-end);updatePointerTo(1,center+end);move()
                up(0);up(1)
            }
            button("确认裁剪");waitFor("重新选择头像");assertEquals(1,media())
            button("保存");ui.waitUntil(15000){onDisk{store.dao.profile().avatarId!=old}}
            assertEquals(2,media())
            val bytes=onDisk{store.dao.media(store.dao.profile().avatarId).jpeg}
            val saved=BitmapFactory.decodeByteArray(bytes,0,bytes.size)
            assertEquals(saved.width,saved.height);assertTrue(saved.width in 40..60)
            assertTrue(Color.blue(saved.getPixel(saved.width/2,saved.height/2))>235)
            val count=onDisk {
                val modules=setOf(BackupModule.ATTACHMENTS)
                val doc=LedgerBackup.export(store,modules)
                val receiver=Ledger(Ledger.open(app,"avatar-receiver.db"))
                try {
                    receiver.initialize()
                    val key=javax.crypto.KeyGenerator.getInstance("AES").apply{init(256)}.generateKey()
                    val point=RecoveryCopy(app,receiver){key}
                    val trial=LedgerBackup.trial(app,LedgerBackup.open(doc),modules,target=receiver)
                    assertTrue(LedgerBackup.confirmedRestore(receiver,trial,point))
                    val restored=receiver.dao.profile().avatarId
                    assertArrayEquals(bytes, receiver.dao.media(restored).jpeg)
                    assertEquals(store.dao.profile().avatarId,restored)
                } finally {receiver.db.close()}
                doc.getJSONObject("modules").getJSONObject("attachments").getJSONArray("images").length()
            }
            assertEquals(2,count)
            File("build/reports/avatar").apply{mkdirs()}.resolve("domain.txt").writeText("source=300x100 saved=${saved.width}x${saved.height} centerBlue=${Color.blue(saved.getPixel(saved.width/2,saved.height/2))} mediaBefore=1 mediaAfter=2 attachmentImages=$count receiverAvatarIdAndBytesMatch=true\n")
            saved.recycle()
            scene.recreate();tab("我的");button("编辑")
            ui.onNodeWithContentDescription("已保存的图片").assertExists()
            assertArrayEquals(bytes,onDisk{store.dao.media(store.dao.profile().avatarId).jpeg})
            assertFalse(onDisk{store.dao.profile().attachments})
        }
    }
}
