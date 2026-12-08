package com.trenching.bot.console.automation.application

import com.trenching.bot.console.automation.config.ConditionalOnAutomationConsole
import com.trenching.bot.console.automation.domain.AutomationLimits
import com.trenching.bot.console.automation.domain.Variation
import com.trenching.bot.console.automation.domain.VariationView
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationVariationRepository
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationVariationSpanRepository
import com.trenching.bot.console.automation.mapper.AutomationVariationMapper
import org.springframework.data.domain.Limit
import org.springframework.stereotype.Component

/**
 * A plan's stored variations. Every read here takes all of the plan's rows (at most [AutomationLimits.MAX_VARIATIONS_PER_PLAN]) with one query,
 * since each view is compared with the variation it replaced, and all of its earlier spans (at most [AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN])
 * with a second, never one per row.
 */
@Component
@ConditionalOnAutomationConsole
class AutomationVariationViews(
    private val variations: AutomationVariationRepository,
    private val spans: AutomationVariationSpanRepository,
    private val mapper: AutomationVariationMapper,
) {
    /**
     * The plan's variations in sequence order. The rows are read before the spans, never the other way round: each is its own snapshot, and an activation that commits
     * between the two reads then gives the spans it just stored (a repeat of the row's current one at worst), where the other order would give the new row without the span it ended.
     * Fails when the plan holds more spans than [AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN], instead of dropping the rest.
     */
    fun variations(planId: String): List<Variation> {
        val rows = variations.findAllByPlanIdOrderBySeqAsc(planId, LIMIT)
        val stored = spans.findAllByPlanIdOrderByLabelAscSpanSeqAsc(planId, SPAN_LIMIT)
        check(stored.size <= AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN) {
            "A plan has more variation spans than a read takes planId=$planId limit=${AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN}"
        }
        val earlier = stored.groupBy({ it.label }, mapper::toSpan)
        return rows.map { mapper.toVariation(it, earlier[it.label].orEmpty()) }
    }

    /** Each variation's sequence number by label, from the rows alone: for readers that only order or look up labels and need no span. */
    fun seqs(planId: String): Map<String, Int> = variations.findAllByPlanIdOrderBySeqAsc(planId, LIMIT).associate { it.label to it.seq }

    /** The plan's variations as views, in sequence order. */
    fun plan(planId: String): List<VariationView> = of(variations(planId))

    /** The views of [plan], which must be every variation of one plan: each is compared with the variation it replaced, which is among them. */
    private fun of(plan: List<Variation>): List<VariationView> {
        val byLabel = plan.associateBy { it.label }
        return plan.map { variation ->
            VariationView.of(variation, variation.replacesLabel?.let(byLabel::get))
        }
    }

    private companion object {
        val LIMIT: Limit = Limit.of(AutomationLimits.MAX_VARIATIONS_PER_PLAN)
        val SPAN_LIMIT: Limit = Limit.of(AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN + 1)
    }
}
