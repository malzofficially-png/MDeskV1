package com.phoneuse.live

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.PowerManager
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import kotlinx.coroutines.*
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One owner per recording. All opens, blocking reads and DSP run off the main thread.
 * Only a complete final result is a user turn. An empty result is never filled from a partial. */
internal class LiveAudio(
    private val c: Context,
    private val lang: String,
    private val systemEngine: Boolean,
    private val level: (Float) -> Unit,
    private val partial: (String) -> Unit,
    private val ready: () -> Unit,
    private val processing: () -> Unit,
) {
    private val audio = c.getSystemService(AudioManager::class.java)
    private val power = c.getSystemService(PowerManager::class.java)

    private fun checkAudio() {
        if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            throw LiveProblem("Benarkan mikrofon dalam tetapan Android.")
        if (audio.isMicrophoneMute) throw LiveProblem("Mikrofon sistem dimatikan.")
        if (audio.mode in listOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_RINGTONE))
            throw LiveProblem("Panggilan aktif. Sambung selepas panggilan.")
    }

    @SuppressLint("MissingPermission")
    private suspend fun capture(block: suspend (AudioRecord) -> Unit) = withContext(Dispatchers.IO) {
        checkAudio()
        val min = AudioRecord.getMinBufferSize(VoiceGate.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw LiveProblem("Rakaman 16 kHz tidak tersedia. Cuba mod Ketuk.")
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, VoiceGate.RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, VoiceGate.RATE * 2))
        try {
            if (rec.state != AudioRecord.STATE_INITIALIZED) throw LiveProblem("Mikrofon tidak tersedia.")
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw LiveProblem("Mikrofon sedang digunakan.")
            block(rec)
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
    }

    private var ticks = 0
    private suspend fun read(rec: AudioRecord, frame: ShortArray, gate: VoiceGate): Boolean {
        var pos = 0
        while (pos < frame.size) {
            currentCoroutineContext().ensureActive()
            val n = rec.read(frame, pos, frame.size - pos, AudioRecord.READ_BLOCKING)
            if (n <= 0) throw LiveProblem("Rakaman terputus. Semak akses mic.")
            pos += n
        }
        if (++ticks % 25 == 0) {
            checkAudio()
            if (rec.activeRecordingConfiguration?.isClientSilenced == true)
                throw LiveProblem("Aplikasi lain mengambil alih mic.")
        }
        val edge = gate.push(frame)
        if (ticks % 4 == 0 && power.isInteractive) withContext(Dispatchers.Main.immediate) { level(gate.level()) }
        return edge
    }

    /** Wait for a short isolated phrase. Unmatched samples never reach the speech engine. */
    suspend fun keyword(profile: Array<FloatArray>?, threshold: Double): FloatArray {
        var matched = FloatArray(0)
        capture { rec ->
            val frame = ShortArray(VoiceGate.BLOCK)
            val clip = ShortArray(145 * VoiceGate.BLOCK)
            while (true) {
                val gate = VoiceGate(300)
                while (!read(rec, frame, gate)) { /* blocking 20 ms reads */ }
                val start = gate.lead()
                start.copyInto(clip)
                var length = start.size
                var tooLong = false
                while (!gate.done()) {
                    read(rec, frame, gate)
                    if (length + frame.size <= clip.size) {
                        frame.copyInto(clip, length)
                        length += frame.size
                    } else tooLong = true
                }
                if (tooLong) continue
                val vector = VoiceGate.features(clip.copyOf(length))
                if (vector.isNotEmpty() && (profile == null || VoiceGate.matches(vector, profile, threshold))) {
                    matched = vector
                    break
                }
            }
        }
        return matched
    }

    suspend fun continuous(silence: Int, idleMs: Long?): String? {
        if (Build.VERSION.SDK_INT < 33) throw LiveProblem("Gunakan Hey Malz atau Ketuk pada Android ini.")
        var text: String? = null
        capture { rec ->
            val gate = VoiceGate(silence)
            val frame = ShortArray(VoiceGate.BLOCK)
            val start = SystemClock.elapsedRealtime()
            while (!read(rec, frame, gate)) {
                if (idleMs != null && SystemClock.elapsedRealtime() - start >= idleMs) return@capture
            }
            val pipe = ParcelFileDescriptor.createPipe()
            try {
                withContext(Dispatchers.Main.immediate) {
                    ready()
                    text = recognize(pipe[0]) {
                        withContext(Dispatchers.IO) {
                            val out = pipe[1].fileDescriptor
                            val buf = ByteBuffer.allocate(VoiceGate.BLOCK * 2 * 16).order(ByteOrder.LITTLE_ENDIAN)
                            write(out, gate.lead(), buf)
                            while (!gate.done()) {
                                read(rec, frame, gate)
                                write(out, frame, buf)
                            }
                            runCatching { rec.stop() }
                            pipe[1].close()
                        }
                        processing()
                    }
                }
            } finally {
                pipe.forEach { runCatching { it.close() } }
            }
        }
        return text
    }

    /** Each write is smaller than PIPE_BUF. A recognizer ignoring injected audio cannot trap cancellation. */
    private suspend fun write(fd: FileDescriptor, pcm: ShortArray, buf: ByteBuffer) {
        buf.clear()
        buf.asShortBuffer().put(pcm)
        val poll = StructPollfd().apply { this.fd = fd; events = OsConstants.POLLOUT.toShort() }
        var offset = 0
        val deadline = SystemClock.elapsedRealtime() + 1800
        while (offset < pcm.size * 2) {
            currentCoroutineContext().ensureActive()
            if (SystemClock.elapsedRealtime() >= deadline)
                throw LiveProblem("Enjin tidak membaca audio Live. Cuba Hey Malz atau Ketuk.")
            if (Os.poll(arrayOf(poll), 80) == 0) continue
            if ((poll.revents.toInt() and OsConstants.POLLOUT) == 0) throw LiveProblem("Saluran mic terputus.")
            offset += Os.write(fd, buf.array(), offset, minOf(640, pcm.size * 2 - offset))
        }
    }

    suspend fun once(): String = recognize(null, null)

    private suspend fun recognize(input: ParcelFileDescriptor?, feed: (suspend () -> Unit)?): String = coroutineScope {
        checkAudio()
        val engine = when {
            !systemEngine && Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c) ->
                SpeechRecognizer.createOnDeviceSpeechRecognizer(c)
            systemEngine && SpeechRecognizer.isRecognitionAvailable(c) -> SpeechRecognizer.createSpeechRecognizer(c)
            else -> throw LiveProblem("Enjin tempatan tiada. Pasang pek bahasa atau pilih enjin sistem.")
        }
        val done = CompletableDeferred<String>()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, !systemEngine)
        if (Build.VERSION.SDK_INT >= 33 && input != null) {
            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, input)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, VoiceGate.RATE)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        }
        fun result(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
        val owner = currentCoroutineContext().job
        try {
            engine.setRecognitionListener(object : RecognitionListener {
                private fun valid() = owner.isActive && !done.isCompleted
                override fun onReadyForSpeech(params: Bundle?) { if (valid() && input == null) ready() }
                override fun onBeginningOfSpeech() = Unit
                override fun onEndOfSpeech() { if (valid()) processing() }
                override fun onRmsChanged(rmsdB: Float) { if (valid() && input == null) level(((rmsdB + 2f)/12f).coerceIn(0f,1f)) }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                override fun onPartialResults(partialResults: Bundle?) {
                    if (valid()) result(partialResults).takeIf { it.isNotBlank() }?.let(partial)
                }
                override fun onResults(results: Bundle?) { done.complete(result(results)) }
                override fun onError(error: Int) {
                    when(error) {
                        6, 7 -> done.complete("")
                        1, 2 -> done.completeExceptionally(LiveProblem("Tiada sambungan untuk suara."))
                        12, 13 -> done.completeExceptionally(LiveProblem("Pek bahasa $lang tiada. Tukar bahasa atau enjin."))
                        else -> done.completeExceptionally(LiveProblem("Enjin suara gagal ($error). Cuba mod Ketuk atau enjin lain."))
                    }
                }
            })
            engine.startListening(intent)
            val writer = feed?.let { launch { it() } }
            try {
                withTimeoutOrNull(40_000) { done.await() }
                    ?: throw LiveProblem("Enjin suara tamat masa. Cuba mod Ketuk.")
            } finally {
                writer?.cancel()
            }
        } finally {
            done.cancel()
            runCatching { engine.cancel() }
            engine.destroy()
        }
    }
}
