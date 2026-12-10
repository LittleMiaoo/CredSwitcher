package io.github.littlemiaoo.passkeyswitch.core

import io.github.littlemiaoo.passkeyswitch.core.CredentialKey.AUTOFILL
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey.ENABLED
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey.PRIMARY
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Unset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialSwitcherTest {
    private val base = CredentialSnapshot(
        enabled = Present(X.flatten()),
        primary = Present(X.flatten()),
        autofill = Present("com.onepassword.android/com.onepassword.android.Autofill"),
    )

    private class Fixture(initial: CredentialSnapshot) {
        val settings = fakeSettingsOf(initial)
        val backups = InMemoryBackupStore()
        val pending = InMemoryPendingCheckStore()
        val log = DiagnosticsLog({ 1000L })
        val switcher = CredentialSwitcher(settings, backups, pending, log) { 1000L }
    }

    private fun fixture(initial: CredentialSnapshot = base) = Fixture(initial)

    @Test fun switchAppendsTargetKeepsOthersSetsPrimary() = runTest {
        val f = fixture()
        val result = f.switcher.switchTo(OP)
        assertTrue(result is OperationResult.Verified)
        assertEquals(setOf(X, OP), f.settings[ENABLED].components())
        assertEquals(Present(OP.flatten()), f.settings[PRIMARY])
    }

    @Test fun firstSwitchSavesBackupOfOriginal() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        assertEquals(Backup(base, 1000L), f.backups.load())
    }

    @Test fun secondSwitchKeepsFirstBackup() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        assertTrue(f.switcher.switchTo(BW) is OperationResult.Verified)
        assertEquals(base, f.backups.load()!!.snapshot)
    }

    @Test fun repeatedSwitchWritesNothing() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        val writesAfterFirst = f.settings.writes.size
        assertTrue(f.switcher.switchTo(OP) is OperationResult.Verified)
        assertEquals(writesAfterFirst, f.settings.writes.size)
    }

    @Test fun switchFromUnsetCreatesValues() = runTest {
        val f = fixture(CredentialSnapshot(Unset, Unset, Unset))
        assertTrue(f.switcher.switchTo(OP) is OperationResult.Verified)
        assertEquals(Present(OP.flatten()), f.settings[ENABLED])
        assertEquals(Present(OP.flatten()), f.settings[PRIMARY])
        assertEquals(Unset, f.backups.load()!!.snapshot.enabled)
        assertEquals(Unset, f.backups.load()!!.snapshot.primary)
    }

    @Test fun writeErrorRollsBackAndReportsFailure() = runTest {
        val f = fixture()
        f.settings.failWritesOn = setOf(PRIMARY)
        val result = f.switcher.switchTo(OP) as OperationResult.Failed
        assertEquals(RollbackResult.Succeeded, result.rollback)
        assertEquals(base.enabled, f.settings[ENABLED])
        assertEquals(base.primary, f.settings[PRIMARY])
        assertNull(f.pending.load())
    }

    @Test fun rollbackFailureIsReported() = runTest {
        val f = fixture()
        f.settings.failWritesOn = setOf(PRIMARY)
        f.settings.failAllWritesAfterFirstFailure = true
        val result = f.switcher.switchTo(OP) as OperationResult.Failed
        assertTrue(result.rollback is RollbackResult.Failed)
    }

    @Test fun mismatchIsUnverifiableAndNotRolledBack() = runTest {
        val f = fixture()
        f.settings.readOverride = { key, value -> if (key == ENABLED) base.enabled else value }
        val result = f.switcher.switchTo(OP) as OperationResult.Unverifiable
        assertEquals(UnverifiableReason.MISMATCH, result.reason)
        assertNotNull(result.actual)
        assertEquals(Present(OP.flatten()), f.settings[PRIMARY])
    }

    @Test fun connectionLostBeforeReadbackReconnectsOnce() = runTest {
        val f = fixture()
        f.settings.disconnectAfterWrites = 2
        assertTrue(f.switcher.switchTo(OP) is OperationResult.Verified)
        assertEquals(1, f.settings.reconnectCount)
    }

    @Test fun connectionLostAndReconnectFailsKeepsPending() = runTest {
        val f = fixture()
        f.settings.disconnectAfterWrites = 2
        f.settings.reconnectSucceeds = false
        assertEquals(
            OperationResult.Unverifiable(UnverifiableReason.CONNECTION_LOST, null),
            f.switcher.switchTo(OP),
        )
        assertEquals(PendingCheck.AfterSwitch(base, OP), f.pending.load())
    }

    @Test fun recheckVerifiesPendingSwitchAfterReconnect() = runTest {
        val f = fixture()
        f.settings.disconnectAfterWrites = 2
        f.settings.reconnectSucceeds = false
        f.switcher.switchTo(OP)
        f.settings.reconnectSucceeds = true
        assertTrue(f.switcher.recheck() is OperationResult.Verified)
        assertNull(f.pending.load())
    }

    @Test fun recheckWithoutPendingReturnsNothingToCheck() = runTest {
        assertEquals(OperationResult.NothingToCheck, fixture().switcher.recheck())
    }

    @Test fun restoreWritesBackupAndClearsIt() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        assertTrue(f.switcher.restore() is OperationResult.Verified)
        assertEquals(base.enabled, f.settings[ENABLED])
        assertEquals(base.primary, f.settings[PRIMARY])
        assertNull(f.backups.load())
        assertNull(f.pending.load())
    }

    @Test fun restoreDeletesKeysThatWereUnset() = runTest {
        val f = fixture(CredentialSnapshot(Unset, Unset, Unset))
        f.switcher.switchTo(OP)
        assertTrue(f.switcher.restore() is OperationResult.Verified)
        assertEquals(Unset, f.settings[ENABLED])
        assertEquals(Unset, f.settings[PRIMARY])
        assertTrue((ENABLED to Unset) in f.settings.writes)
    }

    @Test fun restoreKeepsEmptyStringDistinct() = runTest {
        val f = fixture(base.copy(enabled = Present("")))
        f.switcher.switchTo(OP)
        assertTrue(f.switcher.restore() is OperationResult.Verified)
        assertEquals(Present(""), f.settings[ENABLED])
    }

    @Test fun restoreWritesRawBackupVerbatim() = runTest {
        // gone.pkg 已卸载，恢复时仍要原样写回
        val raw = "gone.pkg/.Old:" + X.flatten()
        val f = fixture(base.copy(enabled = Present(raw)))
        f.switcher.switchTo(OP)
        f.switcher.restore()
        assertEquals(Present(raw), f.settings[ENABLED])
    }

    @Test fun restoreWithoutBackupReturnsNoBackup() = runTest {
        val f = fixture()
        assertEquals(OperationResult.NoBackup, f.switcher.restore())
        assertTrue(f.settings.writes.isEmpty())
    }

    @Test fun restoreNeverWritesAutofill() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        f.switcher.restore()
        assertTrue(f.settings.writes.none { it.first == AUTOFILL })
    }

    @Test fun failedRestoreKeepsBackup() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        f.settings.failWritesOn = setOf(ENABLED)
        assertTrue(f.switcher.restore() is OperationResult.Failed)
        assertNotNull(f.backups.load())
    }

    @Test fun readFailureBeforeSwitchSavesNoBackup() = runTest {
        val f = fixture()
        f.settings.connected = false
        f.settings.reconnectSucceeds = false
        val result = f.switcher.switchTo(OP) as OperationResult.Failed
        assertEquals(RollbackResult.NotNeeded, result.rollback)
        assertNull(f.backups.load())
    }

    @Test fun operationsAreRecordedInDiagnosticsLog() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        val messages = f.log.entries().map { it.message }
        // 读取、两次写入、读回、结果
        assertTrue(messages.size >= 5)
        assertTrue(messages.any { OP.flatten() in it })
        assertTrue(f.log.entries().all { it.atMillis == 1000L })
    }

    @Test fun logKeepsOnlyLast50Entries() {
        val log = DiagnosticsLog({ 0L })
        repeat(60) { log.record("entry ${it + 1}") }
        assertEquals(50, log.entries().size)
        assertEquals("entry 11", log.entries().first().message)
    }
}
