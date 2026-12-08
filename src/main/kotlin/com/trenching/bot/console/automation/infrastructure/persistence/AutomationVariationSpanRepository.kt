package com.trenching.bot.console.automation.infrastructure.persistence

import org.springframework.data.domain.Limit
import org.springframework.data.jpa.repository.JpaRepository

/** The spans of one plan, read once per plan read and bounded by `AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN`. */
interface AutomationVariationSpanRepository : JpaRepository<AutomationVariationSpanEntity, String> {
    fun findAllByPlanIdOrderByLabelAscSpanSeqAsc(planId: String, limit: Limit): List<AutomationVariationSpanEntity>

    fun countByPlanId(planId: String): Long
}
