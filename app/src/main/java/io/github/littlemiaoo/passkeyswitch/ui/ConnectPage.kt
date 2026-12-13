package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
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
import io.github.littlemiaoo.passkeyswitch.ui.theme.LocalAppColors

class ConnectActions(
    val onConnect: (ChannelKind) -> Unit,
    val onCancelConnect: () -> Unit,
    val onDisconnect: () -> Unit,
    val onGoSwitch: () -> Unit,
    val onOpenDeveloperSettings: () -> Unit,
    val onOpenShizuku: (() -> Unit)?,
    val onRetryRead: () -> Unit,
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
    val readFailedCause = state.connectVerifyFailure
        ?.takeIf { state.connection is ConnectionState.Connected && !state.busy }
        ?.localizedText()
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        StatusCard(state.connection, readFailedCause = readFailedCause, actions = actions)
        if (state.connection == ConnectionState.Connected(ChannelKind.WIRELESS_DEBUGGING)) {
            WirelessCleanupCard(actions.onOpenDeveloperSettings)
        }
        val disconnected = state.connection == ConnectionState.Disconnected
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column {
                ChannelRow(
                    icon = R.drawable.ic_wifi,
                    name = stringResource(R.string.channel_wireless),
                    description = stringResource(R.string.channel_wireless_desc),
                    enabled = disconnected,
                    isError = false,
                    onConnect = { actions.onConnect(ChannelKind.WIRELESS_DEBUGGING) },
                )
                AnimatedVisibility(
                    visible = state.guideOpen,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 18.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                        )
                        TimelineGuide(
                            timeline = state.timeline,
                            pairing = pairing,
                            connecting = state.connection is ConnectionState.Connecting,
                            connected = state.connection is ConnectionState.Connected,
                            verifying = state.busy,
                            verifyFailure = readFailedCause,
                            connectFailures = state.connectFailures,
                            lastFailure = state.wirelessFailure,
                            notifications = notifications,
                            showXiaomiTip = showXiaomiTip,
                            actions = actions.timeline,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                        )
                    }
                }
            }
        }
        val unavailable = state.shizuku == ShizukuState.UNAVAILABLE
        val shizukuInfo = shizukuNote(state)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            ChannelRow(
                icon = R.drawable.ic_bolt,
                name = stringResource(R.string.channel_shizuku),
                description = shizukuInfo?.text ?: stringResource(R.string.channel_shizuku_ready),
                enabled = disconnected && !unavailable,
                dimmed = unavailable,
                isError = shizukuInfo?.isFailure == true,
                onConnect = { actions.onConnect(ChannelKind.SHIZUKU) },
                onOpenShizuku = actions.onOpenShizuku.takeIf { showOpenShizuku(state, it != null) },
            )
        }
    }
}

@Composable
private fun StatusCard(connection: ConnectionState, readFailedCause: String?, actions: ConnectActions) {
    val colors = MaterialTheme.colorScheme
    val appColors = LocalAppColors.current
    val readFailed = connection is ConnectionState.Connected && readFailedCause != null
    val (container, iconBg, iconTint, titleColor) = when {
        readFailed -> Quad(
            colors.errorContainer.copy(alpha = 0.48f),
            colors.error.copy(alpha = 0.16f),
            colors.onErrorContainer,
            colors.onErrorContainer,
        )
        connection is ConnectionState.Disconnected -> Quad(
            colors.surfaceContainerHigh,
            colors.onSurfaceVariant.copy(alpha = 0.12f),
            colors.onSurfaceVariant,
            colors.onSurface,
        )
        connection is ConnectionState.Connecting -> Quad(
            colors.primaryContainer.copy(alpha = 0.48f),
            colors.primary.copy(alpha = 0.16f),
            colors.onPrimaryContainer,
            colors.onPrimaryContainer,
        )
        else -> Quad(
            appColors.successContainer.copy(alpha = 0.55f),
            appColors.successIndicator.copy(alpha = 0.22f),
            appColors.onSuccessContainer,
            appColors.onSuccessContainer,
        )
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = container,
    ) {
        Column(
            Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when {
                    connection is ConnectionState.Connecting -> Box(
                        Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(iconBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.5.dp,
                            color = iconTint,
                        )
                    }
                    connection is ConnectionState.Connected && !readFailed -> IconBlock(
                        icon = R.drawable.ic_check,
                        containerColor = iconBg,
                        contentColor = iconTint,
                    )
                    readFailed -> IconBlock(
                        icon = R.drawable.ic_error,
                        containerColor = iconBg,
                        contentColor = iconTint,
                    )
                    else -> IconBlock(
                        icon = R.drawable.ic_link,
                        containerColor = iconBg,
                        contentColor = iconTint,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (readFailed) stringResource(R.string.result_read_failed) else statusText(connection),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                    )
                    Text(
                        text = when {
                            readFailed -> stringResource(R.string.status_read_failed_hint, readFailedCause)
                            connection is ConnectionState.Disconnected -> stringResource(R.string.status_disconnected_hint)
                            connection is ConnectionState.Connecting -> stringResource(R.string.status_connecting_hint)
                            else -> stringResource(R.string.status_connected_hint)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = titleColor.copy(alpha = 0.85f),
                    )
                }
            }
            when (connection) {
                ConnectionState.Disconnected -> Unit
                is ConnectionState.Connecting -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    OutlinedButton(onClick = actions.onCancelConnect) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
                is ConnectionState.Connected -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = actions.onDisconnect) {
                        Text(stringResource(R.string.action_disconnect))
                    }
                    if (readFailed) {
                        Button(onClick = actions.onRetryRead) {
                            Text(stringResource(R.string.action_retry_read))
                        }
                    } else {
                        Button(onClick = actions.onGoSwitch) {
                            Text(stringResource(R.string.action_go_switch))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WirelessCleanupCard(onOpenDeveloperSettings: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconBlock(
                icon = R.drawable.ic_info,
                size = 38.dp,
                iconSize = 20.dp,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                text = stringResource(R.string.cleanup_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(
                onClick = onOpenDeveloperSettings,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(stringResource(R.string.action_go_close))
            }
        }
    }
}

@Composable
private fun ChannelRow(
    icon: Int,
    name: String,
    description: String,
    enabled: Boolean,
    isError: Boolean,
    onConnect: () -> Unit,
    dimmed: Boolean = false,
    onOpenShizuku: (() -> Unit)? = null,
) {
    val viewport = LocalWindowInfo.current.containerSize
    val stackConnect = with(LocalDensity.current) { viewport.width.toDp() < 420.dp && fontScale >= 1.5f }
    val connectButton: @Composable (Modifier) -> Unit = { modifier ->
        Button(
            modifier = modifier,
            onClick = onConnect,
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        ) {
            Text(stringResource(R.string.action_connect))
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            IconBlock(
                icon = icon,
                modifier = Modifier.alpha(if (dimmed) 0.5f else 1f),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (dimmed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onOpenShizuku != null) {
                    TextButton(
                        onClick = onOpenShizuku,
                        contentPadding = PaddingValues(end = 8.dp, top = 8.dp, bottom = 8.dp),
                    ) { Text(stringResource(R.string.action_open_shizuku)) }
                }
            }
            if (!stackConnect) connectButton(Modifier)
        }
        if (stackConnect) connectButton(Modifier.align(Alignment.End))
    }
}

internal fun showOpenShizuku(state: MainUiState, managerAvailable: Boolean): Boolean {
    if (!managerAvailable || !state.shizukuInstalled || state.connection != ConnectionState.Disconnected) return false
    return state.shizuku == ShizukuState.UNAVAILABLE ||
        state.shizukuFailure == ChannelOpenResult.ShizukuDenied ||
        state.shizukuFailure == ChannelOpenResult.Error(SHIZUKU_NOT_RUNNING)
}

private data class Quad(val container: Color, val iconBg: Color, val iconTint: Color, val title: Color)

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
    val colors = MaterialTheme.colorScheme
    val appColors = LocalAppColors.current
    val (bg, textColor) = when (connection) {
        ConnectionState.Disconnected -> colors.surfaceContainerHigh to colors.onSurfaceVariant
        is ConnectionState.Connecting -> colors.primaryContainer to colors.onPrimaryContainer
        is ConnectionState.Connected -> appColors.successContainer to appColors.onSuccessContainer
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = bg,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StatusDot(connection, size = 7.dp)
            Text(
                stringResource(
                    when (connection) {
                        ConnectionState.Disconnected -> R.string.status_disconnected
                        is ConnectionState.Connecting -> R.string.status_connecting
                        is ConnectionState.Connected -> R.string.status_connected
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StatusDot(connection: ConnectionState, size: Dp) {
    val colors = MaterialTheme.colorScheme
    val appColors = LocalAppColors.current
    when (connection) {
        is ConnectionState.Connecting -> CircularProgressIndicator(
            Modifier.size(size + 3.dp),
            strokeWidth = 1.8.dp,
            color = colors.onPrimaryContainer,
        )
        is ConnectionState.Connected -> Box(
            Modifier
                .size(size)
                .background(appColors.successIndicator, CircleShape),
        )
        ConnectionState.Disconnected -> Box(
            Modifier
                .size(size)
                .background(Color.Transparent, CircleShape)
                .border(1.5.dp, colors.outline, CircleShape),
        )
    }
}
