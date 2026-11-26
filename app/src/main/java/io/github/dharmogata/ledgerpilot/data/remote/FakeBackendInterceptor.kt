package io.github.dharmogata.ledgerpilot.data.remote

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException
import kotlin.random.Random

/** Network conditions the developer screen can switch between, to show every loading and error path. */
enum class NetworkMode(val label: String, val description: String) {
    NORMAL("Normal", "About 350 ms per call"),
    SLOW("Slow", "2.5 s per call, to see loading states"),
    FLAKY("Flaky", "35% of calls fail with 503"),
    OFFLINE("Offline", "Every call fails as if there were no signal"),
}

/** Answers every request from [server] instead of the network, under the chosen [NetworkMode]. */
class FakeBackendInterceptor(
    /** A provider so the server (and its state file) is created on OkHttp's thread, not the caller's. */
    private val server: () -> FakeLedgerServer,
    private val mode: () -> NetworkMode,
    private val random: Random = Random.Default,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) : Interceptor {

    private val jsonType = "application/json".toMediaType()

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        when (mode()) {
            NetworkMode.NORMAL -> sleep(350)
            NetworkMode.SLOW -> sleep(2_500)
            NetworkMode.FLAKY -> {
                sleep(350)
                if (random.nextInt(100) < 35) return respond(chain, 503, """{"code":"UNAVAILABLE","message":"Try again."}""")
            }
            NetworkMode.OFFLINE -> {
                sleep(150)
                throw IOException("Simulated: no connection")
            }
        }
        val body = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }
        val reply = server().handle(req.method, req.url.encodedPath, req.header("Idempotency-Key"), body)
        return respond(chain, reply.code, reply.body)
    }

    private fun respond(chain: Interceptor.Chain, code: Int, body: String) = Response.Builder()
        .request(chain.request())
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code < 400) "OK" else "Error")
        .body(body.toResponseBody(jsonType))
        .build()
}
