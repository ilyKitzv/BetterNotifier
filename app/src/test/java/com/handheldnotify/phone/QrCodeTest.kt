package com.handheldnotify.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class QrCodeTest {

    private fun rows(code: QrCode) = code.dark.map { row -> row.joinToString("") { if (it) "#" else "." } }

    @Test
    fun `grows with the text`() {
        assertEquals(21, QrCode.encode("a".repeat(14)).size)
        assertEquals(25, QrCode.encode("a".repeat(15)).size)
        assertEquals(97, QrCode.encode("a".repeat(666)).size)
        assertThrows(IllegalArgumentException::class.java) { QrCode.encode("a".repeat(667)) }
    }

    @Test
    fun `has its three finder patterns`() {
        val rows = rows(QrCode.encode("https://example.com"))
        val size = rows.size
        listOf("#######", "#.....#", "#.###.#", "#.###.#", "#.###.#", "#.....#", "#######").forEachIndexed { i, line ->
            assertEquals(line, rows[i].take(7))
            assertEquals(line, rows[i].takeLast(7))
            assertEquals(line, rows[size - 7 + i].take(7))
        }
    }
}
