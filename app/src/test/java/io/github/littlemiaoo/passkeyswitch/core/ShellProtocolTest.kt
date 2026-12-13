package io.github.littlemiaoo.passkeyswitch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellProtocolTest {
    @Test fun nullOutputIsUnset() = assertEquals(SettingValue.Unset, parseSettingsGetOutput("null\n"))

    @Test fun emptyLineIsEmptyString() = assertEquals(SettingValue.Present(""), parseSettingsGetOutput("\n"))

    @Test fun valueStripsOneTrailingNewline() =
        assertEquals(SettingValue.Present("a/.S:b/.T"), parseSettingsGetOutput("a/.S:b/.T\n"))

    @Test fun valueWithoutNewline() = assertEquals(SettingValue.Present("a/.S"), parseSettingsGetOutput("a/.S"))

    @Test fun quoting() {
        assertEquals("'abc'", shellQuote("abc"))
        assertEquals("''", shellQuote(""))
        // sh 里的写法是 'it'\''s'：先结束引号，转义一个单引号，再重新开始引号
        assertEquals("'it'" + "\\" + "''s'", shellQuote("it's"))
        assertEquals(9, shellQuote("it's").length)
        assertEquals("'a\$b'", shellQuote("a\$b"))
    }

    @Test fun whitelistAllowsOnlyTheThreeSettings() {
        assertTrue(isAllowedSettingsCommand(listOf("settings", "--user", "0", "get", "secure", "autofill_service")))
        assertTrue(isAllowedSettingsCommand(listOf("settings", "--user", "10", "put", "secure", "credential_service", "")))
        assertTrue(isAllowedSettingsCommand(listOf("settings", "--user", "999", "delete", "secure", "credential_service_primary")))
    }

    @Test fun whitelistAllowsAutofillWrites() {
        assertTrue(isAllowedSettingsCommand(listOf("settings", "--user", "0", "put", "secure", "autofill_service", "x")))
        assertTrue(isAllowedSettingsCommand(listOf("settings", "--user", "0", "delete", "secure", "autofill_service")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "--user", "0", "put", "secure", "autofill_service")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "--user", "0", "put", "secure", "autofill_service", "x", "y")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "--user", "0", "put", "global", "autofill_service", "x")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "--user", "0", "put", "secure", "android_id", "x")))
    }

    @Test fun whitelistRejectsEverythingElse() {
        assertFalse(isAllowedSettingsCommand(listOf("sh", "-c", "id")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "--user", "0", "get", "secure", "android_id")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "--user", "0", "put", "global", "credential_service", "x")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "--user", "0", "put", "secure", "credential_service")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "--user", "0", "get", "secure", "credential_service", "extra")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "get", "secure", "credential_service")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "--user", "current", "get", "secure", "credential_service")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "--user", "-1", "get", "secure", "credential_service")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "--user", "", "get", "secure", "credential_service")))
        assertFalse(isAllowedSettingsCommand(emptyList()))
    }

    @Test fun onlyTheExactAdbSecurityQueryIsAllowedBesidesSettings() {
        assertTrue(isAllowedCommand(listOf("getprop", "persist.security.adbinput")))
        assertTrue(isAllowedCommand(listOf("settings", "--user", "0", "get", "secure", "autofill_service")))
        assertFalse(isAllowedCommand(listOf("getprop")))
        assertFalse(isAllowedCommand(listOf("getprop", "ro.serialno")))
        assertFalse(isAllowedCommand(listOf("getprop", "persist.security.adbinput", "1")))
        assertFalse(isAllowedCommand(listOf("setprop", "persist.security.adbinput", "1")))
        assertFalse(isAllowedCommand(listOf("settings", "--user", "0", "get", "secure", "android_id")))
        assertFalse(isAllowedCommand(emptyList()))
    }
}
