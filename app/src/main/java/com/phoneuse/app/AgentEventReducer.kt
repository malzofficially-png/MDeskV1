package com.phoneuse.app

import com.phoneuse.i18n.tr
import com.phoneuse.agent.AgentEvent
import com.phoneuse.overlay.AgentPhase
import com.phoneuse.overlay.AgentUiState
import com.phoneuse.overlay.AvatarReaction
import com.phoneuse.overlay.moodFromText

/** What the running agent is actually doing right now; separate from the step history it has accumulated. */
enum class AgentActivity { IDLE, THINKING, ACTING, SPEAKING, SEARCHING }

private const val MAX_LINES = 3

/** Appends [line], keeping only the most recent lines the dock can show. */
fun withLine(state: AgentUiState, line: String): AgentUiState =
    state.copy(lines = (state.lines + line).takeLast(MAX_LINES))

/** Maps one loop event onto the overlay state. Cancellation is not an event; the runner handles it. */
fun reduce(state: AgentUiState, event: AgentEvent): AgentUiState = when (event) {
    AgentEvent.Thinking -> state.copy(
        phase = AgentPhase.THINKING,
        reaction = AvatarReaction.THINKING,
        speech = "",
    )
    is AgentEvent.Acting -> withLine(
        state.copy(phase = AgentPhase.ACTING, reaction = AvatarReaction.OPERATING, speech = ""),
        event.description,
    )
    is AgentEvent.Log -> {
        val next = withLine(state, event.text)
        moodFromText(event.text)?.let { next.copy(reaction = it) } ?: next
    }
    is AgentEvent.Usage -> state
    is AgentEvent.Card -> state
    is AgentEvent.Searching -> withLine(
        state.copy(reaction = AvatarReaction.GOT_IDEA),
        tr("Web search", "웹 검색") + (event.queries.firstOrNull()?.let { ": $it" } ?: ""),
    )
    is AgentEvent.Sources -> state
    is AgentEvent.Remembered -> withLine(state, tr("Remembered: ${event.memory.text}", "기억: ${event.memory.text}"))
    is AgentEvent.Forgot -> withLine(state, tr("Forgot: ${event.memory.text}", "기억 지움: ${event.memory.text}"))
    is AgentEvent.DeviceTaskDone -> state
    is AgentEvent.TextDelta -> {
        val speech = (state.speech + event.text).takeLast(360)
        val mood = moodFromText(speech) ?: AvatarReaction.SPEAKING
        state.copy(reaction = mood, speech = speech)
    }
    AgentEvent.TextReset -> state.copy(
        speech = "",
        reaction = when (state.phase) {
            AgentPhase.THINKING -> AvatarReaction.THINKING
            AgentPhase.ACTING -> AvatarReaction.OPERATING
            else -> AvatarReaction.IDLE
        },
    )
    AgentEvent.DeviceUse -> state.copy(reaction = AvatarReaction.OPERATING)
    is AgentEvent.Finished -> withLine(
        state.copy(phase = AgentPhase.IDLE, card = null, reaction = AvatarReaction.SUCCESS, speech = ""),
        tr("Done: ${event.summary}", "완료: ${event.summary}"),
    )
    is AgentEvent.Failed -> withLine(
        state.copy(phase = AgentPhase.IDLE, card = null, reaction = AvatarReaction.ERROR, speech = ""),
        tr("Failed: ${event.message}", "실패: ${event.message}"),
    )
    AgentEvent.Cancelled -> withLine(
        state.copy(phase = AgentPhase.IDLE, card = null, reaction = AvatarReaction.IDLE, speech = ""),
        tr("Stopped", "중단됨"),
    )
}
