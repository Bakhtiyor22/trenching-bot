package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.common.LogLine
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.BalanceProblem
import com.trenching.bot.console.solana.accounts.domain.BalanceRead
import com.trenching.bot.console.solana.accounts.domain.NetworkCheck
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfig
import com.trenching.bot.console.solana.accounts.domain.RpcAccountInput
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountRules
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import java.time.Clock
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException

/**
 * Adds, renames, reorders and removes the stored RPC accounts and tells the directory at once (plan 20261210, Rules 1 to 12).
 *
 * An added account is checked with the provider before anything is stored: its genesis hash must say mainnet and its project id must
 * belong to the key, and both checks run outside any lock and transaction. The change itself is one short transaction, taken one at a time
 * under [changes], and then the directory takes the new list. The account ids are assigned under that lock, one more than the highest ever
 * used; the table's unique keys still refuse a duplicate, and a refusal by a key is answered as the duplicate it is.
 *
 * Without a secrets key nothing can be sealed or opened, so every change is refused. No result, log line or exception here carries the API key,
 * the endpoint or the project id.
 */
class RpcAccountSettingsService(
    private val cipher: CredentialCipher,
    private val networkCheck: RpcAccountNetworkCheck,
    private val balances: RpcAccountBalances,
    private val transaction: RpcAccountSettingsTransaction,
    private val loader: RpcAccountSettingsLoader,
    private val store: RpcAccountStore,
    private val directory: RpcAccountDirectory,
    private val clock: Clock,
    private val heliusRpcUrl: String,
    private val resumeCredits: Long,
) {
    private val log = LoggerFactory.getLogger(RpcAccountSettingsService::class.java)
    private val changes = Any()
    @Volatile private var stale = false

    /** True when changes can be made, which they can only with a secrets key. */
    fun canEdit(): Boolean = cipher.ready

    fun add(command: AddAccountCommand): AddAccountResult {
        if (!cipher.ready) return AddAccountResult.SecretsKeyMissing
        val name = RpcAccountInput.projectName(command.projectName)
        val projectId = RpcAccountInput.projectId(command.projectId)
        val apiKey = RpcAccountInput.apiKey(command.apiKey)
        if (name == null || projectId == null || apiKey == null) return AddAccountResult.Invalid(RpcAccountInput.violations(name, projectId, apiKey))
        val candidate = NewRpcAccount(cipher, name, projectId, "$heliusRpcUrl/?api-key=$apiKey")
        conflictOf(transaction.current().accounts, candidate)?.let { return it }
        val probe = candidate.probe(clock.instant())
        refusal(probe)?.let { return it }
        val read = balances.read(probe)
        if (read is BalanceRead.Unavailable && read.problem == BalanceProblem.INVALID_PROJECT) return AddAccountResult.ProjectMismatch
        return store(candidate, read)
    }

    fun remove(key: RpcAccountKey): RemoveAccountResult {
        if (!cipher.ready) return RemoveAccountResult.SecretsKeyMissing
        directory.prepareRemoval(key)
        synchronized(changes) {
            if (!transaction.remove(key, clock.instant())) return RemoveAccountResult.NotFound
            apply(key)
        }
        LogLine("An RPC account was removed.").field("account", key.label).info(log)
        return RemoveAccountResult.Removed
    }

    fun rename(key: RpcAccountKey, name: String?): RenameAccountResult {
        if (!cipher.ready) return RenameAccountResult.SecretsKeyMissing
        val valid = RpcAccountInput.projectName(name) ?: return RenameAccountResult.Invalid(RpcAccountInput.violation(RpcAccountInput.PROJECT_NAME))
        synchronized(changes) {
            val current = transaction.current().accounts
            val row = current.firstOrNull { it.key == key } ?: return RenameAccountResult.NotFound
            if (RpcAccountConflicts.nameTaken(current, RpcAccountInput.nameKey(valid), except = key)) return RenameAccountResult.NameTaken
            val renamed = try {
                transaction.rename(key, valid, clock.instant())
            } catch (e: DataIntegrityViolationException) {
                return if (RpcAccountConflicts.nameTaken(transaction.current().accounts, RpcAccountInput.nameKey(valid), except = key)) RenameAccountResult.NameTaken else throw e
            }
            if (!renamed) return RenameAccountResult.NotFound
            val applied = apply(key)
            LogLine("An RPC account was renamed.").field("account", key.label).info(log)
            return RenameAccountResult.Renamed(if (applied) listed(key) else unreloaded(row, valid))
        }
    }

    fun reorder(keys: List<RpcAccountKey>): ReorderAccountsResult {
        if (!cipher.ready) return ReorderAccountsResult.SecretsKeyMissing
        if (!namesEveryAccount(keys)) return ReorderAccountsResult.OrderMismatch
        directory.prepareReorder(keys)
        synchronized(changes) {
            if (!namesEveryAccount(keys)) return ReorderAccountsResult.OrderMismatch
            transaction.reorder(keys, clock.instant())
            val applied = apply(null)
            LogLine("The RPC accounts were reordered.").field("accounts", keys.size).info(log)
            return ReorderAccountsResult.Reordered(if (applied) directory.snapshot() else unreloaded(keys))
        }
    }

    /** Puts the list in use right when the last change was stored but could not be loaded into it; the timed refresh calls this, and the next change loads the list anyway. */
    fun reloadIfStale() {
        if (!stale) return
        synchronized(changes) {
            if (stale) apply(null)
        }
    }

    private fun namesEveryAccount(keys: List<RpcAccountKey>): Boolean {
        val current = transaction.current().accounts.map { it.key }
        return keys.size == current.size && keys.toSet() == current.toSet()
    }

    /** The first reason the provider gives not to store [probe], or null when it answered mainnet. */
    private fun refusal(probe: RpcAccountConfig): AddAccountResult? = when (networkCheck.check(probe)) {
        NetworkCheck.Mainnet -> null
        NetworkCheck.OtherNetwork -> AddAccountResult.WrongNetwork
        NetworkCheck.Refused -> AddAccountResult.KeyRefused
        NetworkCheck.Unknown -> AddAccountResult.ProviderUnavailable
    }

    private fun store(candidate: NewRpcAccount, read: BalanceRead): AddAccountResult = synchronized(changes) {
        val current = transaction.current()
        conflictOf(current.accounts, candidate)?.let { return it }
        val key = RpcAccountKey(current.highestId + 1)
        val now = clock.instant()
        val sealed = candidate.sealed
        val account = StoredRpcAccount(
            key = key,
            position = current.accounts.size + 1,
            projectName = candidate.name,
            endpointSecret = sealed.endpointSecret,
            endpointFingerprint = sealed.endpointFingerprint,
            projectIdSecret = sealed.projectIdSecret,
            projectIdFingerprint = sealed.projectIdFingerprint,
            keyHint = sealed.keyHint,
            host = candidate.host,
            network = AccountNetwork.MAINNET,
            imported = false,
            createdAt = now,
        )
        val state = RpcAccountRules.afterRead(RpcAccountState.fresh(key, now), read, now, resumeCredits)
        try {
            transaction.add(account, state)
        } catch (e: DataIntegrityViolationException) {
            return conflictOf(transaction.current().accounts, candidate) ?: AddAccountResult.ChangedMeanwhile
        }
        val applied = apply(key)
        LogLine("An RPC account was added.").field("account", key.label).info(log)
        AddAccountResult.Added(if (applied) listed(key) else unreloaded(account, account.projectName, state))
    }

    private fun conflictOf(existing: List<StoredRpcAccount>, candidate: NewRpcAccount): AddAccountResult? =
        RpcAccountConflicts.ofAdd(existing, candidate.nameKey, candidate.sealed.endpointFingerprint, candidate.sealed.projectIdFingerprint)

    private fun listed(key: RpcAccountKey): RpcAccountStatus = checkNotNull(directory.statusOf(key)) { "A stored account is listed account=${key.label}" }

    /**
     * Loads the stored accounts into the directory. The change is already committed when this runs, so a failure is logged and remembered
     * ([stale]) and never reaches the client: the list is loaded again by the next change or the timed refresh. True when the directory has the list.
     */
    private fun apply(key: RpcAccountKey?): Boolean = try {
        directory.replaceAccounts(loader.load(), store.load())
        stale = false
        true
    } catch (e: RuntimeException) {
        stale = true
        LogLine("The RPC accounts were stored but the list in use could not be reloaded; it is reloaded by the next change or refresh.").field("account", key?.label).error(log, e)
        false
    }

    /** An account as it was stored, for a change whose list could not be loaded into the directory: nothing is in use yet, so it stands by or is out of credits. */
    private fun unreloaded(row: StoredRpcAccount, name: String, state: RpcAccountState? = null): RpcAccountStatus {
        val known = directory.statusOf(row.key)
        val held = state ?: known?.state ?: RpcAccountState.fresh(row.key, clock.instant())
        val standing = known?.standing ?: if (held.hasCredits) RpcAccountStanding.STANDBY else RpcAccountStanding.OUT_OF_CREDITS
        return RpcAccountStatus(row.key, row.position, standing, name, row.host, row.keyHint, row.createdAt, held)
    }

    /** The list as it was stored, from the accounts the directory still holds. */
    private fun unreloaded(order: List<RpcAccountKey>): RpcAccountsSnapshot {
        val before = directory.snapshot()
        val byKey = before.accounts.associateBy { it.key }
        val accounts = order.mapIndexedNotNull { index, key -> byKey[key]?.copy(position = index + 1) }
        return RpcAccountsSnapshot(before.active, accounts, RpcAccountTotals.of(accounts))
    }
}
