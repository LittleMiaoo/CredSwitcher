package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.DebugMenuItem
import io.github.littlemiaoo.passkeyswitch.R

class MainActions(
    val onSelectTab: (Tab) -> Unit,
    val onRefresh: () -> Unit,
    val onSettings: () -> Unit,
    val onCopyDiagnostics: () -> Unit,
    // 为 null 时隐藏「反馈问题」入口
    val onFeedback: (() -> Unit)?,
)

@Composable
fun MainScreen(
    state: MainUiState,
    actions: MainActions,
    snackbar: SnackbarHostState,
    debugMenu: List<DebugMenuItem>,
    connectPage: @Composable (Modifier) -> Unit,
    switchPage: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { ExpressiveTopHeader(state, actions, debugMenu) },
        bottomBar = { BottomNavigation(state.tab, actions.onSelectTab) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val pageModifier = Modifier.padding(padding)
        when (state.tab) {
            Tab.CONNECT -> connectPage(pageModifier)
            Tab.SWITCH -> switchPage(pageModifier)
        }
    }
}

@Composable
private fun ExpressiveTopHeader(state: MainUiState, actions: MainActions, debugMenu: List<DebugMenuItem>) {
    var menuOpen by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                CompactConnectionStatus(state.connection)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showRefreshAction(state)) {
                        IconButton(onClick = actions.onRefresh, enabled = !state.busy) {
                            Icon(
                                painterResource(R.drawable.ic_refresh),
                                contentDescription = stringResource(R.string.action_refresh),
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(
                                painterResource(R.drawable.ic_more),
                                contentDescription = stringResource(R.string.action_more),
                            )
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.settings_title)) },
                                onClick = {
                                    menuOpen = false
                                    actions.onSettings()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_copy_diagnostics)) },
                                onClick = {
                                    menuOpen = false
                                    actions.onCopyDiagnostics()
                                },
                            )
                            actions.onFeedback?.let { onFeedback ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_feedback)) },
                                    onClick = {
                                        menuOpen = false
                                        onFeedback()
                                    },
                                )
                            }
                            debugMenu.forEach { item ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(item.label), style = MaterialTheme.typography.bodySmall) },
                                    onClick = {
                                        menuOpen = false
                                        item.onClick()
                                    },
                                )
                            }
                        }
                    }
                }
            }
            Text(
                text = stringResource(R.string.main_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(end = 8.dp, bottom = 2.dp),
            )
        }
    }
}

@Composable
private fun BottomNavigation(tab: Tab, onSelectTab: (Tab) -> Unit) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
    ) {
        NavigationBarItem(
            selected = tab == Tab.CONNECT,
            onClick = { onSelectTab(Tab.CONNECT) },
            icon = { Icon(painterResource(R.drawable.ic_link), contentDescription = null) },
            label = { Text(stringResource(R.string.tab_connect)) },
        )
        NavigationBarItem(
            selected = tab == Tab.SWITCH,
            onClick = { onSelectTab(Tab.SWITCH) },
            icon = { Icon(painterResource(R.drawable.ic_swap), contentDescription = null) },
            label = { Text(stringResource(R.string.tab_switch)) },
        )
    }
}
