package com.trenching.bot.console.api.dto

/** `POST /api/solana/accounts`. A field the body leaves out is null and answered as invalid. The API key is a credential: [toString] shows the project name only. */
data class RpcAccountAddRequest(
    val projectName: String?,
    val projectId: String?,
    val apiKey: String?,
) {
    override fun toString(): String = "RpcAccountAddRequest(projectName=$projectName)"
}

/** `PATCH /api/solana/accounts/{name}`. */
data class RpcAccountRenameRequest(val projectName: String?)

/** `PUT /api/solana/accounts/order`: every current account name exactly once, in the new failover order. */
data class RpcAccountOrderRequest(val names: List<String>?)
