package io.github.littlemiaoo.passkeyswitch.shizuku

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import io.github.littlemiaoo.passkeyswitch.core.ShizukuState
import rikka.shizuku.Shizuku

object ShizukuAvailability {
    // 清单的 <queries> 里必须声明它，才能查到是否安装
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    fun managerIntent(context: Context): Intent? =
        context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)?.apply {
            // 管理器留在自己的任务里，返回时回到当前页面
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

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

    /** 回调在主线程执行，binder 已到达时注册后也会回调一次；返回的函数必须在 Activity 销毁时调用。 */
    fun watch(onChanged: () -> Unit): () -> Unit {
        val handler = Handler(Looper.getMainLooper())
        val received = Shizuku.OnBinderReceivedListener { onChanged() }
        val dead = Shizuku.OnBinderDeadListener { onChanged() }
        Shizuku.addBinderReceivedListenerSticky(received, handler)
        Shizuku.addBinderDeadListener(dead, handler)
        return {
            Shizuku.removeBinderReceivedListener(received)
            Shizuku.removeBinderDeadListener(dead)
            handler.removeCallbacksAndMessages(null)
        }
    }

    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }
}
