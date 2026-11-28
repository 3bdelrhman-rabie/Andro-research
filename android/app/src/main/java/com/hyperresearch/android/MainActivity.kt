package com.hyperresearch.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hyperresearch.android.ui.HyperresearchViewModel
import com.hyperresearch.android.ui.screens.DashboardScreen
import com.hyperresearch.android.ui.screens.SettingsScreen
import com.hyperresearch.android.ui.screens.VaultExplorerScreen
import com.hyperresearch.android.ui.theme.HyperresearchTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF0D1117.toInt()),
            navigationBarStyle = SystemBarStyle.dark(0xFF161B22.toInt())
        )
        setContent {
            HyperresearchTheme(darkTheme = true) {
                HyperresearchRoot()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HyperresearchRoot(vm: HyperresearchViewModel = viewModel()) {
    var currentTab by remember { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by vm.settings.collectAsState()
    val mcpStatus by vm.mcpStatus.collectAsState()
    val mcpLogs by vm.mcpLogs.collectAsState()
    val investigations by vm.investigations.collectAsState()
    val selectedId by vm.selectedInvestigationId.collectAsState()
    val steps by vm.selectedSteps.collectAsState()
    val sources by vm.selectedSources.collectAsState()
    val claims by vm.selectedClaims.collectAsState()
    val quotes by vm.selectedQuotes.collectAsState()
    val contradictions by vm.selectedContradictions.collectAsState()
    val report by vm.selectedReport.collectAsState()
    val notes by vm.allNotes.collectAsState()
    val hubs by vm.vaultHubs.collectAsState()
    val backlinksMap by vm.noteBacklinksMap.collectAsState()
    val lintIssues by vm.vaultLintIssues.collectAsState()
    val banner by vm.statusBanner.collectAsState()

    LaunchedEffect(banner) {
        if (!banner.isNullOrBlank()) {
            snackbarHostState.showSnackbar(banner!!)
            vm.dismissBanner()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = when (currentTab) {
                                0 -> "Hyperresearch"
                                1 -> "Vault Explorer"
                                else -> "Settings"
                            },
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    )
                )
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Column {
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp
                ) {
                    val navColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    NavigationBarItem(
                        selected = currentTab == 0,
                        onClick = { currentTab = 0 },
                        icon = { Icon(Icons.Default.Explore, contentDescription = "Dashboard") },
                        label = { Text("Dashboard", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = navColors
                    )
                    NavigationBarItem(
                        selected = currentTab == 1,
                        onClick = { currentTab = 1 },
                        icon = { Icon(Icons.Default.FolderCopy, contentDescription = "Vault") },
                        label = { Text("Vault", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = navColors
                    )
                    NavigationBarItem(
                        selected = currentTab == 2,
                        onClick = { currentTab = 2 },
                        icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                        label = { Text("Settings", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = navColors
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentTab) {
                0 -> DashboardScreen(
                    mcpStatus = mcpStatus,
                    mcpLogs = mcpLogs,
                    investigations = investigations,
                    selectedSteps = steps,
                    configuredPort = settings.mcpPort,
                    onStartResearch = vm::startResearch,
                    onSelectInvestigation = vm::selectInvestigation,
                    onToggleMcpServer = vm::toggleMcpServer,
                    onCopyMcpSseConfig = vm::copyMcpSseConfig,
                    onClearMcpLogs = vm::clearMcpLogs
                )

                1 -> VaultExplorerScreen(
                    investigations = investigations,
                    selectedInvestigationId = selectedId,
                    report = report,
                    sources = sources,
                    claims = claims,
                    quotes = quotes,
                    contradictions = contradictions,
                    notes = notes,
                    hubs = hubs,
                    noteBacklinksMap = backlinksMap,
                    lintIssues = lintIssues,
                    onSelectInvestigation = vm::selectInvestigation,
                    onExportMarkdown = vm::exportSelectedMarkdown
                )

                else -> SettingsScreen(
                    settings = settings,
                    onSaveSettings = vm::saveSettings
                )
            }
        }
    }
}

