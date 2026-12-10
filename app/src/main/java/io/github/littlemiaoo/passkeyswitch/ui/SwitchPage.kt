package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.ConnectionState
import io.github.littlemiaoo.passkeyswitch.core.OperationResult
import io.github.littlemiaoo.passkeyswitch.core.SettingValue
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class SwitchActions(
    val onSelect: (ComponentId) -> Unit,
    val onSwitch: () -> Unit,
    val onRecheck: () -> Unit,
    val onReadCurrent: () -> Unit,
    val onGoConnect: () -> Unit,
    // 为 null 时隐藏系统设置入口
    val onOpenCredentialSettings: (() -> Unit)?,
    val onOpenAutofillSettings: () -> Unit,
)

@Composable
fun SwitchPage(state: MainUiState, actions: SwitchActions, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CurrentSettings(state, actions)
        HorizontalDivider()
        ProviderList(state, actions.onSelect)

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = actions.onSwitch, enabled = state.selected != null && !state.busy) {
                Text(stringResource(R.string.action_switch))
            }
            if (state.busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
        }

        val unset = stringResource(R.string.value_unset)
        ResultCard(
            state = state,
            nameOf = { flat -> displayNameOf(state, flat) ?: unset },
            onRecheck = actions.onRecheck,
            onOpenAutofillSettings = actions.onOpenAutofillSettings,
            onGoConnect = actions.onGoConnect,
        )

        // 恢复会写三项（含密码填充），没有预览确认前不开放
        Column {
            if (showRecheckEntry(state)) {
                TextButton(onClick = actions.onRecheck, enabled = !state.busy) {
                    Text(stringResource(R.string.action_recheck))
                }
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

/** 「无法核对」的结果卡片已带同一个按钮时不重复显示。 */
internal fun showRecheckEntry(state: MainUiState): Boolean =
    state.hasPendingCheck && state.result !is OperationResult.Unverifiable && state.result !is OperationResult.Mismatch

@Composable
private fun CurrentSettings(state: MainUiState, actions: SwitchActions) {
    val current = state.current
    if (current == null) {
        when (state.connection) {
            is ConnectionState.Connecting -> CompactConnectionStatus(state.connection)
            ConnectionState.Disconnected -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.connect_first_hint))
                FilledTonalButton(onClick = actions.onGoConnect) { Text(stringResource(R.string.action_go_connect)) }
            }
            is ConnectionState.Connected -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.current_primary, stringResource(R.string.current_unknown)))
                TextButton(onClick = actions.onReadCurrent, enabled = !state.busy) {
                    Text(stringResource(R.string.read_current))
                }
            }
        }
        return
    }
    val unset = stringResource(R.string.value_unset)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val name = displayNameOf(state, (current.primary as? SettingValue.Present)?.raw) ?: unset
            Text(stringResource(R.string.current_primary, name), Modifier.weight(1f))
            TextButton(onClick = actions.onReadCurrent, enabled = !state.busy) {
                Text(stringResource(R.string.action_refresh))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.current_autofill, state.currentAutofillLabel ?: unset), Modifier.weight(1f))
            TextButton(onClick = actions.onOpenAutofillSettings) {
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
