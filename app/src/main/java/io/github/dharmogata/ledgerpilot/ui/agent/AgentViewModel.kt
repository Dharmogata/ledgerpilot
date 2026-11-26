package io.github.dharmogata.ledgerpilot.ui.agent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.dharmogata.ledgerpilot.AppContainer
import io.github.dharmogata.ledgerpilot.agent.AgentInput
import io.github.dharmogata.ledgerpilot.agent.Insight
import io.github.dharmogata.ledgerpilot.agent.InsightEngine
import io.github.dharmogata.ledgerpilot.data.SyncState
import io.github.dharmogata.ledgerpilot.domain.Policy
import io.github.dharmogata.ledgerpilot.domain.formatWon
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

data class AgentUiState(
    val loading: Boolean = true,
    val hasData: Boolean = false,
    val insights: List<Insight> = emptyList(),
    val spentThisMonth: Long = 0,
    val earnedThisMonth: Long = 0,
    val policyCount: Int = 0,
    val sync: SyncState = SyncState(),
)

class AgentViewModel(private val c: AppContainer) : ViewModel() {
    private val messages = Channel<String>(Channel.BUFFERED)
    val events = messages.receiveAsFlow()

    private val data = combine(c.ledger.policies, c.ledger.transactions, c.claims.drafts, c.renewals.pending) { p, t, d, r ->
        AgentInput(LocalDate.now(c.clock), c.clock.zone, p, t, d, r)
    }

    val state: StateFlow<AgentUiState> = combine(data, c.insights.dismissed, c.ledger.sync) { input, dismissed, sync ->
        val (spent, earned) = InsightEngine.monthTotals(input)
        val hasData = input.policies.isNotEmpty() || input.transactions.isNotEmpty()
        AgentUiState(
            loading = !hasData && (sync.refreshing || (sync.lastSuccess == null && sync.lastFailure == null)),
            hasData = hasData,
            insights = InsightEngine.run(input).filter { it.id !in dismissed },
            spentThisMonth = spent,
            earnedThisMonth = earned,
            policyCount = input.policies.size,
            sync = sync,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AgentUiState())

    init { refresh() }

    fun refresh() { viewModelScope.launch { c.ledger.refresh() } }

    fun dismiss(insight: Insight) {
        viewModelScope.launch {
            c.insights.dismiss(insight.id)
            messages.send("Hidden. It comes back if the situation changes.")
        }
    }

    fun renew(policy: Policy) {
        viewModelScope.launch {
            val queued = c.renewals.queue(policy)
            c.scheduler.syncRenewals()
            messages.send(
                if (queued) "Renewing ${policy.product} for ${formatWon(policy.premiumWon)}. We'll send it as soon as you're online."
                else "Trying ${policy.product} again.",
            )
        }
    }
}
