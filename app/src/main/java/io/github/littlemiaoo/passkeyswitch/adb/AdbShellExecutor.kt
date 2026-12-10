package io.github.littlemiaoo.passkeyswitch.adb

import com.flyfishxu.kadb.Kadb
import io.github.littlemiaoo.passkeyswitch.core.ChannelLostException
import io.github.littlemiaoo.passkeyswitch.core.ShellExecutor
import io.github.littlemiaoo.passkeyswitch.core.ShellResult
import io.github.littlemiaoo.passkeyswitch.core.buildSettingsCommandLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 命令会经过 adbd 的 sh 解释，所以只接受白名单命令，并给每个参数加引号。 */
class AdbShellExecutor(private val connect: suspend () -> Kadb) : ShellExecutor {
    @Volatile
    private var kadb: Kadb? = null

    /** 抛出底层的原始异常，供调用方区分"需要配对"和"连不上"。 */
    suspend fun connectOrThrow() {
        if (kadb == null) kadb = connect()
    }

    override suspend fun run(argv: List<String>): ShellResult = withContext(Dispatchers.IO) {
        // 放在 try 外面：不允许的命令是程序错误，不能当成通道断开
        val commandLine = buildSettingsCommandLine(argv)
        try {
            connectOrThrow()
            val response = kadb!!.shell(commandLine)
            ShellResult(response.exitCode, response.output, response.errorOutput)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 流被关闭等异常也算通道断开
            throw ChannelLostException(e.message ?: e.javaClass.simpleName, e)
        }
    }

    override suspend fun reconnect(): Boolean = withContext(Dispatchers.IO) {
        close()
        try {
            connectOrThrow()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    override fun close() {
        val old = kadb
        kadb = null
        try { old?.close() } catch (_: Exception) {}
    }
}
