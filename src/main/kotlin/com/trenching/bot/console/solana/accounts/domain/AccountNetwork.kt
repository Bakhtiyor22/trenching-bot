package com.trenching.bot.console.solana.accounts.domain

/** What is known of the network an account's endpoint serves, kept with the account so a restart does not check it again. An imported primary is stored [MAINNET] as it always was trusted; every other account is [UNVERIFIED] until its genesis hash was read. */
enum class AccountNetwork { UNVERIFIED, MAINNET, WRONG_NETWORK }
