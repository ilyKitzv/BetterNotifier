package com.handheldnotify.phone

import java.net.InetAddress
import java.net.Socket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryPageTest {

    private val token = PairingCode.batteryToken(PairingCode.newSecret())
    private var reading: BatteryReading? = BatteryReading(73, plugged = true, full = false)
    private val server = BatteryServer(0, "AYN <Thor>", token) { reading }

    @After
    fun close() = server.close()

    private fun ask(line: String, port: Int = server.port) =
        Socket(InetAddress.getLoopbackAddress(), port).use {
            it.getOutputStream().write("$line\r\nHost: x\r\n\r\n".toByteArray())
            it.shutdownOutput()
            it.getInputStream().bufferedReader().readText()
        }

    @Test
    fun `the key is the one docs app js makes from the same secret`() {
        assertEquals("C0GsoSs0so4-bsk2A-3y_A", PairingCode.batteryToken(ByteArray(16) { it.toByte() }))
    }

    @Test
    fun `the paired phone sees the level and whether it charges`() {
        val page = ask("GET /battery?k=$token HTTP/1.1")
        assertTrue(page.startsWith("HTTP/1.1 200"))
        assertTrue(page.contains("73%") && page.contains("Charging"))
        assertTrue(page.contains("AYN &lt;Thor&gt;"))
    }

    @Test
    fun `the level is read again for every request`() {
        ask("GET /battery?k=$token HTTP/1.1")
        reading = BatteryReading(74, plugged = false, full = false)
        val page = ask("GET /battery?k=$token HTTP/1.1")
        assertTrue(page.contains("74%") && page.contains("On battery"))
    }

    @Test
    fun `without the key nothing is revealed`() {
        for (path in listOf("/battery?k=", "/battery?k=" + token.dropLast(1), "/battery", "/", "/pair?d=$token")) {
            val page = ask("GET $path HTTP/1.1")
            assertFalse(path, page.startsWith("HTTP/1.1 200"))
            assertFalse(path, page.contains("73%") || page.contains("Thor"))
        }
    }

    @Test
    fun `only addresses of a home network are answered`() {
        fun local(address: String) = isHomeAddress(InetAddress.getByName(address))
        assertTrue(local("192.168.18.64") && local("10.1.2.3") && local("172.16.0.9") && local("127.0.0.1"))
        assertFalse(local("8.8.8.8") || local("100.64.1.1") || local("2001:db8::1"))
    }

    @Test
    fun `the battery page takes over the port that was in the pairing code`() {
        val pairing = PairingServer(InetAddress.getLoopbackAddress()) { true }
        val port = pairing.port
        assertTrue(ask("GET /pair?d=x HTTP/1.1", port).startsWith("HTTP/1.1 200"))
        pairing.close()
        val next = BatteryServer(port, "Thor", token) { reading }
        assertTrue(ask("GET /battery?k=$token HTTP/1.1", port).contains("73%"))
        next.close()
    }
}
