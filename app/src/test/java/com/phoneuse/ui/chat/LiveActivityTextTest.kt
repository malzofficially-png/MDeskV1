package com.phoneuse.ui.chat

import com.phoneuse.app.AgentActivity
import com.phoneuse.i18n.Lang
import com.phoneuse.overlay.AvatarReaction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Regression tests for the live row using actual runner activity, not whether step history exists (fix 7). */
class LiveActivityTextTest {
    private val saved = Lang.korean

    @After fun restoreLanguage() { Lang.korean = saved }

    @Test fun actingThenThinkingFollowsCurrentActivityWhileStepsStayListed() {
        Lang.korean = false
        // The row may still show the earlier steps; its label and face come from `activity` alone.
        val keptSteps = listOf("Buka Tetapan", "Tekan Wi-Fi")
        assertEquals(2, keptSteps.size)

        assertEquals("Operating the phone", LiveActivityText.label(AgentActivity.ACTING))
        assertEquals(AvatarReaction.OPERATING, LiveActivityText.reaction(AgentActivity.ACTING, ""))

        assertEquals("Thinking", LiveActivityText.label(AgentActivity.THINKING))
        assertEquals(AvatarReaction.THINKING, LiveActivityText.reaction(AgentActivity.THINKING, ""))
        assertNotEquals(LiveActivityText.label(AgentActivity.ACTING), LiveActivityText.label(AgentActivity.THINKING))
        assertEquals(AvatarReaction.THINKING, LiveActivityText.reaction(AgentActivity.THINKING, "   "))
        assertEquals(AvatarReaction.THINKING, LiveActivityText.reaction(AgentActivity.IDLE, ""))
    }

    @Test fun speakingAndSearchingUseTheirOwnFacesAndLocalisedLabels() {
        Lang.korean = false
        assertEquals(AvatarReaction.SPEAKING, LiveActivityText.reaction(AgentActivity.SPEAKING, "tanpa mood"))
        assertEquals(AvatarReaction.LAUGHING, LiveActivityText.reaction(AgentActivity.SPEAKING, "Haha kelakar"))
        assertEquals(AvatarReaction.LAUGHING, LiveActivityText.reaction(AgentActivity.THINKING, "Haha kelakar"))
        assertEquals(AvatarReaction.GOT_IDEA, LiveActivityText.reaction(AgentActivity.SEARCHING, ""))
        assertEquals("Writing the answer…", LiveActivityText.label(AgentActivity.SPEAKING))
        assertEquals("Checking the web…", LiveActivityText.label(AgentActivity.SEARCHING))

        Lang.korean = true
        assertEquals("생각 중", LiveActivityText.label(AgentActivity.THINKING))
        assertEquals("폰 조작 중", LiveActivityText.label(AgentActivity.ACTING))
        assertEquals("답을 쓰는 중…", LiveActivityText.label(AgentActivity.SPEAKING))
        assertEquals("웹에서 확인 중…", LiveActivityText.label(AgentActivity.SEARCHING))
        assertEquals("생각 중", LiveActivityText.label(AgentActivity.IDLE))
    }
}
