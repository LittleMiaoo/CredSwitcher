package io.github.littlemiaoo.passkeyswitch.debug

import io.github.littlemiaoo.passkeyswitch.core.ChannelLostException
import io.github.littlemiaoo.passkeyswitch.core.CommandFailedException
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey
import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.core.SettingValue

enum class FaultMode { NONE, FAIL_NEXT_WRITE, DROP_BEFORE_READBACK }

object FaultInjector {
    @Volatile
    var mode: FaultMode = FaultMode.NONE
}

/** 故障触发一次后自动恢复正常。 */
class FaultInjectingSettings(private val inner: PrivilegedSettings) : PrivilegedSettings {
    private var wrote = false
    private var dropped = false

    override suspend fun read(key: CredentialKey): SettingValue {
        if (dropped) throw ChannelLostException("injected")
        if (FaultInjector.mode == FaultMode.DROP_BEFORE_READBACK && wrote) {
            dropped = true
            throw ChannelLostException("injected")
        }
        return inner.read(key)
    }

    override suspend fun write(key: CredentialKey, value: SettingValue) {
        if (FaultInjector.mode == FaultMode.FAIL_NEXT_WRITE) {
            FaultInjector.mode = FaultMode.NONE
            throw CommandFailedException(1, "injected")
        }
        inner.write(key, value)
        wrote = true
    }

    override suspend fun reconnect(): Boolean {
        if (dropped) {
            FaultInjector.mode = FaultMode.NONE
            return false
        }
        return inner.reconnect()
    }

    override fun close() = inner.close()
}
