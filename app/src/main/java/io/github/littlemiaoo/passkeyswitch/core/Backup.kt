package io.github.littlemiaoo.passkeyswitch.core

/** 第一次改动前的原值。 */
data class Backup(val snapshot: CredentialSnapshot, val createdAtMillis: Long)

/**
 * 三者必须作为一份状态一次提交。
 * [pending] 在第一次写入前就持久化，中途被打断也能重新核对；[undo] 的预期值是读回值，只能撤销一次。
 */
data class PersistedState(val backup: Backup? = null, val pending: ChangeRecord? = null, val undo: ChangeRecord? = null)

/** [load] 只返回已确认落盘的状态；[commit] 返回 false 时，[load] 仍返回提交前的状态。 */
interface StateStore {
    fun load(): PersistedState
    fun commit(state: PersistedState): Boolean
}
