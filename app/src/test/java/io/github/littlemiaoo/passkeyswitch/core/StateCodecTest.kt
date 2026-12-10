package io.github.littlemiaoo.passkeyswitch.core

import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Unset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StateCodecTest {
    private val snapshot = CredentialSnapshot(Unset, Present(""), Present("a/.S"))

    @Test fun backupRoundTripKeepsUnsetEmptyAndRaw() {
        val backup = Backup(snapshot, 1234L)
        assertEquals(backup, StateCodec.decodeBackup(StateCodec.encodeBackup(backup)))
    }

    @Test fun pendingAfterSwitchRoundTrip() {
        val check = PendingCheck.AfterSwitch(snapshot, OP)
        assertEquals(check, StateCodec.decodePending(StateCodec.encodePending(check)))
    }

    @Test fun pendingAfterRestoreRoundTrip() {
        val check = PendingCheck.AfterRestore(Backup(snapshot, 99L))
        assertEquals(check, StateCodec.decodePending(StateCodec.encodePending(check)))
    }

    @Test fun corruptTextDecodesToNull() {
        assertNull(StateCodec.decodeBackup("{oops"))
        assertNull(StateCodec.decodePending(""))
        assertNull(StateCodec.decodePending("""{"type":"switch"}"""))
    }
}
