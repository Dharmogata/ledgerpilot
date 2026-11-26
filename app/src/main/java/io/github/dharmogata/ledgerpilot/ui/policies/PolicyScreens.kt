package io.github.dharmogata.ledgerpilot.ui.policies

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.dharmogata.ledgerpilot.AppContainer
import io.github.dharmogata.ledgerpilot.data.SyncState
import io.github.dharmogata.ledgerpilot.domain.OutboxState
import io.github.dharmogata.ledgerpilot.domain.PendingRenewal
import io.github.dharmogata.ledgerpilot.domain.Policy
import io.github.dharmogata.ledgerpilot.domain.formatWon
import io.github.dharmogata.ledgerpilot.ui.components.ConfirmPaymentDialog
import io.github.dharmogata.ledgerpilot.ui.components.FullScreenLoading
import io.github.dharmogata.ledgerpilot.ui.components.FullScreenMessage
import io.github.dharmogata.ledgerpilot.ui.components.SyncBanner
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)

data class PolicyRow(val policy: Policy, val daysLeft: Long, val pending: PendingRenewal?)

data class PoliciesUiState(val rows: List<PolicyRow>? = null, val sync: SyncState = SyncState())

class PoliciesViewModel(private val c: AppContainer) : ViewModel() {
    val state: StateFlow<PoliciesUiState> = combine(c.ledger.policies, c.renewals.pending, c.ledger.sync) { p, r, s ->
        val today = LocalDate.now(c.clock)
        val loaded = p.isNotEmpty() || s.lastSuccess != null || s.lastFailure != null
        PoliciesUiState(
            rows = if (loaded) p.map { pol -> PolicyRow(pol, pol.daysLeft(today), r.firstOrNull { it.policyId == pol.id && it.state != OutboxState.DONE }) } else null,
            sync = s,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PoliciesUiState())

    fun refresh() { viewModelScope.launch { c.ledger.refresh() } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PoliciesScreen(state: PoliciesUiState, clock: Clock, onRefresh: () -> Unit, onOpen: (String) -> Unit) {
    val rows = state.rows
    when {
        rows == null -> FullScreenLoading("Loading your policies…")
        rows.isEmpty() -> FullScreenMessage("No policies yet", state.sync.lastFailure?.message ?: "Policies you buy will appear here.", "Refresh", onRefresh)
        else -> PullToRefreshBox(isRefreshing = state.sync.refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
                item { SyncBanner(state.sync, clock, onRefresh) }
                items(rows, key = { it.policy.id }) { row ->
                    Card(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open ${row.policy.product}") { onOpen(row.policy.id) }) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(row.policy.product, style = MaterialTheme.typography.titleMedium)
                                Text(row.policy.insurer, style = MaterialTheme.typography.bodySmall)
                                Text(statusText(row), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                            }
                            Text(formatWon(row.policy.premiumWon), style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
        }
    }
}

fun statusText(row: PolicyRow): String = when {
    row.pending?.state == OutboxState.FAILED -> "Renewal failed · tap to review"
    row.pending != null -> "Renewal waiting to send"
    row.daysLeft < 0 -> "Lapsed ${-row.daysLeft} days ago · not covered"
    row.daysLeft == 0L -> "Ends today"
    row.policy.autoRenew -> "Renews automatically in ${row.daysLeft} days"
    else -> "Ends in ${row.daysLeft} days"
}

data class PolicyDetailUiState(val row: PolicyRow? = null, val missing: Boolean = false)

class PolicyDetailViewModel(private val c: AppContainer, private val id: String) : ViewModel() {
    private val messages = Channel<String>(Channel.BUFFERED)
    val events = messages.receiveAsFlow()

    val state: StateFlow<PolicyDetailUiState> = combine(c.ledger.policy(id), c.renewals.pending, c.ledger.sync) { p, r, s ->
        if (p == null) {
            PolicyDetailUiState(missing = s.lastSuccess != null || s.lastFailure != null)
        } else {
            PolicyDetailUiState(PolicyRow(p, p.daysLeft(LocalDate.now(c.clock)), r.firstOrNull { it.policyId == id && it.state != OutboxState.DONE }))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PolicyDetailUiState())

    init {
        // Opened from a notification on a cold start: nothing may be loaded yet.
        viewModelScope.launch { c.ledger.refresh() }
    }

    fun renew(p: Policy) {
        viewModelScope.launch {
            c.renewals.queue(p)
            c.scheduler.syncRenewals()
            messages.send("Renewal of ${p.product} is on its way.")
        }
    }
}

@Composable
fun PolicyDetailScreen(state: PolicyDetailUiState, onRenew: (Policy) -> Unit, onClaim: (String) -> Unit) {
    val row = state.row
    if (row == null) {
        if (state.missing) FullScreenMessage("Policy not found", "It may have been cancelled.") else FullScreenLoading("Loading…")
        return
    }
    val p = row.policy
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(p.product, style = MaterialTheme.typography.headlineSmall)
        AssistChip(onClick = {}, label = { Text(statusText(row)) })
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Insurer", p.insurer)
                HorizontalDivider()
                Field("Cover", "${p.startDate.format(dateFmt)} – ${p.endDate.format(dateFmt)}")
                HorizontalDivider()
                Field("Premium", "${formatWon(p.premiumWon)} a year")
                HorizontalDivider()
                Field("Renewal", if (p.autoRenew) "Automatic" else "You renew it yourself")
            }
        }
        row.pending?.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        val canRenew = row.pending == null || row.pending.state == OutboxState.FAILED
        Button(onClick = { confirm = true }, enabled = canRenew, modifier = Modifier.fillMaxWidth()) {
            Text(if (canRenew) "Renew for ${formatWon(p.premiumWon)}" else "Renewal waiting to send")
        }
        OutlinedButton(onClick = { onClaim(p.id) }, modifier = Modifier.fillMaxWidth()) { Text("Start a claim") }
    }
    if (confirm) {
        ConfirmPaymentDialog(
            "Renew ${p.product}?",
            "${formatWon(p.premiumWon)} will be paid to ${p.insurer}. It can never be charged twice, even if you tap again or lose signal.",
            "Pay ${formatWon(p.premiumWon)}",
            onConfirm = { onRenew(p); confirm = false },
            onDismiss = { confirm = false },
        )
    }
}

@Composable
private fun Field(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
