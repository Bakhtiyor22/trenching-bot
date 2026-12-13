package com.trenching.bot.console.mapper

import com.trenching.bot.console.api.dto.ConsoleErrorResponse
import com.trenching.bot.console.solana.accounts.application.AddAccountResult
import com.trenching.bot.console.solana.accounts.application.RemoveAccountResult
import com.trenching.bot.console.solana.accounts.application.RenameAccountResult
import com.trenching.bot.console.solana.accounts.application.ReorderAccountsResult
import com.trenching.bot.console.solana.accounts.application.RpcAccountConflicts
import com.trenching.bot.console.solana.accounts.domain.RpcAccountInput
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component

/**
 * Translates the result of a change to the accounts into its HTTP answer: the status and the console error body. A refusal names the field at
 * fault and never its value.
 */
@Component
class RpcAccountResultMapper(
    private val accounts: RpcAccountsMapper,
    private val errors: ConsoleErrorMapper,
) {
    fun toResponse(result: AddAccountResult): ResponseEntity<*> = when (result) {
        is AddAccountResult.Added -> ResponseEntity.status(HttpStatus.CREATED).body(accounts.toResponse(result.account))
        is AddAccountResult.Invalid -> invalid(result.fields)
        AddAccountResult.NameTaken -> failure(HttpStatus.CONFLICT, ACCOUNT_NAME_TAKEN, "An account with this name exists", RpcAccountInput.PROJECT_NAME)
        AddAccountResult.KeyTaken -> failure(HttpStatus.CONFLICT, ACCOUNT_KEY_TAKEN, "An account with this API key exists", RpcAccountInput.API_KEY)
        AddAccountResult.ProjectTaken -> failure(HttpStatus.CONFLICT, ACCOUNT_PROJECT_TAKEN, "An account with this project id exists", RpcAccountInput.PROJECT_ID)
        AddAccountResult.LimitReached -> failure(HttpStatus.CONFLICT, ACCOUNT_LIMIT_REACHED, "At most ${RpcAccountConflicts.MAX_ACCOUNTS} accounts can be stored")
        AddAccountResult.ChangedMeanwhile -> failure(HttpStatus.CONFLICT, ACCOUNT_CHANGED, "The accounts changed while this was being added; try again")
        AddAccountResult.KeyRefused -> failure(HttpStatus.UNPROCESSABLE_ENTITY, ACCOUNT_KEY_REFUSED, "The provider refused this API key", RpcAccountInput.API_KEY)
        AddAccountResult.WrongNetwork -> failure(HttpStatus.UNPROCESSABLE_ENTITY, ACCOUNT_WRONG_NETWORK, "This key is not for Solana mainnet", RpcAccountInput.API_KEY)
        AddAccountResult.ProjectMismatch ->
            failure(HttpStatus.UNPROCESSABLE_ENTITY, ACCOUNT_PROJECT_MISMATCH, "The provider says this project id does not belong to the key", RpcAccountInput.PROJECT_ID)
        AddAccountResult.ProviderUnavailable -> providerUnavailable()
        AddAccountResult.SecretsKeyMissing -> secretsKeyMissing()
    }

    fun toResponse(result: RenameAccountResult): ResponseEntity<*> = when (result) {
        is RenameAccountResult.Renamed -> ResponseEntity.ok(accounts.toResponse(result.account))
        is RenameAccountResult.Invalid -> invalid(result.fields)
        RenameAccountResult.NameTaken -> failure(HttpStatus.CONFLICT, ACCOUNT_NAME_TAKEN, "An account with this name exists", RpcAccountInput.PROJECT_NAME)
        RenameAccountResult.NotFound -> notFound()
        RenameAccountResult.SecretsKeyMissing -> secretsKeyMissing()
    }

    fun toResponse(result: RemoveAccountResult): ResponseEntity<*> = when (result) {
        RemoveAccountResult.Removed -> ResponseEntity.noContent().build<Void>()
        RemoveAccountResult.NotFound -> notFound()
        RemoveAccountResult.SecretsKeyMissing -> secretsKeyMissing()
    }

    fun toResponse(result: ReorderAccountsResult): ResponseEntity<*> = when (result) {
        is ReorderAccountsResult.Reordered -> ResponseEntity.ok(accounts.toResponse(result.accounts, canEdit = true))
        ReorderAccountsResult.OrderMismatch -> failure(HttpStatus.CONFLICT, ACCOUNT_ORDER_MISMATCH, "The names must be exactly the current accounts, each once", NAMES)
        ReorderAccountsResult.SecretsKeyMissing -> secretsKeyMissing()
    }

    private fun invalid(fields: Map<String, String>): ResponseEntity<ConsoleErrorResponse> =
        ResponseEntity.status(HttpStatus.BAD_REQUEST).body(errors.toResponse(VALIDATION, "A field is invalid", fields))

    private fun notFound() = failure(HttpStatus.NOT_FOUND, ACCOUNT_NOT_FOUND, "No such account")

    private fun providerUnavailable() = failure(HttpStatus.BAD_GATEWAY, PROVIDER_UNAVAILABLE, "The provider could not be reached; try again")

    private fun secretsKeyMissing() =
        failure(HttpStatus.SERVICE_UNAVAILABLE, SECRETS_KEY_NOT_CONFIGURED, "The server has no secrets key, so accounts cannot be changed")

    private fun failure(status: HttpStatus, code: String, message: String, field: String? = null): ResponseEntity<ConsoleErrorResponse> {
        val fields = field?.let { mapOf(it to message) }.orEmpty()
        return ResponseEntity.status(status).body(errors.toResponse(code, message, fields))
    }

    private companion object {
        const val VALIDATION = "VALIDATION"
        const val ACCOUNT_NAME_TAKEN = "ACCOUNT_NAME_TAKEN"
        const val ACCOUNT_KEY_TAKEN = "ACCOUNT_KEY_TAKEN"
        const val ACCOUNT_PROJECT_TAKEN = "ACCOUNT_PROJECT_TAKEN"
        const val ACCOUNT_LIMIT_REACHED = "ACCOUNT_LIMIT_REACHED"
        const val ACCOUNT_CHANGED = "ACCOUNT_CHANGED"
        const val ACCOUNT_KEY_REFUSED = "ACCOUNT_KEY_REFUSED"
        const val ACCOUNT_WRONG_NETWORK = "ACCOUNT_WRONG_NETWORK"
        const val ACCOUNT_PROJECT_MISMATCH = "ACCOUNT_PROJECT_MISMATCH"
        const val ACCOUNT_ORDER_MISMATCH = "ACCOUNT_ORDER_MISMATCH"
        const val ACCOUNT_NOT_FOUND = "ACCOUNT_NOT_FOUND"
        const val PROVIDER_UNAVAILABLE = "PROVIDER_UNAVAILABLE"
        const val SECRETS_KEY_NOT_CONFIGURED = "SECRETS_KEY_NOT_CONFIGURED"
        const val NAMES = "names"
    }
}
