package com.trenching.bot.console.automation.domain

import com.trenching.bot.notification.NotificationKind
import com.trenching.bot.notification.NotificationLink
import com.trenching.bot.notification.OutboundNotification
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The message for a scored trading day (notification plan Rule 5), closest first: the title says how many variations passed and
 * names them, or the best one when none did; then the window and the pass rule; then every pass with the closest miss, or the
 * closest three and how far the rest trail. Variations rank as the console's scoreboard does: passes, then misses, then those with
 * too few signals, each by worst case, then by name. Nothing until the day has a row and none of its rows is pending. A pure
 * function of the day's rows and the rule that judged them.
 */
object DayVerdictMessage {
    private const val CLOSEST_SHOWN = 3
    private const val PASSES_NAMED_IN_TITLE = 3
    private const val SEPARATOR = " · "
    private val DAY_FORMAT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val PASSED = DayStanding.Decided(EvaluationStatus.SUCCESS)
    private val TOO_FEW_SIGNALS = DayStanding.Decided(EvaluationStatus.NO_RESULT)

    /** [names] holds the name of every variation of the plan by label; a verdict whose label is missing fails the build of the message. */
    fun of(day: LocalDate, verdicts: List<DayVerdict>, names: Map<String, VariationName>, rule: EvaluationRule): OutboundNotification? {
        if (verdicts.isEmpty() || verdicts.any { it.standing is DayStanding.Pending }) return null
        val nameOf = { verdict: DayVerdict -> checkNotNull(names[verdict.label]) { "A verdict names no variation of the plan planId=${verdict.planId} label=${verdict.label}" } }
        val ranked = verdicts.sortedWith(
            compareBy<DayVerdict> { it.standing.rank }.thenByDescending { it.tally.worstCasePnl }.then(compareBy(VariationName.ORDER, nameOf)),
        )
        val (passed, missed) = ranked.partition { it.standing == PASSED }
        val line = { verdict: DayVerdict -> variationLine(verdict, nameOf(verdict), rule) }
        val dayText = DAY_FORMAT.format(day)
        val best = ranked.first()
        val title = if (passed.isEmpty()) {
            "$dayText: none of ${verdicts.size} passed${SEPARATOR}best ${nameOf(best).text} ${NotificationText.signedSol(best.tally.worstCasePnl)}"
        } else {
            "$dayText: ${passed.size} of ${verdicts.size} passed$SEPARATOR${namedPasses(passed.map { nameOf(it).text })}"
        }
        val details = if (passed.isEmpty()) {
            listOf("Closest:") + missed.take(CLOSEST_SHOWN).map(line) + listOfNotNull(restLine(missed.drop(CLOSEST_SHOWN)))
        } else {
            listOf("Passed:") + passed.map(line) + listOfNotNull(missed.firstOrNull()?.let { "Closest miss: ${line(it)}" })
        }
        return OutboundNotification(
            key(best.planId, day),
            NotificationKind.DAY_VERDICT,
            title,
            listOf(windowLine(best.windowDays, rule)) + details,
            listOf(NotificationLink("Open $dayText in the console", "/automation/days/$day")),
        )
    }

    fun key(planId: String, day: LocalDate): String = "${NotificationKind.DAY_VERDICT.name}|$planId|$day"

    private fun variationLine(verdict: DayVerdict, name: VariationName, rule: EvaluationRule): String {
        val signals = verdict.tally.signals
        val shortfall = if (verdict.standing == TOO_FEW_SIGNALS) ", needs ${rule.minSignals}" else ""
        return "${name.text} worst ${NotificationText.signedAmount(verdict.tally.worstCasePnl)}$SEPARATOR" +
            "realized ${NotificationText.signedAmount(verdict.tally.realizedPnl)}$SEPARATOR" +
            (if (signals == 1) "1 signal" else "$signals signals") + shortfall
    }

    private fun namedPasses(names: List<String>): String {
        val named = names.take(PASSES_NAMED_IN_TITLE).joinToString(", ")
        return if (names.size > PASSES_NAMED_IN_TITLE) "$named and ${names.size - PASSES_NAMED_IN_TITLE} more" else named
    }

    /** The misses not shown: the best worst case among those with enough signals, then how many had too few. */
    private fun restLine(rest: List<DayVerdict>): String? {
        val (tooFew, enough) = rest.partition { it.standing == TOO_FEW_SIGNALS }
        val enoughPart = enough.maxOfOrNull { it.tally.worstCasePnl }?.let { bestWorst ->
            "${others(enough.size)} at ${NotificationText.signedAmount(bestWorst)}" + if (enough.size > 1) " or worse" else ""
        }
        val tooFewPart = tooFew.takeIf { it.isNotEmpty() }?.let { (if (enoughPart == null) others(it.size) else "${it.size}") + " with too few signals" }
        return listOfNotNull(enoughPart, tooFewPart).takeIf { it.isNotEmpty() }?.joinToString(" and ")
    }

    private fun others(count: Int): String = if (count == 1) "1 other" else "$count others"

    private fun windowLine(window: List<LocalDate>, rule: EvaluationRule): String {
        val first = window.first()
        val last = window.last()
        val span = when {
            window.size == 1 -> "Last day (${DAY_FORMAT.format(last)})"
            first.year == last.year && first.month == last.month -> "Last ${window.size} days (${first.dayOfMonth}–${DAY_FORMAT.format(last)})"
            else -> "Last ${window.size} days (${DAY_FORMAT.format(first)}–${DAY_FORMAT.format(last)})"
        }
        return "$span${SEPARATOR}pass = ${rule.minSignals}+ signals, worst > ${rule.minNetPnlSol.stripTrailingZeros().toPlainString()} SOL"
    }
}
