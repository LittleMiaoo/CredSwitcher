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
fun shellQuote(arg: String): String = "'" + arg.replace("'", "'\\''") + "'"

/**
 * 以 shell 身份执行的命令都必须先通过这份白名单。
 * 必须带用户 ID：不带时 settings 命令作用于当前前台用户，不一定是 App 所在的用户。
 */
fun isAllowedSettingsCommand(argv: List<String>): Boolean {
    if (argv.size < 6 || argv[0] != "settings" || argv[1] != "--user" || argv[4] != "secure") return false
    val user = argv[2]
    if (user.isEmpty() || user.length > 5 || !user.all { it in '0'..'9' }) return false
    val key = CredentialKey.entries.firstOrNull { it.settingName == argv[5] } ?: return false
    return when (argv[3]) {
        "get" -> argv.size == 6
        "delete" -> argv.size == 6 && key.writable
        "put" -> argv.size == 7 && key.writable
        else -> false
    }
}

/** 不在白名单里的命令抛出 IllegalArgumentException。 */
fun buildSettingsCommandLine(argv: List<String>): String {
    require(isAllowedSettingsCommand(argv)) { "command is not an allowed settings command" }
    return argv.joinToString(" ") { shellQuote(it) }
}
