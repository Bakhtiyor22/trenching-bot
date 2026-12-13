package com.trenching.bot.console.automation.application

import com.trenching.bot.apiusage.ApiUsagePeriod
import com.trenching.bot.apiusage.ApiUsageReports
import com.trenching.bot.common.DecimalPolicy
import com.trenching.bot.common.PageResult
import com.trenching.bot.config.SimulationClock
import com.trenching.bot.console.application.ConsoleAddresses
import com.trenching.bot.console.automation.config.AutomationProperties
import com.trenching.bot.console.automation.config.ConditionalOnAutomationConsole
import com.trenching.bot.console.automation.domain.AutomationItemDetail
import com.trenching.bot.console.automation.domain.AutomationItemEventList
import com.trenching.bot.console.automation.domain.AutomationItemNotFoundException
import com.trenching.bot.console.automation.domain.AutomationLimits
import com.trenching.bot.console.automation.domain.AutomationSessionDetail
import com.trenching.bot.console.automation.domain.AutomationSessionNotFoundException
import com.trenching.bot.console.automation.domain.AutomationSessionRow
import com.trenching.bot.console.automation.domain.AutomationSessionSort
import com.trenching.bot.console.automation.domain.AutomationSessionState
import com.trenching.bot.console.automation.domain.AutomationStatus
import com.trenching.bot.console.automation.domain.AutomationSweepRunPage
import com.trenching.bot.console.automation.domain.AutomationSweepRunRow
import com.trenching.bot.console.automation.domain.AutomationSweepRunTotals
import com.trenching.bot.console.automation.domain.DiscoveryCursor
import com.trenching.bot.console.automation.domain.InvalidAutomationRequestException
import com.trenching.bot.console.automation.domain.SessionHealth
import com.trenching.bot.console.automation.domain.SweepOutcomes
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationBackfillRepository
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationItemEventRepository
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationItemRepository
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationSessionRepository
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationSweepRunRepository
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationWatermarkRepository
import com.trenching.bot.console.automation.mapper.AutomationRecordMapper
import com.trenching.bot.console.solana.accounts.application.RpcAvailability
import com.trenching.bot.replay.domain.RunStatus
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.Instant
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/**
 * The automation read API for state, sessions, items and sweep runs ([AutomationDayService] reads days and their verdicts). A
 * session page reads its item counts and requests with one grouped query each ([AutomationSessionRows]), never one per row, and
 * a sweep run page reads its buys with one query. Every page holds at most [AutomationPaging.MAX_PAGE_SIZE] rows.
 */
@Service
@ConditionalOnAutomationConsole
@Transactional(readOnly = true)
class AutomationQueryService(
    private val sessions: AutomationSessionRepository,
    private val items: AutomationItemRepository,
    private val sweepRuns: AutomationSweepRunRepository,
    private val itemEvents: AutomationItemEventRepository,
    private val watermarks: AutomationWatermarkRepository,
    private val backfills: AutomationBackfillRepository,
    private val mapper: AutomationRecordMapper,
    private val sessionRows: AutomationSessionRows,
    private val itemViews: AutomationItemViews,
    private val properties: AutomationProperties,
    private val runtime: AutomationRuntime,
    private val usage: ApiUsageReports,
    private val rpc: RpcAvailability,
    @param:Qualifier(SimulationClock.NAME) private val clock: Clock,
) {
    fun status(): AutomationStatus {
        val heartbeat = runtime.heartbeat()
        val wallet = properties.wallet
        val stored = wallet?.let(watermarks::findOneByWallet)
        val mode = properties.discoveryMode()
        return AutomationStatus(
            enabled = properties.enabled,
            captureEnabled = properties.captureEnabled,
            wallet = wallet,
            sweepPlanId = properties.sweepPlan,
            zone = properties.zone,
            pollFrom = properties.pollFrom,
            pollTo = properties.pollTo,
            mode = mode,
            inPollWindow = mode.scansAt(clock.instant()),
            manualRunQueued = runtime.manualRunQueued(),
            tradingDayStart = properties.tradingDayStart,
            coveredFrom = stored?.coveredFrom,
            watermark = stored?.takeIf { mapper.toCursor(it) != DiscoveryCursor.ORIGIN }?.let(mapper::toWatermark),
            requestsLast24h = usage.report(ApiUsagePeriod.LAST_24_HOURS, null).totals.requests,
            maxRequestsPer24h = properties.maxRequestsPer24h,
            rpcConfigured = rpc.configured(),
            lastTickAt = heartbeat.lastTickAt,
            nextTickAt = heartbeat.lastTickAt?.takeIf { properties.enabled }?.plus(properties.tickInterval),
            lastDiscoveryAt = heartbeat.lastDiscoveryAt,
            discoveryProblem = heartbeat.discoveryProblem,
            openSessionId = wallet?.let { sessions.findFirstByWalletAndBackfillIdIsNullAndStateOrderByLastBuyAtDesc(it, AutomationSessionState.OPEN) }?.id,
            activeBackfillId = wallet?.let(backfills::findOneByActiveWallet)?.id,
            captureMinSignalSol = properties.captureMinSignalSol,
        )
    }

    /** [from] (inclusive) and [to] (exclusive) bound the first buy time; [health] keeps sessions with capture issues (`ISSUES`) or without any (`OK`). */
    fun sessions(page: Int, size: Int, from: Instant?, to: Instant?, health: String?, sort: String): PageResult<AutomationSessionRow> {
        val pageable = AutomationPaging.pageable(page, size)
        AutomationSessionSort.of(sort) ?: throw InvalidAutomationRequestException(SORT, "must be one of ${AutomationSessionSort.entries.map { it.value }}")
        val issues = health?.let(::sessionHealth)?.let { it == SessionHealth.ISSUES }
        val found = sessions.pageNewestFirst(from, to, properties.sweepPlan, issues, SessionHealth.ISSUE_STATES, pageable)
        return PageResult(sessionRows.of(found.content), page, pageable.pageSize, found.totalElements)
    }

    fun session(id: String): AutomationSessionDetail {
        val session = sessions.findOneById(id) ?: throw AutomationSessionNotFoundException(id)
        val sessionItems = items.findAllBySessionIdOrderByBlockTimeAscIdAsc(id, PageRequest.of(0, AutomationLimits.MAX_ITEMS_PER_SESSION)).let(itemViews::of)
        return AutomationSessionDetail(sessionRows.of(listOf(session)).single(), sessionItems)
    }

    /** One item with its sweep runs, which a plan has at most [MAX_SWEEP_RUNS] of. */
    fun item(id: String): AutomationItemDetail {
        val item = items.findOneById(id) ?: throw AutomationItemNotFoundException(id)
        val runs = sweepRuns.findAllByItemIdOrderByPlanIdAscLabelAsc(id, PageRequest.of(0, MAX_SWEEP_RUNS)).map(mapper::toSweepRun)
        return AutomationItemDetail(itemViews.of(item), runs)
    }

    /** The item's history in order, at most [AutomationLimits.MAX_EVENTS_PER_ITEM] events, which an item stays far below. */
    fun itemEvents(id: String): AutomationItemEventList {
        if (!items.existsById(id)) throw AutomationItemNotFoundException(id)
        val events = itemEvents.findAllByItemIdOrderBySeqAsc(id, PageRequest.of(0, AutomationLimits.MAX_EVENTS_PER_ITEM)).map(mapper::toEventView)
        return AutomationItemEventList(id, events)
    }

    /**
     * The sweep runs of every plan, newest buy first, filtered by [sessionId], the buy's [mint], [label], [outcome], [planId] and
     * [statuses] (`RunStatus` names; none means any). [from] (inclusive) and [to] (exclusive) bound the buy's block time, which
     * leaves out a buy without one. The status counts, the totals and the page's total all come from one grouped query over the same
     * filters but the status, and run in one repeatable-read snapshot with the page, so they cannot disagree.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun sweepRuns(
        sessionId: String?,
        mint: String?,
        label: String?,
        outcome: String?,
        planId: String?,
        statuses: Collection<String>,
        from: Instant?,
        to: Instant?,
        page: Int,
        size: Int,
    ): AutomationSweepRunPage {
        val pageable = AutomationPaging.pageable(page, size)
        if (from != null && to != null && !from.isBefore(to)) throw InvalidAutomationRequestException(FROM, "must be before to")
        if (mint != null && ConsoleAddresses.mintOrNull(mint) == null) throw InvalidAutomationRequestException(MINT, "must be a base58 mint address")
        if (outcome != null && outcome !in SweepOutcomes.KNOWN) {
            throw InvalidAutomationRequestException(OUTCOME, "must be a close, skip or refusal reason")
        }
        val selected = statuses.map(::status).toSet().ifEmpty { RunStatus.entries.toSet() }
        val found = sweepRuns.page(sessionId, mint, label, outcome, planId, selected.map { it.name }, from, to, pageable)
        val aggregates = sweepRuns.statusAggregates(sessionId, mint, label, outcome, planId, from, to).associateBy { RunStatus.valueOf(it.status) }
        val buys = items.findAllById(found.map { it.itemId }.distinct()).associateBy { it.id }
        val rows = found.map { run ->
            val buy = checkNotNull(buys[run.itemId]) { "Sweep run without its item sweepRunId=${run.id} itemId=${run.itemId}" }
            AutomationSweepRunRow(mapper.toSweepRun(run), buy.mint, buy.signature, buy.blockTime)
        }
        val counted = selected.mapNotNull { aggregates[it] }
        val totals = AutomationSweepRunTotals(
            counted.sumOf { it.runs },
            counted.fold(ZERO) { sum, row -> sum + row.realizedPnl.setScale(DecimalPolicy.SCALE, RoundingMode.UNNECESSARY) },
            counted.fold(ZERO) { sum, row -> sum + row.worstCasePnl.setScale(DecimalPolicy.SCALE, RoundingMode.UNNECESSARY) },
        )
        return AutomationSweepRunPage(
            PageResult(rows, page, pageable.pageSize, totals.rows),
            RunStatus.entries.associateWith { aggregates[it]?.runs ?: 0L },
            totals,
        )
    }

    private fun status(value: String): RunStatus =
        RunStatus.entries.firstOrNull { it.name == value } ?: throw InvalidAutomationRequestException(STATUS, "must be one of ${RunStatus.entries.joinToString()}")

    private fun sessionHealth(value: String): SessionHealth =
        SessionHealth.entries.firstOrNull { it.name == value }
            ?: throw InvalidAutomationRequestException(HEALTH, "must be one of ${SessionHealth.entries}")

    private companion object {
        const val MAX_SWEEP_RUNS = 100
        const val SORT = "sort"
        const val HEALTH = "health"
        const val MINT = "mint"
        const val OUTCOME = "outcome"
        const val STATUS = "status"
        val ZERO: BigDecimal = BigDecimal.ZERO.setScale(DecimalPolicy.SCALE)
        const val FROM = "from"
    }
}
