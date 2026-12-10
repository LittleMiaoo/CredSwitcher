package io.github.littlemiaoo.passkeyswitch.core

enum class ShizukuState { UNAVAILABLE, PERMISSION_NEEDED, READY }

/** Shizuku 在运行就优先用它，需要授权时也是。 */
fun chooseChannel(shizuku: ShizukuState): ChannelKind =
    if (shizuku == ShizukuState.UNAVAILABLE) ChannelKind.WIRELESS_DEBUGGING else ChannelKind.SHIZUKU
