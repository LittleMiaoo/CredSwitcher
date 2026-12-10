package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.DebugMenuItem
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.OperationResult
import io.github.littlemiaoo.passkeyswitch.core.SettingValue
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MainActions(
    val onSelect: (ComponentId) -> Unit,
    val onSwitch: () -> Unit,
    val onRestore: () -> Unit,
    val onRecheck: () -> Unit,
    val onReadCurrent: () -> Unit,
    val onCopyDiagnostics: () -> Unit,
    // 为 null 时隐藏「反馈问题」入口
    val onFeedback: (() -> Unit)?,
    // 为 null 时隐藏系统设置入口
    val onOpenCredentialSettings: (() -> Unit)?,
    val onOpenAutofillSettings: () -> Unit,
    val onOpenDeveloperSettings: () -> Unit,
)

@Composable
fun MainScreen(
    state: MainUiState,
    actions: MainActions,
    snackbar: SnackbarHostState,
    debugMenu: List<DebugMenuItem> = emptyList(),
    guide: @Composable () -> Unit = {},
) {
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Title(debugMenu)
            CurrentSettings(state, actions.onReadCurrent, actions.onOpenAutofillSettings)
            HorizontalDivider()
            ProviderList(state, actions.onSelect)

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = actions.onSwitch, enabled = state.selected != null && !state.busy) {
                    Text(stringResource(R.string.action_switch))
                }
                if (state.busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            }

            guide()

            val unset = stringResource(R.string.value_unset)
            ResultCard(
                state = state,
                nameOf = { flat -> displayNameOf(state, flat) ?: unset },
                onRecheck = actions.onRecheck,
                onOpenAutofillSettings = actions.onOpenAutofillSettings,
                onOpenDeveloperSettings = actions.onOpenDeveloperSettings,
            )

            Column {
                TextButton(onClick = actions.onRestore, enabled = !state.busy) {
                    Text(stringResource(R.string.action_restore))
                }
                if (showRecheckEntry(state)) {
                    TextButton(onClick = actions.onRecheck, enabled = !state.busy) {
                        Text(stringResource(R.string.action_recheck))
                    }
                }
                TextButton(onClick = actions.onCopyDiagnostics) {
                    Text(stringResource(R.string.action_copy_diagnostics))
                }
                actions.onFeedback?.let { onFeedback ->
                    TextButton(onClick = onFeedback) { Text(stringResource(R.string.action_feedback)) }
                }
                actions.onOpenCredentialSettings?.let { open ->
                    TextButton(onClick = open) { Text(stringResource(R.string.system_settings_entry)) }
                    Text(
                        stringResource(R.string.system_settings_note),
                        Modifier.padding(horizontal = 12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// debugMenu 只在 debug 构建非空，长按标题弹出
@Composable
private fun Title(debugMenu: List<DebugMenuItem>) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Text(
            stringResource(R.string.main_title),
            if (debugMenu.isEmpty()) Modifier else Modifier.combinedClickable(onLongClick = { expanded = true }, onClick = {}),
            style = MaterialTheme.typography.headlineSmall,
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            debugMenu.forEach { item ->
                DropdownMenuItem(
                    text = { Text(item.label) },
                    onClick = {
                        item.onClick()
                        expanded = false
                    },
                )
            }
        }
    }
}

/** 「无法核对」的结果卡片已带同一个按钮时不重复显示。 */
internal fun showRecheckEntry(state: MainUiState): Boolean =
    state.hasPendingCheck && state.result !is OperationResult.Unverifiable

@Composable
private fun CurrentSettings(state: MainUiState, onReadCurrent: () -> Unit, onOpenAutofillSettings: () -> Unit) {
    val current = state.current
    if (current == null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.current_primary, stringResource(R.string.current_unknown)))
            TextButton(onClick = onReadCurrent, enabled = !state.busy) {
                Text(stringResource(R.string.read_current))
            }
        }
        return
    }
    val unset = stringResource(R.string.value_unset)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val name = displayNameOf(state, (current.primary as? SettingValue.Present)?.raw) ?: unset
            Text(stringResource(R.string.current_primary, name), Modifier.weight(1f))
            TextButton(onClick = onReadCurrent, enabled = !state.busy) {
                Text(stringResource(R.string.action_refresh))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.current_autofill, state.currentAutofillLabel ?: unset), Modifier.weight(1f))
            TextButton(onClick = onOpenAutofillSettings) {
                Text(stringResource(R.string.action_open_system_settings))
            }
        }
        state.currentReadAtMillis?.let { at ->
            val time = remember(at) {
                DateTimeFormatter.ofPattern("HH:mm:ss").format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
            }
            Text(
                stringResource(R.string.current_read_at, time),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProviderList(state: MainUiState, onSelect: (ComponentId) -> Unit) {
    Text(stringResource(R.string.choose_manager), style = MaterialTheme.typography.titleMedium)
    if (state.providers.none { !it.isSystem }) {
        Text(stringResource(R.string.no_third_party_provider), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Column(Modifier.selectableGroup()) {
        state.providers.forEach { entry ->
            val selected = entry.component == state.selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(entry.component) })
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RadioButton(selected = selected, onClick = null)
                Column {
                    Text(entry.displayName)
                    if (entry.isSystem) {
                        Text(
                            stringResource(R.string.provider_system_tag),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** 认不出来时退回包名；空值返回 null。 */
internal fun displayNameOf(state: MainUiState, flat: String?): String? {
    if (flat.isNullOrEmpty()) return null
    val component = ComponentId.parse(flat) ?: return flat
    return state.providers.firstOrNull { it.component == component }?.displayName ?: component.packageName
}
