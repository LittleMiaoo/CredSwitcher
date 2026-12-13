package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.adb.PairingFailure
import io.github.littlemiaoo.passkeyswitch.adb.PairingState
import io.github.littlemiaoo.passkeyswitch.core.ChannelOpenResult
import io.github.littlemiaoo.passkeyswitch.core.StepStatus
import io.github.littlemiaoo.passkeyswitch.core.TimelineEntry
import io.github.littlemiaoo.passkeyswitch.core.TimelineStep
import io.github.littlemiaoo.passkeyswitch.ui.theme.LocalAppColors
import kotlinx.coroutines.delay

class TimelineActions(
    val onOpenDeviceInfo: () -> Unit,
    val onOpenWifiSettings: () -> Unit,
    val onStartPairing: () -> Unit,
    val onManualPair: (port: Int, code: String) -> Unit,
    val onOpenNotificationSettings: () -> Unit,
    val onOpenDeveloperSettings: () -> Unit,
    val onContinue: () -> Unit,
    val onManualConnectPort: (port: Int) -> Unit,
    val onRetryVerify: () -> Unit,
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

private val MARKER_SIZE = 24.dp

/** [lastFailure] 不含需要配对的情况，那由配对步骤显示。 */
@Composable
fun TimelineGuide(
    timeline: List<TimelineEntry>,
    pairing: PairingState,
    connecting: Boolean,
    connectFailures: Int,
    lastFailure: ChannelOpenResult?,
    notifications: PairingNotifications,
    showXiaomiTip: Boolean,
    actions: TimelineActions,
    modifier: Modifier = Modifier,
    connected: Boolean = false,
    verifying: Boolean = false,
    verifyFailure: String? = null,
) {
    Column(modifier.fillMaxWidth()) {
        timeline.forEachIndexed { index, entry ->
            val expanded = entry.status == StepStatus.CURRENT || entry.status == StepStatus.ATTENTION
            TimelineRow(number = index + 1, entry = entry, isLast = index == timeline.lastIndex) {
                if (expanded) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                    ) {
                        Column(
                            Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            when (entry.step) {
                                TimelineStep.DEV_OPTIONS -> {
                                    Text(stringResource(R.string.auth_dev_options), style = MaterialTheme.typography.bodySmall)
                                    Button(onClick = actions.onOpenDeviceInfo) { Text(stringResource(R.string.auth_open_device_info)) }
                                }

                                TimelineStep.WIFI -> {
                                    Text(stringResource(R.string.auth_connect_wifi), style = MaterialTheme.typography.bodySmall)
                                    Button(onClick = actions.onOpenWifiSettings) { Text(stringResource(R.string.auth_open_wifi)) }
                                }

                                TimelineStep.NOTIFICATIONS -> NotificationsStep(notifications, actions)

                                TimelineStep.PAIR -> {
                                    PairStep(pairing, notifications, actions)
                                    // 不只对小米显示：其他系统也可能有类似的开关
                                    Hint(stringResource(R.string.pair_adb_security_hint))
                                    if (showXiaomiTip) Hint(stringResource(R.string.xiaomi_pairing_tip))
                                }

                                TimelineStep.CONNECT -> {
                                    Text(stringResource(R.string.auth_enable_wireless), style = MaterialTheme.typography.bodySmall)
                                    // 窄屏放不下两个按钮时整个换行，避免文字被挤断
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Button(onClick = actions.onOpenDeveloperSettings) {
                                            Text(stringResource(R.string.auth_go_enable))
                                        }
                                        OutlinedButton(onClick = actions.onContinue, enabled = !connecting) {
                                            Text(stringResource(R.string.auth_continue))
                                        }
                                    }
                                    if (lastFailure != null && lastFailure != ChannelOpenResult.NeedsPairing && !connecting) {
                                        Text(
                                            stringResource(R.string.connect_failed_hint),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                    if (connectFailures >= MANUAL_PORT_AFTER_FAILURES) {
                                        ManualPortForm(connecting, actions.onManualConnectPort)
                                    }
                                }

                                TimelineStep.VERIFY -> VerifyStep(
                                    verifying = verifying,
                                    failureCause = verifyFailure,
                                    onRetry = actions.onRetryVerify,
                                )
                            }
                        }
                    }
                }
            }
        }
        TextButton(onClick = actions.onCancel) {
            Text(stringResource(if (connected) R.string.action_collapse else R.string.action_cancel))
        }
    }
}

@Composable
private fun TimelineRow(number: Int, entry: TimelineEntry, isLast: Boolean, details: @Composable ColumnScope.() -> Unit) {
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                if (isLast) return@drawBehind
                val x = MARKER_SIZE.toPx() / 2
                val gap = 4.dp.toPx()
                drawLine(
                    color = lineColor,
                    start = Offset(x, MARKER_SIZE.toPx() + gap),
                    end = Offset(x, size.height - gap),
                    strokeWidth = 2.dp.toPx(),
                )
            },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StepMarker(number, entry.status)
        Column(
            Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 4.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val pending = entry.status == StepStatus.PENDING
            Box(Modifier.heightIn(min = MARKER_SIZE), contentAlignment = Alignment.CenterStart) {
                Text(
                    stringResource(stepTitle(entry.step)),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (entry.status == StepStatus.CURRENT) FontWeight.Bold else FontWeight.Medium,
                    color = if (pending) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
            }
            details()
        }
    }
}

@Composable
private fun StepMarker(number: Int, status: StepStatus) {
    val colors = MaterialTheme.colorScheme
    val appColors = LocalAppColors.current
    val (container, content) = when (status) {
        StepStatus.DONE -> appColors.successContainer to appColors.onSuccessContainer
        StepStatus.CURRENT -> colors.primary to colors.onPrimary
        StepStatus.ATTENTION -> colors.tertiary to colors.onTertiary
        StepStatus.PENDING -> Color.Transparent to colors.onSurfaceVariant
    }
    val description = stringResource(
        when (status) {
            StepStatus.DONE -> R.string.step_status_done
            StepStatus.CURRENT -> R.string.step_status_current
            StepStatus.ATTENTION -> R.string.step_status_attention
            StepStatus.PENDING -> R.string.step_status_pending
        },
    )
    Box(
        Modifier
            .size(MARKER_SIZE)
            .clip(CircleShape)
            .background(container)
            .then(if (status == StepStatus.PENDING) Modifier.border(1.5.dp, colors.outline, CircleShape) else Modifier)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        when (status) {
            StepStatus.DONE -> CheckMark(content)
            StepStatus.ATTENTION -> Text("!", color = content, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            else -> Text("$number", color = content, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun CheckMark(color: Color) = Canvas(Modifier.size(14.dp)) {
    val path = Path().apply {
        moveTo(size.width * 0.12f, size.height * 0.55f)
        lineTo(size.width * 0.40f, size.height * 0.82f)
        lineTo(size.width * 0.90f, size.height * 0.22f)
    }
    drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

@Composable
private fun VerifyStep(verifying: Boolean, failureCause: String?, onRetry: () -> Unit) {
    when {
        verifying -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.verify_reading), style = MaterialTheme.typography.bodySmall)
        }
        failureCause != null -> {
            Text(
                text = stringResource(R.string.result_read_failed),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = failureCause,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            Button(onClick = onRetry) {
                Text(stringResource(R.string.action_retry_read))
            }
        }
        else -> Button(onClick = onRetry) {
            Text(stringResource(R.string.read_current))
        }
    }
}

private fun stepTitle(step: TimelineStep): Int = when (step) {
    TimelineStep.DEV_OPTIONS -> R.string.timeline_dev_options
    TimelineStep.WIFI -> R.string.timeline_wifi
    TimelineStep.NOTIFICATIONS -> R.string.timeline_notifications
    TimelineStep.PAIR -> R.string.timeline_pair
    TimelineStep.CONNECT -> R.string.timeline_connect
    TimelineStep.VERIFY -> R.string.timeline_verify
}

@Composable
private fun NotificationsStep(notifications: PairingNotifications, actions: TimelineActions) {
    val channelBlocked = notifications == PairingNotifications.CHANNEL_BLOCKED
    Text(
        stringResource(
            if (channelBlocked) R.string.timeline_notifications_channel_blocked else R.string.timeline_notifications_hint,
        ),
    )
    OutlinedButton(onClick = actions.onOpenNotificationSettings) {
        Text(stringResource(if (channelBlocked) R.string.auth_enable_pairing_channel else R.string.auth_allow_notifications))
    }
}

@Composable
private fun Hint(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun PairStep(pairing: PairingState, notifications: PairingNotifications, actions: TimelineActions) {
    val notificationsAllowed = notifications == PairingNotifications.USABLE
    Text(stringResource(R.string.auth_pair_steps))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
        is PairingState.Failed -> stringResource(
            R.string.pairing_failed,
            when (val cause = pairing.cause) {
                is PairingFailure.Known -> stringResource(cause.text)
                is PairingFailure.Raw -> cause.message
            },
        )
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
