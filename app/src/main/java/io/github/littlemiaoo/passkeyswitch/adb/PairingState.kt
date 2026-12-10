package io.github.littlemiaoo.passkeyswitch.adb

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface PairingState {
    data object Idle : PairingState
    data object Searching : PairingState
    data class AwaitingCode(val port: Int) : PairingState
    data object Pairing : PairingState
    data object Paired : PairingState
    data class Failed(val message: String) : PairingState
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
