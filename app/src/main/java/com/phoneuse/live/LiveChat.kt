package com.phoneuse.live

import android.os.SystemClock
import com.phoneuse.agent.ModelRetry
import com.phoneuse.app.AppGraph
import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelException
import com.phoneuse.model.ModelOptions
import com.phoneuse.model.WebSearch
import com.phoneuse.usage.RequestKind
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import java.util.concurrent.atomic.AtomicLong

/** The last six exchanges of one provider identity; syncing a different identity drops the old context. */
internal class LiveHistory(private val maxItems: Int = 12) {
    private val items = mutableListOf<InputItem>()
    private var owner: String? = null

    @Synchronized fun sync(identity: String?) {
        if (owner != identity) {
            items.clear()
            owner = identity
        }
    }

    @Synchronized fun input(question: String): List<InputItem> = items.toList() + InputItem.UserText(question)

    @Synchronized fun commit(question: String, answer: String) {
        items += InputItem.UserText(question)
        items += InputItem.AssistantText(answer.take(4800))
        while (items.size > maxItems) items.removeAt(0)
    }

    @Synchronized fun clear() {
        items.clear()
        owner = null
    }

    @Synchronized fun size(): Int = items.size
}

/** A voice turn never executes tools. Keep only the last six exchanges in RAM, cleared at Stop or provider change. */
internal class LiveChat(private val history: LiveHistory = LiveHistory()) {
    private val turn = LiveTurn()
    fun clear() { history.clear(); turn.cancel() }
    fun sync(identity: String?) = history.sync(identity)

    suspend fun answer(
        question: String,
        lang: String,
        show: (String, Long) -> Unit,
        onRetry: (Int) -> Unit = {},
    ): String = coroutineScope {
        val began = SystemClock.elapsedRealtime()
        val changed = Channel<Unit>(Channel.CONFLATED)
        val keyInFlight = AtomicLong(0)
        val response = async<String>(Dispatchers.IO) {
            val backend = AppGraph.runner.resolveBackend() ?: throw LiveProblem("Log masuk atau tetapkan model dalam MDeskV1 dahulu.")
            val identity = runCatching { backend.identity() }.getOrNull()
            history.sync(identity)
            val input = history.input(question)
            val settings = AppGraph.settings
            val options = ModelOptions(settings.model.first(), settings.fastMode.first(),
                settings.reasoningEffort.first().name.lowercase(), webSearch = false)
            val model = backend.client(options, AppGraph.http)
            val instructions = "You are MALZ, a live voice assistant. Respond naturally and concisely in the user's language (default $lang). " +
                "You have only this conversation. Do not claim to see or operate the screen. Use short paragraphs."
            var attempt = 0
            while (true) {
                ensureActive()
                val key = turn.begin()
                keyInFlight.set(key)
                val raw = StringBuffer()
                try {
                    val result = model.next(
                        instructions = instructions,
                        input = input, tools = emptyList(), onTextDelta = { part ->
                            synchronized(raw) {
                                if (turn.update(key, raw.append(part).toString())) changed.trySend(Unit)
                            }
                        },
                    )
                    turn.finish(key, result.text)
                    val answer = WebSearch.stripMarks(turn.text()).trim()
                    if (answer.isEmpty()) throw LiveProblem("Jawapan kosong. Semak model yang dipilih.")
                    runCatching { AppGraph.usage.record(RequestKind.CHAT, inputTokens = result.usage?.inputTokens ?: 0,
                        outputTokens = result.usage?.outputTokens ?: 0) }
                    return@async answer
                } catch (e: ModelException) {
                    ensureActive()
                    // Network drops, 429 and 5xx recover automatically using the same retry policy as chat.
                    if (!ModelRetry.shouldRetry(e, attempt)) throw e
                    onRetry(attempt)
                    delay(ModelRetry.delayMs(e, attempt))
                    attempt++
                }
            }
            throw IllegalStateException("unreachable")
        }
        var first: Long? = null
        val pump = launch {
            for (signal in changed) {
                val chunk = WebSearch.stripMarks(turn.text())
                if (chunk.isNotBlank()) {
                    val ms = first ?: (SystemClock.elapsedRealtime() - began).also { first = it }
                    show(chunk, ms)
                    delay(40)
                }
            }
        }
        try {
            val full = response.await()
            pump.cancelAndJoin()
            ensureActive()
            show(full, first ?: (SystemClock.elapsedRealtime() - began))
            history.commit(question, full)
            full
        } finally {
            changed.close()
            pump.cancel()
            turn.finish(keyInFlight.get(), null)
        }
    }
}
