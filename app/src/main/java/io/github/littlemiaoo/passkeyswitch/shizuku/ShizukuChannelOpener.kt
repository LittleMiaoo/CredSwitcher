package io.github.littlemiaoo.passkeyswitch.shizuku

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import io.github.littlemiaoo.passkeyswitch.BuildConfig
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpenResult
import io.github.littlemiaoo.passkeyswitch.core.ConnectStep
import io.github.littlemiaoo.passkeyswitch.core.ShellPrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.core.ShizukuState
import io.github.littlemiaoo.passkeyswitch.system.AndroidUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.IOException
import kotlin.coroutines.resume

const val SHIZUKU_NOT_RUNNING = "Shizuku is not running"

// 包括等待超时和 Shizuku 中途退出
const val SHIZUKU_NO_ANSWER = "Shizuku did not answer the authorization request"

/** 超时和 Shizuku 中途退出都返回 Error；只有调用方取消时才抛出取消异常。 */
class ShizukuChannelOpener {
    suspend fun open(onStep: (ConnectStep) -> Unit = {}): ChannelOpenResult {
        when (ShizukuAvailability.state()) {
            ShizukuState.UNAVAILABLE -> return ChannelOpenResult.Error(SHIZUKU_NOT_RUNNING)
            ShizukuState.PERMISSION_NEEDED -> {
                onStep(ConnectStep.AWAITING_SHIZUKU_PERMISSION)
                when (requestPermission()) {
                    true -> Unit
                    false -> return ChannelOpenResult.ShizukuDenied
                    null -> return ChannelOpenResult.Error(SHIZUKU_NO_ANSWER)
                }
            }
            ShizukuState.READY -> Unit
        }
        onStep(ConnectStep.STARTING_SHIZUKU_SERVICE)
        val binding = Binding()
        val executor = ShizukuShellExecutor(bind = binding::bind, unbind = binding::unbind)
        return try {
            executor.connectOrThrow()
            ChannelOpenResult.Ready(ShellPrivilegedSettings(executor, AndroidUser.id(), isRoot = { Shizuku.getUid() == 0 }))
        } catch (e: CancellationException) {
            executor.close()
            throw e
        } catch (e: Exception) {
            executor.close()
            ChannelOpenResult.Error(e.message ?: e.javaClass.simpleName)
        }
    }

    // 返回 null 表示没有等到结果（Shizuku 退出或超时）；用户选了"拒绝且不再询问"时直接返回 false
    private suspend fun requestPermission(): Boolean? {
        if (Shizuku.shouldShowRequestPermissionRationale()) return false
        return withTimeoutOrNull(PERMISSION_TIMEOUT_MS) {
            suspendCancellableCoroutine<Boolean?> { continuation ->
                var deadListener: Shizuku.OnBinderDeadListener? = null
                val resultListener = object : Shizuku.OnRequestPermissionResultListener {
                    override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                        if (requestCode != PERMISSION_REQUEST_CODE) return
                        Shizuku.removeRequestPermissionResultListener(this)
                        deadListener?.let(Shizuku::removeBinderDeadListener)
                        if (continuation.isActive) continuation.resume(grantResult == PackageManager.PERMISSION_GRANTED)
                    }
                }
                val dead = Shizuku.OnBinderDeadListener {
                    Shizuku.removeRequestPermissionResultListener(resultListener)
                    deadListener?.let(Shizuku::removeBinderDeadListener)
                    if (continuation.isActive) continuation.resume(null)
                }
                deadListener = dead
                Shizuku.addRequestPermissionResultListener(resultListener)
                Shizuku.addBinderDeadListener(dead)
                // 超时和调用方取消都走这里
                continuation.invokeOnCancellation {
                    Shizuku.removeRequestPermissionResultListener(resultListener)
                    Shizuku.removeBinderDeadListener(dead)
                }
                Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
            }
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

        // 超时抛 IOException 而不是取消异常，避免被当成用户取消
        suspend fun bind(): IShellService = withTimeoutOrNull(BIND_TIMEOUT_MS) {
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
        } ?: throw IOException("Shizuku user service did not start in time")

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
        const val PERMISSION_TIMEOUT_MS = 60_000L
    }
}
