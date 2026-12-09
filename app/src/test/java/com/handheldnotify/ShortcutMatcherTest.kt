package com.handheldnotify

import com.handheldnotify.ShortcutMatcher.Verdict.FIRE
import com.handheldnotify.ShortcutMatcher.Verdict.PASS
import com.handheldnotify.ShortcutMatcher.Verdict.SWALLOW
import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutMatcherTest {
    private val select = 109
    private val r3 = 107
    private val a = 96
    private val combo = listOf(select, r3)
    private val matcher = ShortcutMatcher(staleMs = 30_000)

    private fun down(code: Int, now: Long = 0, shortcut: List<Int> = combo, repeat: Boolean = false) =
        matcher.onKey(code, down = true, repeat = repeat, now = now, shortcut = shortcut)

    private fun up(code: Int, now: Long = 0, shortcut: List<Int> = combo) =
        matcher.onKey(code, down = false, repeat = false, now = now, shortcut = shortcut)

    @Test
    fun `fires on the press that completes the combo`() {
        assertEquals(PASS, down(select))
        assertEquals(FIRE, down(r3))
    }

    @Test
    fun `order of the buttons does not matter`() {
        assertEquals(PASS, down(r3))
        assertEquals(FIRE, down(select))
    }

    @Test
    fun `the completing button is hidden until it is released, the first one is not`() {
        down(select)
        down(r3)
        assertEquals(SWALLOW, down(r3, repeat = true))
        assertEquals(SWALLOW, up(r3))
        assertEquals(PASS, up(select))
    }

    @Test
    fun `one button of the combo alone does nothing`() {
        assertEquals(PASS, down(r3))
        assertEquals(PASS, up(r3))
        assertEquals(PASS, down(select))
        assertEquals(PASS, up(select))
    }

    @Test
    fun `buttons pressed one after the other, not together, do nothing`() {
        down(select)
        up(select)
        assertEquals(PASS, down(r3))
    }

    @Test
    fun `other buttons always pass`() {
        assertEquals(PASS, down(a))
        assertEquals(PASS, up(a))
        down(select)
        assertEquals(PASS, down(a))
    }

    @Test
    fun `extra held buttons do not block the combo`() {
        down(a)
        down(select)
        assertEquals(FIRE, down(r3))
    }

    @Test
    fun `auto-repeat of a held button does not fire`() {
        down(r3)
        down(select)                       // fires here
        up(select)
        assertEquals(PASS, down(r3, repeat = true))
    }

    @Test
    fun `fires again on the next full press`() {
        down(select); down(r3); up(r3); up(select)
        assertEquals(PASS, down(select))
        assertEquals(FIRE, down(r3))
    }

    @Test
    fun `holding one and tapping the other fires each time`() {
        down(select)
        assertEquals(FIRE, down(r3))
        assertEquals(SWALLOW, up(r3))
        assertEquals(FIRE, down(r3))
    }

    @Test
    fun `single-button shortcut fires and is fully hidden`() {
        val one = listOf(r3)
        assertEquals(FIRE, down(r3, shortcut = one))
        assertEquals(SWALLOW, up(r3, shortcut = one))
    }

    @Test
    fun `three-button shortcut needs all three`() {
        val three = listOf(select, r3, a)
        assertEquals(PASS, down(select, shortcut = three))
        assertEquals(PASS, down(r3, shortcut = three))
        assertEquals(FIRE, down(a, shortcut = three))
    }

    @Test
    fun `no shortcut set means nothing is ever taken`() {
        assertEquals(PASS, down(select, shortcut = emptyList()))
        assertEquals(PASS, down(r3, shortcut = emptyList()))
        assertEquals(PASS, up(r3, shortcut = emptyList()))
    }

    @Test
    fun `a press whose release was lost stops counting after the stale time`() {
        down(select, now = 0)              // release never arrives
        assertEquals(PASS, down(r3, now = 31_000))
    }

    @Test
    fun `a button really held long keeps counting while it repeats`() {
        down(select, now = 0)
        down(select, now = 20_000, repeat = true)
        assertEquals(FIRE, down(r3, now = 40_000))
    }

    @Test
    fun `reset forgets held buttons`() {
        down(select)
        matcher.reset()
        assertEquals(PASS, down(r3))
    }
}
