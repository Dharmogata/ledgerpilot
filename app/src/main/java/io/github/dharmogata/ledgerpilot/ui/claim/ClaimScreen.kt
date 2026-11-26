package io.github.dharmogata.ledgerpilot.ui.claim

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.dharmogata.ledgerpilot.domain.ClaimDraft
import io.github.dharmogata.ledgerpilot.domain.ClaimKind
import io.github.dharmogata.ledgerpilot.domain.Policy
import io.github.dharmogata.ledgerpilot.domain.formatWon
import io.github.dharmogata.ledgerpilot.ui.components.FullScreenLoading
import io.github.dharmogata.ledgerpilot.ui.components.ThousandsTransformation
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)
private val STEPS = listOf("What happened", "Details", "Review")

@Composable
fun ClaimScreen(
    state: ClaimUiState,
    policies: List<Policy>,
    today: LocalDate,
    vm: ClaimActions,
    onClose: () -> Unit,
) {
    val d = state.draft ?: return FullScreenLoading("Opening your claim…")
    BackHandler(enabled = !state.submitted && d.step > 0) { vm.back() }

    if (state.submitted) return Submitted(d, onClose)

    Column(Modifier.fillMaxSize().imePadding()) {
        LinearProgressIndicator(progress = { (d.step + 1) / 3f }, modifier = Modifier.fillMaxWidth())
        Text(
            "Step ${d.step + 1} of 3 · ${STEPS[d.step]}",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(16.dp),
        )
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (d.step) {
                0 -> StepWhat(d, state.errors, policies, today, vm)
                1 -> StepDetails(d, state.errors, vm)
                else -> StepReview(d, policies, state)
            }
            Text("Saved on this phone as you type.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (d.step > 0) OutlinedButton(onClick = { vm.back() }, enabled = !state.submitting, modifier = Modifier.weight(1f)) { Text("Back") }
            if (d.step < 2) {
                Button(onClick = { vm.next() }, modifier = Modifier.weight(1f).testTag("claim-next")) { Text("Next") }
            } else {
                Button(onClick = { vm.submit() }, enabled = !state.submitting, modifier = Modifier.weight(1f).testTag("claim-submit")) {
                    if (state.submitting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Send claim")
                }
            }
        }
    }
}

/** What the screen needs from the view model; an interface so previews and tests can supply their own. */
interface ClaimActions {
    fun setPolicy(id: String)
    fun setKind(kind: ClaimKind)
    fun setDate(date: LocalDate)
    fun setDescription(text: String)
    fun setAmount(text: String)
    fun next()
    fun back(): Boolean
    fun submit()
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun StepWhat(d: ClaimDraft, errors: Map<String, String>, policies: List<Policy>, today: LocalDate, vm: ClaimActions) {
    Text("Which policy?", style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        policies.forEach { p -> FilterChip(d.policyId == p.id, { vm.setPolicy(p.id) }, { Text(p.product) }) }
    }
    ErrorText(errors["policy"])

    Text("What happened?", style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ClaimKind.entries.forEach { k -> FilterChip(d.kind == k, { vm.setKind(k) }, { Text(k.label) }) }
    }
    ErrorText(errors["kind"])

    var picking by remember { mutableStateOf(false) }
    Text("When?", style = MaterialTheme.typography.titleSmall)
    OutlinedButton(onClick = { picking = true }, modifier = Modifier.testTag("claim-date")) {
        Text(d.incidentDate?.format(dateFmt) ?: "Choose a date")
    }
    ErrorText(errors["date"])
    if (picking) {
        val limit = today.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = (d.incidentDate ?: today).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= limit
            },
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    picker.selectedDateMillis?.let { vm.setDate(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    picking = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
        ) { DatePicker(picker) }
    }
}

@Composable
private fun StepDetails(d: ClaimDraft, errors: Map<String, String>, vm: ClaimActions) {
    OutlinedTextField(
        value = d.description,
        onValueChange = vm::setDescription,
        label = { Text("What happened, in your words") },
        supportingText = { Text(errors["description"] ?: "Where, what was damaged or lost, anyone else involved.") },
        isError = errors["description"] != null,
        minLines = 4,
        modifier = Modifier.fillMaxWidth().testTag("claim-description"),
    )
    OutlinedTextField(
        value = d.amountWon?.toString() ?: "",
        onValueChange = vm::setAmount,
        visualTransformation = ThousandsTransformation,
        label = { Text("Amount you're claiming (₩)") },
        supportingText = { Text(errors["amount"] ?: "An estimate is fine; the adjuster confirms it.") },
        isError = errors["amount"] != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth().testTag("claim-amount"),
    )
}

@Composable
private fun StepReview(d: ClaimDraft, policies: List<Policy>, state: ClaimUiState) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(policies.firstOrNull { it.id == d.policyId }?.product ?: "", style = MaterialTheme.typography.titleMedium)
            Text("${d.kind?.label} on ${d.incidentDate?.format(dateFmt)}")
            Text(d.description.trim())
            Text("Claiming ${d.amountWon?.let { formatWon(it) }}", style = MaterialTheme.typography.titleSmall)
        }
    }
    state.submitError?.let {
        Text(
            if (it.retryable) "${it.message} Your claim is saved; tap Send claim again." else it.message,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }.testTag("claim-error"),
        )
    }
}

@Composable
private fun Submitted(d: ClaimDraft, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Claim sent", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text("Reference ${d.reference}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("claim-reference"))
        Spacer(Modifier.height(8.dp))
        Text("An adjuster usually replies within two working days.", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onClose) { Text("Done") }
    }
}

@Composable
private fun ErrorText(message: String?) {
    if (message != null) {
        Text(
            message,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.semantics { error(message) },
        )
    }
}
