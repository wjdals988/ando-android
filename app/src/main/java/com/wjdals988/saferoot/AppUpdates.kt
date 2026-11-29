package com.wjdals988.saferoot

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val RELEASE_REPOSITORY = "wjdals988/ando-android"
private val releaseTagPattern = Regex("""v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)""")

internal data class AppUpdate(val version: String, val apkUrl: String)

internal fun availableAppUpdate(installed: String, tag: String, assetNames: Set<String>): AppUpdate? {
    val current = versionParts("v$installed") ?: return null
    val candidate = versionParts(tag) ?: return null
    val (next, existing) = candidate.zip(current).firstOrNull { (next, existing) -> next != existing }
        ?: return null
    if (next < existing) return null

    val version = tag.removePrefix("v")
    val apk = "ando-$version.apk"
    if (apk !in assetNames) return null
    return AppUpdate(version, "https://github.com/$RELEASE_REPOSITORY/releases/download/$tag/$apk")
}

private fun versionParts(tag: String): List<Int>? {
    val match = releaseTagPattern.matchEntire(tag) ?: return null
    return match.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
}

internal fun fetchAppUpdate(installed: String): AppUpdate? {
    val url = URL("https://api.github.com/repos/$RELEASE_REPOSITORY/releases/latest")
    val connection = url.openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 4_000
        connection.readTimeout = 4_000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        connection.setRequestProperty("User-Agent", "Ando Android")
        val status = connection.responseCode
        if (status == HttpURLConnection.HTTP_NOT_FOUND) return null
        if (status != HttpURLConnection.HTTP_OK) throw IOException("GitHub release lookup returned $status")

        val release = connection.inputStream.bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
        val assets = release.getJSONArray("assets")
        val uploadedNames = buildSet {
            for (index in 0 until assets.length()) {
                val asset = assets.getJSONObject(index)
                if (asset.optString("state") == "uploaded") add(asset.getString("name"))
            }
        }
        return availableAppUpdate(installed, release.getString("tag_name"), uploadedNames)
    } finally {
        connection.disconnect()
    }
}
