package io.github.littlemiaoo.passkeyswitch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AuthFlowTest {
    @Test fun readyShizukuIsPreferred() = assertEquals(ChannelKind.SHIZUKU, chooseChannel(ShizukuState.READY))

    @Test fun shizukuNeedingPermissionIsStillPreferred() =
        assertEquals(ChannelKind.SHIZUKU, chooseChannel(ShizukuState.PERMISSION_NEEDED))

    @Test fun unavailableShizukuFallsBackToWireless() =
        assertEquals(ChannelKind.WIRELESS_DEBUGGING, chooseChannel(ShizukuState.UNAVAILABLE))
}
