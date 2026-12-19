package com.yingti.app.patterns

import com.yingti.app.auth.ApiClient
import com.yingti.app.auth.ConnectionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The app reads the MCP user's existing server library; it never scrapes tool prose. */
interface LibraryApi {
    suspend fun list(offset: Int = 0, filter: String = "all", query: String = ""): PatternPage
    suspend fun listIfChanged(offset: Int, filter: String, query: String, etag: String?): PatternPage = list(offset, filter, query)
    suspend fun get(id: String): JSONObject
    suspend fun patch(id: String, changes: JSONObject): JSONObject
    suspend fun delete(id: String)
    suspend fun restore(id: String): JSONObject
}

class PatternApi(private val config: ConnectionConfig, base: OkHttpClient = ApiClient.defaultClient()) : LibraryApi {
    private val client = base.newBuilder().callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    override suspend fun list(offset: Int, filter: String, query: String) = listIfChanged(offset, filter, query, null)
    override suspend fun listIfChanged(offset: Int, filter: String, query: String, etag: String?): PatternPage {
        require(offset >= 0 && filter in listOf("all", "liked", "favorites") && query.length <= 120)
        val url = HttpUrl.Builder().scheme("https").host("example.com")
            .addQueryParameter("offset", offset.toString()).addQueryParameter("limit", "30")
            .addQueryParameter("include_steps", "true").addQueryParameter("filter", filter).addQueryParameter("q", query).build()
        val reply = request("GET", "?${url.encodedQuery}", ifNoneMatch = etag)
        if (reply.code == 304) return PatternPage(emptyList(), 0, reply.etag ?: etag, notModified = true)
        return withContext(Dispatchers.Default) {
            val json = JSONObject(reply.body)
            val list = json.getJSONArray("patterns")
            PatternPage((0 until list.length()).map { PatternSummary.from(list.getJSONObject(it)) }, json.getInt("total"), reply.etag)
        }
    }
    override suspend fun get(id: String): JSONObject {
        validateId(id)
        return JSONObject(request("GET", "/$id").body).also { PatternDefinition.from(it) }
    }
    override suspend fun patch(id: String, changes: JSONObject): JSONObject {
        validateId(id)
        require(changes.length() > 0 && changes.keys().asSequence().all { it in setOf("is_liked", "is_favorite", "description", "repeat") })
        return JSONObject(request("PATCH", "/$id", changes).body).also { PatternDefinition.from(it) }
    }
    override suspend fun restore(id: String): JSONObject {
        validateId(id)
        return JSONObject(request("POST", "/$id/restore", JSONObject()).body).also { PatternDefinition.from(it) }
    }
    private fun validateId(id: String) { require(id == "builtin-wave" || id.matches(Regex("[0-9a-f]{12}"))) }
    override suspend fun delete(id: String) {
        validateId(id)
        request("DELETE", "/$id")
    }
    suspend fun exportLibrary() = JSONObject(request("GET", "/transfer/archive").body)
    suspend fun importLibrary(archive: JSONObject) {
        request("POST", "/transfer/archive", archive)
    }
    private class Reply(val code: Int, val body: String, val etag: String?)
    private suspend fun request(method: String, suffix: String, body: JSONObject? = null, ifNoneMatch: String? = null): Reply = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(ConnectionConfig.resolveHttpPath(config.normalizedBaseUrl, "/patterns") + suffix)
            .header("Authorization", "Bearer ${config.token.trim()}").header("Accept", "application/json")
            .apply { if (ifNoneMatch != null) header("If-None-Match", ifNoneMatch) }
            .method(method, body?.toString()?.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(IOException("无法连接波形库，请检查网络和服务器"))
            }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (it.code == 304 && ifNoneMatch != null) return@use Reply(304, "", it.header("ETag"))
                        check(it.isSuccessful) {
                            when (it.code) {
                                401, 403 -> "波形库认证失败，请确认手机与 AI 使用同一用户的 Token"
                                404 -> "波形不存在，或服务器尚未升级到支持客户端波形库的版本"
                                409 -> "当前操作无法完成，可能已超过撤销时间或存在同名波形"
                                422 -> "波形备注、标记或循环轮数不正确（总时长不能超过 10 分钟），请检查后重试"
                                429 -> "请求过于频繁，请稍后刷新"
                                else -> "波形库请求失败（HTTP ${it.code}）"
                            }
                        }
                        val source = it.body?.source() ?: error("波形库响应为空")
                        val limit = if (suffix == "/transfer/archive") 8_000_000L else 2_000_000L
                        source.request(limit + 1)
                        check(source.buffer.size <= limit) { "波形库响应过大" }
                        Reply(it.code, source.readUtf8(), it.header("ETag"))
                    }
                }
                if (continuation.isActive) result.fold({ continuation.resume(it) }, { continuation.resumeWithException(it) })
            }
        })
    }
}

data class PatternPage(val patterns: List<PatternSummary>, val total: Int, val etag: String? = null, val notModified: Boolean = false)
data class PatternSummary(val id: String, val name: String, val description: String, val steps: Int, val repeat: Int, val totalMs: Long,
    val definition: PatternDefinition? = null) {
    companion object {
        fun from(j: JSONObject) = PatternSummary(j.getString("id"), j.getString("name"), j.optString("description"),
            j.getInt("step_count"), j.getInt("repeat"), j.getLong("total_ms"),
            if (j.optJSONArray("steps") != null) PatternDefinition.from(j) else null)
    }
}

/** Validate before IPC; the dispatcher independently validates again. Scale is applied there exactly once. */
fun playbackCommand(pattern: JSONObject): JSONObject {
    val steps = pattern.getJSONArray("steps")
    val repeat = pattern.getInt("repeat")
    val scale = pattern.getDouble("intensity_scale")
    require(pattern.getDouble("repeat") == repeat.toDouble())
    require(steps.length() in 1..128 && repeat in 1..60 && scale.isFinite() && scale in 0.0..1.0)
    var total = 0L
    for (i in 0 until steps.length()) {
        val step = steps.getJSONObject(i)
        val ms = step.getLong("duration_ms")
        require(ms in 100..600_000 && step.getDouble("duration_ms") == ms.toDouble())
        total += ms
        for (key in listOf("vibrate", "constrict")) {
            val value = step.optDouble(key, 0.0)
            require(value.isFinite() && value in 0.0..1.0)
        }
        if (!step.isNull("constrict_mode")) {
            val mode = step.getDouble("constrict_mode")
            require(mode in 1.0..8.0 && mode == mode.toInt().toDouble())
        }
    }
    require(total * repeat <= 600_000)
    val device = pattern.optString("device", "yingti")
    require(device == "yingti" || device == "all") { "本客户端暂不支持此波形的设备" }
    return JSONObject(pattern.toString()).put("type", "custom_pattern").put("device", device)
}
