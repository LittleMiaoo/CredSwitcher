package io.github.littlemiaoo.passkeyswitch.core

/** 提交失败时，[read] 看到的内存内容可能已经变了，磁盘上仍是旧值（同 SharedPreferences）。 */
interface KeyValueFile {
    fun read(key: String): String?
    fun commit(changes: Map<String, String?>): Boolean
}

/**
 * 只认已确认落盘的状态，保证本进程看到的与重启后从磁盘读到的一致。
 * 整个进程只能有一个实例。
 */
class ConfirmedStateStore(private val file: KeyValueFile) : StateStore {
    // 三个键各自解码，一个损坏不影响另外两个
    private var confirmed: PersistedState = PersistedState(
        backup = file.read(KEY_BACKUP)?.let(StateCodec::decodeBackup),
        pending = file.read(KEY_PENDING)?.let(StateCodec::decodePendingRecord),
        undo = file.read(KEY_UNDO)?.let(StateCodec::decodeRecord),
    )

    @Synchronized
    override fun load(): PersistedState = confirmed

    @Synchronized
    override fun commit(state: PersistedState): Boolean {
        if (file.commit(encode(state))) {
            confirmed = state
            return true
        }
        // 尽力把文件的内存内容改回已确认的状态，免得之后的提交把这次失败的内容带进磁盘
        file.commit(encode(confirmed))
        return false
    }

    private fun encode(state: PersistedState): Map<String, String?> = mapOf(
        KEY_BACKUP to state.backup?.let(StateCodec::encodeBackup),
        KEY_PENDING to state.pending?.let(StateCodec::encodeRecord),
        KEY_UNDO to state.undo?.let(StateCodec::encodeRecord),
    )

    private companion object {
        const val KEY_BACKUP = "backup"
        const val KEY_PENDING = "pending_check"
        const val KEY_UNDO = "undo"
    }
}
