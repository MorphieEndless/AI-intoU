package com.yingti.app

import org.junit.Assert.*
import org.junit.Test
import com.yingti.app.ui.Language

class BackupTest {
    @Test fun sealedBackupRequiresPasswordAndAuthenticBytes() {
        val password = "a long passphrase"
        val bytes = BackupCipher.seal("private data", password)
        assertFalse(String(bytes).contains("private data"))
        assertEquals("private data", BackupCipher.open(bytes, password))
        assertThrows(Exception::class.java) { BackupCipher.open(bytes, "other passphrase") }
        bytes[bytes.lastIndex] = 1.xor(bytes.last().toInt()).toByte()
        assertThrows(Exception::class.java) { BackupCipher.open(bytes, password) }
        assertThrows(Exception::class.java) { BackupCipher.open(byteArrayOf(), password) }
    }

    @Test fun importRejectsUnboundedOrInvalidLocalData() {
        val data = org.json.JSONObject("""{
            "version":1,"preferences":{"dev_mode":false,"dark_theme":true,"dark_system":false,
            "experiments":false,"overlay_enabled":true,"language":"zh","device_alias":"test",
            "palette":"wine","wallpaperTransparency":0.4,"bubbleTransparency":0.5,"glassStrength":0},
            "days":{"2026-11-07":3},"stats":{"version":1,"patterns":[]},
            "devices":[],"recording":false
        }""")
        assertEquals(3, PersonalBackup.decode(data.toString()).days["2026-11-07"])
        data.getJSONObject("days").put("2026-11-07", -1)
        assertThrows(Exception::class.java) { PersonalBackup.decode(data.toString()) }
        data.getJSONObject("days").put("2026-11-07", 3)
        data.getJSONObject("preferences").put("language", "invalid")
        assertThrows(Exception::class.java) { PersonalBackup.decode(data.toString()) }
    }

    @Test fun languageFallsBackToChinese() {
        assertEquals("fr", Language.resolve("system", "fr"))
        assertEquals("ar", Language.resolve("ar", "ru"))
        assertEquals("zh", Language.resolve("system", "it"))
        assertEquals("zh", Language.resolve("invalid", "en"))
    }
}
