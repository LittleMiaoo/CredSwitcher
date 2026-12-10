package io.github.littlemiaoo.passkeyswitch

import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings

object BuildVariantHooksImpl : BuildVariantHooks {
    override fun decorate(settings: PrivilegedSettings): PrivilegedSettings = settings
}
