package local.youyu.xiaozhang.vault

import android.app.Activity
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.*
import android.os.Looper
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.LedgerBackup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
@Config(application=YouyuApplication::class,sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class VaultEntryTest {
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private val store get() = VaultStore(app.ledger)
    private val pkg = "local.youyu.xiaozhang.fixture"
    private fun mark() = "p7qa" + UUID.randomUUID().toString().replace("-","")
    private fun <T> disk(fn:()->T):T {
        val task=FutureTask(Callable{fn()})
        Thread(task).start()
        return task.get()
    }
    private fun textViews(v:View):List<View> = if(v !is ViewGroup) listOf(v) else listOf(v) + (0 until v.childCount).flatMap { textViews(v.getChildAt(it)) }
    private inner class Page(val activity:Activity) {
        val views get()=textViews(activity.window.decorView)
        private fun waitUntil(condition:()->Boolean) {
            val until=System.nanoTime()+25_000_000_000
            while(System.nanoTime()<until){
                shadowOf(Looper.getMainLooper()).idle()
                if(condition())return
                Thread.sleep(12)
            }
            throw AssertionError("Expected vault UI control did not appear")
        }
        fun click(label:String) {
            waitUntil{views.filterIsInstance<Button>().any{it.text.toString()==label}}
            views.filterIsInstance<Button>().single{it.text.toString()==label}.performClick()
        }
        fun field(label:String):EditText {
            waitUntil{views.filterIsInstance<EditText>().any{it.contentDescription==label}}
            return views.filterIsInstance<EditText>().single{it.contentDescription==label}
        }
        fun set(label:String,value:String) = field(label).setText(value)
        fun showsButton(value:String) = views.filterIsInstance<Button>().any{it.text.toString()==value}
        fun textLike(fragment:String) {waitUntil{views.filterIsInstance<TextView>().any{it.text.toString().contains(fragment)}}}
        fun bind() {
            click("选择绑定应用")
            val label="绑定应用："+pkg
            waitUntil{views.filterIsInstance<Button>().any{it.contentDescription==label}}
            views.filterIsInstance<Button>().single{it.contentDescription==label}.performClick()
            textLike("签名 SHA-256")
        }
        fun newEntry(title:String,user:String,password:String?) {
            click("新增密码条目")
            set("条目名称",title)
            set("用户名",user)
            if(password!=null)set("密码",password)
        }
        fun unlock(master:String){set("主密码",master);click("解锁密码库")}
    }

    @Suppress("DEPRECATION")
    private fun installTarget():String {
        val manager=shadowOf(app.packageManager)
        val cert=Signature(mark().toByteArray())
        val application=ApplicationInfo().apply{packageName=pkg;name="虚构客户端";nonLocalizedLabel="虚构客户端";enabled=true}
        val launcher=ActivityInfo().apply{packageName=pkg;name=pkg+".FormActivity";applicationInfo=application;enabled=true;exported=true}
        val signing=SigningInfo()
        shadowOf(signing).setSignatures(arrayOf(cert))
        shadowOf(signing).setPastSigningCertificates(arrayOf(cert))
        manager.installPackage(PackageInfo().apply{
            packageName=pkg
            applicationInfo=application
            activities=arrayOf(launcher)
            signingInfo=signing
            signatures=arrayOf(cert)
        })
        manager.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            ResolveInfo().apply { activityInfo=launcher;isDefault=true;nonLocalizedLabel="虚构客户端" }
        )
        return sha(cert.toByteArray())
    }
    private fun sha(value:ByteArray):String=MessageDigest.getInstance("SHA-256").digest(value).joinToString(""){"%02x".format(it)}
    private fun inspect(markers:List<String>) = disk {
        val sql=app.ledger.db.openHelper.writableDatabase
        val dbFile=File(requireNotNull(sql.path))
        val privateFiles=listOf(dbFile.parentFile!!,File(app.applicationInfo.dataDir,"shared_prefs"),app.filesDir,app.noBackupFilesDir)
            .filter{it.isDirectory}.flatMap{it.walkTopDown().filter(File::isFile).toList()}.distinct()
        assertTrue(dbFile in privateFiles)
        val serial=LedgerBackup.manifest(app.ledger).toString()
        assertFalse(markers.any(serial::contains))
        val encodings=listOf(Charsets.UTF_8,Charsets.UTF_16LE,Charsets.UTF_16BE)
        val encoded=markers.flatMap{m->encodings.map{cs->m.toByteArray(cs).toString(Charsets.ISO_8859_1)}}
        for(file in privateFiles){
            val bytes=file.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse("synthetic secret found in private file",encoded.any(bytes::contains))
        }
        val events=ShadowLog.getLogs()
        assertFalse("synthetic secret found in Android log",events.any{item->
            val event=item.tag+" "+item.msg+" "+(item.throwable?.stackTraceToString()?:"")
            markers.any(event::contains)
        })
        // Preserve only high-entropy sample hashes, enabling a post-JUnit check on this run's output.
        val project=File("../../../").canonicalFile
        val directory=File(project,".local/p7-authqa")
        fun writeAudit(name:String,contents:String){
            val file=File(directory,name)
            check(file.canonicalFile.toPath().startsWith(project.toPath()))
            for (ancestor in generateSequence(file as File?) {it.parentFile}) {
                val path=ancestor.toPath()
                check(!java.nio.file.Files.isSymbolicLink(path))
                if (ancestor.exists()) check(!java.nio.file.Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes::class.java,
                    java.nio.file.LinkOption.NOFOLLOW_LINKS).isOther)
            }
            java.nio.file.Files.createDirectories(directory.toPath())
            file.writeText(contents)
        }
        val hashes=markers.distinct().flatMap{m->encodings.map{cs->m.toByteArray(cs).let{it.size.toString()+" "+sha(it)}}}
        writeAudit("entry-markers.sha",hashes.joinToString("\n"))
        writeAudit("entry-counts.txt",listOf(privateFiles.size,events.size,markers.distinct().size).joinToString("\n"))
    }

    @Test fun twoAccountsForSameTargetRealFieldsIdentitySearchAndNoPlaintext() {
        val fingerprint=installTarget()
        val master=mark()
        val title1=mark()
        val title2=mark()
        val user1=mark()
        val user2=mark()
        val pass1=mark()
        val note=mark()
        val group=mark()
        val changed=mark()
        val search=mark()
        disk {app.ledger.initialize();store.create(master.toCharArray()).close()}
        val c=Robolectric.buildActivity(VaultActivity::class.java).setup().windowFocusChanged(true)
        val p=Page(c.get())
        val clip=app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        try {
            p.unlock(master)
            p.newEntry(title1,user1,pass1)
            p.set("网站域名"," HTTPS://Example.Invalid:443 ")
            p.bind()
            p.click("保存条目")
            p.click("返回密码库")
            p.newEntry(title2,user2,null)
            p.set("网站域名","example.invalid")
            p.set("备注",note)
            p.set("分组",group)
            p.bind()
            p.click("生成随机密码")
            val generated=p.field("密码").text.toString()
            p.click("生成随机密码")
            val second=p.field("密码").text.toString()
            assertTrue(second.length==24 && second!=generated && second.any(Char::isUpperCase) && second.any(Char::isLowerCase) && second.any(Char::isDigit) && second.any{!it.isLetterOrDigit()})
            p.click("显示输入密码")
            assertFalse(p.field("密码").transformationMethod is PasswordTransformationMethod)
            val previous=mark()
            clip.setPrimaryClip(android.content.ClipData.newPlainText("用户",previous))
            val visibleField=p.field("密码")
            visibleField.setSelection(0,visibleField.length())
            visibleField.onTextContextMenuItem(android.R.id.copy)
            visibleField.onTextContextMenuItem(android.R.id.cut)
            assertTrue(visibleField.text.toString()==second && clip.primaryClip!!.getItemAt(0).text.toString()==previous)
            p.click("隐藏输入密码")
            assertTrue(p.field("密码").transformationMethod is PasswordTransformationMethod)
            p.click("保存条目")
            p.click("复制用户名")
            assertTrue(clip.primaryClip!!.getItemAt(0).text.toString()==user2)
            p.click("复制密码")
            assertTrue(clip.primaryClip!!.getItemAt(0).text.toString()==second)
            p.click("显示密码")
            assertTrue(p.views.filterIsInstance<TextView>().any{it.contentDescription=="条目密码" && it.text.toString()==second})
            val original=disk{store.unlock(master.toCharArray()).use{it.entries}}
            assertTrue(original.size==2 && original.map{it.id}.distinct().size==2)
            assertTrue(original.all{it.domain=="example.invalid" && it.packageName==pkg && it.certificate==fingerprint})
            val id=original.single{it.username==user2}.id
            p.click("编辑条目")
            p.set("条目名称",changed)
            p.click("保存条目")
            p.click("返回密码库")
            p.set("搜索密码条目",user2)
            assertTrue(p.showsButton(changed));assertFalse(p.showsButton(title1))
            p.set("搜索密码条目",title1)
            assertTrue(p.showsButton(title1));assertFalse(p.showsButton(changed))
            p.set("搜索密码条目",search)
            assertFalse(p.showsButton(title1) || p.showsButton(changed))
            c.windowFocusChanged(false).pause().stop().restart().start().resume().visible().windowFocusChanged(true)
            p.unlock(master)
            assertTrue(p.field("搜索密码条目").text.isEmpty() && p.showsButton(title1) && p.showsButton(changed))
            val entries=disk{store.unlock(master.toCharArray()).use{it.entries}}
            assertTrue(entries.single{it.username==user1}==original.single{it.username==user1})
            assertTrue(entries.single{it.username==user2}==original.single{it.id==id}.copy(title=changed))
            inspect(listOf(master,title1,title2,user1,user2,pass1,generated,second,note,group,changed,search))
        } finally{c.pause().stop().destroy();app.ledger.db.close()}
    }

    @Test fun groupNamedAllOnlyShowsItsOwnEntries() {
        val master = mark()
        disk {
            app.ledger.initialize()
            store.create(master.toCharArray()).use { session ->
                for (group in listOf("全部", "日常")) {
                    val entry = VaultEntry(UUID.randomUUID().toString(), "测试" + group, "用户", mark(), group = group)
                    store.saveEntry(session, null, entry)
                }
            }
        }
        val controller = Robolectric.buildActivity(VaultActivity::class.java).setup().windowFocusChanged(true)
        try {
            val page = Page(controller.get())
            page.unlock(master)
            page.textLike("测试日常")
            page.views.filterIsInstance<TextView>().single { it.text == "分组：全部" }.performClick()
            assertTrue(page.showsButton("测试全部"))
            assertFalse(page.showsButton("测试日常"))
            page.views.filterIsInstance<TextView>().single { it.isClickable && it.text == "全部" }.performClick()
            assertTrue(page.showsButton("测试日常"))
        } finally {
            controller.pause().stop().destroy()
            app.ledger.db.close()
        }
    }

    @Test fun cancelledDraftAndFailedEditKeepExistingCiphertextAndRetryExactlyOnce() {
        val master=mark()
        val title=mark()
        val beforePass=mark()
        val afterPass=mark()
        val entry=VaultEntry(mark(),title,mark(),beforePass)
        disk{store.create(master.toCharArray()).use{store.save(it,listOf(entry))}}
        val c=Robolectric.buildActivity(VaultActivity::class.java).setup()
        val p=Page(c.get())
        try {
            p.unlock(master)
            val before=disk{store.snapshot()}
            p.newEntry(mark(),mark(),mark())
            p.click("取消")
            p.click(title)
            p.click("编辑条目")
            p.set("密码",afterPass)
            disk{app.ledger.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_entry BEFORE UPDATE ON vault_state BEGIN SELECT RAISE(ABORT,'fixture write failure'); END")}
            p.click("保存条目")
            p.textLike("失败")
            val failed=disk{store.snapshot()}
            assertTrue(failed.first==before.first && failed.second.contentEquals(before.second))
            disk{app.ledger.db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_entry")}
            p.click("保存条目")
            p.click("返回密码库")
            val final=disk{store.unlock(master.toCharArray()).use{it.entries}}
            assertTrue(final==listOf(entry.copy(password=afterPass)))
        } finally {c.pause().stop().destroy();app.ledger.db.close()}
    }

    @Test fun exactPackageAndDomainBindingBoundaries() {
        val expected=installTarget()
        assertTrue(VaultTargets.resolve(app.packageManager,pkg)?.certificate==expected)
        assertNull(VaultTargets.resolve(app.packageManager,"local.unknown.fixture"))
        assertEquals("xn--fa-hia.de",VaultTargets.normalizeDomain("faß.de"))
        assertEquals("fass.de",VaultTargets.normalizeDomain("fass.de"))
        assertEquals("xn--bcher-kva.example",VaultTargets.normalizeDomain("https://BÜCHER.Example.:443"))
        for (invalid in listOf("http://example.invalid","https://example.invalid/a","https://fake@example.invalid","https://example.invalid:8443","*.example.invalid")) {
            assertTrue("invalid target was accepted",runCatching{VaultTargets.normalizeDomain(invalid)}.isFailure)
        }
    }
}
