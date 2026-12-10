package io.github.littlemiaoo.passkeyswitch.ui

import io.github.littlemiaoo.passkeyswitch.BuildVariantHooks
import io.github.littlemiaoo.passkeyswitch.adb.PairingState
import io.github.littlemiaoo.passkeyswitch.core.AuthInputs
import io.github.littlemiaoo.passkeyswitch.core.AuthStep
import io.github.littlemiaoo.passkeyswitch.core.ChannelKind
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpenResult
import io.github.littlemiaoo.passkeyswitch.core.ChangeTarget
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpener
import io.github.littlemiaoo.passkeyswitch.core.Conflict
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey
import io.github.littlemiaoo.passkeyswitch.core.CredentialSnapshot
import io.github.littlemiaoo.passkeyswitch.core.DiagnosticsLog
import io.github.littlemiaoo.passkeyswitch.core.FakeKeyValueFile
import io.github.littlemiaoo.passkeyswitch.core.KEY_PENDING
import io.github.littlemiaoo.passkeyswitch.core.PersistedState
import io.github.littlemiaoo.passkeyswitch.core.newStateStore
import io.github.littlemiaoo.passkeyswitch.core.OP
import io.github.littlemiaoo.passkeyswitch.core.OperationResult
import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.ProviderSource
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import io.github.littlemiaoo.passkeyswitch.core.ShizukuState
import io.github.littlemiaoo.passkeyswitch.core.X
import io.github.littlemiaoo.passkeyswitch.core.fakeSettingsOf
import io.github.littlemiaoo.passkeyswitch.core.planChange
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

internal val fakeProviders = listOf(
    ProviderEntry(OP, "1Password", isSystem = false),
    ProviderEntry(X, "小米密码管理", isSystem = true),
)

internal class FakeProviderSource : ProviderSource {
    var list = fakeProviders
    override fun providers() = list
    override fun labelOf(packageName: String) = fakeProviders.firstOrNull { it.component.packageName == packageName }?.displayName
}

internal class FakeChannelOpener(var next: (ChannelKind) -> ChannelOpenResult) : ChannelOpener {
    val kinds = mutableListOf<ChannelKind>()
    val ports = mutableListOf<Int?>()

    // 非空时 open 挂起到它完成
    var gate: CompletableDeferred<Unit>? = null
    override suspend fun open(kind: ChannelKind, manualConnectPort: Int?): ChannelOpenResult {
        kinds += kind
        ports += manualConnectPort
        gate?.await()
        return next(kind)
    }
}

internal object PassThroughHooks : BuildVariantHooks {
    override fun decorate(settings: PrivilegedSettings) = settings
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MainViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)

    private val base = CredentialSnapshot(Present(X.flatten()), Present(X.flatten()), Present("com.xiaomi.passkey/.Autofill"))
    private val settings = fakeSettingsOf(base)
    private val channels = FakeChannelOpener { ChannelOpenResult.Ready(settings) }
    private val file = FakeKeyValueFile()
    private val store = newStateStore(file)
    private var shizuku = ShizukuState.UNAVAILABLE
    private var hooks: BuildVariantHooks = PassThroughHooks

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private val providerSource = FakeProviderSource()
    private var pairingStops = 0

    private var now = 0L

    private fun viewModel() = MainViewModel(
        providerSource, channels, store,
        DiagnosticsLog({ 0L }), { shizuku }, { now }, hooks,
        startPairing = { port, code -> pairingRequests += port to code },
        stopPairing = { pairingStops++ },
    )

    private val pairingRequests = mutableListOf<Pair<Int?, String?>>()
    private val readyInputs = AuthInputs(devOptionsEnabled = true, wifiConnected = true, paired = true, lastOpen = null)

    @Test fun initialStateListsProvidersAndHidesCurrent() = scope.runTest {
        val vm = viewModel()
        assertEquals(fakeProviders, vm.state.value.providers)
        assertNull(vm.state.value.current)
    }

    @Test fun switchSuccessShowsVerifiedAndClosesChannel() = scope.runTest {
        val vm = viewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertEquals(UserAction.SWITCH, vm.state.value.lastAction)
        assertEquals(ChannelKind.WIRELESS_DEBUGGING, vm.state.value.lastChannel)
        assertEquals(Present(OP.flatten()), vm.state.value.current?.primary)
        assertNotNull(store.load().backup)
        assertFalse(vm.state.value.busy)
        assertTrue(settings.closed)
    }

    @Test fun channelIsClosedEvenWhenOperationThrows() = scope.runTest {
        settings.readError = RuntimeException("boom")
        val vm = viewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertTrue(settings.closed)
        assertTrue(vm.state.value.result is OperationResult.Failed)
    }

    @Test fun readFailureIsReportedAndChannelClosed() = scope.runTest {
        settings.readError = RuntimeException("boom")
        val vm = viewModel()
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        assertTrue(settings.closed)
        assertTrue(vm.state.value.result is OperationResult.Failed)
    }

    @Test fun notReadyChannelRequestsAuthorization() = scope.runTest {
        channels.next = { ChannelOpenResult.NeedsPairing }
        val vm = viewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertTrue(vm.state.value.needsAuthorization)
        assertTrue(settings.writes.isEmpty())
        assertFalse(vm.state.value.busy)
    }

    @Test fun shizukuReadyUsesShizukuChannel() = scope.runTest {
        shizuku = ShizukuState.READY
        val vm = viewModel()
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        assertEquals(listOf(ChannelKind.SHIZUKU), channels.kinds)
        assertEquals(base, vm.state.value.current)
    }

    @Test fun autofillNoticeComputedAfterSwitch() = scope.runTest {
        val vm = viewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertEquals("小米密码管理", vm.state.value.autofillNoticeLabel)
    }

    @Test fun restoreWithoutBackupYieldsNoBackup() = scope.runTest {
        val vm = viewModel()
        vm.onRestoreClicked()
        advanceUntilIdle()
        assertEquals(OperationResult.NoBackup, vm.state.value.result)
    }

    @Test fun hooksDecorateIsApplied() = scope.runTest {
        var wrappedWrites = 0
        hooks = object : BuildVariantHooks {
            override fun decorate(settings: PrivilegedSettings) = object : PrivilegedSettings by settings {
                override suspend fun write(key: CredentialKey, value: io.github.littlemiaoo.passkeyswitch.core.SettingValue) {
                    wrappedWrites++
                    settings.write(key, value)
                }
            }
        }
        val vm = viewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertEquals(2, wrappedWrites)
    }

    @Test fun switchWithoutSelectionDoesNothing() = scope.runTest {
        val vm = viewModel()
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertTrue(channels.kinds.isEmpty())
    }

    @Test fun diagnosticsTextIncludesChannelAndProviders() = scope.runTest {
        val vm = viewModel()
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        val device = io.github.littlemiaoo.passkeyswitch.core.DeviceInfo("b", "m", "mf", "d", "i", "17", 37, "1.0")
        val text = vm.diagnosticsText(device, java.time.ZoneId.of("UTC"))
        assertTrue("通道: 无线调试" in text)
        assertTrue(OP.flatten() in text)
    }

    @Test fun pendingActionResumesAfterAuthorization() = scope.runTest {
        channels.next = { ChannelOpenResult.NeedsPairing }
        val vm = viewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        channels.next = { ChannelOpenResult.Ready(settings) }
        vm.onAuthInputsChanged(readyInputs.copy(lastOpen = ChannelOpenResult.Ready(settings)))
        advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertNull(vm.authStep.value)
        assertFalse(vm.state.value.needsAuthorization)
    }

    @Test fun shizukuDeniedFallsBackToWirelessGuide() = scope.runTest {
        shizuku = ShizukuState.PERMISSION_NEEDED
        channels.next = { kind ->
            if (kind == ChannelKind.SHIZUKU) ChannelOpenResult.ShizukuDenied else ChannelOpenResult.NeedsPairing
        }
        val vm = viewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertTrue(vm.authStep.value != null)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertEquals(listOf(ChannelKind.SHIZUKU, ChannelKind.WIRELESS_DEBUGGING), channels.kinds)
    }

    @Test fun guideShowsStepFromLatestInputs() = scope.runTest {
        channels.next = { ChannelOpenResult.NeedsPairing }
        val vm = viewModel()
        vm.onAuthInputsChanged(AuthInputs(true, true, false, null))
        assertNull(vm.authStep.value)
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertEquals(AuthStep.PAIR, vm.authStep.value)
    }

    @Test fun pairingCompletedRetriesPendingAction() = scope.runTest {
        channels.next = { ChannelOpenResult.NeedsPairing }
        val vm = viewModel()
        vm.onAuthInputsChanged(AuthInputs(true, true, false, null))
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        channels.next = { ChannelOpenResult.Ready(settings) }
        vm.onPairingCompleted()
        vm.onAuthInputsChanged(AuthInputs(true, true, true, vm.lastOpen))
        advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertNull(vm.authStep.value)
    }

    @Test fun unavailableWirelessDebuggingCountsFailures() = scope.runTest {
        channels.next = { ChannelOpenResult.WirelessDebuggingUnavailable }
        val vm = viewModel()
        vm.onAuthInputsChanged(readyInputs)
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertEquals(AuthStep.ENABLE_WIRELESS_DEBUGGING, vm.authStep.value)
        vm.onAuthRetry()
        advanceUntilIdle()
        assertEquals(2, vm.state.value.connectFailures)
    }

    @Test fun manualConnectPortIsPassedToOpener() = scope.runTest {
        channels.next = { ChannelOpenResult.WirelessDebuggingUnavailable }
        val vm = viewModel()
        vm.onAuthInputsChanged(readyInputs)
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        channels.next = { ChannelOpenResult.Ready(settings) }
        vm.onManualConnectPort(40001)
        advanceUntilIdle()
        assertEquals(40001, channels.ports.last())
        assertTrue(vm.state.value.result is OperationResult.Verified)
    }

    @Test fun manualPairStartsPairingWithPortAndCode() = scope.runTest {
        val vm = viewModel()
        vm.onManualPair(41234, "123456")
        assertEquals(listOf<Pair<Int?, String?>>(41234 to "123456"), pairingRequests)
    }

    @Test fun cancellingGuideDropsPendingAction() = scope.runTest {
        channels.next = { ChannelOpenResult.NeedsPairing }
        val vm = viewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        vm.onAuthCancelled()
        assertNull(vm.authStep.value)
        channels.next = { ChannelOpenResult.Ready(settings) }
        vm.onAuthInputsChanged(readyInputs.copy(lastOpen = ChannelOpenResult.Ready(settings)))
        advanceUntilIdle()
        assertTrue(settings.writes.isEmpty())
    }

    @Test fun targetIsFixedWhenSwitchIsClicked() = scope.runTest {
        channels.next = { ChannelOpenResult.NeedsPairing }
        val vm = viewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        vm.select(X)
        channels.next = { ChannelOpenResult.Ready(settings) }
        vm.onAuthInputsChanged(readyInputs.copy(lastOpen = ChannelOpenResult.Ready(settings)))
        advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertEquals(Present(OP.flatten()), settings[CredentialKey.PRIMARY])
        assertEquals(OP, vm.state.value.resultTarget)
    }

    @Test fun targetRemovedWhileWaitingAsksToChooseAgain() = scope.runTest {
        channels.next = { ChannelOpenResult.NeedsPairing }
        val vm = viewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        providerSource.list = fakeProviders.filter { it.component != OP }
        channels.next = { ChannelOpenResult.Ready(settings) }
        vm.onAuthInputsChanged(readyInputs.copy(lastOpen = ChannelOpenResult.Ready(settings)))
        advanceUntilIdle()
        assertEquals(OperationResult.TargetUnavailable, vm.state.value.result)
        assertTrue(settings.writes.isEmpty())
        assertTrue(settings.closed)
        assertNull(vm.state.value.selected)
        assertNull(store.load().backup)
    }

    @Test fun cancelWhileReconnectingPreventsLateWrite() = scope.runTest {
        channels.next = { ChannelOpenResult.WirelessDebuggingUnavailable }
        val vm = viewModel()
        vm.onAuthInputsChanged(readyInputs)
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        // 重试连接还没返回时点了取消，随后连接成功
        val gate = CompletableDeferred<Unit>()
        channels.gate = gate
        channels.next = { ChannelOpenResult.Ready(settings) }
        vm.onAuthRetry()
        runCurrent()
        assertTrue(vm.state.value.busy)
        vm.onAuthCancelled()
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(settings.writes.isEmpty())
        assertNull(vm.authStep.value)
        assertFalse(vm.state.value.needsAuthorization)
        assertFalse(vm.state.value.busy)
        assertNull(vm.state.value.result)
    }

    @Test fun cancelWhileReconnectingDoesNotReopenGuideOnLateFailure() = scope.runTest {
        channels.next = { ChannelOpenResult.WirelessDebuggingUnavailable }
        val vm = viewModel()
        vm.onAuthInputsChanged(readyInputs)
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        val gate = CompletableDeferred<Unit>()
        channels.gate = gate
        vm.onAuthRetry()
        runCurrent()
        vm.onAuthCancelled()
        gate.complete(Unit)
        advanceUntilIdle()
        assertNull(vm.authStep.value)
        assertFalse(vm.state.value.needsAuthorization)
        channels.gate = null
        vm.onAuthInputsChanged(readyInputs)
        advanceUntilIdle()
        assertEquals(2, channels.kinds.size)
    }

    @Test fun cancelStopsPairing() = scope.runTest {
        channels.next = { ChannelOpenResult.NeedsPairing }
        val vm = viewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        vm.onAuthCancelled()
        assertEquals(1, pairingStops)
    }

    @Test fun recheckEntryFollowsPendingState() {
        val pending = MainUiState(hasPendingCheck = true)
        assertTrue(showRecheckEntry(pending))
        // 别的操作失败后，入口还在
        val failed = OperationResult.Failed("x", io.github.littlemiaoo.passkeyswitch.core.RollbackResult.NotNeeded)
        assertTrue(showRecheckEntry(pending.copy(result = failed)))
        assertTrue(showRecheckEntry(pending.copy(result = OperationResult.NoBackup)))
        val record = planChange(base, ChangeTarget(passkey = OP))
        assertFalse(showRecheckEntry(pending.copy(result = OperationResult.Unverifiable(record))))
        val mismatch = OperationResult.Mismatch(Conflict(record, base), blockedNewChange = false)
        assertFalse(showRecheckEntry(pending.copy(result = mismatch)))
        assertFalse(showRecheckEntry(MainUiState(hasPendingCheck = false, result = failed)))
    }

    @Test fun pendingCheckSurvivesAnotherFailedOperation() = scope.runTest {
        store.commit(PersistedState(pending = planChange(base, ChangeTarget(passkey = OP))))
        settings.stored[CredentialKey.ENABLED] = Present(X.flatten() + ":" + OP.flatten())
        settings.stored[CredentialKey.PRIMARY] = Present(OP.flatten())
        val vm = viewModel()
        assertTrue(showRecheckEntry(vm.state.value))
        settings.readError = RuntimeException("boom")
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Failed)
        assertTrue(showRecheckEntry(vm.state.value))
        // 重新核对继续的是原来那次切换
        settings.readError = null
        vm.onRecheckClicked()
        advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertNull(vm.state.value.resultTarget)
        assertFalse(showRecheckEntry(vm.state.value))
    }

    @Test fun recheckEntryStaysWhenClearingThePendingRecordFails() = scope.runTest {
        // 切换已核对，但清理记录没落盘
        file.shouldFail = { it[KEY_PENDING] == null }
        val vm = viewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertTrue(showRecheckEntry(vm.state.value))
        // 不再写系统设置，只补上清理
        file.shouldFail = { false }
        val writesBefore = settings.writes.size
        vm.onRecheckClicked()
        advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertEquals(writesBefore, settings.writes.size)
        assertFalse(showRecheckEntry(vm.state.value))
    }

    @Test fun readShowsAutofillAndWhenItWasRead() = scope.runTest {
        val vm = viewModel()
        assertNull(vm.state.value.currentReadAtMillis)
        now = 5000L
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        assertEquals(5000L, vm.state.value.currentReadAtMillis)
        assertEquals("小米密码管理", vm.state.value.currentAutofillLabel)
    }

    @Test fun refreshRereadsValuesChangedOutsideTheApp() = scope.runTest {
        val vm = viewModel()
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        settings.stored[CredentialKey.PRIMARY] = Present(OP.flatten())
        settings.stored.remove(CredentialKey.AUTOFILL)
        now = 9000L
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        assertEquals(Present(OP.flatten()), vm.state.value.current?.primary)
        assertNull(vm.state.value.currentAutofillLabel)
        assertEquals(9000L, vm.state.value.currentReadAtMillis)
    }

    @Test fun failedRefreshKeepsOldSnapshotAndItsTime() = scope.runTest {
        val vm = viewModel()
        now = 5000L
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        settings.readError = RuntimeException("boom")
        now = 9000L
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        assertEquals(base, vm.state.value.current)
        assertEquals(5000L, vm.state.value.currentReadAtMillis)
    }

    @Test fun restoreWithoutBackupDoesNotOpenChannel() = scope.runTest {
        channels.next = { ChannelOpenResult.NeedsPairing }
        val vm = viewModel()
        vm.onRestoreClicked()
        advanceUntilIdle()
        assertEquals(OperationResult.NoBackup, vm.state.value.result)
        assertTrue(channels.kinds.isEmpty())
        assertNull(vm.authStep.value)
    }

    @Test fun pairingNotificationsNeedPermissionAndTheChannel() {
        // 类别被单独关掉时，通知里同样输不了配对码
        assertEquals(PairingNotifications.USABLE, pairingNotifications(true, true, channelImportance = 4))
        // 类别还没创建也算可用
        assertEquals(PairingNotifications.USABLE, pairingNotifications(true, true, channelImportance = null))
        assertEquals(PairingNotifications.CHANNEL_BLOCKED, pairingNotifications(true, true, channelImportance = 0))
        assertEquals(PairingNotifications.APP_BLOCKED, pairingNotifications(false, true, channelImportance = 4))
        assertEquals(PairingNotifications.APP_BLOCKED, pairingNotifications(true, false, channelImportance = 4))
        // 应用级被拒优先于类别
        assertEquals(PairingNotifications.APP_BLOCKED, pairingNotifications(false, false, channelImportance = 0))
        for (state in listOf(PairingNotifications.APP_BLOCKED, PairingNotifications.CHANNEL_BLOCKED)) {
            assertTrue(showManualPairForm(PairingState.Idle, state == PairingNotifications.USABLE, searchTimedOut = false))
        }
    }

    @Test fun manualPairFormVisibility() {
        // 没有通知权限时必须始终能手动输入
        assertTrue(showManualPairForm(PairingState.AwaitingCode(1), notificationsAllowed = false, searchTimedOut = false))
        assertTrue(showManualPairForm(PairingState.Idle, notificationsAllowed = false, searchTimedOut = false))
        assertTrue(showManualPairForm(PairingState.Failed("x"), notificationsAllowed = true, searchTimedOut = false))
        assertTrue(showManualPairForm(PairingState.Searching, notificationsAllowed = true, searchTimedOut = true))
        assertFalse(showManualPairForm(PairingState.Searching, notificationsAllowed = true, searchTimedOut = false))
        assertFalse(showManualPairForm(PairingState.AwaitingCode(1), notificationsAllowed = true, searchTimedOut = false))
    }
}
