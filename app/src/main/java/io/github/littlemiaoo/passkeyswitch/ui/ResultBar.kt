package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import io.github.littlemiaoo.passkeyswitch.ui.theme.LocalAppColors

/** 只报告设置是否已核对，不声称通行密钥或密码填充一定可用。 */
@Composable
fun ResultBar(state: MainUiState, names: SettingNames, actions: SwitchActions, modifier: Modifier = Modifier) {
    val result = state.result ?: return
    val colors = MaterialTheme.colorScheme
    val appColors = LocalAppColors.current
    val (container, contentColor) = when (result) {
        is OperationResult.Verified -> appColors.successContainer to appColors.onSuccessContainer
        is OperationResult.Failed, is OperationResult.Unverifiable, is OperationResult.Mismatch ->
            colors.errorContainer.copy(alpha = 0.72f) to colors.onErrorContainer
        else -> colors.surfaceContainerHigh to colors.onSurface
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = container,
        contentColor = contentColor,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (result) {
                is OperationResult.Verified -> when (result.kind) {
                    ChangeKind.PASSKEY, ChangeKind.AUTOFILL, ChangeKind.UNIFY -> LineWithAction(
                        icon = R.drawable.ic_check,
                        text = stringResource(R.string.result_change_verified),
                        action = if (undoOnResultBar(state)) stringResource(R.string.action_undo) else null,
                        enabled = canUseExisting(state),
                        onAction = actions.onUndo,
                    )
                    ChangeKind.UNDO -> LineWithIcon(R.drawable.ic_check, stringResource(R.string.result_undo_verified))
                    ChangeKind.RESTORE -> LineWithIcon(R.drawable.ic_check, stringResource(R.string.result_restore_verified))
                    ChangeKind.REVERT -> LineWithIcon(R.drawable.ic_check, stringResource(R.string.result_revert_verified))
                }

                is OperationResult.Failed -> FailedContent(state.resultAction, result, names)

                is OperationResult.Unverifiable -> {
                    TitleWithIcon(R.drawable.ic_error, R.string.result_unverifiable)
                    Text(stringResource(R.string.recheck_hint))
                    FilledTonalButton(onClick = actions.onRecheck, enabled = !state.busy) {
                        Text(stringResource(R.string.action_recheck))
                    }
                    Text(stringResource(R.string.failure_feedback_hint), style = MaterialTheme.typography.bodySmall)
                }

                is OperationResult.Mismatch -> MismatchContent(result, names, state.busy, actions)

                is OperationResult.NoChange -> LineWithIcon(R.drawable.ic_info, stringResource(R.string.result_no_change))
                OperationResult.AlreadyRestored -> LineWithIcon(R.drawable.ic_info, stringResource(R.string.result_already_restored))
                OperationResult.NothingToCheck -> LineWithIcon(R.drawable.ic_info, stringResource(R.string.result_nothing_to_check))
                OperationResult.NothingToUndo -> LineWithIcon(R.drawable.ic_info, stringResource(R.string.result_nothing_to_undo))
                is OperationResult.ChangedElsewhere -> LineWithIcon(R.drawable.ic_info, stringResource(R.string.result_changed_elsewhere))
                is OperationResult.PrimaryWouldBreak -> LineWithIcon(
                    R.drawable.ic_info,
                    stringResource(
                        if (state.resultAction == UserAction.UNDO) {
                            R.string.result_undo_breaks_primary
                        } else {
                            R.string.result_primary_changed
                        },
                    ),
                )
                // 正常由页面顶部的提示显示，不会落到这里
                is OperationResult.AdbSecurityOff -> LineWithIcon(R.drawable.ic_info, stringResource(R.string.adb_security_off))
                OperationResult.TargetUnavailable -> LineWithIcon(R.drawable.ic_info, stringResource(R.string.target_unavailable))
                OperationResult.NoBackup -> LineWithIcon(R.drawable.ic_info, stringResource(R.string.no_backup))
                // 正常由确认框显示，不会落到这里
                is OperationResult.ConfirmRestore -> LineWithIcon(R.drawable.ic_info, stringResource(R.string.result_confirm_restore))
                OperationResult.NotConnected -> LineWithAction(
                    icon = R.drawable.ic_info,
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
fun AdbSecurityBanner(onOpenDeveloperOptions: () -> Unit, modifier: Modifier = Modifier) {
    val appColors = LocalAppColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = appColors.warningContainer,
        contentColor = appColors.onWarningContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            IconBlock(
                icon = R.drawable.ic_info,
                size = 32.dp,
                iconSize = 18.dp,
                containerColor = appColors.onWarningContainer.copy(alpha = 0.12f),
                contentColor = appColors.onWarningContainer,
            )
            Text(
                text = stringResource(R.string.adb_security_off),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            FilledTonalButton(
                onClick = onOpenDeveloperOptions,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = appColors.onWarningContainer.copy(alpha = 0.14f),
                    contentColor = appColors.onWarningContainer,
                ),
            ) {
                Text(stringResource(R.string.auth_go_enable))
            }
        }
    }
}

@Composable
private fun LineWithIcon(icon: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconBlock(
            icon = icon,
            size = 32.dp,
            iconSize = 18.dp,
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
            contentColor = androidx.compose.material3.LocalContentColor.current,
        )
        Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun LineWithAction(icon: Int, text: String, action: String?, enabled: Boolean, onAction: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconBlock(
            icon = icon,
            size = 32.dp,
            iconSize = 18.dp,
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
            contentColor = androidx.compose.material3.LocalContentColor.current,
        )
        Text(
            text,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        if (action != null) TextButton(onClick = onAction, enabled = enabled) { Text(action) }
    }
}

@Composable
private fun FailedContent(action: UserAction?, result: OperationResult.Failed, names: SettingNames) {
    TitleWithIcon(R.drawable.ic_error, failedTitle(action))
    Text(result.cause.localizedText(), style = MaterialTheme.typography.bodySmall)
    when (val rollback = result.rollback) {
        RollbackResult.NotNeeded -> Unit
        RollbackResult.Succeeded -> Text(stringResource(R.string.rollback_succeeded))
        is RollbackResult.Failed -> Text(stringResource(R.string.rollback_failed, shortDiagnostic(rollback.cause)))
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
    TitleWithIcon(R.drawable.ic_error, title)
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
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(R.string.mismatch_col_before, R.string.mismatch_col_wanted, R.string.mismatch_col_actual).forEach {
                    Text(
                        stringResource(it),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            conflict.record.changes.forEach { change ->
                val actual = conflict.actual[change.key]
                val emphasized = !change.metBy(actual)
                val (wanted, shown) = sideBySideNames(names, change.key, change.after, actual, emphasized)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        keyLabel(change.key),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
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
private fun TitleWithIcon(icon: Int, id: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconBlock(
            icon = icon,
            size = 32.dp,
            iconSize = 18.dp,
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
            contentColor = androidx.compose.material3.LocalContentColor.current,
        )
        Text(
            stringResource(id),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
