package io.github.littlemiaoo.passkeyswitch.core

import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// 按 POSIX sh 规则拆分，故意不复用 shellQuote 的实现；遇到没加引号的元字符直接报错
private fun shSplit(line: String): List<String> {
    val out = mutableListOf<String>()
    val word = StringBuilder()
    var inWord = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            c == '\'' -> {
                val end = line.indexOf('\'', i + 1)
                require(end >= 0) { "unterminated quote" }
                word.append(line, i + 1, end)
                inWord = true
                i = end
            }
            c == '\\' -> {
                word.append(line[i + 1])
                inWord = true
                i++
            }
            c == ' ' -> if (inWord) {
                out += word.toString()
                word.clear()
                inWord = false
            }
            else -> {
                require(c !in "\$`\";&|<>()\n") { "unquoted shell metacharacter: $c" }
                word.append(c)
                inWord = true
            }
        }
        i++
    }
    if (inWord) out += word.toString()
    return out
}

private class ShParsingShell(val table: MutableMap<String, String>) : ShellExecutor {
    override suspend fun run(argv: List<String>): ShellResult {
        val parsed = shSplit(buildCommandLine(argv))
        // settings --user <id> <verb> secure <key> [value]
        when (parsed[3]) {
            "get" -> return ShellResult(0, (table[parsed[5]] ?: "null") + "\n", "")
            "put" -> table[parsed[5]] = parsed[6]
            "delete" -> table.remove(parsed[5])
        }
        return ShellResult(0, "", "")
    }

    override suspend fun reconnect() = true
    override fun close() = Unit
}

class ShellRoundTripTest {
    private val awkward = listOf(
        "it's", "a b", "", "'", "''", " lead and trail ", "a'; reboot; '", "\$(id)`x`\"\\", "a\\'b",
    )

    @Test fun everyValueSurvivesTheShellAsOneArgument() {
        for (value in awkward) {
            val argv = listOf("settings", "--user", "0", "put", "secure", "credential_service", value)
            assertEquals(value, argv, shSplit(buildCommandLine(argv)))
        }
    }

    @Test fun commandLineForTheAdbSecurityQuery() = assertEquals(
        listOf("getprop", "persist.security.adbinput"),
        shSplit(buildCommandLine(listOf("getprop", "persist.security.adbinput"))),
    )

    @Test fun commandLineRejectsAnythingOutsideTheWhitelist() {
        assertThrows(IllegalArgumentException::class.java) { buildCommandLine(listOf("echo", "ok")) }
        assertThrows(IllegalArgumentException::class.java) {
            buildCommandLine(listOf("settings", "--user", "0", "put", "secure", "android_id", "x"))
        }
    }

    @Test fun writeRoundTripsAwkwardValues() = runTest {
        for (value in awkward) {
            val settings = ShellPrivilegedSettings(ShParsingShell(mutableMapOf()), userId = 0)
            settings.write(CredentialKey.PRIMARY, Present(value))
            // 已知限制：末尾的换行归 settings 命令所有，所以这里的值都不以换行结尾
            assertEquals(Present(value), settings.read(CredentialKey.PRIMARY))
        }
    }

    @Test fun switchAndRestoreKeepOriginalRawValues() = runTest {
        for (odd in listOf("it's odd/.S x", "")) {
            val initial = mapOf("credential_service" to odd, "credential_service_primary" to "o'ne two/.P")
            val table = initial.toMutableMap()
            val switcher = CredentialSwitcher(
                ShellPrivilegedSettings(ShParsingShell(table), userId = 0),
                newStateStore(), DiagnosticsLog({ 0L }),
            ) { 0L }

            assertTrue(switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
            assertEquals(OP.flatten(), table["credential_service_primary"])
            assertTrue(table.getValue("credential_service").startsWith(odd))

            val preview = switcher.previewRestore() as OperationResult.ConfirmRestore
            assertTrue(switcher.restore(preview.preview.current) is OperationResult.Verified)
            assertEquals(initial, table)
        }
    }
}
