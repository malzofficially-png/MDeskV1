package com.phoneuse.model

import com.phoneuse.i18n.tr

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.BufferedSource
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * An OpenAI-compatible Chat Completions backend: xAI (Grok), Google AI Studio (Gemini) and any server the user
 * enters ([com.phoneuse.app.AuthMode.COMPATIBLE]); a blank API key sends no Authorization header (local servers).
 * Streams text, function tools and images; no hosted web search ([ModelOptions.webSearch] and [ModelOptions.fast]
 * are ignored). Gemini's thought signatures ride on each call's [InputItem.FunctionCall.extra].
 */
class ChatCompletionsClient(
    private val endpoint: Endpoint,
    private val apiKey: String,
    private val options: ModelOptions,
    private val http: OkHttpClient,
) : ModelClient {

    /** [baseUrl] ends with a slash; `chat/completions` and `models` are relative to it. */
    data class Endpoint(val baseUrl: String, val unauthorizedMessage: String)

    private val json = Json { ignoreUnknownKeys = true }

    /** Which response each call came from, so a turn's calls go back as one assistant message. */
    private val callTurn = ConcurrentHashMap<String, Int>()
    private val turns = AtomicInteger()

    override suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
    ): ModelTurn {
        var effort = options.effort.takeIf { effortKey() !in noEffort }
        while (true) {
            try {
                return send(body(instructions, input, tools, effort), onTextDelta)
            } catch (e: ModelException) {
                // Some models take no reasoning_effort: drop it for the rest of the session and try again.
                if (e.status != 400 || effort == null || !rejectsEffort(e.message)) throw e
                noEffort += effortKey()
                effort = null
            }
        }
    }

    internal fun body(instructions: String, input: List<InputItem>, tools: List<ToolSpec>, effort: String?): String =
        buildJsonObject {
            put("model", options.model)
            put("messages", messages(instructions, input))
            if (tools.isNotEmpty()) put("tools", buildJsonArray { tools.forEach { add(it.toJson()) } })
            put("stream", true)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            effort?.let { put("reasoning_effort", it) }
        }.toString()

    private fun messages(instructions: String, input: List<InputItem>): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("role", "system")
            put("content", instructions)
        })
        val grouped = Conversation.group(input, keepReasoning = { false }) { turn, call ->
            val id = turn.calls.last().callId
            callTurn[id] != null && callTurn[id] == callTurn[call.callId]
        }
        for (message in grouped) {
            when (message) {
                is Conversation.Assistant -> add(assistant(message))
                is Conversation.User -> {
                    // Tool messages answer the calls first; images cannot go in them, so they follow as a user message.
                    for (r in message.results) {
                        add(buildJsonObject {
                            put("role", "tool")
                            put("tool_call_id", r.callId)
                            put("content", r.output)
                        })
                    }
                    if (message.parts.isNotEmpty()) add(user(message.parts))
                }
            }
        }
    }

    private fun assistant(message: Conversation.Assistant) = buildJsonObject {
        put("role", "assistant")
        val text = message.texts.joinToString("\n\n")
        if (text.isEmpty()) put("content", null as String?) else put("content", text)
        if (message.calls.isNotEmpty()) {
            put("tool_calls", buildJsonArray {
                for (call in message.calls) {
                    add(buildJsonObject {
                        put("id", call.callId)
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", call.name)
                            put("arguments", call.argumentsJson)
                        })
                        // Only Gemini's own data; another provider's (a Responses namespace) means nothing here.
                        call.extra?.takeIf { "google" in it }?.let { put("extra_content", it) }
                    })
                }
            })
        }
    }

    private fun user(parts: List<Conversation.Part>) = buildJsonObject {
        put("role", "user")
        put("content", buildJsonArray {
            for (part in parts) {
                add(when (part) {
                    is Conversation.Part.Text -> textPart(part.text)
                    is Conversation.Part.Context -> textPart(Conversation.context(part.text))
                    is Conversation.Part.Image -> buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject { put("url", "data:${part.image.mime};base64,${part.image.base64}") })
                    }
                })
            }
        })
    }

    private fun textPart(text: String) = buildJsonObject {
        put("type", "text")
        put("text", text)
    }

    private fun ToolSpec.toJson() = buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject {
            put("name", name)
            put("description", description)
            put("parameters", parameters)
        })
    }

    private fun effortKey() = endpoint.baseUrl + "|" + options.model

    private fun rejectsEffort(message: String?): Boolean =
        message != null && (message.contains("reasoning_effort", ignoreCase = true) ||
            message.contains("reasoning effort", ignoreCase = true) || message.contains("reasoningEffort", ignoreCase = true))

    private suspend fun send(body: String, onTextDelta: (String) -> Unit): ModelTurn {
        val request = Request.Builder()
            .url(endpoint.baseUrl + "chat/completions")
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        try {
            return withContext(Dispatchers.IO) { cancellable(request, onTextDelta) }
        } catch (e: ModelException) {
            if (e.status == 401 || e.status == 403) throw ModelException(
                e.status, keyRefused(e.status, e.message), retryAfterMs = e.retryAfterMs, code = e.code,
                afterOutput = e.afterOutput, retryable = e.retryable, failure = e.failure,
            )
            throw e
        }
    }

    /**
     * The key message with the provider's own reason, so a rejected key and a missing one read differently (#45).
     * The key itself is masked out of the reason, and a request that carried no key says so.
     */
    private fun keyRefused(status: Int, reason: String?): String {
        val key = apiKey.trim()
        val said = reason?.let { if (key.length >= 4) it.replace(key, "***") else it }?.trim().orEmpty()
        val head = if (key.isEmpty()) "HTTP $status, " + tr("no API key was sent", "API 키를 보내지 않았어요") else "HTTP $status"
        return endpoint.unauthorizedMessage + " (" + head + (if (said.isNotEmpty()) ": $said" else "") + ")"
    }

    private suspend fun cancellable(request: Request, onTextDelta: (String) -> Unit): ModelTurn = coroutineScope {
        val call = http.newCall(request)
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            stream(call, Accumulator(onTextDelta))
        } finally {
            watcher.cancel()
        }
    }

    /** Blocking; run on an IO dispatcher. Cancelling the coroutine cancels the HTTP call. */
    private suspend fun stream(call: Call, acc: Accumulator): ModelTurn {
        try {
            call.execute().use { response ->
                acc.firstByteNs = System.nanoTime()
                val contentType = response.header("Content-Type")
                if (!response.isSuccessful) {
                    val text = try { readBounded(response.body, ERROR_READ_LIMIT) } catch (e: IOException) { "" }
                    val html = isHtmlType(contentType) || looksLikeHtml(text)
                    val message = if (html) "The server returned an HTML page" else errorMessage(text)
                    throw ModelException(
                        response.code, message, retryable = !html, failure = if (html) ModelFailure.HTML_RESPONSE else null,
                    )
                }
                val source = response.body?.source() ?: throw ModelException(null, "stream ended early", failure = ModelFailure.STREAM_ENDED)
                // A 200 can still be a login page or proxy error: recognize HTML before the SSE parser sees it.
                if (isHtmlType(contentType) || looksLikeHtml(peekHead(source))) {
                    throw ModelException(
                        response.code, "The server returned an HTML page instead of an event stream",
                        retryable = false, failure = ModelFailure.HTML_RESPONSE,
                    )
                }
                val parser = SseParser()
                var done = false
                while (!done) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line()
                    val event = if (line == null) parser.feed("") else parser.feed(line)
                    if (event != null) done = acc.chunk(event.data)
                    if (line == null) break
                }
                if (!acc.finished) throw ModelException(null, "stream ended early", failure = ModelFailure.STREAM_ENDED)
                return acc.turn()
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive() // a cancelled call surfaces as IOException
            throw ModelException(null, "Network error: ${e.message}", failure = ModelFailure.NETWORK)
        }
    }

    private fun errorMessage(body: String): String {
        val parsed = runCatching { json.parseToJsonElement(body) }.getOrNull()
        // Google answers with a list of errors, xAI and OpenAI with one object.
        val root = (parsed as? JsonArray)?.firstOrNull() as? JsonObject ?: parsed as? JsonObject
        val error = root?.get("error")
        val message = (error as? JsonObject)?.string("message") ?: (error as? JsonPrimitive)?.contentOrNull
        return (message ?: body).take(ERROR_BODY_LIMIT)
    }

    /** One streamed response: text, calls accumulated by index, usage, timings. */
    private inner class Accumulator(private val onTextDelta: (String) -> Unit) {
        private val text = StringBuilder()
        private var hasText = false
        private val calls = sortedMapOf<Int, PartialCall>()
        private var usage: Usage? = null
        val startedNs = System.nanoTime()
        var firstByteNs = 0L
        private var firstOutputNs = 0L
        var finished = false
            private set

        /** Returns true on `[DONE]`. */
        fun chunk(data: String): Boolean {
            if (data.trim() == "[DONE]") {
                finished = true
                return true
            }
            val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return false
            (obj["error"] as? JsonObject)?.let { throw ModelException(null, it.string("message") ?: data.take(ERROR_BODY_LIMIT)) }
            (obj["usage"] as? JsonObject)?.let { u ->
                val inTok = u.int("prompt_tokens")
                val outTok = u.int("completion_tokens")
                val cached = (u["prompt_tokens_details"] as? JsonObject)?.int("cached_tokens") ?: 0
                if (inTok != null && outTok != null) usage = Usage(inTok, outTok, cached)
            }
            val choice = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return false
            val delta = choice["delta"] as? JsonObject ?: choice["message"] as? JsonObject
            if (delta != null) {
                delta.string("content")?.takeIf { it.isNotEmpty() }?.let {
                    output()
                    text.append(it)
                    hasText = true
                    onTextDelta(it)
                }
                (delta["tool_calls"] as? JsonArray)?.forEachIndexed { position, element ->
                    output()
                    toolCall(element as? JsonObject ?: return@forEachIndexed, position)
                }
            }
            // Some backends end with finish_reason and usage but no [DONE].
            if (choice.string("finish_reason") != null) finished = true
            return false
        }

        private fun toolCall(c: JsonObject, position: Int) {
            val id = c.string("id")?.takeIf { it.isNotEmpty() }
            // Gemini may send whole calls without an index; a new id then starts a new call.
            val index = c.int("index") ?: when {
                id != null -> calls.entries.firstOrNull { it.value.id == id }?.key ?: (calls.keys.maxOrNull()?.plus(1) ?: position)
                else -> calls.keys.maxOrNull() ?: position
            }
            val partial = calls.getOrPut(index) { PartialCall() }
            if (id != null) partial.id = id
            (c["function"] as? JsonObject)?.let { f ->
                f.string("name")?.takeIf { it.isNotEmpty() }?.let { partial.name = it }
                f.string("arguments")?.let { partial.arguments.append(it) }
            }
            (c["extra_content"] as? JsonObject)?.let { partial.extra = it }
        }

        private fun output() {
            if (firstOutputNs == 0L) firstOutputNs = System.nanoTime()
        }

        private fun ms(ns: Long): Long? = if (ns == 0L) null else (ns - startedNs) / 1_000_000

        fun turn(): ModelTurn {
            val turn = turns.incrementAndGet()
            val out = calls.values.filter { it.name != null }.map { p ->
                val id = p.id ?: "call_" + UUID.randomUUID().toString().replace("-", "").take(24)
                callTurn[id] = turn
                InputItem.FunctionCall(id, p.name!!, p.arguments.toString().ifBlank { "{}" }, p.extra)
            }
            return ModelTurn(
                if (hasText) text.toString() else null, out, usage,
                firstByteMs = ms(firstByteNs), firstOutputMs = ms(firstOutputNs),
            )
        }
    }

    private class PartialCall {
        var id: String? = null
        var name: String? = null
        val arguments = StringBuilder()
        var extra: JsonObject? = null
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    /** First bytes without consuming them or waiting for more than the first byte, so HTML is seen before SSE parsing. */
    private fun peekHead(source: BufferedSource): String {
        val peek = source.peek()
        if (!peek.request(1)) return ""
        val n = minOf(peek.buffer.size, PROBE_BYTES.toLong()).toInt()
        if (n <= 0) return ""
        return peek.buffer.clone().readUtf8(n.toLong())
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private const val ERROR_BODY_LIMIT = 500
        private const val ERROR_READ_LIMIT = 16 * 1024
        private const val MODEL_LIST_LIMIT = 4 * 1024 * 1024
        private const val PROBE_BYTES = 512

        private fun isHtmlType(contentType: String?): Boolean =
            contentType?.lowercase()?.let { "text/html" in it || "application/xhtml" in it } == true

        private fun looksLikeHtml(text: String): Boolean {
            val trimmed = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            return trimmed.startsWith("<")
        }

        /** Reads at most [limit] bytes; error bodies never balloon memory or a log line. */
        private fun readBounded(body: okhttp3.ResponseBody?, limit: Int): String {
            if (body == null) return ""
            val source = body.source()
            val buffer = Buffer()
            while (buffer.size < limit) {
                val read = source.read(buffer, minOf(4096L, limit - buffer.size.toLong()))
                if (read == -1L) break
            }
            return buffer.readUtf8()
        }

        /** baseUrl|model pairs that rejected reasoning_effort; it is not sent to them again this session. */
        private val noEffort: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /**
         * The ids a [Endpoint] lists at `GET models`, "models/" prefix removed. Blocking. Throws
         * [ModelListException] with a specific [ModelListFailure] (HTML page, broken JSON, wrong shape,
         * 401/403, 404, timeout, network, other HTTP) so the UI never shows a raw response.
         */
        fun listModels(endpoint: Endpoint, apiKey: String, http: OkHttpClient): List<String> {
            val request = Request.Builder()
                .url(endpoint.baseUrl + "models")
                .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                .get()
                .build()
            try {
                http.newCall(request).execute().use { response ->
                    val contentType = response.header("Content-Type")
                    val body = readBounded(response.body, MODEL_LIST_LIMIT)
                    if (!response.isSuccessful) {
                        val status = response.code
                        val failure = when (status) {
                            401, 403 -> ModelListFailure.UNAUTHORIZED
                            404 -> ModelListFailure.NOT_FOUND
                            else -> ModelListFailure.HTTP
                        }
                        val html = isHtmlType(contentType) || looksLikeHtml(body)
                        throw ModelListException(failure, status, if (html) null else body.trim().take(ERROR_BODY_LIMIT))
                    }
                    if (isHtmlType(contentType) || looksLikeHtml(body)) {
                        throw ModelListException(ModelListFailure.HTML, response.code)
                    }
                    if (body.isBlank()) throw ModelListException(ModelListFailure.INVALID_JSON, response.code)
                    val root = try {
                        Json.parseToJsonElement(body)
                    } catch (e: Exception) {
                        throw ModelListException(ModelListFailure.INVALID_JSON, response.code)
                    }
                    val obj = root as? JsonObject ?: throw ModelListException(ModelListFailure.INVALID_STRUCTURE, response.code)
                    val data = obj["data"] as? JsonArray ?: throw ModelListException(ModelListFailure.INVALID_STRUCTURE, response.code)
                    val ids = data.mapNotNull { (it as? JsonObject)?.get("id") as? JsonPrimitive }
                        .mapNotNull { it.contentOrNull?.removePrefix("models/")?.takeIf(String::isNotBlank) }
                        .distinct()
                    if (data.isNotEmpty() && ids.isEmpty()) throw ModelListException(ModelListFailure.INVALID_STRUCTURE, response.code)
                    return ids
                }
            } catch (e: ModelListException) {
                throw e
            } catch (e: IOException) {
                val timeout = e is SocketTimeoutException ||
                    (e is InterruptedIOException && e.message.orEmpty().contains("timeout", ignoreCase = true))
                throw ModelListException(if (timeout) ModelListFailure.TIMEOUT else ModelListFailure.NETWORK, null, e.message)
            }
        }
    }
}
