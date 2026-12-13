package com.trenching.bot.console.solana.accounts.infrastructure.persistence

import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

/**
 * One RPC account the operator added, or that was imported from the server's variables (plan 20261210). The endpoint and the project id
 * are stored sealed (version byte, nonce, ciphertext), never in plain text; the fingerprints are keyed digests that make duplicates
 * impossible without holding the value. The id is assigned by the application and never reused: a removed account keeps its row with the
 * secrets, fingerprints, name key and position erased and [removedAt] set.
 */
@Entity
@Table(
    name = "rpc_account_settings",
    uniqueConstraints = [
        UniqueConstraint(name = "uq_rpc_account_settings_name", columnNames = ["project_name_key"]),
        UniqueConstraint(name = "uq_rpc_account_settings_endpoint", columnNames = ["endpoint_fingerprint"]),
        UniqueConstraint(name = "uq_rpc_account_settings_project", columnNames = ["project_id_fingerprint"]),
    ],
    indexes = [Index(name = "ix_rpc_account_settings_position", columnList = "position")],
)
class RpcAccountSettingsEntity(
    @Id @Column(name = "id", nullable = false) var id: Long,
    @Column(name = "position") var position: Int?,
    @Column(name = "project_name", nullable = false, length = 64) var projectName: String,
    @Column(name = "project_name_key", length = 64) var projectNameKey: String?,
    @Column(name = "endpoint_secret") var endpointSecret: ByteArray?,
    @Column(name = "endpoint_fingerprint", columnDefinition = "char(64)") var endpointFingerprint: String?,
    @Column(name = "project_id_secret") var projectIdSecret: ByteArray?,
    @Column(name = "project_id_fingerprint", columnDefinition = "char(64)") var projectIdFingerprint: String?,
    @Column(name = "key_hint", nullable = false, length = 8) var keyHint: String,
    @Column(name = "host", nullable = false, length = 255) var host: String,
    @Enumerated(EnumType.STRING) @Column(name = "network", nullable = false, length = 16) var network: AccountNetwork,
    @Column(name = "imported", nullable = false) var imported: Boolean,
    @Column(name = "created_at", nullable = false) var createdAt: Instant,
    @Column(name = "updated_at", nullable = false) var updatedAt: Instant,
    @Column(name = "removed_at") var removedAt: Instant?,
)
