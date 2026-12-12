package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.CredentialSnapshot
import io.github.littlemiaoo.passkeyswitch.core.PasskeySupport
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.SettingValue
import io.github.littlemiaoo.passkeyswitch.core.UnifyCandidate
import io.github.littlemiaoo.passkeyswitch.core.components
import io.github.littlemiaoo.passkeyswitch.ui.theme.LocalAppColors
import kotlinx.coroutines.launch

enum class SwitchSheet { PASSKEY, AUTOFILL, UNIFY, OTHERS }

/** 面板打开期间变得不可操作时只禁用选项，不自动关闭。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChoiceSheet(sheet: SwitchSheet, state: MainUiState, actions: SwitchActions, onClose: () -> Unit) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    val closeAfter: (() -> Unit) -> Unit = { action ->
        action()
        scope.launch { sheetState.hide() }.invokeOnCompletion { if (!sheetState.isVisible) onClose() }
    }
    val enabled = canPick(state)
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            when (sheet) {
                SwitchSheet.PASSKEY -> PasskeySheet(state, enabled, onNone = { closeAfter(actions.onPasskeyNoneChosen) }) { entry ->
                    closeAfter { actions.onPasskeyChosen(entry.component) }
                }
                SwitchSheet.AUTOFILL -> AutofillSheet(state, enabled, onNone = { closeAfter(actions.onAutofillNoneChosen) }) { entry ->
                    closeAfter { actions.onAutofillChosen(entry.component) }
                }
                SwitchSheet.UNIFY -> UnifySheet(state, enabled) { passkey, autofill ->
                    closeAfter { actions.onUnifyChosen(passkey, autofill) }
                }
                SwitchSheet.OTHERS -> OthersSheet(state, enabled, onCancel = { closeAfter {} }, onNoBaseline = onClose) { toggles ->
                    closeAfter { actions.onOtherProvidersSaved(toggles.enable, toggles.disable) }
                }
            }
        }
    }
}

@Composable
private fun PasskeySheet(state: MainUiState, enabled: Boolean, onNone: () -> Unit, onChosen: (ProviderEntry) -> Unit) {
    SheetTitle(stringResource(R.string.label_passkey))
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SheetItem(
            icon = R.drawable.ic_key,
            title = stringResource(R.string.value_unset),
            subtitle = stringResource(R.string.passkey_none_desc),
            selected = state.current?.primary?.let(::isNone) == true,
            enabled = enabled,
            onClick = onNone,
        )
        state.providers.forEach { entry ->
            SheetItem(
                packageName = entry.component.packageName,
                title = entry.displayName,
                subtitle = entry.component.packageName,
                selected = state.current?.primary?.let { entry.component in it.components() } == true,
                enabled = enabled,
                onClick = { onChosen(entry) },
            ) {
                PasskeyTag(entry.passkey)
                if (entry.isSystem) Tag(stringResource(R.string.provider_system_tag))
            }
        }
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Text(
            stringResource(R.string.association_note),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AutofillSheet(state: MainUiState, enabled: Boolean, onNone: () -> Unit, onChosen: (ProviderEntry) -> Unit) {
    SheetTitle(stringResource(R.string.label_autofill))
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SheetItem(
            icon = R.drawable.ic_password,
            title = stringResource(R.string.value_unset),
            subtitle = stringResource(R.string.autofill_none_desc),
            selected = state.current?.autofill?.let(::isNone) == true,
            enabled = enabled,
            onClick = onNone,
        )
        state.autofillServices.forEach { entry ->
            SheetItem(
                packageName = entry.component.packageName,
                title = entry.displayName,
                subtitle = entry.component.packageName,
                selected = state.current?.autofill?.isExactly(entry.component) == true,
                enabled = enabled,
                onClick = { onChosen(entry) },
            )
        }
    }
}

// 有多个服务时由用户选具体组件，不自动猜
@Composable
private fun UnifySheet(
    state: MainUiState,
    enabled: Boolean,
    onConfirm: (passkey: ComponentId, autofill: ComponentId) -> Unit,
) {
    var chosen by remember { mutableStateOf<UnifyCandidate?>(null) }
    val candidate = chosen
    if (candidate != null) {
        UnifyConfirm(candidate, enabled, onBack = { chosen = null }, onConfirm = onConfirm)
        return
    }
    SheetTitle(stringResource(R.string.entry_unify))
    if (state.unifyCandidates.isEmpty()) {
        Text(
            stringResource(R.string.unify_empty),
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        state.unifyCandidates.forEach { app ->
            val tag = unifyRowTag(app)
            SheetItem(
                packageName = app.packageName,
                title = app.appLabel,
                subtitle = app.packageName,
                selected = state.current?.let { app.isCurrent(it) } == true,
                enabled = enabled,
                onClick = { chosen = app },
                tags = if (tag == null) null else ({ PasskeyTag(tag) }),
            )
        }
    }
}

@Composable
private fun UnifyConfirm(
    candidate: UnifyCandidate,
    enabled: Boolean,
    onBack: () -> Unit,
    onConfirm: (passkey: ComponentId, autofill: ComponentId) -> Unit,
) {
    var passkey by remember(candidate) { mutableStateOf(candidate.providers.singleOrNull()) }
    var autofill by remember(candidate) { mutableStateOf(candidate.autofill.singleOrNull()) }
    Row(
        Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AppIcon(candidate.packageName)
        Text(candidate.appLabel, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    }
    if (candidate.providers.size > 1) {
        ComponentChoice(stringResource(R.string.unify_choose_passkey), candidate.providers, passkey, passkeyTags = true) {
            passkey = it
        }
    }
    if (candidate.autofill.size > 1) {
        ComponentChoice(stringResource(R.string.unify_choose_autofill), candidate.autofill, autofill) { autofill = it }
    }
    val pickedPasskey = passkey
    val pickedAutofill = autofill
    if (pickedPasskey != null && pickedAutofill != null) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.unify_will_write),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                WriteTarget(stringResource(R.string.label_passkey), pickedPasskey)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                WriteTarget(stringResource(R.string.label_autofill), pickedAutofill)
            }
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
        Button(
            onClick = {
                if (pickedPasskey != null && pickedAutofill != null) onConfirm(pickedPasskey.component, pickedAutofill.component)
            },
            enabled = enabled && pickedPasskey != null && pickedAutofill != null,
        ) {
            Text(stringResource(R.string.action_confirm))
        }
    }
}

// 打开时记下基线，草稿只和它比较；草稿不跨旋转保留，下次按系统当前值重新开始
@Composable
private fun OthersSheet(
    state: MainUiState,
    enabled: Boolean,
    onCancel: () -> Unit,
    onNoBaseline: () -> Unit,
    onSave: (ProviderToggles) -> Unit,
) {
    val baseline = remember { state.current }
    if (baseline == null) {
        LaunchedEffect(Unit) { onNoBaseline() }
        return
    }
    val names = rememberSettingNames(state)
    val rows = otherProviderRows(state.providers, baseline.primary)
    // 只按打开时的行计算一次
    val initial = remember { enabledAmong(rows, baseline.enabled) }
    var draft by remember { mutableStateOf(initial) }
    SheetTitle(stringResource(R.string.entry_manage_others))
    SheetNote(
        if (isNone(baseline.primary)) {
            stringResource(R.string.others_no_primary)
        } else {
            stringResource(R.string.others_primary_note, names.primary(baseline.primary))
        },
    )
    if (rows.isEmpty()) SheetNote(stringResource(R.string.others_empty))
    Spacer(Modifier.height(6.dp))
    val canOpenMore = canTurnOn(rows, draft)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { entry ->
            val on = entry.component in draft
            ToggleItem(entry, checked = on, enabled = enabled && (on || canOpenMore)) { checked ->
                draft = if (checked) draft + entry.component else draft - entry.component
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    if (!canOpenMore) {
        SheetNote(pluralStringResource(R.plurals.others_limit, MAX_OTHER_PROVIDERS, MAX_OTHER_PROVIDERS))
    }
    val unlisted = unlistedCount(baseline, rows)
    if (unlisted > 0) SheetNote(pluralStringResource(R.plurals.others_unlisted, unlisted, unlisted))
    val toggles = togglesOf(rows, initial, draft)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        Button(onClick = { toggles?.let(onSave) }, enabled = enabled && toggles != null) {
            Text(stringResource(R.string.action_save))
        }
    }
}

@Composable
private fun ToggleItem(entry: ProviderEntry, checked: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit) {
    val dim = Modifier.alpha(if (enabled) 1f else DISABLED_ALPHA)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onToggle)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AppIcon(entry.component.packageName, dim)
            Column(
                Modifier
                    .weight(1f)
                    .then(dim),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(entry.displayName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    entry.component.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(2.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PasskeyTag(entry.passkey)
                    if (entry.isSystem) Tag(stringResource(R.string.provider_system_tag))
                }
            }
            Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
    }
}

@Composable
private fun ComponentChoice(
    title: String,
    entries: List<ProviderEntry>,
    selected: ProviderEntry?,
    passkeyTags: Boolean = false,
    onSelect: (ProviderEntry) -> Unit,
) {
    Text(
        title,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
    Column(Modifier.selectableGroup()) {
        entries.forEach { entry ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .selectable(selected = entry == selected, role = Role.RadioButton, onClick = { onSelect(entry) })
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RadioButton(selected = entry == selected, onClick = null)
                Column {
                    Text(entry.displayName, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        entry.component.className,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (passkeyTags) {
                        Spacer(Modifier.height(4.dp))
                        PasskeyTag(entry.passkey)
                    }
                }
            }
        }
    }
}

@Composable
private fun WriteTarget(label: String, entry: ProviderEntry) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(entry.displayName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text(
            entry.component.flatten(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SheetTitle(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 10.dp),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun SheetNote(text: String) {
    Text(
        text,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SheetItem(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    packageName: String? = null,
    icon: Int? = null,
    tags: (@Composable () -> Unit)? = null,
) {
    val container = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
    } else {
        Color.Transparent
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        color = container,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .alpha(if (enabled) 1f else DISABLED_ALPHA),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (icon != null) IconBlock(icon) else AppIcon(packageName.orEmpty())
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                )
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (tags != null) {
                    Spacer(Modifier.height(3.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) { tags() }
                }
            }
            if (selected) {
                Icon(
                    painterResource(R.drawable.ic_check),
                    contentDescription = stringResource(R.string.current_in_use),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
internal fun PasskeyTag(support: PasskeySupport) {
    val colors = MaterialTheme.colorScheme
    val appColors = LocalAppColors.current
    when (support) {
        PasskeySupport.SUPPORTED -> Tag(
            text = stringResource(R.string.passkey_supported),
            container = appColors.successContainer,
            contentColor = appColors.onSuccessContainer,
        )
        PasskeySupport.NOT_SUPPORTED -> Tag(
            text = stringResource(R.string.passkey_not_supported),
            container = colors.surfaceContainerHighest,
            contentColor = colors.onSurfaceVariant,
        )
        PasskeySupport.UNKNOWN -> Tag(
            text = stringResource(R.string.passkey_unknown),
            container = colors.surfaceContainerHighest,
            contentColor = colors.onSurfaceVariant,
        )
    }
}

@Composable
internal fun Tag(
    text: String,
    container: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Surface(color = container, contentColor = contentColor, shape = RoundedCornerShape(8.dp)) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun SettingValue.isExactly(component: ComponentId): Boolean = components() == setOf(component)

/** 首选可能包含同一应用的多个组件，全部属于该候选才算。 */
internal fun UnifyCandidate.isCurrent(current: CredentialSnapshot): Boolean {
    val primary = current.primary.components()
    val ownComponents = providers.map { it.component }.toSet()
    return primary.isNotEmpty() && ownComponents.containsAll(primary) &&
        autofill.any { current.autofill.isExactly(it.component) }
}
