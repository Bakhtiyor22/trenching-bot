package com.trenching.bot.console.solana.accounts.domain

import com.trenching.bot.notification.NotificationKind
import com.trenching.bot.notification.NotificationLink
import com.trenching.bot.notification.OutboundNotification
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The two messages about the RPC accounts. They name an account by its project name and its place in the list
 * (its position out of the number of accounts), and never carry an endpoint, key or project id. A project name is plain text here; the Telegram formatter escapes it.
 * Times read in the zone the caller passes (`trenching.automation.zone`), like the automation's messages; a billing cycle's end is a UTC date.
 * The notification keys use the account labels (`none` for no account).
 */
object RpcAccountMessages {
    const val SOLANA_PAGE_PATH = "/solana"
    const val ACCOUNTS_PAGE_PATH = "/accounts"
    private const val NO_ACCOUNT = "none"
    private const val SOLANA_PAGE_LABEL = "Solana page"
    private const val ACCOUNTS_PAGE_LABEL = "Accounts page"
    private val MINUTE = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH)

    /**
     * The active account changed from [from] to [to] (null: none) at [at]; [states] hold every account of [configs] after the change; times
     * read in [zone]. The lines follow the position order of [configs]; [from] may be an account that is no longer in [configs].
     */
    fun switched(
        from: RpcAccountKey?,
        to: RpcAccountKey?,
        at: Instant,
        configs: RpcAccountConfigs,
        states: Map<RpcAccountKey, RpcAccountState>,
        zone: ZoneId,
    ): OutboundNotification {
        val target = to?.let { requireNotNull(configs[it]) { "The account moved to is configured account=${it.label}" } }
        return OutboundNotification(
            key = "${NotificationKind.RPC_ACCOUNT_SWITCHED.name}|${from.keyPart()}|${to.keyPart()}|$at",
            kind = NotificationKind.RPC_ACCOUNT_SWITCHED,
            title = switchedTitle(from, target, configs),
            lines = listOf(switchedSentence(target, configs)) + configs.configured.map { accountLine(it, states.getValue(it.key), zone) },
            links = listOf(switchedLink(target, configs)),
        )
    }

    /** [state]'s credits are below the low-balance share of its limit; [state] must hold the balance that says so and belong to [config]. */
    fun lowBalance(config: RpcAccountConfig, state: RpcAccountState): OutboundNotification {
        require(config.key == state.key) { "The state belongs to the account named account=${config.key.label}" }
        val balance = requireNotNull(state.balance) { "A low balance needs a balance account=${state.key.label}" }
        return OutboundNotification(
            key = "${NotificationKind.RPC_BALANCE_LOW.name}|${state.key.label}|${balance.cycleEndsOn}",
            kind = NotificationKind.RPC_BALANCE_LOW,
            title = "RPC credits are low on ${config.projectName}",
            lines = listOf(creditsLine(config, balance)),
            links = listOf(NotificationLink(SOLANA_PAGE_LABEL, SOLANA_PAGE_PATH)),
        )
    }

    private fun switchedTitle(from: RpcAccountKey?, to: RpcAccountConfig?, configs: RpcAccountConfigs): String {
        if (to == null) return if (configs.configured.isEmpty()) "No RPC account is stored" else "No RPC account has credits"
        val position = "account ${to.position} of ${configs.configured.size}"
        val verb = if (from != null && to.position < (configs[from]?.position ?: Int.MIN_VALUE)) "RPC is back on" else "RPC moved to"
        return "$verb ${to.projectName} ($position)"
    }

    private fun switchedLink(to: RpcAccountConfig?, configs: RpcAccountConfigs): NotificationLink =
        if (to == null && configs.configured.isEmpty()) NotificationLink(ACCOUNTS_PAGE_LABEL, ACCOUNTS_PAGE_PATH) else NotificationLink(SOLANA_PAGE_LABEL, SOLANA_PAGE_PATH)

    private fun switchedSentence(to: RpcAccountConfig?, configs: RpcAccountConfigs): String = when {
        to != null -> "Capture now uses ${to.projectName}."
        configs.configured.isEmpty() -> "Capture is held until an account is added on the Accounts page."
        else -> "Capture is held until an account has credits again."
    }

    private fun accountLine(config: RpcAccountConfig, state: RpcAccountState, zone: ZoneId): String {
        val outSince = state.outOfCreditsSince
        val balance = state.balance
        return when {
            outSince != null -> "${config.projectName}: out of credits since ${MINUTE.withZone(zone).format(outSince)}"
            balance != null -> creditsLine(config, balance)
            else -> "${config.projectName}: credits not known"
        }
    }

    private fun creditsLine(config: RpcAccountConfig, balance: RpcAccountBalance): String =
        "${config.projectName}: ${count(balance.creditsRemaining)} of ${count(balance.creditsLimit)} credits left, the cycle ends ${balance.cycleEndsOn} (UTC)"

    private fun count(credits: Long): String = String.format(Locale.ROOT, "%,d", credits)

    private fun RpcAccountKey?.keyPart(): String = this?.label ?: NO_ACCOUNT
}
