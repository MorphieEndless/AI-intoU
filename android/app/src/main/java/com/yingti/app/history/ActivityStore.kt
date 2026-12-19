package com.yingti.app.history

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.UUID

/** ActivityHistory 的 JSON 编解码。pending 只活在内存里，不落盘。 */
internal object ActivityCodec {
    fun encode(history: ActivityHistory): String = JSONObject().apply {
        put("version", 1)
        put("recording", history.recording)
        put("events", JSONArray().apply { history.events.forEach { e ->
            put(JSONObject().put("id", e.id).put("time", e.time).put("source", e.source.name)
                .put("action", e.action).put("status", e.status.name).put("counted", e.counted))
        } })
        put("days", JSONObject(history.days))
    }.toString()

    fun decode(text: String, today: LocalDate = LocalDate.now()): ActivityHistory {
        val json = JSONObject(text)
        val entries = json.getJSONArray("events")
        val events = (0 until minOf(entries.length(), 500)).map { index ->
            val e = entries.getJSONObject(index)
            OperationEvent(e.getString("id"), e.getLong("time"), OperationSource.valueOf(e.getString("source")),
                e.getString("action"), OperationStatus.valueOf(e.getString("status")), e.optBoolean("counted"))
        }
        val days = json.getJSONObject("days")
        return ActivityHistory(
            events = events,
            days = days.keys().asSequence().associateWith { days.getInt(it) }
                .filterKeys { it >= today.minusDays(365).toString() && it <= today.toString() },
            // v0.19 及更早的文件没有这个字段，按「记录中」处理。
            recording = json.optBoolean("recording", true),
        )
    }
}

/** App-private, atomic local journal. No credentials, network payloads or cloud upload. */
class ActivityStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "activity-history.json"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private class Change(val receipt: CompletableDeferred<Boolean>? = null, val edit: (ActivityHistory) -> ActivityHistory)
    private val changes = Channel<Change>(Channel.UNLIMITED)
    private val mutable = MutableStateFlow(ActivityHistory())
    val state = mutable.asStateFlow()

    init {
        scope.launch {
            mutable.value = try { ActivityCodec.decode(file.openRead().bufferedReader().use { it.readText() }).recover() }
            catch (_: java.io.FileNotFoundException) { ActivityHistory() }
            catch (_: Exception) { ActivityHistory(storageError = true) }
            for (change in changes) {
                val receipts = mutableListOf<CompletableDeferred<Boolean>>()
                fun apply(change: Change, state: ActivityHistory): ActivityHistory {
                    change.receipt?.let(receipts::add)
                    return change.edit(state)
                }
                var next = apply(change, mutable.value)
                // A command generates several status transitions. Keep their order
                // and usage counts, but avoid an fsync for every transition.
                delay(50)
                var drained = 0
                while (drained < 127) {
                    val pending = changes.tryReceive().getOrNull() ?: break
                    next = apply(pending, next)
                    drained++
                }
                if (next === mutable.value && receipts.isEmpty()) continue
                try {
                    val stream = file.startWrite()
                    try {
                        stream.write(ActivityCodec.encode(next).toByteArray(Charsets.UTF_8))
                        file.finishWrite(stream)
                    } catch (e: Exception) { file.failWrite(stream); throw e }
                    mutable.value = next.copy(storageError = false)
                } catch (_: Exception) { mutable.value = next.copy(storageError = true) }
                receipts.forEach { it.complete(!mutable.value.storageError) }
            }
        }
    }
    private fun enqueue(edit: (ActivityHistory) -> ActivityHistory) { changes.trySend(Change(edit = edit)) }
    suspend fun snapshot(): ActivityHistory {
        // Wait for startup and every event already queued, without rewriting a corrupt file.
        val result = CompletableDeferred<ActivityHistory>()
        changes.send(Change { result.complete(it); it })
        return result.await()
    }
    suspend fun restore(days: Map<String, Int>, recording: Boolean) {
        val receipt = CompletableDeferred<Boolean>()
        changes.send(Change(receipt) { it.copy(days = days, recording = recording) })
        check(receipt.await())
    }
    fun begin(source: OperationSource, action: String): String {
        val event = OperationEvent(UUID.randomUUID().toString(), System.currentTimeMillis(), source, action.take(100))
        enqueue { it.add(event) }
        return event.id
    }
    fun update(id: String, status: OperationStatus, usage: Boolean = false) {
        val day = LocalDate.now()
        enqueue { it.update(id, status, usage, day) }
    }
    fun setRecording(enabled: Boolean) { enqueue { it.copy(recording = enabled) } }
    fun clearEvents() { enqueue { it.clearEvents() } }
    fun clear() { enqueue { it.clearAll() } }
}
