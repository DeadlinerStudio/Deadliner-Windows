package com.deadliner.windows.platform

import com.deadliner.windows.notifications.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** All WinRT objects are created, used and released on the same COM apartment. */
class DesktopToasts internal constructor(
    private val now: () -> Instant,
    factory: ((String) -> Unit) -> ToastCenter?,
) : ToastPort, AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "deadliner-toast").apply { isDaemon = true } }
    private var center: ToastCenter? = null
    private val closed = AtomicBoolean()
    private val waiting = ArrayDeque<String>()
    private var activation: ((String) -> Unit)? = null
    @Volatile private var enabled = false

    init {
        executor.execute {
            try {
                center = factory(::activate)
                center?.let(::readSetting)
            } catch (e: Exception) { log(e) }
            catch (e: LinkageError) { log(e) }
        }
    }

    /** COM can receive clicks before SQLite or the first application window is ready. */
    @Synchronized private fun activate(raw: String) {
        if (closed.get() || raw.length > 16_384) return
        val handler = activation
        if (handler == null) {
            if (waiting.size < 64) waiting.addLast(raw)
        } else handler(raw)
    }

    @Synchronized internal fun setActivationHandler(handler: ((String) -> Unit)?) {
        activation = handler
        if (handler != null) while (waiting.isNotEmpty()) handler(waiting.removeFirst())
    }

    internal suspend fun <T> withCenter(block: (ToastCenter) -> T): T? = suspendCancellableCoroutine { continuation ->
        try {
            executor.execute {
                // A cancelled database/HTTP coroutine must never wait for a stuck COM apartment at shutdown.
                if (!continuation.isActive) return@execute
                try { continuation.resume(if (closed.get()) null else center?.let(block)) }
                catch (e: Exception) { continuation.resumeWithException(e) }
                catch (e: LinkageError) { continuation.resumeWithException(e) }
            }
        } catch (_: RejectedExecutionException) { continuation.resume(null) }
    }

    private fun readSetting(sink: ToastCenter): ToastSetting {
        val status = try { sink.setting() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { log(e); ToastSetting.UNAVAILABLE }
        catch (e: LinkageError) { log(e); ToastSetting.UNAVAILABLE }
        enabled = status.allowsNotifications
        return status
    }

    internal suspend fun setting(): ToastSetting = withCenter(::readSetting) ?: ToastSetting.UNAVAILABLE

    override val isAvailable: Boolean get() = enabled && !closed.get()

    private fun focus(id: String, time: Instant, title: String, body: String, arguments: String): PlannedToast {
        val uid = ToastArguments.parse(arguments)?.uid.orEmpty()
        return PlannedToast(id, FocusAlarmScheduler.KIND, uid, title, body, time, ToastGroup.FOCUS)
    }

    override fun schedule(id: String, fireAt: Instant, title: String, body: String, tag: String): Boolean =
        schedule(id, fireAt, title, body, tag) {}

    override fun schedule(id: String, fireAt: Instant, title: String, body: String, tag: String, onLateFailure: () -> Unit): Boolean {
        if (!isAvailable) return false
        val claimed = AtomicBoolean()
        val result = try {
            CompletableFuture.supplyAsync({
                if (!claimed.compareAndSet(false, true) || closed.get()) return@supplyAsync false
                val sink = center ?: return@supplyAsync false
                val item = focus(id, fireAt, title, body, tag)
                val receipt = ToastContent.receipt(item)
                val old = sink.pending().filter { it.group == receipt.group && it.tag == receipt.tag && it.at > now() }
                if (old.size != 1 || old.first().signature != receipt.signature) {
                    if (old.isNotEmpty()) sink.remove(old)
                    sink.schedule(item)
                }
                true
            }, executor)
        } catch (_: RejectedExecutionException) { return false }
        try {
            return result.get(500, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            // Return ownership below without another blocking wait.
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) { log(e); return false }
        // If still queued, abandon the native operation and arm the process timer immediately.
        if (claimed.compareAndSet(false, true)) return false
        // The native call has started. Arming a second timer now could ring twice. Return ownership only on a definitive failure.
        result.whenComplete { succeeded, error ->
            if (error != null) log(error)
            if (!closed.get() && succeeded != true) onLateFailure()
        }
        return true
    }

    override fun removeScheduled(id: String) = submit { sink ->
        val tag = ToastContent.tag(id)
        val old = sink.pending().filter { it.group == ToastGroup.FOCUS.key && it.tag == tag && it.at > now() }
        if (old.isNotEmpty()) sink.remove(old)
    }

    override fun show(title: String, body: String, tag: String) = submit { sink ->
        val uid = ToastArguments.parse(tag)?.uid.orEmpty()
        sink.show(focus(FocusAlarmScheduler.id(uid), now(), title, body, tag))
    }

    private fun submit(block: (ToastCenter) -> Unit) {
        if (closed.get()) return
        runCatching { executor.execute {
            try { center?.let(block) } catch (e: Exception) { log(e) }
        } }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        setActivationHandler(null)
        executor.execute { runCatching { center?.close() }.onFailure(::log); center = null }
        executor.shutdown()
    }

    companion object {
        fun open(): DesktopToasts = DesktopToasts(Instant::now) { activate -> if (isWindows) WindowsToastCenter.open(activate) else null }
        private fun log(error: Throwable) { System.err.println("[WARN][notifications] toast unavailable: ${error.javaClass.simpleName}") }
    }
}
