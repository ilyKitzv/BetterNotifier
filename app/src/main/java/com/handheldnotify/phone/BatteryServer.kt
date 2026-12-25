package com.handheldnotify.phone

import java.security.MessageDigest

/**
 * The page behind "Check battery" on the phone: `GET /battery?k=<token>`. Shows the level and
 * whether the console charges, only to somebody who has the [token] made during pairing.
 */
internal class BatteryServer(
    port: Int,
    private val device: String,
    private val token: String,
    private val read: () -> BatteryReading?,
) {
    // Not bound to one address: the console's own can change while this is running.
    private val server = LocalServer(null, port, "battery", ::answer)
    val port: Int get() = server.port

    fun close() = server.close()

    private fun answer(path: String): LocalPage? {
        if (!path.startsWith(PATH)) return null
        val given = path.removePrefix(PATH)
        if (!MessageDigest.isEqual(given.toByteArray(), token.toByteArray())) {
            return LocalPage(
                "403 Forbidden", "Pair again", "<p>This phone is no longer paired with the console.</p>"
            )
        }
        val now = read() ?: return LocalPage("503 Service Unavailable", "Try again", "<p>The level is not known yet.</p>")
        val state = if (now.full) "Fully charged" else if (now.plugged) "Charging" else "On battery"
        return LocalPage(
            "200 OK", escapeHtml(device),
            "<p class=\"level\">${now.percent}%</p><p>$state</p><p><a href=\"$PATH$token\">Check again</a></p>"
        )
    }

    private companion object {
        const val PATH = "/battery?k="
    }
}
