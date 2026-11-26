package io.github.dharmogata.ledgerpilot.agent

import io.github.dharmogata.ledgerpilot.domain.Category
import io.github.dharmogata.ledgerpilot.domain.ClaimDraft
import io.github.dharmogata.ledgerpilot.domain.ClaimStatus
import io.github.dharmogata.ledgerpilot.domain.OutboxState
import io.github.dharmogata.ledgerpilot.domain.PendingRenewal
import io.github.dharmogata.ledgerpilot.domain.Policy
import io.github.dharmogata.ledgerpilot.domain.Transaction
import io.github.dharmogata.ledgerpilot.domain.formatWon
import io.github.dharmogata.ledgerpilot.ml.Categorizer
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

enum class Severity { HIGH, MEDIUM, LOW }

/** What tapping an insight's button does. The screen maps each one to navigation or a repository call. */
sealed interface InsightAction {
    val label: String

    data class Renew(val policyId: String) : InsightAction { override val label = "Renew" }
    data class RetryRenewal(val policyId: String) : InsightAction { override val label = "Try again" }
    data class OpenPolicy(val policyId: String) : InsightAction { override val label = "View policy" }
    data class ResumeClaim(val draftId: Long) : InsightAction { override val label = "Continue claim" }
    data class ReviewTransactions(val ids: List<String>) : InsightAction { override val label = "Review" }
    data object CategorizeTransactions : InsightAction { override val label = "Sort them" }
}

/**
 * One thing the agent wants the user to know. [id] is stable for the same situation (it includes
 * the policy period or the transaction ids), so a dismissed insight stays dismissed until something changes.
 * [why] is always shown: every insight explains the numbers behind it.
 */
data class Insight(
    val id: String,
    val severity: Severity,
    val title: String,
    val why: String,
    val action: InsightAction?,
    /** Within a severity, lower comes first (days left for a policy). */
    val urgency: Long = 0,
)

data class AgentInput(
    val today: LocalDate,
    val zone: ZoneId,
    val policies: List<Policy>,
    val transactions: List<Transaction>,
    val drafts: List<ClaimDraft>,
    val renewals: List<PendingRenewal>,
)

/**
 * The "agent": deterministic rules over the user's own data, run on the device. It does not call a
 * language model; each rule is something a careful human adviser would check, and each result says why.
 */
object InsightEngine {
    const val RENEWAL_WINDOW_DAYS = 30
    const val AUTO_RENEW_NOTICE_DAYS = 7
    const val SPIKE_RATIO = 1.5
    const val SPIKE_MIN_EXTRA_WON = 50_000L
    val DUPLICATE_WINDOW: Duration = Duration.ofHours(24)

    private val dayFmt = DateTimeFormatter.ofPattern("MMM d", Locale.US)

    fun run(input: AgentInput): List<Insight> =
        (policyInsights(input) + duplicateCharges(input) + spendingSpikes(input) + claimDrafts(input) + uncategorised(input))
            .sortedWith(compareBy<Insight> { it.severity }.thenBy { it.urgency }.thenBy { it.id })

    private fun policyInsights(input: AgentInput): List<Insight> = input.policies.mapNotNull { p ->
        val days = p.daysLeft(input.today)
        val open = input.renewals.firstOrNull { it.policyId == p.id && it.state != OutboxState.DONE }
        val period = "${p.id}:${p.endDate}"
        when {
            open?.state == OutboxState.FAILED -> Insight(
                "renewal-failed:$period", Severity.HIGH, "Renewal of ${p.product} didn't go through",
                open.lastError ?: "The insurer did not accept the renewal.", InsightAction.RetryRenewal(p.id),
            )
            open != null -> Insight(
                "renewal-queued:$period", Severity.LOW, "${p.product} renewal is on its way",
                "${formatWon(p.premiumWon)} will be sent as soon as there is a connection" +
                    if (open.attempts > 0) " (tried ${open.attempts} time${if (open.attempts > 1) "s" else ""} so far)." else ".",
                InsightAction.OpenPolicy(p.id),
            )
            p.isLapsed(input.today) -> Insight(
                "lapsed:$period", Severity.HIGH, "${p.product} lapsed ${-days} day${if (days == -1L) "" else "s"} ago",
                "Cover ended on ${p.endDate.format(dayFmt)}. Anything that happens now is not insured. " +
                    "Renewing costs ${formatWon(p.premiumWon)} and restarts cover today.",
                InsightAction.Renew(p.id),
            )
            !p.autoRenew && days <= RENEWAL_WINDOW_DAYS -> Insight(
                "renewal-due:$period", if (days <= 7) Severity.HIGH else Severity.MEDIUM,
                if (days == 0L) "${p.product} ends today" else "${p.product} ends in $days day${if (days == 1L) "" else "s"}",
                "It does not renew by itself. Renewing now costs ${formatWon(p.premiumWon)} and keeps cover without a gap.",
                InsightAction.Renew(p.id),
            )
            p.autoRenew && days <= AUTO_RENEW_NOTICE_DAYS -> Insight(
                "auto-renew:$period", Severity.LOW, "${p.product} renews automatically on ${p.endDate.format(dayFmt)}",
                "${formatWon(p.premiumWon)} will be charged by ${p.insurer}. Nothing to do unless you want to change it.",
                InsightAction.OpenPolicy(p.id),
            )
            else -> null
        }?.copy(urgency = days)
    }

    /** Two charges for the same amount at the same merchant within a day: often a double payment. */
    private fun duplicateCharges(input: AgentInput): List<Insight> {
        val cutoff = input.today.minusDays(30).atStartOfDay(input.zone).toInstant()
        return input.transactions
            .filter { it.amountWon < 0 && it.postedAt >= cutoff }
            .groupBy { Categorizer.merchantKey(it.merchant) to it.amountWon }
            .values
            .flatMap { group ->
                group.sortedBy { it.postedAt }.zipWithNext()
                    .filter { (a, b) -> Duration.between(a.postedAt, b.postedAt) <= DUPLICATE_WINDOW }
            }
            // Recurring bills on the same day are not duplicates, but a subscription is never charged twice in a day.
            .map { (a, b) ->
                val gap = Duration.between(a.postedAt, b.postedAt)
                val gapText = if (gap.toHours() < 1) "${gap.toMinutes()} minutes" else "${gap.toHours()} hours"
                val day = a.postedAt.atZone(input.zone).toLocalDate().format(dayFmt)
                Insight(
                    "duplicate:${a.id}:${b.id}", Severity.MEDIUM, "Possible double charge at ${displayMerchant(a.merchant)}",
                    "Two charges of ${formatWon(-a.amountWon)} $gapText apart on $day. If you paid once, ask the merchant for a refund.",
                    InsightAction.ReviewTransactions(listOf(a.id, b.id)),
                )
            }
    }

    /**
     * Month-to-date spending per category against the average of the three previous months,
     * prorated to the same day of the month so the comparison is fair early in the month.
     */
    private fun spendingSpikes(input: AgentInput): List<Insight> {
        val thisMonth = YearMonth.from(input.today)
        val dayOfMonth = input.today.dayOfMonth
        val byMonth = input.transactions.filter { it.amountWon < 0 && it.category.isSpending }
            .groupBy { YearMonth.from(it.postedAt.atZone(input.zone)) to it.category }
        return Category.entries.filter { it.isSpending }.mapNotNull { cat ->
            val now = byMonth[thisMonth to cat].orEmpty()
                .filter { it.postedAt.atZone(input.zone).dayOfMonth <= dayOfMonth }.sumOf { -it.amountWon }
            val history = (1..3).map { back ->
                val ym = thisMonth.minusMonths(back.toLong())
                val total = byMonth[ym to cat].orEmpty().sumOf { -it.amountWon }
                total.toDouble() * dayOfMonth.coerceAtMost(ym.lengthOfMonth()) / ym.lengthOfMonth()
            }
            if (history.all { it == 0.0 }) return@mapNotNull null
            val usual = history.average()
            if (now > usual * SPIKE_RATIO && now - usual >= SPIKE_MIN_EXTRA_WON) {
                Insight(
                    "spike:${cat.name}:$thisMonth", Severity.MEDIUM, "${cat.label} is running high this month",
                    "${formatWon(now)} so far, against a usual ${formatWon(usual.toLong())} by day $dayOfMonth " +
                        "(average of the last three months).",
                    null,
                )
            } else {
                null
            }
        }
    }

    private fun claimDrafts(input: AgentInput): List<Insight> = input.drafts
        .filter { it.status == ClaimStatus.DRAFT && (it.policyId != null || it.description.isNotBlank()) }
        .map { d ->
            val product = input.policies.firstOrNull { it.id == d.policyId }?.product ?: "your policy"
            Insight(
                "claim-draft:${d.id}", Severity.MEDIUM, "Finish your claim for $product",
                "You stopped at step ${d.step + 1} of 3. Your answers are saved on this phone.",
                InsightAction.ResumeClaim(d.id),
            )
        }

    private fun uncategorised(input: AgentInput): List<Insight> {
        val cutoff = input.today.minusDays(30).atStartOfDay(input.zone).toInstant()
        val lines = input.transactions.filter { it.category == Category.OTHER && it.postedAt >= cutoff }
        if (lines.isEmpty()) return emptyList()
        return listOf(
            Insight(
                "uncategorised:${lines.maxOf { it.id }}:${lines.size}", Severity.LOW,
                "${lines.size} payment${if (lines.size > 1) "s" else ""} need${if (lines.size == 1) "s" else ""} a category",
                "Neither the known-merchant list nor the on-device model was sure about " +
                    lines.take(2).joinToString(" and ") { "\"${displayMerchant(it.merchant)}\"" } +
                    (if (lines.size > 2) " and ${lines.size - 2} more." else ".") +
                    " Your choice is remembered for next time.",
                InsightAction.CategorizeTransactions,
            ),
        )
    }

    private val GATEWAYS = setOf("paypal", "pg", "kcp", "naverpay", "kakaopay", "toss")

    /**
     * The merchant as a person would say it: "쿠팡 (88213)" -> "쿠팡", "Kakao T*55120" -> "Kakao T".
     * A payment gateway prefix is dropped in favour of the shop behind it: "PAYPAL *Netflix" -> "Netflix".
     */
    fun displayMerchant(raw: String): String {
        val trailingNoise = Regex("""[\s#(]*[\d\s()#-]*$""")
        val star = raw.indexOf('*')
        if (star > 0) {
            val left = raw.substring(0, star).trim()
            val right = raw.substring(star + 1).replace(trailingNoise, "").trim()
            if (left.lowercase() in GATEWAYS && right.any { it.isLetter() }) return right
        }
        val cleaned = raw.replace(Regex("""[*#(].*$"""), "").replace(Regex("""\s\d+$"""), "").trim()
        return cleaned.ifEmpty { raw.trim() }
    }

    /** Totals for the summary card. */
    fun monthTotals(input: AgentInput): Pair<Long, Long> {
        val ym = YearMonth.from(input.today)
        val month = input.transactions.filter { YearMonth.from(it.postedAt.atZone(input.zone)) == ym }
        val spent = month.filter { it.amountWon < 0 && it.category != Category.TRANSFER }.sumOf { abs(it.amountWon) }
        val earned = month.filter { it.amountWon > 0 && it.category == Category.INCOME }.sumOf { it.amountWon }
        return spent to earned
    }
}
