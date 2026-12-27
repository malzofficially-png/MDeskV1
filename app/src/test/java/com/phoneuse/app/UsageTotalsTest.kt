package com.phoneuse.app

import com.phoneuse.agent.AgentEvent
import com.phoneuse.i18n.Lang
import com.phoneuse.ui.usage.UsageText
import com.phoneuse.usage.RequestKind
import com.phoneuse.usage.UsageDays
import com.phoneuse.usage.UsageRow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Token sums from reported model turns (audit fix 10). */
class UsageTotalsTest {
    private val saved = Lang.korean

    @After fun restoreLanguage() { Lang.korean = saved }

    private fun usage(step: Int, input: Int, output: Int, helper: Boolean = false) =
        AgentEvent.Usage(step, input, output, millis = 0, helper = helper)

    @Test fun addsEveryReportedTurnAndKeepsHelperCallsInTheSameSum() {
        val totals = UsageTotals()
            .add(usage(1, 100, 20))
            .add(usage(2, 250, 30))
            .add(usage(3, 70, 5, helper = true))
        assertEquals(3, totals.reportedCalls)
        assertEquals(420L, totals.inputTokens)
        assertEquals(55L, totals.outputTokens)
        assertEquals(420, totals.input)
        assertEquals(55, totals.output)
        val unchanged = totals.add(usage(4, -10, -5))
        assertEquals(420L, unchanged.inputTokens)
        assertEquals(55L, unchanged.outputTokens)
    }

    @Test fun negativeReportsAddNothingAndHugeSumsClampToInt() {
        val negative = UsageTotals().add(usage(1, -100, -20))
        assertEquals(1, negative.reportedCalls)
        assertEquals(0L, negative.inputTokens)
        assertEquals(0L, negative.outputTokens)
        val huge = UsageTotals()
            .add(usage(1, Int.MAX_VALUE, Int.MAX_VALUE))
            .add(usage(2, Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(Int.MAX_VALUE, huge.input)
        assertEquals(Int.MAX_VALUE, huge.output)
        assertEquals(2L * Int.MAX_VALUE, huge.inputTokens)
    }

    @Test fun twoChatTurnsAndOneLiveSessionAddUpInTheDailyUsage() {
        // Chat run: two turns that reported tokens, stored once as an aggregate row.
        val chatRun = UsageTotals().add(usage(1, 100, 20)).add(usage(2, 250, 30))
        // Live session: one answer that reported its own token usage.
        val liveInput = 1200
        val liveOutput = 300
        val today = LocalDate.of(2026, 12, 27)
        val days = UsageDays.fill(
            today, 1,
            listOf(
                UsageRow(today, RequestKind.CHAT, count = chatRun.reportedCalls, inputTokens = chatRun.input, outputTokens = chatRun.output),
                UsageRow(today, RequestKind.CHAT, count = 1, inputTokens = liveInput, outputTokens = liveOutput),
            ),
        )
        assertEquals(3, days.single().counts[RequestKind.CHAT])
        assertEquals(1550, days.single().inputTokens)
        assertEquals(350, days.single().outputTokens)
        assertEquals(1900, days.single().inputTokens + days.single().outputTokens)
        Lang.korean = true
        assertEquals("입력 1,550 · 출력 350 토큰", UsageText.tokens(days))
        assertNull(UsageText.tokens(UsageDays.fill(today, 1, emptyList())))
    }
}
