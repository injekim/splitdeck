package app.foldkeys

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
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

        startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(Long.MAX_VALUE)
    }

    override fun callActivityOnStart(activity: Activity) {
        super.callActivityOnStart(activity)
        val shell = { command: String -> AutoCloseOutputStream(uiAutomation.executeShellCommandRw(command)[1]) }
        (activity as MainActivity).connected(Hid(shell) { error("virtual hardware lost") })
    }
}
