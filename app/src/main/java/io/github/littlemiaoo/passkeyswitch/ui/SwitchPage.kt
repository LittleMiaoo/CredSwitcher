package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
    val onOpenDeveloperOptions: () -> Unit,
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
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 固定占位高度避免页面跳动；手动下拉刷新时只显示下拉转圈
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp),
            ) {
                if (state.busy && !state.refreshing) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(2.dp)),
                    )
                }
            }
            if (state.adbSecurityOff) AdbSecurityBanner(actions.onOpenDeveloperOptions)
            ResultBar(state, names, actions)
            val current = state.current
            if (current == null) {
                StatusCard(state, actions)
            } else {
                ServicesGroupCard(
                    state = state,
                    current = current,
                    names = names,
                    onRefresh = actions.onReadCurrent,
                    onOpenPasskey = { sheet = SwitchSheet.PASSKEY },
                    onManageOthers = { sheet = SwitchSheet.OTHERS },
                    onOpenAutofill = { sheet = SwitchSheet.AUTOFILL },
                )
            }
            MoreGroup(state, actions, onUnify = { sheet = SwitchSheet.UNIFY })
            Spacer(Modifier.height(4.dp))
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
private fun StatusCard(state: MainUiState, actions: SwitchActions) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (state.connection is ConnectionState.Connecting ||
                    (state.connection is ConnectionState.Connected && state.busy)
                ) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    }
                } else {
                    IconBlock(R.drawable.ic_info)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = stringResource(R.string.current_in_use),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    NotReadYetTitle(state)
                }
            }
            NotReadYetAction(state, actions)
        }
    }
}

@Composable
private fun NotReadYetTitle(state: MainUiState) {
    val text = when (state.connection) {
        is ConnectionState.Connecting -> stringResource(R.string.status_connecting)
        ConnectionState.Disconnected -> stringResource(R.string.current_unknown)
        is ConnectionState.Connected -> if (state.busy) {
            stringResource(R.string.verify_reading)
        } else {
            stringResource(R.string.current_unknown)
        }
    }
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    if (state.connection == ConnectionState.Disconnected) {
        Text(
            stringResource(R.string.connect_first_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NotReadYetAction(state: MainUiState, actions: SwitchActions) {
    when (state.connection) {
        ConnectionState.Disconnected -> Button(
            onClick = actions.onGoConnect,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.action_go_connect))
        }
        is ConnectionState.Connected -> if (!state.busy) {
            TextButton(onClick = actions.onReadCurrent) {
                Text(stringResource(R.string.read_current))
            }
        }
        is ConnectionState.Connecting -> Unit
    }
}

@Composable
private fun ServicesGroupCard(
    state: MainUiState,
    current: CredentialSnapshot,
    names: SettingNames,
    onRefresh: () -> Unit,
    onOpenPasskey: () -> Unit,
    onManageOthers: () -> Unit,
    onOpenAutofill: () -> Unit,
) {
    val pickEnabled = canPick(state)
    val passkeyComponent = current.primary.components().singleOrNull()
    val passkeyIconPkg = primaryPackageOf(current.primary)
    val passkeyTag = passkeyComponent?.let { c ->
        state.providers.firstOrNull { it.component == c }?.passkey ?: PasskeySupport.UNKNOWN
    }
    val othersCounts = manageOthersCounts(current, state.providers)

    val follows = followsPasskeyProvider(current.autofill, state.credmanAutofill)
    val autofillComponent = if (follows) null else current.autofill.components().singleOrNull()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.section_current_services),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { heading() },
                )
                state.currentReadAtMillis?.let { at ->
                    val time = remember(at) {
                        DateTimeFormatter.ofPattern("HH:mm:ss").format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
                    }
                    // 下拉手势在读屏模式下不好用：在读取时间上放一个看不见的「刷新」动作
                    val refreshLabel = stringResource(R.string.action_refresh)
                    Text(
                        text = stringResource(R.string.current_read_time_short, time),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        modifier = Modifier.semantics {
                            customActions = listOf(
                                CustomAccessibilityAction(refreshLabel) {
                                    onRefresh()
                                    true
                                },
                            )
                        },
                    )
                }
            }

            ProviderRow(
                serviceLabel = stringResource(R.string.label_passkey),
                installedCount = state.providers.size,
                name = names.primary(current.primary),
                packageLine = packageLineOf(state.providers, current.primary),
                tag = passkeyTag,
                actionLabel = stringResource(R.string.entry_change_passkey),
                enabled = pickEnabled,
                onClick = onOpenPasskey,
                icon = {
                    if (passkeyIconPkg != null) AppIcon(passkeyIconPkg) else IconBlock(R.drawable.ic_key)
                },
            )

            HorizontalDivider(
                modifier = Modifier.padding(start = 72.dp, end = 16.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            )
            ManageOthersRow(
                counts = othersCounts,
                enabled = pickEnabled,
                onClick = onManageOthers,
            )

            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            )

            ProviderRow(
                serviceLabel = stringResource(R.string.label_autofill),
                installedCount = state.autofillServices.size,
                name = names.autofill(current.autofill),
                packageLine = if (follows) null else packageLineOf(state.autofillServices, current.autofill),
                tag = null,
                actionLabel = stringResource(R.string.entry_change_autofill),
                enabled = pickEnabled,
                onClick = onOpenAutofill,
                icon = {
                    if (autofillComponent != null) {
                        AppIcon(autofillComponent.packageName)
                    } else {
                        IconBlock(R.drawable.ic_password)
                    }
                },
            )
        }
    }
}

@Composable
private fun ProviderRow(
    serviceLabel: String,
    installedCount: Int,
    name: String,
    packageLine: String?,
    tag: PasskeySupport?,
    actionLabel: String,
    enabled: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val installedSummary = if (installedCount == 0) {
        stringResource(R.string.section_none_installed)
    } else {
        pluralStringResource(R.plurals.section_installed_count, installedCount, installedCount)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                enabled = enabled,
                onClickLabel = actionLabel,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = serviceLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = installedSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (packageLine != null) {
                Text(
                    text = packageLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                )
            }
            if (tag != null) {
                Spacer(Modifier.height(2.dp))
                PasskeyTag(tag)
            }
        }
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ManageOthersRow(counts: ManageOthersCounts, enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.entry_manage_others)
    val listed = if (counts.listed > 0) {
        pluralStringResource(R.plurals.entry_manage_others_count, counts.listed, counts.listed)
    } else {
        null
    }
    val unlisted = if (counts.unlisted > 0) {
        pluralStringResource(R.plurals.entry_manage_others_unlisted, counts.unlisted, counts.unlisted)
    } else {
        null
    }
    val summary = when {
        listed != null && unlisted != null -> stringResource(R.string.section_summary_join, listed, unlisted)
        listed != null -> listed
        unlisted != null -> unlisted
        else ->
            stringResource(R.string.entry_manage_others_none)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                enabled = enabled,
                onClickLabel = label,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 11.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(44.dp), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_tune),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
            )
        }
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            Text(
                text = stringResource(R.string.section_more_actions),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 4.dp)
                    .semantics { heading() },
            )
            items.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 72.dp, end = 18.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                }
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
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .alpha(if (item.enabled) 1f else DISABLED_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        IconBlock(item.icon, size = 40.dp, iconSize = 20.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(item.title),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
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
    private val separator: String,
) {
    fun primary(value: SettingValue): String = primaryNameOf(providers, value, separator) ?: none

    fun autofill(value: SettingValue): String =
        if (followsPasskeyProvider(value, credmanAutofill)) {
            follow
        } else {
            displayNameOf(autofillServices, value) ?: none
        }

    fun enabled(value: SettingValue): String = value.tokens()
        .mapNotNull { displayNameOf(providers, SettingValue.Present(it)) }
        .joinToString(separator)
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
    val separator = stringResource(R.string.name_list_separator)
    return remember(state.providers, state.autofillServices, state.credmanAutofill, none, follow, separator) {
        SettingNames(state.providers, state.autofillServices, none, follow, state.credmanAutofill, separator)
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
