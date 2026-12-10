package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.github.littlemiaoo.passkeyswitch.DebugMenuItem
import io.github.littlemiaoo.passkeyswitch.R

class MainActions(
    val onSelectTab: (Tab) -> Unit,
    val onRefresh: () -> Unit,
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
        topBar = { TopBar(state, actions, debugMenu) },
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopBar(state: MainUiState, actions: MainActions, debugMenu: List<DebugMenuItem>) {
    var menuOpen by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            Column {
                Text(stringResource(R.string.main_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                CompactConnectionStatus(state.connection)
            }
        },
        actions = {
            IconButton(
                onClick = {
                    actions.onRefresh()
                    // 读到的值和结果都显示在切换页，在连接页点刷新时切过去，免得看不到结果
                    if (state.tab != Tab.SWITCH) actions.onSelectTab(Tab.SWITCH)
                },
                enabled = !state.busy,
            ) {
                Icon(painterResource(R.drawable.ic_refresh), contentDescription = stringResource(R.string.action_refresh))
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.action_more))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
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
                            text = { Text(item.label, style = MaterialTheme.typography.bodySmall) },
                            onClick = {
                                menuOpen = false
                                item.onClick()
                            },
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun BottomNavigation(tab: Tab, onSelectTab: (Tab) -> Unit) {
    NavigationBar {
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
