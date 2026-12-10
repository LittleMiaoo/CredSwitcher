package io.github.littlemiaoo.passkeyswitch.core

/** 第一次切换前的原值。 */
data class Backup(val snapshot: CredentialSnapshot, val createdAtMillis: Long)

/** 第一次写入之前就持久化，中途被打断也能重新核对。 */
sealed interface PendingCheck {
    data class AfterSwitch(val original: CredentialSnapshot, val target: ComponentId) : PendingCheck
    data class AfterRestore(val backup: Backup) : PendingCheck
}

/** 两者必须作为一份状态一次提交。 */
data class PersistedState(val backup: Backup? = null, val pending: PendingCheck? = null)

/** [load] 只返回已确认落盘的状态；[commit] 返回 false 时，[load] 仍返回提交前的状态。 */
interface StateStore {
    fun load(): PersistedState
    fun commit(state: PersistedState): Boolean
}
