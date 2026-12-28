package com.deadliner.windows.platform

import com.deadliner.windows.notifications.*
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.time.Instant
import java.util.UUID

/** Windows.UI.Notifications ABI. All references belong to DesktopToasts' dedicated MTA thread. */
internal class WindowsToastCenter private constructor(
    private val objects: ToastComScope,
    private val notifier: Pointer,
    private val activator: WindowsToastActivation,
) : ToastCenter {
    override fun setting(): ToastSetting {
        val value = IntByReference()
        if (notifier.slot(8, value) < 0) return ToastSetting.UNKNOWN
        return when (value.value) {
            0 -> ToastSetting.ENABLED
            in 1..4 -> ToastSetting.DISABLED
            else -> ToastSetting.UNKNOWN
        }
    }

    override fun pending(): List<ToastReceipt> = buildList { visitScheduled { _, receipt -> add(receipt) } }

    override fun remove(receipts: Collection<ToastReceipt>) {
        val targets = receipts.groupingBy { it }.eachCount().toMutableMap()
        visitScheduled { pointer, receipt ->
            val count = targets[receipt] ?: return@visitScheduled
            checked("remove toast", notifier.slot(10, pointer))
            if (count == 1) targets.remove(receipt) else targets[receipt] = count - 1
        }
    }

    private fun visitScheduled(block: (Pointer, ToastReceipt) -> Unit) = visitScheduled(notifier, block)

    override fun schedule(item: PlannedToast) = send(item, scheduled = true)
    override fun show(item: PlannedToast) = send(item, scheduled = false)

    private fun send(item: PlannedToast, scheduled: Boolean) = ToastComScope().use { scope ->
        val instance = scope.reference("XML document") {
            ToastWinRT.api.RoActivateInstance(scope.hstring("Windows.Data.Xml.Dom.XmlDocument"), it)
        }
        val io = scope.query(instance, "6CD0E74E-EE65-4489-9EBF-CA43E87BA637")
        checked("load XML", io.slot(6, scope.hstring(ToastContent.xml(item))))
        val document = scope.query(instance, "F7F3A506-1E87-42D6-BCFB-B8C809FA5494")
        val receipt = ToastContent.receipt(item)
        val pointer: Pointer
        val tagged: Pointer
        if (scheduled) {
            val factory = scope.factory("ScheduledToastNotification", "E7BED191-0BB9-4189-8394-31761B476FD7")
            val at = maxOf(item.at, Instant.now().plusSeconds(1))
            pointer = scope.reference("scheduled toast") { factory.slot(6, document, ticks(at), it) }
            checked("set id", pointer.slot(10, scope.hstring(receipt.signature)))
            tagged = scope.query(pointer, SCHEDULED2)
        } else {
            val factory = scope.factory("ToastNotification", "04124B20-82C6-4229-B109-FD9ED4662B53")
            pointer = scope.reference("toast") { factory.slot(6, document, it) }
            tagged = scope.query(pointer, "9DFB9FD1-143A-490E-90BF-B9FBA7132DE7")
        }
        checked("set tag", tagged.slot(6, scope.hstring(receipt.tag)))
        checked("set group", tagged.slot(8, scope.hstring(receipt.group)))
        checked("deliver toast", notifier.slot(if (scheduled) 9 else 6, pointer))
    }

    override fun close() {
        try { activator.close() } finally { objects.close(); ToastWinRT.api.RoUninitialize() }
    }

    companion object {
        private const val SCHEDULED2 = "A66EA09C-31B4-43B0-B5DD-7A40E85363B1"
        internal fun ticks(at: Instant): Long = Math.addExact(Math.multiplyExact(at.epochSecond + 11_644_473_600, 10_000_000L), at.nano / 100L)
        internal fun instant(ticks: Long): Instant = Instant.ofEpochSecond(
            Math.floorDiv(ticks, 10_000_000L) - 11_644_473_600, Math.floorMod(ticks, 10_000_000L) * 100,
        )

        private fun visitScheduled(notifier: Pointer, block: (Pointer, ToastReceipt) -> Unit) = ToastComScope().use { scope ->
            val list = scope.reference("scheduled list") { notifier.slot(11, it) }
            val count = IntByReference()
            checked("list size", list.slot(7, count))
            // Some WinRT views are invalidated by a removal. Hold the objects until enumeration has finished.
            val entries = (0 until count.value).map { i ->
                val pointer = scope.reference("list entry") { list.slot(6, i, it) }
                ToastComScope().use { item ->
                    val tagged = item.query(pointer, SCHEDULED2)
                    val group = item.stringResult(tagged, 9)
                    val tag = item.stringResult(tagged, 7)
                    val id = item.stringResult(pointer, 11)
                    val time = LongByReference()
                    checked("delivery time", pointer.slot(7, time))
                    pointer to ToastReceipt(group, tag, id, instant(time.value))
                }
            }
            entries.forEach { (pointer, receipt) -> block(pointer, receipt) }
        }

        /**
         * Removes every scheduled toast of [appId] without registering anything (used before deleting the registration, so that
         * no reminder fires after the app's identity is gone).
         */
        fun removeAllScheduled(appId: String) {
            checked("initialize WinRT", ToastWinRT.api.RoInitialize(1))
            try {
                ToastComScope().use { objects ->
                    val manager = objects.factory("ToastNotificationManager", "50AC103F-D235-4598-BBEF-98FE4D1A3AD4")
                    val notifier = objects.reference("notifier") { manager.slot(7, objects.hstring(appId), it) }
                    visitScheduled(notifier) { pointer, _ -> checked("remove toast", notifier.slot(10, pointer)) }
                }
            } finally { ToastWinRT.api.RoUninitialize() }
        }

        fun open(onActivation: (String) -> Unit): WindowsToastCenter? {
            val command = ToastRegistration.launchCommand() ?: return null
            checked("initialize WinRT", ToastWinRT.api.RoInitialize(1))
            val objects = ToastComScope()
            try {
                ToastRegistration.ensure(command)
                val manager = objects.factory("ToastNotificationManager", "50AC103F-D235-4598-BBEF-98FE4D1A3AD4")
                val notifier = objects.reference("notifier") { manager.slot(7, objects.hstring(command.profile.appId), it) }
                return WindowsToastCenter(objects, notifier, WindowsToastActivation(command.profile, onActivation))
            } catch (e: Throwable) {
                objects.close()
                ToastWinRT.api.RoUninitialize()
                throw e
            }
        }
    }
}

internal class ToastNativeException(step: String, status: Int) :
    IllegalStateException("$step returned 0x${status.toUInt().toString(16)}")

internal fun checked(step: String, status: Int) {
    if (status < 0) throw ToastNativeException(step, status)
}

internal fun Pointer.slot(index: Int, vararg args: Any?): Int {
    val function = getPointer(0).getPointer(index * Native.POINTER_SIZE.toLong())
    return Function.getFunction(function, Function.ALT_CONVENTION).invokeInt(arrayOf(this, *args))
}

internal fun toastGuid(value: String): Memory {
    val uuid = UUID.fromString(value)
    return Memory(16).apply {
        setInt(0, (uuid.mostSignificantBits ushr 32).toInt())
        setShort(4, (uuid.mostSignificantBits ushr 16).toShort())
        setShort(6, uuid.mostSignificantBits.toShort())
        repeat(8) { setByte(8L + it, (uuid.leastSignificantBits ushr (56 - it * 8)).toByte()) }
    }
}

internal interface ToastWinRT : StdCallLibrary {
    fun RoInitialize(type: Int): Int
    fun RoUninitialize()
    fun RoGetActivationFactory(name: Pointer?, iid: Pointer, out: PointerByReference): Int
    fun RoActivateInstance(name: Pointer?, out: PointerByReference): Int
    fun WindowsCreateString(value: WString, length: Int, out: PointerByReference): Int
    fun WindowsGetStringRawBuffer(value: Pointer?, length: IntByReference): Pointer?
    fun WindowsDeleteString(value: Pointer?): Int
    companion object { val api: ToastWinRT by lazy { Native.load("combase", ToastWinRT::class.java) } }
}

internal interface ToastOle : StdCallLibrary {
    fun CoRegisterClassObject(clsid: Pointer, factory: Pointer, context: Int, flags: Int, cookie: IntByReference): Int
    fun CoRevokeClassObject(cookie: Int): Int
    fun CoCreateInstance(clsid: Pointer, outer: Pointer?, context: Int, iid: Pointer, out: PointerByReference): Int

    companion object { val api: ToastOle by lazy { Native.load("ole32", ToastOle::class.java) } }
}

internal class ToastComScope : AutoCloseable {
    private val cleanup = ArrayDeque<() -> Unit>()
    fun reference(step: String, get: (PointerByReference) -> Int): Pointer {
        val out = PointerByReference()
        checked(step, get(out))
        val value = requireNotNull(out.value)
        cleanup.addFirst { value.slot(2) }
        return value
    }
    fun query(pointer: Pointer, iid: String): Pointer = toastGuid(iid).use { guid ->
        reference("query interface") { pointer.slot(0, guid, it) }
    }
    fun factory(name: String, iid: String): Pointer = toastGuid(iid).use { guid ->
        reference("toast factory") { ToastWinRT.api.RoGetActivationFactory(hstring("Windows.UI.Notifications.$name"), guid, it) }
    }
    fun hstring(value: String): Pointer? {
        val out = PointerByReference()
        checked("create string", ToastWinRT.api.WindowsCreateString(WString(value), value.length, out))
        val str = out.value
        if (str != null) cleanup.addFirst { ToastWinRT.api.WindowsDeleteString(str) }
        return str
    }
    fun stringResult(obj: Pointer, index: Int): String {
        val out = PointerByReference()
        checked("read toast property", obj.slot(index, out))
        val str = out.value ?: return ""
        return try {
            val length = IntByReference()
            ToastWinRT.api.WindowsGetStringRawBuffer(str, length)?.getCharArray(0, length.value)?.concatToString().orEmpty()
        } finally { ToastWinRT.api.WindowsDeleteString(str) }
    }
    override fun close() { while (cleanup.isNotEmpty()) cleanup.removeFirst()() }
}
