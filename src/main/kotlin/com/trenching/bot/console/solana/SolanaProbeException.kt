package com.trenching.bot.console.solana

sealed class SolanaProbeException(message: String) : RuntimeException(message)

class InvalidSolanaRpcUrlException :
    SolanaProbeException("An RPC endpoint must be an absolute http(s) URL with a host")

class SolanaNotConfiguredException :
    SolanaProbeException("Solana RPC is not configured; add an account on the console's Accounts page")

class InvalidSolanaAddressException(val address: String, val reason: String) :
    SolanaProbeException("Invalid Solana address address=$address reason=$reason")
