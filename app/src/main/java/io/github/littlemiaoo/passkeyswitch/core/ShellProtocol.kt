package io.github.littlemiaoo.passkeyswitch.core

data class ShellResult(val exitCode: Int, val stdout: String, val stderr: String)

class ChannelLostException(message: String, cause: Throwable? = null) : Exception(message, cause)

class CommandFailedException(val exitCode: Int, val stderr: String) : Exception("exit=$exitCode: $stderr")

/** 通道断开时 [run] 抛出 [ChannelLostException]。 */
interface ShellExecutor {
    suspend fun run(argv: List<String>): ShellResult
    suspend fun reconnect(): Boolean
    fun close()
}

/** 已知限制：设置值恰好是字符串 "null" 时，会被当成未设置。 */
fun parseSettingsGetOutput(stdout: String): SettingValue {
    val value = stdout.removeSuffix("\n")
    return if (value == "null") SettingValue.Unset else SettingValue.Present(value)
}

/** 供经过 sh 解释的通道使用。 */
fun shellQuote(arg: String): String = "'" + arg.replace("'", "'\''") + "'"

/** 以 shell 身份执行的命令都必须先通过这份白名单。 */
fun isAllowedSettingsCommand(argv: List<String>): Boolean {
    if (argv.size < 4 || argv[0] != "settings" || argv[2] != "secure") return false
    val key = CredentialKey.entries.firstOrNull { it.settingName == argv[3] } ?: return false
    return when (argv[1]) {
        "get" -> argv.size == 4
        "delete" -> argv.size == 4 && key.writable
        "put" -> argv.size == 5 && key.writable
        else -> false
    }
}
