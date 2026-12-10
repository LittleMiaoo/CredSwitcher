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
        assertEquals("'it'\''s'", shellQuote("it's"))
        assertEquals("'a\$b'", shellQuote("a\$b"))
    }

    @Test fun whitelistAllowsOnlyTheThreeSettings() {
        assertTrue(isAllowedSettingsCommand(listOf("settings", "get", "secure", "autofill_service")))
        assertTrue(isAllowedSettingsCommand(listOf("settings", "put", "secure", "credential_service", "")))
        assertTrue(isAllowedSettingsCommand(listOf("settings", "delete", "secure", "credential_service_primary")))
    }

    @Test fun whitelistRejectsEverythingElse() {
        assertFalse(isAllowedSettingsCommand(listOf("sh", "-c", "id")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "get", "secure", "android_id")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "put", "global", "credential_service", "x")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "put", "secure", "autofill_service", "x")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "put", "secure", "credential_service")))
        assertFalse(isAllowedSettingsCommand(listOf("settings", "get", "secure", "credential_service", "extra")))
        assertFalse(isAllowedSettingsCommand(emptyList()))
    }
}
