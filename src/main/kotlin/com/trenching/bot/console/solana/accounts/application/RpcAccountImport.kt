package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.common.LogLine
import com.trenching.bot.config.SimulationClock
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import java.time.Clock
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Stores the accounts of the server's own variables once, so a deploy keeps capture running while accounts move into the console (plan
 * 20261210, Decision 8). It runs only while the settings table has never held a row: after the first run, even after every account was
 * removed, the variables are not read again. The first candidate becomes position 1 and the next position 2, named `Account <position>`.
 * Without a secrets key nothing can be sealed, so nothing is stored and one warning says so.
 */
@Service
class RpcAccountImport(
    private val rows: RpcAccountSettingsRows,
    private val cipher: CredentialCipher,
    @param:Qualifier(SimulationClock.NAME) private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(RpcAccountImport::class.java)

    @Transactional
    fun importOnce(candidates: List<ImportCandidate>): ImportOutcome {
        if (rows.hasEverHeldAnAccount()) return ImportOutcome.AlreadyDone
        if (candidates.isEmpty()) return ImportOutcome.NothingToImport
        if (!cipher.ready) {
            LogLine("RPC accounts are set in the server's variables but TRENCHING_SECRETS_KEY is not, so they are not imported and no RPC account is available.")
                .field("accounts", candidates.size).warn(log)
            return ImportOutcome.NoSecretsKey
        }
        candidates.forEachIndexed { index, candidate -> rows.insert(stored(index + 1, candidate)) }
        LogLine("RPC accounts of the server's variables were imported.").field("accounts", candidates.size).info(log)
        return ImportOutcome.Imported(candidates.size)
    }

    private fun stored(position: Int, candidate: ImportCandidate): StoredRpcAccount {
        val sealed = SealedCredentials(cipher, candidate.endpoint, candidate.projectId)
        return StoredRpcAccount(
            key = RpcAccountKey(position.toLong()),
            position = position,
            projectName = "$NAME_PREFIX$position",
            endpointSecret = sealed.endpointSecret,
            endpointFingerprint = sealed.endpointFingerprint,
            projectIdSecret = sealed.projectIdSecret,
            projectIdFingerprint = sealed.projectIdFingerprint,
            keyHint = sealed.keyHint,
            host = candidate.host,
            network = if (candidate.trusted) AccountNetwork.MAINNET else AccountNetwork.UNVERIFIED,
            imported = true,
            createdAt = clock.instant(),
        )
    }

    companion object {
        const val NAME_PREFIX = "Account "
    }
}
