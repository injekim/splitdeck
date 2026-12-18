package app.splitdeck

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Point
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor.AutoCloseInputStream
import android.os.ParcelFileDescriptor.AutoCloseOutputStream
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import kotlin.math.abs

/**
 * Runs the app on an emulator without Shizuku, by getting the shell user from the test framework.
 * `adb shell am instrument -w app.splitdeck.test/app.splitdeck.Harness`, then use the app by touch.
 */
class Harness : Instrumentation() {
    override fun onCreate(args: Bundle?) = start()

    override fun onStart() {
        val report = keyboardReport(listOf(0xE0, 0xE3, 0x06))
        check(report.contentEquals(byteArrayOf(0b1001, 0, 6, 0, 0, 0, 0, 0))) { "control+command+C" }
        check(keyboardReport(listOf(FN, 0x4A)).contentEquals(byteArrayOf(0, 0, 0x4A, 0, 0, 0, 0, 0))) { "fn is not sent" }
        check((rows(false, true) + rows(true, false)).all { row -> abs(row.keys.sumOf { it.width.toDouble() } - ROW_WIDTH) < 0.001 }) { "key rows line up" }

        val q = rows(windows = false, korean = true)[2].keys[1]
        check(typed(q, shift = false, caps = false) == "q" to "ㅂ") { "plain" }
        check(typed(q, shift = true, caps = false) == "Q" to "ㅃ") { "shift" }
        check(typed(q, shift = false, caps = true) == "Q" to "ㅂ") { "caps lock" }
        check(typed(q, shift = true, caps = true) == "q" to "ㅃ") { "both" }
        checkSticky()
        checkCommand()
        val own = listOf(0, FN, CAPS_LOCK)
        check((rows(false, false) + rows(true, true)).flatMap { it.keys }.flatMap { listOf(it.code, it.below?.code ?: 0) }.all { (androidKey(it) == null) == (it in own) }) { "keys for the app" }
        check(androidKey(0x06) == KeyEvent.KEYCODE_C && androidKey(0x1E) == KeyEvent.KEYCODE_1 && androidKey(0x45) == KeyEvent.KEYCODE_F12) { "key codes" }
        check(metaState(listOf(0xE7, 0xE1, 0x06)) == KeyEvent.META_META_ON or KeyEvent.META_META_RIGHT_ON or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON) { "modifier state" }
        checkHangul()
        checkWords()
        val screen = Rect(0, 0, 1000, 2000)
        check(towardsOtherApp(Rect(0, 1010, 1000, 2000), screen) == Point(0, -1)) { "bottom half" }
        check(towardsOtherApp(Rect(0, 0, 1000, 990), screen) == Point(0, 1)) { "top half" }
        check(towardsOtherApp(Rect(510, 0, 1000, 2000), screen) == Point(-1, 0)) { "right half" }
        check(towardsOtherApp(Rect(100, 900, 800, 1500), screen) == null) { "floating" }
        check(towardsOtherApp(Rect(400, 60, 1000, 1980), screen) == null) { "tall floating" }

        startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(Long.MAX_VALUE)
    }

    override fun callActivityOnStart(activity: Activity) {
        super.callActivityOnStart(activity)
        if (activity !is MainActivity) return
        val shell = { command: String ->
            // It splits commands at spaces, so sh gets the script through stdin instead.
            val (output, input) = uiAutomation.executeShellCommandRw("sh")
            AutoCloseInputStream(output) to AutoCloseOutputStream(input).apply { write("$command\n".toByteArray()); flush() }
        }
        activity.connected(Hid(shell, activity::showCapsLock) { error("virtual hardware lost") })
    }

    private fun checkSticky() {
        val sticky = Sticky()
        fun tap(code: Int, at: Long, alone: Boolean = true) {
            sticky.modifier(code, true, alone, at)
            sticky.modifier(code, false, alone, at + 50)
        }
        tap(0xE3, 0); tap(0xE2, 1000)
        check(sticky.held == setOf(0xE3, 0xE2)) { "taps add up" }
        check(sticky.spend() && sticky.held.isEmpty()) { "the next key uses them up" }
        tap(0xE3, 0); tap(0xE3, 1000)
        check(sticky.held.isEmpty()) { "a second tap lets go" }
        tap(0xE3, 2000); tap(0xE3, 2200); sticky.spend()
        check(sticky.held == setOf(0xE3)) { "a double tap locks" }
        tap(0xE3, 9000)
        check(sticky.held.isEmpty()) { "a tap unlocks" }
        sticky.modifier(0xE3, true, true, 0); sticky.used(); sticky.modifier(0xE3, false, true, 100)
        sticky.modifier(0xE3, true, true, 1000); sticky.modifier(0xE3, false, true, 2000)
        tap(0xE0, 3000, alone = false)
        check(sticky.held.isEmpty()) { "held, used or tapped during another key: not sticky" }
        sticky.tap = Sticky.Tap.LOCK
        tap(0xE3, 10_000); sticky.spend()
        check(sticky.held == setOf(0xE3)) { "stays until tapped again" }
        tap(0xE3, 11_000)
        sticky.tap = Sticky.Tap.HOLD
        tap(0xE3, 12_000)
        check(sticky.held.isEmpty()) { "only while held" }
    }

    private fun checkWords() {
        for ((text, word) in mapOf("so teh" to "teh", "Teh" to "Teh", "(dont" to "dont", "my iPhnoe" to null, "NASA" to null, "a@teh" to null, "x.teh" to null, "한teh" to null, "정말 안뇽" to "안뇽", "ㅋㅋ안뇽" to null, "a" to null, "" to null))
            check(Autocorrect.wordAtEnd(text) == word) { "word in $text" }
        for ((text, ends) in mapOf("d " to true, "글 " to true, ") " to true, "  " to false, ". " to false, " " to false, "do" to false))
            check(Autocorrect.endsWord(text) == ends) { "period after '$text'" }
        for ((text, lone) in mapOf("i" to true, " i" to true, "hi" to false, "I" to false, ".i" to false)) check(Autocorrect.isLoneI(text) == lone) { "I in '$text'" }
        for ((type, suits) in mapOf(0x1 to true, 0x20001 to true, 0x81 to false, 0x91 to false, 0x11 to false, 0x80001 to false, 0x2 to false, 0 to false))
            check(Autocorrect.suits(EditorInfo().apply { inputType = type }) == suits) { "autocorrect in field type $type" }
    }

    private fun checkHangul() {
        fun type(letters: String) = Hangul().run { letters.map(::type).joinToString("") + text }
        for ((letters, text) in mapOf(
            "ㅎㅏㄴㄱㅡㄹㄴㅏㄹㅏ" to "한글나라", "ㄱㅏㅂㅅㅇㅣ" to "값이", "ㄱㅏㅂㅅㅣ" to "갑시", "ㅇㅗㅏㅆㅇㅓ" to "왔어", "ㅇㅡㅣㅅㅏ" to "의사",
            "ㄲㅏㄱㄱㅏ" to "깍가", "ㅋㅋㅋ" to "ㅋㅋㅋ", "ㅏㄴㅏ" to "ㅏ나", "ㅇㅏㄸㅏ" to "아따", "ㅎㅗㅏㄹㄱㄷㅗㅇ" to "홝동", "ㅠㅠ" to "ㅠㅠ",
        )) check(type(letters) == text) { "$letters: ${type(letters)}" }
        val hangul = Hangul().apply { "ㄷㅏㄹㄱ".forEach(::type) }
        check(List(4) { hangul.text.also { hangul.backspace() } } == listOf("닭", "달", "다", "ㄷ")) { "backspace" }
    }

    private fun checkCommand() {
        fun Command.modifiers(before: List<Int>, after: List<Int>) = reports(before, after).map { it[0].toInt() }
        check(Command.COMMAND.modifiers(listOf(0xE3), listOf()) == listOf(0)) { "command is left alone" }
        check(Command.QUIET.modifiers(listOf(0xE3), listOf()) == listOf(0b11000, 0b1000, 0)) { "quiet command taps right control first" }
        check(Command.CONTROL.modifiers(listOf(), listOf(0xE3, 0x06)) == listOf(1)) { "command sends control" }
        check(Command.OPTION.modifiers(listOf(), listOf(0xE3)) == listOf(4)) { "command sends option" }
        check(Command.OPTION.modifiers(listOf(), listOf(0xE2)) == listOf(8)) { "and option sends command" }
    }
}
