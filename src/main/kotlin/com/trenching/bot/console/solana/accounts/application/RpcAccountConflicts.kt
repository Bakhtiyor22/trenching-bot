package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey

/** The rules that keep accounts apart (plan 20261210, Rules 2 and 6): how many there may be, and what two may never share. The table's unique keys refuse the same duplicates when two changes race. */
object RpcAccountConflicts {
    const val MAX_ACCOUNTS = 20

    /** Why an account with this [nameKey], [endpointFingerprint] and [projectFingerprint] cannot be added to [existing], or null when it can. */
    fun ofAdd(existing: List<StoredRpcAccount>, nameKey: String, endpointFingerprint: String, projectFingerprint: String?): AddAccountResult? = when {
        existing.size >= MAX_ACCOUNTS -> AddAccountResult.LimitReached
        nameTaken(existing, nameKey, except = null) -> AddAccountResult.NameTaken
        existing.any { it.endpointFingerprint == endpointFingerprint } -> AddAccountResult.KeyTaken
        projectFingerprint != null && existing.any { it.projectIdFingerprint == projectFingerprint } -> AddAccountResult.ProjectTaken
        else -> null
    }

    /** True when an account other than [except] already has [nameKey]. */
    fun nameTaken(existing: List<StoredRpcAccount>, nameKey: String, except: RpcAccountKey?): Boolean =
        existing.any { it.key != except && it.projectNameKey == nameKey }
}
