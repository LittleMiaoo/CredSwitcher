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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.CredentialSnapshot
import io.github.littlemiaoo.passkeyswitch.core.PasskeySupport
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.SettingValue
import io.github.littlemiaoo.passkeyswitch.core.UnifyCandidate
import io.github.littlemiaoo.passkeyswitch.core.components
import kotlinx.coroutines.launch

enum class SwitchSheet { PASSKEY, AUTOFILL, UNIFY }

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
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheetState) {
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
            }
        }
    }
}

@Composable
private fun PasskeySheet(state: MainUiState, enabled: Boolean, onNone: () -> Unit, onChosen: (ProviderEntry) -> Unit) {
    SheetTitle(stringResource(R.string.label_passkey))
    Column(Modifier.selectableGroup()) {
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
                selected = state.current?.primary?.isExactly(entry.component) == true,
                enabled = enabled,
                onClick = { onChosen(entry) },
            ) {
                PasskeyTag(entry.passkey)
                if (entry.isSystem) Tag(stringResource(R.string.provider_system_tag))
            }
        }
    }
    Text(
        stringResource(R.string.association_note),
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun AutofillSheet(state: MainUiState, enabled: Boolean, onNone: () -> Unit, onChosen: (ProviderEntry) -> Unit) {
    SheetTitle(stringResource(R.string.label_autofill))
    Column(Modifier.selectableGroup()) {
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
    Column(Modifier.selectableGroup()) {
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
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AppIcon(candidate.packageName)
        Text(candidate.appLabel, style = MaterialTheme.typography.titleLarge)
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
        Column(
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.unify_will_write), style = MaterialTheme.typography.titleSmall)
            WriteTarget(stringResource(R.string.label_passkey), pickedPasskey)
            WriteTarget(stringResource(R.string.label_autofill), pickedAutofill)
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
    )
    Column(Modifier.selectableGroup()) {
        entries.forEach { entry ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(selected = entry == selected, role = Role.RadioButton, onClick = { onSelect(entry) })
                    .padding(horizontal = 16.dp, vertical = 8.dp),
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
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(entry.displayName, style = MaterialTheme.typography.bodyLarge)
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
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleLarge,
    )
}

// icon 非空时代替应用图标，用于没有应用的「无」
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
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) IconBlock(icon) else AppIcon(packageName.orEmpty())
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (tags != null) {
                Spacer(Modifier.height(2.dp))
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

@Composable
internal fun PasskeyTag(support: PasskeySupport) {
    val colors = MaterialTheme.colorScheme
    when (support) {
        PasskeySupport.SUPPORTED -> Tag(stringResource(R.string.passkey_supported), colors.secondaryContainer)
        PasskeySupport.NOT_SUPPORTED -> Tag(stringResource(R.string.passkey_not_supported))
        PasskeySupport.UNKNOWN -> Tag(stringResource(R.string.passkey_unknown))
    }
}

@Composable
internal fun Tag(text: String, container: Color = MaterialTheme.colorScheme.surfaceVariant) {
    Surface(color = container, shape = RoundedCornerShape(6.dp)) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

private fun SettingValue.isExactly(component: ComponentId): Boolean = components() == setOf(component)

private fun UnifyCandidate.isCurrent(current: CredentialSnapshot): Boolean =
    providers.any { current.primary.isExactly(it.component) } && autofill.any { current.autofill.isExactly(it.component) }
