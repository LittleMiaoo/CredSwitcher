package io.github.littlemiaoo.passkeyswitch

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.littlemiaoo.passkeyswitch.adb.AdbChannelOpener
import io.github.littlemiaoo.passkeyswitch.adb.PairingService
import io.github.littlemiaoo.passkeyswitch.adb.PairingStateHolder
import io.github.littlemiaoo.passkeyswitch.channel.CompositeChannelOpener
import io.github.littlemiaoo.passkeyswitch.core.DiagnosticsLog
import io.github.littlemiaoo.passkeyswitch.shizuku.ShizukuAvailability
import io.github.littlemiaoo.passkeyswitch.shizuku.ShizukuChannelOpener
import io.github.littlemiaoo.passkeyswitch.core.ConfirmedStateStore
import io.github.littlemiaoo.passkeyswitch.core.ThemePreferences
import io.github.littlemiaoo.passkeyswitch.core.hasAdbSecuritySwitch
import io.github.littlemiaoo.passkeyswitch.system.PrefsKeyValueFile
import io.github.littlemiaoo.passkeyswitch.system.ProviderRepository
import io.github.littlemiaoo.passkeyswitch.system.ReleaseCheck
import io.github.littlemiaoo.passkeyswitch.ui.MainViewModel

class PasskeySwitchApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val log = DiagnosticsLog(System::currentTimeMillis)

    // 整个进程只能有这一个实例
    private val store = ConfirmedStateStore(PrefsKeyValueFile(appContext))
    private val themePreferences = ThemePreferences(PrefsKeyValueFile(appContext, "appearance"))
    private val releaseCheck = ReleaseCheck(BuildConfig.VERSION_NAME)

    val viewModelFactory: ViewModelProvider.Factory = viewModelFactory {
        initializer {
            MainViewModel(
                providers = ProviderRepository(appContext),
                channels = CompositeChannelOpener(AdbChannelOpener(appContext), ShizukuChannelOpener()),
                store = store,
                log = log,
                shizukuState = ShizukuAvailability::state,
                shizukuInstalled = { ShizukuAvailability.isInstalled(appContext) },
                isPaired = { PairingStateHolder.isPaired(appContext) },
                clock = System::currentTimeMillis,
                hooks = BuildVariantHooksImpl,
                themePreferences = themePreferences,
                checkForUpdate = { BuildVariantHooksImpl.checkForUpdate(releaseCheck::check) },
                checkAdbSecurity = hasAdbSecuritySwitch(Build.MANUFACTURER) { name ->
                    runCatching { Class.forName(name) }.isSuccess
                },
                startPairing = { port, code -> PairingService.start(appContext, port, code) },
                stopPairing = { PairingService.stop(appContext) },
            )
        }
    }
}
