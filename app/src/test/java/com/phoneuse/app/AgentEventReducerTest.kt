package com.phoneuse.app

import com.phoneuse.agent.AgentEvent
import com.phoneuse.overlay.AgentPhase
import com.phoneuse.overlay.AgentUiState
import com.phoneuse.overlay.AvatarReaction
import com.phoneuse.overlay.avatarReaction
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentEventReducerTest {
    private val start = AgentUiState(AgentPhase.IDLE, listOf("시작"), null)

    @Test fun thinkingSetsPhase() {
        val s = reduce(start, AgentEvent.Thinking)
        assertEquals(AgentPhase.THINKING, s.phase)
        assertEquals(AvatarReaction.THINKING, s.avatarReaction())
    }

    @Test fun actingAddsLine() {
        val s = reduce(start, AgentEvent.Acting("탭: 설정"))
        assertEquals(AgentPhase.ACTING, s.phase)
        assertEquals(AvatarReaction.OPERATING, s.avatarReaction())
        assertEquals(listOf("시작", "탭: 설정"), s.lines)
    }

    @Test fun streamingTextShowsSpeakingAndMoodReactions() {
        val speaking = reduce(start.copy(phase = AgentPhase.THINKING), AgentEvent.TextDelta("Hello"))
        assertEquals(AvatarReaction.SPEAKING, speaking.avatarReaction())
        val laughing = reduce(speaking.copy(speech = ""), AgentEvent.TextDelta("Haha "))
        assertEquals(AvatarReaction.LAUGHING, laughing.avatarReaction())
        val reset = reduce(laughing, AgentEvent.TextReset)
        assertEquals("", reset.speech)
        // A retry after partial output goes back to the face of the active phase, never a stale speaking face.
        assertEquals(AvatarReaction.THINKING, reset.avatarReaction())
        assertEquals(AvatarReaction.SPEAKING, reduce(reset, AgentEvent.TextDelta("ok")).avatarReaction())
    }

    @Test fun resetAfterPartialTextFollowsActingAndIdlePhases() {
        val acting = start.copy(phase = AgentPhase.ACTING)
        val speaking = reduce(acting, AgentEvent.TextDelta("Haha "))
        assertEquals(AvatarReaction.LAUGHING, speaking.avatarReaction())
        val reset = reduce(speaking, AgentEvent.TextReset)
        assertEquals("", reset.speech)
        assertEquals(AvatarReaction.OPERATING, reset.avatarReaction())
        assertEquals(AvatarReaction.IDLE, reduce(start.copy(phase = AgentPhase.IDLE), AgentEvent.TextReset).avatarReaction())
    }

    @Test fun logMoodAndSearchingDeviceEvents() {
        val idea = reduce(start, AgentEvent.Searching(listOf("mdesk")))
        assertEquals(AvatarReaction.GOT_IDEA, idea.avatarReaction())
        val angry = reduce(idea, AgentEvent.Log("Saya marah"))
        assertEquals(AvatarReaction.ANGRY, angry.avatarReaction())
        val plain = reduce(angry, AgentEvent.Log("Buka tetapan"))
        assertEquals(AvatarReaction.ANGRY, plain.avatarReaction())
        assertEquals(AvatarReaction.OPERATING, reduce(plain, AgentEvent.DeviceUse).avatarReaction())
    }

    @Test fun successAndErrorReactions() {
        assertEquals(AvatarReaction.SUCCESS, reduce(start, AgentEvent.Finished("끝")).avatarReaction())
        assertEquals(AvatarReaction.ERROR, reduce(start, AgentEvent.Failed("앗")).avatarReaction())
        assertEquals(AvatarReaction.IDLE, reduce(start.copy(phase = AgentPhase.ACTING), AgentEvent.Cancelled).avatarReaction())
    }

    @Test fun logAddsLineKeepingPhase() {
        val s = reduce(start.copy(phase = AgentPhase.ACTING), AgentEvent.Log("hi"))
        assertEquals(AgentPhase.ACTING, s.phase)
        assertEquals(listOf("시작", "hi"), s.lines)
    }

    @Test fun usageLeavesStateUnchanged() {
        assertEquals(start, reduce(start, AgentEvent.Usage(1, 2, 3, 4)))
    }

    @Test fun finishedAndFailedGoIdleWithLine() {
        val f = reduce(start, AgentEvent.Finished("끝"))
        assertEquals(AgentPhase.IDLE, f.phase)
        assertEquals("완료: 끝", f.lines.last())
        val x = reduce(start, AgentEvent.Failed("앗"))
        assertEquals(AgentPhase.IDLE, x.phase)
        assertEquals("실패: 앗", x.lines.last())
    }

    @Test fun keepsOnlyLastThreeLines() {
        val s = withLine(withLine(withLine(start, "a"), "b"), "c")
        assertEquals(listOf("a", "b", "c"), s.lines)
    }

    @Test fun terminalEventClearsCard() {
        val s = reduce(start.copy(card = com.phoneuse.overlay.DockCard.HandOff("x", 1)), AgentEvent.Finished("k"))
        assertEquals(null, s.card)
    }

    @Test fun cancelledGoesIdleWithStoppedLine() {
        val s = reduce(start.copy(phase = AgentPhase.ACTING), AgentEvent.Cancelled)
        assertEquals(AgentPhase.IDLE, s.phase)
        assertEquals("중단됨", s.lines.last())
    }
}
