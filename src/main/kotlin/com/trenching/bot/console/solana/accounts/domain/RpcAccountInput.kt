package com.trenching.bot.console.solana.accounts.domain

import java.util.Locale

/**
 * What an account's typed fields must look like (plan 20261210, Rule 1). Each function returns the trimmed value, or null when it is
 * not acceptable; the reason for a field is the same whatever the value, so a refusal never quotes it.
 */
object RpcAccountInput {
    const val PROJECT_NAME = "projectName"
    const val PROJECT_ID = "projectId"
    const val API_KEY = "apiKey"

    const val MAX_NAME_LENGTH = 64
    const val MAX_PROJECT_ID_LENGTH = 128
    const val MIN_API_KEY_LENGTH = 16
    const val MAX_API_KEY_LENGTH = 128

    private val API_KEY_CHARACTERS = Regex("[A-Za-z0-9_-]+")

    private val REASONS = mapOf(
        PROJECT_NAME to "must be 1 to $MAX_NAME_LENGTH characters with no control characters",
        PROJECT_ID to "must be 1 to $MAX_PROJECT_ID_LENGTH characters",
        API_KEY to "must be $MIN_API_KEY_LENGTH to $MAX_API_KEY_LENGTH letters, digits, hyphens or underscores",
    )

    fun projectName(raw: String?): String? =
        raw?.trim()?.takeIf { it.length in 1..MAX_NAME_LENGTH && it.none(Char::isISOControl) && nameKey(it).length <= MAX_NAME_LENGTH }

    /** The name as the table compares it: two names that differ only in case are one name. */
    fun nameKey(name: String): String = name.lowercase(Locale.ROOT)

    fun projectId(raw: String?): String? = raw?.trim()?.takeIf { it.length in 1..MAX_PROJECT_ID_LENGTH }

    fun apiKey(raw: String?): String? =
        raw?.trim()?.takeIf { it.length in MIN_API_KEY_LENGTH..MAX_API_KEY_LENGTH && API_KEY_CHARACTERS.matches(it) }

    /** The invalid fields among the cleaned values given, a null being an invalid one, each with its reason. */
    fun violations(projectName: String?, projectId: String?, apiKey: String?): Map<String, String> =
        listOf(PROJECT_NAME to projectName, PROJECT_ID to projectId, API_KEY to apiKey)
            .filter { (_, value) -> value == null }
            .map { (field, _) -> violation(field) }
            .fold(emptyMap()) { all, one -> all + one }

    /** The one field [field] with its reason. */
    fun violation(field: String): Map<String, String> = mapOf(field to requireNotNull(REASONS[field]) { "A known field field=$field" })
}
