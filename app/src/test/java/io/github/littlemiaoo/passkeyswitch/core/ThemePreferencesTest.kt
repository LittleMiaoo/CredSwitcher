package io.github.littlemiaoo.passkeyswitch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ThemePreferencesTest {
    @Test fun missingAndUnknownValuesFollowTheSystem() {
        assertEquals(ThemePreference.SYSTEM, ThemePreferences(FakeKeyValueFile()).load())
        val file = FakeKeyValueFile(mapOf("theme" to "unsupported"))
        assertEquals(ThemePreference.SYSTEM, ThemePreferences(file).load())
    }

    @Test fun everyChoiceSurvivesAColdStart() {
        val file = FakeKeyValueFile()
        for (theme in ThemePreference.entries) {
            ThemePreferences(file).save(theme)
            assertEquals(theme, ThemePreferences(file.reopened()).load())
        }
    }
}
