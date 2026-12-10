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
        val file = FakeKeyValueFile()
        var store = newStateStore(file)
        val log = DiagnosticsLog({ 1000L })
        val switcher = CredentialSwitcher(settings, store, log) { 1000L }
        val backup get() = store.load().backup
        val pendingCheck get() = store.load().pending

        fun failSaving() { file.shouldFail = { it[KEY_PENDING] != null } }

        fun failClearing() { file.shouldFail = { it[KEY_PENDING] == null } }
        fun stopFailing() { file.shouldFail = { false } }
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
        assertEquals(Backup(base, 1000L), f.backup)
    }

    @Test fun secondSwitchKeepsFirstBackup() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        assertTrue(f.switcher.switchTo(BW) is OperationResult.Verified)
        assertEquals(base, f.backup!!.snapshot)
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
        assertEquals(Unset, f.backup!!.snapshot.enabled)
        assertEquals(Unset, f.backup!!.snapshot.primary)
    }

    @Test fun writeErrorRollsBackAndReportsFailure() = runTest {
        val f = fixture()
        f.settings.failWritesOn = setOf(PRIMARY)
        val result = f.switcher.switchTo(OP) as OperationResult.Failed
        assertEquals(RollbackResult.Succeeded, result.rollback)
        assertEquals(base.enabled, f.settings[ENABLED])
        assertEquals(base.primary, f.settings[PRIMARY])
        assertNull(f.pendingCheck)
    }

    @Test fun rollbackFailureIsReported() = runTest {
        val f = fixture()
        f.settings.failWritesOn = setOf(PRIMARY)
        f.settings.failAllWritesAfterFirstFailure = true
        val result = f.switcher.switchTo(OP) as OperationResult.Failed
        assertTrue(result.rollback is RollbackResult.Failed)
    }

    @Test fun rollbackIsConfirmedByReadback() = runTest {
        val f = fixture()
        f.settings.failWritesOn = setOf(PRIMARY)
        // 写命令没报错，但系统没有存进去
        f.settings.readOverride = { key, value ->
            if (key == ENABLED && f.settings.writes.size >= 2) Present(X.flatten() + ":" + OP.flatten()) else value
        }
        val result = f.switcher.switchTo(OP) as OperationResult.Failed
        val rollback = result.rollback as RollbackResult.NotConfirmed
        assertEquals(setOf(X, OP), rollback.actual!!.enabled.components())
        assertNotNull(f.pendingCheck)
    }

    @Test fun rollbackWithoutReadbackIsNotConfirmed() = runTest {
        val f = fixture()
        f.settings.failWritesOn = setOf(PRIMARY)
        f.settings.beforeRead = { if (f.settings.writes.size >= 2) throw ChannelLostException("gone") }
        val result = f.switcher.switchTo(OP) as OperationResult.Failed
        assertEquals(RollbackResult.NotConfirmed(null), result.rollback)
        assertNotNull(f.pendingCheck)
    }

    @Test fun nothingChangedCountsAsRolledBackEvenIfRollbackWriteFails() = runTest {
        val f = fixture()
        // 写入和撤回都报错，但读回与操作前一致
        f.settings.failWritesOn = setOf(ENABLED)
        f.settings.failAllWritesAfterFirstFailure = true
        val result = f.switcher.switchTo(OP) as OperationResult.Failed
        assertEquals(RollbackResult.Succeeded, result.rollback)
        assertNull(f.pendingCheck)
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
        assertEquals(PendingCheck.AfterSwitch(base, OP), f.pendingCheck)
    }

    @Test fun recheckVerifiesPendingSwitchAfterReconnect() = runTest {
        val f = fixture()
        f.settings.disconnectAfterWrites = 2
        f.settings.reconnectSucceeds = false
        f.switcher.switchTo(OP)
        f.settings.reconnectSucceeds = true
        assertTrue(f.switcher.recheck() is OperationResult.Verified)
        assertNull(f.pendingCheck)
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
        assertNull(f.backup)
        assertNull(f.pendingCheck)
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
        assertNotNull(f.backup)
    }

    @Test fun readFailureBeforeSwitchSavesNoBackup() = runTest {
        val f = fixture()
        f.settings.connected = false
        f.settings.reconnectSucceeds = false
        val result = f.switcher.switchTo(OP) as OperationResult.Failed
        assertEquals(RollbackResult.NotNeeded, result.rollback)
        assertNull(f.backup)
    }

    @Test fun saveFailureBeforeSwitchWritesNothing() = runTest {
        val f = fixture()
        f.failSaving()
        val result = f.switcher.switchTo(OP) as OperationResult.Failed
        assertEquals(RollbackResult.NotNeeded, result.rollback)
        assertTrue(f.settings.writes.isEmpty())
        assertNull(f.backup)
        assertNull(f.pendingCheck)
    }

    @Test fun saveFailureBeforeRestoreWritesNothing() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        val writesBefore = f.settings.writes.size
        f.failSaving()
        assertTrue(f.switcher.restore() is OperationResult.Failed)
        assertEquals(writesBefore, f.settings.writes.size)
        assertNotNull(f.backup)
        assertNull(f.pendingCheck)
    }

    private val changedElsewhere = CredentialSnapshot(Present(BW.flatten()), Present(BW.flatten()), base.autofill)

    @Test fun failedFirstSaveDoesNotBecomeTheBackup() = runTest {
        val f = fixture()
        f.failSaving()
        assertTrue(f.switcher.switchTo(OP) is OperationResult.Failed)
        assertTrue(f.settings.writes.isEmpty())
        // 进程没有重启，用户在系统设置里改了配置
        f.settings.stored[ENABLED] = changedElsewhere.enabled
        f.settings.stored[PRIMARY] = changedElsewhere.primary
        f.stopFailing()
        assertTrue(f.switcher.switchTo(OP) is OperationResult.Verified)
        assertEquals(changedElsewhere, f.backup!!.snapshot)
        assertTrue(f.switcher.restore() is OperationResult.Verified)
        assertEquals(changedElsewhere.enabled, f.settings[ENABLED])
        assertEquals(changedElsewhere.primary, f.settings[PRIMARY])
    }

    @Test fun failedFirstSaveLeavesNothingAfterRestart() = runTest {
        val f = fixture()
        f.failSaving()
        f.switcher.switchTo(OP)
        val reopened = newStateStore(f.file.reopened())
        assertNull(reopened.load().backup)
        assertNull(reopened.load().pending)
    }

    @Test fun rolledBackFirstSwitchLeavesNoBackup() = runTest {
        val f = fixture()
        f.settings.failWritesOn = setOf(PRIMARY)
        val result = f.switcher.switchTo(OP) as OperationResult.Failed
        assertEquals(RollbackResult.Succeeded, result.rollback)
        // 系统设置没变，这次新建的备份不该留下
        assertNull(f.backup)
        f.settings.stored[ENABLED] = changedElsewhere.enabled
        f.settings.stored[PRIMARY] = changedElsewhere.primary
        assertTrue(f.switcher.switchTo(OP) is OperationResult.Verified)
        assertEquals(changedElsewhere, f.backup!!.snapshot)
    }

    @Test fun rolledBackLaterSwitchKeepsTheFirstBackup() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        f.settings.failWritesOn = setOf(PRIMARY)
        assertTrue(f.switcher.switchTo(BW) is OperationResult.Failed)
        assertEquals(base, f.backup!!.snapshot)
    }

    @Test fun clearFailureAfterSwitchStaysRecheckable() = runTest {
        val f = fixture()
        f.failClearing()
        assertTrue(f.switcher.switchTo(OP) is OperationResult.Verified)
        assertNotNull(f.pendingCheck)
        assertNotNull(newStateStore(f.file.reopened()).load().pending)

        f.stopFailing()
        val writesBefore = f.settings.writes.size
        assertTrue(f.switcher.recheck() is OperationResult.Verified)
        assertEquals(writesBefore, f.settings.writes.size)
        assertNull(f.pendingCheck)
        assertNull(newStateStore(f.file.reopened()).load().pending)
    }

    @Test fun clearFailureAfterRestoreStaysRecheckable() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        f.failClearing()
        assertTrue(f.switcher.restore() is OperationResult.Verified)
        assertNotNull(f.backup)
        assertNotNull(f.pendingCheck)
        assertNotNull(newStateStore(f.file.reopened()).load().pending)

        f.stopFailing()
        val writesBefore = f.settings.writes.size
        assertTrue(f.switcher.recheck() is OperationResult.Verified)
        assertEquals(writesBefore, f.settings.writes.size)
        assertNull(f.backup)
        assertNull(f.pendingCheck)
        assertNull(newStateStore(f.file.reopened()).load().backup)
    }

    private class Killed : kotlinx.coroutines.CancellationException("killed")

    private suspend fun interrupted(block: suspend () -> Unit) {
        try {
            block()
            throw AssertionError("expected the operation to be interrupted")
        } catch (e: Killed) {
            // 预期
        }
    }

    private fun Fixture.reopened(): CredentialSwitcher {
        settings.beforeRead = null
        settings.beforeWrite = null
        return CredentialSwitcher(settings, store, log) { 2000L }
    }

    @Test fun switchInterruptedBetweenWritesCanBeRecheckedAndRestored() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == PRIMARY) throw Killed() }
        interrupted { f.switcher.switchTo(OP) }
        assertEquals(setOf(X, OP), f.settings[ENABLED].components())
        assertEquals(base.primary, f.settings[PRIMARY])
        assertEquals(PendingCheck.AfterSwitch(base, OP), f.pendingCheck)

        val again = f.reopened()
        val result = again.recheck() as OperationResult.Unverifiable
        assertEquals(UnverifiableReason.MISMATCH, result.reason)
        assertEquals(base.primary, result.actual!!.primary)
        assertEquals(base, f.backup!!.snapshot)

        assertTrue(again.restore() is OperationResult.Verified)
        assertEquals(base.enabled, f.settings[ENABLED])
    }

    @Test fun switchInterruptedBeforeReadbackIsVerifiedOnRecheck() = runTest {
        val f = fixture()
        f.settings.beforeRead = { if (f.settings.writes.size == 2) throw Killed() }
        interrupted { f.switcher.switchTo(OP) }
        assertTrue(f.reopened().recheck() is OperationResult.Verified)
        assertNull(f.pendingCheck)
    }

    @Test fun restoreInterruptedBetweenWritesCanBeRecheckedAndRetried() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        f.settings.beforeWrite = { if (it == PRIMARY) throw Killed() }
        interrupted { f.switcher.restore() }
        assertEquals(base.enabled, f.settings[ENABLED])
        assertEquals(Present(OP.flatten()), f.settings[PRIMARY])

        val again = f.reopened()
        val result = again.recheck() as OperationResult.Unverifiable
        assertEquals(UnverifiableReason.MISMATCH, result.reason)
        assertNotNull(f.backup)

        assertTrue(again.restore() is OperationResult.Verified)
        assertEquals(base.primary, f.settings[PRIMARY])
        assertNull(f.backup)
    }

    @Test fun restoreInterruptedBeforeReadbackIsVerifiedOnRecheck() = runTest {
        val f = fixture()
        f.switcher.switchTo(OP)
        val writesBefore = f.settings.writes.size
        f.settings.beforeRead = { if (f.settings.writes.size == writesBefore + 2) throw Killed() }
        interrupted { f.switcher.restore() }
        assertTrue(f.reopened().recheck() is OperationResult.Verified)
        assertNull(f.backup)
        assertNull(f.pendingCheck)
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
