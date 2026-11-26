package io.github.dharmogata.ledgerpilot.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.dharmogata.ledgerpilot.AppContainer
import io.github.dharmogata.ledgerpilot.data.remote.NetworkMode
import io.github.dharmogata.ledgerpilot.domain.CategorySource
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class SettingsUiState(
    val mode: NetworkMode = NetworkMode.NORMAL,
    val reminders: Boolean = false,
    val sources: Map<CategorySource, Int> = emptyMap(),
)

class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    val state: StateFlow<SettingsUiState> = combine(c.settings.networkMode, c.settings.remindersEnabled, c.ledger.transactions) { m, r, t ->
        SettingsUiState(m, r, t.groupingBy { it.source }.eachCount())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setMode(m: NetworkMode) = c.settings.setNetworkMode(m)

    fun setReminders(on: Boolean) {
        c.settings.setRemindersEnabled(on)
        if (on) c.scheduler.scheduleReminders() else c.scheduler.cancelReminders()
    }

    fun remindNow() = c.scheduler.remindNow()
}

@Composable
fun SettingsScreen(state: SettingsUiState, onMode: (NetworkMode) -> Unit, onReminders: (Boolean) -> Unit, onRemindNow: () -> Unit) {
    // Ask for notification permission only when the user turns reminders on, not at first launch.
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> onReminders(granted) }
    val turnOn = { on: Boolean ->
        if (on && Build.VERSION.SDK_INT >= 33) askPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else onReminders(on)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Section("Reminders")
        Row(
            Modifier.fillMaxWidth().toggleable(state.reminders, role = Role.Switch, onValueChange = turnOn).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Renewal reminders", style = MaterialTheme.typography.bodyLarge)
                Text("14, 7, 3 and 1 days before a policy that doesn't renew by itself ends.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = state.reminders, onCheckedChange = null)
        }
        if (state.reminders) OutlinedButton(onClick = onRemindNow) { Text("Check for reminders now") }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Section("How payments were sorted")
        Text(
            "All on this phone; nothing about your spending leaves it to be categorised.",
            style = MaterialTheme.typography.bodySmall,
        )
        listOf(
            CategorySource.KNOWN_MERCHANT to "Known merchant list",
            CategorySource.MODEL to "On-device model (TensorFlow Lite)",
            CategorySource.USER to "Your own choices",
            CategorySource.NONE to "Left for you to decide",
        ).forEach { (s, label) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, style = MaterialTheme.typography.bodyMedium)
                Text("${state.sources[s] ?: 0}", style = MaterialTheme.typography.bodyMedium)
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Section("Developer: simulated network")
        Text(
            "The app talks to a built-in fake server. Change how the network behaves to see loading, offline and retry handling.",
            style = MaterialTheme.typography.bodySmall,
        )
        Column(Modifier.selectableGroup()) {
            NetworkMode.entries.forEach { m ->
                Row(
                    Modifier.fillMaxWidth().selectable(state.mode == m, role = Role.RadioButton, onClick = { onMode(m) }).padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = state.mode == m, onClick = null)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(m.label, style = MaterialTheme.typography.bodyLarge)
                        Text(m.description, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
}
