package io.github.littlemiaoo.passkeyswitch.core

import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionSessionTest {
    private val settings = FakePrivilegedSettings()
    private val opener = FakeChannelOpener { ChannelOpenResult.Ready(settings) }
    private val log = DiagnosticsLog({ 0L })

    // 闲置时长为 Long.MAX_VALUE 时 delay 不进调度器，推进虚拟时间也不会触发闲置断开。
    // 会话的协程在 backgroundScope 里，advanceUntilIdle 不会推进它们，要用 runCurrent / advanceTimeBy
    private fun TestScope.newSession(idleTimeoutMs: Long = Long.MAX_VALUE) =
        ConnectionSession(opener, { it }, backgroundScope, log, idleTimeoutMs = idleTimeoutMs)

    private fun TestScope.defaultSession() = ConnectionSession(opener, { it }, backgroundScope, log)

    private suspend fun TestScope.connectedSession(session: ConnectionSession = newSession()): ConnectionSession {
        assertTrue(session.connect(ChannelKind.WIRELESS_DEBUGGING) is ChannelOpenResult.Ready)
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
        return session
    }

    @Test fun cancelWhileAwaitingShizukuPermissionIsImmediate() = runTest {
        opener.steps = listOf(ConnectStep.AWAITING_SHIZUKU_PERMISSION)
        opener.gate = CompletableDeferred()
        val session = newSession()
        val result = async { session.connect(ChannelKind.SHIZUKU) }
        runCurrent()
        assertEquals(ConnectionState.Connecting(ChannelKind.SHIZUKU, ConnectStep.AWAITING_SHIZUKU_PERMISSION, false), session.state.value)
        session.cancelConnect()
        assertEquals(ConnectionState.Disconnected, session.state.value)
        runCurrent()
        assertNull(result.await())
    }

    @Test fun disconnectRequestedDuringUseWaitsForIt() = runTest {
        val session = connectedSession()
        val inUse = CompletableDeferred<Unit>()
        val job = launch { session.use { s -> inUse.await(); s.write(CredentialKey.PRIMARY, Present(OP.flatten())) } }
        runCurrent()
        session.onBackground(); advanceTimeBy(31_000)
        session.disconnect()
        assertTrue(session.state.value is ConnectionState.Connected)
        assertFalse(settings.closed)
        inUse.complete(Unit); job.join()
        assertEquals(Present(OP.flatten()), settings[CredentialKey.PRIMARY])
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertTrue(settings.closed)
    }

    @Test fun connectReportsStepsThenConnected() = runTest {
        opener.steps = listOf(ConnectStep.FINDING_PORT, ConnectStep.CONNECTING)
        val gate = CompletableDeferred<Unit>()
        opener.gate = gate
        val session = newSession()
        val seen = mutableListOf<ConnectionState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { session.state.toList(seen) }
        val result = async { session.connect(ChannelKind.WIRELESS_DEBUGGING) }
        runCurrent()
        val w = ChannelKind.WIRELESS_DEBUGGING
        assertEquals(
            listOf(
                ConnectionState.Disconnected,
                ConnectionState.Connecting(w, null, false),
                ConnectionState.Connecting(w, ConnectStep.FINDING_PORT, false),
                ConnectionState.Connecting(w, ConnectStep.CONNECTING, false),
            ),
            seen,
        )
        gate.complete(Unit)
        runCurrent()
        assertEquals(ConnectionState.Connected(w), session.state.value)
        assertEquals(ConnectionState.Connected(w), seen.last())
        assertTrue(result.await() is ChannelOpenResult.Ready)
        assertEquals(w, session.lastConnectedKind)
    }

    @Test fun failedConnectStaysDisconnected() = runTest {
        opener.next = { ChannelOpenResult.NeedsPairing }
        val session = newSession()
        assertEquals(ChannelOpenResult.NeedsPairing, session.connect(ChannelKind.WIRELESS_DEBUGGING))
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertNull(session.lastConnectedKind)
    }

    @Test fun openerExceptionIsReportedAsError() = runTest {
        opener.next = { throw IllegalStateException("boom") }
        val session = newSession()
        assertEquals(ChannelOpenResult.Error("boom"), session.connect(ChannelKind.SHIZUKU))
        assertEquals(ConnectionState.Disconnected, session.state.value)
    }

    @Test fun openerThrowableIsReportedAsError() = runTest {
        // 类加载失败等 Error 也要报成连接出错，不当作被取消
        opener.next = { throw LinkageError("x") }
        val session = newSession()
        assertEquals(ChannelOpenResult.Error("x"), session.connect(ChannelKind.SHIZUKU))
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertNull(session.lastConnectedKind)
        assertTrue(log.entries().any { "LinkageError" in it.message })
    }

    @Test fun connectOnlyWorksWhenDisconnected() = runTest {
        val session = connectedSession()
        assertNull(session.connect(ChannelKind.SHIZUKU))
        assertEquals(1, opener.kinds.size)
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
    }

    @Test fun readyArrivingAfterCancelIsClosed() = runTest {
        opener.ignoreCancellation = true
        val gate = CompletableDeferred<Unit>()
        opener.gate = gate
        val session = newSession()
        val result = async { session.connect(ChannelKind.WIRELESS_DEBUGGING) }
        runCurrent()
        session.cancelConnect()
        assertEquals(ConnectionState.Disconnected, session.state.value)
        runCurrent()
        // 调用方立即拿到 null，不等迟到的结果
        assertTrue(result.isCompleted)
        assertNull(result.await())
        assertFalse(settings.closed)
        gate.complete(Unit)
        runCurrent()
        assertTrue(settings.closed)
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertEquals(DisconnectReason.MANUAL, session.lastDisconnect)
    }

    @Test fun useReusesOneConnection() = runTest {
        val session = connectedSession()
        repeat(3) { assertEquals(SettingValue.Unset, session.use { it.read(CredentialKey.PRIMARY) }) }
        assertEquals(1, opener.kinds.size)
        assertFalse(settings.closed)
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
    }

    @Test fun closingInsideUseDoesNotCloseTheConnection() = runTest {
        val session = connectedSession()
        session.use { s -> s.close() }
        assertFalse(settings.closed)
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
    }

    @Test fun useWhenDisconnectedReturnsNull() = runTest {
        val session = newSession()
        var ran = false
        assertNull(session.use { ran = true; 1 })
        assertFalse(ran)
    }

    @Test fun useAppliesDecorate() = runTest {
        var decoratedWrites = 0
        val session = ConnectionSession(
            opener,
            { inner ->
                object : PrivilegedSettings by inner {
                    override suspend fun write(key: CredentialKey, value: SettingValue) {
                        decoratedWrites++
                        inner.write(key, value)
                    }
                }
            },
            backgroundScope, log, idleTimeoutMs = Long.MAX_VALUE,
        )
        connectedSession(session)
        session.use { it.write(CredentialKey.PRIMARY, Present(OP.flatten())) }
        assertEquals(1, decoratedWrites)
        assertEquals(Present(OP.flatten()), settings[CredentialKey.PRIMARY])
    }

    @Test fun useIsNotCancelledWithItsCaller() = runTest {
        val session = connectedSession()
        val job = launch { session.use { s -> delay(100); s.write(CredentialKey.PRIMARY, Present(OP.flatten())) } }
        advanceTimeBy(50)
        job.cancel()
        advanceUntilIdle()
        assertEquals(Present(OP.flatten()), settings[CredentialKey.PRIMARY])
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
    }

    @Test fun backgroundLongerThanGraceDisconnects() = runTest {
        val session = connectedSession()
        session.onBackground()
        advanceTimeBy(30_001)
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertEquals(DisconnectReason.BACKGROUND, session.lastDisconnect)
        assertTrue(settings.closed)
    }

    @Test fun shortBackgroundKeepsConnection() = runTest {
        val session = connectedSession()
        session.onBackground()
        advanceTimeBy(10_000)
        session.onForeground()
        advanceTimeBy(60_000)
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
        assertEquals(1, opener.kinds.size)
        assertFalse(settings.closed)
    }

    @Test fun backgroundCancelsAConnectAttemptWithoutMarkingManual() = runTest {
        val session = connectedSession()
        session.onBackground()
        advanceTimeBy(30_001)
        opener.gate = CompletableDeferred()
        session.onForeground()
        runCurrent()
        assertEquals(ConnectionState.Connecting(ChannelKind.WIRELESS_DEBUGGING, null, true), session.state.value)
        session.onBackground()
        advanceTimeBy(30_001)
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertEquals(DisconnectReason.BACKGROUND, session.lastDisconnect)
        // 原因没有变成 MANUAL，再回前台仍会静默重连
        opener.gate = null
        session.onForeground()
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
        assertEquals(3, opener.kinds.size)
    }

    @Test fun connectStartedInBackgroundIsCutWhenGraceEnds() = runTest {
        val session = newSession()
        session.onBackground()
        advanceTimeBy(20_000)
        opener.gate = CompletableDeferred()
        val result = async { session.connect(ChannelKind.SHIZUKU) }
        runCurrent()
        assertTrue(session.state.value is ConnectionState.Connecting)
        // 宽限从退到后台算起
        advanceTimeBy(10_001)
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertNull(session.lastDisconnect)
        assertNull(result.await())
    }

    @Test fun readyArrivingInBackgroundIsDisconnectedAfterGrace() = runTest {
        val session = newSession()
        val gate = CompletableDeferred<Unit>()
        opener.gate = gate
        launch { session.connect(ChannelKind.WIRELESS_DEBUGGING) }
        runCurrent()
        session.onBackground()
        advanceTimeBy(10_000)
        gate.complete(Unit)
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
        advanceTimeBy(20_001)
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertEquals(DisconnectReason.BACKGROUND, session.lastDisconnect)
        assertTrue(settings.closed)
    }

    @Test fun foregroundReconnectsOnceAfterBackgroundDisconnect() = runTest {
        val session = connectedSession()
        session.onBackground()
        advanceTimeBy(30_001)
        assertEquals(DisconnectReason.BACKGROUND, session.lastDisconnect)
        val gate = CompletableDeferred<Unit>()
        opener.gate = gate
        session.onForeground()
        runCurrent()
        assertEquals(ConnectionState.Connecting(ChannelKind.WIRELESS_DEBUGGING, null, true), session.state.value)
        gate.complete(Unit)
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
        assertEquals(2, opener.kinds.size)

        // 静默重连失败后停在未连接，不再自行重试
        opener.gate = null
        session.onBackground()
        advanceTimeBy(30_001)
        opener.next = { ChannelOpenResult.WirelessDebuggingUnavailable }
        session.onForeground()
        runCurrent()
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertEquals(3, opener.kinds.size)
        advanceTimeBy(600_000)
        assertEquals(3, opener.kinds.size)
    }

    @Test fun foregroundDoesNotReconnectAfterIdleOrLoss() = runTest {
        val session = connectedSession(defaultSession())
        advanceTimeBy(300_001)
        assertEquals(DisconnectReason.IDLE, session.lastDisconnect)
        session.onBackground()
        advanceTimeBy(1_000)
        session.onForeground()
        runCurrent()
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertEquals(1, opener.kinds.size)

        assertTrue(session.ensureConnected())
        session.use { s -> settings.reconnectSucceeds = false; s.reconnect() }
        assertEquals(DisconnectReason.LOST, session.lastDisconnect)
        session.onBackground()
        advanceTimeBy(1_000)
        session.onForeground()
        runCurrent()
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertEquals(2, opener.kinds.size)
    }

    @Test fun idleForFiveMinutesDisconnects() = runTest {
        val session = connectedSession(defaultSession())
        advanceTimeBy(240_000)
        session.use { it.read(CredentialKey.PRIMARY) }
        advanceTimeBy(240_000)
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
        advanceTimeBy(61_000)
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertEquals(DisconnectReason.IDLE, session.lastDisconnect)
        assertTrue(settings.closed)
    }

    @Test fun idleTimerIsPausedDuringUse() = runTest {
        val session = connectedSession(defaultSession())
        val job = launch { session.use { s -> delay(400_000); s.read(CredentialKey.PRIMARY) } }
        advanceTimeBy(350_000)
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
        advanceTimeBy(50_001)
        job.join()
        advanceTimeBy(299_000)
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
        advanceTimeBy(2_000)
        assertEquals(DisconnectReason.IDLE, session.lastDisconnect)
    }

    @Test fun lostConnectionDuringUseDisconnects() = runTest {
        val session = connectedSession()
        session.use { s ->
            settings.reconnectSucceeds = false
            s.reconnect()
        }
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertEquals(DisconnectReason.LOST, session.lastDisconnect)
        assertTrue(settings.closed)
    }

    @Test fun manualDisconnectDuringUseWinsOverLoss() = runTest {
        val session = connectedSession()
        val inUse = CompletableDeferred<Unit>()
        val job = launch {
            session.use { s ->
                inUse.await()
                settings.reconnectSucceeds = false
                s.reconnect()
            }
        }
        runCurrent()
        session.disconnect()
        inUse.complete(Unit); job.join()
        // 用户主动断开优先，之后不再静默重连
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertEquals(DisconnectReason.MANUAL, session.lastDisconnect)
        assertTrue(settings.closed)
        assertFalse(session.ensureConnected())
        assertEquals(1, opener.kinds.size)
    }

    @Test fun lossDuringUseWinsOverDeferredBackground() = runTest {
        val session = connectedSession()
        val inUse = CompletableDeferred<Unit>()
        val job = launch {
            session.use { s ->
                inUse.await()
                settings.reconnectSucceeds = false
                s.reconnect()
            }
        }
        runCurrent()
        session.onBackground(); advanceTimeBy(31_000)
        inUse.complete(Unit); job.join()
        assertEquals(DisconnectReason.LOST, session.lastDisconnect)
        assertTrue(settings.closed)
    }

    @Test fun reconnectThrowingDuringUseCountsAsLost() = runTest {
        val throwing = object : PrivilegedSettings by settings {
            override suspend fun reconnect(): Boolean = throw ChannelLostException("gone")
        }
        opener.next = { ChannelOpenResult.Ready(throwing) }
        val session = connectedSession()
        session.use { s -> runCatching { s.reconnect() } }
        assertEquals(DisconnectReason.LOST, session.lastDisconnect)
        assertTrue(settings.closed)
    }

    @Test fun ensureConnectedReconnectsAfterAutoDisconnect() = runTest {
        val session = connectedSession(defaultSession())
        advanceTimeBy(300_001)
        assertEquals(DisconnectReason.IDLE, session.lastDisconnect)
        assertTrue(session.ensureConnected())
        assertEquals(2, opener.kinds.size)
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
    }

    @Test fun silentReconnectReusesManualPort() = runTest {
        val session = defaultSession()
        assertTrue(session.connect(ChannelKind.WIRELESS_DEBUGGING, manualConnectPort = 40001) is ChannelOpenResult.Ready)
        advanceTimeBy(300_001)
        assertEquals(DisconnectReason.IDLE, session.lastDisconnect)
        assertTrue(session.ensureConnected())
        assertEquals(listOf<Int?>(40001, 40001), opener.ports)
        session.onBackground()
        advanceTimeBy(30_001)
        assertEquals(DisconnectReason.BACKGROUND, session.lastDisconnect)
        session.onForeground()
        runCurrent()
        assertEquals(ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING), session.state.value)
        assertEquals(listOf<Int?>(40001, 40001, 40001), opener.ports)
    }

    @Test fun staleManualPortJustFailsTheSilentReconnect() = runTest {
        val session = defaultSession()
        session.connect(ChannelKind.WIRELESS_DEBUGGING, manualConnectPort = 40001)
        advanceTimeBy(300_001)
        opener.next = { ChannelOpenResult.WirelessDebuggingUnavailable }
        assertFalse(session.ensureConnected())
        assertEquals(40001, opener.ports.last())
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertEquals(DisconnectReason.IDLE, session.lastDisconnect)
    }

    @Test fun connectWithoutPortClearsRememberedPort() = runTest {
        val session = defaultSession()
        session.connect(ChannelKind.WIRELESS_DEBUGGING, manualConnectPort = 40001)
        session.disconnect()
        assertTrue(session.connect(ChannelKind.WIRELESS_DEBUGGING) is ChannelOpenResult.Ready)
        advanceTimeBy(300_001)
        assertTrue(session.ensureConnected())
        assertEquals(listOf(40001, null, null), opener.ports)
    }

    @Test fun ensureConnectedDoesNotReconnectAfterManualDisconnect() = runTest {
        val session = connectedSession()
        session.disconnect()
        assertEquals(DisconnectReason.MANUAL, session.lastDisconnect)
        assertTrue(settings.closed)
        assertFalse(session.ensureConnected())
        assertEquals(1, opener.kinds.size)
    }

    @Test fun ensureConnectedIsFalseWhenNeverConnected() = runTest {
        val session = newSession()
        assertFalse(session.ensureConnected())
        assertTrue(opener.kinds.isEmpty())
    }

    @Test fun ensureConnectedWaitsForInFlightConnect() = runTest {
        val gate = CompletableDeferred<Unit>()
        opener.gate = gate
        val session = newSession()
        launch { session.connect(ChannelKind.WIRELESS_DEBUGGING) }
        runCurrent()
        val ensured = async { session.ensureConnected() }
        runCurrent()
        assertFalse(ensured.isCompleted)
        gate.complete(Unit)
        runCurrent()
        assertTrue(ensured.await())
        assertEquals(1, opener.kinds.size)
    }

    @Test fun cancelStopsSilentReconnects() = runTest {
        val session = connectedSession(defaultSession())
        advanceTimeBy(300_001)
        assertEquals(DisconnectReason.IDLE, session.lastDisconnect)
        opener.gate = CompletableDeferred()
        val ensured = async { session.ensureConnected() }
        runCurrent()
        assertEquals(ConnectionState.Connecting(ChannelKind.WIRELESS_DEBUGGING, null, true), session.state.value)
        session.cancelConnect()
        runCurrent()
        assertFalse(ensured.await())
        assertEquals(DisconnectReason.MANUAL, session.lastDisconnect)
        assertFalse(session.ensureConnected())
        assertEquals(2, opener.kinds.size)
    }

    @Test fun disconnectWhileConnectingCancels() = runTest {
        opener.gate = CompletableDeferred()
        val session = newSession()
        val result = async { session.connect(ChannelKind.WIRELESS_DEBUGGING) }
        runCurrent()
        session.disconnect()
        assertEquals(ConnectionState.Disconnected, session.state.value)
        assertEquals(DisconnectReason.MANUAL, session.lastDisconnect)
        runCurrent()
        assertNull(result.await())
    }

    @Test fun closeShutsEverything() = runTest {
        val session = connectedSession()
        session.onBackground()
        session.close()
        assertTrue(settings.closed)
        assertEquals(ConnectionState.Disconnected, session.state.value)
        advanceTimeBy(60_000)
        session.onForeground()
        advanceTimeBy(600_000)
        assertEquals(1, opener.kinds.size)
        assertFalse(session.ensureConnected())
        assertNull(session.connect(ChannelKind.WIRELESS_DEBUGGING))
        assertNull(session.use { 1 })
        assertEquals(1, opener.kinds.size)
    }

    @Test fun closeDuringUseWaitsForIt() = runTest {
        val session = connectedSession()
        val inUse = CompletableDeferred<Unit>()
        val job = launch { session.use { s -> inUse.await(); s.write(CredentialKey.PRIMARY, Present(OP.flatten())) } }
        runCurrent()
        session.close()
        assertFalse(settings.closed)
        inUse.complete(Unit); job.join()
        assertEquals(Present(OP.flatten()), settings[CredentialKey.PRIMARY])
        assertTrue(settings.closed)
        assertEquals(ConnectionState.Disconnected, session.state.value)
    }

    @Test fun logsOneLinePerConnectionEvent() = runTest {
        val session = connectedSession()
        assertEquals(1, log.entries().size)
        session.disconnect()
        assertEquals(2, log.entries().size)
        assertTrue("MANUAL" in log.entries().last().message)

        opener.next = { ChannelOpenResult.NeedsPairing }
        session.connect(ChannelKind.WIRELESS_DEBUGGING)
        assertEquals(3, log.entries().size)

        opener.gate = CompletableDeferred()
        launch { session.connect(ChannelKind.SHIZUKU) }
        runCurrent()
        session.cancelConnect()
        runCurrent()
        assertEquals(4, log.entries().size)
    }
}
