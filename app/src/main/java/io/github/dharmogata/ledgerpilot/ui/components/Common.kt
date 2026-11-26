package io.github.dharmogata.ledgerpilot.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.dharmogata.ledgerpilot.data.SyncState
import io.github.dharmogata.ledgerpilot.data.remote.Failure
import java.time.Clock
import java.time.Duration

/** Always says how fresh the data is; a failed refresh never hides what is already saved. */
@Composable
fun SyncBanner(sync: SyncState, clock: Clock, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val failure = sync.lastFailure
    if (failure == null || sync.refreshing) return
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(failure.message, style = MaterialTheme.typography.bodyMedium)
                sync.lastSuccess?.let {
                    Text("Last updated ${ago(Duration.between(it, clock.instant()))}", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (failure !is Failure.Rejected) TextButton(onClick = onRetry) { Text("Retry") }
        }
    }
}

fun ago(d: Duration): String = when {
    d.toMinutes() < 1 -> "just now"
    d.toMinutes() < 60 -> "${d.toMinutes()} min ago"
    d.toHours() < 24 -> "${d.toHours()} h ago"
    else -> "${d.toDays()} days ago"
}

@Composable
fun FullScreenLoading(label: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(Modifier.size(36.dp))
            Spacer(Modifier.height(12.dp))
            Text(label, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Shown only when there is nothing saved to fall back on. */
@Composable
fun FullScreenMessage(title: String, body: String, actionLabel: String? = null, onAction: () -> Unit = {}) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(body, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            if (actionLabel != null) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}

/** Money leaves the account only after the user has seen the amount and said yes. */
@Composable
fun ConfirmPaymentDialog(title: String, body: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { Button(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}
