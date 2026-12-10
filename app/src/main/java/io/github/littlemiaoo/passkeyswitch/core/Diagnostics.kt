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
