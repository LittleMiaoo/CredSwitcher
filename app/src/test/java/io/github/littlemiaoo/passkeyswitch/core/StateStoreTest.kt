package io.github.littlemiaoo.passkeyswitch.core

import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StateStoreTest {
    @Test fun v1DataLoadsInNewVersion() {
        val state = ConfirmedStateStore(
            FakeKeyValueFile(mapOf("backup" to V1_BACKUP, "pending_check" to V1_PENDING_SWITCH)),
        ).load()
        assertEquals(Backup(V1_MODEL, 1765400000000), state.backup)
        assertEquals(ChangeKind.PASSKEY, state.pending!!.kind)
        assertNull(state.undo)
    }

    @Test fun corruptPendingDoesNotAffectBackup() {
        val state = ConfirmedStateStore(FakeKeyValueFile(mapOf("backup" to V1_BACKUP, "pending_check" to "{oops"))).load()
        assertEquals(Backup(V1_MODEL, 1765400000000), state.backup)
        assertNull(state.pending)
    }

    @Test fun undoSurvivesRestart() {
        val file = FakeKeyValueFile()
        val undo = ChangeRecord(
            ChangeKind.AUTOFILL,
            listOf(KeyChange(CredentialKey.AUTOFILL, Present(GMS_AUTOFILL), Present(BW_AF.flatten()), Match.SAME)),
        )
        val state = PersistedState(backup = Backup(V1_MODEL, 1L), undo = undo)
        assertTrue(ConfirmedStateStore(file).commit(state))
        assertEquals(state, ConfirmedStateStore(file.reopened()).load())
    }
}
