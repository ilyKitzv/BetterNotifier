package com.handheldnotify.phone

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec

/**
 * What Better Notifier remembers about the paired phone. Everything stays on the console, in
 * the app's private storage; the signing key sits in the Android keystore and cannot be read
 * out, not even by this app.
 */
internal class PhoneStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("phone", Context.MODE_PRIVATE)

    val subscription: PushSubscription?
        get() {
            val endpoint = prefs.getString("endpoint", null) ?: return null
            val key = prefs.getString("key", null) ?: return null
            val auth = prefs.getString("auth", null) ?: return null
            return PushSubscription(endpoint, key.fromBase64Url(), auth.fromBase64Url())
        }

    val isPaired get() = prefs.contains("endpoint")

    /** The phone removed the page or withdrew its permission; only pairing again helps. */
    var isGone: Boolean
        get() = prefs.getBoolean("gone", false)
        set(value) = prefs.edit().putBoolean("gone", value).apply()

    var isEnabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = prefs.edit().putBoolean("enabled", value).apply()

    var threshold: Int
        get() = prefs.getInt("threshold", 100)
        set(value) = prefs.edit().putInt("threshold", value).apply()

    var phase: ChargePhase
        get() = ChargePhase.entries.firstOrNull { it.name == prefs.getString("phase", null) } ?: ChargePhase.IDLE
        set(value) = prefs.edit().putString("phase", value.name).apply()

    /** Whether the paired phone may open the battery page. */
    var isCheckEnabled: Boolean
        get() = prefs.getBoolean("check", true)
        set(value) = prefs.edit().putBoolean("check", value).apply()

    /** 0 when the phone was paired without a shared network and does not know the address. */
    val batteryPort: Int get() = prefs.getInt("batteryPort", 0)

    val batteryToken: String? get() = prefs.getString("batteryToken", null)

    val signingKey: PrivateKey?
        get() = prefs.getString("alias", null)?.let { keystore().getKey(it, null) as? PrivateKey }

    val signingPublicKey: ByteArray?
        get() = prefs.getString("alias", null)?.let { publicKey(it) }

    fun savePairing(phone: PushSubscription, alias: String, batteryPort: Int, batteryToken: String) {
        prefs.edit()
            .putString("endpoint", phone.endpoint)
            .putString("key", phone.publicKey.toBase64Url())
            .putString("auth", phone.auth.toBase64Url())
            .putString("alias", alias)
            .putInt("batteryPort", batteryPort)
            .putString("batteryToken", batteryToken)
            .putBoolean("gone", false)
            .putBoolean("enabled", true)
            .putBoolean("check", true)
            .putString("phase", ChargePhase.IDLE.name)
            .apply()
        deleteKeysExcept(alias)
    }

    fun forget() {
        val keep = threshold
        prefs.edit().clear().putInt("threshold", keep).apply()
        deleteKeysExcept(null)
    }

    /** A fresh signing key for one pairing. Returns its name and public half. */
    fun newSigningKey(): Pair<String, ByteArray> {
        val alias = PREFIX + System.currentTimeMillis()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE).run {
            initialize(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build()
            )
            generateKeyPair()
        }
        return alias to publicKey(alias)!!
    }

    fun deleteUnusedKeys() = deleteKeysExcept(prefs.getString("alias", null))

    private fun publicKey(alias: String): ByteArray? =
        keystore().getCertificate(alias)?.publicKey?.let(WebPush::encodePoint)

    private fun deleteKeysExcept(alias: String?) {
        val store = keystore()
        store.aliases().toList().filter { it.startsWith(PREFIX) && it != alias }.forEach(store::deleteEntry)
    }

    private fun keystore() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    /** Tells two pairings apart without revealing the address. */
    fun fingerprint(): String? = prefs.getString("endpoint", null)?.let {
        MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).copyOf(3)
            .joinToString("") { byte -> "%02X".format(byte) }
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val PREFIX = "phone_"
    }
}
