package io.github.littlemiaoo.passkeyswitch.core

enum class ChannelKind { SHIZUKU, WIRELESS_DEBUGGING }

/** UNAVAILABLE 也包括 Shizuku 版本太旧。 */
enum class ShizukuState { UNAVAILABLE, PERMISSION_NEEDED, READY }

sealed interface ChannelOpenResult {
    data class Ready(val settings: PrivilegedSettings) : ChannelOpenResult
    data object NeedsPairing : ChannelOpenResult
    data object WirelessDebuggingUnavailable : ChannelOpenResult
    data object ShizukuDenied : ChannelOpenResult
    data class Error(val message: String) : ChannelOpenResult
}

enum class ConnectStep { FINDING_PORT, CONNECTING, AWAITING_SHIZUKU_PERMISSION, STARTING_SHIZUKU_SERVICE }

/** 通道用完后由调用方关闭。 */
interface ChannelOpener {
    /** [onStep] 可能在任意线程上调用。 */
    suspend fun open(kind: ChannelKind, manualConnectPort: Int? = null, onStep: (ConnectStep) -> Unit = {}): ChannelOpenResult
}
