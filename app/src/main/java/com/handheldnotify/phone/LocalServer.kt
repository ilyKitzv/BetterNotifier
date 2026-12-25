package com.handheldnotify.phone

import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** One small page for the phone's browser. [body] is HTML. */
internal class LocalPage(val status: String, val title: String, val body: String)

/** Addresses a phone in the same home can have. */
internal fun isHomeAddress(address: InetAddress): Boolean =
    address.isLoopbackAddress || (address.address.size == 4 && address.isSiteLocalAddress)

internal fun escapeHtml(text: String): String =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

/**
 * The least of a web server: answers `GET <path>` with one page, one visitor at a time, only
 * inside the local network. It reads nothing but the first line of a request.
 *
 * [port] 0 takes any free one.
 */
internal class LocalServer(
    address: InetAddress?,
    port: Int,
    name: String,
    private val answer: (path: String) -> LocalPage?,
) {
    private val socket = ServerSocket().apply {
        try {
            // The battery page follows the pairing page on the same port, within the same second.
            reuseAddress = true
            bind(InetSocketAddress(address, port), 4)
        } catch (e: Exception) {
            close()
            throw e
        }
    }
    val port: Int get() = socket.localPort

    init {
        thread(name = name, isDaemon = true) {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: Exception) {
                    break
                }
                try {
                    client.use(::serve)
                } catch (e: Exception) {
                    // A broken or slow request; the phone can try again.
                }
            }
        }
    }

    fun close() {
        try {
            socket.close()
        } catch (e: Exception) {
            // Already closed.
        }
    }

    private fun serve(client: Socket) {
        if (!isHomeAddress(client.inetAddress)) return
        client.soTimeout = 3000
        val deadline = System.nanoTime() + 5_000_000_000
        val parts = requestLine(client.getInputStream(), deadline).split(' ')
        val page = (if (parts[0] == "GET") answer(parts.getOrNull(1).orEmpty()) else null)
            ?: LocalPage("404 Not Found", "Nothing here", "")
        val html = """<!DOCTYPE html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>${page.title}</title>
<style>body{margin:0;min-height:100vh;display:grid;place-content:center;text-align:center;
padding:24px;box-sizing:border-box;background:#fbf3dc;color:#1f2a52;font:18px/1.5 system-ui}
.level{font-size:88px;line-height:1.1;margin:0;font-weight:700;font-variant-numeric:tabular-nums}
a{color:#1f2a52;display:inline-block;padding:12px}</style>
<h1>${page.title}</h1>${page.body}</html>""".toByteArray()
        client.getOutputStream().run {
            write(
                ("HTTP/1.1 ${page.status}\r\nContent-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${html.size}\r\nCache-Control: no-store\r\n" +
                    "Referrer-Policy: no-referrer\r\nConnection: close\r\n\r\n").toByteArray()
            )
            write(html)
            flush()
        }
        // Take in the rest of the request, so closing does not cut the answer off.
        client.shutdownOutput()
        val rest = ByteArray(1024)
        var left = 64
        while (left-- > 0 && System.nanoTime() < deadline && client.getInputStream().read(rest) >= 0) Unit
    }

    private fun requestLine(input: InputStream, deadline: Long): String {
        val line = StringBuilder()
        while (line.length < MAX_LINE && System.nanoTime() < deadline) {
            val next = input.read()
            if (next < 0 || next == '\n'.code) return line.toString().trim()
            line.append(next.toChar())
        }
        return ""
    }

    private companion object {
        const val MAX_LINE = 6000
    }
}
