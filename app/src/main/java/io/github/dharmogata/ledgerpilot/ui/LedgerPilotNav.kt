package io.github.dharmogata.ledgerpilot.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navDeepLink
import androidx.navigation.toRoute
import io.github.dharmogata.ledgerpilot.AppContainer
import io.github.dharmogata.ledgerpilot.LedgerPilotApp
import io.github.dharmogata.ledgerpilot.R
import io.github.dharmogata.ledgerpilot.agent.InsightAction
import io.github.dharmogata.ledgerpilot.ui.activity.ActivityFilter
import io.github.dharmogata.ledgerpilot.ui.activity.ActivityScreen
import io.github.dharmogata.ledgerpilot.ui.activity.ActivityViewModel
import io.github.dharmogata.ledgerpilot.ui.agent.AgentScreen
import io.github.dharmogata.ledgerpilot.ui.agent.AgentViewModel
import io.github.dharmogata.ledgerpilot.ui.claim.ClaimScreen
import io.github.dharmogata.ledgerpilot.ui.claim.ClaimViewModel
import io.github.dharmogata.ledgerpilot.ui.policies.PoliciesScreen
import io.github.dharmogata.ledgerpilot.ui.policies.PoliciesViewModel
import io.github.dharmogata.ledgerpilot.ui.policies.PolicyDetailScreen
import io.github.dharmogata.ledgerpilot.ui.policies.PolicyDetailViewModel
import io.github.dharmogata.ledgerpilot.ui.settings.SettingsScreen
import io.github.dharmogata.ledgerpilot.ui.settings.SettingsViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import java.time.LocalDate

@Serializable data object AgentRoute
@Serializable data object PoliciesRoute
@Serializable data class ActivityRoute(val needsCategory: Boolean = false, val highlight: String = "")
@Serializable data object SettingsRoute
@Serializable data class PolicyRoute(val id: String)
@Serializable data class ClaimRoute(val policyId: String = "", val draftId: Long = -1)

private data class Tab(val route: Any, val label: String, val icon: Int, val matches: (androidx.navigation.NavDestination) -> Boolean)

private val tabs = listOf(
    Tab(AgentRoute, "Agent", R.drawable.ic_tab_agent) { it.hasRoute<AgentRoute>() },
    Tab(PoliciesRoute, "Policies", R.drawable.ic_tab_policies) { it.hasRoute<PoliciesRoute>() },
    Tab(ActivityRoute(), "Activity", R.drawable.ic_tab_activity) { it.hasRoute<ActivityRoute>() },
    Tab(SettingsRoute, "Settings", R.drawable.ic_tab_settings) { it.hasRoute<SettingsRoute>() },
)

@Composable
private fun container(): AppContainer = (LocalContext.current.applicationContext as LedgerPilotApp).container

@Composable
private fun SnackbarEvents(events: Flow<String>, host: SnackbarHostState) {
    LaunchedEffect(events) { events.collect { host.showSnackbar(it) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerPilotNav(nav: NavHostController = rememberNavController()) {
    val c = container()
    val snackbar = remember { SnackbarHostState() }
    val entry by nav.currentBackStackEntryAsState()
    val dest = entry?.destination
    val currentTab = tabs.firstOrNull { t -> dest != null && t.matches(dest) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when {
                            currentTab != null -> if (currentTab.route == AgentRoute) "LedgerPilot" else currentTab.label
                            dest?.hasRoute<ClaimRoute>() == true -> "New claim"
                            else -> "Policy"
                        },
                    )
                },
                navigationIcon = {
                    if (currentTab == null && dest != null) {
                        IconButton(onClick = { nav.navigateUp() }) {
                            Icon(ImageVector.vectorResource(R.drawable.ic_back), contentDescription = "Back")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (currentTab != null) {
                NavigationBar {
                    tabs.forEach { t ->
                        NavigationBarItem(
                            selected = t == currentTab,
                            onClick = {
                                nav.navigate(t.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(ImageVector.vectorResource(t.icon), contentDescription = null) },
                            label = { Text(t.label) },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        NavHost(nav, startDestination = AgentRoute, modifier = Modifier.padding(padding)) {
            composable<AgentRoute> {
                val vm = viewModel { AgentViewModel(c) }
                val state by vm.state.collectAsStateWithLifecycle()
                val policies by c.ledger.policies.collectAsStateWithLifecycle(emptyList())
                SnackbarEvents(vm.events, snackbar)
                AgentScreen(
                    state, c.clock, policies,
                    onRefresh = vm::refresh,
                    onDismiss = vm::dismiss,
                    onRenew = vm::renew,
                    onNavigate = { a ->
                        when (a) {
                            is InsightAction.OpenPolicy -> nav.navigate(PolicyRoute(a.policyId))
                            is InsightAction.ResumeClaim -> nav.navigate(ClaimRoute(draftId = a.draftId))
                            is InsightAction.ReviewTransactions -> nav.navigate(ActivityRoute(highlight = a.ids.joinToString(",")))
                            InsightAction.CategorizeTransactions -> nav.navigate(ActivityRoute(needsCategory = true))
                            is InsightAction.Renew, is InsightAction.RetryRenewal -> Unit // handled with a confirmation on the card
                        }
                    },
                )
            }
            composable<PoliciesRoute> {
                val vm = viewModel { PoliciesViewModel(c) }
                val state by vm.state.collectAsStateWithLifecycle()
                PoliciesScreen(state, c.clock, vm::refresh) { nav.navigate(PolicyRoute(it)) }
            }
            composable<PolicyRoute>(deepLinks = listOf(navDeepLink<PolicyRoute>(basePath = "ledgerpilot://policy"))) { e ->
                val id = e.toRoute<PolicyRoute>().id
                val vm = viewModel(key = "policy-$id") { PolicyDetailViewModel(c, id) }
                val state by vm.state.collectAsStateWithLifecycle()
                SnackbarEvents(vm.events, snackbar)
                PolicyDetailScreen(state, vm::renew) { nav.navigate(ClaimRoute(policyId = it)) }
            }
            composable<ActivityRoute> { e ->
                val r = e.toRoute<ActivityRoute>()
                val vm = viewModel {
                    ActivityViewModel(c, if (r.needsCategory) ActivityFilter.NEEDS_CATEGORY else ActivityFilter.ALL, r.highlight.split(',').filter { it.isNotBlank() })
                }
                val state by vm.state.collectAsStateWithLifecycle()
                SnackbarEvents(vm.events, snackbar)
                ActivityScreen(state, vm.zone, vm::setFilter, vm::setCategory)
            }
            composable<ClaimRoute> { e ->
                val r = e.toRoute<ClaimRoute>()
                val vm = viewModel {
                    ClaimViewModel(c, createSavedStateHandle(), r.policyId.ifBlank { null }, r.draftId.takeIf { it > 0 })
                }
                val state by vm.state.collectAsStateWithLifecycle()
                val policies by vm.policies.collectAsStateWithLifecycle()
                ClaimScreen(state, policies, LocalDate.now(c.clock), vm, onClose = { nav.popBackStack() })
            }
            composable<SettingsRoute> {
                val vm = viewModel { SettingsViewModel(c) }
                val state by vm.state.collectAsStateWithLifecycle()
                SettingsScreen(state, vm::setMode, vm::setReminders, vm::remindNow)
            }
        }
    }
}
