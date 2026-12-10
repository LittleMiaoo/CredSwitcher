package io.github.littlemiaoo.passkeyswitch.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings

object SystemIntents {
    /** 这个 action 要求 data 是 package:<本应用包名>。 */
    fun credentialProviderSettings(packageName: String): Intent =
        Intent(Settings.ACTION_CREDENTIAL_PROVIDER, Uri.parse("package:$packageName"))

    fun isCredentialSettingsAvailable(pm: PackageManager, packageName: String): Boolean =
        credentialProviderSettings(packageName).resolveActivity(pm) != null

    fun developerSettings(highlightWirelessDebugging: Boolean): Intent =
        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            if (highlightWirelessDebugging) putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
        }

    fun deviceInfoSettings(): Intent = Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)

    fun autofillSettings(packageName: String): Intent =
        Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:$packageName"))

    fun isDeveloperOptionsEnabled(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
}
