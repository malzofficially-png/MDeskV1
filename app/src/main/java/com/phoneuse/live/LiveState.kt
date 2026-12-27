package com.phoneuse.live

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.ByteBuffer

internal enum class Mode { WAKE, CHAT, TAP, TRAIN }
internal enum class Phase(val label: String) {
    OFF("Live dimatikan"), READY("Sedia"), WAKE("Sebut Hey Malz"), TRAIN("Latihan"),
    LISTEN("Mendengar"), WAIT("Memproses suara"), THINK("Berfikir"), STREAM("Menjawab"),
    SPEAK("Membaca"), PAUSED("Dijeda"), ERROR("Perlu perhatian"), LOCKED("Skrin terkunci")
}

internal data class LiveState(
    val phase: Phase = Phase.OFF,
    val note: String = "",
    val question: String = "",
    val answer: String = "",
    val level: Float = 0f,
    val serial: Long = 0,
    val latencyMs: Long? = null,
    /** True only while the recorder / recognizer is actually open and listening (not merely READY). */
    val micActive: Boolean = false,
) {
    val active get() = phase != Phase.OFF
    val paused get() = phase == Phase.PAUSED || phase == Phase.ERROR
    /** The mic indicator reflects real capture, never a READY/PAUSED/OFF state. */
    val micShown get() = active && !paused && micActive
    val responds get() = when (phase) {
        Phase.WAIT, Phase.THINK, Phase.STREAM, Phase.SPEAK, Phase.LISTEN -> true
        else -> false
    }
}

internal object Live {
    val state = MutableStateFlow(LiveState())
    val panelVisible = MutableStateFlow(false)
    // Only the foreground service owns these callbacks. Never auto-start from the background.
    var service: LiveService? = null
    fun manualInput() { service?.pauseForManual() }
}

internal class LivePrefs(c: Context) {
    private val store = c.getSharedPreferences("malz_live_v2", Context.MODE_PRIVATE)
    var mode: Mode
        get() = Mode.valueOf(store.getString("mode", "TAP") ?: "TAP")
        set(v) { store.edit().putString("mode", v.name).apply() }
    var language: String
        get() = store.getString("lang", "ms-MY") ?: "ms-MY"
        set(v) { store.edit().putString("lang", v).apply() }
    var silence: Int
        get() = store.getInt("tail", 800)
        set(v) { store.edit().putInt("tail", v).apply() }
    var read: Boolean
        get() = store.getBoolean("read", false)
        set(v) { store.edit().putBoolean("read", v).apply() }
    var returnToWake: Boolean
        get() = store.getBoolean("timeout", false)
        set(v) { store.edit().putBoolean("timeout", v).apply() }
    var opacity: Int
        get() = store.getInt("opacity", 93)
        set(v) { store.edit().putInt("opacity", v).apply() }
    var size: Int
        get() = store.getInt("text", 16)
        set(v) { store.edit().putInt("text", v).apply() }
    var collapse: Int
        get() = store.getInt("fold", 15)
        set(v) { store.edit().putInt("fold", v).apply() }
    var reduced: Boolean
        get() = store.getBoolean("reduced", false)
        set(v) { store.edit().putBoolean("reduced", v).apply() }
    var threshold: Int
        get() = store.getInt("threshold", 38)
        set(v) { store.edit().putInt("threshold", v).apply() }

    fun save(samples: List<FloatArray>) {
        val tx = store.edit()
        for (i in 0..2) {
            val key = "sample$i"
            if (samples.isEmpty()) tx.remove(key) else {
                val buf = ByteBuffer.allocate(samples[i].size * 4)
                buf.asFloatBuffer().put(samples[i])
                tx.putString(key, Base64.encodeToString(buf.array(), Base64.NO_WRAP))
            }
        }
        tx.apply()
    }

    /** Settings "모든 데이터 지우기": removes the trained Hey Malz voice profile and Live settings. */
    fun clearProfile() {
        store.edit().clear().commit()
    }

    fun profile(): Array<FloatArray>? = runCatching {
        Array(3) { i ->
            val data = Base64.decode(requireNotNull(store.getString("sample$i", null)), Base64.NO_WRAP)
            require(data.size in 15 * VoiceGate.BANDS * 4..105 * VoiceGate.BANDS * 4)
            FloatArray(data.size/4).also { ByteBuffer.wrap(data).asFloatBuffer().get(it) }
        }
    }.getOrNull()
}

internal class LiveProblem(val detail: String) : Exception(detail)
