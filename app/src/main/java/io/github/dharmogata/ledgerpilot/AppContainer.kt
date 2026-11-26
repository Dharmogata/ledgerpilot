package io.github.dharmogata.ledgerpilot

import android.content.Context
import io.github.dharmogata.ledgerpilot.data.ClaimRepository
import io.github.dharmogata.ledgerpilot.data.InsightRepository
import io.github.dharmogata.ledgerpilot.data.LedgerRepository
import io.github.dharmogata.ledgerpilot.data.RenewalRepository
import io.github.dharmogata.ledgerpilot.data.SettingsStore
import io.github.dharmogata.ledgerpilot.data.local.AppDatabase
import io.github.dharmogata.ledgerpilot.data.remote.FakeBackendInterceptor
import io.github.dharmogata.ledgerpilot.data.remote.FakeLedgerServer
import io.github.dharmogata.ledgerpilot.data.remote.LedgerApi
import io.github.dharmogata.ledgerpilot.ml.Categorizer
import io.github.dharmogata.ledgerpilot.ml.CategoryModel
import io.github.dharmogata.ledgerpilot.ml.TfLiteCategoryModel
import io.github.dharmogata.ledgerpilot.work.WorkScheduler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.File
import java.time.Clock
import java.util.concurrent.TimeUnit

/**
 * Hand-written dependency graph. The app is small enough that a DI framework would add more
 * build time and indirection than it removes; tests build the same graph with fakes.
 */
class AppContainer(
    context: Context,
    val clock: Clock = Clock.systemDefaultZone(),
    val db: AppDatabase = AppDatabase.create(context),
    val settings: SettingsStore = SettingsStore(context),
    serverStore: FakeLedgerServer.StateStore = FakeLedgerServer.FileStore(File(context.filesDir, "fake-server.json")),
    model: () -> CategoryModel? = { TfLiteCategoryModel.load(context) },
    val io: CoroutineDispatcher = Dispatchers.IO,
    val scheduler: WorkScheduler = WorkScheduler(context),
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    // Lazy so the fake server's state file is first read on a background thread, by the first call.
    val server by lazy { FakeLedgerServer(clock, serverStore) }

    private val http by lazy {
        OkHttpClient.Builder()
            .callTimeout(15, TimeUnit.SECONDS)
            .addInterceptor(FakeBackendInterceptor({ server }, { settings.networkMode.value }, sleep = sleep))
            .build()
    }

    val api: LedgerApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.ledgerpilot.invalid/")
            .client(http)
            .addConverterFactory(Json { ignoreUnknownKeys = true }.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(LedgerApi::class.java)
    }

    // The model is loaded lazily on first use, which is always on the IO dispatcher (refresh).
    val categorizer: Categorizer by lazy { Categorizer(model()) }

    val ledger by lazy { LedgerRepository(db, api, categorizer, clock, io) }
    val renewals by lazy { RenewalRepository(db, clock, io) }
    val claims by lazy { ClaimRepository(db, api, clock, io) }
    val insights by lazy { InsightRepository(db, clock, io) }
}
