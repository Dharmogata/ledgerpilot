package io.github.dharmogata.ledgerpilot.ui

import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.dharmogata.ledgerpilot.TODAY
import io.github.dharmogata.ledgerpilot.TestApp
import io.github.dharmogata.ledgerpilot.data.remote.Failure
import io.github.dharmogata.ledgerpilot.data.remote.NetworkMode
import io.github.dharmogata.ledgerpilot.domain.ClaimKind
import io.github.dharmogata.ledgerpilot.domain.ClaimStatus
import io.github.dharmogata.ledgerpilot.ui.claim.ClaimViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ClaimViewModelTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val c = app.container

    @Before fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        runBlocking { c.ledger.refresh() }
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private fun until(what: String, check: () -> Boolean) = runBlocking {
        withTimeout(5_000) { while (!check()) delay(10) }
        assertTrue(what, check())
    }

    private fun newVm(handle: SavedStateHandle = SavedStateHandle(), policyId: String? = null) =
        ClaimViewModel(c, handle, policyId, null).also { vm ->
            until("draft opened") { vm.state.value.draft != null && vm.policies.value.isNotEmpty() }
        }

    private fun ClaimViewModel.fillStepOne(date: java.time.LocalDate = TODAY.minusDays(1)) {
        setPolicy("P-CAR"); setKind(ClaimKind.ACCIDENT); setDate(date)
    }

    @Test
    fun `each step is checked before moving on`() {
        val vm = newVm()
        vm.next()
        assertEquals(setOf("policy", "kind", "date"), vm.state.value.errors.keys)
        vm.fillStepOne(TODAY.plusDays(1))
        vm.next()
        assertEquals("That date is in the future.", vm.state.value.errors["date"])
        vm.setDate(TODAY.minusYears(2))
        vm.next()
        assertTrue(vm.state.value.errors["date"]!!.contains("outside it"))
        vm.setDate(TODAY.minusDays(1))
        vm.next()
        assertEquals(1, vm.state.value.step)
        vm.setDescription("too short")
        vm.setAmount("0")
        vm.next()
        assertEquals(setOf("description", "amount"), vm.state.value.errors.keys)
        assertEquals(1, vm.state.value.step)
    }

    @Test
    fun `a half-finished claim survives the process being killed`() {
        val handle = SavedStateHandle()
        val vm = newVm(handle)
        vm.fillStepOne()
        vm.next()
        vm.setDescription("Rear-ended at a red light near Gangnam station")
        vm.setAmount("850,000")
        val id = handle.get<Long>(ClaimViewModel.KEY_DRAFT)!!
        until("draft written") { runBlocking { c.claims.get(id)?.amountWon == 850_000L } }

        // A new process: a new view model, only the saved-state handle survives.
        val restored = newVm(SavedStateHandle(mapOf(ClaimViewModel.KEY_DRAFT to id)))
        val d = restored.state.value.draft!!
        assertEquals(id, d.id)
        assertEquals(1, d.step)
        assertEquals("P-CAR", d.policyId)
        assertEquals(850_000L, d.amountWon)
    }

    @Test
    fun `an offline submit keeps the claim and a retry files it exactly once`() {
        val vm = newVm(policyId = "P-CAR")
        vm.setKind(ClaimKind.ACCIDENT); vm.setDate(TODAY.minusDays(1))
        vm.next()
        vm.setDescription("Rear-ended at a red light near Gangnam station")
        vm.setAmount("850000")
        vm.next()
        assertEquals(2, vm.state.value.step)

        c.settings.setNetworkMode(NetworkMode.OFFLINE)
        vm.submit()
        until("offline error shown") { vm.state.value.submitError != null }
        assertTrue(vm.state.value.submitError is Failure.Offline)
        assertEquals(ClaimStatus.DRAFT, vm.state.value.draft!!.status)

        c.settings.setNetworkMode(NetworkMode.NORMAL)
        vm.submit()
        vm.submit() // a second tap while sending
        until("submitted") { vm.state.value.submitted }
        assertEquals("CLM-261126-0001", vm.state.value.draft!!.reference)
        // Once sent, the draft can no longer be edited.
        vm.setAmount("1")
        assertEquals(850_000L, vm.state.value.draft!!.amountWon)
    }

    @Test
    fun `discarding waits for the last save so the draft does not come back`() {
        val handle = SavedStateHandle()
        val vm = newVm(handle)
        val id = handle.get<Long>(ClaimViewModel.KEY_DRAFT)!!
        vm.setDescription("typing…")
        var done = false
        vm.discard { done = true }
        until("discarded") { done }
        assertEquals(null, runBlocking { c.claims.get(id) })
    }
}
