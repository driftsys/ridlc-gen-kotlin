package ridl.rt.loopback

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ridl.rt.contract.CatalogHash
import ridl.rt.contract.CatalogRef
import ridl.rt.contract.InterfaceNo
import ridl.rt.contract.Ordinal
import ridl.rt.task.Waker
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

/** `crates/ridl-loopback/tests/signal_wake.rs`, case for case. */
class SignalWakeTest {
    private val iface = InterfaceNo(3u)
    private val otherIface = InterfaceNo(4u)
    private val ord = Ordinal(1u)

    private fun runtime() = Loopback(CatalogRef("signal-wake-test", CatalogHash(ByteArray(32) { 9 })))

    private fun bytes(value: Byte) = ByteBuffer.wrap(byteArrayOf(value))

    private class Count : Waker {
        private val count = AtomicInteger()

        val wakes: Int get() = count.get()

        override fun wake() {
            count.incrementAndGet()
        }
    }

    @Test
    fun `commit wakes a registered waker`() {
        val rt = runtime()
        val task = Count()
        rt.wakeOnPublish(iface, task)
        rt.set(iface, ord, bytes(1))
        assertEquals(0, task.wakes, "a staged change is not published yet")
        rt.commit()
        assertEquals(1, task.wakes)
    }

    @Test
    fun `touch and invalidate wake`() {
        val rt = runtime()
        rt.set(iface, ord, bytes(1))
        rt.commit()

        val task = Count()
        rt.wakeOnPublish(iface, task)
        rt.touch(iface, ord)
        rt.commit()
        assertEquals(1, task.wakes)

        rt.wakeOnPublish(iface, task)
        rt.invalidate(iface, ord)
        rt.commit()
        assertEquals(2, task.wakes)
    }

    @Test
    fun `other interface does not wake`() {
        val rt = runtime()
        val task = Count()
        rt.wakeOnPublish(iface, task)
        rt.set(otherIface, ord, bytes(1))
        rt.commit()
        assertEquals(0, task.wakes)
    }

    @Test
    fun `waker fires once`() {
        val rt = runtime()
        val task = Count()
        rt.wakeOnPublish(iface, task)
        rt.set(iface, ord, bytes(1))
        rt.commit()
        rt.set(iface, ord, bytes(2))
        rt.commit()
        assertEquals(1, task.wakes)
    }

    @Test
    fun `dropped touch does not wake`() {
        val rt = runtime()
        val task = Count()
        rt.wakeOnPublish(iface, task)
        rt.touch(iface, ord)
        rt.commit()
        assertEquals(0, task.wakes)
    }

    @Test
    fun `two wakers are both woken`() {
        val rt = runtime()
        val first = Count()
        val second = Count()
        rt.wakeOnPublish(iface, first)
        rt.wakeOnPublish(iface, second)
        rt.set(iface, ord, bytes(1))
        rt.commit()
        assertEquals(1, first.wakes)
        assertEquals(1, second.wakes)
    }

    @Test
    fun `commit attempts every publish wake even when callbacks throw`() {
        val rt = runtime()
        val first = IllegalStateException("first wake failed")
        val later = IllegalArgumentException("later wake failed")
        val task = Count()
        rt.wakeOnPublish(iface, Waker { throw first })
        rt.wakeOnPublish(iface, Waker { throw later })
        rt.wakeOnPublish(iface, task)
        rt.set(iface, ord, bytes(1))

        assertSame(first, assertThrows<IllegalStateException> { rt.commit() })
        assertEquals(listOf(later), first.suppressed.toList())
        assertEquals(1, task.wakes)
        val published = ByteBuffer.allocate(1)
        rt.read(iface, ord, published)
        assertEquals(1.toByte(), published.get(0))

        rt.set(iface, ord, bytes(2))
        rt.commit()
        assertEquals(1, task.wakes)
    }

    @Test
    fun `registering the same waker twice stores one`() {
        val rt = runtime()
        val task = Count()
        rt.wakeOnPublish(iface, task)
        rt.wakeOnPublish(iface, task)
        assertEquals(1, rt.reader().publishWakeCount(iface))
        rt.set(iface, ord, bytes(1))
        rt.commit()
        assertEquals(1, task.wakes, "one waker is stored and woken once")
    }

    @Test
    fun `a cancelled waker is not held or woken`() {
        val rt = runtime()
        val kept = Count()
        val gone = Count()
        rt.wakeOnPublish(iface, kept)
        rt.wakeOnPublish(iface, gone)
        val reader = rt.reader()
        assertEquals(2, reader.publishWakeCount(iface))
        rt.cancelPublishWake(iface, gone)
        assertEquals(1, reader.publishWakeCount(iface))
        rt.cancelPublishWake(otherIface, kept)
        rt.cancelPublishWake(iface, gone)
        assertEquals(1, reader.publishWakeCount(iface))
        rt.set(iface, ord, bytes(1))
        rt.commit()
        assertEquals(0, gone.wakes)
        assertEquals(1, kept.wakes, "a cancel on another interface or a repeated cancel removes nothing else")
    }
}
