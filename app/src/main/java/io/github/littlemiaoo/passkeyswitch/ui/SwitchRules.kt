package io.github.littlemiaoo.passkeyswitch.ui

import io.github.littlemiaoo.passkeyswitch.core.ChangeKind
import io.github.littlemiaoo.passkeyswitch.core.ChangeRecord
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.CredentialSnapshot
import io.github.littlemiaoo.passkeyswitch.core.KeyChange
import io.github.littlemiaoo.passkeyswitch.core.OperationResult
import io.github.littlemiaoo.passkeyswitch.core.PasskeySupport
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.SettingValue
import io.github.littlemiaoo.passkeyswitch.core.UnifyCandidate
import io.github.littlemiaoo.passkeyswitch.core.components
import io.github.littlemiaoo.passkeyswitch.core.isNone

/** 不一致、等用户选择期间，其他改动都不可用。 */
fun changesLocked(state: MainUiState): Boolean = state.hasPending && state.result is OperationResult.Mismatch

/** 还有待核对记录时不显示：此时的撤销记录可能属于更早那次改动。 */
fun undoOnResultBar(state: MainUiState): Boolean =
    state.hasUndo && !state.hasPending &&
        (state.result as? OperationResult.Verified)?.kind in UNDOABLE_ON_RESULT_BAR

fun showUndoEntry(state: MainUiState): Boolean = state.hasUndo && !undoOnResultBar(state)

/** 结果条已带处理按钮时不重复显示。 */
fun showRecheckEntry(state: MainUiState): Boolean =
    state.hasPending && state.result !is OperationResult.Unverifiable && state.result !is OperationResult.Mismatch

/** 必须先读到过当前值。 */
fun canPick(state: MainUiState): Boolean = state.current != null && !state.busy && !changesLocked(state)

/** 不要求读到过当前值：未连接时也能点，点后再提示先连接。 */
fun canUseExisting(state: MainUiState): Boolean = !state.busy && !changesLocked(state)

/** 连接页没有可刷新的内容。 */
fun showRefreshAction(state: MainUiState): Boolean = state.tab == Tab.SWITCH

/** 系统写入的占位值，表示跟随通行密钥提供方。 */
const val AUTOFILL_CREDMAN_PLACEHOLDER = "credential-provider"

fun isNone(value: SettingValue): Boolean = value.isNone()

/** 占位值和系统 CredentialManager 的填充服务都算。 */
fun followsPasskeyProvider(value: SettingValue, credmanAutofill: ComponentId?): Boolean =
    (value as? SettingValue.Present)?.raw == AUTOFILL_CREDMAN_PLACEHOLDER ||
        (credmanAutofill != null && value.components() == setOf(credmanAutofill))

/** 只有全部提供方的支持情况都未知时才标「未知」。 */
fun unifyRowTag(candidate: UnifyCandidate): PasskeySupport? =
    PasskeySupport.UNKNOWN.takeIf {
        candidate.providers.isNotEmpty() && candidate.providers.all { it.passkey == PasskeySupport.UNKNOWN }
    }

/** 返回 null 表示「无」；不在列表里的组件显示包名，无法解析的原样显示。 */
fun displayNameOf(entries: List<ProviderEntry>, raw: SettingValue): String? {
    val text = (raw as? SettingValue.Present)?.raw?.takeIf { it.isNotEmpty() } ?: return null
    val component = ComponentId.parse(text) ?: return text
    return entries.firstOrNull { it.component == component }?.displayName ?: component.packageName
}

/** 按组件去重，不计首选和未安装的组件。 */
fun otherEnabledCount(current: CredentialSnapshot, providers: List<ProviderEntry>): Int {
    val installed = providers.map { it.component }.toSet()
    return (current.enabled.components() - current.primary.components()).count { it in installed }
}

/** 「无」、占位值、未安装的组件都返回 null。 */
fun packageLineOf(entries: List<ProviderEntry>, value: SettingValue): String? {
    val component = value.components().singleOrNull() ?: return null
    return component.packageName.takeIf { entries.any { it.component == component } }
}

/** 只核对、没写过的项不在范围内；没完成的撤回记录例外，整条都在范围内。 */
fun inRevertScope(record: ChangeRecord, change: KeyChange): Boolean =
    record.kind == ChangeKind.REVERT || change in record.writes

/** 两边显示名相同但原始值不同时要附上原始形式，否则会显示成"无 → 无"。 */
fun needsRawForm(changed: Boolean, oldName: String, newName: String, oldRaw: SettingValue, newRaw: SettingValue): Boolean =
    changed && oldName == newName && oldRaw != newRaw

fun rawFormOf(value: SettingValue, unset: String, empty: String): String = when (value) {
    SettingValue.Unset -> unset
    is SettingValue.Present -> value.raw.ifEmpty { empty }
}

private val UNDOABLE_ON_RESULT_BAR = setOf(ChangeKind.PASSKEY, ChangeKind.AUTOFILL, ChangeKind.UNIFY)
