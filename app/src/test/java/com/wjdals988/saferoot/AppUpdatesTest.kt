package com.wjdals988.saferoot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdatesTest {
    @Test
    fun selectsNewerVersionByNumericComponents() {
        val update = availableAppUpdate("1.3.9", "v1.3.10", setOf("ando-1.3.10.apk"))
        assertEquals("1.3.10", update?.version)
        assertEquals("https://github.com/wjdals988/ando-android/releases/download/v1.3.10/ando-1.3.10.apk", update?.apkUrl)
        assertEquals("2.0.0", availableAppUpdate("1.99.99", "v2.0.0", setOf("ando-2.0.0.apk"))?.version)
    }

    @Test
    fun ignoresCurrentOlderPrereleaseAndMalformedVersions() {
        assertNull(availableAppUpdate("1.3.0", "v1.3.0", setOf("ando-1.3.0.apk")))
        assertNull(availableAppUpdate("1.3.0", "v1.2.99", setOf("ando-1.2.99.apk")))
        assertNull(availableAppUpdate("1.3.0", "v1.4.0-beta", setOf("ando-1.4.0-beta.apk")))
        assertNull(availableAppUpdate("1.3.0", "v2147483648.0.0", setOf("ando-2147483648.0.0.apk")))
    }

    @Test
    fun requiresMatchingAndroidApkAsset() {
        assertNull(availableAppUpdate("1.3.0", "v1.4.0", setOf("ando-1.4.0.aab", "ando-1.3.0.apk")))
    }
}
