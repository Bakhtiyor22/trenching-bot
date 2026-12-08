package com.trenching.bot.console.automation.application

import com.trenching.bot.console.automation.config.ConditionalOnAutomationConsole
import com.trenching.bot.console.automation.infrastructure.persistence.AutomationVariationRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The data updates of [AutomationVariationService.start] that are not a seed, each as one transaction of its own. */
@Service
@ConditionalOnAutomationConsole
class AutomationVariationStartupTransaction(private val variations: AutomationVariationRepository) {
    /** Stores every variation of the database that older builds called `ARCHIVED` as `PASSIVE`; returns the rows changed. */
    @Transactional
    fun markArchivedPassive(): Int = variations.markArchivedPassive()
}
