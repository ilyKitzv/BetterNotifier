package com.handheldnotify

import org.junit.Assert.*
import org.junit.Test

class NotificationHistoryTest {
    private val seen = NotificationHistory()

    @Test fun boundary() = assertFalse(expired(1, 120001))
    @Test fun stale() = assertTrue(expired(1, 120002))
    @Test fun missingTime() = assertFalse(expired(0, 130000))
    @Test fun interleaved() {
        assertTrue(seen.accept("a", "T", "X"))
        assertTrue(seen.accept("b", "T", "X"))
        assertFalse(seen.accept("a", "T", "X"))
    }
    @Test fun collision() {
        assertTrue(seen.accept("a", "", "FB"))
        assertTrue(seen.accept("a", "", "Ea"))
    }
    @Test fun repost() {
        seen.accept("a", "", "X")
        seen.remove("a")
        assertTrue(seen.accept("a", "", "X"))
    }
    @Test fun counter() = assertEquals("(3) APP", ToastContent("APP", "", "", count = 3).displayHeader)
    @Test fun newer() = assertEquals("UPDATE AVAILABLE: v1.10", releaseStatus("1.9", "v1.10"))
    @Test fun same() = assertEquals("VERSION 1.0 IS UP TO DATE", releaseStatus("1.0", "v1.0.0"))
    @Test(expected = IllegalArgumentException::class) fun invalid() { releaseStatus("1.0", "oops") }
}
