package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.adb.PairingState
import io.github.littlemiaoo.passkeyswitch.core.AuthStep
import kotlinx.coroutines.delay

class AuthGuideActions(
    val onOpenDeviceInfo: () -> Unit,
    val onOpenWifiSettings: () -> Unit,
    val onStartPairing: () -> Unit,
    val onManualPair: (port: Int, code: String) -> Unit,
    val onOpenNotificationSettings: () -> Unit,
    val onOpenDeveloperSettings: () -> Unit,
    val onRetry: () -> Unit,
    val onManualConnectPort: (port: Int) -> Unit,
    val onCancel: () -> Unit,
)

enum class PairingNotifications {
    USABLE,

    // 没有通知权限，或应用通知被整体关闭
    APP_BLOCKED,

    // 应用通知开着，但「无线调试配对」类别被单独关掉
    CHANNEL_BLOCKED,
}

/** [channelImportance] 为 null 表示类别还没创建，算可用。 */
internal fun pairingNotifications(
    permissionGranted: Boolean,
    appNotificationsEnabled: Boolean,
    channelImportance: Int?,
): PairingNotifications = when {
    !permissionGranted || !appNotificationsEnabled -> PairingNotifications.APP_BLOCKED
    channelImportance == 0 -> PairingNotifications.CHANNEL_BLOCKED
    else -> PairingNotifications.USABLE
}

private const val MANUAL_PAIR_DELAY_MS = 15_000L

private const val MANUAL_PORT_AFTER_FAILURES = 2

/** 通知里输不了配对码、一直没发现端口或配对失败过时，都要提供手动输入。 */
internal fun showManualPairForm(pairing: PairingState, notificationsAllowed: Boolean, searchTimedOut: Boolean): Boolean =
    !notificationsAllowed || searchTimedOut || pairing is PairingState.Failed

@Composable
fun AuthGuide(
    step: AuthStep,
    pairing: PairingState,
    busy: Boolean,
    connectFailures: Int,
    notifications: PairingNotifications,
    actions: AuthGuideActions,
    modifier: Modifier = Modifier,
) {
    Card(modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(
                painterResource(
                    when (step) {
                        AuthStep.CONNECT_WIFI -> R.drawable.ic_wifi
                        AuthStep.PAIR -> R.drawable.ic_notification
                        else -> R.drawable.ic_build
                    },
                ),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.auth_title), style = MaterialTheme.typography.titleMedium)
                when (step) {
                    AuthStep.ENABLE_DEV_OPTIONS -> {
                        Text(stringResource(R.string.auth_dev_options))
                        Button(onClick = actions.onOpenDeviceInfo) { Text(stringResource(R.string.auth_open_device_info)) }
                    }

                    AuthStep.CONNECT_WIFI -> {
                        Text(stringResource(R.string.auth_connect_wifi))
                        Button(onClick = actions.onOpenWifiSettings) { Text(stringResource(R.string.auth_open_wifi)) }
                    }

                    AuthStep.PAIR -> PairStep(pairing, notifications, actions)

                    AuthStep.ENABLE_WIRELESS_DEBUGGING, AuthStep.DONE -> {
                        Text(stringResource(R.string.auth_enable_wireless))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = actions.onOpenDeveloperSettings) {
                                Text(stringResource(R.string.auth_go_enable))
                            }
                            OutlinedButton(onClick = actions.onRetry, enabled = !busy) {
                                Text(stringResource(R.string.auth_continue))
                            }
                        }
                        if (connectFailures >= MANUAL_PORT_AFTER_FAILURES) ManualPortForm(busy, actions.onManualConnectPort)
                    }
                }
                TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.auth_cancel)) }
            }
        }
    }
}

@Composable
private fun PairStep(pairing: PairingState, notifications: PairingNotifications, actions: AuthGuideActions) {
    val notificationsAllowed = notifications == PairingNotifications.USABLE
    Text(stringResource(R.string.auth_pair_steps))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = actions.onStartPairing) { Text(stringResource(R.string.auth_start_pairing)) }
        OutlinedButton(onClick = actions.onOpenDeveloperSettings) {
            Text(stringResource(R.string.auth_open_developer_options))
        }
    }
    val status = when (pairing) {
        PairingState.Idle -> null
        PairingState.Searching -> stringResource(R.string.auth_pairing_searching)
        // 通知发不出来时，不能让用户去通知栏找输入框
        is PairingState.AwaitingCode -> stringResource(
            if (notificationsAllowed) R.string.auth_pairing_awaiting_code else R.string.auth_pairing_awaiting_code_manual,
        )
        PairingState.Pairing -> stringResource(R.string.pairing_in_progress)
        PairingState.Paired -> stringResource(R.string.auth_pairing_paired)
        is PairingState.Failed -> stringResource(R.string.pairing_failed, pairing.message)
    }
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

    // mDNS 不工作时发现不了配对端口，让用户手动填
    var searchTimedOut by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(pairing) {
        if (pairing == PairingState.Searching) {
            delay(MANUAL_PAIR_DELAY_MS)
            searchTimedOut = true
        }
    }
    if (showManualPairForm(pairing, notificationsAllowed, searchTimedOut)) {
        var port by rememberSaveable { mutableStateOf("") }
        var code by rememberSaveable { mutableStateOf("") }
        Text(stringResource(R.string.auth_manual_pair_title), style = MaterialTheme.typography.titleSmall)
        if (!notificationsAllowed) {
            // 配对窗口离开无线调试页面就会关闭，手动输入只在窗口开着时有效
            val channelBlocked = notifications == PairingNotifications.CHANNEL_BLOCKED
            Text(
                stringResource(
                    if (channelBlocked) R.string.auth_manual_pair_limit_channel else R.string.auth_manual_pair_limit,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = actions.onOpenNotificationSettings) {
                Text(
                    stringResource(
                        if (channelBlocked) R.string.auth_enable_pairing_channel else R.string.auth_allow_notifications,
                    ),
                )
            }
        }
        NumberField(port, { port = it }, R.string.auth_pairing_port)
        NumberField(code, { code = it }, R.string.auth_pairing_code)
        val portNumber = port.toIntOrNull()
        OutlinedButton(
            onClick = { actions.onManualPair(portNumber!!, code) },
            enabled = portNumber != null && portNumber in 1..65535 && code.isNotEmpty(),
        ) { Text(stringResource(R.string.auth_manual_pair_submit)) }
    }
}

@Composable
private fun ManualPortForm(busy: Boolean, onSubmit: (Int) -> Unit) {
    var port by rememberSaveable { mutableStateOf("") }
    Text(stringResource(R.string.auth_manual_port_title), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.auth_manual_port_hint), style = MaterialTheme.typography.bodySmall)
    NumberField(port, { port = it }, R.string.auth_connect_port)
    val portNumber = port.toIntOrNull()
    OutlinedButton(
        onClick = { onSubmit(portNumber!!) },
        enabled = !busy && portNumber != null && portNumber in 1..65535,
    ) { Text(stringResource(R.string.auth_manual_port_submit)) }
}

@Composable
private fun NumberField(value: String, onChange: (String) -> Unit, label: Int) = OutlinedTextField(
    value = value,
    onValueChange = { text -> onChange(text.filter(Char::isDigit).take(6)) },
    label = { Text(stringResource(label)) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
)
