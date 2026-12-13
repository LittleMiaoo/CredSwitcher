package io.github.littlemiaoo.passkeyswitch.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.FailureCause

/** 只返回简短原因，完整内容在诊断信息里。 */
@Composable
fun FailureCause.localizedText(): String = when (this) {
    is FailureCause.Raw -> shortDiagnostic(diagnostic)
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

private const val MAX_DIAGNOSTIC_LENGTH = 200

// 匹配堆栈帧和 "... 3 more"
private val STACK_LINE = Regex("""at \S+\(.*|\.\.\. \d+ more""")

/** 保留前两行：settings 命令报错时，第二行才是原因。 */
internal fun shortDiagnostic(text: String): String {
    val short = text.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !STACK_LINE.matches(it) }
        .take(2)
        .joinToString(" ")
    return if (short.length <= MAX_DIAGNOSTIC_LENGTH) short else short.take(MAX_DIAGNOSTIC_LENGTH) + "…"
}
