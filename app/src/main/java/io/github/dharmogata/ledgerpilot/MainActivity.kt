package io.github.dharmogata.ledgerpilot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.dharmogata.ledgerpilot.ui.LedgerPilotNav
import io.github.dharmogata.ledgerpilot.ui.theme.LedgerPilotTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Deep links (ledgerpilot://policy/{id}) from reminders are handled by the NavHost.
        setContent { LedgerPilotTheme { LedgerPilotNav() } }
    }
}
