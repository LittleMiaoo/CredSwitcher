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
import io.github.littlemiaoo.passkeyswitch.core.tokens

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

/** 系统设置可能把同一应用的多个组件一起写成首选，所以要支持多项。 */
fun primaryNameOf(entries: List<ProviderEntry>, value: SettingValue, separator: String): String? {
    val tokens = value.tokens()
    if (tokens.isEmpty()) return displayNameOf(entries, value)
    return tokens.mapNotNull { displayNameOf(entries, SettingValue.Present(it)) }
        .distinct()
        .joinToString(separator)
        .ifEmpty { null }
}

/** 没有组件或属于多个包时返回 null；不要求已安装。 */
fun primaryPackageOf(value: SettingValue): String? =
    value.components().map { it.packageName }.distinct().singleOrNull()

/** 「无」、占位值、有未安装的组件或属于多个包时返回 null。 */
fun packageLineOf(entries: List<ProviderEntry>, value: SettingValue): String? {
    val components = value.components()
    if (components.isEmpty()) return null
    val installed = entries.map { it.component }.toSet()
    if (!installed.containsAll(components)) return null
    return components.map { it.packageName }.distinct().singleOrNull()
}

/** 与系统设置的上限一致，不含首选，按组件计数；只在面板里检查。 */
const val MAX_OTHER_PROVIDERS = 4

fun otherProviderRows(providers: List<ProviderEntry>, primary: SettingValue): List<ProviderEntry> {
    val primaryComponents = primary.components()
    return providers.filter { it.component !in primaryComponents }
}

fun enabledAmong(rows: List<ProviderEntry>, enabled: SettingValue): Set<ComponentId> {
    val on = enabled.components()
    return rows.map { it.component }.filter { it in on }.toSet()
}

/** 只限制打开，已打开的总能关闭。 */
fun canTurnOn(draft: Set<ComponentId>): Boolean = draft.size < MAX_OTHER_PROVIDERS

/** 面板打开期间已安装列表可能刷新，已不在 [rows] 里的草稿项不计入上限。 */
fun canTurnOn(rows: List<ProviderEntry>, draft: Set<ComponentId>): Boolean {
    val rowComponents = rows.map { it.component }.toSet()
    return canTurnOn(draft.filter { it in rowComponents }.toSet())
}

/** 不含首选；保存时这些条目原样保留。 */
fun unlistedCount(current: CredentialSnapshot, rows: List<ProviderEntry>): Int {
    val listed = rows.map { it.component }.toSet() + current.primary.components()
    val tokens = current.enabled.tokens()
    val components = tokens.mapNotNull(ComponentId::parse).toSet() - listed
    val unparsed = tokens.filter { ComponentId.parse(it) == null }.toSet()
    return components.size + unparsed.size
}

/** [unlisted] 是没有在面板里列出的已启用项。 */
data class ManageOthersCounts(val listed: Int, val unlisted: Int)

fun manageOthersCounts(current: CredentialSnapshot, providers: List<ProviderEntry>): ManageOthersCounts {
    val rows = otherProviderRows(providers, current.primary)
    return ManageOthersCounts(
        listed = enabledAmong(rows, current.enabled).size,
        unlisted = unlistedCount(current, rows),
    )
}

data class ProviderToggles(val enable: Set<ComponentId>, val disable: Set<ComponentId>)

/** 没有变化时返回 null。 */
fun togglesOf(rows: List<ProviderEntry>, initial: Set<ComponentId>, draft: Set<ComponentId>): ProviderToggles? {
    val order = rows.map { it.component }
    val enable = order.filter { it in draft && it !in initial }.toSet()
    val disable = order.filter { it in initial && it !in draft }.toSet()
    return if (enable.isEmpty() && disable.isEmpty()) null else ProviderToggles(enable, disable)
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
