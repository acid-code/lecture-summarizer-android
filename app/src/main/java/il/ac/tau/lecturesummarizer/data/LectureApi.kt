package il.ac.tau.lecturesummarizer.data

import java.io.File
import java.io.InputStream

/**
 * Contract with the companion backend (github.com/acid-code/lecture-summarizer-api), PLAN.md §5.
 * The phone never calls Gemini or any model directly — only this API.
 */
interface LectureApi {
    /** Saved summary glossary; no generation or tutor call. Older summary.json endpoints already support this. */
    suspend fun glossary(lectureRemoteId:String,density:String?=null):List<il.ac.tau.lecturesummarizer.study.Concept> = emptyList()
    /** YouTube clips stored on the summary. Empty when the server has no key or no finished summary. */
    suspend fun explainers(lectureRemoteId:String,density:String?=null):List<il.ac.tau.lecturesummarizer.study.ExplainerClip> = emptyList()
    suspend fun tutor(lectureRemoteId:String,question:String,language:String,previousQuestions:List<String> = emptyList()):il.ac.tau.lecturesummarizer.study.TutorReply = error("Tutor unavailable")

    suspend fun createCourse(name: String): String
    /** Changes only the owning course; lecture id, artifacts and density PDFs are retained. */
    suspend fun moveLecture(lectureRemoteId:String,courseRemoteId:String){error("Lecture move requires an updated server")}
    suspend fun createLecture(courseRemoteId: String, title: String, recordedAtMs: Long): String
    /** Adds one deck (several per lecture). replaceAll=true clears the server's previous decks first (first deck of a full upload). */
    suspend fun clearSlides(lectureRemoteId: String) { error("Slides removal is not supported by this API") }
    suspend fun supportsSlideRanges(lectureRemoteId:String):Boolean = false
    suspend fun uploadSlides(lectureRemoteId: String, fileName: String, mime: String, data: InputStream, replaceAll: Boolean = false, range:SlideRange?=null)
    suspend fun uploadCourseContext(lectureRemoteId: String, fileName: String, data: InputStream, mime: String = "application/pdf", add: Boolean = false)
    suspend fun uploadSegment(lectureRemoteId: String, seg: Segment, file: File)
    suspend fun uploadMarkers(lectureRemoteId: String, markers: List<Marker>)
    /** [live]: transcribe parts as they upload (server waits for more audio); a later call without it finalizes. */
    suspend fun startProcessing(lectureRemoteId: String, live: Boolean = false, densities: Set<String> = setOf("detailed")): String
    /**
     * POST /v1/lectures/{id}/transcript/import — external timed transcript (e.g. Panopto captions) instead of ASR.
     * Returns the job id if the server started one, else null (caller then calls [startProcessing]).
     */
    suspend fun importTranscript(lectureRemoteId: String, import: TranscriptImport): String?
    suspend fun jobStatus(jobId: String): JobStatus
    /** POST /v1/jobs/{id}/retry — resume a failed/stuck job from its first incomplete stage (keeps finished ASR etc.). */
    suspend fun retryJob(jobId: String): JobStatus
    /** POST /v1/jobs/{id}/retry?force=1 — same, but allowed while the job is still "running" (stuck mid-stage). */
    suspend fun forceRestartJob(jobId: String): JobStatus = retryJob(jobId)
    /** POST /v1/jobs/{id}/cancel — stop a running job; keeps finished ASR/summary artifacts. */
    suspend fun cancelJob(jobId: String): JobStatus
    /** POST /v1/jobs/{id}/resummarize — re-run summary+PDF only, keeping ASR/repair (no ASR quota). */
    /** [density]: a level different from the job's creates a NEW server job (returned in JobStatus.jobId); others are kept. */
    suspend fun resummarizeJob(jobId: String, density: String? = null): JobStatus
    /** POST /v1/jobs/{id}/reprocess — full redo incl. ASR if server audio exists; fallback=true re-summarizes when audio is gone. */
    suspend fun reprocessJob(jobId: String, fallback: Boolean = false): ReprocessResult
    /** GET /v1/lectures/{id}/transcript — null when the server has no transcript yet (404). */
    suspend fun transcript(lectureRemoteId: String): Transcript?
    /** DELETE /v1/lectures/{id} — removes the lecture, its jobs and server files (idempotent). */
    suspend fun deleteLecture(lectureRemoteId: String)
    /** DELETE /v1/courses/{id} — removes the course, its lectures and course files (idempotent; 404/405 = older server, ignored). */
    suspend fun deleteCourse(courseRemoteId: String)
    suspend fun downloadSummaryPdf(lectureRemoteId: String, dest: File, density: String? = null)
    /** GET /v1/lectures/{id}/summaries — density levels that have a finished summary. Empty on older servers. */
    suspend fun summaryJobStates(lectureRemoteId:String):Map<String,SummaryJobState> = emptyMap()
    suspend fun availableDensities(lectureRemoteId: String): Set<String> = emptySet()
    /** POST /v1/lectures/{id}/jobs/cancel-all — cancel every non-terminal server job. Returns cancelled count (0 on older servers). */
    suspend fun cancelAllJobs(lectureRemoteId: String): Int = 0
    /** POST /v1/lectures/{id}/jobs/advance-all — kick non-terminal jobs once. No-op on older servers. */
    suspend fun advanceAllJobs(lectureRemoteId: String): Unit = Unit
    /** POST /v1/jobs/{id}/retry?force=1&from_stage=… — rebuild from a stage; falls back to forceRestart on older servers. */
    suspend fun retryFromStage(jobId: String, stage: String): JobStatus = forceRestartJob(jobId)

    /** GET /v1/courses/{id}/exam — which lectures feed the exam pack. */
    suspend fun examStatus(courseRemoteId: String): ExamStatus = ExamStatus(emptyList())
    /** POST /v1/courses/{id}/exam — build/refresh the course exam PDF. */
    suspend fun buildExam(courseRemoteId: String, excludeLectureIds: List<String> = emptyList(), force: Boolean = false): ExamBuildResult = error("Exam mode requires an updated server")
    /** GET /v1/courses/{id}/exam.pdf */
    suspend fun downloadExamPdf(courseRemoteId: String, dest: File) { error("Exam mode requires an updated server") }
    /** GET /v1/courses/{id}/exam.json — memory pairs / pack metadata. */
    suspend fun examPackJson(courseRemoteId: String): org.json.JSONObject? = null
    /** POST /v1/courses/{id}/guide — ordered course subjects with YouTube clips when they exist. */
    suspend fun buildGuide(courseRemoteId: String, excludeLectureIds: List<String> = emptyList(), force: Boolean = false): il.ac.tau.lecturesummarizer.study.CourseGuide =
        error("Course guide requires an updated server")
}

data class SummaryJobState(val jobId:String,val state:String,val stage:String?=null)
data class ExamSource(val lectureId: String, val title: String, val kind: String, val density: String, val jobId: String)
data class ExamStatus(val sources: List<ExamSource>, val ready: Boolean = false, val stale: Boolean = false, val fingerprint: String? = null, val missingDetailed: Int = 0)
data class ExamBuildResult(val fingerprint: String?, val reused: Boolean, val missingDetailed: Int)
