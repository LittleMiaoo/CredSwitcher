package io.github.littlemiaoo.passkeyswitch

import androidx.annotation.StringRes
import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.system.UpdateResult

/** release 原样返回，debug 用来接入故障注入。 */
interface BuildVariantHooks {
    fun decorate(settings: PrivilegedSettings): PrivilegedSettings

    /** release 返回空列表。 */
    fun debugMenu(): List<DebugMenuItem> = emptyList()

    suspend fun checkForUpdate(check: suspend () -> UpdateResult): UpdateResult = check()
}

class DebugMenuItem(@StringRes val label: Int, val onClick: () -> Unit)
