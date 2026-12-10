package io.github.littlemiaoo.passkeyswitch.adb

import android.content.Context
import com.flyfishxu.kadb.mdns.KadbMdnsAndroid
import com.flyfishxu.kadb.mdns.MdnsConfig
import com.flyfishxu.kadb.mdns.MdnsEndpoint
import com.flyfishxu.kadb.mdns.MdnsServiceType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withTimeoutOrNull
import java.net.NetworkInterface

/** mDNS 会看到局域网里所有开着无线调试的设备，只认地址属于本机的条目。 */
class WirelessDebugDiscovery(context: Context) {
    private val mdns = KadbMdnsAndroid(
        context,
        MdnsConfig(serviceTypes = setOf(MdnsServiceType.TLS_CONNECT, MdnsServiceType.TLS_PAIRING)),
    )

    /** 配对对话框关闭后为 null，重新打开后端口会变。 */
    val pairingPort: Flow<Int?> = mdns.state
        .map { state -> state.pairDevices.localPort() }
        .onStart { mdns.start() }
        .distinctUntilChanged()

    /** 无论是否找到，返回前都关闭发现。 */
    suspend fun awaitConnectPort(timeoutMs: Long): Int? = try {
        mdns.start()
        withTimeoutOrNull(timeoutMs) {
            mdns.state.map { state -> state.connectDevices.localPort() }.filterNotNull().first()
        }
    } finally {
        close()
    }

    fun close() = mdns.close()

    private fun List<MdnsEndpoint>.localPort(): Int? {
        val local = localAddresses()
        return firstOrNull { it.host.substringBefore('%') in local }?.port
    }

    private fun localAddresses(): Set<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .flatMap { it.inetAddresses.asSequence() }
            .mapNotNull { it.hostAddress?.substringBefore('%') }
            .toSet()
    }.getOrDefault(emptySet())
}
