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
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import io.github.littlemiaoo.passkeyswitch.core.ChannelKind
import io.github.littlemiaoo.passkeyswitch.core.WirelessInputs
import io.github.littlemiaoo.passkeyswitch.core.isXiaomiFamily
import io.github.littlemiaoo.passkeyswitch.shizuku.ShizukuAvailability
import io.github.littlemiaoo.passkeyswitch.system.DeviceInfoReader
import io.github.littlemiaoo.passkeyswitch.system.FeedbackLinks
import io.github.littlemiaoo.passkeyswitch.system.SystemIntents
import io.github.littlemiaoo.passkeyswitch.ui.ConnectActions
import io.github.littlemiaoo.passkeyswitch.ui.ConnectPage
import io.github.littlemiaoo.passkeyswitch.ui.MainActions
import io.github.littlemiaoo.passkeyswitch.ui.MainScreen
import io.github.littlemiaoo.passkeyswitch.ui.MainViewModel
import io.github.littlemiaoo.passkeyswitch.ui.Notice
import io.github.littlemiaoo.passkeyswitch.ui.PairingNotifications
import io.github.littlemiaoo.passkeyswitch.ui.SwitchActions
import io.github.littlemiaoo.passkeyswitch.ui.SwitchPage
import io.github.littlemiaoo.passkeyswitch.ui.Tab
import io.github.littlemiaoo.passkeyswitch.ui.TimelineActions
import io.github.littlemiaoo.passkeyswitch.ui.pairingNotifications
import io.github.littlemiaoo.passkeyswitch.ui.theme.PasskeySwitchTheme
import kotlinx.coroutines.launch
import java.time.ZoneId

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels {
        (application as PasskeySwitchApp).container.viewModelFactory
    }

    private var stopWatchingShizuku: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // binder 在进程启动后才异步送达，到达或断开时都要重新读状态
        stopWatchingShizuku = ShizukuAvailability.watch { viewModel.onShizukuChanged() }
        setContent {
            PasskeySwitchTheme {
                val state by viewModel.state.collectAsStateWithLifecycle()
                val snackbar = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                var showFeedback by remember { mutableStateOf(false) }
                val copied = stringResource(R.string.diagnostics_copied)
                val refreshFailed = stringResource(R.string.notice_refresh_failed)
                val connectFirst = stringResource(R.string.notice_connect_first)
                val revertBreaksPrimary = stringResource(R.string.notice_revert_breaks_primary)
                val goConnect = stringResource(R.string.action_go_connect)
                // 挂起之后不能再读 state，提示可能已经换了
                val notice = state.notice
                LaunchedEffect(notice) {
                    if (notice == null) return@LaunchedEffect
                    // showSnackbar 挂起到提示消失；消失后再清掉，同一条提示才能再次出现
                    when (notice) {
                        Notice.REFRESH_FAILED -> snackbar.showSnackbar(refreshFailed)
                        Notice.REVERT_BREAKS_PRIMARY -> snackbar.showSnackbar(revertBreaksPrimary)
                        Notice.CONNECT_FIRST -> {
                            // 带按钮的提示默认一直显示，会挡住之后的提示，所以限时
                            val result = snackbar.showSnackbar(
                                connectFirst,
                                actionLabel = goConnect,
                                duration = SnackbarDuration.Long,
                            )
                            if (result == SnackbarResult.ActionPerformed) viewModel.selectTab(Tab.CONNECT)
                        }
                    }
                    viewModel.onNoticeShown()
                }

                val pairing by PairingStateHolder.state.collectAsStateWithLifecycle()
                var notifications by remember { mutableStateOf(pairingNotificationState()) }
                val notificationPermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    // 没给通知权限也启动，配对步骤会改用手动输入
                    notifications = pairingNotificationState()
                    viewModel.onWirelessInputsChanged(collectWirelessInputs())
                    PairingService.start(this)
                }

                // 用户可能刚装好管理器、授权了 Shizuku，或改了系统开关
                LifecycleResumeEffect(Unit) {
                    viewModel.refreshProviders()
                    viewModel.onShizukuChanged()
                    notifications = pairingNotificationState()
                    viewModel.onWirelessInputsChanged(collectWirelessInputs())
                    onPauseOrDispose { }
                }
                LaunchedEffect(pairing) {
                    if (pairing == PairingState.Paired) {
                        viewModel.onPairingCompleted()
                        viewModel.onWirelessInputsChanged(collectWirelessInputs())
                    }
                }

                val hasFeedback = FeedbackLinks.COOLAPK_URL.isNotEmpty() || FeedbackLinks.GITHUB_ISSUES_URL.isNotEmpty()
                val hasCredentialSettings = remember {
                    SystemIntents.isCredentialSettingsAvailable(packageManager, packageName)
                }
                val showXiaomiTip = remember { isXiaomiFamily(Build.MANUFACTURER) }
                val openDeveloperSettings = { open(SystemIntents.developerSettings(highlightWirelessDebugging = true)) }
                MainScreen(
                    state = state,
                    snackbar = snackbar,
                    debugMenu = remember { BuildVariantHooksImpl.debugMenu() },
                    actions = MainActions(
                        onSelectTab = viewModel::selectTab,
                        onRefresh = viewModel::onReadCurrentClicked,
                        onCopyDiagnostics = {
                            copyDiagnostics()
                            scope.launch { snackbar.showSnackbar(copied) }
                        },
                        onFeedback = if (hasFeedback) ({ showFeedback = true }) else null,
                    ),
                    connectPage = { modifier ->
                        ConnectPage(
                            state = state,
                            pairing = pairing,
                            notifications = notifications,
                            showXiaomiTip = showXiaomiTip,
                            modifier = modifier,
                            actions = ConnectActions(
                                onConnect = viewModel::onConnectClicked,
                                onCancelConnect = viewModel::onCancelConnect,
                                onDisconnect = viewModel::onDisconnectClicked,
                                onGoSwitch = { viewModel.selectTab(Tab.SWITCH) },
                                onOpenDeveloperSettings = openDeveloperSettings,
                                onRetryRead = viewModel::onReadCurrentClicked,
                                timeline = TimelineActions(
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
                                    onOpenDeveloperSettings = openDeveloperSettings,
                                    onContinue = { viewModel.onConnectClicked(ChannelKind.WIRELESS_DEBUGGING) },
                                    onManualConnectPort = viewModel::onManualConnectPort,
                                    onRetryVerify = viewModel::onReadCurrentClicked,
                                    onCancel = viewModel::onGuideCancelled,
                                ),
                            ),
                        )
                    },
                    switchPage = { modifier ->
                        SwitchPage(
                            state = state,
                            modifier = modifier,
                            actions = SwitchActions(
                                onPasskeyChosen = viewModel::onPasskeyChosen,
                                onPasskeyNoneChosen = viewModel::onPasskeyNoneChosen,
                                onOtherProvidersSaved = viewModel::onOtherProvidersSaved,
                                onAutofillChosen = viewModel::onAutofillChosen,
                                onAutofillNoneChosen = viewModel::onAutofillNoneChosen,
                                onUnifyChosen = viewModel::onUnifyChosen,
                                onUndo = viewModel::onUndoClicked,
                                onRestore = viewModel::onRestoreClicked,
                                onRestoreConfirmed = viewModel::onRestoreConfirmed,
                                onRestoreDismissed = viewModel::onRestoreDismissed,
                                onRevertPending = viewModel::onRevertPendingClicked,
                                onAcceptPending = viewModel::onAcceptPendingClicked,
                                onRedoRestore = viewModel::onRedoRestoreClicked,
                                onRecheck = viewModel::onRecheckClicked,
                                onReadCurrent = viewModel::onReadCurrentClicked,
                                onGoConnect = { viewModel.selectTab(Tab.CONNECT) },
                                // 系统没有通行密钥设置页时，改开密码填充设置页
                                onOpenSystemSettings = {
                                    open(
                                        if (hasCredentialSettings) {
                                            SystemIntents.credentialProviderSettings(packageName)
                                        } else {
                                            SystemIntents.autofillSettings(packageName)
                                        },
                                    )
                                },
                            ),
                        )
                    },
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

    // 连接跟着前台走，退到后台超过宽限就断开
    override fun onStart() {
        super.onStart()
        viewModel.onForeground()
    }

    override fun onStop() {
        viewModel.onBackground()
        super.onStop()
    }

    override fun onDestroy() {
        stopWatchingShizuku?.invoke()
        stopWatchingShizuku = null
        super.onDestroy()
    }

    private fun pairingNotificationState(): PairingNotifications {
        val manager = getSystemService(NotificationManager::class.java)
        return pairingNotifications(
            permissionGranted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
            appNotificationsEnabled = manager.areNotificationsEnabled(),
            channelImportance = manager.getNotificationChannel(PairingService.CHANNEL_ID)?.importance,
        )
    }

    private fun collectWirelessInputs(): WirelessInputs {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val wifi = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        return WirelessInputs(
            devOptionsEnabled = SystemIntents.isDeveloperOptionsEnabled(this),
            wifiConnected = wifi,
            notificationsUsable = pairingNotificationState() == PairingNotifications.USABLE,
            paired = PairingStateHolder.isPaired(this),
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
