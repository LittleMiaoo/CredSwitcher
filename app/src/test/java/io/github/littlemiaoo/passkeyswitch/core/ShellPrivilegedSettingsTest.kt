package io.github.littlemiaoo.passkeyswitch.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private class FakeShellExecutor(private val reply: ShellResult = ShellResult(0, "", "")) : ShellExecutor {
    val commands = mutableListOf<List<String>>()
    override suspend fun run(argv: List<String>): ShellResult {
        commands += argv
        return reply
    }
    override suspend fun reconnect() = true
    override fun close() {}
}

class ShellPrivilegedSettingsTest {
    @Test fun readIssuesSettingsGet() = runTest {
        val shell = FakeShellExecutor(ShellResult(0, "a/.S:b/.T\n", ""))
        val value = ShellPrivilegedSettings(shell, userId = 10).read(CredentialKey.ENABLED)
        assertEquals(listOf(listOf("settings", "--user", "10", "get", "secure", "credential_service")), shell.commands)
        assertEquals(SettingValue.Present("a/.S:b/.T"), value)
    }

    @Test fun writePresentIssuesPut() = runTest {
        val shell = FakeShellExecutor()
        ShellPrivilegedSettings(shell, userId = 10).write(CredentialKey.PRIMARY, SettingValue.Present("x/y"))
        assertEquals(listOf(listOf("settings", "--user", "10", "put", "secure", "credential_service_primary", "x/y")), shell.commands)
    }

    @Test fun writeEmptyStringIssuesPutWithEmptyArg() = runTest {
        val shell = FakeShellExecutor()
        ShellPrivilegedSettings(shell, userId = 10).write(CredentialKey.ENABLED, SettingValue.Present(""))
        assertEquals(listOf(listOf("settings", "--user", "10", "put", "secure", "credential_service", "")), shell.commands)
    }

    @Test fun writeUnsetIssuesDelete() = runTest {
        val shell = FakeShellExecutor()
        ShellPrivilegedSettings(shell, userId = 10).write(CredentialKey.ENABLED, SettingValue.Unset)
        assertEquals(listOf(listOf("settings", "--user", "10", "delete", "secure", "credential_service")), shell.commands)
    }

    @Test fun autofillWriteSendsPut() = runTest {
        val shell = FakeShellExecutor()
        ShellPrivilegedSettings(shell, userId = 10).write(CredentialKey.AUTOFILL, SettingValue.Present("x/y"))
        assertEquals(listOf(listOf("settings", "--user", "10", "put", "secure", "autofill_service", "x/y")), shell.commands)
    }

    @Test fun adbSecurityQueryReadsTheProperty() = runTest {
        val shell = FakeShellExecutor(ShellResult(0, "1\n", ""))
        assertEquals("1", ShellPrivilegedSettings(shell, userId = 10).adbSecurityProperty())
        assertEquals(listOf(listOf("getprop", "persist.security.adbinput")), shell.commands)
    }

    // 系统只限制 shell（uid 2000）
    @Test fun rootIsNotSubjectToAdbSecurity() = runTest {
        val shell = FakeShellExecutor(ShellResult(0, "0\n", ""))
        assertNull(ShellPrivilegedSettings(shell, userId = 10, isRoot = { true }).adbSecurityProperty())
        assertTrue(shell.commands.isEmpty())
    }

    @Test fun nonZeroExitBecomesCommandFailed() = runTest {
        val shell = FakeShellExecutor(ShellResult(1, "", "boom"))
        try {
            ShellPrivilegedSettings(shell, userId = 10).read(CredentialKey.ENABLED)
            fail("expected CommandFailedException")
        } catch (e: CommandFailedException) {
            assertEquals(1, e.exitCode)
            assertEquals("boom", e.stderr)
        }
    }
}
