package io.github.littlemiaoo.passkeyswitch.core

data class LogEntry(val atMillis: Long, val message: String)

/** 只保存在内存里。 */
class DiagnosticsLog(private val clock: () -> Long, private val capacity: Int = 50) {
    private val items = ArrayDeque<LogEntry>()

    @Synchronized
    fun record(message: String) {
        items.addLast(LogEntry(clock(), message))
        while (items.size > capacity) items.removeFirst()
    }

    @Synchronized
    fun entries(): List<LogEntry> = items.toList()
}

/** 区分未设置、空串和原始值。 */
fun SettingValue.describe(): String = when (this) {
    SettingValue.Unset -> "未设置"
    is SettingValue.Present -> if (raw.isEmpty()) "(空)" else raw
}

fun CredentialSnapshot.describe(): String =
    "enabled=${enabled.describe()} primary=${primary.describe()} autofill=${autofill.describe()}"

data class DeviceInfo(
    val brand: String,
    val model: String,
    val manufacturer: String,
    val display: String,
    val incremental: String,
    val release: String,
    val sdkInt: Int,
    val appVersion: String,
)

/** 只供复制到剪贴板，不上传。 */
object DiagnosticsReport {
    fun format(
        device: DeviceInfo,
        channel: ChannelKind?,
        providers: List<ComponentId>,
        current: CredentialSnapshot?,
        backup: Backup?,
        entries: List<LogEntry>,
        zone: java.time.ZoneId,
    ): String {
        val time = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss").withZone(zone)
        val channelName = when (channel) {
            ChannelKind.WIRELESS_DEBUGGING -> "无线调试"
            ChannelKind.SHIZUKU -> "Shizuku"
            null -> "未授权"
        }
        val lines = mutableListOf(
            "[CredSwitcher 诊断] ${device.appVersion}",
            "设备: ${device.brand} ${device.model} (${device.manufacturer})",
            "系统: ${device.display} / ${device.incremental} / Android ${device.release} (API ${device.sdkInt})",
            "通道: $channelName",
            "提供方: ${providers.joinToString(", ") { it.flatten() }.ifEmpty { "无" }}",
            "当前: ${current?.describe() ?: "未读取"}",
            "备份: ${backup?.snapshot?.describe() ?: "无"}",
            "记录:",
        )
        entries.mapTo(lines) { "${time.format(java.time.Instant.ofEpochMilli(it.atMillis))} ${it.message}" }
        return lines.joinToString("\n")
    }
}
