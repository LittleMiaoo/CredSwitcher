package io.github.littlemiaoo.passkeyswitch.ui

import io.github.littlemiaoo.passkeyswitch.BuildVariantHooks
import io.github.littlemiaoo.passkeyswitch.adb.PairingState
import io.github.littlemiaoo.passkeyswitch.core.ChangeTarget
import io.github.littlemiaoo.passkeyswitch.core.ChannelKind
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpenResult
import io.github.littlemiaoo.passkeyswitch.core.Conflict
import io.github.littlemiaoo.passkeyswitch.core.ConnectionState
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey
import io.github.littlemiaoo.passkeyswitch.core.CredentialSnapshot
import io.github.littlemiaoo.passkeyswitch.core.DiagnosticsLog
import io.github.littlemiaoo.passkeyswitch.core.FakeChannelOpener
import io.github.littlemiaoo.passkeyswitch.core.FakeKeyValueFile
import io.github.littlemiaoo.passkeyswitch.core.KEY_PENDING
import io.github.littlemiaoo.passkeyswitch.core.OP
import io.github.littlemiaoo.passkeyswitch.core.OperationResult
import io.github.littlemiaoo.passkeyswitch.core.PersistedState
import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.ProviderSource
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import io.github.littlemiaoo.passkeyswitch.core.ShizukuState
import io.github.littlemiaoo.passkeyswitch.core.StepStatus
import io.github.littlemiaoo.passkeyswitch.core.TimelineStep
import io.github.littlemiaoo.passkeyswitch.core.WirelessInputs
import io.github.littlemiaoo.passkeyswitch.core.X
import io.github.littlemiaoo.passkeyswitch.core.fakeSettingsOf
import io.github.littlemiaoo.passkeyswitch.core.newStateStore
import io.github.littlemiaoo.passkeyswitch.core.planChange
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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
    override fun autofillServices(): List<ProviderEntry> = emptyList()
    override fun labelOf(packageName: String) = fakeProviders.firstOrNull { it.component.packageName == packageName }?.displayName
}

internal object PassThroughHooks : BuildVariantHooks {
    override fun decorate(settings: PrivilegedSettings) = settings
}

// advanceUntilIdle 会把有限的闲置计时一直跑到点，所以闲置时长默认为 Long.MAX_VALUE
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
    private var paired = false
    private var hooks: BuildVariantHooks = PassThroughHooks

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private val providerSource = FakeProviderSource()
    private var pairingStops = 0

    private var now = 0L

    private fun viewModel(idleTimeoutMs: Long = Long.MAX_VALUE) = MainViewModel(
        providerSource, channels, store, DiagnosticsLog({ 0L }),
        shizukuState = { shizuku },
        shizukuInstalled = { true },
        isPaired = { paired },
        clock = { now },
        hooks = hooks,
        startPairing = { port, code -> pairingRequests += port to code },
        stopPairing = { pairingStops++ },
        idleTimeoutMs = idleTimeoutMs,
    )

    private fun TestScope.connectedViewModel(): MainViewModel {
        shizuku = ShizukuState.READY
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(ConnectionState.Connected(ChannelKind.SHIZUKU), vm.state.value.connection)
        return vm
    }

    private val pairingRequests = mutableListOf<Pair<Int?, String?>>()

    private val readyInputs = WirelessInputs(
        devOptionsEnabled = true, wifiConnected = true, notificationsUsable = true, paired = true,
    )

    private fun MainViewModel.statusOf(step: TimelineStep) = state.value.timeline.first { it.step == step }.status

    @Test fun initialStateListsProvidersAndHidesCurrent() = scope.runTest {
        val vm = viewModel()
        assertEquals(fakeProviders, vm.state.value.providers)
        assertNull(vm.state.value.current)
    }

    @Test fun switchSuccessShowsVerifiedAndKeepsChannelOpen() = scope.runTest {
        val vm = connectedViewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertEquals(UserAction.SWITCH, vm.state.value.lastAction)
        assertEquals(ConnectionState.Connected(ChannelKind.SHIZUKU), vm.state.value.connection)
        assertEquals(Present(OP.flatten()), vm.state.value.current?.primary)
        assertNotNull(store.load().backup)
        assertFalse(vm.state.value.busy)
        assertFalse(settings.closed)
    }

    @Test fun channelStaysOpenWhenOperationThrows() = scope.runTest {
        val vm = connectedViewModel()
        settings.readError = RuntimeException("boom")
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertFalse(settings.closed)
        assertTrue(vm.state.value.result is OperationResult.Failed)
        assertEquals(ConnectionState.Connected(ChannelKind.SHIZUKU), vm.state.value.connection)
    }

    @Test fun readFailureIsReportedAndChannelKept() = scope.runTest {
        val vm = connectedViewModel()
        settings.readError = RuntimeException("boom")
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        assertFalse(settings.closed)
        assertTrue(vm.state.value.result is OperationResult.Failed)
    }

    @Test fun shizukuReadyUsesShizukuChannel() = scope.runTest {
        val vm = connectedViewModel()
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        assertEquals(listOf(ChannelKind.SHIZUKU), channels.kinds)
        assertEquals(base, vm.state.value.current)
    }

    @Test fun autofillNoticeComputedAfterSwitch() = scope.runTest {
        val vm = connectedViewModel()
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
        val vm = connectedViewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertEquals(2, wrappedWrites)
    }

    @Test fun switchWithoutSelectionDoesNothing() = scope.runTest {
        val vm = connectedViewModel()
        vm.onSwitchClicked()
        advanceUntilIdle()
        assertTrue(settings.writes.isEmpty())
        assertNull(vm.state.value.result)
    }

    @Test fun diagnosticsTextIncludesChannelAndProviders() = scope.runTest {
        val vm = connectedViewModel()
        val device = io.github.littlemiaoo.passkeyswitch.core.DeviceInfo("b", "m", "mf", "d", "i", "17", 37, "1.0")
        val text = vm.diagnosticsText(device, java.time.ZoneId.of("UTC"))
        assertTrue("通道: Shizuku" in text)
        assertTrue(OP.flatten() in text)
    }

    @Test fun unavailableWirelessDebuggingCountsFailures() = scope.runTest {
        // 需要配对不算连接失败，不提供手动端口
        channels.next = { ChannelOpenResult.NeedsPairing }
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        advanceUntilIdle()
        assertEquals(ChannelOpenResult.NeedsPairing, vm.state.value.wirelessFailure)
        assertEquals(0, vm.state.value.connectFailures)
        assertEquals(StepStatus.CURRENT, vm.statusOf(TimelineStep.PAIR))
        channels.next = { ChannelOpenResult.WirelessDebuggingUnavailable }
        vm.onPairingCompleted()
        advanceUntilIdle()
        assertEquals(ChannelOpenResult.WirelessDebuggingUnavailable, vm.state.value.wirelessFailure)
        assertEquals(1, vm.state.value.connectFailures)
        assertEquals(2, channels.kinds.size)
    }

    @Test fun manualConnectPortIsPassedToOpener() = scope.runTest {
        channels.next = { ChannelOpenResult.WirelessDebuggingUnavailable }
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        advanceUntilIdle()
        channels.next = { ChannelOpenResult.Ready(settings) }
        vm.onManualConnectPort(40001)
        advanceUntilIdle()
        assertEquals(40001, channels.ports.last())
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), vm.state.value.connection)
        assertEquals(base, vm.state.value.current)
    }

    @Test fun manualPairStartsPairingWithPortAndCode() = scope.runTest {
        val vm = viewModel()
        vm.onManualPair(41234, "123456")
        assertEquals(listOf<Pair<Int?, String?>>(41234 to "123456"), pairingRequests)
    }

    @Test fun cancelledGuideDoesNotConnectByItself() = scope.runTest {
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs.copy(paired = false))
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        vm.onGuideCancelled()
        // 取消之后，配对成功或回到前台都不再自动连接
        vm.onPairingCompleted()
        vm.onWirelessInputsChanged(readyInputs)
        advanceUntilIdle()
        assertTrue(channels.kinds.isEmpty())
        assertFalse(vm.state.value.guideOpen)
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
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
        val vm = connectedViewModel()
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
        val vm = connectedViewModel()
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
        val vm = connectedViewModel()
        now = 5000L
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        assertEquals(5000L, vm.state.value.currentReadAtMillis)
        assertEquals("小米密码管理", vm.state.value.currentAutofillLabel)
    }

    @Test fun refreshRereadsValuesChangedOutsideTheApp() = scope.runTest {
        val vm = connectedViewModel()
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
        val vm = connectedViewModel()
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
        assertFalse(vm.state.value.guideOpen)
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

    @Test fun operationsReuseOneConnection() = scope.runTest {
        val vm = connectedViewModel()
        vm.select(OP); vm.onSwitchClicked(); advanceUntilIdle()
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertEquals(listOf(ChannelKind.SHIZUKU), channels.kinds)
        assertFalse(settings.closed)
    }

    @Test fun staleConnectionIsDetectedOnNextOperation() = scope.runTest {
        val vm = connectedViewModel()
        settings.connected = false; settings.reconnectSucceeds = false
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertEquals(OperationResult.NotConnected, vm.state.value.result)
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        assertTrue(settings.writes.isEmpty())
    }

    @Test fun coldStartWithShizukuReadyConnectsOnSwitchTab() = scope.runTest {
        shizuku = ShizukuState.READY
        val vm = viewModel()
        assertEquals(Tab.SWITCH, vm.state.value.tab)
        advanceUntilIdle()
        assertEquals(ConnectionState.Connected(ChannelKind.SHIZUKU), vm.state.value.connection)
        assertEquals(base, vm.state.value.current)
    }

    @Test fun coldStartUnpairedStaysOnConnectTab() = scope.runTest {
        val vm = viewModel()
        assertEquals(Tab.CONNECT, vm.state.value.tab)
        advanceUntilIdle()
        assertTrue(channels.kinds.isEmpty())
    }

    @Test fun coldStartSilentFailureShowsNothing() = scope.runTest {
        paired = true
        channels.next = { ChannelOpenResult.WirelessDebuggingUnavailable }
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(listOf(ChannelKind.WIRELESS_DEBUGGING), channels.kinds)
        assertEquals(Tab.SWITCH, vm.state.value.tab)
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        assertNull(vm.state.value.wirelessFailure)
        assertFalse(vm.state.value.guideOpen)
    }

    @Test fun wirelessConnectOpensGuideAtFirstUnmetStep() = scope.runTest {
        val vm = viewModel()
        vm.onWirelessInputsChanged(WirelessInputs(false, false, false, false))
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        advanceUntilIdle()
        assertTrue(vm.state.value.guideOpen)
        assertEquals(StepStatus.CURRENT, vm.state.value.timeline.first().status)
        assertTrue(channels.kinds.isEmpty())
    }

    @Test fun guideConnectsByItselfOnceStepsAreMet() = scope.runTest {
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs.copy(paired = false))
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        advanceUntilIdle()
        assertEquals(StepStatus.CURRENT, vm.statusOf(TimelineStep.PAIR))
        assertTrue(channels.kinds.isEmpty())
        vm.onPairingCompleted()
        vm.onWirelessInputsChanged(readyInputs)
        advanceUntilIdle()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), vm.state.value.connection)
        assertFalse(vm.state.value.guideOpen)
        assertEquals(Tab.CONNECT, vm.state.value.tab)
    }

    @Test fun twoConnectFailuresOfferManualPort() = scope.runTest {
        channels.next = { ChannelOpenResult.WirelessDebuggingUnavailable }
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        advanceUntilIdle()
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        advanceUntilIdle()
        assertEquals(2, vm.state.value.connectFailures)
        vm.onManualConnectPort(40001)
        advanceUntilIdle()
        assertEquals(40001, channels.ports.last())
    }

    @Test fun cancelWhileConnectingReturnsToDisconnected() = scope.runTest {
        val gate = CompletableDeferred<Unit>()
        channels.gate = gate
        channels.ignoreCancellation = true   // 取消之后通道照样打开
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertTrue(vm.state.value.connection is ConnectionState.Connecting)
        vm.onCancelConnect()
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        assertNull(vm.state.value.current)
        assertTrue(settings.writes.isEmpty())
        assertNull(vm.state.value.wirelessFailure)
    }

    @Test fun statusCardCancelStopsGuideAutoConnect() = scope.runTest {
        val gate = CompletableDeferred<Unit>()
        channels.gate = gate
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertTrue(vm.state.value.connection is ConnectionState.Connecting)
        vm.onCancelConnect()
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        assertFalse(vm.state.value.guideOpen)
        // 回到前台或配对完成，都不应再自动去连
        vm.onWirelessInputsChanged(readyInputs)
        vm.onPairingCompleted()
        advanceUntilIdle()
        assertEquals(1, channels.kinds.size)
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
    }

    @Test fun guideCancelStopsPairing() = scope.runTest {
        val vm = viewModel()
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        assertTrue(vm.state.value.guideOpen)
        vm.onGuideCancelled()
        assertFalse(vm.state.value.guideOpen)
        assertEquals(1, pairingStops)
    }

    @Test fun shizukuDeniedShowsReasonWithoutFallback() = scope.runTest {
        shizuku = ShizukuState.PERMISSION_NEEDED
        channels.next = { kind ->
            if (kind == ChannelKind.SHIZUKU) ChannelOpenResult.ShizukuDenied else ChannelOpenResult.Ready(settings)
        }
        val vm = viewModel()
        vm.onConnectClicked(ChannelKind.SHIZUKU)
        advanceUntilIdle()
        assertEquals(ChannelOpenResult.ShizukuDenied, vm.state.value.shizukuFailure)
        assertEquals(listOf(ChannelKind.SHIZUKU), channels.kinds)
        assertFalse(vm.state.value.guideOpen)
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
    }

    @Test fun operationWhileNeverConnectedSaysConnectFirst() = scope.runTest {
        val vm = viewModel()
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        assertEquals(OperationResult.NotConnected, vm.state.value.result)
        assertTrue(channels.kinds.isEmpty())
        assertFalse(vm.state.value.guideOpen)
    }

    @Test fun operationAfterManualDisconnectDoesNotReconnect() = scope.runTest {
        val vm = connectedViewModel()
        vm.onDisconnectClicked()
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        assertEquals(OperationResult.NotConnected, vm.state.value.result)
        assertEquals(1, channels.kinds.size)
    }

    // 之后只用 runCurrent / advanceTimeBy：advanceUntilIdle 会提前跑完闲置计时
    private fun TestScope.idleDisconnectedViewModel(): MainViewModel {
        shizuku = ShizukuState.READY
        val vm = viewModel(idleTimeoutMs = 300_000L)
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.SHIZUKU), vm.state.value.connection)
        advanceTimeBy(300_001)
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        return vm
    }

    @Test fun operationAfterIdleDisconnectReconnectsAndContinues() = scope.runTest {
        val vm = idleDisconnectedViewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        runCurrent()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertEquals(2, channels.kinds.size)
    }

    @Test fun failedSilentReconnectIsNotRetriedLater() = scope.runTest {
        val vm = idleDisconnectedViewModel()
        channels.next = { ChannelOpenResult.Error("Shizuku is not running") }
        vm.select(OP)
        vm.onSwitchClicked()
        runCurrent()
        assertEquals(OperationResult.NotConnected, vm.state.value.result)
        // 通道恢复后也不补做这次操作
        channels.next = { ChannelOpenResult.Ready(settings) }
        advanceUntilIdle()
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        assertTrue(settings.writes.isEmpty())
    }

    @Test fun backgroundThenForegroundReconnectsAndRereads() = scope.runTest {
        val vm = connectedViewModel()
        vm.onBackground()
        advanceTimeBy(30_001)
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        now = 9000L
        vm.onForeground()
        advanceUntilIdle()
        assertEquals(ConnectionState.Connected(ChannelKind.SHIZUKU), vm.state.value.connection)
        assertEquals(2, channels.kinds.size)
        assertEquals(9000L, vm.state.value.currentReadAtMillis)
    }

    @Test fun valuesStayAfterDisconnect() = scope.runTest {
        now = 5000L
        val vm = connectedViewModel()
        vm.select(OP)
        vm.onSwitchClicked()
        advanceUntilIdle()
        val before = vm.state.value
        assertTrue(before.result is OperationResult.Verified)
        vm.onDisconnectClicked()
        advanceUntilIdle()
        val after = vm.state.value
        assertEquals(ConnectionState.Disconnected, after.connection)
        assertTrue(settings.closed)
        assertEquals(before.current, after.current)
        assertEquals(before.currentReadAtMillis, after.currentReadAtMillis)
        assertEquals(before.result, after.result)
    }
}
