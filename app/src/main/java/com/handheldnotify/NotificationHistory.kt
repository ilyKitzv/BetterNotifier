package com.handheldnotify

internal fun expired(timestamp: Long, now: Long) =
    timestamp > 0 && timestamp < now - 120_000L

/** Compare actual content per Android notification key, even across interleaved updates. */
internal class NotificationHistory {
    private val latest = LinkedHashMap<String, Pair<String, String>>()

    fun accept(key: String, title: String, text: String): Boolean {
        val value = title to text
        val previous = latest.remove(key)
        latest[key] = value
        if (latest.size > 256) latest.remove(latest.keys.first())
        return value != previous
    }

    fun remove(key: String) {
        latest.remove(key)
    }
}
