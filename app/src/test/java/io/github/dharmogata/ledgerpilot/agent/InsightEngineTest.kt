package io.github.dharmogata.ledgerpilot.agent

import io.github.dharmogata.ledgerpilot.SEOUL
import io.github.dharmogata.ledgerpilot.TODAY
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class InsightEngineTest {

    private fun policy(id: String, endsIn: Long, autoRenew: Boolean = false, premium: Long = 712_000) = Policy(
        id, "Policy $id", "Hanbit", PolicyKind.AUTO, premium, TODAY.plusDays(endsIn).minusYears(1), TODAY.plusDays(endsIn), autoRenew,
    )

    private var n = 0
    private fun txn(date: LocalDate, merchant: String, won: Long, cat: Category, hour: Int = 12, minute: Int = 0) = Transaction(
        "t-${n++}", date.atTime(hour, minute).atZone(SEOUL).toInstant(), merchant, won, cat, CategorySource.KNOWN_MERCHANT, 1f,
    )

    private fun run(
        policies: List<Policy> = emptyList(),
        txns: List<Transaction> = emptyList(),
        drafts: List<ClaimDraft> = emptyList(),
        renewals: List<PendingRenewal> = emptyList(),
    ) = InsightEngine.run(AgentInput(TODAY, SEOUL, policies, txns, drafts, renewals))

    @Test
    fun `a policy that does not renew by itself is flagged a month ahead, urgently in the last week`() {
        val out = run(listOf(policy("A", 12), policy("B", 5), policy("C", 31), policy("D", 0)))
        assertEquals(listOf("D", "B", "A"), out.map { (it.action as InsightAction.Renew).policyId })
        assertEquals(listOf(Severity.HIGH, Severity.HIGH, Severity.MEDIUM), out.map { it.severity })
        assertEquals("Policy A ends in 12 days", out[2].title)
        assertEquals("Policy D ends today", out[0].title)
        assertTrue(out[2].why.contains("₩712,000"))
    }

    @Test
    fun `a lapsed policy says it is not covering anything`() {
        val out = run(listOf(policy("T", -3)))
        assertEquals("Policy T lapsed 3 days ago", out.single().title)
        assertEquals(Severity.HIGH, out.single().severity)
        assertTrue(out.single().why.contains("not insured"))
    }

    @Test
    fun `auto-renewing policies only get a heads-up in the last week`() {
        val out = run(listOf(policy("H", 5, autoRenew = true, premium = 156_000), policy("L", 40, autoRenew = true)))
        assertEquals(1, out.size)
        assertEquals(Severity.LOW, out[0].severity)
        assertTrue(out[0].why.startsWith("₩156,000 will be charged"))
    }

    @Test
    fun `a queued renewal replaces the reminder, a rejected one asks to retry`() {
        val queued = PendingRenewal(1, "A", 712_000, "k", OutboxState.QUEUED, 2, "offline", Instant.EPOCH)
        assertEquals("Policy A renewal is on its way", run(listOf(policy("A", 3)), renewals = listOf(queued)).single().title)
        val failed = queued.copy(state = OutboxState.FAILED, lastError = "The premium is now ₩730,000.")
        val out = run(listOf(policy("A", 3)), renewals = listOf(failed)).single()
        assertEquals(InsightAction.RetryRenewal("A"), out.action)
        assertEquals("The premium is now ₩730,000.", out.why)
    }

    @Test
    fun `the same amount at the same merchant within a day is a possible double charge`() {
        val d = TODAY.minusDays(2)
        val out = run(
            txns = listOf(
                txn(d, "쿠팡 (88213)", -38_900, Category.SHOPPING, 20, 41),
                txn(d, "쿠팡 (88214)", -38_900, Category.SHOPPING, 20, 49),
                txn(d.minusDays(5), "쿠팡 (1)", -38_900, Category.SHOPPING), // five days earlier: a separate order
                txn(d, "Netflix", -17_000, Category.ENTERTAINMENT),
            ),
        ).single()
        assertEquals("Possible double charge at 쿠팡", out.title)
        assertEquals("Two charges of ₩38,900 8 minutes apart on Nov 24. If you paid once, ask the merchant for a refund.", out.why)
        assertEquals(InsightAction.ReviewTransactions(listOf("t-0", "t-1")), out.action)
    }

    @Test
    fun `spending is compared to the usual amount by the same day of the month`() {
        // Three earlier months of 150,000 won dining each; this month 26 days in, 300,000 already.
        val past = (1..3).flatMap { back ->
            val m = TODAY.minusMonths(back.toLong()).withDayOfMonth(1)
            listOf(txn(m.plusDays(4), "식당", -75_000, Category.DINING), txn(m.plusDays(20), "식당", -75_000, Category.DINING))
        }
        val now = listOf(txn(TODAY.withDayOfMonth(3), "식당", -150_000, Category.DINING), txn(TODAY.withDayOfMonth(20), "식당", -150_000, Category.DINING))
        val out = run(txns = past + now).single()
        assertEquals("Dining is running high this month", out.title)
        assertTrue(out.why, out.why.startsWith("₩300,000 so far, against a usual ₩1"))
        // The same spend is not flagged when it is the usual pattern.
        assertTrue(run(txns = past + now.take(1)).none { it.id.startsWith("spike") })
    }

    @Test
    fun `insurance premiums and income are never treated as overspending`() {
        val past = (1..3).map { txn(TODAY.minusMonths(it.toLong()).withDayOfMonth(5), "Mirae Life", -10_000, Category.INSURANCE) }
        val out = run(txns = past + txn(TODAY.withDayOfMonth(5), "Mirae Life", -900_000, Category.INSURANCE))
        assertTrue(out.isEmpty())
    }

    @Test
    fun `unfinished claims and uncategorised payments become follow-ups`() {
        val draft = ClaimDraft(7, "A", ClaimKind.ACCIDENT, null, "", null, 1, ClaimStatus.DRAFT, null, "k", Instant.EPOCH)
        val out = run(
            policies = listOf(policy("A", 200)),
            txns = listOf(txn(TODAY.minusDays(4), "MO JIN TRADING", -54_000, Category.OTHER)),
            drafts = listOf(draft, draft.copy(id = 8, status = ClaimStatus.SUBMITTED)),
        )
        assertEquals(listOf("Finish your claim for Policy A", "1 payment needs a category"), out.map { it.title })
        assertEquals(InsightAction.ResumeClaim(7), out[0].action)
        assertTrue(out[1].why.contains("\"MO JIN TRADING\""))
    }

    @Test
    fun `insight ids are stable for the same situation and change with the policy period`() {
        val a = run(listOf(policy("A", 12))).single().id
        assertEquals(a, run(listOf(policy("A", 12))).single().id)
        assertTrue(a != run(listOf(policy("A", 11))).single().id)
    }

    @Test
    fun `merchant names are shown without terminal numbers`() {
        assertEquals("쿠팡", InsightEngine.displayMerchant("쿠팡 (88213)"))
        assertEquals("Kakao T", InsightEngine.displayMerchant("Kakao T*55120"))
        assertEquals("STARBUCKS GANGNAM", InsightEngine.displayMerchant("STARBUCKS GANGNAM #1021"))
        assertEquals("NICEPAY", InsightEngine.displayMerchant("PG*NICEPAY 0042"))
        assertEquals("Netflix", InsightEngine.displayMerchant("PAYPAL *Netflix"))
        assertEquals("Baemin", InsightEngine.displayMerchant("Baemin*주문")) // not a gateway: keep the shop
    }
}
