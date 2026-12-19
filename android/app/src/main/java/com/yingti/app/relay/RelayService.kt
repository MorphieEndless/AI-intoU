package com.yingti.app.relay

import android.app.*
import org.json.JSONObject
import com.yingti.app.history.OperationSource
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.annotation.MainThread
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.yingti.app.AppState
import com.yingti.app.MainActivity
import com.yingti.app.R
import com.yingti.app.YingtiApp
import com.yingti.app.ToyControl
import com.yingti.app.ble.BleController
import com.yingti.app.ui.UiPrefs
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RelayService : Service() {
    private val serviceJob = SupervisorJob()
    private val scope = CoroutineScope(serviceJob + Dispatchers.Default)
    private lateinit var ble: BleController
    private lateinit var dispatcher: CommandDispatcher
    private lateinit var initialized: Deferred<Unit>
    private var relay: RelayClient? = null
    private val lifecycleMutex = Mutex()
    @Volatile private var destroying = false
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var overlay: FloatingControlOverlay

    override fun onCreate() {
        super.onCreate()
        synchronized(SERVICE_LOCK) { activeService = this }
        createChannel()
        startForeground(NOTIFICATION_ID, notification("正在启动"))
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "YingtiBridge::Relay").apply { acquire() }
        ble = BleController(this, scope)
        overlay = FloatingControlOverlay(this)
        overlay.onClick = ::togglePause
        refreshOverlayOnMain()
        scope.launch(Dispatchers.Main.immediate) {
            AppState.state.map { it.toyControl }.distinctUntilChanged().collect { overlay.setControl(it) }
        }
        scope.launch(Dispatchers.Main.immediate) {
            while (isActive && !destroying) {
                val enabled = UiPrefs.overlayEnabled(this@RelayService)
                if (enabled != overlay.isShowing) {
                    overlay.update(enabled)
                }
                delay(1_500)
            }
        }
        initialized = scope.async {
            val app = application as YingtiApp
            app.awaitReady()
            dispatcher = CommandDispatcher(ble, scope, app.history, app.patternStats)
        }
        AppState.update { it.copy(serviceRunning = true, lastMessage = "服务已启动") }
    }

    private fun refreshOverlayOnMain() {
        scope.launch(Dispatchers.Main.immediate) {
            if (!destroying) overlay.update(UiPrefs.overlayEnabled(this@RelayService))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        refreshOverlayOnMain()
        when (intent?.action ?: ACTION_START) {
            ACTION_START -> startBridge()
            ACTION_SCAN -> local(JSONObject().put("type", "scan"))
            ACTION_VIBRATE -> local(JSONObject().put("type", "command").put("action", "vibrate")
                .put("intensity", intent?.getDoubleExtra(EXTRA_INTENSITY, 0.0) ?: 0.0))
            ACTION_SUCTION -> local(JSONObject().put("type", "command").put("action", "constrict")
                .put("intensity", intent?.getDoubleExtra(EXTRA_INTENSITY, 0.0) ?: 0.0)
                .put("mode", intent?.getIntExtra(EXTRA_MODE, 5) ?: 5))
            ACTION_RAW -> local(JSONObject().put("type", "raw").put("hex", intent?.getStringExtra(EXTRA_HEX).orEmpty()))
            ACTION_CUSTOM -> {
                val command = runCatching { JSONObject(intent?.getStringExtra(EXTRA_PATTERN).orEmpty()) }.getOrNull()
                if (command != null && command.optString("type") == "custom_pattern") local(command)
            }
            ACTION_TOGGLE_PAUSE -> togglePause()
            ACTION_PAUSE -> scope.launch {
                initialized.await()
                if (!destroying) dispatcher.pause(OperationSource.PHONE)
            }
            ACTION_RESUME -> scope.launch {
                initialized.await()
                if (!destroying) dispatcher.resume(OperationSource.PHONE)
            }
            ACTION_OVERLAY_REFRESH -> refreshOverlayOnMain()
            ACTION_STOP_ALL -> scope.launch {
                initialized.await()
                dispatcher.dispatch(JSONObject().put("type", "stop"), OperationSource.PHONE)
                relay?.sendPhoneEmergencyStop()
                updateNotification("已请求紧急停止")
            }
            ACTION_RESTART -> scope.launch {
                lifecycleMutex.withLock {
                    if (destroying) return@withLock
                    initialized.await()
                    relay?.stop()
                    relay = null
                    dispatcher.emergencyStop()
                }
                startBridge()
            }
            ACTION_SHUTDOWN -> stopSelf() // onDestroy performs the stop exactly once.
        }
        return START_STICKY
    }

    /** 暂停 / 继续共用入口；空闲时退化为全部停止 + 通知手机端急停。 */
    private fun togglePause() {
        if (stopLocalDevice()) return
        scope.launch {
            initialized.await()
            if (destroying) return@launch
            val wasIdle = AppState.state.value.toyControl == ToyControl.IDLE
            dispatcher.togglePause(OperationSource.PHONE)
            if (wasIdle) {
                relay?.sendPhoneEmergencyStop()
                updateNotification("已请求紧急停止")
            }
        }
    }

    private fun local(command: JSONObject) {
        scope.launch { initialized.await(); if (!destroying) dispatcher.dispatch(command, OperationSource.PHONE) }
    }

    /** Activity/task 消失不等于用户要求关闭桥接；持续连接由前台服务负责。 */
    override fun onTaskRemoved(rootIntent: Intent?) {
        refreshOverlayOnMain()
        updateNotification("后台运行中 · 蓝牙与 Relay 保持连接")
        super.onTaskRemoved(rootIntent)
    }

    private fun startBridge() = scope.launch {
        lifecycleMutex.withLock {
            if (destroying) return@withLock
            initialized.await()
            val app = application as YingtiApp
            val token = app.tokenStore.token
            if (token.isNullOrBlank()) {
                AppState.update { it.copy(error = "尚未登录", relayStatus = "缺少令牌") }
                return@withLock
            }
            ble.start()
            if (relay == null) {
                relay = RelayClient(scope, dispatcher) { dispatcher.emergencyStop() }.also {
                    it.start(app.tokenStore.websocketUrl, token)
                }
            }
            updateNotification("蓝牙与 Relay 正在连接")
        }
    }

    override fun onDestroy() {
        destroying = true
        overlay.hide()
        ble.detachReceiver()
        relay?.stop() // prevent new commands before cancelling the current output
        // Lifecycle callbacks must never block the main looper on BLE pacing.
        scope.launch {
            try {
                lifecycleMutex.withLock {
                    relay?.stop()
                    withTimeoutOrNull(2_000) { initialized.await(); dispatcher.emergencyStop() }
                }
            } finally {
                ble.close()
                wakeLock?.takeIf { it.isHeld }?.release()
                synchronized(SERVICE_LOCK) {
                    if (activeService === this@RelayService) {
                        activeService = null
                        AppState.reset()
                    }
                }
                serviceJob.cancel()
            }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(status: String): Notification {
        val openIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = PendingIntent.getService(this, 1, Intent(this, RelayService::class.java).setAction(ACTION_STOP_ALL), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_yingti)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(status)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "STOP ALL", stopIntent)
            .build()
    }

    private fun updateNotification(status: String) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification(status))
    }

    private fun createChannel() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW).apply {
            description = getString(R.string.notification_description)
        })
    }

    companion object {
        private val SERVICE_LOCK = Any()
        private var activeService: RelayService? = null
        // The foreground service and its authenticated socket outlive the setup screen.
        // Only an explicit connection borrows BLE. Ownership ends after the final stop write.
        @Volatile private var localStop: (() -> Unit)? = null
        internal val testingDevice get() = localStop != null

        internal fun stopLocalDevice(): Boolean {
            val stop = localStop ?: return false
            stop()
            return true
        }

        @MainThread
        internal suspend fun borrowBluetooth(stop: () -> Unit): Boolean {
            if (testingDevice || AppState.state.value.toyControl != ToyControl.IDLE) return false
            val service = synchronized(SERVICE_LOCK) { activeService }
            if (service == null) {
                localStop = stop
                return true
            }
            return service.lifecycleMutex.withLock {
                service.initialized.await()
                if (service.destroying || testingDevice) return@withLock false
                service.dispatcher.beginSetup {
                    service.ble.park()
                    localStop = stop
                }
            }
        }

        @MainThread
        internal fun returnBluetooth(stop: () -> Unit) {
            if (localStop !== stop) return
            localStop = null
            val service = synchronized(SERVICE_LOCK) { activeService } ?: return
            if (!service.destroying && service.relay != null) service.ble.start()
        }

        const val ACTION_CUSTOM = "com.yingti.app.CUSTOM_PATTERN"
        private const val EXTRA_PATTERN = "pattern_json"
        const val ACTION_START = "com.yingti.app.START"
        const val ACTION_SCAN = "com.yingti.app.SCAN"
        const val ACTION_VIBRATE = "com.yingti.app.VIBRATE"
        const val ACTION_SUCTION = "com.yingti.app.SUCTION"
        const val ACTION_RAW = "com.yingti.app.RAW"
        const val ACTION_STOP_ALL = "com.yingti.app.STOP_ALL"
        const val ACTION_TOGGLE_PAUSE = "com.yingti.app.TOGGLE_PAUSE"
        const val ACTION_PAUSE = "com.yingti.app.PAUSE"
        const val ACTION_RESUME = "com.yingti.app.RESUME"
        const val ACTION_OVERLAY_REFRESH = "com.yingti.app.OVERLAY_REFRESH"
        const val ACTION_RESTART = "com.yingti.app.RESTART"
        const val ACTION_SHUTDOWN = "com.yingti.app.SHUTDOWN"
        const val EXTRA_INTENSITY = "intensity"
        const val EXTRA_MODE = "mode"
        const val EXTRA_HEX = "hex"
        private const val CHANNEL_ID = "yingti_relay"
        private const val NOTIFICATION_ID = 589

        fun send(context: Context, action: String, intensity: Double? = null, mode: Int? = null) {
            val intent = Intent(context, RelayService::class.java).setAction(action)
            intensity?.let { intent.putExtra(EXTRA_INTENSITY, it) }
            mode?.let { intent.putExtra(EXTRA_MODE, it) }
            ContextCompat.startForegroundService(context, intent)
        }

        fun playPattern(context: Context, command: JSONObject) {
            ContextCompat.startForegroundService(context, Intent(context, RelayService::class.java)
                .setAction(ACTION_CUSTOM).putExtra(EXTRA_PATTERN, command.toString()))
        }

        fun sendRaw(context: Context, hex: String) {
            val intent = Intent(context, RelayService::class.java).setAction(ACTION_RAW).putExtra(EXTRA_HEX, hex)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
