package com.trenching.bot.console.mapper

import com.trenching.bot.console.api.dto.ConsoleErrorResponse
import com.trenching.bot.console.solana.accounts.application.AddAccountResult
import com.trenching.bot.console.solana.accounts.application.RemoveAccountResult
import com.trenching.bot.console.solana.accounts.application.RenameAccountResult
import com.trenching.bot.console.solana.accounts.application.ReorderAccountsResult
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test
import org.springframework.http.ResponseEntity

/** Each refusal of a change to the accounts has the status and code of the plan's HTTP table, and names the field at fault. */
class RpcAccountResultMapperTest {
    private val mapper = RpcAccountResultMapper(RpcAccountsMapperImpl(), ConsoleErrorMapperImpl())

    private fun error(response: ResponseEntity<*>): Triple<Int, String, Set<String>> {
        val body = response.body as ConsoleErrorResponse
        return Triple(response.statusCode.value(), body.code, body.fields.keys)
    }

    @Test
    fun `adding answers the plan's status and code for each refusal`() {
        assertEquals(Triple(400, "VALIDATION", setOf("apiKey")), error(mapper.toResponse(AddAccountResult.Invalid(mapOf("apiKey" to "is invalid")))))
        assertEquals(Triple(409, "ACCOUNT_NAME_TAKEN", setOf("projectName")), error(mapper.toResponse(AddAccountResult.NameTaken)))
        assertEquals(Triple(409, "ACCOUNT_KEY_TAKEN", setOf("apiKey")), error(mapper.toResponse(AddAccountResult.KeyTaken)))
        assertEquals(Triple(409, "ACCOUNT_PROJECT_TAKEN", setOf("projectId")), error(mapper.toResponse(AddAccountResult.ProjectTaken)))
        assertEquals(Triple(409, "ACCOUNT_LIMIT_REACHED", emptySet()), error(mapper.toResponse(AddAccountResult.LimitReached)))
        assertEquals(Triple(409, "ACCOUNT_CHANGED", emptySet()), error(mapper.toResponse(AddAccountResult.ChangedMeanwhile)))
        assertEquals(Triple(422, "ACCOUNT_KEY_REFUSED", setOf("apiKey")), error(mapper.toResponse(AddAccountResult.KeyRefused)))
        assertEquals(Triple(422, "ACCOUNT_WRONG_NETWORK", setOf("apiKey")), error(mapper.toResponse(AddAccountResult.WrongNetwork)))
        assertEquals(Triple(422, "ACCOUNT_PROJECT_MISMATCH", setOf("projectId")), error(mapper.toResponse(AddAccountResult.ProjectMismatch)))
        assertEquals(Triple(502, "PROVIDER_UNAVAILABLE", emptySet()), error(mapper.toResponse(AddAccountResult.ProviderUnavailable)))
        assertEquals(Triple(503, "SECRETS_KEY_NOT_CONFIGURED", emptySet()), error(mapper.toResponse(AddAccountResult.SecretsKeyMissing)))
    }

    @Test
    fun `renaming, removing and ordering answer the plan's status and code`() {
        assertEquals(Triple(409, "ACCOUNT_NAME_TAKEN", setOf("projectName")), error(mapper.toResponse(RenameAccountResult.NameTaken)))
        assertEquals(Triple(404, "ACCOUNT_NOT_FOUND", emptySet()), error(mapper.toResponse(RenameAccountResult.NotFound)))
        assertEquals(Triple(404, "ACCOUNT_NOT_FOUND", emptySet()), error(mapper.toResponse(RemoveAccountResult.NotFound)))
        assertEquals(Triple(409, "ACCOUNT_ORDER_MISMATCH", setOf("names")), error(mapper.toResponse(ReorderAccountsResult.OrderMismatch)))
        assertEquals(204, mapper.toResponse(RemoveAccountResult.Removed).statusCode.value())
        assertNull(mapper.toResponse(RemoveAccountResult.Removed).body)
        listOf(RenameAccountResult.SecretsKeyMissing, RemoveAccountResult.SecretsKeyMissing, ReorderAccountsResult.SecretsKeyMissing).forEach {
            val response = when (it) {
                is RenameAccountResult -> mapper.toResponse(it)
                is RemoveAccountResult -> mapper.toResponse(it)
                is ReorderAccountsResult -> mapper.toResponse(it)
                else -> error("not a result")
            }
            assertEquals(Triple(503, "SECRETS_KEY_NOT_CONFIGURED", emptySet()), error(response))
        }
    }
}
