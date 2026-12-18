package il.ac.tau.lecturesummarizer.study

import org.json.JSONArray
import org.json.JSONObject

data class GuideVideo(
    val title: String,
    val channel: String,
    val url: String,
    val startSec: Int?,
)

data class GuideStep(
    val n: Int,
    val subject: String,
    val lectureId: String,
    val lectureTitle: String,
    val kind: String,
    val lectureSec: Int?,
    val video: GuideVideo?,
)

data class CourseGuide(
    val ready: Boolean,
    val stale: Boolean,
    val clipsIncomplete: Boolean,
    val steps: List<GuideStep>,
)

fun youtubeGuideUrl(url: String): Boolean {
    val trimmed = url.trim()
    return trimmed.startsWith("https://www.youtube.com/") ||
        trimmed.startsWith("https://youtube.com/") ||
        trimmed.startsWith("https://youtu.be/")
}

fun courseGuideFromJson(o: JSONObject): CourseGuide {
    val arr = o.optJSONArray("steps") ?: JSONArray()
    val steps = (0 until arr.length()).mapNotNull { i ->
        val s = arr.optJSONObject(i) ?: return@mapNotNull null
        val subject = s.optString("subject").trim()
        if (subject.isBlank()) return@mapNotNull null
        val videoObj = s.optJSONObject("video")
        val video = videoObj?.let { v ->
            val url = v.optString("url").trim()
            val title = v.optString("title").trim()
            if (!youtubeGuideUrl(url) || title.isBlank()) null
            else GuideVideo(
                title,
                v.optString("channel").trim(),
                url,
                if (v.has("start_sec") && !v.isNull("start_sec")) v.optInt("start_sec", -1).takeIf { it >= 0 } else null,
            )
        }
        GuideStep(
            n = s.optInt("n", i + 1),
            subject = subject,
            lectureId = s.optString("lecture_id"),
            lectureTitle = s.optString("lecture_title"),
            kind = s.optString("kind"),
            lectureSec = if (s.has("lecture_sec") && !s.isNull("lecture_sec")) s.optInt("lecture_sec", -1).takeIf { it >= 0 } else null,
            video = video,
        )
    }
    return CourseGuide(
        ready = o.optBoolean("ready"),
        stale = o.optBoolean("stale"),
        clipsIncomplete = o.optBoolean("clips_incomplete"),
        steps = steps,
    )
}
