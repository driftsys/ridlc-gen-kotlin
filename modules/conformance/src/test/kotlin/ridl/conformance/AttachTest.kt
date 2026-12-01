package ridl.conformance

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ridl.codegen.kotlin.Generator
import ridl.codegen.kotlin.Wire
import ridl.codegen.v1.DeploymentOuterClass.Instance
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
        val captured = Harness.capturedRequests(input, "attach", work, "--emit", "rust").getValue("demo.attach")
        val request = Wire.readRequest(captured).toBuilder()
        // The source language rejects an explicit component declared under the same name as an interface.
        // Exercise that case at the emitter boundary, in addition to the implicit component from RIDL.
        for (instance in request.deploymentBuilder.instancesBuilderList) {
            if (instance.component == "demo.attach.Hub") instance.component = "demo.attach.Gauge"
        }
        val deployment = request.deploymentBuilder
        val shadowingNames = listOf(
            "Role", "Ridl", "Kotlin", "Component", "CatalogUse", "InterfaceUse", "PortSource", "CatalogRef", "CatalogHash",
            "Int", "List", "Result", "Encoded", "SignalReader", "SignalWriter", "EventSink", "EventSource", "Caller", "Clock", "Wakeable",
        )
        val provider = deployment.instancesList.first { it.component == "demo.attach.Gauge" }
        val observer = deployment.instancesList.first { it.component == "demo.attach.Observer" }
        val shadowingComponents = shadowingNames.map { "demo.attach.$it" } + listOf("ridl.Prefix", "kotlin.Prefix")
        for ((index, component) in shadowingComponents.withIndex()) {
            deployment.addInstances(
                Instance.newBuilder().setComponent(component).setInstance("unit").setNumber(100 + index)
                    .addAllOffers(provider.offersList).addAllRequires(observer.requiresList),
            )
        }
        val response = Generator.generate(request.build())
        assertEquals(emptyList<String>(), response.diagnosticsList.map { it.message })
        val files = response.filesList.associate { it.path to it.text }
        val compiled = Compiler.compile(files + ("Startup.kt" to startup), work.resolve("compiled"))
        assertTrue(compiled.ok, compiled.messages)

        val loader = compiled.classLoader!!
        for (name in shadowingNames) {
            val segment = name.replace(Regex("(?<=[a-z])(?=[A-Z])"), "_").lowercase()
            val marker = loader.loadClass("demo.attach.Instances_\$demo\$attach\$$segment\$$name")
                .getField("INSTANCE").get(null) as Component
            assertEquals(listOf("GPS", "Gauge", "Telemetry"), marker.CATALOGS.single().interfaces.map { it.name })
        }
        val rust = work.resolve("capture-out-attach/__ridl_instances.rs").readText()
        val row = Regex("""InterfaceUse::of::<\s*crate::demo::attach::(\w+),?\s*>\(::ridl_rt::attach::Role::(\w+)\)""")
        val markers = mapOf("Hub" to "Gauge", "Observer" to "Observer", "Telemetry" to "Telemetry")
        val interfaces = mapOf("Hub" to listOf("GPS", "Gauge"), "Observer" to listOf("Gauge", "Telemetry"), "Telemetry" to listOf("Telemetry"))
        val members = mapOf("GPS" to listOf("position"), "Gauge" to listOf("reading"), "Telemetry" to listOf("reading", "alert", "setLevel"))
        for ((rustName, name) in markers) {
            val component = loader.loadClass("demo.attach.Instances_\$demo\$attach\$${name.lowercase()}\$$name")
                .getField("INSTANCE").get(null) as Component
            val rustTable = rust.substringAfter("impl ::ridl_rt::attach::Component for $rustName {").substringBefore("];")
            val expected = row.findAll(rustTable).map { it.groupValues[1] to it.groupValues[2] }.toList()
            assertEquals(interfaces.getValue(rustName), expected.map { it.first })
            val table = component.CATALOGS.single()
            assertEquals("demo.attach", table.catalog.name)
            assertEquals(expected, table.interfaces.map { it.name to it.role.name })
            assertEquals(expected.map { members.getValue(it.first) }, table.interfaces.map { it.members.map { member -> member.name } })
        }
        loader.loadClass("StartupKt").getMethod("bind").invoke(null)

        val invalid = Compiler.compile(files + ("Unsupported.kt" to unsupported), work.resolve("rejected"))
        assertFalse(invalid.ok, invalid.messages)
        for (name in listOf("requireGauge", "provideTelemetry")) {
            assertTrue(invalid.messages.contains("Unresolved reference '$name'"), invalid.messages)
        }
    }

    private val startup = """
        import demo.attach.GPS
        import demo.attach.Gauge
        import demo.attach.GaugeClient
        import demo.attach.Instances_.demo.attach.gauge.Gauge as Hub
        import demo.attach.Instances_.demo.attach.observer.Observer
        import demo.attach.Instances_.demo.attach.telemetry.Telemetry as TelemetryComponent
        import demo.attach.Telemetry
        import demo.attach.TelemetryPublisher
        import ridl.rt.attach.PortSource
        import ridl.rt.contract.CatalogRef
        import ridl.rt.contract.Interface
        import ridl.rt.loopback.Loopback

        fun bind() {
            val runtime = Loopback(Gauge.catalog)
            val failure = IllegalStateException("source is not available")
            val producers = mutableListOf<Interface>()
            val consumers = mutableListOf<CatalogRef>()
            val source = object : PortSource<Loopback> {
                override fun producer(iface: Interface): Result<Loopback> {
                    producers += iface
                    if (iface === Gauge) return Result.failure(failure)
                    return Result.success(runtime.attach())
                }

                override fun consumer(catalog: CatalogRef): Result<Loopback> {
                    consumers += catalog
                    return Result.success(runtime.attach())
                }
            }
            val publisher: TelemetryPublisher<Loopback> = TelemetryComponent.provideTelemetry(source).getOrThrow()
            val client: GaugeClient<Loopback> = Observer.requireGauge(source).getOrThrow()
            check(publisher.port !== client.port)
            check(Hub.provideGPS(source).isSuccess)
            check(Hub.producerPortGPS(source).isSuccess)
            check(Hub.provideGauge(source).exceptionOrNull() === failure)
            check(Observer.consumerPortGauge(source).getOrThrow() !== Observer.consumerPortGauge(source).getOrThrow())
            check(producers == listOf(Telemetry, GPS, GPS, Gauge)) { producers }
            check(consumers.size == 3 && consumers.all { it === Gauge.catalog }) { consumers }
        }
    """.trimIndent()

    private val unsupported = """
        import demo.attach.Instances_.demo.attach.gauge.Gauge as Hub
        import demo.attach.Instances_.demo.attach.observer.Observer
        import ridl.rt.attach.PortSource
        import ridl.rt.loopback.Loopback

        fun invalid(source: PortSource<Loopback>) {
            Hub.requireGauge(source)
            Observer.provideTelemetry(source)
        }
    """.trimIndent()
}
