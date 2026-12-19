package com.yingti.app.ble

import java.util.UUID

/** Only offer trials on known serial channels. The user still has to identify their toy. */
internal data class DeviceTrial(val endpoint: Endpoint, val set: FrameSet) {
    companion object {
        private const val BASE = "-0000-1000-8000-00805f9b34fb"
        private const val UART = "-b5a3-f393-e0a9-e50e24dcca9e"
        private val lovense = Regex("[0-9a-f]{4}0001-0023-4bd4-bbd5-a6920e4c5653")
        private val vibration = FrameSet.presets[0]
        private val suction = FrameSet.presets[1]
        private val ascii = FrameSet.presets[2]

        private data class Channel(val write: String, val trials: List<FrameSet>)

        private fun channel(service: String) = when {
            service == SvakomProtocol.SERVICE_UUID ->
                Channel(SvakomProtocol.WRITE_UUID, listOf(vibration, suction, ascii))
            service == "6e400001$UART" ->
                Channel("6e400002$UART", listOf(ascii, vibration, suction))
            service == "0000fff0$BASE" -> Channel("0000fff2$BASE", listOf(ascii))
            lovense.matches(service) -> Channel(service.replaceFirst("0001-", "0002-"), listOf(ascii))
            else -> null
        }

        fun knownService(service: UUID) = channel(service.toString()) != null

        fun choices(endpoints: List<Endpoint>): List<DeviceTrial> = buildList {
            for (endpoint in endpoints.distinct()) {
                val channel = channel(endpoint.service.toString()) ?: continue
                if (endpoint.characteristic.toString() != channel.write) continue
                for (trial in channel.trials) add(DeviceTrial(endpoint, trial))
            }
        }
    }
}
