package io.github.littlemiaoo.passkeyswitch.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ConnectionState {
    data object Disconnected : ConnectionState

    /** [step] 为 null 表示刚开始；[silent] 表示不是用户点「连接」发起的。 */
    data class Connecting(val kind: ChannelKind, val step: ConnectStep?, val silent: Boolean) : ConnectionState
    data class Connected(val kind: ChannelKind) : ConnectionState
}

/** MANUAL 是用户主动断开或取消，之后不自动重连；其余为自动断开。 */
enum class DisconnectReason { MANUAL, BACKGROUND, IDLE, LOST }

/**
 * 前台期间保持一条权限通道供多次读写复用；退到后台或长时间空闲会自动断开，但不打断正在进行的 [use]。
 * 自动断开后会静默重连，用户主动断开后不会。
 */
class ConnectionSession(
    private val opener: ChannelOpener,
    // debug 版用来接入故障注入
    private val decorate: (PrivilegedSettings) -> PrivilegedSettings,
    private val scope: CoroutineScope,
    private val log: DiagnosticsLog,
    private val backgroundGraceMs: Long = 30_000L,
    private val idleTimeoutMs: Long = 300_000L,
) {
    init {
        // 计时器依赖 delay 先挂起，不能为 0
        require(backgroundGraceMs > 0 && idleTimeoutMs > 0) { "timeouts must be positive" }
    }

    private val lock = Any()
    private val mutableState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = mutableState.asStateFlow()

    @Volatile
    var lastConnectedKind: ChannelKind? = null
        private set

    @Volatile
    var lastDisconnect: DisconnectReason? = null
        private set

    // 以下字段只在 lock 内读写

    // 供静默重连使用；上次成功连接没有指定端口时为 null
    private var lastConnectedPort: Int? = null

    // 非空即 Connecting
    private var attempt: Attempt? = null

    // 非空即 Connected
    private var channel: PrivilegedSettings? = null
    private var useCount = 0
    private var deferredDisconnect: DisconnectReason? = null

    // use 期间发现通道已断开
    private var lost = false
    private var inBackground = false
    private var closed = false
    private var idleTimer: Job? = null
    private var idleGeneration = 0
    private var backgroundTimer: Job? = null
    private var backgroundGeneration = 0

    /** 只在未连接时有效；返回 null 表示没有执行或已被取消。 */
    suspend fun connect(kind: ChannelKind, manualConnectPort: Int? = null, silent: Boolean = false): ChannelOpenResult? {
        val started = transition { startAttempt(kind, manualConnectPort, silent) } ?: return null
        return started.outcome.await()
    }

    fun cancelConnect() {
        transition { cancelAttempt(manual = true) }
    }

    fun disconnect() {
        transition {
            // Connecting 时等同 cancelConnect
            if (cancelAttempt(manual = true) == null) requestDisconnect(DisconnectReason.MANUAL)
        }
    }

    /** 连接中则等待结果；上次是自动断开则静默重连一次；用户主动断开过则返回 false。 */
    suspend fun ensureConnected(): Boolean {
        var connected = false
        val pending = transition {
            val reason = lastDisconnect
            when {
                closed -> null
                channel != null -> {
                    connected = true
                    null
                }
                attempt != null -> attempt
                reason != null && reason != DisconnectReason.MANUAL ->
                    lastConnectedKind?.let { startAttempt(it, lastConnectedPort, silent = true) }
                else -> null
            }
        }
        if (connected) return true
        return pending?.outcome?.await() is ChannelOpenResult.Ready
    }

    /** 未连接返回 null；[block] 不可取消，期间的断开请求推迟到它结束。 */
    suspend fun <T> use(block: suspend (PrivilegedSettings) -> T): T? {
        val raw = transition {
            val current = channel
            if (current == null || closed || lost || deferredDisconnect != null) {
                null
            } else {
                useCount++
                pauseIdleTimer()
                current
            }
        } ?: return null
        var lostHere = false
        try {
            val settings = LossTracking(decorate(NonClosing(raw))) { lostHere = true }
            return withContext(NonCancellable) { block(settings) }
        } finally {
            endUse(lostHere)
        }
    }

    fun onForeground(reconnect: Boolean = true) {
        transition {
            if (closed) return@transition
            inBackground = false
            backgroundTimer?.cancel()
            backgroundTimer = null
            if (deferredDisconnect == DisconnectReason.BACKGROUND) deferredDisconnect = null
            if (channel != null) {
                restartIdleTimer()
            } else if (reconnect && attempt == null && lastDisconnect == DisconnectReason.BACKGROUND) {
                // IDLE、LOST 只在下一次操作前重连
                lastConnectedKind?.let { startAttempt(it, lastConnectedPort, silent = true) }
            }
        }
    }

    fun onBackground() {
        transition {
            if (closed) return@transition
            inBackground = true
            pauseIdleTimer()
            // 到点时没有连接则不做任何事；之后在后台开始的连接会重新计时
            armBackgroundTimer()
        }
    }

    /** 正在 [use] 时，等它结束再关闭通道。 */
    fun close() {
        transition {
            if (closed) return@transition
            closed = true
            pauseIdleTimer()
            backgroundTimer?.cancel()
            backgroundTimer = null
            cancelAttempt(manual = true)
            requestDisconnect(DisconnectReason.MANUAL)
        }
    }

    private class Attempt(val kind: ChannelKind, val port: Int?, val silent: Boolean) {
        // 在锁内以 LAZY 创建，出锁后才启动
        lateinit var job: Job

        // 被取消时为 null
        val outcome = CompletableDeferred<ChannelOpenResult?>()
    }

    // 锁内记下、锁外执行的副作用
    private class Effects {
        val abandoned = mutableListOf<Attempt>()
        val toClose = mutableListOf<PrivilegedSettings>()
        var started: Attempt? = null
    }

    // 关闭通道、取消和启动协程都放到锁外。
    // block 里改完内部状态才能发布：主线程 immediate 调度的收集方可能就地重入本类
    private fun <T> transition(block: Effects.() -> T): T {
        val effects = Effects()
        val result = synchronized(lock) { effects.block() }
        for (attempt in effects.abandoned) {
            attempt.job.cancel()
            attempt.outcome.complete(null)
        }
        for (settings in effects.toClose) settings.closeQuietly()
        effects.started?.let { it.job.start() }
        return result
    }

    private fun publish(value: ConnectionState) {
        mutableState.value = value
    }

    private fun Effects.startAttempt(kind: ChannelKind, manualConnectPort: Int?, silent: Boolean): Attempt? {
        if (closed || attempt != null || channel != null) return null
        val next = Attempt(kind, manualConnectPort, silent)
        next.job = scope.async(start = CoroutineStart.LAZY) {
            var result: ChannelOpenResult? = null
            try {
                result = try {
                    opener.open(kind, manualConnectPort) { step -> reportStep(next, step) }
                } catch (e: CancellationException) {
                    // 协程没被取消却从 opener 里抛出取消异常，按错误处理
                    if (isActive) ChannelOpenResult.Error(e.message ?: "cancelled") else null
                } catch (e: Throwable) {
                    // 捕获 Throwable：类加载失败等 Error 漏出去会被当成"被取消"，界面就不显示原因
                    log.record("打开通道出错：${e.javaClass.simpleName}: ${e.message.orEmpty()}")
                    ChannelOpenResult.Error(e.message ?: e.javaClass.simpleName)
                }
            } finally {
                finish(next, result)
            }
            result
        }
        attempt = next
        if (inBackground) armBackgroundTimer()
        publish(ConnectionState.Connecting(kind, null, silent))
        // 协程还没开始就被取消时，上面的 finally 不会运行。
        // 必须在 attempt 赋值、发布之后注册：对已结束的 job 注册会立即回调
        next.job.invokeOnCompletion { finish(next, null) }
        started = next
        return next
    }

    private fun reportStep(from: Attempt, step: ConnectStep) {
        transition {
            if (attempt === from) publish(ConnectionState.Connecting(from.kind, step, from.silent))
        }
    }

    // 可能被 finally 和 invokeOnCompletion 各调用一次，第二次不做任何事
    private fun finish(done: Attempt, result: ChannelOpenResult?) {
        transition {
            if (attempt !== done) {
                // 已取消或会话已关闭，迟到的通道要关掉
                if (result is ChannelOpenResult.Ready) toClose += result.settings
                return@transition
            }
            attempt = null
            val how = if (done.silent) "（静默）" else ""
            when (result) {
                is ChannelOpenResult.Ready -> {
                    channel = result.settings
                    lastConnectedKind = done.kind
                    lastConnectedPort = done.port
                    lastDisconnect = null
                    log.record("连接成功：${done.kind}$how")
                    if (inBackground) armBackgroundTimer() else restartIdleTimer()
                    publish(ConnectionState.Connected(done.kind))
                }
                null -> {
                    log.record("连接中止：${done.kind}$how")
                    publish(ConnectionState.Disconnected)
                }
                else -> {
                    log.record("连接失败：${done.kind}$how $result")
                    publish(ConnectionState.Disconnected)
                }
            }
        }
        done.outcome.complete(result)
    }

    private fun Effects.cancelAttempt(manual: Boolean): Attempt? {
        val current = attempt ?: return null
        attempt = null
        if (manual) lastDisconnect = DisconnectReason.MANUAL
        log.record("取消连接：${current.kind}" + if (manual) "" else "（后台超时）")
        abandoned += current
        publish(ConnectionState.Disconnected)
        return current
    }

    private fun Effects.requestDisconnect(reason: DisconnectReason) {
        if (channel == null) return
        if (useCount > 0) {
            if (deferredDisconnect != DisconnectReason.MANUAL) deferredDisconnect = reason
        } else {
            disconnectNow(reason)
        }
    }

    private fun Effects.disconnectNow(reason: DisconnectReason) {
        val current = channel ?: return
        channel = null
        deferredDisconnect = null
        lost = false
        pauseIdleTimer()
        lastDisconnect = reason
        log.record("断开连接：$reason")
        toClose += current
        publish(ConnectionState.Disconnected)
    }

    private fun endUse(lostHere: Boolean) {
        transition {
            useCount--
            if (lostHere) lost = true
            if (useCount > 0) return@transition
            // 优先级：用户主动断开 > 通道已断 > 其他推迟的请求
            val wasLost = lost
            val requested = deferredDisconnect
            lost = false
            deferredDisconnect = null
            when {
                requested == DisconnectReason.MANUAL -> disconnectNow(DisconnectReason.MANUAL)
                wasLost -> disconnectNow(DisconnectReason.LOST)
                requested != null -> disconnectNow(requested)
                else -> restartIdleTimer()
            }
        }
    }

    private fun pauseIdleTimer() {
        idleTimer?.cancel()
        idleTimer = null
    }

    private fun Effects.restartIdleTimer() {
        pauseIdleTimer()
        if (channel == null || useCount > 0 || inBackground || closed) return
        val generation = ++idleGeneration
        idleTimer = scope.launch {
            delay(idleTimeoutMs)
            transition {
                if (generation != idleGeneration || idleTimer == null) return@transition
                idleTimer = null
                if (useCount == 0 && !inBackground) disconnectNow(DisconnectReason.IDLE)
            }
        }
    }

    private fun Effects.armBackgroundTimer() {
        if (backgroundTimer != null || closed) return
        val generation = ++backgroundGeneration
        backgroundTimer = scope.launch {
            delay(backgroundGraceMs)
            transition {
                if (generation != backgroundGeneration || backgroundTimer == null) return@transition
                backgroundTimer = null
                if (!inBackground) return@transition
                cancelAttempt(manual = false)
                requestDisconnect(DisconnectReason.BACKGROUND)
            }
        }
    }
}

// 通道由会话管理，不让 block 关掉底层通道
private class NonClosing(private val inner: PrivilegedSettings) : PrivilegedSettings by inner {
    override fun close() = Unit
}

private class LossTracking(
    private val inner: PrivilegedSettings,
    private val onLost: () -> Unit,
) : PrivilegedSettings by inner {
    override suspend fun reconnect(): Boolean {
        val ok = try {
            inner.reconnect()
        } catch (e: Throwable) {
            onLost()
            throw e
        }
        if (!ok) onLost()
        return ok
    }
}

private fun PrivilegedSettings.closeQuietly() {
    try {
        close()
    } catch (_: Exception) {
    }
}
