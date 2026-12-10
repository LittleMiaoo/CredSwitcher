package io.github.littlemiaoo.passkeyswitch.ui

import io.github.littlemiaoo.passkeyswitch.core.ChangeKind
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.OperationResult
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.SettingValue

/** 不一致、等用户选择期间，其他改动都不可用。 */
fun changesLocked(state: MainUiState): Boolean = state.hasPending && state.result is OperationResult.Mismatch

fun undoOnResultBar(state: MainUiState): Boolean =
    state.hasUndo && (state.result as? OperationResult.Verified)?.kind in UNDOABLE_ON_RESULT_BAR

fun showUndoEntry(state: MainUiState): Boolean = state.hasUndo && !undoOnResultBar(state)

/** 结果条已带处理按钮时不重复显示。 */
fun showRecheckEntry(state: MainUiState): Boolean =
    state.hasPending && state.result !is OperationResult.Unverifiable && state.result !is OperationResult.Mismatch

/** 必须先读到过当前值。 */
fun canPick(state: MainUiState): Boolean = state.current != null && !state.busy && !changesLocked(state)

/** 不要求读到过当前值：未连接时也能点，点后再提示先连接。 */
fun canUseExisting(state: MainUiState): Boolean = !state.busy && !changesLocked(state)

/** 返回 null 表示未设置；不在列表里的组件显示包名，无法解析的原样显示。 */
fun displayNameOf(entries: List<ProviderEntry>, raw: SettingValue): String? {
    val text = (raw as? SettingValue.Present)?.raw?.takeIf { it.isNotEmpty() } ?: return null
    val component = ComponentId.parse(text) ?: return text
    return entries.firstOrNull { it.component == component }?.displayName ?: component.packageName
}

private val UNDOABLE_ON_RESULT_BAR = setOf(ChangeKind.PASSKEY, ChangeKind.AUTOFILL, ChangeKind.UNIFY)
