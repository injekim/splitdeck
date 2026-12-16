package app.foldkeys

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue.COMPLEX_UNIT_DIP
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import rikka.shizuku.Shizuku
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private var hid: Hid? = null
    private val pressed = LinkedHashSet<Int>()
    private val sticky = Sticky()
    private val modifierKeys = LinkedHashMap<Int, View>()
    private lateinit var capsKey: View
    private var buttons = 0
    private var pointerInside = false
    private val remainder = FloatArray(3)
    private lateinit var pad: Trackpad
    private lateinit var padWindow: PopupWindow

    private val onShizukuStarted = Shizuku.OnBinderReceivedListener { connect() }
    private val onShizukuDied = Shizuku.OnBinderDeadListener { connected(null) }
    private val onPermission = Shizuku.OnRequestPermissionResultListener { _, result ->
        if (result == PERMISSION_GRANTED) connect() else showStatus()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(buildLayout())
        Shizuku.addRequestPermissionResultListener(onPermission)
        Shizuku.addBinderDeadListener(onShizukuDied)
    }

    override fun onStart() {
        super.onStart()
        window.clearFlags(FLAG_NOT_FOCUSABLE)
        showStatus()
        Shizuku.addBinderReceivedListenerSticky(onShizukuStarted)
    }

    /** Unplugs the hardware so the normal on-screen keyboard comes back once this app is hidden. */
    override fun onStop() {
        Shizuku.removeBinderReceivedListener(onShizukuStarted)
        releaseAll()
        hid?.close()
        hid = null
        super.onStop()
    }

    override fun onDestroy() {
        padWindow.dismiss()
        Shizuku.removeRequestPermissionResultListener(onPermission)
        Shizuku.removeBinderDeadListener(onShizukuDied)
        super.onDestroy()
    }

    /** Once another app has focus, refuse it from then on: touching keys must not take it back. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && isInMultiWindowMode && hid != null) window.addFlags(FLAG_NOT_FOCUSABLE)
        showStatus()
    }

    override fun onMultiWindowModeChanged(inMultiWindow: Boolean, config: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(inMultiWindow, config)
        if (!inMultiWindow) window.clearFlags(FLAG_NOT_FOCUSABLE)
        showStatus()
    }

    /** Our own virtual pointer passing over the keys must not press them. */
    override fun dispatchTouchEvent(e: MotionEvent) =
        e.isFromSource(InputDevice.SOURCE_MOUSE) || super.dispatchTouchEvent(e)

    override fun dispatchGenericMotionEvent(e: MotionEvent) = keepPointerOut(e) || super.dispatchGenericMotionEvent(e)

    /** Our top edge stops the pointer like a screen edge: over this app it would cancel touches on the keys. */
    private fun keepPointerOut(e: MotionEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_MOUSE)) return false
        val top = IntArray(2).also(window.decorView::getLocationOnScreen)[1]
        pointerInside = e.actionMasked != MotionEvent.ACTION_HOVER_EXIT
        // Small steps, as Android's pointer acceleration multiplies big ones. Each step brings another hover event.
        if (pointerInside) mouse(0f, -((e.rawY - top) / 6 + 1).coerceIn(1f, 10f), 0f)
        return true
    }

    private fun connect() {
        if (hid != null) return
        if (Shizuku.checkSelfPermission() == PERMISSION_GRANTED) connected(Hid(::shizukuShell, ::showCapsLock) { runOnUiThread { connected(null) } })
        else if (!Shizuku.shouldShowRequestPermissionRationale()) Shizuku.requestPermission(0)
    }

    internal fun connected(new: Hid?) {
        hid = new
        sticky.clear()
        showSticky()
        showCapsLock(false)
        showStatus()
    }

    private fun showStatus() {
        pad.text = when {
            hid != null && !isInMultiWindowMode -> "Open this in split screen with another app above it"
            hid != null && hasWindowFocus() -> "Tap the app above once, then type"
            hid != null -> ""
            packageManager.getLaunchIntentForPackage(SHIZUKU) == null -> "Shizuku is not installed. Tap here to get it."
            !Shizuku.pingBinder() -> "Shizuku is not running. Tap here, then start it."
            else -> "Tap here to allow FoldKeys in Shizuku"
        }
    }

    private fun fixStatus() = when {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PERMISSION_GRANTED -> connect()
        Shizuku.pingBinder() && !Shizuku.shouldShowRequestPermissionRationale() -> Shizuku.requestPermission(0)
        else -> startActivity(
            packageManager.getLaunchIntentForPackage(SHIZUKU) ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
        )
    }

    private fun press(code: Int, down: Boolean) {
        if (if (down) pressed.add(code) else pressed.remove(code)) sendKeys()
    }

    private fun sendKeys() = hid?.keyboard(keyboardReport(pressed + sticky.held))

    private fun spendSticky() {
        if (sticky.spend()) sendKeys()
        showSticky()
    }

    private fun showSticky() = modifierKeys.forEach { (code, view) ->
        view.isActivated = code in sticky.held
        view.stateDescription = if (code in sticky.locked) "locked" else if (view.isActivated) "on for the next key" else null
    }

    internal fun showCapsLock(on: Boolean) = runOnUiThread {
        capsKey.foreground = if (on) light() else null
        capsKey.stateDescription = if (on) "on" else "off"
    }

    private fun button(bit: Int, down: Boolean) {
        buttons = if (down) buttons or bit else buttons and bit.inv()
        mouse(0f, 0f, 0f)
        if (down) sticky.used() else spendSticky()
    }

    /** Fractions are carried over, and moves beyond one report's ±127 are split. */
    private fun mouse(dx: Float, dy: Float, wheel: Float) {
        val total = floatArrayOf(dx, dy, wheel).mapIndexed { i, d -> d + remainder[i] }
        val whole = total.map { it.toInt() }.toIntArray()
        for (i in 0..2) remainder[i] = total[i] - whole[i]
        do {
            val step = IntArray(3) { whole[it].coerceIn(-127, 127) }
            hid?.mouse(byteArrayOf(buttons.toByte(), step[0].toByte(), step[1].toByte(), step[2].toByte()))
            for (i in 0..2) whole[i] -= step[i]
        } while (whole.any { it != 0 })
    }

    private fun releaseAll() {
        pressed.clear()
        sticky.clear()
        buttons = 0
        hid?.keyboard(ByteArray(8))
        hid?.mouse(ByteArray(4))
    }

    private fun buildLayout(): View {
        pad = Trackpad(
            this,
            move = { dx, dy ->
                sticky.used()
                mouse(dx, if (pointerInside) minOf(dy, 0f) else dy, 0f)
            },
            scroll = { dy ->
                sticky.used()
                mouse(0f, 0f, dy / dp(SCROLL_STEP_DP))
            },
            click = { bit ->
                if (hid == null) fixStatus() else {
                    button(bit, true)
                    pad.postDelayed({ button(bit, false) }, CLICK_MS)
                }
            },
            drag = { button(Trackpad.LEFT, it) },
        )
        pad.gravity = Gravity.CENTER
        pad.setTextSize(COMPLEX_UNIT_DIP, 13f)
        pad.style(PAD, PAD)
        pad.setOnHoverListener { _, e -> keepPointerOut(e) }
        // Its own window: Android cancels a finger's gesture when the mouse pointer enters the same window.
        padWindow = PopupWindow(pad).apply { isTouchModal = false; isClippingEnabled = false }
        val padSpace = View(this)
        padSpace.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> padSpace.post { placePad(padSpace) } }
        val keyboard = column().apply {
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
            background = shape(ColorStateList.valueOf(WELL), WELL_EDGE, 10f)
            ROWS.forEach { row -> addRow(row.height, row.keys.map { keyView(it, row.height < 1f) to it.width }) }
        }
        val keyRows = ROWS.sumOf { it.height.toDouble() }.toFloat()
        val deck = Deck(rows = keyRows + PAD_ROWS, edgeX = dp(18f), edgeY = dp(14f)).apply {
            addView(keyboard, LinearLayout.LayoutParams(MATCH_PARENT, 0, keyRows).apply { setMargins(dp(6f), dp(6f), dp(6f), dp(2f)) })
            addRow(PAD_ROWS, listOf(View(context) to 4.6f, padSpace to 5.2f, View(context) to 4.6f))
        }
        return FrameLayout(this).apply {
            fitsSystemWindows = true
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(CASE_TOP, CASE_BOTTOM))
            addView(deck, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }
    }

    /** Keyboard and trackpad, as large as fits with square letter keys. The edges are the fixed margins around the keys. */
    private inner class Deck(private val rows: Float, private val edgeX: Int, private val edgeY: Int) : LinearLayout(this@MainActivity) {
        init { orientation = VERTICAL }

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val key = minOf((MeasureSpec.getSize(widthSpec) - edgeX) / ROW_WIDTH, (MeasureSpec.getSize(heightSpec) - edgeY) / rows)
            super.onMeasure(exactly(key * ROW_WIDTH + edgeX), exactly(key * rows + edgeY))
        }

        private fun exactly(size: Float) = MeasureSpec.makeMeasureSpec(size.toInt(), MeasureSpec.EXACTLY)
    }

    private fun placePad(space: View) {
        if (!space.isAttachedToWindow) return
        val (x, y) = IntArray(2).also(space::getLocationInWindow)
        if (padWindow.isShowing) return padWindow.update(x, y, space.width, space.height)
        padWindow.width = space.width
        padWindow.height = space.height
        padWindow.showAtLocation(space, Gravity.NO_GRAVITY, x, y)
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun LinearLayout.addRow(height: Float, views: List<Pair<View, Float>>) {
        val row = LinearLayout(context)
        views.forEach { (view, width) ->
            // A stack of half keys carries its own gaps.
            val gap = if (view is LinearLayout) 0 else dp(GAP)
            row.addView(view, LinearLayout.LayoutParams(0, MATCH_PARENT, width).apply { setMargins(gap, gap, gap, gap) })
        }
        addView(row, LinearLayout.LayoutParams(MATCH_PARENT, 0, height))
    }

    private fun keyView(key: Key, small: Boolean): View {
        if (key.below == null) return cap(key, small)
        val halves = listOf(if (key.code == 0) View(this) else cap(key, true), cap(key.below, true))
        return column().apply {
            halves.forEachIndexed { i, half ->
                addView(half, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply {
                    setMargins(dp(GAP), if (i == 0) dp(GAP) else 1, dp(GAP), if (i == 0) 0 else dp(GAP))
                })
            }
        }
    }

    private fun cap(key: Key, small: Boolean) = TextView(this).apply {
        val twoLines = '\n' in key.label
        text = SpannableStringBuilder(key.label).apply {
            if (key.hint.isNotEmpty()) {
                append(" ${key.hint}", RelativeSizeSpan(0.65f), SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(HINT), key.label.length, length, SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (twoLines) setSpan(RelativeSizeSpan(if (key.side == 0) 0.8f else 1.3f), 0, 1, SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        contentDescription = key.name
        // Fixed to the key, not the font-size setting: larger text would be cut off.
        setTextSize(COMPLEX_UNIT_DIP, if (small || key.side != 0) 11f else if (twoLines) 15f else 18f)
        if (twoLines) setLineSpacing(dp(if (key.side == 0) 3f else 7f).toFloat(), 1f)
        maxLines = if (twoLines) 2 else 1
        gravity = if (key.side == 0) Gravity.CENTER else Gravity.BOTTOM or if (key.side < 0) Gravity.START else Gravity.END
        style(KEY, KEY_PRESSED)
        if (small) setPadding(0, 0, 0, 0)
        val isModifier = key.code >= FIRST_MODIFIER
        if (isModifier) modifierKeys[key.code] = this
        if (key.code == CAPS_LOCK) capsKey = this
        holdable { down ->
            if (isModifier) sticky.modifier(key.code, down, pressed.all { it >= FIRST_MODIFIER }, SystemClock.uptimeMillis())
            else if (down) sticky.used()
            key.modifier?.let { press(it, down) }
            press(key.code, down)
            if (isModifier) showSticky() else if (!down) spendSticky()
        }
    }

    /** Held exactly as long as the finger stays on it, like a real key. */
    @SuppressLint("ClickableViewAccessibility") // The click listener is the accessible equivalent.
    private fun View.holdable(set: (down: Boolean) -> Unit) {
        setOnClickListener { set(true); set(false) }
        isFocusable = false // Or our own hardware would navigate and press these keys.
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_PRESS)
                    set(true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    set(false)
                }
            }
            true
        }
    }

    private fun TextView.style(fill: Int, pressed: Int) {
        setTextColor(LEGEND)
        includeFontPadding = false
        setPadding(dp(6f), dp(5f), dp(6f), dp(6f))
        background = shape(
            ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf(android.R.attr.state_activated), intArrayOf()),
                intArrayOf(pressed, pressed, fill),
            ), KEY_EDGE, 6f
        )
    }

    /** The small green light in the caps lock key's corner. */
    private fun light() = LayerDrawable(arrayOf(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(LIGHT) })).apply {
        setLayerGravity(0, Gravity.TOP or Gravity.START)
        setLayerSize(0, dp(5f), dp(5f))
        setLayerInset(0, dp(6f), dp(6f), dp(6f), 0)
    }

    private fun shape(fill: ColorStateList, edge: Int, radius: Float) = GradientDrawable().apply {
        color = fill
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1f), edge)
    }

    private fun dp(value: Float) = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val CASE_TOP = 0xFF26292D.toInt()
        const val CASE_BOTTOM = 0xFF303338.toInt()
        const val WELL = 0xFF212428.toInt()
        const val WELL_EDGE = 0xFF383C42.toInt()
        const val KEY = 0xFF0E1313.toInt()
        const val KEY_PRESSED = 0xFF454D4D.toInt()
        const val KEY_EDGE = 0xFF050707.toInt()
        const val PAD = 0xFF1D2024.toInt()
        const val LIGHT = 0xFF3DDC5B.toInt()
        const val LEGEND = 0xFFE6E6E6.toInt()
        const val HINT = 0xFFA8ABAB.toInt()
        const val GAP = 2f
        const val PAD_ROWS = 3.2f
        const val SHIZUKU = "moe.shizuku.privileged.api"
        const val SCROLL_STEP_DP = 16f
        const val CLICK_MS = 30L
    }
}
