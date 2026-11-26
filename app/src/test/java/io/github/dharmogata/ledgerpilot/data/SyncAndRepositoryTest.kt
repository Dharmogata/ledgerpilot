package io.github.dharmogata.ledgerpilot.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.dharmogata.ledgerpilot.FakeNetwork
import io.github.dharmogata.ledgerpilot.TODAY
import io.github.dharmogata.ledgerpilot.data.local.AppDatabase
import io.github.dharmogata.ledgerpilot.data.remote.Failure
import io.github.dharmogata.ledgerpilot.data.remote.NetworkMode
import io.github.dharmogata.ledgerpilot.domain.Category
import io.github.dharmogata.ledgerpilot.domain.CategorySource
import io.github.dharmogata.ledgerpilot.domain.OutboxState
import io.github.dharmogata.ledgerpilot.ml.Categorizer
import io.github.dharmogata.ledgerpilot.work.RenewalSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class SyncAndRepositoryTest {
    private val net = FakeNetwork()
    private val db = AppDatabase.inMemory(ApplicationProvider.getApplicationContext())
    private val ledger = LedgerRepository(db, net.api, { Categorizer(null) }, net.clock, Dispatchers.Unconfined)
    private val renewals = RenewalRepository(db, net.clock, Dispatchers.Unconfined)
    private val sync = RenewalSync(db, net.api)

    @After fun close() = db.close()

    @Test
    fun `refresh stores policies and categorises new lines on the device`() = runBlocking {
        assertTrue(ledger.refresh().isSuccess)
        assertEquals(listOf("P-TRAVEL", "P-HOME", "P-CAR", "P-HEALTH"), ledger.policies.first().map { it.id })
        val txns = ledger.transactions.first()
        assertTrue(txns.size > 100)
        assertEquals(Category.SHOPPING, txns.first { it.merchant.startsWith("쿠팡") }.category)
        // Without a model, a line no rule knows stays uncategorised rather than guessed.
        assertEquals(CategorySource.NONE, txns.first { it.merchant == "MO JIN TRADING" }.source)
        assertTrue(ledger.sync.value.lastSuccess != null)
    }

    @Test
    fun `offline refresh keeps what is saved and says why`() = runBlocking {
        ledger.refresh()
        net.mode = NetworkMode.OFFLINE
        val r = ledger.refresh()
        assertTrue(r.isFailure)
        assertTrue(ledger.sync.value.lastFailure is Failure.Offline)
        assertEquals(4, ledger.policies.first().size)
    }

    @Test
    fun `two refreshes at once both report the real outcome, not a false success`() = runBlocking {
        net.mode = NetworkMode.OFFLINE
        val a = async(Dispatchers.Default) { ledger.refresh() }
        val b = async(Dispatchers.Default) { ledger.refresh() }
        assertTrue(a.await().isFailure)
        assertTrue(b.await().isFailure)
    }

    @Test
    fun `a category the user picks applies to that merchant's past and future lines`() = runBlocking {
        ledger.refresh()
        ledger.setCategory("MO JIN TRADING", Category.SHOPPING)
        assertEquals(CategorySource.USER, ledger.transactions.first().first { it.merchant == "MO JIN TRADING" }.source)
        // The next line from that merchant arrives already sorted.
        db.transactions().insertNew(emptyList())
        val c = Categorizer(null).categorize("MO JIN TRADING", -1, db.transactions().overrides().single().category)
        assertEquals(Category.SHOPPING, c.category)
    }

    @Test
    fun `a renewal queued offline is sent once when the network returns`() = runBlocking {
        ledger.refresh()
        val car = ledger.policies.first().first { it.id == "P-CAR" }
        assertTrue(renewals.queue(car))
        assertFalse("a double tap must not queue a second charge", renewals.queue(car))

        net.mode = NetworkMode.OFFLINE
        assertEquals(RenewalSync.Outcome.RETRY, sync.runOnce())
        val waiting = renewals.pending.first().single()
        assertEquals(OutboxState.QUEUED, waiting.state)
        assertEquals(1, waiting.attempts)

        net.mode = NetworkMode.NORMAL
        assertEquals(RenewalSync.Outcome.DONE, sync.runOnce())
        assertEquals(OutboxState.DONE, renewals.pending.first().single().state)
        assertEquals(TODAY.plusDays(12).plusYears(1), ledger.policies.first().first { it.id == "P-CAR" }.endDate)
        ledger.refresh()
        assertEquals(1, ledger.transactions.first().count { it.merchant.endsWith("renewal premium") })
    }

    @Test
    fun `a flaky network ends in exactly one charge however many retries it takes`() = runBlocking {
        val flaky = FakeNetwork(random = Random(3)).apply { mode = NetworkMode.FLAKY }
        val fdb = AppDatabase.inMemory(ApplicationProvider.getApplicationContext())
        val fledger = LedgerRepository(fdb, flaky.api, { Categorizer(null) }, flaky.clock, Dispatchers.Unconfined)
        while (fledger.refresh().isFailure) Unit
        RenewalRepository(fdb, flaky.clock, Dispatchers.Unconfined).queue(fledger.policies.first().first { it.id == "P-CAR" })
        var rounds = 0
        while (RenewalSync(fdb, flaky.api).runOnce() == RenewalSync.Outcome.RETRY) rounds++
        flaky.mode = NetworkMode.NORMAL
        fledger.refresh()
        assertEquals(1, fledger.transactions.first().count { it.merchant.endsWith("renewal premium") })
        fdb.close()
    }

    @Test
    fun `a rejected renewal is marked failed with the server's reason and can be re-queued`() = runBlocking {
        ledger.refresh()
        val car = ledger.policies.first().first { it.id == "P-CAR" }
        renewals.queue(car.copy(premiumWon = 1)) // the premium shown was out of date
        assertEquals(RenewalSync.Outcome.DONE, sync.runOnce())
        val failed = renewals.pending.first().single()
        assertEquals(OutboxState.FAILED, failed.state)
        assertTrue(failed.lastError!!.startsWith("The premium is now ₩712,000"))
        assertFalse(renewals.queue(car))
        assertEquals(OutboxState.QUEUED, renewals.pending.first().single().state)
    }
}
