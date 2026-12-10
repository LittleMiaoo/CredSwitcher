package io.github.littlemiaoo.passkeyswitch

import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.debug.FaultInjectingSettings
import io.github.littlemiaoo.passkeyswitch.debug.FaultInjector
import io.github.littlemiaoo.passkeyswitch.debug.FaultMode

object BuildVariantHooksImpl : BuildVariantHooks {
    override fun decorate(settings: PrivilegedSettings): PrivilegedSettings = FaultInjectingSettings(settings)

    override fun debugMenu(): List<DebugMenuItem> =
        FaultMode.entries.map { mode -> DebugMenuItem(mode.name) { FaultInjector.mode = mode } }
}
