package il.ac.tau.lecturesummarizer.update

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    private fun release(tag: String, vararg assets: String, draft: Boolean = false) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":false,
         "assets":[${assets.joinToString(",") { """{"name":"$it","browser_download_url":"https://github.com/acid-code/lecture-summarizer-android/releases/download/$tag/$it"}""" }}]}
    """.trimIndent()

    @Test fun parsesVersionCodeFromAssetName() {
        assertEquals(37L, UpdateCheck.versionCodeOf("lecture-summarizer-android-0.2.37.apk"))
        assertNull(UpdateCheck.versionCodeOf("lecture-summarizer-android-0.2.36-UNOFFICIAL-throwaway-key.apk"))
    }

    @Test fun offersNewerApkAndIgnoresDrafts() {
        val json = JSONArray("[" + listOf(
            release("android-v0.2.40", "lecture-summarizer-android-0.2.40.apk", draft = true),
            release("android-v0.2.37", "lecture-summarizer-android-0.2.37.apk"),
            release("android-v0.2.36", "lecture-summarizer-android-0.2.36.apk"),
        ).joinToString(",") + "]")
        val result = UpdateCheck.decide(36, json)
        assertTrue(result is UpdateCheck.Result.Available)
        val release = (result as UpdateCheck.Result.Available).release
        assertEquals(37L, release.versionCode)
        assertEquals("0.2.37", release.versionName)
    }

    @Test fun upToDateWhenInstalledIsNewest() {
        val json = JSONArray("[" + release("android-v0.2.37", "lecture-summarizer-android-0.2.37.apk") + "]")
        assertTrue(UpdateCheck.decide(37, json) is UpdateCheck.Result.UpToDate)
    }
}
