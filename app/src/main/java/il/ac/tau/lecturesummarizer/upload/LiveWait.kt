package il.ac.tau.lecturesummarizer.upload

import il.ac.tau.lecturesummarizer.LectureApp
import il.ac.tau.lecturesummarizer.data.Lecture
import il.ac.tau.lecturesummarizer.panopto.PanoptoAudioWorker
import il.ac.tau.lecturesummarizer.recording.RecorderService

/**
 * A live job stays in ASR until a later upload clears `options.live`.
 * If the phone stops sending audio (download died, recording process killed) the poller
 * keeps the server timestamp fresh, so the job never looks stuck. After [WAIT_MS] with
 * no new audio and nothing still capturing, resume the Panopto download or finalize.
 */
internal enum class LiveWaitAction { Wait, ResumeDownload, Finalize }

internal object LiveWait {
    const val WAIT_MS = 10 * 60_000L

    fun waitingForAudio(detail: String?): Boolean {
        val d = detail?.lowercase() ?: return false
        return "waiting for more audio" in d || "waiting for audio" in d
    }

    /** Live poll should keep the lecture in its recording state only while the server is still asking for audio. */
    fun stillWaiting(detail: String?, state: String, stage: String?): Boolean =
        state != "done" && state != "failed" &&
            (stage == null || stage == "asr" || stage == "queued") &&
            waitingForAudio(detail)

    fun fingerprint(detail: String?): String = "live-wait:${detail ?: ""}"

    fun action(waitingMs: Long, micOpen: Boolean, extracting: Boolean, panoptoIncomplete: Boolean): LiveWaitAction {
        if (waitingMs < WAIT_MS || micOpen || extracting) return LiveWaitAction.Wait
        return if (panoptoIncomplete) LiveWaitAction.ResumeDownload else LiveWaitAction.Finalize
    }

    /**
     * Seed the wait clock, then resume or finalize once [WAIT_MS] has passed.
     * Returns true when it enqueued work (the attempt counter moved).
     */
    fun trackAndResume(app: LectureApp, lecture: Lecture, detail: String?, recovery: JobAutoRecovery): Boolean {
        if (!waitingForAudio(detail)) return false
        recovery.noteProgress(lecture.id, fingerprint(detail))
        if (recovery.attempts(lecture.id) >= JobAutoRecovery.MAX_ATTEMPTS) return false
        val waited = System.currentTimeMillis() - recovery.progressAt(lecture.id)
        val mic = RecorderService.state.value.let { it.recording && it.lectureId == lecture.id }
        val extracting = PanoptoAudioWorker.extracting[lecture.id] == true
        val incomplete = lecture.panoptoId != null && lecture.panoptoDurationMs == 0L
        return when (action(waited, mic, extracting, incomplete)) {
            LiveWaitAction.Wait -> false
            LiveWaitAction.ResumeDownload -> {
                recovery.bump(lecture.id, "live-panopto")
                PanoptoAudioWorker.enqueue(app, lecture.id)
                true
            }
            LiveWaitAction.Finalize -> {
                recovery.bump(lecture.id, "live-finalize")
                UploadWorker.enqueue(app, lecture.id)
                true
            }
        }
    }
}
