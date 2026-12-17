package il.ac.tau.lecturesummarizer.study

import org.json.JSONArray
import org.json.JSONObject

/** A YouTube explainer for one concept. `lectureSec` is the moment in this lecture. */
data class ExplainerClip(
    val term: String,
    val lectureSec: Int?,
    val title: String,
    val channel: String,
    val url: String,
    val startSec: Int?,
)

fun lectureClock(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val r = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
}

/** Clips from summary.json. Prefers the top-level list, then per-section clips. */
fun explainersFromSummary(summary: JSONObject): List<ExplainerClip> {
    val top = summary.optJSONArray("explainers")
    val raw = if (top != null && top.length() > 0) top else sectionExplainers(summary.optJSONArray("sections"))
    return (0 until raw.length()).mapNotNull { clipFrom(raw.optJSONObject(it)) }.distinctBy { it.url }.take(6)
}

private fun sectionExplainers(sections: JSONArray?): JSONArray {
    val out = JSONArray()
    if (sections == null) return out
    for (i in 0 until sections.length()) {
        val clip = sections.optJSONObject(i)?.optJSONObject("explainer") ?: continue
        out.put(clip)
    }
    return out
}

private fun clipFrom(o: JSONObject?): ExplainerClip? {
    if (o == null) return null
    val term = o.optString("term").trim()
    val title = o.optString("title").trim()
    val videoId = o.optString("videoId").trim()
    val start = if (o.has("startSec") && !o.isNull("startSec")) o.optInt("startSec", -1).takeIf { it >= 0 } else null
    var url = o.optString("url").trim()
    if (url.isBlank() && videoId.matches(Regex("""[\w-]{6,}"""))) {
        url = "https://www.youtube.com/watch?v=$videoId" + if (start != null && start > 0) "&t=${start}s" else ""
    }
    val hostOk = url.startsWith("https://www.youtube.com/") || url.startsWith("https://youtu.be/")
    if (!hostOk || term.isBlank() || title.isBlank()) return null
    val lecture = if (o.has("lectureSec") && !o.isNull("lectureSec")) o.optInt("lectureSec", -1).takeIf { it >= 0 } else null
    return ExplainerClip(term, lecture, title, o.optString("channel").trim(), url, start)
}
