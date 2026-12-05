package com.trenching.bot.console.automation.config

import com.trenching.bot.console.api.dto.CaptureBudget
import com.trenching.bot.console.api.dto.CaptureRecoveryConfig
import com.trenching.bot.console.automation.domain.DiscoveryMode
import com.trenching.bot.console.automation.domain.PollWindow
import com.trenching.bot.console.automation.domain.SweepEntry
import com.trenching.bot.console.automation.domain.SweepPlan
import com.trenching.bot.console.automation.domain.SweepPlans
import com.trenching.bot.console.automation.domain.TradingCalendar
import com.trenching.bot.strategy.domain.SimulationConfig
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean
import org.springframework.boot.context.properties.bind.BindException
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource
import org.springframework.core.io.ClassPathResource

class AutomationPropertiesTest {
    @Test
    fun `the defaults are the approved plan's`() {
        val properties = bind(emptyMap())

        assertFalse(properties.enabled)
        assertFalse(properties.captureEnabled)
        assertNull(properties.wallet)
        assertEquals(ZoneOffset.ofHours(5), properties.zone)
        assertEquals(LocalTime.of(18, 0), properties.pollFrom)
        assertEquals(LocalTime.of(5, 0), properties.pollTo)
        assertEquals(Duration.ofMinutes(1), properties.tickInterval)
        assertEquals(Duration.ofMinutes(10), properties.discoveryInterval)
        assertEquals(Duration.ofHours(12), properties.initialLookback)
        assertEquals(5, properties.maxDiscoveryPages)
        assertEquals(Duration.ofMinutes(60), properties.sessionIdle)
        assertEquals(Duration.ofMinutes(35), properties.marketDelay)
        assertEquals(BigDecimal("1.5"), properties.captureMinSignalSol)
        assertEquals(300, properties.captureFeeMarginBps)
        assertEquals(2, properties.maxStepAttempts)
        assertEquals(200_000L, properties.maxRequestsPer24h)
        assertEquals(CaptureBudget(800, 104_857_600, 10), properties.captureBudget())
        assertEquals(CaptureRecoveryConfig(6000, 314_572_800, 8), properties.captureRecovery())
        assertEquals(10_000, properties.marketMaxTransactions)
        assertEquals(SweepPlans.DECU_SWEEP_1, properties.activePlan())
        assertEquals(listOf(7, 10), listOf(properties.evaluationWindowSessions, properties.minSignals))
        assertEquals(0, properties.minNetPnlSol.signum())
        assertFalse(properties.pollAlways)
        assertEquals(LocalTime.NOON, properties.tradingDayStart)
        assertEquals(31, properties.backfillMaxDays)
        assertEquals(20_000L, properties.backfillMaxRequests)
        assertEquals(6200L, properties.backfillReserveRequests)
    }

    @Test
    fun `the backfill rules follow the properties, and the capture minimum is the filter's`() {
        val rules = bind(mapOf("backfill-max-days" to "10", "backfill-max-requests" to "7000", "capture-min-signal-sol" to "1.2")).backfillRules()

        assertEquals(10, rules.maxDays)
        assertEquals(7000L, rules.maxRequests)
        assertEquals(java.math.BigInteger.valueOf(1_200_000_000), rules.captureMinLamports)
        assertEquals(TradingCalendar(LocalTime.NOON, ZoneOffset.ofHours(5)), rules.calendar)
    }

    @Test
    fun `the reserve must cover one recovery allowance and one discovery tick, and stay below the cap`() {
        assertEquals(6110L, bind(mapOf("backfill-reserve-requests" to "6110")).backfillReserveRequests, "6,000 + 5 pages of 22")
        assertTrue(failure(mapOf("backfill-reserve-requests" to "6109")).contains("backfill-reserve-requests"))
        assertEquals(6132L, bind(mapOf("max-discovery-pages" to "6", "backfill-reserve-requests" to "6132")).backfillReserveRequests)
        assertTrue(failure(mapOf("max-discovery-pages" to "6", "backfill-reserve-requests" to "6131")).contains("backfill-reserve-requests"))
        assertTrue(failure(mapOf("backfill-reserve-requests" to "200000")).contains("backfill-reserve-requests"))
    }

    @Test
    fun `the reserve must leave a backfill room under the cap for its first discovery page and one recovery allowance`() {
        assertEquals(193_978L, bind(mapOf("backfill-reserve-requests" to "193978")).backfillReserveRequests, "200,000 - 6,000 - 22")
        val error = failure(mapOf("backfill-reserve-requests" to "193979"))
        assertTrue(error.contains("backfill-reserve-requests") && error.contains("193978"), error)
        val smallCap = failure(mapOf("max-requests-per-24h" to "12000"))
        assertTrue(smallCap.contains("backfill-reserve-requests") && smallCap.contains("5978"), smallCap)
    }

    @Test
    fun `the largest backfill budget must pay for a capturing backfill's first operation and discovery page`() {
        assertEquals(6022L, bind(mapOf("backfill-max-requests" to "6022")).backfillRules().captureMinBudget, "6,000 recovery + one page of 22")
        assertTrue(failure(mapOf("backfill-max-requests" to "6021")).contains("backfill-max-requests"))
    }

    @Test
    fun `the market transaction bound must fit the market step's whole request allowance, every attempt's recovery`() {
        val error = failure(mapOf("market-max-transactions" to "12001"))

        assertTrue(error.contains("market-max-transactions") && error.contains("12000"), error)
        assertEquals(12_000, bind(mapOf("market-max-transactions" to "12000")).marketMaxTransactions)
        assertEquals(18_000, bind(mapOf("market-max-transactions" to "18000", "max-step-attempts" to "3")).marketMaxTransactions)
    }

    @Test
    fun `the default market bound needs the doubled recovery allowance`() {
        val error = failure(mapOf("market-max-transactions" to "10000", "recovery.requests" to "3000"))

        assertTrue(error.contains("market-max-transactions") && error.contains("6000"), error)
    }

    @Test
    fun `a market operation's allowance is only what its recovery attempts of one operation budget each can spend`() {
        val error = failure(mapOf("recovery.attempts" to "3"))

        assertTrue(error.contains("market-max-transactions") && error.contains("4800"), error)
        assertEquals(10_000, bind(mapOf("recovery.attempts" to "7")).marketMaxTransactions, "7 x 800 = 5,600 a step attempt, 11,200 in all")
        assertEquals(4800, bind(mapOf("recovery.attempts" to "3", "market-max-transactions" to "4800")).marketMaxTransactions)
    }

    @Test
    fun `window mode is the default and always-on replaces the window`() {
        val window = bind(emptyMap()).discoveryMode()
        val always = bind(mapOf("poll-always" to "true")).discoveryMode()

        assertEquals(DiscoveryMode.Window(PollWindow(LocalTime.of(18, 0), LocalTime.of(5, 0), ZoneOffset.ofHours(5))), window)
        assertEquals(DiscoveryMode.Always, always)
    }

    @Test
    fun `the trading calendar and the idle rule use the day start and the zone`() {
        val properties = bind(mapOf("trading-day-start" to "06:30", "zone" to "+03:00"))

        assertEquals(TradingCalendar(LocalTime.of(6, 30), ZoneOffset.ofHours(3)), properties.tradingCalendar())
        assertEquals(properties.tradingCalendar(), properties.idleRule().calendar)
    }

    @Test
    fun `application yml states the same defaults, with automation and capture off`() {
        val loader = YamlPropertiesFactoryBean().apply { setResources(ClassPathResource("application.yml")) }
        val fromFile = Binder(MapConfigurationPropertySource(requireNotNull(loader.getObject())))
            .bind(AutomationProperties.PREFIX, AutomationProperties::class.java).get()
        val defaults = bind(emptyMap())

        assertFalse(fromFile.enabled)
        assertFalse(fromFile.captureEnabled)
        assertEquals(snapshot(defaults), snapshot(fromFile))
    }

    @Test
    fun `configuration strings bind in their documented formats`() {
        val properties = bind(mapOf(
            "enabled" to "true", "wallet" to WALLET, "zone" to "+05:00", "poll-from" to "18:00", "poll-to" to "05:00",
            "tick-interval" to "1m", "discovery-interval" to "10m", "initial-lookback" to "PT12H", "session-idle" to "60m",
            "market-delay" to "35m", "capture-min-signal-sol" to "1.5", "operation-budget.requests" to "300",
            "operation-budget.timeout" to "5m", "recovery.attempts" to "4", "recovery.bytes" to "200MB", "market-max-transactions" to "2400",
        ))

        assertEquals(WALLET, properties.walletAddress().value)
        assertEquals(LocalTime.of(5, 0), properties.pollTo)
        assertEquals(Duration.ofHours(12), properties.initialLookback)
        assertEquals(CaptureBudget(300, 104_857_600, 5), properties.captureBudget())
        assertEquals(CaptureRecoveryConfig(6000, 209_715_200, 4), properties.captureRecovery())
    }

    @Test
    fun `the default polling window crosses midnight in UTC+5`() {
        val window = bind(emptyMap()).pollWindow()

        assertTrue(window.contains(Instant.parse("2026-11-02T18:00:00Z")), "23:00 local")
        assertTrue(window.contains(Instant.parse("2026-11-02T21:00:00Z")), "02:00 local")
        assertFalse(window.contains(Instant.parse("2026-11-02T07:00:00Z")), "12:00 local")
    }

    @Test
    fun `a capture filter above the plan's smallest minimum fails startup naming both values`() {
        val message = failure(mapOf("capture-min-signal-sol" to "1.500000001"))

        assertTrue(message.contains("capture-min-signal-sol=1.500000001"), message)
        assertTrue(message.contains("1.5"), message)
        assertTrue(message.contains("decu-sweep-1"), message)
    }

    @Test
    fun `a capture filter equal to the plan's smallest minimum is accepted`() {
        assertEquals(BigDecimal("1.5"), bind(mapOf("capture-min-signal-sol" to "1.500000000")).captureMinSignalSol.stripTrailingZeros())
    }

    @Test
    fun `a plan entry without a minimum signal size is refused`() {
        val plan = SweepPlan("no-minimum", listOf(SweepEntry("V00", SimulationConfig.agreed()), SweepEntry("V01", SimulationConfig.mvp())))

        val error = assertFailsWith<IllegalArgumentException> { plan.requireCaptureMinimumWithin(BigDecimal("1.5")) }

        assertTrue(error.message.orEmpty().contains("V01"), error.message)
    }

    @Test
    fun `enabling automation without a wallet fails startup`() {
        assertTrue(failure(mapOf("enabled" to "true")).contains("trenching.automation.wallet"))
    }

    @Test
    fun `a wallet that is not a base58 address fails startup`() {
        assertTrue(failure(mapOf("wallet" to "not-a-wallet")).contains("trenching.automation.wallet"))
    }

    @Test
    fun `an unknown sweep plan fails startup`() {
        assertTrue(failure(mapOf("sweep-plan" to "decu-sweep-0")).contains("decu-sweep-0"))
    }

    @Test
    fun `values outside their bounds fail startup`() {
        listOf(
            "poll-to" to "18:00", "tick-interval" to "9s", "discovery-interval" to "61m", "initial-lookback" to "8d",
            "max-discovery-pages" to "21", "session-idle" to "9m", "market-delay" to "30m", "capture-fee-margin-bps" to "2001",
            "max-step-attempts" to "6", "max-requests-per-24h" to "99", "operation-budget.requests" to "1001",
            "operation-budget.timeout" to "90s", "recovery.attempts" to "9", "evaluation-window-sessions" to "61", "min-signals" to "0", "min-net-pnl-sol" to "-0.1",
            "capture-min-signal-sol" to "0", "backfill-max-days" to "0", "backfill-max-days" to "63", "backfill-max-requests" to "99",
            "backfill-max-requests" to "500001", "backfill-reserve-requests" to "-1", "backfill-reserve-requests" to "5079",
            "market-max-transactions" to "0",
        ).forEach { (key, value) ->
            assertFailsWith<BindException>("$key=$value") { bind(mapOf(key to value)) }
        }
    }

    private fun bind(values: Map<String, String>): AutomationProperties =
        Binder(MapConfigurationPropertySource(values.mapKeys { "${AutomationProperties.PREFIX}.${it.key}" }))
            .bindOrCreate(AutomationProperties.PREFIX, AutomationProperties::class.java)

    private fun snapshot(properties: AutomationProperties): List<Any?> = listOf(
        properties.zone, properties.pollFrom, properties.pollTo, properties.tickInterval, properties.discoveryInterval,
        properties.initialLookback, properties.maxDiscoveryPages, properties.sessionIdle, properties.marketDelay,
        properties.captureMinSignalSol.stripTrailingZeros(), properties.captureFeeMarginBps, properties.maxStepAttempts,
        properties.maxRequestsPer24h, properties.captureBudget(), properties.captureRecovery(), properties.sweepPlan,
        properties.evaluationWindowSessions, properties.minSignals, properties.minNetPnlSol.signum(), properties.pollAlways,
        properties.tradingDayStart, properties.backfillMaxDays, properties.backfillMaxRequests, properties.backfillReserveRequests,
        properties.marketMaxTransactions,
    )

    private fun failure(values: Map<String, String>): String =
        generateSequence<Throwable>(assertFailsWith<BindException> { bind(values) }) { it.cause }.last().message.orEmpty()

    private companion object {
        const val WALLET = "4vw54BmAogeRV3vPKWyFet5yf8DTLcREzdSzx4rw9Ud9"
    }
}
