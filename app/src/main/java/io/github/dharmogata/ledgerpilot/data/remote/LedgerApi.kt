package io.github.dharmogata.ledgerpilot.data.remote

import kotlinx.serialization.Serializable
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path

@Serializable
data class PolicyDto(
    val id: String,
    val product: String,
    val insurer: String,
    val kind: String,
    val premiumWon: Long,
    val startDate: String,
    val endDate: String,
    val autoRenew: Boolean,
)

@Serializable
data class TransactionDto(val id: String, val postedAt: String, val merchant: String, val amountWon: Long)

@Serializable
data class RenewalRequest(val premiumWon: Long)

@Serializable
data class ClaimRequest(
    val policyId: String,
    val kind: String,
    val incidentDate: String,
    val description: String,
    val amountWon: Long,
)

@Serializable
data class ClaimResponse(val reference: String, val status: String)

@Serializable
data class ApiError(val code: String, val message: String)

interface LedgerApi {
    @GET("v1/policies")
    suspend fun policies(): List<PolicyDto>

    @GET("v1/transactions")
    suspend fun transactions(): List<TransactionDto>

    /** Charges the premium and extends the policy. Safe to retry with the same key. */
    @POST("v1/policies/{id}/renewals")
    suspend fun renew(
        @Path("id") policyId: String,
        @Header("Idempotency-Key") key: String,
        @Body body: RenewalRequest,
    ): PolicyDto

    @POST("v1/claims")
    suspend fun submitClaim(@Header("Idempotency-Key") key: String, @Body body: ClaimRequest): ClaimResponse
}
