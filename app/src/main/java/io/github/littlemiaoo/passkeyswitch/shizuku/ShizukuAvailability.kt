package io.github.littlemiaoo.passkeyswitch.shizuku

import android.content.Context
import android.content.pm.PackageManager
import io.github.littlemiaoo.passkeyswitch.core.ShizukuState
import rikka.shizuku.Shizuku

object ShizukuAvailability {
    // 清单的 <queries> 里必须声明它，才能查到是否安装
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    /** 版本太旧（v11 之前不支持 UserService）也算 UNAVAILABLE。 */
    fun state(): ShizukuState = try {
        when {
            !Shizuku.pingBinder() || Shizuku.isPreV11() -> ShizukuState.UNAVAILABLE
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> ShizukuState.READY
            else -> ShizukuState.PERMISSION_NEEDED
        }
    } catch (e: Exception) {
        ShizukuState.UNAVAILABLE
    }

    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }
}
