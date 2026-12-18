package app.splitdeck

import android.animation.ArgbEvaluator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.graphics.Point
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.TypedValue.COMPLEX_UNIT_DIP
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import rikka.shizuku.Shizuku
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Which way the other app is in split screen. Null for a floating window: only a split pane fills one side of the screen. */
fun towardsOtherApp(ours: Rect, screen: Rect): Point? {
    val near = minOf(screen.width(), screen.height()) / 100
    val left = ours.left - screen.left
    val top = ours.top - screen.top
    val right = screen.right - ours.right
    val bottom = screen.bottom - ours.bottom
    return when {
        // The far end may stop short of the screen's, for a taskbar.
        left <= near && ours.width() > screen.width() * 0.9 && minOf(top, bottom) <= near -> Point(0, if (top >= bottom) -1 else 1)
        top <= near && ours.height() > screen.height() * 0.9 && minOf(left, right) <= near -> Point(if (left >= right) -1 else 1, 0)
        else -> null
    }
}

class MainActivity : Activity() {
    private var hid: Hid? = null
    private val pressed = LinkedHashSet<Int>()
    private val sticky = Sticky()
    private val modifierKeys = LinkedHashMap<Int, View>()
    /** Letters and symbols, whose legends follow shift, caps lock and the language. */
    private val legends = LinkedHashMap<Key, TextView>()
    private val touchable = LinkedHashMap<View, (down: Boolean) -> Unit>()
    private var shift = false
    private var korean = false
    private var capsKey: View? = null
    private var capsLock = false
    private var buttons = 0
    private var wall: Point? = null
    private var heading = PointF(0f, -1f)
    private val remainder = FloatArray(3)
    private lateinit var fit: Fit
    private lateinit var pad: Trackpad
    private lateinit var padWindow: PopupWindow
    private lateinit var padSpace: View
    private var imeHeight = 0
    private var sent: Set<Int> = emptySet()
    private var command = Command.COMMAND
    private var windows = false
    private var koreanKeys = true
    private var ownTyping = true
    private var onlyApp = false
    private val shortcuts = Shortcuts { TypingService.current?.currentInputConnection }
    /** All keys down at the last change, as what they send. */
    private var seen: Set<Int> = emptySet()
    private var speed = 1f
    private var reverseScroll = false
    private var vibrate = true
    private var vibrateClick = true

    private val onLanguage = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = showLanguage()
    }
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
        readPreferences()
        showStatus()
        for (setting in listOf(Settings.Secure.DEFAULT_INPUT_METHOD, "selected_input_method_subtype"))
            contentResolver.registerContentObserver(Settings.Secure.getUriFor(setting), false, onLanguage)
        showLanguage()
        Shizuku.addBinderReceivedListenerSticky(onShizukuStarted)
    }

    private fun readPreferences() {
        val saved = getSharedPreferences("${packageName}_preferences", MODE_PRIVATE)
        sticky.tap = Sticky.Tap.valueOf(saved.getString("tap", "NEXT")!!)
        command = Command.valueOf(saved.getString("command", "COMMAND")!!)
        windows = saved.getBoolean("windows", false)
        koreanKeys = saved.getBoolean("korean", true)
        if (!koreanKeys) TypingService.korean = false
        ownTyping = saved.getBoolean("own_typing", true)
        onlyApp = ownTyping && saved.getBoolean("only_app", false)
        TypingService.correcting = saved.getBoolean("autocorrect", true)
        TypingService.capitals = saved.getBoolean("capitals", true)
        TypingService.periods = saved.getBoolean("periods", true)
        speed = saved.getString("speed", "1")!!.toFloat()
        reverseScroll = saved.getBoolean("reverse_scroll", false)
        vibrate = saved.getBoolean("vibrate", true)
        vibrateClick = saved.getBoolean("vibrate_click", true)
        fit.requestLayout()
    }

    /** Unplugs the hardware so the normal on-screen keyboard comes back once this app is hidden. */
    override fun onStop() {
        Shizuku.removeBinderReceivedListener(onShizukuStarted)
        contentResolver.unregisterContentObserver(onLanguage)
        releaseAll()
        TypingService.inUse = false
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

    override fun dispatchGenericMotionEvent(e: MotionEvent) = guardPointer(e, onPad = false) || super.dispatchGenericMotionEvent(e)

    /**
     * In split screen our edge stops the pointer like a screen edge: over this app it would cancel touches on
     * the keys. Floating, it may pass, but not rest on the trackpad, where it would cancel the finger moving it.
     */
    private fun guardPointer(e: MotionEvent, onPad: Boolean): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_MOUSE)) return false
        val ours = windowManager.currentWindowMetrics.bounds
        val out = splitSide()
        val hovering = e.actionMasked != MotionEvent.ACTION_HOVER_EXIT
        wall = out.takeIf { hovering }
        if (!hovering) return true
        // Small steps, as Android's pointer acceleration multiplies big ones. Each step brings another hover event.
        if (out != null) {
            val depth = when {
                out.x < 0 -> e.rawX - ours.left
                out.x > 0 -> ours.right - e.rawX
                out.y < 0 -> e.rawY - ours.top
                else -> ours.bottom - e.rawY
            }
            val step = (depth / 6 + 1).coerceIn(1f, MAX_PUSH)
            mouse(out.x * step, out.y * step, 0f)
        } else if (onPad) mouse(heading.x * MAX_PUSH, heading.y * MAX_PUSH, 0f)
        return true
    }

    private fun splitSide() =
        if (isInMultiWindowMode) towardsOtherApp(windowManager.currentWindowMetrics.bounds, windowManager.maximumWindowMetrics.bounds) else null

    private fun movePointer(dx: Float, dy: Float) {
        sticky.used()
        val length = hypot(dx, dy)
        if (length > 0) heading = PointF(dx / length, dy / length)
        val out = wall ?: Point()
        mouse(if (dx * out.x < 0) 0f else dx * speed, if (dy * out.y < 0) 0f else dy * speed, 0f)
    }

    private fun connect() {
        if (hid != null) return
        if (Shizuku.checkSelfPermission() == PERMISSION_GRANTED) connected(Hid(::shizukuShell, ::showCapsLock) { runOnUiThread { connected(null) } })
        else if (!Shizuku.shouldShowRequestPermissionRationale()) Shizuku.requestPermission(0)
    }

    internal fun connected(new: Hid?) {
        hid = new
        useOwnTyping(new != null && ownTyping)
        sticky.clear()
        showSticky()
        showCapsLock(false)
        showStatus()
    }

    /** Makes [TypingService] the keyboard app, or brings the usual one back. */
    private fun useOwnTyping(use: Boolean) {
        TypingService.inUse = use
        if (!use) return
        val usual = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        if (usual != null && usual != TypingService.ID) getSharedPreferences(TypingService.STATE, MODE_PRIVATE).edit().putString(TypingService.USUAL, usual).commit()
        hid?.command("ime enable ${TypingService.ID}; ime set ${TypingService.ID}")
    }

    private fun typesItself() = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) == TypingService.ID

    private fun showStatus() {
        val text = when {
            hid != null && !isInMultiWindowMode -> "Open in split screen or floating"
            hid != null && hasWindowFocus() -> "Tap the other app, then type"
            hid != null -> ""
            packageManager.getLaunchIntentForPackage(SHIZUKU) == null -> "Shizuku is needed. Tap to get it"
            !Shizuku.pingBinder() -> "Shizuku is off. Tap to start it"
            else -> "Tap to allow splitdeck in Shizuku"
        }
        if (text.isNotEmpty()) pad.message.text = text
        pad.message.animate().alpha(if (text.isEmpty()) 0f else 1f)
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

    private fun sendKeys() {
        val down = pressed + sticky.held
        // What the keys are set to send goes to the app, but the keyboard's reports need to know them as drawn.
        val names = down.associateBy(command::sent)
        val left = shortcuts.take(names.keys, seen, onlyApp && !hasWindowFocus()).map(names::getValue).toSet()
        seen = names.keys
        if (left != sent) command.reports(sent, left).forEach { hid?.keyboard(it) }
        sent = left
        val shifted = 0xE1 in down || 0xE5 in down
        if (shifted == shift) return
        shift = shifted
        showLegends()
    }

    private fun spendSticky() {
        if (sticky.spend()) sendKeys()
        showSticky()
    }

    private fun showSticky() = modifierKeys.forEach { (code, view) ->
        view.isActivated = code in sticky.held
        view.stateDescription = if (code in sticky.locked) "locked" else if (view.isActivated) "on for the next key" else null
    }

    internal fun showCapsLock(on: Boolean) = runOnUiThread {
        capsLock = on
        showLegends()
        capsKey?.foreground = if (on) light() else null
        capsKey?.stateDescription = if (on) "on" else "off"
    }

    /** The letters being typed are the large ones. */
    private fun showLanguage() {
        korean = if (typesItself()) TypingService.korean
        else getSystemService(InputMethodManager::class.java).currentInputMethodSubtype?.languageTag?.startsWith("ko") == true
        showLegends()
    }

    private fun showLegends() = legends.forEach { (key, view) -> view.text = legend(key) }

    private fun legend(key: Key): CharSequence {
        if ('\n' in key.label) return SpannableStringBuilder(key.label).apply { // With shift the symbol stands out, else the two are alike.
            val lesser = if (shift) 2 else 0
            setSpan(RelativeSizeSpan(0.8f), lesser, lesser + 1, SPAN_EXCLUSIVE_EXCLUSIVE)
            if (shift) setSpan(ForegroundColorSpan(getColor(R.color.faded)), lesser, lesser + 1, SPAN_EXCLUSIVE_EXCLUSIVE)
            if (shift) setSpan(StyleSpan(Typeface.BOLD), 0, 1, SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val (latin, hangul) = typed(key, shift, capsLock)
        val (large, small) = if (korean && hangul.isNotEmpty()) hangul to latin else latin to hangul
        return SpannableStringBuilder(large).apply {
            if (small.isEmpty()) return@apply
            append(" $small", RelativeSizeSpan(0.65f), SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(getColor(R.color.hint)), large.length, length, SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun button(bit: Int, down: Boolean) {
        buttons = if (down) buttons or bit else buttons and bit.inv()
        mouse(0f, 0f, 0f)
        if (down && vibrateClick) pad.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_PRESS)
        if (down) TypingService.current?.finish() // The cursor is about to move.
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
        sendKeys()
        hid?.mouse(ByteArray(4))
    }

    private fun buildLayout(): View {
        pad = Trackpad(
            this,
            move = ::movePointer,
            scroll = { dy ->
                sticky.used()
                mouse(0f, 0f, (if (reverseScroll) -dy else dy) / dp(SCROLL_STEP_DP))
            },
            click = { bit ->
                if (hid == null) fixStatus() else {
                    button(bit, true)
                    pad.postDelayed({ button(bit, false) }, CLICK_MS)
                }
            },
            drag = { button(Trackpad.LEFT, it) },
        )
        pad.message.alpha = 0f
        pad.message.gravity = Gravity.CENTER
        pad.addView(pad.message, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER).apply { setMargins(dp(6f), dp(6f), dp(6f), dp(6f)) })
        pad.setOnHoverListener { _, e -> guardPointer(e, onPad = true) }
        // Its own window: Android cancels a finger's gesture when the mouse pointer enters the same window.
        padWindow = PopupWindow(pad).apply { isTouchModal = false; isClippingEnabled = false }
        fit = Fit().apply { fitsSystemWindows = true }
        return fit
    }

    /** Keyboard and trackpad at their design size. [compact] has larger, shorter labels, for when it is shown small. */
    private fun buildDeck(compact: Boolean): LinearLayout {
        modifierKeys.clear()
        legends.clear()
        touchable.clear()
        val keyboard = column().apply {
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
            background = shape(ColorStateList.valueOf(getColor(R.color.well)), getColor(R.color.well_edge), 10f)
            rows(windows, koreanKeys).forEach { row -> addRow(row.height, row.keys.map { keyView(it, row.height < 1f, compact) to it.width }) }
        }
        padSpace = View(this)
        return column().apply {
            addView(keyboard, LinearLayout.LayoutParams(MATCH_PARENT, 0, KEY_ROWS).apply { setMargins(dp(6f), dp(6f), dp(6f), dp(2f)) })
            addRow(PAD_ROWS, listOf(View(context) to 4.6f, padSpace to PAD_WIDTH, FrameLayout(context).apply { addView(gear()) } to 4.6f))
        }
    }

    private fun gear() = ImageView(this).apply {
        setImageDrawable(getDrawable(R.drawable.gear))
        contentDescription = "Preferences"
        alpha = 0.4f
        scaleType = ImageView.ScaleType.CENTER
        setOnClickListener { startActivity(Intent(context, SettingsActivity::class.java)) }
        var pressedAt = 0L
        touchable[this] = { down -> // A quick tap by itself: palms rest here.
            val now = SystemClock.uptimeMillis()
            if (down) pressedAt = now
            else if (fit.oneFinger && now - pressedAt < ViewConfiguration.getLongPressTimeout()) performClick()
        }
        isFocusable = false // Or our own hardware could press it.
        layoutParams = FrameLayout.LayoutParams(dp(48f), dp(48f), Gravity.TOP or Gravity.END)
    }

    /** Scales the whole deck, so labels and gaps too, to the largest size that fits, and sits it at the bottom. */
    private inner class Fit : ViewGroup(this@MainActivity) {
        private var built: Any? = null
        private var scale = 1f
        /** A floating window has no swipe bar whose space would keep the trackpad off the edge. */
        private val bottomGap get() = maxOf(paddingBottom, dp(10f))
        /** What each finger is on, by its id. Empty for one resting between or beside the keys. */
        private val touched = HashMap<Int, View>()
        /** No other finger has joined since the first one touched. */
        var oneFinger = true
            private set
        private val case = GradientDrawable().also { background = it }

        override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
            imeHeight = insets.getInsets(WindowInsets.Type.ime()).bottom
            post { placePad(scale) }
            return super.onApplyWindowInsets(insets)
        }

        /**
         * Every finger is followed by itself. Android's own way sends the later ones wherever the first one
         * went, so a palm beside the keys would swallow them, and one landing later would hold a key down.
         */
        override fun onInterceptTouchEvent(e: MotionEvent) = true

        @SuppressLint("ClickableViewAccessibility") // The keys' click listeners are the accessible equivalent.
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val id = e.getPointerId(e.actionIndex)
            if (e.actionMasked == MotionEvent.ACTION_DOWN) oneFinger = true else if (e.pointerCount > 1) oneFinger = false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> keyAt(e.getX(e.actionIndex), e.getY(e.actionIndex))?.let {
                    touched[id] = it
                    it.isPressed = true
                    touchable[it]?.invoke(true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> letGo(id)
                MotionEvent.ACTION_CANCEL -> touched.keys.toList().forEach(::letGo)
            }
            return true
        }

        private fun letGo(id: Int) {
            val key = touched.remove(id) ?: return
            key.isPressed = false
            // Two fingers on one key hold it until both are gone. A rebuilt keyboard has let go already.
            if (key !in touched.values) touchable[key]?.invoke(false)
        }

        /** The key there, or the nearest if that is the gap around it. */
        private fun keyAt(x: Float, y: Float): View? {
            val (left, top) = IntArray(2).also(::getLocationInWindow)
            val at = IntArray(2)
            fun distance(key: View): Float {
                key.getLocationInWindow(at)
                val dx = x - (at[0] - left)
                val dy = y - (at[1] - top)
                return hypot(dx - dx.coerceIn(0f, key.width * scale), dy - dy.coerceIn(0f, key.height * scale))
            }
            return touchable.keys.map { it to distance(it) }.minByOrNull { it.second }?.takeIf { it.second <= dp(GAP + 1) * scale }?.first
        }

        /** Light or dark may have changed. */
        override fun onConfigurationChanged(config: android.content.res.Configuration) {
            super.onConfigurationChanged(config)
            requestLayout()
        }

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec))
            val spaceX = (measuredWidth - paddingLeft - paddingRight).toFloat()
            val spaceY = (measuredHeight - paddingTop - bottomGap).toFloat()
            // The margins around the keys add 18 by 14.
            val width = dp(KEY_DP * ROW_WIDTH + 18f)
            var keyRows = KEY_ROWS
            var padRows = PAD_ROWS
            if (isInMultiWindowMode && splitSide() == null) { // Floating: taller or flatter, to fill the window.
                val fits = (spaceY * width / spaceX.coerceAtLeast(1f) - dp(14f)) / dp(KEY_DP)
                val stretch = (fits / (KEY_ROWS + PAD_ROWS)).coerceIn(MIN_STRETCH, MAX_STRETCH)
                keyRows *= stretch
                padRows = (padRows * stretch).coerceAtMost(PAD_WIDTH)
            }
            val height = dp(KEY_DP * (keyRows + padRows) + 14f)
            scale = minOf(spaceX / width, spaceY / height).coerceAtLeast(0.1f)
            val compact = scale < COMPACT_BELOW
            val night = resources.configuration.isNightModeActive
            val form = listOf(compact, night, windows, koreanKeys, resources.displayMetrics.density)
            if (form != built) {
                built = form
                releaseAll() // The keys being held are about to go.
                removeAllViews()
                addView(buildDeck(compact))
                pad.background = shape(ColorStateList.valueOf(getColor(R.color.pad)), getColor(R.color.key_edge), 6f)
                val ink = getColor(R.color.legend)
                pad.message.setTextColor(ink)
                pad.message.background = GradientDrawable().apply { setColor(ink and 0xFFFFFF or (0x1F shl 24)); cornerRadius = dp(100f).toFloat() }
                val darkIcons = APPEARANCE_LIGHT_NAVIGATION_BARS or APPEARANCE_LIGHT_STATUS_BARS
                window.insetsController?.setSystemBarsAppearance(if (night) 0 else darkIcons, darkIcons)
                showSticky()
                showCapsLock(capsLock)
            }
            val deck = getChildAt(0) as LinearLayout
            for ((i, rows) in listOf(keyRows, padRows).withIndex()) (deck.getChildAt(i).layoutParams as LinearLayout.LayoutParams).weight = rows
            deck.forceLayout()
            deck.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val deck = getChildAt(0)
            val x = paddingLeft + ((width - paddingLeft - paddingRight - deck.measuredWidth * scale) / 2).toInt()
            val y = height - bottomGap - (deck.measuredHeight * scale).toInt()
            deck.layout(x, y, x + deck.measuredWidth, y + deck.measuredHeight)
            deck.pivotX = 0f
            deck.pivotY = 0f
            deck.scaleX = scale
            deck.scaleY = scale
            post { placePad(scale) }
            // Space left above the keyboard fades to black, the more of it the darker.
            val empty = (y.toFloat() / height).coerceIn(0f, 1f)
            val top = ArgbEvaluator().evaluate((empty * 3).coerceAtMost(1f), getColor(R.color.case_top), getColor(R.color.space)) as Int
            case.setColors(intArrayOf(top, getColor(R.color.case_top), getColor(R.color.case_bottom)), floatArrayOf(0f, empty, 1f))
        }
    }

    private fun placePad(scale: Float) {
        if (!padSpace.isAttachedToWindow) return
        val (x, y) = IntArray(2).also(padSpace::getLocationInWindow)
        val width = (padSpace.width * scale).toInt()
        val full = (padSpace.height * scale).toInt()
        // Gboard shows a bar at the bottom in text fields: end above it. Its full keyboard would leave no trackpad at all.
        val free = padSpace.rootView.height - imeHeight - dp(10f) - y
        val height = if (free > full * 0.4) minOf(full, free) else full
        val size = scale.coerceIn(0.6f, 1f)
        pad.message.setTextSize(COMPLEX_UNIT_DIP, 14f * size)
        pad.message.setPadding(dp(14f * size), dp(7f * size), dp(14f * size), dp(7f * size))
        if (padWindow.isShowing) return padWindow.update(x, y, width, height)
        padWindow.width = width
        padWindow.height = height
        padWindow.showAtLocation(padSpace, Gravity.NO_GRAVITY, x, y)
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

    private fun keyView(key: Key, small: Boolean, compact: Boolean): View {
        if (key.below == null) return cap(key, small, compact)
        val halves = listOf(if (key.code == 0) View(this) else cap(key, true, compact), cap(key.below, true, compact))
        return column().apply {
            halves.forEachIndexed { i, half ->
                addView(half, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply {
                    setMargins(dp(GAP), if (i == 0) dp(GAP) else 1, dp(GAP), if (i == 0) 0 else dp(GAP))
                })
            }
        }
    }

    private fun cap(key: Key, small: Boolean, compact: Boolean) = TextView(this).apply {
        val symbolOnly = compact && key.side != 0 && '\n' in key.label
        val label = if (symbolOnly) key.label.substringBefore('\n') else key.label
        val corner = key.side != 0 && !symbolOnly
        val twoLines = '\n' in label
        val follows = key.code in LETTERS || twoLines && !corner
        if (follows) legends[key] = this
        text = if (follows) legend(key) else SpannableStringBuilder(label).apply {
            if (twoLines) setSpan(RelativeSizeSpan(1.3f), 0, 1, SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        contentDescription = key.name
        // Fixed to the key, not the font-size setting: larger text would be cut off.
        val size = if (label.length > 8) 11f to 12f else if (small || corner) 11f to 15f else if (twoLines) 15f to 17f else 18f to 23f
        setTextSize(COMPLEX_UNIT_DIP, if (compact) size.second else size.first)
        if (twoLines) setLineSpacing(dp(if (corner) 7f else if (compact) 0f else 3f).toFloat(), 1f)
        maxLines = if (twoLines) 2 else 1
        gravity = if (!corner) Gravity.CENTER else Gravity.BOTTOM or if (key.side < 0) Gravity.START else Gravity.END
        style(getColor(R.color.key), getColor(R.color.key_pressed))
        if (!corner) setPadding(0, 0, 0, 0)
        val isModifier = key.code >= FIRST_MODIFIER
        if (isModifier) modifierKeys[key.code] = this
        if (key.code == CAPS_LOCK) capsKey = this
        var code = key.code
        holdable { down ->
            if (key.name == LANGUAGE && typesItself()) {
                if (down) TypingService.korean = !TypingService.korean
                return@holdable showLanguage()
            }
            if (isModifier) sticky.modifier(key.code, down, pressed.all { it >= FIRST_MODIFIER }, SystemClock.uptimeMillis())
            else if (down) sticky.used()
            key.modifier?.let { press(it, down) }
            if (down) code = FN_KEYS[key.code].takeIf { FN in pressed + sticky.held } ?: key.code // Let go of what was pressed.
            press(code, down)
            if (isModifier) showSticky() else if (!down) spendSticky()
        }
    }

    /** Held exactly as long as the finger stays on it, like a real key. */
    private fun View.holdable(set: (down: Boolean) -> Unit) {
        setOnClickListener { set(true); set(false) }
        isFocusable = false // Or our own hardware would navigate and press these keys.
        touchable[this] = { down ->
            if (down && vibrate) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_PRESS)
            set(down)
        }
    }

    private fun TextView.style(fill: Int, pressed: Int) {
        setTextColor(getColor(R.color.legend))
        includeFontPadding = false
        setPadding(dp(6f), dp(5f), dp(6f), dp(6f))
        background = shape(
            ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf(android.R.attr.state_activated), intArrayOf()),
                intArrayOf(pressed, pressed, fill),
            ), getColor(R.color.key_edge), 6f
        )
    }

    /** The small green light in the caps lock key's corner. */
    private fun light() = LayerDrawable(arrayOf(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(getColor(R.color.caps_light)) })).apply {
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
        const val GAP = 2f
        val LETTERS = 0x04..0x1D
        const val PAD_ROWS = 3.2f
        const val PAD_WIDTH = 5.2f
        const val MIN_STRETCH = 0.8f
        const val MAX_STRETCH = 2.2f
        const val KEY_DP = 56f
        const val COMPACT_BELOW = 0.72f
        const val MAX_PUSH = 10f
        val KEY_ROWS = rows(windows = false, korean = true).sumOf { it.height.toDouble() }.toFloat()
        const val SHIZUKU = "moe.shizuku.privileged.api"
        const val SCROLL_STEP_DP = 16f
        const val CLICK_MS = 30L
    }
}
