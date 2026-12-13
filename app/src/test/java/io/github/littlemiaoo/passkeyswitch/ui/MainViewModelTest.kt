package io.github.littlemiaoo.passkeyswitch.ui

import io.github.littlemiaoo.passkeyswitch.BuildVariantHooks
import io.github.littlemiaoo.passkeyswitch.adb.PairingFailure
import io.github.littlemiaoo.passkeyswitch.adb.PairingState
import io.github.littlemiaoo.passkeyswitch.core.BW
import io.github.littlemiaoo.passkeyswitch.core.BW_AF
import io.github.littlemiaoo.passkeyswitch.core.Backup
import io.github.littlemiaoo.passkeyswitch.core.ChangeKind
import io.github.littlemiaoo.passkeyswitch.core.ChangeRecord
import io.github.littlemiaoo.passkeyswitch.core.ChangeTarget
import io.github.littlemiaoo.passkeyswitch.core.ChannelKind
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpenResult
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.Conflict
import io.github.littlemiaoo.passkeyswitch.core.ConnectionState
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey
import io.github.littlemiaoo.passkeyswitch.core.CredentialSnapshot
import io.github.littlemiaoo.passkeyswitch.core.DiagnosticsLog
import io.github.littlemiaoo.passkeyswitch.core.FakeChannelOpener
import io.github.littlemiaoo.passkeyswitch.core.FakeKeyValueFile
import io.github.littlemiaoo.passkeyswitch.core.FailureCause
import io.github.littlemiaoo.passkeyswitch.core.KEY_PENDING
import io.github.littlemiaoo.passkeyswitch.core.KeyChange
import io.github.littlemiaoo.passkeyswitch.core.Match
import io.github.littlemiaoo.passkeyswitch.core.OP
import io.github.littlemiaoo.passkeyswitch.core.OP_AF
import io.github.littlemiaoo.passkeyswitch.core.OperationResult
import io.github.littlemiaoo.passkeyswitch.core.PasskeySupport
import io.github.littlemiaoo.passkeyswitch.core.PersistedState
import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.ProviderSource
import io.github.littlemiaoo.passkeyswitch.core.RollbackResult
import io.github.littlemiaoo.passkeyswitch.core.SettingValue
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Unset
import io.github.littlemiaoo.passkeyswitch.core.ShizukuState
import io.github.littlemiaoo.passkeyswitch.core.StepStatus
import io.github.littlemiaoo.passkeyswitch.core.ThemePreference
import io.github.littlemiaoo.passkeyswitch.core.ThemePreferences
import io.github.littlemiaoo.passkeyswitch.core.TimelineStep
import io.github.littlemiaoo.passkeyswitch.core.UnifyCandidate
import io.github.littlemiaoo.passkeyswitch.core.V1_BACKUP
import io.github.littlemiaoo.passkeyswitch.core.V1_PENDING_RESTORE
import io.github.littlemiaoo.passkeyswitch.core.WirelessInputs
import io.github.littlemiaoo.passkeyswitch.core.X
import io.github.littlemiaoo.passkeyswitch.core.X_AF
import io.github.littlemiaoo.passkeyswitch.core.fakeSettingsOf
import io.github.littlemiaoo.passkeyswitch.core.components
import io.github.littlemiaoo.passkeyswitch.core.newStateStore
import io.github.littlemiaoo.passkeyswitch.core.planChange
import io.github.littlemiaoo.passkeyswitch.shizuku.SHIZUKU_NO_ANSWER
import io.github.littlemiaoo.passkeyswitch.shizuku.SHIZUKU_NOT_RUNNING
import io.github.littlemiaoo.passkeyswitch.system.UpdateResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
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

internal val fakeAutofill = listOf(
    ProviderEntry(OP_AF, "1Password", isSystem = false),
    ProviderEntry(X_AF, "小米密码管理", isSystem = true),
)

// 不在 fakeProviders 里
private val C = ComponentId("c.pkg", "c.pkg.Svc")

internal class FakeProviderSource : ProviderSource {
    var list = fakeProviders
    var autofill = fakeAutofill
    var credman: ComponentId? = null
    override fun providers() = list
    override fun autofillServices() = autofill
    override fun credentialAutofillService() = credman
    override fun labelOf(packageName: String) = fakeProviders.firstOrNull { it.component.packageName == packageName }?.displayName
}

// 模拟真机的 Main.immediate：已在主线程时直接执行，否则排队
private class ImmediateMain(private val queue: CoroutineDispatcher) : CoroutineDispatcher() {
    private var running = false
    override fun isDispatchNeeded(context: CoroutineContext) = !running
    override fun dispatch(context: CoroutineContext, block: Runnable) = queue.dispatch(context) {
        running = true
        try {
            block.run()
        } finally {
            running = false
        }
    }
}

internal object PassThroughHooks : BuildVariantHooks {
    override fun decorate(settings: PrivilegedSettings) = settings
}

// advanceUntilIdle 会把有限的闲置计时一直跑到点，所以闲置时长默认为 Long.MAX_VALUE
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MainViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)

    // 密码填充是短格式的 X_AF
    private val base = CredentialSnapshot(Present(X.flatten()), Present(X.flatten()), Present("com.xiaomi.passkey/.Autofill"))
    private val settings = fakeSettingsOf(base)
    private val channels = FakeChannelOpener { ChannelOpenResult.Ready(settings) }
    private val file = FakeKeyValueFile()
    private val themeFile = FakeKeyValueFile()

    // 延迟创建，让用例先往文件里放数据
    private val store by lazy { newStateStore(file) }
    private var shizuku = ShizukuState.UNAVAILABLE
    private var shizukuInstalled = true
    private var paired = false

    private var checkAdbSecurity = false
    private var hooks: BuildVariantHooks = PassThroughHooks

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private val providerSource = FakeProviderSource()
    private var pairingStops = 0

    private var now = 0L

    private fun viewModel(
        idleTimeoutMs: Long = Long.MAX_VALUE,
        checkForUpdate: suspend () -> UpdateResult = { error("Unexpected update check") },
    ) = MainViewModel(
        providerSource, channels, store, DiagnosticsLog({ 0L }),
        shizukuState = { shizuku },
        shizukuInstalled = { shizukuInstalled },
        isPaired = { paired },
        clock = { now },
        hooks = hooks,
        themePreferences = ThemePreferences(themeFile),
        checkForUpdate = checkForUpdate,
        checkAdbSecurity = checkAdbSecurity,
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

    private fun stored() = CredentialSnapshot(
        settings[CredentialKey.ENABLED], settings[CredentialKey.PRIMARY], settings[CredentialKey.AUTOFILL],
    )

    private fun halfWrittenUnify() {
        store.commit(PersistedState(pending = planChange(base, ChangeTarget(OP, OP_AF))))
        settings.stored[CredentialKey.ENABLED] = Present(X.flatten() + ":" + OP.flatten())
        settings.stored[CredentialKey.PRIMARY] = Present(OP.flatten())
    }

    @Test fun openingSettingsClosesStartupWindowAndBackKeepsTab() = scope.runTest {
        val vm = viewModel()
        vm.openSettings()
        shizuku = ShizukuState.READY
        vm.onShizukuChanged()
        runCurrent()
        assertEquals(Screen.SETTINGS, vm.state.value.screen)
        assertEquals(Tab.CONNECT, vm.state.value.tab)
        assertTrue(channels.kinds.isEmpty())

        vm.goBack()
        vm.selectTab(Tab.SWITCH)
        vm.openSettings()
        vm.openAbout()
        advanceTimeBy(31_000)
        vm.goBack()
        assertEquals(Screen.SETTINGS, vm.state.value.screen)
        vm.goBack()
        assertEquals(Screen.MAIN, vm.state.value.screen)
        assertEquals(Tab.SWITCH, vm.state.value.tab)
    }

    @Test fun shizukuManagerLaunchClosesStartupWindow() = scope.runTest {
        val vm = viewModel()
        vm.onOpenShizuku { true }
        vm.onBackground()
        shizuku = ShizukuState.READY
        vm.onForeground()
        vm.onShizukuChanged()
        runCurrent()
        assertEquals(Tab.CONNECT, vm.state.value.tab)
        assertEquals(ShizukuState.READY, vm.state.value.shizuku)
        assertTrue(channels.kinds.isEmpty())
    }

    @Test fun returningFromShizukuSkipsOnlyOneForegroundReconnect() = scope.runTest {
        val vm = afterFailedForegroundReconnect()
        vm.onOpenShizuku { true }
        vm.onPaused()
        // 管理器首帧较慢时，onStop 可能晚于启动兜底计时
        advanceTimeBy(3_000)
        vm.onBackground()
        shizuku = ShizukuState.READY
        channels.next = { ChannelOpenResult.Ready(settings) }
        vm.onForeground()
        vm.onShizukuChanged()
        runCurrent()
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        assertEquals(Tab.CONNECT, vm.state.value.tab)
        assertEquals(2, channels.kinds.size)

        vm.onBackground()
        vm.onForeground()
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.SHIZUKU), vm.state.value.connection)
        assertEquals(3, channels.kinds.size)
    }

    @Test fun failedShizukuLaunchDoesNotSuppressTheNextOrdinaryReconnect() = scope.runTest {
        val vm = afterFailedForegroundReconnect()
        vm.onOpenShizuku { false }
        vm.onBackground()
        vm.onForeground()
        runCurrent()
        assertEquals(3, channels.kinds.size)
    }

    @Test fun shizukuLaunchThatStaysInForegroundDoesNotSuppressTheNextOrdinaryReconnect() = scope.runTest {
        val vm = afterFailedForegroundReconnect()
        vm.onOpenShizuku { true }
        vm.onShizukuLaunchStayedInForeground()
        vm.onBackground()
        vm.onForeground()
        runCurrent()
        assertEquals(3, channels.kinds.size)
    }

    @Test fun shizukuLaunchWithoutLifecycleChangesExpires() = scope.runTest {
        val vm = afterFailedForegroundReconnect()
        vm.onOpenShizuku { true }
        advanceTimeBy(2_001)
        vm.onBackground()
        vm.onForeground()
        runCurrent()
        assertEquals(3, channels.kinds.size)
    }

    private suspend fun TestScope.afterFailedForegroundReconnect(): MainViewModel {
        val vm = connectedViewModel()
        vm.selectTab(Tab.CONNECT)
        vm.onBackground()
        shizuku = ShizukuState.UNAVAILABLE
        channels.next = { ChannelOpenResult.Error(SHIZUKU_NOT_RUNNING) }
        advanceTimeBy(30_001)
        vm.onForeground()
        vm.onShizukuChanged()
        runCurrent()
        assertEquals(2, channels.kinds.size)
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        return vm
    }

    @Test fun openShizukuAvailabilityDependsOnReasonManagerAndConnection() {
        val stopped = MainUiState(shizuku = ShizukuState.UNAVAILABLE, shizukuInstalled = true)
        val needsPermission = stopped.copy(shizuku = ShizukuState.PERMISSION_NEEDED)
        val denied = needsPermission.copy(shizukuFailure = ChannelOpenResult.ShizukuDenied)
        assertTrue(showOpenShizuku(stopped, managerAvailable = true))
        assertTrue(showOpenShizuku(denied, managerAvailable = true))
        assertFalse(showOpenShizuku(stopped, managerAvailable = false))
        assertFalse(showOpenShizuku(stopped.copy(shizukuInstalled = false), managerAvailable = true))
        assertFalse(showOpenShizuku(needsPermission, managerAvailable = true))
        assertFalse(showOpenShizuku(stopped.copy(shizuku = ShizukuState.READY), managerAvailable = true))
        assertFalse(showOpenShizuku(needsPermission.copy(shizukuFailure = ChannelOpenResult.Error(SHIZUKU_NO_ANSWER)), true))
        assertFalse(showOpenShizuku(needsPermission.copy(shizukuFailure = ChannelOpenResult.Error("failed")), true))
        assertFalse(showOpenShizuku(denied.copy(connection = ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING)), true))
        assertFalse(showOpenShizuku(denied.copy(connection = ConnectionState.Connecting(ChannelKind.SHIZUKU, null, false)), true))
    }

    @Test fun shizukuFailureClearsOnlyWhenAvailabilityChanges() = scope.runTest {
        shizuku = ShizukuState.PERMISSION_NEEDED
        channels.next = { ChannelOpenResult.ShizukuDenied }
        val vm = viewModel()
        vm.onConnectClicked(ChannelKind.SHIZUKU)
        runCurrent()
        vm.onShizukuChanged()
        assertEquals(ChannelOpenResult.ShizukuDenied, vm.state.value.shizukuFailure)
        assertTrue(showOpenShizuku(vm.state.value, true))
        shizuku = ShizukuState.READY
        vm.onShizukuChanged()
        assertNull(vm.state.value.shizukuFailure)
        assertFalse(showOpenShizuku(vm.state.value, true))

        val startTimeout = ChannelOpenResult.Error("service start timed out")
        channels.next = { startTimeout }
        vm.onConnectClicked(ChannelKind.SHIZUKU)
        runCurrent()
        vm.onShizukuChanged()
        assertEquals(startTimeout, vm.state.value.shizukuFailure)
        shizukuInstalled = false
        shizuku = ShizukuState.UNAVAILABLE
        vm.onShizukuChanged()
        assertNull(vm.state.value.shizukuFailure)
        assertFalse(showOpenShizuku(vm.state.value, true))
    }

    @Test fun aboutChecksOnlyOnClickAndKeepsRequestAcrossForegroundChanges() = scope.runTest {
        val response = CompletableDeferred<UpdateResult>()
        var requests = 0
        val vm = viewModel { requests++; response.await() }
        vm.openSettings()
        vm.openAbout()
        runCurrent()
        assertEquals(0, requests)
        vm.onCheckForUpdate()
        vm.onCheckForUpdate()
        runCurrent()
        assertTrue(vm.state.value.checkingForUpdate)
        vm.onBackground(changingConfigurations = true)
        vm.onForeground()
        runCurrent()
        assertEquals(Screen.ABOUT, vm.state.value.screen)
        assertEquals(1, requests)
        response.complete(UpdateResult.Current)
        runCurrent()
        assertFalse(vm.state.value.checkingForUpdate)
        vm.goBack()
        vm.openAbout()
        assertEquals(UpdateResult.Current, vm.state.value.updateResult)
        assertEquals(1, requests)
    }

    @Test fun leavingAboutCancelsAndIgnoresLateResultAfterAnotherCheck() = scope.runTest {
        val old = CompletableDeferred<UpdateResult>()
        val next = CompletableDeferred<UpdateResult>()
        val requests = listOf(old, next).iterator()
        val vm = viewModel {
            val response = requests.next()
            withContext(NonCancellable) { response.await() }
        }
        vm.openSettings()
        vm.openAbout()
        vm.onCheckForUpdate()
        runCurrent()
        vm.goBack()
        assertFalse(vm.state.value.checkingForUpdate)
        vm.openAbout()
        vm.onCheckForUpdate()
        runCurrent()
        val available = UpdateResult.Available("v1.1", "https://github.com/example/app/releases/tag/v1.1")
        next.complete(available)
        runCurrent()
        old.complete(UpdateResult.NotFound)
        runCurrent()
        assertEquals(available, vm.state.value.updateResult)
        assertFalse(vm.state.value.checkingForUpdate)
    }

    @Test fun themeAppliesEvenWhenItCannotBeSaved() = scope.runTest {
        val vm = viewModel()
        vm.selectTheme(ThemePreference.LIGHT)
        themeFile.shouldFail = { true }
        vm.selectTheme(ThemePreference.DARK)
        assertEquals(ThemePreference.DARK, vm.state.value.theme)
        assertEquals(ThemePreference.LIGHT, ThemePreferences(themeFile.reopened()).load())
    }

    @Test fun initialStateListsProvidersAndHidesCurrent() = scope.runTest {
        val vm = viewModel()
        assertEquals(fakeProviders, vm.state.value.providers)
        assertEquals(fakeAutofill, vm.state.value.autofillServices)
        assertEquals(listOf("1Password", "小米密码管理"), vm.state.value.unifyCandidates.map { it.appLabel })
        assertNull(vm.state.value.current)
    }

    @Test fun switchSuccessShowsVerifiedAndKeepsChannelOpen() = scope.runTest {
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP)
        advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertEquals(UserAction.PASSKEY, vm.state.value.resultAction)
        assertEquals(ConnectionState.Connected(ChannelKind.SHIZUKU), vm.state.value.connection)
        assertEquals(Present(OP.flatten()), vm.state.value.current?.primary)
        assertNotNull(store.load().backup)
        assertFalse(vm.state.value.busy)
        assertFalse(settings.closed)
    }

    @Test fun channelStaysOpenWhenOperationThrows() = scope.runTest {
        val vm = connectedViewModel()
        settings.readError = RuntimeException("boom")
        vm.onPasskeyChosen(OP)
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
                override suspend fun write(key: CredentialKey, value: SettingValue) {
                    wrappedWrites++
                    settings.write(key, value)
                }
            }
        }
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP)
        advanceUntilIdle()
        assertEquals(2, wrappedWrites)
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
        assertEquals(ChangeKind.PASSKEY, (vm.state.value.result as OperationResult.Verified).kind)
        assertEquals(UserAction.RECHECK, vm.state.value.resultAction)
        assertFalse(showRecheckEntry(vm.state.value))
    }

    @Test fun recheckEntryStaysWhenClearingThePendingRecordFails() = scope.runTest {
        // 切换已核对，但清理记录没落盘
        file.shouldFail = { it[KEY_PENDING] == null }
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP)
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
        assertEquals("小米密码管理", displayNameOf(vm.state.value.autofillServices, vm.state.value.current!!.autofill))
    }

    @Test fun refreshRereadsValuesChangedOutsideTheApp() = scope.runTest {
        val vm = connectedViewModel()
        settings.stored[CredentialKey.PRIMARY] = Present(OP.flatten())
        settings.stored.remove(CredentialKey.AUTOFILL)
        now = 9000L
        vm.onReadCurrentClicked()
        advanceUntilIdle()
        assertEquals(Present(OP.flatten()), vm.state.value.current?.primary)
        assertNull(displayNameOf(vm.state.value.autofillServices, vm.state.value.current!!.autofill))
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
        assertTrue(showManualPairForm(PairingState.Failed(PairingFailure.Raw("x")), notificationsAllowed = true, searchTimedOut = false))
        assertTrue(showManualPairForm(PairingState.Searching, notificationsAllowed = true, searchTimedOut = true))
        assertFalse(showManualPairForm(PairingState.Searching, notificationsAllowed = true, searchTimedOut = false))
        assertFalse(showManualPairForm(PairingState.AwaitingCode(1), notificationsAllowed = true, searchTimedOut = false))
    }

    @Test fun shizukuBinderInBackgroundWaitsForForeground() = scope.runTest {
        val vm = viewModel(); advanceUntilIdle()
        vm.onBackground()
        shizuku = ShizukuState.READY
        vm.onShizukuChanged(); advanceUntilIdle()
        assertEquals(ShizukuState.READY, vm.state.value.shizuku)
        assertTrue(channels.kinds.isEmpty()); assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        vm.onForeground(); vm.onShizukuChanged(); advanceUntilIdle()   // 同 Activity 的 onStart → onResume
        assertEquals(ConnectionState.Connected(ChannelKind.SHIZUKU), vm.state.value.connection)
        assertEquals(listOf(ChannelKind.SHIZUKU), channels.kinds)
    }

    @Test fun operationsReuseOneConnection() = scope.runTest {
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP); advanceUntilIdle()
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

    @Test fun manualDisconnectDuringOperationKeepsStorageFailure() = scope.runTest {
        val vm = connectedViewModel()
        // 记录没落盘，写系统设置之前就失败
        file.shouldFail = { it[KEY_PENDING] != null }
        var tapped = false
        settings.beforeRead = {
            // 断开推迟到这次读写结束
            if (!tapped) {
                tapped = true
                vm.onDisconnectClicked()
            }
        }
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        // 失败与连接无关，不能改报成「请先连接」
        val result = vm.state.value.result as OperationResult.Failed
        assertEquals(RollbackResult.NotNeeded, result.rollback)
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

    @Test fun shizukuBinderArrivingAfterStartConnectsSilently() = scope.runTest {
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(Tab.CONNECT, vm.state.value.tab)
        assertEquals(ShizukuState.UNAVAILABLE, vm.state.value.shizuku)
        shizuku = ShizukuState.READY
        vm.onShizukuChanged()
        assertEquals(ShizukuState.READY, vm.state.value.shizuku)
        assertEquals(Tab.SWITCH, vm.state.value.tab)
        advanceUntilIdle()
        assertEquals(ConnectionState.Connected(ChannelKind.SHIZUKU), vm.state.value.connection)
        assertEquals(listOf(ChannelKind.SHIZUKU), channels.kinds)
        assertEquals(base, vm.state.value.current)
    }

    @Test fun shizukuBinderAfterUserActionDoesNotTakeOver() = scope.runTest {
        val touches = listOf<(MainViewModel) -> Unit>(
            { it.selectTab(Tab.SWITCH); it.selectTab(Tab.CONNECT) },
            { it.onReadCurrentClicked() },
            { it.onRestoreClicked() },
            { it.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING) },     // 时间线停在配对步骤，还没去连
        )
        for (touch in touches) {
            shizuku = ShizukuState.UNAVAILABLE
            val vm = viewModel()
            advanceUntilIdle()
            vm.onWirelessInputsChanged(readyInputs.copy(paired = false))
            touch(vm)
            advanceUntilIdle()
            val guideOpen = vm.state.value.guideOpen
            shizuku = ShizukuState.READY
            vm.onShizukuChanged()
            advanceUntilIdle()
            // 用户已经动过界面，不替他切页或连接
            assertEquals(Tab.CONNECT, vm.state.value.tab)
            assertTrue(channels.kinds.isEmpty())
            assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
            assertEquals(ShizukuState.READY, vm.state.value.shizuku)
            assertEquals(guideOpen, vm.state.value.guideOpen)
        }
    }

    @Test fun shizukuBinderWhileConnectingOrConnectedDoesNotTakeOver() = scope.runTest {
        paired = true
        val gate = CompletableDeferred<Unit>()
        channels.gate = gate   // 静默连接还在进行
        val vm = viewModel()
        runCurrent()
        assertTrue(vm.state.value.connection is ConnectionState.Connecting)
        shizuku = ShizukuState.READY
        vm.onShizukuChanged()
        runCurrent()
        assertEquals(listOf(ChannelKind.WIRELESS_DEBUGGING), channels.kinds)
        // 连上之后 binder 再次到达也不换通道
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), vm.state.value.connection)
        vm.onShizukuChanged()
        advanceUntilIdle()
        assertEquals(listOf(ChannelKind.WIRELESS_DEBUGGING), channels.kinds)
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), vm.state.value.connection)
        // 已不在启动窗口里，按会话自己的规则重连，不改连 Shizuku
        vm.onBackground()
        advanceTimeBy(30_001)
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        vm.onShizukuChanged()
        advanceUntilIdle()
        assertEquals(listOf(ChannelKind.WIRELESS_DEBUGGING), channels.kinds)
    }

    @Test fun startupShizukuConnectIsTriedOnceAndSilently() = scope.runTest {
        channels.next = { ChannelOpenResult.Error("Shizuku is not running") }
        val vm = viewModel()
        advanceUntilIdle()
        shizuku = ShizukuState.READY
        vm.onShizukuChanged()
        advanceUntilIdle()
        // 静默失败不记原因
        assertEquals(listOf(ChannelKind.SHIZUKU), channels.kinds)
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        assertNull(vm.state.value.shizukuFailure)
        assertNull(vm.state.value.result)
        assertEquals(Tab.SWITCH, vm.state.value.tab)
        // 启动时只试一次
        vm.onShizukuChanged()
        advanceUntilIdle()
        assertEquals(1, channels.kinds.size)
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

    @Test fun wirelessGuideStaysOpenBrieflyThenClosesAfterConnect() = scope.runTest {
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), vm.state.value.connection)
        // 验证完成后先不关闭，让用户看清完成状态
        assertTrue(vm.state.value.guideOpen)
        assertEquals(StepStatus.DONE, vm.statusOf(TimelineStep.CONNECT))
        assertEquals(StepStatus.DONE, vm.statusOf(TimelineStep.VERIFY))
        advanceTimeBy(1_999)
        runCurrent()
        assertTrue(vm.state.value.guideOpen)
        advanceTimeBy(2)
        runCurrent()
        assertFalse(vm.state.value.guideOpen)
    }

    @Test fun disconnectDuringGuideCloseDelayCancelsAutoClose() = scope.runTest {
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertTrue(vm.state.value.guideOpen)
        // 旧定时器要取消，不能误关之后重新打开的时间线
        vm.onDisconnectClicked()
        runCurrent()
        assertFalse(vm.state.value.guideOpen)
        vm.onWirelessInputsChanged(readyInputs.copy(paired = false))
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertTrue(vm.state.value.guideOpen)
        advanceTimeBy(3_000)
        runCurrent()
        assertTrue(vm.state.value.guideOpen)
    }

    @Test fun wirelessGuideWaitsForSlowInitialReadBeforeTwoSecondDelay() = scope.runTest {
        val readGate = CompletableDeferred<Unit>()
        settings.readGate = readGate
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), vm.state.value.connection)
        // 首次读取没结束时，超过 2 秒也不收起
        advanceTimeBy(2_500)
        runCurrent()
        assertTrue(vm.state.value.guideOpen)
        assertEquals(StepStatus.CURRENT, vm.statusOf(TimelineStep.VERIFY))
        // 读取完成后才开始倒计时
        readGate.complete(Unit)
        runCurrent()
        assertEquals(StepStatus.DONE, vm.statusOf(TimelineStep.VERIFY))
        assertTrue(vm.state.value.guideOpen)
        advanceTimeBy(1_999)
        runCurrent()
        assertTrue(vm.state.value.guideOpen)
        advanceTimeBy(2)
        runCurrent()
        assertFalse(vm.state.value.guideOpen)
    }

    @Test fun wirelessGuideStaysOpenOnReadFailureAndClosesAfterRetrySucceeds() = scope.runTest {
        settings.readError = IllegalStateException("read failed")
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), vm.state.value.connection)
        assertTrue(vm.state.value.guideOpen)
        assertEquals(StepStatus.CURRENT, vm.statusOf(TimelineStep.VERIFY))
        assertTrue(vm.state.value.result is OperationResult.Failed)
        // 读取失败时不自动收起
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(vm.state.value.guideOpen)
        settings.readError = null
        vm.onReadCurrentClicked()
        runCurrent()
        assertEquals(StepStatus.DONE, vm.statusOf(TimelineStep.VERIFY))
        assertTrue(vm.state.value.guideOpen)
        advanceTimeBy(2_001)
        runCurrent()
        assertFalse(vm.state.value.guideOpen)
    }

    @Test fun manualCollapseDuringGuideDelayCancelsAutoClose() = scope.runTest {
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertTrue(vm.state.value.guideOpen)
        // 手动收起后，旧定时器不能关掉重新打开的引导
        vm.onGuideCancelled()
        runCurrent()
        assertFalse(vm.state.value.guideOpen)
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), vm.state.value.connection)
        vm.onDisconnectClicked()
        vm.onWirelessInputsChanged(readyInputs.copy(paired = false))
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertTrue(vm.state.value.guideOpen)
        advanceTimeBy(3_000)
        runCurrent()
        assertTrue(vm.state.value.guideOpen)
    }

    @Test fun reconnectClearsPreviousInitialReadFailureAfterAutoReadSucceeds() = scope.runTest {
        settings.readError = IllegalStateException("first read failed")
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), vm.state.value.connection)
        assertEquals(FailureCause.Raw("IllegalStateException: first read failed"), vm.state.value.connectVerifyFailure)
        assertEquals(StepStatus.CURRENT, vm.statusOf(TimelineStep.VERIFY))
        assertTrue(vm.state.value.guideOpen)
        vm.onDisconnectClicked()
        runCurrent()
        assertNull(vm.state.value.connectVerifyFailure)
        settings.readError = null
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), vm.state.value.connection)
        assertNull(vm.state.value.connectVerifyFailure)
        assertNull(vm.state.value.result)
        assertEquals(StepStatus.DONE, vm.statusOf(TimelineStep.VERIFY))
        assertTrue(vm.state.value.guideOpen)
        advanceTimeBy(2_001)
        runCurrent()
        assertFalse(vm.state.value.guideOpen)
    }

    @Test fun wirelessInitialReadFailureWithPendingMismatchShowsConnectFailureAndUpdatesMismatchOnRetry() = scope.runTest {
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        advanceUntilIdle()
        // 制造一次写后读回不一致
        settings.readOverride = { key, value -> if (key == CredentialKey.PRIMARY) Unset else value }
        vm.onPasskeyChosen(OP)
        advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Mismatch)
        assertTrue(vm.state.value.hasPending)
        vm.onDisconnectClicked()
        runCurrent()
        settings.readOverride = null
        settings.readError = IllegalStateException("read failed while pending")
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), vm.state.value.connection)
        assertTrue(vm.state.value.guideOpen)
        assertEquals(StepStatus.CURRENT, vm.statusOf(TimelineStep.VERIFY))
        assertEquals(FailureCause.Raw("IllegalStateException: read failed while pending"), vm.state.value.connectVerifyFailure)
        assertTrue(vm.state.value.result is OperationResult.Mismatch)
        assertTrue(vm.state.value.hasPending)
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(vm.state.value.guideOpen)
        settings.readError = null
        settings.stored[CredentialKey.PRIMARY] = Present(BW.flatten())
        vm.onReadCurrentClicked()
        runCurrent()
        val updatedMismatch = vm.state.value.result as OperationResult.Mismatch
        assertEquals(Present(BW.flatten()), updatedMismatch.conflict.actual.primary)
        assertNull(vm.state.value.connectVerifyFailure)
        assertEquals(StepStatus.DONE, vm.statusOf(TimelineStep.VERIFY))
        assertTrue(vm.state.value.guideOpen)
        advanceTimeBy(2_001)
        runCurrent()
        assertFalse(vm.state.value.guideOpen)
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

    @Test fun connectingAfterPairingRemovesPairingNotification() = scope.runTest {
        val vm = viewModel()
        vm.onWirelessInputsChanged(readyInputs.copy(paired = false))
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        advanceUntilIdle()
        vm.onPairingCompleted()
        vm.onWirelessInputsChanged(readyInputs)
        advanceUntilIdle()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), vm.state.value.connection)
        assertEquals(1, pairingStops)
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
        vm.onPasskeyChosen(OP)
        runCurrent()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertEquals(2, channels.kinds.size)
    }

    @Test fun failedSilentReconnectIsNotRetriedLater() = scope.runTest {
        val vm = idleDisconnectedViewModel()
        channels.next = { ChannelOpenResult.Error("Shizuku is not running") }
        vm.onPasskeyChosen(OP)
        runCurrent()
        assertEquals(OperationResult.NotConnected, vm.state.value.result)
        // 通道恢复后也不补做这次操作
        channels.next = { ChannelOpenResult.Ready(settings) }
        advanceUntilIdle()
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        assertTrue(settings.writes.isEmpty())
    }

    @Test fun silentReconnectClosesOpenGuide() = scope.runTest {
        val vm = idleDisconnectedViewModel()
        channels.next = { kind ->
            if (kind == ChannelKind.WIRELESS_DEBUGGING) ChannelOpenResult.WirelessDebuggingUnavailable else ChannelOpenResult.Ready(settings)
        }
        vm.onWirelessInputsChanged(readyInputs)
        vm.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING)
        runCurrent()
        assertTrue(vm.state.value.guideOpen)
        assertEquals(1, vm.state.value.connectFailures)
        assertEquals(ChannelOpenResult.WirelessDebuggingUnavailable, vm.state.value.wirelessFailure)
        // 操作前静默重连的是上一次的 Shizuku
        vm.onReadCurrentClicked()
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.SHIZUKU), vm.state.value.connection)
        assertFalse(vm.state.value.guideOpen)
        assertEquals(0, vm.state.value.connectFailures)
        assertNull(vm.state.value.wirelessFailure)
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
        vm.onPasskeyChosen(OP)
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

    @Test fun mismatchLocksChangesUntilUserChooses() = scope.runTest {
        store.commit(PersistedState(pending = planChange(base, ChangeTarget(OP, OP_AF))))
        settings.stored[CredentialKey.ENABLED] = Present(X.flatten() + ":" + OP.flatten())
        settings.stored[CredentialKey.PRIMARY] = Present(OP.flatten())
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        assertTrue((vm.state.value.result as OperationResult.Mismatch).blockedNewChange)
        assertTrue(changesLocked(vm.state.value))
        assertEquals(base.autofill, settings[CredentialKey.AUTOFILL])
        vm.onDisconnectClicked()
        vm.onAcceptPendingClicked()                       // 不需要连接
        assertFalse(vm.state.value.hasPending)
        assertFalse(changesLocked(vm.state.value))
    }

    @Test fun refreshKeepsMismatchChoices() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Mismatch)
        // 刷新照常可用，但不丢掉等用户选择的提示
        settings.stored[CredentialKey.PRIMARY] = Present(BW.flatten())
        now = 7000L
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Mismatch)
        assertTrue(changesLocked(vm.state.value))
        assertEquals(Present(BW.flatten()), vm.state.value.current?.primary)
        assertEquals(7000L, vm.state.value.currentReadAtMillis)
        assertEquals(Present(BW.flatten()), (vm.state.value.result as OperationResult.Mismatch).conflict.actual.primary)
    }

    @Test fun autoReadAfterReconnectUpdatesMismatchTable() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        vm.onDisconnectClicked()
        settings.stored[CredentialKey.AUTOFILL] = Present(BW_AF.flatten())
        vm.onConnectClicked(ChannelKind.SHIZUKU); advanceUntilIdle()
        val mismatch = vm.state.value.result as OperationResult.Mismatch
        assertEquals(Present(BW_AF.flatten()), mismatch.conflict.actual.autofill)
        assertTrue(changesLocked(vm.state.value))
    }

    @Test fun failedRefreshKeepsMismatchChoices() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        val mismatch = vm.state.value.result as OperationResult.Mismatch
        // 刷新失败不影响不一致的结论和两个选择
        settings.readError = RuntimeException("boom")
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertEquals(mismatch, vm.state.value.result)
        // 未连接时刷新也不顶掉它
        settings.readError = null
        vm.onDisconnectClicked()
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        assertEquals(mismatch, vm.state.value.result)
        assertTrue(changesLocked(vm.state.value))
        // 接受当前配置不需要连接
        vm.onAcceptPendingClicked()
        assertFalse(vm.state.value.hasPending)
        assertFalse(changesLocked(vm.state.value))
    }

    @Test fun refreshingIsSetOnlyForManualRead() = scope.runTest {
        val vm = connectedViewModel()
        var seen: Boolean? = null
        settings.beforeRead = { seen = vm.state.value.refreshing }
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertEquals(true, seen); assertFalse(vm.state.value.refreshing)
        // 切换操作里的读取不算手动刷新
        seen = null
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        assertEquals(false, seen)
        assertFalse(vm.state.value.refreshing)
    }

    @Test fun autoReadAfterConnectNeverSetsRefreshing() = scope.runTest {
        shizuku = ShizukuState.READY
        val seen = mutableListOf<Boolean>()
        lateinit var vm: MainViewModel
        settings.beforeRead = { seen += vm.state.value.refreshing }
        vm = viewModel()
        advanceUntilIdle()
        assertEquals(ConnectionState.Connected(ChannelKind.SHIZUKU), vm.state.value.connection)
        assertEquals(base, vm.state.value.current)
        assertTrue(seen.isNotEmpty())
        assertTrue(seen.none { it })
        assertFalse(vm.state.value.refreshing)
    }

    @Test fun pullWhileBusyIsIgnored() = scope.runTest {
        val vm = connectedViewModel()
        var duringWrite: Boolean? = null
        var pulled = false
        settings.beforeWrite = {
            if (!pulled) {
                pulled = true
                vm.onReadCurrentClicked()
                duringWrite = vm.state.value.refreshing
            }
        }
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        // 忙碌时的刷新被忽略，没有第二次读取顶掉操作结果
        assertEquals(false, duringWrite)
        assertFalse(vm.state.value.refreshing)
        assertEquals(ChangeKind.PASSKEY, (vm.state.value.result as OperationResult.Verified).kind)
        assertEquals(UserAction.PASSKEY, vm.state.value.resultAction)
    }

    // 操作中途存储里已有待核对记录，同步过来会让「撤销」闪一下
    @Test fun pullWhileBusyDoesNotSyncStoreFlagsMidOperation() = scope.runTest {
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        assertTrue(undoOnResultBar(vm.state.value))
        var pulled = false
        var pendingDuringWrite: Boolean? = null
        var undoOnBarDuringWrite: Boolean? = null
        settings.beforeWrite = {
            if (!pulled) {
                pulled = true
                vm.onReadCurrentClicked()
                pendingDuringWrite = vm.state.value.hasPending
                undoOnBarDuringWrite = undoOnResultBar(vm.state.value)
            }
        }
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        assertEquals(false, pendingDuringWrite)
        assertEquals(true, undoOnBarDuringWrite)
        assertEquals(ChangeKind.AUTOFILL, (vm.state.value.result as OperationResult.Verified).kind)
        assertFalse(vm.state.value.hasPending)
        assertTrue(undoOnResultBar(vm.state.value))
    }

    @Test fun openingSettingsDropsTheShownNotice() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        settings.readError = RuntimeException("boom")
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertEquals(Notice.REFRESH_FAILED, vm.state.value.notice)
        vm.openSettings()
        assertNull(vm.state.value.notice)
    }

    @Test fun refreshFailureWithMismatchShowsNotice() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        val mismatch = vm.state.value.result as OperationResult.Mismatch
        assertNull(vm.state.value.notice)
        settings.readError = RuntimeException("boom")
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertEquals(mismatch, vm.state.value.result); assertEquals(Notice.REFRESH_FAILED, vm.state.value.notice)
        vm.onNoticeShown(); assertNull(vm.state.value.notice)
        settings.readError = null
        vm.onDisconnectClicked()
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertEquals(mismatch, vm.state.value.result); assertEquals(Notice.CONNECT_FIRST, vm.state.value.notice)
        assertFalse(vm.state.value.refreshing)
    }

    @Test fun successfulRefreshWithMismatchHasNoNotice() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Mismatch)
        assertNull(vm.state.value.notice)
    }

    @Test fun refreshFailureWithoutMismatchUsesResultBar() = scope.runTest {
        val vm = connectedViewModel()
        settings.readError = RuntimeException("boom")
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertNull(vm.state.value.notice)
        assertTrue(vm.state.value.result is OperationResult.Failed)
    }

    @Test fun refreshActionOnlyOnSwitchTab() {
        assertTrue(showRefreshAction(MainUiState(tab = Tab.SWITCH)))
        assertFalse(showRefreshAction(MainUiState(tab = Tab.CONNECT)))
    }

    @Test fun acceptThatCannotBeSavedSaysSo() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onAcceptPendingClicked()
        assertTrue(vm.state.value.hasPending)
        assertNull(vm.state.value.result)
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        file.shouldFail = { true }
        vm.onAcceptPendingClicked()
        assertEquals(
            OperationResult.Failed(FailureCause.Message.ACCEPT_NOT_PERSISTED, RollbackResult.NotNeeded),
            vm.state.value.result,
        )
        assertTrue(vm.state.value.hasPending)
    }

    @Test fun acceptIgnoredWhileAnotherOperationRuns() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Mismatch)
        // 重新核对进行中，不能同时改存储
        settings.beforeRead = { vm.onAcceptPendingClicked() }
        vm.onRecheckClicked(); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Mismatch)
        assertTrue(vm.state.value.hasPending)
    }

    @Test fun restoreShowsPreviewBeforeWriting() = scope.runTest {
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        val writes = settings.writes.size
        vm.onRestoreClicked(); advanceUntilIdle()
        assertNotNull(vm.state.value.restorePreview)
        assertEquals(writes, settings.writes.size)
        vm.onRestoreConfirmed(); advanceUntilIdle()
        assertEquals(ChangeKind.RESTORE, (vm.state.value.result as OperationResult.Verified).kind)
        assertNull(vm.state.value.restorePreview)
        assertNull(store.load().backup)
    }

    @Test fun restoreDismissedWritesNothing() = scope.runTest {
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        val writes = settings.writes.size
        vm.onRestoreClicked(); advanceUntilIdle()
        vm.onRestoreDismissed()
        assertNull(vm.state.value.restorePreview)
        // 确认框关掉后迟到的点击也不写
        vm.onRestoreConfirmed(); advanceUntilIdle()
        assertEquals(writes, settings.writes.size)
        assertNotNull(store.load().backup)
    }

    @Test fun choosingPasskeyProviderOffersUndo() = scope.runTest {
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        assertEquals(ChangeKind.PASSKEY, (vm.state.value.result as OperationResult.Verified).kind)
        assertTrue(vm.state.value.hasUndo)
        assertTrue(undoOnResultBar(vm.state.value))
    }

    @Test fun choosingAutofillServiceWritesAutofill() = scope.runTest {
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        assertEquals(Present(OP_AF.flatten()), settings[CredentialKey.AUTOFILL])
        assertEquals(ChangeKind.AUTOFILL, (vm.state.value.result as OperationResult.Verified).kind)
    }

    @Test fun unifyThenUndoRestoresAllThree() = scope.runTest {
        val vm = connectedViewModel()
        vm.onUnifyChosen(OP, OP_AF); advanceUntilIdle()
        assertEquals(ChangeKind.UNIFY, (vm.state.value.result as OperationResult.Verified).kind)
        vm.onUndoClicked(); advanceUntilIdle()
        assertEquals(ChangeKind.UNDO, (vm.state.value.result as OperationResult.Verified).kind)
        assertEquals(base, stored())
        assertFalse(vm.state.value.hasUndo)
    }

    @Test fun removedTargetWritesNothing() = scope.runTest {
        val vm = connectedViewModel()
        providerSource.autofill = fakeAutofill.filter { it.component != OP_AF }
        vm.onUnifyChosen(OP, OP_AF); advanceUntilIdle()
        assertEquals(OperationResult.TargetUnavailable, vm.state.value.result)
        assertTrue(settings.writes.isEmpty())
        assertEquals(listOf(X_AF), vm.state.value.autofillServices.map { it.component })
        assertEquals(listOf("com.xiaomi.passkey"), vm.state.value.unifyCandidates.map { it.packageName })
    }

    @Test fun undoBlockedWhenChangedElsewhere() = scope.runTest {
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        settings.stored[CredentialKey.PRIMARY] = Present(BW.flatten())
        val writes = settings.writes.size
        vm.onUndoClicked(); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.ChangedElsewhere)
        assertFalse(vm.state.value.hasUndo)
        assertEquals(writes, settings.writes.size)
        assertEquals(Present(BW.flatten()), vm.state.value.current?.primary)
    }

    @Test fun staleRestorePreviewAsksAgain() = scope.runTest {
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        vm.onRestoreClicked(); advanceUntilIdle()
        assertFalse(vm.state.value.restorePreviewChanged)
        settings.stored[CredentialKey.AUTOFILL] = Present(OP_AF.flatten())
        val writes = settings.writes.size
        vm.onRestoreConfirmed(); advanceUntilIdle()
        assertEquals(Present(OP_AF.flatten()), vm.state.value.restorePreview!!.current.autofill)
        assertTrue(vm.state.value.restorePreviewChanged)
        assertEquals(writes, settings.writes.size)
        // 卡片和确认框要显示同一份值
        assertEquals(Present(OP_AF.flatten()), vm.state.value.current?.autofill)
    }

    @Test fun restoreDialogStaysWhileRestoring() = scope.runTest {
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        vm.onRestoreClicked(); advanceUntilIdle()
        var previewWhileWriting: Any? = null
        settings.beforeWrite = {
            // 已在写入，点「取消」不会停下，确认框也不关
            vm.onRestoreDismissed()
            previewWhileWriting = vm.state.value.restorePreview
        }
        vm.onRestoreConfirmed(); advanceUntilIdle()
        assertNotNull(previewWhileWriting)
        assertEquals(ChangeKind.RESTORE, (vm.state.value.result as OperationResult.Verified).kind)
        assertNull(vm.state.value.restorePreview)
    }

    @Test fun revertFromMismatchRestoresBeforeValues() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Mismatch)
        vm.onRevertPendingClicked(); advanceUntilIdle()
        assertEquals(ChangeKind.REVERT, (vm.state.value.result as OperationResult.Verified).kind)
        assertEquals(base, stored())
        assertFalse(vm.state.value.hasPending)
        assertFalse(changesLocked(vm.state.value))
    }

    @Test fun revertAfterOutsideChangeAsksAgain() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        settings.stored[CredentialKey.AUTOFILL] = Present(BW_AF.flatten())
        vm.onRevertPendingClicked(); advanceUntilIdle()
        val again = vm.state.value.result as OperationResult.Mismatch
        assertTrue(again.changedSinceShown)
        assertEquals(Present(BW_AF.flatten()), settings[CredentialKey.AUTOFILL])
        vm.onRevertPendingClicked(); advanceUntilIdle()
        assertEquals(ChangeKind.REVERT, (vm.state.value.result as OperationResult.Verified).kind)
    }

    @Test fun refreshThenRevertUsesRefreshedValues() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        settings.stored[CredentialKey.AUTOFILL] = Present(BW_AF.flatten())
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertEquals(Present(BW_AF.flatten()), (vm.state.value.result as OperationResult.Mismatch).conflict.actual.autofill)
        vm.onRevertPendingClicked(); advanceUntilIdle()
        assertEquals(ChangeKind.REVERT, (vm.state.value.result as OperationResult.Verified).kind)   // 不再多要一次确认
    }

    @Test fun offlineRevertKeepsMismatchAndLock() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onRecheckClicked(); advanceUntilIdle()
        val mismatch = vm.state.value.result as OperationResult.Mismatch
        vm.onDisconnectClicked()
        val writes = settings.writes.size
        vm.onRevertPendingClicked(); advanceUntilIdle()
        assertEquals(mismatch.conflict, (vm.state.value.result as OperationResult.Mismatch).conflict)
        assertTrue(changesLocked(vm.state.value))
        assertTrue(vm.state.value.hasPending)
        assertEquals(Notice.CONNECT_FIRST, vm.state.value.notice)
        assertEquals(writes, settings.writes.size)
    }

    @Test fun revertThatLosesTheChannelKeepsMismatchAndLock() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onRecheckClicked(); advanceUntilIdle()
        val mismatch = vm.state.value.result as OperationResult.Mismatch
        val writes = settings.writes.size
        settings.connected = false; settings.reconnectSucceeds = false
        vm.onRevertPendingClicked(); advanceUntilIdle()
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        assertEquals(mismatch.conflict, (vm.state.value.result as OperationResult.Mismatch).conflict)
        assertTrue(changesLocked(vm.state.value))
        assertTrue(vm.state.value.hasPending)
        assertEquals(Notice.CONNECT_FIRST, vm.state.value.notice)
        assertEquals(writes, settings.writes.size)
    }

    @Test fun offlineAcceptAfterOfflineRevertClearsRecord() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onRecheckClicked(); advanceUntilIdle()
        vm.onDisconnectClicked()
        val writes = settings.writes.size
        vm.onRevertPendingClicked(); advanceUntilIdle()
        vm.onAcceptPendingClicked()
        assertFalse(vm.state.value.hasPending)
        assertFalse(changesLocked(vm.state.value))
        assertFalse(vm.state.value.result is OperationResult.Mismatch)
        assertEquals(writes, settings.writes.size)
    }

    @Test fun reconnectAfterOfflineRevertRefreshesActualThenRevertChecksIt() = scope.runTest {
        halfWrittenUnify()
        val vm = connectedViewModel()
        vm.onRecheckClicked(); advanceUntilIdle()
        vm.onDisconnectClicked()
        vm.onRevertPendingClicked(); advanceUntilIdle()
        settings.stored[CredentialKey.AUTOFILL] = Present(BW_AF.flatten())
        vm.onConnectClicked(ChannelKind.SHIZUKU); advanceUntilIdle()
        assertEquals(Present(BW_AF.flatten()), (vm.state.value.result as OperationResult.Mismatch).conflict.actual.autofill)
        vm.onRevertPendingClicked(); advanceUntilIdle()
        assertEquals(ChangeKind.REVERT, (vm.state.value.result as OperationResult.Verified).kind)
        assertEquals(base, stored())
        assertFalse(vm.state.value.hasPending)
    }

    @Test fun redoRestoreForV1RecordAcceptsThenPreviews() = scope.runTest {
        // 旧格式的恢复记录没有恢复前的值
        file.commit(mapOf("backup" to V1_BACKUP, KEY_PENDING to V1_PENDING_RESTORE))
        val vm = connectedViewModel()
        vm.onRecheckClicked(); advanceUntilIdle()
        val mismatch = vm.state.value.result as OperationResult.Mismatch
        assertFalse(mismatch.conflict.record.canRevert)
        vm.onRedoRestoreClicked(); advanceUntilIdle()
        assertFalse(vm.state.value.hasPending)
        assertNotNull(vm.state.value.restorePreview)
        assertTrue(settings.writes.isEmpty())
    }

    @Test fun reopenedAppOffersEntriesWithoutConnecting() = scope.runTest {
        val change = planChange(base, ChangeTarget(passkey = OP))
        store.commit(PersistedState(backup = Backup(base, 1L), pending = change, undo = change))
        val vm = viewModel()
        advanceUntilIdle()
        with(vm.state.value) {
            assertTrue(hasUndo)
            assertTrue(hasPending)
        }
        vm.onUndoClicked(); advanceUntilIdle()
        assertEquals(OperationResult.NotConnected, vm.state.value.result)
        vm.onRecheckClicked(); advanceUntilIdle()
        assertEquals(OperationResult.NotConnected, vm.state.value.result)
        vm.onRestoreClicked(); advanceUntilIdle()
        assertEquals(OperationResult.NotConnected, vm.state.value.result)
        assertTrue(channels.kinds.isEmpty())
    }

    @Test fun noChangeKeepsUndo() = scope.runTest {
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.NoChange)
        assertTrue(vm.state.value.hasUndo)
    }

    @Test fun secondTapWhileBusyIsIgnored() = scope.runTest {
        paired = true
        val gate = CompletableDeferred<Unit>()
        channels.gate = gate
        val vm = viewModel()
        runCurrent()
        assertTrue(vm.state.value.connection is ConnectionState.Connecting)
        vm.onPasskeyChosen(OP)
        assertTrue(vm.state.value.busy)
        vm.onPasskeyChosen(OP)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(ChangeKind.PASSKEY, (vm.state.value.result as OperationResult.Verified).kind)
        assertEquals(2, settings.writes.size)
        assertEquals(1, channels.kinds.size)
    }

    @Test fun displayNameHandlesUnsetEmptyAndUnknown() {
        val names = SettingNames(fakeProviders, fakeAutofill, none = "无", follow = "跟随通行密钥提供方", credmanAutofill = null, separator = "、")
        assertNull(displayNameOf(fakeAutofill, SettingValue.Unset))
        assertNull(displayNameOf(fakeAutofill, Present("")))
        assertEquals("无", names.autofill(SettingValue.Unset))
        assertEquals("无", names.autofill(Present("")))
        assertEquals("1Password", displayNameOf(fakeAutofill, Present("com.onepassword.android/.Autofill")))
        assertEquals("gone.pkg", displayNameOf(fakeAutofill, Present("gone.pkg/.Svc")))
        assertEquals("garbage", displayNameOf(fakeAutofill, Present("garbage")))
    }

    @Test fun passkeyNoneClearsPrimaryOnlyAndOffersUndo() = scope.runTest {
        val vm = connectedViewModel()
        vm.onPasskeyNoneChosen(); advanceUntilIdle()
        assertEquals(ChangeKind.PASSKEY, (vm.state.value.result as OperationResult.Verified).kind)
        assertTrue(isNone(settings[CredentialKey.PRIMARY]))
        assertEquals(base.enabled, settings[CredentialKey.ENABLED])
        assertEquals(base.autofill, settings[CredentialKey.AUTOFILL])
        assertTrue(undoOnResultBar(vm.state.value))
        vm.onUndoClicked(); advanceUntilIdle()
        assertEquals(base.primary, settings[CredentialKey.PRIMARY])
    }

    @Test fun autofillNoneDeletesAutofillOnly() = scope.runTest {
        val vm = connectedViewModel()
        vm.onAutofillNoneChosen(); advanceUntilIdle()
        assertEquals(ChangeKind.AUTOFILL, (vm.state.value.result as OperationResult.Verified).kind)
        assertEquals(SettingValue.Unset, settings[CredentialKey.AUTOFILL])
        assertEquals(base.enabled, settings[CredentialKey.ENABLED])
        assertEquals(base.primary, settings[CredentialKey.PRIMARY])
    }

    @Test fun placeholderShowsFollowAndNoneStillDeletes() = scope.runTest {
        settings.stored[CredentialKey.AUTOFILL] = Present(AUTOFILL_CREDMAN_PLACEHOLDER)
        val vm = connectedViewModel()
        assertTrue(followsPasskeyProvider(vm.state.value.current!!.autofill, null))
        assertFalse(isNone(vm.state.value.current!!.autofill))
        vm.onAutofillNoneChosen(); advanceUntilIdle()
        assertEquals(SettingValue.Unset, settings[CredentialKey.AUTOFILL])
    }

    @Test fun noneAndFollowDisplayNames() {
        val credman = ComponentId("com.android.credentialmanager", "com.android.credentialmanager.autofill.CredentialAutofillService")
        val names = SettingNames(fakeProviders, fakeAutofill, none = "无", follow = "跟随通行密钥提供方", credmanAutofill = credman, separator = "、")
        assertEquals("无", names.autofill(SettingValue.Unset))
        assertEquals("无", names.autofill(Present("")))
        assertEquals("无", names.primary(Present("")))
        assertEquals("跟随通行密钥提供方", names.autofill(Present(AUTOFILL_CREDMAN_PLACEHOLDER)))
        assertEquals("跟随通行密钥提供方", names.autofill(Present(credman.flatten())))
        assertEquals("1Password", names.autofill(Present(OP_AF.flatten())))
    }

    @Test fun credmanAutofillComesFromProviderSource() = scope.runTest {
        val credman = ComponentId("com.android.credentialmanager", "com.android.credentialmanager.autofill.CredentialAutofillService")
        providerSource.credman = credman
        val vm = viewModel()
        assertEquals(credman, vm.state.value.credmanAutofill)
    }

    @Test fun entryVisibilityRules() {
        val record = planChange(base, ChangeTarget(passkey = OP))
        val failed = OperationResult.Failed(FailureCause.Raw("x"), RollbackResult.NotNeeded)
        val mismatch = OperationResult.Mismatch(Conflict(record, base), blockedNewChange = false)
        fun verified(kind: ChangeKind) = OperationResult.Verified(kind, base)
        val read = MainUiState(current = base)

        for (kind in listOf(ChangeKind.PASSKEY, ChangeKind.AUTOFILL, ChangeKind.UNIFY)) {
            val changed = read.copy(hasUndo = true, result = verified(kind))
            assertTrue(undoOnResultBar(changed))
            assertFalse(showUndoEntry(changed))
        }
        // 撤销记录还在但结果条换成了别的，需要单独的入口
        for (other in listOf(verified(ChangeKind.REVERT), OperationResult.NoChange(base), failed, null)) {
            val state = read.copy(hasUndo = true, result = other)
            assertFalse(undoOnResultBar(state))
            assertTrue(showUndoEntry(state))
        }
        assertFalse(undoOnResultBar(read.copy(result = verified(ChangeKind.PASSKEY))))
        assertFalse(showUndoEntry(read.copy(result = verified(ChangeKind.PASSKEY))))

        // 别的操作失败后，入口还在
        val pending = read.copy(hasPending = true)
        assertTrue(showRecheckEntry(pending))
        assertTrue(showRecheckEntry(pending.copy(result = failed)))
        assertTrue(showRecheckEntry(pending.copy(result = OperationResult.NoBackup)))
        // 结果条自己带了按钮，页面上只留一个入口
        assertFalse(showRecheckEntry(pending.copy(result = OperationResult.Unverifiable(record))))
        assertFalse(showRecheckEntry(pending.copy(result = mismatch)))
        assertFalse(showRecheckEntry(read.copy(result = failed)))

        assertFalse(changesLocked(read))
        assertTrue(canPick(read))
        assertTrue(canUseExisting(read))
        assertFalse(canPick(read.copy(busy = true)))
        assertFalse(canUseExisting(read.copy(busy = true)))

        // 没读到过当前值时不能选新的，但可以撤销和恢复
        val reopened = MainUiState(current = null, hasUndo = true)
        assertFalse(canPick(reopened))
        assertTrue(canUseExisting(reopened))
        assertTrue(showUndoEntry(reopened))

        val locked = pending.copy(hasUndo = true, result = mismatch)
        assertTrue(changesLocked(locked))
        assertFalse(canPick(locked))
        assertFalse(canUseExisting(locked))
        // 记录已不在，或只是无法核对时都不锁
        assertFalse(changesLocked(read.copy(result = mismatch)))
        assertFalse(changesLocked(pending.copy(result = OperationResult.Unverifiable(record))))
    }

    @Test fun failedFinalizeKeepsUndoOffResultBarAndOffersRecheck() = scope.runTest {
        val vm = connectedViewModel()
        vm.onAutofillChosen(OP_AF); advanceUntilIdle()
        assertTrue(undoOnResultBar(vm.state.value))
        file.shouldFail = { it[KEY_PENDING] == null }
        vm.onPasskeyNoneChosen(); advanceUntilIdle()
        assertEquals(ChangeKind.PASSKEY, (vm.state.value.result as OperationResult.Verified).kind)
        assertTrue(vm.state.value.hasPending)
        assertTrue(vm.state.value.hasUndo)
        // 撤销记录还是更早那次改动的，结果条上不能带「撤销」
        assertFalse(undoOnResultBar(vm.state.value))
        assertTrue(showRecheckEntry(vm.state.value))
    }

    @Test fun resultBarUndoOnlyWithoutPendingRecord() {
        val changed = MainUiState(current = base, hasUndo = true, result = OperationResult.Verified(ChangeKind.PASSKEY, base))
        assertTrue(undoOnResultBar(changed))
        assertFalse(showUndoEntry(changed))
        // 收尾没保存，撤销记录可能属于更早的改动
        val unfinished = changed.copy(hasPending = true)
        assertFalse(undoOnResultBar(unfinished))
        assertTrue(showUndoEntry(unfinished))
        assertTrue(showRecheckEntry(unfinished))
    }

    @Test fun otherProvidersSavedWritesEnabledListAndShowsUndo() = scope.runTest {
        val vm = connectedViewModel()
        vm.onOtherProvidersSaved(setOf(OP), emptySet())
        advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertEquals(UserAction.PASSKEY, vm.state.value.resultAction)
        assertEquals(setOf(X, OP), settings[CredentialKey.ENABLED].components())
        assertEquals(setOf(X, OP), vm.state.value.current!!.enabled.components())
        assertTrue(undoOnResultBar(vm.state.value))
    }

    @Test fun otherProvidersSavedWithUninstalledTargetWritesNothing() = scope.runTest {
        val vm = connectedViewModel()
        providerSource.list = fakeProviders.filter { it.component != OP }
        vm.onOtherProvidersSaved(setOf(OP), emptySet())
        advanceUntilIdle()
        assertEquals(OperationResult.TargetUnavailable, vm.state.value.result)
        assertTrue(settings.writes.isEmpty())
        assertEquals(providerSource.list, vm.state.value.providers)
    }

    @Test fun otherProvidersSavedWithNothingToggledDoesNothing() = scope.runTest {
        val vm = connectedViewModel()
        val before = vm.state.value.result
        vm.onOtherProvidersSaved(emptySet(), emptySet())
        advanceUntilIdle()
        assertEquals(before, vm.state.value.result)
        assertTrue(settings.writes.isEmpty())
    }

    @Test fun revertThatWouldBreakPrimaryKeepsMismatchWithNotice() = scope.runTest {
        store.commit(
            PersistedState(
                pending = planChange(
                    CredentialSnapshot(Present("${X.flatten()}:${BW.flatten()}"), Present(X.flatten()), base.autofill),
                    ChangeTarget(enable = setOf(OP), disable = setOf(BW)),
                ),
            ),
        )
        settings.stored[CredentialKey.ENABLED] = Present("${X.flatten()}:${OP.flatten()}:${BW.flatten()}")
        val vm = connectedViewModel()
        vm.onRecheckClicked(); advanceUntilIdle()
        val mismatch = vm.state.value.result as OperationResult.Mismatch
        // changedSinceShown 只看记录涉及的项，看不出首选在别处变了
        settings.stored[CredentialKey.PRIMARY] = Present(OP.flatten())
        val writes = settings.writes.size
        vm.onRevertPendingClicked(); advanceUntilIdle()
        val kept = vm.state.value.result as OperationResult.Mismatch
        assertEquals(mismatch.conflict.record, kept.conflict.record)
        // 实际值取自拦下时的快照，不沿用显示时的旧值
        assertEquals(Present(OP.flatten()), kept.conflict.actual.primary)
        assertEquals(Present(OP.flatten()), vm.state.value.current!!.primary)
        assertEquals(Notice.REVERT_BREAKS_PRIMARY, vm.state.value.notice)
        assertTrue(vm.state.value.hasPending)
        assertTrue(changesLocked(vm.state.value))
        assertEquals(writes, settings.writes.size)
    }

    @Test fun undoThatWouldBreakPrimaryReportsUndoAction() = scope.runTest {
        val vm = connectedViewModel()
        vm.onOtherProvidersSaved(setOf(OP), emptySet()); advanceUntilIdle()
        settings.stored[CredentialKey.PRIMARY] = Present(OP.flatten())
        vm.onUndoClicked(); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.PrimaryWouldBreak)
        assertEquals(UserAction.UNDO, vm.state.value.resultAction)
        assertFalse(vm.state.value.hasUndo)
    }

    @Test fun packageLineOnlyForInstalledSingleComponent() {
        assertEquals(OP.packageName, packageLineOf(fakeProviders, Present(OP.flatten())))
        assertNull(packageLineOf(fakeProviders, Unset))
        assertNull(packageLineOf(fakeProviders, Present("")))
        assertNull(packageLineOf(fakeProviders, Present("credential-provider")))
        assertNull(packageLineOf(fakeProviders, Present("com.example.gone/.Svc")))
    }

    private val OP2 = ComponentId(OP.packageName, "com.onepassword.android.Second")
    private val entries2 = fakeProviders + ProviderEntry(OP2, "1Password（二）", isSystem = false)

    private val opCandidate = UnifyCandidate(
        OP.packageName, "1Password",
        providers = listOf(ProviderEntry(OP, "1Password", isSystem = false), ProviderEntry(OP2, "1Password（二）", isSystem = false)),
        autofill = listOf(ProviderEntry(OP_AF, "1Password", isSystem = false)),
    )

    @Test fun unifyCandidateIsCurrentWhenPrimaryComponentsAllBelongToIt() {
        val both = CredentialSnapshot(Unset, Present("${OP.flatten()}:${OP2.flatten()}"), Present(OP_AF.flatten()))
        assertTrue(opCandidate.isCurrent(both))
    }

    @Test fun unifyCandidateIsNotCurrentWhenAPrimaryComponentBelongsElsewhere() {
        val mixed = CredentialSnapshot(Unset, Present("${OP.flatten()}:${X.flatten()}"), Present(OP_AF.flatten()))
        assertFalse(opCandidate.isCurrent(mixed))
    }

    @Test fun unifyCandidateIsCurrentForSingleComponentAndNeedsAutofillMatch() {
        assertTrue(opCandidate.isCurrent(CredentialSnapshot(Unset, Present(OP.flatten()), Present(OP_AF.flatten()))))
        assertFalse(opCandidate.isCurrent(CredentialSnapshot(Unset, Present(OP.flatten()), Present(X_AF.flatten()))))
        assertFalse(opCandidate.isCurrent(CredentialSnapshot(Unset, Present(""), Present(OP_AF.flatten()))))
        assertFalse(opCandidate.isCurrent(CredentialSnapshot(Unset, Unset, Present(OP_AF.flatten()))))
    }

    @Test fun primaryNameJoinsMultipleComponents() {
        val multiple = Present("${X.flatten()}:${OP.flatten()}")
        assertEquals("小米密码管理、1Password", primaryNameOf(fakeProviders, multiple, "、"))
        assertEquals("小米密码管理, 1Password", primaryNameOf(fakeProviders, multiple, ", "))
        assertEquals("小米密码管理", primaryNameOf(fakeProviders, Present(X.flatten()), "、"))
        assertNull(primaryNameOf(fakeProviders, Present(""), "、"))
        assertNull(primaryNameOf(fakeProviders, Unset, "、"))
        assertEquals("gone.pkg", primaryNameOf(fakeProviders, Present("gone.pkg/.A:gone.pkg/.B"), "、"))
    }

    @Test fun primaryPackageOfSameAppOnly() {
        assertEquals(OP.packageName, primaryPackageOf(Present("${OP.flatten()}:${OP2.flatten()}")))
        assertNull(primaryPackageOf(Present("${X.flatten()}:${OP.flatten()}")))
        assertNull(primaryPackageOf(Present("")))
        assertEquals(X.packageName, primaryPackageOf(Present(X.flatten())))
    }

    @Test fun packageLineOfMultiComponentPrimary() {
        val both = Present("${OP.flatten()}:${OP2.flatten()}")
        assertEquals(OP.packageName, packageLineOf(entries2, both))
        assertNull(packageLineOf(fakeProviders, both))
    }

    @Test fun readCurrentAlsoRequeriesInstalledLists() = scope.runTest {
        val vm = viewModel()
        val newList = listOf(fakeProviders.first())
        providerSource.list = newList
        providerSource.autofill = emptyList()
        // 查询已安装列表不依赖连接
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertEquals(newList, vm.state.value.providers)
        assertEquals(emptyList<ProviderEntry>(), vm.state.value.autofillServices)
    }

    @Test fun noneRowSelectedOnlyForUnsetOrEmpty() {
        assertTrue(isNone(SettingValue.Unset)); assertTrue(isNone(Present("")))
        assertFalse(isNone(Present(AUTOFILL_CREDMAN_PLACEHOLDER)))
    }

    @Test fun revertScopeIsWrittenKeysOrTheWholeRevertRecord() {
        // 统一为 OP 只需写首选，另两项只核对
        val start = CredentialSnapshot(Present("${X.flatten()}:${OP.flatten()}"), Present(X.flatten()), Present(OP_AF.flatten()))
        val unify = planChange(start, ChangeTarget(OP, OP_AF))
        assertEquals(listOf(false, true, false), unify.changes.map { inRevertScope(unify, it) })
        // 没完成的撤回再试时，整条都在范围内
        val revert = ChangeRecord(
            ChangeKind.REVERT,
            listOf(
                KeyChange(CredentialKey.ENABLED, start.enabled, start.enabled, Match.SAME),
                KeyChange(CredentialKey.PRIMARY, Present(OP.flatten()), start.primary, Match.SAME),
            ),
        )
        assertEquals(listOf(CredentialKey.PRIMARY), revert.writes.map { it.key })
        assertTrue(revert.changes.all { inRevertScope(revert, it) })
    }

    @Test fun rawFormOnlyWhenNamesMatchButRawDiffers() {
        assertTrue(needsRawForm(changed = true, "无", "无", SettingValue.Unset, Present("")))
        val follow = "跟随通行密钥提供方"
        assertTrue(needsRawForm(changed = true, follow, follow, Present(AUTOFILL_CREDMAN_PLACEHOLDER), Present("x.y/.Z")))
        assertFalse(needsRawForm(changed = true, "无", "1Password", SettingValue.Unset, Present(OP_AF.flatten())))
        assertFalse(needsRawForm(changed = true, "无", "无", Present(""), Present("")))
        // 短写法和完整写法不算有变化
        assertFalse(needsRawForm(changed = false, "1Password", "1Password", Present("com.onepassword.android/.Autofill"), Present(OP_AF.flatten())))
        assertEquals("未设置", rawFormOf(SettingValue.Unset, unset = "未设置", empty = "空值"))
        assertEquals("空值", rawFormOf(Present(""), unset = "未设置", empty = "空值"))
        assertEquals(AUTOFILL_CREDMAN_PLACEHOLDER, rawFormOf(Present(AUTOFILL_CREDMAN_PLACEHOLDER), unset = "未设置", empty = "空值"))
    }

    @Test fun unifyRowShowsUnknownTagOnlyWhenAllProvidersUnknown() {
        val other = ComponentId(OP.packageName, "com.onepassword.android.OtherService")
        val app = UnifyCandidate(
            packageName = OP.packageName,
            appLabel = "1Password",
            providers = listOf(
                ProviderEntry(OP, "1Password（A）", isSystem = false, passkey = PasskeySupport.UNKNOWN),
                ProviderEntry(other, "1Password（B）", isSystem = false, passkey = PasskeySupport.UNKNOWN),
            ),
            autofill = listOf(ProviderEntry(OP_AF, "1Password", isSystem = false)),
        )
        assertEquals(PasskeySupport.UNKNOWN, unifyRowTag(app))
        val mixed = app.copy(providers = listOf(app.providers[0], app.providers[1].copy(passkey = PasskeySupport.SUPPORTED)))
        assertNull(unifyRowTag(mixed))
    }

    private val rows3 = fakeProviders + ProviderEntry(BW, "Bitwarden", isSystem = false)

    private fun List<ProviderEntry>.only(vararg components: ComponentId) = filter { it.component in components }

    @Test fun otherProviderRowsExcludePrimaryComponents() {
        fun rowsFor(primary: SettingValue) = otherProviderRows(rows3, primary).map { it.component }
        assertEquals(listOf(OP, BW), rowsFor(Present(X.flatten())))
        // 首选写成短格式也要认出来
        assertEquals(listOf(OP, BW), rowsFor(Present("com.xiaomi.passkey/.ProviderService")))
        assertEquals(listOf(BW), rowsFor(Present("${X.flatten()}:${OP.flatten()}")))
        assertEquals(listOf(OP, X, BW), rowsFor(Present("")))
        assertEquals(listOf(OP, X, BW), rowsFor(Unset))
    }

    @Test fun enabledAmongReadsShortAndFullForms() {
        val rows = rows3.only(OP, BW)
        val enabled = Present("com.onepassword.android/.CredentialService:${X.flatten()}")
        assertEquals(setOf(OP), enabledAmong(rows, enabled))
    }

    @Test fun canTurnOnStopsAtFour() {
        assertEquals(4, MAX_OTHER_PROVIDERS)
        val five = (1..5).map { ComponentId("p$it.pkg", "p$it.pkg.Svc") }
        assertTrue(canTurnOn(five.take(3).toSet()))
        assertFalse(canTurnOn(five.take(4).toSet()))
        assertFalse(canTurnOn(five.toSet()))
    }

    @Test fun canTurnOnCountsOnlyDraftStillInRows() {
        val five = (1..5).map { ComponentId("p$it.pkg", "p$it.pkg.Svc") }
        // 第 4 个已被卸载：仍在草稿里，但已不是行
        val rows = (five.take(3) + five[4]).map { ProviderEntry(it, it.packageName, isSystem = false) }
        val draft = five.take(4).toSet()
        assertFalse(canTurnOn(draft))
        assertTrue(canTurnOn(rows, draft))
        assertFalse(canTurnOn(rows, five.take(3).toSet() + five[4]))
    }

    @Test fun togglesOfIsDiffInRowOrder() {
        val rows = rows3.only(OP, BW) + ProviderEntry(C, "C", isSystem = false)
        val toggles = togglesOf(rows, initial = setOf(OP), draft = setOf(C, BW))
        assertEquals(ProviderToggles(enable = linkedSetOf(BW, C), disable = setOf(OP)), toggles)
        // 集合相等不看顺序，这里另外检查是按行的顺序
        assertEquals(listOf(BW, C), toggles!!.enable.toList())
        assertNull(togglesOf(rows, initial = setOf(OP), draft = setOf(OP)))
    }

    @Test fun unlistedCountSkipsRowsAndPrimary() {
        val current = CredentialSnapshot(
            Present("${X.flatten()}:${OP.flatten()}:gone.pkg/.Svc:garbage:garbage"),
            Present(X.flatten()),
            Unset,
        )
        // 未安装的算 1 项；重复的无法解析片段按不同字符串算 1 项
        assertEquals(2, unlistedCount(current, rows3.only(OP)))
    }

    @Test fun manageOthersCountsMatchesPanelRowsAndUnlisted() {
        val onlyUnlisted = CredentialSnapshot(Present("${X.flatten()}:gone.pkg/.Svc"), Present(X.flatten()), Unset)
        assertEquals(ManageOthersCounts(listed = 0, unlisted = 1), manageOthersCounts(onlyUnlisted, fakeProviders))
        val both = CredentialSnapshot(Present("${X.flatten()}:${OP.flatten()}:gone.pkg/.Svc:bad"), Present(X.flatten()), Unset)
        assertEquals(ManageOthersCounts(listed = 1, unlisted = 2), manageOthersCounts(both, fakeProviders))
        val onlyListed = CredentialSnapshot(Present("${X.flatten()}:${OP.flatten()}"), Present(X.flatten()), Unset)
        assertEquals(ManageOthersCounts(listed = 1, unlisted = 0), manageOthersCounts(onlyListed, fakeProviders))
        val none = CredentialSnapshot(Present(X.flatten()), Present(X.flatten()), Unset)
        assertEquals(ManageOthersCounts(listed = 0, unlisted = 0), manageOthersCounts(none, fakeProviders))
    }

    private fun TestScope.lockedViewModel(): MainViewModel {
        checkAdbSecurity = true
        settings.adbSecurityOn = false
        return connectedViewModel()
    }

    @Test fun connectingTellsThatAdbSecurityIsOff() = scope.runTest {
        val vm = lockedViewModel()
        assertTrue(vm.state.value.adbSecurityOff)
        assertEquals(base, vm.state.value.current)
        assertNull(vm.state.value.result)
    }

    @Test fun otherBrandsNeverSeeTheAdbSecurityHint() = scope.runTest {
        settings.adbSecurityOn = false
        val vm = connectedViewModel()
        assertFalse(vm.state.value.adbSecurityOff)
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertEquals(0, settings.adbSecurityQueries)
    }

    @Test fun blockedChangeReplacesOldResultWithTheHint() = scope.runTest {
        checkAdbSecurity = true
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
        assertFalse(vm.state.value.adbSecurityOff)
        val before = stored()
        settings.adbSecurityOn = false

        vm.onUndoClicked(); advanceUntilIdle()

        assertTrue(vm.state.value.adbSecurityOff)
        assertNull(vm.state.value.result)
        // 提示可能已经滚出屏幕，所以另外说一声
        assertEquals(Notice.ADB_SECURITY_OFF, vm.state.value.notice)
        assertEquals(before, stored())
        assertTrue(vm.state.value.hasUndo)
        assertFalse(vm.state.value.busy)
    }

    @Test fun refreshStillReadsWhileAdbSecurityIsOff() = scope.runTest {
        val vm = lockedViewModel()
        settings.stored[CredentialKey.PRIMARY] = Present(OP.flatten())
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertEquals(Present(OP.flatten()), vm.state.value.current!!.primary)
        assertTrue(vm.state.value.adbSecurityOff)
        assertNull(vm.state.value.notice)
    }

    // 分屏里打开开关时，App 不会重新回到前台
    @Test fun hintDoesNotLingerWhenTheWriteWasAttempted() = scope.runTest {
        val vm = lockedViewModel()
        settings.adbSecurityOn = true
        settings.denyWritesWith = "java.lang.SecurityException: [android.permission.WRITE_SECURE_SETTINGS]"
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        assertTrue((vm.state.value.result as OperationResult.Failed).cause is FailureCause.WriteDenied)
        assertFalse(vm.state.value.adbSecurityOff)
    }

    // 没读到就没查开关，原来的提示照旧
    @Test fun failedRefreshKeepsTheHint() = scope.runTest {
        val vm = lockedViewModel()
        settings.readError = RuntimeException("boom")
        vm.onReadCurrentClicked(); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Failed)
        assertTrue(vm.state.value.adbSecurityOff)
    }

    // 在开发者选项里停留超过宽限，连接已断
    @Test fun hintIsCheckedAgainAfterReconnectingFromBackground() = scope.runTest {
        val vm = lockedViewModel()
        vm.onBackground(); advanceTimeBy(40_000)
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        assertFalse(vm.state.value.adbSecurityOff)
        vm.onForeground(); advanceUntilIdle()
        assertTrue(vm.state.value.adbSecurityOff)

        vm.onBackground(); advanceTimeBy(40_000)
        settings.adbSecurityOn = true
        vm.onForeground(); advanceUntilIdle()
        assertTrue(vm.state.value.connection is ConnectionState.Connected)
        assertFalse(vm.state.value.adbSecurityOff)
    }

    @Test fun comingBackAfterTurningItOnClearsTheHint() = scope.runTest {
        val vm = lockedViewModel()
        vm.onBackground()
        settings.adbSecurityOn = true
        vm.onForeground(); advanceUntilIdle()
        assertFalse(vm.state.value.adbSecurityOff)
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        assertTrue(vm.state.value.result is OperationResult.Verified)
    }

    @Test fun comingBackWithoutTurningItOnKeepsTheHint() = scope.runTest {
        val vm = lockedViewModel()
        vm.onBackground(); vm.onForeground(); advanceUntilIdle()
        assertTrue(vm.state.value.adbSecurityOff)
    }

    @Test fun comingBackDoesNotReadAgainWhenNothingIsBlocked() = scope.runTest {
        checkAdbSecurity = true
        val vm = connectedViewModel()
        val queries = settings.adbSecurityQueries
        now = 5_000L
        vm.onBackground(); vm.onForeground(); advanceUntilIdle()
        assertEquals(queries, settings.adbSecurityQueries)
        assertEquals(0L, vm.state.value.currentReadAtMillis)
    }

    @Test fun disconnectingDropsTheHintAndReconnectingChecksAgain() = scope.runTest {
        val vm = lockedViewModel()
        vm.onDisconnectClicked(); advanceUntilIdle()
        assertFalse(vm.state.value.adbSecurityOff)
        vm.onConnectClicked(ChannelKind.SHIZUKU); advanceUntilIdle()
        assertTrue(vm.state.value.adbSecurityOff)
    }

    // 用 ImmediateMain 才测得到：断开状态先送到界面，操作结果后到
    @Test fun hintDoesNotComeBackWhenDisconnectedDuringTheOperation() = scope.runTest {
        Dispatchers.setMain(ImmediateMain(dispatcher))
        val vm = lockedViewModel()
        val gate = CompletableDeferred<Unit>()
        settings.readGate = gate
        vm.onPasskeyChosen(OP); runCurrent()
        assertTrue(vm.state.value.busy)
        vm.onDisconnectClicked(); runCurrent()
        gate.complete(Unit); advanceUntilIdle()
        assertEquals(ConnectionState.Disconnected, vm.state.value.connection)
        assertFalse(vm.state.value.busy)
        assertFalse(vm.state.value.adbSecurityOff)
    }

    @Test fun blockedRevertKeepsTheMismatchAndItsChoices() = scope.runTest {
        halfWrittenUnify()
        val vm = lockedViewModel()
        vm.onRecheckClicked(); advanceUntilIdle()
        val mismatch = vm.state.value.result as OperationResult.Mismatch
        vm.onRevertPendingClicked(); advanceUntilIdle()
        assertEquals(mismatch.conflict, (vm.state.value.result as OperationResult.Mismatch).conflict)
        assertTrue(vm.state.value.adbSecurityOff)
        assertEquals(Notice.ADB_SECURITY_OFF, vm.state.value.notice)
        assertTrue(vm.state.value.hasPending)
        assertTrue(settings.writes.isEmpty())
    }

    @Test fun blockedRestoreClosesTheDialogAndKeepsTheBackup() = scope.runTest {
        checkAdbSecurity = true
        val vm = connectedViewModel()
        vm.onPasskeyChosen(OP); advanceUntilIdle()
        vm.onRestoreClicked(); advanceUntilIdle()
        assertNotNull(vm.state.value.restorePreview)
        settings.adbSecurityOn = false
        val before = stored()

        vm.onRestoreConfirmed(); advanceUntilIdle()

        assertNull(vm.state.value.restorePreview)
        assertNull(vm.state.value.result)
        assertTrue(vm.state.value.adbSecurityOff)
        assertNotNull(store.load().backup)
        assertEquals(before, stored())
    }
}
