package app.splitdeck

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.KeyEvent.*
import android.view.ViewConfiguration
import android.view.inputmethod.InputConnection

private val OTHER_KEYS = mapOf(
    0x27 to KEYCODE_0, 0x28 to KEYCODE_ENTER, 0x29 to KEYCODE_ESCAPE, 0x2A to KEYCODE_DEL, 0x2B to KEYCODE_TAB, 0x2C to KEYCODE_SPACE,
    0x2D to KEYCODE_MINUS, 0x2E to KEYCODE_EQUALS, 0x2F to KEYCODE_LEFT_BRACKET, 0x30 to KEYCODE_RIGHT_BRACKET, 0x31 to KEYCODE_BACKSLASH,
    0x33 to KEYCODE_SEMICOLON, 0x34 to KEYCODE_APOSTROPHE, 0x35 to KEYCODE_GRAVE, 0x36 to KEYCODE_COMMA, 0x37 to KEYCODE_PERIOD, 0x38 to KEYCODE_SLASH,
    0x4A to KEYCODE_MOVE_HOME, 0x4B to KEYCODE_PAGE_UP, 0x4C to KEYCODE_FORWARD_DEL, 0x4D to KEYCODE_MOVE_END, 0x4E to KEYCODE_PAGE_DOWN,
    0x4F to KEYCODE_DPAD_RIGHT, 0x50 to KEYCODE_DPAD_LEFT, 0x51 to KEYCODE_DPAD_DOWN, 0x52 to KEYCODE_DPAD_UP,
    0xE0 to KEYCODE_CTRL_LEFT, 0xE1 to KEYCODE_SHIFT_LEFT, 0xE2 to KEYCODE_ALT_LEFT, 0xE3 to KEYCODE_META_LEFT,
    0xE4 to KEYCODE_CTRL_RIGHT, 0xE5 to KEYCODE_SHIFT_RIGHT, 0xE6 to KEYCODE_ALT_RIGHT, 0xE7 to KEYCODE_META_RIGHT,
)

/** Android's code for a USB HID keyboard usage. Null for those only a keyboard can send: caps lock and fn. */
fun androidKey(usage: Int): Int? = when (usage) {
    in 0x04..0x1D -> KEYCODE_A + usage - 0x04
    in 0x1E..0x26 -> KEYCODE_1 + usage - 0x1E
    in 0x3A..0x45 -> KEYCODE_F1 + usage - 0x3A
    else -> OTHER_KEYS[usage]
}

private val META_STATE = mapOf(
    0xE0 to META_CTRL_LEFT_ON, 0xE1 to META_SHIFT_LEFT_ON, 0xE2 to META_ALT_LEFT_ON, 0xE3 to META_META_LEFT_ON,
    0xE4 to META_CTRL_RIGHT_ON, 0xE5 to META_SHIFT_RIGHT_ON, 0xE6 to META_ALT_RIGHT_ON, 0xE7 to META_META_RIGHT_ON,
)

fun metaState(usages: Collection<Int>) = normalizeMetaState(usages.fold(0) { state, usage -> state or (META_STATE[usage] ?: 0) })

/**
 * Hands key combinations to the app itself, as the keyboard app may. Android takes its own shortcuts out of
 * what a keyboard sends, so from there some would never arrive.
 */
class Shortcuts(private val app: () -> InputConnection?) {
    /** The keys handed over and not let go of yet, with the time they went down. */
    private val held = LinkedHashMap<Int, Long>()
    private val handler = Handler(Looper.getMainLooper())

    /** [down] is everything pressed now. Returns what is left for the virtual keyboard, where each key stays until let go. */
    fun take(down: Collection<Int>, before: Collection<Int>, enabled: Boolean): List<Int> {
        for (key in held.keys.filter { it !in down }.sorted()) { // Modifiers have the highest codes, so go last.
            handler.removeCallbacksAndMessages(null)
            val since = held.remove(key)!!
            send(ACTION_UP, key, since, 0, down)
        }
        if (enabled && down.any { it in COMBINING } && app() != null)
            for (key in (down - before.toSet()).filter { androidKey(it) != null }.sortedDescending()) {
                if (key < FIRST_MODIFIER) TypingService.current?.finish() // It may move the cursor.
                val now = SystemClock.uptimeMillis()
                held[key] = now
                send(ACTION_DOWN, key, now, 0, down)
                handler.removeCallbacksAndMessages(null)
                if (key < FIRST_MODIFIER) repeat(key, now, 1, down, ViewConfiguration.getKeyRepeatTimeout())
            }
        return down.filter { it !in held }
    }

    private fun repeat(key: Int, since: Long, count: Int, down: Collection<Int>, wait: Int) {
        handler.postDelayed({
            send(ACTION_DOWN, key, since, count, down)
            repeat(key, since, count + 1, down, ViewConfiguration.getKeyRepeatDelay())
        }, wait.toLong())
    }

    private fun send(action: Int, key: Int, since: Long, count: Int, down: Collection<Int>) {
        // As if from our keyboard, so that it has the same layout.
        val device = InputDevice.getDeviceIds().firstOrNull { InputDevice.getDevice(it)?.name == KEYBOARD_NAME } ?: KeyCharacterMap.VIRTUAL_KEYBOARD
        app()?.sendKeyEvent(KeyEvent(since, SystemClock.uptimeMillis(), action, androidKey(key)!!, count, metaState(down), device, 0, 0, InputDevice.SOURCE_KEYBOARD))
    }

    private companion object {
        /** Control, option and command: the modifiers that make shortcuts. */
        val COMBINING = setOf(0xE0, 0xE2, 0xE3, 0xE4, 0xE6, 0xE7)
    }
}
