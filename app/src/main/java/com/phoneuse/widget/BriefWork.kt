package com.phoneuse.widget

import android.content.Context
import android.util.Log
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.phoneuse.app.AppGraph
import com.phoneuse.app.SettingsStore
import com.phoneuse.model.ModelOptions
import kotlinx.coroutines.flow.first
import com.phoneuse.routine.NextRun
import com.phoneuse.routine.RoutineSystem
import com.phoneuse.today.TodayLoader
import com.phoneuse.today.TodaySummary
import com.phoneuse.today.TodayTile
import com.phoneuse.usage.RequestKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** The Today brief as the widget shows it: [text] written at [at] (0: never), by the model when [ai]. */
data class BriefState(
    val text: String = "",
    val at: Long = 0L,
    val ai: Boolean = false,
    val refreshing: Boolean = false,
    /** True after a full wipe: automatic refreshes stay off until the user taps Refresh on the widget. */
    val paused: Boolean = false,
)

/** Guards a worker's write across a full wipe: clearing bumps [generation] and pauses automatic refreshes. */
internal class BriefGate {
    @Volatile private var generation = 0L
    @Volatile private var autoAllowed = true

    fun current(): Long = generation
    fun isCurrent(token: Long): Boolean = token == generation
    fun autoRefreshAllowed(): Boolean = autoAllowed

    @Synchronized fun clear(): Long {
        generation++
        autoAllowed = false
        return generation
    }

    @Synchronized fun allowManualRefresh() {
        autoAllowed = true
    }
}

/** The last brief, cached in private preferences so the widget never waits for a model call. */
class BriefStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val gate = BriefGate().also { g -> if (prefs.getBoolean(PAUSED, false)) g.clear() }
    private val _state = MutableStateFlow(
        BriefState(
            prefs.getString(TEXT, null).orEmpty(),
            prefs.getLong(AT, 0L),
            prefs.getBoolean(AI, false),
            paused = prefs.getBoolean(PAUSED, false),
        ),
    )
    val state: StateFlow<BriefState> = _state.asStateFlow()

    fun generation(): Long = gate.current()
    fun isCurrent(token: Long): Boolean = gate.isCurrent(token)
    fun autoRefreshAllowed(): Boolean = gate.autoRefreshAllowed()

    /** Saves only when no full wipe happened since the worker captured [token]. */
    @Synchronized
    fun saveIf(text: String, at: Long, ai: Boolean, token: Long): Boolean {
        if (!gate.isCurrent(token)) return false
        prefs.edit().putString(TEXT, text).putLong(AT, at).putBoolean(AI, ai).remove(PAUSED).commit()
        gate.allowManualRefresh()
        _state.value = BriefState(text, at, ai, refreshing = false, paused = false)
        return true
    }

    @Synchronized
    fun refreshing(on: Boolean, token: Long = gate.current()) {
        if (!gate.isCurrent(token)) return
        _state.value = _state.value.copy(refreshing = on)
    }

    /** Full wipe: stop automatic writers and clear the cached text. Run only after cancelling [BriefWorker]. */
    @Synchronized
    fun clear() {
        gate.clear()
        prefs.edit().clear().putBoolean(PAUSED, true).commit()
        _state.value = BriefState(paused = true)
    }

    /** The user tapped the widget's Refresh button: a new brief may be written again. */
    @Synchronized
    fun allowManualRefresh() {
        gate.allowManualRefresh()
        prefs.edit().remove(PAUSED).commit()
        _state.value = _state.value.copy(paused = false)
    }

    /** Whether the cached brief is missing or older than [BriefWorker.STALE_MS]. */
    fun stale(now: Long): Boolean = _state.value.at == 0L || now - _state.value.at > BriefWorker.STALE_MS

    companion object {
        private const val PREFS = "widget_brief"
        private const val TEXT = "text"
        private const val AT = "at"
        private const val AI = "ai"
        private const val PAUSED = "paused"

        @Volatile private var instance: BriefStore? = null

        fun get(context: Context): BriefStore = instance ?: synchronized(this) {
            instance ?: BriefStore(context).also { instance = it }
        }
    }
}

/**
 * Writes the Today brief in the background: reads the phone (calendar, alarm, reminders, parcels, notifications,
 * routines), asks the light model for one paragraph (no tools: it can only write text), and falls back to
 * [BriefPrompt.local] without sign-in or on any failure. It only reads; nothing on the phone is changed.
 */
class BriefWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        val store = BriefStore.get(app)
        val token = store.generation()
        // After a full wipe nothing runs automatically until the user taps Refresh on the widget.
        if (!store.autoRefreshAllowed()) return Result.success()
        store.refreshing(true, token)
        runCatching { TodayBriefWidget().updateAll(app) }
        try {
            val facts = facts(app)
            val written = write(facts, alive = { store.isCurrent(token) })
            if (!store.isCurrent(token)) return Result.success()
            store.saveIf(written ?: BriefPrompt.local(facts), System.currentTimeMillis(), ai = written != null, token = token)
        } catch (e: CancellationException) {
            if (store.isCurrent(token)) store.refreshing(false, token)
            // The spinner must not stay on the home screen after a cancelled run.
            if (store.isCurrent(token)) withContext(NonCancellable) { runCatching { TodayBriefWidget().updateAll(app) } }
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "brief failed: ${e.javaClass.simpleName}")
            if (store.isCurrent(token)) store.refreshing(false, token)
        }
        if (store.isCurrent(token)) runCatching { TodayBriefWidget().updateAll(app) }
        return Result.success()
    }

    private suspend fun facts(app: Context): BriefFacts {
        val now = ZonedDateTime.now()
        val sources = TodayLoader.load(app, now)
        val tiles = TodaySummary.build(now, sources)
        val notifications = tiles.filterIsInstance<TodayTile.Notifications>().firstOrNull()
        val store = RoutineSystem.get(app).store
        val endOfDay = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        val routines = store.all().mapNotNull { r ->
            NextRun.compute(r, now)?.takeIf { it.isBefore(endOfDay) }?.let { r.title to it.toInstant().toEpochMilli() }
        }
        return BriefFacts(
            now = now,
            events = sources.events,
            nextAlarm = sources.nextAlarm,
            reminders = store.reminders(),
            parcels = tiles.filterIsInstance<TodayTile.Parcels>().firstOrNull(),
            unread = notifications?.unread ?: 0,
            replies = notifications?.reply ?: 0,
            routines = routines,
        )
    }

    /** The model's paragraph, or null (not signed in, paused after a usage limit, timed out, failed, empty). */
    private suspend fun write(facts: BriefFacts, alive: () -> Boolean): String? {
        if (!alive()) return null
        val backend = AppGraph.runner.automaticBackend() ?: return null
        val model = backend.client(
            ModelOptions(backend.lightModel ?: AppGraph.settings.model.first(), fast = false, effort = "low"),
            AppGraph.http,
        )
        val turn = try {
            withTimeoutOrNull(MODEL_TIMEOUT_MS) { model.next(BriefPrompt.INSTRUCTIONS, BriefPrompt.input(facts), emptyList()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "brief model call failed: ${e.javaClass.simpleName}")
            null
        } ?: return null
        if (!alive()) return null
        runCatching { AppGraph.usage.record(RequestKind.ROUTINE) }
        return BriefPrompt.clean(turn.text)
    }

    companion object {
        private const val TAG = "BriefWorker"
        private const val NOW = "widget_brief_now"
        private const val PERIODIC = "widget_brief_periodic"
        private const val MODEL_TIMEOUT_MS = 30_000L
        const val STALE_MS = 3 * 60 * 60_000L

        /** A refresh now (the widget's button, or a stale brief); one at a time. */
        fun refresh(context: Context, manual: Boolean = false) {
            val store = BriefStore.get(context)
            if (manual) store.allowManualRefresh()
            if (!manual && !store.autoRefreshAllowed()) return
            val token = store.generation()
            store.refreshing(true, token)
            WorkManager.getInstance(context).enqueueUniqueWork(
                NOW,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<BriefWorker>().build(),
            )
        }

        /** Every three hours while a brief widget is on the home screen, when online. */
        fun schedule(context: Context) {
            if (!BriefStore.get(context).autoRefreshAllowed()) return
            val request = PeriodicWorkRequestBuilder<BriefWorker>(3, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).apply {
                cancelUniqueWork(NOW)
                cancelUniqueWork(PERIODIC)
            }
        }
    }
}
