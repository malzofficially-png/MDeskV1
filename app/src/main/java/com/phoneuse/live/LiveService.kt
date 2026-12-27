package com.phoneuse.live

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.phoneuse.R
import com.phoneuse.app.AppGraph
import com.phoneuse.app.ReadAloud
import com.phoneuse.overlay.LiveBubble
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs by lazy { LivePrefs(this) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val lock by lazy { getSystemService(KeyguardManager::class.java) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val cpu by lazy {
        power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MDeskV1:MalzListen").apply { setReferenceCounted(false) }
    }
    private val chat = LiveChat()
    private val state get() = Live.state.value
    private var task: Job? = null
    private var session = 0L
    private var mode = Mode.TAP
    private var systemEngine = false
    private var wakeOnly = false
    private var registered = false
    private var stopped = false
    private var reader: TextToSpeech? = null
    private var screenOff = false
    private var failures = 0
    private val owner = Mutex()
    private var wakeUntil = 0L
    private fun locked() = screenOff || !power.isInteractive || lock.isKeyguardLocked

    override fun onBind(intent: Intent?) = null

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            screenOff = i.action == Intent.ACTION_SCREEN_OFF
            if (!state.active || state.paused) return
            if (locked()) {
                if (mode == Mode.TRAIN) finishSession("Latihan dibatalkan.") else restart()
            } else if (state.phase == Phase.LOCKED) {
                val triggered = SystemClock.elapsedRealtime() < wakeUntil
                wakeUntil = 0L
                restart(tap = triggered)
            }
        }
    }

    private val routes = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (removed.any { it.type in setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, 26, 27) })
                pause("Peranti audio terputus.")
        }
    }

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "MDeskV1 · Live", NotificationManager.IMPORTANCE_LOW))
        Live.service = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (stopped || intent == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        when (intent.action) {
            START -> {
                try {
                    startForeground(NOTICE, notice("Membuka sesi"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                    if (!registered) {
                        registerReceiver(screen, IntentFilter().apply {
                            addAction(Intent.ACTION_SCREEN_OFF)
                            addAction(Intent.ACTION_SCREEN_ON)
                            addAction(Intent.ACTION_USER_PRESENT)
                        })
                        registered = true
                        audio.registerAudioDeviceCallback(routes, Handler(Looper.getMainLooper()))
                        scope.launch {
                            AppGraph.runner.running.collect { running ->
                                if (running && state.active && !state.paused) pause("Tugasan MDeskV1 sedang berjalan.")
                            }
                        }
                    }
                    mode = if (intent.getBooleanExtra(TRAIN, false)) Mode.TRAIN else prefs.mode
                    systemEngine = intent.getBooleanExtra(SYSTEM, false)
                    screenOff = !power.isInteractive
                    failures = 0
                    wakeOnly = false
                    wakeUntil = 0L
                    ReadAloud.stop()
                    LiveBubble.attach()
                    restart()
                } catch (_: RuntimeException) {
                    finishSession("Android tidak membenarkan sesi mic. Semak izin dan buka semula MDeskV1 Live.")
                }
            }
            PAUSE -> if (state.active) pause() else stopSelf()
            STOP -> finishSession()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun publish(s: LiveState) {
        if (stopped) return
        val previous = state
        Live.state.value = s
        if (previous.phase != s.phase || previous.note != s.note)
            runCatching { notifications.notify(NOTICE, notice(s.note.ifBlank { s.phase.label })) }
    }

    private fun phase(p: Phase, note: String = "") = publish(state.copy(phase=p, note=note, level=0f, micActive=false))
    private fun mic(): LiveAudio {
        val token = session
        return LiveAudio(this, prefs.language, systemEngine,
            level = { if (session == token && !screenOff && state.phase != Phase.LOCKED) publish(state.copy(level=it)) },
            partial = { if (session == token) publish(state.copy(question=it)) },
            ready = { if (session == token) publish(state.copy(phase=Phase.LISTEN, note="", question="", serial=state.serial+1)) },
            processing = { if (session == token) phase(Phase.WAIT) })
    }

    /** Every transition joins the old audio owner before opening a new recorder. */
    private fun restart(tap: Boolean = false) {
        if (stopped) return
        val token = ++session
        val previous = task
        previous?.cancel()
        reader?.stop()
        phase(if (locked()) Phase.LOCKED else Phase.READY)
        task = scope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            if (token != session) return@launch
            try {
                // A paused/changed account, key or server never carries the earlier provider's conversation.
                runCatching { AppGraph.runner.resolveBackend()?.identity() }.getOrNull()?.let(chat::sync)
                if (AppGraph.runner.running.value) throw LiveProblem("Tunggu tugasan MDeskV1 selesai.")
                if (locked()) {
                    phase(Phase.LOCKED, "Buka kunci untuk berbual")
                    // No background uploads or phone actions on the lock screen.
                    if (mode == Mode.WAKE || wakeOnly) {
                        val profile = prefs.profile() ?: return@launch
                        listening {
                            while (isActive) {
                                mic().keyword(profile, prefs.threshold / 100.0)
                                wakeUntil = SystemClock.elapsedRealtime() + 15_000L
                                phase(Phase.LOCKED, "Hey Malz dikesan · Buka kunci untuk berbual")
                                delay(600)
                            }
                        }
                    }
                    return@launch
                }
                if (mode == Mode.TRAIN) {
                    train()
                    return@launch
                }
                var manual = tap
                while (isActive && token == session && !locked()) {
                    val engine = mic()
                    val text = when {
                        manual -> {
                            phase(Phase.READY, "Membuka mic…")
                            listening { engine.once() }
                        }
                        mode == Mode.TAP -> {
                            phase(Phase.READY, "Ketuk Cakap untuk mula")
                            return@launch
                        }
                        mode == Mode.WAKE || wakeOnly -> {
                            val profile = prefs.profile() ?: throw LiveProblem("Latih Hey Malz tiga kali dahulu.")
                            phase(Phase.WAKE)
                            listening { engine.keyword(profile, prefs.threshold / 100.0) }
                            if (locked()) return@launch
                            phase(Phase.READY, "Membuka mic…")
                            listening { engine.once() }
                        }
                        else -> {
                            phase(Phase.READY, "Sembang berterusan")
                            val timeout = prefs.returnToWake && prefs.profile() != null
                            listening { engine.continuous(prefs.silence, if (timeout) 60_000L else null) }
                        }
                    }
                    manual = false
                    ensureActive()
                    if (locked()) return@launch
                    if (text == null) { wakeOnly = true; continue }
                    if (text.isBlank()) {
                        if (++failures >= 3) throw LiveProblem("Tiada transkrip muktamad. Cuba Ketuk atau tukar enjin.")
                        phase(Phase.READY, "Tak jelas, cuba lagi")
                        delay(900)
                        continue
                    }
                    failures = 0
                    wakeOnly = false
                    publish(state.copy(phase=Phase.THINK, note="", question=text, answer="", level=0f, latencyMs=null))
                    val answer = chat.answer(text, prefs.language,
                        show = { chunk, ms ->
                            if (token == session && !locked()) publish(state.copy(phase=Phase.STREAM, answer=chunk, latencyMs=ms))
                        },
                        onRetry = { attempt ->
                            if (token == session && !locked()) publish(Live.state.value.copy(
                                phase = Phase.WAIT,
                                note = if (attempt == 0) "Sambungan terganggu · menyambung semula…" else "Masih cuba menyambung…",
                                answer = "",
                                question = text,
                                level = 0f,
                            ))
                        },
                    )
                    if (prefs.read && !locked()) {
                        phase(Phase.SPEAK)
                        try {
                            speak(answer)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // A missing TTS voice must not kill the voice session: show the note and keep listening.
                            if (token == session && !locked()) {
                                val detail = (e as? LiveProblem)?.detail ?: "Suara TTS tidak tersedia."
                                publish(state.copy(note = "$detail Terus mendengar."))
                                delay(450)
                            }
                        }
                        delay(200)
                    }
                    delay(140)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == session) {
                    val detail = when (e) {
                        is LiveProblem -> e.detail
                        is java.io.IOException -> "Sambungan terputus. Semak internet dan enjin suara."
                        is com.phoneuse.model.ModelException -> "Model gagal menjawab. Semak sambungan, akaun dan had penggunaan."
                        else -> "Sesi terganggu (${e.javaClass.simpleName}). Cuba mod Ketuk."
                    }
                    if (mode == Mode.TRAIN) finishSession(detail) else phase(Phase.ERROR, detail)
                }
            }
        }.also { it.start() }
    }

    private suspend fun <T> listening(block: suspend () -> T): T = owner.withLock {
        captureWithLock(block)
    }

    private suspend fun <T> captureWithLock(block: suspend () -> T): T = coroutineScope {
        val mySession = session
        if (!stopped && mySession == session) publish(Live.state.value.copy(micActive = true))
        // Renew a bounded lock only while actually capturing audio. Pause and Stop cancel the owner.
        val renewal = launch {
            while (isActive) {
                if (cpu.isHeld) cpu.release()
                cpu.acquire(10 * 60_000L)
                delay(9 * 60_000L)
            }
        }
        val monitor = launch {
            while (isActive) {
                delay(650)
                if (audio.mode in listOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_RINGTONE))
                    throw LiveProblem("Panggilan aktif. Sambung selepas panggilan.")
                if (audio.isMicrophoneMute) throw LiveProblem("Mikrofon sistem dimatikan.")
            }
        }
        try { block() } finally {
            monitor.cancel()
            renewal.cancel()
            if (cpu.isHeld) cpu.release()
            if (!stopped && mySession == session) publish(Live.state.value.copy(micActive = false, level = 0f))
        }
    }

    private suspend fun train() {
        val samples = mutableListOf<FloatArray>()
        repeat(3) { n ->
            phase(Phase.TRAIN, "Sebut “Hey Malz” sekali · ${n+1}/3")
            val sample = withTimeoutOrNull(15_000) { listening { mic().keyword(null, 0.0) } }
                ?: throw LiveProblem("Suara tak jelas. Cuba latihan lagi di tempat senyap.")
            if (samples.isNotEmpty() && samples.none { VoiceGate.distance(it, sample) <= minOf(.50, prefs.threshold / 100.0 + .06) })
                throw LiveProblem("Sebutan berbeza. Ulang latihan dengan nada yang sama.")
            samples += sample
            phase(Phase.TRAIN, "Diterima · ${n+1}/3")
            delay(800)
        }
        prefs.save(samples)
        prefs.mode = Mode.WAKE
        finishSession("Latihan selesai. Pilih Mulakan Live.")
    }

    private suspend fun speak(answer: String) {
        val init = CompletableDeferred<Boolean>()
        val done = CompletableDeferred<Boolean>()
        val tts = TextToSpeech(applicationContext) { init.complete(it == TextToSpeech.SUCCESS) }
        reader = tts
        try {
            if (withTimeoutOrNull(5000) { init.await() } != true)
                throw LiveProblem("Suara TTS tiada. Matikan bacaan atau pasang pek bahasa.")
            // Malay TTS packs are optional on many phones; fall back to Indonesian (close) then English.
            val wanted = Locale.forLanguageTag(prefs.language)
            val fallbacks = listOf(wanted, Locale.forLanguageTag("id-ID"), Locale.US, Locale.getDefault())
                .distinctBy { it.toLanguageTag() }
            if (fallbacks.none { tts.setLanguage(it) >= TextToSpeech.LANG_AVAILABLE })
                throw LiveProblem("Suara TTS tiada untuk bahasa ini.")
            val parts = ReadAloud.plain(answer).chunked(TextToSpeech.getMaxSpeechInputLength() - 1)
            if (parts.isEmpty()) return
            val last = parts.lastIndex.toString()
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) { if (utteranceId == last) done.complete(true) }
                @Deprecated("Legacy callback")
                override fun onError(utteranceId: String?) { done.complete(false) }
                override fun onError(utteranceId: String?, errorCode: Int) { done.complete(false) }
            })
            parts.forEachIndexed { i, part ->
                if (tts.speak(part, TextToSpeech.QUEUE_ADD, null, i.toString()) == TextToSpeech.ERROR) done.complete(false)
            }
            if (withTimeoutOrNull(240_000) { done.await() } != true) throw LiveProblem("Bacaan terhenti. Semak enjin TTS.")
        } finally {
            tts.stop()
            tts.shutdown()
            reader = null
        }
    }

    internal fun pauseForManual() {
        if (state.active && !state.paused) pause("Mic digunakan untuk input manual.")
    }

    internal fun pause(reason: String = "Tekan Sambung apabila bersedia") {
        if (stopped || !state.active) return
        if (mode == Mode.TRAIN) { finishSession("Latihan dibatalkan."); return }
        wakeUntil = 0L
        session++
        task?.cancel()
        reader?.stop()
        phase(Phase.PAUSED, reason)
    }

    internal fun talk() {
        if (!state.active || state.paused || locked() || mode == Mode.TRAIN) return
        if (state.responds) {
            val wasSpeaking = state.phase == Phase.SPEAK
            restart(tap = wasSpeaking)
            return
        }
        restart(tap = true)
    }

    internal fun finishSession(note: String = "") {
        if (stopped) return
        stopped = true
        ++session
        task?.cancel()
        reader?.stop()
        chat.clear()
        Live.state.value = LiveState(note=note)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notice(line: String): Notification {
        val options = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 11, Intent(this, LiveActivity::class.java), options)
        fun control(action: String, id: Int) = PendingIntent.getService(this, id,
            Intent(this, LiveService::class.java).setAction(action), options)
        fun button(label: String, pi: PendingIntent) = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_widget_mic), label, pi).build()
        val micActive = state.micShown
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_malz)
            .setContentTitle("MDeskV1 · Live")
            .setContentText((if (micActive) "Mic aktif · " else "") + line)
            .setOnlyAlertOnce(true).setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setForegroundServiceBehaviorCompat()
            .setContentIntent(open)
            .addAction(if (state.paused) button("Buka untuk sambung", open) else button("Jeda", control(PAUSE, 12)))
            .addAction(button("Henti", control(STOP, 13))).build()
    }

    private fun Notification.Builder.setForegroundServiceBehaviorCompat(): Notification.Builder = apply {
        if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
    }

    override fun onDestroy() {
        if (registered) {
            runCatching { unregisterReceiver(screen) }
            audio.unregisterAudioDeviceCallback(routes)
        }
        if (Live.service === this) {
            Live.state.value = if (stopped) state else LiveState()
            Live.service = null
        }
        scope.cancel()
        if (cpu.isHeld) cpu.release()
        chat.clear()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "malz_live_v2"
        private const val NOTICE = 48271
        internal const val START = "com.phoneuse.live.START"
        internal const val TRAIN = "training"
        internal const val SYSTEM = "system_engine"
        private const val PAUSE = "com.phoneuse.live.PAUSE"
        private const val STOP = "com.phoneuse.live.STOP"
    }
}
