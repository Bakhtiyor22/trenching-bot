package com.trenching.bot.console.config

import com.trenching.bot.console.solana.accounts.TestCredentialCipher
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver
import org.springframework.boot.context.properties.source.ConfigurationPropertySources
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.env.MapPropertySource
import org.springframework.core.io.ClassPathResource
import org.springframework.mock.env.MockEnvironment

/**
 * The properties of `application.yml` as the environment fills them: the four server variables fill the import values, the secrets key
 * binds from its variable, and the `test` profile blanks all of them whatever the machine exports. The binder sees only `application.yml`,
 * the test profile's file where the test asks for it, and the variables the test passes: never this machine's environment or system
 * properties, so an exported variable cannot change a result or appear in a failure. Every value here is a fake `*.example.test` address.
 */
class SolanaAccountsBindingTest {
    private val primaryUrl = "https://primary.example.test/"
    private val backupUrl = "https://backup.example.test/"

    private fun environment(variables: Map<String, String>, testProfile: Boolean): MockEnvironment {
        val environment = MockEnvironment()
        val sources = environment.propertySources
        sources.addLast(MapPropertySource("variables", variables))
        if (testProfile) yaml("application-test.yml").forEach(sources::addLast)
        yaml("application.yml").forEach(sources::addLast)
        return environment
    }

    private fun binder(environment: MockEnvironment) =
        Binder(ConfigurationPropertySources.from(environment.propertySources), PropertySourcesPlaceholdersResolver(environment))

    private fun bind(variables: Map<String, String>, testProfile: Boolean = false): SolanaRpcProperties =
        binder(environment(variables, testProfile)).bind("trenching.solana", SolanaRpcProperties::class.java).orElseGet { SolanaRpcProperties() }

    private fun secrets(variables: Map<String, String>, testProfile: Boolean = false): EncryptionKeyProperties =
        binder(environment(variables, testProfile)).bind("trenching.secrets", EncryptionKeyProperties::class.java).orElseGet { EncryptionKeyProperties() }

    private fun yaml(file: String) = YamlPropertySourceLoader().load(file, ClassPathResource(file))

    @Test
    fun `the four server variables fill the import values`() {
        val import = bind(
            mapOf(
                "SOLANA_RPC_URL" to primaryUrl, "SOLANA_RPC_BACKUP_URL" to backupUrl,
                "HELIUS_PROJECT_ID" to "project-1", "HELIUS_BACKUP_PROJECT_ID" to "project-2",
            ),
        ).import

        assertEquals(primaryUrl, import.primaryRpcUrl)
        assertEquals(backupUrl, import.backupRpcUrl)
        assertEquals("project-1", import.primaryProjectId)
        assertEquals("project-2", import.backupProjectId)
    }

    @Test
    fun `the numbered variables of the earlier slots are no longer read`() {
        val import = bind(mapOf("SOLANA_RPC_URL_1" to primaryUrl, "SOLANA_RPC_URL_3" to backupUrl, "HELIUS_PROJECT_ID_1" to "project-1")).import

        assertNull(import.primaryRpcUrl)
        assertNull(import.backupRpcUrl)
        assertNull(import.primaryProjectId)
    }

    @Test
    fun `without any variable nothing is imported, the helius address is the default and there is no secrets key`() {
        val properties = bind(emptyMap())

        assertNull(properties.import.primaryRpcUrl)
        assertEquals("https://mainnet.helius-rpc.com", properties.heliusRpcUrl)
        assertNull(secrets(emptyMap()).keyBytes)
    }

    @Test
    fun `the secrets key binds from its variable`() {
        assertEquals(TestCredentialCipher.KEY.toList(), secrets(mapOf("TRENCHING_SECRETS_KEY" to TestCredentialCipher.KEY_BASE64)).keyBytes?.toList())
    }

    @Test
    fun `under the test profile every one of them is blank even when the variables are set`() {
        val variables = mapOf(
            "SOLANA_RPC_URL" to primaryUrl, "SOLANA_RPC_BACKUP_URL" to backupUrl, "HELIUS_PROJECT_ID" to "project-1",
            "HELIUS_BACKUP_PROJECT_ID" to "project-2", "TRENCHING_SECRETS_KEY" to TestCredentialCipher.KEY_BASE64,
        )
        assertEquals(primaryUrl, bind(variables).import.primaryRpcUrl, "the same variables fill the values without the test profile")

        val properties = bind(variables, testProfile = true)

        assertNull(properties.import.primaryRpcUrl)
        assertNull(properties.import.backupRpcUrl)
        assertNull(properties.import.primaryProjectId)
        assertNull(properties.import.backupProjectId)
        assertNull(secrets(variables, testProfile = true).keyBytes)
    }

    @Test
    fun `a test that sets a value itself still gets it under the test profile`() {
        val properties = bind(mapOf("SOLANA_RPC_URL" to primaryUrl, "trenching.solana.import.primary-rpc-url" to backupUrl), testProfile = true)

        assertEquals(backupUrl, properties.import.primaryRpcUrl)
    }
}
