package io.github.dharmogata.ledgerpilot.domain

import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Order is the model's output order (ml/train_categorizer.py LABELS), then OTHER. */
enum class Category(val label: String) {
    GROCERIES("Groceries"),
    DINING("Dining"),
    TRANSPORT("Transport"),
    SHOPPING("Shopping"),
    UTILITIES("Bills"),
    INSURANCE("Insurance"),
    HEALTH("Health"),
    TRAVEL("Travel"),
    ENTERTAINMENT("Entertainment"),
    INCOME("Income"),
    TRANSFER("Transfer"),
    OTHER("Uncategorised");

    /** Spending categories the agent compares month to month. */
    val isSpending: Boolean get() = this !in setOf(INCOME, TRANSFER, INSURANCE, OTHER)
}

/** Where a category came from; shown to the user so a model guess never looks like a fact. */
enum class CategorySource { USER, KNOWN_MERCHANT, MODEL, NONE }

enum class PolicyKind(val label: String) { AUTO("Car"), HEALTH("Health"), TRAVEL("Travel"), HOME("Home") }

/** Korean won has no minor unit, so amounts are whole won. Negative = money out. */
fun formatWon(won: Long, signed: Boolean = false): String {
    val body = NumberFormat.getIntegerInstance(Locale.US).format(kotlin.math.abs(won))
    val sign = when {
        won < 0 && signed -> "−"
        won > 0 && signed -> "+"
        else -> ""
    }
    return "$sign₩$body"
}

data class Policy(
    val id: String,
    val product: String,
    val insurer: String,
    val kind: PolicyKind,
    val premiumWon: Long,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val autoRenew: Boolean,
) {
    fun daysLeft(today: LocalDate): Long = ChronoUnit.DAYS.between(today, endDate)
    fun covers(date: LocalDate): Boolean = !date.isBefore(startDate) && !date.isAfter(endDate)
    fun isLapsed(today: LocalDate): Boolean = today.isAfter(endDate)
}

data class Transaction(
    val id: String,
    val postedAt: Instant,
    val merchant: String,
    val amountWon: Long,
    val category: Category,
    val source: CategorySource,
    val confidence: Float,
)

enum class ClaimKind(val label: String) {
    ACCIDENT("Accident or damage"),
    THEFT("Theft or loss"),
    MEDICAL("Medical treatment"),
    TRIP("Trip cancellation or delay"),
    OTHER("Something else"),
}

enum class ClaimStatus { DRAFT, SUBMITTED }

data class ClaimDraft(
    val id: Long,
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
)

/** A renewal waiting in the outbox; sent by RenewalSyncWorker when the network allows. */
enum class OutboxState { QUEUED, SENDING, FAILED, DONE }

data class PendingRenewal(
    val id: Long,
    val policyId: String,
    val premiumWon: Long,
    val idempotencyKey: String,
    val state: OutboxState,
    val attempts: Int,
    val lastError: String?,
    val createdAt: Instant,
)
