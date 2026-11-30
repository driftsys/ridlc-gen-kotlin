package ridl.conformance

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ridl.codegen.kotlin.Generator
import ridl.codegen.kotlin.Wire
import ridl.rt.attach.Component
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.readText

class AttachTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `component tables match Rust and typed binds go to the right source method`() {
        val source = Path.of(System.getProperty("systems.dir")).resolve("component-attach")
        val input = Files.createDirectory(work.resolve("component-attach"))
        Files.list(source).use { paths -> paths.forEach { it.copyTo(input.resolve(it.fileName)) } }
        val request = Harness.capturedRequests(input, "attach", work, "--emit", "rust").getValue("demo.attach")
        val response = Generator.generate(Wire.readRequest(request))
        assertEquals(emptyList<String>(), response.diagnosticsList.map { it.message })
        val files = response.filesList.associate { it.path to it.text }
        val compiled = Compiler.compile(files + ("Startup.kt" to startup), work.resolve("compiled"))
        assertTrue(compiled.ok, compiled.messages)

        val loader = compiled.classLoader!!
        val rust = work.resolve("capture-out-attach/__ridl_instances.rs").readText()
        val row = Regex("""InterfaceUse::of::<\s*crate::demo::attach::(\w+),?\s*>\(::ridl_rt::attach::Role::(\w+)\)""")
        for (name in listOf("Hub", "Observer")) {
            val component = loader.loadClass("demo.attach.Instances_\$demo\$attach\$${name.lowercase()}\$$name")
                .getField("INSTANCE").get(null) as Component
            val rustTable = rust.substringAfter("impl ::ridl_rt::attach::Component for $name {").substringBefore("];")
            val expected = row.findAll(rustTable).map { it.groupValues[1] to it.groupValues[2] }.toList()
            assertEquals(listOf("Gauge", "Telemetry"), expected.map { it.first })
            val table = component.CATALOGS.single()
            assertEquals("demo.attach", table.catalog.name)
            assertEquals(expected, table.interfaces.map { it.name to it.role.name })
            assertEquals(listOf(listOf("reading"), listOf("reading")), table.interfaces.map { it.members.map { m -> m.name } })
        }
        loader.loadClass("StartupKt").getMethod("bind").invoke(null)

        val invalid = Compiler.compile(files + ("Unsupported.kt" to unsupported), work.resolve("rejected"))
        assertFalse(invalid.ok, invalid.messages)
        for (name in listOf("requireGauge", "provideTelemetry")) {
            assertTrue(invalid.messages.contains("Unresolved reference '$name'"), invalid.messages)
        }
    }

    private val startup = """
        import demo.attach.Gauge
        import demo.attach.GaugeClient
        import demo.attach.Instances_.demo.attach.hub.Hub
        import demo.attach.Instances_.demo.attach.observer.Observer
        import demo.attach.Telemetry
        import demo.attach.TelemetryPublisher
        import ridl.rt.attach.PortSource
        import ridl.rt.contract.CatalogRef
        import ridl.rt.contract.Interface
        import ridl.rt.loopback.Loopback

        fun bind() {
            val runtime = Loopback(Gauge.catalog)
            val failure = IllegalStateException("source is not available")
            val source = object : PortSource<Loopback> {
                override fun producer(iface: Interface): Result<Loopback> {
                    if (iface === Gauge) return Result.failure(failure)
                    check(iface === Telemetry)
                    return Result.success(runtime.attach())
                }

                override fun consumer(catalog: CatalogRef): Result<Loopback> {
                    check(catalog === Gauge.catalog)
                    return Result.success(runtime.attach())
                }
            }
            val publisher: TelemetryPublisher<Loopback> = Hub.provideTelemetry(source).getOrThrow()
            val client: GaugeClient<Loopback> = Observer.requireGauge(source).getOrThrow()
            check(publisher.port !== client.port)
            check(Hub.provideGauge(source).exceptionOrNull() === failure)
            check(Observer.consumerPortGauge(source).getOrThrow() !== Observer.consumerPortGauge(source).getOrThrow())
        }
    """.trimIndent()

    private val unsupported = """
        import demo.attach.Instances_.demo.attach.hub.Hub
        import demo.attach.Instances_.demo.attach.observer.Observer
        import ridl.rt.attach.PortSource
        import ridl.rt.loopback.Loopback

        fun invalid(source: PortSource<Loopback>) {
            Hub.requireGauge(source)
            Observer.provideTelemetry(source)
        }
    """.trimIndent()
}
