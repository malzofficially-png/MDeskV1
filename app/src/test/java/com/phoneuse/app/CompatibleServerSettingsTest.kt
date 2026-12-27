package com.phoneuse.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import com.phoneuse.security.SecretBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for the compatible server/key binding (fix 1) and stale automatic model choices (fix 12). */
class CompatibleServerSettingsTest {
    private class MemoryPrefs : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val lock = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            lock.withLock { transform(state.value).also { state.value = it } }
    }

    private class FakeBox : SecretBox {
        var failSeal = false
        override fun seal(plain: String): String {
            if (failSeal) throw IllegalStateException("keystore unavailable")
            return "sealed:" + plain.reversed()
        }
        override fun open(sealed: String): String? =
            if (sealed.startsWith("sealed:")) sealed.removePrefix("sealed:").reversed() else null
    }

    private val prefs = MemoryPrefs()
    private val box = FakeBox()
    private val settings = SettingsStore(prefs, box)

    @Test fun serverAndKeyAreStoredTogetherAndNeverInPlaintext() = runBlocking {
        settings.setAuthMode(AuthMode.COMPATIBLE)
        settings.saveCompatibleServer("https://a.example/v1/", "fake-key-a")
        assertEquals("https://a.example/v1/", settings.compatibleBaseUrl.first())
        assertEquals("fake-key-a", settings.providerKey(AuthMode.COMPATIBLE).first())
        val stored = prefs.data.first().asMap().values.map { it.toString() }
        assertTrue(stored.isNotEmpty())
        assertTrue(stored.none { it.contains("fake-key-a") })
    }

    @Test fun changingServerDropsTheOldKeyAndOldModelChoices() = runBlocking {
        settings.setAuthMode(AuthMode.COMPATIBLE)
        settings.saveCompatibleServer("https://a.example/v1/", "fake-key-a")
        settings.setModel("manual-a")
        assertEquals("manual-a", settings.model.first())

        settings.saveCompatibleServer("https://b.example/v1/", "")
        assertEquals("https://b.example/v1/", settings.compatibleBaseUrl.first())
        assertEquals("", settings.providerKey(AuthMode.COMPATIBLE).first())
        assertEquals("", settings.model.first())

        // setCompatibleBaseUrl is the keyless path: same address is a no-op, another address clears the key.
        settings.saveCompatibleServer("https://b.example/v1/", "fake-key-b")
        settings.setCompatibleBaseUrl("https://b.example/v1/")
        assertEquals("fake-key-b", settings.providerKey(AuthMode.COMPATIBLE).first())
        settings.setCompatibleBaseUrl("https://c.example/v1/")
        assertEquals("https://c.example/v1/", settings.compatibleBaseUrl.first())
        assertEquals("", settings.providerKey(AuthMode.COMPATIBLE).first())
    }

    @Test fun aSealFailureLeavesThePreviousServerKeyAndModelUntouched() = runBlocking {
        settings.setAuthMode(AuthMode.COMPATIBLE)
        settings.saveCompatibleServer("https://a.example/v1/", "fake-key-a")
        settings.setModel("manual-a")
        box.failSeal = true
        assertThrows(IllegalStateException::class.java) {
            runBlocking { settings.saveCompatibleServer("https://b.example/v1/", "fake-key-b") }
        }
        assertEquals("https://a.example/v1/", settings.compatibleBaseUrl.first())
        assertEquals("fake-key-a", settings.providerKey(AuthMode.COMPATIBLE).first())
        assertEquals("manual-a", settings.model.first())

        box.failSeal = false
        settings.saveCompatibleServer("https://b.example/v1/", "fake-key-b")
        assertEquals("https://b.example/v1/", settings.compatibleBaseUrl.first())
        assertEquals("fake-key-b", settings.providerKey(AuthMode.COMPATIBLE).first())
        assertEquals("", settings.model.first())
    }

    @Test fun theCompatibleFormClearsItsKeyOnEveryDestinationChange() {
        val loaded = CompatibleServerForm.load("https://a.example/v1/", "fake-key-a")
        assertEquals("https://a.example/v1/", loaded.urlText)
        assertEquals("fake-key-a", loaded.keyText)

        // Same address keeps the currently edited key (typing/backspacing keeps it); a different address clears it.
        assertEquals("fake-key-a", loaded.changeUrl("https://a.example/v1/").keyText)
        val changed = loaded.changeUrl("https://b.example/v1/")
        assertEquals("https://b.example/v1/", changed.urlText)
        assertEquals("", changed.keyText)
        val withBKey = changed.changeKey("fake-key-b")
        val backToA = withBKey.changeUrl("https://a.example/v1/")
        assertEquals("", backToA.keyText)

        // Rotation: only the address draft survives, and the key returns only when it still is the saved server.
        val rotatedOther = CompatibleServerForm.load("https://a.example/v1/", "fake-key-a", "https://b.example/v1/")
        assertEquals("https://b.example/v1/", rotatedOther.urlText)
        assertEquals("", rotatedOther.keyText)
        val rotatedSame = CompatibleServerForm.load("https://a.example/v1/", "fake-key-a", "https://a.example/v1/")
        assertEquals("fake-key-a", rotatedSame.keyText)

        val accepted = changed.changeKey("fake-key-b").accepted("https://b.example/v1/")
        assertTrue(accepted.saved)
        assertEquals("fake-key-b", accepted.keyText)
        assertEquals("https://b.example/v1/", accepted.savedBaseUrl)
    }

    @Test fun aValidEmptyListClearsStaleAutomaticChoicesButKeepsManualIds() = runBlocking {
        settings.setAuthMode(AuthMode.COMPATIBLE)
        assertEquals("", settings.model.first())
        settings.rememberListedModels(AuthMode.COMPATIBLE, listOf("only-one"))
        assertEquals("only-one", settings.model.first())
        assertTrue(settings.modelAuto.first())
        assertEquals("only-one", prefs.data.first()[ModelProviders.autoPref(AuthMode.COMPATIBLE)])

        // The server later returns a valid empty list: the automatic pick is stale and must go.
        settings.rememberListedModels(AuthMode.COMPATIBLE, emptyList())
        assertEquals("", settings.model.first())
        assertNull(prefs.data.first()[ModelProviders.autoPref(AuthMode.COMPATIBLE)])

        // A manual model id is never removed by a list refresh, empty or not.
        settings.setModel("manual-id")
        settings.rememberListedModels(AuthMode.COMPATIBLE, listOf("only-one"))
        assertEquals("manual-id", settings.model.first())
        settings.rememberListedModels(AuthMode.COMPATIBLE, emptyList())
        assertEquals("manual-id", settings.model.first())
        assertNull(prefs.data.first()[ModelProviders.autoPref(AuthMode.COMPATIBLE)])
        assertFalse(settings.modelAuto.first())
    }

    @Test fun openAiAutomaticChoicesAlsoClearOnAValidEmptyList() = runBlocking {
        settings.setAuthMode(AuthMode.API_KEY)
        settings.rememberListedModels(AuthMode.API_KEY, listOf("gpt-6.2-terra", "gpt-7-luna"))
        assertEquals("gpt-6.2-terra", settings.model.first())
        assertEquals("gpt-7-luna", settings.lightModel.first())
        settings.rememberListedModels(AuthMode.API_KEY, emptyList())
        assertEquals(SettingsStore.DEFAULT_MODEL, settings.model.first())
        assertEquals(SettingsStore.ROUTINE_LIGHT_MODEL, settings.lightModel.first())
        assertNull(prefs.data.first()[ModelProviders.autoPref(AuthMode.API_KEY)])
        assertNull(prefs.data.first()[ModelProviders.autoLightPref(AuthMode.API_KEY)])
    }
}
