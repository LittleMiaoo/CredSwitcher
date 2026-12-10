package io.github.littlemiaoo.passkeyswitch.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.littlemiaoo.passkeyswitch.BuildVariantHooks
import io.github.littlemiaoo.passkeyswitch.core.AuthInputs
import io.github.littlemiaoo.passkeyswitch.core.AuthStep
import io.github.littlemiaoo.passkeyswitch.core.ChannelKind
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpenResult
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpener
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.CredentialSnapshot
import io.github.littlemiaoo.passkeyswitch.core.CredentialSwitcher
import io.github.littlemiaoo.passkeyswitch.core.DeviceInfo
import io.github.littlemiaoo.passkeyswitch.core.DiagnosticsLog
import io.github.littlemiaoo.passkeyswitch.core.DiagnosticsReport
import io.github.littlemiaoo.passkeyswitch.core.OperationResult
import io.github.littlemiaoo.passkeyswitch.core.PendingCheck
import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.ProviderSource
import io.github.littlemiaoo.passkeyswitch.core.RollbackResult
import io.github.littlemiaoo.passkeyswitch.core.SettingValue
import io.github.littlemiaoo.passkeyswitch.core.ShizukuState
import io.github.littlemiaoo.passkeyswitch.core.StateStore
import io.github.littlemiaoo.passkeyswitch.core.autofillNotice
import io.github.littlemiaoo.passkeyswitch.core.chooseChannel
import io.github.littlemiaoo.passkeyswitch.core.nextAuthStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

enum class UserAction { READ, SWITCH, RESTORE, RECHECK }

data class MainUiState(
    val lastAction: UserAction? = null,
    val providers: List<ProviderEntry> = emptyList(),
    val selected: ComponentId? = null,
    // null 时界面显示「授权后可查看」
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
    val lastChannel: ChannelKind? = null,
    val autofillNoticeLabel: String? = null,
    // 打开通道没有得到 Ready，由授权引导接手
    val needsAuthorization: Boolean = false,
    // 两次以后提供手动输入端口
    val connectFailures: Int = 0,
)

class MainViewModel(
    private val providers: ProviderSource,
    private val channels: ChannelOpener,
    private val store: StateStore,
    private val log: DiagnosticsLog,
    private val shizukuState: () -> ShizukuState,
    private val clock: () -> Long,
    private val hooks: BuildVariantHooks,
    // 给了端口和配对码就直接配对
    private val startPairing: (port: Int?, code: String?) -> Unit = { _, _ -> },
    private val stopPairing: () -> Unit = {},
) : ViewModel() {
    private val mutableState = MutableStateFlow(MainUiState())
    val state: StateFlow<MainUiState> = mutableState

    private val mutableAuthStep = MutableStateFlow<AuthStep?>(null)

    /** null 表示当前不在引导里。 */
    val authStep: StateFlow<AuthStep?> = mutableAuthStep

    var lastOpen: ChannelOpenResult? = null
        private set

    // 目标在点击时就定下来，之后改选列表不影响它
    private data class Request(val action: UserAction, val target: ComponentId? = null)

    // 因为没授权而中断、授权完成后要继续的操作
    private var pendingRequest: Request? = null

    private var job: Job? = null
    private var lastInputs = AuthInputs(devOptionsEnabled = false, wifiConnected = false, paired = false, lastOpen = null)

    // Shizuku 被拒绝或不可用后，这一次改走无线调试
    private var forceWireless = false

    init {
        refreshProviders()
    }

    fun refreshProviders() {
        val list = providers.providers()
        val persisted = store.load()
        mutableState.update { state ->
            state.copy(
                providers = list,
                selected = state.selected?.takeIf { selected -> list.any { it.component == selected } },
                hasPendingCheck = persisted.pending != null,
            )
        }
    }

    fun select(target: ComponentId) = mutableState.update { it.copy(selected = target) }

    fun onSwitchClicked() {
        state.value.selected?.let { perform(Request(UserAction.SWITCH, it)) }
    }

    fun onRestoreClicked() {
        // 没有备份时直接说明，不让用户先走一遍授权才知道
        if (store.load().backup == null) {
            mutableState.update {
                it.copy(
                    lastAction = UserAction.RESTORE, result = OperationResult.NoBackup,
                    resultIsRestore = true, resultTarget = null,
                )
            }
            return
        }
        perform(Request(UserAction.RESTORE))
    }

    fun onRecheckClicked() = perform(Request(UserAction.RECHECK))

    fun onReadCurrentClicked() = perform(Request(UserAction.READ))

    fun diagnosticsText(device: DeviceInfo, zone: ZoneId): String = DiagnosticsReport.format(
        device = device,
        channel = state.value.lastChannel,
        providers = state.value.providers.map { it.component },
        current = state.value.current,
        backup = store.load().backup,
        entries = log.entries(),
        zone = zone,
    )

    fun onAuthInputsChanged(inputs: AuthInputs) {
        lastInputs = inputs
        val request = pendingRequest ?: return
        val step = nextAuthStep(inputs)
        mutableAuthStep.value = step.takeUnless { it == AuthStep.DONE } ?: mutableAuthStep.value
        // 前面的步骤都满足后自动重试原来的操作，不用再点
        if (step == AuthStep.DONE || step == AuthStep.ENABLE_WIRELESS_DEBUGGING) perform(request)
    }

    fun onPairingCompleted() {
        if (lastOpen == ChannelOpenResult.NeedsPairing) lastOpen = null
    }

    fun onAuthRetry() {
        pendingRequest?.let { perform(it) }
    }

    /** 还在打开通道的那次尝试一并取消；已经开始读写的操作不受影响，会做完并核对。 */
    fun onAuthCancelled() {
        pendingRequest = null
        forceWireless = false
        job?.cancel()
        mutableAuthStep.value = null
        mutableState.update { it.copy(needsAuthorization = false, connectFailures = 0) }
        stopPairing()
    }

    fun onManualPair(port: Int, code: String) = startPairing(port, code)

    fun onManualConnectPort(port: Int) {
        pendingRequest?.let { perform(it, manualConnectPort = port) }
    }

    private fun perform(request: Request, manualConnectPort: Int? = null) {
        if (state.value.busy) return
        mutableState.update { it.copy(busy = true, lastAction = request.action, needsAuthorization = false) }
        job = viewModelScope.launch {
            try {
                val kind = if (forceWireless) ChannelKind.WIRELESS_DEBUGGING else chooseChannel(shizukuState())
                val opened = open(kind, manualConnectPort)
                lastOpen = opened
                if (opened is ChannelOpenResult.Ready) {
                    pendingRequest = null
                    forceWireless = false
                    mutableAuthStep.value = null
                    mutableState.update { it.copy(connectFailures = 0) }
                    // 读写一旦开始就不可取消，做完并核对，不留半套配置
                    withContext(NonCancellable) { runOperation(request, kind, opened.settings) }
                } else {
                    log.record("打开通道 $kind：$opened")
                    onChannelNotReady(request, kind, opened)
                }
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    private fun onChannelNotReady(request: Request, kind: ChannelKind, opened: ChannelOpenResult) {
        pendingRequest = request
        if (kind == ChannelKind.SHIZUKU) forceWireless = true
        val connectFailed = kind == ChannelKind.WIRELESS_DEBUGGING && opened != ChannelOpenResult.NeedsPairing
        val step = nextAuthStep(lastInputs.copy(lastOpen = opened))
        mutableAuthStep.value = if (step == AuthStep.DONE) AuthStep.ENABLE_WIRELESS_DEBUGGING else step
        mutableState.update {
            it.copy(
                needsAuthorization = true,
                connectFailures = if (connectFailed) it.connectFailures + 1 else it.connectFailures,
            )
        }
    }

    private suspend fun open(kind: ChannelKind, manualConnectPort: Int?): ChannelOpenResult = try {
        channels.open(kind, manualConnectPort)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ChannelOpenResult.Error(e.message ?: e.javaClass.simpleName)
    }

    // 无论结果如何，结束后立即关闭通道
    private suspend fun runOperation(request: Request, kind: ChannelKind, raw: PrivilegedSettings) {
        val settings = hooks.decorate(raw)
        val action = request.action
        val target = request.target
        val pendingBefore = store.load().pending
        var snapshot: CredentialSnapshot? = null
        val result: OperationResult? = try {
            val switcher = CredentialSwitcher(settings, store, log, clock)
            when (action) {
                UserAction.READ -> {
                    snapshot = switcher.readCurrent()
                    null
                }
                UserAction.SWITCH -> {
                    val wanted = requireNotNull(target)
                    // 等授权期间目标可能被卸载或停用，写入前再确认一次
                    if (providers.providers().none { it.component == wanted }) {
                        log.record("目标 ${wanted.flatten()} 已不在提供方列表里，未写入")
                        OperationResult.TargetUnavailable
                    } else {
                        switcher.switchTo(wanted)
                    }
                }
                UserAction.RESTORE -> switcher.restore()
                UserAction.RECHECK -> switcher.recheck()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.record("操作异常：${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            OperationResult.Failed("${e.javaClass.simpleName}: ${e.message.orEmpty()}", RollbackResult.NotNeeded)
        } finally {
            settings.close()
        }
        when (result) {
            is OperationResult.Verified -> snapshot = result.snapshot
            is OperationResult.Unverifiable -> snapshot = result.actual
            else -> Unit
        }
        val isRestore = action == UserAction.RESTORE ||
            (action == UserAction.RECHECK && pendingBefore is PendingCheck.AfterRestore)
        val resultTarget = when {
            action == UserAction.SWITCH -> target
            action == UserAction.RECHECK && pendingBefore is PendingCheck.AfterSwitch -> pendingBefore.target
            else -> null
        }
        val persisted = store.load()
        mutableState.update { state ->
            state.copy(
                current = snapshot ?: state.current,
                currentReadAtMillis = if (snapshot != null) clock() else state.currentReadAtMillis,
                currentAutofillLabel = if (snapshot != null) autofillLabelOf(snapshot) else state.currentAutofillLabel,
                result = result,
                resultIsRestore = isRestore,
                resultTarget = resultTarget,
                lastChannel = kind,
                hasPendingCheck = persisted.pending != null,
                autofillNoticeLabel = if (resultTarget != null && snapshot != null) {
                    autofillNotice(snapshot.autofill, resultTarget, providers::labelOf)
                } else {
                    null
                },
            )
        }
        if (result == OperationResult.TargetUnavailable) refreshProviders()
    }

    private fun autofillLabelOf(snapshot: CredentialSnapshot): String? {
        val raw = (snapshot.autofill as? SettingValue.Present)?.raw?.takeIf { it.isNotEmpty() } ?: return null
        val packageName = ComponentId.parse(raw)?.packageName ?: return raw
        return providers.labelOf(packageName) ?: packageName
    }
}
