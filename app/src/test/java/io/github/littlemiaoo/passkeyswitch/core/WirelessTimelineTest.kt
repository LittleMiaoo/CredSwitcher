package io.github.littlemiaoo.passkeyswitch.core

import io.github.littlemiaoo.passkeyswitch.core.StepStatus.ATTENTION
import io.github.littlemiaoo.passkeyswitch.core.StepStatus.CURRENT
import io.github.littlemiaoo.passkeyswitch.core.StepStatus.DONE
import io.github.littlemiaoo.passkeyswitch.core.StepStatus.PENDING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessTimelineTest {
    private fun statuses(
        i: WirelessInputs,
        failure: ChannelOpenResult? = null,
        connected: Boolean = false,
        verified: Boolean = false,
    ) = wirelessTimeline(i, failure, connected, verified).map { it.status }

    @Test fun freshDeviceStartsAtDeveloperOptions() = assertEquals(
        listOf(CURRENT, PENDING, PENDING, PENDING, PENDING, PENDING),
        statuses(WirelessInputs(false, false, false, false)),
    )

    @Test fun missingNotificationsNeverBlocksPairing() = assertEquals(
        listOf(DONE, DONE, ATTENTION, CURRENT, PENDING, PENDING),
        statuses(WirelessInputs(true, true, false, false)),
    )

    @Test fun satisfiedStepsShowAsDone() = assertEquals(
        listOf(DONE, DONE, DONE, DONE, CURRENT, PENDING),
        statuses(WirelessInputs(true, true, true, true)),
    )

    @Test fun pairedSkipsNotificationStep() = assertEquals(
        listOf(DONE, DONE, DONE, DONE, CURRENT, PENDING),
        statuses(WirelessInputs(true, true, false, true)),
    )

    @Test fun needsPairingReopensPairStep() = assertEquals(
        listOf(DONE, DONE, ATTENTION, CURRENT, PENDING, PENDING),
        statuses(WirelessInputs(true, true, false, true), failure = ChannelOpenResult.NeedsPairing),
    )

    @Test fun connectedWaitsForVerification() {
        val none = WirelessInputs(false, false, false, false)
        assertEquals(
            listOf(DONE, DONE, DONE, DONE, DONE, CURRENT),
            statuses(none, connected = true, verified = false),
        )
        assertEquals(List(6) { DONE }, statuses(none, connected = true, verified = true))
    }

    @Test fun xiaomiFamily() {
        listOf("Xiaomi", "Redmi", "POCO", "xiaomi").forEach { assertTrue(it, isXiaomiFamily(it)) }
        listOf("Google", "").forEach { assertFalse(it, isXiaomiFamily(it)) }
    }

    @Test fun adbSecuritySwitchNeedsXiaomisOwnSystem() {
        val miui: (String) -> Boolean = { it == "miui.os.Build" }
        assertTrue(hasAdbSecuritySwitch("Xiaomi", miui))
        assertFalse(hasAdbSecuritySwitch("Xiaomi") { false })
        assertFalse(hasAdbSecuritySwitch("Google", miui))
    }
}
