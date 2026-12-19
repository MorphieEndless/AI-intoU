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

/** Foreground only. One GATT, one outstanding write. No IPC or relay command path. */
@SuppressLint("MissingPermission")
internal class LocalGatt(private val app: Context) {
    private val adapter get() = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var scanner: ScanCallback? = null
    private var timeout: Job? = null
    private var playing: Job? = null
    private var receipt: CompletableDeferred<Boolean>? = null
    var status by mutableStateOf("未连接")
        private set
    var endpoints by mutableStateOf(emptyList<Endpoint>())
        private set
    var running by mutableStateOf(false)
        private set
    val nearby = mutableStateMapOf<String, String>()

    fun scan() {
        if (running) return
        release()
        nearby.clear()
        status = "正在扫描…"
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (scanner !== this || nearby.size >= 40) return
                runCatching { nearby[result.device.address] = result.scanRecord?.deviceName ?: result.device.name ?: "BLE" }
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

    fun connect(address: String) {
        if (running) return
        release()
        nearby.clear()
        status = "正在连接…"
        runCatching {
            val device = checkNotNull(adapter?.getRemoteDevice(address))
            gatt = checkNotNull(device.connectGatt(app, false, callback, BluetoothDevice.TRANSPORT_LE))
            timeout = scope.launch {
                delay(15000)
                release()
                status = "连接超时"
            }
        }.onFailure { release(); status = "请检查蓝牙和附近设备权限" }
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
                status = if (endpoints.isEmpty()) "没有可写特征" else "已连接"
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, result: Int) {
            main.post { if (g === gatt) receipt?.complete(result == BluetoothGatt.GATT_SUCCESS) }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun write(target: Endpoint, data: ByteArray): Boolean {
        val g = gatt ?: return false
        val c = g.getService(target.service)?.getCharacteristic(target.characteristic) ?: return false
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

    fun play(target: Endpoint, set: FrameSet, frame: Frame, loop: Boolean) {
        if (running || target !in endpoints || frame !in set.frames) return
        playing = scope.launch {
            running = true
            status = "播放中"
            var failed = false
            try {
                replayFrames(set, frame, loop) { data ->
                    write(target, data).also { if (!it) failed = true }
                }
            } finally {
                status = if (failed) "写入异常，请手动关闭设备" else "已发送停止帧"
                if (failed) release()
                running = false
            }
        }
    }

    fun stop() { playing?.cancel() }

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
    }

    fun close(onClosed: () -> Unit) {
        scope.launch {
            playing?.cancelAndJoin()
            release()
            onClosed()
            scope.cancel()
        }
    }
}
