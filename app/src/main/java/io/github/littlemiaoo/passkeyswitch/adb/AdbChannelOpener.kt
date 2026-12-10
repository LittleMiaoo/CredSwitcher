package io.github.littlemiaoo.passkeyswitch.adb

import android.content.Context
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.exception.AdbAuthException
import com.flyfishxu.kadb.exception.AdbPairAuthException
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpenResult
import io.github.littlemiaoo.passkeyswitch.core.ShellPrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.system.AndroidUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.net.ssl.SSLException

/** 密钥没配对时，adbd 会直接拒绝 TLS 握手，抛出的是 SSLException 而不是 Kadb 的 AdbPairAuthException，也要算认证失败。 */
class AdbChannelOpener(private val context: Context) {
    private val appContext = context.applicationContext

    suspend fun open(manualConnectPort: Int?): ChannelOpenResult {
        AdbIdentity.ensureConfigured(appContext)
        if (!PairingStateHolder.isPaired(appContext)) return ChannelOpenResult.NeedsPairing

        val executor = AdbShellExecutor { connect(manualConnectPort) }
        return try {
            withContext(Dispatchers.IO) { executor.connectOrThrow() }
            ChannelOpenResult.Ready(ShellPrivilegedSettings(executor, AndroidUser.id()))
        } catch (e: CancellationException) {
            executor.close()
            throw e
        } catch (e: Exception) {
            executor.close()
            when {
                e.isAuthFailure() -> {
                    PairingStateHolder.markPaired(appContext, false)
                    ChannelOpenResult.NeedsPairing
                }
                e is ConnectPortNotFoundException || e is IOException -> ChannelOpenResult.WirelessDebuggingUnavailable
                else -> ChannelOpenResult.Error(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private suspend fun connect(manualConnectPort: Int?): Kadb {
        val port = manualConnectPort
            ?: WirelessDebugDiscovery(appContext).awaitConnectPort(CONNECT_PORT_TIMEOUT_MS)
            ?: throw ConnectPortNotFoundException()
        val kadb = Kadb.create(HOST, port, connectTimeout = CONNECT_TIMEOUT_MS, socketTimeout = SOCKET_TIMEOUT_MS)
        try {
            val response = kadb.shell("echo ok")
            if (response.output.trim() != "ok") throw IOException("self check failed: ${response.allOutput}")
        } catch (e: Throwable) {
            try { kadb.close() } catch (_: Exception) {}
            throw e
        }
        return kadb
    }

    private fun Throwable.isAuthFailure(): Boolean =
        generateSequence(this) { it.cause }.any {
            it is AdbPairAuthException || it is AdbAuthException || it is SSLException
        }

    private class ConnectPortNotFoundException : Exception("wireless debugging connect port not found")

    companion object {
        const val HOST = "127.0.0.1"
        private const val CONNECT_PORT_TIMEOUT_MS = 5_000L
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val SOCKET_TIMEOUT_MS = 10_000
    }
}
