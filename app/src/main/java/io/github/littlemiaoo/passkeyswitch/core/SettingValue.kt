package io.github.littlemiaoo.passkeyswitch.core

/** 未设置和空串是两种状态，恢复时分别对应删除和写空串。 */
sealed interface SettingValue {
    data object Unset : SettingValue
    data class Present(val raw: String) : SettingValue
}

/** App 只碰这三项 secure 设置。 */
enum class CredentialKey(val settingName: String) {
    ENABLED("credential_service"),
    PRIMARY("credential_service_primary"),
    AUTOFILL("autofill_service"),
}

data class CredentialSnapshot(val enabled: SettingValue, val primary: SettingValue, val autofill: SettingValue)
