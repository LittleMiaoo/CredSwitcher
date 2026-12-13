package io.github.littlemiaoo.passkeyswitch.debug

import io.github.littlemiaoo.passkeyswitch.core.ChannelLostException
import io.github.littlemiaoo.passkeyswitch.core.CommandFailedException
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey
import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.core.SettingValue

enum class FaultMode { NONE, FAIL_NEXT_WRITE, DROP_BEFORE_READBACK, KILL_BEFORE_READBACK, KILL_BEFORE_AUTOFILL_WRITE }

object FaultInjector {
    @Volatile
    var mode: FaultMode = FaultMode.NONE
}

/** 每次使用连接都会新建实例，所以各故障里的"写入后"只指这一次操作。 */
class FaultInjectingSettings(
    private val inner: PrivilegedSettings,
    // 测试里换成抛异常的替身
    private val kill: () -> Unit = { android.os.Process.killProcess(android.os.Process.myPid()) },
) : PrivilegedSettings {
    private var wrote = false
    private var dropped = false

    override suspend fun read(key: CredentialKey): SettingValue {
        if (dropped) throw ChannelLostException("injected")
        if (wrote) {
            when (FaultInjector.mode) {
                FaultMode.DROP_BEFORE_READBACK -> {
                    dropped = true
                    throw ChannelLostException("injected")
                }
                FaultMode.KILL_BEFORE_READBACK -> killNow()
                else -> Unit
            }
        }
        return inner.read(key)
    }

    override suspend fun write(key: CredentialKey, value: SettingValue) {
        when (FaultInjector.mode) {
            FaultMode.FAIL_NEXT_WRITE -> {
                FaultInjector.mode = FaultMode.NONE
                throw CommandFailedException(1, "injected")
            }
            FaultMode.KILL_BEFORE_AUTOFILL_WRITE -> if (key == CredentialKey.AUTOFILL) killNow()
            else -> Unit
        }
        inner.write(key, value)
        wrote = true
    }

    override suspend fun adbSecurityProperty(): String? = inner.adbSecurityProperty()

    override suspend fun reconnect(): Boolean {
        if (dropped) {
            FaultInjector.mode = FaultMode.NONE
            return false
        }
        return inner.reconnect()
    }

    override fun close() = inner.close()

    private fun killNow(): Nothing {
        FaultInjector.mode = FaultMode.NONE
        kill()
        // kill 万一返回了，也不能接着读写
        throw IllegalStateException("injected kill returned")
    }
}
