package ridl.rt.conformance

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ridl.rt.contract.CatalogRef
import ridl.rt.loopback.Loopback
import ridl.rt.port.Caller
import ridl.rt.port.EventSource
import ridl.rt.port.Handler
import ridl.rt.sample.Duration
import kotlin.reflect.KVisibility
import kotlin.reflect.full.declaredMemberFunctions

/**
 * The suite itself: `the_suite_macro_names_every_test_function_in_its_own_arm`
 * of `crates/ridl-rt-conformance/src/lib.rs`. A test method no `tests` list
 * names is never run by any runtime, and nothing else would report it.
 */
class SuiteTest {
    /** A factory only to construct the contracts; no test here runs one. */
    private object Unused : Factory<Loopback> {
        override val slots: Int = Loopback.SLOTS

        override fun runtime(catalog: CatalogRef): Loopback = Loopback(catalog)

        override fun source(runtime: Loopback): EventSource = runtime.source()

        override fun caller(runtime: Loopback): Caller = runtime.caller()

        override fun handler(runtime: Loopback): Handler = runtime.handler()

        override fun advance(runtime: Loopback, by: Duration): Unit = runtime.advance(by)

        override fun failNextSettle(runtime: Loopback): Unit = runtime.failNextSettle()
    }

    private val contracts = listOf(
        AttachedContract(Unused),
        ClockContract(Unused),
        SignalsContract(Unused),
        EventsContract(Unused),
        CallsContract(Unused),
        ScannableContract(Unused),
        CoherentContract(Unused),
        SignalWakeContract(Unused),
        RaiseAtContract(Unused),
        WakeableContract(Unused),
        TraceContract(Unused),
        StreamsContract(Unused),
        ClaimForgetContract(Unused),
    )

    @Test
    fun `every public test method is listed once in its contract`() {
        for (contract in contracts) {
            val declared = contract::class.declaredMemberFunctions
                .filter { it.visibility == KVisibility.PUBLIC }
                .map { it.name }
                .sorted()
            val listed = contract.tests.map { it.name }
            assertEquals(listed.distinct(), listed, "${contract::class.simpleName} lists a test twice")
            assertEquals(declared, listed.sorted(), "${contract::class.simpleName} lists every public test method")
        }
    }

    @Test
    fun `the nine suites hold 135 tests`() {
        assertEquals(50, suite(Unused).size, "the base arm")
        assertEquals(5, scannableSuite(Unused).size, "the scannable arm")
        assertEquals(2, coherentSuite(Unused).size, "the coherent arm")
        assertEquals(5, signalWakeSuite(Unused).size, "the signal_wake arm")
        assertEquals(7, raiseAtSuite(Unused).size, "the raise_at arm")
        assertEquals(8, wakeableSuite(Unused).size, "the wakeable arm")
        assertEquals(18, traceSuite(Unused).size, "the trace arm")
        assertEquals(33, streamsSuite(Unused).size, "the streams arm")
        assertEquals(7, claimForgetSuite(Unused).size, "the claim_forget arm")
        assertTrue(contracts.sumOf { it.tests.size } == 135)
    }
}
