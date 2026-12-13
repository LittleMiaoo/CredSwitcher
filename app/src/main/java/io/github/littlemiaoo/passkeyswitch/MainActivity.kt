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
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.littlemiaoo.passkeyswitch.adb.PairingService
import io.github.littlemiaoo.passkeyswitch.adb.PairingState
import io.github.littlemiaoo.passkeyswitch.adb.PairingStateHolder
import io.github.littlemiaoo.passkeyswitch.core.ChannelKind
import io.github.littlemiaoo.passkeyswitch.core.ThemePreference
import io.github.littlemiaoo.passkeyswitch.core.WirelessInputs
import io.github.littlemiaoo.passkeyswitch.core.isXiaomiFamily
import io.github.littlemiaoo.passkeyswitch.shizuku.ShizukuAvailability
import io.github.littlemiaoo.passkeyswitch.system.DeviceInfoReader
import io.github.littlemiaoo.passkeyswitch.system.FeedbackLinks
import io.github.littlemiaoo.passkeyswitch.system.SystemIntents
import io.github.littlemiaoo.passkeyswitch.ui.ConnectActions
import io.github.littlemiaoo.passkeyswitch.ui.AboutPage
import io.github.littlemiaoo.passkeyswitch.ui.ConnectPage
import io.github.littlemiaoo.passkeyswitch.ui.MainActions
import io.github.littlemiaoo.passkeyswitch.ui.MainScreen
import io.github.littlemiaoo.passkeyswitch.ui.MainViewModel
import io.github.littlemiaoo.passkeyswitch.ui.Notice
import io.github.littlemiaoo.passkeyswitch.ui.PairingNotifications
import io.github.littlemiaoo.passkeyswitch.ui.Screen
import io.github.littlemiaoo.passkeyswitch.ui.SettingsPage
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
            val state by viewModel.state.collectAsStateWithLifecycle()
            val dark = when (state.theme) {
                ThemePreference.SYSTEM -> isSystemInDarkTheme()
                ThemePreference.LIGHT -> false
                ThemePreference.DARK -> true
            }
            SideEffect {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
            }
            PasskeySwitchTheme(dark = dark) {
                BackHandler(enabled = state.screen != Screen.MAIN, onBack = viewModel::goBack)
                val snackbar = remember { SnackbarHostState() }
                var showFeedback by remember { mutableStateOf(false) }
                val copied = stringResource(R.string.diagnostics_copied)
                val refreshFailed = stringResource(R.string.notice_refresh_failed)
                val connectFirst = stringResource(R.string.notice_connect_first)
                val revertBreaksPrimary = stringResource(R.string.notice_revert_breaks_primary)
                val goConnect = stringResource(R.string.action_go_connect)
                val adbSecurityOff = stringResource(R.string.adb_security_off)
                val goEnable = stringResource(R.string.auth_go_enable)
                // 挂起之后不能再读 state，提示可能已经换了
                val notice = state.notice
                LaunchedEffect(notice) {
                    if (notice == null) return@LaunchedEffect
                    // showSnackbar 挂起到提示消失；消失后再清掉，同一条提示才能再次出现
                    when (notice) {
                        Notice.REFRESH_FAILED -> snackbar.showSnackbar(refreshFailed)
                        Notice.REVERT_BREAKS_PRIMARY -> snackbar.showSnackbar(revertBreaksPrimary)
                        Notice.ADB_SECURITY_OFF -> {
                            val result = snackbar.showSnackbar(
                                adbSecurityOff,
                                actionLabel = goEnable,
                                duration = SnackbarDuration.Long,
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                open(SystemIntents.developerSettings(highlightWirelessDebugging = false))
                            }
                        }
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
                var shizukuManager by remember { mutableStateOf(ShizukuAvailability.managerIntent(this)) }
                val notificationPermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) {
                    // 没给通知权限也启动，配对步骤会改用手动输入
                    notifications = pairingNotificationState()
                    viewModel.onWirelessInputsChanged(collectWirelessInputs())
                    PairingService.start(this)
                }

                // 用户可能刚装好管理器、授权了 Shizuku，或改了系统开关
                LifecycleResumeEffect(Unit) {
                    viewModel.refreshProviders()
                    viewModel.onShizukuChanged()
                    shizukuManager = ShizukuAvailability.managerIntent(this@MainActivity)
                    PairingService.refreshChannelName(this@MainActivity)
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

                LaunchedEffect(state.screen) {
                    if (state.screen != Screen.MAIN) snackbar.currentSnackbarData?.dismiss()
                }
                AnimatedContent(
                    targetState = state.screen,
                    transitionSpec = {
                        val forward = targetState.ordinal > initialState.ordinal
                        if (forward) {
                            (slideInHorizontally { it / 5 } + fadeIn()) togetherWith
                                (slideOutHorizontally { -it / 8 } + fadeOut())
                        } else {
                            (slideInHorizontally { -it / 8 } + fadeIn()) togetherWith
                                (slideOutHorizontally { it / 5 } + fadeOut())
                        }
                    },
                    label = "screen_transition",
                ) { screen ->
                    when (screen) {
                        Screen.SETTINGS -> SettingsPage(
                            theme = state.theme,
                            onThemeSelected = viewModel::selectTheme,
                            onAbout = viewModel::openAbout,
                            onBack = viewModel::goBack,
                        )
                        Screen.ABOUT -> AboutPage(
                            checking = state.checkingForUpdate,
                            result = state.updateResult,
                            onCheck = viewModel::onCheckForUpdate,
                            onOpenUrl = ::openUrl,
                            onBack = viewModel::goBack,
                        )
                        Screen.MAIN -> {
                            // 随主界面一起取消，避免返回时再弹一次已显示的提示
                            val scope = rememberCoroutineScope()
                            val hasFeedback = FeedbackLinks.COOLAPK_URL.isNotEmpty() || FeedbackLinks.GITHUB_ISSUES_URL.isNotEmpty()
                            val hasCredentialSettings = remember {
                                SystemIntents.isCredentialSettingsAvailable(packageManager, packageName)
                            }
                            val showXiaomiTip = remember { isXiaomiFamily(Build.MANUFACTURER) }
                            val openDeveloperSettings: () -> Unit = {
                                open(SystemIntents.developerSettings(highlightWirelessDebugging = true))
                            }
                            MainScreen(
                                state = state,
                                snackbar = snackbar,
                                debugMenu = remember { BuildVariantHooksImpl.debugMenu() },
                                actions = MainActions(
                                    onSelectTab = viewModel::selectTab,
                                    onSettings = viewModel::openSettings,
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
                                            onOpenShizuku = shizukuManager?.let { intent ->
                                                { viewModel.onOpenShizuku { open(intent) } }
                                            },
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
                                            // 这个开关不在无线调试那一项里，不让系统滚动过去
                                            onOpenDeveloperOptions = {
                                                open(SystemIntents.developerSettings(highlightWirelessDebugging = false))
                                            },
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }

                if (showFeedback && state.screen == Screen.MAIN) {
                    AlertDialog(
                        onDismissRequest = { showFeedback = false },
                        title = { Text(stringResource(R.string.action_feedback)) },
                        text = { Text(stringResource(R.string.feedback_hint)) },
                        confirmButton = {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (FeedbackLinks.COOLAPK_URL.isNotEmpty()) {
                                    TextButton(onClick = { openUrl(FeedbackLinks.COOLAPK_URL); showFeedback = false }) {
                                        Text(stringResource(R.string.feedback_coolapk))
                                    }
                                }
                                if (FeedbackLinks.GITHUB_ISSUES_URL.isNotEmpty()) {
                                    TextButton(onClick = { openUrl(FeedbackLinks.GITHUB_ISSUES_URL); showFeedback = false }) {
                                        Text(stringResource(R.string.feedback_github))
                                    }
                                }
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showFeedback = false }) {
                                Text(stringResource(R.string.action_cancel))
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
        viewModel.onBackground(changingConfigurations = isChangingConfigurations)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        viewModel.onShizukuLaunchStayedInForeground()
    }

    override fun onPause() {
        viewModel.onPaused()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) viewModel.onShizukuLaunchStayedInForeground()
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

    // 优先用浏览器，避免被认领该网址的其他 App 打开；有的浏览器没声明 APP_BROWSER，找不到时按普通链接再试
    private fun openUrl(url: String) {
        val view = Intent(Intent.ACTION_VIEW, url.toUri())
        val browser = Intent(view).apply {
            selector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
        }
        if (url.startsWith("https://") && open(browser)) return
        if (!open(view)) Toast.makeText(this, R.string.open_url_failed, Toast.LENGTH_LONG).show()
    }

    private fun open(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
