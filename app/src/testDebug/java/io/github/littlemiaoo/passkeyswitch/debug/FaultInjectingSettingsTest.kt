package io.github.littlemiaoo.passkeyswitch.debug

import io.github.littlemiaoo.passkeyswitch.core.ChannelLostException
import io.github.littlemiaoo.passkeyswitch.core.CommandFailedException
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey
import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.core.SettingValue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private class RecordingSettings : PrivilegedSettings {
    val stored = mutableMapOf<CredentialKey, SettingValue>()
    var writeCount = 0
    var readCount = 0
    var reconnectCount = 0
    var closed = false
    var adbSecurity: String? = "1"
    override suspend fun adbSecurityProperty() = adbSecurity
    override suspend fun read(key: CredentialKey): SettingValue {
        readCount++
        return stored[key] ?: SettingValue.Unset
    }
    override suspend fun write(key: CredentialKey, value: SettingValue) {
        writeCount++
        stored[key] = value
    }
    override suspend fun reconnect(): Boolean {
        reconnectCount++
        return true
    }
    override fun close() {
        closed = true
    }
}

class FaultInjectingSettingsTest {
    private val inner = RecordingSettings()
    private var kills = 0

    private val settings = FaultInjectingSettings(inner) {
        kills++
        throw IllegalStateException("killed")
    }
    private val value = SettingValue.Present("a/a.S")

    @After fun reset() {
        FaultInjector.mode = FaultMode.NONE
    }

    @Test fun adbSecurityQueryPassesThrough() = runTest {
        assertEquals("1", settings.adbSecurityProperty())
        inner.adbSecurity = null
        assertNull(settings.adbSecurityProperty())
    }

    @Test fun failNextWriteThrowsOnceThenResets() = runTest {
        FaultInjector.mode = FaultMode.FAIL_NEXT_WRITE
        try {
            settings.write(CredentialKey.ENABLED, value)
            fail("expected CommandFailedException")
        } catch (e: CommandFailedException) {
            assertEquals(1, e.exitCode)
        }
        assertEquals(0, inner.writeCount)
        assertEquals(FaultMode.NONE, FaultInjector.mode)
        settings.write(CredentialKey.ENABLED, value)
        assertEquals(1, inner.writeCount)
    }

    @Test fun dropBeforeReadbackFailsFirstReadAfterWrite() = runTest {
        FaultInjector.mode = FaultMode.DROP_BEFORE_READBACK
        assertEquals(SettingValue.Unset, settings.read(CredentialKey.ENABLED))
        settings.write(CredentialKey.ENABLED, value)
        assertEquals(1, inner.writeCount)
        try {
            settings.read(CredentialKey.ENABLED)
            fail("expected ChannelLostException")
        } catch (expected: ChannelLostException) {
        }
        assertFalse(settings.reconnect())
        assertEquals(0, inner.reconnectCount)
        assertEquals(FaultMode.NONE, FaultInjector.mode)
        // 模式已复位，新通道恢复正常
        assertEquals(value, FaultInjectingSettings(inner).read(CredentialKey.ENABLED))
    }

    @Test fun killBeforeReadbackFiresOnlyAfterAWrite() = runTest {
        FaultInjector.mode = FaultMode.KILL_BEFORE_READBACK
        // 写入前的读取不触发故障
        assertEquals(SettingValue.Unset, settings.read(CredentialKey.ENABLED))
        assertEquals(0, kills)
        settings.write(CredentialKey.ENABLED, value)
        assertEquals(1, inner.writeCount)
        val readsBefore = inner.readCount
        try {
            settings.read(CredentialKey.ENABLED)
            fail("expected the kill stand-in to throw")
        } catch (e: IllegalStateException) {
            assertEquals("killed", e.message)
        }
        assertEquals(1, kills)
        assertEquals(FaultMode.NONE, FaultInjector.mode)
        assertEquals(readsBefore, inner.readCount)
    }

    @Test fun killBeforeAutofillWriteSparesPasskeyKeys() = runTest {
        FaultInjector.mode = FaultMode.KILL_BEFORE_AUTOFILL_WRITE
        settings.write(CredentialKey.ENABLED, value)
        settings.write(CredentialKey.PRIMARY, value)
        assertEquals(0, kills)
        assertEquals(2, inner.writeCount)
        try {
            settings.write(CredentialKey.AUTOFILL, value)
            fail("expected the kill stand-in to throw")
        } catch (e: IllegalStateException) {
            assertEquals("killed", e.message)
        }
        assertEquals(1, kills)
        assertEquals(FaultMode.NONE, FaultInjector.mode)
        assertEquals(2, inner.writeCount)
        assertFalse(CredentialKey.AUTOFILL in inner.stored)
        assertEquals(value, inner.stored[CredentialKey.ENABLED])
        assertEquals(value, inner.stored[CredentialKey.PRIMARY])
    }

    @Test fun noneDelegatesEverything() = runTest {
        settings.write(CredentialKey.PRIMARY, value)
        assertEquals(value, settings.read(CredentialKey.PRIMARY))
        assertTrue(settings.reconnect())
        settings.close()
        assertEquals(1, inner.writeCount)
        assertEquals(1, inner.reconnectCount)
        assertTrue(inner.closed)
    }
}
