package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.FailureCause

@Composable
fun FailureCause.localizedText(): String = when (this) {
    is FailureCause.Raw -> diagnostic
    is FailureCause.WriteDenied -> stringResource(R.string.failure_write_denied)
    is FailureCause.Message -> stringResource(
        when (this) {
            FailureCause.Message.SETTLE_NOT_PERSISTED -> R.string.failure_settle_storage
            FailureCause.Message.CANNOT_REVERT -> R.string.failure_cannot_revert
            FailureCause.Message.RECORD_NOT_PERSISTED -> R.string.failure_record_storage
            FailureCause.Message.ACCEPT_NOT_PERSISTED -> R.string.failure_accept_storage
        },
    )
}
