package io.github.littlemiaoo.passkeyswitch.shizuku

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import io.github.littlemiaoo.passkeyswitch.BuildConfig
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpenResult
import io.github.littlemiaoo.passkeyswitch.core.ShellPrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.core.ShizukuState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume

class ShizukuChannelOpener {
    suspend fun open(): ChannelOpenResult {
        when (ShizukuAvailability.state()) {
            ShizukuState.UNAVAILABLE -> return ChannelOpenResult.Error("Shizuku is not running")
            ShizukuState.PERMISSION_NEEDED -> if (!requestPermission()) return ChannelOpenResult.ShizukuDenied
            ShizukuState.READY -> Unit
        }
        val binding = Binding()
        val executor = ShizukuShellExecutor(bind = binding::bind, unbind = binding::unbind)
        return try {
            executor.connectOrThrow()
            ChannelOpenResult.Ready(ShellPrivilegedSettings(executor))
        } catch (e: CancellationException) {
            executor.close()
            throw e
        } catch (e: Exception) {
            executor.close()
            ChannelOpenResult.Error(e.message ?: e.javaClass.simpleName)
        }
    }

    // 用户选了"拒绝且不再询问"时直接返回 false
    private suspend fun requestPermission(): Boolean {
        if (Shizuku.shouldShowRequestPermissionRationale()) return false
        return suspendCancellableCoroutine { continuation ->
            val listener = object : Shizuku.OnRequestPermissionResultListener {
                override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                    if (requestCode != PERMISSION_REQUEST_CODE) return
                    Shizuku.removeRequestPermissionResultListener(this)
                    if (continuation.isActive) continuation.resume(grantResult == PackageManager.PERMISSION_GRANTED)
                }
            }
            Shizuku.addRequestPermissionResultListener(listener)
            continuation.invokeOnCancellation { Shizuku.removeRequestPermissionResultListener(listener) }
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
        }
    }

    // 解绑时 remove = true，让服务进程退出，不留在后台
    private class Binding {
        private val args = Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, ShizukuShellService::class.java.name),
        )
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        @Volatile
        private var connection: ServiceConnection? = null

        suspend fun bind(): IShellService = withTimeout(BIND_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val conn = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        if (!continuation.isActive) return
                        if (binder != null && binder.pingBinder()) {
                            continuation.resume(IShellService.Stub.asInterface(binder))
                        }
                    }

                    override fun onServiceDisconnected(name: ComponentName?) = Unit
                }
                connection = conn
                continuation.invokeOnCancellation { unbind() }
                Shizuku.bindUserService(args, conn)
            }
        }

        fun unbind() {
            val conn = connection ?: return
            connection = null
            try {
                Shizuku.unbindUserService(args, conn, true)
            } catch (_: Exception) {
            }
        }
    }

    private companion object {
        const val PERMISSION_REQUEST_CODE = 1001
        const val BIND_TIMEOUT_MS = 10_000L
    }
}
