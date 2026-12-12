package io.github.littlemiaoo.passkeyswitch

import io.github.littlemiaoo.passkeyswitch.core.PrivilegedSettings
import io.github.littlemiaoo.passkeyswitch.debug.FaultInjectingSettings
import io.github.littlemiaoo.passkeyswitch.debug.FaultInjector
import io.github.littlemiaoo.passkeyswitch.debug.FaultMode
import io.github.littlemiaoo.passkeyswitch.system.ProjectLinks
import io.github.littlemiaoo.passkeyswitch.system.ReleaseFields
import io.github.littlemiaoo.passkeyswitch.system.ReleaseResponse
import io.github.littlemiaoo.passkeyswitch.system.UpdateResult
import io.github.littlemiaoo.passkeyswitch.system.interpretReleaseResponse
import kotlinx.coroutines.delay

object BuildVariantHooksImpl : BuildVariantHooks {
    private var updateMode = DebugUpdate.NETWORK

    override fun decorate(settings: PrivilegedSettings): PrivilegedSettings = FaultInjectingSettings(settings)

    override fun debugMenu(): List<DebugMenuItem> =
        FaultMode.entries.map { mode ->
            val label = when (mode) {
                FaultMode.NONE -> R.string.debug_fault_none
                FaultMode.FAIL_NEXT_WRITE -> R.string.debug_fault_write
                FaultMode.DROP_BEFORE_READBACK -> R.string.debug_fault_drop
                FaultMode.KILL_BEFORE_READBACK -> R.string.debug_fault_kill
                FaultMode.KILL_BEFORE_AUTOFILL_WRITE -> R.string.debug_fault_autofill
            }
            DebugMenuItem(label) { FaultInjector.mode = mode }
        } + DebugUpdate.entries.map { mode -> DebugMenuItem(mode.label) { updateMode = mode } }

    override suspend fun checkForUpdate(check: suspend () -> UpdateResult): UpdateResult {
        val mode = updateMode
        if (mode == DebugUpdate.NETWORK) return check()
        delay(700)
        if (mode == DebugUpdate.OFFLINE) return UpdateResult.Offline
        return interpretReleaseResponse(BuildConfig.VERSION_NAME) {
            when (mode) {
                DebugUpdate.AVAILABLE -> release("v1.1")
                DebugUpdate.CURRENT -> release("v1.0.0")
                DebugUpdate.NOT_FOUND -> ReleaseResponse(404)
                DebugUpdate.RATE_LIMITED -> ReleaseResponse(429)
                DebugUpdate.HTTP_ERROR -> ReleaseResponse(403)
                DebugUpdate.INVALID_RESPONSE -> ReleaseResponse(200)
                DebugUpdate.INVALID_VERSION -> release("v1.1-beta")
                DebugUpdate.NETWORK, DebugUpdate.OFFLINE -> error("Expected a fixed response")
            }
        }
    }

    private fun release(tag: String) = ReleaseResponse(200, release = ReleaseFields(tag, "${ProjectLinks.releases}/tag/$tag"))
}

private enum class DebugUpdate(val label: Int) {
    NETWORK(R.string.debug_update_network),
    AVAILABLE(R.string.debug_update_available),
    CURRENT(R.string.debug_update_current),
    OFFLINE(R.string.debug_update_offline),
    NOT_FOUND(R.string.debug_update_not_found),
    RATE_LIMITED(R.string.debug_update_rate_limited),
    HTTP_ERROR(R.string.debug_update_http_error),
    INVALID_RESPONSE(R.string.debug_update_invalid_response),
    INVALID_VERSION(R.string.debug_update_invalid_version),
}
