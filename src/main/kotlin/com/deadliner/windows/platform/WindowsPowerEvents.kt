package com.deadliner.windows.platform

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.lang.ref.Reference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/** Windows 8+ user-mode suspend/resume callback. Unlocking the screen does not generate a resume event. */
class WindowsPowerEvents : PowerEvents {
    internal interface SubscriptionCallback : StdCallLibrary.StdCallCallback {
        fun invoke(context: Pointer?, type: Int, setting: Pointer?): Int
    }

    /** DEVICE_NOTIFY_SUBSCRIBE_PARAMETERS from powrprof.h. */
    @Structure.FieldOrder("callback", "context")
    internal class SubscriptionParameters : Structure() {
        @JvmField var callback: SubscriptionCallback? = null
        @JvmField var context: Pointer? = null
    }

    @Suppress("FunctionName")
    private interface PowerProfile : StdCallLibrary {
        fun PowerRegisterSuspendResumeNotification(flags: Int, parameters: Pointer, handle: PointerByReference): Int
        fun PowerUnregisterSuspendResumeNotification(handle: Pointer): Int
    }

    override fun subscribe(onSuspend: () -> Unit, onResume: () -> Unit): AutoCloseable {
        if (!isWindows) return AutoCloseable {}
        val active = AtomicBoolean(true)
        val parameters = SubscriptionParameters()
        parameters.callback = object : SubscriptionCallback {
            override fun invoke(context: Pointer?, type: Int, setting: Pointer?): Int {
                if (active.get()) {
                    when (type) {
                        0x0004 -> onSuspend() // PBT_APMSUSPEND
                        0x0012 -> onResume()  // PBT_APMRESUMEAUTOMATIC; PBT_APMRESUMESUSPEND can be a second event.
                    }
                }
                return 0
            }
        }
        val output = PointerByReference()
        val api = try {
            val library = Native.load("PowrProf", PowerProfile::class.java)
            parameters.write()
            if (library.PowerRegisterSuspendResumeNotification(2, parameters.pointer, output) == 0) library else null
        } catch (_: LinkageError) {
            null
        } catch (_: RuntimeException) {
            null
        }
        val handle = output.value
        if (api == null || handle == null) {
            System.err.println("[WARN][sync] Windows suspend/resume registration unavailable")
            return AutoCloseable {}
        }
        return AutoCloseable {
            if (active.compareAndSet(true, false)) {
                if (api.PowerUnregisterSuspendResumeNotification(handle) != 0) {
                    // The OS may still call it; keep the inert trampoline alive for the life of this process.
                    retained.add(parameters)
                }
                Reference.reachabilityFence(parameters)
            }
        }
    }

    private companion object {
        val retained = CopyOnWriteArrayList<SubscriptionParameters>()
    }
}
