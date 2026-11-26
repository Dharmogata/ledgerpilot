package io.github.dharmogata.ledgerpilot.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.dharmogata.ledgerpilot.agent.Insight
import io.github.dharmogata.ledgerpilot.agent.InsightAction
import io.github.dharmogata.ledgerpilot.agent.Severity
import io.github.dharmogata.ledgerpilot.domain.Policy
import io.github.dharmogata.ledgerpilot.domain.formatWon
import io.github.dharmogata.ledgerpilot.ui.components.ConfirmPaymentDialog
import io.github.dharmogata.ledgerpilot.ui.components.FullScreenLoading
import io.github.dharmogata.ledgerpilot.ui.components.FullScreenMessage
import io.github.dharmogata.ledgerpilot.ui.components.SyncBanner
import java.time.Clock

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentScreen(
    state: AgentUiState,
    clock: Clock,
    policies: List<Policy>,
    onRefresh: () -> Unit,
    onDismiss: (Insight) -> Unit,
    onRenew: (Policy) -> Unit,
    onNavigate: (InsightAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirming by remember { mutableStateOf<Policy?>(null) }
    when {
        state.loading -> FullScreenLoading("Looking through your accounts…")
        !state.hasData -> FullScreenMessage(
            "Nothing to show yet",
            state.sync.lastFailure?.message ?: "We couldn't load your policies.",
            "Try again", onRefresh,
        )
        else -> PullToRefreshBox(isRefreshing = state.sync.refreshing, onRefresh = onRefresh, modifier = modifier.fillMaxSize()) {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize().testTag("agent-feed"),
            ) {
                item { SyncBanner(state.sync, clock, onRefresh) }
                item { SummaryCard(state) }
                item {
                    Text(
                        if (state.insights.isEmpty()) "Nothing needs you right now." else "Worth a look",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    )
                }
                items(state.insights, key = { it.id }) { insight ->
                    InsightCard(
                        insight,
                        onAction = { a ->
                            when (a) {
                                is InsightAction.Renew, is InsightAction.RetryRenewal -> {
                                    val id = (a as? InsightAction.Renew)?.policyId ?: (a as InsightAction.RetryRenewal).policyId
                                    confirming = policies.firstOrNull { it.id == id }
                                }
                                else -> onNavigate(a)
                            }
                        },
                        onDismiss = { onDismiss(insight) },
                    )
                }
            }
        }
    }
    confirming?.let { p ->
        ConfirmPaymentDialog(
            title = "Renew ${p.product}?",
            body = "${formatWon(p.premiumWon)} will be paid to ${p.insurer} for another year of cover. " +
                "If you're offline it is sent when you reconnect, and it can never be charged twice.",
            confirmLabel = "Pay ${formatWon(p.premiumWon)}",
            onConfirm = { onRenew(p); confirming = null },
            onDismiss = { confirming = null },
        )
    }
}

@Composable
private fun SummaryCard(state: AgentUiState) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text("This month", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(formatWon(state.spentThisMonth), style = MaterialTheme.typography.headlineSmall)
                    Text("spent", style = MaterialTheme.typography.bodySmall)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(formatWon(state.earnedThisMonth), style = MaterialTheme.typography.headlineSmall)
                    Text("came in", style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(
                "${state.policyCount} policies watched · categories worked out on this phone",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun InsightCard(insight: Insight, onAction: (InsightAction) -> Unit, onDismiss: () -> Unit) {
    val (dot, label) = when (insight.severity) {
        Severity.HIGH -> MaterialTheme.colorScheme.error to "Urgent"
        Severity.MEDIUM -> MaterialTheme.colorScheme.tertiary to "Check soon"
        Severity.LOW -> MaterialTheme.colorScheme.secondary to "For your information"
    }
    Card(Modifier.fillMaxWidth().testTag("insight-${insight.id}")) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(dot)
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = dot)
            }
            Text(insight.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
            Text(insight.why, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Hide") }
                insight.action?.let { a ->
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(onClick = { onAction(a) }, modifier = Modifier.testTag("action-${insight.id}")) { Text(a.label) }
                }
            }
        }
    }
}

/** Decorative: the label next to it carries the meaning, so colour is never the only signal. */
@Composable
private fun Dot(color: Color) {
    Surface(color = color, shape = CircleShape, modifier = Modifier.size(10.dp)) {}
}
