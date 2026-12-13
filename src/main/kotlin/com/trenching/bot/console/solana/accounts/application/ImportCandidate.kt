package com.trenching.bot.console.solana.accounts.application

/** An account of the server's own variables, to be stored once. [trusted] marks the one that was always taken as mainnet. Its [toString] shows nothing. */
class ImportCandidate(
    val endpoint: String,
    val host: String,
    val projectId: String?,
    val trusted: Boolean,
) {
    override fun toString(): String = "ImportCandidate"
}
