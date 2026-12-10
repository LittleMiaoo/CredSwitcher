package io.github.littlemiaoo.passkeyswitch.channel

import io.github.littlemiaoo.passkeyswitch.adb.AdbChannelOpener
import io.github.littlemiaoo.passkeyswitch.core.ChannelKind
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpenResult
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpener
import io.github.littlemiaoo.passkeyswitch.shizuku.ShizukuChannelOpener

class CompositeChannelOpener(
    private val adb: AdbChannelOpener,
    private val shizuku: ShizukuChannelOpener,
) : ChannelOpener {
    override suspend fun open(kind: ChannelKind, manualConnectPort: Int?): ChannelOpenResult = when (kind) {
        ChannelKind.SHIZUKU -> shizuku.open()
        ChannelKind.WIRELESS_DEBUGGING -> adb.open(manualConnectPort)
    }
}
