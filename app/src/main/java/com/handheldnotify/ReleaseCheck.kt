package com.handheldnotify

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

internal data class Release(val tag: String, val apkUrl: String?)

internal fun selectApk(tag: String, urls: List<String>): String? {
    val prefix = "https://github.com/ilyKitzv/BetterNotifier/releases/download/$tag/"
    val candidates = urls.filter {
        it.startsWith(prefix) && it.removePrefix(prefix).matches(Regex("[A-Za-z0-9._+-]+[.]apk", RegexOption.IGNORE_CASE))
    }
    val expected = prefix + "BetterNotifier-" + tag.removePrefix("v").removePrefix("V") + ".apk"
    return candidates.firstOrNull { it == expected } ?: candidates.singleOrNull()
}

internal fun latestRelease(): Release {
    val endpoint = "https://api.github.com/repos/ilyKitzv/BetterNotifier/releases/latest"
    val connection = URL(endpoint).openConnection() as HttpURLConnection
    return try {
        connection.connectTimeout = 5000
        connection.readTimeout = 5000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("User-Agent", "BetterNotifier-Android")
        check(connection.responseCode == 200)
        val json = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        val tag = json.getString("tag_name")
        val assets = json.getJSONArray("assets")
        val urls = List(assets.length()) { assets.getJSONObject(it).getString("browser_download_url") }
        Release(tag, selectApk(tag, urls))
    } finally {
        connection.disconnect()
    }
}

internal fun isNewerRelease(current: String, tag: String): Boolean {
    fun parts(value: String) = value.trim().removePrefix("v").removePrefix("V")
        .split('.').map { it.toUInt() }
    val local = parts(current)
    val remote = parts(tag)
    for (i in 0 until maxOf(local.size, remote.size)) {
        val a = local.getOrElse(i) { 0u }
        val b = remote.getOrElse(i) { 0u }
        if (a != b) return a < b
    }
    return false
}
