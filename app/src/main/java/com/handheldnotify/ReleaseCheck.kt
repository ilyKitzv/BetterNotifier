package com.handheldnotify

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

internal fun latestRelease(): String {
    val endpoint = "https://api.github.com/repos/ilyKitzv/BetterNotifier/releases/latest"
    val connection = URL(endpoint).openConnection() as HttpURLConnection
    return try {
        connection.connectTimeout = 5000
        connection.readTimeout = 5000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("User-Agent", "BetterNotifier-Android")
        check(connection.responseCode == 200)
        connection.inputStream.bufferedReader().use { JSONObject(it.readText()).getString("tag_name") }
    } finally {
        connection.disconnect()
    }
}

internal fun releaseStatus(current: String, tag: String): String {
    fun parts(value: String) = value.trim().removePrefix("v").removePrefix("V")
        .split('.').map { it.toUInt() }
    val local = parts(current)
    val remote = parts(tag)
    for (i in 0 until maxOf(local.size, remote.size)) {
        val a = local.getOrElse(i) { 0u }
        val b = remote.getOrElse(i) { 0u }
        if (a < b) return "UPDATE AVAILABLE: $tag"
        if (a > b) break
    }
    return "VERSION $current IS UP TO DATE"
}
