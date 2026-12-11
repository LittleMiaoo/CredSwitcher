package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.ConnectionState
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey
import io.github.littlemiaoo.passkeyswitch.core.CredentialSnapshot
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
    // 只取消首选，不动已启用列表
    val onPasskeyNoneChosen: () -> Unit,
    /** [enable] 启用、[disable] 停用的组件，至少一组非空。 */
    val onOtherProvidersSaved: (enable: Set<ComponentId>, disable: Set<ComponentId>) -> Unit,
    val onAutofillChosen: (ComponentId) -> Unit,
    // 删除密码填充设置项
    val onAutofillNoneChosen: () -> Unit,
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
    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = actions.onReadCurrent,
        modifier = modifier.fillMaxSize(),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 固定占位高度避免页面跳动；手动下拉刷新时只显示下拉转圈
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp),
            ) {
                if (state.busy && !state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            ReadAtLine(state)
            ResultBar(state, names, actions)
            val current = state.current
            if (current == null) {
                StatusCard(state, actions)
            } else {
                PasskeySection(
                    state,
                    current,
                    names,
                    onOpen = { sheet = SwitchSheet.PASSKEY },
                    onManageOthers = { sheet = SwitchSheet.OTHERS },
                )
                AutofillSection(state, current, names, onOpen = { sheet = SwitchSheet.AUTOFILL })
            }
            MoreGroup(state, actions, onUnify = { sheet = SwitchSheet.UNIFY })
        }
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
private fun ReadAtLine(state: MainUiState) {
    val at = state.currentReadAtMillis
    if (state.current == null || at == null) return
    val time = remember(at) {
        DateTimeFormatter.ofPattern("HH:mm:ss").format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
    }
    Text(
        stringResource(R.string.current_read_at, time),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun StatusCard(state: MainUiState, actions: SwitchActions) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.current_in_use),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            NotReadYet(state, actions)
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
            Text(stringResource(R.string.current_unknown))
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
private fun PasskeySection(
    state: MainUiState,
    current: CredentialSnapshot,
    names: SettingNames,
    onOpen: () -> Unit,
    onManageOthers: () -> Unit,
) {
    val component = current.primary.components().singleOrNull()
    val iconPackage = primaryPackageOf(current.primary)
    val other = otherEnabledCount(current, state.providers)
    Section(
        title = stringResource(R.string.label_passkey),
        subtitle = sectionSubtitle(state.providers.size, other),
        icon = { if (iconPackage != null) AppIcon(iconPackage) else IconBlock(R.drawable.ic_key) },
        name = names.primary(current.primary),
        packageLine = packageLineOf(state.providers, current.primary),
        tag = component?.let { c -> state.providers.firstOrNull { it.component == c }?.passkey ?: PasskeySupport.UNKNOWN },
        buttonText = stringResource(R.string.entry_change_passkey),
        enabled = canPick(state),
        onClick = onOpen,
        secondaryText = stringResource(R.string.entry_manage_others),
        onSecondary = onManageOthers,
    )
}

@Composable
private fun AutofillSection(state: MainUiState, current: CredentialSnapshot, names: SettingNames, onOpen: () -> Unit) {
    val follows = followsPasskeyProvider(current.autofill, state.credmanAutofill)
    val component = if (follows) null else current.autofill.components().singleOrNull()
    Section(
        title = stringResource(R.string.label_autofill),
        subtitle = sectionSubtitle(state.autofillServices.size, other = 0),
        icon = { if (component != null) AppIcon(component.packageName) else IconBlock(R.drawable.ic_password) },
        name = names.autofill(current.autofill),
        packageLine = if (follows) null else packageLineOf(state.autofillServices, current.autofill),
        tag = null,
        buttonText = stringResource(R.string.entry_change_autofill),
        enabled = canPick(state),
        onClick = onOpen,
    )
}

@Composable
private fun sectionSubtitle(installedCount: Int, other: Int): String {
    val installed = if (installedCount == 0) {
        stringResource(R.string.section_none_installed)
    } else {
        stringResource(R.string.section_installed_count, installedCount)
    }
    return if (other > 0) {
        stringResource(R.string.section_summary_join, installed, stringResource(R.string.section_other_enabled, other))
    } else {
        installed
    }
}

@Composable
private fun Section(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    name: String,
    packageLine: String?,
    tag: PasskeySupport?,
    buttonText: String,
    enabled: Boolean,
    onClick: () -> Unit,
    secondaryText: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    icon()
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.titleMedium)
                        if (packageLine != null) {
                            Text(
                                packageLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (tag != null) PasskeyTag(tag)
                }
                FilledTonalButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    Text(buttonText)
                }
                if (secondaryText != null && onSecondary != null) {
                    OutlinedButton(onClick = onSecondary, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                        Text(secondaryText)
                    }
                }
            }
        }
    }
}

@Composable
private fun MoreGroup(state: MainUiState, actions: SwitchActions, onUnify: () -> Unit) {
    val existing = canUseExisting(state)
    ActionGroup(
        buildList {
            add(
                ActionItem(
                    R.drawable.ic_link,
                    R.string.entry_unify,
                    R.string.entry_unify_desc,
                    enabled = canPick(state),
                    opensSheet = true,
                    onClick = onUnify,
                ),
            )
            if (showUndoEntry(state)) {
                add(ActionItem(R.drawable.ic_undo, R.string.entry_undo, R.string.entry_undo_desc, existing, onClick = actions.onUndo))
            }
            if (showRecheckEntry(state)) {
                add(
                    ActionItem(
                        R.drawable.ic_fact_check,
                        R.string.action_recheck,
                        R.string.entry_recheck_desc,
                        enabled = !state.busy,
                        onClick = actions.onRecheck,
                    ),
                )
            }
            add(ActionItem(R.drawable.ic_history, R.string.entry_restore, R.string.entry_restore_desc, existing, onClick = actions.onRestore))
            add(
                ActionItem(
                    R.drawable.ic_settings,
                    R.string.entry_open_system_settings,
                    R.string.entry_open_system_settings_desc,
                    enabled = true,
                    onClick = actions.onOpenSystemSettings,
                ),
            )
        },
    )
}

private class ActionItem(
    val icon: Int,
    val title: Int,
    val description: Int,
    val enabled: Boolean,
    val opensSheet: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
private fun ActionGroup(items: List<ActionItem>) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            items.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 72.dp, end = 16.dp))
                ActionRow(item)
            }
        }
    }
}

@Composable
private fun ActionRow(item: ActionItem) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = item.enabled, role = Role.Button, onClick = item.onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .alpha(if (item.enabled) 1f else DISABLED_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        IconBlock(item.icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(item.title), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(item.description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (item.opensSheet) {
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal const val DISABLED_ALPHA = 0.38f

/** 将设置原始值转换为界面显示名称；未设置或空串返回「无」，密码填充占位值返回「跟随通行密钥提供方」。 */
class SettingNames(
    private val providers: List<ProviderEntry>,
    private val autofillServices: List<ProviderEntry>,
    private val none: String,
    private val follow: String,
    private val credmanAutofill: ComponentId?,
) {
    fun primary(value: SettingValue): String = primaryNameOf(providers, value) ?: none

    fun autofill(value: SettingValue): String =
        if (followsPasskeyProvider(value, credmanAutofill)) {
            follow
        } else {
            displayNameOf(autofillServices, value) ?: none
        }

    fun enabled(value: SettingValue): String = value.tokens()
        .mapNotNull { displayNameOf(providers, SettingValue.Present(it)) }
        .joinToString("、")
        .ifEmpty { none }

    fun of(key: CredentialKey, value: SettingValue): String = when (key) {
        CredentialKey.ENABLED -> enabled(value)
        CredentialKey.PRIMARY -> primary(value)
        CredentialKey.AUTOFILL -> autofill(value)
    }
}

@Composable
fun rememberSettingNames(state: MainUiState): SettingNames {
    val none = stringResource(R.string.value_unset)
    val follow = stringResource(R.string.value_follow_passkey)
    return remember(state.providers, state.autofillServices, state.credmanAutofill, none, follow) {
        SettingNames(state.providers, state.autofillServices, none, follow, state.credmanAutofill)
    }
}

/** 返回对比两侧的显示名；若 [changed] 为真且两边显示名相同但原始值不同，则附带原始形式（如「无（未设置）」）。 */
@Composable
internal fun sideBySideNames(
    names: SettingNames,
    key: CredentialKey,
    old: SettingValue,
    new: SettingValue,
    changed: Boolean,
): Pair<String, String> {
    val oldName = names.of(key, old)
    val newName = names.of(key, new)
    val unset = stringResource(R.string.raw_unset)
    val empty = stringResource(R.string.raw_empty)
    return if (needsRawForm(changed, oldName, newName, old, new)) {
        stringResource(R.string.value_with_raw, oldName, rawFormOf(old, unset, empty)) to
            stringResource(R.string.value_with_raw, newName, rawFormOf(new, unset, empty))
    } else {
        oldName to newName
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
