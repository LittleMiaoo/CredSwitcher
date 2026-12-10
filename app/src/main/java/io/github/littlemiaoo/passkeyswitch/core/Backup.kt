package io.github.littlemiaoo.passkeyswitch.core

/** 第一次切换前的原值。 */
data class Backup(val snapshot: CredentialSnapshot, val createdAtMillis: Long)

/** 写入已完成、还没核对通过的操作；持久化后，进程被杀再回来也能重新核对。 */
sealed interface PendingCheck {
    data class AfterSwitch(val original: CredentialSnapshot, val target: ComponentId) : PendingCheck
    data class AfterRestore(val backup: Backup) : PendingCheck
}

interface BackupStore {
    fun load(): Backup?
    fun save(backup: Backup)
    fun clear()
}

interface PendingCheckStore {
    fun load(): PendingCheck?
    fun save(check: PendingCheck)
    fun clear()
}
