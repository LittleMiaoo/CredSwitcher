package io.github.littlemiaoo.passkeyswitch.core

import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present

// 逐字固定的旧格式存储数据，用来验证仍能读取
const val GMS = "com.google.android.gms/.auth.api.credentials.credman.service.PasswordAndPasskeyService"
const val GMS_AUTOFILL = "com.google.android.gms/.autofill.service.AutofillService"
const val KP = "com.kunzisoft.keepass.libre/com.kunzisoft.keepass.credentialprovider.passkey.PasskeyProviderService"
const val V1_SNAPSHOT = """{"enabled":{"set":true,"raw":"$GMS"},"primary":{"set":true,"raw":"$GMS"},"autofill":{"set":true,"raw":"$GMS_AUTOFILL"}}"""
const val V1_BACKUP = """{"snapshot":$V1_SNAPSHOT,"createdAtMillis":1765400000000}"""
const val V1_BACKUP_UNSET = """{"snapshot":{"enabled":{"set":false},"primary":{"set":true},"autofill":{"set":true,"raw":"$GMS_AUTOFILL"}},"createdAtMillis":1}"""
const val V1_PENDING_SWITCH = """{"type":"switch","original":$V1_SNAPSHOT,"target":"$KP"}"""
const val V1_PENDING_RESTORE = """{"type":"restore","backup":$V1_BACKUP}"""
val V1_MODEL = CredentialSnapshot(Present(GMS), Present(GMS), Present(GMS_AUTOFILL))
