package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.adb.PairingState
import io.github.littlemiaoo.passkeyswitch.core.ChannelKind
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpenResult
import io.github.littlemiaoo.passkeyswitch.core.ConnectStep
import io.github.littlemiaoo.passkeyswitch.core.ConnectionState
import io.github.littlemiaoo.passkeyswitch.core.ShizukuState
import io.github.littlemiaoo.passkeyswitch.shizuku.SHIZUKU_NOT_RUNNING
import io.github.littlemiaoo.passkeyswitch.shizuku.SHIZUKU_NO_ANSWER

class ConnectActions(
    val onConnect: (ChannelKind) -> Unit,
    val onCancelConnect: () -> Unit,
    val onDisconnect: () -> Unit,
    val onGoSwitch: () -> Unit,
    val onOpenDeveloperSettings: () -> Unit,
    val timeline: TimelineActions,
)

@Composable
fun ConnectPage(
    state: MainUiState,
    pairing: PairingState,
    notifications: PairingNotifications,
    showXiaomiTip: Boolean,
    actions: ConnectActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        StatusCard(state.connection, actions)
        if (state.connection == ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.cleanup_hint), style = MaterialTheme.typography.bodyMedium)
                FilledTonalButton(onClick = actions.onOpenDeveloperSettings) {
                    Text(stringResource(R.string.action_go_close))
                }
            }
        }
        val disconnected = state.connection == ConnectionState.Disconnected
        OutlinedCard(Modifier.fillMaxWidth()) {
            ChannelRow(
                name = stringResource(R.string.channel_wireless),
                enabled = disconnected,
                onConnect = { actions.onConnect(ChannelKind.WIRELESS_DEBUGGING) },
            )
            if (state.guideOpen) {
                TimelineGuide(
                    timeline = state.timeline,
                    pairing = pairing,
                    connecting = state.connection is ConnectionState.Connecting,
                    connectFailures = state.connectFailures,
                    lastFailure = state.wirelessFailure,
                    notifications = notifications,
                    showXiaomiTip = showXiaomiTip,
                    actions = actions.timeline,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                )
            }
            HorizontalDivider()
            val unavailable = state.shizuku == ShizukuState.UNAVAILABLE
            ChannelRow(
                name = stringResource(R.string.channel_shizuku),
                enabled = disconnected && !unavailable,
                dimmed = unavailable,
                note = shizukuNote(state),
                onConnect = { actions.onConnect(ChannelKind.SHIZUKU) },
            )
        }
    }
}

@Composable
private fun StatusCard(connection: ConnectionState, actions: ConnectActions) {
    val connected = connection is ConnectionState.Connected
    val colors = if (connected) {
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    } else {
        CardDefaults.cardColors()
    }
    Card(Modifier.fillMaxWidth(), colors = colors) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatusDot(connection, size = 12.dp)
                Text(statusText(connection), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            }
            when (connection) {
                ConnectionState.Disconnected -> Unit
                is ConnectionState.Connecting -> OutlinedButton(onClick = actions.onCancelConnect) {
                    Text(stringResource(R.string.action_cancel))
                }
                is ConnectionState.Connected -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = actions.onDisconnect) { Text(stringResource(R.string.action_disconnect)) }
                    Button(onClick = actions.onGoSwitch) { Text(stringResource(R.string.action_go_switch)) }
                }
            }
        }
    }
}

@Composable
private fun ChannelRow(name: String, enabled: Boolean, onConnect: () -> Unit, dimmed: Boolean = false, note: Note? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                name,
                style = MaterialTheme.typography.titleMedium,
                color = if (dimmed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            note?.let {
                Text(
                    it.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (it.isFailure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OutlinedButton(onClick = onConnect, enabled = enabled) { Text(stringResource(R.string.action_connect)) }
    }
}

private class Note(val text: String, val isFailure: Boolean)

@Composable
private fun shizukuNote(state: MainUiState): Note? {
    if (state.shizuku == ShizukuState.UNAVAILABLE) {
        val reason = if (state.shizukuInstalled) R.string.shizuku_not_running else R.string.shizuku_not_installed
        return Note(stringResource(reason), isFailure = false)
    }
    val text = when (val failure = state.shizukuFailure) {
        null, is ChannelOpenResult.Ready -> return null
        ChannelOpenResult.ShizukuDenied -> stringResource(R.string.shizuku_denied)
        is ChannelOpenResult.Error -> when (failure.message) {
            SHIZUKU_NO_ANSWER -> stringResource(R.string.shizuku_no_answer)
            SHIZUKU_NOT_RUNNING -> stringResource(R.string.shizuku_not_running)
            else -> stringResource(R.string.shizuku_error, failure.message)
        }
        // Shizuku 通道不会返回这两种结果，仅作兜底
        ChannelOpenResult.NeedsPairing, ChannelOpenResult.WirelessDebuggingUnavailable ->
            stringResource(R.string.shizuku_error, failure.toString())
    }
    return Note(text, isFailure = true)
}

@Composable
private fun statusText(connection: ConnectionState): String = when (connection) {
    ConnectionState.Disconnected -> stringResource(R.string.status_disconnected)
    is ConnectionState.Connecting -> stringResource(
        when (connection.step) {
            null -> R.string.status_connecting
            ConnectStep.FINDING_PORT -> R.string.step_finding_port
            ConnectStep.CONNECTING -> R.string.step_connecting
            ConnectStep.AWAITING_SHIZUKU_PERMISSION -> R.string.step_awaiting_shizuku
            ConnectStep.STARTING_SHIZUKU_SERVICE -> R.string.step_starting_shizuku
        },
    )
    is ConnectionState.Connected -> stringResource(
        if (connection.kind == ChannelKind.SHIZUKU) R.string.status_connected_shizuku else R.string.status_connected_wireless,
    )
}

@Composable
fun CompactConnectionStatus(connection: ConnectionState, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusDot(connection, size = 8.dp)
        Text(
            stringResource(
                when (connection) {
                    ConnectionState.Disconnected -> R.string.status_disconnected
                    is ConnectionState.Connecting -> R.string.status_connecting
                    is ConnectionState.Connected -> R.string.status_connected
                },
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StatusDot(connection: ConnectionState, size: Dp) {
    val colors = MaterialTheme.colorScheme
    when (connection) {
        is ConnectionState.Connecting -> CircularProgressIndicator(Modifier.size(size + 4.dp), strokeWidth = 2.dp)
        is ConnectionState.Connected -> Box(
            Modifier
                .size(size)
                .background(colors.primary, CircleShape),
        )
        ConnectionState.Disconnected -> Box(
            Modifier
                .size(size)
                .background(Color.Transparent, CircleShape)
                .border(1.5.dp, colors.outline, CircleShape),
        )
    }
}
