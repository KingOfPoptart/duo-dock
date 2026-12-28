package io.github.kingofpoptart.duodock

import android.os.Looper
import android.view.InputEvent
import android.view.InputEventReceiver

/** A place for pictures above all apps on a built-in screen, but below the detectors for Android's home and back gestures. */
class PanelSurface(displayId: Int) {
    private val monitor = Hidden.touchMonitor(displayId)
    val surface get() = monitor.surface

    /** It belongs to a touch monitor, whose events have to be answered. */
    private val receiver = object : InputEventReceiver(monitor.inputChannel, Looper.myLooper()) {
        override fun onInputEvent(event: InputEvent) = finishInputEvent(event, true)
    }

    fun close() { receiver.dispose(); monitor.dispose() }
}
