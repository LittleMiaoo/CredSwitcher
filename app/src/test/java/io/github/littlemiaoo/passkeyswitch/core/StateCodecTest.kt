package io.github.littlemiaoo.passkeyswitch.core

import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Unset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class StateCodecTest {
    private val snapshot = CredentialSnapshot(Unset, Present(""), Present("a/.S"))

    @Test fun backupRoundTripKeepsUnsetEmptyAndRaw() {
        val backup = Backup(snapshot, 1234L)
        assertEquals(backup, StateCodec.decodeBackup(StateCodec.encodeBackup(backup)))
    }

    @Test fun corruptTextDecodesToNull() {
        assertNull(StateCodec.decodeBackup("{oops"))
    }

    @Test fun fixturesMatchV1Encoder() {
        assertEquals(V1_BACKUP, StateCodec.encodeBackup(Backup(V1_MODEL, 1765400000000)))
    }

    @Test fun v1BackupFixtureDecodes() {
        assertEquals(Backup(V1_MODEL, 1765400000000), StateCodec.decodeBackup(V1_BACKUP))
        val unset = StateCodec.decodeBackup(V1_BACKUP_UNSET)!!.snapshot
        assertEquals(Unset, unset.enabled)
        assertEquals(Present(""), unset.primary)
    }

    @Test fun recordRoundTripKeepsUnknownUnsetAndEmpty() {
        val r = ChangeRecord(
            ChangeKind.UNIFY,
            listOf(
                KeyChange(CredentialKey.ENABLED, null, Present("a/.S:b/.T"), Match.INCLUDES),
                KeyChange(CredentialKey.PRIMARY, Unset, Present("b/.T"), Match.SAME),
                KeyChange(CredentialKey.AUTOFILL, Present("x/.Y"), Present(""), Match.SAME),
            ),
            createdBackup = true,
        )
        val text = StateCodec.encodeRecord(r)
        assertEquals(r, StateCodec.decodeRecord(text))
        assertEquals(r, StateCodec.decodePendingRecord(text))
        val plain = r.copy(createdBackup = false)
        assertEquals(plain, StateCodec.decodeRecord(StateCodec.encodeRecord(plain)))
    }

    @Test fun noneMatchRoundTrips() {
        val record = planChange(snapshot, ChangeTarget(clearPrimary = true))
        assertEquals(record, StateCodec.decodeRecord(StateCodec.encodeRecord(record)))
    }

    @Test fun togglesRecordRoundTrips() {
        val record = planChange(snapshot, ChangeTarget(enable = setOf(OP), disable = setOf(BW)))
        val text = StateCodec.encodeRecord(record)
        assertEquals(record, StateCodec.decodeRecord(text))
        assertEquals(record, StateCodec.decodePendingRecord(text))
    }

    @Test fun recordWithoutTogglesEncodesAsBefore() {
        val text = StateCodec.encodeRecord(planChange(snapshot, ChangeTarget(clearPrimary = true)))
        assertFalse(text.contains("turnOn"))
        assertFalse(text.contains("turnOff"))
    }

    @Test fun v1SwitchPendingBecomesTwoKeyPasskeyRecord() {
        val r = StateCodec.decodePendingRecord(V1_PENDING_SWITCH)!!
        assertEquals(ChangeKind.PASSKEY, r.kind)
        assertEquals(listOf(CredentialKey.ENABLED, CredentialKey.PRIMARY), r.changes.map { it.key })
        assertEquals(Present(GMS), r.changes[0].before)
        assertEquals(Present("$GMS:$KP"), r.changes[0].after)
    }

    @Test fun v1RestorePendingHasNoBeforeValues() {
        val r = StateCodec.decodePendingRecord(V1_PENDING_RESTORE)!!
        assertEquals(ChangeKind.RESTORE, r.kind)
        assertEquals(2, r.changes.size)
        assertEquals(listOf(null, null), r.changes.map { it.before })
        assertEquals(listOf(Present(GMS), Present(GMS)), r.changes.map { it.after })
        assertFalse(r.canRevert)
    }

    @Test fun undoKeyAcceptsOnlyNewFormat() {
        assertNull(StateCodec.decodeRecord(V1_PENDING_SWITCH))
    }

    @Test fun corruptOrUnknownDecodesToNull() {
        assertNull(StateCodec.decodePendingRecord("{oops"))
        assertNull(StateCodec.decodePendingRecord(""))
        assertNull(StateCodec.decodePendingRecord("""{"type":"switch"}"""))
        assertNull(StateCodec.decodePendingRecord("""{"type":"change","kind":"bogus","changes":[]}"""))
        assertNull(
            StateCodec.decodePendingRecord(
                """{"type":"change","kind":"unify","changes":[{"key":"android_id","after":{"set":true,"raw":"a"},"match":"same"}]}""",
            ),
        )
    }
}
