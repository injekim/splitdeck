package app.foldkeys

/**
 * [code] is the USB HID keyboard usage; 0xE0..0xE7 are the modifiers. [hint] is the letter it
 * types in Korean. [side] puts the legend in a corner: -1 left, 1 right. A key with [below] shares its place
 * with a second one, each half height; code 0 leaves that half empty. [modifier] is held along with it.
 */
class Key(
    val label: String, val code: Int, val width: Float = 1f,
    val hint: String = "", val side: Int = 0, val name: String = label.replace('\n', ' '), val below: Key? = null,
    val modifier: Int? = null,
)

/** [height] is relative to the other rows. */
class KeyRow(val height: Float, val keys: List<Key>)

// Proportions measured from Apple's Magic Keyboard for iPad.
const val ROW_WIDTH = 14.3f

const val CAPS_LOCK = 0x39
const val FIRST_MODIFIER = 0xE0

/** Ours alone, never sent: a keyboard handles fn itself. What other keys type with it is as on a Mac laptop. */
const val FN = 0xE8
val FN_KEYS = mapOf(0x2A to 0x4C, 0x50 to 0x4A, 0x4F to 0x4D, 0x52 to 0x4B, 0x51 to 0x4E) // forward delete, home, end, page up, page down

private val SHIFTED_HANGUL = "ㅂㅈㄷㄱㅅㅐㅔ".zip("ㅃㅉㄸㄲㅆㅒㅖ").toMap()

/** The Latin and Korean letters [key] types now. Caps lock does nothing in Korean, and undoes shift in Latin, as on Android. */
fun typed(key: Key, shift: Boolean, caps: Boolean): Pair<String, String> =
    (if (shift != caps) key.label else key.label.lowercase()) to key.hint.map { if (shift) SHIFTED_HANGUL[it] ?: it else it }.joinToString("")

private fun shifted(pair: String, code: Int, width: Float = 1f) = Key("${pair[0]}\n${pair[1]}", code, width)

private fun slim(label: String, code: Int, name: String = label) = Key(label, code, ROW_WIDTH / 14, name = name)

// Control+Space is Android's own language switch. A real 한/영 key (0x90) does nothing on Android.
const val LANGUAGE = "한/영"
private val LANGUAGE_KEY = Key(LANGUAGE, 0x2C, side = -1, modifier = 0xE0)

/**
 * [windows]: Ctrl, Win and Alt in a Windows keyboard's order, and its names for other keys.
 * Without [korean], fn takes the place of 한/영.
 */
fun rows(windows: Boolean, korean: Boolean): List<KeyRow> {
    fun letters(latin: String, hangul: String) =
        latin.zip(hangul) { l, h -> Key("$l", 0x04 + (l - 'A'), hint = if (korean) "$h" else "") }.toTypedArray()
    return listOf(
        KeyRow(0.56f, listOf(slim("esc", 0x29), *Array(12) { slim("F${it + 1}", 0x3A + it) }, slim(if (windows) "del" else "⌦", 0x4C, "forward delete"))),
        KeyRow(1f, listOf(
            shifted("~`", 0x35, 0.9f), *Array(10) { shifted("${"!@#$%^&*()"[it]}${(it + 1) % 10}", 0x1E + it) },
            shifted("_-", 0x2D), shifted("+=", 0x2E), Key(if (windows) "backspace" else "delete", 0x2A, 1.4f, side = 1),
        )),
        KeyRow(1f, listOf(
            Key("tab", 0x2B, 1.4f, side = -1), *letters("QWERTYUIOP", "ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔ"),
            shifted("{[", 0x2F), shifted("}]", 0x30), shifted("|\\", 0x31, 0.9f),
        )),
        KeyRow(1f, listOf(
            Key("caps lock", CAPS_LOCK, 1.65f, side = -1), *letters("ASDFGHJKL", "ㅁㄴㅇㄹㅎㅗㅓㅏㅣ"),
            shifted(":;", 0x33), shifted("\"'", 0x34), Key(if (windows) "enter" else "return", 0x28, 1.65f, side = 1),
        )),
        KeyRow(1f, listOf(
            Key("shift", 0xE1, 2.15f, side = -1), *letters("ZXCVBNM", "ㅋㅌㅊㅍㅠㅜㅡ"),
            shifted("<,", 0x36), shifted(">.", 0x37), shifted("?/", 0x38), Key("shift", 0xE5, 2.15f, side = 1),
        )),
        KeyRow(1f, listOf(
            if (korean) LANGUAGE_KEY else Key("fn", FN, side = -1),
            *if (windows) arrayOf(Key("ctrl", 0xE0, side = -1), Key("⊞\nwin", 0xE3, side = -1), Key("alt", 0xE2, 1.15f, side = -1))
            else arrayOf(Key("⌃\ncontrol", 0xE0, side = -1), Key("⌥\noption", 0xE2, side = -1), Key("⌘\ncmd", 0xE3, 1.15f, side = -1)),
            Key("", 0x2C, 5f, name = "space"),
            *if (windows) arrayOf(Key("alt", 0xE6, 1.15f, side = 1), Key("ctrl", 0xE4, side = 1))
            else arrayOf(Key("⌘\ncmd", 0xE7, 1.15f, side = 1), Key("⌥\noption", 0xE6, side = 1)),
            Key("", 0, below = Key("◀", 0x50, name = "left")),
            Key("▲", 0x52, name = "up", below = Key("▼", 0x51, name = "down")), Key("", 0, below = Key("▶", 0x4F, name = "right")),
        )),
    )
}

/** What the ⌘ keys send. All but [COMMAND] keep Android from going to the home screen when one is pressed alone. */
enum class Command(private vararg val swaps: Pair<Int, Int>) {
    COMMAND, QUIET, CONTROL(0xE3 to 0xE0, 0xE7 to 0xE4), OPTION(0xE3 to 0xE2, 0xE7 to 0xE6, 0xE2 to 0xE3, 0xE6 to 0xE7);

    /** The reports that take the keyboard from [before] to [pressed], which come as drawn on the keys. */
    fun reports(before: Collection<Int>, pressed: Collection<Int>): List<ByteArray> {
        val old = before.map(::sent)
        val new = pressed.map(::sent)
        // Android goes home if nothing else was pressed along with it, so tap right control, which does nothing by itself.
        val masked = this != COMMAND && old.any { it in META && it !in new }
        return if (masked) listOf(old + 0xE4, old, new).map(::keyboardReport) else listOf(keyboardReport(new))
    }

    private fun sent(code: Int) = swaps.toMap()[code] ?: code

    private companion object { val META = setOf(0xE3, 0xE7) }
}

fun keyboardReport(pressed: Collection<Int>): ByteArray {
    val report = ByteArray(8)
    val (modifiers, keys) = (pressed - FN).partition { it >= FIRST_MODIFIER }
    modifiers.forEach { report[0] = (report[0].toInt() or (1 shl (it - FIRST_MODIFIER))).toByte() }
    keys.take(6).forEachIndexed { i, code -> report[2 + i] = code.toByte() }
    return report
}
