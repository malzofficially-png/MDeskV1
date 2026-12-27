package com.phoneuse.app

import com.phoneuse.auth.ApiKeyAuth
import com.phoneuse.model.ChatCompletionsClient
import com.phoneuse.model.credentialId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for the secret-free backend identity used to scope Live history (audit fix 2). */
class ModelIdentityTest {
    @Test fun credentialFingerprintIsStableOneWayAndDistinct() {
        val a = credentialId("fake-key-a")
        assertEquals(a, credentialId(" fake-key-a ".trim()))
        assertNotEquals(a, credentialId("fake-key-b"))
        assertFalse(a.contains("fake-key-a"))
        assertTrue(a.matches(Regex("[0-9a-f]{32}")))
    }

    @Test fun backendIdentityChangesWithCredentialOrServerWithoutRevealingIt() = runBlocking {
        val chatA = ModelBackend.Chat(AuthMode.COMPATIBLE, ChatCompletionsClient.Endpoint("https://a.example/v1/", "x"), "fake-key-a")
        val chatB = ModelBackend.Chat(AuthMode.COMPATIBLE, ChatCompletionsClient.Endpoint("https://b.example/v1/", "x"), "fake-key-a")
        val chatKeyB = ModelBackend.Chat(AuthMode.COMPATIBLE, ChatCompletionsClient.Endpoint("https://a.example/v1/", "x"), "fake-key-b")
        assertEquals(chatA.identity(), chatA.identity())
        assertNotEquals(chatA.identity(), chatB.identity())
        assertNotEquals(chatA.identity(), chatKeyB.identity())
        assertFalse(chatA.identity().contains("fake-key-a"))
        assertTrue(chatA.identity().contains("COMPATIBLE"))

        val openAiA = ModelBackend.OpenAi(AuthMode.API_KEY, ApiKeyAuth("fake-key-a"))
        val openAiB = ModelBackend.OpenAi(AuthMode.API_KEY, ApiKeyAuth("fake-key-b"))
        assertNotEquals(openAiA.identity(), openAiB.identity())
        assertFalse(openAiA.identity().contains("fake-key-a"))

        val claudeA = ModelBackend.Claude("fake-key-a")
        val claudeB = ModelBackend.Claude("fake-key-b")
        assertNotEquals(claudeA.identity(), claudeB.identity())
        assertFalse(claudeA.identity().contains("fake-key-a"))
    }
}
