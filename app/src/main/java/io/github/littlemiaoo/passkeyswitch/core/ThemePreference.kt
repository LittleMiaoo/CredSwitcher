package io.github.littlemiaoo.passkeyswitch.core

enum class ThemePreference(val storedValue: String) {
    SYSTEM("system"), LIGHT("light"), DARK("dark"),
}

class ThemePreferences(private val file: KeyValueFile) {
    fun load(): ThemePreference {
        val stored = file.read(KEY)
        return ThemePreference.entries.firstOrNull { it.storedValue == stored } ?: ThemePreference.SYSTEM
    }

    fun save(theme: ThemePreference) {
        file.commit(mapOf(KEY to theme.storedValue))
    }

    private companion object {
        const val KEY = "theme"
    }
}
