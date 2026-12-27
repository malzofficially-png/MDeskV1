package com.phoneuse.overlay

import com.phoneuse.app.RunOutcome
import com.phoneuse.live.LiveState
import com.phoneuse.live.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for bubble outcomes, stale answer reactions and the live mic indicator (fixes 5, 8, 9, 11). */
class LiveStateUxTest {
    @Test fun bubbleFinishDistinguishesSuccessFailureServiceLossAndCancel() {
        val streaming = LiveState(phase = Phase.STREAM, answer = "old", micActive = true)

        val ok = bubbleFinished(streaming, "Haha kelakar", RunOutcome.FINISHED)
        assertEquals(Phase.READY, ok.phase)
        assertEquals("Haha kelakar", ok.answer)
        assertFalse(ok.micActive)
        assertEquals(AvatarReaction.LAUGHING, reactionForLive(ok))

        val kept = bubbleFinished(streaming.copy(phase = Phase.READY), null, RunOutcome.FINISHED)
        assertEquals("old", kept.answer)

        val failed = bubbleFinished(streaming, "plain failure without mood words", RunOutcome.FAILED)
        assertEquals(Phase.ERROR, failed.phase)
        assertEquals(AvatarReaction.ERROR, reactionForLive(failed))

        val lost = bubbleFinished(streaming, null, RunOutcome.SERVICE_LOST)
        assertEquals(Phase.ERROR, lost.phase)
        assertEquals(AvatarReaction.ERROR, reactionForLive(lost))

        val cancelled = bubbleFinished(streaming, "Stopped", RunOutcome.CANCELLED)
        assertEquals(LiveState(), cancelled)
        assertEquals(Phase.OFF, cancelled.phase)
        assertEquals("", cancelled.answer)
    }

    @Test fun staleAnswerMoodDoesNotLeakIntoListeningOrThinking() {
        val answered = LiveState(phase = Phase.READY, answer = "Haha kelakar")
        assertEquals(AvatarReaction.LAUGHING, reactionForLive(answered))
        assertEquals(AvatarReaction.LISTENING, reactionForLive(answered.copy(phase = Phase.LISTEN)))
        assertEquals(AvatarReaction.LISTENING, reactionForLive(answered.copy(phase = Phase.WAKE)))
        assertEquals(AvatarReaction.THINKING, reactionForLive(answered.copy(phase = Phase.WAIT)))
        assertEquals(AvatarReaction.THINKING, reactionForLive(answered.copy(phase = Phase.THINK)))
        // While the answer is still the visible one, its face may show.
        assertEquals(AvatarReaction.LAUGHING, reactionForLive(answered.copy(phase = Phase.STREAM)))
        assertEquals(AvatarReaction.LAUGHING, reactionForLive(answered.copy(phase = Phase.SPEAK)))
        assertEquals(AvatarReaction.IDLE, reactionForLive(answered.copy(answer = "")))
    }

    @Test fun micIndicatorFollowsRealCaptureNotReadyOrPaused() {
        assertFalse(LiveState(phase = Phase.READY).micShown)
        assertFalse(LiveState(phase = Phase.WAKE).micShown)
        assertFalse(LiveState(phase = Phase.LISTEN).micShown)
        assertFalse(LiveState(phase = Phase.WAIT).micShown)
        assertFalse(LiveState(phase = Phase.OFF, micActive = true).micShown)

        assertTrue(LiveState(phase = Phase.LISTEN, micActive = true).micShown)
        assertTrue(LiveState(phase = Phase.WAKE, micActive = true).micShown)
        assertFalse(LiveState(phase = Phase.PAUSED, micActive = true).micShown)
        assertFalse(LiveState(phase = Phase.ERROR, micActive = true).micShown)
    }
}
