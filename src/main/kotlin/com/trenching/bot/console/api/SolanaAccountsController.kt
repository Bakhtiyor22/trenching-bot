package com.trenching.bot.console.api

import com.trenching.bot.console.api.dto.RpcAccountAddRequest
import com.trenching.bot.console.api.dto.RpcAccountOrderRequest
import com.trenching.bot.console.api.dto.RpcAccountRenameRequest
import com.trenching.bot.console.api.dto.RpcAccountsResponse
import com.trenching.bot.console.config.ConditionalOnConsoleEnabled
import com.trenching.bot.console.mapper.RpcAccountResultMapper
import com.trenching.bot.console.mapper.RpcAccountsMapper
import com.trenching.bot.console.solana.accounts.application.RemoveAccountResult
import com.trenching.bot.console.solana.accounts.application.RenameAccountResult
import com.trenching.bot.console.solana.accounts.application.ReorderAccountsResult
import com.trenching.bot.console.solana.accounts.application.RpcAccountDirectory
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsService
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** The stored RPC accounts and their changes. Every change is limited to a local browser by `LocalAccessFilter`. */
@RestController
@RequestMapping("/api/solana/accounts")
@ConditionalOnConsoleEnabled
class SolanaAccountsController(
    private val directory: RpcAccountDirectory,
    private val settings: RpcAccountSettingsService,
    private val mapper: RpcAccountsMapper,
    private val results: RpcAccountResultMapper,
) {
    @GetMapping
    fun accounts(): RpcAccountsResponse = mapper.toResponse(directory.snapshot(), settings.canEdit())

    @PostMapping
    fun add(@RequestBody request: RpcAccountAddRequest): ResponseEntity<*> = results.toResponse(settings.add(mapper.toCommand(request)))

    @PatchMapping("/{name}")
    fun rename(@PathVariable name: String, @RequestBody request: RpcAccountRenameRequest): ResponseEntity<*> =
        results.toResponse(RpcAccountKey.ofLabel(name)?.let { settings.rename(it, request.projectName) } ?: RenameAccountResult.NotFound)

    @DeleteMapping("/{name}")
    fun remove(@PathVariable name: String): ResponseEntity<*> =
        results.toResponse(RpcAccountKey.ofLabel(name)?.let(settings::remove) ?: RemoveAccountResult.NotFound)

    @PutMapping("/order")
    fun reorder(@RequestBody request: RpcAccountOrderRequest): ResponseEntity<*> =
        results.toResponse(mapper.toKeys(request)?.let(settings::reorder) ?: ReorderAccountsResult.OrderMismatch)
}
