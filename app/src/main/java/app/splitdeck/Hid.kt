package app.splitdeck

import rikka.shizuku.Shizuku
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.concurrent.thread

const val KEYBOARD_NAME = "splitdeck Keyboard"

/**
 * A virtual keyboard and mouse, plugged in through Linux's /dev/uhid. Only the shell user may open
 * that, so [shell] runs the command as that user and returns its stdout and stdin. Closing stdin unplugs
 * them. Android reports its caps lock state to [onCapsLock], as it would to a real keyboard's light.
 */
class Hid(
    private val shell: (command: String) -> Pair<InputStream, OutputStream>,
    private val onCapsLock: (on: Boolean) -> Unit,
    private val onLost: () -> Unit,
) {
    private val writer = Executors.newSingleThreadExecutor()
    private lateinit var keyboard: OutputStream
    private lateinit var mouse: OutputStream

    init {
        run {
            keyboard = plug(KEYBOARD_NAME, 1, KEYBOARD_DESCRIPTOR)
            mouse = plug("splitdeck Mouse", 2, MOUSE_DESCRIPTOR)
        }
    }

    fun keyboard(report: ByteArray) = run { keyboard.event(UHID_INPUT2) { putShort(report.size.toShort()).put(report) } }
    fun mouse(report: ByteArray) = run { mouse.event(UHID_INPUT2) { putShort(report.size.toShort()).put(report) } }

    /** Runs [command] as the shell user. */
    fun command(command: String) = run { shell(command) }

    fun close() {
        run { keyboard.close(); mouse.close() }
        writer.shutdown()
    }

    private fun run(task: () -> Unit) = writer.execute {
        try {
            task()
        } catch (_: Exception) { // Shizuku stopped or refused: whatever the cause, the hardware is gone.
            onLost()
        }
    }

    private fun plug(name: String, product: Int, descriptor: ByteArray): OutputStream {
        // One device is one open file, so both directions share fd 3. The reader must die too, or it stays plugged in.
        val (fromKernel, toKernel) = shell("exec 3<>/dev/uhid; dd bs=$READ_SIZE <&3 2>/dev/null & dd bs=$EVENT_SIZE >&3; kill $!")
        thread(isDaemon = true) { listen(fromKernel) }
        return toKernel.also {
            it.event(UHID_CREATE2) {
                // struct uhid_create2_req: name[128] phys[64] uniq[64] size bus vendor product version country data
                put(name.toByteArray()).position(4 + 128 + 64 + 64)
                putShort(descriptor.size.toShort()).putShort(BUS_VIRTUAL)
                putInt(0).putInt(product).putInt(0).putInt(0).put(descriptor)
            }
        }
    }

    private fun listen(events: InputStream) = try {
        val event = ByteArray(READ_SIZE)
        val input = DataInputStream(events)
        while (true) {
            input.readFully(event)
            if (ByteBuffer.wrap(event).order(ByteOrder.nativeOrder()).int == UHID_OUTPUT) onCapsLock(event[4].toInt() and CAPS_LIGHT != 0)
        }
    } catch (_: IOException) { // Unplugged.
    }

    /** The kernel wants one event per write. Pipes pass blocks this small on whole, so dd keeps them apart. */
    private fun OutputStream.event(type: Int, fill: ByteBuffer.() -> Unit) {
        write(ByteBuffer.allocate(EVENT_SIZE).order(ByteOrder.nativeOrder()).putInt(type).apply(fill).array())
        flush()
    }

    private companion object {
        const val EVENT_SIZE = 512
        const val READ_SIZE = 16 // The kernel cuts each event to this: type, then the light bits.
        const val UHID_OUTPUT = 6
        const val CAPS_LIGHT = 2
        const val UHID_CREATE2 = 11
        const val UHID_INPUT2 = 12
        const val BUS_VIRTUAL: Short = 6

        fun bytes(hex: String) = hex.split(' ').map { it.toInt(16).toByte() }.toByteArray()

        // Report: modifier bits, 0, then up to six pressed keys. Output: the five standard lights, as bits.
        val KEYBOARD_DESCRIPTOR = bytes(
            "05 01 09 06 A1 01 05 07 19 E0 29 E7 15 00 25 01 75 01 95 08 81 02 " +
                "75 08 95 01 81 01 05 08 19 01 29 05 75 01 95 05 91 02 75 03 95 01 91 01 05 07 19 00 29 91 15 00 26 91 00 75 08 95 06 81 00 C0"
        )

        // Report: button bits, dx, dy, wheel.
        val MOUSE_DESCRIPTOR = bytes(
            "05 01 09 02 A1 01 09 01 A1 00 05 09 19 01 29 03 15 00 25 01 95 03 75 01 81 02 " +
                "95 01 75 05 81 01 05 01 09 30 09 31 09 38 15 81 25 7F 75 08 95 03 81 06 C0 C0"
        )
    }
}

/**
 * shortcut: newProcess is private in Shizuku's API, which wants a UserService instead, but those
 * crash on Android 17 (RikkaApps/Shizuku#2800). Move to a UserService once that is fixed.
 */
fun shizukuShell(command: String): Pair<InputStream, OutputStream> {
    val array = Array<String>::class.java
    val newProcess = Shizuku::class.java.getDeclaredMethod("newProcess", array, array, String::class.java)
    newProcess.isAccessible = true
    val process = newProcess.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
    return process.inputStream to process.outputStream
}
