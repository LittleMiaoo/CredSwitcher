package io.github.littlemiaoo.passkeyswitch.core

import io.github.littlemiaoo.passkeyswitch.core.CredentialKey.AUTOFILL
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey.ENABLED
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey.PRIMARY
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Unset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CredentialSwitcherTest {
    private val base = CredentialSnapshot(
        enabled = Present(X.flatten()),
        primary = Present(X.flatten()),
        autofill = Present("com.onepassword.android/com.onepassword.android.Autofill"),
    )

    private class Fixture(
        initial: CredentialSnapshot,
        initialFile: Map<String, String>,
        checkAdbSecurity: Boolean = false,
    ) {
        val settings = fakeSettingsOf(initial)
        val file = FakeKeyValueFile(initialFile)
        var store = newStateStore(file)
        val log = DiagnosticsLog({ 1000L })
        val switcher = CredentialSwitcher(settings, store, log, checkAdbSecurity) { 1000L }
        val backup get() = store.load().backup
        val pendingCheck get() = store.load().pending

        fun failSaving() { file.shouldFail = { it[KEY_PENDING] != null } }

        fun failClearing() { file.shouldFail = { it[KEY_PENDING] == null } }
        fun stopFailing() { file.shouldFail = { false } }
    }

    private fun fixture(initial: CredentialSnapshot = base, file: Map<String, String> = emptyMap()) = Fixture(initial, file)

    private suspend fun CredentialSwitcher.previewAndRestore(): OperationResult {
        val result = previewRestore()
        return if (result is OperationResult.ConfirmRestore) restore(result.preview.current) else result
    }

    @Test fun switchAppendsTargetKeepsOthersSetsPrimary() = runTest {
        val f = fixture()
        val result = f.switcher.apply(ChangeTarget(passkey = OP))
        assertTrue(result is OperationResult.Verified)
        assertEquals(setOf(X, OP), f.settings[ENABLED].components())
        assertEquals(Present(OP.flatten()), f.settings[PRIMARY])
    }

    @Test fun firstSwitchSavesBackupOfOriginal() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        assertEquals(Backup(base, 1000L), f.backup)
    }

    @Test fun secondSwitchKeepsFirstBackup() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        assertTrue(f.switcher.apply(ChangeTarget(passkey = BW)) is OperationResult.Verified)
        assertEquals(base, f.backup!!.snapshot)
    }

    @Test fun repeatedSwitchWritesNothing() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        val writesAfterFirst = f.settings.writes.size
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.NoChange)
        assertEquals(writesAfterFirst, f.settings.writes.size)
    }

    @Test fun switchFromUnsetCreatesValues() = runTest {
        val f = fixture(CredentialSnapshot(Unset, Unset, Unset))
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
        assertEquals(Present(OP.flatten()), f.settings[ENABLED])
        assertEquals(Present(OP.flatten()), f.settings[PRIMARY])
        assertEquals(Unset, f.backup!!.snapshot.enabled)
        assertEquals(Unset, f.backup!!.snapshot.primary)
    }

    @Test fun writeErrorRollsBackAndReportsFailure() = runTest {
        val f = fixture()
        f.settings.failWritesOn = setOf(PRIMARY)
        val result = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Failed
        assertEquals(RollbackResult.Succeeded, result.rollback)
        assertEquals(base.enabled, f.settings[ENABLED])
        assertEquals(base.primary, f.settings[PRIMARY])
        assertNull(f.pendingCheck)
    }

    @Test fun rollbackFailureIsReported() = runTest {
        val f = fixture()
        f.settings.failWritesOn = setOf(PRIMARY)
        f.settings.failAllWritesAfterFirstFailure = true
        val result = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Failed
        assertTrue(result.rollback is RollbackResult.Failed)
    }

    @Test fun rollbackIsConfirmedByReadback() = runTest {
        val f = fixture()
        f.settings.failWritesOn = setOf(PRIMARY)
        // 写命令没报错，但系统没有存进去
        f.settings.readOverride = { key, value ->
            if (key == ENABLED && f.settings.writes.size >= 2) Present(X.flatten() + ":" + OP.flatten()) else value
        }
        val result = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Failed
        val rollback = result.rollback as RollbackResult.NotConfirmed
        assertEquals(setOf(X, OP), rollback.actual!!.enabled.components())
        assertNotNull(f.pendingCheck)
    }

    @Test fun rollbackWithoutReadbackIsNotConfirmed() = runTest {
        val f = fixture()
        f.settings.failWritesOn = setOf(PRIMARY)
        f.settings.beforeRead = { if (f.settings.writes.size >= 2) throw ChannelLostException("gone") }
        val result = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Failed
        assertEquals(RollbackResult.NotConfirmed(null), result.rollback)
        assertNotNull(f.pendingCheck)
    }

    @Test fun nothingChangedCountsAsRolledBackEvenIfRollbackWriteFails() = runTest {
        val f = fixture()
        // 写入和撤回都报错，但读回与操作前一致
        f.settings.failWritesOn = setOf(ENABLED)
        f.settings.failAllWritesAfterFirstFailure = true
        val result = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Failed
        assertEquals(RollbackResult.Succeeded, result.rollback)
        assertNull(f.pendingCheck)
    }

    @Test fun mismatchIsUnverifiableAndNotRolledBack() = runTest {
        val f = fixture()
        f.settings.readOverride = { key, value -> if (key == ENABLED) base.enabled else value }
        val result = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Mismatch
        assertFalse(result.blockedNewChange)
        assertEquals(base.enabled, result.conflict.actual.enabled)
        assertEquals(Present(OP.flatten()), f.settings[PRIMARY])
    }

    @Test fun connectionLostBeforeReadbackReconnectsOnce() = runTest {
        val f = fixture()
        f.settings.disconnectAfterWrites = 2
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
        assertEquals(1, f.settings.reconnectCount)
    }

    @Test fun connectionLostAndReconnectFailsKeepsPending() = runTest {
        val f = fixture()
        f.settings.disconnectAfterWrites = 2
        f.settings.reconnectSucceeds = false
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Unverifiable)
        assertEquals(planChange(base, ChangeTarget(passkey = OP)).copy(createdBackup = true), f.pendingCheck)
    }

    @Test fun recheckVerifiesPendingSwitchAfterReconnect() = runTest {
        val f = fixture()
        f.settings.disconnectAfterWrites = 2
        f.settings.reconnectSucceeds = false
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.reconnectSucceeds = true
        assertTrue(f.switcher.recheck() is OperationResult.Verified)
        assertNull(f.pendingCheck)
    }

    @Test fun recheckWithoutPendingReturnsNothingToCheck() = runTest {
        assertEquals(OperationResult.NothingToCheck, fixture().switcher.recheck())
    }

    @Test fun restoreWritesBackupAndClearsIt() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        assertTrue(f.switcher.previewAndRestore() is OperationResult.Verified)
        assertEquals(base.enabled, f.settings[ENABLED])
        assertEquals(base.primary, f.settings[PRIMARY])
        assertNull(f.backup)
        assertNull(f.pendingCheck)
    }

    @Test fun restoreDeletesKeysThatWereUnset() = runTest {
        val f = fixture(CredentialSnapshot(Unset, Unset, Unset))
        f.switcher.apply(ChangeTarget(passkey = OP))
        assertTrue(f.switcher.previewAndRestore() is OperationResult.Verified)
        assertEquals(Unset, f.settings[ENABLED])
        assertEquals(Unset, f.settings[PRIMARY])
        assertTrue((ENABLED to Unset) in f.settings.writes)
    }

    @Test fun restoreKeepsEmptyStringDistinct() = runTest {
        val f = fixture(base.copy(enabled = Present("")))
        f.switcher.apply(ChangeTarget(passkey = OP))
        assertTrue(f.switcher.previewAndRestore() is OperationResult.Verified)
        assertEquals(Present(""), f.settings[ENABLED])
    }

    @Test fun restoreWritesRawBackupVerbatim() = runTest {
        // gone.pkg 已卸载，恢复时仍要原样写回
        val raw = "gone.pkg/.Old:" + X.flatten()
        val f = fixture(base.copy(enabled = Present(raw)))
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.switcher.previewAndRestore()
        assertEquals(Present(raw), f.settings[ENABLED])
    }

    @Test fun restoreWithoutBackupReturnsNoBackup() = runTest {
        val f = fixture()
        assertEquals(OperationResult.NoBackup, f.switcher.previewAndRestore())
        assertTrue(f.settings.writes.isEmpty())
    }

    @Test fun restoreWritesAllThreeKeys() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(OP, BW_AF))
        assertTrue(f.switcher.previewAndRestore() is OperationResult.Verified)
        assertEquals(
            listOf(ENABLED to base.enabled, PRIMARY to base.primary, AUTOFILL to base.autofill),
            f.settings.writes.takeLast(3),
        )
        assertEquals(base.autofill, f.settings[AUTOFILL])
    }

    @Test fun failedRestoreKeepsBackup() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.failWritesOn = setOf(ENABLED)
        assertTrue(f.switcher.previewAndRestore() is OperationResult.Failed)
        assertNotNull(f.backup)
    }

    @Test fun readFailureBeforeSwitchSavesNoBackup() = runTest {
        val f = fixture()
        f.settings.connected = false
        f.settings.reconnectSucceeds = false
        val result = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Failed
        assertEquals(RollbackResult.NotNeeded, result.rollback)
        assertNull(f.backup)
    }

    @Test fun saveFailureBeforeSwitchWritesNothing() = runTest {
        val f = fixture()
        f.failSaving()
        val result = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Failed
        assertEquals(RollbackResult.NotNeeded, result.rollback)
        assertTrue(f.settings.writes.isEmpty())
        assertNull(f.backup)
        assertNull(f.pendingCheck)
    }

    @Test fun saveFailureBeforeRestoreWritesNothing() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        val writesBefore = f.settings.writes.size
        f.failSaving()
        assertTrue(f.switcher.previewAndRestore() is OperationResult.Failed)
        assertEquals(writesBefore, f.settings.writes.size)
        assertNotNull(f.backup)
        assertNull(f.pendingCheck)
    }

    private val changedElsewhere = CredentialSnapshot(Present(BW.flatten()), Present(BW.flatten()), base.autofill)

    @Test fun failedFirstSaveDoesNotBecomeTheBackup() = runTest {
        val f = fixture()
        f.failSaving()
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Failed)
        assertTrue(f.settings.writes.isEmpty())
        // 进程没有重启，用户在系统设置里改了配置
        f.settings.stored[ENABLED] = changedElsewhere.enabled
        f.settings.stored[PRIMARY] = changedElsewhere.primary
        f.stopFailing()
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
        assertEquals(changedElsewhere, f.backup!!.snapshot)
        assertTrue(f.switcher.previewAndRestore() is OperationResult.Verified)
        assertEquals(changedElsewhere.enabled, f.settings[ENABLED])
        assertEquals(changedElsewhere.primary, f.settings[PRIMARY])
    }

    @Test fun failedFirstSaveLeavesNothingAfterRestart() = runTest {
        val f = fixture()
        f.failSaving()
        f.switcher.apply(ChangeTarget(passkey = OP))
        val reopened = newStateStore(f.file.reopened())
        assertNull(reopened.load().backup)
        assertNull(reopened.load().pending)
    }

    @Test fun rolledBackFirstSwitchLeavesNoBackup() = runTest {
        val f = fixture()
        f.settings.failWritesOn = setOf(PRIMARY)
        val result = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Failed
        assertEquals(RollbackResult.Succeeded, result.rollback)
        // 系统设置没变，这次新建的备份不该留下
        assertNull(f.backup)
        f.settings.stored[ENABLED] = changedElsewhere.enabled
        f.settings.stored[PRIMARY] = changedElsewhere.primary
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
        assertEquals(changedElsewhere, f.backup!!.snapshot)
    }

    @Test fun rolledBackLaterSwitchKeepsTheFirstBackup() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.failWritesOn = setOf(PRIMARY)
        assertTrue(f.switcher.apply(ChangeTarget(passkey = BW)) is OperationResult.Failed)
        assertEquals(base, f.backup!!.snapshot)
    }

    @Test fun clearFailureAfterSwitchStaysRecheckable() = runTest {
        val f = fixture()
        f.failClearing()
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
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
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.failClearing()
        assertTrue(f.switcher.previewAndRestore() is OperationResult.Verified)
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

    @Test fun switchInterruptedBetweenWritesBlocksRestoreUntilResolved() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == PRIMARY) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(passkey = OP)) }
        assertEquals(setOf(X, OP), f.settings[ENABLED].components())
        assertEquals(base.primary, f.settings[PRIMARY])
        assertEquals(planChange(base, ChangeTarget(passkey = OP)).copy(createdBackup = true), f.pendingCheck)

        val again = f.reopened()
        val result = again.recheck() as OperationResult.Mismatch
        assertFalse(result.blockedNewChange)
        assertEquals(base.primary, result.conflict.actual.primary)
        assertEquals(base, f.backup!!.snapshot)

        // 用户做出选择前，恢复也要被拦下
        val pending = f.pendingCheck
        val writes = f.settings.writes.size
        val blocked = again.previewAndRestore() as OperationResult.Mismatch
        assertTrue(blocked.blockedNewChange)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(pending, f.pendingCheck)
        assertEquals(base, f.backup!!.snapshot)
    }

    @Test fun switchInterruptedBeforeReadbackIsVerifiedOnRecheck() = runTest {
        val f = fixture()
        f.settings.beforeRead = { if (f.settings.writes.size == 2) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(passkey = OP)) }
        assertTrue(f.reopened().recheck() is OperationResult.Verified)
        assertNull(f.pendingCheck)
    }

    @Test fun restoreInterruptedBetweenWritesBlocksRetryUntilResolved() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.beforeWrite = { if (it == PRIMARY) throw Killed() }
        interrupted { f.switcher.previewAndRestore() }
        assertEquals(base.enabled, f.settings[ENABLED])
        assertEquals(Present(OP.flatten()), f.settings[PRIMARY])

        val again = f.reopened()
        val result = again.recheck() as OperationResult.Mismatch
        assertFalse(result.blockedNewChange)
        assertNotNull(f.backup)

        // 写了一半的恢复也要等用户选择，不能直接再恢复一次
        val pending = f.pendingCheck
        val writes = f.settings.writes.size
        val blocked = again.previewAndRestore() as OperationResult.Mismatch
        assertTrue(blocked.blockedNewChange)
        assertEquals(ChangeKind.RESTORE, blocked.conflict.record.kind)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(pending, f.pendingCheck)
        assertNotNull(f.backup)
    }

    @Test fun restoreInterruptedBeforeReadbackIsVerifiedOnRecheck() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        val writesBefore = f.settings.writes.size
        f.settings.beforeRead = { if (f.settings.writes.size == writesBefore + 2) throw Killed() }
        interrupted { f.switcher.previewAndRestore() }
        assertTrue(f.reopened().recheck() is OperationResult.Verified)
        assertNull(f.backup)
        assertNull(f.pendingCheck)
    }

    @Test fun operationsAreRecordedInDiagnosticsLog() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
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

    @Test fun killedAfterWritesBeforeUndoIsSavedCanStillBeUndone() = runTest {
        val f = fixture()
        f.settings.beforeRead = { if (f.settings.writes.size == 2) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(passkey = OP)) }
        val again = f.reopened()
        assertEquals(ChangeKind.PASSKEY, (again.recheck() as OperationResult.Verified).kind)
        assertNotNull(f.store.load().undo)
        assertEquals(ChangeKind.UNDO, (again.undo() as OperationResult.Verified).kind)
        assertEquals(base.enabled, f.settings[ENABLED])
        assertEquals(base.primary, f.settings[PRIMARY])
    }

    @Test fun halfWrittenUnifyBlocksTheNextChange() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(OP, BW_AF)) }
        val writes = f.settings.writes.size
        val result = f.reopened().apply(ChangeTarget(passkey = BW)) as OperationResult.Mismatch
        assertTrue(result.blockedNewChange)
        assertEquals(ChangeKind.UNIFY, result.conflict.record.kind)
        assertEquals(Present(OP.flatten()), result.conflict.actual.primary)
        assertEquals(base.autofill, result.conflict.actual.autofill)
        assertEquals(writes, f.settings.writes.size)
        assertNotNull(f.pendingCheck)
    }

    @Test fun autofillChangeWritesOnlyAutofill() = runTest {
        val f = fixture()
        val result = f.switcher.apply(ChangeTarget(autofill = BW_AF)) as OperationResult.Verified
        assertEquals(ChangeKind.AUTOFILL, result.kind)
        assertEquals(listOf(AUTOFILL to Present(BW_AF.flatten())), f.settings.writes)
        assertEquals(listOf(AUTOFILL), f.store.load().undo!!.changes.map { it.key })
    }

    @Test fun autofillCheckAcceptsShortForm() = runTest {
        val f = fixture()
        // 模拟系统把完整格式读回成短格式
        f.settings.readOverride = { key, value ->
            if (key == AUTOFILL && value == Present(BW_AF.flatten())) Present("com.x8bit.bitwarden/.Autofill") else value
        }
        assertTrue(f.switcher.apply(ChangeTarget(autofill = BW_AF)) is OperationResult.Verified)
    }

    @Test fun unifyIsOneChangeAndOneUndo() = runTest {
        val f = fixture()
        assertEquals(ChangeKind.UNIFY, (f.switcher.apply(ChangeTarget(OP, BW_AF)) as OperationResult.Verified).kind)
        assertEquals(ChangeKind.UNDO, (f.switcher.undo() as OperationResult.Verified).kind)
        assertEquals(base, f.switcher.readCurrent())
    }

    @Test fun undoOnlyOnce() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        assertTrue(f.switcher.undo() is OperationResult.Verified)
        assertEquals(OperationResult.NothingToUndo, f.switcher.undo())
    }

    @Test fun newChangeReplacesUndoRecord() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.switcher.apply(ChangeTarget(passkey = BW))
        assertTrue(f.switcher.undo() is OperationResult.Verified)
        assertEquals(Present(OP.flatten()), f.settings[PRIMARY])
        assertEquals(setOf(X, OP), f.settings[ENABLED].components())
    }

    @Test fun undoAfterChangeElsewhereWritesNothingAndClearsRecord() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.stored[PRIMARY] = Present(BW.flatten())
        val writes = f.settings.writes.size
        assertTrue(f.switcher.undo() is OperationResult.ChangedElsewhere)
        assertEquals(writes, f.settings.writes.size)
        assertNull(f.store.load().undo)
    }

    @Test fun undoRefusesWhenAProviderWasEnabledElsewhere() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        assertEquals(Present("${X.flatten()}:${OP.flatten()}"), f.settings[ENABLED])
        f.settings.stored[ENABLED] = Present("${X.flatten()}:${OP.flatten()}:${BW.flatten()}")
        val writes = f.settings.writes.size
        assertTrue(f.switcher.undo() is OperationResult.ChangedElsewhere)
        assertEquals(writes, f.settings.writes.size)
        assertTrue(BW in f.settings[ENABLED].components())
        assertNull(f.store.load().undo)
    }

    @Test fun undoToleratesReorderedList() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.stored[ENABLED] = Present("${OP.flatten()}:${X.flatten()}")
        assertEquals(ChangeKind.UNDO, (f.switcher.undo() as OperationResult.Verified).kind)
    }

    @Test fun undoIgnoresChangesToUninvolvedKeys() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.stored[AUTOFILL] = Present(BW_AF.flatten())
        assertEquals(ChangeKind.UNDO, (f.switcher.undo() as OperationResult.Verified).kind)
    }

    @Test fun undoWritesRawBeforeValuesVerbatim() = runTest {
        val raw = Present("gone.pkg/.Old:${X.flatten()}")
        val f = fixture(base.copy(enabled = raw))
        f.switcher.apply(ChangeTarget(passkey = OP))
        assertTrue(f.switcher.undo() is OperationResult.Verified)
        assertEquals(raw, f.settings[ENABLED])
    }

    @Test fun noChangeKeepsStoreUntouched() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        val before = f.store.load()
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.NoChange)
        assertEquals(before, f.store.load())
    }

    @Test fun restoreClearsBackupAndUndo() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.switcher.apply(ChangeTarget(autofill = BW_AF))
        assertEquals(ChangeKind.RESTORE, (f.switcher.previewAndRestore() as OperationResult.Verified).kind)
        assertEquals(base, f.switcher.readCurrent())
        assertNull(f.backup)
        assertNull(f.store.load().undo)
        assertNull(f.pendingCheck)
    }

    @Test fun alreadyRestoredWritesNothingAndClearsBackup() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.stored[ENABLED] = base.enabled
        f.settings.stored[PRIMARY] = base.primary
        val writes = f.settings.writes.size
        assertEquals(OperationResult.AlreadyRestored, f.switcher.previewAndRestore())
        assertEquals(writes, f.settings.writes.size)
        assertNull(f.backup)
        assertNull(f.store.load().undo)
    }

    @Test fun restoreChecksAllThreeKeysNotOnlyWrittenOnes() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.beforeWrite = { if (it == PRIMARY) f.settings.stored[AUTOFILL] = Present(BW_AF.flatten()) }
        val result = f.switcher.previewAndRestore() as OperationResult.Mismatch
        assertFalse(result.blockedNewChange)
        assertNotNull(f.backup)
        assertTrue(f.settings.writes.none { it.first == AUTOFILL })
    }

    @Test fun finalizeCommitFailureKeepsRecheckEntry() = runTest {
        val f = fixture()
        f.failClearing()
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
        assertNotNull(f.pendingCheck)
        assertNull(f.store.load().undo)
        f.stopFailing()
        val writes = f.settings.writes.size
        assertTrue(f.switcher.recheck() is OperationResult.Verified)
        assertNotNull(f.store.load().undo)
        assertEquals(writes, f.settings.writes.size)
    }

    // 待核对的是通行密钥改动，撤销记录仍是更早的密码填充改动
    private suspend fun Fixture.clearPrimaryWithFailedFinalizeAfterAutofillChange() {
        assertTrue(switcher.apply(ChangeTarget(autofill = BW_AF)) is OperationResult.Verified)
        failClearing()
        assertTrue(switcher.apply(ChangeTarget(clearPrimary = true)) is OperationResult.Verified)
        assertNotNull(pendingCheck)
        assertEquals(ChangeKind.AUTOFILL, store.load().undo!!.kind)
        stopFailing()
    }

    @Test fun undoDoesNotFallThroughToOlderRecordAfterFailedFinalize() = runTest {
        val f = fixture()
        f.clearPrimaryWithFailedFinalizeAfterAutofillChange()
        f.settings.stored[PRIMARY] = Present(X.flatten())
        val writes = f.settings.writes.size
        // 不能拿更早的撤销记录去写密码填充
        val result = f.switcher.undo()
        assertTrue("$result, new writes ${f.settings.writes.drop(writes)}", result is OperationResult.ChangedElsewhere)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(Present(BW_AF.flatten()), f.settings[AUTOFILL])
        assertNull(f.pendingCheck)
        assertNull(f.store.load().undo)
    }

    // 分两次提交时，后一次失败会留下更早的撤销记录，再点撤销就会落到它上面
    @Test fun undoChangedElsewhereClearsPendingAndUndoAtomically() = runTest {
        val f = fixture()
        f.clearPrimaryWithFailedFinalizeAfterAutofillChange()
        f.settings.stored[PRIMARY] = Present(X.flatten())
        val writes = f.settings.writes.size
        val pending = f.pendingCheck
        val undo = f.store.load().undo
        f.file.shouldFail = { it[KEY_PENDING] == null && it[KEY_UNDO] == null }
        val failed = f.switcher.undo()
        assertTrue("$failed, new writes ${f.settings.writes.drop(writes)}", failed is OperationResult.Failed)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(pending, f.pendingCheck)
        assertEquals(undo, f.store.load().undo)

        f.stopFailing()
        val result = f.switcher.undo()
        assertTrue("$result, new writes ${f.settings.writes.drop(writes)}", result is OperationResult.ChangedElsewhere)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(Present(BW_AF.flatten()), f.settings[AUTOFILL])
        assertNull(f.pendingCheck)
        assertNull(f.store.load().undo)
    }

    @Test fun undoWithUnfinishedChangeStillInEffectUndoesOnlyThatChange() = runTest {
        val f = fixture()
        f.clearPrimaryWithFailedFinalizeAfterAutofillChange()
        // 先收尾这次改动，再撤销它
        val writes = f.settings.writes.size
        assertEquals(ChangeKind.UNDO, (f.switcher.undo() as OperationResult.Verified).kind)
        assertEquals(Present(X.flatten()), f.settings[PRIMARY])
        assertEquals(Present(BW_AF.flatten()), f.settings[AUTOFILL])
        assertEquals(listOf(PRIMARY), f.settings.writes.drop(writes).map { it.first })
        assertNull(f.pendingCheck)
        assertNull(f.store.load().undo)
    }

    @Test fun recheckAfterFailedFinalizeThenUndoRevertsOnlyThatChange() = runTest {
        val f = fixture()
        f.clearPrimaryWithFailedFinalizeAfterAutofillChange()
        assertTrue(f.switcher.recheck() is OperationResult.Verified)
        assertEquals(ChangeKind.PASSKEY, f.store.load().undo!!.kind)
        val writes = f.settings.writes.size
        assertEquals(ChangeKind.UNDO, (f.switcher.undo() as OperationResult.Verified).kind)
        assertEquals(listOf(PRIMARY), f.settings.writes.drop(writes).map { it.first })
        assertEquals(Present(X.flatten()), f.settings[PRIMARY])
        assertEquals(Present(BW_AF.flatten()), f.settings[AUTOFILL])
    }

    @Test fun undoAfterKilledChangeThatNeverLandedWritesNothing() = runTest {
        val f = fixture()
        assertTrue(f.switcher.apply(ChangeTarget(autofill = BW_AF)) is OperationResult.Verified)
        f.settings.beforeWrite = { if (it == PRIMARY) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(clearPrimary = true)) }
        assertNotNull(f.pendingCheck)
        val writes = f.settings.writes.size
        val result = f.reopened().undo()
        assertTrue("$result, new writes ${f.settings.writes.drop(writes)}", result is OperationResult.ChangedElsewhere)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(Present(BW_AF.flatten()), f.settings[AUTOFILL])
        assertNull(f.pendingCheck)
        assertNull(f.store.load().undo)
    }

    @Test fun interruptedUndoThatWroteNothingCanBeRetried() = runTest {
        val f = fixture()
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
        f.settings.beforeWrite = { throw Killed() }
        interrupted { f.switcher.undo() }
        assertEquals(ChangeKind.UNDO, f.pendingCheck!!.kind)
        assertEquals(ChangeKind.UNDO, (f.reopened().undo() as OperationResult.Verified).kind)
        val now = f.settings.snapshot()
        for (key in listOf(ENABLED, PRIMARY, AUTOFILL)) assertTrue(restoredSame(now[key], base[key]))
        assertNull(f.pendingCheck)
    }

    @Test fun recheckThenAcceptDropsOlderUndoRecord() = runTest {
        val f = fixture()
        f.clearPrimaryWithFailedFinalizeAfterAutofillChange()
        f.settings.stored[PRIMARY] = Present(X.flatten())
        val mismatch = f.switcher.recheck() as OperationResult.Mismatch
        val writes = f.settings.writes.size
        assertTrue(acceptPendingChange(f.store, f.log, mismatch.conflict.actual))
        assertNull(f.pendingCheck)
        assertNull(f.store.load().undo)
        val result = f.switcher.undo()
        assertEquals("$result, new writes ${f.settings.writes.drop(writes)}", OperationResult.NothingToUndo, result)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(Present(BW_AF.flatten()), f.settings[AUTOFILL])
    }

    // 首选已是改动前的值，撤回不需要写入
    @Test fun recheckThenRevertDropsOlderUndoRecord() = runTest {
        val f = fixture()
        f.clearPrimaryWithFailedFinalizeAfterAutofillChange()
        f.settings.stored[PRIMARY] = Present(X.flatten())
        val mismatch = f.switcher.recheck() as OperationResult.Mismatch
        val writes = f.settings.writes.size
        assertEquals(ChangeKind.REVERT, (f.switcher.revertPending(mismatch.conflict.actual) as OperationResult.Verified).kind)
        assertNull(f.pendingCheck)
        assertNull(f.store.load().undo)
        val result = f.switcher.undo()
        assertEquals("$result, new writes ${f.settings.writes.drop(writes)}", OperationResult.NothingToUndo, result)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(Present(BW_AF.flatten()), f.settings[AUTOFILL])
    }

    @Test fun halfWrittenUnifyAcceptedThenUndoTouchesNothing() = runTest {
        val f = fixture()
        assertTrue(f.switcher.apply(ChangeTarget(autofill = BW_AF)) is OperationResult.Verified)
        f.settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(OP, OP_AF)) }
        val again = f.reopened()
        val mismatch = again.recheck() as OperationResult.Mismatch
        assertEquals(ChangeKind.UNIFY, mismatch.conflict.record.kind)
        val writes = f.settings.writes.size
        assertTrue(acceptPendingChange(f.store, f.log, mismatch.conflict.actual))
        val result = again.undo()
        assertEquals("$result, new writes ${f.settings.writes.drop(writes)}", OperationResult.NothingToUndo, result)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(Present(BW_AF.flatten()), f.settings[AUTOFILL])
        assertEquals(Present(OP.flatten()), f.settings[PRIMARY])
    }

    @Test fun newChangeAfterClearedUnfinishedChangeDropsOlderUndo() = runTest {
        val f = fixture()
        assertTrue(f.switcher.apply(ChangeTarget(autofill = BW_AF)) is OperationResult.Verified)
        f.settings.beforeWrite = { if (it == ENABLED) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(passkey = OP)) }
        assertNotNull(f.pendingCheck)
        assertNotNull(f.store.load().undo)
        val writes = f.settings.writes.size
        val again = f.reopened()
        // 清掉上一次改动后，目标已是当前值
        assertTrue(again.apply(ChangeTarget(passkey = X)) is OperationResult.NoChange)
        assertNull(f.pendingCheck)
        assertNull(f.store.load().undo)
        assertEquals(OperationResult.NothingToUndo, again.undo())
        assertEquals(writes, f.settings.writes.size)
    }

    @Test fun interruptedRevertHasAlreadyDroppedOlderUndo() = runTest {
        val f = fixture()
        assertTrue(f.switcher.apply(ChangeTarget(passkey = BW)) is OperationResult.Verified)
        val again = f.halfWrittenUnify()
        assertNotNull(f.store.load().undo)
        f.settings.beforeWrite = { throw Killed() }
        interrupted { again.revertPending(f.settings.snapshot()) }
        assertEquals(ChangeKind.REVERT, f.pendingCheck!!.kind)
        assertNull(f.store.load().undo)
    }

    @Test fun revertRollbackKeepsPendingAndOlderUndo() = runTest {
        val f = fixture()
        assertTrue(f.switcher.apply(ChangeTarget(passkey = BW)) is OperationResult.Verified)
        val undo = f.store.load().undo
        assertNotNull(undo)
        val again = f.halfWrittenUnify()
        val original = f.pendingCheck
        f.settings.failWritesOn = setOf(ENABLED)
        val result = again.revertPending(f.settings.snapshot()) as OperationResult.Failed
        assertEquals(RollbackResult.Succeeded, result.rollback)
        assertEquals(original, f.pendingCheck)
        assertEquals(undo, f.store.load().undo)
    }

    @Test fun acceptOfInterruptedUndoKeepsUndoRecord() = runTest {
        val f = fixture()
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
        val undo = f.store.load().undo
        assertNotNull(undo)
        f.settings.beforeWrite = { if (it == PRIMARY) throw Killed() }
        interrupted { f.switcher.undo() }
        val mismatch = f.reopened().recheck() as OperationResult.Mismatch
        assertEquals(ChangeKind.UNDO, mismatch.conflict.record.kind)
        assertTrue(acceptPendingChange(f.store, f.log, mismatch.conflict.actual))
        assertNull(f.pendingCheck)
        assertEquals(undo, f.store.load().undo)
    }

    @Test fun newChangeAfterVerifiablePendingFinalizesItFirst() = runTest {
        val f = fixture()
        f.settings.beforeRead = { if (f.settings.writes.size == 2) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(passkey = OP)) }
        val result = f.reopened().apply(ChangeTarget(autofill = BW_AF)) as OperationResult.Verified
        assertEquals(ChangeKind.AUTOFILL, result.kind)
        assertEquals(base, f.backup!!.snapshot)
        val undo = f.store.load().undo!!
        assertEquals(ChangeKind.AUTOFILL, undo.kind)
        assertEquals(listOf(AUTOFILL), undo.changes.map { it.key })
    }

    @Test fun newChangeAfterNothingWrittenClearsRecordAndContinues() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == ENABLED) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(passkey = OP)) }
        assertNotNull(f.pendingCheck)
        val result = f.reopened().apply(ChangeTarget(passkey = BW)) as OperationResult.Verified
        assertEquals(ChangeKind.PASSKEY, result.kind)
    }

    @Test fun interruptedFirstChangeLeavesNoStaleBackup() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == ENABLED) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(passkey = OP)) }
        assertNotNull(f.backup)
        assertTrue(f.pendingCheck!!.createdBackup)

        val again = f.reopened()
        assertTrue(again.apply(ChangeTarget(passkey = X)) is OperationResult.NoChange)
        assertNull(f.pendingCheck)
        assertNull(f.backup)

        f.settings.stored[ENABLED] = changedElsewhere.enabled
        f.settings.stored[PRIMARY] = changedElsewhere.primary
        assertTrue(again.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
        assertEquals(changedElsewhere, f.backup!!.snapshot)
        assertTrue(again.previewAndRestore() is OperationResult.Verified)
        assertEquals(changedElsewhere, again.readCurrent())
    }

    @Test fun interruptedLaterChangeKeepsEarlierBackup() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.beforeWrite = { if (it == ENABLED) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(passkey = BW)) }
        assertTrue(f.reopened().apply(ChangeTarget(autofill = BW_AF)) is OperationResult.Verified)
        assertEquals(base, f.backup!!.snapshot)
    }

    @Test fun interruptedUndoOfFirstChangeKeepsBackup() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.beforeWrite = { if (it == ENABLED) throw Killed() }
        interrupted { f.switcher.undo() }
        assertTrue(f.reopened().apply(ChangeTarget(autofill = BW_AF)) is OperationResult.Verified)
        // 系统仍是第一次改动之后的样子，备份还要用
        assertEquals(base, f.backup!!.snapshot)
    }

    @Test fun interruptedRevertThatWroteNothingKeepsBackup() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(OP, BW_AF)) }
        val again = f.reopened()
        // 撤回记录已落盘，但一项都没写进去
        val revert = planBackTo(again.readCurrent(), f.pendingCheck!!, ChangeKind.REVERT)
        assertTrue(revert.createdBackup)
        assertTrue(f.store.commit(f.store.load().copy(pending = revert)))
        val writes = f.settings.writes.size
        // 系统仍是统一写了一半的样子，新改动要被拦下
        val result = again.apply(ChangeTarget(passkey = BW)) as OperationResult.Mismatch
        assertTrue(result.blockedNewChange)
        assertEquals(revert, result.conflict.record)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(revert, f.pendingCheck)
        assertEquals(base, f.backup!!.snapshot)
    }

    private suspend fun Fixture.halfWrittenUnify(): CredentialSwitcher {
        settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { switcher.apply(ChangeTarget(OP, BW_AF)) }
        return reopened()
    }

    @Test fun unconfirmedRevertStillBlocksTheNextChange() = runTest {
        val f = fixture()
        val again = f.halfWrittenUnify()
        f.settings.beforeWrite = { f.settings.connected = false }
        f.settings.reconnectSucceeds = false
        assertTrue(again.revertPending(f.settings.snapshot()) is OperationResult.Failed)
        val revert = f.pendingCheck!!
        assertEquals(ChangeKind.REVERT, revert.kind)
        f.settings.beforeWrite = null
        f.settings.reconnectSucceeds = true
        f.settings.connected = true
        val writes = f.settings.writes.size
        val blocked = again.apply(ChangeTarget(passkey = BW)) as OperationResult.Mismatch
        assertTrue(blocked.blockedNewChange)
        assertEquals(ChangeKind.REVERT, blocked.conflict.record.kind)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(revert, f.pendingCheck)
        assertEquals(base, f.backup!!.snapshot)
        // 统一新建的备份随撤回完成一起清除
        assertEquals(ChangeKind.REVERT, (again.revertPending(blocked.conflict.actual) as OperationResult.Verified).kind)
        assertEquals(base, again.readCurrent())
        assertNull(f.pendingCheck)
        assertNull(f.backup)
    }

    @Test fun secondRevertDoesNotReapplyTheHalfWrittenChange() = runTest {
        val f = fixture()
        val again = f.halfWrittenUnify()
        // 模拟写入被系统静默忽略
        f.settings.readOverride = { key, value -> if (key == PRIMARY) Present(OP.flatten()) else value }
        // 用户看到的是经过系统改写的值
        val first = again.revertPending(again.readCurrent()) as OperationResult.Mismatch
        assertEquals(ChangeKind.REVERT, first.conflict.record.kind)
        assertEquals(base.enabled, f.settings[ENABLED])
        val writes = f.settings.writes.size
        // 只写首选，不把统一写了一半的值写回去
        val second = again.revertPending(first.conflict.actual) as OperationResult.Mismatch
        assertFalse(second.blockedNewChange)
        assertEquals(ChangeKind.REVERT, second.conflict.record.kind)
        assertEquals(listOf(PRIMARY to base.primary), f.settings.writes.drop(writes))
        assertEquals(base.enabled, f.settings[ENABLED])
        assertEquals(ChangeKind.REVERT, f.pendingCheck!!.kind)
        assertEquals(base, f.backup!!.snapshot)
    }

    @Test fun retriedRevertEndsBeforeTheOriginalChange() = runTest {
        val f = fixture()
        val again = f.halfWrittenUnify()
        f.settings.readOverride = { key, value -> if (key == PRIMARY) Present(OP.flatten()) else value }
        val first = again.revertPending(again.readCurrent()) as OperationResult.Mismatch
        // 首选那次写入其实没生效，读到的仍是用户看到的值
        f.settings.readOverride = null
        f.settings.stored[PRIMARY] = Present(OP.flatten())
        assertEquals(ChangeKind.REVERT, (again.revertPending(first.conflict.actual) as OperationResult.Verified).kind)
        assertEquals(base, again.readCurrent())
        assertNull(f.pendingCheck)
        assertNull(f.backup)
    }

    @Test fun retriedRevertWithNothingLeftToWriteFinishes() = runTest {
        val f = fixture()
        val again = f.halfWrittenUnify()
        f.settings.readOverride = { key, value -> if (key == PRIMARY) Present(OP.flatten()) else value }
        val first = again.revertPending(again.readCurrent()) as OperationResult.Mismatch
        // 其实已回到统一之前，但与用户看到的不同，要先重新选择
        f.settings.readOverride = null
        val writes = f.settings.writes.size
        val changed = again.revertPending(first.conflict.actual) as OperationResult.Mismatch
        assertTrue(changed.changedSinceShown)
        assertEquals(ChangeKind.REVERT, (again.revertPending(changed.conflict.actual) as OperationResult.Verified).kind)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(base, again.readCurrent())
        assertNull(f.pendingCheck)
        assertNull(f.backup)
    }

    @Test fun revertWriteFailureWithConfirmedRollbackRestoresTheOriginalRecord() = runTest {
        val f = fixture()
        val again = f.halfWrittenUnify()
        val original = f.pendingCheck
        f.settings.failWritesOn = setOf(ENABLED)
        val result = again.revertPending(f.settings.snapshot()) as OperationResult.Failed
        assertEquals(RollbackResult.Succeeded, result.rollback)
        // 系统仍是统一写了一半的样子，待核对的仍是原来那次统一
        assertEquals(original, f.pendingCheck)
        assertEquals(base, f.backup!!.snapshot)
        assertEquals(setOf(X, OP), f.settings[ENABLED].components())
    }

    @Test fun clearingAStaleRecordThatFailsStopsTheNewChange() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.beforeWrite = { if (it == ENABLED) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(passkey = BW)) }
        val writes = f.settings.writes.size
        f.failClearing()
        assertTrue(f.reopened().apply(ChangeTarget(autofill = BW_AF)) is OperationResult.Failed)
        assertEquals(writes, f.settings.writes.size)
        assertNotNull(f.pendingCheck)
    }

    @Test fun unreadableStateBlocksNewChange() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == ENABLED) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(passkey = OP)) }
        f.settings.connected = false
        f.settings.reconnectSucceeds = false
        val result = f.reopened().apply(ChangeTarget(passkey = BW)) as OperationResult.Failed
        assertEquals(RollbackResult.NotNeeded, result.rollback)
        assertNotNull(f.pendingCheck)
        assertTrue(f.settings.writes.isEmpty())
    }

    @Test fun v1SwitchRecordChecksOnlyPasskeyKeys() = runTest {
        val f = fixture(
            CredentialSnapshot(Present("$GMS:$KP"), Present(KP), Present(BW_AF.flatten())),
            file = mapOf("backup" to V1_BACKUP, "pending_check" to V1_PENDING_SWITCH),
        )
        assertEquals(ChangeKind.PASSKEY, (f.switcher.recheck() as OperationResult.Verified).kind)
        assertEquals(listOf(ENABLED, PRIMARY), f.store.load().undo!!.changes.map { it.key })
    }

    @Test fun v1RestoreRecordFinalizesLikeRestore() = runTest {
        val f = fixture(V1_MODEL, file = mapOf("backup" to V1_BACKUP, "pending_check" to V1_PENDING_RESTORE))
        assertEquals(ChangeKind.RESTORE, (f.switcher.recheck() as OperationResult.Verified).kind)
        assertNull(f.backup)
        assertNull(f.store.load().undo)
    }

    @Test fun v1RestoreRecordMismatchCannotRevert() = runTest {
        val f = fixture(
            V1_MODEL.copy(primary = Present(KP)),
            file = mapOf("backup" to V1_BACKUP, "pending_check" to V1_PENDING_RESTORE),
        )
        val result = f.switcher.recheck() as OperationResult.Mismatch
        assertFalse(result.conflict.record.canRevert)
    }

    // 旧格式的撤销记录里每一项都写过，要全部撤销
    @Test fun legacyUndoRecordStillUndoesEveryKey() = runTest {
        val after = CredentialSnapshot(Present("${X.flatten()}:${OP.flatten()}"), Present(OP.flatten()), Present(BW_AF.flatten()))
        val f = fixture(after)
        val legacy = ChangeRecord(
            ChangeKind.UNIFY,
            listOf(
                KeyChange(ENABLED, base.enabled, after.enabled, Match.SAME),
                KeyChange(PRIMARY, base.primary, after.primary, Match.SAME),
                KeyChange(AUTOFILL, base.autofill, after.autofill, Match.SAME),
            ),
            createdBackup = true,
        )
        assertTrue(f.store.commit(PersistedState(backup = Backup(base, 1000L), undo = legacy)))
        assertEquals(ChangeKind.UNDO, (f.switcher.undo() as OperationResult.Verified).kind)
        assertEquals(listOf(ENABLED to base.enabled, PRIMARY to base.primary, AUTOFILL to base.autofill), f.settings.writes)
        assertEquals(base, f.settings.snapshot())
        assertNull(f.store.load().undo)
    }

    @Test fun previewListsEachKeyAndBackupTime() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        val writes = f.settings.writes.size
        // 时间取自备份，不是重开后的当前时间
        val result = f.reopened().previewRestore() as OperationResult.ConfirmRestore
        assertFalse(result.changedSincePreview)
        val preview = result.preview
        assertEquals(1000L, preview.backupAtMillis)
        assertEquals(listOf(ENABLED, PRIMARY, AUTOFILL), preview.rows.map { it.key })
        assertEquals(listOf(true, true, false), preview.rows.map { it.changes })
        assertEquals(listOf(base.enabled, base.primary, base.autofill), preview.rows.map { it.target })
        assertEquals(f.switcher.readCurrent(), preview.current)
        assertEquals(writes, f.settings.writes.size)
        assertNotNull(f.backup)
    }

    @Test fun previewWithNothingToRestoreClearsBackup() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        f.settings.stored[ENABLED] = base.enabled
        f.settings.stored[PRIMARY] = base.primary
        val writes = f.settings.writes.size
        assertEquals(OperationResult.AlreadyRestored, f.switcher.previewRestore())
        assertEquals(writes, f.settings.writes.size)
        assertNull(f.backup)
        assertNull(f.store.load().undo)
    }

    @Test fun previewWithoutBackupIsNoBackup() = runTest {
        val f = fixture()
        assertEquals(OperationResult.NoBackup, f.switcher.previewRestore())
        assertTrue(f.settings.writes.isEmpty())
    }

    @Test fun previewAfterInterruptedFirstChangeIsAlreadyRestored() = runTest {
        // 备份是收尾时清掉的，不是丢失，所以不报 NoBackup
        val f = fixture()
        f.settings.beforeWrite = { if (it == ENABLED) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(passkey = OP)) }
        assertNotNull(f.backup)
        assertEquals(OperationResult.AlreadyRestored, f.reopened().previewRestore())
        assertTrue(f.settings.writes.isEmpty())
        assertNull(f.backup)
        assertNull(f.pendingCheck)
    }

    @Test fun previewIsBlockedByUnresolvedRecord() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(OP, BW_AF)) }
        val pending = f.pendingCheck
        val writes = f.settings.writes.size
        val result = f.reopened().previewRestore() as OperationResult.Mismatch
        assertTrue(result.blockedNewChange)
        assertEquals(ChangeKind.UNIFY, result.conflict.record.kind)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(pending, f.pendingCheck)
        assertEquals(base, f.backup!!.snapshot)
    }

    @Test fun confirmingAStalePreviewAsksAgain() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        val first = (f.switcher.previewRestore() as OperationResult.ConfirmRestore).preview
        f.settings.stored[AUTOFILL] = Present(BW_AF.flatten())
        val writes = f.settings.writes.size
        val again = f.switcher.restore(first.current) as OperationResult.ConfirmRestore
        assertTrue(again.changedSincePreview)
        assertEquals(listOf(true, true, true), again.preview.rows.map { it.changes })
        assertEquals(writes, f.settings.writes.size)
        assertEquals(ChangeKind.RESTORE, (f.switcher.restore(again.preview.current) as OperationResult.Verified).kind)
        assertEquals(base, f.switcher.readCurrent())
    }

    @Test fun confirmingAfterChangedBackElsewhereIsAlreadyRestored() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        val preview = (f.switcher.previewRestore() as OperationResult.ConfirmRestore).preview
        f.settings.stored[ENABLED] = base.enabled
        f.settings.stored[PRIMARY] = base.primary
        val writes = f.settings.writes.size
        assertEquals(OperationResult.AlreadyRestored, f.switcher.restore(preview.current))
        assertEquals(writes, f.settings.writes.size)
        assertNull(f.backup)
        assertNull(f.store.load().undo)
    }

    @Test fun confirmingIsBlockedByUnresolvedRecord() = runTest {
        // 预览之后又有改动写了一半，确认时不能按旧预览写入
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        val preview = (f.switcher.previewRestore() as OperationResult.ConfirmRestore).preview
        f.settings.beforeWrite = { if (it == PRIMARY) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(passkey = BW)) }
        val pending = f.pendingCheck
        val writes = f.settings.writes.size
        val result = f.reopened().restore(preview.current) as OperationResult.Mismatch
        assertTrue(result.blockedNewChange)
        assertEquals(ChangeKind.PASSKEY, result.conflict.record.kind)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(pending, f.pendingCheck)
        assertEquals(base, f.backup!!.snapshot)
    }

    @Test fun revertAfterHalfWrittenUnifyRestoresAllThreeKeys() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = BW))           // 先有一条撤销记录
        val before = f.switcher.readCurrent()
        val undoBefore = f.store.load().undo
        val backupBefore = f.backup
        f.settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(OP, BW_AF)) }
        val again = f.reopened()
        val blocked = again.apply(ChangeTarget(passkey = X)) as OperationResult.Mismatch
        assertNotNull(undoBefore)
        assertEquals(undoBefore, f.store.load().undo)
        assertEquals(ChangeKind.REVERT, (again.revertPending(blocked.conflict.actual) as OperationResult.Verified).kind)
        assertEquals(before, again.readCurrent())
        assertNull(f.pendingCheck)
        assertNull(f.store.load().undo)
        // 备份是更早那次改动建的，撤回后仍要保留
        assertEquals(backupBefore, f.backup)
    }

    @Test fun revertOfFirstChangeDropsTheBackupItCreated() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(OP, BW_AF)) }
        assertTrue(f.pendingCheck!!.createdBackup)
        val again = f.reopened()
        val blocked = again.apply(ChangeTarget(passkey = X)) as OperationResult.Mismatch
        assertEquals(ChangeKind.REVERT, (again.revertPending(blocked.conflict.actual) as OperationResult.Verified).kind)
        assertEquals(base, again.readCurrent())
        // 备份是被撤回的操作新建的，要一起清除
        assertNull(f.backup)
        assertNull(f.pendingCheck)
    }

    @Test fun revertOfInterruptedUndoKeepsBackup() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = OP))
        val afterChange = f.switcher.readCurrent()
        f.settings.beforeWrite = { if (it == PRIMARY) throw Killed() }
        interrupted { f.switcher.undo() }
        val again = f.reopened()
        val blocked = again.apply(ChangeTarget(passkey = BW)) as OperationResult.Mismatch
        assertEquals(ChangeKind.REVERT, (again.revertPending(blocked.conflict.actual) as OperationResult.Verified).kind)
        // 撤回的是撤销，系统回到第一次改动之后，备份还要用
        assertEquals(afterChange, again.readCurrent())
        assertEquals(base, f.backup!!.snapshot)
    }

    @Test fun revertWhenAlreadyBackClearsRecord() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(OP, BW_AF)) }
        f.settings.stored[ENABLED] = base.enabled
        f.settings.stored[PRIMARY] = base.primary
        val writes = f.settings.writes.size
        assertEquals(ChangeKind.REVERT, (f.reopened().revertPending(f.settings.snapshot()) as OperationResult.Verified).kind)
        assertEquals(writes, f.settings.writes.size)
        assertNull(f.pendingCheck)
        // 不需要写入时，也要清除统一新建的备份
        assertNull(f.backup)
    }

    @Test fun revertInterruptedCanBeRechecked() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(OP, BW_AF)) }
        val again = f.reopened()
        var attempts = 0
        f.settings.beforeWrite = { if (++attempts == 2) throw Killed() }
        interrupted { again.revertPending(f.settings.snapshot()) }
        // 重新核对的是撤回本身，不是原操作
        assertEquals(ChangeKind.REVERT, f.pendingCheck!!.kind)
        when (val result = f.reopened().recheck()) {
            is OperationResult.Verified -> assertEquals(ChangeKind.REVERT, result.kind)
            is OperationResult.Mismatch -> assertEquals(ChangeKind.REVERT, result.conflict.record.kind)
            else -> throw AssertionError("unexpected $result")
        }
    }

    @Test fun revertIsRefusedForV1RestoreRecord() = runTest {
        val f = fixture(
            V1_MODEL.copy(primary = Present(KP)),
            file = mapOf("backup" to V1_BACKUP, "pending_check" to V1_PENDING_RESTORE),
        )
        val pending = f.pendingCheck
        assertNotNull(pending)
        val result = f.switcher.revertPending(f.settings.snapshot()) as OperationResult.Failed
        assertEquals(FailureCause.Message.CANNOT_REVERT, result.cause)
        assertEquals(RollbackResult.NotNeeded, result.rollback)
        assertTrue(f.settings.writes.isEmpty())
        assertEquals(pending, f.pendingCheck)
    }

    @Test fun revertWithoutRecordIsNothingToCheck() = runTest {
        val f = fixture()
        assertEquals(OperationResult.NothingToCheck, f.switcher.revertPending(f.settings.snapshot()))
        assertTrue(f.settings.writes.isEmpty())
    }

    @Test fun revertDoesNotOverwriteValueChangedAfterShown() = runTest {
        // 必须与 OP_AF 不同，否则写完前两项就已核对通过，不算写了一半
        val start = base.copy(autofill = Present(X_AF.flatten()))
        val f = fixture(start)
        assertTrue(f.store.commit(f.store.load().copy(pending = planChange(start, ChangeTarget(OP, OP_AF)))))
        f.settings.stored[ENABLED] = Present("${X.flatten()}:${OP.flatten()}")
        f.settings.stored[PRIMARY] = Present(OP.flatten())
        val shown = (f.switcher.recheck() as OperationResult.Mismatch).conflict.actual
        f.settings.stored[AUTOFILL] = Present(BW_AF.flatten())
        val again = f.switcher.revertPending(shown) as OperationResult.Mismatch
        assertTrue(again.changedSinceShown)
        assertEquals(Present(BW_AF.flatten()), again.conflict.actual.autofill)
        assertTrue(f.settings.writes.isEmpty()); assertNotNull(f.pendingCheck)
        assertEquals(ChangeKind.REVERT, (f.switcher.revertPending(again.conflict.actual) as OperationResult.Verified).kind)
    }

    @Test fun revertIgnoresChangesOutsideTheRecord() = runTest {
        val f = fixture()
        assertTrue(f.store.commit(f.store.load().copy(pending = planChange(base, ChangeTarget(passkey = OP)))))
        f.settings.stored[ENABLED] = Present("${X.flatten()}:${OP.flatten()}")
        val shown = (f.switcher.recheck() as OperationResult.Mismatch).conflict.actual
        f.settings.stored[AUTOFILL] = Present(BW_AF.flatten())
        val result = f.switcher.revertPending(shown) as OperationResult.Verified
        assertEquals(ChangeKind.REVERT, result.kind)
        assertEquals(listOf(ENABLED to base.enabled), f.settings.writes)
        assertEquals(Present(BW_AF.flatten()), f.settings[AUTOFILL])
        assertNull(f.pendingCheck)
    }

    @Test fun retryRevertAlsoChecksShownValues() = runTest {
        val f = fixture()
        val again = f.halfWrittenUnify()
        val revert = planBackTo(again.readCurrent(), f.pendingCheck!!, ChangeKind.REVERT)
        assertTrue(f.store.commit(f.store.load().copy(pending = revert)))
        val shown = (again.recheck() as OperationResult.Mismatch).conflict.actual
        f.settings.stored[PRIMARY] = Present(BW.flatten())
        val writes = f.settings.writes.size
        val result = again.revertPending(shown) as OperationResult.Mismatch
        assertTrue(result.changedSinceShown)
        assertFalse(result.blockedNewChange)
        assertEquals(revert, result.conflict.record)
        assertEquals(Present(BW.flatten()), result.conflict.actual.primary)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(revert, f.pendingCheck)
    }

    @Test fun acceptClearsRecordWithoutWriting() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(OP, BW_AF)) }
        val again = f.reopened()
        val mismatch = again.recheck() as OperationResult.Mismatch
        val writes = f.settings.writes.size
        assertTrue(acceptPendingChange(f.store, f.log, mismatch.conflict.actual))
        assertNull(f.pendingCheck)
        // 系统已被改了一部分，备份仍是有效的恢复点
        assertEquals(base, f.backup!!.snapshot)
        assertEquals(writes, f.settings.writes.size)
        assertTrue(again.apply(ChangeTarget(passkey = BW)) is OperationResult.Verified)
    }

    @Test fun acceptOfUserChangeDropsOlderUndoRecord() = runTest {
        val f = fixture()
        f.switcher.apply(ChangeTarget(passkey = BW))
        val undo = f.store.load().undo
        assertNotNull(undo)
        f.settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(OP, BW_AF)) }
        val mismatch = f.reopened().recheck() as OperationResult.Mismatch
        assertEquals(undo, f.store.load().undo)
        assertTrue(acceptPendingChange(f.store, f.log, mismatch.conflict.actual))
        assertNull(f.pendingCheck)
        assertNull(f.store.load().undo)
    }

    @Test fun acceptAfterNothingWrittenDropsTheBackupItCreated() = runTest {
        val f = fixture()
        // 模拟系统静默忽略写入
        f.settings.readOverride = { key, _ -> base[key] }
        val mismatch = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Mismatch
        assertEquals(base, mismatch.conflict.actual)
        assertTrue(acceptPendingChange(f.store, f.log, mismatch.conflict.actual))
        assertNull(f.backup)
        assertNull(f.pendingCheck)
    }

    @Test fun acceptThatIsNotPersistedKeepsRecord() = runTest {
        val f = fixture()
        f.settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(OP, BW_AF)) }
        val mismatch = f.reopened().recheck() as OperationResult.Mismatch
        val pending = f.pendingCheck
        f.failClearing()
        assertFalse(acceptPendingChange(f.store, f.log, mismatch.conflict.actual))
        assertEquals(pending, f.pendingCheck)
        assertNotNull(f.backup)
    }

    // 统一为 OP 时只需写首选
    private val opAlreadyEnabled = CredentialSnapshot(
        Present("${X.flatten()}:${OP.flatten()}"),
        Present(X.flatten()),
        Present(OP_AF.flatten()),
    )

    @Test fun unifyFlagsSatisfiedKeysChangedDuringWrite() = runTest {
        val start = opAlreadyEnabled
        val f = fixture(start)
        f.settings.beforeWrite = { key ->
            if (key == PRIMARY) { f.settings.stored[ENABLED] = Present(X.flatten()); f.settings.stored[AUTOFILL] = Present(BW_AF.flatten()) }
        }
        val result = f.switcher.apply(ChangeTarget(OP, OP_AF))
        assertFalse((result as OperationResult.Mismatch).blockedNewChange)
        assertEquals(listOf(PRIMARY to Present(OP.flatten())), f.settings.writes)
        assertNotNull(f.pendingCheck)
    }

    @Test fun passkeySwitchFlagsTargetDroppedFromEnabledList() = runTest {
        val f = fixture(opAlreadyEnabled)
        f.settings.beforeWrite = { key -> if (key == PRIMARY) f.settings.stored[ENABLED] = Present(X.flatten()) }
        val result = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Mismatch
        assertFalse(result.blockedNewChange)
        assertEquals(Present(X.flatten()), result.conflict.actual.enabled)
        assertEquals(listOf(PRIMARY to Present(OP.flatten())), f.settings.writes)
        assertNotNull(f.pendingCheck)
    }

    @Test fun satisfiedKeysThatStayAreVerifiedAndUndoTouchesOnlyWritten() = runTest {
        val f = fixture(opAlreadyEnabled)
        assertEquals(ChangeKind.UNIFY, (f.switcher.apply(ChangeTarget(OP, OP_AF)) as OperationResult.Verified).kind)
        assertEquals(listOf(PRIMARY to Present(OP.flatten())), f.settings.writes)
        assertEquals(listOf(PRIMARY), f.store.load().undo!!.changes.map { it.key })
        // 撤销只写回首选，不动启用列表
        val enabledElsewhere = Present("${X.flatten()}:${OP.flatten()}:${BW.flatten()}")
        f.settings.stored[ENABLED] = enabledElsewhere
        assertEquals(ChangeKind.UNDO, (f.switcher.undo() as OperationResult.Verified).kind)
        assertEquals(Present(X.flatten()), f.settings[PRIMARY])
        assertEquals(enabledElsewhere, f.settings[ENABLED])
        assertTrue(BW in f.settings[ENABLED].components())
        assertEquals(listOf(PRIMARY to Present(OP.flatten()), PRIMARY to Present(X.flatten())), f.settings.writes)
    }

    @Test fun revertLeavesUnwrittenKeysAlone() = runTest {
        val start = opAlreadyEnabled
        val f = fixture(start)
        assertTrue(f.store.commit(f.store.load().copy(pending = planChange(start, ChangeTarget(OP, OP_AF)))))
        f.settings.stored[PRIMARY] = Present(OP.flatten())
        f.settings.stored[AUTOFILL] = Present(BW_AF.flatten())
        val mismatch = f.switcher.recheck() as OperationResult.Mismatch
        assertEquals(Present(BW_AF.flatten()), mismatch.conflict.actual.autofill)
        assertEquals(ChangeKind.REVERT, (f.switcher.revertPending(mismatch.conflict.actual) as OperationResult.Verified).kind)
        assertEquals(listOf(PRIMARY to Present(X.flatten())), f.settings.writes)
        assertEquals(Present(BW_AF.flatten()), f.settings[AUTOFILL])
        assertNull(f.pendingCheck)
    }

    // 只看写入范围：只核对的项在别处变了，不算这次操作生效
    @Test fun untouchedRecordIsDroppedEvenIfVerifyOnlyKeyChanged() = runTest {
        val start = opAlreadyEnabled
        val f = fixture(start)
        assertTrue(f.store.commit(f.store.load().copy(pending = planChange(start, ChangeTarget(OP, OP_AF)))))
        f.settings.stored[AUTOFILL] = Present(BW_AF.flatten())
        // 用一次新操作触发收尾：重新核对不会走到这一步
        assertTrue(f.switcher.apply(ChangeTarget(autofill = BW_AF)) is OperationResult.NoChange)
        assertNull(f.pendingCheck)
        assertTrue(f.settings.writes.isEmpty())
    }

    @Test fun rollbackSucceedsWhenOnlyVerifyOnlyKeyChanged() = runTest {
        val f = fixture(opAlreadyEnabled)
        f.settings.beforeWrite = { key -> if (key == PRIMARY) f.settings.stored[AUTOFILL] = Present(BW_AF.flatten()) }
        f.settings.failWritesOn = setOf(PRIMARY)
        val result = f.switcher.apply(ChangeTarget(OP, OP_AF)) as OperationResult.Failed
        assertEquals(RollbackResult.Succeeded, result.rollback)
        assertEquals(Present(X.flatten()), f.settings[PRIMARY])
        assertEquals(Present(BW_AF.flatten()), f.settings[AUTOFILL])
        assertNull(f.pendingCheck)
    }

    @Test fun verifyOnlyEnabledToleratesOtherSpelling() = runTest {
        // 模拟系统改写格式并调换顺序
        val start = opAlreadyEnabled.copy(enabled = Present("${X.flatten()}:com.onepassword.android/.CredentialService"))
        val f = fixture(start)
        f.settings.readOverride = { key, value ->
            if (key == ENABLED && f.settings.writes.isNotEmpty()) Present("${OP.flatten()}:${X.flatten()}") else value
        }
        assertEquals(ChangeKind.PASSKEY, (f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Verified).kind)
        assertEquals(listOf(PRIMARY to Present(OP.flatten())), f.settings.writes)
    }

    @Test fun clearPrimaryKeepsEnabledAndAutofillThenUndoes() = runTest {
        val f = fixture()
        assertEquals(ChangeKind.PASSKEY, (f.switcher.apply(ChangeTarget(clearPrimary = true)) as OperationResult.Verified).kind)
        assertEquals(PRIMARY_NONE, f.settings[PRIMARY])
        assertEquals(base.enabled, f.settings[ENABLED]); assertEquals(base.autofill, f.settings[AUTOFILL])
        assertEquals(ChangeKind.UNDO, (f.switcher.undo() as OperationResult.Verified).kind)
        assertEquals(base.primary, f.settings[PRIMARY])
    }

    @Test fun clearAutofillDeletesOnlyAutofill() = runTest {
        val f = fixture()
        assertEquals(ChangeKind.AUTOFILL, (f.switcher.apply(ChangeTarget(clearAutofill = true)) as OperationResult.Verified).kind)
        assertEquals(listOf(AUTOFILL to Unset), f.settings.writes)
        assertEquals(Unset, f.settings[AUTOFILL])
        assertEquals(base.enabled, f.settings[ENABLED])
        assertEquals(base.primary, f.settings[PRIMARY])
    }

    @Test fun clearAcceptsEmptyStringReadback() = runTest {
        val f = fixture()
        // 模拟系统把删除后的值读成空串
        f.settings.readOverride = { key, value -> if (key == AUTOFILL && value == Unset) Present("") else value }
        assertTrue(f.switcher.apply(ChangeTarget(clearAutofill = true)) is OperationResult.Verified)
        assertEquals(listOf(AUTOFILL to Unset), f.settings.writes)
    }

    // 占位值和空串不能当作相同，撤销要真的写回占位值
    @Test fun undoOfClearedPlaceholderWritesItBack() = runTest {
        val placeholder = Present("credential-provider")
        val f = fixture(base.copy(autofill = placeholder))
        f.settings.readOverride = { key, value -> if (key == AUTOFILL && value == Unset) Present("") else value }
        assertTrue(f.switcher.apply(ChangeTarget(clearAutofill = true)) is OperationResult.Verified)
        assertEquals(ChangeKind.UNDO, (f.switcher.undo() as OperationResult.Verified).kind)
        assertEquals(listOf(AUTOFILL to Unset, AUTOFILL to placeholder), f.settings.writes)
        assertEquals(placeholder, f.settings[AUTOFILL])
    }

    @Test fun clearWhenAlreadyNoneIsNoChange() = runTest {
        val f = fixture(base.copy(primary = Present("")))
        val before = f.store.load()
        assertTrue(f.switcher.apply(ChangeTarget(clearPrimary = true)) is OperationResult.NoChange)
        assertTrue(f.settings.writes.isEmpty())
        assertEquals(before, f.store.load())
        assertNull(f.backup)
        assertNull(f.pendingCheck)
    }

    @Test fun restoreAfterClearKeepsUnsetAndEmptyApart() = runTest {
        val f = fixture(base.copy(primary = Unset))
        f.switcher.apply(ChangeTarget(passkey = OP))
        assertEquals(Unset, f.backup!!.snapshot.primary)
        // 只有首选是空串而不是未设置
        f.settings.stored[ENABLED] = base.enabled
        f.settings.stored[PRIMARY] = Present("")
        f.settings.stored[AUTOFILL] = base.autofill
        val preview = f.switcher.previewRestore() as OperationResult.ConfirmRestore
        assertEquals(listOf(false, true, false), preview.preview.rows.map { it.changes })
        val writes = f.settings.writes.size
        assertEquals(ChangeKind.RESTORE, (f.switcher.restore(preview.preview.current) as OperationResult.Verified).kind)
        assertEquals(listOf(PRIMARY to Unset), f.settings.writes.drop(writes))
        assertEquals(Unset, f.settings[PRIMARY])
        assertNull(f.backup)
    }

    @Test fun interruptedClearIsRecheckedAndUndoable() = runTest {
        val f = fixture()
        assertTrue(f.store.commit(f.store.load().copy(pending = planChange(base, ChangeTarget(clearPrimary = true)))))
        f.settings.stored[PRIMARY] = PRIMARY_NONE
        assertEquals(ChangeKind.PASSKEY, (f.switcher.recheck() as OperationResult.Verified).kind)
        assertNull(f.pendingCheck)
        assertEquals(ChangeKind.UNDO, (f.switcher.undo() as OperationResult.Verified).kind)
        assertEquals(listOf(PRIMARY to base.primary), f.settings.writes)
        assertEquals(base.primary, f.settings[PRIMARY])
    }

    private val xop = base.copy(enabled = Present("${X.flatten()}:${OP.flatten()}"))

    @Test fun togglesWriteOnlyEnabledList() = runTest {
        val f = fixture(xop)
        val result = f.switcher.apply(ChangeTarget(enable = setOf(BW), disable = setOf(OP))) as OperationResult.Verified
        assertEquals(ChangeKind.PASSKEY, result.kind)
        assertEquals(Present("${X.flatten()}:${BW.flatten()}"), f.settings[ENABLED])
        assertEquals(listOf(ENABLED), f.settings.writes.map { it.first })
        assertEquals(xop.primary, f.settings[PRIMARY])
        assertEquals(xop.autofill, f.settings[AUTOFILL])
        assertEquals(Backup(xop, 1000L), f.backup)
        assertNotNull(f.store.load().undo)
    }

    @Test fun togglesUndoRestoresRawList() = runTest {
        val f = fixture(xop)
        assertTrue(f.switcher.apply(ChangeTarget(enable = setOf(BW), disable = setOf(OP))) is OperationResult.Verified)
        assertEquals(ChangeKind.UNDO, (f.switcher.undo() as OperationResult.Verified).kind)
        assertEquals(xop.enabled, f.settings[ENABLED])
    }

    @Test fun togglesAlreadySatisfiedIsNoChange() = runTest {
        val f = fixture(xop)
        assertTrue(f.switcher.apply(ChangeTarget(enable = setOf(OP))) is OperationResult.NoChange)
        assertTrue(f.settings.writes.isEmpty())
        assertNull(f.pendingCheck)
        assertNull(f.backup)
    }

    @Test fun togglesRefuseToDisableCurrentPrimary() = runTest {
        val f = fixture(xop)
        f.settings.stored[PRIMARY] = Present(OP.flatten())
        assertTrue(f.switcher.apply(ChangeTarget(disable = setOf(OP))) is OperationResult.PrimaryWouldBreak)
        assertTrue(f.settings.writes.isEmpty())
        assertNull(f.backup)
        assertNull(f.pendingCheck)
    }

    // 启用列表已含 OP，但写了一半的统一还在，不能当作已是目标值
    @Test fun togglesSettlePendingFirst() = runTest {
        val f = fixture(xop)
        f.settings.beforeWrite = { if (it == AUTOFILL) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(OP, BW_AF)) }
        assertTrue(OP in f.settings[ENABLED].components())
        val writes = f.settings.writes.size
        val result = f.reopened().apply(ChangeTarget(enable = setOf(OP))) as OperationResult.Mismatch
        assertTrue(result.blockedNewChange)
        assertEquals(writes, f.settings.writes.size)
    }

    @Test fun togglesReaddedComponentIsMismatch() = runTest {
        val f = fixture(xop)
        // 模拟系统把关掉的 OP 又加回来
        f.settings.readOverride = { key, value ->
            if (key == ENABLED && f.settings.writes.isNotEmpty()) Present("${(value as Present).raw}:${OP.flatten()}") else value
        }
        val result = f.switcher.apply(ChangeTarget(disable = setOf(OP))) as OperationResult.Mismatch
        assertFalse(result.blockedNewChange)
        assertNotNull(f.pendingCheck)
    }

    @Test fun togglesSystemAddedComponentIsVerified() = runTest {
        val f = fixture(xop)
        // 系统另外加的组件不算失败
        f.settings.readOverride = { key, value ->
            if (key == ENABLED && f.settings.writes.isNotEmpty()) Present("${(value as Present).raw}:extra.pkg/.S") else value
        }
        assertTrue(f.switcher.apply(ChangeTarget(disable = setOf(OP))) is OperationResult.Verified)
    }

    @Test fun togglesKilledBeforeReadbackCanBeRecheckedAndUndone() = runTest {
        val f = fixture(xop)
        f.settings.beforeRead = { if (f.settings.writes.size == 1) throw Killed() }
        interrupted { f.switcher.apply(ChangeTarget(enable = setOf(BW), disable = setOf(OP))) }
        val again = f.reopened()
        assertEquals(ChangeKind.PASSKEY, (again.recheck() as OperationResult.Verified).kind)
        assertNotNull(f.store.load().undo)
        assertEquals(ChangeKind.UNDO, (again.undo() as OperationResult.Verified).kind)
        assertEquals(xop.enabled, f.settings[ENABLED])
    }

    @Test fun undoRefusesWhenItWouldDisableCurrentPrimary() = runTest {
        val f = fixture(base)
        assertTrue(f.switcher.apply(ChangeTarget(enable = setOf(BW))) is OperationResult.Verified)
        f.settings.stored[PRIMARY] = Present(BW.flatten())
        val writes = f.settings.writes.size
        assertTrue(f.switcher.undo() is OperationResult.PrimaryWouldBreak)
        assertEquals(writes, f.settings.writes.size)
        assertNull(f.store.load().undo)
        assertTrue(BW in f.settings[ENABLED].components())
    }

    @Test fun revertRefusesWhenItWouldDisableCurrentPrimary() = runTest {
        val f = fixture(base.copy(enabled = Present("${X.flatten()}:${BW.flatten()}")))
        // 用来确认撤回被拦下时，更早的撤销记录不作废
        assertTrue(f.switcher.apply(ChangeTarget(autofill = BW_AF)) is OperationResult.Verified)
        // 模拟系统把关掉的 BW 又加回来
        f.settings.readOverride = { key, value ->
            if (key == ENABLED && BW !in value.components()) Present("${(value as Present).raw}:${BW.flatten()}") else value
        }
        assertTrue(f.switcher.apply(ChangeTarget(enable = setOf(OP), disable = setOf(BW))) is OperationResult.Mismatch)
        f.settings.readOverride = null
        f.settings.stored[PRIMARY] = Present(OP.flatten())
        val shown = f.settings.snapshot()
        val writes = f.settings.writes.size
        val stored = f.store.load()
        assertNotNull(stored.pending)
        assertNotNull(stored.undo)
        assertTrue(f.switcher.revertPending(shown) is OperationResult.PrimaryWouldBreak)
        assertEquals(writes, f.settings.writes.size)
        assertEquals(stored, f.store.load())
    }

    // 重新选择 OP 只是把它加回启用列表，撤销会让首选失效
    @Test fun undoOfPrimaryRepairIsRefused() = runTest {
        val f = fixture(CredentialSnapshot(Present(X.flatten()), Present(OP.flatten()), base.autofill))
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
        assertTrue(OP in f.settings[ENABLED].components())
        val writes = f.settings.writes.size
        assertTrue(f.switcher.undo() is OperationResult.PrimaryWouldBreak)
        assertEquals(writes, f.settings.writes.size)
        assertNull(f.store.load().undo)
    }

    private fun lockedFixture() = Fixture(base, emptyMap(), checkAdbSecurity = true).also { it.settings.adbSecurityOn = false }

    private suspend fun assertBlocked(prepare: suspend Fixture.() -> Unit, action: suspend Fixture.() -> OperationResult) {
        val f = Fixture(base, emptyMap(), checkAdbSecurity = true)
        f.prepare()
        f.settings.adbSecurityOn = false
        val storedBefore = f.store.load()
        val valuesBefore = f.settings.stored.toMap()
        val writesBefore = f.settings.writes.size
        val result = f.action()
        assertTrue("$result", result is OperationResult.AdbSecurityOff)
        assertEquals(writesBefore, f.settings.writes.size)
        assertEquals(valuesBefore, f.settings.stored.toMap())
        assertEquals(storedBefore, f.store.load())
    }

    @Test fun adbSecurityOffBlocksChangeBeforeAnythingIsWrittenOrStored() = runTest {
        val f = lockedFixture()
        assertEquals(OperationResult.AdbSecurityOff(base), f.switcher.apply(ChangeTarget(passkey = OP)))
        assertTrue(f.settings.writes.isEmpty())
        assertEquals(PersistedState(), f.store.load())
    }

    @Test fun adbSecurityOffBlocksUndo() = runTest {
        assertBlocked({ switcher.apply(ChangeTarget(passkey = OP)) }) { switcher.undo() }
    }

    @Test fun adbSecurityOffBlocksRestoreAlreadyAtPreview() = runTest {
        assertBlocked({ switcher.apply(ChangeTarget(passkey = OP)) }) { switcher.previewRestore() }
    }

    @Test fun adbSecurityOffBlocksConfirmedRestore() = runTest {
        var previewed: CredentialSnapshot? = null
        assertBlocked({
            switcher.apply(ChangeTarget(passkey = OP))
            previewed = (switcher.previewRestore() as OperationResult.ConfirmRestore).preview.current
        }) { switcher.restore(previewed!!) }
    }

    @Test fun adbSecurityOffBlocksRevert() = runTest {
        var shown: CredentialSnapshot? = null
        assertBlocked({
            settings.readOverride = { key, value -> if (key == PRIMARY && settings.writes.isNotEmpty()) Present(BW.flatten()) else value }
            shown = (switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Mismatch).conflict.actual
        }) { switcher.revertPending(shown!!) }
    }

    @Test fun adbSecurityOffDoesNotHideThatNothingNeedsChanging() = runTest {
        assertEquals(OperationResult.NoChange(base), lockedFixture().switcher.apply(ChangeTarget(passkey = X)))
    }

    @Test fun adbSecurityIsNotAskedOnOtherBrands() = runTest {
        val f = fixture()
        f.settings.adbSecurityOn = false
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
        assertFalse(f.switcher.isAdbSecurityOff())
        assertEquals(0, f.settings.adbSecurityQueries)
    }

    @Test fun adbSecurityOnLetsTheChangeThrough() = runTest {
        val f = Fixture(base, emptyMap(), checkAdbSecurity = true)
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
        assertFalse(f.switcher.isAdbSecurityOff())
    }

    // 从没动过这个开关时读到空串，等于没打开
    @Test fun adbSecurityValuesMatchTheSystem() = runTest {
        suspend fun off(raw: String): Boolean {
            val f = Fixture(base, emptyMap(), checkAdbSecurity = true)
            f.settings.adbSecurityRaw = raw
            return f.switcher.isAdbSecurityOff()
        }
        listOf("1", "true", "y", "yes", "on").forEach { assertFalse(it, off(it)) }
        listOf("0", "false", "", "2").forEach { assertTrue(it, off(it)) }
    }

    // 诊断里要能区分"关着"（0）和"读到空"
    @Test fun blockedChangeRecordsTheRawAdbSecurityValue() = runTest {
        val f = lockedFixture()
        f.settings.adbSecurityRaw = ""
        f.switcher.apply(ChangeTarget(passkey = OP))
        assertTrue(f.log.entries().any { "「USB 调试（安全设置）」没开（读到 \"\"）" in it.message })
    }

    @Test fun rootChannelIsNotBlocked() = runTest {
        val f = lockedFixture()
        f.settings.root = true
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
    }

    @Test fun failedAdbSecurityQueryDoesNotBlock() = runTest {
        val f = lockedFixture()
        f.settings.adbSecurityError = CommandFailedException(126, "command not allowed")
        assertFalse(f.switcher.isAdbSecurityOff())
        assertTrue(f.switcher.apply(ChangeTarget(passkey = OP)) is OperationResult.Verified)
    }

    @Test fun cancelledAdbSecurityQueryIsNotSwallowed() = runTest {
        val f = lockedFixture()
        f.settings.adbSecurityError = CancellationException("stop")
        try {
            f.switcher.isAdbSecurityOff()
            fail("expected CancellationException")
        } catch (_: CancellationException) {
        }
    }

    @Test fun deniedWriteIsReportedAsDeniedAndLeavesNothingBehind() = runTest {
        val f = fixture()
        val stderr = "Exception occurred while executing 'put':\njava.lang.SecurityException: Permission denial, " +
            "must have one of: (android.permission.WRITE_SECURE_SETTINGS)\n\tat android.os.Parcel.readException(Parcel.java:1)"
        f.settings.denyWritesWith = stderr
        val result = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Failed
        assertEquals(FailureCause.WriteDenied("CommandFailedException: exit=255: $stderr"), result.cause)
        assertEquals(RollbackResult.Succeeded, result.rollback)
        assertEquals(PersistedState(), f.store.load())
        assertTrue(f.log.entries().any { "Parcel.java:1" in it.message })
    }

    @Test fun otherWriteErrorsAreNotCalledDenied() = runTest {
        val f = fixture()
        f.settings.denyWritesWith = "java.lang.SecurityException: something else"
        val result = f.switcher.apply(ChangeTarget(passkey = OP)) as OperationResult.Failed
        assertTrue(result.cause is FailureCause.Raw)
    }
}
