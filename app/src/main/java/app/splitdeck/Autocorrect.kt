package app.splitdeck

import android.content.Context
import android.text.InputType.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.textservice.SentenceSuggestionsInfo
import android.view.textservice.SpellCheckerSession
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo
import android.view.textservice.TextServicesManager
import java.util.Locale

/**
 * Help while writing in a text field. Words are corrected as they are finished, with what the phone's spell
 * checker is sure of: it decides which languages there are.
 */
class Autocorrect(private val context: Context, private val app: () -> InputConnection?) : SpellCheckerSession.SpellCheckerSessionListener {
    private val english = checker(Locale.getDefault().takeIf { it.language == "en" } ?: Locale.US)
    private val korean = checker(Locale.KOREA)
    /** The text being asked about, up to the character that ended its last word. */
    private var asked = ""
    /** The last correction and what was typed, until the next key. */
    private var correction: Pair<String, String>? = null
    /** The word last taken back, to leave alone from then on. */
    private var kept = ""

    private fun checker(language: Locale) = if (!TypingService.correcting) null else context.getSystemService(TextServicesManager::class.java)?.newSpellCheckerSession(null, language, this, false)

    /** The character [end] is about to finish a word. */
    fun finishWord(end: Char) {
        correction = null
        asked = ""
        val text = app()?.getTextBeforeCursor(LONGEST, 0)?.toString()?.substringAfterLast('\n') ?: return
        val word = wordAtEnd(text) ?: return
        asked = text + end
        (if (isKorean(word)) korean else english)?.getSentenceSuggestions(arrayOf(TextInfo(text)), 1)
    }

    override fun onGetSentenceSuggestions(results: Array<out SentenceSuggestionsInfo?>?) {
        val found = results?.firstOrNull() ?: return
        // Some mistakes only show with the word after them: "teh" alone could be "tech".
        for (i in found.suggestionsCount - 1 downTo maxOf(0, found.suggestionsCount - 2)) {
            val about = found.getSuggestionsInfoAt(i) ?: continue
            val sure = about.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_HAS_RECOMMENDED_SUGGESTIONS != 0
            if (sure && about.suggestionsCount > 0 && correct(found.getOffsetAt(i), found.getLengthAt(i), about.getSuggestionAt(0))) return
        }
    }

    private fun correct(start: Int, length: Int, suggestion: String): Boolean {
        val end = start + length
        if (start < 0 || end >= asked.length) return false // An answer to an older question.
        if (suggestion.isBlank()) return false // Samsung Keyboard's checker says this about every word.
        val word = asked.substring(start, end)
        if (wordAtEnd(asked.substring(0, end)) != word || word == kept || isKorean(word) != isKorean(suggestion)) return false
        val better = if (word[0].isUpperCase()) suggestion.replaceFirstChar(Char::uppercase) else suggestion
        if (better == word || better.drop(1).any(Char::isUpperCase)) return false
        // More may have been typed while waiting for this.
        val typed = asked.substring(start)
        val before = app()?.getTextBeforeCursor(LONGEST, 0)?.toString() ?: return false
        val at = before.lastIndexOf(typed)
        if (at < 0) return false
        val old = before.substring(at)
        val new = better + old.substring(length)
        replace(old, new)
        if (old == typed) correction = new to old
        return true
    }

    /** A second space after a word: makes the two a period and a space. */
    fun endSentence(): Boolean {
        if (!endsWord(app()?.getTextBeforeCursor(2, 0) ?: return false)) return false
        replace(" ", ". ")
        correction = ". " to "  "
        return true
    }

    /** Types [end] after the word "i", made a capital. Both at once, or the app could put [end] first. */
    fun capitalI(end: Char): Boolean {
        if (end !in " ,!?" || kept == "i" || !isLoneI(app()?.getTextBeforeCursor(2, 0) ?: return false)) return false
        replace("i", "I$end")
        correction = "I$end" to "i$end"
        return true
    }

    /** Backspace right after a correction takes that back instead. */
    fun undo(): Boolean {
        val (new, old) = correction ?: return false
        correction = null
        if (app()?.getTextBeforeCursor(new.length, 0)?.toString() != new) return false
        replace(new, old)
        if (isLetter(old[0])) kept = old.takeWhile(::isLetter)
        return true
    }

    /** Another key or a click: too late to undo, and to correct if [moved]. */
    fun forget(moved: Boolean) {
        correction = null
        if (moved) asked = ""
    }

    fun close() {
        english?.close()
        korean?.close()
    }

    private fun replace(old: String, new: String) = app()?.run {
        beginBatchEdit()
        deleteSurroundingText(old.length, 0)
        commitText(new, 1)
        endBatchEdit()
    }

    @Deprecated("Not called for sentences")
    override fun onGetSuggestions(results: Array<out SuggestionsInfo?>?) {
    }

    companion object {
        private const val LONGEST = 100
        private val NOT_PROSE = setOf(
            TYPE_TEXT_VARIATION_PASSWORD, TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, TYPE_TEXT_VARIATION_WEB_PASSWORD,
            TYPE_TEXT_VARIATION_URI, TYPE_TEXT_VARIATION_EMAIL_ADDRESS, TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, TYPE_TEXT_VARIATION_FILTER,
        )

        private val HANGUL = '가'..'힣'

        private fun isLetter(char: Char) = char in 'a'..'z' || char in 'A'..'Z' || char == '\'' || char == '’' || char in HANGUL

        private fun isKorean(word: String) = word.any { it in HANGUL }

        /** A text field for writing in, not for passwords, addresses or whatever else asks to be left alone. */
        fun suits(field: EditorInfo?): Boolean {
            val type = field?.inputType ?: return false
            return type and TYPE_MASK_CLASS == TYPE_CLASS_TEXT && type and TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0 && type and TYPE_MASK_VARIATION !in NOT_PROSE
        }

        fun endsWord(text: CharSequence) = text.length == 2 && text[1] == ' ' && (text[0].isLetterOrDigit() || text[0] in ")\"'”’")

        fun isLoneI(text: CharSequence) = text.endsWith("i") && (text.length == 1 || text[0].isWhitespace())

        /** The plain word [text] ends in. Null for names like iPhone or NASA, and for parts of addresses and the like. */
        fun wordAtEnd(text: CharSequence): String? {
            val word = text.takeLastWhile(::isLetter).toString()
            val before = text.getOrNull(text.length - word.length - 1)
            val plain = word.none { it in HANGUL } || word.all { it in HANGUL }
            return word.takeIf { plain && word.length >= 2 && word.drop(1).none(Char::isUpperCase) && (before == null || before.isWhitespace() || before in "(\"“‘-") }
        }
    }
}
