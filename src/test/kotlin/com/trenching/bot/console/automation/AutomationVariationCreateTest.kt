package com.trenching.bot.console.automation

import com.trenching.bot.console.automation.AutomationDaySeed.Companion.local
import com.trenching.bot.console.automation.AutomationFixtures.properties
import com.trenching.bot.console.automation.AutomationVariationRequests.body
import com.trenching.bot.console.automation.AutomationVariationRequests.config
import com.trenching.bot.console.automation.AutomationVariationRequests.request
import com.trenching.bot.console.automation.api.dto.AutomationVariationConfigRequest
import com.trenching.bot.console.application.ConsoleConfigValidator
import com.trenching.bot.console.automation.application.AutomationVariationService
import com.trenching.bot.console.automation.application.AutomationVariationTransaction
import com.trenching.bot.console.automation.application.AutomationVariationViews
import com.trenching.bot.console.automation.domain.AutomationIds
import com.trenching.bot.console.automation.domain.AutomationItemEventKind
import com.trenching.bot.console.automation.domain.AutomationItemState
import com.trenching.bot.console.automation.domain.AutomationLimits
import com.trenching.bot.console.automation.domain.AutomationSessionState
import com.trenching.bot.console.automation.domain.InvalidAutomationRequestException
import com.trenching.bot.console.automation.domain.InvalidVariationConfigException
import com.trenching.bot.console.automation.domain.SweepPlans
import com.trenching.bot.console.automation.domain.VariationDuplicateException
import com.trenching.bot.console.automation.domain.VariationEditRules
import com.trenching.bot.console.automation.domain.VariationLimitReachedException
import com.trenching.bot.console.automation.domain.VariationRequestReusedException
import com.trenching.bot.console.automation.domain.VariationState
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationItemEventEntity
import com.trenching.bot.console.capture.MutableClock
import com.trenching.bot.strategy.domain.ReferencePoint
import com.trenching.bot.strategy.domain.SimulationConfig
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.OptimisticLockingFailureException
import tools.jackson.module.kotlin.readValue

/** Variations plan Key Decisions 3 to 5 and Domain Rules 5 to 8, flat-label versions: a new variation under the label of its sequence number. */
class AutomationVariationCreateTest : AutomationDatabaseTest() {
    private val clock = MutableClock(local("2026-11-26", "13:00"))
    private val plan = SweepPlans.DECU_SWEEP_1
    private val legacy by lazy { AutomationVariationRows(variationRows, variationMapper) }
    private val json = AutomationVariationRequests.json

    @Test
    fun `a new variation takes the label of its sequence number, is active from now, replaces nothing and keeps its request id`() {
        val result = service().create(request("req-1", config("80", "50")))

        val created = result.variation
        assertTrue(result.created)
        assertEquals(listOf("V10", 10, VariationState.ACTIVE, null), listOf(created.variation.label, created.variation.seq,
            created.variation.state, created.variation.replacesLabel))
        assertEquals(listOf(clock.instant(), null, null), listOf(created.variation.activeFrom, created.variation.passiveSince, created.variation.replacedByLabel))
        assertEquals(listOf("takeProfitBps", "stopLossBps"), created.differsFromAgreed)
        assertEquals(emptyList(), created.changedFromReplaced)
        assertEquals(11, variationRows.count())
        assertEquals("req-1", variationRows.findOneByPlanIdAndLabel(plan.id, "V10")?.requestId)
        assertEquals(created.variation, service().findView("V10").variation)
        assertEquals(plan.entries.map { it.label } + "V10", service().activePlan().entries.map { it.label })
    }

    @Test
    fun `a new variation created with the slot-close reference stores it, reads it back and differs from the agreed configuration in it`() {
        val created = service().create(request("req-1", withReferencePoint(config("80", "50"), "BUY_SLOT_CLOSE"))).variation

        assertEquals(ReferencePoint.BUY_SLOT_CLOSE, created.variation.config.referencePoint)
        assertEquals(listOf("takeProfitBps", "stopLossBps", "referencePoint"), created.differsFromAgreed)
        assertEquals(ReferencePoint.BUY_SLOT_CLOSE, variationRows.findOneByPlanIdAndLabel(plan.id, "V10")?.referencePoint)
        assertEquals(ReferencePoint.BUY_SLOT_CLOSE, service().findView("V10").variation.config.referencePoint)
        assertEquals(ReferencePoint.BUY_SLOT_CLOSE, service().activePlan().entries.single { it.label == "V10" }.config.referencePoint)
    }

    @Test
    fun `a new variation without a reference point is stored as the wallet buy, never as null`() {
        service().create(request("req-1", config("80", "50")))

        assertEquals(ReferencePoint.WALLET_BUY, variationRows.findOneByPlanIdAndLabel(plan.id, "V10")?.referencePoint)
        assertTrue(variationRows.findAll().none { it.referencePoint == null }, "the seeded rows write the value too")
    }

    @Test
    fun `a row whose reference point column is null reads as the wallet buy`() {
        val base = checkNotNull(variationRows.findOneByPlanIdAndLabel(plan.id, "V05"))
        variationRows.saveAndFlush(AutomationVariationRows.entityLike(base, label = "V10", seq = 10, referencePoint = null))

        val stored = checkNotNull(variationRows.findOneByPlanIdAndLabel(plan.id, "V10"))

        assertNull(stored.referencePoint)
        assertEquals(ReferencePoint.WALLET_BUY, variationMapper.toConfig(stored).referencePoint)
        assertEquals(ReferencePoint.WALLET_BUY, service().findView("V10").variation.config.referencePoint)
    }

    @Test
    fun `the slot-close reference with the average trade price is refused on its field and stores nothing`() {
        val before = rows()
        val average = withReferencePoint(config("80", "50"), "BUY_SLOT_CLOSE").replace("\"priceMeasure\":\"POST_TRADE\"", "\"priceMeasure\":\"TRADE_AVERAGE\"")

        val refused = assertFailsWith<InvalidVariationConfigException> { service().create(request("req-1", average)) }

        assertEquals(setOf("referencePoint"), refused.fields.keys)
        assertEquals(before, rows())
        val unknown = assertFailsWith<InvalidVariationConfigException> { service().create(request("req-2", withReferencePoint(config("80", "50"), "NEXT_SLOT"))) }
        assertEquals(setOf("referencePoint"), unknown.fields.keys)
        assertEquals(before, rows())
    }

    @Test
    fun `the next label is that of the sequence number, so V00 to V15 give V16 and a second new variation V17`() {
        listOf("V03", "V04", "V10", "V09", "V01", "V07").forEachIndexed { n, label -> legacy.edit(label, local("2026-11-26", "11:3$n"), "legacy-$n") }

        val first = service().create(request("req-1", config("82", "50")))
        val second = service().create(request("req-2", config("83", "50")))

        assertEquals(listOf("V16", 16, "V17", 17), listOf(first.variation.variation.label, first.variation.variation.seq, second.variation.variation.label, second.variation.variation.seq))
        assertEquals((0..17).map { VariationEditRules.labelOf(it) }, service().list().map { it.label })
    }

    @Test
    fun `the same request id again answers the stored variation and writes nothing`() {
        val first = service().create(request("req-1", config("80", "50")))
        val before = rows()
        clock.now = clock.now.plusSeconds(60)

        val again = service().create(request("req-1", config("70", "50")))

        assertFalse(again.created)
        assertEquals(first.variation, again.variation)
        assertEquals(before, rows())
    }

    @Test
    fun `the configuration of an active variation is a duplicate naming it, and stores nothing`() {
        val before = rows()
        val own = body(plan.entries.single { it.label == "V05" }.config)

        val refused = assertFailsWith<VariationDuplicateException> { service().create(request("req-1", own)) }

        assertEquals("V05", refused.label)
        assertEquals(before, rows())
    }

    @Test
    fun `the configuration of a passive variation is accepted`() {
        service().deactivate("V05")

        val result = service().create(request("req-1", body(plan.entries.single { it.label == "V05" }.config)))

        assertTrue(result.created)
        assertEquals("V10", result.variation.variation.label)
    }

    @Test
    fun `a plan at its bound refuses a new variation and stores nothing`() {
        val last = AutomationLimits.MAX_VARIATIONS_PER_PLAN - 1
        variationRows.saveAndFlush(AutomationVariationRows.entityLike(
            checkNotNull(variationRows.findOneByPlanIdAndLabel(plan.id, "V05")), label = VariationEditRules.labelOf(last), seq = last,
        ))
        val before = rows()

        val refused = assertFailsWith<VariationLimitReachedException> { service().create(request("req-1", config("80", "50"))) }

        assertEquals(plan.id, refused.planId)
        assertEquals(before, rows())
    }

    @Test
    fun `a bad request id or configuration is refused with the edit's codes before anything is stored`() {
        val before = rows()

        listOf("", "  ", "x".repeat(65)).forEach { requestId ->
            assertEquals("requestId", assertFailsWith<InvalidAutomationRequestException> { service().create(request(requestId, config("80", "50"))) }.field)
        }
        val noConfig = assertFailsWith<InvalidVariationConfigException> { service().create(json.readValue<AutomationVariationConfigRequest>("""{"requestId":"req-1"}""")) }
        val badPercent = assertFailsWith<InvalidVariationConfigException> { service().create(request("req-2", config("80.555", "50"))) }

        assertEquals(16, noConfig.fields.size)
        assertEquals(listOf("takeProfitPercent"), badPercent.fields.keys.toList())
        assertEquals(before, rows())
        assertTrue(service().create(request("x".repeat(64), config("80", "50"))).created)
    }

    @Test
    fun `a request id an edit stored is refused for a creation, naming the id and the stored label, and stores nothing`() {
        service().edit("V04", request("req-1", config("80", "50")))
        val before = rows()

        val refused = assertFailsWith<VariationRequestReusedException> { service().create(request("req-1", config("60", "50"))) }

        assertEquals(listOf("req-1", "V10"), listOf(refused.requestId, refused.storedLabel))
        assertEquals(before, rows())
    }

    @Test
    fun `a request id a creation stored is refused for an edit, whichever label it edits, and stores nothing`() {
        service().create(request("req-1", config("80", "50")))
        val before = rows()

        val ofAnother = assertFailsWith<VariationRequestReusedException> { service().edit("V04", request("req-1", config("60", "50"))) }
        val ofItself = assertFailsWith<VariationRequestReusedException> { service().edit("V10", request("req-1", config("61", "50"))) }

        assertEquals(listOf("req-1", "V10"), listOf(ofAnother.requestId, ofAnother.storedLabel))
        assertEquals("V10", ofItself.storedLabel)
        assertEquals(before, rows())
    }

    @Test
    fun `a request id that another operation stored is refused on the race path too`() {
        service().edit("V04", request("req-1", config("80", "50")))
        val before = rows()
        val racing = object : AutomationVariationTransaction(variationRows, variationSpanRows, variationMapper, variationViews) {
            private var first = true

            override fun existing(planId: String, requestId: String, replacesLabel: String?) =
                if (first) null.also { first = false } else super.existing(planId, requestId, replacesLabel)

            override fun create(planId: String, requestId: String, config: SimulationConfig, now: Instant) =
                throw DataIntegrityViolationException("duplicate key value violates unique constraint \"uq_automation_variations_request\"")
        }

        assertFailsWith<VariationRequestReusedException> { variationsWith(racing).create(request("req-1", config("60", "50"))) }
        assertEquals(before, rows())
    }

    @Test
    fun `two creations at once, behind the plan's lock, are V10 and V11 with their own sequence numbers and no conflict`() {
        val outcomes = concurrentlyBehindLock(
            { service().create(request("req-a", config("80", "50"))) },
            { service().create(request("req-b", config("83", "50"))) },
        ).map { it.getOrThrow() }

        assertTrue(outcomes.all { it.created })
        assertEquals(listOf("V10", "V11"), outcomes.map { it.variation.variation.label }.sorted())
        assertEquals(listOf(10, 11), variationRows.findAll().filter { it.seq >= 10 }.map { it.seq }.sorted())
        assertEquals(12, variationRows.count())
    }

    @Test
    fun `a creation racing an edit of V04, behind the plan's lock, gives V10 and V11 with distinct sequence numbers`() {
        val outcomes = concurrentlyBehindLock(
            { service().create(request("req-a", config("83", "50"))) },
            { service().edit("V04", request("req-b", config("80", "50"))) },
        ).map { it.getOrThrow() }

        assertTrue(outcomes.all { it.created })
        assertEquals(listOf("V10", "V11"), outcomes.map { it.variation.variation.label }.sorted())
        assertEquals(setOf(10, 11), variationRows.findAll().filter { it.seq >= 10 }.map { it.seq }.toSet())
        assertEquals(12, variationRows.count())
        assertEquals(VariationState.PASSIVE, service().findView("V04").variation.state)
    }

    @Test
    fun `a create that loses a race on a unique key is a conflict, not a stored row`() {
        val racing = object : AutomationVariationTransaction(variationRows, variationSpanRows, variationMapper, variationViews) {
            override fun create(planId: String, requestId: String, config: SimulationConfig, now: Instant) =
                throw DataIntegrityViolationException("duplicate key value violates unique constraint \"uq_automation_variations_label\"")
        }

        assertFailsWith<OptimisticLockingFailureException> {
            variationsWith(racing).create(request("req-1", config("80", "50")))
        }
        assertEquals(10, variationRows.count())
    }

    private fun withReferencePoint(config: String, name: String) = config.removeSuffix("}") + ",\"referencePoint\":\"$name\"}"

    private fun rows() = variationRows.findAll().sortedBy { it.seq }.map { Triple(it.label, it.state, it.version) }

    private fun service() = variations(properties(), clock)

    private fun variationsWith(transaction: AutomationVariationTransaction) = AutomationVariationService(
        variationRows, variationSeed, variationStartup, transaction, variationViews, variationMapper, ConsoleConfigValidator(), properties(), clock,
    )
}
