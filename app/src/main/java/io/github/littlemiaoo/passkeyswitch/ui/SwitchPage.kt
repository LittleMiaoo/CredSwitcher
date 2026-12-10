package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.ConnectionState
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey
import io.github.littlemiaoo.passkeyswitch.core.PasskeySupport
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.SettingValue
import io.github.littlemiaoo.passkeyswitch.core.components
import io.github.littlemiaoo.passkeyswitch.core.tokens
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class SwitchActions(
    val onPasskeyChosen: (ComponentId) -> Unit,
    val onAutofillChosen: (ComponentId) -> Unit,
    val onUnifyChosen: (passkey: ComponentId, autofill: ComponentId) -> Unit,
    val onUndo: () -> Unit,
    val onRestore: () -> Unit,
    val onRestoreConfirmed: () -> Unit,
    val onRestoreDismissed: () -> Unit,
    val onRevertPending: () -> Unit,
    val onAcceptPending: () -> Unit,
    // 仅用于缺少操作前快照的恢复记录
    val onRedoRestore: () -> Unit,
    val onRecheck: () -> Unit,
    val onReadCurrent: () -> Unit,
    val onGoConnect: () -> Unit,
    val onOpenSystemSettings: () -> Unit,
)

@Composable
fun SwitchPage(state: MainUiState, actions: SwitchActions, modifier: Modifier = Modifier) {
    val names = rememberSettingNames(state)
    var sheet by rememberSaveable { mutableStateOf<SwitchSheet?>(null) }
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 固定占位高度避免页面跳动
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp),
        ) {
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        CurrentCard(state, names, actions)
        ResultBar(state, names, actions)
        HorizontalDivider()
        PickRows(state, names, onOpen = { sheet = it })
        HorizontalDivider()
        Entries(state, actions, onOpenUnify = { sheet = SwitchSheet.UNIFY })
    }
    sheet?.let { ChoiceSheet(it, state, actions, onClose = { sheet = null }) }
    state.restorePreview?.let { preview ->
        RestoreDialog(
            preview = preview,
            changed = state.restorePreviewChanged,
            busy = state.busy,
            names = names,
            onConfirm = actions.onRestoreConfirmed,
            onDismiss = actions.onRestoreDismissed,
        )
    }
}

@Composable
private fun CurrentCard(state: MainUiState, names: SettingNames, actions: SwitchActions) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val current = state.current
            if (current == null) {
                NotReadYet(state, actions)
                return@Column
            }
            val primary = current.primary.components().singleOrNull()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (primary != null) AppIcon(primary.packageName)
                Text(
                    names.primary(current.primary),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                // 不在已安装列表里的组件标「未知」
                if (primary != null) {
                    PasskeyTag(state.providers.firstOrNull { it.component == primary }?.passkey ?: PasskeySupport.UNKNOWN)
                }
            }
            Text(stringResource(R.string.current_autofill, names.autofill(current.autofill)))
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
}

@Composable
private fun NotReadYet(state: MainUiState, actions: SwitchActions) {
    when (state.connection) {
        // 冷启动时可能正在静默连接，连不上再提示去连接
        is ConnectionState.Connecting -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.status_connecting))
        }
        ConnectionState.Disconnected -> {
            Text(stringResource(R.string.connect_first_hint))
            FilledTonalButton(onClick = actions.onGoConnect) { Text(stringResource(R.string.action_go_connect)) }
        }
        is ConnectionState.Connected -> if (state.busy) {
            Text(stringResource(R.string.verify_reading))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.current_unknown), Modifier.weight(1f))
                TextButton(onClick = actions.onReadCurrent) { Text(stringResource(R.string.read_current)) }
            }
        }
    }
}

@Composable
private fun PickRows(state: MainUiState, names: SettingNames, onOpen: (SwitchSheet) -> Unit) {
    val enabled = canPick(state)
    val current = state.current
    val notRead = stringResource(R.string.current_unknown)
    Column {
        PickRow(
            label = stringResource(R.string.label_passkey),
            value = current?.let { names.primary(it.primary) } ?: notRead,
            enabled = enabled,
            onClick = { onOpen(SwitchSheet.PASSKEY) },
        )
        PickRow(
            label = stringResource(R.string.label_autofill),
            value = current?.let { names.autofill(it.autofill) } ?: notRead,
            enabled = enabled,
            onClick = { onOpen(SwitchSheet.AUTOFILL) },
        )
    }
}

@Composable
private fun PickRow(label: String, value: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 14.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(
            value,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Entries(state: MainUiState, actions: SwitchActions, onOpenUnify: () -> Unit) {
    val existing = canUseExisting(state)
    Column {
        EntryRow(stringResource(R.string.entry_unify), enabled = canPick(state), onClick = onOpenUnify)
        if (showUndoEntry(state)) {
            EntryRow(stringResource(R.string.entry_undo), enabled = existing, onClick = actions.onUndo)
        }
        if (showRecheckEntry(state)) {
            EntryRow(stringResource(R.string.action_recheck), enabled = !state.busy, onClick = actions.onRecheck)
        }
        EntryRow(stringResource(R.string.entry_restore), enabled = existing, onClick = actions.onRestore)
        EntryRow(stringResource(R.string.entry_open_system_settings), enabled = true, onClick = actions.onOpenSystemSettings)
    }
}

@Composable
private fun EntryRow(text: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 14.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

internal const val DISABLED_ALPHA = 0.38f

/** 将设置原始值转换为界面显示名称；未设置或空串返回「未设置」。 */
class SettingNames(
    private val providers: List<ProviderEntry>,
    private val autofillServices: List<ProviderEntry>,
    private val unset: String,
) {
    fun primary(value: SettingValue): String = displayNameOf(providers, value) ?: unset

    fun autofill(value: SettingValue): String = displayNameOf(autofillServices, value) ?: unset

    fun enabled(value: SettingValue): String = value.tokens()
        .mapNotNull { displayNameOf(providers, SettingValue.Present(it)) }
        .joinToString("、")
        .ifEmpty { unset }

    fun of(key: CredentialKey, value: SettingValue): String = when (key) {
        CredentialKey.ENABLED -> enabled(value)
        CredentialKey.PRIMARY -> primary(value)
        CredentialKey.AUTOFILL -> autofill(value)
    }
}

@Composable
fun rememberSettingNames(state: MainUiState): SettingNames {
    val unset = stringResource(R.string.value_unset)
    return remember(state.providers, state.autofillServices, unset) {
        SettingNames(state.providers, state.autofillServices, unset)
    }
}

@Composable
internal fun keyLabel(key: CredentialKey): String = stringResource(
    when (key) {
        CredentialKey.ENABLED -> R.string.key_enabled
        CredentialKey.PRIMARY -> R.string.key_primary
        CredentialKey.AUTOFILL -> R.string.label_autofill
    },
)
