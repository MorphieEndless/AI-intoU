package com.yingti.app.ble

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal fun bytes(hex: String): ByteArray {
    val compact = hex.replace(" ", "")
    require(hex.length <= 80 && compact.matches(Regex("(?:[0-9a-fA-F]{2}){1,20}")))
    return compact.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

internal data class Frame(val name: String, val hex: String) {
    init {
        require(name.isNotBlank() && name.length <= 48)
        bytes(hex)
    }
}

internal data class FrameSet(val family: String, val stop: String, val interval: Int, val frames: List<Frame>) {
    init {
        bytes(stop)
        require(family.isNotBlank() && family.length <= 64 && interval in 250..5000 && frames.size in 1..64)
    }
    fun json() = JSONObject().put("version", 1).put("family", family).put("intervalMs", interval)
        .put("stop", stop).put("frames", JSONArray().apply {
            frames.forEach { put(JSONObject().put("name", it.name).put("hex", it.hex)) }
        })

    companion object {
        val presets = listOf(
            FrameSet("SVAKOM · 03", "55030000000000", 800, listOf(Frame("V1", "55030000010100"))),
            FrameSet("SVAKOM · 09", "55090000000000", 800, listOf(Frame("S1", "55090000050100"))),
            FrameSet("Lovense · ASCII", "566962726174653A303B", 1000, listOf(Frame("V1", "566962726174653A313B"))),
        )

        fun parse(text: String): FrameSet {
            require(text.length <= 32768)
            val j = JSONObject(text)
            require(j.get("version") == 1 && j.get("intervalMs") is Int)
            val frames = j.getJSONArray("frames")
            require(frames.length() in 1..64)
            return FrameSet(j.get("family") as String, j.get("stop") as String, j.getInt("intervalMs"),
                List(frames.length()) { i ->
                    val item = frames.getJSONObject(i)
                    Frame(item.get("name") as String, item.get("hex") as String)
                })
        }
    }
}

internal data class Endpoint(val service: UUID, val characteristic: UUID)
internal data class DeviceProfile(val address: String, val name: String, val endpoint: Endpoint,
                                  val set: FrameSet, val pinned: Boolean) {
    init {
        require(address.matches(Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")) && name.isNotBlank() && name.length <= 40)
    }

    companion object {
        fun encode(list: List<DeviceProfile>) = JSONArray().apply {
            list.forEach { p ->
                put(JSONObject().put("address", p.address).put("name", p.name).put("pinned", p.pinned)
                    .put("service", p.endpoint.service.toString()).put("write", p.endpoint.characteristic.toString())
                    .put("set", p.set.json()))
            }
        }

        fun decode(list: JSONArray): List<DeviceProfile> {
            require(list.length() <= 32)
            return List(list.length()) { i ->
                val item = list.getJSONObject(i)
                DeviceProfile(item.getString("address"), item.getString("name"),
                    Endpoint(UUID.fromString(item.getString("service")), UUID.fromString(item.getString("write"))),
                    FrameSet.parse(item.getJSONObject("set").toString()), item.getBoolean("pinned"))
            }.also { require(it.distinctBy { p -> p.address }.size == it.size) }
        }

        fun load(context: Context) = runCatching {
            decode(JSONArray(context.getSharedPreferences("yingti_ui", 0).getString("devices", "[]")))
        }.getOrDefault(emptyList())

        fun store(context: Context, list: List<DeviceProfile>) {
            require(list.size <= 32)
            context.getSharedPreferences("yingti_ui", 0).edit().putString("devices", encode(list).toString()).apply()
        }
    }
}
