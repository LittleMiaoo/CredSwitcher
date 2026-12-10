package io.github.littlemiaoo.passkeyswitch

import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings

/** release 原样返回，debug 用来接入故障注入。 */
interface BuildVariantHooks {
    fun decorate(settings: PrivilegedSettings): PrivilegedSettings

    /** release 返回空列表。 */
    fun debugMenu(): List<DebugMenuItem> = emptyList()
}

class DebugMenuItem(val label: String, val onClick: () -> Unit)
