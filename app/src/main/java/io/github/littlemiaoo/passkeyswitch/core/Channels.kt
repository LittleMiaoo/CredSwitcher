package io.github.littlemiaoo.passkeyswitch.core

enum class ChannelKind { SHIZUKU, WIRELESS_DEBUGGING }

sealed interface ChannelOpenResult {
    data class Ready(val settings: PrivilegedSettings) : ChannelOpenResult
    data object NeedsPairing : ChannelOpenResult
    data object WirelessDebuggingUnavailable : ChannelOpenResult
    data object ShizukuDenied : ChannelOpenResult
    data class Error(val message: String) : ChannelOpenResult
}

/** 通道用完后由调用方关闭。 */
interface ChannelOpener {
    suspend fun open(kind: ChannelKind, manualConnectPort: Int? = null): ChannelOpenResult
}
