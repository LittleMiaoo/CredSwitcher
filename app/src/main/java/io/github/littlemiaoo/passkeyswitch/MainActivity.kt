package io.github.littlemiaoo.passkeyswitch

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.littlemiaoo.passkeyswitch.adb.PairingService
import io.github.littlemiaoo.passkeyswitch.adb.PairingState
import io.github.littlemiaoo.passkeyswitch.adb.PairingStateHolder
import io.github.littlemiaoo.passkeyswitch.core.AuthInputs
import io.github.littlemiaoo.passkeyswitch.system.DeviceInfoReader
import io.github.littlemiaoo.passkeyswitch.system.FeedbackLinks
import io.github.littlemiaoo.passkeyswitch.system.SystemIntents
import io.github.littlemiaoo.passkeyswitch.ui.AuthGuide
import io.github.littlemiaoo.passkeyswitch.ui.AuthGuideActions
import io.github.littlemiaoo.passkeyswitch.ui.MainActions
import io.github.littlemiaoo.passkeyswitch.ui.MainScreen
import io.github.littlemiaoo.passkeyswitch.ui.MainViewModel
import io.github.littlemiaoo.passkeyswitch.ui.PairingNotifications
import io.github.littlemiaoo.passkeyswitch.ui.pairingNotifications
import io.github.littlemiaoo.passkeyswitch.ui.theme.PasskeySwitchTheme
import kotlinx.coroutines.launch
import java.time.ZoneId

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels {
        (application as PasskeySwitchApp).container.viewModelFactory
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PasskeySwitchTheme {
                val state by viewModel.state.collectAsStateWithLifecycle()
                val snackbar = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                var showFeedback by remember { mutableStateOf(false) }
                val copied = stringResource(R.string.diagnostics_copied)

                val authStep by viewModel.authStep.collectAsStateWithLifecycle()
                val pairing by PairingStateHolder.state.collectAsStateWithLifecycle()
                var notifications by remember { mutableStateOf(pairingNotificationState()) }
                val notificationPermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    // 没给通知权限也启动，引导会改用手动输入
                    notifications = pairingNotificationState()
                    PairingService.start(this)
                }

                // 用户可能刚装好管理器，或改了系统开关
                LifecycleResumeEffect(Unit) {
                    viewModel.refreshProviders()
                    notifications = pairingNotificationState()
                    viewModel.onAuthInputsChanged(collectAuthInputs())
                    onPauseOrDispose { }
                }
                LaunchedEffect(pairing) {
                    if (pairing == PairingState.Paired) {
                        viewModel.onPairingCompleted()
                        viewModel.onAuthInputsChanged(collectAuthInputs())
                    }
                }

                val hasFeedback = FeedbackLinks.COOLAPK_URL.isNotEmpty() || FeedbackLinks.GITHUB_ISSUES_URL.isNotEmpty()
                val hasCredentialSettings = remember {
                    SystemIntents.isCredentialSettingsAvailable(packageManager, packageName)
                }
                MainScreen(
                    state = state,
                    snackbar = snackbar,
                    debugMenu = remember { BuildVariantHooksImpl.debugMenu() },
                    guide = {
                        authStep?.let { step ->
                            AuthGuide(
                                step = step,
                                pairing = pairing,
                                busy = state.busy,
                                connectFailures = state.connectFailures,
                                notifications = notifications,
                                actions = AuthGuideActions(
                                    onOpenDeviceInfo = { open(SystemIntents.deviceInfoSettings()) },
                                    onOpenWifiSettings = { open(Intent(Settings.ACTION_WIFI_SETTINGS)) },
                                    onStartPairing = {
                                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    },
                                    onManualPair = viewModel::onManualPair,
                                    onOpenNotificationSettings = {
                                        val intent = if (notifications == PairingNotifications.CHANNEL_BLOCKED) {
                                            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                                .putExtra(Settings.EXTRA_CHANNEL_ID, PairingService.CHANNEL_ID)
                                        } else {
                                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        }
                                        open(intent.putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                                    },
                                    onOpenDeveloperSettings = {
                                        open(SystemIntents.developerSettings(highlightWirelessDebugging = true))
                                    },
                                    onRetry = viewModel::onAuthRetry,
                                    onManualConnectPort = viewModel::onManualConnectPort,
                                    onCancel = viewModel::onAuthCancelled,
                                ),
                            )
                        }
                    },
                    actions = MainActions(
                        onSelect = viewModel::select,
                        onSwitch = viewModel::onSwitchClicked,
                        onRestore = viewModel::onRestoreClicked,
                        onRecheck = viewModel::onRecheckClicked,
                        onReadCurrent = viewModel::onReadCurrentClicked,
                        onCopyDiagnostics = {
                            copyDiagnostics()
                            scope.launch { snackbar.showSnackbar(copied) }
                        },
                        onFeedback = if (hasFeedback) ({ showFeedback = true }) else null,
                        onOpenCredentialSettings = if (hasCredentialSettings) {
                            { open(SystemIntents.credentialProviderSettings(packageName)) }
                        } else {
                            null
                        },
                        onOpenAutofillSettings = { open(SystemIntents.autofillSettings(packageName)) },
                        onOpenDeveloperSettings = { open(SystemIntents.developerSettings(highlightWirelessDebugging = true)) },
                    ),
                )

                if (showFeedback) {
                    AlertDialog(
                        onDismissRequest = { showFeedback = false },
                        title = { Text(stringResource(R.string.action_feedback)) },
                        text = { Text(stringResource(R.string.feedback_hint)) },
                        confirmButton = {
                            if (FeedbackLinks.COOLAPK_URL.isNotEmpty()) {
                                TextButton(onClick = { openUrl(FeedbackLinks.COOLAPK_URL); showFeedback = false }) {
                                    Text(stringResource(R.string.feedback_coolapk))
                                }
                            }
                        },
                        dismissButton = {
                            if (FeedbackLinks.GITHUB_ISSUES_URL.isNotEmpty()) {
                                TextButton(onClick = { openUrl(FeedbackLinks.GITHUB_ISSUES_URL); showFeedback = false }) {
                                    Text(stringResource(R.string.feedback_github))
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    private fun pairingNotificationState(): PairingNotifications {
        val manager = getSystemService(NotificationManager::class.java)
        return pairingNotifications(
            permissionGranted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
            appNotificationsEnabled = manager.areNotificationsEnabled(),
            channelImportance = manager.getNotificationChannel(PairingService.CHANNEL_ID)?.importance,
        )
    }

    private fun collectAuthInputs(): AuthInputs {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val wifi = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        return AuthInputs(
            devOptionsEnabled = SystemIntents.isDeveloperOptionsEnabled(this),
            wifiConnected = wifi,
            paired = PairingStateHolder.isPaired(this),
            lastOpen = viewModel.lastOpen,
        )
    }

    // 只复制到剪贴板，不上传
    private fun copyDiagnostics() {
        val text = viewModel.diagnosticsText(DeviceInfoReader.read(), ZoneId.systemDefault())
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(getString(R.string.action_copy_diagnostics), text))
    }

    private fun openUrl(url: String) = open(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // 有的系统没有对应的设置页
        }
    }
}
