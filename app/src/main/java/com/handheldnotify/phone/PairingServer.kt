package com.handheldnotify.phone

import java.net.InetAddress

/**
 * Waits on the local network for the phone's answer: `GET /pair?d=<answer>`. Exists only
 * while a pairing code is on screen and does nothing except hand that text to [accept],
 * which says whether it was a valid answer.
 */
internal class PairingServer(address: InetAddress, private val accept: (String) -> Boolean) {

    private val server = open(address)
    val port: Int get() = server.port

    fun close() = server.close()

    /** The battery page keeps this port later, so it is one the system does not hand out itself. */
    private fun open(address: InetAddress): LocalServer {
        repeat(8) {
            try {
                return LocalServer(address, PORTS.random(), "pairing", ::answer)
            } catch (e: java.io.IOException) {
                // Taken; try another.
            }
        }
        return LocalServer(address, 0, "pairing", ::answer)
    }

    private fun answer(path: String): LocalPage? = when {
        !path.startsWith(PATH) -> null
        accept(path.removePrefix(PATH)) -> LocalPage(
            "200 OK", "Paired", "<p>A test notification is on its way. You can close this page.</p>"
        )
        else -> LocalPage(
            "403 Forbidden", "That did not work",
            "<p>The code has expired or belongs to another pairing. Show a new code on the console and scan it.</p>"
        )
    }

    private companion object {
        const val PATH = "/pair?d="
        val PORTS = 20000..32000
    }
}
