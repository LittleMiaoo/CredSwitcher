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
