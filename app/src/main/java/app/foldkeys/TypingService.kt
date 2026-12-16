package app.foldkeys

import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager

/**
 * Android's keyboard app while FoldKeys is on the screen. It shows nothing: English keys go to the app as they
 * are, Korean ones are put together here. Gboard keeps a Korean word open until a space, and remote desktops
 * don't send what is still open.
 */
class TypingService : InputMethodService() {
    private val syllable = Hangul()
    private val taken = HashSet<Int>()
    private var autocorrect: Autocorrect? = null
    /** What a remote computer already has of the open syllable. */
    private var sent = ""
    private val remote get() = currentInputEditorInfo?.packageName?.startsWith(JUMP) == true

    override fun onCreate() {
        super.onCreate()
        current = this
    }

    override fun onDestroy() {
        current = null
        autocorrect?.close()
        super.onDestroy()
    }

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return false
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        super.onStartInput(info, restarting)
        forget()
        autocorrect?.close()
        autocorrect = if (correcting && !remote && Autocorrect.suits(info)) Autocorrect(this, ::getCurrentInputConnection) else null
        if (!inUse) goBack() // Left selected by a crash, an update or a restart: without FoldKeys there is nothing to type with.
    }

    override fun onFinishInput() {
        forget()
        super.onFinishInput()
    }

    /** The cursor was put somewhere else. */
    override fun onUpdateSelection(oldStart: Int, oldEnd: Int, start: Int, end: Int, openStart: Int, openEnd: Int) {
        super.onUpdateSelection(oldStart, oldEnd, start, end, openStart, openEnd)
        if (openEnd >= 0 && (start != openEnd || end != openEnd)) finish()
    }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (KeyEvent.isModifierKey(code)) return super.onKeyDown(code, e)
        // Without a text field, as in games, keys are keys.
        val typing = korean && (remote || (currentInputEditorInfo?.inputType ?: 0) != 0) && !e.isCtrlPressed && !e.isAltPressed && !e.isMetaPressed
        val key = LETTERS[code - KeyEvent.KEYCODE_A].takeIf { typing }
        when {
            key != null -> show(syllable.type(typed(key, e.isShiftPressed, caps = false).second[0]))
            typing && code == KeyEvent.KEYCODE_DEL && syllable.text.isNotEmpty() -> {
                syllable.backspace()
                show("")
            }
            code == KeyEvent.KEYCODE_DEL && e.hasNoModifiers() && autocorrect?.undo() == true -> {}
            else -> {
                endSyllable()
                val typed = e.getUnicodeChar(e.metaState and KeyEvent.META_CTRL_MASK.inv()).toChar()
                if (!e.isCtrlPressed && !e.isMetaPressed && typed in " .,!?;:)\"") autocorrect?.finishWord(typed)
                else autocorrect?.forget(moved = typed == '\u0000' || typed == '\n' || e.isCtrlPressed || e.isMetaPressed || code == KeyEvent.KEYCODE_DEL)
                return super.onKeyDown(code, e)
            }
        }
        taken += code
        return true
    }

    override fun onKeyUp(code: Int, e: KeyEvent) = taken.remove(code) || super.onKeyUp(code, e)

    private fun show(finished: String) {
        val app = currentInputConnection ?: return
        val open = syllable.text
        if (remote) { // It only takes finished text, so replace that as the syllable grows.
            val new = finished + open
            val kept = if (new.startsWith(sent)) sent.length else 0
            if (kept < sent.length) app.deleteSurroundingText(sent.length, 0)
            if (kept < new.length) app.commitText(new.substring(kept), 1)
            sent = open
            return
        }
        app.beginBatchEdit()
        if (finished.isNotEmpty()) app.commitText(finished, 1)
        app.setComposingText(open, 1)
        app.endBatchEdit()
    }

    /** The cursor is about to move: what is typed next has nothing to do with what is before it. */
    fun finish() {
        autocorrect?.forget(moved = true)
        endSyllable()
    }

    private fun endSyllable() {
        if (syllable.text.isNotEmpty() && !remote) currentInputConnection?.finishComposingText()
        forget()
    }

    private fun forget() {
        syllable.clear()
        sent = ""
    }

    private fun goBack() {
        val usual = getSharedPreferences(STATE, MODE_PRIVATE).getString(USUAL, null)
        try {
            if (usual != null) return switchInputMethod(usual)
        } catch (_: RuntimeException) { // It was uninstalled or turned off since.
        }
        if (!switchToPreviousInputMethod()) getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }

    companion object {
        const val ID = "app.foldkeys/.TypingService"
        const val STATE = "typing"
        /** The keyboard app to go back to. */
        const val USUAL = "usual"
        // shortcut: the only remote desktop app known to hold open text back, add others when they turn up.
        private const val JUMP = "com.p5sys.jump"
        private val LETTERS = rows(windows = false, korean = true).flatMap { it.keys }.filter { it.hint.isNotEmpty() }.associateBy { it.code - 0x04 }

        var current: TypingService? = null
            private set
        var korean = false
            set(value) {
                current?.finish()
                field = value
            }
        var correcting = true
        /** FoldKeys is on the screen. Once it isn't, the usual keyboard app comes back. */
        var inUse = false
            set(value) {
                field = value
                if (!value) current?.goBack()
            }
    }
}
