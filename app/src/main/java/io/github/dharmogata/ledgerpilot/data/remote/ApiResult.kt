package io.github.dharmogata.ledgerpilot.data.remote

import kotlinx.serialization.json.Json
import retrofit2.HttpException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** Why a call failed, in the terms the UI and the retry logic care about. */
sealed interface Failure {
    val message: String

    /** No connection or a timeout: try again later, nothing was decided. */
    data class Offline(override val message: String = "You're offline. Showing saved data.") : Failure

    /** The server had a problem (5xx, 429): safe to retry. */
    data class Server(override val message: String = "The service is having trouble. Try again in a moment.") : Failure

    /** The server said no (4xx): retrying the same request will not help. */
    data class Rejected(val code: String, override val message: String) : Failure

    val retryable: Boolean get() = this !is Rejected
}

private val errorJson = Json { ignoreUnknownKeys = true }

/** Runs [block] and turns the usual network exceptions into a [Failure]; never swallows cancellation. */
suspend fun <T> apiCall(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: IOException) {
    Result.failure(FailureException(Failure.Offline()))
} catch (e: HttpException) {
    val code = e.code()
    val failure = if (code >= 500 || code == 429) {
        Failure.Server()
    } else {
        val body = runCatching { e.response()?.errorBody()?.string() }.getOrNull()
        val err = body?.let { runCatching { errorJson.decodeFromString<ApiError>(it) }.getOrNull() }
        Failure.Rejected(err?.code ?: "HTTP_$code", err?.message ?: "The request was not accepted.")
    }
    Result.failure(FailureException(failure))
}

class FailureException(val failure: Failure) : Exception(failure.message)

val Throwable.failure: Failure
    get() = (this as? FailureException)?.failure ?: Failure.Server(message ?: "Something went wrong.")
