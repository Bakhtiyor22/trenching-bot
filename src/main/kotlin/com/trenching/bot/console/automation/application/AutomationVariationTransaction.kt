package com.trenching.bot.console.automation.application

import com.trenching.bot.console.automation.config.ConditionalOnAutomationConsole
import com.trenching.bot.console.automation.domain.AutomationLimits
import com.trenching.bot.console.automation.domain.Variation
import com.trenching.bot.console.automation.domain.VariationEditResult
import com.trenching.bot.console.automation.domain.VariationEditRules
import com.trenching.bot.console.automation.domain.VariationHistoryLimitReachedException
import com.trenching.bot.console.automation.domain.VariationNotFoundException
import com.trenching.bot.console.automation.domain.VariationRequestReusedException
import com.trenching.bot.console.automation.domain.VariationSpan
import com.trenching.bot.console.automation.domain.VariationState
import com.trenching.bot.console.automation.domain.VariationStateResult
import com.trenching.bot.console.automation.domain.VariationView
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationVariationRepository
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationVariationSpanRepository
import com.trenching.bot.console.automation.mapper.AutomationVariationMapper
import com.trenching.bot.strategy.domain.SimulationConfig
import java.math.BigDecimal
import java.time.Instant
import org.springframework.data.domain.Limit
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Each change to a plan's variations as one short transaction (plan Rule 2): an edit makes the variation passive and stores its replacement, or neither; a creation
 * stores one new variation; a deactivation ends the current span of one and an activation starts a new one, storing the ended span (versions plan Rules 5 to 8).
 * No remote call, no replay, and no row is ever deleted.
 */
@Service
@ConditionalOnAutomationConsole
class AutomationVariationTransaction(
    private val variations: AutomationVariationRepository,
    private val spans: AutomationVariationSpanRepository,
    private val mapper: AutomationVariationMapper,
    private val views: AutomationVariationViews,
) {
    /**
     * Makes [label] passive at [now] and stores its replacement, active from [now], under the next sequence number and the label of that
     * number (`V17` after `V16`, whatever the edited label is). The plan's active rows
     * are locked first, to the end of the transaction, so edits of one plan run one after the other and each reads what the one
     * before it left. What was true when the caller checked is checked again under the lock: the request id (a repeat of this edit that raced
     * answers with the stored variation, another operation's id is refused), then the refusals of [VariationEditRules.requireEditable], and that the new sequence number stays within [AutomationLimits.MAX_VARIATIONS_PER_PLAN], read after the lock is held.
     */
    @Transactional
    fun edit(planId: String, label: String, requestId: String, config: SimulationConfig, now: Instant): VariationEditResult {
        lockActive(planId)
        existing(planId, requestId, label)?.let { return VariationEditResult(it, false) }
        val target = variations.findOneByPlanIdAndLabel(planId, label) ?: throw VariationNotFoundException(label)
        val plan = views.variations(planId)
        val replaced = plan.first { it.label == label }
        VariationEditRules.requireEditable(replaced, config, plan.filter { it.state == VariationState.ACTIVE })
        val seq = nextSeq(planId)
        val created = Variation(planId, VariationEditRules.labelOf(seq), seq, VariationState.ACTIVE, config, now, null, label, null, now, emptyList())
        target.state = VariationState.PASSIVE
        target.passiveSince = now
        target.replacedByLabel = created.label
        variations.saveAndFlush(target)
        variations.saveAndFlush(mapper.toEntity(created, requestId))
        return VariationEditResult(VariationView.of(created, replaced), true)
    }

    /**
     * Stores a new variation with [config], active from [now], under the label of its sequence number (`V16` after `V15`), replacing none. The plan's active rows are
     * locked first, as for an edit, so creations and edits of one plan run one after the other; the request id (a repeat of this creation that raced answers with the stored
     * variation, another operation's id is refused), a duplicate of an active variation and the bound of the plan are checked again under the lock.
     */
    @Transactional
    fun create(planId: String, requestId: String, config: SimulationConfig, now: Instant): VariationEditResult {
        lockActive(planId)
        existing(planId, requestId, null)?.let { return VariationEditResult(it, false) }
        val plan = views.variations(planId)
        VariationEditRules.requireCreatable(config, plan.filter { it.state == VariationState.ACTIVE })
        val seq = nextSeq(planId)
        val created = Variation(planId, VariationEditRules.labelOf(seq), seq, VariationState.ACTIVE, config, now, null, null, null, now, emptyList())
        variations.saveAndFlush(mapper.toEntity(created, requestId))
        return VariationEditResult(VariationView.of(created, null), true)
    }

    /**
     * Ends the current span of [label] at [now] without a replacement: its state becomes PASSIVE and `replacedByLabel` stays as it is. Under the plan's lock, so it cannot overlap
     * an edit or an activation. A passive variation, whether an edit or an earlier deactivation ended it, is answered as it is and nothing is written.
     */
    @Transactional
    fun deactivate(planId: String, label: String, now: Instant): VariationStateResult {
        lockActive(planId)
        val target = variations.findOneByPlanIdAndLabel(planId, label) ?: throw VariationNotFoundException(label)
        VariationEditRules.requireDeactivatable(label)
        val changed = target.state == VariationState.ACTIVE
        if (changed) {
            target.state = VariationState.PASSIVE
            target.passiveSince = now
            variations.saveAndFlush(target)
        }
        return VariationStateResult(views.plan(planId).first { it.variation.label == label }, changed)
    }

    /**
     * Starts a new span of [label] at [now]: the ended span is stored as the variation's next earlier span, then it is ACTIVE from [now] with no passive time. Under the plan's lock,
     * so two activations of one variation write one span, and what was checked is checked again: an active variation is answered as it is, and a passive one is refused in the
     * order of [VariationEditRules.requireActivatable] (against [captureMinSignalSol]) and then when the plan already keeps [AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN] spans.
     */
    @Transactional
    fun activate(planId: String, label: String, captureMinSignalSol: BigDecimal, now: Instant): VariationStateResult {
        lockActive(planId)
        val target = variations.findOneByPlanIdAndLabel(planId, label) ?: throw VariationNotFoundException(label)
        val changed = target.state == VariationState.PASSIVE
        if (changed) {
            val plan = views.variations(planId)
            val passive = plan.first { it.label == label }
            VariationEditRules.requireActivatable(passive, plan.filter { it.state == VariationState.ACTIVE }, captureMinSignalSol)
            if (spans.countByPlanId(planId) >= AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN) throw VariationHistoryLimitReachedException(planId)
            val ended = VariationSpan(target.activeFrom, requireNotNull(target.passiveSince) { "A passive variation has a passive time planId=$planId label=$label" })
            spans.saveAndFlush(mapper.toSpanEntity(planId, label, passive.earlierSpans.size, ended, now))
            target.state = VariationState.ACTIVE
            target.activeFrom = now
            target.passiveSince = null
            variations.saveAndFlush(target)
        }
        return VariationStateResult(views.plan(planId).first { it.variation.label == label }, changed)
    }

    /**
     * The variation [requestId] already stored, null when no variation of the plan has that request id. A request id belongs to one operation: it is a repeat only
     * when the stored variation replaces [replacesLabel], null for a creation and the edited label for an edit; any other stored variation refuses it.
     */
    @Transactional(readOnly = true)
    fun existing(planId: String, requestId: String, replacesLabel: String?): VariationView? {
        val stored = variations.findOneByPlanIdAndRequestId(planId, requestId) ?: return null
        if (stored.replacesLabel != replacesLabel) throw VariationRequestReusedException(requestId, stored.label)
        return views.plan(planId).first { it.variation.label == stored.label }
    }

    private fun lockActive(planId: String) {
        variations.findAllForUpdateByPlanIdAndStateOrderBySeqAsc(planId, VariationState.ACTIVE, LIMIT)
    }

    /** One past the plan's highest sequence number, which must stay within the bound of a plan; read after the lock is held. */
    private fun nextSeq(planId: String): Int {
        val seq = checkNotNull(variations.findMaxSeq(planId)) { "A plan with a variation has a sequence number planId=$planId" } + 1
        VariationEditRules.requireWithinLimit(planId, seq)
        return seq
    }

    private companion object {
        val LIMIT: Limit = Limit.of(AutomationLimits.MAX_VARIATIONS_PER_PLAN)
    }
}
