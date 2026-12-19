package com.yingti.app

import android.content.Context
import com.yingti.app.patterns.PatternStats
import com.yingti.app.patterns.PatternStatsStore
import com.yingti.app.history.ActivityStore
import com.yingti.app.patterns.PatternStatsCodec
import com.yingti.app.ui.DeviceAlias
import com.yingti.app.ble.DeviceProfile
import com.yingti.app.ui.Language
import com.yingti.app.ui.UiPrefs
import com.yingti.app.ui.YingtiPalettes
import org.json.JSONObject
import java.io.InputStream
import java.security.SecureRandom
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal object BackupCipher {
    private val magic = "AIU1".toByteArray()
    private const val LIMIT = 9_000_000
    private const val HEADER = 32 // version, salt (16), nonce (12)

    private fun cipher(mode: Int, header: ByteArray, password: String): Cipher {
        require(password.length in 12..256 && header.take(4) == magic.toList())
        val spec = PBEKeySpec(password.toCharArray(), header.copyOfRange(4, 20), 600_000, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, header, 20, 12))
            key.fill(0)
            updateAAD(header)
        }
    }

    fun seal(text: String, password: String): ByteArray {
        val header = ByteArray(HEADER).also { SecureRandom().nextBytes(it); magic.copyInto(it) }
        val bytes = text.toByteArray()
        require(bytes.size + HEADER + 16 <= LIMIT)
        return header + cipher(Cipher.ENCRYPT_MODE, header, password).doFinal(bytes)
    }

    fun read(input: InputStream): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(output.size() + n <= LIMIT)
            output.write(buffer, 0, n)
        }
        return output.toByteArray()
    }

    fun open(bytes: ByteArray, password: String): String {
        require(bytes.size in (HEADER + 16)..LIMIT)
        return cipher(Cipher.DECRYPT_MODE, bytes.copyOf(HEADER), password)
            .doFinal(bytes, HEADER, bytes.size - HEADER).toString(Charsets.UTF_8)
    }
}

/** Only these typed fields may cross an installation boundary. */
internal class PersonalBackup private constructor(
    val days: Map<String, Int>,
    val stats: PatternStats,
    val library: JSONObject?,
    private val recording: Boolean,
    private val prefs: JSONObject,
) {
    companion object {
        private val sliders = listOf("glassStrength", "wallpaperTransparency", "bubbleTransparency")
        private val flags = listOf("dark_theme", "dark_system", "dev_mode", "experiments", "overlay_enabled")

        suspend fun capture(app: Context, journal: ActivityStore, stats: PatternStatsStore, library: JSONObject?): String {
            val history = journal.snapshot()
            check(!history.storageError)
            val values = app.getSharedPreferences("yingti_ui", Context.MODE_PRIVATE)
            val prefs = JSONObject()
                .put("palette", UiPrefs.paletteKey(app))
                .put("language", Language.choice(app))
                .put("device_alias", UiPrefs.deviceAlias(app).orEmpty())
            flags.forEach { prefs.put(it, values.getBoolean(it, it in listOf("dev_mode", "overlay_enabled"))) }
            sliders.forEach { prefs.put(it, values.getFloat(it, if (it == "wallpaperTransparency") .8f else 0f).toDouble()) }
            return JSONObject().put("version", 1).put("preferences", prefs)
                .put("days", JSONObject(history.days)).put("recording", history.recording)
                .put("stats", JSONObject(PatternStatsCodec.encode(stats.state.value)))
                .put("devices", DeviceProfile.encode(DeviceProfile.load(app)))
                .put("library", library).toString()
        }

        fun decode(text: String): PersonalBackup {
            val data = JSONObject(text)
            require(data.getInt("version") == 1)
            val prefs = data.getJSONObject("preferences")
            flags.forEach { require(prefs.get(it) is Boolean) }
            sliders.forEach { require(prefs.getDouble(it) in 0.0..1.0) }
            require(prefs.getString("language") in Language.options)
            require(YingtiPalettes.any { it.key == prefs.getString("palette") })
            require(DeviceAlias.length(prefs.getString("device_alias")) <= DeviceAlias.MAX_LENGTH)
            if (data.has("devices")) {
                val devices = DeviceProfile.decode(data.getJSONArray("devices"))
                prefs.put("devices", DeviceProfile.encode(devices).toString())
            } else prefs.remove("devices")
            val dates = data.getJSONObject("days")
            require(dates.length() <= 366)
            val days = dates.keys().asSequence().associateWith {
                require(LocalDate.parse(it).toString() == it)
                (dates.get(it) as Int).also { n -> require(n in 0..10_000_000) }
            }
            val rawStats = data.getJSONObject("stats")
            val entries = rawStats.getJSONArray("patterns")
            require(entries.length() <= 200)
            repeat(entries.length()) { i ->
                val item = entries.getJSONObject(i)
                require(item.get("count") is Int && item.get("name") is String && item.get("id") is String)
            }
            val stats = PatternStatsCodec.decode(rawStats.toString())
            require(rawStats.getInt("version") == 1 && stats.entries.size == entries.length())
            require(stats.entries.values.all { it.count < Int.MAX_VALUE && it.name.length <= 256 && it.id.length <= 256 })
            val library = if (data.has("library")) data.getJSONObject("library") else null
            library?.let {
                require(it.getInt("version") == 1 && it.getJSONArray("patterns").length() <= 1000)
                require(it.toString().toByteArray().size <= 8_000_000)
            }
            return PersonalBackup(days, stats, library, data.getBoolean("recording"), prefs)
        }
    }

    suspend fun applyLocal(app: Context, journal: ActivityStore, store: PatternStatsStore) {
        journal.restore(days, recording)
        store.restore(stats)
        val edit = app.getSharedPreferences("yingti_ui", Context.MODE_PRIVATE).edit()
        flags.forEach { edit.putBoolean(it, prefs.getBoolean(it)) }
        sliders.forEach { edit.putFloat(it, prefs.getDouble(it).toFloat()) }
        listOf("device_alias", "language", "palette").forEach { edit.putString(it, prefs.getString(it)) }
        if (prefs.has("devices")) edit.putString("devices", prefs.getString("devices"))
        check(edit.commit())
    }
}
