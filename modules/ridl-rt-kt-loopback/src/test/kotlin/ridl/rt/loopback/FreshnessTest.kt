package ridl.rt.loopback

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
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
import ridl.rt.port.RawSample
import ridl.rt.sample.Duration
import ridl.rt.sample.Freshness
import ridl.rt.sample.Timestamp
import java.nio.ByteBuffer

/** `crates/ridl-loopback/tests/freshness.rs` at the pinned release. */
class FreshnessTest {
    private val catalog = CatalogRef("freshness-test", CatalogHash(ByteArray(32) { 7 }))
    private val iface = InterfaceNo(3u)
    private val otherIface = InterfaceNo(4u)
    private val strict = Ordinal(1u)
    private val range = Ordinal(2u)
    private val open = Ordinal(3u)
    private val timed = descriptor(
        "Timed",
        iface,
        signal(strict, Timing(TimingMode.StrictPeriodic, Duration(10_000), Duration(10_000))),
        signal(range, Timing(TimingMode.Range, null, Duration(500_000))),
        signal(open, Timing(TimingMode.Range, Duration(20_000), null)),
    )
    private val sameNumber = descriptor("SameNumber", iface, signal(range, Timing(TimingMode.Range, null, Duration(1_000))))
    private val untimed = descriptor("Untimed", otherIface, signal(strict, null))

    private fun descriptor(name: String, number: InterfaceNo, vararg members: Member): Interface {
        val catalog = this.catalog
        return object : Interface {
            override val catalog = catalog
            override val number = number
            override val provisional = false
            override val name = name
            override val members = members.toList()
            override fun sizes(encoding: Encoding): Nothing = error("No codec for $encoding")
        }
    }

    private fun signal(ord: Ordinal, timing: Timing?) =
        Member(ord, Kind.Signal, "s", timing, emptyList(), emptyList())

    private fun Loopback.publish(ord: Ordinal, number: InterfaceNo = iface) {
        set(number, ord, ByteBuffer.wrap(byteArrayOf(1)))
        commit()
    }

    private fun Loopback.freshness(ord: Ordinal, number: InterfaceNo = iface): Freshness =
        read(number, ord, ByteBuffer.allocate(8)).freshness

    @Test
    fun `registered strict signal is fresh until two periods`() {
        val rt = Loopback(catalog)
        rt.register(timed)
        rt.publish(strict)
        rt.advance(Duration(20_000))
        assertEquals(Freshness.Fresh, rt.freshness(strict))
        rt.advance(Duration(1))
        assertEquals(Freshness.Stale(Duration(1)), rt.freshness(strict))
    }

    @Test
    fun `a system clock loopback ages a signal in real time`() {
        val rt = Loopback.withClock(catalog, ClockSource.System)
        rt.register(timed)
        rt.publish(strict)
        Thread.sleep(30)
        assertTrue(rt.freshness(strict) is Freshness.Stale)
    }

    @Test
    fun `registered range signal is stale past max`() {
        val rt = Loopback(catalog)
        rt.register(timed)
        rt.publish(range)
        rt.advance(Duration(500_000))
        assertEquals(Freshness.Fresh, rt.freshness(range))
        rt.advance(Duration(1))
        assertEquals(Freshness.Stale(Duration(1)), rt.freshness(range))
    }

    @Test
    fun `unregistered member stays unbounded`() {
        val rt = Loopback(catalog)
        rt.publish(range)
        rt.advance(Duration(900_000))
        assertEquals(Freshness.Unbounded, rt.freshness(range))
    }

    @Test
    fun `a timing with no max stays unbounded`() {
        val rt = Loopback(catalog)
        rt.register(timed)
        rt.publish(open)
        rt.advance(Duration(900_000))
        assertEquals(Freshness.Unbounded, rt.freshness(open))
    }

    @Test
    fun `an unpublished channel stays unbounded`() {
        val rt = Loopback(catalog)
        rt.register(timed)
        rt.advance(Duration(900_000))
        assertEquals(Freshness.Unbounded, rt.freshness(range))
    }

    @Test
    fun `registering again replaces the timings`() {
        val rt = Loopback(catalog)
        rt.register(timed)
        rt.register(timed)
        rt.publish(range)
        rt.advance(Duration(500_001))
        assertEquals(Freshness.Stale(Duration(1)), rt.freshness(range))
    }

    @Test
    fun `registering a second type with the same number replaces the first`() {
        val rt = Loopback(catalog)
        rt.register(timed)
        rt.register(sameNumber)
        rt.publish(strict)
        rt.publish(range)
        rt.advance(Duration(900_000))
        assertEquals(Freshness.Unbounded, rt.freshness(strict))
        assertEquals(Freshness.Stale(Duration(899_000)), rt.freshness(range))
    }

    @Test
    fun `registering one interface leaves another interface number alone`() {
        val rt = Loopback(catalog)
        rt.register(timed)
        rt.register(untimed)
        rt.publish(strict)
        rt.publish(strict, otherIface)
        rt.advance(Duration(20_001))
        assertEquals(Freshness.Stale(Duration(1)), rt.freshness(strict))
        assertEquals(Freshness.Unbounded, rt.freshness(strict, otherIface))
    }

    @Test
    fun `registering through one aggregate reaches another on the same store`() {
        val rt = Loopback(catalog)
        rt.attach().register(timed)
        rt.publish(range)
        rt.advance(Duration(500_001))
        assertEquals(Freshness.Stale(Duration(1)), rt.freshness(range))
    }

    @Test
    fun `touch refreshes freshness`() {
        val rt = Loopback(catalog)
        rt.register(timed)
        rt.publish(range)
        rt.advance(Duration(600_000))
        assertEquals(Freshness.Stale(Duration(100_000)), rt.freshness(range))
        rt.touch(iface, range)
        rt.commit()
        assertEquals(Freshness.Fresh, rt.freshness(range))
    }

    @Test
    fun `read coherent fills freshness`() {
        val rt = Loopback(catalog)
        rt.register(timed)
        rt.publish(strict)
        rt.publish(range)
        rt.advance(Duration(20_001))
        val samples = arrayOfNulls<RawSample>(2)
        rt.readCoherent(iface, listOf(strict, range), ByteBuffer.allocate(8), samples)
        assertEquals(listOf(Freshness.Stale(Duration(1)), Freshness.Fresh), samples.map { it!!.freshness })
    }

    @Test
    fun `a coherent read uses the same clock reading for all samples`() {
        var micros = 0L
        val rt = Loopback.withClock(catalog, ClockSource.Supplied(object : Clock {
            override fun now() = Timestamp(micros++)
        }))
        rt.register(timed)
        rt.publish(range)
        micros = 500_000
        val samples = arrayOfNulls<RawSample>(2)
        rt.readCoherent(iface, listOf(range, range), ByteBuffer.allocate(8), samples)
        assertEquals(listOf(Freshness.Fresh, Freshness.Fresh), samples.map { it!!.freshness })
        assertEquals(Freshness.Stale(Duration(1)), rt.freshness(range))
    }
}
