package io.github.littlemiaoo.passkeyswitch.core

/** null 表示这一项不用写。 */
data class WritePlan(val enabled: SettingValue?, val primary: SettingValue?)

/** 保留已启用各项的原始写法；已满足的项不写。 */
fun planSwitch(current: CredentialSnapshot, target: ComponentId): WritePlan {
    val enabled = if (target in current.enabled.components()) {
        null
    } else {
        SettingValue.Present((current.enabled.tokens() + target.flatten()).joinToString(":"))
    }
    val primary = if (current.primary.components() == setOf(target)) null else SettingValue.Present(target.flatten())
    return WritePlan(enabled, primary)
}

/** 按含义核对：原有提供方都还在、目标已加入，首选就是目标。 */
fun matchesSwitch(actual: CredentialSnapshot, original: CredentialSnapshot, target: ComponentId): Boolean =
    actual.enabled.components().containsAll(original.enabled.components() + target) &&
        actual.primary.components() == setOf(target)

/** autofill 不参与比较。 */
fun matchesRestore(actual: CredentialSnapshot, backup: CredentialSnapshot): Boolean =
    restoredSame(actual.enabled, backup.enabled) && restoredSame(actual.primary, backup.primary)

private fun restoredSame(actual: SettingValue, backup: SettingValue): Boolean {
    // 未设置、空串和有值必须区分，否则会误以为已经恢复
    if ((actual is SettingValue.Unset) != (backup is SettingValue.Unset)) return false
    if (actual.components() != backup.components()) return false
    if (backup == SettingValue.Present("")) return actual == SettingValue.Present("")
    return true
}
