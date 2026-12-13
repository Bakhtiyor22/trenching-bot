package com.trenching.bot.console.solana.accounts.application

/**
 * What the operator typed to add an account. A field is null when the request left it out. The API key is a credential, so [toString]
 * shows the project name only.
 */
class AddAccountCommand(
    val projectName: String?,
    val projectId: String?,
    val apiKey: String?,
) {
    override fun toString(): String = "AddAccountCommand(projectName=$projectName)"
}
