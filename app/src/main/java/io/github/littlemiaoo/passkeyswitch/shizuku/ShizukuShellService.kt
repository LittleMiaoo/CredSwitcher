package io.github.littlemiaoo.passkeyswitch.shizuku

import android.os.Bundle
import androidx.annotation.Keep
import io.github.littlemiaoo.passkeyswitch.core.isAllowedSettingsCommand
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/** 直接用 ProcessBuilder 执行、不经过 sh，所以不需要引号转义；只执行白名单里的命令。 */
@Keep
class ShizukuShellService : IShellService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(argv: Array<String>): Bundle {
        val result = Bundle()
        if (!isAllowedSettingsCommand(argv.toList())) {
            result.putInt(KEY_EXIT, 126)
            result.putString(KEY_OUT, "")
            result.putString(KEY_ERR, "command not allowed")
            return result
        }
        val process = ProcessBuilder(*argv).start()
        process.outputStream.close()
        // 另开线程读 stderr，避免一路管道写满造成死锁
        var err = ""
        val errReader = thread { err = process.errorStream.bufferedReader().readText() }
        val out = process.inputStream.bufferedReader().readText()
        errReader.join()
        result.putInt(KEY_EXIT, process.waitFor())
        result.putString(KEY_OUT, out)
        result.putString(KEY_ERR, err)
        return result
    }

    companion object {
        const val KEY_EXIT = "exit"
        const val KEY_OUT = "out"
        const val KEY_ERR = "err"
    }
}
