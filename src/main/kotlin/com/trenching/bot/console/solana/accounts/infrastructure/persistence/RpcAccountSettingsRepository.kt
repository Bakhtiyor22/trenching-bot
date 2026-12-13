package com.trenching.bot.console.solana.accounts.infrastructure.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface RpcAccountSettingsRepository : JpaRepository<RpcAccountSettingsEntity, Long> {
    @Query("select coalesce(max(e.id), 0) from RpcAccountSettingsEntity e")
    fun highestId(): Long

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from RpcAccountSettingsEntity e where e.id = :id and e.removedAt is null")
    fun lockActive(@Param("id") id: Long): RpcAccountSettingsEntity?

    /** At most the account limit, since a removed row is skipped. */
    fun findAllByRemovedAtIsNullOrderByPositionAscIdAsc(): List<RpcAccountSettingsEntity>
}
