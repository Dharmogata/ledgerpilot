package io.github.dharmogata.ledgerpilot.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import io.github.dharmogata.ledgerpilot.domain.Category
import io.github.dharmogata.ledgerpilot.domain.CategorySource
import io.github.dharmogata.ledgerpilot.domain.OutboxState
import kotlinx.coroutines.flow.Flow
import java.time.Instant

@Dao
interface PolicyDao {
    @Query("SELECT * FROM policies ORDER BY endDate")
    fun observeAll(): Flow<List<PolicyEntity>>

    @Query("SELECT * FROM policies WHERE id = :id")
    fun observe(id: String): Flow<PolicyEntity?>

    @Query("SELECT * FROM policies")
    suspend fun all(): List<PolicyEntity>

    @Upsert
    suspend fun upsert(items: List<PolicyEntity>)
}

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY postedAt DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT id FROM transactions")
    suspend fun ids(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNew(items: List<TransactionEntity>)

    @Query("UPDATE transactions SET category = :category, source = :source, confidence = 1 WHERE merchantKey = :merchantKey")
    suspend fun recategorizeMerchant(merchantKey: String, category: Category, source: CategorySource = CategorySource.USER)

    @Query("SELECT * FROM merchant_overrides")
    suspend fun overrides(): List<MerchantOverrideEntity>

    @Upsert
    suspend fun upsertOverride(o: MerchantOverrideEntity)

    /** A user's choice applies to every line from that merchant, past and future. */
    @Transaction
    suspend fun setUserCategory(merchantKey: String, category: Category) {
        upsertOverride(MerchantOverrideEntity(merchantKey, category))
        recategorizeMerchant(merchantKey, category)
    }
}

@Dao
interface ClaimDao {
    @Query("SELECT * FROM claim_drafts ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ClaimDraftEntity>>

    @Query("SELECT * FROM claim_drafts WHERE id = :id")
    suspend fun get(id: Long): ClaimDraftEntity?

    @Insert
    suspend fun insert(d: ClaimDraftEntity): Long

    @Upsert
    suspend fun upsert(d: ClaimDraftEntity)

    @Query("DELETE FROM claim_drafts WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface OutboxDao {
    @Query("SELECT * FROM renewal_outbox ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<RenewalOutboxEntity>>

    @Query("SELECT * FROM renewal_outbox WHERE state IN ('QUEUED', 'SENDING') ORDER BY createdAt")
    suspend fun sendable(): List<RenewalOutboxEntity>

    @Query("SELECT * FROM renewal_outbox WHERE policyId = :policyId AND state != 'DONE' LIMIT 1")
    suspend fun openFor(policyId: String): RenewalOutboxEntity?

    @Insert
    suspend fun insert(e: RenewalOutboxEntity): Long

    @Query("UPDATE renewal_outbox SET state = :state, attempts = :attempts, lastError = :error WHERE id = :id")
    suspend fun update(id: Long, state: OutboxState, attempts: Int, error: String?)

    /** At most one open renewal per policy, so a double tap cannot queue two charges. */
    @Transaction
    suspend fun queueOnce(e: RenewalOutboxEntity): Long? {
        val open = openFor(e.policyId)
        if (open != null) {
            // A failed one can be retried with the same idempotency key.
            if (open.state == OutboxState.FAILED) update(open.id, OutboxState.QUEUED, open.attempts, null)
            return null
        }
        return insert(e)
    }
}

@Dao
interface InsightDao {
    @Query("SELECT insightId FROM dismissed_insights")
    fun observeDismissed(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun dismiss(e: DismissedInsightEntity)

    @Query("DELETE FROM dismissed_insights WHERE dismissedAt < :before")
    suspend fun forgetOlderThan(before: Instant)
}
