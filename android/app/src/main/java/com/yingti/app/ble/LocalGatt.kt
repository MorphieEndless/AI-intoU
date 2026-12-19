package com.yingti.app.ble

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import com.yingti.app.relay.RelayService
import com.yingti.app.R

internal interface SetupRadio {
    val status: String
    val endpoints: List<Endpoint>
    val running: Boolean
    val nearby: Map<String, String>
    fun scan()
    fun connect(address: String)
    fun play(target: Endpoint, set: FrameSet, frame: Frame, loop: Boolean, onComplete: () -> Unit = {})
    fun stop()
    fun disconnect()
    fun close(onClosed: () -> Unit)
}

/** Foreground only. One GATT, one outstanding write. No IPC or relay command path. */
@SuppressLint("MissingPermission")
internal class LocalGatt(private val app: Context) : SetupRadio {
    private val adapter get() = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var scanner: ScanCallback? = null
    private var timeout: Job? = null
    private var playing: Job? = null
    private var receipt: CompletableDeferred<Boolean>? = null
    private val stopAction: () -> Unit = { scope.launch { stop() } }
    private var connecting: Job? = null
    private var closing = false
    override var status by mutableStateOf("未连接")
        private set
    override var endpoints by mutableStateOf(emptyList<Endpoint>())
        private set
    override var running by mutableStateOf(false)
        private set
    override val nearby = mutableStateMapOf<String, String>()

    override fun scan() {
        if (running || closing) return
        release()
        nearby.clear()
        status = "正在扫描…"
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (scanner !== this || nearby.size >= 40) return
                runCatching {
                    val record = result.scanRecord
                    val label = record?.deviceName ?: result.device.name
                    val address = result.device.address
                    if (!label.isNullOrBlank()) {
                        nearby[address] = label.trim().take(40)
                    } else if (record?.serviceUuids?.any { DeviceTrial.knownService(it.uuid) } == true) {
                        nearby[address] = app.getString(R.string.ui_device) + " · " + address.takeLast(5).replace(":", "")
                    }
                }
            }
            override fun onScanFailed(errorCode: Int) {
                if (scanner === this) { release(); status = "扫描失败" }
            }
        }
        scanner = callback
        runCatching {
            checkNotNull(adapter?.bluetoothLeScanner).startScan(callback)
            timeout = scope.launch {
                delay(10000)
                if (scanner === callback) { release(); status = "扫描结束" }
            }
        }.onFailure { release(); status = "请检查蓝牙和附近设备权限" }
    }

    override fun connect(address: String) {
        if (running || closing || connecting?.isActive == true) return
        release()
        nearby.clear()
        status = "正在连接…"
        connecting = scope.launch {
            try {
                val device = checkNotNull(adapter?.getRemoteDevice(address))
                if (!RelayService.borrowBluetooth(stopAction)) {
                    status = "正在使用"
                    return@launch
                }
                ensureActive()
                gatt = checkNotNull(device.connectGatt(app, false, callback, BluetoothDevice.TRANSPORT_LE))
                timeout = scope.launch {
                    delay(15000)
                    release()
                    status = "连接超时"
                }
            } catch (e: CancellationException) {
                RelayService.returnBluetooth(stopAction)
                throw e
            } catch (_: Exception) {
                release()
                status = "请检查蓝牙和附近设备权限"
            }
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, result: Int, state: Int) {
            main.post {
                if (g !== gatt) return@post
                if (result != BluetoothGatt.GATT_SUCCESS || state != BluetoothProfile.STATE_CONNECTED ||
                    !runCatching { g.discoverServices() }.getOrDefault(false)) {
                    release()
                    status = "连接已断开"
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, result: Int) {
            main.post {
                if (g !== gatt) return@post
                timeout?.cancel()
                val writeMask = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
                endpoints = if (result != BluetoothGatt.GATT_SUCCESS) emptyList() else g.services.flatMap { service ->
                    service.characteristics.filter { it.properties and writeMask != 0 }
                        .map { Endpoint(service.uuid, it.uuid) }
                }.distinct()
                if (endpoints.isEmpty()) {
                    release()
                    status = "没有可写特征"
                } else status = "已连接"
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, result: Int) {
            main.post { if (g === gatt) receipt?.complete(result == BluetoothGatt.GATT_SUCCESS) }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun write(target: Endpoint, data: ByteArray): Boolean {
        val g = gatt ?: return false
        val c = runCatching { g.getService(target.service)?.getCharacteristic(target.characteristic) }.getOrNull() ?: return false
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val ack = CompletableDeferred<Boolean>()
        receipt = ack
        return try {
            val sent = if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, data, type) == BluetoothStatusCodes.SUCCESS
            else {
                c.writeType = type
                c.value = data
                g.writeCharacteristic(c)
            }
            sent && withTimeoutOrNull(1200) { ack.await() } == true
        } catch (_: Exception) { false }
        finally { receipt = null }
    }

    override fun play(target: Endpoint, set: FrameSet, frame: Frame, loop: Boolean, onComplete: () -> Unit) {
        if (closing || running || !RelayService.testingDevice || target !in endpoints || frame !in set.frames) return
        playing = scope.launch {
            running = true
            status = "播放中"
            var failed = false
            try {
                val completed = replayFrames(set, frame, loop) { data ->
                    write(target, data).also { if (!it) failed = true }
                }
                ensureActive()
                if (completed) onComplete()
            } finally {
                status = if (failed) "写入异常，请手动关闭设备" else "已发送停止帧"
                if (failed) release()
                running = false
            }
        }
    }

    override fun stop() { playing?.cancel() }

    override fun disconnect() {
        if (closing) return
        connecting?.cancel()
        scope.launch {
            playing?.cancelAndJoin()
            release()
            nearby.clear()
            if (status != "写入异常，请手动关闭设备") status = "未连接"
        }
    }

    private fun release() {
        timeout?.cancel()
        scanner?.let { runCatching { adapter?.bluetoothLeScanner?.stopScan(it) } }
        scanner = null
        val old = gatt
        gatt = null
        endpoints = emptyList()
        receipt?.complete(false)
        stop()
        runCatching { old?.disconnect() }
        runCatching { old?.close() }
        RelayService.returnBluetooth(stopAction)
    }

    override fun close(onClosed: () -> Unit) {
        if (closing) return
        closing = true
        scope.launch {
            connecting?.cancelAndJoin()
            playing?.cancelAndJoin()
            release()
            onClosed()
            scope.cancel()
        }
    }
}
