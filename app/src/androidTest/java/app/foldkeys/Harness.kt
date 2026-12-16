package app.foldkeys

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Point
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor.AutoCloseInputStream
import android.os.ParcelFileDescriptor.AutoCloseOutputStream
import kotlin.math.abs

/**
 * Runs the app on an emulator without Shizuku, by getting the shell user from the test framework.
 * `adb shell am instrument -w app.foldkeys.test/app.foldkeys.Harness`, then use the app by touch.
 */
class Harness : Instrumentation() {
    override fun onCreate(args: Bundle?) = start()

    override fun onStart() {
        val report = keyboardReport(listOf(0xE0, 0xE3, 0x06))
        check(report.contentEquals(byteArrayOf(0b1001, 0, 6, 0, 0, 0, 0, 0))) { "control+command+C" }
        check(ROWS.all { row -> abs(row.keys.sumOf { it.width.toDouble() } - ROW_WIDTH) < 0.001 }) { "key rows line up" }

        checkSticky()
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
        val shell = { command: String ->
            // It splits commands at spaces, so sh gets the script through stdin instead.
            val (output, input) = uiAutomation.executeShellCommandRw("sh")
            AutoCloseInputStream(output) to AutoCloseOutputStream(input).apply { write("$command\n".toByteArray()); flush() }
        }
        activity as MainActivity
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
    }
}
