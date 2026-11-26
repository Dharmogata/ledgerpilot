package io.github.dharmogata.ledgerpilot.data

import io.github.dharmogata.ledgerpilot.TestClock
import io.github.dharmogata.ledgerpilot.TODAY
import io.github.dharmogata.ledgerpilot.data.remote.FakeLedgerServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeLedgerServerTest {
    private val clock = TestClock()
    private val store = FakeLedgerServer.MemoryStore()
    private val server = FakeLedgerServer(clock, store)

    private fun charges() = server.handle("GET", "/v1/transactions", null, null).body.split("renewal premium").size - 1

    @Test
    fun `a renewal retried with the same key is answered, not charged again`() {
        val body = """{"premiumWon":712000}"""
        val first = server.handle("POST", "/v1/policies/P-CAR/renewals", "key-1", body)
        val again = server.handle("POST", "/v1/policies/P-CAR/renewals", "key-1", body)
        assertEquals(200, first.code)
        assertEquals(first, again)
        assertTrue(first.body.contains(""""endDate":"${TODAY.plusDays(12).plusYears(1)}""""))
        assertEquals(1, charges())
    }

    @Test
    fun `a changed premium and a missing key are refused`() {
        assertEquals(409, server.handle("POST", "/v1/policies/P-CAR/renewals", "k", """{"premiumWon":1}""").code)
        assertEquals(400, server.handle("POST", "/v1/policies/P-CAR/renewals", null, """{"premiumWon":712000}""").code)
        assertEquals(0, charges())
    }

    @Test
    fun `a lapsed policy restarts cover today`() {
        val r = server.handle("POST", "/v1/policies/P-TRAVEL/renewals", "k", """{"premiumWon":48000}""")
        assertTrue(r.body, r.body.contains(""""startDate":"$TODAY""""))
    }

    @Test
    fun `claims are validated against the policy period and are idempotent`() {
        fun claim(date: String, key: String = "c1") = server.handle(
            "POST", "/v1/claims", key,
            """{"policyId":"P-CAR","kind":"ACCIDENT","incidentDate":"$date","description":"Rear-ended at a red light in Gangnam","amountWon":850000}""",
        )
        assertEquals(422, claim(TODAY.plusDays(20).toString()).code)
        val ok = claim(TODAY.minusDays(1).toString())
        assertEquals(200, ok.code)
        assertEquals("""{"reference":"CLM-261126-0001","status":"RECEIVED"}""", ok.body)
        assertEquals(ok, claim(TODAY.minusDays(1).toString()))
        assertTrue(claim(TODAY.minusDays(1).toString(), "c2").body.contains("0002"))
    }

    @Test
    fun `state survives a restart`() {
        server.handle("POST", "/v1/policies/P-CAR/renewals", "key-1", """{"premiumWon":712000}""")
        val restarted = FakeLedgerServer(clock, store)
        assertTrue(restarted.handle("GET", "/v1/policies", null, null).body.contains(TODAY.plusDays(12).plusYears(1).toString()))
        assertEquals(200, restarted.handle("POST", "/v1/policies/P-CAR/renewals", "key-1", """{"premiumWon":712000}""").code)
    }
}
