package app.splitdeck

import android.annotation.SuppressLint
import android.content.Context
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.hypot

/** One finger moves, tap clicks, two-finger tap right-clicks, two-finger drag scrolls, tap then move drags. */
@SuppressLint("ViewConstructor")
class Trackpad(
    context: Context,
    private val move: (dx: Float, dy: Float) -> Unit,
    private val scroll: (dy: Float) -> Unit,
    private val click: (button: Int) -> Unit,
    private val drag: (down: Boolean) -> Unit,
) : FrameLayout(context) {
    /** What the user has to do next, over the middle. */
    val message = TextView(context)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var x = 0f
    private var y = 0f
    private var travelled = 0f
    private var fingers = 0
    private var lastTap = 0L
    private var dragging = false

    @SuppressLint("ClickableViewAccessibility") // A pointing surface has no single click action.
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.isFromSource(InputDevice.SOURCE_MOUSE)) return true // Our own pointer must not click here.
        val lifted = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1
        val down = (0 until e.pointerCount).filter { it != lifted }
        val newX = down.map { e.getX(it) }.average().toFloat()
        val newY = down.map { e.getY(it) }.average().toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { travelled = 0f; fingers = 1 }
            MotionEvent.ACTION_POINTER_DOWN -> fingers = maxOf(fingers, e.pointerCount)
            MotionEvent.ACTION_MOVE -> {
                travelled += hypot(newX - x, newY - y)
                if (!dragging && fingers == 1 && travelled > slop && e.downTime - lastTap < ViewConfiguration.getDoubleTapTimeout()) {
                    dragging = true
                    drag(true)
                }
                if (e.pointerCount == 1) move(newX - x, newY - y)
                else if (travelled > slop) scroll(newY - y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val quick = e.eventTime - e.downTime < ViewConfiguration.getLongPressTimeout()
                if (dragging) {
                    dragging = false
                    drag(false)
                } else if (e.actionMasked == MotionEvent.ACTION_UP && travelled <= slop && quick && fingers <= 2) {
                    click(if (fingers == 2) RIGHT else LEFT)
                    if (fingers == 1) lastTap = e.eventTime
                }
            }
        }
        x = newX
        y = newY
        return true
    }

    companion object {
        const val LEFT = 1
        const val RIGHT = 2
    }
}
