package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.ChannelKind
import io.github.littlemiaoo.passkeyswitch.core.OperationResult
import io.github.littlemiaoo.passkeyswitch.core.RollbackResult
import io.github.littlemiaoo.passkeyswitch.core.SettingValue
import io.github.littlemiaoo.passkeyswitch.core.UnverifiableReason
import io.github.littlemiaoo.passkeyswitch.core.tokens

/** 只报告设置是否已核对，不声称通行密钥一定可用。 */
@Composable
fun ResultCard(
    state: MainUiState,
    nameOf: (String?) -> String,
    onRecheck: () -> Unit,
    onOpenAutofillSettings: () -> Unit,
    onOpenDeveloperSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val result = state.result ?: return
    val ok = result is OperationResult.Verified
    val colors = when {
        ok -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        result is OperationResult.Failed || result is OperationResult.Unverifiable ->
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        else -> CardDefaults.cardColors()
    }
    Card(modifier.fillMaxWidth(), colors = colors) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (result) {
                is OperationResult.Verified -> {
                    Title(if (state.resultIsRestore) R.string.result_restore_verified else R.string.result_switch_verified)
                    if (!state.resultIsRestore && state.resultTarget != null) {
                        Text(stringResource(R.string.try_it_hint, nameOf(state.resultTarget.flatten())))
                        Text(stringResource(R.string.association_note), style = MaterialTheme.typography.bodySmall)
                        state.autofillNoticeLabel?.let { label ->
                            Text(stringResource(R.string.autofill_notice, label))
                            FilledTonalButton(onClick = onOpenAutofillSettings) {
                                Text(stringResource(R.string.action_open_system_settings))
                            }
                        }
                    }
                    if (state.lastChannel == ChannelKind.WIRELESS_DEBUGGING) {
                        Text(stringResource(R.string.cleanup_hint))
                        FilledTonalButton(onClick = onOpenDeveloperSettings) {
                            Text(stringResource(R.string.action_go_close))
                        }
                    }
                }

                is OperationResult.Failed -> {
                    Title(
                        when {
                            state.lastAction == UserAction.READ -> R.string.result_read_failed
                            state.resultIsRestore -> R.string.result_restore_failed
                            else -> R.string.result_switch_failed
                        },
                    )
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
                                        nameOf((actual.primary as? SettingValue.Present)?.raw),
                                        actual.enabled.tokens().joinToString("、") { nameOf(it) }.ifEmpty { nameOf(null) },
                                    ),
                                )
                            }
                        }
                    }
                    Text(stringResource(R.string.failure_feedback_hint))
                }

                is OperationResult.Unverifiable -> {
                    Title(R.string.result_unverifiable)
                    val actual = result.actual
                    if (result.reason == UnverifiableReason.CONNECTION_LOST || actual == null) {
                        Text(stringResource(R.string.recheck_hint))
                    } else {
                        Text(
                            stringResource(
                                R.string.mismatch_actual,
                                nameOf((actual.primary as? SettingValue.Present)?.raw),
                                actual.enabled.tokens().joinToString("、") { nameOf(it) }.ifEmpty { nameOf(null) },
                            ),
                        )
                    }
                    FilledTonalButton(onClick = onRecheck, enabled = !state.busy) {
                        Text(stringResource(R.string.action_recheck))
                    }
                    Text(stringResource(R.string.failure_feedback_hint))
                }

                OperationResult.NoBackup -> Text(stringResource(R.string.no_backup))
                OperationResult.TargetUnavailable -> Text(stringResource(R.string.target_unavailable))
                OperationResult.NothingToCheck -> Text(stringResource(R.string.result_nothing_to_check))
            }
        }
    }
}

@Composable
private fun Title(id: Int) = Text(stringResource(id), style = MaterialTheme.typography.titleMedium)
