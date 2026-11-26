package io.github.dharmogata.ledgerpilot

import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.dharmogata.ledgerpilot.data.local.AppDatabase
import io.github.dharmogata.ledgerpilot.data.remote.FakeLedgerServer

/** The app as Robolectric runs it: in-memory database, fake server in memory, no artificial latency. */
class TestApp : LedgerPilotApp() {
    val clock = TestClock()

    override fun onCreate() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            this, Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        container = AppContainer(
            this,
            clock = clock,
            db = AppDatabase.inMemory(this),
            serverStore = FakeLedgerServer.MemoryStore(),
            model = { null },
            sleep = {},
        )
        super.onCreate()
    }
}
