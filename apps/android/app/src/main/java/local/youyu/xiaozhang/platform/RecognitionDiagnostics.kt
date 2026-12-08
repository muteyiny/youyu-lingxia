package local.youyu.xiaozhang.platform

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray

internal enum class DiagnosticService(val title: String) {
    NOTIFICATIONS("通知监听"), ACCESSIBILITY("页面采集")
}

internal data class ServiceEvent(val at: Long, val description: String)
internal data class SampleAttempt(
    val token: String,
    val received: Boolean = false,
    val workId: String? = null,
    val previousOwners: Set<String> = emptySet(),
    val problem: String? = null,
)

internal class RecognitionDiagnostics(private val prefs: SharedPreferences) {
    private val eventLog = MutableStateFlow(readEvents())
    val events = eventLog.asStateFlow()
    private val attempts = MutableStateFlow<Map<Int, SampleAttempt>>(emptyMap())
    val samples = attempts.asStateFlow()
    private val callbackCounts = MutableStateFlow<Map<Int, Int>>(emptyMap())
    val sampleCallbacks = callbackCounts.asStateFlow()

    private fun readEvents(): List<ServiceEvent> {
        val rows = JSONArray(prefs.getString("events", "[]"))
        return List(rows.length()) { i ->
            val row = rows.getJSONArray(i)
            ServiceEvent(row.getLong(0), row.getString(1))
        }
    }

    @Synchronized fun authorization(service: DiagnosticService, granted: Boolean) {
        val key = "grant_" + service.name
        if (prefs.contains(key) && prefs.getBoolean(key, false) == granted) return
        append(service, if (granted) "检测到已授权" else "检测到未授权", prefs.edit().putBoolean(key, granted))
    }

    @Synchronized fun event(service: DiagnosticService, text: String) = append(service, text, prefs.edit())

    private fun append(service: DiagnosticService, text: String, edit: SharedPreferences.Editor) {
        val latest = (listOf(ServiceEvent(System.currentTimeMillis(), service.title + " · " + text)) + eventLog.value).take(24)
        val json = JSONArray()
        latest.forEach { json.put(JSONArray().put(it.at).put(it.description)) }
        edit.putString("events", json.toString()).apply()
        eventLog.value = latest
    }

    fun submitting(sample: Int, token: String) {
        attempts.update { it + (sample to SampleAttempt(token)) }
    }
    fun received(sample: Int, token: String) {
        callbackCounts.update { it + (sample to (it.getOrDefault(sample, 0) + 1)) }
        update(sample, token) { it.copy(received = true) }
    }
    fun processing(sample: Int, token: String, workId: String, owners: Set<String>) {
        update(sample, token) { it.copy(workId = workId, previousOwners = owners) }
    }
    fun failed(sample: Int, token: String, message: String) {
        update(sample, token) { it.copy(problem = message) }
    }
    private fun update(sample: Int, token: String, change: (SampleAttempt) -> SampleAttempt) {
        attempts.update { existing ->
            val current = existing[sample]
            if (current?.token == token) existing + (sample to change(current)) else existing
        }
    }
}
