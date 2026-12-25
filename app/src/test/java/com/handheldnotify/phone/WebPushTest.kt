package com.handheldnotify.phone

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPushTest {

    /** The worked example in RFC 8291, section 5. */
    @Test
    fun `encrypts exactly like the example in the standard`() {
        val spec = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
        val private = KeyFactory.getInstance("EC").generatePrivate(
            ECPrivateKeySpec(BigInteger(1, "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw".fromBase64Url()), spec)
        )
        val public = WebPush.decodePoint(
            ("BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIg" +
                "Dll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8").fromBase64Url()
        )
        val phone = PushSubscription(
            "https://push.example.net/",
            ("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcx" +
                "aOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4").fromBase64Url(),
            "BTBZMqHH6r4Tts7J_aSIgg".fromBase64Url(),
        )
        val body = WebPush.encrypt(
            "When I grow up, I want to be a watermelon".toByteArray(), phone,
            KeyPair(public, private), "DGv6ra1nlYgDCS1FRnbzlw".fromBase64Url()
        )
        assertEquals(
            "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml" +
                "mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPT" +
                "pK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN",
            body.toBase64Url()
        )
    }

    @Test
    fun `signature can be checked with the public key and names the push service`() {
        repeat(40) { // DER lengths vary from one signature to the next
            val keys = WebPush.newKeyPair()
            val header = WebPush.authorization(
                "https://web.push.apple.com/abc", keys.private,
                WebPush.encodePoint(keys.public), "https://example.com", 1000
            )
            val (head, claims, signature) = header.removePrefix("vapid t=").substringBefore(',').split('.')
            assertEquals(
                """{"aud":"https://web.push.apple.com","exp":44200,"sub":"https://example.com"}""",
                String(claims.fromBase64Url())
            )
            val valid = Signature.getInstance("SHA256withECDSAinP1363Format").run {
                initVerify(keys.public)
                update("$head.$claims".toByteArray())
                verify(signature.fromBase64Url())
            }
            assertTrue(valid)
        }
    }

    @Test
    fun `only real push services are accepted`() {
        listOf(
            "https://web.push.apple.com/QGx", "https://fcm.googleapis.com/fcm/send/abc:1",
            "https://updates.push.services.mozilla.com/wpush/v2/x", "https://wns2.notify.windows.com/w/?token=1",
        ).forEach { assertTrue(it, WebPush.isPushService(it)) }
        listOf(
            "http://web.push.apple.com/x", "https://push.apple.com.evil.example/x", "https://evilpush.apple.com/x",
            "https://web.push.apple.com@evil.example/x", "https://web.push.apple.com:8443/x",
            "https://192.168.1.1/x", "https://example.com/#.push.apple.com", "nonsense", "",
        ).forEach { assertFalse(it, WebPush.isPushService(it)) }
    }

    @Test
    fun `points off the curve are refused`() {
        val point = WebPush.encodePoint(WebPush.newKeyPair().public)
        point[64] = (point[64].toInt() xor 1).toByte()
        assertThrows(IllegalArgumentException::class.java) { WebPush.decodePoint(point) }
    }

    @Test
    fun `quotes in a device name cannot break the message`() {
        assertEquals(
            """{"web_push":8030,"notification":{"title":"a\"b\\c d","body":"x","navigate":"https://p/"}}""",
            WebPush.notificationJson("a\"b\\c\nd", "x", "https://p/")
        )
    }
}
