package io.github.dharmogata.ledgerpilot

import io.github.dharmogata.ledgerpilot.data.remote.FakeBackendInterceptor
import io.github.dharmogata.ledgerpilot.data.remote.FakeLedgerServer
import io.github.dharmogata.ledgerpilot.data.remote.LedgerApi
import io.github.dharmogata.ledgerpilot.data.remote.NetworkMode
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
val TODAY: LocalDate = LocalDate.of(2026, 11, 26)

/** A clock that tests can move forward. */
class TestClock(var now: Instant = TODAY.atTime(10, 0).atZone(SEOUL).toInstant()) : Clock() {
    override fun getZone(): ZoneId = SEOUL
    override fun withZone(zone: ZoneId?): Clock = this
    override fun instant(): Instant = now
    fun plusDays(days: Long) { now = now.plusSeconds(days * 86_400) }
}

/** The real Retrofit client over the fake server, without the artificial latency. */
class FakeNetwork(val clock: TestClock = TestClock(), random: Random = Random(1)) {
    var mode = NetworkMode.NORMAL
    val store = FakeLedgerServer.MemoryStore()
    val server = FakeLedgerServer(clock, store)
    val api: LedgerApi = Retrofit.Builder()
        .baseUrl("https://api.test.invalid/")
        .client(OkHttpClient.Builder().addInterceptor(FakeBackendInterceptor({ server }, { mode }, random, sleep = {})).build())
        .addConverterFactory(Json { ignoreUnknownKeys = true }.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(LedgerApi::class.java)
}
