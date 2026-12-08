package local.youyu.xiaozhang.ui

import android.app.Application
import android.database.sqlite.SQLiteException
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import local.youyu.xiaozhang.store.*
import java.io.IOException
import java.security.GeneralSecurityException

class LedgerModel(application: Application) : AndroidViewModel(application) {
    private val app = application as local.youyu.xiaozhang.YouyuApplication
    val store = app.ledger
    val plans = app.plans
    var data by mutableStateOf<LedgerView?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    init { run({ store.initialize(); plans.catchUp(java.time.LocalDate.now(app.clock)) }) }
    fun <T> run(work: () -> T, done: (T) -> Unit = {}) {
        launchWork({ work() to store.view() }) { (result,snapshot) ->
            data = snapshot
            local.youyu.xiaozhang.platform.CreditReminders.refresh(getApplication())
            done(result)
        }
    }
    fun <T> launchWork(work: () -> T, done: (T) -> Unit = {}) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                done(withContext(Dispatchers.IO) { work() })
            } catch (e: local.youyu.xiaozhang.vault.VaultFault) { error = e.reason.display }
            catch (e: IllegalArgumentException) { error = e.message ?: "输入无效" }
            catch (e: BackupExportFailure) { error = "备份未完整写入或无法回读校验。请重新选择文件导出。" }
            catch (e: IOException) { error = "文件读写失败，请检查所选文件及可用空间。" }
            catch (e: SQLiteException) { error = "数据库操作失败，修改未提交。请检查存储空间与文件。" }
            catch (e: java.security.KeyStoreException) { error = "本机还原密钥不可用，请检查设备解锁状态后重试。" }
            catch (e: java.security.ProviderException) { error = "设备密钥服务不可用，请解锁设备后重试。" }
            catch (e: GeneralSecurityException) { error = "认证失败，请核对备份密码和文件完整性。" }
            catch (e: org.json.JSONException) { error = "备份内容不完整或格式无效。" }
            catch (e: SecurityException) { error = "文件访问被拒绝，请重新选择。" }
            finally { busy = false }
        }
    }
}
