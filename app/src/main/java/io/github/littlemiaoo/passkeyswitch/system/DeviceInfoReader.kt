package io.github.littlemiaoo.passkeyswitch.system

import android.os.Build
import io.github.littlemiaoo.passkeyswitch.BuildConfig
import io.github.littlemiaoo.passkeyswitch.core.DeviceInfo

object DeviceInfoReader {
    fun read() = DeviceInfo(
        brand = Build.BRAND,
        model = Build.MODEL,
        manufacturer = Build.MANUFACTURER,
        display = Build.DISPLAY,
        incremental = Build.VERSION.INCREMENTAL,
        release = Build.VERSION.RELEASE,
        sdkInt = Build.VERSION.SDK_INT,
        appVersion = BuildConfig.VERSION_NAME,
    )
}
