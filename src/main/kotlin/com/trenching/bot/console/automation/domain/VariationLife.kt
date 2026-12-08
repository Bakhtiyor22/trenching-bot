package com.trenching.bot.console.automation.domain

import java.time.Instant

/**
 * The spans of a variation's life (versions plan Rule 12), oldest first: each runs from [Span.from] (null for a seeded variation, which has
 * been there since the plan began) through [Span.to] (null while it is active). A span covers a trading day when the day is no earlier than
 * the day [Span.from] falls on and no later than the day [Span.to] falls on; the life covers it when any span does, so the days between
 * two spans, on which the variation was passive, are not covered.
 */
data class VariationLife(val spans: List<Span>) {
    data class Span(val from: Instant?, val to: Instant?)

    fun covers(day: TradingDay, calendar: TradingCalendar): Boolean =
        spans.any { (from, to) -> (from == null || calendar.dayOf(from) <= day) && (to == null || day <= calendar.dayOf(to)) }
}
