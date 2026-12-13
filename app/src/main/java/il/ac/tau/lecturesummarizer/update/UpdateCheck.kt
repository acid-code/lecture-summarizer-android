package il.ac.tau.lecturesummarizer.update

import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/**
 * Update check against GitHub releases. CI names the APK
 * lecture-summarizer-android-0.2.&lt;versionCode&gt;.apk.
 */
object UpdateCheck {
    const val RELEASES_API = "https://api.github.com/repos/acid-code/lecture-summarizer-android/releases?per_page=10"
    private val APK = Regex("""^lecture-summarizer-android-(\d+)\.(\d+)\.(\d+)\.apk$""")

    data class Release(val versionCode: Long, val versionName: String, val tag: String, val apkUrl: String)

    sealed interface Result {
        data class UpToDate(val current: Long) : Result
        data class Available(val release: Release) : Result
        data class Failed(val message: String) : Result
    }

    fun versionCodeOf(assetName: String): Long? = APK.matchEntire(assetName)?.groupValues?.get(3)?.toLongOrNull()

    /**
     * CI version. Phone builds stay at 34 so a published APK can install over them.
     * A workflow run number alone can fall behind an already published release (a failed or
     * cancelled run still consumes a number, and the counter can be reset), and Android
     * refuses a lower versionCode. Always publish strictly above the latest release.
     */
    fun nextPublishedCode(runNumber: Int?, latestPublished: Long?): Long {
        val fromRun = runNumber?.let { 34L + it } ?: 34L
        val aboveLatest = (latestPublished ?: 0L) + 1L
        return maxOf(fromRun, aboveLatest)
    }

    fun newestApk(releases: JSONArray): Release? {
        var best: Release? = null
        for (i in 0 until releases.length()) {
            val release = releases.optJSONObject(i) ?: continue
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) continue
            val assets = release.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                val name = asset.optString("name")
                val code = versionCodeOf(name) ?: continue
                val url = asset.optString("browser_download_url")
                if (!url.startsWith("https://github.com/")) continue
                if (best == null || code > best.versionCode) {
                    best = Release(code, name.removePrefix("lecture-summarizer-android-").removeSuffix(".apk"), release.optString("tag_name"), url)
                }
            }
        }
        return best
    }

    fun decide(currentVersionCode: Long, releases: JSONArray): Result {
        val latest = newestApk(releases)
        return if (latest != null && latest.versionCode > currentVersionCode) Result.Available(latest) else Result.UpToDate(currentVersionCode)
    }

    /** Blocking. Call off the main thread. */
    fun check(currentVersionCode: Long): Result = try {
        val connection = URL(RELEASES_API).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "lecture-summarizer-android")
        connection.connectTimeout = 12_000
        connection.readTimeout = 15_000
        val code = connection.responseCode
        if (code != 200) Result.Failed("GitHub returned HTTP $code")
        else decide(currentVersionCode, JSONArray(connection.inputStream.bufferedReader().use { it.readText() }))
    } catch (error: Exception) {
        Result.Failed(error.message ?: "network error")
    }
}
