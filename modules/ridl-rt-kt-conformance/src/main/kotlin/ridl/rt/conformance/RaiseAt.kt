package ridl.rt.conformance

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.assertThrows
import ridl.rt.contract.InterfaceNo
import ridl.rt.port.Attached
import ridl.rt.port.Caller
import ridl.rt.port.Clock
import ridl.rt.port.EventRaiseAt
import ridl.rt.port.EventSource
import ridl.rt.port.Handler
import ridl.rt.port.RaiseError
import ridl.rt.port.SignalReader
import ridl.rt.port.SignalWriter
import ridl.rt.sample.Duration
import ridl.rt.sample.Envelope
import ridl.rt.sample.Timestamp
import kotlin.reflect.KFunction0

/** The tests of `EventRaiseAt`: `crates/ridl-rt-conformance/src/raise_at.rs`. */
public class RaiseAtContract<R>(factory: Factory<R>) : Contract<R>(factory)
    where R : Attached, R : Clock, R : SignalReader, R : SignalWriter, R : EventSource, R : EventRaiseAt, R : Caller,
          R : Handler {
    override val tests: List<KFunction0<Unit>> = listOf(
        ::`raise at delivers the given stamp`,
        ::`a stamp later than now is refused`,
        ::`a stamp earlier than the previous is refused`,
        ::`an equal stamp is accepted`,
        ::`the order rule is per event`,
        ::`a refused stamp draws no sequence number`,
        ::`raise follows the same rule`,
    )

    private val otherIface = InterfaceNo(2u)

    private fun drain(rt: R): List<Envelope> = buildList {
        val buffer = out(8)
        while (true) {
            buffer.clear()
            val occurrence = rt.next(buffer) ?: break
            add(occurrence.envelope)
        }
    }

    private fun subscribed(): Pair<R, Timestamp> {
        val rt = runtime()
        rt.subscribe(IFACE, listOf(ORD, OTHER))
        rt.subscribe(otherIface, listOf(ORD))
        val start = rt.now()
        factory.advance(rt, Duration(1_000))
        assertEquals(later(start, 1_000), rt.now())
        return rt to start
    }

    public fun `raise at delivers the given stamp`() {
        val (rt, start) = subscribed()
        val stamp = later(start, 400)
        rt.raiseAt(IFACE, ORD, bytes(1), null, stamp)
        assertEquals(listOf(stamp), drain(rt).map { it.stamp })
    }

    public fun `a stamp later than now is refused`() {
        val (rt, _) = subscribed()
        val stamp = later(rt.now(), 1)
        assertEquals(RaiseError.InvalidStamp, assertThrows<RaiseError> { rt.raiseAt(IFACE, ORD, bytes(1), null, stamp) })
        val now = rt.now()
        rt.raiseAt(IFACE, ORD, bytes(2), null, now)
        assertEquals(listOf(Envelope(now, 1uL)), drain(rt))
    }

    public fun `a stamp earlier than the previous is refused`() {
        val (rt, start) = subscribed()
        val stamp = later(start, 500)
        rt.raiseAt(IFACE, ORD, bytes(1), null, stamp)
        assertEquals(
            RaiseError.InvalidStamp,
            assertThrows<RaiseError> { rt.raiseAt(IFACE, ORD, bytes(2), null, later(start, 400)) },
        )
        assertEquals(listOf(stamp), drain(rt).map { it.stamp })
    }

    public fun `an equal stamp is accepted`() {
        val (rt, start) = subscribed()
        val stamp = later(start, 500)
        rt.raiseAt(IFACE, ORD, bytes(1), null, stamp)
        rt.raiseAt(IFACE, ORD, bytes(2), null, stamp)
        assertEquals(listOf(stamp, stamp), drain(rt).map { it.stamp })

        factory.advance(rt, Duration(200))
        rt.raise(IFACE, ORD, bytes(3), null)
        assertEquals(
            RaiseError.InvalidStamp,
            assertThrows<RaiseError> { rt.raiseAt(IFACE, ORD, bytes(4), null, later(start, 600)) },
        )
    }

    public fun `the order rule is per event`() {
        val (rt, start) = subscribed()
        rt.raiseAt(IFACE, ORD, bytes(1), null, later(start, 500))
        rt.raiseAt(IFACE, OTHER, bytes(2), null, later(start, 400))
        rt.raiseAt(otherIface, ORD, bytes(3), null, later(start, 300))
        assertEquals(listOf(500L, 400L, 300L).map { later(start, it) }, drain(rt).map { it.stamp })
    }

    public fun `a refused stamp draws no sequence number`() {
        val (rt, start) = subscribed()
        rt.raiseAt(IFACE, ORD, bytes(1), null, later(start, 500))
        assertEquals(
            RaiseError.InvalidStamp,
            assertThrows<RaiseError> { rt.raiseAt(IFACE, ORD, bytes(2), null, later(start, 400)) },
        )
        rt.raiseAt(IFACE, ORD, bytes(3), null, later(start, 600))
        assertEquals(listOf(1uL, 2uL), drain(rt).map { it.seq })
    }

    public fun `raise follows the same rule`() {
        val rt = runtime()
        rt.subscribe(IFACE, listOf(ORD))
        val stamp = later(rt.now(), 500)
        factory.advance(rt, Duration(500))
        assertEquals(stamp, rt.now())
        rt.raiseAt(IFACE, ORD, bytes(1), null, stamp)
        rt.raise(IFACE, ORD, bytes(2), null)
        assertEquals(listOf(stamp, stamp), drain(rt).map { it.stamp })
    }
}
