package com.trenching.bot.console.automation.infrastructure.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.PostLoad
import jakarta.persistence.PostPersist
import jakarta.persistence.Table
import jakarta.persistence.Transient
import jakarta.persistence.UniqueConstraint
import java.time.Instant
import org.springframework.data.domain.Persistable

/**
 * One ended span of a variation's life (versions plan Data Model), stored when the variation is activated again. [id] is the SHA-256 of
 * `plan|label|span_seq`; [spanSeq] counts from 0 for each variation. Written once, never updated or deleted. [activeFrom] null means
 * since the plan began. [Persistable] as [AutomationVariationEntity] is: a second row for one span fails on its key.
 */
@Entity
@Table(
    name = "automation_variation_spans",
    uniqueConstraints = [UniqueConstraint(name = "uq_automation_variation_spans_seq", columnNames = ["plan_id", "label", "span_seq"])],
)
class AutomationVariationSpanEntity(
    @Id @Column(name = "id", nullable = false, updatable = false, length = 64) private val id: String,
    @Column(name = "plan_id", nullable = false, updatable = false, length = 32) val planId: String,
    @Column(name = "label", nullable = false, updatable = false, length = 16) val label: String,
    @Column(name = "span_seq", nullable = false, updatable = false) val spanSeq: Int,
    @Column(name = "active_from", updatable = false) val activeFrom: Instant?,
    @Column(name = "active_to", nullable = false, updatable = false) val activeTo: Instant,
    @Column(name = "created_at", nullable = false, updatable = false) val createdAt: Instant,
) : Persistable<String> {
    @Transient
    private var stored: Boolean = false

    override fun getId(): String = id

    override fun isNew(): Boolean = !stored

    @PostPersist
    @PostLoad
    fun markStored() {
        stored = true
    }
}
