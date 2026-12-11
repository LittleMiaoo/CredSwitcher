package io.github.littlemiaoo.passkeyswitch.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 解析失败返回 null，不抛异常。 */
object StateCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encodeBackup(backup: Backup): String = json.encodeToString(BackupDto.serializer(), backup.toDto())

    fun decodeBackup(text: String): Backup? = decode { json.decodeFromString(BackupDto.serializer(), text).toModel() }

    fun encodeRecord(record: ChangeRecord): String = json.encodeToString(RecordDto.serializer(), record.toDto())

    /** 只接受当前格式。 */
    fun decodeRecord(text: String): ChangeRecord? = decode {
        val dto = json.decodeFromString(RecordDto.serializer(), text)
        if (dto.type == TYPE_CHANGE) dto.toModel() else null
    }

    /** 也接受旧格式的 switch / restore 记录。 */
    fun decodePendingRecord(text: String): ChangeRecord? = decode {
        val root = json.parseToJsonElement(text).jsonObject
        when (root["type"]?.jsonPrimitive?.content) {
            TYPE_CHANGE -> json.decodeFromString(RecordDto.serializer(), text).toModel()
            // 旧格式没有记录备份是否新建：宁可留着过期备份，也不误删有效的恢复点
            TYPE_SWITCH -> {
                val dto = json.decodeFromString(PendingDto.serializer(), text)
                planChange(dto.original!!.toModel(), ChangeTarget(passkey = ComponentId.parse(dto.target!!)!!))
            }
            // 旧格式没有恢复前的值，不补造
            TYPE_RESTORE -> {
                val backup = json.decodeFromString(PendingDto.serializer(), text).backup!!.toModel()
                ChangeRecord(
                    ChangeKind.RESTORE,
                    listOf(
                        KeyChange(CredentialKey.ENABLED, null, backup.snapshot.enabled, Match.SAME),
                        KeyChange(CredentialKey.PRIMARY, null, backup.snapshot.primary, Match.SAME),
                    ),
                )
            }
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
    private const val TYPE_CHANGE = "change"

    // set 为 false 表示未设置，以便与空串区分
    @Serializable
    private data class ValueDto(val set: Boolean, val raw: String = "")

    @Serializable
    private data class SnapshotDto(val enabled: ValueDto, val primary: ValueDto, val autofill: ValueDto)

    @Serializable
    private data class BackupDto(val snapshot: SnapshotDto, val createdAtMillis: Long)

    // 旧格式，只读不写
    @Serializable
    private data class PendingDto(
        val type: String,
        val original: SnapshotDto? = null,
        val target: String? = null,
        val backup: BackupDto? = null,
    )

    // turnOn / turnOff 为空时不编码、缺少时按空读取，以兼容没有这两个字段的记录
    @Serializable
    private data class KeyChangeDto(
        val key: String,
        val before: ValueDto? = null,
        val after: ValueDto,
        val match: String,
        val turnOn: List<String> = emptyList(),
        val turnOff: List<String> = emptyList(),
    )

    @Serializable
    private data class RecordDto(
        val type: String,
        val kind: String,
        val changes: List<KeyChangeDto>,
        val createdBackup: Boolean = false,
    )

    private fun ChangeRecord.toDto() = RecordDto(
        TYPE_CHANGE,
        kind.name.lowercase(),
        changes.map {
            KeyChangeDto(
                it.key.settingName,
                it.before?.toDto(),
                it.after.toDto(),
                it.match.name.lowercase(),
                it.turnOn.map(ComponentId::flatten),
                it.turnOff.map(ComponentId::flatten),
            )
        },
        createdBackup,
    )

    // 无法识别的值一律抛异常，由 decode 转成 null，整条记录按没有处理
    private fun RecordDto.toModel() = ChangeRecord(
        ChangeKind.valueOf(kind.uppercase()),
        changes.map { c ->
            KeyChange(
                CredentialKey.entries.first { it.settingName == c.key },
                c.before?.toModel(),
                c.after.toModel(),
                Match.valueOf(c.match.uppercase()),
                c.turnOn.map { ComponentId.parse(it)!! }.toSet(),
                c.turnOff.map { ComponentId.parse(it)!! }.toSet(),
            )
        },
        createdBackup,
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
