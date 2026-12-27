package com.phoneuse.overlay

import com.phoneuse.live.LiveState
import com.phoneuse.live.Phase
import com.phoneuse.voice.VoicePhase
import com.phoneuse.voice.VoiceState

/** Subtle motion style that goes with a reaction; never changes the layout or touches the controls. */
enum class AvatarMotion { CALM, THINKING, HAPPY, ERROR }

/**
 * A MALZ facial reaction. [asset] is the transparent PNG in assets/reactions without the extension.
 * [AgentUiState.avatarReaction] and [reactionForLive] translate real app/agent state into these.
 */
enum class AvatarReaction(val asset: String, val motion: AvatarMotion) {
    THINKING("thinking", AvatarMotion.THINKING),
    OPERATING("focused", AvatarMotion.CALM),
    LISTENING("focused", AvatarMotion.CALM),
    SPEAKING("smile", AvatarMotion.HAPPY),
    WAITING_USER("confused", AvatarMotion.CALM),
    SUCCESS("wink", AvatarMotion.HAPPY),
    ERROR("confused", AvatarMotion.ERROR),
    IDLE("idle", AvatarMotion.CALM),
    SLEEPING("sleeping", AvatarMotion.CALM),
    EXCITED("amazed", AvatarMotion.HAPPY),
    LAUGHING("laugh", AvatarMotion.HAPPY),
    ANGRY("angry", AvatarMotion.CALM),
    SHY("shy", AvatarMotion.CALM),
    SAD("cry", AvatarMotion.CALM),
    GOT_IDEA("idea", AvatarMotion.HAPPY),
    NERVOUS("nervous", AvatarMotion.CALM),
    SURPRISED("surprised", AvatarMotion.HAPPY),
    UNIMPRESSED("unimpressed", AvatarMotion.CALM),
    ;

    companion object {
        /** Used when a reaction asset cannot be decoded. */
        const val FALLBACK_ASSET = "idle"
    }
}

/** The reaction shown for a dock state; explicit reactions win, otherwise the phase decides. */
fun AgentUiState.avatarReaction(): AvatarReaction = when {
    card != null || phase == AgentPhase.WAITING_USER -> AvatarReaction.WAITING_USER
    reaction != null -> reaction
    phase == AgentPhase.THINKING -> AvatarReaction.THINKING
    phase == AgentPhase.ACTING -> AvatarReaction.OPERATING
    else -> AvatarReaction.IDLE
}

// Whole words plus common Malay/Indonesian/English suffixes ("sedihnya", "laughing"), so
// "siap" does not fire inside "siapa" and "tip" does not fire inside "tipu".
private const val SUFFIX = "(?:nya|kan|lah|kah|pun|an|ing|ed|es|s|i)?"

private fun patterns(vararg words: String): List<Regex> = words.map { word ->
    Regex("(?<![a-z])" + Regex.escape(word) + SUFFIX + "(?![a-z])")
}

private val LAUGH_WORDS = listOf(
    Regex("(?<![a-z])(?:ha){2,}(?![a-z])"),
    Regex("(?<![a-z])(?:he){2,}(?![a-z])"),
    Regex("(?<![a-z])(?:wk){2,}(?![a-z])"),
)

/** Expressive reactions found in spoken/streamed text, checked in this order (matching the Live bubble). */
private val MOODS: List<Pair<AvatarReaction, List<Regex>>> = listOf(
    AvatarReaction.LAUGHING to patterns("kelakar", "lawak", "lucu", "funny", "laugh", "tertawa", "wkwk", "ngakak") + LAUGH_WORDS,
    AvatarReaction.ANGRY to patterns("marah", "geram", "angry", "kesal", "murka", "bengang"),
    AvatarReaction.SHY to patterns("malu", "shy", "tersipu", "blush", "segan"),
    AvatarReaction.SAD to patterns("sedih", "takziah", "cry", "sad", "maafkan", "menangis", "duka"),
    AvatarReaction.SURPRISED to patterns("terkejut", "surprised", "seriously", "astaga"),
    AvatarReaction.NERVOUS to patterns("risau", "cemas", "nervous", "worried", "gelisah", "bimbang"),
    AvatarReaction.EXCITED to patterns("hebat", "luar biasa", "amazing", "awesome", "keren", "wow", "teruja", "excited"),
    AvatarReaction.GOT_IDEA to patterns("idea", "cadang", "saran", "tip"),
    AvatarReaction.UNIMPRESSED to patterns("tidak setuju", "tak setuju", "disagree", "meh"),
    AvatarReaction.SUCCESS to patterns("siap", "berjaya", "selesai", "beres", "done", "success", "berhasil"),
)

/** Picks an expressive face from a reply fragment, or null when the text carries no clear mood. */
fun moodFromText(text: String): AvatarReaction? {
    if (text.isBlank()) return null
    val sample = text.takeLast(360).lowercase()
    return MOODS.firstOrNull { (_, words) -> words.any { it.containsMatchIn(sample) } }?.first
}

/** Maps a Live/voice bubble state (phase + current answer) onto the same reaction faces. */
internal fun reactionForLive(s: LiveState): AvatarReaction {
    val base = when (s.phase) {
        Phase.OFF -> AvatarReaction.IDLE
        Phase.READY -> if (s.paused) AvatarReaction.SLEEPING else AvatarReaction.IDLE
        Phase.WAKE, Phase.LISTEN, Phase.TRAIN -> AvatarReaction.LISTENING
        Phase.WAIT, Phase.THINK -> AvatarReaction.THINKING
        Phase.STREAM, Phase.SPEAK -> AvatarReaction.SPEAKING
        Phase.PAUSED, Phase.LOCKED -> AvatarReaction.SLEEPING
        Phase.ERROR -> AvatarReaction.ERROR
    }
    // Only a visible answer (ready after reply, streaming, reading aloud) may show its mood; listening,
    // wake-word, waiting and thinking phases never inherit the previous answer's face.
    if (s.phase !in setOf(Phase.READY, Phase.STREAM, Phase.SPEAK)) return base
    if (s.answer.isBlank()) return base
    return moodFromText(s.answer) ?: base
}

/** Maps the assistant/dictation voice sheet onto the same reaction faces. */
internal fun reactionForVoice(state: VoiceState): AvatarReaction = when (state.phase) {
    VoicePhase.IDLE -> AvatarReaction.IDLE
    VoicePhase.STARTING, VoicePhase.LISTENING -> AvatarReaction.LISTENING
    VoicePhase.PROCESSING -> AvatarReaction.THINKING
    VoicePhase.ERROR -> AvatarReaction.ERROR
}
