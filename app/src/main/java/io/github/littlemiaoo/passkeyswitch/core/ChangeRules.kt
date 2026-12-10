package io.github.littlemiaoo.passkeyswitch.core

/** 有组件时按组件集合比较，忽略写法和顺序。 */
internal fun restoredSame(actual: SettingValue, backup: SettingValue): Boolean {
    // 未设置、空串和有值必须区分，否则会误以为已经恢复
    if ((actual is SettingValue.Unset) != (backup is SettingValue.Unset)) return false
    if (actual.components() != backup.components()) return false
    if (backup == SettingValue.Present("")) return actual == SettingValue.Present("")
    return true
}

/** UNDO 撤销已核对通过的改动，REVERT 撤回没核对通过的操作。 */
enum class ChangeKind {
    PASSKEY, AUTOFILL, UNIFY, UNDO, RESTORE, REVERT;

    val isUserChange: Boolean get() = this == PASSKEY || this == AUTOFILL || this == UNIFY
}

/** 读回值的比较方式：SAME 按含义相等，INCLUDES 只要求包含预期组件。 */
enum class Match { SAME, INCLUDES }

/** [before] 为 null 表示不知道写入前的值。 */
data class KeyChange(val key: CredentialKey, val before: SettingValue?, val after: SettingValue, val match: Match)

/**
 * [changes] 是核对范围，[writes] 才是写入范围。
 * [createdBackup] 表示备份由这次操作（或它要撤回的操作）新建。
 */
data class ChangeRecord(val kind: ChangeKind, val changes: List<KeyChange>, val createdBackup: Boolean = false) {
    /** 操作没有生效时，要一起清除它新建的备份，否则以后会被当成使用本 App 之前的设置。 */
    val dropsBackupIfNothingChanged: Boolean
        get() = createdBackup && kind.isUserChange

    /** 实际要写入的项；已经满足预期的项只核对、不写。 */
    val writes: List<KeyChange>
        get() = changes.filter { it.before == null || !matches(it.before, it.after, Match.SAME) }

    fun reachedAfter(actual: CredentialSnapshot): Boolean =
        changes.all { matches(actual[it.key], it.after, it.match) }

    /** 涉及的项都还是操作前的值；有未知的 before 时为 false。 */
    fun stillBefore(actual: CredentialSnapshot): Boolean =
        changes.all { it.before != null && matches(actual[it.key], it.before, Match.SAME) }

    val canRevert: Boolean get() = changes.all { it.before != null }

    /**
     * 转成撤销记录：预期值换成读回的实际值。
     * 一律按 SAME 比较，否则用户之后多启用的组件会被误当作没改过。
     */
    fun settledAt(actual: CredentialSnapshot): ChangeRecord =
        copy(changes = changes.map { it.copy(after = actual[it.key], match = Match.SAME) })
}

/** 至少改一项；两项都改即统一为一个应用。 */
data class ChangeTarget(val passkey: ComponentId? = null, val autofill: ComponentId? = null)

operator fun CredentialSnapshot.get(key: CredentialKey): SettingValue = when (key) {
    CredentialKey.ENABLED -> enabled
    CredentialKey.PRIMARY -> primary
    CredentialKey.AUTOFILL -> autofill
}

fun matches(actual: SettingValue, expected: SettingValue, match: Match): Boolean = when (match) {
    Match.SAME -> restoredSame(actual, expected)
    Match.INCLUDES -> actual.components().containsAll(expected.components())
}

/** 已经满足的项不出现在计划里。 */
fun planChange(current: CredentialSnapshot, target: ChangeTarget): ChangeRecord {
    require(target.passkey != null || target.autofill != null) { "target is empty" }
    val changes = mutableListOf<KeyChange>()
    target.passkey?.let { passkey ->
        if (passkey !in current.enabled.components()) {
            val joined = (current.enabled.tokens() + passkey.flatten()).joinToString(":")
            changes += KeyChange(CredentialKey.ENABLED, current.enabled, SettingValue.Present(joined), Match.INCLUDES)
        }
        if (current.primary.components() != setOf(passkey)) {
            changes += KeyChange(CredentialKey.PRIMARY, current.primary, SettingValue.Present(passkey.flatten()), Match.SAME)
        }
    }
    target.autofill?.let { autofill ->
        if (current.autofill.components() != setOf(autofill)) {
            changes += KeyChange(CredentialKey.AUTOFILL, current.autofill, SettingValue.Present(autofill.flatten()), Match.SAME)
        }
    }
    val kind = when {
        target.passkey != null && target.autofill != null -> ChangeKind.UNIFY
        target.passkey != null -> ChangeKind.PASSKEY
        else -> ChangeKind.AUTOFILL
    }
    return ChangeRecord(kind, changes)
}

/** 按原始写法写回 [record] 涉及的每一项。 */
fun planBackTo(current: CredentialSnapshot, record: ChangeRecord, kind: ChangeKind): ChangeRecord {
    require(record.canRevert) { "record has unknown before values" }
    return ChangeRecord(
        kind,
        record.changes.map { KeyChange(it.key, current[it.key], it.before!!, Match.SAME) },
        record.createdBackup,
    )
}

data class DiffRow(val key: CredentialKey, val current: SettingValue, val target: SettingValue, val changes: Boolean)

fun restoreRows(current: CredentialSnapshot, backup: CredentialSnapshot): List<DiffRow> =
    listOf(CredentialKey.ENABLED, CredentialKey.PRIMARY, CredentialKey.AUTOFILL).map {
        DiffRow(it, current[it], backup[it], !matches(current[it], backup[it], Match.SAME))
    }

/** 三项都参与核对，只写有差异的项。 */
fun planRestore(current: CredentialSnapshot, backup: CredentialSnapshot): ChangeRecord = ChangeRecord(
    ChangeKind.RESTORE,
    listOf(CredentialKey.ENABLED, CredentialKey.PRIMARY, CredentialKey.AUTOFILL).map {
        KeyChange(it, current[it], backup[it], Match.SAME)
    },
)
