package io.github.dharmogata.ledgerpilot.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.dharmogata.ledgerpilot.domain.Category
import io.github.dharmogata.ledgerpilot.domain.CategorySource
import io.github.dharmogata.ledgerpilot.domain.ClaimDraft
import io.github.dharmogata.ledgerpilot.domain.ClaimKind
import io.github.dharmogata.ledgerpilot.domain.ClaimStatus
import io.github.dharmogata.ledgerpilot.domain.OutboxState
import io.github.dharmogata.ledgerpilot.domain.PendingRenewal
import io.github.dharmogata.ledgerpilot.domain.Policy
import io.github.dharmogata.ledgerpilot.domain.PolicyKind
import io.github.dharmogata.ledgerpilot.domain.Transaction
import java.time.Instant
import java.time.LocalDate

@Entity(tableName = "policies")
data class PolicyEntity(
    @PrimaryKey val id: String,
    val product: String,
    val insurer: String,
    val kind: PolicyKind,
    val premiumWon: Long,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val autoRenew: Boolean,
) {
    fun toDomain() = Policy(id, product, insurer, kind, premiumWon, startDate, endDate, autoRenew)
}

@Entity(tableName = "transactions", indices = [Index("postedAt"), Index("merchantKey")])
data class TransactionEntity(
    @PrimaryKey val id: String,
    val postedAt: Instant,
    val merchant: String,
    val merchantKey: String,
    val amountWon: Long,
    val category: Category,
    val source: CategorySource,
    val confidence: Float,
) {
    fun toDomain() = Transaction(id, postedAt, merchant, amountWon, category, source, confidence)
}

/** A category the user picked for a merchant; applied to that merchant's past and future lines. */
@Entity(tableName = "merchant_overrides")
data class MerchantOverrideEntity(@PrimaryKey val merchantKey: String, val category: Category)

@Entity(tableName = "claim_drafts")
data class ClaimDraftEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val policyId: String?,
    val kind: ClaimKind?,
    val incidentDate: LocalDate?,
    val description: String,
    val amountWon: Long?,
    val step: Int,
    val status: ClaimStatus,
    val reference: String?,
    val idempotencyKey: String,
    val updatedAt: Instant,
) {
    fun toDomain() = ClaimDraft(id, policyId, kind, incidentDate, description, amountWon, step, status, reference, idempotencyKey, updatedAt)

    companion object {
        fun from(d: ClaimDraft) = ClaimDraftEntity(
            d.id, d.policyId, d.kind, d.incidentDate, d.description, d.amountWon, d.step, d.status, d.reference, d.idempotencyKey, d.updatedAt,
        )
    }
}

@Entity(tableName = "renewal_outbox", indices = [Index("policyId")])
data class RenewalOutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val policyId: String,
    val premiumWon: Long,
    val idempotencyKey: String,
    val state: OutboxState,
    val attempts: Int,
    val lastError: String?,
    val createdAt: Instant,
) {
    fun toDomain() = PendingRenewal(id, policyId, premiumWon, idempotencyKey, state, attempts, lastError, createdAt)
}

@Entity(tableName = "dismissed_insights")
data class DismissedInsightEntity(@PrimaryKey val insightId: String, val dismissedAt: Instant)
