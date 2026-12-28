package io.github.kingofpoptart.duodock

import android.view.InputWindowHandle
import android.window.WindowInfosListener

/** Knows on which displays an app shows an extra picture (an Android "presentation"), and the name of that window. */
class WindowWatch : WindowInfosListener() {
    @Volatile var presentations = emptyMap<Int, String>()
        private set
    /** The on-screen keyboard is open somewhere. */
    @Volatile var keyboard = false
        private set

    fun start() = register().let { update(it.first) }

    override fun onWindowInfosChanged(windows: Array<InputWindowHandle>, displays: Array<DisplayInfo>) = update(windows)

    private fun update(windows: Array<InputWindowHandle>) {
        presentations = windows.filter { Presentation.matches(it.layoutParamsType, it.ownerUid, it.inputConfig) }.associate { it.displayId to it.name.orEmpty() }
        keyboard = windows.any { Presentation.isKeyboard(it.layoutParamsType, it.inputConfig) }
    }

    /** 3DS emulators put their bottom screen on the first extra display. Others show the game itself there on purpose. */
    fun misplaced(displayId: Int) = presentations[displayId]?.let { "azahar" in it || "citra" in it } ?: false
}

object Presentation {
    private const val TYPE = 2037
    private const val KEYBOARD = 2011
    private const val PER_USER = 100_000
    private const val FIRST_APP_UID = 10_000
    private const val NOT_VISIBLE = 2
    /** A copy, such as the ones Duo Dock makes. Only the original says where the app wants its picture. */
    const val CLONE = 1 shl 16

    fun matches(type: Int, uid: Int, config: Int) =
        type == TYPE && uid % PER_USER >= FIRST_APP_UID && config and (NOT_VISIBLE or CLONE) == 0

    fun isKeyboard(type: Int, config: Int) = type == KEYBOARD && config and (NOT_VISIBLE or CLONE) == 0
}
