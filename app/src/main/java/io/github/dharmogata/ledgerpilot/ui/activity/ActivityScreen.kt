package io.github.dharmogata.ledgerpilot.ui.activity

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.dharmogata.ledgerpilot.AppContainer
import io.github.dharmogata.ledgerpilot.agent.InsightEngine
import io.github.dharmogata.ledgerpilot.domain.Category
import io.github.dharmogata.ledgerpilot.domain.CategorySource
import io.github.dharmogata.ledgerpilot.domain.Transaction
import io.github.dharmogata.ledgerpilot.domain.formatWon
import io.github.dharmogata.ledgerpilot.ui.components.FullScreenLoading
import io.github.dharmogata.ledgerpilot.ui.components.FullScreenMessage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ActivityFilter { ALL, NEEDS_CATEGORY }

data class ActivityUiState(
    val lines: List<Transaction>? = null,
    val filter: ActivityFilter = ActivityFilter.ALL,
    val highlight: List<String> = emptyList(),
    val needsCategory: Int = 0,
)

class ActivityViewModel(private val c: AppContainer, startFilter: ActivityFilter, highlight: List<String>) : ViewModel() {
    private val filter = MutableStateFlow(startFilter)
    private val focus = MutableStateFlow(highlight)
    private val messages = Channel<String>(Channel.BUFFERED)
    val events = messages.receiveAsFlow()
    val zone: ZoneId = c.clock.zone

    val state: StateFlow<ActivityUiState> = combine(c.ledger.transactions, filter, focus, c.ledger.sync) { t, f, h, s ->
        val loaded = t.isNotEmpty() || s.lastSuccess != null || s.lastFailure != null
        val shown = when {
            h.isNotEmpty() -> t.filter { it.id in h }
            f == ActivityFilter.NEEDS_CATEGORY -> t.filter { it.category == Category.OTHER }
            else -> t
        }
        ActivityUiState(if (loaded) shown else null, f, h, t.count { it.category == Category.OTHER })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ActivityUiState())

    fun setFilter(f: ActivityFilter) { focus.value = emptyList(); filter.value = f }

    fun setCategory(t: Transaction, category: Category) {
        viewModelScope.launch {
            c.ledger.setCategory(t.merchant, category)
            messages.send("${InsightEngine.displayMerchant(t.merchant)} is ${category.label} from now on.")
        }
    }
}

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ActivityScreen(state: ActivityUiState, zone: ZoneId, onFilter: (ActivityFilter) -> Unit, onCategory: (Transaction, Category) -> Unit) {
    var editing by remember { mutableStateOf<Transaction?>(null) }
    val lines = state.lines
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(state.filter == ActivityFilter.ALL && state.highlight.isEmpty(), { onFilter(ActivityFilter.ALL) }, { Text("All") })
            FilterChip(
                state.filter == ActivityFilter.NEEDS_CATEGORY && state.highlight.isEmpty(),
                { onFilter(ActivityFilter.NEEDS_CATEGORY) },
                { Text("Needs a category (${state.needsCategory})") },
            )
        }
        when {
            lines == null -> FullScreenLoading("Loading payments…")
            lines.isEmpty() -> FullScreenMessage(
                if (state.filter == ActivityFilter.NEEDS_CATEGORY) "All sorted" else "No payments yet",
                if (state.filter == ActivityFilter.NEEDS_CATEGORY) "Every payment has a category." else "Card payments will appear here.",
            )
            else -> LazyColumn(contentPadding = PaddingValues(bottom = 16.dp), modifier = Modifier.testTag("activity-list")) {
                if (state.highlight.isNotEmpty()) {
                    item {
                        Text(
                            "These look like the same payment twice. Check with the merchant before you dispute.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                val byDay = lines.groupBy { it.postedAt.atZone(zone).toLocalDate() }
                byDay.forEach { (day, dayLines) ->
                    item(key = "h-$day") {
                        Text(
                            day.format(dayFmt), style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
                        )
                    }
                    items(dayLines, key = { it.id }) { t -> TransactionRow(t) { editing = t } }
                }
            }
        }
    }
    editing?.let { t ->
        // Fully open: the sheet is short, and a half-open one would hide the choices below the fold.
        ModalBottomSheet(onDismissRequest = { editing = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
                Text("What is ${InsightEngine.displayMerchant(t.merchant)}?", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Applies to every payment there, now and later.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Category.entries.filter { it != Category.OTHER }.forEach { c ->
                        FilterChip(t.category == c, { onCategory(t, c); editing = null }, { Text(c.label) }, Modifier.testTag("category-${c.name}"))
                    }
                }
                TextButton(onClick = { editing = null }, modifier = Modifier.align(Alignment.End)) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun TransactionRow(t: Transaction, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "Change category", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(InsightEngine.displayMerchant(t.merchant), style = MaterialTheme.typography.bodyLarge)
            Text(
                categoryLabel(t),
                style = MaterialTheme.typography.bodySmall,
                color = if (t.category == Category.OTHER) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            formatWon(t.amountWon, signed = true),
            style = MaterialTheme.typography.bodyLarge,
            color = if (t.amountWon > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
    HorizontalDivider(Modifier.padding(start = 16.dp))
}

/** Says where a category came from, so a model guess never reads as a fact. */
fun categoryLabel(t: Transaction): String = when (t.source) {
    CategorySource.USER -> "${t.category.label} · set by you"
    CategorySource.KNOWN_MERCHANT -> t.category.label
    CategorySource.MODEL -> "${t.category.label} · suggested (${(t.confidence * 100).toInt()}% sure)"
    CategorySource.NONE -> "Needs a category · tap to choose"
}
