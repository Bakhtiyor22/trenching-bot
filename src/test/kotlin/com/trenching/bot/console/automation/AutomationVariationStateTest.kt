package com.trenching.bot.console.automation

import ch.qos.logback.classic.Level
import com.trenching.bot.console.automation.AutomationDaySeed.Companion.local
import com.trenching.bot.console.automation.AutomationFixtures.properties
import com.trenching.bot.console.automation.AutomationVariationRequests.body
import com.trenching.bot.console.automation.AutomationVariationRequests.config
import com.trenching.bot.console.automation.AutomationVariationRequests.request
import com.trenching.bot.console.automation.application.AutomationVariationService
import com.trenching.bot.console.automation.domain.AutomationIds
import com.trenching.bot.console.automation.domain.AutomationItemEventKind
import com.trenching.bot.console.automation.domain.AutomationItemState
import com.trenching.bot.console.automation.domain.AutomationLimits
import com.trenching.bot.console.automation.domain.AutomationSessionState
import com.trenching.bot.console.automation.domain.InvalidAutomationRequestException
import com.trenching.bot.console.automation.domain.SweepPlans
import com.trenching.bot.console.automation.domain.VariationBaselineException
import com.trenching.bot.console.automation.domain.VariationDuplicateException
import com.trenching.bot.console.automation.domain.VariationHistoryLimitReachedException
import com.trenching.bot.console.automation.domain.VariationNotActivatableException
import com.trenching.bot.console.automation.domain.VariationNotFoundException
import com.trenching.bot.console.automation.domain.VariationPassiveException
import com.trenching.bot.console.automation.domain.VariationSpan
import com.trenching.bot.console.automation.domain.VariationState
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationItemEventEntity
import com.trenching.bot.config.schema.MappedColumn
import com.trenching.bot.config.schema.SchemaDriftRepair
import com.trenching.bot.config.schema.SchemaRepair
import com.trenching.bot.console.capture.MutableClock
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate

/**
 * Versions plan Key Decisions 5 to 9 and Domain Rules 5 to 8, 11, 14, 15 and 17 to 18: a variation switches between active and passive on its
 * own, as often as needed, each switch back on stores the ended span, and neither switch ever touches another row, a label, a sequence number or a sweep run.
 */
class AutomationVariationStateTest : AutomationDatabaseTest() {
    private val clock = MutableClock(local("2026-12-08", "13:00"))
    private val plan = SweepPlans.DECU_SWEEP_1

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Test
    fun `deactivating sets the state and the time, leaves the replacement empty and keeps every row`() {
        val result = service().deactivate("V05")

        val view = result.variation.variation
        assertTrue(result.changed)
        assertEquals(listOf(VariationState.PASSIVE, clock.instant(), null, "V05"), listOf(view.state, view.passiveSince, view.replacedByLabel, view.label))
        assertEquals(10, variationRows.count())
        assertEquals(view, service().findView("V05").variation)
        assertEquals(listOf("V05"), service().listViews("PASSIVE").items.map { it.variation.label })
        assertEquals(plan.entries.map { it.label } - "V05", service().activePlan().entries.map { it.label })
    }

    @Test
    fun `deactivating again, or what an edit made passive, answers the variation unchanged and writes nothing`() {
        service().deactivate("V05")
        service().edit("V04", request("req-1", config("80", "50")))
        val before = rows()
        val passiveSince = service().findView("V05").variation.passiveSince
        clock.now = clock.now.plusSeconds(3600)

        val again = service().deactivate("V05")
        val byEdit = service().deactivate("V04")

        assertFalse(again.changed)
        assertFalse(byEdit.changed)
        assertEquals(passiveSince, again.variation.variation.passiveSince)
        assertEquals("V10", byEdit.variation.variation.replacedByLabel)
        assertEquals(before, rows())
    }

    @Test
    fun `the baseline and an unknown label are refused to deactivate, an unknown one to activate, and nothing is stored`() {
        val before = rows()

        assertFailsWith<VariationBaselineException> { service().deactivate("V00") }
        assertFailsWith<VariationNotFoundException> { service().deactivate("V99") }
        assertFailsWith<VariationNotFoundException> { service().activate("V99") }

        assertEquals(before, rows())
    }

    @Test
    fun `activating makes it active from now with no passive time, and stores the ended span as its first earlier span`() {
        service().deactivate("V05")
        clock.now = local("2026-12-09", "09:00")

        val result = service().activate("V05")

        val view = result.variation.variation
        assertTrue(result.changed)
        assertEquals(listOf(VariationState.ACTIVE, clock.instant(), null, 5, "V05"), listOf(view.state, view.activeFrom, view.passiveSince, view.seq, view.label))
        assertEquals(listOf(VariationSpan(null, local("2026-12-08", "13:00"))), view.earlierSpans)
        assertEquals(view, service().findView("V05").variation)
        assertEquals(plan.entries.map { it.label }, service().activePlan().entries.map { it.label })
        val stored = variationSpanRows.findAll().single()
        assertEquals(listOf(AutomationIds.variationSpan(plan.id, "V05", 0), "V05", 0), listOf(stored.id, stored.label, stored.spanSeq))
        assertEquals(local("2026-12-09", "09:00"), stored.createdAt)
    }

    @Test
    fun `activating an active variation answers it unchanged, writes no span and does not bump its version`() {
        service().deactivate("V05")
        service().activate("V05")
        val before = rows()
        clock.now = clock.now.plusSeconds(3600)

        val again = service().activate("V05")
        val seeded = service().activate("V04")

        assertFalse(again.changed)
        assertFalse(seeded.changed)
        assertEquals(1, variationSpanRows.count())
        assertEquals(before, rows())
    }

    @Test
    fun `a variation switched off and on twice keeps both ended spans, oldest first, numbered from 0`() {
        service().deactivate("V05")
        clock.now = local("2026-12-09", "09:00")
        service().activate("V05")
        clock.now = local("2026-12-10", "09:00")
        service().deactivate("V05")
        clock.now = local("2026-12-11", "09:00")

        val view = service().activate("V05").variation.variation

        assertEquals(listOf(VariationSpan(null, local("2026-12-08", "13:00")), VariationSpan(local("2026-12-09", "09:00"), local("2026-12-10", "09:00"))), view.earlierSpans)
        assertEquals(listOf(0, 1), variationSpanRows.findAll().sortedBy { it.spanSeq }.map { it.spanSeq })
        assertEquals(local("2026-12-11", "09:00"), view.activeFrom)
    }

    @Test
    fun `the settings an active variation has refuse an activation, naming it`() {
        service().deactivate("V05")
        val copy = service().create(request("req-1", body(plan.entries.single { it.label == "V05" }.config))).variation.variation.label
        val before = rows()

        val refused = assertFailsWith<VariationDuplicateException> { service().activate("V05") }

        assertEquals(copy, refused.label)
        assertEquals(before, rows())
        assertEquals(0, variationSpanRows.count())
    }

    @Test
    fun `a minimum signal size below the capture filter refuses an activation with a reason for the field, and stores nothing`() {
        val base = checkNotNull(variationRows.findOneByPlanIdAndLabel(plan.id, "V05"))
        variationRows.saveAndFlush(AutomationVariationRows.entityLike(
            base, label = "V10", seq = 10, state = VariationState.PASSIVE, passiveSince = clock.instant(), minSignalSol = BigDecimal("1.0"),
        ))
        val before = rows()

        val refused = assertFailsWith<VariationNotActivatableException> { service().activate("V10") }

        assertEquals("must be at least the capture filter, 1.5 SOL", refused.reason)
        assertEquals(before, rows())
        assertEquals(0, variationSpanRows.count())
    }

    @Test
    fun `a plan holding the most earlier spans refuses another activation with its own code, and stores nothing`() {
        variationSpanRows.saveAllAndFlush((0 until AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN).map { n ->
            variationMapper.toSpanEntity(plan.id, "V03", n, VariationSpan(null, Instant.EPOCH), Instant.EPOCH)
        })
        service().deactivate("V05")
        val before = rows()

        val refused = assertFailsWith<VariationHistoryLimitReachedException> { service().activate("V05") }

        assertEquals(plan.id, refused.planId)
        assertEquals(before, rows())
        assertEquals(AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN.toLong(), variationSpanRows.count())
    }

    @Test
    fun `neither switch changes another row, a label, a sequence number, a sweep run or an item event`() {
        val runCount = seedHistory("V05")
        val runsBefore = sweepRuns.findAll().sortedBy { it.id }.map { it.id to it.label + it.outcome + it.runId + it.realizedPnl }
        val eventsBefore = itemEvents.findAll().sortedBy { it.id }.map { it.id to it.detail }
        val others = rows().filter { it.first != "V05" }
        val labels = variationRows.findAll().sortedBy { it.seq }.map { it.label to it.seq }

        service().deactivate("V05")
        service().activate("V05")

        assertEquals(runCount, sweepRuns.count())
        assertEquals(runsBefore, sweepRuns.findAll().sortedBy { it.id }.map { it.id to it.label + it.outcome + it.runId + it.realizedPnl })
        assertEquals(eventsBefore, itemEvents.findAll().sortedBy { it.id }.map { it.id to it.detail })
        assertEquals(others, rows().filter { it.first != "V05" })
        assertEquals(labels, variationRows.findAll().sortedBy { it.seq }.map { it.label to it.seq })
    }

    @Test
    fun `a passive variation cannot be edited, and one made active again can be edited again, the newest version named by it`() {
        service().deactivate("V05")
        assertFailsWith<VariationPassiveException> { service().edit("V05", request("req-1", config("70", "50"))) }
        service().activate("V05")

        val first = service().edit("V05", request("req-2", config("71", "50")))
        service().activate("V05")
        val second = service().edit("V05", request("req-3", config("72", "50")))

        assertEquals(listOf("V10", "V11"), listOf(first.variation.variation.label, second.variation.variation.label))
        assertEquals(listOf("V05", "V05"), listOf(first.variation.variation.replacesLabel, second.variation.variation.replacesLabel))
        val edited = service().findView("V05").variation
        assertEquals(listOf(VariationState.PASSIVE, "V11"), listOf(edited.state, edited.replacedByLabel))
    }

    @Test
    fun `twenty-five variations can be active at once`() {
        (1..15).forEach { n -> service().create(request("req-$n", config("${60 + n}", "50"))) }

        val listed = service().listViews("ACTIVE").items

        assertEquals(25, listed.size)
        assertTrue(listed.all { it.variation.state == VariationState.ACTIVE })
        assertEquals((0..24).map { "V" + it.toString().padStart(2, '0') }, listed.map { it.variation.label })
        assertEquals(25, service().activePlan().entries.size)
    }

    @Test
    fun `an unknown state to list by is refused, and the old name is one`() {
        assertFailsWith<InvalidAutomationRequestException> { service().listViews("ARCHIVED") }
    }

    @Test
    fun `two activations of one variation at once, behind the plan's lock, write one span`() {
        service().deactivate("V05")

        val outcomes = concurrentlyBehindLock({ service().activate("V05") }, { service().activate("V05") }).map { it.getOrThrow() }

        assertEquals(listOf(false, true), outcomes.map { it.changed }.sorted())
        assertEquals(1, variationSpanRows.count())
        assertEquals(VariationState.ACTIVE, service().findView("V05").variation.state)
    }

    @Test
    fun `an activation racing a creation with the same settings ends with exactly one of them refused`() {
        service().deactivate("V05")
        val settings = body(plan.entries.single { it.label == "V05" }.config)

        val outcomes = concurrentlyBehindLock<Any>(
            { service().activate("V05") },
            { service().create(request("req-a", settings)) },
        )

        assertEquals(1, outcomes.count { it.isFailure }, "$outcomes")
        assertTrue(outcomes.single { it.isFailure }.exceptionOrNull() is VariationDuplicateException, "${outcomes.single { it.isFailure }.exceptionOrNull()}")
        val sameSettings = service().list().filter { it.state == VariationState.ACTIVE && it.config == plan.entries.single { entry -> entry.label == "V05" }.config }
        assertEquals(1, sameSettings.size)
    }

    @Test
    fun `an activation racing a deactivation of another variation leaves each as asked`() {
        service().deactivate("V05")

        concurrentlyBehindLock<Any>({ service().activate("V05") }, { service().deactivate("V06") }).forEach { it.getOrThrow() }

        assertEquals(listOf(VariationState.ACTIVE, VariationState.PASSIVE), listOf("V05", "V06").map { service().findView(it).variation.state })
    }

    @Test
    fun `rows stored as archived read as passive after the first start, once the startup repair has widened the check, and a second start writes nothing and logs nothing`() {
        val name = checkNotNull(jdbc.queryForList(STATE_CHECKS, String::class.java).singleOrNull()) { "one check on the state column" }
        replaceStateCheck(name, "'ACTIVE','ARCHIVED'")
        try {
            jdbc.update("update automation_variations set state = 'ARCHIVED', archived_at = ? where label in ('V03', 'V04')", Timestamp.from(local("2026-11-20", "10:00")))

            val repairs = repairSchema()

            assertEquals(listOf(listOf("PASSIVE")), repairs.map { it.added }, "the repair adds the one value the entities map and the old check lacks")
            val logs = LogCapture()
            logs.use {
                service().start()

                assertEquals(0, jdbc.queryForObject("select count(*) from automation_variations where state = 'ARCHIVED'", Long::class.java))
                assertEquals(listOf("V03", "V04"), service().listViews("PASSIVE").items.map { it.variation.label })
                assertEquals(1, logs.messages(Level.INFO).count { it.contains("rows=2") }, "one line with the count")

                val versions = rows()
                logs.clear()
                service().start()

                assertEquals(versions, rows())
                assertTrue(logs.messages(Level.INFO).none { it.contains("passive now") })
            }
        } finally {
            replaceStateCheck(name, "'ACTIVE','PASSIVE'")
        }
    }

    /** Puts back the check an older build's Hibernate generated, or the current one, under the name Hibernate gives it. */
    private fun replaceStateCheck(name: String, values: String) {
        jdbc.execute("alter table automation_variations drop constraint if exists \"$name\"")
        jdbc.execute("alter table automation_variations add constraint \"$name\" check (state in ($values))")
    }

    /** What the application does at startup, as the last step of building the session factory: widen the stale check to the entities' values. */
    private fun repairSchema(): List<SchemaRepair> = checkNotNull(jdbc.execute(ConnectionCallback { connection ->
        val autoCommit = connection.autoCommit
        connection.autoCommit = false
        try {
            SchemaDriftRepair().repair(connection, listOf(MappedColumn("automation_variations", "state", false, "state in ('ACTIVE','PASSIVE')"))).also { connection.commit() }
        } finally {
            connection.autoCommit = autoCommit
        }
    }))

    private fun seedHistory(label: String): Long {
        val at = local("2026-12-08", "12:00")
        sessions.save(AutomationRows.session("session-1", AutomationSessionState.CLOSED, at))
        items.save(AutomationRows.item(1, "session-1", AutomationItemState.SIMULATED, blockTime = at))
        sweepRuns.save(AutomationRows.sweepRun(AutomationIds.sweepRun("item-1", plan.id, label), "item-1", label))
        itemEvents.save(AutomationItemEventEntity(AutomationIds.itemEvent("item-1", 1), "item-1", 1, at, AutomationItemEventKind.SWEEP_ENTRY_RECORDED, null, null, null, null,
            null, null, null, null, null, null, null, null, """{"label":"$label"}"""))
        return sweepRuns.count()
    }

    private fun rows() = variationRows.findAll().sortedBy { it.seq }.map { Triple(it.label, it.state, it.version) }

    private fun service(): AutomationVariationService = variations(properties(), clock)

    private companion object {
        const val STATE_CHECKS = """select conname from pg_constraint where conrelid = 'automation_variations'::regclass and contype = 'c'
            and pg_get_constraintdef(oid) like '%state%'"""
    }
}
