package io.github.littlemiaoo.passkeyswitch.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.littlemiaoo.passkeyswitch.BuildVariantHooks
import io.github.littlemiaoo.passkeyswitch.core.ChangeTarget
import io.github.littlemiaoo.passkeyswitch.core.ChannelKind
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpenResult
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpener
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.ConnectionSession
import io.github.littlemiaoo.passkeyswitch.core.ConnectionState
import io.github.littlemiaoo.passkeyswitch.core.CredentialSnapshot
import io.github.littlemiaoo.passkeyswitch.core.CredentialSwitcher
import io.github.littlemiaoo.passkeyswitch.core.DeviceInfo
import io.github.littlemiaoo.passkeyswitch.core.DiagnosticsLog
import io.github.littlemiaoo.passkeyswitch.core.DiagnosticsReport
import io.github.littlemiaoo.passkeyswitch.core.DisconnectReason
import io.github.littlemiaoo.passkeyswitch.core.FailureCause
import io.github.littlemiaoo.passkeyswitch.core.OperationResult
import io.github.littlemiaoo.passkeyswitch.core.PersistedState
import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.ProviderSource
import io.github.littlemiaoo.passkeyswitch.core.RestorePreview
import io.github.littlemiaoo.passkeyswitch.core.RollbackResult
import io.github.littlemiaoo.passkeyswitch.core.ShizukuState
import io.github.littlemiaoo.passkeyswitch.core.StateStore
import io.github.littlemiaoo.passkeyswitch.core.StepStatus
import io.github.littlemiaoo.passkeyswitch.core.ThemePreference
import io.github.littlemiaoo.passkeyswitch.core.ThemePreferences
import io.github.littlemiaoo.passkeyswitch.core.TimelineEntry
import io.github.littlemiaoo.passkeyswitch.core.TimelineStep
import io.github.littlemiaoo.passkeyswitch.core.UnifyCandidate
import io.github.littlemiaoo.passkeyswitch.core.WirelessInputs
import io.github.littlemiaoo.passkeyswitch.core.acceptPendingChange
import io.github.littlemiaoo.passkeyswitch.core.unifyCandidates
import io.github.littlemiaoo.passkeyswitch.core.wirelessTimeline
import io.github.littlemiaoo.passkeyswitch.system.UpdateResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.ZoneId

/** RESTORE 包括预览和确认两步；ACCEPT 只动本机存储，不经过连接。 */
enum class UserAction { READ, PASSKEY, AUTOFILL, UNIFY, UNDO, RESTORE, RECHECK, REVERT, ACCEPT }

enum class Tab { CONNECT, SWITCH }

enum class Screen { MAIN, SETTINGS, ABOUT }

/** 一次性提示，显示后必须调用 [MainViewModel.onNoticeShown] 清掉。 */
enum class Notice {
    // 仅用于不一致、等用户选择时，说明显示的不是刚读到的值
    REFRESH_FAILED,

    // 仅用于不一致、等用户选择时
    CONNECT_FIRST,

    // 恢复到操作之前会让当前首选失效，没有写入；差异表和两个选择仍然有效
    REVERT_BREAKS_PRIMARY,

    // 页面顶部也有提示，但可能已经滚出屏幕
    ADB_SECURITY_OFF,
}

data class MainUiState(
    val tab: Tab = Tab.CONNECT,
    val screen: Screen = Screen.MAIN,
    val theme: ThemePreference = ThemePreference.SYSTEM,
    val checkingForUpdate: Boolean = false,
    val updateResult: UpdateResult? = null,
    val connection: ConnectionState = ConnectionState.Disconnected,
    val shizuku: ShizukuState = ShizukuState.UNAVAILABLE,
    val shizukuInstalled: Boolean = false,
    val guideOpen: Boolean = false,
    val timeline: List<TimelineEntry> = emptyList(),
    // 以下两项不记静默尝试的失败
    val wirelessFailure: ChannelOpenResult? = null,
    val shizukuFailure: ChannelOpenResult? = null,
    // 需要配对不算失败
    val connectFailures: Int = 0,
    val providers: List<ProviderEntry> = emptyList(),
    val autofillServices: List<ProviderEntry> = emptyList(),
    // 密码填充指向它时显示为「跟随通行密钥提供方」
    val credmanAutofill: ComponentId? = null,
    val unifyCandidates: List<UnifyCandidate> = emptyList(),
    // null 表示还没读到过；断开后不清空
    val current: CredentialSnapshot? = null,
    val currentReadAtMillis: Long? = null,
    // 随 current 一起更新，断开时复位；没有这个开关的系统始终为 false
    val adbSecurityOff: Boolean = false,
    val hasPending: Boolean = false,
    val hasUndo: Boolean = false,
    val busy: Boolean = false,
    // 只算用户手动发起的读取
    val refreshing: Boolean = false,
    val notice: Notice? = null,
    val result: OperationResult? = null,
    val resultAction: UserAction? = null,
    val restorePreview: RestorePreview? = null,
    val restorePreviewChanged: Boolean = false,
    // 断开、新建连接、发起读取或读到快照时清零
    val connectVerifyFailure: FailureCause? = null,
)

/**
 * 先连接、再操作：连接由 [ConnectionSession] 保持，没有连接时操作只提示先连接，之后连上也不补做。
 * 静默连接失败不显示原因，也不打开引导。
 */
class MainViewModel(
    private val providers: ProviderSource,
    channels: ChannelOpener,
    private val store: StateStore,
    private val log: DiagnosticsLog,
    private val shizukuState: () -> ShizukuState,
    private val shizukuInstalled: () -> Boolean,
    isPaired: () -> Boolean,
    private val clock: () -> Long,
    hooks: BuildVariantHooks,
    private val themePreferences: ThemePreferences,
    private val checkForUpdate: suspend () -> UpdateResult,
    private val checkAdbSecurity: Boolean,
    // 给了端口和配对码就直接配对
    private val startPairing: (port: Int?, code: String?) -> Unit = { _, _ -> },
    private val stopPairing: () -> Unit = {},
    backgroundGraceMs: Long = 30_000L,
    idleTimeoutMs: Long = 300_000L,
) : ViewModel() {
    private val session = ConnectionSession(channels, hooks::decorate, viewModelScope, log, backgroundGraceMs, idleTimeoutMs)

    private val mutableState = MutableStateFlow(MainUiState(theme = themePreferences.load()))
    val state: StateFlow<MainUiState> = mutableState

    // 内容在点击时就固定；previewed 是用户当时看到的值，RESTORE 时为 null 表示预览
    private data class Request(
        val action: UserAction,
        val target: ChangeTarget? = null,
        val previewed: CredentialSnapshot? = null,
    )

    // result 为 null 表示读取成功；adbSecurityOff 为 null 表示这次操作没查过
    private class Outcome(val result: OperationResult?, val snapshot: CredentialSnapshot?, val adbSecurityOff: Boolean?)

    // 只在主线程读写
    private var inFlight: UserAction? = null

    private var inputs = WirelessInputs(devOptionsEnabled = false, wifiConnected = false, notificationsUsable = false, paired = false)

    // 这次连接后已读到过当前设置；离开"已连接"时复位
    private var verified = false

    // 无线调试连上后，等首次读取完成再开始收起倒计时
    private var delayGuideClosePending = false

    private var guideCloseJob: Job? = null

    // Shizuku 的 binder 可能晚到，窗口开着时补做一次静默连接；用户有任何操作就关上，不再替用户连接。只在主线程读写
    private var startupWindowOpen = true

    // VM 在 Activity 启动过程中创建，所以初值为 true；只在主线程读写
    private var inForeground = true

    private var updateJob: Job? = null

    // 打开管理器后确实进入过后台，才在下次回前台时跳过重连
    private var awaitingShizukuDeparture = false
    private var shizukuDepartureTimeout: Job? = null
    private var returningFromShizuku = false

    init {
        refreshProviders()
        viewModelScope.launch { followConnection() }
        coldStart(isPaired)
    }

    override fun onCleared() {
        session.close()
    }

    fun selectTab(tab: Tab) {
        startupWindowOpen = false
        update { it.copy(tab = tab) }
    }

    fun openSettings() {
        startupWindowOpen = false
        // 不清掉的话，返回后会再弹一次已经看过的提示
        update { it.copy(screen = Screen.SETTINGS, notice = null) }
    }

    fun openAbout() {
        update { it.copy(screen = Screen.ABOUT) }
    }

    fun goBack() {
        when (state.value.screen) {
            Screen.ABOUT -> {
                updateJob?.cancel()
                updateJob = null
                update { it.copy(screen = Screen.SETTINGS, checkingForUpdate = false) }
            }
            Screen.SETTINGS -> update { it.copy(screen = Screen.MAIN) }
            Screen.MAIN -> Unit
        }
    }

    fun selectTheme(theme: ThemePreference) {
        update { it.copy(theme = theme) }
        themePreferences.save(theme)
    }

    fun onCheckForUpdate() {
        if (state.value.screen != Screen.ABOUT || state.value.checkingForUpdate) return
        update { it.copy(checkingForUpdate = true) }
        updateJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val result = checkForUpdate()
            ensureActive()
            updateJob = null
            update { it.copy(checkingForUpdate = false, updateResult = result) }
        }
        updateJob?.start()
    }

    fun onOpenShizuku(launchManager: () -> Boolean) {
        startupWindowOpen = false
        if (!launchManager()) {
            onShizukuLaunchStayedInForeground()
            return
        }
        if (state.value.guideOpen) closeGuide()
        awaitingShizukuDeparture = true
        shizukuDepartureTimeout?.cancel()
        shizukuDepartureTimeout = viewModelScope.launch {
            // 管理器入口可能立即结束，系统不派发焦点或生命周期变化
            delay(2_000)
            awaitingShizukuDeparture = false
            shizukuDepartureTimeout = null
        }
    }

    /** 不能在 Activity.onUserInteraction 里调用：打开管理器时系统会在 onPause 之前先调它，标记会被提前清掉。 */
    fun onShizukuLaunchStayedInForeground() {
        awaitingShizukuDeparture = false
        onPaused()
    }

    /** 新窗口接管后不再计时，等 Activity 停止或重新恢复才能确认是否真的进入后台。 */
    fun onPaused() {
        shizukuDepartureTimeout?.cancel()
        shizukuDepartureTimeout = null
    }

    /** 只在未连接时有效。 */
    fun onConnectClicked(kind: ChannelKind) {
        startupWindowOpen = false
        if (session.state.value != ConnectionState.Disconnected) return
        when (kind) {
            ChannelKind.WIRELESS_DEBUGGING -> {
                delayGuideClosePending = false
                cancelGuideClose()
                update { it.copy(guideOpen = true, wirelessFailure = null) }
                if (currentStep() == TimelineStep.CONNECT) connect(kind)
            }
            ChannelKind.SHIZUKU -> {
                update { it.copy(shizukuFailure = null) }
                connect(kind)
            }
        }
    }

    /** 同时收起时间线，否则回到前台或配对完成时又会自动去连，违背用户的取消。 */
    fun onCancelConnect() {
        val wasConnecting = session.state.value is ConnectionState.Connecting
        session.cancelConnect()
        if (wasConnecting) closeGuide() else syncConnection()
    }

    fun onDisconnectClicked() {
        val hadCompletionGuide = delayGuideClosePending || guideCloseJob != null
        delayGuideClosePending = false
        cancelGuideClose()
        session.disconnect()
        if (hadCompletionGuide) {
            update {
                it.copy(
                    guideOpen = false,
                    connectFailures = 0,
                    connectVerifyFailure = null,
                    connection = session.state.value,
                )
            }
        } else {
            update { it.copy(connectVerifyFailure = null, connection = session.state.value) }
        }
    }

    /** 已连上时只收起时间线，未连上时还会取消连接和配对。 */
    fun onGuideCancelled() {
        val connection = session.state.value
        if (connection is ConnectionState.Connecting && connection.kind == ChannelKind.WIRELESS_DEBUGGING) {
            session.cancelConnect()
        }
        if (connection is ConnectionState.Connected) collapseGuide() else closeGuide()
    }

    fun onWirelessInputsChanged(inputs: WirelessInputs) {
        this.inputs = inputs
        update { it }
        continueGuide()
    }

    /** Shizuku 的 binder 在进程启动后才异步送达，也可能中途断开。 */
    fun onShizukuChanged() {
        val now = shizukuState()
        val installed = shizukuInstalled()
        update {
            val failure = if (now == it.shizuku && installed == it.shizukuInstalled) it.shizukuFailure else null
            it.copy(shizuku = now, shizukuInstalled = installed, shizukuFailure = failure)
        }
        if (now == ShizukuState.READY && inStartupWindow()) startupConnect(ChannelKind.SHIZUKU)
    }

    fun onPairingCompleted() {
        update { if (it.wirelessFailure == ChannelOpenResult.NeedsPairing) it.copy(wirelessFailure = null) else it }
        continueGuide()
    }

    fun onManualPair(port: Int, code: String) = startPairing(port, code)

    fun onManualConnectPort(port: Int) {
        startupWindowOpen = false
        if (session.state.value != ConnectionState.Disconnected) return
        connect(ChannelKind.WIRELESS_DEBUGGING, port)
    }

    fun onForeground() {
        inForeground = true
        val reconnect = !returningFromShizuku
        returningFromShizuku = false
        session.onForeground(reconnect = reconnect)
        // 可能刚从开发者选项回来，重读一次看开关是否已打开；已断开的由重连后的自动读取处理
        if (state.value.adbSecurityOff && session.state.value is ConnectionState.Connected) {
            perform(Request(UserAction.READ), auto = true)
        }
    }

    fun onBackground(changingConfigurations: Boolean = false) {
        inForeground = false
        returningFromShizuku = awaitingShizukuDeparture && !changingConfigurations
        onShizukuLaunchStayedInForeground()
        session.onBackground()
    }

    fun refreshProviders() {
        val list = providers.providers()
        val autofill = providers.autofillServices()
        val credman = providers.credentialAutofillService()
        val candidates = unifyCandidates(list, autofill, providers::labelOf)
        val persisted = store.load()
        update {
            it.copy(
                providers = list, autofillServices = autofill, credmanAutofill = credman, unifyCandidates = candidates,
            ).synced(persisted)
        }
    }

    fun onPasskeyChosen(target: ComponentId) = perform(Request(UserAction.PASSKEY, ChangeTarget(passkey = target)))

    fun onAutofillChosen(target: ComponentId) = perform(Request(UserAction.AUTOFILL, ChangeTarget(autofill = target)))

    /** 只取消首选，不动已启用列表。 */
    fun onPasskeyNoneChosen() = perform(Request(UserAction.PASSKEY, ChangeTarget(clearPrimary = true)))

    /** 删除密码填充设置项。 */
    fun onAutofillNoneChosen() = perform(Request(UserAction.AUTOFILL, ChangeTarget(clearAutofill = true)))

    /** 两组都为空时不做任何事。 */
    fun onOtherProvidersSaved(enable: Set<ComponentId>, disable: Set<ComponentId>) {
        if (enable.isEmpty() && disable.isEmpty()) return
        perform(Request(UserAction.PASSKEY, ChangeTarget(enable = enable, disable = disable)))
    }

    /** 两项作为一次改动，一起核对、一起撤销。 */
    fun onUnifyChosen(passkey: ComponentId, autofill: ComponentId) =
        perform(Request(UserAction.UNIFY, ChangeTarget(passkey, autofill)))

    fun onUndoClicked() = perform(Request(UserAction.UNDO))

    fun onRestoreClicked() {
        // 没有备份时不经过 perform，这里也要关上启动窗口
        startupWindowOpen = false
        if (state.value.busy) return
        // 先说明没有备份，不让用户连接后才知道
        if (store.load().backup == null) {
            update { it.copy(result = OperationResult.NoBackup, resultAction = UserAction.RESTORE) }
            return
        }
        perform(Request(UserAction.RESTORE))
    }

    /** 按用户看到的值恢复；期间设置变了则不写入，重新预览。 */
    fun onRestoreConfirmed() {
        val preview = state.value.restorePreview ?: return
        perform(Request(UserAction.RESTORE, previewed = preview.current))
    }

    fun onRestoreDismissed() {
        // 写入不会因关闭确认框而停下，此时关掉会让人以为已取消
        if (inFlight == UserAction.RESTORE) return
        update { it.copy(restorePreview = null, restorePreviewChanged = false) }
    }

    /** 带上用户在差异表里看到的值，期间设置变了则不写入。 */
    fun onRevertPendingClicked() {
        val mismatch = state.value.result as? OperationResult.Mismatch ?: return
        perform(Request(UserAction.REVERT, previewed = mismatch.conflict.actual))
    }

    /** 只动本机存储，不需要连接。 */
    fun onAcceptPendingClicked() {
        acceptShownMismatch()
    }

    /** 用于没有操作前的值、不能撤回的恢复记录：接受当前配置后重新预览。 */
    fun onRedoRestoreClicked() {
        if (acceptShownMismatch()) onRestoreClicked()
    }

    fun onRecheckClicked() = perform(Request(UserAction.RECHECK))

    /** 同时刷新已安装列表；有操作进行中则整个跳过，否则会读到未收尾的记录，让「撤销」中途闪一下。 */
    fun onReadCurrentClicked() {
        if (!state.value.busy) refreshProviders()
        perform(Request(UserAction.READ))
    }

    fun diagnosticsText(device: DeviceInfo, zone: ZoneId): String = DiagnosticsReport.format(
        device = device,
        channel = session.lastConnectedKind,
        providers = state.value.providers.map { it.component },
        current = state.value.current,
        backup = store.load().backup,
        entries = log.entries(),
        zone = zone,
    )

    private fun update(block: (MainUiState) -> MainUiState) = mutableState.update { state ->
        val next = block(state)
        next.copy(
            timeline = wirelessTimeline(
                inputs = inputs,
                lastFailure = next.wirelessFailure,
                connected = next.connection == ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING),
                verified = verified,
            ),
        )
    }

    // 会话状态先于收集方更新，这里立即同步，避免界面滞后
    private fun syncConnection() = update { it.copy(connection = session.state.value) }

    private fun closeGuide() {
        collapseGuide()
        stopPairing()
    }

    private fun collapseGuide() {
        delayGuideClosePending = false
        cancelGuideClose()
        update { it.copy(guideOpen = false, connectFailures = 0, connection = session.state.value) }
    }

    private fun cancelGuideClose() {
        guideCloseJob?.cancel()
        guideCloseJob = null
    }

    // 延迟收起，让用户看清完成状态
    private fun scheduleGuideClose() {
        cancelGuideClose()
        guideCloseJob = viewModelScope.launch {
            delay(GUIDE_CLOSE_DELAY_MS)
            if (state.value.guideOpen && session.state.value is ConnectionState.Connected) {
                collapseGuide()
            }
        }
    }

    private fun currentStep(): TimelineStep? = state.value.timeline.firstOrNull { it.status == StepStatus.CURRENT }?.step

    private fun coldStart(isPaired: () -> Boolean) {
        val shizukuNow = shizukuState()
        val kind = when {
            shizukuNow == ShizukuState.READY -> ChannelKind.SHIZUKU
            isPaired() -> ChannelKind.WIRELESS_DEBUGGING
            else -> null
        }
        update { it.copy(shizuku = shizukuNow, shizukuInstalled = shizukuInstalled()) }
        if (kind != null) startupConnect(kind)
    }

    // 还要求从没连上也没断开过：断开过就按会话自己的重连规则走
    private fun inStartupWindow(): Boolean =
        inForeground && startupWindowOpen &&
            session.state.value == ConnectionState.Disconnected &&
            session.lastConnectedKind == null &&
            session.lastDisconnect == null &&
            !state.value.busy

    // Shizuku 只试一次；冷启动试的是无线调试时，Shizuku 晚到仍可补试
    private fun startupConnect(kind: ChannelKind) {
        if (kind == ChannelKind.SHIZUKU) startupWindowOpen = false
        update { it.copy(tab = Tab.SWITCH) }
        viewModelScope.launch { session.connect(kind, silent = true) }
    }

    private suspend fun followConnection() {
        var wasConnected = false
        session.state.collect { connection ->
            val connected = connection is ConnectionState.Connected
            val closeCompletionGuide = !connected && (delayGuideClosePending || guideCloseJob != null)
            if (!connected) {
                verified = false
                delayGuideClosePending = false
                cancelGuideClose()
            }
            if (connected && !wasConnected) {
                val keepGuideBriefly = state.value.guideOpen && connection.kind == ChannelKind.WIRELESS_DEBUGGING
                // 从时间线连上时短暂保留时间线，等验证打勾后再收起；其他入口立即收起
                delayGuideClosePending = keepGuideBriefly
                if (!keepGuideBriefly) cancelGuideClose()
                update {
                    it.copy(
                        connection = connection,
                        guideOpen = keepGuideBriefly,
                        connectFailures = 0,
                        wirelessFailure = null,
                        shizukuFailure = if (connection.kind == ChannelKind.SHIZUKU) null else it.shizukuFailure,
                        connectVerifyFailure = null,
                    )
                }
                // 撤掉「配对成功」通知，否则退出 App 后还留在通知栏
                stopPairing()
                // 已有操作在进行时会被忽略，那次操作自己会读回
                perform(Request(UserAction.READ), auto = true)
            } else {
                // 延迟收起期间断线则一并收起；不影响用户随后新打开的引导
                update {
                    it.copy(
                        connection = connection,
                        guideOpen = if (closeCompletionGuide) false else it.guideOpen,
                        connectVerifyFailure = if (!connected) null else it.connectVerifyFailure,
                        adbSecurityOff = connected && it.adbSecurityOff,
                    )
                }
            }
            wasConnected = connected
        }
    }

    // 前面的步骤满足后自动去连，不用再点
    private fun continueGuide() {
        if (!state.value.guideOpen || session.state.value != ConnectionState.Disconnected) return
        if (currentStep() == TimelineStep.CONNECT) connect(ChannelKind.WIRELESS_DEBUGGING)
    }

    private fun connect(kind: ChannelKind, manualConnectPort: Int? = null) {
        viewModelScope.launch {
            // null 表示已取消，或已经在连接 / 已连接
            val result = session.connect(kind, manualConnectPort) ?: return@launch
            onConnectFinished(kind, result)
        }
    }

    private fun onConnectFinished(kind: ChannelKind, result: ChannelOpenResult) {
        // 连上后的收尾统一由 followConnection 处理
        if (result is ChannelOpenResult.Ready) return
        if (kind == ChannelKind.SHIZUKU) {
            // 记录失败时的实际状态，之后据此判断原因是否过时
            val now = shizukuState()
            val installed = shizukuInstalled()
            update { it.copy(shizuku = now, shizukuInstalled = installed, shizukuFailure = result) }
            return
        }
        update { state ->
            when {
                // 需要配对由时间线的配对步骤处理，不算连接失败
                result == ChannelOpenResult.NeedsPairing -> state.copy(wirelessFailure = result)
                else -> state.copy(wirelessFailure = result, connectFailures = state.connectFailures + 1)
            }
        }
    }

    // auto 表示连上后的自动读取，成功时不覆盖已有结果
    private fun perform(request: Request, auto: Boolean = false) {
        if (!auto) startupWindowOpen = false
        if (state.value.busy) return
        inFlight = request.action
        val manualRead = request.action == UserAction.READ && !auto
        update {
            it.copy(
                busy = true,
                refreshing = manualRead,
                connectVerifyFailure = if (request.action == UserAction.READ) null else it.connectVerifyFailure,
            )
        }
        viewModelScope.launch {
            try {
                val outcome = if (session.ensureConnected()) session.use { runOperation(request, it) } else null
                // 只有通道断开且重连失败才算；推迟到 use 结束才执行的手动或后台断开不算
                val lost = session.lastDisconnect == DisconnectReason.LOST
                report(request, outcome, auto, lost)
            } finally {
                inFlight = null
                update { it.copy(busy = false, refreshing = false) }
            }
        }
    }

    fun onNoticeShown() = update { it.copy(notice = null) }

    private suspend fun runOperation(request: Request, settings: PrivilegedSettings): Outcome {
        var snapshot: CredentialSnapshot? = null
        val switcher = CredentialSwitcher(settings, store, log, checkAdbSecurity, clock)
        val result: OperationResult? = try {
            when (request.action) {
                UserAction.READ -> {
                    snapshot = switcher.readCurrent()
                    null
                }
                UserAction.PASSKEY, UserAction.AUTOFILL, UserAction.UNIFY -> change(switcher, requireNotNull(request.target))
                UserAction.UNDO -> switcher.undo()
                UserAction.RESTORE -> {
                    val previewed = request.previewed
                    if (previewed == null) switcher.previewRestore() else switcher.restore(previewed)
                }
                UserAction.RECHECK -> switcher.recheck()
                UserAction.REVERT -> switcher.revertPending(requireNotNull(request.previewed))
                UserAction.ACCEPT -> error("accept does not use the channel")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.record("操作异常：${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            OperationResult.Failed(
                FailureCause.Raw("${e.javaClass.simpleName}: ${e.message.orEmpty()}"),
                RollbackResult.NotNeeded,
            )
        }
        val read = snapshot ?: result?.snapshotOrNull()
        // 刚因为开关没打开而未写入时，不用再查
        if (read != null && result !is OperationResult.AdbSecurityOff) switcher.isAdbSecurityOff()
        return Outcome(result, read, switcher.lastAdbSecurityOff)
    }

    // 点击后目标可能刚被卸载或停用，写入前按最新列表再确认
    private suspend fun change(switcher: CredentialSwitcher, target: ChangeTarget): OperationResult {
        val missing = listOfNotNull(
            target.passkey?.takeIf { wanted -> providers.providers().none { it.component == wanted } },
            target.autofill?.takeIf { wanted -> providers.autofillServices().none { it.component == wanted } },
        ) + target.enable.filter { wanted -> providers.providers().none { it.component == wanted } }
        if (missing.isNotEmpty()) {
            log.record("目标 ${missing.joinToString("、") { it.flatten() }} 已不在列表里，未写入")
            return OperationResult.TargetUnavailable
        }
        return switcher.apply(target)
    }

    private fun OperationResult.snapshotOrNull(): CredentialSnapshot? = when (this) {
        is OperationResult.Verified -> snapshot
        is OperationResult.NoChange -> snapshot
        is OperationResult.ChangedElsewhere -> snapshot
        is OperationResult.Mismatch -> conflict.actual
        is OperationResult.PrimaryWouldBreak -> snapshot
        is OperationResult.AdbSecurityOff -> snapshot
        // 确认框和卡片要显示同一份值
        is OperationResult.ConfirmRestore -> preview.current
        else -> null
    }

    // outcome 为 null 表示没有连上；lost 表示读写中通道断开且重连失败
    private fun report(request: Request, outcome: Outcome?, auto: Boolean, lost: Boolean) {
        val raw = outcome?.result
        val result = when {
            outcome == null -> OperationResult.NotConnected
            // 只有通道断开导致的失败才按未连接报告；存储失败等原因照原样报告
            raw is OperationResult.Failed && raw.rollback == RollbackResult.NotNeeded && lost -> OperationResult.NotConnected
            else -> raw
        }
        val snapshot = outcome?.snapshot
        if (snapshot != null) verified = true
        val restoring = request.action == UserAction.RESTORE
        val persisted = store.load()
        update { state ->
            // 差异表要跟着新读到的值更新：「恢复到这次操作之前」对照的就是这份值
            val mismatch = state.result as? OperationResult.Mismatch
            // 撤回没有开始时，不一致的结论和两个选择仍然有效
            val revertNotStarted = request.action == UserAction.REVERT &&
                (result == OperationResult.NotConnected || result is OperationResult.PrimaryWouldBreak ||
                    result is OperationResult.AdbSecurityOff)
            val awaitingChoice = (request.action == UserAction.READ || revertNotStarted) &&
                persisted.pending != null && mismatch != null
            val kept = if (awaitingChoice && snapshot != null) {
                mismatch.copy(conflict = mismatch.conflict.copy(actual = snapshot))
            } else {
                state.result
            }
            val verifyFailure = when {
                snapshot != null -> null
                !verified && request.action == UserAction.READ && result is OperationResult.Failed -> result.cause
                else -> state.connectVerifyFailure
            }
            val refreshed = state.copy(
                current = snapshot ?: state.current,
                currentReadAtMillis = if (snapshot != null) clock() else state.currentReadAtMillis,
                // 提示已随断开复位，不让晚到的结果再带回来
                adbSecurityOff = session.state.value is ConnectionState.Connected &&
                    (outcome?.adbSecurityOff ?: state.adbSecurityOff),
                result = kept,
                connectVerifyFailure = verifyFailure,
            ).synced(persisted)
            when {
                // 自动读取成功时保留上次结果，只清掉过时的「请先连接」和「上次读取失败」
                auto && result == null &&
                    state.result != OperationResult.NotConnected &&
                    !(state.result is OperationResult.Failed && state.resultAction == UserAction.READ) -> refreshed
                // 刷新不能丢掉结果条上的两个选择；手动刷新没读到时另给提示，免得用户以为值是刚读到的
                awaitingChoice -> refreshed.copy(
                    notice = when {
                        auto -> state.notice
                        result is OperationResult.Failed -> Notice.REFRESH_FAILED
                        result == OperationResult.NotConnected -> Notice.CONNECT_FIRST
                        result is OperationResult.PrimaryWouldBreak -> Notice.REVERT_BREAKS_PRIMARY
                        result is OperationResult.AdbSecurityOff -> Notice.ADB_SECURITY_OFF
                        else -> state.notice
                    },
                )
                // 结论由确认框给出，旧结果不再适用
                result is OperationResult.ConfirmRestore -> refreshed.copy(
                    result = null,
                    resultAction = request.action,
                    restorePreview = result.preview,
                    restorePreviewChanged = result.changedSincePreview,
                )
                else -> refreshed.copy(
                    // 由页面顶部的提示说明，不占结果条
                    result = result.takeUnless { it is OperationResult.AdbSecurityOff },
                    resultAction = request.action,
                    notice = if (result is OperationResult.AdbSecurityOff) Notice.ADB_SECURITY_OFF else state.notice,
                    restorePreview = if (restoring) null else state.restorePreview,
                    restorePreviewChanged = if (restoring) false else state.restorePreviewChanged,
                )
            }
        }
        if (result == OperationResult.TargetUnavailable) refreshProviders()
        if (snapshot != null &&
            delayGuideClosePending &&
            state.value.guideOpen &&
            session.state.value is ConnectionState.Connected
        ) {
            delayGuideClosePending = false
            scheduleGuideClose()
        }
    }

    private fun acceptShownMismatch(): Boolean {
        val current = state.value
        val mismatch = current.result as? OperationResult.Mismatch ?: return false
        // 进行中的操作可能正在提交同一条记录
        if (current.busy) return false
        val accepted = acceptPendingChange(store, log, mismatch.conflict.actual)
        val persisted = store.load()
        update {
            it.copy(
                result = if (accepted) null else OperationResult.Failed(FailureCause.Message.ACCEPT_NOT_PERSISTED, RollbackResult.NotNeeded),
                resultAction = UserAction.ACCEPT,
            ).synced(persisted)
        }
        return accepted
    }

    private fun MainUiState.synced(persisted: PersistedState) = copy(
        hasPending = persisted.pending != null,
        hasUndo = persisted.undo != null,
    )

    private companion object {
        const val GUIDE_CLOSE_DELAY_MS = 2_000L
    }
}
