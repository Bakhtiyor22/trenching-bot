package com.trenching.bot.console.automation.api.dto

import com.trenching.bot.console.api.dto.ConfigResponse
import java.time.Instant

/**
 * One stored variation, keyed by [label], as stored (`V10`, `V03.3`); [seq] is its creation order, which the list follows. [differsFromAgreed] and [changedFromReplaced] name configuration properties, in the configuration
 * response's order; [changedFromReplaced] is empty when the variation replaced none. [state] is ACTIVE or PASSIVE. [activeFrom] null means since the plan began;
 * it starts the current span, which [passiveSince] ends while the variation is passive. [earlierSpans] are the ended ones before it, oldest first.
 */
data class AutomationVariationResponse(
    val planId: String,
    val label: String,
    val seq: Int,
    val state: String,
    val config: ConfigResponse,
    val differsFromAgreed: List<String>,
    val changedFromReplaced: List<String>,
    val replacesLabel: String?,
    val replacedByLabel: String?,
    val activeFrom: Instant?,
    val passiveSince: Instant?,
    val earlierSpans: List<AutomationVariationSpanResponse>,
    val createdAt: Instant,
)

/** A stretch the variation was active, from [activeFrom] (null: since the plan began) to [activeTo]. */
data class AutomationVariationSpanResponse(val activeFrom: Instant?, val activeTo: Instant)

data class AutomationVariationListResponse(val planId: String, val items: List<AutomationVariationResponse>)
