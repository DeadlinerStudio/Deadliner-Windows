package com.deadliner.windows.platform

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.CallbackThreadInitializer
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** IClassFactory and INotificationActivationCallback for the unpackaged application's registered CLSID. */
internal class WindowsToastActivation(private val profile: WindowsProfile, private val onActivation: (String) -> Unit) : AutoCloseable {
    private fun interface Query : Callback { fun invoke(self: Pointer, iid: Pointer, out: Pointer): Int }
    private fun interface Ref : Callback { fun invoke(self: Pointer): Int }
    private fun interface Create : Callback { fun invoke(self: Pointer, outer: Pointer?, iid: Pointer, out: Pointer): Int }
    private fun interface Lock : Callback { fun invoke(self: Pointer, lock: Int): Int }
    private fun interface Activate : Callback { fun invoke(self: Pointer, appId: Pointer?, arguments: Pointer?, data: Pointer?, count: Int): Int }

    // x64 Windows uses a single calling convention. Pin the Kotlin callbacks, table and native instance together.
    private class ComObject(val callbacks: List<Callback>) {
        private val table = Memory(Native.POINTER_SIZE.toLong() * callbacks.size).apply {
            callbacks.forEachIndexed { index, cb -> setPointer(index * Native.POINTER_SIZE.toLong(), CallbackReference.getFunctionPointer(cb)) }
        }
        val pointer = Memory(Native.POINTER_SIZE.toLong()).apply { setPointer(0, table) }
    }

    private val refs = AtomicInteger()
    @Volatile private var revoked = false
    private val addRef = Ref { refs.incrementAndGet() }
    private val release = Ref {
        val n = refs.decrementAndGet()
        if (n == 0 && revoked) live.remove(this)
        n
    }

    private fun query(allowed: ByteArray) = Query { self, iid, out ->
        val requested = iid.getByteArray(0, 16)
        if (requested.contentEquals(IUNKNOWN) || requested.contentEquals(allowed)) {
            refs.incrementAndGet()
            out.setPointer(0, self)
            0
        } else {
            out.setPointer(0, null)
            E_NOINTERFACE
        }
    }

    private val activationQuery = query(ACTIVATION)
    private val activate = Activate { _, appId, arguments, _, _ ->
        try {
            if (appId?.getWideString(0) == profile.appId && !revoked)
                onActivation(arguments?.getWideString(0).orEmpty())
            0
        } catch (_: Throwable) { E_FAIL }
    }.also { Native.setCallbackThreadInitializer(it, CallbackThreadInitializer(true, false, "deadliner-toast-activation")) }

    private val activationObject = ComObject(listOf(activationQuery, addRef, release, activate))
    private val create = Create { _, outer, iid, out ->
        out.setPointer(0, null)
        if (outer != null) CLASS_E_NOAGGREGATION else activationQuery.invoke(activationObject.pointer, iid, out)
    }
    private val factory = ComObject(listOf(query(CLASS_FACTORY), addRef, release, create, Lock { _, _ -> 0 }))
    private val cookie = IntByReference()

    init {
        toastGuid(profile.clsid).use { clsid ->
            checked("register toast activation", ToastOle.api.CoRegisterClassObject(clsid, factory.pointer, 4, 1, cookie))
        }
        live.add(this)
    }

    override fun close() {
        checked("revoke toast activation", ToastOle.api.CoRevokeClassObject(cookie.value))
        revoked = true
        if (refs.get() == 0) live.remove(this)
    }

    companion object {
        const val CLSID = "62943AEE-98EA-4EF7-AE19-C88FABB95D3F"
        private val live = ConcurrentHashMap.newKeySet<WindowsToastActivation>()
        private fun bytes(uuid: String) = toastGuid(uuid).use { it.getByteArray(0, 16) }
        private val IUNKNOWN = bytes("00000000-0000-0000-C000-000000000046")
        private val CLASS_FACTORY = bytes("00000001-0000-0000-C000-000000000046")
        private val ACTIVATION = bytes("53E31837-6600-4A81-9395-75CFFE746F94")
        private const val E_NOINTERFACE = -2147467262
        private const val E_FAIL = -2147467259
        private const val CLASS_E_NOAGGREGATION = -2147221232
    }
}
