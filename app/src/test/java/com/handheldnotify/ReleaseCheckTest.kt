package com.handheldnotify

import org.junit.Assert.*
import org.junit.Test

class ReleaseCheckTest {
    private val base = "https://github.com/ilyKitzv/BetterNotifier/releases/download/v1.2/"
    private val apk = base + "BetterNotifier-1.2.apk"

    @Test fun newer() = assertTrue(isNewerRelease("1.9", "v1.10"))
    @Test fun same() = assertFalse(isNewerRelease("1.0", "v1.0.0"))
    @Test fun older() = assertFalse(isNewerRelease("2.0", "v1.9"))
    @Test(expected = IllegalArgumentException::class) fun invalid() { isNewerRelease("1.0", "oops") }
    @Test fun preferredAsset() = assertEquals(apk, selectApk("v1.2", listOf(base + "other.apk", apk)))
    @Test fun genericAsset() {
        val generic = base + "app-release.apk"
        assertEquals(generic, selectApk("v1.2", listOf(generic, apk + ".sha256")))
    }
    @Test fun noSafeMatch() {
        assertNull(selectApk("v1.2", emptyList()))
        assertNull(selectApk("v1.2", listOf(base + "a.apk", base + "b.apk")))
        assertNull(selectApk("v1.2", listOf("https://example.com/file.apk", base + "../file.apk")))
        assertNull(selectApk("v1.3", listOf(apk)))
    }
}
