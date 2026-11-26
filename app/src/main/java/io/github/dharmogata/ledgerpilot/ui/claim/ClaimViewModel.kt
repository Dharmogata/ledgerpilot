package io.github.dharmogata.ledgerpilot.ui.claim

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.dharmogata.ledgerpilot.AppContainer
import io.github.dharmogata.ledgerpilot.data.remote.Failure
import io.github.dharmogata.ledgerpilot.data.remote.failure
import io.github.dharmogata.ledgerpilot.domain.ClaimDraft
import io.github.dharmogata.ledgerpilot.domain.ClaimKind
import io.github.dharmogata.ledgerpilot.domain.ClaimStatus
import io.github.dharmogata.ledgerpilot.domain.Policy
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

const val MIN_DESCRIPTION = 20
const val MAX_CLAIM_WON = 50_000_000L

data class ClaimUiState(
    val draft: ClaimDraft? = null,
    val errors: Map<String, String> = emptyMap(),
    val submitting: Boolean = false,
    val submitError: Failure? = null,
) {
    val step: Int get() = draft?.step ?: 0
    val submitted: Boolean get() = draft?.status == ClaimStatus.SUBMITTED
}

/**
 * Three steps: what and when, details and amount, review. The draft is written to the database
 * on every change and its id is kept in [SavedStateHandle], so the user loses nothing if the app is
 * killed in the background or they come back days later from the agent's reminder.
 */
class ClaimViewModel(
    private val c: AppContainer,
    private val handle: SavedStateHandle,
    startPolicyId: String?,
    startDraftId: Long?,
) : ViewModel(), ClaimActions {

    private val _state = MutableStateFlow(ClaimUiState())
    val state: StateFlow<ClaimUiState> = _state.asStateFlow()
    val policies: StateFlow<List<Policy>> = c.ledger.policies.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // Conflated: only the newest version of the draft is worth writing.
    private val saves = Channel<ClaimDraft>(Channel.CONFLATED)

    private val saver = viewModelScope.launch { for (d in saves) c.claims.save(d) }

    init {
        viewModelScope.launch {
            val id = handle.get<Long>(KEY_DRAFT) ?: startDraftId
            val draft = id?.let { c.claims.get(it) } ?: c.claims.create(startPolicyId)
            handle[KEY_DRAFT] = draft.id
            _state.update { it.copy(draft = draft) }
        }
    }

    private fun edit(block: (ClaimDraft) -> ClaimDraft) {
        val d = _state.value.draft ?: return
        if (d.status != ClaimStatus.DRAFT || _state.value.submitting) return
        val next = block(d)
        _state.update { it.copy(draft = next, errors = it.errors - changedFields(d, next), submitError = null) }
        saves.trySend(next)
    }

    override fun setPolicy(id: String) = edit { it.copy(policyId = id) }
    override fun setKind(kind: ClaimKind) = edit { it.copy(kind = kind) }
    override fun setDate(date: LocalDate) = edit { it.copy(incidentDate = date) }
    override fun setDescription(text: String) = edit { it.copy(description = text.take(2_000)) }

    /** Digits only; the field shows them grouped. */
    override fun setAmount(text: String) = edit { d ->
        val digits = text.filter(Char::isDigit).take(11)
        d.copy(amountWon = digits.toLongOrNull())
    }

    override fun next() {
        val d = _state.value.draft ?: return
        val errs = validate(d, d.step, policies.value, LocalDate.now(c.clock))
        _state.update { it.copy(errors = errs) }
        if (errs.isEmpty()) edit { it.copy(step = (it.step + 1).coerceAtMost(2)) }
    }

    override fun back(): Boolean {
        val d = _state.value.draft ?: return false
        if (d.step == 0 || d.status != ClaimStatus.DRAFT) return false
        edit { it.copy(step = it.step - 1) }
        return true
    }

    override fun submit() {
        val s = _state.value
        val d = s.draft ?: return
        if (s.submitting || d.status != ClaimStatus.DRAFT) return // a second tap does nothing
        val today = LocalDate.now(c.clock)
        val firstBad = (0..1).firstOrNull { validate(d, it, policies.value, today).isNotEmpty() }
        if (firstBad != null) {
            // Something changed underneath (e.g. the policy period): send the user to the step to fix.
            _state.update { it.copy(errors = validate(d, firstBad, policies.value, today), draft = d.copy(step = firstBad)) }
            return
        }
        _state.update { it.copy(submitting = true, submitError = null) }
        viewModelScope.launch {
            c.claims.submit(d)
                .onSuccess { done -> _state.update { it.copy(draft = done, submitting = false) } }
                .onFailure { e -> _state.update { it.copy(submitting = false, submitError = e.failure) } }
        }
    }

    fun discard(onDone: () -> Unit) {
        val d = _state.value.draft ?: return onDone()
        viewModelScope.launch {
            // Let the last pending save land first, or it would bring the draft back after the delete.
            saves.close()
            saver.join()
            if (d.status == ClaimStatus.DRAFT) c.claims.discard(d.id)
            onDone()
        }
    }

    companion object {
        const val KEY_DRAFT = "draftId"

        private fun changedFields(a: ClaimDraft, b: ClaimDraft) = buildSet {
            if (a.policyId != b.policyId) add("policy")
            if (a.kind != b.kind) add("kind")
            if (a.incidentDate != b.incidentDate) add("date")
            if (a.description != b.description) add("description")
            if (a.amountWon != b.amountWon) add("amount")
        }

        fun validate(d: ClaimDraft, step: Int, policies: List<Policy>, today: LocalDate): Map<String, String> = buildMap {
            when (step) {
                0 -> {
                    val policy = policies.firstOrNull { it.id == d.policyId }
                    if (policy == null) put("policy", "Choose the policy you're claiming on.")
                    if (d.kind == null) put("kind", "Choose what happened.")
                    val date = d.incidentDate
                    when {
                        date == null -> put("date", "When did it happen?")
                        date.isAfter(today) -> put("date", "That date is in the future.")
                        policy != null && !policy.covers(date) ->
                            put("date", "${policy.product} covered ${policy.startDate} to ${policy.endDate}. This date is outside it.")
                    }
                }
                1 -> {
                    val len = d.description.trim().length
                    if (len < MIN_DESCRIPTION) put("description", "A few more words, please (${MIN_DESCRIPTION - len} to go).")
                    val amt = d.amountWon
                    when {
                        amt == null || amt <= 0 -> put("amount", "Enter the amount you're claiming.")
                        amt > MAX_CLAIM_WON -> put("amount", "Claims over ₩50,000,000 need a call with an adjuster.")
                    }
                }
            }
        }
    }
}
