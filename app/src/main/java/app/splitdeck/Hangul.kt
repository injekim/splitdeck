package app.splitdeck

/** The Korean syllable being typed, kept as the letters pressed for it so that backspace can take back one at a time. */
class Hangul {
    private val letters = StringBuilder()
    val text: String get() = compose(letters) ?: ""

    /** Adds a letter. Returns what that finished: the syllable before it, if the letter starts a new one. */
    fun type(letter: Char): String {
        if (compose("$letters$letter") != null) {
            letters.append(letter)
            return ""
        }
        // A vowel takes the last consonant along: 한 + ㅏ is 하나.
        val moved = if (letter in VOWELS && letters.last() !in VOWELS) "${letters.last()}" else ""
        val finished = compose(letters.dropLast(moved.length)) ?: ""
        letters.clear().append(moved).append(letter)
        return finished
    }

    fun backspace() {
        letters.setLength(letters.length - 1)
    }

    fun clear() {
        letters.clear()
    }

    private companion object {
        const val INITIALS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
        const val VOWELS = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
        const val FINALS = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"
        val PAIRS = ("ㅗㅏㅘ ㅗㅐㅙ ㅗㅣㅚ ㅜㅓㅝ ㅜㅔㅞ ㅜㅣㅟ ㅡㅣㅢ " +
            "ㄱㅅㄳ ㄴㅈㄵ ㄴㅎㄶ ㄹㄱㄺ ㄹㅁㄻ ㄹㅂㄼ ㄹㅅㄽ ㄹㅌㄾ ㄹㅍㄿ ㄹㅎㅀ ㅂㅅㅄ").split(' ').associate { it.take(2) to it[2] }

        /** The one character [letters] make, or null if they don't make just one. */
        fun compose(letters: CharSequence): String? {
            val initial = letters.takeWhile { it !in VOWELS }
            val vowels = letters.drop(initial.length).takeWhile { it in VOWELS }
            val finals = letters.drop(initial.length + vowels.length)
            val vowel = single(vowels) ?: return if (vowels.isEmpty() && initial.length == 1) "$initial" else null
            if (initial.isEmpty()) return if (finals.isEmpty()) "$vowel" else null
            val final = if (finals.isEmpty()) 0 else FINALS.indexOf(single(finals) ?: return null)
            if (initial.length > 1 || final < 0) return null
            return "${'가' + (INITIALS.indexOf(initial[0]) * VOWELS.length + VOWELS.indexOf(vowel)) * FINALS.length + final}"
        }

        fun single(letters: CharSequence) = if (letters.length == 1) letters[0] else PAIRS["$letters"]
    }
}
