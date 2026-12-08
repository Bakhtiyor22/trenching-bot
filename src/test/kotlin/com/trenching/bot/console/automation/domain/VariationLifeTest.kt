package com.trenching.bot.console.automation.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** A variation has a verdict row for a trading day exactly when one of its active spans covers the day, by the calendar's day boundary (versions plan Rule 12). */
class VariationLifeTest {
    private val calendar = TradingCalendar(LocalTime.NOON, ZoneOffset.ofHours(5))

    @Test
    fun `a day inside the life is covered, the day before its creation is not`() {
        val life = lifeOf(local("2026-11-10", "15:00"), local("2026-11-12", "15:00"))

        assertTrue(life.covers(day("2026-11-10"), calendar), "the creation day")
        assertTrue(life.covers(day("2026-11-11"), calendar))
        assertFalse(life.covers(day("2026-11-09"), calendar))
    }

    @Test
    fun `the day it went passive is covered and the day after it is not`() {
        val life = lifeOf(null, local("2026-11-12", "15:00"))

        assertTrue(life.covers(day("2026-11-12"), calendar))
        assertFalse(life.covers(day("2026-11-13"), calendar))
    }

    @Test
    fun `a variation created before the day start belongs to the previous trading day`() {
        val life = lifeOf(local("2026-11-10", "11:59"), null)

        assertTrue(life.covers(day("2026-11-09"), calendar))
        assertFalse(life.covers(day("2026-11-08"), calendar))
    }

    @Test
    fun `a seeded variation covers every day until it is passive`() {
        val seeded = lifeOf(null, null)

        assertTrue(listOf("2000-01-01", "2026-11-10", "2999-12-31").all { seeded.covers(day(it), calendar) })
    }

    @Test
    fun `an active variation covers every day from its creation on`() {
        val life = lifeOf(local("2026-11-10", "15:00"), null)

        assertTrue(life.covers(day("2026-11-10"), calendar))
        assertTrue(life.covers(day("2027-01-01"), calendar))
        assertEquals(listOf(false, true), listOf("2026-11-09", "2026-11-10").map { life.covers(day(it), calendar) })
    }

    @Test
    fun `two spans cover their own days and not the gap between them`() {
        val life = VariationLife(listOf(span("2026-11-10", "15:00", "2026-11-12", "15:00"), span("2026-11-16", "15:00", null, null)))

        assertEquals(listOf(true, true, true, false, false, false, true, true),
            listOf("2026-11-10", "2026-11-11", "2026-11-12", "2026-11-13", "2026-11-14", "2026-11-15", "2026-11-16", "2026-12-30").map { life.covers(day(it), calendar) })
        assertFalse(life.covers(day("2026-11-09"), calendar))
    }

    @Test
    fun `a span that starts and ends on one day covers that day only`() {
        val life = VariationLife(listOf(span("2026-11-10", "13:00", "2026-11-10", "14:00")))

        assertEquals(listOf(false, true, false), listOf("2026-11-09", "2026-11-10", "2026-11-11").map { life.covers(day(it), calendar) })
    }

    @Test
    fun `a span with no start covers every earlier day, so a later span adds only its own`() {
        val life = VariationLife(listOf(span(null, null, "2026-11-12", "15:00"), span("2026-11-20", "15:00", null, null)))

        assertEquals(listOf(true, true, false, true), listOf("2000-01-01", "2026-11-12", "2026-11-15", "2026-11-20").map { life.covers(day(it), calendar) })
    }

    @Test
    fun `a life with no span covers no day`() {
        assertFalse(VariationLife(emptyList()).covers(day("2026-11-10"), calendar))
    }

    private fun lifeOf(from: Instant?, to: Instant?) = VariationLife(listOf(VariationLife.Span(from, to)))

    private fun span(from: String?, fromTime: String?, to: String?, toTime: String?) =
        VariationLife.Span(from?.let { local(it, checkNotNull(fromTime)) }, to?.let { local(it, checkNotNull(toTime)) })

    private fun day(date: String) = TradingDay(LocalDate.parse(date))

    private fun local(date: String, time: String): Instant = LocalDateTime.parse("${date}T$time:00").toInstant(ZoneOffset.ofHours(5))
}
