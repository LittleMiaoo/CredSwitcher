package io.github.littlemiaoo.passkeyswitch.core

enum class ShizukuState { UNAVAILABLE, PERMISSION_NEEDED, READY }

/** Shizuku 在运行就优先用它，需要授权时也是。 */
fun chooseChannel(shizuku: ShizukuState): ChannelKind =
    if (shizuku == ShizukuState.UNAVAILABLE) ChannelKind.WIRELESS_DEBUGGING else ChannelKind.SHIZUKU

data class AuthInputs(
    val devOptionsEnabled: Boolean,
    val wifiConnected: Boolean,
    val paired: Boolean,
    val lastOpen: ChannelOpenResult?,
)

enum class AuthStep { ENABLE_DEV_OPTIONS, CONNECT_WIFI, PAIR, ENABLE_WIRELESS_DEBUGGING, DONE }

/** 只用于无线调试。 */
fun nextAuthStep(inputs: AuthInputs): AuthStep = when {
    !inputs.devOptionsEnabled -> AuthStep.ENABLE_DEV_OPTIONS
    !inputs.wifiConnected -> AuthStep.CONNECT_WIFI
    !inputs.paired || inputs.lastOpen == ChannelOpenResult.NeedsPairing -> AuthStep.PAIR
    inputs.lastOpen is ChannelOpenResult.Ready -> AuthStep.DONE
    else -> AuthStep.ENABLE_WIRELESS_DEBUGGING
}
