package com.handheldnotify

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsParsingTest {

    // ---- quick replies

    @Test
    fun `quick replies are trimmed and empty slots dropped`() {
        assertEquals(listOf("OK", "brb"), QuickReplies.clean(listOf("  OK ", "", "   ", "brb")))
    }

    @Test
    fun `a quick reply stays on one line`() {
        assertEquals(listOf("a b"), QuickReplies.clean(listOf("a\nb")))
    }

    @Test
    fun `at most five quick replies`() {
        assertEquals(QuickReplies.MAX, QuickReplies.clean(List(9) { "r$it" }).size)
        assertEquals(QuickReplies.MAX, QuickReplies.parse(List(9) { "r$it" }.joinToString("\n")).size)
    }

    @Test
    fun `quick replies survive saving and loading`() {
        val replies = listOf("OK", "In game, later", "brb")
        assertEquals(replies, QuickReplies.parse(QuickReplies.clean(replies).joinToString("\n")))
    }

    @Test
    fun `all quick replies deleted stays empty`() {
        assertEquals(emptyList<String>(), QuickReplies.parse(""))
        assertEquals(emptyList<String>(), QuickReplies.parse(null))
    }

    // ---- shortcut

    @Test
    fun `default shortcut is SELECT + R3`() {
        assertEquals(listOf(109, 107), ReplyShortcut.DEFAULT)
    }

    @Test
    fun `shortcut survives saving and loading`() {
        val keys = listOf(109, 107)
        assertEquals(keys, ReplyShortcut.parse(ReplyShortcut.format(keys)))
    }

    @Test
    fun `cleared shortcut is empty, not the default`() {
        assertEquals(emptyList<Int>(), ReplyShortcut.parse(ReplyShortcut.format(emptyList())))
    }

    @Test
    fun `shortcut keeps at most three different buttons in order`() {
        assertEquals(listOf(5, 3, 9), ReplyShortcut.clean(listOf(5, 3, 5, 9, 7)))
    }

    @Test
    fun `damaged shortcut setting is read as far as possible`() {
        assertEquals(listOf(109, 107), ReplyShortcut.parse("109, x,107,"))
        assertEquals(emptyList<Int>(), ReplyShortcut.parse("garbage"))
        assertEquals(emptyList<Int>(), ReplyShortcut.parse(null))
    }

    // ---- how long a toast stays

    @Test
    fun `a short toast stays the normal four seconds`() {
        assertEquals(4000L, ToastTiming.holdMs(chars = 10, othersWaiting = false))
    }

    @Test
    fun `a short toast makes way sooner when others wait`() {
        assertEquals(2500L, ToastTiming.holdMs(chars = 10, othersWaiting = true))
    }

    @Test
    fun `a longer message stays longer`() {
        assertEquals(1500L + 60L * 80, ToastTiming.holdMs(chars = 80, othersWaiting = false))
        assertEquals(1500L + 60L * 80, ToastTiming.holdMs(chars = 80, othersWaiting = true))
    }

    @Test
    fun `no toast stays longer than ten seconds`() {
        assertEquals(10000L, ToastTiming.holdMs(chars = 5000, othersWaiting = false))
    }
}
