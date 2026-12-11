package io.github.littlemiaoo.passkeyswitch.core

/**
 * 有组件时按组件集合比较，忽略写法和顺序；没有组件时按原始值比较。
 * 未设置、空串和占位值必须区分，否则撤销或恢复会误以为已经一致而不写入。
 */
internal fun restoredSame(actual: SettingValue, backup: SettingValue): Boolean {
    if ((actual is SettingValue.Unset) != (backup is SettingValue.Unset)) return false
    val actualComponents = actual.components()
    val backupComponents = backup.components()
    if (actualComponents.isEmpty() && backupComponents.isEmpty()) return actual == backup
    return actualComponents == backupComponents
}

/** 未设置和空串都算「无」。 */
fun SettingValue.isNone(): Boolean = this == SettingValue.Unset || this == SettingValue.Present("")

/** UNDO 撤销已核对通过的改动，REVERT 撤回没核对通过的操作。 */
enum class ChangeKind {
    PASSKEY, AUTOFILL, UNIFY, UNDO, RESTORE, REVERT;

    val isUserChange: Boolean get() = this == PASSKEY || this == AUTOFILL || this == UNIFY
}

/** 读回值的比较方式：SAME 按含义相等，INCLUDES 只要求包含预期组件，NONE 接受未设置或空串。 */
enum class Match { SAME, INCLUDES, NONE }

/** 系统设置里选「无」时写入的是空串，不是删除该项。 */
val PRIMARY_NONE: SettingValue = SettingValue.Present("")

/** [before] 为 null 表示不知道写入前的值。 */
data class KeyChange(val key: CredentialKey, val before: SettingValue?, val after: SettingValue, val match: Match)

/**
 * [changes] 是核对范围，[writes] 才是写入范围；撤销和撤回只处理写过的项。
 * [createdBackup] 表示备份由这次操作（或它要撤回的操作）新建。
 */
data class ChangeRecord(val kind: ChangeKind, val changes: List<KeyChange>, val createdBackup: Boolean = false) {
    /** 操作没有生效时，要一起清除它新建的备份，否则以后会被当成使用本 App 之前的设置。 */
    val dropsBackupIfNothingChanged: Boolean
        get() = createdBackup && kind.isUserChange

    /**
     * 为真时，这次操作无论是否核对通过，更早的撤销记录都作废，避免「撤销上一次改动」改到更早的项。
     * 撤销、恢复和撤回不算：它们没写进去时还要按原记录重试。
     */
    val supersedesUndo: Boolean
        get() = kind.isUserChange && writes.isNotEmpty()

    /** 实际要写入的项；已经满足预期的项只核对、不写。 */
    val writes: List<KeyChange>
        get() = changes.filter { it.before == null || !matches(it.before, it.after, it.match) }

    /** 包括只核对、不写入的项。 */
    fun reachedAfter(actual: CredentialSnapshot): Boolean =
        changes.all { matches(actual[it.key], it.after, it.match) }

    /** 写入范围内的项都还是操作前的值；有未知的 before 时为 false。 */
    fun stillBefore(actual: CredentialSnapshot): Boolean =
        writes.all { it.before != null && matches(actual[it.key], it.before, Match.SAME) }

    val canRevert: Boolean get() = changes.all { it.before != null }

    /**
     * 转成撤销记录：只保留写过的项，预期值换成读回的实际值。
     * 一律按 SAME 比较，否则用户之后多启用的组件会被误当作没改过。
     */
    fun settledAt(actual: CredentialSnapshot): ChangeRecord =
        copy(changes = writes.map { it.copy(after = actual[it.key], match = Match.SAME) })
}

/** 通行密钥和密码填充至少改一侧，两侧都改即统一为一个应用；同一侧不能既选组件又选「无」。 */
data class ChangeTarget(
    val passkey: ComponentId? = null,
    val autofill: ComponentId? = null,
    val clearPrimary: Boolean = false,
    val clearAutofill: Boolean = false,
) {
    init {
        require(passkey != null || autofill != null || clearPrimary || clearAutofill) { "target is empty" }
        require(!(passkey != null && clearPrimary)) { "passkey and clearPrimary are exclusive" }
        require(!(autofill != null && clearAutofill)) { "autofill and clearAutofill are exclusive" }
    }
}

operator fun CredentialSnapshot.get(key: CredentialKey): SettingValue = when (key) {
    CredentialKey.ENABLED -> enabled
    CredentialKey.PRIMARY -> primary
    CredentialKey.AUTOFILL -> autofill
}

fun matches(actual: SettingValue, expected: SettingValue, match: Match): Boolean = when (match) {
    Match.SAME -> restoredSame(actual, expected)
    Match.INCLUDES -> actual.components().containsAll(expected.components())
    Match.NONE -> actual.isNone()
}

/** 已满足的项也进入核对范围，以便发现写入期间被别处改掉的情况。 */
fun planChange(current: CredentialSnapshot, target: ChangeTarget): ChangeRecord {
    val changes = mutableListOf<KeyChange>()
    target.passkey?.let { passkey ->
        val enabledAfter = if (passkey in current.enabled.components()) {
            current.enabled
        } else {
            SettingValue.Present((current.enabled.tokens() + passkey.flatten()).joinToString(":"))
        }
        changes += KeyChange(CredentialKey.ENABLED, current.enabled, enabledAfter, Match.INCLUDES)
        changes += KeyChange(CredentialKey.PRIMARY, current.primary, SettingValue.Present(passkey.flatten()), Match.SAME)
    }
    if (target.clearPrimary) {
        changes += KeyChange(CredentialKey.PRIMARY, current.primary, PRIMARY_NONE, Match.NONE)
    }
    target.autofill?.let { autofill ->
        changes += KeyChange(CredentialKey.AUTOFILL, current.autofill, SettingValue.Present(autofill.flatten()), Match.SAME)
    }
    if (target.clearAutofill) {
        changes += KeyChange(CredentialKey.AUTOFILL, current.autofill, SettingValue.Unset, Match.NONE)
    }
    val passkeySide = target.passkey != null || target.clearPrimary
    val autofillSide = target.autofill != null || target.clearAutofill
    val kind = when {
        passkeySide && autofillSide -> ChangeKind.UNIFY
        passkeySide -> ChangeKind.PASSKEY
        else -> ChangeKind.AUTOFILL
    }
    return ChangeRecord(kind, changes)
}

/** 只写回 [record] 写过的项，并保留原始写法。 */
fun planBackTo(current: CredentialSnapshot, record: ChangeRecord, kind: ChangeKind): ChangeRecord {
    require(record.canRevert) { "record has unknown before values" }
    return ChangeRecord(
        kind,
        record.writes.map { KeyChange(it.key, current[it.key], it.before!!, Match.SAME) },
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
