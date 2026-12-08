package com.trenching.bot.console.automation

import com.trenching.bot.console.automation.application.AutomationVariationViews
import com.trenching.bot.console.automation.domain.AutomationLimits
import com.trenching.bot.console.automation.domain.SweepPlans
import com.trenching.bot.console.automation.domain.Variation
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationVariationEntity
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationVariationRepository
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationVariationSpanEntity
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationVariationSpanRepository
import com.trenching.bot.console.automation.mapper.AutomationVariationMapper
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.data.domain.Limit

/** What [AutomationVariationViews] reads, in which order and how far, without a database. */
class AutomationVariationViewsTest {
    private val plan = SweepPlans.DECU_SWEEP_1
    private val mapper = AutomationVariationMapper()
    private val rows: List<AutomationVariationEntity> = Variation.seed(plan, AutomationFixtures.EVENING).map { mapper.toEntity(it) }
    private var spanRows = emptyList<AutomationVariationSpanEntity>()
    private val variations = mock(AutomationVariationRepository::class.java) { call ->
        if (call.method.name == "findAllByPlanIdOrderBySeqAsc") rows else null
    }
    private val spans = mock(AutomationVariationSpanRepository::class.java) { call ->
        if (call.method.name == "findAllByPlanIdOrderByLabelAscSpanSeqAsc") spanRows else null
    }
    private val views = AutomationVariationViews(variations, spans, mapper)

    @Test
    fun `the rows are read before the spans, so an activation between the two reads can repeat a span but never lose one`() {
        views.variations(plan.id)

        val reads = inOrder(variations, spans)
        reads.verify(variations).findAllByPlanIdOrderBySeqAsc(plan.id, Limit.of(AutomationLimits.MAX_VARIATIONS_PER_PLAN))
        reads.verify(spans).findAllByPlanIdOrderByLabelAscSpanSeqAsc(plan.id, Limit.of(AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN + 1))
    }

    @Test
    fun `the sequence numbers of the labels are read from the rows alone, without a span read`() {
        assertEquals(plan.entries.mapIndexed { index, entry -> entry.label to index }.toMap(), views.seqs(plan.id))
        verifyNoInteractions(spans)
    }

    @Test
    fun `exactly the span bound is read, one more fails naming the plan and the bound`() {
        val bound = AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN
        spanRows = spanRows(bound)

        assertEquals(bound, views.variations(plan.id).sumOf { it.earlierSpans.size })

        spanRows = spanRows(bound + 1)

        val message = assertFailsWith<IllegalStateException> { views.variations(plan.id) }.message.orEmpty()
        assertTrue(plan.id in message && "$bound" in message, message)
    }

    private fun spanRows(count: Int): List<AutomationVariationSpanEntity> = (0 until count).map { n ->
        AutomationVariationSpanEntity("span-$n", plan.id, "V00", n, null, AutomationFixtures.EVENING, AutomationFixtures.EVENING)
    }
}
