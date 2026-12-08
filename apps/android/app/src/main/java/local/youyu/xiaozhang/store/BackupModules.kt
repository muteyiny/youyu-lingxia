package local.youyu.xiaozhang.store

import android.content.Context
import android.util.Base64
import androidx.room.Room
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.util.Collections
import java.util.EnumSet
import local.youyu.xiaozhang.vault.*

enum class BackupModule(val key: String) {
    LEDGER("ledger"), PLANS("plans"), VAULT("vault"), SETTINGS("settings"), ATTACHMENTS("attachments")
}

private fun selectedCopy(values: Set<BackupModule>): Set<BackupModule> {
    require(values.isNotEmpty()) { "请至少选择一个可用模块" }
    return Collections.unmodifiableSet(EnumSet.copyOf(values))
}

// Capture the validated copy, not the caller's mutable org.json tree.
class BackupArchive private constructor(private val encoded: String,val local: Boolean) {
    val modules: Set<BackupModule>
    val vaultAbsent: Boolean
    val format: Int
    internal val attachments: BackupAttachments?
    internal val settings: BackupSettings?

    init {
        val doc = JSONObject(encoded)
        format = doc.get("format") as? Int ?: throw IllegalArgumentException("备份版本无效")
        if (format in 8..LedgerBackup.CURRENT_FORMAT) {
            require(doc.keys().asSequence().toSet() == setOf("format","createdAt","modules")) { "备份模块目录格式无效" }
            require(doc.get("createdAt") is Number) { "备份时间格式无效" }
            val catalog = doc.getJSONObject("modules")
            val keys = catalog.keys().asSequence().toSet()
            val supported = if (format==8) setOf(BackupModule.LEDGER,BackupModule.PLANS,BackupModule.VAULT) else BackupModule.entries.toSet()
            modules = selectedCopy(supported.filter { it.key in keys }.toSet())
            require(keys.size == modules.size) { "备份含未知模块" }
            var rows = 0L
            for (module in modules.filter { it == BackupModule.LEDGER || it == BackupModule.PLANS }) {
                val part = catalog.getJSONObject(module.key)
                LedgerBackup.checkCollections(module,part,format)
                rows += part.keys().asSequence().sumOf { part.getJSONArray(it).length().toLong() }
            }
            attachments = if (BackupModule.ATTACHMENTS in modules) BackupAttachments(catalog.getJSONObject("attachments")) else null
            settings = if (BackupModule.SETTINGS in modules) BackupSettings.decode(catalog.getJSONObject("settings"),format) else null
            require(rows + (attachments?.count ?: 0) + (attachments?.links?.count ?: 0) <= 40_000) { "所选模块超过当前备份条数上限" }
            val vault = if (BackupModule.VAULT in modules) catalog.getJSONObject("vault") else null
            vaultAbsent = vault?.has("absent") == true
            if (vault != null) {
                if (vaultAbsent) require(local && vault.length() == 1 && vault.get("absent") == true) { "外部文件不支持恢复到无密码库" }
                else require(vault.length() == 1 && vault.get("envelope") is String) { "密码库模块清单无效" }
            }
        } else {
            val version = LedgerBackup.legacyFormat(doc)
            modules = selectedCopy(if (version == 7) setOf(BackupModule.LEDGER,BackupModule.PLANS) else setOf(BackupModule.LEDGER))
            vaultAbsent = false
            attachments = null
            settings = null
        }
    }

    internal fun document() = JSONObject(encoded)
    companion object {
        internal fun external(doc: JSONObject) = BackupArchive(doc.toString(),false)
        internal fun localPoint(recovery: RecoveryCopy) = BackupArchive(recovery.read().toString(),true)
        internal fun localSnapshot(history: LocalBackupHistory,id: String) = BackupArchive(history.read(id).toString(),true)
    }
}

private class SelectedData(archive: BackupArchive,private val selection: Set<BackupModule>) {
    private val source = archive.document()
    private val catalog = if (archive.format >= 8) source.getJSONObject("modules") else null
    val format = archive.format
    private fun part(which: BackupModule): JSONObject? =
        if (which in selection) catalog?.getJSONObject(which.key) ?: source else null
    private val ledger = part(BackupModule.LEDGER)
    private val plans = part(BackupModule.PLANS)
    private val attachments = archive.attachments.takeIf { BackupModule.ATTACHMENTS in selection }
    private val settings = archive.settings.takeIf { BackupModule.SETTINGS in selection }
    val vault = part(BackupModule.VAULT)?.takeUnless { archive.vaultAbsent }?.let {
        val text = it.getString("envelope")
        require(text.length <= ((VaultEnvelope.MAX_SIZE+2)/3)*4) { "密码库模块超过容量限制" }
        val bytes = Base64.decode(text,Base64.NO_WRAP)
        require(Base64.encodeToString(bytes,Base64.NO_WRAP) == text) { "密码库密文编码无效" }
        bytes
    }

    fun rehearse(staging: Ledger,target: Ledger?) {
        if (ledger == null) staging.initialize()
        LedgerBackup.restoreRows(staging,ledger,format,plans)
        settings?.install(staging)
        if (attachments != null) {
            if (ledger != null) attachments.install(staging)
            else target?.atomic { attachments.links.requireTargets(target) }
        } else if (ledger != null && format >= 9 && target != null) {
            val preserved = target.atomic { AttachmentLinks.capture(target) }
            preserved.requireTargets(staging)
        }
    }

    fun install(store: Ledger) {
        val preserved = if (format >= 9 && ledger != null && attachments == null) AttachmentLinks.capture(store) else null
        LedgerBackup.restoreRows(store,ledger,format,plans)
        if (preserved != null) {
            preserved.requireTargets(store)
            preserved.install(store)
        }
        settings?.install(store)
        attachments?.install(store)
    }

    fun summary(store: Ledger,absent: Boolean): String = buildList {
        if (ledger != null) {
            val view = store.view()
            add("共 ${view.books.size} 个账本、${view.accounts.size} 个账户、${view.entries.count { it.deletedAt == null }} 笔有效账单、${view.budgets.size} 个预算期间、${view.dues().size} 个有效分期期次")
        }
        if (plans != null) add("将替换本机计划，共 ${plans.getJSONArray("planRules").length()} 条每日规则、${plans.getJSONArray("planItems").length()} 条日期计划")
        else if (format < 7) add("旧备份保留本机计划和提醒记录")
        if (vault != null) add("已验证密码库，恢复后须用原主密码或恢复码，生物识别需重新绑定")
        if (absent) add("还原后本机没有密码库。如当前已有库，移除前须确认并验证当前库凭证。")
        if (settings != null) add("将恢复外观、减少动效及账单附件开关")
        if (attachments != null) add("将替换本机头像及账单图片，共 ${attachments.count} 张图片、${attachments.links.count} 个账单版本关联")
        else if (format >= 9 && ledger != null) add("本机图片和原账单版本的图片关联保留")
        if (format < 9 && ledger != null) add("此版本将头像、账单图片及附件开关随普通账本一起恢复")
    }.joinToString("。")
}

// Only verify() can construct a trial. The selected collections and verified ciphertext stay private.
class BackupTrial private constructor(val modules: Set<BackupModule>,private val data: SelectedData,
                                      private val absent: Boolean,val summary: String) {
    private var committed = false

    companion object {
        internal fun verify(context: Context,archive: BackupArchive,selected: Set<BackupModule>,credential: CharArray?,useRecovery: Boolean,target: Ledger?): BackupTrial {
            val selection = selectedCopy(selected)
            require(archive.modules.containsAll(selection)) { "备份中没有所选模块" }
            val data = SelectedData(archive,selection)
            data.vault?.let { bytes ->
                val input = credential?.takeIf { it.isNotEmpty() } ?: throw IllegalArgumentException("请输入原密码库主密码或恢复码")
                VaultRecovery.verifyPortable(bytes,input,useRecovery)
            }
            val absent = BackupModule.VAULT in selection && archive.vaultAbsent
            val db = Room.inMemoryDatabaseBuilder(context.applicationContext,LedgerDb::class.java).build()
            return try {
                val test = Ledger(db)
                test.atomic {
                    data.rehearse(test,target)
                    data.vault?.let { VaultStore(test).installPortable(it) }
                }
                BackupTrial(selection,data,absent,data.summary(test,absent))
            } finally { db.close() }
        }
    }

    @Synchronized internal fun commit(store: Ledger,recovery: RecoveryCopy,clearLocalAbsence: Boolean,
                                      currentCredential: CharArray?,useRecovery: Boolean): Boolean {
        check(!committed) { "此恢复操作已经完成，请重新读取备份" }
        val replacement = store.atomic {
            val vault = VaultStore(store)
            val replacing = BackupModule.VAULT in modules && (!absent || vault.exists())
            if (absent && !replacing && modules.size == 1) return@atomic null
            if (absent && replacing) {
                require(clearLocalAbsence) { "请明确确认恢复到无密码库" }
                val current = currentCredential?.takeIf { it.isNotEmpty() } ?: throw IllegalArgumentException("移除现有库前请验证当前库的主密码或恢复码")
                VaultRecovery.verifyPortable(vault.snapshot().second,current,useRecovery)
            }
            val before = LedgerBackup.modulesManifest(store,BackupModule.entries.toSet(),true)
            val previous = if (replacing) vault.deviceAlias() else null
            data.install(store)
            if (replacing) vault.installPortable(data.vault)
            // Checkpoint publication and every selected module commit, or roll back, together.
            recovery.write(before)
            replacing to previous
        }
        committed = true
        val (changedVault,oldAlias) = replacement ?: return false
        if (changedVault) store.vaultAccess.replaced()
        if (oldAlias != null && oldAlias.startsWith(BIO_ALIAS_PREFIX)) {
            try { KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(oldAlias) } }
            catch (e: GeneralSecurityException) { android.util.Log.w("Vault","旧设备密钥未能清理") }
            catch (e: IOException) { android.util.Log.w("Vault","旧设备密钥服务读取失败") }
            catch (e: ProviderException) { android.util.Log.w("Vault","旧设备密钥服务暂不可用") }
        }
        return true
    }
}
