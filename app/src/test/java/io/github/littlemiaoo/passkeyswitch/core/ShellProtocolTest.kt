package io.github.littlemiaoo.passkeyswitch.core

import org.junit.Assert.assertEquals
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
}
