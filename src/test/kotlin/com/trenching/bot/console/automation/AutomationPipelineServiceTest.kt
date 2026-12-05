package com.trenching.bot.console.automation

import ch.qos.logback.classic.Level
import com.trenching.bot.chaincapture.RpcEndpointChoice
import com.trenching.bot.chaincapture.RpcEndpointTarget
import com.trenching.bot.console.solana.accounts.ScriptedRpcEndpoints
import com.trenching.bot.console.api.dto.CaptureCreateRequest
import com.trenching.bot.console.api.dto.CaptureWalletSettings
import com.trenching.bot.console.automation.AutomationFixtures.EVENING
import com.trenching.bot.console.automation.AutomationFixtures.WALLET
import com.trenching.bot.console.automation.AutomationFixtures.buy
import com.trenching.bot.console.automation.AutomationFixtures.mint
import com.trenching.bot.console.automation.AutomationFixtures.properties
import com.trenching.bot.console.automation.AutomationFixtures.signature
import com.trenching.bot.console.automation.application.AutomationCaptureCancellation
import com.trenching.bot.console.automation.application.AutomationHolds
import com.trenching.bot.console.automation.application.AutomationPipelineService
import com.trenching.bot.console.automation.application.AutomationPipelineTransaction
import com.trenching.bot.console.automation.config.AutomationProperties
import com.trenching.bot.console.automation.domain.AutomationDueItem
import com.trenching.bot.console.automation.domain.AutomationFailures
import com.trenching.bot.console.automation.domain.AutomationHoldKind
import com.trenching.bot.console.automation.domain.AutomationItemProgress
import com.trenching.bot.console.automation.domain.AutomationItemState
import com.trenching.bot.console.automation.domain.AutomationItemTrace
import com.trenching.bot.console.automation.domain.AutomationLimits
import com.trenching.bot.console.automation.domain.AutomationSessionState
import com.trenching.bot.console.automation.domain.AutomationStep
import com.trenching.bot.console.automation.domain.BackfillState
import com.trenching.bot.console.automation.domain.IllegalItemTransitionException
import com.trenching.bot.console.automation.domain.SessionCloseReason
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationBackfillEntity
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationItemEntity
import com.trenching.bot.console.automation.mapper.AutomationCaptureRequestMapperImpl
import com.trenching.bot.console.capture.CaptureAttemptRecord
import com.trenching.bot.console.capture.CaptureNames
import com.trenching.bot.console.capture.CaptureOperationRecord
import com.trenching.bot.console.capture.MutableClock
import com.trenching.bot.replay.CaptureStepCommand
import com.trenching.bot.replay.domain.CaseClassification
import com.trenching.bot.walletactivity.WalletAction
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Plan Rules 13–19 and Acceptance Criteria 5 and 8: the item pipeline over the real capture services and a scripted workflow. */
class AutomationPipelineServiceTest : AutomationDatabaseTest() {
    @TempDir lateinit var root: Path

    private val clock = MutableClock(EVENING)
    private val holds = AutomationHolds(clock)
    private val usage = FakeApiUsageReports()
    private val lookup = FakeWalletActivityLookup()
    private val properties = properties(captureEnabled = true)

    /** A backfill budget that pays for 800 discovery requests and exactly one recovery allowance. */
    private val oneOperationAfterDiscovery = properties.recovery.requests + 800L
    private lateinit var capture: CaptureHarness

    @BeforeEach
    fun startCapture() {
        capture = CaptureHarness(root, clock)
    }

    @AfterEach
    fun stopCapture() {
        capture.close()
    }

    @Test
    fun `each step runs under its own request id until the item is captured with its registered dataset`() {
        discover(buy(1, 100, EVENING))

        ticks(5)
        clock.now = EVENING.plus(MARKET_DELAY)
        ticks(10)

        val item = item(1)
        assertEquals(AutomationItemState.CAPTURED, item.state)
        assertEquals(requestId("create_session", 1), item.captureSessionId)
        assertEquals(capture.catalog.stored.keys.single(), item.datasetId)
        assertEquals(CaseClassification.QUALIFYING_DIP.name, item.classification)
        assertNull(item.operationId)
        val byStep = operations(item).filter { it.step != CaptureNames.INSPECT }.associate { it.step to it.requestId }
        assertEquals(requestId("wallet", 1), byStep[CaptureNames.WALLET])
        assertEquals(requestId("market", 1), byStep[CaptureNames.MARKET])
        assertEquals(requestId("rates", 1), byStep[CaptureNames.RATES])
        assertEquals(requestId("export", 1), byStep[CaptureNames.EXPORT])
        assertTrue(byStep.getValue(CaptureNames.QUALIFY).startsWith("qualify-"), "the export's own qualification is adopted")
    }

    @Test
    fun `a clock finer than the database's microseconds does not make an item cancel the step it starts after another ends`() {
        clock.now = EVENING.plusNanos(SUB_MICROSECOND_NANOS)
        discover(buy(1, 100, EVENING))

        ticks(5)
        clock.now = EVENING.plus(MARKET_DELAY).plusNanos(SUB_MICROSECOND_NANOS)
        ticks(10)

        val item = item(1)
        assertEquals(AutomationItemState.CAPTURED, item.state)
        assertNull(item.failureCode)
        assertTrue(operations(item).all { it.controlRequestIds.isEmpty() }, "no operation the pipeline started was cancelled by it")
    }

    @Test
    fun `an item waits to create its capture session while its wallet's discovery catch-up is in progress`() {
        discover(buy(1, 100, EVENING))
        lookup.otherTransactions += (200..224).map { signature(it) to 1000L + it }
        clock.now = EVENING.plusSeconds(600)
        val capped = discovery(lookup, properties(captureEnabled = true, maxDiscoveryPages = 1), clock)

        capped.discover()
        ticks(1)
        val duringCatchUp = item(1)
        capped.discover()
        ticks(1)

        assertEquals(AutomationItemState.DISCOVERED, duringCatchUp.state)
        assertNull(duringCatchUp.step)
        assertNull(duringCatchUp.captureSessionId)
        assertEquals(requestId("create_session", 1), item(1).captureSessionId)
    }

    @Test
    fun `the capture session is wallet plus token for the buy's mint, in full, and acquisition sends the automation's allowances`() {
        discover(buy(1, 100, EVENING))

        ticks(5)
        clock.now = EVENING.plus(MARKET_DELAY)
        ticks(2)

        val session = capture.sessions.find(requestId("create_session", 1))
        assertEquals("wallet-token", session.wallet?.scope)
        assertEquals(mint(1).value, session.wallet?.mint)
        assertEquals(WALLET, session.wallet?.wallet)
        assertEquals("FULL", session.marketAttempt?.market?.cutoffMode)
        val acquisitions = operations(item(1)).filter { it.step in setOf(CaptureNames.WALLET, CaptureNames.MARKET) }
        assertEquals(2, acquisitions.size)
        assertTrue(acquisitions.all { it.budget == properties.captureBudget() })
        assertTrue(acquisitions.all { it.recovery?.totalRequestBudget == properties.recovery.requests && it.recovery.maxAttempts == properties.recovery.attempts })
        assertEquals(mapOf(CaptureNames.WALLET to null, CaptureNames.MARKET to properties.marketMaxTransactions),
            acquisitions.associate { it.step to it.maxTransactions })
        assertEquals(listOf(properties.marketMaxTransactions),
            capture.workflow.executed.filterIsInstance<CaptureStepCommand.Markets>().map { it.request.maxTransactions })
    }

    @Test
    fun `a buy whose market window lists more trades than one buy may fetch fails at once with OVER_CAP after one market operation`() {
        capture.workflow.marketOverCap = true
        discover(buy(1, 100, EVENING))

        ticks(5)
        clock.now = EVENING.plus(MARKET_DELAY)
        ticks(4)

        val item = item(1)
        assertEquals(AutomationItemState.FAILED, item.state)
        assertEquals(AutomationStep.MARKET, item.step)
        assertEquals(1, item.stepAttempt)
        assertEquals(AutomationFailures.OVER_CAP, item.failureCode)
        assertTrue(item.failureMessage.orEmpty().contains("${properties.marketMaxTransactions}"), item.failureMessage)
        assertEquals(listOf(requestId("market", 1)), operations(item).filter { it.step == CaptureNames.MARKET }.map { it.requestId })
    }

    @Test
    fun `a retried OVER_CAP buy lists again under the raised bound on a new market attempt with the old settings and is captured`() {
        val smallerBound = AutomationProperties(enabled = true, captureEnabled = true, wallet = WALLET, marketMaxTransactions = 4000)
        capture.workflow.marketOverCap = true
        discover(buy(1, 100, EVENING))
        ticks(5, smallerBound)
        clock.now = EVENING.plus(MARKET_DELAY)
        ticks(4, smallerBound)
        val overCapAttempt = marketAttempt(1)
        assertEquals(AutomationFailures.OVER_CAP, item(1).failureCode)

        capture.workflow.marketOverCap = false
        retryTransaction.retry(item(1).id, "retry-1", captureEnabled = true, now = clock.instant())
        ticks(12)

        val item = item(1)
        assertEquals(AutomationItemState.CAPTURED, item.state)
        val attempt = assertNotNull(capture.sessions.find(requireNotNull(item.captureSessionId)).marketAttempt)
        assertNotEquals(overCapAttempt.id, attempt.id)
        assertEquals("auto-market_attempt-${item.id.take(24)}-r1-1", attempt.requestId)
        assertEquals(overCapAttempt.market, attempt.market)
        assertEquals(listOf(4000, properties.marketMaxTransactions),
            capture.workflow.executed.filterIsInstance<CaptureStepCommand.Markets>().map { it.request.maxTransactions })
    }

    @Test
    fun `a retried OVER_CAP buy keeps its market attempt while the bound it listed under is still the configured one`() {
        capture.workflow.marketOverCap = true
        discover(buy(1, 100, EVENING))
        ticks(5)
        clock.now = EVENING.plus(MARKET_DELAY)
        ticks(4)
        val overCapAttempt = marketAttempt(1)

        retryTransaction.retry(item(1).id, "retry-1", captureEnabled = true, now = clock.instant())
        ticks(4)

        assertEquals(AutomationItemState.FAILED, item(1).state)
        assertEquals(overCapAttempt.id, marketAttempt(1).id)
        assertEquals(1, capture.workflow.executed.count { it is CaptureStepCommand.Markets }, "the attempt's trades are listed once")
    }

    @Test
    fun `a qualification that failed is started again under the automation request id`() {
        capture.workflow.fail(CaptureStepCommand.Qualify::class, "REPLAY_BROKEN")
        discover(buy(1, 100, EVENING))

        ticks(5)
        clock.now = EVENING.plus(MARKET_DELAY)
        ticks(12)

        assertEquals(AutomationItemState.CAPTURED, item(1).state)
        val qualifications = operations(item(1)).filter { it.step == CaptureNames.QUALIFY }
        assertEquals(2, qualifications.size)
        assertEquals(CaptureNames.FAILED, qualifications.single { it.requestId.startsWith("qualify-") }.state)
        assertEquals(CaptureNames.SUCCEEDED, qualifications.single { it.requestId == requestId("qualify", 1, attempt = 2) }.state)
    }

    @Test
    fun `a restart while the market step runs continues the same operation and creates no second capture session`() {
        discover(buy(1, 100, EVENING))
        ticks(5)
        clock.now = EVENING.plus(MARKET_DELAY)
        pipeline().advance()
        val started = item(1)
        assertEquals(requestId("market", 1), started.operationId)
        items.save(started.apply { state = AutomationItemState.WAITING; operationId = null })

        capture.close()
        capture = CaptureHarness(root, clock)
        ticks(1)

        assertEquals(requestId("market", 1), item(1).operationId)
        assertEquals(AutomationItemState.CAPTURING, item(1).state)
        assertEquals(1, capture.store.sessions().size)
        assertEquals(listOf(requestId("market", 1)), operations(item(1)).filter { it.step == CaptureNames.MARKET }.map { it.id })
    }

    @Test
    fun `a busy capture worker makes the item wait for a later tick`() {
        discover(buy(1, 100, EVENING))
        ticks(1)
        capture.sessions.create(CaptureCreateRequest("manual-1", wallet = CaptureWalletSettings(WALLET)))

        pipeline().advance()
        val waiting = item(1)
        capture.work()
        pipeline().advance()

        assertEquals(AutomationStep.WALLET, waiting.step)
        assertNull(waiting.operationId)
        assertEquals(1, waiting.stepAttempt)
        assertEquals(requestId("wallet", 1), item(1).operationId)
    }

    @Test
    fun `the market step waits until the market delay after the buy`() {
        discover(buy(1, 100, EVENING))
        ticks(5)
        assertEquals(AutomationItemState.WAITING, item(1).state)
        assertEquals(EVENING.plus(MARKET_DELAY), item(1).nextActionAt)

        clock.now = EVENING.plus(MARKET_DELAY).minusSeconds(1)
        ticks(3)
        val early = operations(item(1)).count { it.step == CaptureNames.MARKET }
        clock.now = EVENING.plus(MARKET_DELAY)
        ticks(1)

        assertEquals(0, early)
        assertEquals(1, operations(item(1)).count { it.step == CaptureNames.MARKET })
    }

    @Test
    fun `a market operation that ends incomplete with OVER_CAP gives exactly one automation warning that names the code`() {
        capture.workflow.marketOverCap = true
        discover(buy(1, 100, EVENING))

        LogCapture().use { logs ->
            ticks(5)
            clock.now = EVENING.plus(MARKET_DELAY)
            ticks(4)

            val warnings = logs.messages(Level.WARN)
            assertEquals(1, warnings.size, warnings.toString())
            assertTrue(warnings.single().startsWith("Buy failed at the market step and will not be retried: "), warnings.single())
            assertTrue(warnings.single().contains("code=OVER_CAP"), warnings.single())
            assertTrue(warnings.single().contains("itemId=${item(1).id} mint=${mint(1).value} wallet=$WALLET"), warnings.single())
        }
    }

    @Test
    fun `a failed first attempt gives one warning with attempt 1 of 2 and the retry runs on`() {
        capture.workflow.fail(CaptureStepCommand.Wallet::class, "WALLET_BROKEN", times = 1)
        discover(buy(1, 100, EVENING))

        LogCapture().use { logs ->
            ticks(4)

            val warnings = logs.messages(Level.WARN)
            assertEquals(1, warnings.size, warnings.toString())
            assertTrue(warnings.single().startsWith("Buy capture will retry the wallet step: "), warnings.single())
            assertTrue(warnings.single().contains("code=WALLET_BROKEN step=wallet attempt=1/2"), warnings.single())
        }
    }

    @Test
    fun `a buy captured end to end logs Buy captured at info and no step-by-step info line`() {
        discover(buy(1, 100, EVENING))

        LogCapture().use { logs ->
            ticks(5)
            clock.now = EVENING.plus(MARKET_DELAY)
            ticks(10)

            val info = logs.messages(Level.INFO)
            assertEquals(AutomationItemState.CAPTURED, item(1).state)
            assertEquals(1, info.count { it.startsWith("Buy captured and registered as a dataset; the sweep runs next. datasetId=") }, info.toString())
            assertTrue(info.none { it.contains("item advanced") }, info.toString())
            assertTrue(logs.events.none { it.formattedMessage.contains("automation item advanced") })
            assertTrue(logs.at(Level.DEBUG).any { it.formattedMessage.startsWith("Capture session created.") })
        }
    }

    @Test
    fun `a buy found and captured first time writes only its discovery, session, found and captured lines at info and above in the whole application`() {
        LogCapture("com.trenching.bot", Level.INFO).use { logs ->
            discover(buy(1, 100, EVENING))
            ticks(5)
            clock.now = EVENING.plus(MARKET_DELAY)
            ticks(10)

            assertEquals(AutomationItemState.CAPTURED, item(1).state)
            val lines = logs.events.map { it.formattedMessage }
            val expected = listOf("Session opened.", "Discovery found 1 new buy.", "Buy found.", "Buy captured and registered as a dataset; the sweep runs next.")
            assertEquals(expected.size, lines.size, lines.toString())
            expected.forEach { sentence -> assertEquals(1, lines.count { it.startsWith("$sentence ") }, "$sentence in $lines") }
            assertTrue(lines.all { it.contains("wallet=$WALLET") }, lines.toString())
        }
    }

    @Test
    fun `a failed step is retried once under the next attempt and then fails the item with the operation's code`() {
        capture.workflow.fail(CaptureStepCommand.Wallet::class, "WALLET_BROKEN", times = 2)
        discover(buy(1, 100, EVENING))

        ticks(6)

        val item = item(1)
        assertEquals(AutomationItemState.FAILED, item.state)
        assertEquals(AutomationStep.WALLET, item.step)
        assertEquals(2, item.stepAttempt)
        assertEquals("WALLET_BROKEN", item.failureCode)
        assertTrue(item.failureMessage.orEmpty().contains("WALLET_BROKEN"), item.failureMessage)
        assertNull(item.nextActionAt)
        assertEquals(listOf(requestId("wallet", 1), requestId("wallet", 1, attempt = 2)),
            operations(item).filter { it.step == CaptureNames.WALLET }.map { it.requestId }.sorted())
    }

    @Test
    fun `items wait blocked while the day's requests leave no room for an operation and start once they do`() {
        discover(buy(1, 100, EVENING), buy(2, 101, EVENING.plusSeconds(60)))
        usage.lastDay = properties.maxRequestsPer24h - properties.recovery.requests + 1

        ticks(3)
        val blocked = listOf(item(1), item(2))
        val walletsWhileBlocked = blocked.sumOf { operations(it).count { op -> op.step == CaptureNames.WALLET } }
        usage.lastDay = properties.maxRequestsPer24h - properties.recovery.requests
        pipeline().advance()

        assertEquals(listOf(AutomationItemState.BLOCKED_BUDGET, AutomationItemState.BLOCKED_BUDGET), blocked.map { it.state })
        assertEquals(listOf(AutomationStep.WALLET, AutomationStep.WALLET), blocked.map { it.step })
        assertEquals(0, walletsWhileBlocked)
        assertEquals(AutomationItemState.CAPTURING, item(1).state)
        assertEquals(requestId("wallet", 1), item(1).operationId)
        assertEquals(AutomationItemState.BLOCKED_BUDGET, item(2).state, "one operation at a time, oldest buy first")
    }

    @Test
    fun `100 live items held by the request cap in one tick give one warning and no line per item`() {
        sessions.save(AutomationRows.session("session-live", AutomationSessionState.OPEN, EVENING))
        (1..100).forEach { items.save(AutomationRows.item(it, "session-live", blockTime = EVENING.minusSeconds(3600L + it), nextActionAt = EVENING)) }
        ticks(1)
        usage.lastDay = properties.maxRequestsPer24h

        LogCapture().use { logs ->
            ticks(3)

            val warnings = logs.messages(Level.WARN)
            assertEquals(100, items.findAll().count { it.state == AutomationItemState.BLOCKED_BUDGET })
            assertEquals(
                listOf("Capture paused: the 24-hour request cap is used up; waiting buys go on as older requests age out. requestsLast24h=${properties.maxRequestsPer24h} " +
                    "cap=${properties.maxRequestsPer24h} waiting=100"),
                warnings,
            )
            assertTrue(logs.events.none { it.formattedMessage.contains("request cap reached") }, logs.messages(Level.INFO).toString())
        }
    }

    @Test
    fun `when the cap has room again an item starts, and the hold ends with one info after it stayed clear for the settle time`() {
        discover(buy(1, 100, EVENING), buy(2, 101, EVENING.plusSeconds(60)))
        usage.lastDay = properties.maxRequestsPer24h
        ticks(3)

        LogCapture().use { logs ->
            usage.lastDay = 0
            ticks(1)
            assertTrue(logs.at(Level.INFO).none { it.formattedMessage.startsWith("Capture resumed") }, "a hold must stay clear for a while before it is over")
            clock.now = clock.now.plus(AutomationLimits.HOLD_SETTLE).plusSeconds(60)
            ticks(1)

            assertEquals(1, logs.messages(Level.INFO).count { it.startsWith("Capture resumed: the request cap has room again after ") }, logs.messages(Level.INFO).toString())
        }
    }

    @Test
    fun `a cap hold whose blocked items left by another route starts clearing and ends after the settle time though nothing was admitted`() {
        discover(buy(1, 100, EVENING), buy(2, 101, EVENING.plusSeconds(60)))
        usage.lastDay = properties.maxRequestsPer24h
        ticks(3)
        assertEquals(listOf(AutomationHoldKind.REQUEST_CAP), holds.current().map { it.kind })

        LogCapture().use { logs ->
            items.findAll().forEach { it.state = AutomationItemState.FAILED; items.save(it) }
            ticks(1)
            assertEquals(emptyList(), holds.current(), "no due item waits for the cap any more")
            assertTrue(logs.at(Level.INFO).none { it.formattedMessage.startsWith("Capture resumed") }, "it must stay clear for a while first")
            clock.now = clock.now.plus(AutomationLimits.HOLD_SETTLE).plusSeconds(60)
            ticks(1)

            assertEquals(1, logs.messages(Level.INFO).count { it.startsWith("Capture resumed: the request cap has room again after ") }, logs.messages(Level.INFO).toString())
        }
    }

    @Test
    fun `a backfill item refused by the cap itself is a request cap hold, not a backfill reserve hold`() {
        backfillItem(50, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(3)))
        usage.lastDay = properties.maxRequestsPer24h

        LogCapture().use { logs ->
            ticks(3)

            assertEquals(1, logs.at(Level.WARN).size, logs.messages(Level.WARN).toString())
            assertTrue(logs.messages(Level.WARN).single().startsWith("Capture paused: the 24-hour request cap is used up;"), logs.messages(Level.WARN).single())
            assertEquals(listOf(AutomationHoldKind.REQUEST_CAP), holds.current().map { it.kind })
        }
    }

    @Test
    fun `a backfill item refused only by the reserve is a backfill reserve hold, and a live item admitted meanwhile does not end it`() {
        backfillItem(50, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(3)))
        usage.lastDay = properties.maxRequestsPer24h - properties.backfillReserveRequests - properties.recovery.requests + 1

        LogCapture().use { logs ->
            ticks(3)

            assertEquals(1, logs.at(Level.WARN).size, logs.messages(Level.WARN).toString())
            assertTrue(logs.messages(Level.WARN).single().startsWith("Backfill capture paused: only the live reserve is left under the request cap."), logs.messages(Level.WARN).single())
            assertEquals(listOf(AutomationHoldKind.BACKFILL_RESERVE), holds.current().map { it.kind })
        }
    }

    @Test
    fun `with reference rates off the rates step is held under its own hold and says why once`() {
        capture.close()
        capture = CaptureHarness(root, clock, ratesConfigured = false)
        discover(buy(1, 100, EVENING))

        LogCapture().use { logs ->
            ticks(5)
            clock.now = EVENING.plus(MARKET_DELAY)
            ticks(10)

            assertEquals(AutomationStep.RATES, item(1).step)
            assertEquals(listOf("Capture paused: the capture console is not configured (Reference rate capture is disabled). waiting=1"), logs.messages(Level.WARN))
            assertEquals(listOf(AutomationHoldKind.RATES_NOT_CONFIGURED), holds.current().map { it.kind })
        }
    }

    @Test
    fun `a capture console that is not configured gives one warning however many ticks pass`() {
        capture.close()
        capture = CaptureHarness(root, clock, rpcConfigured = false)
        discover(buy(1, 100, EVENING))

        LogCapture().use { logs ->
            ticks(60)

            assertEquals(1, logs.at(Level.WARN).size, logs.messages(Level.WARN).toString())
            assertTrue(logs.messages(Level.WARN).single().startsWith("Capture paused: the capture console is not configured ("), logs.messages(Level.WARN).single())
            assertTrue(logs.messages(Level.WARN).single().endsWith(" waiting=1"), logs.messages(Level.WARN).single())
        }
    }

    @Test
    fun `an illegal transition is refused and leaves the item unchanged`() {
        discover(buy(1, 100, null))
        val failed = item(1)
        val progress = records.toProgress(failed)

        val refused = assertFailsWith<IllegalItemTransitionException> {
            pipelineTransaction.record(failed.id, progress, progress.copy(state = AutomationItemState.CAPTURING), null, EVENING)
        }

        assertTrue(refused.message.orEmpty().contains("from=FAILED to=CAPTURING"), refused.message)
        assertEquals(AutomationItemState.FAILED, item(1).state)
    }

    @Test
    fun `a buy whose first buy the wallet capture cannot prove is skipped and never captured further`() {
        capture.workflow.verdictClassification = CaseClassification.FIRST_BUY_UNPROVEN
        discover(buy(1, 100, EVENING))

        ticks(4)
        clock.now = EVENING.plus(MARKET_DELAY)
        ticks(3)

        val item = item(1)
        assertEquals(AutomationItemState.SKIPPED_NOT_FIRST_BUY, item.state)
        assertEquals(CaseClassification.FIRST_BUY_UNPROVEN.name, item.classification)
        assertEquals(0, operations(item).count { it.step == CaptureNames.MARKET })
    }

    @Test
    fun `a manual close abandons the pending items, ignores the running operation's result and changes nothing when repeated`() {
        discover(buy(1, 100, EVENING), buy(2, 101, EVENING.plusSeconds(60)))
        ticks(1)
        pipeline().advance()
        val running = item(1).operationId
        val sessionId = item(1).sessionId
        val closing = sessionService(properties, clock, capture.operations)

        closing.close(sessionId, "close-1")
        capture.work()
        clock.now = EVENING.plus(Duration.ofMinutes(5))
        ticks(3)
        val again = closing.close(sessionId, "close-2")

        assertEquals(requestId("wallet", 1), running)
        assertEquals(CaptureNames.SUCCEEDED, capture.operations.find(requestId("create_session", 1), requestId("wallet", 1)).state)
        assertEquals(listOf(AutomationItemState.ABANDONED, AutomationItemState.ABANDONED), listOf(item(1).state, item(2).state))
        assertEquals(running, item(1).operationId)
        assertEquals(0, operations(item(2)).count { it.step == CaptureNames.WALLET })
        assertEquals(EVENING, again.session.session.closedAt)
        assertEquals(AutomationSessionState.CLOSED, again.session.session.state)
    }

    @Test
    fun `an item of a closed session, discovered while capture was off, is captured once capture is on, and its session stays closed`() {
        discover(buy(1, 100, EVENING))
        sessions.findAll().forEach { it.state = AutomationSessionState.CLOSED; it.closeReason = SessionCloseReason.IDLE; sessions.save(it) }

        ticks(5)
        sessionService(properties, clock, capture.operations).closeIdleSessions()

        assertEquals(1, operations(item(1)).count { it.step == CaptureNames.WALLET }, "the phase 0 backlog is captured like any item")
        assertNotNull(item(1).captureSessionId)
        assertEquals(AutomationSessionState.CLOSED, sessions.findAll().single().state, "a session never reopens")
    }

    @Test
    fun `tonight's live items go before the phase 0 backlog of closed sessions, which goes before a backfill's items`() {
        discover(buy(1, 100, EVENING))
        sessions.save(AutomationRows.session("old-night", AutomationSessionState.CLOSED, EVENING.minus(Duration.ofDays(2))))
        items.save(AutomationRows.item(60, "old-night", blockTime = EVENING.minus(Duration.ofDays(2)), nextActionAt = EVENING))
        backfillItem(50, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(5)))

        val due = pipelineTransaction.due(EVENING).map { it.id }

        assertEquals(listOf(item(1).id, "item-60", "item-50"), due)
    }

    @Test
    fun `in discovery-only mode the pipeline captures nothing`() {
        discover(buy(1, 100, EVENING))

        pipeline(properties(captureEnabled = false)).advance()
        capture.work()

        assertEquals(AutomationItemState.DISCOVERED, item(1).state)
        assertTrue(capture.store.sessions().isEmpty())
    }

    @Test
    fun `each item records its capture's requests when a step ends and its session row sums them`() {
        discover(buy(1, 100, EVENING), buy(2, 101, EVENING.plusSeconds(60)))
        usage.byCapture[requestId("create_session", 1)] = 120
        usage.byCapture[requestId("create_session", 2)] = 80

        ticks(6)

        assertEquals(120, item(1).requestsUsed)
        assertEquals(80, item(2).requestsUsed)
        val query = query(properties, clock, usage)
        assertEquals(120, query.item(item(1).id).item.requestsUsed)
        assertEquals(200L, query.sessions(0, 10, null, null, null, "createdAt,desc").items.single().requestsUsed)
        assertEquals(200L, query.session(item(1).sessionId).session.requestsUsed)
    }

    @Test
    fun `an item whose capture session was deleted from the console fails with CAPTURE_NOT_FOUND instead of erroring every tick`() {
        discover(buy(1, 100, EVENING))
        ticks(1)
        capture.sessions.delete(item(1).captureSessionId ?: error("created"))

        ticks(2)

        val item = item(1)
        assertEquals(AutomationItemState.FAILED, item.state)
        assertEquals(AutomationFailures.CAPTURE_NOT_FOUND, item.failureCode)
        assertEquals(AutomationStep.WALLET, item.step)
        assertEquals(1, item.stepAttempt)
        assertNull(item.nextActionAt)
    }

    @Test
    fun `an item whose followed operation was deleted with its capture fails with CAPTURE_NOT_FOUND`() {
        discover(buy(1, 100, EVENING))
        ticks(1)
        pipeline().advance()
        val followed = item(1).operationId
        capture.work()
        capture.sessions.delete(item(1).captureSessionId ?: error("created"))

        pipeline().advance()

        assertEquals(requestId("wallet", 1), followed)
        assertEquals(AutomationItemState.FAILED, item(1).state)
        assertEquals(AutomationFailures.CAPTURE_NOT_FOUND, item(1).failureCode)
        assertEquals(followed, item(1).operationId)
    }

    @Test
    fun `without an RPC URL the item waits at its wallet step with no attempt charged`() {
        capture.close()
        capture = CaptureHarness(root, clock, rpcConfigured = false)
        discover(buy(1, 100, EVENING))

        ticks(4)

        val item = item(1)
        assertEquals(AutomationItemState.CAPTURING, item.state)
        assertEquals(AutomationStep.WALLET, item.step)
        assertEquals(1, item.stepAttempt)
        assertNull(item.failureCode)
        assertNull(item.operationId)
        assertEquals(0, operations(item).count { it.step == CaptureNames.WALLET })
    }

    @Test
    fun `while no RPC account has credits the item waits at its wallet step with no attempt charged and one warning however many ticks pass`() {
        val endpoints = ScriptedRpcEndpoints(RpcEndpointChoice.OutOfCredits)
        capture.close()
        capture = CaptureHarness(root, clock, endpoints = endpoints)
        discover(buy(1, 100, EVENING))

        LogCapture().use { logs ->
            ticks(30)

            val item = item(1)
            assertEquals(AutomationItemState.CAPTURING, item.state)
            assertEquals(AutomationStep.WALLET, item.step)
            assertEquals(1, item.stepAttempt)
            assertNull(item.failureCode)
            assertNull(item.operationId)
            assertEquals(0, operations(item).count { it.step == CaptureNames.WALLET })
            assertEquals(listOf("Capture paused: no RPC account has credits left; waiting buys go on once one has credits again. waiting=1"), logs.messages(Level.WARN))
            assertEquals(listOf(AutomationHoldKind.RPC_CREDITS), holds.current().map { it.kind })
        }
    }

    @Test
    fun `an operation in flight when the last account runs out fails that attempt with CREDITS_EXHAUSTED, then the buy is held with no further attempt charged`() {
        val endpoints = ScriptedRpcEndpoints(RpcEndpointChoice.Use(RpcEndpointTarget("primary", "https://primary.example.test/?api-key=PRIMARY-KEY")))
        capture.close()
        capture = CaptureHarness(root, clock, endpoints = endpoints)
        capture.workflow.fail(CaptureStepCommand.Wallet::class, "CREDITS_EXHAUSTED")
        discover(buy(1, 100, EVENING))
        ticks(2)

        val failedOperation = operations(item(1)).single { it.step == CaptureNames.WALLET }
        assertEquals(CaptureNames.FAILED, failedOperation.state)
        assertEquals("CREDITS_EXHAUSTED", failedOperation.code)

        endpoints.choice = RpcEndpointChoice.OutOfCredits
        ticks(30)

        val item = item(1)
        assertEquals(AutomationItemState.CAPTURING, item.state)
        assertEquals(AutomationStep.WALLET, item.step)
        assertEquals(2, item.stepAttempt, "the failed attempt was charged once; the held retry charges nothing")
        assertNull(item.operationId, "no operation is running for the held retry")
        assertEquals(1, operations(item).count { it.step == CaptureNames.WALLET }, "no further operation was started")
        assertEquals(listOf(AutomationHoldKind.RPC_CREDITS), holds.current().map { it.kind })
    }

    @Test
    fun `a buy whose last attempt runs into exhausted credits ends FAILED with CREDITS_EXHAUSTED`() {
        capture.workflow.fail(CaptureStepCommand.Wallet::class, "CREDITS_EXHAUSTED", times = 2)
        discover(buy(1, 100, EVENING))

        ticks(6)

        val item = item(1)
        assertEquals(AutomationItemState.FAILED, item.state)
        assertEquals(2, item.stepAttempt)
        assertEquals("CREDITS_EXHAUSTED", item.failureCode)
    }

    @Test
    fun `an operation waiting for its own automatic retry that resumes while every account is out fails that attempt`() {
        val endpoints = ScriptedRpcEndpoints(RpcEndpointChoice.Use(RpcEndpointTarget("primary", "https://primary.example.test/?api-key=PRIMARY-KEY")))
        capture.close()
        capture = CaptureHarness(root, clock, endpoints = endpoints)
        capture.workflow.fail(CaptureStepCommand.Wallet::class, "UNAVAILABLE")
        discover(buy(1, 100, EVENING))
        ticks(2)
        val waiting = operations(item(1)).single { it.step == CaptureNames.WALLET }
        assertEquals(CaptureNames.WAITING_RETRY, waiting.state)

        endpoints.choice = RpcEndpointChoice.OutOfCredits
        capture.workflow.fail(CaptureStepCommand.Wallet::class, "CREDITS_EXHAUSTED")
        while (capture.retries.pending.isNotEmpty()) capture.retries.runNext()
        capture.work()

        val resumed = operations(item(1)).single { it.step == CaptureNames.WALLET }
        assertEquals(CaptureNames.FAILED, resumed.state)
        assertEquals("CREDITS_EXHAUSTED", resumed.code)
        assertEquals(2, capture.workflow.executed.count { it is CaptureStepCommand.Wallet })
    }

    @Test
    fun `when an account has credits again the item starts its wallet step and the hold ends with one info after the settle time`() {
        val endpoints = ScriptedRpcEndpoints(RpcEndpointChoice.OutOfCredits)
        capture.close()
        capture = CaptureHarness(root, clock, endpoints = endpoints)
        discover(buy(1, 100, EVENING))
        ticks(3)

        LogCapture().use { logs ->
            endpoints.choice = RpcEndpointChoice.Use(RpcEndpointTarget("backup", "https://backup.example.test/?api-key=BACKUP-KEY"))
            ticks(1)
            assertTrue(logs.at(Level.INFO).none { it.formattedMessage.startsWith("Capture resumed") }, "a hold must stay clear for a while before it is over")
            assertEquals(1, operations(item(1)).count { it.step == CaptureNames.WALLET })
            clock.now = clock.now.plus(AutomationLimits.HOLD_SETTLE).plusSeconds(60)
            ticks(1)

            assertEquals(1, logs.messages(Level.INFO).count { it.startsWith("Capture resumed: an RPC account has credits again after ") }, logs.messages(Level.INFO).toString())
            assertEquals(emptyList(), holds.current())
            assertEquals(1, item(1).stepAttempt)
        }
    }

    @Test
    fun `a manual close cancels the abandoned item's operation waiting for its retry, and only operations the cap admitted run after`() {
        capture.workflow.fail(CaptureStepCommand.Wallet::class, "UNAVAILABLE")
        discover(buy(1, 100, EVENING))
        ticks(1)
        pipeline().advance()
        capture.work()
        val abandoned = item(1)
        val captureSessionId = abandoned.captureSessionId ?: error("created")
        val waitingRetry = capture.operations.find(captureSessionId, abandoned.operationId ?: error("started"))

        sessionService(properties, clock, capture.operations).close(abandoned.sessionId, "close-1")
        discover(buy(2, 300, EVENING.plus(Duration.ofHours(3))))
        usage.lastDay = properties.maxRequestsPer24h - properties.recovery.requests
        ticks(2)
        while (capture.retries.pending.isNotEmpty()) capture.retries.runNext()
        capture.work()

        assertEquals(CaptureNames.WAITING_RETRY, waitingRetry.state)
        val cancelled = capture.operations.find(captureSessionId, waitingRetry.id)
        assertEquals(CaptureNames.CANCELLED, cancelled.state)
        assertEquals(AutomationItemState.ABANDONED, item(1).state)
        assertEquals(requestId("wallet", 2), item(2).operationId)
        assertEquals(2, capture.workflow.executed.count { it is CaptureStepCommand.Wallet }, "the abandoned operation never ran again")
    }

    @Test
    fun `an operation started for an item a manual close abandoned meanwhile is cancelled at once`() {
        discover(buy(1, 100, EVENING))
        ticks(1)
        val closingDuringTick = object : AutomationPipelineTransaction(items, backfills, records, itemEventWriter, buyNotifier) {
            override fun due(now: Instant): List<AutomationDueItem> =
                pipelineTransaction.due(now).onEach { sessionTransaction.closeManually(it.sessionId, "close-1", now) }

            override fun record(itemId: String, expected: AutomationItemProgress, next: AutomationItemProgress, requestsUsed: Int?, now: Instant, trace: AutomationItemTrace): Boolean =
                pipelineTransaction.record(itemId, expected, next, requestsUsed, now, trace)
        }

        pipeline(transaction = closingDuringTick).advance()

        val started = capture.store.operations(item(1).captureSessionId ?: error("created")).single { it.step == CaptureNames.WALLET }
        assertEquals(AutomationItemState.ABANDONED, item(1).state)
        assertNull(item(1).operationId)
        assertEquals(CaptureNames.CANCEL_REQUESTED, started.control)
        assertEquals(listOf("cancel:auto-cancel-wallet-${item(1).id.take(24)}-1"), started.controlRequestIds)
    }

    @Test
    fun `a live item is captured before an older item of a backfill whose scan is over`() {
        discover(buy(1, 100, EVENING))
        backfillItem(50, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(3)))

        ticks(2)

        assertEquals(1, operations(item(1)).count { it.step == CaptureNames.WALLET })
        assertNotNull(item(50).captureSessionId, "its capture session is made, which needs no capture operation")
        assertEquals(0, operations(item(50)).count { it.step == CaptureNames.WALLET }, "the single capture worker went to the live item first")
    }

    @Test
    fun `a backfill's items are captured oldest buy first once no live item is due`() {
        val backfill = backfillItem(50, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(2)))
        backfillItem(51, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(3)), backfillId = backfill)

        ticks(2)

        assertEquals(1, operations(item(51)).count { it.step == CaptureNames.WALLET })
        assertEquals(0, operations(item(50)).count { it.step == CaptureNames.WALLET })
    }

    @Test
    fun `an item of a backfill that is still scanning waits, since an earlier buy of its mint may still replace it`() {
        backfillItem(50, BackfillState.SCANNING, EVENING.minus(Duration.ofDays(3)))

        ticks(4)

        assertEquals(AutomationItemState.DISCOVERED, item(50).state)
        assertNull(item(50).captureSessionId)
    }

    @Test
    fun `a backfill's capture step waits blocked while the day's total plus one allowance would eat into the reserve, and starts once it fits`() {
        backfillItem(50, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(3)))
        usage.lastDay = properties.maxRequestsPer24h - properties.backfillReserveRequests - properties.recovery.requests + 1

        ticks(3)
        val blocked = item(50)
        val walletsWhileBlocked = operations(blocked).count { it.step == CaptureNames.WALLET }
        usage.lastDay -= 1
        ticks(2)

        assertEquals(AutomationItemState.BLOCKED_BUDGET, blocked.state)
        assertEquals(0, walletsWhileBlocked)
        assertEquals(1, operations(item(50)).count { it.step == CaptureNames.WALLET })
    }

    @Test
    fun `a live item at the total that blocks a backfill's step still starts, since the reserve is kept for it`() {
        discover(buy(1, 100, EVENING))
        usage.lastDay = properties.maxRequestsPer24h - properties.backfillReserveRequests - properties.recovery.requests + 1

        ticks(3)

        assertEquals(1, operations(item(1)).count { it.step == CaptureNames.WALLET })
    }

    @Test
    fun `an operation is started while the backfill's spend plus one recovery allowance stays within its budget`() {
        backfillItem(50, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(3)), requestBudget = oneOperationAfterDiscovery, discoveryRequests = 800)

        ticks(2)

        assertEquals(1, operations(item(50)).count { it.step == CaptureNames.WALLET })
        assertEquals(AutomationItemState.CAPTURING, item(50).state)
    }

    @Test
    fun `an item whose backfill cannot pay another operation fails unscored with the backfill budget code, and the backfill stops once nothing is left`() {
        val backfill = backfillItem(50, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(3)), requestBudget = oneOperationAfterDiscovery, discoveryRequests = 801)
        backfillItem(51, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(2)), backfillId = backfill, requestBudget = oneOperationAfterDiscovery, discoveryRequests = 801)

        ticks(4)
        backfillService(properties, clock, capture.operations).settle()

        listOf(50, 51).forEach {
            assertEquals(AutomationItemState.FAILED, item(it).state)
            assertEquals(AutomationFailures.BACKFILL_BUDGET, item(it).failureCode)
            assertEquals(AutomationStep.WALLET, item(it).step)
            assertEquals(0, operations(item(it)).count { op -> op.step == CaptureNames.WALLET })
        }
        assertEquals(BackfillState.STOPPED_BUDGET, backfills.findById(backfill).orElseThrow().state)
        assertNull(backfills.findById(backfill).orElseThrow().activeWallet)
    }

    @Test
    fun `a backfill whose budget stops its items warns once that the budget is spent, never again for later items, and the items' own lines are debug`() {
        val backfill = backfillItem(50, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(3)), requestBudget = oneOperationAfterDiscovery, discoveryRequests = 801)
        backfillItem(51, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(2)), backfillId = backfill, requestBudget = oneOperationAfterDiscovery, discoveryRequests = 801)

        LogCapture().use { logs ->
            ticks(4)

            assertEquals(
                listOf("Backfill stopped capturing: its request budget is spent. backfillId=$backfill requestBudget=$oneOperationAfterDiscovery requestsSpent=801 itemsStopped=2"),
                logs.messages(Level.WARN),
            )
            val itemLines = logs.messages(Level.DEBUG).filter { it.startsWith("Buy failed at the wallet step and will not be retried: the backfill's request budget") }
            assertEquals(2, itemLines.size, logs.messages(Level.DEBUG).toString())
            assertTrue(logs.at(Level.INFO).none { it.formattedMessage.startsWith("Buy failed") })

            backfillItem(52, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(1)), backfillId = backfill, requestBudget = oneOperationAfterDiscovery, discoveryRequests = 801)
            logs.clear()
            ticks(4)

            assertEquals(AutomationFailures.BACKFILL_BUDGET, item(52).failureCode)
            assertEquals(emptyList(), logs.at(Level.WARN), "the budget was already said to be spent")
        }
    }

    @Test
    fun `cancelling a backfill abandons its item and cancels the capture operation the item had started`() {
        val backfill = backfillItem(50, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(3)))
        ticks(1)
        pipeline().advance()
        val started = capture.store.operations(item(50).captureSessionId ?: error("created")).single { it.step == CaptureNames.WALLET }

        backfillService(properties, clock, capture.operations).cancel(backfill, "cancel-1")

        assertEquals(AutomationItemState.ABANDONED, item(50).state)
        assertEquals(CaptureNames.CANCEL_REQUESTED, capture.store.operations(item(50).captureSessionId ?: error("created")).single { it.id == started.id }.control)
        assertEquals(BackfillState.CANCELLED, backfills.findById(backfill).orElseThrow().state)
    }

    @Test
    fun `the spend counts the captures the backfill's items have used so far`() {
        val budget = properties.recovery.requests + 1300L
        val backfill = backfillItem(50, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(3)), requestBudget = budget)
        backfillItem(51, BackfillState.CAPTURING, EVENING.minus(Duration.ofDays(2)), backfillId = backfill, requestBudget = budget)
        items.findAll().single { it.id == "item-50" }.let { items.save(it.also { done -> done.state = AutomationItemState.SIMULATED; done.requestsUsed = 1301 }) }

        ticks(3)

        assertEquals(AutomationFailures.BACKFILL_BUDGET, item(51).failureCode, "1,301 spent plus one recovery allowance passes the allowance plus 1,300")
    }

    private fun pipeline(settings: AutomationProperties = properties, transaction: AutomationPipelineTransaction = pipelineTransaction) =
        AutomationPipelineService(transaction, discoveryTransaction, capture.sessions, capture.operations, capture.datasets, AutomationCaptureCancellation(capture.operations),
            AutomationCaptureRequestMapperImpl(), usage, settings, holds, clock)

    /** One scheduler tick after another, each followed by the capture worker running what was queued. */
    private fun ticks(count: Int, settings: AutomationProperties = properties) = repeat(count) {
        pipeline(settings).advance()
        capture.work()
    }

    /** An item of a backfill in [state] with the budget given, in a closing session of its own; returns the backfill's id. */
    private fun backfillItem(
        n: Int,
        state: BackfillState,
        blockTime: Instant,
        backfillId: String = "bf-$n",
        requestBudget: Long = 20_000,
        discoveryRequests: Long = 0,
    ): String {
        if (!backfills.existsById(backfillId)) {
            backfills.save(AutomationBackfillEntity(backfillId, "req-$backfillId", WALLET, if (state.active) WALLET else null, LocalDate.parse("2026-10-29"),
                LocalDate.parse("2026-10-30"), blockTime.minusSeconds(3600), blockTime.plusSeconds(3600), false, null, null, requestBudget, state, EVENING, EVENING)
                .also { it.discoveryRequests = discoveryRequests })
        }
        sessions.save(AutomationRows.session("session-$n", AutomationSessionState.CLOSING, blockTime).also { it.backfillId = backfillId })
        items.save(AutomationRows.item(n, "session-$n", blockTime = blockTime, nextActionAt = EVENING).also { it.backfillId = backfillId })
        return backfillId
    }

    private fun discover(vararg buys: WalletAction) {
        lookup.actions += buys
        discovery(lookup, properties, clock).discover()
    }

    private fun item(n: Int): AutomationItemEntity = items.findAll().single { it.signature == signature(n).value }

    private fun marketAttempt(n: Int): CaptureAttemptRecord =
        assertNotNull(capture.sessions.find(requireNotNull(item(n).captureSessionId)).marketAttempt)

    private fun operations(item: AutomationItemEntity): List<CaptureOperationRecord> =
        item.captureSessionId?.let { capture.store.operations(it) }.orEmpty()

    private fun requestId(step: String, n: Int, attempt: Int = 1): String = "auto-$step-${item(n).id.take(24)}-$attempt"

    private companion object {
        val MARKET_DELAY: Duration = Duration.ofMinutes(35)

        /** A system clock's 100 ns resolution on Windows: finer than the microseconds PostgreSQL keeps. */
        const val SUB_MICROSECOND_NANOS = 123_456_789L
    }
}
