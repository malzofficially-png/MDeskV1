package com.phoneuse.live

import com.phoneuse.model.InputItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for provider-scoped Live conversation history (audit fix 2). */
class LiveHistoryTest {
    @Test fun sameIdentityKeepsContextAndAnotherIdentityStartsEmpty() {
        val history = LiveHistory()
        history.sync("server-a/key-a")
        history.commit("q1", "a1")
        history.commit("q2", "a2")
        history.sync("server-a/key-a")
        val inputs = history.input("q3")
        assertEquals(5, inputs.size)
        assertEquals(InputItem.UserText("q1"), inputs[0])
        assertEquals(InputItem.UserText("q3"), inputs.last())

        // Another account, credential or server: the first request must not carry the old conversation.
        history.sync("server-b/key-b")
        assertEquals(0, history.size())
        assertEquals(listOf(InputItem.UserText("new question")), history.input("new question"))

        // Switching back does not resurrect the old provider's context either.
        history.sync("server-a/key-a")
        assertEquals(0, history.size())
    }

    @Test fun clearAndWindowLimitWork() {
        val history = LiveHistory(maxItems = 4)
        history.sync("id")
        repeat(4) { i -> history.commit("q$i", "a$i") }
        assertEquals(4, history.size())
        assertEquals(
            listOf(InputItem.UserText("q2"), InputItem.AssistantText("a2"), InputItem.UserText("q3"), InputItem.AssistantText("a3")),
            history.input("q4").dropLast(1),
        )
        history.clear()
        assertEquals(0, history.size())
        assertFalse(history.input("x").contains(InputItem.UserText("q3")))
        assertEquals(4, LiveHistory(maxItems = 4).also { h ->
            h.sync("id")
            repeat(3) { i -> h.commit("q$i", "a$i") }
        }.size())
    }

    @Test fun liveChatSyncAndClearRouteToTheHistory() {
        val history = LiveHistory()
        val chat = LiveChat(history)
        chat.sync("a")
        history.commit("hello", "hi")
        assertTrue(history.size() > 0)
        chat.sync("b")
        assertEquals(0, history.size())
        chat.clear()
        assertEquals(0, history.size())
    }
}
