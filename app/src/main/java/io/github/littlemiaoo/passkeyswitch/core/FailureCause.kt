package io.github.littlemiaoo.passkeyswitch.core

sealed interface FailureCause {
    val diagnostic: String

    data class Raw(override val diagnostic: String) : FailureCause

    /** 系统不允许以 shell 身份改安全设置（没有 WRITE_SECURE_SETTINGS 权限）。 */
    data class WriteDenied(override val diagnostic: String) : FailureCause

    enum class Message(override val diagnostic: String) : FailureCause {
        SETTLE_NOT_PERSISTED("无法保存上一次操作的核对结果，没有做新的修改。请检查存储空间后重试。"),
        CANNOT_REVERT("这条记录没有操作之前的值，无法恢复到操作之前"),
        RECORD_NOT_PERSISTED("无法保存备份和本次操作的记录，没有做任何修改。请检查存储空间后重试。"),
        ACCEPT_NOT_PERSISTED("无法保存，请检查存储空间后重试。"),
    }
}
