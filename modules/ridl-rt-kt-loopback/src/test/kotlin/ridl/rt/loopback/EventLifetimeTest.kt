package ridl.rt.loopback

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ridl.rt.contract.CatalogHash
import ridl.rt.contract.CatalogRef
import ridl.rt.contract.Interface
import ridl.rt.contract.InterfaceNo
import ridl.rt.contract.Kind
import ridl.rt.contract.Member
import ridl.rt.contract.Ordinal
import ridl.rt.contract.Timing
import ridl.rt.contract.TimingMode
import ridl.rt.encoding.Encoding
import ridl.rt.port.Clock
import ridl.rt.port.Interest
import ridl.rt.port.ReadError
import ridl.rt.sample.Continuity
import ridl.rt.sample.Duration
import ridl.rt.sample.EventSeqTracker
import ridl.rt.sample.Timestamp
import ridl.rt.task.Waker
import java.nio.ByteBuffer

/**
 * `crates/ridl-loopback/tests/event_lifetime.rs` at the pinned release, plus
 * five Kotlin-only cases that the loopback README lists.
 */
class EventLifetimeTest {
    private val catalog = CatalogRef("event-lifetime-test", CatalogHash(ByteArray(32) { 9 }))
    private val iface = InterfaceNo(3u)
    private val timed = Ordinal(1u)
    private val untimed = Ordinal(2u)
    private val open = Ordinal(3u)
    private val strict = Ordinal(4u)
    private val max = Duration(100_000)
    private fun descriptor(timedMax: Duration) = object : Interface {
        override val catalog = this@EventLifetimeTest.catalog
        override val number = iface
        override val provisional = false
        override val name = "Events"
        override val members = listOf(
            event(timed, Timing(TimingMode.Range, null, timedMax)),
            event(untimed, null),
            event(open, Timing(TimingMode.Range, Duration(20_000), null)),
            event(strict, Timing(TimingMode.StrictPeriodic, max, max)),
        )

        override fun sizes(encoding: Encoding): Nothing = error("No codec for $encoding")
    }

    private fun event(ord: Ordinal, timing: Timing?) =
        Member(ord, Kind.Event, "e", timing, emptyList(), emptyList())

    private fun runtime(clock: ClockSource = ClockSource.Manual, timedMax: Duration = max) = Loopback.withClock(catalog, clock).apply {
        register(descriptor(timedMax))
        subscribe(iface, listOf(timed, untimed, open, strict))
    }

    private fun bytes(vararg values: Byte) = ByteBuffer.wrap(values)

    @Test
    fun `an occurrence is kept at exactly max and dropped past it`() {
        val rt = runtime()
        val out = ByteBuffer.allocate(4)
        rt.raise(iface, timed, bytes(1), null)
        rt.advance(max)
        assertEquals(1, rt.next(out)!!.len)
        assertEquals(1.toByte(), out.get(0))

        rt.raise(iface, timed, bytes(2), null)
        rt.advance(Duration(100_001))
        assertNull(rt.next(out))
        assertNull(rt.next(out))
    }

    @Test
    fun `an expired occurrence leaves a gap in seq`() {
        val rt = runtime()
        val out = ByteBuffer.allocate(4)
        rt.raise(iface, timed, bytes(1), null)
        rt.advance(Duration(50_000))
        rt.raise(iface, timed, bytes(2), null)
        rt.advance(Duration(70_000))
        assertEquals(2uL, rt.next(out)!!.envelope.seq)
        assertEquals(2.toByte(), out.get(0))
        assertNull(rt.next(out))
    }

    @Test
    fun `the sequence tracker reports a lost occurrence after expiry`() {
        val rt = runtime()
        val tracker = EventSeqTracker(1)
        val out = ByteBuffer.allocate(4)
        rt.raise(iface, timed, bytes(0), null)
        val first = rt.next(out)!!
        assertEquals(Continuity.First, tracker.observe(first.iface, first.ord, first.envelope.seq))
        rt.raise(iface, timed, bytes(1), null)
        rt.advance(Duration(50_000))
        rt.raise(iface, timed, bytes(2), null)
        rt.advance(Duration(70_000))
        val next = rt.next(out)!!
        assertEquals(2.toByte(), out.get(1))
        assertEquals(3uL, next.envelope.seq)
        assertEquals(Continuity.Lost(1uL), tracker.observe(next.iface, next.ord, next.envelope.seq))
        assertNull(rt.next(out))
    }

    @Test
    fun `an occurrence with no timing or no max is kept whatever its age`() {
        val rt = runtime()
        val out = ByteBuffer.allocate(4)
        rt.raise(iface, untimed, bytes(1), null)
        rt.raise(iface, open, bytes(2), null)
        rt.advance(Duration(10_000_000))
        assertEquals(untimed, rt.next(out)!!.ord)
        assertEquals(open, rt.next(out)!!.ord)
        assertArrayEquals(byteArrayOf(1, 2), out.array().copyOf(2))
    }

    @Test
    fun `an event of an unregistered interface is kept`() {
        val rt = Loopback(catalog)
        rt.subscribe(iface, listOf(timed))
        rt.raise(iface, timed, bytes(1), null)
        rt.advance(Duration(10_000_000))
        assertEquals(timed, rt.next(ByteBuffer.allocate(4))!!.ord)
    }

    @Test
    fun `short is sized for the occurrence that is returned`() {
        val rt = runtime()
        rt.raise(iface, timed, bytes(1, 1, 1, 1, 1, 1), null)
        rt.advance(Duration(50_000))
        rt.raise(iface, timed, bytes(2, 2, 2), null)
        rt.advance(Duration(70_000))
        assertEquals(3, assertThrows<ReadError.Short> { rt.next(ByteBuffer.allocate(2)) }.needed)
        val out = ByteBuffer.allocate(4)
        assertEquals(3, rt.next(out)!!.len)
        assertArrayEquals(byteArrayOf(2, 2, 2), out.array().copyOf(3))
    }

    @Test
    fun `an occurrence can expire before a short read is retried`() {
        val rt = runtime()
        rt.raise(iface, timed, bytes(1, 1, 1), null)
        assertEquals(3, assertThrows<ReadError.Short> { rt.next(ByteBuffer.allocate(2)) }.needed)

        rt.advance(Duration(100_001))
        rt.raise(iface, timed, bytes(2), null)
        val out = ByteBuffer.allocate(4)
        assertEquals(2uL, rt.next(out)!!.envelope.seq)
        assertEquals(2.toByte(), out.get(0))
        assertNull(rt.next(out))
    }

    @Test
    fun `several expired occurrences in a row are all dropped`() {
        val rt = runtime()
        for (n in 1..3) rt.raise(iface, timed, bytes(n.toByte()), null)
        rt.advance(Duration(60_000))
        rt.raise(iface, timed, bytes(4), null)
        rt.advance(Duration(60_000))
        val out = ByteBuffer.allocate(4)
        assertEquals(4uL, rt.next(out)!!.envelope.seq)
        assertEquals(4.toByte(), out.get(0))
        assertNull(rt.next(out))
    }

    @Test
    fun `the age is measured from the stamp not from the enqueue`() {
        val rt = runtime()
        rt.advance(Duration(200_000))
        rt.raiseAt(iface, timed, bytes(1), null, Timestamp(50_000))
        rt.raiseAt(iface, timed, bytes(2), null, Timestamp(150_000))
        val out = ByteBuffer.allocate(4)
        assertEquals(2uL, rt.next(out)!!.envelope.seq)
        assertEquals(2.toByte(), out.get(0))
    }

    @Test
    fun `every source subscribed to the event drops its expired occurrence`() {
        val rt = runtime()
        rt.source().use { second ->
            second.subscribe(iface, listOf(timed))
            rt.raise(iface, timed, bytes(1), null)
            rt.advance(Duration(100_001))
            val out = ByteBuffer.allocate(4)
            assertNull(rt.next(out))
            assertNull(second.next(out))
        }
    }

    @Test
    fun `each source checks expiration on its own queue`() {
        val rt = runtime()
        rt.source().use { second ->
            second.subscribe(iface, listOf(timed))
            val out = ByteBuffer.allocate(4)
            rt.raise(iface, timed, bytes(1), null)
            assertEquals(1uL, rt.next(out)!!.envelope.seq)
            rt.advance(Duration(100_001))
            assertNull(second.next(out))
            rt.raise(iface, timed, bytes(2), null)
            rt.advance(Duration(100_001))
            assertNull(rt.next(out))
            assertNull(second.next(out))
        }
    }

    @Test
    fun `an expired occurrence does not wake a waiter at registration`() {
        val rt = runtime()
        rt.raise(iface, timed, bytes(1), null)
        rt.advance(Duration(100_001))
        var wakes = 0
        rt.wakeOn(Interest.Event(iface), Waker { wakes++ })
        assertEquals(0, wakes)
        rt.raise(iface, timed, bytes(2), null)
        assertEquals(1, wakes)
    }

    @Test
    fun `a live occurrence waiting wakes a waiter at registration`() {
        val rt = runtime()
        rt.raise(iface, timed, bytes(1), null)
        var wakes = 0
        rt.wakeOn(Interest.Event(iface), Waker { wakes++ })
        assertEquals(1, wakes)
    }

    @Test
    fun `the time to live of a strict timing is max not twice max`() {
        val rt = runtime()
        rt.raise(iface, strict, bytes(1), null)
        rt.advance(Duration(100_001))
        assertNull(rt.next(ByteBuffer.allocate(4)))
    }

    @Test
    fun `a waiter registered behind an expired front wakes once and reads the live one`() {
        val rt = runtime()
        rt.raise(iface, timed, bytes(1), null)
        rt.raise(iface, timed, bytes(9), null)
        rt.advance(Duration(60_000))
        rt.raise(iface, timed, bytes(2), null)
        rt.advance(Duration(60_000))
        var wakes = 0
        rt.wakeOn(Interest.Event(iface), Waker { wakes++ })
        assertEquals(1, wakes)
        val out = ByteBuffer.allocate(4)
        assertEquals(3uL, rt.next(out)!!.envelope.seq)
        assertEquals(2.toByte(), out.get(0))
    }

    @Test
    fun `several expired occurrences do not wake a waiter at registration`() {
        val rt = runtime()
        rt.raise(iface, timed, bytes(1), null)
        rt.raise(iface, timed, bytes(2), null)
        rt.advance(Duration(100_001))
        var wakes = 0
        rt.wakeOn(Interest.Event(iface), Waker { wakes++ })
        assertEquals(0, wakes)
    }

    @Test
    fun `the age saturates instead of overflowing against the supplied clock`() {
        var now = 5_000L
        val rt = runtime(ClockSource.Supplied(object : Clock {
            override fun now() = Timestamp(now)
        }))
        rt.raiseAt(iface, timed, bytes(1), null, Timestamp(Long.MIN_VALUE))
        assertNull(rt.next(ByteBuffer.allocate(4)))
        rt.raise(iface, timed, bytes(2), null)
        now += 100_001
        assertNull(rt.next(ByteBuffer.allocate(4)))
    }

    @Test
    fun `the maximum time to live keeps an occurrence whose age saturates`() {
        val rt = runtime(timedMax = Duration(Long.MAX_VALUE))
        rt.advance(Duration(1))
        rt.raiseAt(iface, timed, bytes(1), null, Timestamp(Long.MIN_VALUE))
        val out = ByteBuffer.allocate(4)
        assertEquals(1uL, rt.next(out)!!.envelope.seq)
        assertEquals(1.toByte(), out.get(0))
        assertNull(rt.next(out))
    }
}
