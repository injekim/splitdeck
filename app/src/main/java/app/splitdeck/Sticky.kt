package app.splitdeck

/**
 * Modifiers that stay down after a tap, for typing with one hand. One tap holds it for the next key or
 * click, a double tap locks it, another tap lets go. Holding a modifier with another key changes nothing.
 */
class Sticky {
    /** What a tap does: hold it for the next key, hold it until the next tap, or nothing. */
    enum class Tap { NEXT, LOCK, HOLD }

    var tap = Tap.NEXT
    private val latched = LinkedHashMap<Int, Long>()
    private val tapping = HashMap<Int, Long>()
    val locked = LinkedHashSet<Int>()
    val held: Set<Int> get() = latched.keys + locked

    /** [alone]: no other key is down, or it is being used as a normal modifier already. */
    fun modifier(code: Int, down: Boolean, alone: Boolean, now: Long) {
        if (down) {
            if (alone) tapping[code] = now
            return
        }
        val start = tapping.remove(code) ?: return
        if (tap == Tap.HOLD || now - start > TAP_MS) return
        val latchedAt = latched.remove(code)
        when {
            locked.remove(code) -> {}
            tap == Tap.LOCK -> locked += code
            latchedAt == null -> latched[code] = now
            start - latchedAt < DOUBLE_TAP_MS -> locked += code
        }
    }

    /** Another key, click or pointer move: modifiers under a finger right now are being held, not tapped. */
    fun used() = tapping.clear()

    /** That key or click is over. True if this let go of any modifier. */
    fun spend(): Boolean = latched.isNotEmpty().also { latched.clear() }

    fun clear() {
        latched.clear()
        tapping.clear()
        locked.clear()
    }

    private companion object {
        const val TAP_MS = 400L
        const val DOUBLE_TAP_MS = 300L
    }
}
