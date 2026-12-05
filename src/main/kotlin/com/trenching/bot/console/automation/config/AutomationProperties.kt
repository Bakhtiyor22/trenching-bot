package com.trenching.bot.console.automation.config

import com.trenching.bot.common.DecimalPolicy
import com.trenching.bot.common.WalletAddress
import com.trenching.bot.console.api.dto.CaptureBudget
import com.trenching.bot.console.api.dto.CaptureRecoveryConfig
import com.trenching.bot.console.application.ConsoleAddresses
import com.trenching.bot.console.automation.domain.AutomationLimits
import com.trenching.bot.console.automation.domain.AutomationRequestCap
import com.trenching.bot.console.automation.domain.BackfillRules
import com.trenching.bot.console.automation.domain.CaptureFilter
import com.trenching.bot.console.automation.domain.DiscoveryMode
import com.trenching.bot.console.automation.domain.EvaluationRule
import com.trenching.bot.console.automation.domain.PollWindow
import com.trenching.bot.console.automation.domain.SessionIdleRule
import com.trenching.bot.console.automation.domain.SweepPlan
import com.trenching.bot.console.automation.domain.SweepPlans
import com.trenching.bot.console.automation.domain.TradingCalendar
import com.trenching.bot.console.automation.domain.UnknownSweepPlanException
import com.trenching.bot.console.capture.CaptureNames
import com.trenching.bot.console.capture.CaptureRequestException
import com.trenching.bot.console.capture.CaptureValidation
import com.trenching.bot.protocol.pumpfun.PumpFunLayout
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.util.unit.DataSize

/**
 * Automated discovery, capture and sweep of one wallet's buys (`docs/plans/archive/20261102-decu-capture-sweep-automation.md`).
 * Nothing runs unless [enabled] and the console is enabled under the local or prod profile; [captureEnabled] false is phase 0,
 * discovery only. [operationBudget] and [recovery] are sent with each wallet and market operation automation starts and must
 * pass the capture console's own bounds for both. [marketMaxTransactions] is the most trades a buy's market window may list: a
 * busier window ends over cap after its listing, before any trade is fetched, and the bound stays within what the market step's
 * attempts may spend ([marketStepRequests]). Startup fails on any value out of bounds, naming the property.
 *
 * [pollAlways] makes scheduled discovery scan at every interval; otherwise it scans inside [pollFrom]-[pollTo] only. A trading day
 * starts at [tradingDayStart] in [zone]. [evaluationWindowSessions], kept under its original name, is the number of trading days
 * a day's verdict covers, the day itself included. A backfill spans at most [backfillMaxDays] trading days and asks for a request
 * budget of at most [backfillMaxRequests]; its discovery pauses while the rolling request total is within
 * [backfillReserveRequests] of [maxRequestsPer24h], and so does the start of a backfill's capture step (its allowance included),
 * which keeps that headroom for live capture; it covers at least one recovery allowance and one discovery tick, and leaves room
 * under the cap for a backfill's first discovery page and one recovery allowance ([backfillMaxReserve]).
 */
@ConfigurationProperties(AutomationProperties.PREFIX)
class AutomationProperties(
    val enabled: Boolean = false,
    val captureEnabled: Boolean = false,
    val wallet: String? = null,
    val zone: ZoneId = ZoneOffset.ofHours(5),
    val pollFrom: LocalTime = LocalTime.of(18, 0),
    val pollTo: LocalTime = LocalTime.of(5, 0),
    val pollAlways: Boolean = false,
    val tradingDayStart: LocalTime = LocalTime.NOON,
    val tickInterval: Duration = Duration.ofMinutes(1),
    val discoveryInterval: Duration = Duration.ofMinutes(10),
    val initialLookback: Duration = Duration.ofHours(12),
    val maxDiscoveryPages: Int = 5,
    val sessionIdle: Duration = Duration.ofMinutes(60),
    val marketDelay: Duration = Duration.ofMinutes(35),
    val captureMinSignalSol: BigDecimal = BigDecimal("1.5"),
    val captureFeeMarginBps: Int = 300,
    val maxStepAttempts: Int = 2,
    val maxRequestsPer24h: Long = 200_000,
    val operationBudget: OperationBudget = OperationBudget(),
    val recovery: Recovery = Recovery(),
    val marketMaxTransactions: Int = 10_000,
    val sweepPlan: String = SweepPlans.DECU_SWEEP_1.id,
    val evaluationWindowSessions: Int = 7,
    val minSignals: Int = 10,
    val minNetPnlSol: BigDecimal = BigDecimal.ZERO,
    val backfillMaxDays: Int = 31,
    val backfillMaxRequests: Long = 20_000,
    val backfillReserveRequests: Long = 6200,
) {
    init {
        require(!enabled || wallet != null) { "$PREFIX.wallet is required when $PREFIX.enabled is true" }
        require(wallet == null || ConsoleAddresses.walletOrNull(wallet) != null) { "$PREFIX.wallet must be a base58 wallet address" }
        require(pollFrom != pollTo) { "$PREFIX.poll-from and $PREFIX.poll-to must differ" }
        requireWithin("tick-interval", tickInterval, MIN_INTERVAL, MAX_INTERVAL)
        requireWithin("discovery-interval", discoveryInterval, MIN_INTERVAL, MAX_INTERVAL)
        requireWithin("initial-lookback", initialLookback, Duration.ZERO, MAX_LOOKBACK)
        require(maxDiscoveryPages in 1..MAX_DISCOVERY_PAGES) { "$PREFIX.max-discovery-pages must be between 1 and $MAX_DISCOVERY_PAGES" }
        requireWithin("session-idle", sessionIdle, MIN_SESSION_IDLE, MAX_SESSION_IDLE)
        require(marketDelay >= MIN_MARKET_DELAY) { "$PREFIX.market-delay must be at least $MIN_MARKET_DELAY, the 4,500-slot market window" }
        require(captureMinSignalSol.signum() > 0 && captureMinSignalSol.stripTrailingZeros().scale() <= PumpFunLayout.SOL_AMOUNT_DECIMALS) {
            "$PREFIX.capture-min-signal-sol must be a positive whole number of lamports"
        }
        require(captureFeeMarginBps in 0..MAX_FEE_MARGIN_BPS) { "$PREFIX.capture-fee-margin-bps must be between 0 and $MAX_FEE_MARGIN_BPS" }
        require(maxStepAttempts in 1..MAX_STEP_ATTEMPTS) { "$PREFIX.max-step-attempts must be between 1 and $MAX_STEP_ATTEMPTS" }
        require(maxRequestsPer24h in MIN_REQUESTS_PER_24H..MAX_REQUESTS_PER_24H) {
            "$PREFIX.max-requests-per-24h must be between $MIN_REQUESTS_PER_24H and $MAX_REQUESTS_PER_24H"
        }
        require(operationBudget.timeout.toSeconds() % SECONDS_PER_MINUTE == 0L) { "$PREFIX.operation-budget.timeout must be whole minutes" }
        requireCaptureBounds("operation-budget") {
            CaptureValidation.budget(CaptureNames.WALLET, captureBudget())
            CaptureValidation.budget(CaptureNames.MARKET, captureBudget())
        }
        requireCaptureBounds("recovery") { CaptureValidation.recovery(captureRecovery(), CaptureNames.WALLET) }
        requireCaptureBounds("market-max-transactions") { CaptureValidation.marketTransactions(marketMaxTransactions) }
        require(marketMaxTransactions <= marketStepRequests()) {
            "$PREFIX.market-max-transactions must be at most ${marketStepRequests()}, the market step's whole request allowance " +
                "(recovery.requests, or recovery.attempts times operation-budget.requests if smaller, times max-step-attempts), " +
                "so a window within the bound can be fetched"
        }
        activePlan().requireCaptureMinimumWithin(captureMinSignalSol)
        require(evaluationWindowSessions in 1..MAX_WINDOW_SESSIONS) { "$PREFIX.evaluation-window-sessions (trading days) must be between 1 and $MAX_WINDOW_SESSIONS" }
        require(backfillMaxDays in 1..MAX_BACKFILL_DAYS) { "$PREFIX.backfill-max-days must be between 1 and $MAX_BACKFILL_DAYS" }
        require(backfillMaxRequests in backfillCaptureMinBudget()..MAX_BACKFILL_REQUESTS) {
            "$PREFIX.backfill-max-requests must be between ${backfillCaptureMinBudget()} (one recovery allowance and a discovery page, " +
                "what a capturing backfill needs to start an operation) and $MAX_BACKFILL_REQUESTS"
        }
        require(backfillReserveRequests in backfillMinReserve()..backfillMaxReserve()) {
            "$PREFIX.backfill-reserve-requests must be between ${backfillMinReserve()} (one recovery allowance and a discovery tick of " +
                "$maxDiscoveryPages pages) and ${backfillMaxReserve()} ($PREFIX.max-requests-per-24h less one recovery allowance and a " +
                "discovery page, so a backfill can still start a step)"
        }
        require(minSignals in 1..MAX_MIN_SIGNALS) { "$PREFIX.min-signals must be between 1 and $MAX_MIN_SIGNALS" }
        require(minNetPnlSol.signum() >= 0 && minNetPnlSol.stripTrailingZeros().scale() <= DecimalPolicy.SCALE) {
            "$PREFIX.min-net-pnl-sol must be at least 0 with at most ${DecimalPolicy.SCALE} decimals"
        }
    }

    /** The tracked wallet; only called while [enabled], which requires it. */
    fun walletAddress(): WalletAddress = WalletAddress.of(requireNotNull(wallet) { "$PREFIX.wallet is not configured" })

    fun activePlan(): SweepPlan = SweepPlans.find(sweepPlan) ?: throw UnknownSweepPlanException(sweepPlan)

    fun pollWindow(): PollWindow = PollWindow(pollFrom, pollTo, zone)

    /** Scheduled discovery's mode (plan Key Decision 1): every interval with [pollAlways], else inside the polling window. */
    fun discoveryMode(): DiscoveryMode = if (pollAlways) DiscoveryMode.Always else DiscoveryMode.Window(pollWindow())

    /** The trading day boundary (plan Key Decision 3): days start at [tradingDayStart] in [zone]. */
    fun tradingCalendar(): TradingCalendar = TradingCalendar(tradingDayStart, zone)

    /**
     * What a backfill request must satisfy (plan Rule 35): at most [backfillMaxDays] days and [backfillMaxRequests] requests, a
     * capturing budget that pays for [backfillCaptureMinBudget], and no minimum signal below the capture filter's.
     */
    fun backfillRules(): BackfillRules =
        BackfillRules(tradingCalendar(), backfillMaxDays, backfillMaxRequests, captureFilter().minSignalLamports, backfillCaptureMinBudget())

    /** The least budget a capturing backfill can use: one operation's [recovery] allowance, which a step needs to start, and one discovery page. */
    fun backfillCaptureMinBudget(): Long = recovery.requests + AutomationLimits.DISCOVERY_PAGE_REQUESTS

    /** The least reserve that keeps live capture its headroom: one operation's [recovery] allowance and one discovery tick of [maxDiscoveryPages] pages. */
    fun backfillMinReserve(): Long = recovery.requests + maxDiscoveryPages * AutomationLimits.DISCOVERY_PAGE_REQUESTS

    /**
     * The largest reserve that still lets a backfill capture: under [maxRequestsPer24h] less the reserve there must be room for one
     * operation's [recovery] allowance after the backfill's own first discovery page, or no backfill step is ever admitted.
     */
    fun backfillMaxReserve(): Long = maxRequestsPer24h - backfillCaptureMinBudget()

    fun captureFilter(): CaptureFilter = CaptureFilter.of(captureMinSignalSol, captureFeeMarginBps)

    fun idleRule(): SessionIdleRule = SessionIdleRule(sessionIdle, tradingCalendar())

    fun evaluationRule(): EvaluationRule = EvaluationRule(minSignals, minNetPnlSol)

    /** [maxRequestsPer24h] against an acquisition operation's whole [recovery] allowance, the most its automatic retries may spend. */
    fun requestCap(): AutomationRequestCap = AutomationRequestCap(maxRequestsPer24h, recovery.requests.toLong())

    /** [operationBudget] in the capture console's request shape. */
    fun captureBudget(): CaptureBudget =
        CaptureBudget(operationBudget.requests, operationBudget.bytes.toBytes(), Math.toIntExact(operationBudget.timeout.toMinutes()))

    /** [recovery] in the capture console's request shape. */
    fun captureRecovery(): CaptureRecoveryConfig = CaptureRecoveryConfig(recovery.requests, recovery.bytes.toBytes(), recovery.attempts)

    /**
     * The most one item's market step may spend: for each of its [maxStepAttempts], one operation's [recovery] allowance, as far as
     * its [Recovery.attempts] runs of one [operationBudget] each can reach.
     */
    private fun marketStepRequests(): Long =
        minOf(recovery.requests.toLong(), recovery.attempts.toLong() * operationBudget.requests) * maxStepAttempts

    private fun requireWithin(name: String, value: Duration, min: Duration, max: Duration) =
        require(value >= min && value <= max) { "$PREFIX.$name must be between $min and $max" }

    /** Applies the capture console's own budget and recovery bounds, reporting a refusal as a startup property error. */
    private fun requireCaptureBounds(name: String, check: () -> Unit) {
        try {
            check()
        } catch (e: CaptureRequestException) {
            throw IllegalArgumentException("$PREFIX.$name is outside the capture bounds fields=${e.fields}", e)
        }
    }

    /** One capture operation's allowance: at most [requests] provider requests, [bytes] of responses and [timeout] (whole minutes). */
    data class OperationBudget(
        val requests: Int = 800,
        val bytes: DataSize = DataSize.ofMegabytes(100),
        val timeout: Duration = Duration.ofMinutes(10),
    )

    /**
     * A wallet or market operation's automatic recovery: cumulative [requests] and [bytes] over at most [attempts] attempts, each
     * run under one [OperationBudget].
     */
    data class Recovery(
        val requests: Int = 6000,
        val bytes: DataSize = DataSize.ofMegabytes(300),
        val attempts: Int = 8,
    )

    companion object {
        const val PREFIX = "trenching.automation"

        private const val SECONDS_PER_MINUTE = 60L
        private val MIN_INTERVAL: Duration = Duration.ofSeconds(10)
        private val MAX_INTERVAL: Duration = Duration.ofHours(1)
        private val MAX_LOOKBACK: Duration = Duration.ofDays(7)
        private const val MAX_DISCOVERY_PAGES = 20
        private val MIN_SESSION_IDLE: Duration = Duration.ofMinutes(10)
        private val MAX_SESSION_IDLE: Duration = Duration.ofHours(6)
        private val MIN_MARKET_DELAY: Duration = Duration.ofMinutes(31)
        private const val MAX_FEE_MARGIN_BPS = 2000
        private const val MAX_STEP_ATTEMPTS = 5
        private const val MIN_REQUESTS_PER_24H = 100L
        private const val MAX_REQUESTS_PER_24H = 1_000_000L
        private const val MAX_BACKFILL_DAYS = 62
        private const val MAX_BACKFILL_REQUESTS = 500_000L
        private const val MAX_WINDOW_SESSIONS = 60
        private const val MAX_MIN_SIGNALS = 1000
    }
}
