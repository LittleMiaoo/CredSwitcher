package io.github.littlemiaoo.passkeyswitch.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.littlemiaoo.passkeyswitch.BuildVariantHooks
import io.github.littlemiaoo.passkeyswitch.core.ChangeKind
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
import io.github.littlemiaoo.passkeyswitch.core.OperationResult
import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.ProviderSource
import io.github.littlemiaoo.passkeyswitch.core.RollbackResult
import io.github.littlemiaoo.passkeyswitch.core.SettingValue
import io.github.littlemiaoo.passkeyswitch.core.ShizukuState
import io.github.littlemiaoo.passkeyswitch.core.StateStore
import io.github.littlemiaoo.passkeyswitch.core.StepStatus
import io.github.littlemiaoo.passkeyswitch.core.TimelineEntry
import io.github.littlemiaoo.passkeyswitch.core.TimelineStep
import io.github.littlemiaoo.passkeyswitch.core.WirelessInputs
import io.github.littlemiaoo.passkeyswitch.core.autofillNotice
import io.github.littlemiaoo.passkeyswitch.core.wirelessTimeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.ZoneId

enum class UserAction { READ, SWITCH, RESTORE, RECHECK }

enum class Tab { CONNECT, SWITCH }

data class MainUiState(
    val tab: Tab = Tab.CONNECT,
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
    val lastAction: UserAction? = null,
    val providers: List<ProviderEntry> = emptyList(),
    val selected: ComponentId? = null,
    // null 表示还没读到过；断开后不清空
    val current: CredentialSnapshot? = null,
    val currentReadAtMillis: Long? = null,
    // 没有设置时为 null
    val currentAutofillLabel: String? = null,
    val hasPendingCheck: Boolean = false,
    val busy: Boolean = false,
    val result: OperationResult? = null,
    // 对恢复的重新核对也算
    val resultIsRestore: Boolean = false,
    val resultTarget: ComponentId? = null,
    val autofillNoticeLabel: String? = null,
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
    // 给了端口和配对码就直接配对
    private val startPairing: (port: Int?, code: String?) -> Unit = { _, _ -> },
    private val stopPairing: () -> Unit = {},
    backgroundGraceMs: Long = 30_000L,
    idleTimeoutMs: Long = 300_000L,
) : ViewModel() {
    private val session = ConnectionSession(channels, hooks::decorate, viewModelScope, log, backgroundGraceMs, idleTimeoutMs)

    private val mutableState = MutableStateFlow(MainUiState())
    val state: StateFlow<MainUiState> = mutableState

    // 目标在点击时就定下来，之后改选列表不影响它
    private data class Request(val action: UserAction, val target: ComponentId? = null)

    // result 为 null 表示读取成功
    private class Outcome(val result: OperationResult?, val snapshot: CredentialSnapshot?)

    private var inputs = WirelessInputs(devOptionsEnabled = false, wifiConnected = false, notificationsUsable = false, paired = false)

    // 这次连接后已读到过当前设置；离开"已连接"时复位
    private var verified = false

    init {
        refreshProviders()
        viewModelScope.launch { followConnection() }
        coldStart(isPaired)
    }

    override fun onCleared() {
        session.close()
    }

    fun selectTab(tab: Tab) = update { it.copy(tab = tab) }

    /** 只在未连接时有效。 */
    fun onConnectClicked(kind: ChannelKind) {
        if (session.state.value != ConnectionState.Disconnected) return
        when (kind) {
            ChannelKind.WIRELESS_DEBUGGING -> {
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
        session.disconnect()
        syncConnection()
    }

    fun onGuideCancelled() {
        val connection = session.state.value
        if (connection is ConnectionState.Connecting && connection.kind == ChannelKind.WIRELESS_DEBUGGING) {
            session.cancelConnect()
        }
        closeGuide()
    }

    fun onWirelessInputsChanged(inputs: WirelessInputs) {
        this.inputs = inputs
        update { it }
        continueGuide()
    }

    fun onShizukuChanged() = update { it.copy(shizuku = shizukuState(), shizukuInstalled = shizukuInstalled()) }

    fun onPairingCompleted() {
        update { if (it.wirelessFailure == ChannelOpenResult.NeedsPairing) it.copy(wirelessFailure = null) else it }
        continueGuide()
    }

    fun onManualPair(port: Int, code: String) = startPairing(port, code)

    fun onManualConnectPort(port: Int) {
        if (session.state.value != ConnectionState.Disconnected) return
        connect(ChannelKind.WIRELESS_DEBUGGING, port)
    }

    fun onForeground() = session.onForeground()

    fun onBackground() = session.onBackground()

    fun refreshProviders() {
        val list = providers.providers()
        val persisted = store.load()
        update { state ->
            state.copy(
                providers = list,
                selected = state.selected?.takeIf { selected -> list.any { it.component == selected } },
                hasPendingCheck = persisted.pending != null,
            )
        }
    }

    fun select(target: ComponentId) = update { it.copy(selected = target) }

    fun onSwitchClicked() {
        state.value.selected?.let { perform(Request(UserAction.SWITCH, it)) }
    }

    fun onRestoreClicked() {
        // 先说明没有备份，不让用户连接后才知道
        if (store.load().backup == null) {
            update {
                it.copy(
                    lastAction = UserAction.RESTORE, result = OperationResult.NoBackup,
                    resultIsRestore = true, resultTarget = null,
                )
            }
            return
        }
        // 恢复会写三项（含密码填充），没有预览确认前不开放
    }

    fun onRecheckClicked() = perform(Request(UserAction.RECHECK))

    fun onReadCurrentClicked() = perform(Request(UserAction.READ))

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
        update { it.copy(guideOpen = false, connectFailures = 0, connection = session.state.value) }
        stopPairing()
    }

    private fun currentStep(): TimelineStep? = state.value.timeline.firstOrNull { it.status == StepStatus.CURRENT }?.step

    private fun coldStart(isPaired: () -> Boolean) {
        val shizukuNow = shizukuState()
        val kind = when {
            shizukuNow == ShizukuState.READY -> ChannelKind.SHIZUKU
            isPaired() -> ChannelKind.WIRELESS_DEBUGGING
            else -> null
        }
        update {
            it.copy(
                tab = if (kind != null) Tab.SWITCH else Tab.CONNECT,
                shizuku = shizukuNow,
                shizukuInstalled = shizukuInstalled(),
            )
        }
        // 静默尝试失败不记原因，也不打开时间线
        if (kind != null) viewModelScope.launch { session.connect(kind, silent = true) }
    }

    private suspend fun followConnection() {
        var wasConnected = false
        session.state.collect { connection ->
            val connected = connection is ConnectionState.Connected
            if (!connected) verified = false
            update { it.copy(connection = connection) }
            // 已有操作在进行时会被忽略，那次操作自己会读回
            if (connected && !wasConnected) perform(Request(UserAction.READ), auto = true)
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

    private fun onConnectFinished(kind: ChannelKind, result: ChannelOpenResult) = update { state ->
        when {
            // 留在连接页，让用户看到"已连接"和清理提示
            result is ChannelOpenResult.Ready -> state.copy(
                guideOpen = false,
                connectFailures = 0,
                wirelessFailure = if (kind == ChannelKind.WIRELESS_DEBUGGING) null else state.wirelessFailure,
                shizukuFailure = if (kind == ChannelKind.SHIZUKU) null else state.shizukuFailure,
            )
            kind == ChannelKind.SHIZUKU -> state.copy(shizukuFailure = result)
            // 需要配对由时间线的配对步骤处理，不算连接失败
            result == ChannelOpenResult.NeedsPairing -> state.copy(wirelessFailure = result)
            else -> state.copy(wirelessFailure = result, connectFailures = state.connectFailures + 1)
        }
    }

    // auto 表示连上后的自动读取，成功时不覆盖已有结果
    private fun perform(request: Request, auto: Boolean = false) {
        if (state.value.busy) return
        update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val outcome = if (session.ensureConnected()) session.use { runOperation(request, it) } else null
                report(request, outcome, auto)
            } finally {
                update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun runOperation(request: Request, settings: PrivilegedSettings): Outcome {
        val target = request.target
        var snapshot: CredentialSnapshot? = null
        val result: OperationResult? = try {
            val switcher = CredentialSwitcher(settings, store, log, clock)
            when (request.action) {
                UserAction.READ -> {
                    snapshot = switcher.readCurrent()
                    null
                }
                UserAction.SWITCH -> {
                    val wanted = requireNotNull(target)
                    // 点击后目标可能刚被卸载或停用，写入前再确认一次
                    if (providers.providers().none { it.component == wanted }) {
                        log.record("目标 ${wanted.flatten()} 已不在提供方列表里，未写入")
                        OperationResult.TargetUnavailable
                    } else {
                        switcher.apply(ChangeTarget(passkey = wanted))
                    }
                }
                UserAction.RESTORE -> switcher.previewRestore()
                UserAction.RECHECK -> switcher.recheck()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.record("操作异常：${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            OperationResult.Failed("${e.javaClass.simpleName}: ${e.message.orEmpty()}", RollbackResult.NotNeeded)
        }
        when (result) {
            is OperationResult.Verified -> snapshot = result.snapshot
            is OperationResult.NoChange -> snapshot = result.snapshot
            is OperationResult.Mismatch -> snapshot = result.conflict.actual
            else -> Unit
        }
        return Outcome(result, snapshot)
    }

    // outcome 为 null 表示没有连上
    private fun report(request: Request, outcome: Outcome?, auto: Boolean) {
        val raw = outcome?.result
        val result = when {
            outcome == null -> OperationResult.NotConnected
            // 通道已断且重连失败、又没有写入的，按未连接报告
            raw is OperationResult.Failed && raw.rollback == RollbackResult.NotNeeded &&
                session.state.value == ConnectionState.Disconnected -> OperationResult.NotConnected
            else -> raw
        }
        val snapshot = outcome?.snapshot
        if (snapshot != null) verified = true
        val target = if (request.action == UserAction.SWITCH) request.target else null
        val isRestore = request.action == UserAction.RESTORE ||
            (result as? OperationResult.Verified)?.kind == ChangeKind.RESTORE
        val persisted = store.load()
        update { state ->
            val refreshed = state.copy(
                current = snapshot ?: state.current,
                currentReadAtMillis = if (snapshot != null) clock() else state.currentReadAtMillis,
                currentAutofillLabel = if (snapshot != null) autofillLabelOf(snapshot) else state.currentAutofillLabel,
                hasPendingCheck = persisted.pending != null,
            )
            // 自动读取成功时保留已有结果，只清掉过时的「请先连接」
            if (auto && result == null && state.result != OperationResult.NotConnected) {
                refreshed
            } else {
                refreshed.copy(
                    lastAction = request.action,
                    result = result,
                    resultIsRestore = isRestore,
                    resultTarget = target,
                    autofillNoticeLabel = if (target != null && snapshot != null) {
                        autofillNotice(snapshot.autofill, target, providers::labelOf)
                    } else {
                        null
                    },
                )
            }
        }
        if (result == OperationResult.TargetUnavailable) refreshProviders()
    }

    private fun autofillLabelOf(snapshot: CredentialSnapshot): String? {
        val raw = (snapshot.autofill as? SettingValue.Present)?.raw?.takeIf { it.isNotEmpty() } ?: return null
        val packageName = ComponentId.parse(raw)?.packageName ?: return raw
        return providers.labelOf(packageName) ?: packageName
    }
}
