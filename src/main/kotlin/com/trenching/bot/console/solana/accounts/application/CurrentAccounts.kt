package com.trenching.bot.console.solana.accounts.application

/** The stored accounts in position order and the highest id any row ever had, as one transaction read them. */
class CurrentAccounts(val accounts: List<StoredRpcAccount>, val highestId: Long)
