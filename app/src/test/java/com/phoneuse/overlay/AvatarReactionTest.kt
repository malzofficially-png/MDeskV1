package com.phoneuse.overlay

import com.phoneuse.live.LiveState
import com.phoneuse.live.Phase
import com.phoneuse.risk.RiskCategory
import com.phoneuse.voice.VoicePhase
import com.phoneuse.voice.VoiceState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarReactionTest {
    @Test fun everyReactionUsesTheTransparentPngMapping() {
        assertEquals("thinking", AvatarReaction.THINKING.asset)        // Thinking
        assertEquals("focused", AvatarReaction.OPERATING.asset)        // Operating
        assertEquals("focused", AvatarReaction.LISTENING.asset)        // Listening
        assertEquals("smile", AvatarReaction.SPEAKING.asset)           // Speaking
        assertEquals("confused", AvatarReaction.WAITING_USER.asset)    // Waiting user
        assertEquals("wink", AvatarReaction.SUCCESS.asset)             // Success
        assertEquals("confused", AvatarReaction.ERROR.asset)           // Error
        assertEquals("idle", AvatarReaction.IDLE.asset)                // Idle
        assertEquals("sleeping", AvatarReaction.SLEEPING.asset)        // Sleeping
        assertEquals("amazed", AvatarReaction.EXCITED.asset)           // Excited
        assertEquals("laugh", AvatarReaction.LAUGHING.asset)           // Laughing
        assertEquals("angry", AvatarReaction.ANGRY.asset)              // Angry
        assertEquals("shy", AvatarReaction.SHY.asset)                  // Shy
        assertEquals("cry", AvatarReaction.SAD.asset)                  // Sad
        assertEquals("idea", AvatarReaction.GOT_IDEA.asset)            // Got an idea
        assertEquals("nervous", AvatarReaction.NERVOUS.asset)          // Nervous
        assertEquals("surprised", AvatarReaction.SURPRISED.asset)      // Surprised
        assertEquals("unimpressed", AvatarReaction.UNIMPRESSED.asset)  // Unimpressed
        assertEquals("idle", AvatarReaction.FALLBACK_ASSET)
        assertEquals(16, AvatarReaction.entries.map { it.asset }.toSet().size)
    }

    @Test fun stateReactionFollowsPhaseCardAndExplicitEvent() {
        assertEquals(AvatarReaction.IDLE, AgentUiState(AgentPhase.IDLE).avatarReaction())
        assertEquals(AvatarReaction.THINKING, AgentUiState(AgentPhase.THINKING).avatarReaction())
        assertEquals(AvatarReaction.OPERATING, AgentUiState(AgentPhase.ACTING).avatarReaction())
        assertEquals(AvatarReaction.WAITING_USER, AgentUiState(AgentPhase.WAITING_USER).avatarReaction())
        val ask = AgentUiState(AgentPhase.THINKING, card = DockCard.Ask("Which one?", listOf("A", "B"), 1))
        assertEquals(AvatarReaction.WAITING_USER, ask.avatarReaction())
        val confirm = AgentUiState(AgentPhase.THINKING, card = DockCard.Confirm(RiskCategory.MONEY, "Pay", 2))
        assertEquals(AvatarReaction.WAITING_USER, confirm.avatarReaction())
        val handoff = AgentUiState(AgentPhase.THINKING, card = DockCard.HandOff("Login", 3))
        assertEquals(AvatarReaction.WAITING_USER, handoff.avatarReaction())
        assertEquals(AvatarReaction.ERROR, AgentUiState(AgentPhase.IDLE, reaction = AvatarReaction.ERROR).avatarReaction())
        assertEquals(AvatarReaction.SUCCESS, AgentUiState(AgentPhase.IDLE, reaction = AvatarReaction.SUCCESS).avatarReaction())
        // A waiting card wins even while the previous event reaction was still set.
        val waiting = AgentUiState(AgentPhase.THINKING, card = DockCard.Ask("Q", emptyList(), 4), reaction = AvatarReaction.OPERATING)
        assertEquals(AvatarReaction.WAITING_USER, waiting.avatarReaction())
    }

    @Test fun textMoodsMapToTheirPNGFaces() {
        assertEquals(AvatarReaction.LAUGHING, moodFromText("Haha, lawak betul!"))
        assertEquals(AvatarReaction.ANGRY, moodFromText("Aku marah sekarang"))
        assertEquals(AvatarReaction.SHY, moodFromText("Jangan malu-malu"))
        assertEquals(AvatarReaction.SAD, moodFromText("Sedihnya berita itu"))
        assertEquals(AvatarReaction.SURPRISED, moodFromText("Terkejut aku!"))
        assertEquals(AvatarReaction.NERVOUS, moodFromText("Saya risau tentang itu"))
        assertEquals(AvatarReaction.EXCITED, moodFromText("Hebat, memang amazing"))
        assertEquals(AvatarReaction.GOT_IDEA, moodFromText("Ada idea baru"))
        assertEquals(AvatarReaction.UNIMPRESSED, moodFromText("Meh, tidak setuju"))
        assertEquals(AvatarReaction.SUCCESS, moodFromText("Siap, berjaya"))
        assertEquals(null, moodFromText("Buka aplikasi tetapan"))
        // Whole-word matching avoids accidental reactions inside other words.
        assertEquals(null, moodFromText("multiple descriptions"))
        assertEquals(null, moodFromText("Siapa nama awak?"))
        assertEquals(null, moodFromText("Jangan tipu saya"))
        assertEquals(AvatarReaction.LAUGHING, moodFromText("Hahaha"))
        assertEquals(AvatarReaction.LAUGHING, moodFromText("wkwkwk"))
        assertEquals(AvatarReaction.SAD, moodFromText("Sedihnya berita itu"))
        assertEquals(AvatarReaction.SAD, moodFromText("She is crying"))
    }

    @Test fun everyMappedReactionIsARealTransparentRgbaPng() {
        val dir = listOf(File("src/main/assets/reactions"), File("app/src/main/assets/reactions"))
            .firstOrNull { it.isDirectory }
        assertNotNull("reactions asset dir", dir)
        for (asset in AvatarReaction.entries.map { it.asset }.toSet() + AvatarReaction.FALLBACK_ASSET) {
            val file = File(dir, "$asset.png")
            assertTrue("missing $asset.png", file.isFile)
            val bytes = file.readBytes()
            assertTrue("$asset.png signature", bytes.size > 33 &&
                bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte())
            fun be32(at: Int): Int = ((bytes[at].toInt() and 0xFF) shl 24) or
                ((bytes[at + 1].toInt() and 0xFF) shl 16) or
                ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)
            assertEquals("$asset width", 320, be32(16))
            assertEquals("$asset height", 320, be32(20))
            assertEquals("$asset RGBA colour type", 6, bytes[25].toInt())
        }
    }

    @Test fun liveVoiceStateMapsToReactions() {
        assertEquals(AvatarReaction.IDLE, reactionForLive(LiveState(phase = Phase.READY)))
        assertEquals(AvatarReaction.SLEEPING, reactionForLive(LiveState(phase = Phase.PAUSED)))
        assertEquals(AvatarReaction.SLEEPING, reactionForLive(LiveState(phase = Phase.LOCKED)))
        assertEquals(AvatarReaction.LISTENING, reactionForLive(LiveState(phase = Phase.LISTEN)))
        assertEquals(AvatarReaction.LISTENING, reactionForLive(LiveState(phase = Phase.WAKE)))
        assertEquals(AvatarReaction.LISTENING, reactionForLive(LiveState(phase = Phase.TRAIN)))
        assertEquals(AvatarReaction.THINKING, reactionForLive(LiveState(phase = Phase.THINK)))
        assertEquals(AvatarReaction.THINKING, reactionForLive(LiveState(phase = Phase.WAIT)))
        assertEquals(AvatarReaction.SPEAKING, reactionForLive(LiveState(phase = Phase.STREAM, answer = "hello")))
        assertEquals(AvatarReaction.SPEAKING, reactionForLive(LiveState(phase = Phase.SPEAK, answer = "hello")))
        assertEquals(AvatarReaction.ERROR, reactionForLive(LiveState(phase = Phase.ERROR)))
        assertEquals(AvatarReaction.LAUGHING, reactionForLive(LiveState(phase = Phase.READY, answer = "Haha kelakar")))
        assertEquals(AvatarReaction.EXCITED, reactionForLive(LiveState(phase = Phase.READY, answer = "Hebat!")))
    }

    @Test fun voiceSheetAndDictationStatesMapToReactions() {
        assertEquals(AvatarReaction.IDLE, reactionForVoice(VoiceState(phase = VoicePhase.IDLE)))
        assertEquals(AvatarReaction.LISTENING, reactionForVoice(VoiceState(phase = VoicePhase.STARTING)))
        assertEquals(AvatarReaction.LISTENING, reactionForVoice(VoiceState(phase = VoicePhase.LISTENING)))
        assertEquals(AvatarReaction.THINKING, reactionForVoice(VoiceState(phase = VoicePhase.PROCESSING)))
        assertEquals(AvatarReaction.ERROR, reactionForVoice(VoiceState(phase = VoicePhase.ERROR)))
    }
}
