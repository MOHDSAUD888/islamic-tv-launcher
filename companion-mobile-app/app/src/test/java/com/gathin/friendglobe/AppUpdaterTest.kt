package com.gathin.friendglobe

import com.gathin.friendglobe.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun parseVersionJsonValidatesHttpsAndFields() {
        val good = """
            {
              "versionCode": 2,
              "versionName": "1.1.0",
              "apkUrl": "https://saud-friend-globe-888.web.app/app/friend-globe-latest.apk",
              "sha256": "ABCDEF",
              "notes": "Live status + auto update"
            }
        """.trimIndent()
        val info = AppUpdater.parseVersionJson(good)
        assertNotNull(info)
        assertEquals(2, info!!.versionCode)
        assertEquals("1.1.0", info.versionName)
        assertEquals("abcdef", info.sha256)
        assertTrue(AppUpdater.isUpdateAvailable(1, info))
        assertFalse(AppUpdater.isUpdateAvailable(2, info))

        val insecure = """
            { "versionCode": 3, "versionName": "1.2.0", "apkUrl": "http://example.com/app.apk" }
        """.trimIndent()
        assertNull(AppUpdater.parseVersionJson(insecure))
    }
}
