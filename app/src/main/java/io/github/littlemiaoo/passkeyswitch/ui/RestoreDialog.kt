package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.DiffRow
import io.github.littlemiaoo.passkeyswitch.core.RestorePreview
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 防连点：预览出现或更换后短暂忽略「恢复」，点过一次也立即上锁，避免第二下点击确认了用户还没看到的新预览。 */
@Composable
fun RestoreDialog(
    preview: RestorePreview,
    changed: Boolean,
    busy: Boolean,
    names: SettingNames,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 贯穿确认框整个生命周期的同一个状态对象，点击处理读到的总是最新值，不受重组时机影响
    val shown = preview to changed
    var armedFor by remember { mutableStateOf<Pair<RestorePreview, Boolean>?>(null) }
    LaunchedEffect(shown, busy, armedFor) {
        if (!busy && armedFor != shown) {
            delay(CONFIRM_ARM_DELAY_MS)
            armedFor = shown
        }
    }
    val time = remember(preview.backupAtMillis) {
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .format(Instant.ofEpochMilli(preview.backupAtMillis).atZone(ZoneId.systemDefault()))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.entry_restore)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (changed) {
                    Text(
                        stringResource(R.string.restore_changed_hint),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    stringResource(R.string.restore_backup_time, time),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                preview.rows.forEach { RestoreRow(it, names) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (armedFor == shown) {
                        armedFor = null
                        onConfirm()
                    }
                },
                enabled = !busy,
            ) {
                Text(stringResource(R.string.action_restore_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun RestoreRow(row: DiffRow, names: SettingNames) {
    val (current, target) = sideBySideNames(names, row.key, row.current, row.target, row.changes)
    val bg = if (row.changes) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = bg,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                keyLabel(row.key),
                style = MaterialTheme.typography.labelLarge,
                color = if (row.changes) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (row.changes) {
                Text(
                    stringResource(R.string.restore_value_change, current, target),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(current, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false))
                    Tag(stringResource(R.string.restore_unchanged))
                }
            }
        }
    }
}

private const val CONFIRM_ARM_DELAY_MS = 600L
