package com.phoneuse.app

import com.phoneuse.agent.AgentEvent

/**
 * Sum of the tokens reported by every model call of one run (main turns and helper calls alike), plus the number
 * of reported requests. Unreported calls stay in the runner's own [AgentRunner] call count, so nothing is doubled.
 */
data class UsageTotals(val reportedCalls: Int = 0, val inputTokens: Long = 0L, val outputTokens: Long = 0L) {
    fun add(usage: AgentEvent.Usage): UsageTotals = copy(
        reportedCalls = reportedCalls + 1,
        inputTokens = inputTokens + usage.inputTokens.coerceAtLeast(0),
        outputTokens = outputTokens + usage.outputTokens.coerceAtLeast(0),
    )

    val input: Int get() = inputTokens.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val output: Int get() = outputTokens.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}
