package com.trenching.bot.console.mapper

import com.trenching.bot.console.api.dto.RpcAccountAddRequest
import com.trenching.bot.console.api.dto.RpcAccountOrderRequest
import com.trenching.bot.console.api.dto.RpcAccountResponse
import com.trenching.bot.console.api.dto.RpcAccountTotalsResponse
import com.trenching.bot.console.api.dto.RpcAccountsResponse
import com.trenching.bot.console.solana.accounts.application.AddAccountCommand
import com.trenching.bot.console.solana.accounts.application.RpcAccountStatus
import com.trenching.bot.console.solana.accounts.application.RpcAccountTotals
import com.trenching.bot.console.solana.accounts.application.RpcAccountsSnapshot
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import org.mapstruct.Mapper
import org.mapstruct.Mapping
import org.mapstruct.MappingConstants
import org.mapstruct.Mappings
import org.mapstruct.ReportingPolicy

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.ERROR)
abstract class RpcAccountsMapper {
    @Mappings(value = [
        Mapping(target = "active", expression = "java(label(snapshot.getActive()))"),
        Mapping(target = "accounts", source = "snapshot.accounts"),
        Mapping(target = "totals", source = "snapshot.totals"),
        Mapping(target = "canEdit", source = "canEdit"),
    ])
    abstract fun toResponse(snapshot: RpcAccountsSnapshot, canEdit: Boolean): RpcAccountsResponse

    @Mappings(value = [
        Mapping(target = "name", expression = "java(label(status.getKey()))"),
        Mapping(target = "position", source = "status.position"),
        Mapping(target = "projectName", source = "status.projectName"),
        Mapping(target = "keyHint", source = "status.keyHint"),
        Mapping(target = "addedAt", source = "status.addedAt"),
        Mapping(target = "state", source = "status.standing"),
        Mapping(target = "host", source = "status.host"),
        Mapping(target = "creditsRemaining", source = "status.state.balance.creditsRemaining"),
        Mapping(target = "creditsUsed", source = "status.state.balance.creditsUsed"),
        Mapping(target = "creditsLimit", source = "status.state.balance.creditsLimit"),
        Mapping(target = "cycleEndsOn", source = "status.state.balance.cycleEndsOn"),
        Mapping(target = "plan", source = "status.state.balance.plan"),
        Mapping(target = "balanceCheckedAt", source = "status.state.balanceCheckedAt"),
        Mapping(target = "balanceProblem", source = "status.state.balanceProblem"),
        Mapping(target = "outOfCreditsSince", source = "status.state.outOfCreditsSince"),
    ])
    abstract fun toResponse(status: RpcAccountStatus): RpcAccountResponse

    abstract fun toResponse(totals: RpcAccountTotals): RpcAccountTotalsResponse

    fun toCommand(request: RpcAccountAddRequest): AddAccountCommand = AddAccountCommand(request.projectName, request.projectId, request.apiKey)

    /** The keys the names say, or null when any name is not an account name. */
    fun toKeys(request: RpcAccountOrderRequest): List<RpcAccountKey>? =
        request.names.orEmpty().map { RpcAccountKey.ofLabel(it) ?: return null }

    fun label(name: RpcAccountKey?): String? = name?.label
}
