package com.trenching.bot.console.capture

import com.trenching.bot.console.api.dto.CaptureInspectionResponse

/** What a market attempt's capture shows of its listing in the capture's inspection. */
object CaptureMarketListing {
    /** The transaction bound the attempt's capture listed under; null before its capture has listed. */
    fun listedBound(inspection: CaptureInspectionResponse?): Int? =
        inspection?.marketSummary?.get(CaptureValidation.MAX_TRANSACTIONS)?.toIntOrNull()
}
