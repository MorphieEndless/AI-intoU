package com.yingti.app.ui

import com.yingti.app.R
import androidx.compose.ui.platform.LocalContext
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import com.yingti.app.ble.FrameSet
import com.yingti.app.ble.SvakomProtocol
import kotlinx.coroutines.*

internal class TapCounter {
    private var taps = 0
    private var previous = 0L
    fun hit(time: Long): Boolean {
        if (time - previous > 1100) taps = 0
        previous = time
        if (++taps < 7) return false
        taps = 0
        return true
    }
}

/** Local CPU/allocation exercise. Never sends a command or opens a radio. */
@Composable
internal fun StressPanel(close: () -> Unit) {
    val strings = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableIntStateOf(0) }
    var elapsed by remember { mutableLongStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    var running by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = close, title = { Text(strings.getString(R.string.ui_stress)) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}")
                Text(strings.getString(R.string.ui_stress_hint))
                LinearProgressIndicator(progress = { progress / 100000f }, modifier = Modifier.fillMaxWidth())
                Text("$progress / 100000 · $elapsed ms")
            }
        },
        confirmButton = {
            Button({
                if (running) job?.cancel() else job = scope.launch {
                    progress = 0
                    elapsed = 0
                    running = true
                    val start = SystemClock.elapsedRealtime()
                    try {
                        val sample = FrameSet.presets.first().json().toString()
                        repeat(200) { batch ->
                            withContext(Dispatchers.Default) {
                                repeat(500) {
                                    FrameSet.parse(sample)
                                    SvakomProtocol.vibrate(it % 11)
                                    SvakomProtocol.suction(it % 6)
                                }
                            }
                            progress = (batch + 1) * 500
                            elapsed = SystemClock.elapsedRealtime() - start
                        }
                    } finally { running = false }
                }
            }, Modifier.testTag("stress-toggle")) { Text(if (running) strings.getString(R.string.ui_stop) else strings.getString(R.string.ui_stress_start)) }
        },
        dismissButton = { TextButton(close) { Text(strings.getString(R.string.ui_close)) } })
}
