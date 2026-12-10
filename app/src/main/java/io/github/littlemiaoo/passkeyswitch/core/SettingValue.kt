package io.github.littlemiaoo.passkeyswitch.core

/** 未设置和空串是两种状态，恢复时分别对应删除和写空串。 */
sealed interface SettingValue {
    data object Unset : SettingValue
    data class Present(val raw: String) : SettingValue
}

/** App 只碰这三项 secure 设置；autofill 只读。 */
enum class CredentialKey(val settingName: String, val writable: Boolean) {
    ENABLED("credential_service", true),
    PRIMARY("credential_service_primary", true),
    AUTOFILL("autofill_service", false),
}

data class CredentialSnapshot(val enabled: SettingValue, val primary: SettingValue, val autofill: SettingValue)
