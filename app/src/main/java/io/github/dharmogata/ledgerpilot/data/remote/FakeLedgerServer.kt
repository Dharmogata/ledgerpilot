package io.github.dharmogata.ledgerpilot.data.remote

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.random.Random

/**
 * Stands in for the insurer's backend so the app runs with no account and no server.
 * It behaves like a real one where it matters to the client: renewals and claims are
 * idempotent by key, it validates and rejects with 4xx, and its state survives app restarts.
 */
class FakeLedgerServer(private val clock: Clock, private val store: StateStore) {

    @Serializable
    data class State(
        val seededOn: String,
        val policies: List<PolicyDto>,
        val transactions: List<TransactionDto>,
        val renewals: Map<String, PolicyDto> = emptyMap(),
        val claims: Map<String, ClaimResponse> = emptyMap(),
        val nextTxn: Int,
        val nextClaim: Int = 1,
    )

    interface StateStore {
        fun load(): String?
        fun save(json: String)
    }

    class FileStore(private val file: File) : StateStore {
        override fun load(): String? = file.takeIf { it.exists() }?.readText()
        override fun save(json: String) {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    class MemoryStore(var json: String? = null) : StateStore {
        override fun load() = json
        override fun save(json: String) { this.json = json }
    }

    data class Reply(val code: Int, val body: String)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val zone: ZoneId get() = clock.zone
    private var state: State = store.load()?.let { runCatching { json.decodeFromString<State>(it) }.getOrNull() }
        ?: Seed.create(LocalDate.now(clock), zone).also { persist(it) }

    private fun persist(s: State) { state = s; store.save(json.encodeToString(s)) }

    @Synchronized
    fun handle(method: String, path: String, idempotencyKey: String?, body: String?): Reply {
        val parts = path.trim('/').split('/')
        return when {
            method == "GET" && path == "/v1/policies" -> ok(state.policies)
            method == "GET" && path == "/v1/transactions" -> ok(state.transactions.sortedByDescending { it.postedAt })
            method == "POST" && parts.size == 4 && parts[1] == "policies" && parts[3] == "renewals" ->
                renew(parts[2], idempotencyKey, body)
            method == "POST" && path == "/v1/claims" -> claim(idempotencyKey, body)
            else -> error(404, "NOT_FOUND", "No such endpoint: $method $path")
        }
    }

    private fun renew(policyId: String, key: String?, body: String?): Reply {
        if (key.isNullOrBlank()) return error(400, "IDEMPOTENCY_KEY_REQUIRED", "Renewals need an Idempotency-Key.")
        state.renewals[key]?.let { return ok(it) } // the same request again: same answer, no second charge
        val req = body?.let { runCatching { json.decodeFromString<RenewalRequest>(it) }.getOrNull() }
            ?: return error(400, "BAD_REQUEST", "Missing renewal body.")
        val policy = state.policies.find { it.id == policyId }
            ?: return error(404, "POLICY_NOT_FOUND", "That policy no longer exists.")
        if (req.premiumWon != policy.premiumWon) {
            return error(409, "PREMIUM_CHANGED", "The premium is now ₩%,d. Review it before renewing.".format(policy.premiumWon))
        }
        val today = LocalDate.now(clock)
        val end = LocalDate.parse(policy.endDate)
        val renewed = if (today.isAfter(end)) {
            // Lapsed: cover restarts today, with a gap.
            policy.copy(startDate = today.toString(), endDate = today.plusYears(1).minusDays(1).toString())
        } else {
            policy.copy(endDate = end.plusYears(1).toString())
        }
        val charge = TransactionDto(
            id = "t-${state.nextTxn}",
            postedAt = clock.instant().toString(),
            merchant = "${policy.insurer} renewal premium",
            amountWon = -policy.premiumWon,
        )
        persist(
            state.copy(
                policies = state.policies.map { if (it.id == policyId) renewed else it },
                transactions = state.transactions + charge,
                renewals = state.renewals + (key to renewed),
                nextTxn = state.nextTxn + 1,
            ),
        )
        return ok(renewed)
    }

    private fun claim(key: String?, body: String?): Reply {
        if (key.isNullOrBlank()) return error(400, "IDEMPOTENCY_KEY_REQUIRED", "Claims need an Idempotency-Key.")
        state.claims[key]?.let { return ok(it) }
        val req = body?.let { runCatching { json.decodeFromString<ClaimRequest>(it) }.getOrNull() }
            ?: return error(400, "BAD_REQUEST", "Missing claim body.")
        val policy = state.policies.find { it.id == req.policyId }
            ?: return error(404, "POLICY_NOT_FOUND", "That policy no longer exists.")
        val date = runCatching { LocalDate.parse(req.incidentDate) }.getOrNull()
            ?: return error(422, "BAD_DATE", "The incident date is not valid.")
        if (date.isBefore(LocalDate.parse(policy.startDate)) || date.isAfter(LocalDate.parse(policy.endDate))) {
            return error(422, "NOT_COVERED", "${policy.product} did not cover $date.")
        }
        if (req.amountWon <= 0) return error(422, "BAD_AMOUNT", "Enter the amount you are claiming.")
        if (req.description.trim().length < 20) return error(422, "TOO_SHORT", "Describe what happened in a little more detail.")
        val ref = "CLM-%s-%04d".format(LocalDate.now(clock).format(DateTimeFormatter.ofPattern("yyMMdd")), state.nextClaim)
        val res = ClaimResponse(ref, "RECEIVED")
        persist(state.copy(claims = state.claims + (key to res), nextClaim = state.nextClaim + 1))
        return ok(res)
    }

    private inline fun <reified T> ok(v: T) = Reply(200, json.encodeToString(v))
    private fun error(code: Int, err: String, message: String) = Reply(code, json.encodeToString(ApiError(err, message)))

    /** Four months of one person's statement and four policies in different states, relative to the first run. */
    private object Seed {
        fun create(today: LocalDate, zone: ZoneId): State {
            val rnd = Random(42)
            val policies = listOf(
                PolicyDto("P-CAR", "Car insurance", "Hanbit Fire & Marine", "AUTO", 712_000, today.minusYears(1).plusDays(13).toString(), today.plusDays(12).toString(), false),
                PolicyDto("P-HOME", "Home contents", "Hanbit Fire & Marine", "HOME", 156_000, today.minusYears(1).plusDays(6).toString(), today.plusDays(5).toString(), true),
                PolicyDto("P-HEALTH", "Health cover", "Mirae Life", "HEALTH", 1_068_000, today.minusDays(225).toString(), today.plusDays(140).toString(), true),
                PolicyDto("P-TRAVEL", "Travel insurance", "Sora Assurance", "TRAVEL", 48_000, today.minusDays(33).toString(), today.minusDays(3).toString(), false),
            )
            val txns = mutableListOf<TransactionDto>()
            var n = 1
            fun add(date: LocalDate, hour: Int, minute: Int, merchant: String, won: Long) {
                val at = date.atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant()
                txns += TransactionDto("t-${n++}", at.toString(), merchant, won)
            }
            val start = today.minusDays(120)
            var d = start
            val dining = listOf("STARBUCKS GANGNAM #1021", "Baemin*주문", "MEGA COFFEE 역삼", "Paris Baguette 잠실", "bluestar cafe", "김밥천국 강남점")
            val groceries = listOf("이마트 역삼점", "GS25 역삼2호", "HOMEPLUS 잠실", "온누리 정육점", "Market Kurly")
            val transport = listOf("Kakao T*55120", "TMONEY 충전", "GS Caltex 주유소", "Korail 서울-부산")
            val shopping = listOf("쿠팡 (12345)", "MUSINSA", "Olive Young 강남", "다이소 역삼점")
            while (!d.isAfter(today)) {
                val thisMonth = d.year == today.year && d.month == today.month
                if (d.dayOfMonth == 25) add(d, 9, 0, "급여 ${d.monthValue}월", 4_200_000)
                if (d.dayOfMonth == 10) add(d, 7, 30, "KEPCO 전기요금", -(42_000L + rnd.nextInt(30) * 1_000))
                if (d.dayOfMonth == 12) add(d, 7, 31, "SK TELECOM", -69_000)
                if (d.dayOfMonth == 15) add(d, 6, 0, "PAYPAL *Netflix", -17_000)
                if (d.dayOfMonth == 20) add(d, 8, 0, "Mirae Life premium", -89_000)
                if (rnd.nextInt(100) < (if (thisMonth) 85 else 45)) {
                    add(d, 12, rnd.nextInt(60), dining[rnd.nextInt(dining.size)], -(4_500L + rnd.nextInt(if (thisMonth) 60 else 25) * 1_000))
                }
                if (d.dayOfWeek.value == 6) add(d, 17, rnd.nextInt(60), groceries[rnd.nextInt(groceries.size)], -(25_000L + rnd.nextInt(90) * 1_000))
                if (rnd.nextInt(100) < 35) add(d, 8, rnd.nextInt(60), transport[rnd.nextInt(transport.size)], -(1_400L + rnd.nextInt(40) * 1_000))
                if (rnd.nextInt(100) < 12) add(d, 21, rnd.nextInt(60), shopping[rnd.nextInt(shopping.size)], -(9_900L + rnd.nextInt(120) * 1_000))
                if (rnd.nextInt(100) < 4) add(d, 15, rnd.nextInt(60), "햇살약국", -(6_000L + rnd.nextInt(20) * 1_000))
                d = d.plusDays(1)
            }
            // The same order charged twice, eight minutes apart.
            val dup = today.minusDays(2)
            add(dup, 20, 41, "쿠팡 (88213)", -38_900)
            add(dup, 20, 49, "쿠팡 (88214)", -38_900)
            // Lines no rule or model should be sure about.
            add(today.minusDays(4), 13, 5, "MO JIN TRADING", -54_000)
            add(today.minusDays(9), 19, 22, "PG*NICEPAY 0042", -23_500)
            return State(today.toString(), policies, txns, nextTxn = n)
        }
    }
}
