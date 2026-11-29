package com.usages.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.usages.app.feature.dashboard.DashboardScreen
import com.usages.app.feature.nodes.NodesScreen
import com.usages.app.feature.settings.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                UsagesRootApp()
            }
        }
    }
}

@Composable
private fun UsagesRootApp(vm: MainViewModel = viewModel()) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val nodes by vm.nodes.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val isRefreshing by vm.isRefreshing.collectAsStateWithLifecycle()
    val nodeStatus by vm.nodeStatusMessage.collectAsStateWithLifecycle()
    val antigravityOAuthState by vm.antigravityOAuthState.collectAsStateWithLifecycle()

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Dashboard, contentDescription = "额度") },
                    label = { Text("额度") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Hub, contentDescription = "节点") },
                    label = { Text("节点") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "设置") },
                    label = { Text("设置") }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (selectedTab) {
                0 -> DashboardScreen(
                    accounts = accounts,
                    nodes = nodes,
                    isRefreshing = isRefreshing,
                    antigravityOAuthState = antigravityOAuthState,
                    onRefreshAll = { vm.refreshAll(force = false) },
                    onRefreshAccount = { vm.refreshAccount(it) },
                    onAddAccount = { type, label, cred, policy, endpoint ->
                        vm.addAccount(type, label, cred, policy, endpoint)
                    },
                    onDeleteAccount = { vm.deleteAccount(it) },
                    onStartAntigravityWebLogin = { policy, onOpenUrl ->
                        vm.startAntigravityWebLogin(policy, onOpenUrl)
                    },
                    onSubmitAntigravityManualCallback = { rawInput, policy ->
                        vm.submitAntigravityManualCallback(rawInput, policy)
                    },
                    onCancelAntigravityWebLogin = { vm.cancelAntigravityWebLogin() }
                )
                1 -> NodesScreen(
                    nodes = nodes,
                    libboxAvailable = vm.isLibboxAvailable,
                    statusMessage = nodeStatus,
                    onImportRawText = { vm.importNodesFromText(it) },
                    onImportSubscription = { url, viaNode -> vm.importSubscription(url, viaNode) },
                    onSetDefault = { vm.setDefaultNode(it) },
                    onTestLatency = { vm.testNodeLatency(it) },
                    onDeleteNode = { vm.deleteNode(it) }
                )
                else -> SettingsScreen(
                    settings = settings,
                    onUpdateSettings = { vm.updateSettings(it) }
                )
            }
        }
    }
}
