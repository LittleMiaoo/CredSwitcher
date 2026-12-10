package io.github.littlemiaoo.passkeyswitch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AuthFlowTest {
    @Test fun readyShizukuIsPreferred() = assertEquals(ChannelKind.SHIZUKU, chooseChannel(ShizukuState.READY))

    @Test fun shizukuNeedingPermissionIsStillPreferred() =
        assertEquals(ChannelKind.SHIZUKU, chooseChannel(ShizukuState.PERMISSION_NEEDED))

    @Test fun unavailableShizukuFallsBackToWireless() =
        assertEquals(ChannelKind.WIRELESS_DEBUGGING, chooseChannel(ShizukuState.UNAVAILABLE))

    @Test fun devOptionsFirst() =
        assertEquals(AuthStep.ENABLE_DEV_OPTIONS, nextAuthStep(AuthInputs(false, false, false, null)))

    @Test fun wifiSecond() = assertEquals(AuthStep.CONNECT_WIFI, nextAuthStep(AuthInputs(true, false, true, null)))

    @Test fun pairWhenNeverPaired() = assertEquals(AuthStep.PAIR, nextAuthStep(AuthInputs(true, true, false, null)))

    @Test fun pairWhenKeyRejected() =
        assertEquals(AuthStep.PAIR, nextAuthStep(AuthInputs(true, true, true, ChannelOpenResult.NeedsPairing)))

    @Test fun enableWirelessWhenUnavailable() = assertEquals(
        AuthStep.ENABLE_WIRELESS_DEBUGGING,
        nextAuthStep(AuthInputs(true, true, true, ChannelOpenResult.WirelessDebuggingUnavailable)),
    )

    @Test fun enableWirelessWhenNotTriedYet() =
        assertEquals(AuthStep.ENABLE_WIRELESS_DEBUGGING, nextAuthStep(AuthInputs(true, true, true, null)))

    @Test fun doneWhenReady() = assertEquals(
        AuthStep.DONE,
        nextAuthStep(AuthInputs(true, true, true, ChannelOpenResult.Ready(FakePrivilegedSettings()))),
    )
}
