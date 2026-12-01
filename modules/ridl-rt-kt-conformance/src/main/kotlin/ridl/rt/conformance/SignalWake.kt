package ridl.rt.conformance

import org.junit.jupiter.api.Assertions.assertEquals
import ridl.rt.port.Attached
import ridl.rt.port.Caller
import ridl.rt.port.Clock
import ridl.rt.port.EventSink
import ridl.rt.port.EventSource
import ridl.rt.port.Handler
import ridl.rt.port.SignalWake
import ridl.rt.port.SignalWriter
import ridl.rt.task.Waker
import java.util.concurrent.atomic.AtomicInteger
import kotlin.reflect.KFunction0

/** The tests of `SignalWake`: `crates/ridl-rt-conformance/src/signal_wake.rs`. */
public class SignalWakeContract<R>(factory: Factory<R>) : Contract<R>(factory)
    where R : Attached, R : Clock, R : SignalWake, R : SignalWriter, R : EventSource, R : EventSink, R : Caller,
          R : Handler {
    override val tests: List<KFunction0<Unit>> = listOf(
        ::`a commit wakes a publish waker once`,
        ::`the same wakers second registration adds nothing`,
        ::`a cancelled publish waker is not woken`,
        ::`one commit wakes every registered waker`,
        ::`a touch and an invalidation wake a publish waker`,
    )

    private class Count : Waker {
        private val count = AtomicInteger()

        val wakes: Int get() = count.get()

        override fun wake() {
            count.incrementAndGet()
        }
    }

    private fun publish(rt: R, value: Int) {
        rt.set(IFACE, ORD, bytes(value))
        rt.commit()
    }

    public fun `a commit wakes a publish waker once`() {
        val rt = runtime()
        val task = Count()
        rt.wakeOnPublish(IFACE, task)
        rt.set(IFACE, ORD, bytes(1))
        assertEquals(0, task.wakes, "a staged change is not published yet")
        rt.commit()
        assertEquals(1, task.wakes)
        publish(rt, 2)
        assertEquals(1, task.wakes, "the waker was cleared when it woke")
    }

    public fun `the same wakers second registration adds nothing`() {
        val rt = runtime()
        val task = Count()
        rt.wakeOnPublish(IFACE, task)
        rt.wakeOnPublish(IFACE, task)
        publish(rt, 1)
        assertEquals(1, task.wakes)
    }

    public fun `a cancelled publish waker is not woken`() {
        val rt = runtime()
        val kept = Count()
        val gone = Count()
        rt.wakeOnPublish(IFACE, kept)
        rt.wakeOnPublish(IFACE, gone)
        rt.cancelPublishWake(IFACE, gone)
        rt.cancelPublishWake(IFACE, gone)
        publish(rt, 1)
        assertEquals(0, gone.wakes)
        assertEquals(1, kept.wakes)
    }

    public fun `one commit wakes every registered waker`() {
        val rt = runtime()
        val tasks = List(3) { Count() }
        for (task in tasks) rt.wakeOnPublish(IFACE, task)
        publish(rt, 1)
        for (task in tasks) assertEquals(1, task.wakes)
    }

    public fun `a touch and an invalidation wake a publish waker`() {
        val rt = runtime()
        publish(rt, 1)
        val task = Count()
        rt.wakeOnPublish(IFACE, task)
        rt.touch(IFACE, ORD)
        rt.commit()
        assertEquals(1, task.wakes, "a touch")
        rt.wakeOnPublish(IFACE, task)
        rt.invalidate(IFACE, ORD)
        rt.commit()
        assertEquals(2, task.wakes, "an invalidation")
    }
}
