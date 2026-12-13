package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.chaincapture.RpcEndpointChoice
import com.trenching.bot.chaincapture.RpcEndpointSource
import com.trenching.bot.chaincapture.RpcEndpointTarget
import com.trenching.bot.common.LogLine
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.BalanceRead
import com.trenching.bot.console.solana.accounts.domain.NetworkCheck
import com.trenching.bot.console.solana.accounts.domain.ReturnWait
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfig
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfigs
import com.trenching.bot.console.solana.accounts.domain.RpcAccountMessages
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountRules
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import com.trenching.bot.console.solana.accounts.domain.UnreadableRpcAccount
import com.trenching.bot.console.solana.accounts.domain.StoredRpcAccounts
import com.trenching.bot.notification.OutboundNotification
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.slf4j.LoggerFactory

/**
 * The state of the ordered list of RPC accounts that every RPC client shares (plans 20261122, 20261209 and 20261210). The active account is
 * the first in position order that has credits and is known to be on mainnet. The list and its state live in memory, loaded from the
 * database at startup and replaced by [replaceAccounts] when an account is added, removed, renamed or moved, so [choose] never touches the
 * database and a restart does not forget an account that ran out.
 *
 * An account is offered only once its genesis hash was read as mainnet: by [verifyNetworks], which the timed refresh calls, or at the
 * switch itself, in [exhausted], before the state changes. The network each check found is stored with the account, so a restart does not
 * check it again; the imported primary is stored as mainnet, as the primary always was. Until then an account counts as unavailable, so
 * [choose] answers [RpcEndpointChoice.OutOfCredits] and capture holds when no other account qualifies. An account that returns and fails
 * again waits longer before it may return.
 *
 * A change is made in memory first, under a lock, and then stored in one short transaction that also publishes the notification it
 * causes. A second report of the same change finds it made and does nothing, so one exhaustion stores one change and sends one message.
 * If the transaction fails the memory keeps the change, the failure is logged, and the next balance read stores the state again; only the
 * message of that change is lost.
 */
class RpcAccountDirectory(
    accounts: StoredRpcAccounts,
    stored: List<RpcAccountState>,
    private val store: RpcAccountStore,
    private val networkCheck: RpcAccountNetworkCheck,
    private val clock: Clock,
    private val lowBalancePercent: Int,
    private val resumeCredits: Long,
    private val zone: ZoneId,
) : RpcEndpointSource, RpcAvailability {
    private val log = LoggerFactory.getLogger(RpcAccountDirectory::class.java)
    private val lock = Any()
    private val verification = Any()
    @Volatile private var standing: Standing = initial(accounts, stored)

    /** The active account the last message told the operator about; a restart starts from the account that has credits, so it does not announce again what the previous process announced. Guarded by [lock]. */
    private var announced: RpcAccountKey? = RpcAccountRules.withCredits(standing.configs, standing.states)

    init {
        accounts.unreadable.forEach(::reportUnreadable)
    }

    private class Standing(
        val configs: RpcAccountConfigs,
        val unreadable: List<UnreadableRpcAccount>,
        val states: Map<RpcAccountKey, RpcAccountState>,
        val networks: Map<RpcAccountKey, AccountNetwork>,
        val returns: Map<RpcAccountKey, ReturnWait>,
    )

    override fun choose(): RpcEndpointChoice {
        val current = standing
        if (current.configs.configured.isEmpty()) return RpcEndpointChoice.NotConfigured
        val account = RpcAccountRules.active(current.configs, current.states, current.networks)?.let(current.configs::get) ?: return RpcEndpointChoice.OutOfCredits
        return RpcEndpointChoice.Use(RpcEndpointTarget(account.key.label, account.endpoint))
    }

    /** Verifies the accounts that could take over first, so the switch lands on an account known to be mainnet; no request is made inside a lock of the request path or a transaction. */
    override fun exhausted(account: String) {
        val key = RpcAccountKey.ofLabel(account)?.takeIf { standing.configs[it] != null } ?: return
        verifyReplacement(key)
        change(key) { state, now -> RpcAccountRules.afterExhausted(state, now) }
    }

    /** Reads the genesis hash of every account not yet verified; one that could not be checked is tried again by the next call. */
    fun verifyNetworks() {
        standing.configs.configured.forEach { verify(it.key) }
    }

    /** The accounts that can be used now, in position order. */
    fun configs(): RpcAccountConfigs = standing.configs

    /** True when at least one stored account can be used, whatever its credits. */
    override fun configured(): Boolean = standing.configs.configured.isNotEmpty()

    /** One account as the console shows it, or null when it is not stored. */
    fun statusOf(key: RpcAccountKey): RpcAccountStatus? = snapshot().accounts.firstOrNull { it.key == key }

    /**
     * Before [key] is removed: when it is the account in use, verifies the account that would take over, so the switch message the removal
     * causes names it. A request is made, so this is called outside any lock and transaction.
     */
    fun prepareRemoval(key: RpcAccountKey) {
        val current = standing
        if (RpcAccountRules.active(current.configs, current.states, current.networks) == key) verifyReplacement(key)
    }

    /**
     * Before the accounts are put in [order]: verifies the account that would then be first with credits, so the move takes effect at once
     * and its switch message names it. A request is made, so this is called outside any lock and transaction; a name that is not an account is skipped.
     */
    fun prepareReorder(order: List<RpcAccountKey>) {
        verifyUntilMainnet(order)
    }

    /** The host of the first account in position order, or null with none: what the probe names while every account is out of credits. */
    fun firstHost(): String? = standing.configs.configured.firstOrNull()?.host

    /**
     * Takes [accounts] and the state of the accounts that have none here yet from [stored], after the database was changed. An account that
     * stays keeps the state and the network this process knows. The switch message is published only when the account in use changes; a
     * request in flight finishes on the endpoint it was given. The account that takes over is not verified here, since no request is made
     * under the lock: until it is, capture holds.
     */
    fun replaceAccounts(accounts: StoredRpcAccounts, stored: List<RpcAccountState>) {
        synchronized(lock) {
            val now = clock.instant()
            val before = standing
            val replaced = Standing(
                accounts.configs,
                accounts.unreadable,
                keysOf(accounts).associateWith { key -> before.states[key] ?: stored.firstOrNull { it.key == key } ?: RpcAccountState.fresh(key, now) },
                keysOf(accounts).associateWith { key -> before.networks[key] ?: accounts.networkOf(key) },
                keysOf(accounts).associateWith { key -> before.returns[key] ?: ReturnWait.NONE },
            )
            standing = replaced
            accounts.unreadable.filter { unreadable -> before.unreadable.none { it.key == unreadable.key } }.forEach(::reportUnreadable)
            val previous = RpcAccountRules.active(before.configs, before.states, before.networks)
            val active = RpcAccountRules.active(replaced.configs, replaced.states, replaced.networks)
            if (active == previous) return
            if (active == null && awaitsVerification(replaced)) return
            val from = announced
            announced = active
            if (from == active) return
            publish(listOf(switchMessage(from, active, replaced, now)))
            reportSwitch(from, active)
        }
    }

    /** True when an account that has credits is only waiting to be verified: no message says capture is held, since it moves there once it is. */
    private fun awaitsVerification(current: Standing): Boolean =
        current.configs.configured.any { current.states.getValue(it.key).hasCredits && current.networks.getValue(it.key) == AccountNetwork.UNVERIFIED }

    /** Applies a balance read of [key]: zero credits marks it out, enough credits bring it back, a low balance is reported. */
    fun recordBalance(key: RpcAccountKey, read: BalanceRead) {
        change(key) { state, now -> RpcAccountRules.afterRead(state, read, now, resumeCredits) }
    }

    /** [key] answered a request although its balance could not say it has credits: it is back. */
    fun answered(key: RpcAccountKey) {
        change(key) { state, now -> RpcAccountRules.afterAnswer(state, now) }
    }

    fun snapshot(): RpcAccountsSnapshot {
        val current = standing
        val active = RpcAccountRules.active(current.configs, current.states, current.networks)
        val readable = current.configs.configured.map { config -> position(config.position, status(config, current, active)) }
        val unreadable = current.unreadable.map { account -> position(account.position, unreadableStatus(account)) }
        val accounts = (readable + unreadable).sortedBy { it.first }.map { it.second }
        return RpcAccountsSnapshot(active, accounts, RpcAccountTotals.of(accounts))
    }

    private fun position(position: Int, status: RpcAccountStatus) = position to status

    private fun status(config: RpcAccountConfig, current: Standing, active: RpcAccountKey?): RpcAccountStatus {
        val state = current.states.getValue(config.key)
        val standing = when {
            current.networks.getValue(config.key) == AccountNetwork.WRONG_NETWORK -> RpcAccountStanding.WRONG_NETWORK
            !state.hasCredits -> RpcAccountStanding.OUT_OF_CREDITS
            config.key == active -> RpcAccountStanding.ACTIVE
            else -> RpcAccountStanding.STANDBY
        }
        return RpcAccountStatus(config.key, config.position, standing, config.projectName, config.host, config.keyHint, config.addedAt, state)
    }

    private fun unreadableStatus(account: UnreadableRpcAccount) = RpcAccountStatus(
        account.key, account.position, RpcAccountStanding.UNREADABLE, account.projectName, account.host, account.keyHint, account.addedAt, RpcAccountState.fresh(account.key, clock.instant()),
    )

    /** Walks the other accounts that have credits in position order and verifies each unverified one, stopping at the first that is mainnet (plan 20261209, Rule 9). */
    private fun verifyReplacement(exhausted: RpcAccountKey) {
        verifyUntilMainnet(standing.configs.configured.map { it.key }.filter { it != exhausted })
    }

    private fun verifyUntilMainnet(candidates: List<RpcAccountKey>) {
        for (candidate in candidates) {
            if (standing.states[candidate]?.hasCredits != true) continue
            verify(candidate)
            if (standing.networks[candidate] == AccountNetwork.MAINNET) return
        }
    }

    private fun verify(key: RpcAccountKey) {
        val config = standing.configs[key] ?: return
        if (standing.networks[key] != AccountNetwork.UNVERIFIED) return
        synchronized(verification) {
            if (standing.networks[key] != AccountNetwork.UNVERIFIED) return
            val verified = when (networkCheck.check(config)) {
                NetworkCheck.Mainnet -> AccountNetwork.MAINNET
                NetworkCheck.OtherNetwork -> AccountNetwork.WRONG_NETWORK
                NetworkCheck.Refused, NetworkCheck.Unknown -> return
            }
            recordNetwork(key, verified)
        }
    }

    private fun recordNetwork(key: RpcAccountKey, network: AccountNetwork) {
        synchronized(lock) {
            val now = clock.instant()
            val before = standing
            val state = before.states[key] ?: return
            val after = Standing(before.configs, before.unreadable, before.states, before.networks + (key to network), before.returns)
            standing = after
            if (network == AccountNetwork.WRONG_NETWORK) {
                LogLine("An RPC account is not on mainnet, so this process never uses it.").field("account", key.label).warn(log)
            }
            val notifications = if (state.hasCredits) switchAfterCheck(after, now) else emptyList()
            persist(state, notifications.map { it.message }, network)
            notifications.firstOrNull()?.let { reportSwitch(it.from, it.to) }
        }
    }

    private class Switch(val from: RpcAccountKey?, val to: RpcAccountKey?, val message: OutboundNotification)

    /** The switch that a network just found makes, as zero or one message; guarded by [lock]. */
    private fun switchAfterCheck(after: Standing, now: Instant): List<Switch> {
        val to = RpcAccountRules.active(after.configs, after.states, after.networks)
        if (handOverGuess(after, to)) return emptyList()
        val from = announced
        if (to == from) return emptyList()
        announced = to
        return listOf(Switch(from, to, switchMessage(from, to, after, now)))
    }

    /**
     * After a restart [announced] is only a guess from credits, and may name an account that is on another network or not checked yet. It
     * moves silently to the next account that has credits, so the restart does not announce what the previous process already did. True
     * when it moved and [to] is still unknown: the account it moved to is announced once it is verified. Guarded by [lock].
     */
    private fun handOverGuess(after: Standing, to: RpcAccountKey?): Boolean {
        val guess = announced?.takeIf { after.networks[it] != AccountNetwork.MAINNET } ?: return false
        announced = RpcAccountRules.withCreditsAfter(after.configs, after.states, guess) ?: return false
        return to == null
    }

    private fun change(key: RpcAccountKey, transform: (RpcAccountState, Instant) -> RpcAccountState) {
        synchronized(lock) {
            val now = clock.instant()
            val before = standing
            val old = before.states[key] ?: return
            val settled = before.returns.getValue(key).settle(old, transform(old, now), now)
            val new = settled.state
            if (new == old) return
            val after = Standing(before.configs, before.unreadable, before.states + (key to new), before.networks, before.returns + (key to settled.wait))
            standing = after
            val from = announced
            val to = RpcAccountRules.active(after.configs, after.states, after.networks)
            announced = to
            persist(new, notifications(old, new, from, to, after, now))
            report(old, new, from, to)
        }
    }

    private fun notifications(
        old: RpcAccountState,
        new: RpcAccountState,
        from: RpcAccountKey?,
        to: RpcAccountKey?,
        after: Standing,
        now: Instant,
    ): List<OutboundNotification> = buildList {
        if (from != to) add(switchMessage(from, to, after, now))
        val balance = new.balance
        if (balance != null && new.balanceProblem == null && new.balanceCheckedAt != old.balanceCheckedAt && RpcAccountRules.isLow(balance, lowBalancePercent)) {
            add(RpcAccountMessages.lowBalance(after.configs.getValue(new.key), new))
        }
    }

    private fun switchMessage(from: RpcAccountKey?, to: RpcAccountKey?, after: Standing, now: Instant) =
        RpcAccountMessages.switched(from, to, now, after.configs, after.states, zone)

    private fun persist(state: RpcAccountState, notifications: List<OutboundNotification>, network: AccountNetwork? = null) {
        try {
            store.save(state, notifications, network)
        } catch (e: RuntimeException) {
            LogLine("Could not store the state of an RPC account; it is kept in memory and stored again by the next balance read.")
                .field("account", state.key.label).error(log, e)
        }
    }

    private fun publish(notifications: List<OutboundNotification>) {
        try {
            store.publish(notifications)
        } catch (e: RuntimeException) {
            LogLine("Could not store the message of a change of RPC accounts.").error(log, e)
        }
    }

    private fun reportUnreadable(account: UnreadableRpcAccount) {
        LogLine("A stored RPC account cannot be read, so it is never used; the secrets key changed or its row was damaged.").field("account", account.key.label).warn(log)
    }

    private fun reportSwitch(from: RpcAccountKey?, to: RpcAccountKey?) {
        if (to == null && standing.configs.configured.isEmpty()) {
            LogLine("No RPC account is stored, so capture is held until one is added.").field("previous", from?.label).warn(log)
        } else if (to == null) {
            LogLine("No RPC account has credits, so capture is held until one has again.").field("previous", from?.label).warn(log)
        } else {
            LogLine("The active RPC account changed.").field("account", to.label).field("previous", from?.label).warn(log)
        }
    }

    private fun report(old: RpcAccountState, new: RpcAccountState, from: RpcAccountKey?, to: RpcAccountKey?) {
        if (from != to) reportSwitch(from, to)
        if (old.balanceProblem != new.balanceProblem) {
            val problem = new.balanceProblem
            if (problem == null) {
                LogLine("The credit balance of an RPC account can be read again.").field("account", new.key.label).info(log)
            } else {
                LogLine("Could not read the credit balance of an RPC account: {}.", problem.meaning)
                    .field("account", new.key.label).field("problem", problem.name).warn(log)
            }
        }
    }

    private fun initial(accounts: StoredRpcAccounts, stored: List<RpcAccountState>): Standing {
        val now = clock.instant()
        val keys = keysOf(accounts)
        return Standing(
            accounts.configs,
            accounts.unreadable,
            keys.associateWith { key -> stored.firstOrNull { it.key == key } ?: RpcAccountState.fresh(key, now) },
            keys.associateWith(accounts::networkOf),
            keys.associateWith { ReturnWait.NONE },
        )
    }

    private fun keysOf(accounts: StoredRpcAccounts): List<RpcAccountKey> = accounts.configs.configured.map { it.key }
}
