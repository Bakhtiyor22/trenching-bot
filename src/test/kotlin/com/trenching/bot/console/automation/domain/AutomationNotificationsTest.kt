package com.trenching.bot.console.automation.domain

import com.trenching.bot.console.automation.domain.EvaluationStatus.NO_RESULT
import com.trenching.bot.console.automation.domain.EvaluationStatus.NO_SUCCESS
import com.trenching.bot.console.automation.domain.EvaluationStatus.SUCCESS
import com.trenching.bot.notification.NotificationKind
import com.trenching.bot.notification.NotificationLink
import com.trenching.bot.portfolio.domain.PositionState
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The two messages the automation publishes (notification plan Rules 3 to 6), built from stored rows alone. */
class AutomationNotificationsTest {
    private val calendar = TradingCalendar(LocalTime.NOON, ZoneOffset.ofHours(5))
    private val buyMessage = BuyResultMessage(calendar)

    /** 21:07 on 2 November 2026 in UTC+5, which is the trading day of 2 November. */
    private val boughtAt = Instant.parse("2026-11-02T16:07:00Z")
    private val mint = "So11111111111111111111111111111111111111112"
    private val buy = BuySubject("item-1", mint, boughtAt, null)

    @Test
    fun `a buy with a profit and a loss lists each by its sign with the amount at four decimals and its outcome in words`() {
        val message = assertNotNull(buyMessage.of(buy, listOf(
            closed(0, "0.041234567890", "TAKE_PROFIT"),
            closed(3, "-0.021000000000", "STOP_LOSS"),
        )))

        assertEquals("BUY_RESULT|item-1", message.key)
        assertEquals(NotificationKind.BUY_RESULT, message.kind)
        assertEquals("Buy So11…1112 at 2 Nov 21:07: 1 profit, 1 loss", message.title)
        assertEquals(listOf("V00 profit +0.0412 SOL, take profit", "V03 loss -0.0210 SOL, stop loss"), message.lines)
    }

    @Test
    fun `the other variations are listed once by label under no trade with their outcome, in name order`() {
        val message = assertNotNull(buyMessage.of(buy, listOf(
            idle(4, "HORIZON_REACHED", PositionState.OPEN),
            closed(1, "0.010000000000", "TAKE_PROFIT"),
            idle(2, "NO_DIP", null),
            closed(5, "0.000000000000", "TIME_EXIT"),
            refused(3, "MARKET_COVERAGE_ENDED"),
        )))

        assertEquals(
            listOf("V01 profit +0.0100 SOL, take profit", "No trade: V02 no dip, V03 market coverage ended, V04 horizon reached, V05 time exit"),
            message.lines,
        )
    }

    @Test
    fun `variations come out by the number of their line, then revision, and are printed by name`() {
        val message = assertNotNull(buyMessage.of(buy, listOf(
            closed(100, "0.020000000000", "TAKE_PROFIT"),
            closed(11, "0.010000000000", "TAKE_PROFIT"),
            result(VariationName("V03", 2), "-0.010000000000", "STOP_LOSS"),
            result(VariationName("V04", 0), "0.030000000000", "TAKE_PROFIT"),
            result(VariationName("V03", 1), "0.040000000000", "TAKE_PROFIT"),
        )))

        assertEquals(
            listOf("V03.1 profit +0.0400 SOL, take profit", "V03.2 loss -0.0100 SOL, stop loss", "V04 profit +0.0300 SOL, take profit",
                "V11 profit +0.0100 SOL, take profit", "V100 profit +0.0200 SOL, take profit"),
            message.lines,
        )
    }

    @Test
    fun `the only link is the buy's page in the console, with no link to a variation's run`() {
        val message = assertNotNull(buyMessage.of(buy, listOf(
            refused(5, "DATASET_NOT_FOUND"),
            closed(2, "0.010000000000", "TAKE_PROFIT"),
            idle(1, "NO_DIP", null),
        )))

        assertEquals(listOf(NotificationLink("Open this buy in the console", "/automation/days/2026-11-02?item=item-1")), message.links)
    }

    @Test
    fun `the buy's page is under the trading day of the automation's calendar, not the calendar date`() {
        val beforeNoon = Instant.parse("2026-11-03T05:00:00Z")

        val message = assertNotNull(buyMessage.of(buy.copy(boughtAt = beforeNoon), listOf(closed(0, "0.010000000000", "TAKE_PROFIT"))))

        assertEquals("/automation/days/2026-11-02?item=item-1", message.links.first().path)
        assertEquals("Buy So11…1112 at 3 Nov 10:00: 1 profit, 0 loss", message.title)
    }

    @Test
    fun `an amount rounds half up at the fifth decimal on its size, and keeps the sign of the stored value`() {
        val lines = assertNotNull(buyMessage.of(buy, listOf(
            closed(0, "0.000050000000", "TAKE_PROFIT"),
            closed(1, "0.000049999999", "TAKE_PROFIT"),
            closed(2, "-0.000050000000", "STOP_LOSS"),
            closed(3, "-0.000010000000", "STOP_LOSS"),
        ))).lines

        assertEquals(
            listOf("V00 profit +0.0001 SOL, take profit", "V01 profit +0.0000 SOL, take profit", "V02 loss -0.0001 SOL, stop loss", "V03 loss -0.0000 SOL, stop loss"),
            lines,
        )
    }

    @Test
    fun `a buy where no position closed with a profit or a loss has no message`() {
        val results = listOf(
            closed(0, "0.000000000000", "TIME_EXIT"),
            idle(1, "HORIZON_REACHED", PositionState.OPEN),
            idle(2, "NO_DIP", null),
            refused(3, "MARKET_COVERAGE_ENDED"),
        )

        assertNull(buyMessage.of(buy, results))
        assertNull(buyMessage.of(buy, emptyList()))
    }

    @Test
    fun `an open position with a stored profit is not a closed one`() {
        assertNull(buyMessage.of(buy, listOf(idle(0, "HORIZON_REACHED", PositionState.OPEN).copy(realizedPnl = BigDecimal("0.5")))))
    }

    @Test
    fun `a backfilled buy has no message even with a closed profit`() {
        assertNull(buyMessage.of(buy.copy(backfillId = "backfill-1"), listOf(closed(0, "0.010000000000", "TAKE_PROFIT"))))
    }

    @Test
    fun `a day with no pass is headed by its best variation, then the window and the rule, the three closest and how far the rest trail`() {
        val message = assertNotNull(DayVerdictMessage.of(DAY, listOf(
            verdict("V01", NO_SUCCESS, worst = "-0.045", realized = "-0.01", signals = 12),
            verdict("V02", NO_SUCCESS, worst = "-0.012", realized = "0.031", signals = 14),
            verdict("V03", NO_SUCCESS, worst = "-0.031", realized = "0.005", signals = 11),
            verdict("V04", NO_SUCCESS, worst = "-0.07", signals = 10),
            verdict("V05", NO_SUCCESS, worst = "-0.061", signals = 19),
        ), names, RULE))

        assertEquals("DAY_VERDICT|decu-sweep-1|2026-11-05", message.key)
        assertEquals(NotificationKind.DAY_VERDICT, message.kind)
        assertEquals("5 Nov: none of 5 passed · best V02 -0.0120 SOL", message.title)
        assertEquals(
            listOf(
                "Last 7 days (30 Oct–5 Nov) · pass = 10+ signals, worst > 0 SOL",
                "Closest:",
                "V02 worst -0.0120 · realized +0.0310 · 14 signals",
                "V03 worst -0.0310 · realized +0.0050 · 11 signals",
                "V01 worst -0.0450 · realized -0.0100 · 12 signals",
                "2 others at -0.0610 or worse",
            ),
            message.lines,
        )
        assertEquals(listOf(NotificationLink("Open 5 Nov in the console", "/automation/days/2026-11-05")), message.links)
    }

    @Test
    fun `a day with passes names them in the title, lists every pass best first, then the closest miss`() {
        val message = assertNotNull(DayVerdictMessage.of(DAY, listOf(
            verdict("V01", NO_SUCCESS, worst = "-0.012", realized = "0.031", signals = 14),
            verdict("V02", SUCCESS, worst = "0.0123", realized = "0.04", signals = 12),
            verdict("V03", NO_SUCCESS, worst = "-0.05", signals = 10),
            verdict("V04", SUCCESS, worst = "0.051", realized = "0.09", signals = 15),
        ), names, RULE))

        assertEquals("5 Nov: 2 of 4 passed · V04, V02", message.title)
        assertEquals(
            listOf(
                "Last 7 days (30 Oct–5 Nov) · pass = 10+ signals, worst > 0 SOL",
                "Passed:",
                "V04 worst +0.0510 · realized +0.0900 · 15 signals",
                "V02 worst +0.0123 · realized +0.0400 · 12 signals",
                "Closest miss: V01 worst -0.0120 · realized +0.0310 · 14 signals",
            ),
            message.lines,
        )
    }

    @Test
    fun `the title names three passes and counts the others, passes that tie follow the names' order, and with no miss there is no closest miss`() {
        val message = assertNotNull(DayVerdictMessage.of(DAY, listOf(
            verdict("V12", SUCCESS, worst = "0.01", signals = 11),
            verdict("V04", SUCCESS, worst = "0.01", signals = 10),
            verdict("V10", SUCCESS, worst = "0.01", signals = 12),
            verdict("V01", SUCCESS, worst = "0.01", signals = 10),
            verdict("V02", SUCCESS, worst = "0.01", signals = 10),
        ), names + mapOf("V10" to VariationName("V03", 1), "V12" to VariationName("V03", 2)), RULE))

        assertEquals("5 Nov: 5 of 5 passed · V01, V02, V03.1 and 2 more", message.title)
        assertEquals("Passed:", message.lines[1])
        assertEquals(listOf("V01", "V02", "V03.1", "V03.2", "V04"), message.lines.drop(2).map { it.substringBefore(" ") })
    }

    @Test
    fun `a variation with too few signals says how many it needs and ranks after every variation with enough`() {
        val message = assertNotNull(DayVerdictMessage.of(DAY, listOf(
            verdict("V00", NO_RESULT, worst = "0.02", realized = "0.03", signals = 1),
            verdict("V01", NO_SUCCESS, worst = "-0.05", signals = 10),
            verdict("V02", NO_RESULT, worst = "0.01", signals = 3),
            verdict("V03", NO_RESULT, worst = "0", signals = 0),
            verdict("V04", NO_SUCCESS, worst = "-0.09", signals = 12),
        ), names, RULE))

        assertEquals("5 Nov: none of 5 passed · best V01 -0.0500 SOL", message.title)
        assertEquals(
            listOf(
                "V01 worst -0.0500 · realized -0.0500 · 10 signals",
                "V04 worst -0.0900 · realized -0.0900 · 12 signals",
                "V00 worst +0.0200 · realized +0.0300 · 1 signal, needs 10",
                "2 others with too few signals",
            ),
            message.lines.drop(2),
        )
    }

    @Test
    fun `the rest count gives the best worst case of those that missed, then how many had too few signals`() {
        val rest = assertNotNull(DayVerdictMessage.of(DAY, listOf(
            verdict("V00", NO_SUCCESS, worst = "-0.01", signals = 10),
            verdict("V01", NO_SUCCESS, worst = "-0.02", signals = 10),
            verdict("V02", NO_SUCCESS, worst = "-0.03", signals = 10),
            verdict("V03", NO_SUCCESS, worst = "-0.08", signals = 10),
            verdict("V04", NO_RESULT, worst = "0.5", signals = 2),
        ), names, RULE)).lines.last()

        assertEquals("1 other at -0.0800 and 1 with too few signals", rest)
    }

    @Test
    fun `the window reads as a span of dates within a month, a window of one day as that day, and the threshold in plain digits`() {
        val week = (6L downTo 0L).map { LocalDate.parse("2026-11-15").minusDays(it) }
        val weekLine = assertNotNull(DayVerdictMessage.of(DAY, listOf(verdict("V00", NO_SUCCESS, window = week)), names, RULE)).lines.first()
        val dayLine = assertNotNull(DayVerdictMessage.of(DAY, listOf(verdict("V00", NO_SUCCESS, window = listOf(DAY))), names,
            EvaluationRule(3, BigDecimal("0.010000000000")))).lines.first()

        assertEquals("Last 7 days (9–15 Nov) · pass = 10+ signals, worst > 0 SOL", weekLine)
        assertEquals("Last day (5 Nov) · pass = 3+ signals, worst > 0.01 SOL", dayLine)
    }

    @Test
    fun `a day with one pending row, or with no row at all, has no message`() {
        val pending = DayVerdict(DAY, PLAN, "V03", listOf(DAY), EvaluationTally(0, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO),
            DayStanding.Pending(TradingDay(DAY.minusDays(1))), seq = 3)

        assertNull(DayVerdictMessage.of(DAY, listOf(verdict("V00", SUCCESS), pending), names, RULE))
        assertNull(DayVerdictMessage.of(DAY, emptyList(), names, RULE))
    }

    @Test
    fun `a verdict of a label with no name is not printed under an invented one`() {
        assertFailsWith<IllegalStateException> { DayVerdictMessage.of(DAY, listOf(verdict("V99", SUCCESS)), names, RULE) }
    }

    private fun closed(seq: Int, pnl: String, outcome: String) = result(name(seq), pnl, outcome)

    private fun result(name: VariationName, pnl: String, outcome: String) = BuyVariationResult(name, outcome, PositionState.CLOSED, BigDecimal(pnl))

    private fun idle(seq: Int, outcome: String, state: PositionState?) = BuyVariationResult(name(seq), outcome, state, BigDecimal.ZERO)

    private fun refused(seq: Int, code: String) = BuyVariationResult(name(seq), code, null, BigDecimal.ZERO)

    private fun name(seq: Int) = VariationName(VariationEditRules.labelOf(seq), 0)

    private fun verdict(label: String, status: EvaluationStatus, worst: String = "0", realized: String = worst, signals: Int = 0, window: List<LocalDate> = WEEK) =
        DayVerdict(DAY, PLAN, label, window, EvaluationTally(signals, signals, 0, BigDecimal(realized), BigDecimal(worst)), DayStanding.Decided(status),
            seq = label.removePrefix("V").toInt())

    private companion object {
        const val PLAN = "decu-sweep-1"
        val names = (0..5).associate { VariationEditRules.labelOf(it) to VariationName(VariationEditRules.labelOf(it), 0) }
        val DAY: LocalDate = LocalDate.parse("2026-11-05")
        val WEEK: List<LocalDate> = (6L downTo 0L).map { DAY.minusDays(it) }
        val RULE = EvaluationRule(10, BigDecimal.ZERO)
    }
}
