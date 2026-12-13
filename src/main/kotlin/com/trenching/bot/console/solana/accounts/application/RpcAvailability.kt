package com.trenching.bot.console.solana.accounts.application

/** Whether the bot has an RPC account it can use, asked each time because accounts are added and removed while it runs. */
fun interface RpcAvailability {
    fun configured(): Boolean

    companion object {
        fun fixed(configured: Boolean) = RpcAvailability { configured }
    }
}
