package io.github.littlemiaoo.passkeyswitch.adb

import android.content.Context
import androidx.annotation.StringRes
import io.github.littlemiaoo.passkeyswitch.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface PairingState {
    data object Idle : PairingState
    data object Searching : PairingState
    data class AwaitingCode(val port: Int) : PairingState
    data object Pairing : PairingState
    data object Paired : PairingState
    data class Failed(val cause: PairingFailure) : PairingState
}

/** 固定原因只存标识，显示时再按当前语言取文案；底层错误保留原文。 */
sealed interface PairingFailure {
    enum class Known(@StringRes val text: Int) : PairingFailure {
        TIMED_OUT(R.string.pairing_timeout),
        RESTART_NEEDED(R.string.pairing_restart_needed),
    }

    data class Raw(val message: String) : PairingFailure
}

/** 配对进度只在进程内，"是否配对过"会持久化。 */
object PairingStateHolder {
    private const val PREFS = "adb"
    private const val KEY_PAIRED = "paired"

    private val mutableState = MutableStateFlow<PairingState>(PairingState.Idle)
    val state: StateFlow<PairingState> = mutableState

    internal fun update(state: PairingState) {
        mutableState.value = state
    }

    fun isPaired(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PAIRED, false)

    fun markPaired(context: Context, paired: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PAIRED, paired).commit()
    }
}
