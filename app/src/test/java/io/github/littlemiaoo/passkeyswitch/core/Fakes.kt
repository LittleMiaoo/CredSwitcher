package io.github.littlemiaoo.passkeyswitch.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

val X = ComponentId("com.xiaomi.passkey", "com.xiaomi.passkey.ProviderService")
val OP = ComponentId("com.onepassword.android", "com.onepassword.android.CredentialService")
val BW = ComponentId("com.x8bit.bitwarden", "com.x8bit.bitwarden.CredentialProviderService")
val OP_AF = ComponentId("com.onepassword.android", "com.onepassword.android.Autofill")
val BW_AF = ComponentId("com.x8bit.bitwarden", "com.x8bit.bitwarden.Autofill")
val X_AF = ComponentId("com.xiaomi.passkey", "com.xiaomi.passkey.Autofill")

class FakePrivilegedSettings(initial: Map<CredentialKey, SettingValue> = emptyMap()) : PrivilegedSettings {
    val stored: MutableMap<CredentialKey, SettingValue> =
        initial.filterValues { it is SettingValue.Present }.toMutableMap()

    // 只记录成功的写入
    val writes = mutableListOf<Pair<CredentialKey, SettingValue>>()

    // 只让第一次写入失败，之后恢复正常
    var failWritesOn: Set<CredentialKey> = emptySet()

    var failAllWritesAfterFirstFailure = false

    var readOverride: ((CredentialKey, SettingValue) -> SettingValue)? = null

    var readError: Throwable? = null

    // reconnect() 成功后恢复为 true
    var connected = true

    var disconnectAfterWrites: Int? = null
    var reconnectSucceeds = true
    var reconnectCount = 0

    // 可抛 CancellationException，模拟操作在这一步被中断
    var beforeRead: (() -> Unit)? = null
    var readGate: CompletableDeferred<Unit>? = null
    var beforeWrite: ((CredentialKey) -> Unit)? = null
    var closed = false

    var adbSecurityOn = true

    // 非空时优先于 adbSecurityOn
    var adbSecurityRaw: String? = null

    var root = false

    var adbSecurityError: Throwable? = null
    var adbSecurityQueries = 0

    var denyWritesWith: String? = null

    private val alreadyFailed = mutableSetOf<CredentialKey>()

    operator fun get(key: CredentialKey): SettingValue = stored[key] ?: SettingValue.Unset

    override suspend fun read(key: CredentialKey): SettingValue {
        beforeRead?.invoke()
        readGate?.await()
        readError?.let { throw it }
        if (!connected) throw ChannelLostException("fake: disconnected")
        val value = this[key]
        return readOverride?.invoke(key, value) ?: value
    }

    override suspend fun write(key: CredentialKey, value: SettingValue) {
        beforeWrite?.invoke(key)
        if (!connected) throw ChannelLostException("fake: disconnected")
        denyWritesWith?.let { throw CommandFailedException(255, it) }
        val failFirst = key in failWritesOn && alreadyFailed.add(key)
        if (failFirst || (failAllWritesAfterFirstFailure && alreadyFailed.isNotEmpty())) {
            throw CommandFailedException(1, "injected")
        }
        if (value is SettingValue.Present) stored[key] = value else stored.remove(key)
        writes += key to value
        if (writes.size == disconnectAfterWrites) connected = false
    }

    override suspend fun adbSecurityProperty(): String? {
        adbSecurityQueries++
        adbSecurityError?.let { throw it }
        if (!connected) throw ChannelLostException("fake: disconnected")
        if (root) return null
        return adbSecurityRaw ?: if (adbSecurityOn) "1" else "0"
    }

    override suspend fun reconnect(): Boolean {
        reconnectCount++
        if (reconnectSucceeds) connected = true
        return reconnectSucceeds
    }

    override fun close() {
        closed = true
    }
}

class FakeChannelOpener(var next: (ChannelKind) -> ChannelOpenResult) : ChannelOpener {
    val kinds = mutableListOf<ChannelKind>()
    val ports = mutableListOf<Int?>()

    var steps: List<ConnectStep> = emptyList()

    // 非空时 open 挂起到它完成
    var gate: CompletableDeferred<Unit>? = null

    // 模拟取消之后才返回 Ready
    var ignoreCancellation = false

    override suspend fun open(kind: ChannelKind, manualConnectPort: Int?, onStep: (ConnectStep) -> Unit): ChannelOpenResult {
        kinds += kind
        ports += manualConnectPort
        steps.forEach(onStep)
        gate?.let { gate ->
            if (ignoreCancellation) withContext(NonCancellable) { gate.await() } else gate.await()
        }
        return next(kind)
    }
}

// 直接取原值，不受 readOverride、readError 和断线影响
fun FakePrivilegedSettings.snapshot(): CredentialSnapshot =
    CredentialSnapshot(this[CredentialKey.ENABLED], this[CredentialKey.PRIMARY], this[CredentialKey.AUTOFILL])

fun fakeSettingsOf(snapshot: CredentialSnapshot) = FakePrivilegedSettings(
    mapOf(
        CredentialKey.ENABLED to snapshot.enabled,
        CredentialKey.PRIMARY to snapshot.primary,
        CredentialKey.AUTOFILL to snapshot.autofill,
    ),
)

// 与 SharedPreferences 一致：先改内存再写盘，写盘失败时内存不会改回去
class FakeKeyValueFile(initialDisk: Map<String, String> = emptyMap()) : KeyValueFile {
    val disk: MutableMap<String, String> = initialDisk.toMutableMap()
    private val memory: MutableMap<String, String> = initialDisk.toMutableMap()

    var shouldFail: (Map<String, String?>) -> Boolean = { false }

    override fun read(key: String): String? = memory[key]

    override fun commit(changes: Map<String, String?>): Boolean {
        for ((key, value) in changes) {
            if (value == null) memory.remove(key) else memory[key] = value
        }
        if (shouldFail(changes)) return false
        disk.clear()
        disk.putAll(memory)
        return true
    }

    // 模拟进程重启：只剩磁盘上的内容
    fun reopened() = FakeKeyValueFile(disk)
}

const val KEY_PENDING = "pending_check"
const val KEY_UNDO = "undo"

fun newStateStore(file: FakeKeyValueFile = FakeKeyValueFile()): StateStore = ConfirmedStateStore(file)
