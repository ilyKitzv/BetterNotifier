package com.handheldnotify.phone

import java.net.InetAddress
import java.net.Socket
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingTest {

    private val secret = PairingCode.newSecret()
    private val key = WebPush.encodePoint(WebPush.newKeyPair().public)
    private val auth = ByteArray(16) { it.toByte() }

    /** What docs/app.js does. */
    private fun answer(endpoint: String, with: ByteArray = secret, purpose: String = "better-notifier pairing v1"): String {
        val iv = ByteArray(12) { 7 }
        val sealed = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(with, "AES"), GCMParameterSpec(128, iv))
            updateAAD(purpose.toByteArray())
            doFinal(auth + key + endpoint.toByteArray())
        }
        return (byteArrayOf(1) + iv + sealed).toBase64Url()
    }

    @Test
    fun `the phone's answer is understood, also with line breaks from pasting`() {
        val text = answer("https://web.push.apple.com/abc")
        val phone = PairingCode.open(" " + text.chunked(40).joinToString("\n") + "\n", secret)!!
        assertEquals("https://web.push.apple.com/abc", phone.endpoint)
        assertArrayEquals(key, phone.publicKey)
        assertArrayEquals(auth, phone.auth)
    }

    @Test
    fun `an answer to another code, a changed one or a foreign address is refused`() {
        val good = answer("https://web.push.apple.com/abc")
        assertNull(PairingCode.open(answer("https://web.push.apple.com/abc", PairingCode.newSecret()), secret))
        assertNull(PairingCode.open(answer("https://web.push.apple.com/abc", purpose = "other"), secret))
        assertNull(PairingCode.open(answer("https://evil.example/abc"), secret))
        assertNull(PairingCode.open(good.dropLast(4) + "AAAA", secret))
        assertNull(PairingCode.open("", secret))
        assertNull(PairingCode.open("%%%", secret))
    }

    @Test
    fun `the server hands over the answer and nothing else`() {
        val received = ArrayList<String>()
        val server = PairingServer(InetAddress.getLoopbackAddress()) { received += it; it == "good" }
        fun ask(line: String) = Socket(InetAddress.getLoopbackAddress(), server.port).use {
            it.getOutputStream().write("$line\r\nHost: x\r\n\r\n".toByteArray())
            it.shutdownOutput()
            it.getInputStream().bufferedReader().readLine().orEmpty()
        }
        assertTrue(ask("GET /favicon.ico HTTP/1.1").contains("404"))
        assertTrue(ask("POST /pair?d=good HTTP/1.1").contains("404"))
        assertTrue(ask("GET /pair?d=bad HTTP/1.1").contains("403"))
        assertTrue(ask("GET /pair?d=" + "x".repeat(9000) + " HTTP/1.1").contains("404"))
        assertTrue(ask("GET /pair?d=good HTTP/1.1").contains("200"))
        assertEquals(listOf("bad", "good"), received)
        server.close()
    }

    @Test
    fun `a pairing link fits in a QR code`() {
        val link = PhoneSenderPage + "#p=" + PairingCode.offer(secret, byteArrayOf(10, 0, 0, 1), 65535, key)
        assertNotNull(QrCode.encode(link))
    }

    private companion object {
        const val PhoneSenderPage = "https://ilykitzv.github.io/BetterNotifier/"
    }
}
