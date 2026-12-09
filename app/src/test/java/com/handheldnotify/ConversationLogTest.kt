package com.handheldnotify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationLogTest {
    // ConversationLog is one shared object; every test uses its own key.
    private fun key(name: String) = "test-$name-${System.nanoTime()}"

    private fun got(text: String, sender: String? = "Friend") = ChatLine(sender, text, false)

    private fun texts(lines: List<ChatLine>) = lines.map { it.text }

    @Test
    fun `collects the main text of successive notifications`() {
        val k = key("collect")
        ConversationLog.record(k, emptyList(), got("one"))
        val log = ConversationLog.record(k, emptyList(), got("two"))
        assertEquals(listOf("one", "two"), texts(log))
    }

    @Test
    fun `an unchanged repeat is not added twice`() {
        val k = key("repeat")
        ConversationLog.record(k, emptyList(), got("one"))
        val log = ConversationLog.record(k, emptyList(), got("one"))
        assertEquals(listOf("one"), texts(log))
    }

    @Test
    fun `the same text from another sender is a new line`() {
        val k = key("sender")
        ConversationLog.record(k, emptyList(), got("ok", "Ann"))
        val log = ConversationLog.record(k, emptyList(), got("ok", "Bob"))
        assertEquals(2, log.size)
    }

    @Test
    fun `the app's own list replaces ours when it is not shorter`() {
        val k = key("applist")
        ConversationLog.record(k, emptyList(), got("b"))
        val log = ConversationLog.record(k, listOf(got("a"), got("b"), got("c")), got("c"))
        assertEquals(listOf("a", "b", "c"), texts(log))
    }

    @Test
    fun `a shorter app list only contributes its newest message`() {
        val k = key("shorter")
        ConversationLog.record(k, listOf(got("a"), got("b"), got("c")), got("c"))
        val log = ConversationLog.record(k, listOf(got("d")), got("d"))
        assertEquals(listOf("a", "b", "c", "d"), texts(log))
    }

    @Test
    fun `a reply sent from the toast is added as mine`() {
        val k = key("mine")
        ConversationLog.record(k, emptyList(), got("hi"))
        ConversationLog.addMine(k, "hello")
        val log = ConversationLog.get(k)!!
        assertEquals(listOf("hi", "hello"), texts(log))
        assertTrue(log.last().mine)
        assertFalse(log.first().mine)
    }

    @Test
    fun `my reply stays mine when the app lists it back without a sender mark`() {
        val k = key("keepmine")
        ConversationLog.record(k, listOf(got("hi", null)), got("hi"))
        ConversationLog.addMine(k, "hello")
        // The app re-posts the conversation; it does not say which message is the user's.
        val log = ConversationLog.record(
            k, listOf(got("hi", null), got("hello", null), got("ok", null)), got("ok")
        )
        assertEquals(listOf(false, true, false), log.map { it.mine })
    }

    @Test
    fun `a received message with the same text as my earlier reply is marked once only`() {
        val k = key("once")
        ConversationLog.record(k, listOf(got("hi", null)), got("hi"))
        ConversationLog.addMine(k, "ok")
        val log = ConversationLog.record(
            k, listOf(got("hi", null), got("ok", null), got("ok", null)), got("ok")
        )
        assertEquals(1, log.count { it.mine })
    }

    @Test
    fun `my reply is not shown twice when the app posts it back in a shorter list`() {
        val k = key("echo")
        ConversationLog.record(k, emptyList(), got("one"))
        ConversationLog.record(k, emptyList(), got("two"))
        ConversationLog.addMine(k, "hello")
        // The app's list is shorter than what was collected and ends with the user's reply,
        // named like any other message.
        val log = ConversationLog.record(k, listOf(got("hello", null)), got("hello"))
        assertEquals(listOf("one", "two", "hello"), texts(log))
        assertTrue(log.last().mine)
    }

    @Test
    fun `my reply is not shown twice when the app names me as its sender`() {
        val k = key("echo-named")
        ConversationLog.record(k, emptyList(), got("one"))
        ConversationLog.record(k, emptyList(), got("two"))
        ConversationLog.addMine(k, "hello")
        val log = ConversationLog.record(k, listOf(got("hello", "Me")), got("hello", "Me"))
        assertEquals(listOf("one", "two", "hello"), texts(log))
    }

    @Test
    fun `the echo of my reply can be posted several times`() {
        val k = key("echo-twice")
        ConversationLog.record(k, emptyList(), got("one"))
        ConversationLog.record(k, emptyList(), got("two"))
        ConversationLog.addMine(k, "hello")
        ConversationLog.record(k, listOf(got("hello", null)), got("hello"))
        val log = ConversationLog.record(k, listOf(got("hello", null)), got("hello"))
        assertEquals(3, log.size)
    }

    @Test
    fun `a friend answering with the same words as my reply is still shown`() {
        val k = key("same-words")
        ConversationLog.record(k, emptyList(), got("one"))
        ConversationLog.record(k, emptyList(), got("two"))
        ConversationLog.addMine(k, "ok")
        ConversationLog.record(k, listOf(got("ok", null)), got("ok"))          // the echo
        ConversationLog.record(k, listOf(got("nice", null)), got("nice"))
        val log = ConversationLog.record(k, listOf(got("ok", null)), got("ok"))
        assertEquals(listOf("one", "two", "ok", "nice", "ok"), texts(log))
    }

    @Test
    fun `a fresh list after the notification was cleared continues the history`() {
        val k = key("fresh")
        ConversationLog.record(k, listOf(got("one", null)), got("one"))
        // The notification was cleared; the app starts a new one with only the new message.
        val log = ConversationLog.record(k, listOf(got("two", null)), got("two"))
        assertEquals(listOf("one", "two"), texts(log))
    }

    @Test
    fun `a fresh list with several messages is added whole`() {
        val k = key("fresh-many")
        ConversationLog.record(k, listOf(got("one", null), got("two", null)), got("two"))
        ConversationLog.addMine(k, "reply")
        val log = ConversationLog.record(k, listOf(got("three", null), got("four", null)), got("four"))
        assertEquals(listOf("one", "two", "reply", "three", "four"), texts(log))
    }

    @Test
    fun `the growing list of one notification adds each message once`() {
        val k = key("growing")
        ConversationLog.record(k, listOf(got("a", null)), got("a"))
        ConversationLog.record(k, listOf(got("a", null), got("b", null)), got("b"))
        val log = ConversationLog.record(k, listOf(got("a", null), got("b", null), got("c", null)), got("c"))
        assertEquals(listOf("a", "b", "c"), texts(log))
    }

    @Test
    fun `an unchanged list posted again adds nothing`() {
        val k = key("unchanged")
        val list = listOf(got("a", null), got("b", null))
        ConversationLog.record(k, list, got("b"))
        assertEquals(listOf("a", "b"), texts(ConversationLog.record(k, list, got("b"))))
    }

    @Test
    fun `an app list that skips some of our lines but ends with my reply adds nothing`() {
        val k = key("skips")
        ConversationLog.record(k, emptyList(), got("one"))
        ConversationLog.record(k, emptyList(), got("two"))
        ConversationLog.addMine(k, "reply")
        val log = ConversationLog.record(k, listOf(got("one", null), got("reply", null)), got("reply"))
        assertEquals(listOf("one", "two", "reply"), texts(log))
    }

    @Test
    fun `an app list that skips some of our lines still adds its new ones`() {
        val k = key("skips-new")
        ConversationLog.record(k, emptyList(), got("one"))
        ConversationLog.record(k, emptyList(), got("two"))
        ConversationLog.addMine(k, "reply")
        val log = ConversationLog.record(
            k, listOf(got("one", null), got("reply", null), got("three", null)), got("three")
        )
        assertEquals(listOf("one", "two", "reply", "three"), texts(log))
    }

    @Test
    fun `keeps only the newest 40 lines`() {
        val k = key("cap")
        repeat(55) { ConversationLog.record(k, emptyList(), got("m$it")) }
        val log = ConversationLog.get(k)!!
        assertEquals(40, log.size)
        assertEquals("m15", log.first().text)
        assertEquals("m54", log.last().text)
    }

    @Test
    fun `keeps only the 20 most recently used conversations`() {
        val first = key("old")
        ConversationLog.record(first, emptyList(), got("x"))
        repeat(20) { ConversationLog.record(key("filler$it"), emptyList(), got("x")) }
        assertNull(ConversationLog.get(first))
    }

    @Test
    fun `a conversation that keeps getting messages is not pushed out`() {
        val active = key("active")
        ConversationLog.record(active, emptyList(), got("first"))
        repeat(25) {
            ConversationLog.record(key("other$it"), emptyList(), got("x"))
            ConversationLog.record(active, emptyList(), got("again$it"))
        }
        assertEquals("first", ConversationLog.get(active)!!.first().text)
    }

    @Test
    fun `unknown conversation`() {
        assertNull(ConversationLog.get(key("unknown")))
        ConversationLog.addMine(key("unknown2"), "nothing happens")
    }
}
