package io.github.littlemiaoo.passkeyswitch.adb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.flyfishxu.kadb.Kadb
import io.github.littlemiaoo.passkeyswitch.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 配对成功、超时或用户划掉 App 后自行停止，不常驻后台。 */
class PairingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var discovery: WirelessDebugDiscovery? = null
    private var watchJob: Job? = null
    private var timeoutJob: Job? = null
    private var pairJob: Job? = null
    private var port: Int? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_SUBMIT_CODE -> {
                val code = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(KEY_PAIRING_CODE)?.toString()?.trim().orEmpty()
                submit(code)
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        ensureChannel(this)
        startForeground(
            NOTIFICATION_ID,
            buildNotification(getString(R.string.pairing_searching), withInput = false, ongoing = true),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        PairingStateHolder.update(PairingState.Searching)
        port = null

        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(TIMEOUT_MS)
            finish(PairingState.Failed(PairingFailure.Known.TIMED_OUT))
        }

        val manualPort = intent.getIntExtra(EXTRA_MANUAL_PORT, 0).takeIf { it > 0 }
        val manualCode = intent.getStringExtra(EXTRA_MANUAL_CODE)
        watchJob?.cancel()
        discovery?.close()
        discovery = null
        if (manualPort != null) {
            port = manualPort
            if (manualCode != null) submit(manualCode) else awaitCode(manualPort)
            return
        }
        // 每次重新打开配对对话框端口都会变，需要持续跟踪
        val d = WirelessDebugDiscovery(this).also { discovery = it }
        watchJob = scope.launch {
            d.pairingPort.collect { found ->
                port = found ?: port
                val current = PairingStateHolder.state.value
                if (found != null && current != PairingState.Pairing && current != PairingState.Paired) awaitCode(found)
            }
        }
    }

    private fun awaitCode(port: Int) {
        PairingStateHolder.update(PairingState.AwaitingCode(port))
        notify(buildNotification(getString(R.string.pairing_found), withInput = true, ongoing = true))
    }

    private fun submit(code: String) {
        val target = port
        if (target == null || code.isEmpty()) {
            fail(PairingFailure.Known.RESTART_NEEDED, withInput = target != null)
            return
        }
        pairJob?.cancel()
        pairJob = scope.launch {
            PairingStateHolder.update(PairingState.Pairing)
            notify(buildNotification(getString(R.string.pairing_in_progress), withInput = false, ongoing = true))
            try {
                AdbIdentity.ensureConfigured(this@PairingService)
                Kadb.pair(AdbChannelOpener.HOST, target, code, DEVICE_NAME)
                PairingStateHolder.markPaired(this@PairingService, true)
                finish(PairingState.Paired)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(PairingFailure.Raw(e.message ?: e.javaClass.simpleName), withInput = true)
            }
        }
    }

    private fun fail(cause: PairingFailure, withInput: Boolean) {
        PairingStateHolder.update(PairingState.Failed(cause))
        notify(buildNotification(failedText(cause), withInput = withInput, ongoing = true))
    }

    private fun failedText(cause: PairingFailure): String = getString(
        R.string.pairing_failed,
        when (cause) {
            is PairingFailure.Known -> getString(cause.text)
            is PairingFailure.Raw -> cause.message
        },
    )

    private fun finish(state: PairingState) {
        PairingStateHolder.update(state)
        val text = when (state) {
            PairingState.Paired -> getString(R.string.pairing_success)
            is PairingState.Failed -> failedText(state.cause)
            else -> ""
        }
        stopForeground(STOP_FOREGROUND_DETACH)
        notify(buildNotification(text, withInput = false, ongoing = false))
        stopSelf()
    }

    // 必须先取消协程和发现，再撤通知：否则 onDestroy 之前发现端口会再发一条常驻通知，
    // 那时服务已不在前台，这条通知就划不掉了
    override fun onTaskRemoved(rootIntent: Intent?) {
        scope.cancel()
        discovery?.close()
        discovery = null
        clearNotificationAndState(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        scope.cancel()
        discovery?.close()
        super.onDestroy()
    }

    private fun notify(notification: Notification) =
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)

    private fun buildNotification(text: String, withInput: Boolean, ongoing: Boolean): Notification {
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(false)
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            builder.setContentIntent(
                PendingIntent.getActivity(this, 1, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
        }
        if (withInput) {
            val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
                .setLabel(getString(R.string.pairing_code_hint))
                .build()
            // RemoteInput 需要系统往 Intent 里填结果，必须是 MUTABLE
            val pending = PendingIntent.getService(
                this, 0,
                Intent(this, PairingService::class.java).setAction(ACTION_SUBMIT_CODE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            builder.addAction(
                Notification.Action.Builder(null, getString(R.string.pairing_enter_code), pending)
                    .addRemoteInput(remoteInput)
                    .build(),
            )
        }
        return builder.build()
    }

    companion object {
        const val ACTION_START = "io.github.littlemiaoo.passkeyswitch.action.PAIRING_START"
        const val ACTION_SUBMIT_CODE = "io.github.littlemiaoo.passkeyswitch.action.PAIRING_SUBMIT_CODE"
        const val EXTRA_MANUAL_PORT = "manual_port"
        const val EXTRA_MANUAL_CODE = "manual_code"
        const val KEY_PAIRING_CODE = "pairing_code"
        // 只能用 ASCII：Kadb 2.1.5 按字符数而不是字节数截取名称，中文会变成乱码
        const val DEVICE_NAME = "CredSwitcher"
        const val CHANNEL_ID = "pairing"
        private const val NOTIFICATION_ID = 1
        private const val TIMEOUT_MS = 5 * 60 * 1000L

        private fun ensureChannel(context: Context) {
            val channel = NotificationChannel(
                CHANNEL_ID, context.getString(R.string.pairing_channel_name), NotificationManager.IMPORTANCE_HIGH,
            )
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        /** 语言切换后同步已有类别的名称，不改变用户设置的重要性。 */
        fun refreshChannelName(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return
            val name = context.getString(R.string.pairing_channel_name)
            if (channel.name != name) {
                channel.name = name
                manager.createNotificationChannel(channel)
            }
        }

        /** 给了端口就不走 mDNS；端口和配对码都给了就直接配对。 */
        fun start(context: Context, manualPort: Int? = null, manualCode: String? = null) {
            val intent = Intent(context, PairingService::class.java).setAction(ACTION_START)
            if (manualPort != null) intent.putExtra(EXTRA_MANUAL_PORT, manualPort)
            if (manualCode != null) intent.putExtra(EXTRA_MANUAL_CODE, manualCode)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PairingService::class.java))
            clearNotificationAndState(context)
        }

        // 已配对成功时保留结论
        private fun clearNotificationAndState(context: Context) {
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            if (PairingStateHolder.state.value != PairingState.Paired) PairingStateHolder.update(PairingState.Idle)
        }
    }
}
