package il.ac.tau.lecturesummarizer.upload

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveWaitTest {
    @Test fun waitingLabels() {
        assertTrue(LiveWait.waitingForAudio("Transcribed 1 part · waiting for more audio"))
        assertTrue(LiveWait.waitingForAudio("Waiting for audio"))
        assertFalse(LiveWait.waitingForAudio("ASR part 2/8 · window 1/6"))
        assertFalse(LiveWait.waitingForAudio(null))
    }

    @Test fun keepsWaitingWhileCaptureIsOpen() {
        val long = LiveWait.WAIT_MS + 1
        assertEquals(LiveWaitAction.Wait, LiveWait.action(long, micOpen = true, extracting = false, panoptoIncomplete = true))
        assertEquals(LiveWaitAction.Wait, LiveWait.action(long, micOpen = false, extracting = true, panoptoIncomplete = true))
        assertEquals(LiveWaitAction.Wait, LiveWait.action(LiveWait.WAIT_MS - 1, micOpen = false, extracting = false, panoptoIncomplete = true))
    }

    @Test fun aLivePollStopsWaitingOnceTheServerMovesOn() {
        assertTrue(LiveWait.stillWaiting("Transcribed 1 part · waiting for more audio", "running", "asr"))
        assertFalse(LiveWait.stillWaiting("Repairing", "running", "repair"))
        assertFalse(LiveWait.stillWaiting("Done", "done", "done"))
        assertFalse(LiveWait.stillWaiting("ASR part 2/8", "running", "asr"))
    }

    @Test fun stalledPanoptoResumesAndAFinishedCaptureFinalizes() {
        val long = LiveWait.WAIT_MS
        assertEquals(LiveWaitAction.ResumeDownload, LiveWait.action(long, micOpen = false, extracting = false, panoptoIncomplete = true))
        assertEquals(LiveWaitAction.Finalize, LiveWait.action(long, micOpen = false, extracting = false, panoptoIncomplete = false))
    }
}
