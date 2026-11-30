package ridl.rt.loopback

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ridl.descriptor.Catalog
import ridl.descriptor.Interface
import ridl.descriptor.Kind
import ridl.descriptor.Member
import ridl.descriptor.SCHEMA_VERSION
import ridl.descriptor.Timing
import ridl.descriptor.TimingMode
import ridl.descriptor.deployment.DeployedInterface
import ridl.descriptor.deployment.Deployment
import ridl.descriptor.deployment.EmbeddedCatalog
import ridl.descriptor.deployment.Instance
import ridl.descriptor.deployment.InterfaceKey
import ridl.descriptor.deployment.Machine
import ridl.descriptor.encode
import ridl.rt.contract.CatalogHash
import ridl.rt.contract.CatalogRef
import ridl.rt.contract.DebugIdentity
import ridl.rt.contract.InstanceNo
import ridl.rt.contract.InterfaceNo
import ridl.rt.contract.Ordinal
import ridl.rt.port.Interest
import ridl.rt.port.Clock
import ridl.rt.port.RawSample
import ridl.rt.task.Waker
import ridl.rt.sample.Duration
import ridl.rt.sample.Envelope
import ridl.rt.sample.Freshness
import ridl.rt.sample.Provenance
import ridl.rt.sample.Timestamp
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import ridl.descriptor.deployment.SCHEMA_VERSION as DEPLOYMENT_SCHEMA_VERSION
import ridl.rt.contract.TimingMode as RuntimeTimingMode

/**
 * The attachment and timing tests from `crates/ridl-loopback/src/node.rs`,
 * plus `missing_embedded_catalog_is_refused` from `tests/node.rs`. Timing
 * tests encode descriptors with the descriptor module's test writer. The
 * other `tests/node.rs` cases are in conformance's `NodeTest` and use the
 * identity fixture built by `ridl`.
 */
class NodeInternalTest {
    private val catalog = CatalogRef("test", CatalogHash(ByteArray(32)))
    private val key = Node.CatalogKey(catalog)

    private fun node(vararg numbers: Int, debug: Boolean = false, store: Loopback = Loopback(catalog)): Node =
        Node(mapOf(key to store), numbers.associateWith { setOf(key) }, debug)

    private fun id(n: Int): InstanceNo = InstanceNo.new(n)!!

    private fun bytes(vararg values: Int): ByteBuffer = ByteBuffer.wrap(ByteArray(values.size) { values[it].toByte() })

    @Test
    fun `missing embedded catalog is refused`() {
        val deployment = Deployment(
            version = 1, system = "test.System", name = "Test", `package` = "test", catalogs = emptyList(),
            interfaces = emptyList(), machines = listOf(Machine("Local", false, emptyList(), emptyList())),
            components = emptyList(),
            instances = listOf(
                Instance("test.Component", "test.Component/Unit", "Local", false, emptyList(), emptyList(), listOf("missing"), 1, false),
            ),
            links = emptyList(), routes = emptyList(), surface = emptyList(), systemAttributes = emptyList(), attributes = emptyList(),
        )
        assertThrows<NodeError.MissingCatalog> { Node.of(deployment, "Local", debug = false) }
    }

    private fun member(
        ordinal: Long,
        max: String?,
        min: String? = null,
        mode: TimingMode = TimingMode.Range,
        kind: Kind = Kind.Signal,
    ) = Member("m$ordinal", ordinal, kind, emptyList(), Timing(mode, min, max), null, null)

    private fun iface(number: Long, vararg members: Member) =
        Interface("I$number", number, false, members.toList(), emptyList())

    private fun catalog(name: String, hash: Byte, vararg interfaces: Interface) =
        Catalog(SCHEMA_VERSION, name, ByteArray(32) { hash }, "0.24.0", interfaces.toList(), emptyList(), null)

    private class TimedNode(catalogs: List<Catalog>, maps: List<String>, offers: List<InterfaceKey>) {
        private var micros = 0L
        val node = Node.fromDescriptorWithClock(
            encode(
                Deployment(
                    version = DEPLOYMENT_SCHEMA_VERSION, system = "test.System", name = "Test", `package` = "test",
                    catalogs = catalogs.map { EmbeddedCatalog(it.name, it.hash, encode(it)) },
                    interfaces = offers.map { DeployedInterface(it.catalog, it.number, "I${it.number}", false, false, "") },
                    machines = listOf(Machine("Local", false, emptyList(), emptyList())),
                    components = emptyList(),
                    instances = listOf(
                        Instance("test.Component", "test.Component/Unit", "Local", false, emptyList(), offers, maps, 1, false),
                    ),
                    links = emptyList(), routes = emptyList(), surface = emptyList(),
                    systemAttributes = emptyList(), attributes = emptyList(),
                ),
            ),
            "Local",
        ) {
            ClockSource.Supplied(object : Clock {
                override fun now() = Timestamp(micros)
            })
        }

        fun advance(by: Long) {
            micros += by
        }

        fun agedReads(
            number: Int,
            age: Long,
            vararg ordinals: Int,
            catalog: CatalogRef = node.catalogs().single(),
        ): List<Freshness> = node.attach(InstanceNo.new(1)!!, catalog).use { port ->
            val iface = InterfaceNo(number.toUInt())
            for (ord in ordinals) port.set(iface, Ordinal(ord.toUInt()), ByteBuffer.wrap(byteArrayOf(1)))
            port.commit()
            advance(age)
            ordinals.map { port.read(iface, Ordinal(it.toUInt()), ByteBuffer.allocate(4)).freshness }
        }
    }

    private fun mapped(vararg interfaces: Interface) =
        TimedNode(listOf(catalog("timed", 9, *interfaces)), listOf("timed"), emptyList())

    private fun stale(us: Long) = Freshness.Stale(Duration(us))

    @Test
    fun `range and unspecified modes use max as the bound`() {
        val range = member(1, "100000")
        val unspecified = member(2, "100000", mode = TimingMode.Unspecified)
        assertEquals(RuntimeTimingMode.Range, unspecified.timing!!.toRuntimeTiming()!!.mode)
        assertEquals(listOf(stale(50_000), stale(50_000)), mapped(iface(7, range, unspecified)).agedReads(7, 150_000, 1, 2))
    }

    @Test
    fun `malformed bounds leave the member untimed`() {
        val invalidMin = member(1, "100000", min = "abc")
        val timed = mapped(
            iface(
                7, invalidMin, member(2, "abc"), member(3, "99999999999999999999"), member(4, "abc1.5"),
                member(5, "100000"), member(6, "9223372036854775807"), member(7, "9223372036854775808"), member(8, "-5"),
            ),
        )
        val u = Freshness.Unbounded
        assertEquals(
            listOf(u, u, u, u, stale(50_000), Freshness.Fresh, u, u),
            timed.agedReads(7, 150_000, 1, 2, 3, 4, 5, 6, 7, 8),
        )
    }

    @Test
    fun `a fractional bound is rounded to the nearest microsecond`() {
        val bounds = listOf(
            "100000.4", "100000.5", "100001.5", "1e5", "100000.0", "0.4",
            "NaN", "inf", "-0.5", "9223372036854775808.0", "-1e-400", "-0.4",
            "0.0", "-0", "-0.0",
        )
        val members = bounds.mapIndexed { index, bound -> member(index + 1L, bound) }
        val timed = mapped(iface(7, *members.toTypedArray()))
        val u = Freshness.Unbounded
        assertEquals(
            listOf(
                stale(50_000), stale(49_999), stale(49_998), stale(50_000), stale(50_000), stale(150_000),
                u, u, u, u, u, u, stale(150_000), u, u,
            ),
            timed.agedReads(7, 150_000, *IntArray(bounds.size) { it + 1 }),
        )
    }

    @Test
    fun `a timed member that is not a signal leaves signal reads unaffected`() {
        val event = member(2, "100000", "100000", TimingMode.StrictPeriodic, Kind.Event)
        val timed = mapped(iface(7, member(1, "100000"), event))
        assertEquals(listOf(stale(50_000)), timed.agedReads(7, 150_000, 1))
    }

    @Test
    fun `a node store drops an event past the max of its descriptor timing`() {
        val number = InterfaceNo(7u)
        val limited = Ordinal(1u)
        val untimed = Ordinal(2u)
        val timed = mapped(
            iface(
                7,
                member(1, "100000", kind = Kind.Event),
                Member("m2", 2, Kind.Event, emptyList(), null, null, null),
            ),
        )
        timed.node.attach(id(1), timed.node.catalogs().single()).use { port ->
            port.subscribe(number, listOf(limited, untimed))
            port.raise(number, limited, bytes(1), null)
            port.raise(number, untimed, bytes(2), null)
            timed.advance(100_000)
            val out = ByteBuffer.allocate(4)
            assertEquals(limited, port.next(out)!!.ord)
            assertEquals(1.toByte(), out.get(0))

            timed.advance(1)
            port.raise(number, limited, bytes(3), null)
            timed.advance(100_001)
            assertEquals(untimed, port.next(out)!!.ord)
            assertEquals(2.toByte(), out.get(1))
            assertNull(port.next(out))
        }
    }

    @Test
    fun `a range signal with no max reads unbounded`() {
        val timed = mapped(iface(7, member(1, max = null, min = "100000")))
        assertEquals(listOf(Freshness.Unbounded), timed.agedReads(7, 150_000, 1))
    }

    @Test
    fun `every interface of a catalog is recorded`() {
        val strict = member(1, "100000", "100000", TimingMode.StrictPeriodic)
        val timed = mapped(iface(7, strict), iface(8, member(1, "300000")))
        assertEquals(listOf(stale(50_000)), timed.agedReads(7, 250_000, 1))
        assertEquals(listOf(Freshness.Fresh), timed.agedReads(8, 0, 1))
    }

    @Test
    fun `each store records the timings of its own catalog`() {
        val a1 = catalog("a", 1, iface(7, member(1, "100000")))
        val a2 = catalog("a", 2, iface(7, member(1, "300000")))
        val b = catalog("b", 3, iface(7, member(1, "1000000")))
        val timed = TimedNode(listOf(a1, a2, b), listOf("a", "b"), emptyList())
        val expected = mapOf(a1 to stale(400_000), a2 to stale(200_000), b to Freshness.Fresh)
        assertEquals(3, timed.node.catalogs().count())
        for ((catalog, freshness) in expected) {
            val ref = CatalogRef(catalog.name, CatalogHash(catalog.hash))
            assertEquals(listOf(freshness), timed.agedReads(7, 500_000, 1, catalog = ref))
        }
    }

    @Test
    fun `an offered catalog gets timings too`() {
        val timed = TimedNode(listOf(catalog("timed", 9, iface(7, member(1, "100000")))), emptyList(), listOf(InterfaceKey("timed", 7)))
        assertEquals(listOf(stale(50_000)), timed.agedReads(7, 150_000, 1))
    }

    @Test
    fun `attachment reads fixed bytes and coherent sample metadata`() {
        val iface = InterfaceNo(1u)
        val store = Loopback(catalog)
        store.provisionFixed(iface, Ordinal(5u), bytes(31, 32, 33))
        store.advance(Duration(17))
        val n = node(1, 3, store = store)
        val publisher = n.attach(id(1), catalog)
        val reader = n.attach(id(3), catalog)
        publisher.set(iface, Ordinal(1u), bytes(41, 42))
        publisher.set(iface, Ordinal(6u), bytes(51))
        publisher.commit()
        val fixed = ByteBuffer.allocate(8)
        assertEquals(3, reader.readFixed(iface, Ordinal(5u), fixed))
        assertArrayEquals(byteArrayOf(31, 32, 33), fixed.array().copyOf(3))
        val out = ByteBuffer.allocate(8)
        val samples = arrayOfNulls<RawSample>(2)
        assertEquals(3, reader.readCoherent(iface, listOf(Ordinal(6u), Ordinal(1u)), out, samples))
        assertArrayEquals(byteArrayOf(51, 41, 42), out.array().copyOf(3))
        val envelope = Envelope(Timestamp(17), 1uL)
        assertEquals(
            listOf(
                RawSample(Provenance.Live, Freshness.Unbounded, envelope, 1),
                RawSample(Provenance.Live, Freshness.Unbounded, envelope, 2),
            ),
            samples.toList(),
        )
    }

    @Test
    fun `attachment cancel and close remove pending publish wakers immediately`() {
        val iface = InterfaceNo(1u)
        val ord = Ordinal(1u)
        val store = Loopback(catalog)
        val n = node(1, 3, store = store)
        val attachment = n.attach(id(1), catalog)
        val publisher = n.attach(id(3), catalog)
        val reader = store.reader()
        val wakes = AtomicInteger()
        val waker = Waker { wakes.incrementAndGet() }

        attachment.wakeOnPublish(iface, waker)
        assertEquals(1, reader.publishWakeCount(iface))
        attachment.cancelPublishWake(iface, waker)
        assertEquals(0, reader.publishWakeCount(iface))

        attachment.wakeOnPublish(iface, waker)
        assertEquals(1, reader.publishWakeCount(iface))
        attachment.close()
        assertEquals(0, reader.publishWakeCount(iface))
        assertThrows<IllegalStateException> { attachment.cancelPublishWake(iface, waker) }

        publisher.set(iface, ord, bytes(1))
        publisher.commit()
        assertEquals(0, wakes.get())
    }

    @Test
    fun `closing an attachment keeps the same task registered by another handle`() {
        val iface = InterfaceNo(1u)
        val store = Loopback(catalog)
        val attachment = node(1, store = store).attach(id(1), catalog)
        val wakes = AtomicInteger()
        val waker = Waker { wakes.incrementAndGet() }
        attachment.wakeOnPublish(iface, waker)
        store.wakeOnPublish(iface, waker)
        assertEquals(1, store.reader().publishWakeCount(iface))
        attachment.close()
        assertEquals(1, store.reader().publishWakeCount(iface))
        store.set(iface, Ordinal(1u), bytes(1))
        store.commit()
        assertEquals(1, wakes.get())
    }

    @OptIn(DebugIdentity::class)
    @Test
    fun `closing an attachment releases all handles and its identity when wakers throw`() {
        for (callerThrows in listOf(true, false)) {
            val store = Loopback(catalog)
            val n = node(1, debug = true, store = store)
            val attachment = n.attach(id(1), catalog)
            val iface = InterfaceNo(1u)
            val ord = Ordinal(1u)
            val callerFailure = IllegalStateException("caller wake failed")
            val handlerFailure = IllegalStateException("handler wake failed")
            val outgoing = attachment.query(iface, ord, bytes(), null)
            attachment.wakeOn(Interest.Outcome(outgoing), Waker { if (callerThrows) throw callerFailure })
            val caller = store.caller()
            val incoming = caller.query(iface, ord, bytes(), null)
            attachment.serve(iface, listOf(ord))
            // The outgoing call is first; both claims must be released on close.
            attachment.nextClaim(bytes())!!
            val claim = attachment.nextClaim(bytes())!!
            val replacement = store.handler()
            replacement.serve(iface, listOf(ord))
            replacement.wakeOn(Interest.Claim(iface), Waker { throw handlerFailure })

            val thrown = assertThrows<IllegalStateException> { attachment.close() }
            assertSame(if (callerThrows) callerFailure else handlerFailure, thrown)
            attachment.close()
            assertEquals(claim.id, replacement.nextClaim(bytes())!!.id)
            n.attach(id(1).twin()!!, catalog).close()
            caller.forget(incoming)
            caller.close()
            replacement.close()
        }
    }

    /**
     * `simultaneous_opposites_have_one_winner`: the first attach pauses after
     * its conflict check; the reservation lock must still be held, so the
     * opposite attach waits for the first to count, and is refused.
     */
    @OptIn(DebugIdentity::class)
    @Test
    fun `simultaneous opposites have one winner`() {
        val positive = id(1)
        val twin = positive.twin()!!
        val pool = Executors.newSingleThreadExecutor()
        try {
            for ((first, second) in listOf(positive to twin, twin to positive)) {
                val n = node(1, debug = true)
                val paused = CountDownLatch(1)
                val resume = CountDownLatch(1)
                val firstResult = pool.submit<Result<Attachment>> {
                    Reservations.afterConflictCheck.set {
                        paused.countDown()
                        resume.await()
                    }
                    runCatching { n.attach(first, catalog) }
                }
                assertTrue(paused.await(10, TimeUnit.SECONDS))
                // Probe from this thread while the first attach is paused.
                val locked = n.reservations.lock.isLocked && !n.reservations.lock.isHeldByCurrentThread
                resume.countDown()
                val secondResult = runCatching { n.attach(second, catalog) }
                val results = listOf(firstResult.get(10, TimeUnit.SECONDS), secondResult)
                assertEquals(1, results.count { it.isSuccess })
                assertTrue(results.any { it.exceptionOrNull() is AttachError.IdentityConflict })
                assertTrue(locked, "the conflict check must keep the reservation lock until the count")
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
