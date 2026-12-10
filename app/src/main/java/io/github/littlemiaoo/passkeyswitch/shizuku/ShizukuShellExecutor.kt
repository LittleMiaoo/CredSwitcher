package io.github.littlemiaoo.passkeyswitch.shizuku

import io.github.littlemiaoo.passkeyswitch.core.ChannelLostException
import io.github.littlemiaoo.passkeyswitch.core.ShellExecutor
import io.github.littlemiaoo.passkeyswitch.core.ShellResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [unbind] 负责解绑并让服务进程退出。 */
class ShizukuShellExecutor(
    private val bind: suspend () -> IShellService,
    private val unbind: () -> Unit = {},
) : ShellExecutor {
    @Volatile
    private var service: IShellService? = null

    suspend fun connectOrThrow() {
        if (service == null) service = bind()
    }

    override suspend fun run(argv: List<String>): ShellResult = withContext(Dispatchers.IO) {
        try {
            connectOrThrow()
            val bundle = service!!.exec(argv.toTypedArray())
            ShellResult(
                bundle.getInt(ShizukuShellService.KEY_EXIT),
                bundle.getString(ShizukuShellService.KEY_OUT).orEmpty(),
                bundle.getString(ShizukuShellService.KEY_ERR).orEmpty(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 服务进程死亡等 RemoteException 也算通道断开
            throw ChannelLostException(e.message ?: e.javaClass.simpleName, e)
        }
    }

    override suspend fun reconnect(): Boolean {
        close()
        return try {
            connectOrThrow()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    override fun close() {
        service = null
        try {
            unbind()
        } catch (_: Exception) {
        }
    }
}
