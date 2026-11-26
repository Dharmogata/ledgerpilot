package io.github.dharmogata.ledgerpilot.data

import io.github.dharmogata.ledgerpilot.data.local.AppDatabase
import io.github.dharmogata.ledgerpilot.data.local.ClaimDraftEntity
import io.github.dharmogata.ledgerpilot.data.local.DismissedInsightEntity
import io.github.dharmogata.ledgerpilot.data.local.PolicyEntity
import io.github.dharmogata.ledgerpilot.data.local.RenewalOutboxEntity
import io.github.dharmogata.ledgerpilot.data.local.TransactionEntity
import io.github.dharmogata.ledgerpilot.data.remote.ClaimRequest
import io.github.dharmogata.ledgerpilot.data.remote.Failure
import io.github.dharmogata.ledgerpilot.data.remote.LedgerApi
import io.github.dharmogata.ledgerpilot.data.remote.PolicyDto
import io.github.dharmogata.ledgerpilot.data.remote.apiCall
import io.github.dharmogata.ledgerpilot.data.remote.failure
import io.github.dharmogata.ledgerpilot.domain.Category
import io.github.dharmogata.ledgerpilot.domain.ClaimDraft
import io.github.dharmogata.ledgerpilot.domain.ClaimStatus
import io.github.dharmogata.ledgerpilot.domain.OutboxState
import io.github.dharmogata.ledgerpilot.domain.PendingRenewal
import io.github.dharmogata.ledgerpilot.domain.Policy
import io.github.dharmogata.ledgerpilot.domain.PolicyKind
import io.github.dharmogata.ledgerpilot.domain.Transaction
import io.github.dharmogata.ledgerpilot.ml.Categorizer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** What the screens show about freshness: saved data is always shown, this says how old it is. */
data class SyncState(val refreshing: Boolean = false, val lastSuccess: Instant? = null, val lastFailure: Failure? = null)

fun PolicyDto.toEntity() = PolicyEntity(
    id, product, insurer, PolicyKind.valueOf(kind), premiumWon, LocalDate.parse(startDate), LocalDate.parse(endDate), autoRenew,
)

/**
 * Offline-first: screens observe the database; [refresh] pulls from the API and writes through.
 * New transactions are categorised on the device as they arrive.
 */
class LedgerRepository(
    private val db: AppDatabase,
    private val api: LedgerApi,
    /** A provider: the first call loads the TFLite model, so it must happen on [io], never on the main thread. */
    private val categorizer: () -> Categorizer,
    private val clock: Clock,
    private val io: CoroutineDispatcher,
) {
    private val _sync = MutableStateFlow(SyncState())
    val sync: StateFlow<SyncState> = _sync.asStateFlow()
    private val refreshLock = Mutex()
    private var lastResult: Result<Unit> = Result.success(Unit)

    val policies: Flow<List<Policy>> = db.policies().observeAll().map { l -> l.map { it.toDomain() } }
    fun policy(id: String): Flow<Policy?> = db.policies().observe(id).map { it?.toDomain() }
    val transactions: Flow<List<Transaction>> = db.transactions().observeAll().map { l -> l.map { it.toDomain() } }

    /** Pull-to-refresh and app start. Concurrent calls share one refresh instead of racing. */
    suspend fun refresh(): Result<Unit> {
        // A refresh is already running: wait for it and report its outcome rather than start another.
        if (refreshLock.isLocked) return refreshLock.withLock { lastResult }
        return refreshLock.withLock {
            _sync.update { it.copy(refreshing = true) }
            val result = withContext(io) {
                coroutineScope {
                    val p = async { apiCall { api.policies() } }
                    val t = async { apiCall { api.transactions() } }
                    val policies = p.await().getOrElse { return@coroutineScope Result.failure(it) }
                    val txns = t.await().getOrElse { return@coroutineScope Result.failure(it) }
                    db.policies().upsert(policies.map { it.toEntity() })
                    val known = db.transactions().ids().toHashSet()
                    val overrides = db.transactions().overrides().associate { it.merchantKey to it.category }
                    val cat = categorizer()
                    val fresh = txns.filter { it.id !in known }.map { dto ->
                        val key = Categorizer.merchantKey(dto.merchant)
                        val c = cat.categorize(dto.merchant, dto.amountWon, overrides[key])
                        TransactionEntity(dto.id, Instant.parse(dto.postedAt), dto.merchant, key, dto.amountWon, c.category, c.source, c.confidence)
                    }
                    db.transactions().insertNew(fresh)
                    Result.success(Unit)
                }
            }
            _sync.update { s ->
                result.fold(
                    onSuccess = { SyncState(refreshing = false, lastSuccess = clock.instant()) },
                    onFailure = { s.copy(refreshing = false, lastFailure = it.failure) },
                )
            }
            lastResult = result
            result
        }
    }

    suspend fun setCategory(merchant: String, category: Category) = withContext(io) {
        db.transactions().setUserCategory(Categorizer.merchantKey(merchant), category)
    }

    /** Applies a renewal the server confirmed (from the worker or a direct call). */
    suspend fun applyPolicy(dto: PolicyDto) = withContext(io) { db.policies().upsert(listOf(dto.toEntity())) }
}

class RenewalRepository(private val db: AppDatabase, private val clock: Clock, private val io: CoroutineDispatcher) {
    val pending: Flow<List<PendingRenewal>> = db.outbox().observeAll().map { l -> l.map { it.toDomain() } }

    /**
     * Queues a renewal for the outbox worker. Returns false if one is already waiting for this
     * policy (a failed one is re-queued with its original idempotency key instead).
     */
    suspend fun queue(policy: Policy): Boolean = withContext(io) {
        db.outbox().queueOnce(
            RenewalOutboxEntity(
                policyId = policy.id,
                premiumWon = policy.premiumWon,
                idempotencyKey = UUID.randomUUID().toString(),
                state = OutboxState.QUEUED,
                attempts = 0,
                lastError = null,
                createdAt = clock.instant(),
            ),
        ) != null
    }
}

class ClaimRepository(
    private val db: AppDatabase,
    private val api: LedgerApi,
    private val clock: Clock,
    private val io: CoroutineDispatcher,
) {
    val drafts: Flow<List<ClaimDraft>> = db.claims().observeAll().map { l -> l.map { it.toDomain() } }

    suspend fun get(id: Long): ClaimDraft? = withContext(io) { db.claims().get(id)?.toDomain() }

    suspend fun create(policyId: String?): ClaimDraft = withContext(io) {
        val e = ClaimDraftEntity(
            policyId = policyId, kind = null, incidentDate = null, description = "", amountWon = null, step = 0,
            status = ClaimStatus.DRAFT, reference = null, idempotencyKey = UUID.randomUUID().toString(), updatedAt = clock.instant(),
        )
        e.copy(id = db.claims().insert(e)).toDomain()
    }

    suspend fun save(d: ClaimDraft) = withContext(io) {
        if (d.status == ClaimStatus.DRAFT) db.claims().upsert(ClaimDraftEntity.from(d.copy(updatedAt = clock.instant())))
    }

    suspend fun discard(id: Long) = withContext(io) { db.claims().delete(id) }

    /** Sends the claim with the draft's own idempotency key, so a retry after a timeout cannot file it twice. */
    suspend fun submit(d: ClaimDraft): Result<ClaimDraft> = withContext(io) {
        val req = ClaimRequest(d.policyId!!, d.kind!!.name, d.incidentDate!!.toString(), d.description.trim(), d.amountWon!!)
        apiCall { api.submitClaim(d.idempotencyKey, req) }.map { res ->
            val done = d.copy(status = ClaimStatus.SUBMITTED, reference = res.reference, updatedAt = clock.instant())
            db.claims().upsert(ClaimDraftEntity.from(done))
            done
        }
    }
}

class InsightRepository(private val db: AppDatabase, private val clock: Clock, private val io: CoroutineDispatcher) {
    val dismissed: Flow<Set<String>> = db.insights().observeDismissed().map { it.toSet() }
    suspend fun dismiss(id: String) = withContext(io) { db.insights().dismiss(DismissedInsightEntity(id, clock.instant())) }
}
