package com.trenching.bot.console.automation.api

import com.trenching.bot.console.api.dto.ConsoleErrorResponse
import com.trenching.bot.console.automation.config.ConditionalOnAutomationConsole
import com.trenching.bot.console.automation.domain.AutomationDisabledException
import com.trenching.bot.console.automation.domain.AutomationItemNotFoundException
import com.trenching.bot.console.automation.domain.AutomationRetryRefusedException
import com.trenching.bot.console.automation.domain.AutomationSessionNotFoundException
import com.trenching.bot.console.automation.domain.BackfillActiveException
import com.trenching.bot.console.automation.domain.BackfillNotFoundException
import com.trenching.bot.console.automation.domain.BackfillOverlapsCoverageException
import com.trenching.bot.console.automation.domain.CaptureDisabledException
import com.trenching.bot.console.automation.domain.InvalidAutomationRequestException
import com.trenching.bot.console.automation.domain.InvalidVariationConfigException
import com.trenching.bot.console.automation.domain.VariationBaselineException
import com.trenching.bot.console.automation.domain.VariationDuplicateException
import com.trenching.bot.console.automation.domain.VariationHistoryLimitReachedException
import com.trenching.bot.console.automation.domain.VariationLimitReachedException
import com.trenching.bot.console.automation.domain.VariationNotActivatableException
import com.trenching.bot.console.automation.domain.VariationNotFoundException
import com.trenching.bot.console.automation.domain.VariationPassiveException
import com.trenching.bot.console.automation.domain.VariationRequestReusedException
import com.trenching.bot.console.automation.domain.VariationUnchangedException
import com.trenching.bot.console.mapper.ConsoleErrorMapper
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.http.HttpStatus
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

/** The console error body for the automation endpoints. */
@RestControllerAdvice(assignableTypes = [AutomationController::class])
@ConditionalOnAutomationConsole
class AutomationExceptionHandler(private val mapper: ConsoleErrorMapper) {
    @ExceptionHandler
    @ResponseStatus(HttpStatus.NOT_FOUND)
    fun sessionNotFound(e: AutomationSessionNotFoundException): ConsoleErrorResponse = mapper.toResponse(SESSION_NOT_FOUND, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.NOT_FOUND)
    fun itemNotFound(e: AutomationItemNotFoundException): ConsoleErrorResponse = mapper.toResponse(ITEM_NOT_FOUND, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun invalidRequest(e: InvalidAutomationRequestException): ConsoleErrorResponse =
        mapper.toResponse(INVALID_REQUEST, e.message.orEmpty(), mapOf(e.field to e.reason))

    @ExceptionHandler
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun typeMismatch(e: MethodArgumentTypeMismatchException): ConsoleErrorResponse =
        mapper.toResponse(INVALID_REQUEST, INVALID_PARAMETER_MESSAGE, mapOf(e.name to INVALID_VALUE))

    @ExceptionHandler
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun unreadable(e: HttpMessageNotReadableException): ConsoleErrorResponse = mapper.toResponse(INVALID_REQUEST, UNREADABLE_MESSAGE, emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun disabled(e: AutomationDisabledException): ConsoleErrorResponse = mapper.toResponse(AUTOMATION_DISABLED, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.NOT_FOUND)
    fun backfillNotFound(e: BackfillNotFoundException): ConsoleErrorResponse = mapper.toResponse(BACKFILL_NOT_FOUND, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun backfillActive(e: BackfillActiveException): ConsoleErrorResponse = mapper.toResponse(BACKFILL_ACTIVE, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun backfillOverlaps(e: BackfillOverlapsCoverageException): ConsoleErrorResponse =
        mapper.toResponse(BACKFILL_OVERLAPS_COVERAGE, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun captureDisabled(e: CaptureDisabledException): ConsoleErrorResponse = mapper.toResponse(CAPTURE_DISABLED, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun retryRefused(e: AutomationRetryRefusedException): ConsoleErrorResponse = mapper.toResponse(e.refusal.code, e.message.orEmpty(), e.fields)

    @ExceptionHandler
    @ResponseStatus(HttpStatus.NOT_FOUND)
    fun variationNotFound(e: VariationNotFoundException): ConsoleErrorResponse =
        mapper.toResponse(VARIATION_NOT_FOUND, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun invalidVariationConfig(e: InvalidVariationConfigException): ConsoleErrorResponse = mapper.toResponse(e.code.name, e.code.message, e.fields)

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun variationPassive(e: VariationPassiveException): ConsoleErrorResponse = mapper.toResponse(VARIATION_PASSIVE, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun variationUnchanged(e: VariationUnchangedException): ConsoleErrorResponse = mapper.toResponse(VARIATION_UNCHANGED, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun variationDuplicate(e: VariationDuplicateException): ConsoleErrorResponse =
        mapper.toResponse(VARIATION_DUPLICATE, e.message.orEmpty(), mapOf(LABEL to e.label))

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun variationBaseline(e: VariationBaselineException): ConsoleErrorResponse = mapper.toResponse(VARIATION_BASELINE, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun variationLimitReached(e: VariationLimitReachedException): ConsoleErrorResponse =
        mapper.toResponse(VARIATION_LIMIT_REACHED, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun variationNotActivatable(e: VariationNotActivatableException): ConsoleErrorResponse =
        mapper.toResponse(VARIATION_NOT_ACTIVATABLE, e.message.orEmpty(), mapOf(MIN_SIGNAL_SOL to e.reason))

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun variationHistoryLimitReached(e: VariationHistoryLimitReachedException): ConsoleErrorResponse =
        mapper.toResponse(VARIATION_HISTORY_LIMIT_REACHED, e.message.orEmpty(), emptyMap())

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun variationRequestReused(e: VariationRequestReusedException): ConsoleErrorResponse =
        mapper.toResponse(VARIATION_REQUEST_REUSED, e.message.orEmpty(), mapOf(REQUEST_ID to "already used by the variation ${e.storedLabel}"))

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    fun concurrentChange(e: OptimisticLockingFailureException): ConsoleErrorResponse = mapper.toResponse(CONFLICT, CONFLICT_MESSAGE, emptyMap())

    private companion object {
        const val SESSION_NOT_FOUND = "AUTOMATION_SESSION_NOT_FOUND"
        const val ITEM_NOT_FOUND = "AUTOMATION_ITEM_NOT_FOUND"
        const val VARIATION_NOT_FOUND = "AUTOMATION_VARIATION_NOT_FOUND"
        const val VARIATION_PASSIVE = "VARIATION_PASSIVE"
        const val VARIATION_NOT_ACTIVATABLE = "VARIATION_NOT_ACTIVATABLE"
        const val VARIATION_HISTORY_LIMIT_REACHED = "VARIATION_HISTORY_LIMIT_REACHED"
        const val VARIATION_UNCHANGED = "VARIATION_UNCHANGED"
        const val VARIATION_DUPLICATE = "VARIATION_DUPLICATE"
        const val VARIATION_BASELINE = "VARIATION_BASELINE"
        const val VARIATION_LIMIT_REACHED = "VARIATION_LIMIT_REACHED"
        const val VARIATION_REQUEST_REUSED = "VARIATION_REQUEST_REUSED"
        const val LABEL = "label"
        const val MIN_SIGNAL_SOL = "minSignalSol"
        const val REQUEST_ID = "requestId"
        const val INVALID_REQUEST = "INVALID_REQUEST"
        const val CONFLICT = "AUTOMATION_CONFLICT"
        const val AUTOMATION_DISABLED = "AUTOMATION_DISABLED"
        const val BACKFILL_NOT_FOUND = "AUTOMATION_BACKFILL_NOT_FOUND"
        const val BACKFILL_ACTIVE = "BACKFILL_ACTIVE"
        const val BACKFILL_OVERLAPS_COVERAGE = "BACKFILL_OVERLAPS_COVERAGE"
        const val CAPTURE_DISABLED = "CAPTURE_DISABLED"
        const val INVALID_VALUE = "has an invalid value"
        const val INVALID_PARAMETER_MESSAGE = "Request parameter has an invalid value"
        const val UNREADABLE_MESSAGE = "Request body must be valid JSON of the expected shape"
        const val CONFLICT_MESSAGE = "The session or backfill changed while the request ran; retry it"
    }
}
