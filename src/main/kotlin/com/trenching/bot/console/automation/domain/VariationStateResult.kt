package com.trenching.bot.console.automation.domain

/** [changed] is false when the variation already was in the state asked for, and then nothing was written. */
data class VariationStateResult(val variation: VariationView, val changed: Boolean)
