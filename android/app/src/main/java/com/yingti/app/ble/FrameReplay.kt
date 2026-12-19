package com.yingti.app.ble

import kotlinx.coroutines.*

/** Finish an in-flight GATT write before issuing stop, including during lifecycle cancellation. */
internal suspend fun replayFrames(
    set: FrameSet,
    frame: Frame,
    loop: Boolean,
    send: suspend (ByteArray) -> Boolean,
): Boolean {
    require(frame in set.frames)
    val payload = bytes(frame.hex)
    val stop = bytes(set.stop)
    var success = true
    val stopped: Boolean
    try {
        withTimeoutOrNull(600_000) {
            do {
                ensureActive()
                if (!withContext(NonCancellable) { send(payload) }) {
                    success = false
                    break
                }
                delay(set.interval.toLong())
            } while (loop)
        }
    } finally {
        stopped = withContext(NonCancellable) { send(stop) }
    }
    return success && stopped
}
