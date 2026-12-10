package io.github.littlemiaoo.passkeyswitch.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 解析失败返回 null，不抛异常。 */
object StateCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encodeBackup(backup: Backup): String = json.encodeToString(BackupDto.serializer(), backup.toDto())

    fun decodeBackup(text: String): Backup? = decode { json.decodeFromString(BackupDto.serializer(), text).toModel() }

    fun encodePending(check: PendingCheck): String = json.encodeToString(
        PendingDto.serializer(),
        when (check) {
            is PendingCheck.AfterSwitch ->
                PendingDto(TYPE_SWITCH, original = check.original.toDto(), target = check.target.flatten())
            is PendingCheck.AfterRestore -> PendingDto(TYPE_RESTORE, backup = check.backup.toDto())
        },
    )

    fun decodePending(text: String): PendingCheck? = decode {
        val dto = json.decodeFromString(PendingDto.serializer(), text)
        when (dto.type) {
            TYPE_SWITCH -> PendingCheck.AfterSwitch(dto.original!!.toModel(), ComponentId.parse(dto.target!!)!!)
            TYPE_RESTORE -> PendingCheck.AfterRestore(dto.backup!!.toModel())
            else -> null
        }
    }

    private inline fun <T> decode(block: () -> T?): T? = try {
        block()
    } catch (e: Exception) {
        null
    }

    private const val TYPE_SWITCH = "switch"
    private const val TYPE_RESTORE = "restore"

    // set 为 false 表示未设置，以便与空串区分
    @Serializable
    private data class ValueDto(val set: Boolean, val raw: String = "")

    @Serializable
    private data class SnapshotDto(val enabled: ValueDto, val primary: ValueDto, val autofill: ValueDto)

    @Serializable
    private data class BackupDto(val snapshot: SnapshotDto, val createdAtMillis: Long)

    @Serializable
    private data class PendingDto(
        val type: String,
        val original: SnapshotDto? = null,
        val target: String? = null,
        val backup: BackupDto? = null,
    )

    private fun SettingValue.toDto() = when (this) {
        SettingValue.Unset -> ValueDto(set = false)
        is SettingValue.Present -> ValueDto(set = true, raw = raw)
    }

    private fun ValueDto.toModel(): SettingValue = if (set) SettingValue.Present(raw) else SettingValue.Unset
    private fun CredentialSnapshot.toDto() = SnapshotDto(enabled.toDto(), primary.toDto(), autofill.toDto())
    private fun SnapshotDto.toModel() = CredentialSnapshot(enabled.toModel(), primary.toModel(), autofill.toModel())
    private fun Backup.toDto() = BackupDto(snapshot.toDto(), createdAtMillis)
    private fun BackupDto.toModel() = Backup(snapshot.toModel(), createdAtMillis)
}
