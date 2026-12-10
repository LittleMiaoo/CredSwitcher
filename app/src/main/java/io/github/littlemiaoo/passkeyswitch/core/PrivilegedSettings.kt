package io.github.littlemiaoo.passkeyswitch.core

interface PrivilegedSettings {
    suspend fun read(key: CredentialKey): SettingValue

    /** Unset 表示删除该项；不可写的键抛 IllegalArgumentException。 */
    suspend fun write(key: CredentialKey, value: SettingValue)
    suspend fun reconnect(): Boolean
    fun close()
}

class ShellPrivilegedSettings(private val shell: ShellExecutor) : PrivilegedSettings {
    override suspend fun read(key: CredentialKey): SettingValue =
        parseSettingsGetOutput(exec(listOf("settings", "get", "secure", key.settingName)).stdout)

    override suspend fun write(key: CredentialKey, value: SettingValue) {
        require(key.writable) { "${key.settingName} is read-only" }
        when (value) {
            SettingValue.Unset -> exec(listOf("settings", "delete", "secure", key.settingName))
            is SettingValue.Present -> exec(listOf("settings", "put", "secure", key.settingName, value.raw))
        }
    }

    override suspend fun reconnect(): Boolean = shell.reconnect()

    override fun close() = shell.close()

    private suspend fun exec(argv: List<String>): ShellResult {
        val result = shell.run(argv)
        if (result.exitCode != 0) throw CommandFailedException(result.exitCode, result.stderr.trim())
        return result
    }
}

suspend fun PrivilegedSettings.readSnapshot(): CredentialSnapshot = CredentialSnapshot(
    enabled = read(CredentialKey.ENABLED),
    primary = read(CredentialKey.PRIMARY),
    autofill = read(CredentialKey.AUTOFILL),
)
