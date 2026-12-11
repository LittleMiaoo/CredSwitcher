package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.ChangeKind
import io.github.littlemiaoo.passkeyswitch.core.Conflict
import io.github.littlemiaoo.passkeyswitch.core.OperationResult
import io.github.littlemiaoo.passkeyswitch.core.RollbackResult
import io.github.littlemiaoo.passkeyswitch.core.get
import io.github.littlemiaoo.passkeyswitch.core.metBy

/** 只报告设置是否已核对，不声称通行密钥或密码填充一定可用。 */
@Composable
fun ResultBar(state: MainUiState, names: SettingNames, actions: SwitchActions, modifier: Modifier = Modifier) {
    val result = state.result ?: return
    val colors = MaterialTheme.colorScheme
    val container = when (result) {
        is OperationResult.Verified -> colors.primaryContainer
        is OperationResult.Failed, is OperationResult.Unverifiable, is OperationResult.Mismatch -> colors.errorContainer
        else -> colors.surfaceContainerHigh
    }
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = container)) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (result) {
                is OperationResult.Verified -> when (result.kind) {
                    ChangeKind.PASSKEY, ChangeKind.AUTOFILL, ChangeKind.UNIFY -> LineWithAction(
                        text = stringResource(R.string.result_change_verified),
                        action = if (undoOnResultBar(state)) stringResource(R.string.action_undo) else null,
                        enabled = canUseExisting(state),
                        onAction = actions.onUndo,
                    )
                    ChangeKind.UNDO -> Text(stringResource(R.string.result_undo_verified))
                    ChangeKind.RESTORE -> Text(stringResource(R.string.result_restore_verified))
                    ChangeKind.REVERT -> Text(stringResource(R.string.result_revert_verified))
                }

                is OperationResult.Failed -> FailedContent(state.resultAction, result, names)

                is OperationResult.Unverifiable -> {
                    Title(R.string.result_unverifiable)
                    Text(stringResource(R.string.recheck_hint))
                    FilledTonalButton(onClick = actions.onRecheck, enabled = !state.busy) {
                        Text(stringResource(R.string.action_recheck))
                    }
                    Text(stringResource(R.string.failure_feedback_hint), style = MaterialTheme.typography.bodySmall)
                }

                is OperationResult.Mismatch -> MismatchContent(result, names, state.busy, actions)

                is OperationResult.NoChange -> Text(stringResource(R.string.result_no_change))
                OperationResult.AlreadyRestored -> Text(stringResource(R.string.result_already_restored))
                OperationResult.NothingToCheck -> Text(stringResource(R.string.result_nothing_to_check))
                OperationResult.NothingToUndo -> Text(stringResource(R.string.result_nothing_to_undo))
                is OperationResult.ChangedElsewhere -> Text(stringResource(R.string.result_changed_elsewhere))
                is OperationResult.PrimaryWouldBreak -> Text(
                    stringResource(
                        if (state.resultAction == UserAction.UNDO) {
                            R.string.result_undo_breaks_primary
                        } else {
                            R.string.result_primary_changed
                        },
                    ),
                )
                OperationResult.TargetUnavailable -> Text(stringResource(R.string.target_unavailable))
                OperationResult.NoBackup -> Text(stringResource(R.string.no_backup))
                // 正常由确认框显示，不会落到这里
                is OperationResult.ConfirmRestore -> Text(stringResource(R.string.result_confirm_restore))
                OperationResult.NotConnected -> LineWithAction(
                    text = stringResource(R.string.connect_first),
                    action = stringResource(R.string.action_go_connect),
                    enabled = true,
                    onAction = actions.onGoConnect,
                )
            }
        }
    }
}

@Composable
private fun LineWithAction(text: String, action: String?, enabled: Boolean, onAction: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction, enabled = enabled) { Text(action) }
    }
}

@Composable
private fun FailedContent(action: UserAction?, result: OperationResult.Failed, names: SettingNames) {
    Title(failedTitle(action))
    Text(result.cause, style = MaterialTheme.typography.bodySmall)
    when (val rollback = result.rollback) {
        RollbackResult.NotNeeded -> Unit
        RollbackResult.Succeeded -> Text(stringResource(R.string.rollback_succeeded))
        is RollbackResult.Failed -> Text(stringResource(R.string.rollback_failed, rollback.cause))
        is RollbackResult.NotConfirmed -> {
            val actual = rollback.actual
            if (actual == null) {
                Text(stringResource(R.string.rollback_unreadable))
            } else {
                Text(
                    stringResource(
                        R.string.rollback_mismatch,
                        names.enabled(actual.enabled),
                        names.primary(actual.primary),
                        names.autofill(actual.autofill),
                    ),
                )
            }
        }
    }
    Text(stringResource(R.string.failure_feedback_hint), style = MaterialTheme.typography.bodySmall)
}

// 重新核对失败时不知道核对的是哪种记录，只说核对失败
private fun failedTitle(action: UserAction?): Int = when (action) {
    UserAction.READ -> R.string.result_read_failed
    UserAction.UNDO -> R.string.result_undo_failed
    UserAction.RESTORE -> R.string.result_restore_failed
    UserAction.REVERT -> R.string.result_revert_failed
    UserAction.ACCEPT -> R.string.result_accept_failed
    UserAction.RECHECK -> R.string.result_recheck_failed
    UserAction.PASSKEY, UserAction.AUTOFILL, UserAction.UNIFY, null -> R.string.result_switch_failed
}

@Composable
private fun MismatchContent(result: OperationResult.Mismatch, names: SettingNames, busy: Boolean, actions: SwitchActions) {
    val title = when {
        result.changedSinceShown -> R.string.mismatch_changed_since_shown
        result.blockedNewChange -> R.string.mismatch_blocked
        else -> R.string.mismatch_unverified
    }
    Text(stringResource(title), fontWeight = FontWeight.SemiBold)
    MismatchTable(result.conflict, names)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (result.conflict.record.canRevert) {
            val revertLabel = if (result.conflict.record.kind == ChangeKind.REVERT) {
                R.string.action_retry_revert
            } else {
                R.string.action_revert_pending
            }
            FilledTonalButton(onClick = actions.onRevertPending, enabled = !busy) {
                Text(stringResource(revertLabel))
            }
            OutlinedButton(onClick = actions.onAcceptPending, enabled = !busy) {
                Text(stringResource(R.string.action_accept_current))
            }
        } else {
            // 没有操作前的值，不能撤回
            FilledTonalButton(onClick = actions.onAcceptPending, enabled = !busy) {
                Text(stringResource(R.string.action_accept_current))
            }
            OutlinedButton(onClick = actions.onRedoRestore, enabled = !busy) {
                Text(stringResource(R.string.action_redo_restore))
            }
        }
    }
}

// 恢复时不动的行不列旧值，免得用户以为恢复后会变回它
@Composable
private fun MismatchTable(conflict: Conflict, names: SettingNames) {
    val unknown = stringResource(R.string.value_unknown)
    val notInScope = stringResource(R.string.mismatch_not_in_scope)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(R.string.mismatch_col_before, R.string.mismatch_col_wanted, R.string.mismatch_col_actual).forEach {
                Text(stringResource(it), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
            }
        }
        conflict.record.changes.forEach { change ->
            val actual = conflict.actual[change.key]
            val emphasized = !change.metBy(actual)
            val (wanted, shown) = sideBySideNames(names, change.key, change.after, actual, emphasized)
            Column {
                Text(keyLabel(change.key), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Cell(
                        if (inRevertScope(conflict.record, change)) {
                            change.before?.let { names.of(change.key, it) } ?: unknown
                        } else {
                            notInScope
                        },
                    )
                    Cell(wanted)
                    Cell(shown, emphasized = emphasized)
                }
            }
        }
    }
}

@Composable
private fun RowScope.Cell(text: String, emphasized: Boolean = false) {
    Text(
        text,
        Modifier.weight(1f),
        style = MaterialTheme.typography.bodySmall,
        fontWeight = if (emphasized) FontWeight.Bold else null,
    )
}

@Composable
private fun Title(id: Int) = Text(stringResource(id), style = MaterialTheme.typography.titleMedium)
